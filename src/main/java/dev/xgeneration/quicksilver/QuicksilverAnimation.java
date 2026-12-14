package dev.xgeneration.quicksilver;

import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.util.Mth;
import net.threetag.palladium.client.model.animation.PalladiumAnimation;
import net.threetag.palladium.event.PalladiumClientEvents;
import net.threetag.palladium.util.Easing;

import java.util.HashMap;
import java.util.Map;

/**
 * Custom Palladium player animations for Quicksilver:
 *  - Aerodynamic speedster forward lean in Gear 2/3
 *  - High-frequency alternating rapid-punch flurry
 *  - Horizontal flash-dash streak posture
 *  - Arms-out spinning sonic vortex stance
 *  - High-frequency phase-vibration shimmer
 *  - Ground-slam Mach impact stance
 *  - Iconic "hand-to-headphones" Bullet Time activation pose
 */
public final class QuicksilverAnimation extends PalladiumAnimation {
    private static final Map<Integer, ActivePose> POSES = new HashMap<>();

    private static final class ActivePose {
        QuicksilverFx.Pose pose;
        long startTick;
        int duration;
        int gearOrdinal;
        boolean bulletTime;

        ActivePose(QuicksilverFx.Pose pose, long startTick, int duration, int gearOrdinal, boolean bulletTime) {
            this.pose = pose;
            this.startTick = startTick;
            this.duration = Math.max(1, duration);
            this.gearOrdinal = gearOrdinal;
            this.bulletTime = bulletTime;
        }
    }

    private QuicksilverAnimation() {
        super(44);
    }

    static void register() {
        PalladiumClientEvents.REGISTER_ANIMATIONS.register(registry ->
            registry.accept(XGeneration.id("quicksilver_skills"), new QuicksilverAnimation()));
    }

    static void clear() {
        POSES.clear();
    }

    static void onPose(QuicksilverFx.PosePacket pkt) {
        var level = Minecraft.getInstance().level;
        if (level == null) return;
        long now = level.getGameTime();
        if (pkt.pose() == QuicksilverFx.Pose.NONE || pkt.durationTicks() <= 0) {
            POSES.remove(pkt.entityId());
            return;
        }
        ActivePose cur = POSES.get(pkt.entityId());
        if (cur != null && cur.pose == pkt.pose()
            && (pkt.pose() == QuicksilverFx.Pose.SPRINT_LEAN || pkt.pose() == QuicksilverFx.Pose.VORTEX_SPIN)) {
            cur.duration = (int) Math.max(cur.duration, (now - cur.startTick) + pkt.durationTicks());
            cur.gearOrdinal = pkt.gearOrdinal();
            cur.bulletTime = pkt.bulletTime();
            return;
        }
        POSES.put(pkt.entityId(), new ActivePose(pkt.pose(), now, pkt.durationTicks(), pkt.gearOrdinal(), pkt.bulletTime()));
    }

