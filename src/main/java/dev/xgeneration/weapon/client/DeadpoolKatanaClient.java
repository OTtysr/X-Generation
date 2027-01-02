package dev.xgeneration.weapon.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.xgeneration.XGeneration;
import dev.xgeneration.client.ShaderCompat;
import dev.xgeneration.deadpool.client.DeadpoolClient;
import dev.xgeneration.deadpool.client.DeadpoolDamageRenderer;
import dev.xgeneration.weapon.DeadpoolKatana;
import dev.xgeneration.weapon.KatanaForge;
import dev.xgeneration.weapon.DeadpoolKatanaFeel;
import dev.xgeneration.weapon.DeadpoolKatanaNet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;

/**
 * 死侍武士刀客户端：
 * <ul>
 *   <li>双持独立左右手输入路由（左键挥左手、右键挥右手），支持点按缓冲与按住连斩；</li>
 *   <li>第一人称双刀视图模型与逐帧平滑三段连招挥砍；</li>
 *   <li>物品栏 / 掉落 / 背部挂架（FIXED） / 第三人称手部精确 3D 刀模渲染；</li>
 *   <li>3D 银红双色弯月刀光拖尾与多人第三人称挥砍同步。</li>
 * </ul>
 */
public final class DeadpoolKatanaClient {
    private static final ResourceLocation WHITE_TEX = XGeneration.id("textures/entity/deadpool/voxel_white.png");
    private static final long BUFFER_NANOS = 160_000_000L;
    private static final float VIEWMODEL_SCALE = 0.72F;

    private static volatile BlockEntityWithoutLevelRenderer renderer;
    private static final WeaponMotion MOTION = new WeaponMotion();

    private static boolean wasHolding;
    private static int lastSlot = -1;
    private static int leftCooldown;
    private static int rightCooldown;
    private static int anyCooldown;
    private static int leftCombo;
    private static int rightCombo;
    private static int sustainedFatigue;
    private static long leftSwingNanos;
    private static long rightSwingNanos;
    private static long lastSwingNanos;
    private static boolean lastSwingRight;
    private static long leftBufferUntil;
    private static long rightBufferUntil;
    private static long lastMousePressNanos;
    private static long hitMarkerNanos;
    private static boolean hitMarkerKill;

    private static final Map<Integer, EntitySwingState> ENTITY_SWINGS = new HashMap<>();
    private static final List<SlashTrail> TRAILS = new ArrayList<>();

    static final class EntitySwingState {
        long leftNanos;
        int leftCombo;
        long rightNanos;
        int rightCombo;
    }

    private record SlashTrail(int entityId, Vec3 origin, Vec3 forward, Vec3 right, Vec3 up,
                              boolean physicalRight, int comboStep, long startNanos) {}

    private DeadpoolKatanaClient() {}

    /** 服务端广播的挥砍动作回包：更新命中反馈与远端玩家第三人称动画/刀光。 */
    public static void acceptSwing(int entityId, boolean physicalRight, int comboStep,
                                   boolean hitEntity, boolean kill) {
        Minecraft mc = Minecraft.getInstance();
        long now = System.nanoTime();
        if (mc.player != null && mc.player.getId() == entityId) {
            if (hitEntity) {
                hitMarkerNanos = now;
                hitMarkerKill = kill;
            }
            return;
        }
        recordEntitySwing(entityId, physicalRight, comboStep, now);
    }

    private static void recordEntitySwing(int entityId, boolean physicalRight, int comboStep, long now) {
        EntitySwingState st = ENTITY_SWINGS.computeIfAbsent(entityId, k -> new EntitySwingState());
        if (physicalRight) {
            st.rightNanos = now;
            st.rightCombo = comboStep;
        } else {
            st.leftNanos = now;
            st.leftCombo = comboStep;
        }
    }

