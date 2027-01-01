package dev.xgeneration.quicksilver.client;

import dev.kosmx.playerAnim.api.firstPerson.FirstPersonMode;
import dev.kosmx.playerAnim.api.layered.IAnimation;
import dev.kosmx.playerAnim.api.layered.KeyframeAnimationPlayer;
import dev.kosmx.playerAnim.api.layered.ModifierLayer;
import dev.kosmx.playerAnim.api.layered.modifier.AbstractFadeModifier;
import dev.kosmx.playerAnim.api.layered.modifier.AdjustmentModifier;
import dev.kosmx.playerAnim.api.layered.modifier.SpeedModifier;
import dev.kosmx.playerAnim.core.util.Ease;
import dev.kosmx.playerAnim.core.util.Vec3f;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationAccess;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationFactory;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationRegistry;
import dev.xgeneration.XGeneration;
import dev.xgeneration.quicksilver.Quicksilver;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

/** Blockbench keyframe animation controller for Quicksilver with live head/turn/crouch-start/vortex/wall-run dynamics. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class QuicksilverAnim {
    public static final ResourceLocation LAYER_ID = XGeneration.id("quicksilver_anim");

    private enum State {
        IDLE(null),
        RUN("quicksilver_run"),
        SUPER_RUN("quicksilver_super_run"),
        BACKPEDAL("quicksilver_backpedal"),
        LEAP("quicksilver_leap"),
        TARGET_DASH("quicksilver_target_dash"),
        PUNCH_RIGHT("quicksilver_punch_right"),
        PUNCH_LEFT("quicksilver_punch_left"),
        SKID("quicksilver_skid"),
        CHARGE("quicksilver_charge"),
        WALL_RUN("quicksilver_wall_run"),
        ARM_VORTEX("quicksilver_arm_vortex");

        final ResourceLocation clip;
        State(String path) { this.clip = path == null ? null : XGeneration.id(path); }
    }

    private QuicksilverAnim() {}

    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        @SubscribeEvent
        public static void client(FMLClientSetupEvent e) {
            PlayerAnimationFactory.ANIMATION_DATA_FACTORY.registerFactory(LAYER_ID, 42, Track::new);
        }
    }

    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent e) {
        if (e.phase == TickEvent.Phase.END && e.player instanceof AbstractClientPlayer p
                && PlayerAnimationAccess.getPlayerAssociatedData(p).get(LAYER_ID) instanceof Track t) {
            t.update();
        }
    }

    public static float wallBlend(AbstractClientPlayer p) {
        if (p != null && PlayerAnimationAccess.getPlayerAssociatedData(p).get(LAYER_ID) instanceof Track t) {
            return t.wallEase();
        }
        return 0f;
    }

    public static float wallSide(AbstractClientPlayer p) {
        if (p != null && PlayerAnimationAccess.getPlayerAssociatedData(p).get(LAYER_ID) instanceof Track t) {
            return t.wallSide;
        }
        return 0f;
    }

    private static final class Track extends ModifierLayer<IAnimation> {
        private final AbstractClientPlayer owner;
        private final SpeedModifier speedMod = new SpeedModifier(1.0f);
        private State current = State.IDLE;
        private double prevX, prevZ;
        private boolean hasPrev, hasYaw;
        private float prevHeadYaw, turnVel, pivotPhase;
        private float smoothSpeed, peakSpeed, charge01, burstDecay;
        private float wallBlend, wallSide;
        private boolean armVortexing, wallRunning, orbitRunning;
        private int skidTicks;
        private long lastPunchTick = Long.MIN_VALUE;

        float wallEase() { return wallBlend * wallBlend * (3.0f - 2.0f * wallBlend); }

        Track(AbstractClientPlayer owner) {
            this.owner = owner;
            addModifierLast(speedMod);
            addModifierLast(new AdjustmentModifier(this::adjustPart));
        }

        private Optional<AdjustmentModifier.PartModifier> adjustPart(String part) {
            if (current == State.IDLE) return Optional.empty();
            float tv = Mth.clamp(turnVel, -1.0f, 1.0f);
            float absTv = Math.abs(tv);

            // Right-Click arm-vortex: pitch & yaw both arms dynamically along exact look angle so hands match twin tornadoes!
            if (current == State.ARM_VORTEX) {
                float pitchRad = Mth.clamp(owner.getXRot(), -75f, 75f) * Mth.DEG_TO_RAD;
                float yawDiff = Mth.clamp(Mth.wrapDegrees(owner.yHeadRot - owner.yBodyRot), -45f, 45f) * Mth.DEG_TO_RAD;
                return switch (part) {
                    case "rightArm", "leftArm" -> Optional.of(new AdjustmentModifier.PartModifier(
                            new Vec3f(pitchRad, yawDiff, 0f), Vec3f.ZERO));
                    default -> Optional.empty();
                };
            }

            // Wall-running: smooth ground-to-wall pitch blend + diagonal wall-plane banking + live turn dynamics.
            if (current == State.WALL_RUN || wallBlend > 0.01f) {
                float ease = wallEase();
                if (current == State.WALL_RUN) {
                    float pitch = -80.0f * Mth.DEG_TO_RAD * ease;
                    float posZ = 6.25f * ease;
                    return switch (part) {
                        case "body" -> Optional.of(new AdjustmentModifier.PartModifier(
                                new Vec3f(pitch, wallSide * ease, -wallSide * 0.25f * ease),
                                new Vec3f(0f, 0f, posZ)));
                        case "head" -> Optional.of(new AdjustmentModifier.PartModifier(
                                new Vec3f(0.18f * ease, -wallSide * 0.35f * ease + tv * 0.10f, tv * 0.08f), Vec3f.ZERO));
                        case "torso" -> Optional.of(new AdjustmentModifier.PartModifier(
                                new Vec3f(0f, wallSide * 0.20f * ease + tv * 0.12f, tv * 0.16f), Vec3f.ZERO));
                        default -> Optional.empty();
                    };
                }
            }

            // Rock-solid Blockbench track-sprinter crouch: zero idle jitter; smooth upper-body twist only when turning mouse
            if (current == State.CHARGE) {
                float turn = absTv > 0.08f ? tv : 0f;
                return switch (part) {
                    case "head" -> Optional.of(new AdjustmentModifier.PartModifier(
                            new Vec3f(-0.42f, turn * 0.25f, turn * 0.08f), Vec3f.ZERO));
                    case "torso" -> Optional.of(new AdjustmentModifier.PartModifier(
                            new Vec3f(0f, turn * 0.22f, turn * 0.08f), Vec3f.ZERO));
                    case "rightArm" -> Optional.of(new AdjustmentModifier.PartModifier(
                            new Vec3f(turn * 0.10f, 0f, -turn * 0.08f), Vec3f.ZERO));
                    case "leftArm" -> Optional.of(new AdjustmentModifier.PartModifier(
                            new Vec3f(-turn * 0.10f, 0f, -turn * 0.08f), Vec3f.ZERO));
                    default -> Optional.empty();
                };
            }

            // Running / Burst / Orbit: keep head mouse-tracking free while adding natural turn tilt & body banking
            if (current == State.RUN || current == State.SUPER_RUN || current == State.BACKPEDAL) {
                float b = burstDecay;
                float bank = orbitRunning ? 0.36f : tv * (0.14f + 0.16f * b);
                return switch (part) {
                    case "head" -> Optional.of(new AdjustmentModifier.PartModifier(
                            new Vec3f(-0.08f * b, tv * 0.12f, tv * 0.10f), Vec3f.ZERO));
                    case "body" -> Optional.of(new AdjustmentModifier.PartModifier(
                            new Vec3f(0.16f * b, tv * 0.08f, bank), Vec3f.ZERO));
                    case "torso" -> Optional.of(new AdjustmentModifier.PartModifier(
                            new Vec3f(0.06f * b, tv * 0.16f, tv * 0.06f), Vec3f.ZERO));
                    default -> Optional.empty();
                };
            }
            return Optional.empty();
        }

        private boolean eligible() {
            boolean waterSkimSurface = Quicksilver.speedforceActive(owner) && !owner.isUnderWater()
                    && Quicksilver.findWaterSurface(owner.level(), owner) != null;
            return owner.isAlive() && !owner.isRemoved() && !owner.isSpectator() && !owner.isPassenger()
                    && (!owner.isSwimming() || waterSkimSurface) && !owner.isSleeping() && !owner.isFallFlying()
                    && !owner.isAutoSpinAttack() && !owner.isUsingItem()
                    && (Quicksilver.speedforceActive(owner)
                        || QuicksilverStrikeClient.isDashing(owner)
                        || QuicksilverStrikeClient.isCharging(owner)
                        || QuicksilverStrikeClient.isBursting(owner)
                        || QuicksilverPowersClient.isArmVortexing(owner)
                        || QuicksilverPowersClient.isWallRunning(owner));
        }

        private boolean isWaterSkimming() {
            if (!Quicksilver.speedforceActive(owner) || owner.isShiftKeyDown() || owner.getAbilities().flying) {
                return false;
            }
            if (owner == Minecraft.getInstance().player
                    && QuicksilverClient.gear(owner.getUUID(), Quicksilver.Gear.STRIDE).ordinal() < Quicksilver.Gear.SUPERSONIC.ordinal()) {
                return false;
            }
            if (!owner.isSprinting() && smoothSpeed <= 0.10f) return false;
            BlockPos water = Quicksilver.findWaterSurface(owner.level(), owner);
            if (water == null) return false;
            double skimY = Quicksilver.waterSkimY(owner.level(), owner, water);
            return !Double.isNaN(skimY) && owner.getY() <= skimY + 0.35
                    && owner.getY() >= water.getY() - 0.20 && owner.getDeltaMovement().y <= 0.15;
        }

        void update() {
            double x = owner.getX(), z = owner.getZ();
            double dx = hasPrev ? x - prevX : 0.0, dz = hasPrev ? z - prevZ : 0.0;
            double horiz = Math.hypot(dx, dz);
            if (horiz > 12.0) horiz = 0.0;
            prevX = x; prevZ = z; hasPrev = true;
            smoothSpeed = Mth.lerp(0.42f, smoothSpeed, (float) horiz);

            float yaw = owner.yHeadRot;
            float dyaw = hasYaw ? Mth.wrapDegrees(yaw - prevHeadYaw) : 0f;
            prevHeadYaw = yaw;
            hasYaw = true;
            turnVel = Mth.lerp(0.38f, turnVel, Mth.clamp(dyaw / 16.0f, -1.0f, 1.0f));

            charge01 = QuicksilverStrikeClient.chargeRatio(owner);
            burstDecay = QuicksilverStrikeClient.burstDecay(owner);
            armVortexing = QuicksilverPowersClient.isArmVortexing(owner);
            wallRunning = QuicksilverPowersClient.isWallRunning(owner);
            orbitRunning = Quicksilver.orbitTornadoActive(owner);
            wallBlend = wallRunning
                    ? Math.min(1.0f, wallBlend + 0.14f)
                    : Math.max(0.0f, wallBlend - 0.18f);

            if (!eligible()) {
                peakSpeed = 0f; skidTicks = 0; pivotPhase = 0f;
                wallSide = Mth.lerp(0.25f, wallSide, 0f);
                armVortexing = wallRunning = orbitRunning = false;
                transition(State.IDLE, 3, 1.0f);
                return;
            }

            if (armVortexing) {
                owner.yBodyRot = Mth.rotLerp(0.38f, owner.yBodyRot, owner.yHeadRot);
                transition(State.ARM_VORTEX, 4, 1.65f);
                return;
            }
            if (QuicksilverStrikeClient.isCharging(owner)) {
                pivotPhase += Math.abs(dyaw) * 0.045f;
                peakSpeed = 0f;
                skidTicks = 0;
                transition(State.CHARGE, 5, 1.0f + charge01 * 0.55f);
                return;
            }
            // Yield cleanly to vanilla sneak whenever crouching (prevents torso/leg offset mismatch!)
            if (owner.isCrouching() && !QuicksilverStrikeClient.isDashing(owner)) {
                peakSpeed = 0f;
                skidTicks = 0;
                transition(State.IDLE, 3, 1.0f);
                return;
            }
            if (wallRunning) {
                Direction face = QuicksilverPowersClient.wallRunFace(owner);
                if (face != null) {
                    owner.yBodyRot = Mth.rotLerp(0.22f, owner.yBodyRot, face.toYRot());
                    // Compute sideways travel along the wall plane for smooth diagonal wall-run banking
                    double nx = face.getStepX(), nz = face.getStepZ();
                    double rx = -nz, rz = nx;
                    Vec3 lookDir = owner.getLookAngle().multiply(1.0, 0.0, 1.0);
                    double len = lookDir.length();
                    float sideTarget = len > 1e-4 ? (float) ((lookDir.x / len) * rx + (lookDir.z / len) * rz) : 0f;
                    wallSide = Mth.lerp(0.20f, wallSide, Mth.clamp(sideTarget * 0.60f, -0.45f, 0.45f));
                }
                transition(State.WALL_RUN, 8, 1.75f);
                return;
            }
            wallSide = Mth.lerp(0.25f, wallSide, 0f);
            if (orbitRunning) {
                transition(State.SUPER_RUN, 3, 2.4f);
                return;
            }
            pivotPhase = 0f;

            boolean dashing = QuicksilverStrikeClient.isDashing(owner);
            boolean bursting = QuicksilverStrikeClient.isBursting(owner);
            boolean onGround = owner.onGround() || isWaterSkimming();
            Vec3 look = owner.getLookAngle();
            double flatLen = Math.hypot(look.x, look.z);
            boolean backward = onGround && !dashing && !bursting && smoothSpeed > 0.14f
                    && horiz > 0.06 && flatLen > 1e-4 && (dx * look.x + dz * look.z) / (horiz * flatLen) < -0.25;

            if (backward && owner.tickCount % 2 == 0) {
                double fx = look.x / flatLen, fz = look.z / flatLen;
                owner.level().addParticle(ParticleTypes.CLOUD,
                        x + fx * 0.35, owner.getY() + 0.12, z + fz * 0.35, fx * 0.12, 0.03, fz * 0.12);
                var rng = owner.getRandom();
                owner.level().addParticle(ParticleTypes.ELECTRIC_SPARK,
                        x + (rng.nextDouble() - 0.5) * 0.45, owner.getY() + 0.25 + rng.nextDouble() * 0.5,
                        z + (rng.nextDouble() - 0.5) * 0.45, fx * 0.18, 0.04, fz * 0.18);
            }

            if (onGround && !dashing && !backward && smoothSpeed > 0.36f) {
                peakSpeed = Math.max(peakSpeed * 0.92f, smoothSpeed);
            } else if (onGround && !dashing && !bursting && peakSpeed > 0.55f && smoothSpeed < 0.18f) {
                skidTicks = 6; peakSpeed = 0f;
            } else {
                peakSpeed *= 0.85f;
            }
            if (skidTicks > 0) skidTicks = (!onGround || smoothSpeed > 0.32f || dashing || bursting) ? 0 : skidTicks - 1;

            float punchAge = QuicksilverStrikeClient.punchAge(owner, 0f);
            if (punchAge >= 0f && punchAge < 6.0f) {
                State ps = QuicksilverStrikeClient.lastPunchLeft(owner) ? State.PUNCH_LEFT : State.PUNCH_RIGHT;
                long now = owner.level().getGameTime();
                if (current != ps || now - lastPunchTick >= 4) {
                    lastPunchTick = now;
                    speedMod.speed = 1.0f;
                    play(ps, 1);
                }
                return;
            }
            if (dashing) { transition(State.TARGET_DASH, 3, 1.0f); return; }
            if (bursting) { transition(State.SUPER_RUN, 4, 1.85f + 0.95f * burstDecay); return; }
            if (skidTicks > 0) { transition(State.SKID, 4, 1.0f); return; }
            if (!onGround && (smoothSpeed > 0.24f || Math.abs(owner.getDeltaMovement().y) > 0.14)) { transition(State.LEAP, 5, 1.0f); return; }
            if (backward) { transition(State.BACKPEDAL, 4, Mth.clamp(0.95f + smoothSpeed * 0.85f, 0.95f, 1.95f)); return; }
            if (onGround && smoothSpeed > 0.16f) {
                boolean superFast = QuicksilverClient.gear(owner.getUUID(), Quicksilver.Gear.STRIDE).ordinal() >= Quicksilver.Gear.SONIC.ordinal() && smoothSpeed > 0.45f;
                transition(superFast ? State.SUPER_RUN : State.RUN, 5, Mth.clamp(0.95f + smoothSpeed * (superFast ? 0.55f : 0.90f), 0.95f, 2.15f));
                return;
            }
            transition(State.IDLE, 6, 1.0f);
        }

        private void transition(State next, int fade, float spd) {
            speedMod.speed = spd;
            if (next != current) play(next, fade);
        }

        private void play(State next, int fade) {
            current = next;
            var clip = next.clip == null ? null : PlayerAnimationRegistry.getAnimation(next.clip);
            IAnimation anim = clip == null ? null : new KeyframeAnimationPlayer(clip).setFirstPersonMode(FirstPersonMode.VANILLA);
            replaceAnimationWithFade(AbstractFadeModifier.standardFadeIn(fade, Ease.INOUTSINE), anim);
        }
    }
}
