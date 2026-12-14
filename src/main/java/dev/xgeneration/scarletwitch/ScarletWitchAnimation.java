package dev.xgeneration.scarletwitch;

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
 * Bespoke MCU-style Chaos Magic animations for Scarlet Witch (both 1st-person & 3rd-person):
 *  - Alternating hex-weaving palm throws & double-helix converging beam
 *  - Outstretched telekinetic grab & dramatic inward two-hand Reality Crush
 *  - Regal staggered-knee Scarlet Levitation with hypnotic weaving hands
 *  - Cross-arm Runic Ward expansion & forward Hex Shield hold
 *  - Hands-together gather -> violent wide two-arm Reality Rift tear
 *  - Skyward Chaos Ascension levitation & "No More..." Finale burst
 */
public final class ScarletWitchAnimation extends PalladiumAnimation {
    private static final Map<Integer, ActivePose> POSES = new HashMap<>();

    private static final class ActivePose {
        ScarletWitchFx.Pose pose;
        long startTick;
        int duration;

        ActivePose(ScarletWitchFx.Pose pose, long startTick, int duration) {
            this.pose = pose;
            this.startTick = startTick;
            this.duration = Math.max(1, duration);
        }
    }

    private ScarletWitchAnimation() {
        super(45);
    }

    static void register() {
        PalladiumClientEvents.REGISTER_ANIMATIONS.register(registry ->
            registry.accept(XGeneration.id("scarlet_witch_skills"), new ScarletWitchAnimation()));
    }

    static void clear() {
        POSES.clear();
    }

    static void onPose(ScarletWitchFx.PosePacket pkt) {
        var level = Minecraft.getInstance().level;
        if (level == null) return;
        long now = level.getGameTime();
        if (pkt.pose() == ScarletWitchFx.Pose.NONE || pkt.durationTicks() <= 0) {
            POSES.remove(pkt.entityId());
            return;
        }
        POSES.put(pkt.entityId(), new ActivePose(pkt.pose(), now, pkt.durationTicks()));
    }

    @Override
    public void animate(Builder builder, AbstractClientPlayer player, HumanoidModel<?> model,
                        FirstPersonContext firstPerson, float partialTicks) {
        var level = Minecraft.getInstance().level;
        if (level == null) return;

        // 1. Active skill animation takes priority
        ActivePose ap = POSES.get(player.getId());
        if (ap != null) {
            float age = (level.getGameTime() - ap.startTick) + partialTicks;
            if (age > ap.duration) {
                POSES.remove(player.getId());
            } else {
                float t = Mth.clamp(age / ap.duration, 0f, 1f);
                float w = t < 0.16f ? t / 0.16f : (t > 0.78f ? (1f - t) / 0.22f : 1f);
                if (w > 0.01f) {
                    applySkillPose(builder, ap.pose, age, t, w, firstPerson);
                    return;
                }
            }
        }

        // 2. Iconic MCU Scarlet Levitation & Chaos Hover posture!
        if (!firstPerson.firstPerson() && ScarletWitch.worn(player)
            && (ScarletWitchClient.isFlying(player.getId()) || ScarletWitchClient.isChaosForm(player.getId()))) {
            float time = player.tickCount + partialTicks;
            boolean chaos = ScarletWitchClient.isChaosForm(player.getId());
            double hSpeed = player.getDeltaMovement().horizontalDistance();
            float glide = Mth.clamp((float) (hSpeed * 2.2), 0f, 1f);
            float wave = Mth.sin(time * 0.16f);
            float wave2 = Mth.cos(time * 0.12f);

            float bodyTilt = Mth.lerp(glide, chaos ? 6f : 3f, -15f);
            builder.get(PlayerModelPart.BODY)
                .rotateXDegrees(bodyTilt)
                .animate(Easing.INOUTSINE, 0.85f);
            builder.get(PlayerModelPart.HEAD)
                .rotateXDegrees(-bodyTilt * 0.7f)
                .animate(Easing.INOUTSINE, 0.85f);

            // Poised MCU hex-weaving arms (wider & more commanding in Chaos Form!)
            float armX = chaos ? -44f : -30f;
            float armZ = chaos ? 42f : 26f;
            builder.get(PlayerModelPart.RIGHT_ARM)
                .setXRotDegrees(armX + wave * 7f)
                .setYRotDegrees(-14f + wave2 * 6f)
                .setZRotDegrees(armZ + wave2 * 5f)
                .animate(Easing.INOUTSINE, 0.85f);
            builder.get(PlayerModelPart.LEFT_ARM)
                .setXRotDegrees(armX - wave * 7f)
                .setYRotDegrees(14f - wave2 * 6f)
                .setZRotDegrees(-armZ - wave2 * 5f)
                .animate(Easing.INOUTSINE, 0.85f);

            // Staggered regal floating legs
            builder.get(PlayerModelPart.RIGHT_LEG)
                .setXRotDegrees(20f + 12f * glide + wave * 3f)
                .setZRotDegrees(5f)
                .animate(Easing.INOUTSINE, 0.85f);
            builder.get(PlayerModelPart.LEFT_LEG)
                .setXRotDegrees(6f + 10f * glide - wave * 3f)
                .setZRotDegrees(-5f)
                .animate(Easing.INOUTSINE, 0.85f);
        }
    }