    /** 供 {@link WeaponThirdPerson} 读取指定玩家左/右手当前挥砍经过的刻数（未挥砍返回 -1）。 */
    static double thirdPersonSwingAge(int entityId, boolean physicalRight, long now) {
        EntitySwingState st = ENTITY_SWINGS.get(entityId);
        if (st == null) return -1.0;
        long start = physicalRight ? st.rightNanos : st.leftNanos;
        double age = WeaponMotion.ticksSince(start, now);
        return (age >= 0.0 && age < DeadpoolKatanaFeel.SWING_DURATION_TICKS) ? age : -1.0;
    }

    static int thirdPersonSwingCombo(int entityId, boolean physicalRight) {
        EntitySwingState st = ENTITY_SWINGS.get(entityId);
        if (st == null) return 0;
        return physicalRight ? st.rightCombo : st.leftCombo;
    }

    private static boolean canLocalSwingHand(LocalPlayer player, boolean physicalRight) {
        if (player == null || !player.isAlive() || player.isSpectator()) return false;
        if (!DeadpoolKatana.canUseCombo(player)) return false;
        if (DeadpoolClient.isLocalDowned()) return false;
        if (DeadpoolDamageRenderer.isArmSevered(player, physicalRight)) return false;
        InteractionHand hand = DeadpoolKatana.handForPhysicalSide(player, physicalRight);
        return DeadpoolKatana.isKatana(player.getItemInHand(hand));
    }

    private static void requestSlash(LocalPlayer player, boolean physicalRight) {
        if (!canLocalSwingHand(player, physicalRight)) return;
        if (anyCooldown > 0 || (physicalRight ? rightCooldown > 0 : leftCooldown > 0)) {
            long until = System.nanoTime() + BUFFER_NANOS;
            if (physicalRight) rightBufferUntil = until;
            else leftBufferUntil = until;
            return;
        }
        executeSlash(player, physicalRight);
    }

    private static void executeSlash(LocalPlayer player, boolean physicalRight) {
        if (!canLocalSwingHand(player, physicalRight)) return;
        long now = System.nanoTime();
        long elapsedTicks = lastSwingNanos == 0L
            ? 1000L : (long) Math.max(0.0, Math.floor(WeaponMotion.ticksSince(lastSwingNanos, now)));
        sustainedFatigue = DeadpoolKatanaFeel.nextFatigue(sustainedFatigue, elapsedTicks);
        int weight = KatanaForge.weight(player.getItemInHand(DeadpoolKatana.handForPhysicalSide(player, physicalRight)));
        boolean engineDriven = dev.xgeneration.deadpool.Deadpool.powered(player);
        // 死侍 0.26.0 引擎由服务端 Flow v2 cutAt 权威控制连招节拍，客户端保持轻快 4t 缓冲发送，
        // 避免旧版 14t 疲劳冷却在第四段后卡断无限连招输入窗口。
        int handCd = engineDriven ? 4 : DeadpoolKatanaFeel.handCooldownTicks(sustainedFatigue, weight);
        int crossCd = engineDriven ? 3 : DeadpoolKatanaFeel.crossHandStaggerTicks(sustainedFatigue, weight);
        int combo;
        if (physicalRight) {
            double since = WeaponMotion.ticksSince(rightSwingNanos, now);
            combo = (since >= 0.0 && since <= DeadpoolKatanaFeel.COMBO_RESET_TICKS)
                ? DeadpoolKatanaFeel.clampCombo(rightCombo + 1) : 0;
            rightCombo = combo;
            rightSwingNanos = now;
            rightCooldown = handCd;
            rightBufferUntil = 0L;
        } else {
            double since = WeaponMotion.ticksSince(leftSwingNanos, now);
            combo = (since >= 0.0 && since <= DeadpoolKatanaFeel.COMBO_RESET_TICKS)
                ? DeadpoolKatanaFeel.clampCombo(leftCombo + 1) : 0;
            leftCombo = combo;
            leftSwingNanos = now;
            leftCooldown = handCd;
            leftBufferUntil = 0L;
        }
        anyCooldown = crossCd;
        lastSwingNanos = now;
        lastSwingRight = physicalRight;

        recordEntitySwing(player.getId(), physicalRight, combo, now);
        DeadpoolKatanaNet.sendSlash(physicalRight, combo);
    }

