package dev.xgeneration.deadpool.client;

import dev.xgeneration.XGeneration;
import dev.xgeneration.deadpool.Deadpool;
import dev.xgeneration.deadpool.DeadpoolRack;
import dev.xgeneration.deadpool.DeadpoolRackAnim;
import dev.xgeneration.deadpool.DeadpoolRackLayout;
import dev.xgeneration.deadpool.DeadpoolRackNet;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderPlayerEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.power.ability.AbilityUtil;

/**
 * 死侍武器挂架的客户端状态、二技能长按/短按识别与第三人称伸手动画。
 *
 * <p>服务端同步五槽内容与收纳/取用动作事件；客户端按实体保存真实挂件、动作时间戳与
 * 身体转动惯性弹簧，渲染层和 3D 装备界面均从这里读取，保证自己与旁观者看到的完全同步。</p>
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class DeadpoolRackClient {
    /** 长按开启装备界面的阈值（纳秒，约 180ms）；短于该值的释放视为短按收纳主手。 */
    public static final long LONG_PRESS_NANOS = 180_000_000L;
    public static final int LONG_PRESS_TICKS = 4;
    private static final long PREDICT_DEDUPE_NANOS = 220_000_000L;
    private static final float ACTION_LINGER_SECONDS = DeadpoolRackAnim.STOW_SECONDS
        + DeadpoolRackAnim.SLOT_PULSE_SECONDS + 0.08F;

    /** 单个槽位的动画事件（收纳/取用/交换），记录到达时刻与参与物品。 */
    public static final class ActionVisual {
        public final int slot;
        public final DeadpoolRack.ActionKind kind;
        public final long startNanos;
        public final ItemStack movedIn;
        public final ItemStack movedOut;

        ActionVisual(int slot, DeadpoolRack.ActionKind kind, long startNanos, ItemStack movedIn, ItemStack movedOut) {
            this.slot = slot;
            this.kind = kind;
            this.startNanos = startNanos;
            this.movedIn = movedIn == null ? ItemStack.EMPTY : movedIn.copy();
            this.movedOut = movedOut == null ? ItemStack.EMPTY : movedOut.copy();
        }

        public float elapsedSeconds(long nowNanos) {
            return (nowNanos - startNanos) / 1_000_000_000.0F;
        }

        /** 伸手动作/入槽飞行动画使用的时间尺度。 */
        public float mainDuration() {
            return kind == DeadpoolRack.ActionKind.DRAW ? DeadpoolRackAnim.DRAW_SECONDS : DeadpoolRackAnim.STOW_SECONDS;
        }
    }

    /** 实体级客户端同步状态。 */
    static final class EntityVisual {
        final ItemStack[] slots = new ItemStack[DeadpoolRackLayout.SLOT_COUNT];
        final Map<Integer, ActionVisual> actions = new HashMap<>();
        float prevSwayYaw, swayYaw, swayYawVel;
        float prevSwayPitch, swayPitch, swayPitchVel;
        float prevYaw;
        boolean hasPrevYaw;

        EntityVisual() {
            java.util.Arrays.fill(slots, ItemStack.EMPTY);
        }
    }

    private static final Map<Integer, EntityVisual> VISUALS = new HashMap<>();
    private static boolean charging;
    private static long chargeStartNanos;
    private static boolean chargeConsumed;
    private static int lastLocalStoredSlot = -1;

    private static final HumanoidModel.ArmPose RACK_REACH = HumanoidModel.ArmPose.create(
        "XGENERATION_DEADPOOL_RACK", false, (model, entity, hand) -> applyReach(model, entity, hand));

    private DeadpoolRackClient() {}

    /** 接收服务端下发的五槽完整内容。 */
    public static void acceptSync(int entityId, ItemStack[] incoming) {
        EntityVisual visual = VISUALS.computeIfAbsent(entityId, ignored -> new EntityVisual());
        for (int i = 0; i < DeadpoolRackLayout.SLOT_COUNT; i++) {
            ItemStack stack = incoming != null && i < incoming.length && incoming[i] != null
                ? incoming[i] : ItemStack.EMPTY;
            visual.slots[i] = stack.isEmpty() ? ItemStack.EMPTY : stack.copy();
        }
    }

    /** 接收服务端广播的收纳/取用/交换动作，用于所有观察者同步播放动画。 */
    public static void acceptAction(int entityId, int slot, int kindId, ItemStack movedIn, ItemStack movedOut) {
        if (slot < 0 || slot >= DeadpoolRackLayout.SLOT_COUNT) return;
        DeadpoolRack.ActionKind kind = DeadpoolRack.ActionKind.byId(kindId);
        EntityVisual visual = VISUALS.computeIfAbsent(entityId, ignored -> new EntityVisual());
        long now = System.nanoTime();
        // 若本地已提前预测同一槽位的同类型动作且在短窗口内，沿用其起播时刻避免动画重启卡顿。
        ActionVisual existing = visual.actions.get(slot);
        long startNanos = (existing != null && existing.kind == kind && now - existing.startNanos < PREDICT_DEDUPE_NANOS)
            ? existing.startNanos : now;
        visual.actions.put(slot, new ActionVisual(slot, kind, startNanos, movedIn, movedOut));
        var mc = Minecraft.getInstance();
        if (mc.player != null && mc.player.getId() == entityId && kind == DeadpoolRack.ActionKind.STOW) {
            lastLocalStoredSlot = slot;
        }
    }

    /** 本地提前播收纳或空手二次按键取回动画，消除等待服务端回包的首帧延迟（服务端仍为权威）。 */
    static void predictStore(Minecraft mc) {
        if (mc.player == null || mc.player.isShiftKeyDown()) return;
        ItemStack hand = mc.player.getMainHandItem();
        if (!hand.isEmpty() && !DeadpoolRack.canStore(hand)) return;
        int id = mc.player.getId();
        int mask = occupiedMask(id);
        if (hand.isEmpty()) {
            int recall = DeadpoolRack.pickRecallSlot(mask, lastLocalStoredSlot);
            if (recall < 0) return;
            ItemStack stored = slotStack(id, recall);
            if (stored.isEmpty()) return;
            EntityVisual visual = VISUALS.computeIfAbsent(id, ignored -> new EntityVisual());
            visual.actions.put(recall, new ActionVisual(recall, DeadpoolRack.ActionKind.DRAW,
                System.nanoTime(), ItemStack.EMPTY, stored.copy()));
            return;
        }
        int slot = DeadpoolRack.preferredEmptySlot(mask, hand);
        if (slot < 0) return;
        lastLocalStoredSlot = slot;
        EntityVisual visual = VISUALS.computeIfAbsent(id, ignored -> new EntityVisual());
        visual.actions.put(slot, new ActionVisual(slot, DeadpoolRack.ActionKind.STOW,
            System.nanoTime(), hand.copy(), ItemStack.EMPTY));
    }

    /** 本地提前播取用/交换/指定槽位挂载动画，消除点击槽位后等待回包的延迟。 */
    static void predictTake(Minecraft mc, int slot) {
        if (mc.player == null || slot < 0 || slot >= DeadpoolRackLayout.SLOT_COUNT) return;
        int id = mc.player.getId();
        ItemStack stored = slotStack(id, slot);
        ItemStack hand = mc.player.getMainHandItem();
        if (!hand.isEmpty() && !DeadpoolRack.canStore(hand)) return;
        if (stored.isEmpty()) {
            if (hand.isEmpty()) return;
            lastLocalStoredSlot = slot;
            EntityVisual visual = VISUALS.computeIfAbsent(id, ignored -> new EntityVisual());
            visual.actions.put(slot, new ActionVisual(slot, DeadpoolRack.ActionKind.STOW,
                System.nanoTime(), hand.copy(), ItemStack.EMPTY));
            return;
        }
        boolean equipOffhand = DeadpoolRack.shouldEquipOffhand(
            hand.isEmpty(), mc.player.getOffhandItem().isEmpty(), DeadpoolRack.canDualWieldPair(hand, stored));
        DeadpoolRack.ActionKind kind = (hand.isEmpty() || equipOffhand)
            ? DeadpoolRack.ActionKind.DRAW : DeadpoolRack.ActionKind.SWAP;
        EntityVisual visual = VISUALS.computeIfAbsent(id, ignored -> new EntityVisual());
        visual.actions.put(slot, new ActionVisual(slot, kind, System.nanoTime(),
            (hand.isEmpty() || equipOffhand) ? ItemStack.EMPTY : hand.copy(), stored.copy()));
    }

    static EntityVisual visual(int entityId) {
        return VISUALS.get(entityId);
    }

    static ItemStack slotStack(int entityId, int slot) {
        EntityVisual visual = VISUALS.get(entityId);
        if (visual == null || slot < 0 || slot >= DeadpoolRackLayout.SLOT_COUNT) return ItemStack.EMPTY;
        return visual.slots[slot];
    }

    static ActionVisual action(int entityId, int slot, long nowNanos) {
        EntityVisual visual = VISUALS.get(entityId);
        if (visual == null) return null;
        ActionVisual action = visual.actions.get(slot);
        if (action == null || action.elapsedSeconds(nowNanos) > ACTION_LINGER_SECONDS) return null;
        return action;
    }

    static int occupiedMask(int entityId) {
        EntityVisual visual = VISUALS.get(entityId);
        if (visual == null) return 0;
        int mask = 0;
        for (int slot = 0; slot < DeadpoolRackLayout.SLOT_COUNT; slot++) {
            if (!visual.slots[slot].isEmpty()) mask |= 1 << slot;
        }
        return mask;
    }

    /** 供第三人称武器动作判断死侍挂架是否正在播放伸手收纳/拔出动作。 */
    public static boolean hasActiveReach(int entityId) {
        return latestActiveAction(entityId, System.nanoTime()) != null;
    }

    /** 当前最新且仍有效的挂架动作；手臂伸手动画和界面取用高亮使用。 */
    static ActionVisual latestActiveAction(int entityId, long nowNanos) {
        EntityVisual visual = VISUALS.get(entityId);
        if (visual == null || visual.actions.isEmpty()) return null;
        ActionVisual latest = null;
        for (ActionVisual action : visual.actions.values()) {
            float elapsed = action.elapsedSeconds(nowNanos);
            if (elapsed < 0.0F || elapsed > action.mainDuration()) continue;
            if (latest == null || action.startNanos > latest.startNanos) latest = action;
        }
        return latest;
    }

    /** 渲染层调用：可使用挂架且非隐身才显示挂架。 */
    public static boolean rackVisible(AbstractClientPlayer player) {
        return player != null && player.isAlive() && !player.isInvisible() && !player.isSpectator()
            && DeadpoolRack.canUse(player);
    }

    /** 渲染层调用：帧插值后的身体转动惯性角（度），消除 20Hz 卡顿。 */
    static float swayYaw(int entityId, float partialTick) {
        EntityVisual visual = VISUALS.get(entityId);
        return visual == null ? 0.0F : Mth.lerp(partialTick, visual.prevSwayYaw, visual.swayYaw);
    }

    static float swayPitch(int entityId, float partialTick) {
        EntityVisual visual = VISUALS.get(entityId);
        return visual == null ? 0.0F : Mth.lerp(partialTick, visual.prevSwayPitch, visual.swayPitch);
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        VISUALS.clear();
        charging = false;
        chargeStartNanos = 0L;
        chargeConsumed = false;
        lastLocalStoredSlot = -1;
    }

    @SubscribeEvent
    public static void clientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        tickSway(mc);
        DeadpoolRackUi.tick(mc);
        pollInput(mc);
    }

    /** 供渲染帧同步检测二技能长按/松手，消除最多 50ms 的 tick 边界等待。 */
    static void pollInput(Minecraft mc) {
        Player player = mc.player;
        boolean canInteract = player != null && mc.level != null && player.isAlive()
            && !player.isSpectator() && mc.screen == null && mc.isWindowActive()
            && !mc.options.hideGui && DeadpoolRack.canUse(player);
        boolean holding = canInteract && (
            AbilityUtil.isEnabled(player, Deadpool.ID, DeadpoolRack.ABILITY)
            || AbilityUtil.isEnabled(player, DeadpoolRack.BELT_POWER, DeadpoolRack.ABILITY));
        boolean fastHealHeld = canInteract && AbilityUtil.isEnabled(player, Deadpool.ID, Deadpool.FAST_HEAL_ABILITY);

        if (!canInteract || fastHealHeld) {
            charging = false;
            chargeStartNanos = 0L;
            chargeConsumed = false;
            if (DeadpoolRackUi.isActive() || DeadpoolRackUi.isMouseReleased()) {
                DeadpoolRackUi.forceClose(mc, mc.screen == null && mc.isWindowActive());
            }
            return;
        }

        long now = System.nanoTime();
        if (!holding) {
            if (charging && !chargeConsumed && now - chargeStartNanos < LONG_PRESS_NANOS) {
                predictStore(mc);
                DeadpoolRackNet.requestStore();
            }
            charging = false;
            chargeStartNanos = 0L;
            chargeConsumed = false;
            if (DeadpoolRackUi.isActive()) DeadpoolRackUi.requestClose(mc);
            return;
        }

        if (!charging && !DeadpoolRackUi.isActive()) {
            charging = true;
            chargeStartNanos = now;
            chargeConsumed = false;
        }
        if (charging && now - chargeStartNanos >= LONG_PRESS_NANOS) {
            chargeConsumed = true;
            charging = false;
            DeadpoolRackUi.open(mc);
        }
    }

    private static void tickSway(Minecraft mc) {
        long now = System.nanoTime();
        Iterator<Map.Entry<Integer, EntityVisual>> it = VISUALS.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, EntityVisual> entry = it.next();
            EntityVisual visual = entry.getValue();
            visual.actions.values().removeIf(action -> action.elapsedSeconds(now) > ACTION_LINGER_SECONDS);
            visual.prevSwayYaw = visual.swayYaw;
            visual.prevSwayPitch = visual.swayPitch;
            Entity entity = mc.level == null ? null : mc.level.getEntity(entry.getKey());
            if (!(entity instanceof AbstractClientPlayer player)) continue;
            float yaw = player.getYRot();
            if (!visual.hasPrevYaw) {
                visual.prevYaw = yaw;
                visual.hasPrevYaw = true;
                continue;
            }
            float deltaYaw = DeadpoolRackAnim.wrapDegrees(yaw - visual.prevYaw);
            visual.prevYaw = yaw;
            // 身体快速转动时挂件因惯性滞后并柔和回弹；静止时目标角为 0。
            float targetYaw = Mth.clamp(-deltaYaw * 0.55F, -9.0F, 9.0F);
            float targetPitch = Mth.clamp(-deltaYaw * 0.22F, -4.5F, 4.5F);
            var yawSpring = DeadpoolRackAnim.stepSpring(visual.swayYaw, visual.swayYawVel, targetYaw, 0.05F, 120.0F, 16.0F);
            var pitchSpring = DeadpoolRackAnim.stepSpring(visual.swayPitch, visual.swayPitchVel, targetPitch, 0.05F, 120.0F, 16.0F);
            visual.swayYaw = yawSpring.position();
            visual.swayYawVel = yawSpring.velocity();
            visual.swayPitch = pitchSpring.position();
            visual.swayPitchVel = pitchSpring.velocity();
        }
    }

    /**
     * 第三人称伸手动作：仅在动作有效期内临时替换主手 ArmPose，不写入玩家持久状态，
     * 动作结束自动回到原版/持枪等既有姿势；正在使用物品或已有专属手臂姿势时自动让位。
     */
    @SubscribeEvent(priority = EventPriority.LOW)
    public static void onRenderPlayer(RenderPlayerEvent.Pre event) {
        if (!(event.getEntity() instanceof AbstractClientPlayer player)) return;
        if (DeadpoolEngineClient.hasActiveAction(player.getId())) return;
        if (!rackVisible(player) || player.isUsingItem()) return;
        long now = System.nanoTime();
        ActionVisual action = latestActiveAction(player.getId(), now);
        if (action == null) return;
        float duration = action.mainDuration();
        if (action.elapsedSeconds(now) >= duration) return;
        PlayerModel<AbstractClientPlayer> model = event.getRenderer().getModel();
        HumanoidArm main = player.getMainArm();
        HumanoidModel.ArmPose current = main == HumanoidArm.RIGHT ? model.rightArmPose : model.leftArmPose;
        // 保留弓、弩、长矛、望远镜、号角、刷子等专属姿势，不抢占既有动作。
        if (current != HumanoidModel.ArmPose.EMPTY && current != HumanoidModel.ArmPose.ITEM) return;
        if (main == HumanoidArm.RIGHT) model.rightArmPose = RACK_REACH;
        else model.leftArmPose = RACK_REACH;
    }

    private static void applyReach(HumanoidModel<?> model, LivingEntity entity, HumanoidArm hand) {
        if (!(entity instanceof AbstractClientPlayer player)) return;
        if (hand != player.getMainArm()) return;
        long now = System.nanoTime();
        ActionVisual action = latestActiveAction(player.getId(), now);
        if (action == null) return;
        float t = action.elapsedSeconds(now) / action.mainDuration();
        float weight = DeadpoolRackAnim.armReachWeight(t);
        if (weight <= 0.01F) return;
        int slot = action.slot;
        int parent = DeadpoolRackLayout.parentPart(slot);
        ModelPart arm = hand == HumanoidArm.RIGHT ? model.rightArm : model.leftArm;
        float inward = hand == HumanoidArm.RIGHT ? -1.0F : 1.0F;
        float targetX;
        float targetY;
        float targetZ;
        float bodyLean;
        float headPitch;
        float headYaw;
        float sideLook = slot % 2 == 0 ? -1.0F : 1.0F;
        if (parent == DeadpoolRackLayout.PARENT_BODY) {
            targetX = 2.30F;
            targetY = inward * .20F;
            targetZ = inward * .60F;
            bodyLean = -.10F;
            headPitch = -.08F;
            headYaw = sideLook * .34F;
        } else {
            boolean calf = slot == DeadpoolRackLayout.RIGHT_CALF;
            targetX = calf ? .60F : .95F;
            targetY = inward * .18F;
            targetZ = inward * .12F;
            bodyLean = calf ? .46F : .30F;
            headPitch = calf ? .43F : .28F;
            headYaw = sideLook * 0.42F;
        }
        arm.xRot = Mth.lerp(weight, arm.xRot, targetX);
        arm.yRot = Mth.lerp(weight, arm.yRot, targetY);
        arm.zRot = Mth.lerp(weight, arm.zRot, targetZ);
        model.body.xRot += bodyLean * weight;
        model.head.xRot += headPitch * weight;
        model.head.yRot = Mth.lerp(weight * 0.35F, model.head.yRot, headYaw);
    }
}