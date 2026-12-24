package dev.xgeneration.cyclops;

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
 * Custom Palladium player animations for ALL 7 Cyclops skill slots (plus sneak variants).
 * Runs natively inside Palladium's PlayerModel + FirstPerson animation pipeline, preserving
 * 100% of the player's own skin, slim/wide arms, outer layers, equipped armor, and 3D Ruby Quartz Visor.
 */
public final class CyclopsAnimation extends PalladiumAnimation {
    private static final Map<Integer, ActivePose> POSES = new HashMap<>();

    private static final class ActivePose {
        CyclopsFx.Pose pose;
        long startTick;
        int duration;
        int gearOrdinal;

        ActivePose(CyclopsFx.Pose pose, long startTick, int duration, int gearOrdinal) {
            this.pose = pose;
            this.startTick = startTick;
            this.duration = Math.max(1, duration);
            this.gearOrdinal = gearOrdinal;
        }
    }

    private CyclopsAnimation() {
        super(45);
    }

    static void register() {
        PalladiumClientEvents.REGISTER_ANIMATIONS.register(registry ->
            registry.accept(XGeneration.id("cyclops_skills"), new CyclopsAnimation()));
    }

    static void clear() {
        POSES.clear();
    }

    static void onPose(CyclopsFx.PosePacket pkt) {
        var level = Minecraft.getInstance().level;
        if (level == null) return;
        long now = level.getGameTime();
        if (pkt.pose() == CyclopsFx.Pose.NONE || pkt.durationTicks() <= 0) {
            POSES.remove(pkt.entityId());
            return;
        }
        ActivePose cur = POSES.get(pkt.entityId());
        // Sustain continuous poses smoothly without resetting startTick
        if (cur != null && cur.pose == pkt.pose() && isContinuous(pkt.pose())) {
            cur.duration = (int) Math.max(cur.duration, (now - cur.startTick) + pkt.durationTicks());
            cur.gearOrdinal = pkt.gearOrdinal();
            return;
        }
        POSES.put(pkt.entityId(), new ActivePose(pkt.pose(), now, pkt.durationTicks(), pkt.gearOrdinal()));
    }

    private static boolean isContinuous(CyclopsFx.Pose pose) {
        return pose == CyclopsFx.Pose.OPTIC_BLAST
            || pose == CyclopsFx.Pose.RICOCHET_AIM
            || pose == CyclopsFx.Pose.VISOR_OFF_CHARGE
            || pose == CyclopsFx.Pose.VISOR_OFF_TORRENT;
    }

    /** Used by CyclopsClient.VisorRenderLayer to lift visor & pulse ruby lens on ANY player. */
    static CyclopsFx.Pose activePoseOf(int entityId) {
        var level = Minecraft.getInstance().level;
        if (level == null) return CyclopsFx.Pose.NONE;
        ActivePose ap = POSES.get(entityId);
        if (ap == null) return CyclopsFx.Pose.NONE;
        if (level.getGameTime() - ap.startTick > ap.duration) {
            POSES.remove(entityId);
            return CyclopsFx.Pose.NONE;
        }
        return ap.pose;
    }

    /** Normalized 0..1 progress of active pose for smooth visor lifting/effects. */
    static float activeProgressOf(int entityId, float partialTick) {
        var level = Minecraft.getInstance().level;
        if (level == null) return 0f;
        ActivePose ap = POSES.get(entityId);
        if (ap == null) return 0f;
        float age = (level.getGameTime() - ap.startTick) + partialTick;
        return Mth.clamp(age / ap.duration, 0f, 1f);
    }