    private static void spawnTrail(Player player, boolean physicalRight, int comboStep, long now) {
        Vec3 forward = player.getViewVector(1.0F).normalize();
        Vec3 worldUp = Math.abs(forward.y) > 0.95 ? new Vec3(1.0, 0.0, 0.0) : new Vec3(0.0, 1.0, 0.0);
        Vec3 right = forward.cross(worldUp).normalize();
        Vec3 up = right.cross(forward).normalize();
        Vec3 origin = player.getEyePosition().add(forward.scale(0.45)).add(up.scale(-0.18))
            .add(right.scale(physicalRight ? 0.16 : -0.16));
        TRAILS.add(new SlashTrail(player.getId(), origin, forward, right, up, physicalRight, comboStep, now));
        if (TRAILS.size() > 24) TRAILS.remove(0);
    }

    private static int resolveForPlayer(LocalPlayer player, boolean isLeftClick) {
        boolean mainK = DeadpoolKatana.isKatana(player.getMainHandItem());
        boolean offK = DeadpoolKatana.isKatana(player.getOffhandItem());
        boolean mainEmpty = player.getMainHandItem().isEmpty();
        boolean mainRight = player.getMainArm() == HumanoidArm.RIGHT;
        return DeadpoolKatanaFeel.resolvePhysicalHand(mainK, offK, mainEmpty, mainRight, isLeftClick);
    }

    private static void resetState() {
        MOTION.reset();
        wasHolding = false;
        lastSlot = -1;
        leftCooldown = 0;
        rightCooldown = 0;
        anyCooldown = 0;
        leftCombo = 0;
        rightCombo = 0;
        sustainedFatigue = 0;
        leftSwingNanos = 0L;
        rightSwingNanos = 0L;
        lastSwingNanos = 0L;
        leftBufferUntil = 0L;
        rightBufferUntil = 0L;
        lastMousePressNanos = 0L;
        hitMarkerNanos = 0L;
        hitMarkerKill = false;
        ENTITY_SWINGS.clear();
        TRAILS.clear();
    }

    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
    public static final class ForgeEvents {
        private ForgeEvents() {}

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public static void onMouseButton(InputEvent.MouseButton.Pre event) {
            if (event.getAction() != GLFW.GLFW_PRESS) return;
            Minecraft mc = Minecraft.getInstance();
            LocalPlayer player = mc.player;
            if (player == null || mc.screen != null || !mc.isWindowActive()) return;
            if (!DeadpoolKatana.canUseCombo(player) || !DeadpoolKatana.isHoldingAny(player)) return;

            var attackKey = mc.options.keyAttack.getKey();
            var useKey = mc.options.keyUse.getKey();
            boolean isLeft = attackKey.getType() == InputConstants.Type.MOUSE
                && event.getButton() == attackKey.getValue();
            boolean isRight = useKey.getType() == InputConstants.Type.MOUSE
                && event.getButton() == useKey.getValue();
            if (!isLeft && !isRight) return;

            int hand = resolveForPlayer(player, isLeft);
            if (hand == DeadpoolKatanaFeel.HAND_NONE) return;
            // 不取消 MouseButton.Pre，保留原版按键按住状态供长按连斩，由 InteractionKeyMappingTriggered 拦截原版挥手/交互。
            lastMousePressNanos = System.nanoTime();
            requestSlash(player, hand == DeadpoolKatanaFeel.HAND_RIGHT);
        }

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public static void onInteraction(InputEvent.InteractionKeyMappingTriggered event) {
            Minecraft mc = Minecraft.getInstance();
            LocalPlayer player = mc.player;
            if (player == null || mc.screen != null || !mc.isWindowActive()) return;
            if (!DeadpoolKatana.canUseCombo(player) || !DeadpoolKatana.isHoldingAny(player)) return;

            if (event.isAttack()) {
                int hand = resolveForPlayer(player, true);
                if (hand != DeadpoolKatanaFeel.HAND_NONE) {
                    event.setSwingHand(false);
                    event.setCanceled(true);
                    if (System.nanoTime() - lastMousePressNanos > 70_000_000L) {
                        requestSlash(player, hand == DeadpoolKatanaFeel.HAND_RIGHT);
                    }
                }
            } else if (event.isUseItem()) {
                int hand = resolveForPlayer(player, false);
                if (hand != DeadpoolKatanaFeel.HAND_NONE) {
                    event.setSwingHand(false);
                    event.setCanceled(true);
                    if (System.nanoTime() - lastMousePressNanos > 70_000_000L) {
                        requestSlash(player, hand == DeadpoolKatanaFeel.HAND_RIGHT);
                    }
                }
            }
        }

