package dev.xgeneration.jeangrey.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.kosmx.playerAnim.api.TransformType;
import dev.kosmx.playerAnim.api.firstPerson.FirstPersonMode;
import dev.kosmx.playerAnim.api.layered.IAnimation;
import dev.kosmx.playerAnim.api.layered.KeyframeAnimationPlayer;
import dev.kosmx.playerAnim.api.layered.ModifierLayer;
import dev.kosmx.playerAnim.api.layered.modifier.AbstractFadeModifier;
import dev.kosmx.playerAnim.core.util.Ease;
import dev.kosmx.playerAnim.core.util.Vec3f;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationAccess;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationFactory;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationRegistry;
import dev.xgeneration.XGeneration;
import dev.xgeneration.jeangrey.JeanGreyNet;
import dev.xgeneration.jeangrey.JeanGreyTelekinesisMath;
import dev.xgeneration.forge.mixin.VanillaHandInvoker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * 琴·葛蕾念力全套玩家动作控制器（覆盖第一人称、第三人称及联机他视角）。
 *
 * <p>采用“Blockbench 关键帧片段（{@code player_animation/jean_grey.json}）+ 实时程序化自然层”的混合架构：
 * <ul>
 *   <li>通过 {@link ModifierLayer} 与 {@link AbstractFadeModifier} 在 6 类念力状态之间顺滑交叉淡入淡出；</li>
 *   <li>参考 Fresh Animations Player Extension 规律，实时叠加非对称呼吸起伏、个体相位错峰、
 *       视角转向惯性滞后、潜行安全增量躯干混合以及松键托浮态的步态融合；</li>
 *   <li>第一人称通过 {@link RenderHandEvent} 精确编排 6 类手势与回弹，保证准星视野清晰无遮挡，
 *       并由 {@link #rightHandHoverPos(Player, float, boolean)} 与悬浮碎片锚点严格同步。</li>
 * </ul>
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class JeanGreyPose {
    /** 琴·葛蕾念力飞行 8 向全身动作轨道标识（优先级 48，位于念力上半身动作 49 之下，允许空中无缝叠加施法手势）。 */
    private static final ResourceLocation FLIGHT_TRACK = XGeneration.id("jean_grey_flight_pose");
    /** 琴·葛蕾念力全套动作轨道标识，用于向 {@code playerAnimator} 注册与按玩家查询动画轨道。 */
    private static final ResourceLocation TRACK = XGeneration.id("jean_grey_telekinesis_aim");

    /**
     * 琴·葛蕾念力第三人称关键帧动画状态机枚举。
     *
     * <p>领域与用途：仅在客户端运行，用于驱动 {@link TelekinesisTrack} 在各念力状态间切换对应的
     * {@code assets/xgeneration/player_animation/jean_grey.json} 关键帧片段与淡入时长。
     * <ul>
     *   <li>{@link #IDLE}：无念力姿态或动作结束，平滑淡出回原版玩家动画，无绑定片段；</li>
     *   <li>{@link #SHARD_HOLD}：松开右键后持续托浮 4 块碎片，仅驱动右臂，保持步态与潜行完全自然；</li>
     *   <li>{@link #AIM_HOLD}：按住右键引导指向准星，右臂前指配合微侧躯干与左臂重心平衡；</li>
     *   <li>{@link #ENTITY_CONTROL}：按住右键持续念力控制实体，双臂协同辅控与微后仰重心；</li>
     *   <li>{@link #SPLIT_GRAB}：对着方块左键分裂抓取，瞬间发力裂解并优雅回拉承接碎片；</li>
     *   <li>{@link #SINGLE_CAST}：左键单发发射方块，干脆甩指前推与弹性后摇回弹；</li>
     *   <li>{@link #ENTITY_THROW}：左键发射受控实体，蓄力后拉并沉稳重推爆发；</li>
     *   <li>{@link #BARRAGE_CAST}：连发 4 块碎片，带节拍错落弧线的连续推掌施法。</li>
     * </ul>
     * <p>默认状态为 {@link #IDLE}；不参与网络序列化或存档持久化，角色失活、使用物品或退出维度时自动回归默认态。
     */
    private enum AnimState {
        /** 常规空闲态：淡出并完全让位给原版动作。 */
        IDLE(null, 5),
        /** 持续托浮 4 块碎片态：仅轻托右臂，与行走/奔跑无缝混合。 */
        SHARD_HOLD("jean_grey_shard_hold", 5),
        /** 按住右键引导指向态：优雅前指与微侧身蓄势。 */
        AIM_HOLD("jean_grey_aim_hold", 4),
        /** 实体纯念力控制态：双重心抓控与重量对抗姿态。 */
        ENTITY_CONTROL("jean_grey_entity_control", 4),
        /** 方块分裂抓取态：手腕发力裂解并向肩侧微回拉。 */
        SPLIT_GRAB("jean_grey_split_grab", 2),
        /** 单发方块发射态：轻快前推甩指与清晰回弹。 */
        SINGLE_CAST("jean_grey_single_cast", 1),
        /** 发射受控实体态：蓄势重推爆发与沉稳收势。 */
        ENTITY_THROW("jean_grey_entity_throw", 2),
        /** 4 块碎片连发态：多拍节奏连推施法与柔和收尾。 */
        BARRAGE_CAST("jean_grey_barrage_cast", 2);

        /** 对应的 {@code player_animation} 片段资源标识，{@link #IDLE} 为 {@code null}。 */
        final ResourceLocation clipId;
        /** 切换到该状态时的交叉淡入刻数。 */
        final int fadeTicks;

        AnimState(String clipName, int fadeTicks) {
            this.clipId = clipName == null ? null : XGeneration.id(clipName);
            this.fadeTicks = fadeTicks;
        }
    }

    /**
     * 单帧采样的琴·葛蕾全通道动态分量快照，同时供第三人称、第一人称与右手悬浮锚点共享。
     */
    private record MotionSample(
            float aim,
            float shardHold,
            float entityControl,
            float splitStance,
            float splitSnap,
            float splitPull,
            float singleThrust,
            float singleRecoil,
            float singleWindup,
            float throwStance,
            float throwWindup,
            float throwThrust,
            float throwRecoil,
            float barrageStance,
            float barragePulse,
            float barrageSwing,
            float barrageClimax,
            float breath,
            float breathLag,
            float yawInertia,
            float pitchInertia,
            float distanceNudge,
            float moveRatio) {
        /**
         * 计算当前所有活跃动作在右臂上的总抬升权重（用于判断渲染与锚点激活）。
         */
        float rightArmRaise() {
            float castMax = Math.max(
                    Math.max(splitStance, singleThrust + singleRecoil * 0.45F),
                    Math.max(throwStance, barrageStance));
            float activeAim = Math.max(aim, entityControl);
            return Mth.clamp(Math.max(Math.max(activeAim, shardHold), castMax), 0.0F, 1.0F);
        }

        /**
         * 计算高张力主动施法/引导权重（不含松手轻托碎片），用于驱动躯干与左臂协同。
         */
        float focusWeight() {
            float castMax = Math.max(
                    Math.max(splitStance, Math.max(singleThrust, singleRecoil * 0.6F)),
                    Math.max(throwStance, barrageStance));
            return Mth.clamp(Math.max(Math.max(aim, entityControl), castMax), 0.0F, 1.0F);
        }

        /**
         * 计算当前单发、重推或连发产生的净前推爆发强度。
         */
        float netForwardPush() {
            return singleThrust * 1.0F
                    + throwThrust * 1.25F
                    + barragePulse * (0.82F + 0.25F * barrageClimax)
                    + splitSnap * 0.45F
                    - splitPull * 0.72F
                    - singleWindup * 0.22F
                    - throwWindup * 0.65F;
        }
    }

    private JeanGreyPose() {}

    /**
     * 向 {@code playerAnimator} 注册琴·葛蕾飞行全身动作轨道与念力施法动作轨道工厂。
     */
    static void register() {
        PlayerAnimationFactory.ANIMATION_DATA_FACTORY.registerFactory(FLIGHT_TRACK, 48, FlightTrack::new);
        PlayerAnimationFactory.ANIMATION_DATA_FACTORY.registerFactory(TRACK, 49, TelekinesisTrack::new);
    }

    /**
     * 在本地玩家滚轮推远或拉近受控实体时，注入轻微的手势推拉反馈脉冲。
     *
     * @param player 本地玩家
     * @param delta 正值推远、负值拉近
     */
    static void onLocalDistanceNudge(Player player, int delta) {
        TelekinesisTrack track = trackFor(player);
        if (track != null && delta != 0) {
            track.addDistanceNudge(delta > 0 ? 0.55F : -0.55F);
        }
    }

    /**
     * 查询指定玩家当前的右键指向平滑权重（0 表示自然状态，1 表示完全前伸指向准星）。
     *
     * @param player 目标玩家
     * @param partialTick 当前帧插值进度
     * @return 位于 {@code [0, 1]} 的平滑过渡权重
     */
    static float aimWeight(Player player, float partialTick) {
        TelekinesisTrack track = trackFor(player);
        if (track != null && track.usable()) {
            return track.aimWeight(partialTick);
        }
        return (JeanGreyClient.isAiming(player) || JeanGreyClient.isTerrainDragging(player)) ? 1.0F : 0.0F;
    }

    /**
     * 第一人称下渲染琴·葛蕾 6 态念力右手动作（引导指向、分裂回拉、松键轻托、单发甩指、重推实体、4 连发与实体控物）。
     */
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onRenderHand(RenderHandEvent event) {
        Minecraft mc = Minecraft.getInstance();
        var player = mc.player;
        if (player == null
                || player != mc.getCameraEntity()
                || !mc.options.getCameraType().isFirstPerson()
                || mc.options.hideGui
                || player.isInvisible()
                || FirstPersonMode.isFirstPersonPass()) {
            return;
        }
        InteractionHand rightHandSlot = player.getMainArm() == HumanoidArm.RIGHT
                ? InteractionHand.MAIN_HAND
                : InteractionHand.OFF_HAND;
        if (event.getHand() != rightHandSlot || !event.getItemStack().isEmpty()) {
            return;
        }

        float partialTick = Mth.clamp(event.getPartialTick(), 0.0F, 1.0F);
        MotionSample m = sampleMotion(player, partialTick);
        float raise = m.rightArmRaise();
        if (raise <= 0.004F) {
            return;
        }

        event.setCanceled(true);
        PoseStack stack = event.getPoseStack();

        // 计算各基础姿态的归一化权重：松键托浮偏向屏幕右下方，引导/控物顺滑前伸，绝不遮挡中心准星。
        float activeAim = Math.max(m.aim(), m.entityControl());
        float pureShard = m.shardHold() * (1.0F - activeAim);
        float ctrl = m.entityControl();
        float walkBob = Mth.sin((player.tickCount + partialTick) * 0.42F) * 0.008F * m.moveRatio() * pureShard;

        // 基础手位偏移：松键轻托更靠右下低位，右键指向适度前伸，实体控物略微抬稳并带推拉脉冲；拖动地形时手部柔和跟手起伏。
        float terrainFollow = JeanGreyClient.terrainHandOffset(partialTick);
        float baseX = pureShard * 0.045F - activeAim * 0.19F + ctrl * 0.035F;
        float baseY = pureShard * 0.115F + activeAim * 0.255F + ctrl * 0.045F
                + terrainFollow * 0.055F
                + m.breathLag() * (0.008F * activeAim + 0.011F * pureShard)
                + walkBob;
        float baseZ = -pureShard * 0.015F - activeAim * 0.075F + ctrl * 0.035F - m.distanceNudge() * 0.065F;

        // 叠加动作瞬态位移：分裂抓取先微探后回拉，单发甩指短促前冲，实体重推深蓄大推，连发带交替横向摆动。
        float actX = -m.singleThrust() * 0.085F + m.singleRecoil() * 0.028F
                - m.throwThrust() * 0.125F + m.throwWindup() * 0.055F + m.throwRecoil() * 0.04F
                - m.barragePulse() * 0.055F + m.barrageSwing() * 0.048F
                + m.splitPull() * 0.055F - m.splitSnap() * 0.03F;
        float actY = m.singleThrust() * 0.085F - m.singleRecoil() * 0.025F
                + m.throwThrust() * 0.115F - m.throwWindup() * 0.035F - m.throwRecoil() * 0.03F
                + m.barragePulse() * (0.052F + 0.025F * m.barrageClimax())
                + m.splitPull() * 0.075F - m.splitSnap() * 0.025F;
        float actZ = -m.singleThrust() * 0.23F + m.singleWindup() * 0.045F + m.singleRecoil() * 0.055F
                - m.throwThrust() * 0.29F + m.throwWindup() * 0.14F + m.throwRecoil() * 0.08F
                - m.barragePulse() * (0.165F + 0.055F * m.barrageClimax())
                + m.splitPull() * 0.155F - m.splitSnap() * 0.085F;

        // FA 风格视角惯性滞后：快速甩镜头时手腕微有阻尼滞后，控物状态下阻力质感更明显。
        float dragScale = 1.0F + ctrl * 0.55F;
        float inertiaX = m.yawInertia() * 0.038F * dragScale;
        float inertiaY = -m.pitchInertia() * 0.032F * dragScale;

        // 手腕/小臂欧拉角：清晰区分托浮掌心上扬、引导前指、实体抓控与各类爆发/回拉手势。
        float rotY = pureShard * 10.0F + activeAim * 15.0F + ctrl * 6.5F
                + m.singleThrust() * 12.0F - m.singleRecoil() * 4.5F
                + m.throwThrust() * 16.0F - m.throwWindup() * 9.0F
                + m.barragePulse() * 8.0F - m.barrageSwing() * 7.5F
                - m.splitPull() * 11.0F + m.splitSnap() * 7.0F
                + m.yawInertia() * 7.5F * dragScale;
        float rotX = -pureShard * 12.0F - activeAim * 22.0F - ctrl * 6.0F
                - m.singleThrust() * 23.0F + m.singleWindup() * 7.0F + m.singleRecoil() * 8.0F
                - m.throwThrust() * 27.0F + m.throwWindup() * 15.0F + m.throwRecoil() * 10.0F
                - m.barragePulse() * (15.5F + 5.0F * m.barrageClimax())
                + m.splitPull() * 18.0F - m.splitSnap() * 11.0F
                - m.distanceNudge() * 7.0F
                + m.breathLag() * 1.8F
                - m.pitchInertia() * 6.5F * dragScale;
        float rotZ = pureShard * 13.0F + activeAim * 6.0F - ctrl * 11.0F
                - m.singleThrust() * 11.0F + m.singleRecoil() * 5.0F
                - m.throwThrust() * 16.0F + m.throwWindup() * 9.0F
                - m.barragePulse() * 5.5F + m.barrageSwing() * 9.5F
                + m.splitPull() * 13.0F - m.splitSnap() * 6.0F;

        stack.pushPose();
        try {
            stack.translate(baseX + actX + inertiaX, baseY + actY + inertiaY, baseZ + actZ);
            stack.translate(0.52F, -0.56F, -0.70F);
            stack.mulPose(Axis.YP.rotationDegrees(rotY));
            stack.mulPose(Axis.XP.rotationDegrees(rotX));
            stack.mulPose(Axis.ZP.rotationDegrees(rotZ));
            stack.translate(-0.52F, 0.56F, 0.70F);
            VanillaHandInvoker invoker = (VanillaHandInvoker) mc.getEntityRenderDispatcher().getItemInHandRenderer();
            float equipScale = 1.0F - 0.65F * Math.max(activeAim, Math.max(m.singleThrust(), m.barrageStance()))
                    - 0.35F * pureShard;
            invoker.xgeneration$renderPlayerArm(
                    stack,
                    event.getMultiBufferSource(),
                    event.getPackedLight(),
                    event.getEquipProgress() * Mth.clamp(equipScale, 0.15F, 1.0F),
                    event.getSwingProgress() * (1.0F - raise),
                    HumanoidArm.RIGHT);
        } finally {
            stack.popPose();
        }
    }

    /**
     * 计算指定玩家当前右手上方的 3D 悬浮锚点世界坐标，与第一/第三人称实时手势严格同步。
     *
     * @param player 目标玩家
     * @param partialTick 帧插值进度
     * @param firstPerson 当前渲染通道是否为该玩家的第一人称视角
     * @return 右手上方悬浮中心世界坐标
     */
    static Vec3 rightHandHoverPos(Player player, float partialTick, boolean firstPerson) {
        float pt = Mth.clamp(partialTick, 0.0F, 1.0F);
        MotionSample m = sampleMotion(player, pt);
        float activeAim = Math.max(m.aim(), m.entityControl());
        float castRaise = Math.max(m.splitStance(), Math.max(m.singleThrust(), Math.max(m.throwStance(), m.barrageStance())));
        float highRaise = Math.max(activeAim, castRaise);

        if (firstPerson) {
            Vec3 eye = player.getEyePosition(pt);
            Vec3 look = player.getViewVector(pt).normalize();
            Vec3 right = Vec3.directionFromRotation(0F, player.getViewYRot(pt) + 90.0F);
            Vec3 up = right.cross(look).normalize();

            // 松键托浮时让 4 块碎片贴合右下轻托掌心，绝不挡准星；瞄准或发射时随手顺滑前送。
            double sideOffset = Mth.lerp(highRaise, 0.355, 0.285)
                    + m.splitPull() * 0.045
                    + m.barrageSwing() * 0.032;
            double upOffset = Mth.lerp(highRaise, -0.105, -0.048)
                    + m.breathLag() * 0.009
                    + m.splitPull() * 0.042
                    + m.netForwardPush() * 0.028;
            double forwardOffset = Mth.lerp(highRaise, 0.61, 0.71)
                    + m.netForwardPush() * 0.11;
            return eye.add(right.scale(sideOffset)).add(up.scale(upOffset)).add(look.scale(forwardOffset));
        }

        boolean slim = player instanceof AbstractClientPlayer client && "slim".equals(client.getModelName());
        float bodyYaw = Mth.rotLerp(pt, player.yBodyRotO, player.yBodyRot);
        float headYawRad = Mth.wrapDegrees(player.getViewYRot(pt) - bodyYaw) * Mth.DEG_TO_RAD;
        float viewPitchRad = Mth.clamp(player.getViewXRot(pt) * Mth.DEG_TO_RAD, -1.45F, 1.45F);

        // 重建与第三人称 TelekinesisTrack 完全一致的右臂欧拉角与前探深度，使碎片紧贴掌心。
        float[] armPose = computeFallbackRightArm(m, viewPitchRad, headYawRad);
        float raise = m.rightArmRaise();
        float armXRot = Mth.lerp(raise, -0.22F, armPose[0]);
        float armYRot = Mth.lerp(raise, 0.0F, armPose[1]);
        float armZRot = Mth.lerp(raise, 0.09F, armPose[2]);
        float armProbeZ = armPose[3];

        Vector3f localHand = new Quaternionf()
                .rotationZYX(armZRot, armYRot, armXRot)
                .transform(new Vector3f(-(slim ? 0.5F : 1.0F) / 16.0F, 0.62F, 0.0F));
        Vec3 forward = Vec3.directionFromRotation(0F, bodyYaw);
        Vec3 right = Vec3.directionFromRotation(0F, bodyYaw + 90.0F);
        float shoulderY = (slim ? 2.5F : 2.0F) + (player.isCrouching() ? 3.2F : 0.0F);
        final double modelScale = 0.9375;

        Vec3 handWorld = player.getPosition(pt)
                .add(0.0, modelScale * (1.501 - shoulderY / 16.0 - localHand.y), 0.0)
                .add(right.scale(modelScale * (0.3125 - localHand.x)))
                .add(forward.scale(-modelScale * (localHand.z + armProbeZ / 16.0F)));

        double liftY = Mth.lerp(highRaise, 0.27, 0.30) + flightHoverBobBlocks(player, pt);
        double idleOut = (1.0 - highRaise) * 0.12;
        double idleFwd = (1.0 - highRaise) * 0.11;
        return handWorld.add(0.0, liftY, 0.0).add(right.scale(idleOut)).add(forward.scale(idleFwd));
    }

    private static TelekinesisTrack trackFor(Player player) {
        if (!(player instanceof AbstractClientPlayer clientPlayer)) {
            return null;
        }
        var raw = PlayerAnimationAccess.getPlayerAssociatedData(clientPlayer).get(TRACK);
        return raw instanceof TelekinesisTrack track ? track : null;
    }

    private static FlightTrack flightTrackFor(Player player) {
        if (!(player instanceof AbstractClientPlayer clientPlayer)) {
            return null;
        }
        var raw = PlayerAnimationAccess.getPlayerAssociatedData(clientPlayer).get(FLIGHT_TRACK);
        return raw instanceof FlightTrack track ? track : null;
    }

    private static float flightWeight(Player player, float partialTick) {
        FlightTrack track = flightTrackFor(player);
        return (track != null && track.eligible()) ? track.weight(partialTick) : 0.0F;
    }

    private static float flightHoverBobBlocks(Player player, float partialTick) {
        FlightTrack track = flightTrackFor(player);
        return track != null ? track.hoverBobBlocks(partialTick) : 0.0F;
    }

    private static float telekinesisFocus(Player player, float partialTick) {
        TelekinesisTrack track = trackFor(player);
        if (track == null || !track.usable()) {
            return 0.0F;
        }
        return sampleMotion(player, partialTick).focusWeight();
    }

    private static boolean isArmFreeForFlight(Player player, String modelName, float partialTick) {
        boolean isRightArm = "rightArm".equals(modelName);
        if (!isRightArm && !"leftArm".equals(modelName)) {
            return true;
        }
        boolean mainIsRight = player.getMainArm() == HumanoidArm.RIGHT;
        boolean isOffhandArm = isRightArm != mainIsRight;
        if (isOffhandArm) {
            // 副手持物（盾牌、火把、图腾、地图等）或正在使用副手物品时完整让位，不强拧副手骨骼。
            return player.getOffhandItem().isEmpty()
                    && !(player.isUsingItem() && player.getUsedItemHand() == InteractionHand.OFF_HAND);
        }
        // 主手挥臂攻击、挖掘或持续使用物品时让位给原版手臂动画，避免与飞行待机臂架打架。
        return !player.isUsingItem()
                && !player.swinging
                && player.getAttackAnim(partialTick) <= 0.025F;
    }

    private static boolean isLeftHandEmpty(Player player) {
        return player.getMainArm() == HumanoidArm.RIGHT
                ? player.getOffhandItem().isEmpty()
                : player.getMainHandItem().isEmpty();
    }

    /**
     * 汇总目标玩家当前帧的全部平滑姿态权重、一次性动作曲线、呼吸波与惯性传感器。
     */
    private static MotionSample sampleMotion(Player player, float partialTick) {
        TelekinesisTrack track = trackFor(player);
        float aim;
        float shardHold;
        float entityControl;
        float yawInertia;
        float pitchInertia;
        float distanceNudge;
        float moveRatio;
        float phaseOffset;
        if (track != null && track.usable()) {
            aim = track.aimWeight(partialTick);
            shardHold = track.shardWeight(partialTick);
            entityControl = track.entityWeight(partialTick);
            yawInertia = track.yawInertia(partialTick);
            pitchInertia = track.pitchInertia(partialTick);
            distanceNudge = track.distanceNudge(partialTick);
            moveRatio = track.moveRatio();
            phaseOffset = track.phaseOffset;
        } else {
            aim = (JeanGreyClient.isAiming(player) || JeanGreyClient.isTerrainDragging(player)) ? 1.0F : 0.0F;
            shardHold = JeanGreyClient.hasHandFloatingShards(player) ? 1.0F : 0.0F;
            entityControl = JeanGreyClient.isHoldingEntity(player) ? 1.0F : 0.0F;
            yawInertia = 0.0F;
            pitchInertia = 0.0F;
            distanceNudge = 0.0F;
            moveRatio = 0.0F;
            phaseOffset = 0.0F;
        }

        float splitStance = 0.0F;
        float splitSnap = 0.0F;
        float splitPull = 0.0F;
        float singleThrust = 0.0F;
        float singleRecoil = 0.0F;
        float singleWindup = 0.0F;
        float throwStance = 0.0F;
        float throwWindup = 0.0F;
        float throwThrust = 0.0F;
        float throwRecoil = 0.0F;
        float barrageStance = 0.0F;
        float barragePulse = 0.0F;
        float barrageSwing = 0.0F;
        float barrageClimax = 0.0F;

        JeanGreyClient.CastAnimState anim = JeanGreyClient.castAnim(player);
        if (anim != null && player.level() != null) {
            float age = (float) (player.level().getGameTime() - anim.startGameTime()) + partialTick;
            switch (anim.kind()) {
                case JeanGreyNet.CAST_SPLIT_GRAB -> {
                    float[] grab = JeanGreyTelekinesisMath.castSplitGrabCurve(age);
                    splitStance = grab[0];
                    splitSnap = grab[1];
                    splitPull = grab[2];
                }
                case JeanGreyNet.CAST_ENTITY_THROW -> {
                    float[] launch = JeanGreyTelekinesisMath.castEntityThrowCurve(age);
                    throwStance = launch[0];
                    throwWindup = launch[1];
                    throwThrust = launch[2];
                    throwRecoil = launch[3];
                }
                case JeanGreyNet.CAST_BARRAGE -> {
                    float[] barrage = JeanGreyTelekinesisMath.castBarrageProfile(age, anim.shotCount());
                    barrageStance = barrage[0];
                    barragePulse = barrage[1];
                    barrageSwing = barrage[2];
                    barrageClimax = barrage[3];
                }
                default -> {
                    float[] single = JeanGreyTelekinesisMath.castSingleProfile(age);
                    singleThrust = single[0];
                    singleRecoil = single[1];
                    singleWindup = single[2];
                }
            }
        }

        // FA 风格多频非对称呼吸：胸腔主波与手臂滞后波错开 0.28 rad，使手臂自然带有沉降重量感。
        float time = (player.tickCount + partialTick) * 0.145F + phaseOffset;
        float breath = JeanGreyTelekinesisMath.asymmetricBreathWave(time);
        float breathLag = JeanGreyTelekinesisMath.asymmetricBreathWave(time - 0.28F);

        return new MotionSample(
                aim,
                shardHold,
                entityControl,
                splitStance,
                splitSnap,
                splitPull,
                singleThrust,
                singleRecoil,
                singleWindup,
                throwStance,
                throwWindup,
                throwThrust,
                throwRecoil,
                barrageStance,
                barragePulse,
                barrageSwing,
                barrageClimax,
                breath,
                breathLag,
                yawInertia,
                pitchInertia,
                distanceNudge,
                moveRatio);
    }

    /**
     * 计算目标右臂的程序化参考姿态 {@code [rotX, rotY, rotZ, posZ]}（用于锚点重建及无关键帧时的平滑兜底）。
     */
    private static float[] computeFallbackRightArm(MotionSample m, float viewPitchRad, float headYawRad) {
        float activeAim = Math.max(m.aim(), m.entityControl());
        float castWeight = Math.max(
                m.splitStance(),
                Math.max(m.singleThrust(), Math.max(m.throwStance(), m.barrageStance())));
        float pointBlend = Mth.clamp(Math.max(activeAim, castWeight), 0.0F, 1.0F);
        float clampedYaw = Mth.clamp(headYawRad, -0.95F, 0.95F);

        // 基础俯仰：松键托浮约 -46° 柔和半举，引导/控物/发射态对齐实时视线准星俯仰。
        float holdPitch = -0.80F + viewPitchRad * 0.36F;
        float aimPitch = -Mth.HALF_PI + viewPitchRad - m.entityControl() * 0.11F;
        float pitch = Mth.lerp(pointBlend, holdPitch, aimPitch)
                + m.breathLag() * 0.022F
                - m.singleThrust() * 0.22F + m.singleWindup() * 0.12F + m.singleRecoil() * 0.08F
                - m.throwThrust() * 0.28F + m.throwWindup() * 0.36F + m.throwRecoil() * 0.10F
                - m.barragePulse() * (0.20F + 0.08F * m.barrageClimax())
                - m.splitSnap() * 0.15F + m.splitPull() * 0.38F
                - m.distanceNudge() * 0.12F
                + m.pitchInertia() * 0.09F;

        float holdYaw = -0.12F + clampedYaw * 0.28F;
        float aimYaw = clampedYaw - 0.07F - m.entityControl() * 0.06F;
        float yaw = Mth.lerp(pointBlend, holdYaw, aimYaw)
                - m.singleThrust() * 0.10F
                - m.throwThrust() * 0.14F + m.throwWindup() * 0.20F
                + m.barrageSwing() * 0.14F
                + m.splitPull() * 0.16F - m.splitSnap() * 0.09F
                + m.yawInertia() * 0.12F;

        float roll = Mth.lerp(pointBlend, 0.20F, 0.10F)
                + m.entityControl() * 0.06F
                + m.breathLag() * 0.018F
                + m.singleThrust() * 0.11F
                + m.throwThrust() * 0.14F + m.throwWindup() * 0.14F
                + m.barrageSwing() * 0.10F + m.barragePulse() * 0.06F
                + m.splitPull() * 0.18F - m.splitSnap() * 0.06F;

        float posZ = -0.20F * m.shardHold() * (1.0F - pointBlend)
                - 0.35F * pointBlend
                - m.singleThrust() * 0.90F + m.singleWindup() * 0.20F
                - m.throwThrust() * 1.05F + m.throwWindup() * 0.65F
                - m.barragePulse() * (0.85F + 0.20F * m.barrageClimax())
                - m.splitSnap() * 0.55F + m.splitPull() * 0.65F
                - m.distanceNudge() * 0.45F;

        return new float[] {pitch, yaw, roll, Mth.clamp(posZ, -1.25F, 0.90F)};
    }

    /**
     * 驱动第三人称及联机他视角下琴·葛蕾 6 态关键帧交叉淡入与实时 FA 程序化叠加层的复合轨道。
     */
    private static final class TelekinesisTrack extends ModifierLayer<IAnimation> {
        private final AbstractClientPlayer player;
        private final float phaseOffset;
        private AnimState currentState = AnimState.IDLE;
        private byte lastCastKind = -1;
        private long lastCastStart = Long.MIN_VALUE;

        private float prevAim;
        private float currAim;
        private float prevShard;
        private float currShard;
        private float prevEntity;
        private float currEntity;

        private boolean hasSensors;
        private double prevPosX;
        private double prevPosZ;
        private float smoothSpeed;
        private float headYawDrag;
        private float headPitchDrag;
        private float prevYawInertia;
        private float currYawInertia;
        private float prevPitchInertia;
        private float currPitchInertia;

        private int trackedHeldId = -1;
        private double prevHeldDist;
        private float prevNudge;
        private float currNudge;

        TelekinesisTrack(AbstractClientPlayer player) {
            this.player = player;
            this.phaseOffset = (Math.abs(player.getId()) * 1.6180339F) % Mth.TWO_PI;
        }

        boolean usable() {
            return player.isAlive()
                    && !player.isRemoved()
                    && !player.isSpectator()
                    && !player.isSleeping()
                    && !player.isUsingItem()
                    && !player.isFallFlying()
                    && !player.isAutoSpinAttack();
        }

        void addDistanceNudge(float amount) {
            currNudge = Mth.clamp(currNudge + amount, -1.0F, 1.0F);
        }

        float aimWeight(float partialTick) {
            return smoothStep(Mth.lerp(partialTick, prevAim, currAim));
        }

        float shardWeight(float partialTick) {
            return smoothStep(Mth.lerp(partialTick, prevShard, currShard));
        }

        float entityWeight(float partialTick) {
            return smoothStep(Mth.lerp(partialTick, prevEntity, currEntity));
        }

        float yawInertia(float partialTick) {
            return Mth.lerp(partialTick, prevYawInertia, currYawInertia);
        }

        float pitchInertia(float partialTick) {
            return Mth.lerp(partialTick, prevPitchInertia, currPitchInertia);
        }

        float distanceNudge(float partialTick) {
            return Mth.lerp(partialTick, prevNudge, currNudge);
        }

        float moveRatio() {
            return Mth.clamp(smoothSpeed / 0.28F, 0.0F, 1.0F);
        }

        private static float smoothStep(float raw) {
            float x = Mth.clamp(raw, 0.0F, 1.0F);
            return x * x * (3.0F - 2.0F * x);
        }

        @Override
        public boolean isActive() {
            if (!usable()) {
                return false;
            }
            return prevAim > 0.0F
                    || currAim > 0.0F
                    || prevShard > 0.0F
                    || currShard > 0.0F
                    || prevEntity > 0.0F
                    || currEntity > 0.0F
                    || JeanGreyClient.isAiming(player)
                    || JeanGreyClient.isTerrainDragging(player)
                    || JeanGreyClient.hasHandFloatingShards(player)
                    || JeanGreyClient.castAnim(player) != null
                    || super.isActive();
        }

        @Override
        public void tick() {
            super.tick();
            prevAim = currAim;
            prevShard = currShard;
            prevEntity = currEntity;
            prevYawInertia = currYawInertia;
            prevPitchInertia = currPitchInertia;
            prevNudge = currNudge;

            updateSensors();

            if (!usable()) {
                currAim = Math.max(0.0F, currAim - 0.25F);
                currShard = Math.max(0.0F, currShard - 0.25F);
                currEntity = Math.max(0.0F, currEntity - 0.25F);
                currNudge *= 0.65F;
                transitionTo(AnimState.IDLE, false);
                return;
            }

            boolean aiming = JeanGreyClient.isAiming(player) || JeanGreyClient.isTerrainDragging(player);
            boolean holdingEntity = JeanGreyClient.isHoldingEntity(player);
            boolean hasShards = JeanGreyClient.hasHandFloatingShards(player);
            JeanGreyClient.CastAnimState cast = JeanGreyClient.castAnim(player);

            // 非对称平滑过渡权重：抬手蓄势利落，收手回落更柔和，避免生硬突停。
            currAim = aiming ? Math.min(1.0F, currAim + 0.24F) : Math.max(0.0F, currAim - 0.18F);
            currEntity = (aiming && holdingEntity)
                    ? Math.min(1.0F, currEntity + 0.22F)
                    : Math.max(0.0F, currEntity - 0.17F);
            currShard = hasShards
                    ? Math.min(1.0F, currShard + 0.18F)
                    : Math.max(0.0F, currShard - 0.14F);

            // 推拉脉冲阻尼衰减，并针对联机他视角自动观测受控实体距离变化。
            currNudge *= 0.74F;
            updateHeldDistanceNudge(holdingEntity);

            AnimState desired;
            boolean forceReplay = false;
            if (cast != null && player.level() != null) {
                long castAge = Math.max(0L, player.level().getGameTime() - cast.startGameTime());
                long handoffTick = switch (cast.kind()) {
                    case JeanGreyNet.CAST_BARRAGE -> cast.shotCount() * 3L + 2L;
                    case JeanGreyNet.CAST_SPLIT_GRAB -> 9L;
                    case JeanGreyNet.CAST_ENTITY_THROW -> 10L;
                    default -> 7L;
                };
                if (castAge < handoffTick) {
                    desired = switch (cast.kind()) {
                        case JeanGreyNet.CAST_BARRAGE -> AnimState.BARRAGE_CAST;
                        case JeanGreyNet.CAST_SPLIT_GRAB -> AnimState.SPLIT_GRAB;
                        case JeanGreyNet.CAST_ENTITY_THROW -> AnimState.ENTITY_THROW;
                        default -> AnimState.SINGLE_CAST;
                    };
                    if (cast.startGameTime() != lastCastStart || cast.kind() != lastCastKind) {
                        lastCastStart = cast.startGameTime();
                        lastCastKind = cast.kind();
                        forceReplay = true;
                    }
                } else {
                    // 在一次性片段结束前提前交叉淡出回当前持续姿态，消除片段尾帧回弹跳变。
                    desired = resolveSustainedState(aiming, holdingEntity, hasShards);
                }
            } else {
                desired = resolveSustainedState(aiming, holdingEntity, hasShards);
            }
            transitionTo(desired, forceReplay);
        }

        private static AnimState resolveSustainedState(boolean aiming, boolean holdingEntity, boolean hasShards) {
            if (aiming && holdingEntity) {
                return AnimState.ENTITY_CONTROL;
            }
            if (aiming) {
                return AnimState.AIM_HOLD;
            }
            return hasShards ? AnimState.SHARD_HOLD : AnimState.IDLE;
        }

        private void updateSensors() {
            double x = player.getX();
            double z = player.getZ();
            float yaw = player.yHeadRot;
            float pitch = player.getXRot();
            if (!hasSensors) {
                prevPosX = x;
                prevPosZ = z;
                headYawDrag = yaw;
                headPitchDrag = pitch;
                hasSensors = true;
                return;
            }
            double horiz = Math.hypot(x - prevPosX, z - prevPosZ);
            if (horiz > 4.0) {
                horiz = 0.0;
            }
            prevPosX = x;
            prevPosZ = z;
            smoothSpeed = Mth.lerp(0.32F, smoothSpeed, (float) horiz);

            // FA 风格角度差规整后再平滑：杜绝快速 360° 甩视角跨 ±180° 时出现手臂鬼畜翻转。
            float yawDiff = Mth.wrapDegrees(yaw - headYawDrag);
            headYawDrag = Mth.wrapDegrees(headYawDrag + yawDiff * 0.36F);
            float pitchDiff = pitch - headPitchDrag;
            headPitchDrag += pitchDiff * 0.36F;
            currYawInertia = Mth.clamp(-yawDiff / 26.0F, -1.0F, 1.0F);
            currPitchInertia = Mth.clamp(-pitchDiff / 24.0F, -1.0F, 1.0F);
        }

        private void updateHeldDistanceNudge(boolean holdingEntity) {
            if (!holdingEntity) {
                trackedHeldId = -1;
                prevHeldDist = 0.0;
                return;
            }
            Entity target = JeanGreyClient.heldEntity(player);
            if (target == null) {
                trackedHeldId = -1;
                return;
            }
            double dist = player.getEyePosition().distanceTo(target.getBoundingBox().getCenter());
            if (trackedHeldId == target.getId()) {
                double delta = dist - prevHeldDist;
                if (Math.abs(delta) > 0.14 && Math.abs(delta) < 4.0) {
                    addDistanceNudge(Mth.clamp((float) (delta * 0.45), -0.35F, 0.35F));
                }
            } else {
                trackedHeldId = target.getId();
            }
            prevHeldDist = dist;
        }

        private void transitionTo(AnimState next, boolean forceReplay) {
            if (next == currentState && !forceReplay) {
                return;
            }
            currentState = next;
            if (next.clipId == null) {
                replaceAnimationWithFade(AbstractFadeModifier.standardFadeIn(next.fadeTicks, Ease.INOUTSINE), null);
                return;
            }
            var clip = PlayerAnimationRegistry.getAnimation(next.clipId);
            IAnimation anim = clip == null
                    ? null
                    : new KeyframeAnimationPlayer(clip).setFirstPersonMode(FirstPersonMode.VANILLA);
            replaceAnimationWithFade(AbstractFadeModifier.standardFadeIn(next.fadeTicks, Ease.INOUTSINE), anim);
        }

        @Override
        public FirstPersonMode getFirstPersonMode(float tickDelta) {
            return FirstPersonMode.VANILLA;
        }

        @Override
        public Vec3f get3DTransform(String modelName, TransformType type, float tickDelta, Vec3f value0) {
            if (!usable() || FirstPersonMode.isFirstPersonPass()) {
                return value0;
            }
            float pt = Mth.clamp(tickDelta, 0.0F, 1.0F);
            MotionSample m = sampleMotion(player, pt);
            float raise = m.rightArmRaise();
            if (raise <= 0.001F && !super.isActive()) {
                return value0;
            }

            if ("rightArm".equals(modelName)) {
                return transformRightArm(type, pt, value0, m, raise);
            }
            if ("leftArm".equals(modelName)) {
                return transformLeftArm(type, pt, value0, m);
            }
            if ("torso".equals(modelName)) {
                return transformTorso(type, pt, value0, m);
            }
            return value0;
        }

        private Vec3f transformRightArm(TransformType type, float pt, Vec3f value0, MotionSample m, float raise) {
            if (raise <= 0.001F && !super.isActive()) {
                return value0;
            }
            float activeAim = Math.max(m.aim(), m.entityControl());
            float castWeight = Math.max(
                    m.splitStance(),
                    Math.max(m.singleThrust(), Math.max(m.throwStance(), m.barrageStance())));
            float pointBlend = Mth.clamp(Math.max(activeAim, castWeight), 0.0F, 1.0F);
            float pureShard = m.shardHold() * (1.0F - pointBlend);

            if (type == TransformType.BEND) {
                // 松键托浮呈柔和弯肘，实体控物紧绷抓握，抓取回拉加深屈肘，推掌爆发瞬间伸直展臂。
                float baseBend = Mth.lerp(pointBlend, -0.30F, -0.15F)
                        - m.entityControl() * 0.19F
                        - m.splitPull() * 0.30F
                        - m.throwWindup() * 0.24F
                        + m.singleThrust() * 0.18F
                        + m.throwThrust() * 0.22F
                        + m.barragePulse() * 0.14F
                        + m.breathLag() * 0.025F;
                float clampedBend = Mth.clamp(baseBend, -0.58F, 0.06F);
                return new Vec3f(
                        Mth.lerp(raise, value0.getX(), 0.0F),
                        Mth.lerp(raise, value0.getY(), clampedBend),
                        value0.getZ());
            }

            if (type == TransformType.POSITION) {
                // playerAnimator 的 POSITION 返回含原版肩部枢轴 (-5, 2, 0) 的绝对坐标；
                // 先减去默认枢轴提取纯位移增量，再叠加躯干拧转的 5px 肩部圆弧跟随，避免脱臼且兼容宽/细臂与潜行。
                final Vec3f rightDefaultPivot = new Vec3f(-5.0F, 2.0F, 0.0F);
                Vec3f clipPos = super.get3DTransform("rightArm", TransformType.POSITION, pt, rightDefaultPivot);
                float deltaX = clipPos.getX() - rightDefaultPivot.getX();
                float deltaY = clipPos.getY() - rightDefaultPivot.getY();
                float deltaZ = clipPos.getZ() - rightDefaultPivot.getZ();
                if (getAnimation() == null && !super.isActive()) {
                    float[] fallback = computeFallbackRightArm(m, 0.0F, 0.0F);
                    deltaZ += fallback[3] * raise;
                }
                float torsoYaw = computeTorsoYawOffset(pt, m);
                float arcX = (1.0F - Mth.cos(torsoYaw)) * 5.0F;
                float arcZ = Mth.sin(torsoYaw) * 5.0F;
                float finalX = Mth.clamp(deltaX + arcX, -0.35F, 0.90F);
                float finalY = Mth.clamp(deltaY - m.breathLag() * 0.12F * raise, -0.50F, 0.45F);
                float finalZ = Mth.clamp(deltaZ + arcZ - m.distanceNudge() * 0.45F, -1.35F, 0.95F);
                return new Vec3f(value0.getX() + finalX, value0.getY() + finalY, value0.getZ() + finalZ);
            }

            if (type != TransformType.ROTATION) {
                return value0;
            }

            float bodyYaw = Mth.rotLerp(pt, player.yBodyRotO, player.yBodyRot);
            float headYawRad = Mth.wrapDegrees(player.getViewYRot(pt) - bodyYaw) * Mth.DEG_TO_RAD;
            float viewPitchRad = Mth.clamp(player.getViewXRot(pt) * Mth.DEG_TO_RAD, -1.45F, 1.45F);
            float clampedYaw = Mth.clamp(headYawRad, -0.95F, 0.95F);

            if (getAnimation() != null || super.isActive()) {
                Vec3f clipRot = super.get3DTransform("rightArm", TransformType.ROTATION, pt, value0);
                // 实时视线跟踪：引导/控物/发射严格对准准星俯仰偏航，松键托浮仅柔和随动避免挡视野。
                float pitchFollow = Mth.lerp(pointBlend, 0.36F, 1.0F) * raise;
                float yawFollow = Mth.lerp(pointBlend, 0.28F, 1.0F) * raise;
                // 松键托浮奔跑时融入极轻的步态随摆，避免身体跑动而右臂像铁棍一样锁死；空中飞行时自动收敛避免叠加飞行臂架角。
                float groundBlend = 1.0F - flightWeight(player, pt);
                float strideRide = Mth.clamp(value0.getX(), -0.80F, 0.80F) * 0.16F * pureShard * groundBlend;
                float dynX = viewPitchRad * pitchFollow
                        + strideRide
                        + m.breathLag() * 0.022F * raise
                        - m.distanceNudge() * 0.12F
                        + m.pitchInertia() * 0.09F * raise;
                float dynY = clampedYaw * yawFollow
                        + m.barrageSwing() * 0.07F
                        + m.yawInertia() * 0.11F * raise;
                float dynZ = m.breathLag() * 0.016F * raise + m.barrageSwing() * 0.05F;
                return new Vec3f(clipRot.getX() + dynX, clipRot.getY() + dynY, clipRot.getZ() + dynZ);
            }

            // 当关键帧资源尚未加载或被覆盖时，使用同构程序化曲线无缝兜底。
            float[] fallback = computeFallbackRightArm(m, viewPitchRad, headYawRad);
            float groundBlend = 1.0F - flightWeight(player, pt);
            float strideRide = Mth.clamp(value0.getX(), -0.80F, 0.80F) * 0.16F * pureShard * groundBlend;
            return new Vec3f(
                    Mth.lerp(raise, value0.getX(), fallback[0] + strideRide),
                    Mth.lerp(raise, value0.getY(), fallback[1]),
                    Mth.lerp(raise, value0.getZ(), fallback[2]));
        }

        private Vec3f transformLeftArm(TransformType type, float pt, Vec3f value0, MotionSample m) {
            if (!isLeftHandEmpty(player)) {
                return value0;
            }
            float focus = m.focusWeight();
            if (focus <= 0.001F && !super.isActive()) {
                return value0;
            }
            // 普通右键引导奔跑时略微让位给自然摆臂；空中飞行时收窄让位幅度，保持清晰利落的空中施法辅控剪影。
            float moveYieldCap = Mth.lerp(flightWeight(player, pt), 0.38F, 0.18F);
            float sprintYield = 1.0F - moveYieldCap * m.moveRatio() * (1.0F - m.entityControl()) * (1.0F - m.barrageStance());
            float leftWeight = Mth.clamp(focus * sprintYield, 0.0F, 1.0F);

            if (type == TransformType.BEND) {
                float targetBend = -0.14F * m.aim()
                        - 0.46F * m.entityControl()
                        - 0.34F * m.barrageStance()
                        - 0.28F * m.splitPull()
                        - 0.12F * m.throwStance();
                return new Vec3f(
                        Mth.lerp(leftWeight, value0.getX(), 0.0F),
                        Mth.lerp(leftWeight, value0.getY(), Mth.clamp(targetBend, -0.55F, 0.0F)),
                        value0.getZ());
            }

            if (type == TransformType.POSITION) {
                // 左臂同样减去默认肩部枢轴 (+5, 2, 0) 提取纯位移增量，并按躯干拧转做对称圆弧贴合。
                final Vec3f leftDefaultPivot = new Vec3f(5.0F, 2.0F, 0.0F);
                Vec3f clipPos = super.get3DTransform("leftArm", TransformType.POSITION, pt, leftDefaultPivot);
                float deltaX = (clipPos.getX() - leftDefaultPivot.getX()) * sprintYield;
                float deltaY = (clipPos.getY() - leftDefaultPivot.getY() - m.breathLag() * 0.10F * m.entityControl()) * sprintYield;
                float deltaZ = (clipPos.getZ() - leftDefaultPivot.getZ() - m.distanceNudge() * 0.30F * m.entityControl()) * sprintYield;
                float torsoYaw = computeTorsoYawOffset(pt, m);
                float arcX = -(1.0F - Mth.cos(torsoYaw)) * 5.0F;
                float arcZ = -Mth.sin(torsoYaw) * 5.0F;
                float finalX = Mth.clamp(deltaX + arcX, -0.90F, 0.35F);
                float finalY = Mth.clamp(deltaY, -0.50F, 0.45F);
                float finalZ = Mth.clamp(deltaZ + arcZ, -1.25F, 0.95F);
                return new Vec3f(value0.getX() + finalX, value0.getY() + finalY, value0.getZ() + finalZ);
            }

            if (type != TransformType.ROTATION) {
                return value0;
            }

            if (getAnimation() != null || super.isActive()) {
                Vec3f clipRot = super.get3DTransform("leftArm", TransformType.ROTATION, pt, value0);
                float dynX = m.breathLag() * 0.025F * leftWeight
                        - m.distanceNudge() * 0.08F * m.entityControl()
                        + m.pitchInertia() * 0.06F * m.entityControl();
                float dynY = -m.yawInertia() * 0.09F * leftWeight;
                float dynZ = -m.breathLag() * 0.02F * leftWeight - m.barrageSwing() * 0.05F;
                return new Vec3f(
                        Mth.lerp(sprintYield, value0.getX(), clipRot.getX() + dynX),
                        Mth.lerp(sprintYield, value0.getY(), clipRot.getY() + dynY),
                        Mth.lerp(sprintYield, value0.getZ(), clipRot.getZ() + dynZ));
            }

            // 兜底程序化左臂：实体控物时抬至胸侧辅控，重推时后掠反平衡。
            float targetX = 0.16F * m.aim()
                    - 1.02F * m.entityControl()
                    - 0.72F * m.barrageStance()
                    - 0.52F * m.splitPull()
                    + 0.32F * m.singleThrust()
                    + 0.56F * m.throwThrust();
            float targetY = 0.42F * m.entityControl() + 0.28F * m.barrageStance() + 0.20F * m.splitPull();
            float targetZ = -0.18F * m.aim() - 0.36F * m.entityControl() - 0.34F * m.barrageStance() - 0.36F * m.throwThrust();
            return new Vec3f(
                    Mth.lerp(leftWeight, value0.getX(), targetX),
                    Mth.lerp(leftWeight, value0.getY(), targetY),
                    Mth.lerp(leftWeight, value0.getZ(), targetZ));
        }

        private Vec3f transformTorso(TransformType type, float pt, Vec3f value0, MotionSample m) {
            if (type != TransformType.ROTATION) {
                return value0;
            }
            float focus = m.focusWeight();
            if (focus <= 0.001F && !super.isActive()) {
                return value0;
            }
            // 以增量方式叠加在原版躯干旋转上，避免潜行或游泳时把弯腰躯干强行拉直导致腿身脱节。
            float crouchAtten = (player.isCrouching() || player.isSwimming()) ? 0.55F : 1.0F;
            Vec3f clipDelta = super.get3DTransform("torso", TransformType.ROTATION, pt, Vec3f.ZERO);
            float addX = clipDelta.getX();
            float addY = clipDelta.getY();
            float addZ = clipDelta.getZ();

            if (getAnimation() == null && !super.isActive()) {
                addX = (0.03F * m.aim() - 0.08F * m.entityControl()
                        + 0.08F * m.singleThrust() + 0.14F * m.throwThrust() - 0.12F * m.throwWindup()
                        - 0.10F * m.splitPull() + 0.09F * m.barrageStance());
                addY = (0.13F * m.aim() + 0.09F * m.entityControl()
                        - 0.19F * m.singleThrust() - 0.28F * m.throwThrust() + 0.22F * m.throwWindup()
                        + 0.18F * m.splitPull() - 0.20F * m.barragePulse());
            }

            // 叠加 FA 风格慢呼吸微伏与转头肩部随动（先转头、再带肩）。
            float breathX = m.breath() * 0.018F * focus;
            float turnFollowY = -m.yawInertia() * 0.13F * focus;
            float turnLeanZ = m.yawInertia() * 0.035F * focus;
            return new Vec3f(
                    value0.getX() + (addX + breathX) * crouchAtten,
                    value0.getY() + (addY + turnFollowY) * crouchAtten,
                    value0.getZ() + (addZ + turnLeanZ) * crouchAtten);
        }

        /**
         * 计算当前帧施加在躯干上的偏航旋转增量（弧度），供左右肩部按 5px 半径圆弧贴合胸腔，避免拧腰露缝。
         */
        private float computeTorsoYawOffset(float pt, MotionSample m) {
            float focus = m.focusWeight();
            if (focus <= 0.001F && !super.isActive()) {
                return 0.0F;
            }
            float crouchAtten = (player.isCrouching() || player.isSwimming()) ? 0.55F : 1.0F;
            float addY = super.get3DTransform("torso", TransformType.ROTATION, pt, Vec3f.ZERO).getY();
            if (getAnimation() == null && !super.isActive()) {
                addY = 0.13F * m.aim() + 0.09F * m.entityControl()
                        - 0.19F * m.singleThrust() - 0.28F * m.throwThrust() + 0.22F * m.throwWindup()
                        + 0.18F * m.splitPull() - 0.20F * m.barragePulse();
            }
            float turnFollowY = -m.yawInertia() * 0.13F * focus;
            return (addY + turnFollowY) * crouchAtten;
        }
    }

    /**
     * 对任意 {@link IAnimation} 执行运行时左右镜像反转的轻量包装器，
     * 使左飞 / 左前飞 / 左后飞直接复用右飞 / 右前飞 / 右后飞的关键帧片段并在跨方向切换时无缝交叉淡入。
     */
    private static final class MirroredAnimationWrapper implements IAnimation {
        private final IAnimation delegate;

        MirroredAnimationWrapper(IAnimation delegate) {
            this.delegate = delegate;
        }

        @Override
        public void tick() {
            delegate.tick();
        }

        @Override
        public boolean isActive() {
            return delegate.isActive();
        }

        @Override
        public void setupAnim(float tickDelta) {
            delegate.setupAnim(tickDelta);
        }

        @Override
        public FirstPersonMode getFirstPersonMode(float tickDelta) {
            return delegate.getFirstPersonMode(tickDelta);
        }

        @Override
        public Vec3f get3DTransform(String modelName, TransformType type, float tickDelta, Vec3f value0) {
            String srcBone = JeanGreyTelekinesisMath.mirrorBoneName(modelName);
            return switch (type) {
                case ROTATION -> {
                    Vec3f in = new Vec3f(value0.getX(), -value0.getY(), -value0.getZ());
                    Vec3f out = delegate.get3DTransform(srcBone, TransformType.ROTATION, tickDelta, in);
                    yield new Vec3f(out.getX(), -out.getY(), -out.getZ());
                }
                case POSITION -> {
                    Vec3f in = new Vec3f(-value0.getX(), value0.getY(), value0.getZ());
                    Vec3f out = delegate.get3DTransform(srcBone, TransformType.POSITION, tickDelta, in);
                    yield new Vec3f(-out.getX(), out.getY(), out.getZ());
                }
                case BEND -> {
                    Vec3f in = new Vec3f(-value0.getX(), value0.getY(), value0.getZ());
                    Vec3f out = delegate.get3DTransform(srcBone, TransformType.BEND, tickDelta, in);
                    yield new Vec3f(-out.getX(), out.getY(), out.getZ());
                }
                default -> delegate.get3DTransform(srcBone, type, tickDelta, value0);
            };
        }
    }

    /**
     * 驱动第三人称及联机他视角下琴·葛蕾 8 向念力飞行（悬停 + 前/后/左/右/四斜向，左右镜像复用）
     * 与 FA 风格程序化悬浮呼吸、升降俯仰与转向侧倾的全身轨道。
     */
    private static final class FlightTrack extends ModifierLayer<IAnimation> {
        private final AbstractClientPlayer player;
        private final float phaseOffset;
        private JeanGreyTelekinesisMath.FlightDirection currentDir;

        private float prevWeight;
        private float currWeight;
        private boolean hasSensors;
        private double prevX;
        private double prevY;
        private double prevZ;
        private float smoothForward;
        private float smoothRight;
        private float prevVertical;
        private float currVertical;
        private float yawDrag;
        private float prevTurnBank;
        private float currTurnBank;

        FlightTrack(AbstractClientPlayer player) {
            this.player = player;
            this.phaseOffset = (Math.abs(player.getId()) * 2.137F) % Mth.TWO_PI;
        }

        boolean eligible() {
            return player.isAlive()
                    && !player.isRemoved()
                    && !player.isSpectator()
                    && !player.isPassenger()
                    && !player.isSleeping()
                    && !player.isSwimming()
                    && !player.isFallFlying()
                    && !player.isAutoSpinAttack();
        }

        float weight(float partialTick) {
            float raw = Mth.clamp(Mth.lerp(partialTick, prevWeight, currWeight), 0.0F, 1.0F);
            return raw * raw * (3.0F - 2.0F * raw);
        }

        float hoverBobBlocks(float partialTick) {
            if (!eligible()) {
                return 0.0F;
            }
            float w = weight(partialTick);
            if (w <= 0.001F) {
                return 0.0F;
            }
            float time = (player.tickCount + partialTick) * 0.13F + phaseOffset;
            float breath = JeanGreyTelekinesisMath.asymmetricBreathWave(time);
            float speedRatio = Mth.clamp(Mth.sqrt(smoothForward * smoothForward + smoothRight * smoothRight) * 3.2F, 0.0F, 1.0F);
            // playerAnimator 的 body POSITION 单位为方块（1 格 = 16 像素），0.048 格约 ±0.77 像素，
            // 呈现出 FA 风格克制轻盈的悬浮呼吸起伏；加速移动时收敛以稳定重心。
            return breath * 0.048F * (1.0F - 0.48F * speedRatio) * w;
        }

        @Override
        public boolean isActive() {
            if (!eligible()) {
                return false;
            }
            return prevWeight > 0.0F
                    || currWeight > 0.0F
                    || JeanGreyClient.isFlying(player)
                    || super.isActive();
        }

        @Override
        public void tick() {
            super.tick();
            prevWeight = currWeight;
            prevVertical = currVertical;
            prevTurnBank = currTurnBank;

            boolean flying = eligible() && JeanGreyClient.isFlying(player);
            currWeight = flying
                    ? Math.min(1.0F, currWeight + 0.16F)
                    : Math.max(0.0F, currWeight - 0.14F);

            updateMotionSensors(flying);

            if (!flying) {
                if (currentDir != null) {
                    currentDir = null;
                    replaceAnimationWithFade(AbstractFadeModifier.standardFadeIn(6, Ease.INOUTSINE), null);
                }
                return;
            }

            JeanGreyTelekinesisMath.FlightDirection desired = JeanGreyTelekinesisMath.resolveFlightDirection(
                    smoothForward, smoothRight, currentDir);
            if (desired != currentDir) {
                int fadeTicks = currentDir == null ? 6 : 4;
                currentDir = desired;
                var clip = PlayerAnimationRegistry.getAnimation(XGeneration.id(desired.clipName()));
                IAnimation anim = null;
                if (clip != null) {
                    IAnimation base = new KeyframeAnimationPlayer(clip).setFirstPersonMode(FirstPersonMode.VANILLA);
                    anim = desired.mirrored() ? new MirroredAnimationWrapper(base) : base;
                }
                replaceAnimationWithFade(AbstractFadeModifier.standardFadeIn(fadeTicks, Ease.INOUTSINE), anim);
            }
        }

        private void updateMotionSensors(boolean flying) {
            double x = player.getX();
            double y = player.getY();
            double z = player.getZ();
            float bodyYaw = Float.isFinite(player.yBodyRot) ? player.yBodyRot : player.getYRot();
            if (!hasSensors) {
                prevX = x;
                prevY = y;
                prevZ = z;
                yawDrag = bodyYaw;
                hasSensors = true;
                return;
            }

            double dx = x - prevX;
            double dy = y - prevY;
            double dz = z - prevZ;
            prevX = x;
            prevY = y;
            prevZ = z;

            double horiz = Math.hypot(dx, dz);
            if (horiz > 4.0 || Math.abs(dy) > 4.0) {
                dx = dy = dz = 0.0;
            }

            double targetFwd = 0.0;
            double targetRight = 0.0;
            if (flying) {
                double[] local = JeanGreyTelekinesisMath.worldDeltaToLocalHorizontal(dx, dz, bodyYaw);
                targetFwd = local[0];
                targetRight = local[1];
                // 本地玩家融合按键意图，使 8 向切换跟手无延迟，同时保留真实惯性过渡。
                Minecraft mc = Minecraft.getInstance();
                if (player == mc.player && mc.player != null && mc.player.input != null) {
                    float inFwd = mc.player.input.forwardImpulse;
                    float inRight = -mc.player.input.leftImpulse;
                    if (Math.abs(inFwd) > 0.05F || Math.abs(inRight) > 0.05F) {
                        targetFwd = targetFwd * 0.45 + inFwd * 0.22;
                        targetRight = targetRight * 0.45 + inRight * 0.22;
                    }
                }
            }

            float horizRate = (targetFwd == 0.0 && targetRight == 0.0) ? 0.26F : 0.42F;
            smoothForward = Mth.lerp(horizRate, smoothForward, (float) targetFwd);
            smoothRight = Mth.lerp(horizRate, smoothRight, (float) targetRight);

            float targetVert = flying ? Mth.clamp((float) (dy * 3.2), -1.0F, 1.0F) : 0.0F;
            currVertical = Mth.lerp(0.28F, currVertical, targetVert);

            float yawDiff = Mth.wrapDegrees(bodyYaw - yawDrag);
            yawDrag = Mth.wrapDegrees(yawDrag + yawDiff * 0.34F);
            float targetBank = flying ? Mth.clamp(yawDiff / 24.0F, -1.0F, 1.0F) : 0.0F;
            currTurnBank = Mth.lerp(0.30F, currTurnBank, targetBank);
        }

        @Override
        public FirstPersonMode getFirstPersonMode(float tickDelta) {
            return FirstPersonMode.VANILLA;
        }

        @Override
        public Vec3f get3DTransform(String modelName, TransformType type, float tickDelta, Vec3f value0) {
            if (!eligible() || FirstPersonMode.isFirstPersonPass() || "head".equals(modelName)) {
                return value0;
            }
            float pt = Mth.clamp(tickDelta, 0.0F, 1.0F);
            float w = weight(pt);
            if (w <= 0.001F && !super.isActive()) {
                return value0;
            }

            float time = (player.tickCount + pt) * 0.13F + phaseOffset;
            float breath = JeanGreyTelekinesisMath.asymmetricBreathWave(time);
            float breathLag = JeanGreyTelekinesisMath.asymmetricBreathWave(time - 0.35F);
            float vert = Mth.lerp(pt, prevVertical, currVertical);
            float turnBank = Mth.lerp(pt, prevTurnBank, currTurnBank);
            float speedRatio = Mth.clamp(Mth.sqrt(smoothForward * smoothForward + smoothRight * smoothRight) * 3.2F, 0.0F, 1.0F);

            if (type == TransformType.POSITION) {
                if ("body".equals(modelName)) {
                    return new Vec3f(value0.getX(), value0.getY() + hoverBobBlocks(pt), value0.getZ());
                }
                // 保持手臂/躯干/双腿默认枢轴不变，确保零肩部脱臼并与上层念力位移完全兼容。
                return value0;
            }

            if (type == TransformType.BEND) {
                if (!isArmFreeForFlight(player, modelName, pt)) {
                    return value0;
                }
                boolean mirror = currentDir != null && currentDir.mirrored();
                JeanGreyTelekinesisMath.FlightDirection safeDir = currentDir == null
                        ? JeanGreyTelekinesisMath.FlightDirection.HOVER
                        : currentDir;
                // 双腿保持左右完全对称的轻柔悬浮屈膝，避免一屈一直或错步造成的腰腿割裂感。
                float symKnee = switch (safeDir) {
                    case FORWARD, FORWARD_RIGHT, FORWARD_LEFT -> 0.18F;
                    case BACKWARD -> 0.22F;
                    case BACKWARD_RIGHT, BACKWARD_LEFT -> 0.20F;
                    case RIGHT, LEFT -> 0.15F;
                    case HOVER -> 0.14F;
                };
                return switch (modelName) {
                    case "rightLeg", "leftLeg" -> {
                        float bend = (symKnee + 0.015F * breathLag) * w;
                        yield new Vec3f(Mth.lerp(w, value0.getX(), 0.0F), Mth.lerp(w, value0.getY(), bend), value0.getZ());
                    }
                    case "rightArm" -> {
                        float elbow = ((mirror ? -0.18F : -0.24F) + 0.04F * speedRatio + 0.03F * breathLag) * w;
                        yield new Vec3f(Mth.lerp(w, value0.getX(), 0.0F), Mth.lerp(w, value0.getY(), elbow), value0.getZ());
                    }
                    case "leftArm" -> {
                        float elbow = ((mirror ? -0.24F : -0.18F) + 0.04F * speedRatio - 0.025F * breathLag) * w;
                        yield new Vec3f(Mth.lerp(w, value0.getX(), 0.0F), Mth.lerp(w, value0.getY(), elbow), value0.getZ());
                    }
                    default -> value0;
                };
            }

            if (type != TransformType.ROTATION) {
                return value0;
            }
            if (!isArmFreeForFlight(player, modelName, pt)) {
                return value0;
            }

            float tkFocus = telekinesisFocus(player, pt);
            float castSteady = 1.0F - 0.35F * tkFocus;
            Vec3f clipRot = super.get3DTransform(modelName, TransformType.ROTATION, pt, value0);
            return switch (modelName) {
                case "body" -> {
                    // AnimationApplier 坐标系中 body.x > 0 为昂胸后仰、body.z < 0 为向右压弯；
                    // 全部站立倾角、悬浮微息与转弯压弯统一由整体根骨骼 body 驱动，保证躯干与双腿严丝合缝零错位。
                    float vertPitch = vert >= 0.0F ? vert * 0.065F : vert * 0.045F;
                    float pitchMod = (vertPitch + breath * 0.014F) * w;
                    float rollMod = (-turnBank * 0.105F * castSteady) * w;
                    float yawOut = clipRot.getY() * (1.0F - 0.45F * tkFocus);
                    yield new Vec3f(clipRot.getX() + pitchMod, yawOut, clipRot.getZ() + rollMod);
                }
                // torso 枢轴位于颈部 (0,0,0) 而非腰部 (0,12,0)，飞行中保持严格零倾斜，杜绝腰底相对双腿髋部错位。
                case "torso" -> clipRot;
                case "rightArm" -> new Vec3f(
                        clipRot.getX() + (breathLag * 0.030F - vert * 0.075F) * w,
                        clipRot.getY(),
                        clipRot.getZ() + (breathLag * 0.032F + Math.max(0.0F, -vert) * 0.085F) * w);
                case "leftArm" -> new Vec3f(
                        clipRot.getX() + (breathLag * 0.030F - vert * 0.075F) * w,
                        clipRot.getY(),
                        clipRot.getZ() - (breathLag * 0.032F + Math.max(0.0F, -vert) * 0.085F) * w);
                case "rightLeg", "leftLeg" -> new Vec3f(
                        clipRot.getX() + (breathLag * 0.018F + vert * 0.055F) * w,
                        clipRot.getY(),
                        clipRot.getZ());
                default -> clipRot;
            };
        }
    }
}