    @Override
    public void animate(Builder builder, AbstractClientPlayer player, HumanoidModel<?> model,
                        FirstPersonContext firstPerson, float partialTicks) {
        var level = Minecraft.getInstance().level;
        if (level == null) return;
        ActivePose ap = POSES.get(player.getId());
        if (ap == null) return;

        float age = (level.getGameTime() - ap.startTick) + partialTicks;
        if (age < 0f || age > ap.duration + 1.5f) {
            if (age > ap.duration + 1.5f) POSES.remove(player.getId());
            return;
        }

        // Smooth envelope: quick ease-in, hold, crisp ease-out
        float prog = Mth.clamp(age / ap.duration, 0f, 1f);
        float inW = Mth.clamp(age / 3.0f, 0f, 1f);
        float outW = Mth.clamp((ap.duration - age) / 3.5f, 0f, 1f);
        float weight = isContinuous(ap.pose) ? Math.min(inW, Mth.clamp((ap.duration - age) / 2.0f, 0f, 1f)) : Math.min(inW, outW);
        if (weight <= 0.005f) return;

        float headPitch = Mth.clamp(player.getViewXRot(partialTicks), -55f, 55f);
        float gearFactor = Mth.clamp(ap.gearOrdinal / 3.0f, 0f, 1f);
        float vib = Mth.sin((player.tickCount + partialTicks) * 1.9f);

        switch (ap.pose) {
            case OPTIC_BLAST -> animateOpticBlast(builder, firstPerson, weight, headPitch, gearFactor, vib);
            case GEAR_UP -> animateGearDial(builder, firstPerson, prog, weight, true);
            case GEAR_DOWN -> animateGearDial(builder, firstPerson, prog, weight, false);
            case KINETIC_RECOIL -> animateKineticRecoil(builder, firstPerson, prog, weight, gearFactor);
            case RICOCHET_AIM -> animateRicochetAim(builder, firstPerson, weight, headPitch);
            case RICOCHET_FIRE -> animateRicochetFire(builder, firstPerson, prog, weight, headPitch);
            case PIERCING_LANCE -> animatePiercingLance(builder, firstPerson, prog, weight, headPitch);
            case WIDE_SWEEP -> animateWideSweep(builder, firstPerson, prog, weight, headPitch);
            case TACTICAL_LOCK -> animateTacticalLock(builder, firstPerson, prog, weight, headPitch);
            case THERMAL_VENT -> animateThermalVent(builder, firstPerson, prog, weight);
            case VISOR_OFF_CHARGE -> animateVisorOffCharge(builder, firstPerson, prog, weight, vib);
            case VISOR_OFF_TORRENT -> animateVisorOffTorrent(builder, firstPerson, weight, headPitch, vib);
            default -> {}
        }
    }

    /** Slot 0: Iconic two-finger temple/visor brace; higher gear = deeper lean back & vibration. */
    private static void animateOpticBlast(Builder b, FirstPersonContext fp, float w, float headPitch, float gear, float vib) {
        if (fp.firstPerson()) {
            if (fp.rightArm()) {
                b.get(PlayerModelPart.RIGHT_ARM)
                    .moveX(-0.18f).moveY(0.18f).moveZ(-0.10f)
                    .rotateXDegrees(24f + vib * (1.2f + gear * 2.5f))
                    .rotateYDegrees(-18f)
                    .rotateZDegrees(16f)
                    .animate(Easing.OUTSINE, w);
            }
            return;
        }
        float recoilLean = 4f + gear * 12f;
        b.get(PlayerModelPart.RIGHT_ARM)
            .setXRotDegrees(-118f + headPitch * 0.55f + vib * (1.5f + gear * 3.0f))
            .setYRotDegrees(28f)
            .setZRotDegrees(-14f)
            .animate(Easing.OUTCUBIC, w);
        b.get(PlayerModelPart.LEFT_ARM)
            .setXRotDegrees(18f + gear * 22f)
            .setYRotDegrees(-12f)
            .setZRotDegrees(-16f - gear * 14f)
            .animate(Easing.OUTCUBIC, w);
        b.get(PlayerModelPart.CHEST)
            .rotateXDegrees(-recoilLean * 0.45f)
            .rotateYDegrees(-10f)
            .animate(Easing.OUTSINE, w);
        b.get(PlayerModelPart.BODY)
            .rotateXDegrees(-recoilLean)
            .animate(Easing.OUTSINE, w);
        b.get(PlayerModelPart.RIGHT_LEG)
            .rotateXDegrees(12f + gear * 10f)
            .rotateZDegrees(4f)
            .animate(Easing.OUTSINE, w);
        b.get(PlayerModelPart.LEFT_LEG)
            .rotateXDegrees(-14f - gear * 10f)
            .rotateZDegrees(-5f)
            .animate(Easing.OUTSINE, w);
    }