        @SubscribeEvent
        public static void onClientTick(TickEvent.ClientTickEvent event) {
            if (event.phase != TickEvent.Phase.END) return;
            Minecraft mc = Minecraft.getInstance();
            LocalPlayer player = mc.player;
            if (player == null || mc.level == null) {
                resetState();
                return;
            }
            boolean holding = DeadpoolKatana.canUseCombo(player) && DeadpoolKatana.isHoldingAny(player);
            int curSlot = player.getInventory().selected;
            if (holding && (!wasHolding || curSlot != lastSlot)) {
                leftBufferUntil = 0L;
                rightBufferUntil = 0L;
                sustainedFatigue = 0;
                MOTION.triggerEquip();
            } else if (!holding && wasHolding) {
                leftBufferUntil = 0L;
                rightBufferUntil = 0L;
                sustainedFatigue = 0;
            }
            wasHolding = holding;
            lastSlot = curSlot;

            if (leftCooldown > 0) leftCooldown--;
            if (rightCooldown > 0) rightCooldown--;
            if (anyCooldown > 0) anyCooldown--;

            if (holding && mc.screen == null && mc.isWindowActive()) {
                long now = System.nanoTime();
                // 支持按住鼠标左键/右键连续挥砍，同时消费点按缓冲队列。
                boolean wantLeftClick = mc.options.keyAttack.isDown();
                boolean wantRightClick = mc.options.keyUse.isDown();
                if (wantLeftClick) {
                    int h = resolveForPlayer(player, true);
                    if (h == DeadpoolKatanaFeel.HAND_LEFT && leftCooldown == 0 && anyCooldown == 0) {
                        executeSlash(player, false);
                    } else if (h == DeadpoolKatanaFeel.HAND_RIGHT && rightCooldown == 0 && anyCooldown == 0) {
                        executeSlash(player, true);
                    }
                }
                if (wantRightClick) {
                    int h = resolveForPlayer(player, false);
                    if (h == DeadpoolKatanaFeel.HAND_RIGHT && rightCooldown == 0 && anyCooldown == 0) {
                        executeSlash(player, true);
                    } else if (h == DeadpoolKatanaFeel.HAND_LEFT && leftCooldown == 0 && anyCooldown == 0) {
                        executeSlash(player, false);
                    }
                }
                if (anyCooldown == 0) {
                    if (leftCooldown == 0 && leftBufferUntil > 0L) {
                        if (now <= leftBufferUntil) executeSlash(player, false);
                        else leftBufferUntil = 0L;
                    } else if (rightCooldown == 0 && rightBufferUntil > 0L) {
                        if (now <= rightBufferUntil) executeSlash(player, true);
                        else rightBufferUntil = 0L;
                    }
                }
            }

            // 清理过期刀光和远端玩家挥砍记录
            long now = System.nanoTime();
            TRAILS.removeIf(t -> WeaponMotion.ticksSince(t.startNanos, now) >= DeadpoolKatanaFeel.TRAIL_DURATION_TICKS);
            if ((player.tickCount & 31) == 0 && ENTITY_SWINGS.size() > 16) {
                Iterator<Map.Entry<Integer, EntitySwingState>> it = ENTITY_SWINGS.entrySet().iterator();
                while (it.hasNext()) {
                    var e = it.next();
                    if (e.getKey() == player.getId()) continue;
                    EntitySwingState st = e.getValue();
                    boolean lOld = WeaponMotion.ticksSince(st.leftNanos, now) > 40.0 || st.leftNanos == 0L;
                    boolean rOld = WeaponMotion.ticksSince(st.rightNanos, now) > 40.0 || st.rightNanos == 0L;
                    if (lOld && rOld) it.remove();
                }
            }
        }

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public static void onRenderHand(RenderHandEvent event) {
            Minecraft mc = Minecraft.getInstance();
            LocalPlayer player = mc.player;
            if (player == null || mc.getCameraEntity() != player) return;
            if (mc.options.getCameraType() != CameraType.FIRST_PERSON) return;
            if (!DeadpoolKatana.canUseCombo(player)) return;

            EquipmentSlot slot = event.getHand() == InteractionHand.MAIN_HAND
                ? EquipmentSlot.MAINHAND : EquipmentSlot.OFFHAND;
            ItemStack stack = player.getItemBySlot(slot);
            if (!DeadpoolKatana.isKatana(stack)) return;

            boolean mainRight = player.getMainArm() == HumanoidArm.RIGHT;
            boolean physicalRight = (event.getHand() == InteractionHand.MAIN_HAND) == mainRight;
            if (DeadpoolDamageRenderer.isArmSevered(player, physicalRight)) {
                event.setCanceled(true);
                return;
            }
            event.setCanceled(true);

            MOTION.stepFrame(player, true, false, 16.0F, 14.0F);
            long now = System.nanoTime();
            double swingAge = WeaponMotion.ticksSince(physicalRight ? rightSwingNanos : leftSwingNanos, now);
            int combo = physicalRight ? rightCombo : leftCombo;
            boolean dual = DeadpoolKatana.isDualWielding(player);
            float phaseOff = physicalRight ? 0.0F : 1.85F;

            DeadpoolKatanaViewmodel.Pose p = DeadpoolKatanaViewmodel.sample(
                dual, swingAge, combo, MOTION.walkPhase(), MOTION.walkAmount(),
                MOTION.swayYaw(), MOTION.swayPitch(), WeaponMotion.timeSeconds(now), phaseOff);

            float side = physicalRight ? 1.0F : -1.0F;
            float drop = MOTION.equipDrop();
            PoseStack pose = event.getPoseStack();
            pose.pushPose();
            pose.translate(p.tx() * side, p.ty() - 0.16F * drop, p.tz());
            pose.mulPose(Axis.YP.rotationDegrees(p.ry() * side));
            pose.mulPose(Axis.XP.rotationDegrees(p.rx() - 22.0F * drop));
            pose.mulPose(Axis.ZP.rotationDegrees((p.rz() - 12.0F * drop) * side));
            // 将刀刃（+X）旋转朝向屏幕前方（-Z），握把中心对齐手掌支点。
            pose.mulPose(Axis.YP.rotationDegrees(90.0F));
            pose.scale(VIEWMODEL_SCALE, VIEWMODEL_SCALE, VIEWMODEL_SCALE);
            pose.translate(0.0F, -DeadpoolKatanaModel.GRIP_Y, 0.0F);
            DeadpoolKatanaModel.render(pose, event.getMultiBufferSource(),
                event.getPackedLight(), OverlayTexture.NO_OVERLAY, stack, false);
            pose.popPose();
        }

