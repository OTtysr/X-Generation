package dev.xgeneration.blackbolt;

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
 * Custom Palladium player animations for Black Bolt:
 *  - Regal outstretched gliding arms (matching Flight.bbmodel ±66 deg spread wings!) when flying
 *  - Braced Whisper charge & vocal release
 *  - Lunging King's Fist electron haymaker
 *  - Focused Tuning Fork forehead beam stance
 *  - Dramatic Roar inhale -> wide-armed Destructive Roar unleash
 */
public final class BlackBoltAnimation extends PalladiumAnimation {
    private static final Map<Integer, ActivePose> POSES = new HashMap<>();

    private static final class ActivePose {
        BlackBoltFx.Pose pose;
        long startTick;
        int duration;

        ActivePose(BlackBoltFx.Pose pose, long startTick, int duration) {
            this.pose = pose;
            this.startTick = startTick;
            this.duration = Math.max(1, duration);
        }
    }

    private BlackBoltAnimation() {
        super(43);
    }

    static void register() {
        PalladiumClientEvents.REGISTER_ANIMATIONS.register(registry ->
            registry.accept(XGeneration.id("black_bolt_skills"), new BlackBoltAnimation()));
    }

    static void clear() {
        POSES.clear();
    }

    static void onPose(BlackBoltFx.PosePacket pkt) {
        var level = Minecraft.getInstance().level;
        if (level == null) return;
        long now = level.getGameTime();
        if (pkt.pose() == BlackBoltFx.Pose.NONE || pkt.durationTicks() <= 0) {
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

        // 1. Active skill pose takes priority over idle flight pose
        ActivePose ap = POSES.get(player.getId());
        if (ap != null) {
            float age = (level.getGameTime() - ap.startTick) + partialTicks;
            if (age > ap.duration) {
                POSES.remove(player.getId());
            } else {
                float t = Mth.clamp(age / ap.duration, 0f, 1f);
                float w = t < 0.16f ? t / 0.16f : (t > 0.80f ? (1f - t) / 0.20f : 1f);
                if (w > 0.01f) {
                    applySkillPose(builder, ap.pose, age, t, w, firstPerson);
                    return;
                }
            }
        }

        // 2. Iconic outstretched gliding wings pose when Black Bolt is flying (matches Flight.bbmodel!)
        if (!firstPerson.firstPerson() && BlackBolt.worn(player) && BlackBoltClient.isFlying(player.getId())) {
            double hSpeed = player.getDeltaMovement().horizontalDistance();
            float glide = Mth.clamp((float) (hSpeed * 2.2), 0f, 1f);
            float armSpread = Mth.lerp(glide, 58f, 68f);
            float forwardTilt = Mth.lerp(glide, -5f, -18f);

            builder.get(PlayerModelPart.BODY)
                .rotateXDegrees(forwardTilt)
                .animate(Easing.INOUTSINE, 0.85f);
            builder.get(PlayerModelPart.HEAD)
                .rotateXDegrees(-forwardTilt * 0.75f)
                .animate(Easing.INOUTSINE, 0.85f);
            builder.get(PlayerModelPart.RIGHT_ARM)
                .setXRotDegrees(6f * glide)
                .setZRotDegrees(armSpread)
                .animate(Easing.INOUTSINE, 0.85f);
            builder.get(PlayerModelPart.LEFT_ARM)
                .setXRotDegrees(6f * glide)
                .setZRotDegrees(-armSpread)
                .animate(Easing.INOUTSINE, 0.85f);
            builder.get(PlayerModelPart.RIGHT_LEG)
                .setXRotDegrees(10f + 12f * glide)
                .setZRotDegrees(5f)
                .animate(Easing.INOUTSINE, 0.85f);
            builder.get(PlayerModelPart.LEFT_LEG)
                .setXRotDegrees(6f + 10f * glide)
                .setZRotDegrees(-5f)
                .animate(Easing.INOUTSINE, 0.85f);
        }
    }

    private static void applySkillPose(Builder b, BlackBoltFx.Pose pose, float age, float t, float w, FirstPersonContext fp) {
        switch (pose) {
            case WHISPER_CHARGE -> {
                if (fp.firstPerson()) return;
                b.get(PlayerModelPart.RIGHT_ARM).setXRotDegrees(-18f).setZRotDegrees(20f).animate(Easing.INOUTSINE, w);
                b.get(PlayerModelPart.LEFT_ARM).setXRotDegrees(-18f).setZRotDegrees(-20f).animate(Easing.INOUTSINE, w);
                b.get(PlayerModelPart.HEAD).rotateXDegrees(-6f * w).animate(Easing.INOUTSINE, w);
            }
            case WHISPER_RELEASE -> {
                if (fp.firstPerson()) return;
                b.get(PlayerModelPart.BODY).rotateXDegrees(6f * w).animate(Easing.OUTEXPO, w);
                b.get(PlayerModelPart.RIGHT_ARM).setXRotDegrees(-12f).setZRotDegrees(42f).animate(Easing.OUTEXPO, w);
                b.get(PlayerModelPart.LEFT_ARM).setXRotDegrees(-12f).setZRotDegrees(-42f).animate(Easing.OUTEXPO, w);
            }
            case KINGS_FIST -> {
                float punch = Mth.clamp(t * 2.4f, 0f, 1f);
                b.get(PlayerModelPart.RIGHT_ARM)
                    .setXRotDegrees(Mth.lerp(punch, -28f, -108f))
                    .setYRotDegrees(-14f)
                    .setZRotDegrees(8f)
                    .animate(Easing.OUTEXPO, w);
                b.get(PlayerModelPart.LEFT_ARM)
                    .setXRotDegrees(28f)
                    .setZRotDegrees(-26f)
                    .animate(Easing.OUTEXPO, w);
                if (!fp.firstPerson()) {
                    b.get(PlayerModelPart.BODY).rotateXDegrees(-14f * punch * w).animate(Easing.OUTEXPO, w);
                    b.get(PlayerModelPart.CHEST).rotateYDegrees(-22f * punch * w).animate(Easing.OUTEXPO, w);
                }
            }
            case FORK_BEAM -> {
                if (fp.firstPerson()) return;
                b.get(PlayerModelPart.RIGHT_ARM).setXRotDegrees(-16f).setZRotDegrees(34f).animate(Easing.OUTCUBIC, w);
                b.get(PlayerModelPart.LEFT_ARM).setXRotDegrees(-16f).setZRotDegrees(-34f).animate(Easing.OUTCUBIC, w);
            }
            case ROAR_INHALE -> {
                if (fp.firstPerson()) return;
                float swell = Mth.clamp(t, 0f, 1f);
                b.get(PlayerModelPart.BODY).rotateXDegrees(12f * swell * w).animate(Easing.INOUTSINE, w);
                b.get(PlayerModelPart.HEAD).rotateXDegrees(-12f * swell * w).animate(Easing.INOUTSINE, w);
                b.get(PlayerModelPart.RIGHT_ARM).setXRotDegrees(-35f * swell).setZRotDegrees(28f + 22f * swell).animate(Easing.INOUTSINE, w);
                b.get(PlayerModelPart.LEFT_ARM).setXRotDegrees(-35f * swell).setZRotDegrees(-28f - 22f * swell).animate(Easing.INOUTSINE, w);
            }
            case ROAR_UNLEASH -> {
                if (fp.firstPerson()) return;
                float vib = Mth.sin(age * 3.6f) * 3.5f;
                b.get(PlayerModelPart.BODY).rotateXDegrees((14f + vib * 0.4f) * w).animate(Easing.OUTEXPO, w);
                b.get(PlayerModelPart.HEAD).rotateXDegrees((-10f + vib) * w).animate(Easing.OUTEXPO, w);
                b.get(PlayerModelPart.RIGHT_ARM).setXRotDegrees(18f).setZRotDegrees(74f + vib).animate(Easing.OUTEXPO, w);
                b.get(PlayerModelPart.LEFT_ARM).setXRotDegrees(18f).setZRotDegrees(-74f - vib).animate(Easing.OUTEXPO, w);
            }
            default -> {}
        }
    }
}