    /** Slot 1: Crisp temple dial flick (up or down) + subtle tactical nod. */
    private static void animateGearDial(Builder b, FirstPersonContext fp, float prog, float w, boolean up) {
        float flick = Mth.sin(prog * Mth.PI) * (up ? -14f : 14f);
        if (fp.firstPerson()) {
            if (fp.rightArm()) {
                b.get(PlayerModelPart.RIGHT_ARM)
                    .moveX(-0.16f).moveY(0.22f + (up ? 0.04f : -0.04f) * Mth.sin(prog * Mth.PI)).moveZ(-0.08f)
                    .rotateXDegrees(28f + flick)
                    .rotateZDegrees(14f)
                    .animate(Easing.OUTBACK, w);
            }
            return;
        }
        b.get(PlayerModelPart.RIGHT_ARM)
            .setXRotDegrees(-122f + flick)
            .setYRotDegrees(32f)
            .setZRotDegrees(-12f)
            .animate(Easing.OUTBACK, w);
        b.get(PlayerModelPart.HEAD)
            .rotateXDegrees(up ? -6f : 7f)
            .animate(Easing.INOUTSINE, w);
    }

    /** Slot 2: X-Men '97 iconic reverse aerial recoil slide with tucked knees and bracing arms. */
    private static void animateKineticRecoil(Builder b, FirstPersonContext fp, float prog, float w, float gear) {
        if (fp.firstPerson()) {
            if (fp.rightArm()) {
                b.get(PlayerModelPart.RIGHT_ARM).moveY(-0.10f).rotateXDegrees(-24f).rotateZDegrees(-18f).animate(Easing.OUTCUBIC, w);
            }
            if (fp.leftArm()) {
                b.get(PlayerModelPart.LEFT_ARM).moveY(-0.10f).rotateXDegrees(-20f).rotateZDegrees(18f).animate(Easing.OUTCUBIC, w);
            }
            return;
        }
        float tilt = -20f - gear * 10f;
        b.get(PlayerModelPart.BODY)
            .rotateXDegrees(tilt)
            .animate(Easing.OUTCUBIC, w);
        b.get(PlayerModelPart.RIGHT_ARM)
            .setXRotDegrees(-105f)
            .setYRotDegrees(22f)
            .setZRotDegrees(-12f)
            .animate(Easing.OUTCUBIC, w);
        b.get(PlayerModelPart.LEFT_ARM)
            .setXRotDegrees(34f)
            .setYRotDegrees(-16f)
            .setZRotDegrees(-42f)
            .animate(Easing.OUTCUBIC, w);
        b.get(PlayerModelPart.RIGHT_LEG)
            .setXRotDegrees(-42f)
            .setZRotDegrees(8f)
            .animate(Easing.OUTCUBIC, w);
        b.get(PlayerModelPart.LEFT_LEG)
            .setXRotDegrees(26f)
            .setZRotDegrees(-10f)
            .animate(Easing.OUTCUBIC, w);
    }

    /** Slot 3 (Hold): Focused geometric bounce calculation pose. */
    private static void animateRicochetAim(Builder b, FirstPersonContext fp, float w, float headPitch) {
        if (fp.firstPerson()) {
            if (fp.rightArm()) {
                b.get(PlayerModelPart.RIGHT_ARM)
                    .moveX(-0.18f).moveY(0.20f).moveZ(-0.12f)
                    .rotateXDegrees(26f).rotateZDegrees(15f)
                    .animate(Easing.OUTSINE, w);
            }
            return;
        }
        b.get(PlayerModelPart.RIGHT_ARM)
            .setXRotDegrees(-120f + headPitch * 0.5f)
            .setYRotDegrees(30f)
            .setZRotDegrees(-14f)
            .animate(Easing.OUTSINE, w);
        b.get(PlayerModelPart.LEFT_ARM)
            .setXRotDegrees(-62f + headPitch * 0.4f)
            .setYRotDegrees(-14f)
            .setZRotDegrees(-12f)
            .animate(Easing.OUTSINE, w);
        b.get(PlayerModelPart.HEAD)
            .rotateZDegrees(8f)
            .animate(Easing.OUTSINE, w);
    }