        @SubscribeEvent
        public static void onCameraAngles(ViewportEvent.ComputeCameraAngles event) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.getCameraEntity() != mc.player) return;
            if (mc.options.getCameraType() != CameraType.FIRST_PERSON) return;
            if (!DeadpoolKatana.canUseCombo(mc.player) || !DeadpoolKatana.isHoldingAny(mc.player)) return;
            double age = WeaponMotion.ticksSince(lastSwingNanos, System.nanoTime());
            float roll = DeadpoolKatanaFeel.cameraRollCurve(age);
            if (roll <= 0.001F) return;
            float dir = lastSwingRight ? -1.0F : 1.0F;
            event.setRoll(event.getRoll() + dir * 1.45F * roll);
        }

        @SubscribeEvent
        public static void onRenderWorld(RenderLevelStageEvent event) {
            if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
            if (TRAILS.isEmpty() || ShaderCompat.shadowPass()) return;
            Minecraft mc = Minecraft.getInstance();
            if (mc.level == null) return;

            long now = System.nanoTime();
            Vec3 cam = event.getCamera().getPosition();
            PoseStack pose = event.getPoseStack();
            MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
            VertexConsumer vc = buffers.getBuffer(RenderType.entityTranslucent(WHITE_TEX));

            pose.pushPose();
            pose.translate(-cam.x, -cam.y, -cam.z);
            Matrix4f m4 = pose.last().pose();
            Matrix3f m3 = pose.last().normal();

            for (SlashTrail trail : TRAILS) {
                double age = WeaponMotion.ticksSince(trail.startNanos, now);
                if (age < 0.0 || age >= DeadpoolKatanaFeel.TRAIL_DURATION_TICKS) continue;
                renderSlashRibbon(vc, m4, m3, trail, (float) (age / DeadpoolKatanaFeel.TRAIL_DURATION_TICKS));
            }
            pose.popPose();
            buffers.endBatch(RenderType.entityTranslucent(WHITE_TEX));
        }

        @SubscribeEvent
        public static void onRenderHud(RenderGuiOverlayEvent.Post event) {
            if (event.getOverlay() != VanillaGuiOverlay.CROSSHAIR.type()) return;
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.options.hideGui) return;
            if (!DeadpoolKatana.canUseCombo(mc.player) || !DeadpoolKatana.isHoldingAny(mc.player)) return;
            double age = WeaponMotion.ticksSince(hitMarkerNanos, System.nanoTime());
            if (age >= 0.0 && age < 8.0) {
                WeaponHud.drawHitMarker(event.getGuiGraphics(), age, hitMarkerKill, false, 6);
            }
        }

        @SubscribeEvent
        public static void onLevelUnload(LevelEvent.Unload event) {
            resetState();
        }
    }

    /** 绘制一道银白刃锋 + 死侍绯红内缘的 3D 弯月刀光弧带。 */
    private static void renderSlashRibbon(VertexConsumer vc, Matrix4f m4, Matrix3f m3,
                                          SlashTrail t, float progress) {
        float fade = (1.0F - progress) * (1.0F - progress);
        int alphaOuter = Math.round(225.0F * fade);
        int alphaInner = Math.round(135.0F * fade);
        if (alphaOuter < 8) return;

        float side = t.physicalRight ? 1.0F : -1.0F;
        int step = DeadpoolKatanaFeel.clampCombo(t.comboStep);
        // 根据左右手与连招段数确定刀光平面倾角与起止弧度。
        float tiltDeg = step == 0 ? 34.0F * side : (step == 1 ? -38.0F * side : 6.0F * side);
        float tiltRad = (float) Math.toRadians(tiltDeg);
        Vec3 planeRight = t.right.scale(Mth.cos(tiltRad)).add(t.up.scale(Mth.sin(tiltRad)));
        Vec3 planeNormal = t.forward.cross(planeRight).normalize();

        boolean reverseSweep = (step == 1) ^ (!t.physicalRight);
        float startDeg = reverseSweep ? -66.0F : 66.0F;
        float endDeg = reverseSweep ? 66.0F : -66.0F;
        // 刀光前沿随时间快速划过，尾迹淡出
        float headT = Math.min(1.0F, progress * 2.2F);
        float tailT = Math.max(0.0F, progress - 0.18F) * 0.65F;
        if (headT <= tailT + 0.02F) return;

        float outerR = step == 2 ? 2.15F : 1.88F;
        float maxWidth = step == 2 ? 0.34F : 0.26F;
        int segs = 12;

        for (int i = 0; i < segs; i++) {
            float f0 = Mth.lerp((float) i / segs, tailT, headT);
            float f1 = Mth.lerp((float) (i + 1) / segs, tailT, headT);
            float a0 = (float) Math.toRadians(Mth.lerp(f0, startDeg, endDeg));
            float a1 = (float) Math.toRadians(Mth.lerp(f1, startDeg, endDeg));

            float w0 = maxWidth * Mth.sin(f0 * Mth.PI);
            float w1 = maxWidth * Mth.sin(f1 * Mth.PI);
            float segFade0 = Mth.clamp((f0 - tailT) / Math.max(0.01F, headT - tailT), 0.15F, 1.0F);
            float segFade1 = Mth.clamp((f1 - tailT) / Math.max(0.01F, headT - tailT), 0.15F, 1.0F);

            Vec3 d0 = t.forward.scale(Mth.cos(a0)).add(planeRight.scale(Mth.sin(a0)));
            Vec3 d1 = t.forward.scale(Mth.cos(a1)).add(planeRight.scale(Mth.sin(a1)));

            Vec3 o0 = t.origin.add(d0.scale(outerR));
            Vec3 i0 = t.origin.add(d0.scale(outerR - w0));
            Vec3 o1 = t.origin.add(d1.scale(outerR));
            Vec3 i1 = t.origin.add(d1.scale(outerR - w1));

            int ao0 = Math.round(alphaOuter * segFade0);
            int ao1 = Math.round(alphaOuter * segFade1);
            int ai0 = Math.round(alphaInner * segFade0);
            int ai1 = Math.round(alphaInner * segFade1);

            // 双面绘制，保证任意视角都能看见锐利银白锋刃 + 绯红残影内缘。
            emitRibbonQuad(vc, m4, m3, o0, o1, i1, i0, ao0, ao1, ai1, ai0, planeNormal);
            emitRibbonQuad(vc, m4, m3, i0, i1, o1, o0, ai0, ai1, ao1, ao0, planeNormal.scale(-1.0));
        }
    }

    private static void emitRibbonQuad(VertexConsumer vc, Matrix4f m4, Matrix3f m3,
                                       Vec3 p0, Vec3 p1, Vec3 p2, Vec3 p3,
                                       int a0, int a1, int a2, int a3, Vec3 n) {
        // p0/p1 与 p2/p3 对应外锋（银白）与内缘（绯红）
        boolean p0Outer = a0 >= a3;
        int r0 = p0Outer ? 245 : 205, g0 = p0Outer ? 248 : 28, b0 = p0Outer ? 255 : 36;
        int r2 = p0Outer ? 205 : 245, g2 = p0Outer ? 28 : 248, b2 = p0Outer ? 36 : 255;
        float nx = (float) n.x, ny = (float) n.y, nz = (float) n.z;

        vc.vertex(m4, (float) p0.x, (float) p0.y, (float) p0.z).color(r0, g0, b0, a0).uv(0.0F, 0.0F)
            .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LightTexture.FULL_BRIGHT).normal(m3, nx, ny, nz).endVertex();
        vc.vertex(m4, (float) p1.x, (float) p1.y, (float) p1.z).color(r0, g0, b0, a1).uv(1.0F, 0.0F)
            .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LightTexture.FULL_BRIGHT).normal(m3, nx, ny, nz).endVertex();
        vc.vertex(m4, (float) p2.x, (float) p2.y, (float) p2.z).color(r2, g2, b2, a2).uv(1.0F, 1.0F)
            .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LightTexture.FULL_BRIGHT).normal(m3, nx, ny, nz).endVertex();
        vc.vertex(m4, (float) p3.x, (float) p3.y, (float) p3.z).color(r2, g2, b2, a3).uv(0.0F, 1.0F)
            .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LightTexture.FULL_BRIGHT).normal(m3, nx, ny, nz).endVertex();
    }

    /** 物品栏、掉落、展示框/死侍背架（FIXED）与第三人称手持的自定义 3D 模型渲染。 */
    public static IClientItemExtensions extension() {
        return new IClientItemExtensions() {
            @Override
            public BlockEntityWithoutLevelRenderer getCustomRenderer() {
                if (renderer == null) {
                    Minecraft mc = Minecraft.getInstance();
                    renderer = new BlockEntityWithoutLevelRenderer(mc.getBlockEntityRenderDispatcher(), mc.getEntityModels()) {
                        @Override
                        public void renderByItem(ItemStack stack, ItemDisplayContext ctx, PoseStack pose,
                                                 MultiBufferSource buffers, int light, int overlay) {
                            pose.pushPose();
                            if (ctx == ItemDisplayContext.GUI) {
                                // 居中斜置（柄在左下、刀尖在右上），完整贴合 16×16 格子且不越界偏移。
                                pose.translate(0.5, 0.5, 0.5);
                                pose.mulPose(Axis.ZP.rotationDegrees(-45.0F));
                                pose.mulPose(Axis.YP.rotationDegrees(18.0F));
                                pose.mulPose(Axis.XP.rotationDegrees(8.0F));
                                pose.scale(0.76F, 0.76F, 0.76F);
                                pose.translate(0.0F, -DeadpoolKatanaModel.CENTER_Y, 0.0F);
                            } else if (ctx == ItemDisplayContext.FIXED) {
                                // 展示框与死侍背部武器架：居中直立，背负时刀柄探出双肩、刀身呈 X 交叉。
                                pose.translate(0.5, 0.5, 0.5);
                                pose.scale(0.95F, 0.95F, 0.95F);
                                pose.translate(0.0F, -DeadpoolKatanaModel.CENTER_Y, 0.0F);
                            } else if (ctx == ItemDisplayContext.GROUND) {
                                pose.translate(0.5, 0.5, 0.5);
                                pose.mulPose(Axis.ZP.rotationDegrees(-35.0F));
                                pose.scale(0.68F, 0.68F, 0.68F);
                                pose.translate(0.0F, -DeadpoolKatanaModel.CENTER_Y, 0.0F);
                            } else if (ctx == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND
                                || ctx == ItemDisplayContext.THIRD_PERSON_LEFT_HAND) {
                                // 握把中心对齐掌心，刀刃（+X 经 Y+90° -> -Z）朝向正前方。
                                pose.translate(0.5, 0.5, 0.5);
                                pose.mulPose(Axis.XP.rotationDegrees(-10.0F));
                                pose.mulPose(Axis.YP.rotationDegrees(90.0F));
                                pose.scale(0.92F, 0.92F, 0.92F);
                                pose.translate(0.0F, -DeadpoolKatanaModel.GRIP_Y, 0.0F);
                            } else if (ctx == ItemDisplayContext.FIRST_PERSON_RIGHT_HAND
                                || ctx == ItemDisplayContext.FIRST_PERSON_LEFT_HAND) {
                                // 普通玩家（非死侍）第一人称持握：遵循原版挥手动作，刀刃朝向正前方。
                                pose.translate(0.5, 0.5, 0.5);
                                pose.mulPose(Axis.XP.rotationDegrees(-12.0F));
                                pose.mulPose(Axis.YP.rotationDegrees(90.0F));
                                pose.scale(0.75F, 0.75F, 0.75F);
                                pose.translate(0.0F, -DeadpoolKatanaModel.GRIP_Y, 0.0F);
                            } else {
                                // 其余上下文兜底（如头戴或第三方展示）。
                                pose.translate(0.5, 0.5, 0.5);
                                pose.mulPose(Axis.YP.rotationDegrees(90.0F));
                                pose.scale(0.75F, 0.75F, 0.75F);
                                pose.translate(0.0F, -DeadpoolKatanaModel.GRIP_Y, 0.0F);
                            }
                            DeadpoolKatanaModel.render(pose, buffers, light, overlay, stack, ctx == ItemDisplayContext.GUI);
                            pose.popPose();
                        }
                    };
                }
                return renderer;
            }
        };
    }
}
