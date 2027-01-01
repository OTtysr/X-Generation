package dev.xgeneration.deadpool.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.math.Axis;
import dev.xgeneration.XGeneration;
import dev.xgeneration.deadpool.Deadpool;
import dev.xgeneration.deadpool.DeadpoolLimbDamage;
import dev.xgeneration.deadpool.DeadpoolNet;
import java.util.Arrays;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Pose;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.MovementInputUpdateEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.power.ability.AbilityUtil;
import org.lwjgl.glfw.GLFW;

/**
 * 死侍纸娃娃 HUD 与一技能定向快修交互。
 *
 * <p>常态在左上角渲染基岩版式六肢体纸娃娃，各部位按剩余生命值染红；
 * 按住死侍一技能时，纸娃娃平滑放大并移动至屏幕中央，同时解锁鼠标指针供玩家悬停选择具体部位，
 * 松开一技能或点击左键即可触发该部位进入快速恢复状态，随后回归左上角并恢复视角控制。
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class DeadpoolClient {
    private static final float[] HP = new float[Deadpool.Limb.values().length];
    private static int fastHealLimb = -1;
    private static int localDownedState = Deadpool.DOWNED_NONE;
    private static boolean selectorActive;
    private static boolean consumedUntilRelease;
    private static boolean mouseReleasedBySelector;
    private static float springPos;
    private static float springVel;
    private static long lastFrameNanos;
    private static Deadpool.Limb hoveredLimb;
    private static ResourceLocation cachedSkin;
    private static RenderType cachedDollType;
    private static RenderType cachedOutlineType;

    static {
        Arrays.fill(HP, Deadpool.MAX_LIMB_HP);
    }

    private DeadpoolClient() {}

    /** 接收服务端同步的某实体六肢体生命值、当前快速恢复部位索引、自愈能量与趴地复苏状态。 */
    public static void accept(int entityId, float[] hp, int activeFastHealLimb, float energy, int downedState) {
        DeadpoolDamageRenderer.accept(entityId, hp, activeFastHealLimb, downedState);
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.player.getId() != entityId) return;
        for (int i = 0; i < HP.length && i < hp.length; i++) HP[i] = hp[i];
        fastHealLimb = activeFastHealLimb >= 0 && activeFastHealLimb < HP.length ? activeFastHealLimb : -1;
        localDownedState = (downedState == Deadpool.DOWNED_HEALING || downedState == Deadpool.DOWNED_RECHARGING)
            ? downedState : Deadpool.DOWNED_NONE;
        if (localDownedState != Deadpool.DOWNED_NONE) {
            mc.player.setForcedPose(Pose.SWIMMING);
        } else if (mc.player.getForcedPose() == Pose.SWIMMING) {
            mc.player.setForcedPose(null);
        }
        DeadpoolEnergyHud.accept(entityId, energy, fastHealLimb >= 0, localDownedState);
    }

    /** 兼容旧签名（如离线测试）。 */
    public static void accept(int entityId, float[] hp, int activeFastHealLimb) {
        accept(entityId, hp, activeFastHealLimb, Deadpool.MAX_ENERGY, Deadpool.DOWNED_NONE);
    }

    /** 本地玩家当前是否处于死侍濒死趴地复苏状态。 */
    public static boolean isLocalDowned() {
        return localDownedState != Deadpool.DOWNED_NONE;
    }

    /** 供自动化 QA 读取指定肢体的客户端同步生命值。 */
    public static float qaHp(int index) {
        return HP[index];
    }

    /** 供自动化 QA 或测试读取当前同步的快速恢复肢体索引（无目标时为 {@code -1}）。 */
    public static int qaFastHealLimb() {
        return fastHealLimb;
    }

    /**
     * 根据屏幕 GUI 坐标与纸娃娃布局参数判定鼠标当前悬停的肢体部位。
     *
     * <p>布局坐标系与 {@link PlayerModel} 正面朝向一致：
     * 画面左侧对应角色右臂与右腿（{@code nx < 0}），画面右侧对应角色左臂与左腿（{@code nx > 0}）。
     *
     * @param mouseX  鼠标在 GUI 坐标系中的横坐标
     * @param mouseY  鼠标在 GUI 坐标系中的纵坐标
     * @param centerX 纸娃娃水平中心横坐标
     * @param topY    纸娃娃头顶纵坐标
     * @param scale   纸娃娃缩放系数（总高度为 {@code 2.0F * scale}）
     * @return 命中的肢体；鼠标不在任何部位区域内时返回 {@code null}
     */
    public static Deadpool.Limb pickLimb(double mouseX, double mouseY, float centerX, float topY, float scale) {
        if (scale <= 0.0F) return null;
        double nx = (mouseX - centerX) / scale;
        double ny = (mouseY - topY) / scale;
        if (ny < -0.04 || ny > 2.04) return null;
        if (ny <= 0.50) {
            return Math.abs(nx) <= 0.28 ? Deadpool.Limb.HEAD : null;
        }
        if (ny <= 1.25) {
            if (Math.abs(nx) <= 0.25) return Deadpool.Limb.TORSO;
            if (nx < -0.25 && nx >= -0.56) return Deadpool.Limb.RIGHT_ARM;
            if (nx > 0.25 && nx <= 0.56) return Deadpool.Limb.LEFT_ARM;
            return null;
        }
        if (nx >= -0.30 && nx < 0.0) return Deadpool.Limb.RIGHT_LEG;
        if (nx >= 0.0 && nx <= 0.30) return Deadpool.Limb.LEFT_LEG;
        return null;
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        Arrays.fill(HP, Deadpool.MAX_LIMB_HP);
        fastHealLimb = -1;
        localDownedState = Deadpool.DOWNED_NONE;
        selectorActive = false;
        consumedUntilRelease = false;
        mouseReleasedBySelector = false;
        springPos = 0.0F;
        springVel = 0.0F;
        lastFrameNanos = 0L;
        hoveredLimb = null;
        DeadpoolDamageRenderer.reset();
        DeadpoolEnergyHud.clear();
    }

    @SubscribeEvent
    public static void onScreenOpening(ScreenEvent.Opening event) {
        if (!selectorActive && !mouseReleasedBySelector) return;
        // 玩家打开菜单/背包/聊天界面时直接退出选区，不抢夺新界面的鼠标锁定权。
        selectorActive = false;
        consumedUntilRelease = false;
        mouseReleasedBySelector = false;
        hoveredLimb = null;
    }

    @SubscribeEvent
    public static void clientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        DeadpoolDamageRenderer.tick(0.05F);
        Minecraft mc = Minecraft.getInstance();
        var player = mc.player;
        if (player != null && (!Deadpool.usesLimbRecovery(player) || !player.isAlive())) {
            if (localDownedState != Deadpool.DOWNED_NONE) {
                localDownedState = Deadpool.DOWNED_NONE;
                if (player.getForcedPose() == Pose.SWIMMING) player.setForcedPose(null);
            }
        } else if (player != null && localDownedState != Deadpool.DOWNED_NONE) {
            player.setForcedPose(Pose.SWIMMING);
        }
        boolean canInteract = player != null && mc.level != null && player.isAlive()
            && !player.isSpectator() && mc.screen == null && mc.isWindowActive()
            && !mc.options.hideGui && Deadpool.canLoseLimbs(player) && localDownedState == Deadpool.DOWNED_NONE;

        if (!canInteract) {
            if (selectorActive || mouseReleasedBySelector) {
                closeSelector(mc, mc.screen == null && mc.isWindowActive());
            }
            consumedUntilRelease = false;
            hoveredLimb = null;
            return;
        }

        boolean holding = AbilityUtil.isEnabled(player, Deadpool.ID, Deadpool.FAST_HEAL_ABILITY);
        if (!holding) {
            consumedUntilRelease = false;
        }

        if (holding && !selectorActive && !consumedUntilRelease) {
            selectorActive = true;
            if (mc.mouseHandler.isMouseGrabbed()) {
                mc.mouseHandler.releaseMouse();
                mouseReleasedBySelector = true;
            }
        } else if (!holding && selectorActive) {
            Deadpool.Limb chosen = pickCurrentHovered(mc, springPos);
            if (chosen != null) {
                DeadpoolNet.requestFastHeal(chosen);
            }
            closeSelector(mc, true);
        }

        if (selectorActive) {
            hoveredLimb = pickCurrentHovered(mc, springPos);
        } else {
            hoveredLimb = null;
        }
    }

    /** 死侍濒死趴地复苏期间锁定移动与跳跃，使其老实趴在原地等待能量回满血条。 */
    @SubscribeEvent
    public static void onMovementInput(MovementInputUpdateEvent event) {
        if (localDownedState == Deadpool.DOWNED_NONE) return;
        var player = event.getEntity();
        if (player == null || !Deadpool.usesLimbRecovery(player)) return;
        var in = event.getInput();
        in.forwardImpulse = 0.0F;
        in.leftImpulse = 0.0F;
        in.up = false;
        in.down = false;
        in.left = false;
        in.right = false;
        in.jumping = false;
        in.shiftKeyDown = false;
    }

    /** 趴地复苏期间禁用攻击与物品使用。 */
    @SubscribeEvent
    public static void onInteractionWhileDowned(InputEvent.InteractionKeyMappingTriggered event) {
        if (localDownedState == Deadpool.DOWNED_NONE) return;
        var player = Minecraft.getInstance().player;
        if (player == null || !Deadpool.usesLimbRecovery(player)) return;
        event.setCanceled(true);
        event.setSwingHand(false);
    }

    @SubscribeEvent
    public static void onMouseButton(InputEvent.MouseButton.Pre event) {
        if (!selectorActive || event.getButton() != GLFW.GLFW_MOUSE_BUTTON_LEFT) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.screen != null || !Deadpool.usesLimbRecovery(mc.player)) {
            closeSelector(mc, false);
            return;
        }
        // 选区开启期间拦截左键，避免误挥拳/破坏方块或被原版 MouseHandler 提前重新锁定鼠标。
        event.setCanceled(true);
        if (event.getAction() != GLFW.GLFW_PRESS) return;
        Deadpool.Limb chosen = pickCurrentHovered(mc, springPos);
        if (chosen != null) {
            DeadpoolNet.requestFastHeal(chosen);
            consumedUntilRelease = true;
            closeSelector(mc, true);
        }
    }

    private static void closeSelector(Minecraft mc, boolean restoreGrab) {
        selectorActive = false;
        hoveredLimb = null;
        if (mouseReleasedBySelector) {
            mouseReleasedBySelector = false;
            if (restoreGrab && mc.screen == null && mc.isWindowActive()) {
                mc.mouseHandler.grabMouse();
            }
        }
    }

    /** 死侍、金刚狼与剑齿虎均使用六肢体损伤系统，统一隐藏原版生命值（红心）显示。 */
    @SubscribeEvent
    public static void hideHealth(RenderGuiOverlayEvent.Pre event) {
        if (event.getOverlay() != VanillaGuiOverlay.PLAYER_HEALTH.type()) return;
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        if (Deadpool.usesLimbDamage(mc.player)) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void render(RenderGuiOverlayEvent.Post event) {
        if (event.getOverlay() != VanillaGuiOverlay.HOTBAR.type()) return;
        var mc = Minecraft.getInstance();
        var player = mc.player;
        if (player == null || mc.level == null || !player.isAlive() || player.isSpectator()
                || mc.options.hideGui || mc.options.renderDebug || mc.screen != null) return;
        if (!Deadpool.canLoseLimbs(player)) return;
        if (!(mc.getEntityRenderDispatcher().getRenderer(player) instanceof PlayerRenderer renderer)) return;

        float partialTick = mc.getFrameTime();
        advanceSpring();
        float ease = Mth.clamp(springPos, 0.0F, 1.0F);
        DollLayout layout = computeLayout(mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight(), springPos);
        Deadpool.Limb hovered = selectorActive ? pickCurrentHovered(mc, springPos) : null;
        hoveredLimb = hovered;

        GuiGraphics g = event.getGuiGraphics();
        if (ease > 0.01F) {
            int backdropAlpha = Mth.clamp(Math.round(ease * 92.0F), 0, 92);
            int panelHalfW = Math.round(layout.scale * 0.85F);
            int panelTop = Math.round(layout.topY - 12.0F);
            int panelBottom = Math.round(layout.topY + layout.scale * 2.0F + 28.0F);
            int cx = Math.round(layout.centerX);
            g.fill(cx - panelHalfW, panelTop, cx + panelHalfW, panelBottom, backdropAlpha << 24);
        }

        PlayerModel<AbstractClientPlayer> model = renderer.getModel();
        var buffers = mc.renderBuffers().bufferSource();

        // 1. 常态跟随玩家实时姿态，居中选区时平滑摆正并放缓摆臂，使六肢体视觉与选区一一对应。
        float bodyYaw = Mth.rotLerp(partialTick, player.yBodyRotO, player.yBodyRot);
        float headYaw = Mth.rotLerp(partialTick, player.yHeadRotO, player.yHeadRot);
        float netHeadYaw = Mth.clamp(Mth.wrapDegrees(headYaw - bodyYaw), -45.0F, 45.0F) * (1.0F - ease);
        float headPitch = Mth.clamp(Mth.lerp(partialTick, player.xRotO, player.getXRot()), -35.0F, 35.0F) * (1.0F - ease);
        float ageInTicks = player.tickCount + partialTick;
        float limbSwing = player.walkAnimation.position(partialTick);
        float limbSwingAmount = player.walkAnimation.speed(partialTick) * (1.0F - ease);
        model.riding = ease < 0.5F && player.isPassenger();
        model.crouching = ease < 0.5F && player.isCrouching();
        model.attackTime = player.getAttackAnim(partialTick) * (1.0F - ease);
        model.young = false;
        model.setupAnim(player, limbSwing, limbSwingAmount, ageInTicks, netHeadYaw, headPitch);

        // 2. 渲染六肢体纸娃娃，按血量染红，并对悬停部位与快速恢复中部位给出独立高亮描边。
        g.flush();
        PoseStack pose = g.pose();
        pose.pushPose();
        // 模型本地坐标：+Y 朝下、正面朝 -Z；因此只需翻转 Z 轴，不需要翻转 Y 轴。
        pose.translate(layout.centerX, layout.topY + layout.scale * 2.0F, 0.0F);
        pose.scale(layout.scale, layout.scale, -layout.scale);
        float yawDegrees = Mth.lerp(ease, -18.0F, 0.0F);
        float healPulse = 0.5F + 0.5F * Mth.sin(ageInTicks * 0.45F);

        RenderType dollType = dollType(player.getSkinTextureLocation());
        // 死侍战衣会隐藏被覆盖的第一层皮肤；纸娃娃渲染期间临时打开六肢体可见性。
        boolean headVis = model.head.visible, bodyVis = model.body.visible;
        boolean rArmVis = model.rightArm.visible, lArmVis = model.leftArm.visible;
        boolean rLegVis = model.rightLeg.visible, lLegVis = model.leftLeg.visible;
        model.head.visible = true; model.body.visible = true;
        model.rightArm.visible = true; model.leftArm.visible = true;
        model.rightLeg.visible = true; model.leftLeg.visible = true;
        float timeSec = ageInTicks * 0.05F;
        try {
            renderLimbWithOutline(pose, buffers, dollType, player, model.rightLeg, Deadpool.Limb.RIGHT_LEG,
                layout.scale, yawDegrees, hovered == Deadpool.Limb.RIGHT_LEG, healPulse, partialTick, timeSec);
            renderLimbWithOutline(pose, buffers, dollType, player, model.leftLeg, Deadpool.Limb.LEFT_LEG,
                layout.scale, yawDegrees, hovered == Deadpool.Limb.LEFT_LEG, healPulse, partialTick, timeSec);
            renderLimbWithOutline(pose, buffers, dollType, player, model.body, Deadpool.Limb.TORSO,
                layout.scale, yawDegrees, hovered == Deadpool.Limb.TORSO, healPulse, partialTick, timeSec);
            renderLimbWithOutline(pose, buffers, dollType, player, model.rightArm, Deadpool.Limb.RIGHT_ARM,
                layout.scale, yawDegrees, hovered == Deadpool.Limb.RIGHT_ARM, healPulse, partialTick, timeSec);
            renderLimbWithOutline(pose, buffers, dollType, player, model.leftArm, Deadpool.Limb.LEFT_ARM,
                layout.scale, yawDegrees, hovered == Deadpool.Limb.LEFT_ARM, healPulse, partialTick, timeSec);
            renderLimbWithOutline(pose, buffers, dollType, player, model.head, Deadpool.Limb.HEAD,
                layout.scale, yawDegrees, hovered == Deadpool.Limb.HEAD, healPulse, partialTick, timeSec);
        } finally {
            model.head.visible = headVis; model.body.visible = bodyVis;
            model.rightArm.visible = rArmVis; model.leftArm.visible = lArmVis;
            model.rightLeg.visible = rLegVis; model.leftLeg.visible = lLegVis;
        }

        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
        buffers.endBatch();
        pose.popPose();
        g.flush();

        if (selectorActive && ease > 0.35F) {
            renderSelectorHint(g, mc, layout, hovered);
        }
    }

    private static void renderSelectorHint(GuiGraphics g, Minecraft mc, DollLayout layout, Deadpool.Limb hovered) {
        Component label;
        int textColor;
        if (hovered != null) {
            Component limbName = Component.translatable(hovered.translationKey());
            boolean injured = HP[hovered.ordinal()] < hovered.max();
            label = Component.translatable(
                injured ? "hud.xgeneration.deadpool.select_confirm" : "hud.xgeneration.deadpool.select_full",
                limbName);
            textColor = injured ? 0xFFFDE68A : 0xFFCBD5E1;
        } else {
            label = Component.translatable("hud.xgeneration.deadpool.select_prompt");
            textColor = 0xFFE2E8F0;
        }
        int textWidth = mc.font.width(label);
        int cx = Math.round(layout.centerX);
        int textY = Math.round(layout.topY + layout.scale * 2.0F + 10.0F);
        int padX = 6;
        g.fill(cx - textWidth / 2 - padX, textY - 3, cx + textWidth / 2 + padX, textY + 11, 0xA8111318);
        g.drawCenteredString(mc.font, label, cx, textY, textColor);
    }

    private static Deadpool.Limb pickCurrentHovered(Minecraft mc, float progress) {
        int guiW = mc.getWindow().getGuiScaledWidth();
        int guiH = mc.getWindow().getGuiScaledHeight();
        int screenW = Math.max(1, mc.getWindow().getScreenWidth());
        int screenH = Math.max(1, mc.getWindow().getScreenHeight());
        double mouseX = mc.mouseHandler.xpos() * guiW / screenW;
        double mouseY = mc.mouseHandler.ypos() * guiH / screenH;
        DollLayout layout = computeLayout(guiW, guiH, progress);
        return pickLimb(mouseX, mouseY, layout.centerX, layout.topY, layout.scale);
    }

    /**
     * 弹簧动画单步状态：保存当前归一化进度与瞬时速度，确保帧率无关且中途折返连续无跳变。
     *
     * @param position 当前归一化进度（常态 {@code 0.0F}，居中 {@code 1.0F}）
     * @param velocity 当前瞬时速度
     */
    public record SpringState(float position, float velocity) {}

    /**
     * 按真实帧间隔推进二阶弹簧缓动曲线：展开时微欠阻尼柔和落位，收回时临界阻尼干脆归位。
     *
     * @param position 当前进度
     * @param velocity 当前速度
     * @param target   目标进度（{@code 1.0F} 表示移至屏幕中央，{@code 0.0F} 表示回归左上角）
     * @param dtSec    本帧时间间隔（秒）
     * @return 推进后的弹簧状态
     */
    public static SpringState stepSpring(float position, float velocity, float target, float dtSec) {
        float dt = Mth.clamp(dtSec, 0.0F, 0.05F);
        if (dt <= 0.0F) return new SpringState(position, velocity);
        boolean opening = target > 0.5F;
        // 展开：刚度 220 / 阻尼 24.5（微欠阻尼，快启缓停且带极轻微柔弹落位）；
        // 收回：刚度 260 / 阻尼 32.2（临界阻尼，顺滑利落归位不回弹）。
        final float stiffness = opening ? 220.0F : 260.0F;
        final float damping = opening ? 24.5F : 32.2F;
        final float maxSubstep = 0.008F;
        float pos = position;
        float vel = velocity;
        float remaining = dt;
        while (remaining > 0.0F) {
            float step = Math.min(remaining, maxSubstep);
            float acc = stiffness * (target - pos) - damping * vel;
            vel += acc * step;
            pos += vel * step;
            remaining -= step;
        }
        if (Math.abs(target - pos) < 0.0005F && Math.abs(vel) < 0.001F) {
            return new SpringState(target, 0.0F);
        }
        return new SpringState(pos, vel);
    }

    private static void advanceSpring() {
        long now = System.nanoTime();
        float dt = lastFrameNanos == 0L ? 0.016F : (now - lastFrameNanos) / 1_000_000_000.0F;
        lastFrameNanos = now;
        SpringState next = stepSpring(springPos, springVel, selectorActive ? 1.0F : 0.0F, dt);
        springPos = next.position();
        springVel = next.velocity();
    }

    /**
     * 纸娃娃当前帧的屏幕布局参数。
     *
     * @param centerX 纸娃娃水平中心横坐标
     * @param topY    纸娃娃头顶纵坐标
     * @param scale   纸娃娃缩放系数
     */
    public record DollLayout(float centerX, float topY, float scale) {}

    /**
     * 按二次贝塞尔弧线与弹簧缩放计算纸娃娃在当前进度下的位置与尺寸，
     * 使左上角与屏幕中央之间的往返呈现柔和弧线轨迹而非生硬直线。
     *
     * @param guiWidth  当前 GUI 缩放后宽度
     * @param guiHeight 当前 GUI 缩放后高度
     * @param progress  弹簧进度（常态 {@code 0.0F}，居中 {@code 1.0F}）
     * @return 当前帧的纸娃娃布局
     */
    public static DollLayout computeLayout(int guiWidth, int guiHeight, float progress) {
        final float cornerScale = 30.0F;
        final float cornerCenterX = 25.0F;
        final float cornerTopY = 8.0F;
        float centerScale = Mth.clamp(guiHeight * 0.30F, 56.0F, 92.0F);
        float targetCenterX = guiWidth * 0.5F;
        float targetTopY = guiHeight * 0.5F - centerScale;

        float u = Mth.clamp(progress, 0.0F, 1.0F);
        float inv = 1.0F - u;
        // 控制点偏左下弧弯：从左上角先柔和下沉再弧线切入屏幕中央，收回时原路丝滑弧回左上角。
        float ctrlX = Mth.lerp(0.32F, cornerCenterX, targetCenterX);
        float ctrlY = Mth.lerp(0.78F, cornerTopY, targetTopY);
        float centerX = inv * inv * cornerCenterX + 2.0F * inv * u * ctrlX + u * u * targetCenterX;
        float topY = inv * inv * cornerTopY + 2.0F * inv * u * ctrlY + u * u * targetTopY;
        float scale = Math.max(12.0F, Mth.lerp(progress, cornerScale, centerScale));
        return new DollLayout(centerX, topY, scale);
    }

    private static void applyDollAngle(PoseStack pose, float yawDegrees) {
        pose.translate(0.0F, -1.5F, 0.0F);
        pose.mulPose(Axis.YP.rotationDegrees(yawDegrees));
    }

    private static void renderLimbWithOutline(PoseStack pose, MultiBufferSource.BufferSource buffers,
                                              RenderType dollType, AbstractClientPlayer player, ModelPart part,
                                              Deadpool.Limb limb, float dollScale, float yawDegrees,
                                              boolean hovered, float healPulse, float partialTick, float timeSec) {
        boolean fastHealing = fastHealLimb == limb.ordinal();
        float visual = DeadpoolDamageRenderer.smoothVisualDamage(player, limb, partialTick);
        boolean voxelDamaged = DeadpoolVoxelBody.isVoxelDamaged(visual);
        boolean healing = DeadpoolDamageRenderer.isHealing(player, limb);
        boolean slim = "slim".equals(player.getModelName());

        RenderType outlineType = outlineType();
        VertexConsumer outline = new FlatColorConsumer(buffers.getBuffer(outlineType));
        float outlinePx = hovered ? 2.4F : (fastHealing ? 1.85F : 1.25F);
        float radius = outlinePx / dollScale;
        float outlineR;
        float outlineG;
        float outlineB;
        if (hovered) {
            outlineR = 1.0F;
            outlineG = 0.94F;
            outlineB = 0.38F;
        } else if (fastHealing) {
            outlineR = Mth.lerp(healPulse, 0.20F, 0.65F);
            outlineG = 1.0F;
            outlineB = Mth.lerp(healPulse, 0.48F, 0.78F);
        } else {
            outlineR = 0.07F;
            outlineG = 0.06F;
            outlineB = 0.09F;
        }
        for (int i = 0; i < 8; i++) {
            double angle = i * Math.PI / 4.0;
            pose.pushPose();
            // 偏移加在缩放之后、模型旋转之前，即屏幕空间 x/y 位移，厚度不随模型转向变化。
            pose.translate((float) Math.cos(angle) * radius, (float) Math.sin(angle) * radius, 0.0F);
            applyDollAngle(pose, yawDegrees);
            if (voxelDamaged) {
                DeadpoolVoxelBody.renderDollSilhouette(pose, outline, part, limb, slim, visual,
                    healing, fastHealing, outlineR, outlineG, outlineB);
            } else {
                part.render(pose, outline, 0xF000F0, 0, outlineR, outlineG, outlineB, 1.0F);
            }
            pose.popPose();
        }
        buffers.endBatch(outlineType);

        if (voxelDamaged) {
            float[] tint = limbTint(limb, hovered, fastHealing, healPulse);
            VertexConsumer fill = new FlatVertexConsumer(buffers.getBuffer(dollType));
            pose.pushPose();
            applyDollAngle(pose, yawDegrees);
            DeadpoolVoxelBody.renderDollSkin(pose, fill, part, limb, slim,
                visual, healing, fastHealing, tint[0], tint[1], tint[2]);
            pose.popPose();
            buffers.endBatch(dollType);

            RenderType solidType = DeadpoolDamageRenderer.dollSolidType();
            VertexConsumer solid = new FlatVertexConsumer(buffers.getBuffer(solidType));
            pose.pushPose();
            applyDollAngle(pose, yawDegrees);
            DeadpoolVoxelBody.renderDollAnatomy(pose, solid, player, part, limb, slim,
                visual, healing, fastHealing, timeSec);
            pose.popPose();
            buffers.endBatch(solidType);
        } else {
            VertexConsumer fill = new FlatVertexConsumer(buffers.getBuffer(dollType));
            pose.pushPose();
            applyDollAngle(pose, yawDegrees);
            renderLimb(pose, fill, part, limb, hovered, fastHealing, healPulse);
            pose.popPose();
            buffers.endBatch(dollType);
        }
    }

    private static float[] limbTint(Deadpool.Limb limb, boolean hovered, boolean fastHealing, float healPulse) {
        float hp = Mth.clamp(HP[limb.ordinal()], 0.0F, limb.max());
        float damage = 1.0F - hp / limb.max();
        final float maxRedTint = 0.72F;
        final float minRedChannel = 0.26F;
        final float redCurve = 0.65F;
        float severity = (float) Math.pow(damage, redCurve);
        float r = 1.0F;
        float g = Math.max(minRedChannel, 1.0F - maxRedTint * severity);
        float b = g;
        if (fastHealing) {
            float blend = 0.18F + 0.18F * healPulse;
            r = Mth.lerp(blend, r, 0.72F);
            g = Mth.lerp(blend, g, 1.0F);
            b = Mth.lerp(blend, b, 0.80F);
        }
        if (hovered) {
            r = 1.0F;
            g = Mth.lerp(0.28F, g, 1.0F);
            b = Mth.lerp(0.14F, b, 0.85F);
        }
        return new float[]{r, g, b};
    }

    private static void renderLimb(PoseStack pose, VertexConsumer consumer, ModelPart part,
                                   Deadpool.Limb limb, boolean hovered, boolean fastHealing, float healPulse) {
        float[] tint = limbTint(limb, hovered, fastHealing, healPulse);
        part.render(pose, consumer, 0xF000F0, 0, tint[0], tint[1], tint[2], 1.0F);
    }

    /**
     * 无光照的纸娃娃渲染类型：着色器只做 纹理 × 顶点颜色，不做原版实体的方向光，
     * 让每个部位保持均匀亮度，同时保留按肢体血量叠加的红色 tint。
     */
    private static RenderType dollType(ResourceLocation skin) {
        if (skin.equals(cachedSkin) && cachedDollType != null) return cachedDollType;
        cachedSkin = skin;
        cachedDollType = DollRenderType.create("xgeneration_deadpool_paperdoll", skin);
        return cachedDollType;
    }

    private static final class DollRenderType extends RenderType {
        private DollRenderType() {
            super("xgeneration_deadpool_paperdoll_base", DefaultVertexFormat.POSITION_TEX_COLOR,
                VertexFormat.Mode.QUADS, 256, false, true, () -> {}, () -> {});
        }

        static RenderType create(String name, ResourceLocation skin) {
            return create(name, DefaultVertexFormat.POSITION_TEX_COLOR, VertexFormat.Mode.QUADS, 256, false, true,
                CompositeState.builder()
                    .setShaderState(new ShaderStateShard(GameRenderer::getPositionTexColorShader))
                    .setTextureState(new TextureStateShard(skin, false, false))
                    .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                    .setCullState(NO_CULL)
                    .setDepthTestState(LEQUAL_DEPTH_TEST)
                    .setWriteMaskState(COLOR_DEPTH_WRITE)
                    .createCompositeState(false));
        }
    }

    private static RenderType outlineType() {
        if (cachedOutlineType == null) {
            cachedOutlineType = OutlineRenderType.create("xgeneration_deadpool_outline");
        }
        return cachedOutlineType;
    }

    private static final class OutlineRenderType extends RenderType {
        private OutlineRenderType() {
            super("xgeneration_deadpool_outline_base", DefaultVertexFormat.POSITION_COLOR,
                VertexFormat.Mode.QUADS, 256, false, true, () -> {}, () -> {});
        }

        static RenderType create(String name) {
            return create(name, DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS, 256, false, true,
                CompositeState.builder()
                    .setShaderState(new ShaderStateShard(GameRenderer::getPositionColorShader))
                    .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                    .setCullState(NO_CULL)
                    .setDepthTestState(LEQUAL_DEPTH_TEST)
                    // 描边只写颜色不写深度：否则倾斜视角下偏移副本更靠近镜头，会把后面的本体填充挡住。
                    .setWriteMaskState(COLOR_WRITE)
                    .createCompositeState(false));
        }
    }

    /** 描边剪影只保留 position / color，忽略纹理、光照与法线。 */
    private static final class FlatColorConsumer implements VertexConsumer {
        private final VertexConsumer delegate;
        private double x, y, z;
        private int r = 255, g = 255, b = 255, a = 255;

        FlatColorConsumer(VertexConsumer delegate) {
            this.delegate = delegate;
        }

        @Override
        public VertexConsumer vertex(double x, double y, double z) {
            this.x = x;
            this.y = y;
            this.z = z;
            return this;
        }

        @Override
        public VertexConsumer color(int r, int g, int b, int a) {
            this.r = r;
            this.g = g;
            this.b = b;
            this.a = a;
            return this;
        }

        @Override
        public VertexConsumer uv(float u, float v) {
            return this;
        }

        @Override
        public VertexConsumer overlayCoords(int u, int v) {
            return this;
        }

        @Override
        public VertexConsumer uv2(int u, int v) {
            return this;
        }

        @Override
        public VertexConsumer normal(float x, float y, float z) {
            return this;
        }

        @Override
        public void endVertex() {
            delegate.vertex(x, y, z);
            delegate.color(r, g, b, a);
            delegate.endVertex();
        }

        @Override
        public void defaultColor(int r, int g, int b, int a) {
            delegate.defaultColor(r, g, b, a);
        }

        @Override
        public void unsetDefaultColor() {
            delegate.unsetDefaultColor();
        }
    }

    /**
     * 只保留 position / uv / color，丢弃法线、光照贴图与 overlay；
     * 同时先缓存属性，在 endVertex 时按 POSITION_TEX_COLOR 格式要求的顺序写入。
     */
    private static final class FlatVertexConsumer implements VertexConsumer {
        private final VertexConsumer delegate;
        private double x, y, z;
        private float u, v;
        private int r = 255, g = 255, b = 255, a = 255;

        FlatVertexConsumer(VertexConsumer delegate) {
            this.delegate = delegate;
        }

        @Override
        public VertexConsumer vertex(double x, double y, double z) {
            this.x = x;
            this.y = y;
            this.z = z;
            return this;
        }

        @Override
        public VertexConsumer color(int r, int g, int b, int a) {
            this.r = r;
            this.g = g;
            this.b = b;
            this.a = a;
            return this;
        }

        @Override
        public VertexConsumer uv(float u, float v) {
            this.u = u;
            this.v = v;
            return this;
        }

        @Override
        public VertexConsumer overlayCoords(int u, int v) {
            return this;
        }

        @Override
        public VertexConsumer uv2(int u, int v) {
            return this;
        }

        @Override
        public VertexConsumer normal(float x, float y, float z) {
            return this;
        }

        @Override
        public void endVertex() {
            delegate.vertex(x, y, z);
            delegate.uv(u, v);
            delegate.color(r, g, b, a);
            delegate.endVertex();
        }

        @Override
        public void defaultColor(int r, int g, int b, int a) {
            delegate.defaultColor(r, g, b, a);
        }

        @Override
        public void unsetDefaultColor() {
            delegate.unsetDefaultColor();
        }
    }
}