    /** Slot 3 (Release): Crisp ricochet discharge snap. */
    private static void animateRicochetFire(Builder b, FirstPersonContext fp, float prog, float w, float headPitch) {
        float kick = (1.0f - prog) * 14f;
        if (fp.firstPerson()) {
            if (fp.rightArm()) {
                b.get(PlayerModelPart.RIGHT_ARM)
                    .moveX(-0.16f).moveY(0.18f).moveZ(0.06f * (1f - prog))
                    .rotateXDegrees(24f - kick)
                    .animate(Easing.OUTEXPO, w);
            }
            return;
        }
        b.get(PlayerModelPart.RIGHT_ARM)
            .setXRotDegrees(-116f + headPitch * 0.5f - kick * 0.5f)
            .setYRotDegrees(28f)
            .setZRotDegrees(-14f)
            .animate(Easing.OUTEXPO, w);
        b.get(PlayerModelPart.LEFT_ARM)
            .setXRotDegrees(-36f + kick)
            .setZRotDegrees(-24f)
            .animate(Easing.OUTEXPO, w);
        b.get(PlayerModelPart.BODY)
            .rotateXDegrees(-kick * 0.6f)
            .animate(Easing.OUTEXPO, w);
    }

    /** Slot 3 (Sneak+Tap): Two-hand precision sniper visor cup! */
    private static void animatePiercingLance(Builder b, FirstPersonContext fp, float prog, float w, float headPitch) {
        float kick = (1.0f - prog) * 10f;
        if (fp.firstPerson()) {
            if (fp.rightArm()) {
                b.get(PlayerModelPart.RIGHT_ARM).moveX(-0.20f).moveY(0.22f).rotateXDegrees(30f - kick).rotateZDegrees(18f).animate(Easing.OUTCUBIC, w);
            }
            if (fp.leftArm()) {
                b.get(PlayerModelPart.LEFT_ARM).moveX(0.20f).moveY(0.22f).rotateXDegrees(30f - kick).rotateZDegrees(-18f).animate(Easing.OUTCUBIC, w);
            }
            return;
        }
        b.get(PlayerModelPart.RIGHT_ARM)
            .setXRotDegrees(-122f + headPitch * 0.55f)
            .setYRotDegrees(28f)
            .setZRotDegrees(-14f)
            .animate(Easing.OUTCUBIC, w);
        b.get(PlayerModelPart.LEFT_ARM)
            .setXRotDegrees(-122f + headPitch * 0.55f)
            .setYRotDegrees(-28f)
            .setZRotDegrees(14f)
            .animate(Easing.OUTCUBIC, w);
        b.get(PlayerModelPart.BODY)
            .rotateXDegrees(-6f - kick * 0.4f)
            .animate(Easing.OUTCUBIC, w);
    }

    /** Slot 4: Dramatic panoramic horizontal sweep (-34 deg -> +34 deg) matching the 65 deg energy wave! */
    private static void animateWideSweep(Builder b, FirstPersonContext fp, float prog, float w, float headPitch) {
        float sweepYaw = Mth.lerp(Easing.INOUTCUBIC.apply(prog), -36f, 36f);
        if (fp.firstPerson()) {
            if (fp.rightArm()) {
                b.get(PlayerModelPart.RIGHT_ARM)
                    .moveX(-0.18f + Mth.lerp(prog, -0.08f, 0.08f)).moveY(0.18f)
                    .rotateYDegrees(sweepYaw * 0.45f)
                    .rotateXDegrees(22f)
                    .animate(Easing.OUTSINE, w);
            }
            return;
        }
        b.get(PlayerModelPart.HEAD)
            .rotateYDegrees(sweepYaw)
            .animate(Easing.LINEAR, w);
        b.get(PlayerModelPart.CHEST)
            .rotateYDegrees(sweepYaw * 0.55f)
            .animate(Easing.LINEAR, w);
        b.get(PlayerModelPart.RIGHT_ARM)
            .setXRotDegrees(-116f + headPitch * 0.45f)
            .setYRotDegrees(28f + sweepYaw * 0.5f)
            .setZRotDegrees(-14f)
            .animate(Easing.OUTSINE, w);
        b.get(PlayerModelPart.LEFT_ARM)
            .setXRotDegrees(-24f)
            .setYRotDegrees(sweepYaw * 0.65f)
            .setZRotDegrees(-42f)
            .animate(Easing.OUTSINE, w);
    }