    private static void applySkillPose(Builder b, ScarletWitchFx.Pose pose, float age, float t, float w, FirstPersonContext fp) {
        switch (pose) {
            case BOLT_RIGHT -> {
                float thrust = Mth.clamp(t * 2.3f, 0f, 1f);
                b.get(PlayerModelPart.RIGHT_ARM)
                    .setXRotDegrees(Mth.lerp(thrust, -45f, -92f))
                    .setYRotDegrees(Mth.lerp(thrust, 18f, -14f))
                    .setZRotDegrees(Mth.lerp(thrust, 28f, 10f))
                    .animate(Easing.OUTEXPO, w);
                if (!fp.firstPerson()) {
                    b.get(PlayerModelPart.LEFT_ARM).setXRotDegrees(-24f).setZRotDegrees(-28f).animate(Easing.INOUTSINE, w);
                    b.get(PlayerModelPart.CHEST).rotateYDegrees(-14f * thrust * w).animate(Easing.OUTEXPO, w);
                }
            }
            case BOLT_LEFT -> {
                float thrust = Mth.clamp(t * 2.3f, 0f, 1f);
                b.get(PlayerModelPart.LEFT_ARM)
                    .setXRotDegrees(Mth.lerp(thrust, -45f, -92f))
                    .setYRotDegrees(Mth.lerp(thrust, -18f, 14f))
                    .setZRotDegrees(Mth.lerp(thrust, -28f, -10f))
                    .animate(Easing.OUTEXPO, w);
                if (!fp.firstPerson()) {
                    b.get(PlayerModelPart.RIGHT_ARM).setXRotDegrees(-24f).setZRotDegrees(28f).animate(Easing.INOUTSINE, w);
                    b.get(PlayerModelPart.CHEST).rotateYDegrees(14f * thrust * w).animate(Easing.OUTEXPO, w);
                }
            }
            case SPIRAL_BEAM -> {
                float vib = Mth.sin(age * 3.8f) * 3.0f;
                b.get(PlayerModelPart.RIGHT_ARM)
                    .setXRotDegrees(-88f + vib)
                    .setYRotDegrees(18f)
                    .setZRotDegrees(14f)
                    .animate(Easing.OUTEXPO, w);
                b.get(PlayerModelPart.LEFT_ARM)
                    .setXRotDegrees(-88f - vib)
                    .setYRotDegrees(-18f)
                    .setZRotDegrees(-14f)
                    .animate(Easing.OUTEXPO, w);
                if (!fp.firstPerson()) {
                    b.get(PlayerModelPart.BODY).rotateXDegrees(6f * w).animate(Easing.OUTEXPO, w);
                }
            }
            case GRAB_HOLD -> {
                float hover = Mth.sin(age * 0.45f) * 4f;
                b.get(PlayerModelPart.RIGHT_ARM)
                    .setXRotDegrees(-84f + hover)
                    .setYRotDegrees(-10f)
                    .setZRotDegrees(18f)
                    .animate(Easing.INOUTSINE, w);
                b.get(PlayerModelPart.LEFT_ARM)
                    .setXRotDegrees(-52f - hover)
                    .setYRotDegrees(14f)
                    .setZRotDegrees(-34f)
                    .animate(Easing.INOUTSINE, w);
            }
            case CRUSH_SLAM -> {
                // Dramatic two-hand inward reality crush!
                float snap = Mth.clamp(t * 2.5f, 0f, 1f);
                b.get(PlayerModelPart.RIGHT_ARM)
                    .setXRotDegrees(Mth.lerp(snap, -84f, -68f))
                    .setYRotDegrees(Mth.lerp(snap, -22f, 44f))
                    .setZRotDegrees(Mth.lerp(snap, 42f, 6f))
                    .animate(Easing.OUTEXPO, w);
                b.get(PlayerModelPart.LEFT_ARM)
                    .setXRotDegrees(Mth.lerp(snap, -84f, -68f))
                    .setYRotDegrees(Mth.lerp(snap, 22f, -44f))
                    .setZRotDegrees(Mth.lerp(snap, -42f, -6f))
                    .animate(Easing.OUTEXPO, w);
                if (!fp.firstPerson()) {
                    b.get(PlayerModelPart.BODY).rotateXDegrees(-8f * snap * w).animate(Easing.OUTEXPO, w);
                }
            }
            case WARD_HOLD -> {
                b.get(PlayerModelPart.RIGHT_ARM).setXRotDegrees(-74f).setYRotDegrees(24f).setZRotDegrees(24f).animate(Easing.INOUTSINE, w);
                b.get(PlayerModelPart.LEFT_ARM).setXRotDegrees(-74f).setYRotDegrees(-24f).setZRotDegrees(-24f).animate(Easing.INOUTSINE, w);
            }
            case WARD_PULSE -> {
                float burst = Mth.clamp(t * 2.2f, 0f, 1f);
                b.get(PlayerModelPart.RIGHT_ARM)
                    .setXRotDegrees(Mth.lerp(burst, -68f, -32f))
                    .setYRotDegrees(Mth.lerp(burst, 35f, -20f))
                    .setZRotDegrees(Mth.lerp(burst, 10f, 74f))
                    .animate(Easing.OUTEXPO, w);
                b.get(PlayerModelPart.LEFT_ARM)
                    .setXRotDegrees(Mth.lerp(burst, -68f, -32f))
                    .setYRotDegrees(Mth.lerp(burst, -35f, 20f))
                    .setZRotDegrees(Mth.lerp(burst, -10f, -74f))
                    .animate(Easing.OUTEXPO, w);
            }
            case RIFT_GATHER -> {
                b.get(PlayerModelPart.RIGHT_ARM).setXRotDegrees(-72f).setYRotDegrees(36f).setZRotDegrees(8f).animate(Easing.INOUTSINE, w);
                b.get(PlayerModelPart.LEFT_ARM).setXRotDegrees(-72f).setYRotDegrees(-36f).setZRotDegrees(-8f).animate(Easing.INOUTSINE, w);
                if (!fp.firstPerson()) {
                    b.get(PlayerModelPart.BODY).rotateXDegrees(-8f * w).animate(Easing.INOUTSINE, w);
                }
            }
            case RIFT_TEAR -> {
                // Violently rip reality apart with wide flung arms!
                float rip = Mth.clamp(t * 2.4f, 0f, 1f);
                b.get(PlayerModelPart.RIGHT_ARM)
                    .setXRotDegrees(Mth.lerp(rip, -72f, -38f))
                    .setYRotDegrees(Mth.lerp(rip, 32f, -36f))
                    .setZRotDegrees(Mth.lerp(rip, 10f, 84f))
                    .animate(Easing.OUTEXPO, w);
                b.get(PlayerModelPart.LEFT_ARM)
                    .setXRotDegrees(Mth.lerp(rip, -72f, -38f))
                    .setYRotDegrees(Mth.lerp(rip, -32f, 36f))
                    .setZRotDegrees(Mth.lerp(rip, -10f, -84f))
                    .animate(Easing.OUTEXPO, w);
                if (!fp.firstPerson()) {
                    b.get(PlayerModelPart.BODY).rotateXDegrees(12f * rip * w).animate(Easing.OUTEXPO, w);
                    b.get(PlayerModelPart.HEAD).rotateXDegrees(-10f * rip * w).animate(Easing.OUTEXPO, w);
                }
            }
            case HEX_ASCEND -> {
                // Iconic Scarlet Witch Chaos Ascension: arms raised skyward, head tilted back in majesty!
                float rise = Mth.clamp(t * 1.5f, 0f, 1f);
                b.get(PlayerModelPart.RIGHT_ARM)
                    .setXRotDegrees(Mth.lerp(rise, -20f, -54f))
                    .setYRotDegrees(-18f)
                    .setZRotDegrees(Mth.lerp(rise, 25f, 72f))
                    .animate(Easing.OUTCUBIC, w);
                b.get(PlayerModelPart.LEFT_ARM)
                    .setXRotDegrees(Mth.lerp(rise, -20f, -54f))
                    .setYRotDegrees(18f)
                    .setZRotDegrees(Mth.lerp(rise, -25f, -72f))
                    .animate(Easing.OUTCUBIC, w);
                if (!fp.firstPerson()) {
                    b.get(PlayerModelPart.BODY).rotateXDegrees(14f * rise * w).animate(Easing.OUTCUBIC, w);
                    b.get(PlayerModelPart.HEAD).rotateXDegrees(-18f * rise * w).animate(Easing.OUTCUBIC, w);
                    b.get(PlayerModelPart.RIGHT_LEG).setXRotDegrees(24f).setZRotDegrees(8f).animate(Easing.OUTCUBIC, w);
                    b.get(PlayerModelPart.LEFT_LEG).setXRotDegrees(10f).setZRotDegrees(-8f).animate(Easing.OUTCUBIC, w);
                }
            }
            case HEX_FINALE -> {
                float blast = Mth.clamp(t * 2.2f, 0f, 1f);
                b.get(PlayerModelPart.RIGHT_ARM)
                    .setXRotDegrees(Mth.lerp(blast, -85f, -15f))
                    .setZRotDegrees(Mth.lerp(blast, 18f, 96f))
                    .animate(Easing.OUTEXPO, w);
                b.get(PlayerModelPart.LEFT_ARM)
                    .setXRotDegrees(Mth.lerp(blast, -85f, -15f))
                    .setZRotDegrees(Mth.lerp(blast, -18f, -96f))
                    .animate(Easing.OUTEXPO, w);
                if (!fp.firstPerson()) {
                    b.get(PlayerModelPart.BODY).rotateXDegrees(16f * blast * w).animate(Easing.OUTEXPO, w);
                    b.get(PlayerModelPart.HEAD).rotateXDegrees(-14f * blast * w).animate(Easing.OUTEXPO, w);
                }
            }
            default -> {}
        }
    }
}