    static boolean shouldLowerGoggles(int entityId) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && mc.player.getId() == entityId) {
            return QuicksilverClient.gear.tier >= 2 || QuicksilverClient.bulletTimeTicks > 0;
        }
        var level = mc.level;
        if (level == null) return false;
        ActivePose ap = POSES.get(entityId);
        if (ap == null) return false;
        if (level.getGameTime() - ap.startTick > ap.duration) {
            POSES.remove(entityId);
            return false;
        }
        return ap.gearOrdinal >= 2 || ap.bulletTime;
    }

    @Override
    public void animate(Builder builder, AbstractClientPlayer player, HumanoidModel<?> model,
                        FirstPersonContext firstPerson, float partialTicks) {
        var level = Minecraft.getInstance().level;
        if (level == null) return;
        ActivePose ap = POSES.get(player.getId());
        if (ap != null) {
            float age = (level.getGameTime() - ap.startTick) + partialTicks;
            if (age > ap.duration) {
                POSES.remove(player.getId());
                ap = null;
            } else if (ap.pose != QuicksilverFx.Pose.SPRINT_LEAN) {
                float t = Mth.clamp(age / ap.duration, 0f, 1f);
                float w = t < 0.15f ? t / 0.15f : (t > 0.80f ? (1f - t) / 0.20f : 1f);
                if (w > 0.01f) {
                    applySkillPose(builder, ap.pose, age, t, w, firstPerson);
                    return;
                }
            }
        }

        // Smooth client-driven athletic sprinter stride when moving fast in Gear 2/3 (synced 1:1 with legs!)
        if (!firstPerson.firstPerson() && Quicksilver.worn(player) && !player.isCrouching() && !player.isSwimming() && !player.isPassenger()) {
            boolean highGear = (player == Minecraft.getInstance().player && QuicksilverClient.gear.tier >= 2)
                || (ap != null && ap.gearOrdinal >= 2);
            float walkAmt = player.walkAnimation.speed(partialTicks);
            if (highGear && walkAmt > 0.22f) {
                float blend = Mth.clamp((walkAmt - 0.22f) / 0.55f, 0f, 1f);
                float walkPos = player.walkAnimation.position(partialTicks);
                float stride = Mth.cos(walkPos * 0.6662f) * walkAmt;

                // Whole-body forward lean via BODY root (-X rot = forward -Z, zero part detachment!)
                builder.get(PlayerModelPart.BODY)
                    .rotateXDegrees(-14.0f * blend)
                    .animate(Easing.INOUTSINE, blend);
                builder.get(PlayerModelPart.HEAD)
                    .rotateXDegrees(12.0f * blend)
                    .animate(Easing.INOUTSINE, blend);
                builder.get(PlayerModelPart.CHEST)
                    .rotateYDegrees(-stride * 7.0f * blend)
                    .animate(Easing.INOUTSINE, blend);
                builder.get(PlayerModelPart.RIGHT_ARM)
                    .setXRotDegrees((-16f - stride * 56f) * blend)
                    .setZRotDegrees(6f * blend)
                    .animate(Easing.INOUTSINE, blend);
                builder.get(PlayerModelPart.LEFT_ARM)
                    .setXRotDegrees((-16f + stride * 56f) * blend)
                    .setZRotDegrees(-6f * blend)
                    .animate(Easing.INOUTSINE, blend);
                builder.get(PlayerModelPart.RIGHT_LEG)
                    .setXRotDegrees((stride * 58f) * blend)
                    .animate(Easing.INOUTSINE, blend);
                builder.get(PlayerModelPart.LEFT_LEG)
                    .setXRotDegrees((-stride * 58f) * blend)
                    .animate(Easing.INOUTSINE, blend);
            }
        }
    }

    private static void applySkillPose(Builder builder, QuicksilverFx.Pose pose, float age, float t, float w,
                                       FirstPersonContext firstPerson) {
        switch (pose) {
            case RAPID_PUNCH -> {
                float flurry = Mth.sin(age * 3.8f);
                builder.get(PlayerModelPart.RIGHT_ARM).setXRotDegrees(-88f + flurry * 34f).setYRotDegrees(-12f).animate(Easing.INOUTSINE, w);
                builder.get(PlayerModelPart.LEFT_ARM).setXRotDegrees(-88f - flurry * 34f).setYRotDegrees(12f).animate(Easing.INOUTSINE, w);
                if (!firstPerson.firstPerson()) {
                    builder.get(PlayerModelPart.BODY).setYRotDegrees(flurry * 18f * w).animate(Easing.INOUTSINE, w);
                }
            }
            case FLASH_THROUGH -> {
                if (firstPerson.firstPerson()) return;
                builder.get(PlayerModelPart.BODY).rotateXDegrees(-20f * w).animate(Easing.OUTEXPO, w);
                builder.get(PlayerModelPart.HEAD).rotateXDegrees(16f * w).animate(Easing.OUTEXPO, w);
                builder.get(PlayerModelPart.RIGHT_ARM).setXRotDegrees(28f * w).setZRotDegrees(14f * w).animate(Easing.OUTEXPO, w);
                builder.get(PlayerModelPart.LEFT_ARM).setXRotDegrees(28f * w).setZRotDegrees(-14f * w).animate(Easing.OUTEXPO, w);
            }
            case VORTEX_SPIN -> {
                float spin = Mth.sin(age * 2.2f);
                builder.get(PlayerModelPart.RIGHT_ARM).setXRotDegrees(-42f).setZRotDegrees(68f + spin * 14f).animate(Easing.INOUTSINE, w);
                builder.get(PlayerModelPart.LEFT_ARM).setXRotDegrees(-42f).setZRotDegrees(-68f - spin * 14f).animate(Easing.INOUTSINE, w);
            }
            case PHASE_VIBRATE -> {
                float jitter = Mth.sin(age * 6.5f) * 6.0f;
                builder.get(PlayerModelPart.RIGHT_ARM).setXRotDegrees(-35f + jitter).setZRotDegrees(22f).animate(Easing.INOUTSINE, w);
                builder.get(PlayerModelPart.LEFT_ARM).setXRotDegrees(-35f - jitter).setZRotDegrees(-22f).animate(Easing.INOUTSINE, w);
            }
            case MACH_SLAM -> {
                float slam = t < 0.45f ? t / 0.45f : 1f;
                builder.get(PlayerModelPart.RIGHT_ARM).setXRotDegrees(Mth.lerp(slam, -135f, -40f)).setZRotDegrees(28f).animate(Easing.OUTEXPO, w);
                builder.get(PlayerModelPart.LEFT_ARM).setXRotDegrees(Mth.lerp(slam, -135f, -40f)).setZRotDegrees(-28f).animate(Easing.OUTEXPO, w);
                if (!firstPerson.firstPerson()) {
                    builder.get(PlayerModelPart.BODY).rotateXDegrees(-18f * slam * w).animate(Easing.OUTEXPO, w);
                }
            }
            case BULLET_TIME_START -> {
                builder.get(PlayerModelPart.RIGHT_ARM).setXRotDegrees(-128f).setYRotDegrees(-26f).setZRotDegrees(-16f).animate(Easing.INOUTSINE, w);
                builder.get(PlayerModelPart.LEFT_ARM).setXRotDegrees(-22f).setZRotDegrees(-12f).animate(Easing.INOUTSINE, w);
            }
            default -> {}
        }
    }
}