    /** Slot 5 (Tap): Left hand taps visor scanner while right hand snaps forward pointing at locked target. */
    private static void animateTacticalLock(Builder b, FirstPersonContext fp, float prog, float w, float headPitch) {
        if (fp.firstPerson()) {
            if (fp.rightArm()) {
                b.get(PlayerModelPart.RIGHT_ARM)
                    .moveZ(-0.16f).moveY(0.06f)
                    .rotateXDegrees(-18f)
                    .animate(Easing.OUTBACK, w);
            }
            if (fp.leftArm()) {
                b.get(PlayerModelPart.LEFT_ARM)
                    .moveX(0.18f).moveY(0.20f)
                    .rotateXDegrees(26f).rotateZDegrees(-14f)
                    .animate(Easing.OUTBACK, w);
            }
            return;
        }
        b.get(PlayerModelPart.LEFT_ARM)
            .setXRotDegrees(-120f + headPitch * 0.45f)
            .setYRotDegrees(-28f)
            .setZRotDegrees(14f)
            .animate(Easing.OUTBACK, w);
        b.get(PlayerModelPart.RIGHT_ARM)
            .setXRotDegrees(-88f + headPitch * 0.7f)
            .setYRotDegrees(-4f)
            .setZRotDegrees(4f)
            .animate(Easing.OUTBACK, w);
    }

    /** Slot 5 (Sneak): Two-phase Thermal Vent — cross arms inward -> violently fling arms wide open as heat dome erupts! */
    private static void animateThermalVent(Builder b, FirstPersonContext fp, float prog, float w) {
        // 0..0.28: inward cross compression; 0.28..1.0: explosive outward fling
        float burst = Mth.clamp((prog - 0.22f) / 0.30f, 0f, 1f);
        float eBurst = Easing.OUTEXPO.apply(burst);
        if (fp.firstPerson()) {
            if (fp.rightArm()) {
                b.get(PlayerModelPart.RIGHT_ARM)
                    .moveX(Mth.lerp(eBurst, -0.26f, 0.24f))
                    .moveY(Mth.lerp(eBurst, -0.06f, 0.08f))
                    .rotateZDegrees(Mth.lerp(eBurst, 28f, -45f))
                    .animate(Easing.OUTSINE, w);
            }
            if (fp.leftArm()) {
                b.get(PlayerModelPart.LEFT_ARM)
                    .moveX(Mth.lerp(eBurst, 0.26f, -0.24f))
                    .moveY(Mth.lerp(eBurst, -0.06f, 0.08f))
                    .rotateZDegrees(Mth.lerp(eBurst, -28f, 45f))
                    .animate(Easing.OUTSINE, w);
            }
            return;
        }
        b.get(PlayerModelPart.RIGHT_ARM)
            .setXRotDegrees(Mth.lerp(eBurst, -78f, -12f))
            .setYRotDegrees(Mth.lerp(eBurst, 44f, -18f))
            .setZRotDegrees(Mth.lerp(eBurst, -18f, 92f))
            .animate(Easing.LINEAR, w);
        b.get(PlayerModelPart.LEFT_ARM)
            .setXRotDegrees(Mth.lerp(eBurst, -78f, -12f))
            .setYRotDegrees(Mth.lerp(eBurst, -44f, 18f))
            .setZRotDegrees(Mth.lerp(eBurst, 18f, -92f))
            .animate(Easing.LINEAR, w);
        b.get(PlayerModelPart.HEAD)
            .rotateXDegrees(Mth.lerp(eBurst, 14f, -20f))
            .animate(Easing.LINEAR, w);
        b.get(PlayerModelPart.BODY)
            .rotateXDegrees(Mth.lerp(eBurst, 10f, -14f))
            .animate(Easing.LINEAR, w);
        b.get(PlayerModelPart.RIGHT_LEG).rotateZDegrees(Mth.lerp(eBurst, 2f, 10f)).animate(Easing.OUTSINE, w);
        b.get(PlayerModelPart.LEFT_LEG).rotateZDegrees(Mth.lerp(eBurst, -2f, -10f)).animate(Easing.OUTSINE, w);
    }

    /** Slot 6 (Stage 1 - Charge): Both hands grab visor rims and lift it off! */
    private static void animateVisorOffCharge(Builder b, FirstPersonContext fp, float prog, float w, float vib) {
        float lift = Easing.OUTCUBIC.apply(prog);
        if (fp.firstPerson()) {
            if (fp.rightArm()) {
                b.get(PlayerModelPart.RIGHT_ARM)
                    .moveX(-0.18f).moveY(0.16f + 0.22f * lift).moveZ(-0.10f)
                    .rotateXDegrees(32f + 16f * lift + vib * 2.5f)
                    .rotateZDegrees(18f)
                    .animate(Easing.OUTSINE, w);
            }
            if (fp.leftArm()) {
                b.get(PlayerModelPart.LEFT_ARM)
                    .moveX(0.18f).moveY(0.16f + 0.22f * lift).moveZ(-0.10f)
                    .rotateXDegrees(32f + 16f * lift - vib * 2.5f)
                    .rotateZDegrees(-18f)
                    .animate(Easing.OUTSINE, w);
            }
            return;
        }
        b.get(PlayerModelPart.RIGHT_ARM)
            .setXRotDegrees(Mth.lerp(lift, -125f, -158f) + vib * 2f)
            .setYRotDegrees(22f)
            .setZRotDegrees(Mth.lerp(lift, -12f, 10f))
            .animate(Easing.OUTSINE, w);
        b.get(PlayerModelPart.LEFT_ARM)
            .setXRotDegrees(Mth.lerp(lift, -125f, -158f) - vib * 2f)
            .setYRotDegrees(-22f)
            .setZRotDegrees(Mth.lerp(lift, 12f, -10f))
            .animate(Easing.OUTSINE, w);
        b.get(PlayerModelPart.BODY).rotateXDegrees(8f * (1f - lift)).animate(Easing.OUTSINE, w);
        b.get(PlayerModelPart.RIGHT_LEG).rotateZDegrees(8f).animate(Easing.OUTSINE, w);
        b.get(PlayerModelPart.LEFT_LEG).rotateZDegrees(-8f).animate(Easing.OUTSINE, w);
    }

    /** Slot 6 (Stage 2 - Torrent): Arms flung back & wide, chest arched, unstoppable full-power stance! */
    private static void animateVisorOffTorrent(Builder b, FirstPersonContext fp, float w, float headPitch, float vib) {
        if (fp.firstPerson()) {
            if (fp.rightArm()) {
                b.get(PlayerModelPart.RIGHT_ARM).moveX(0.18f).moveY(-0.12f).rotateZDegrees(-28f + vib * 3f).animate(Easing.OUTCUBIC, w);
            }
            if (fp.leftArm()) {
                b.get(PlayerModelPart.LEFT_ARM).moveX(-0.18f).moveY(-0.12f).rotateZDegrees(28f - vib * 3f).animate(Easing.OUTCUBIC, w);
            }
            return;
        }
        b.get(PlayerModelPart.RIGHT_ARM)
            .setXRotDegrees(34f + vib * 4f)
            .setYRotDegrees(-14f)
            .setZRotDegrees(56f + vib * 3f)
            .animate(Easing.OUTCUBIC, w);
        b.get(PlayerModelPart.LEFT_ARM)
            .setXRotDegrees(34f - vib * 4f)
            .setYRotDegrees(14f)
            .setZRotDegrees(-56f - vib * 3f)
            .animate(Easing.OUTCUBIC, w);
        b.get(PlayerModelPart.BODY)
            .rotateXDegrees(-18f + vib * 1.4f)
            .animate(Easing.OUTCUBIC, w);
        // Preserve the actual inherited view pitch and cancel this move's
        // own backward body recoil, rather than imposing a clipped head angle.
        // Eyes and their optic ray can still aim straight up/down throughout.
        b.get(PlayerModelPart.HEAD)
            .rotateXDegrees(18f-vib*1.4f)
            .animate(Easing.OUTCUBIC, w);
        b.get(PlayerModelPart.RIGHT_LEG)
            .rotateXDegrees(18f).rotateZDegrees(12f)
            .animate(Easing.OUTCUBIC, w);
        b.get(PlayerModelPart.LEFT_LEG)
            .rotateXDegrees(-18f).rotateZDegrees(-12f)
            .animate(Easing.OUTCUBIC, w);
    }
}
