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
import net.minecraft.client.player.AbstractClientPlayer;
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
        CHARGE("quicksilver_charge");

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

    private static final class Track extends ModifierLayer<IAnimation> {
        private final AbstractClientPlayer owner;
        private final SpeedModifier speedMod = new SpeedModifier(1.0f);
        private State current = State.IDLE;
        private double prevX, prevZ;
        private boolean hasPrev, hasYaw;
        private float prevHeadYaw, turnVel, pivotPhase;
        private float smoothSpeed, peakSpeed, charge01, burstDecay;
        private boolean armVortexing, wallRunning, orbitRunning;
        private int skidTicks;
        private long lastPunchTick = Long.MIN_VALUE;

        Track(AbstractClientPlayer owner) {
            this.owner = owner;
            addModifierLast(speedMod);
            addModifierLast(new AdjustmentModifier(this::adjustPart));
        }

        private Optional<AdjustmentModifier.PartModifier> adjustPart(String part) {
            // Right-Click dual-arm high-speed circular cyclone spin
            if (armVortexing) {
                float a = owner.tickCount * 1.95f;
                float s = Mth.sin(a), c = Mth.cos(a);
                return switch (part) {
                    case "body" -> Optional.of(new AdjustmentModifier.PartModifier(new Vec3f(0.14f, 0f, 0f), Vec3f.ZERO));
                    case "torso" -> Optional.of(new AdjustmentModifier.PartModifier(new Vec3f(0.08f, s * 0.14f, 0f), Vec3f.ZERO));
                    case "rightArm" -> Optional.of(new AdjustmentModifier.PartModifier(
                            new Vec3f(-1.35f + s * 0.65f, 0.25f + c * 0.45f, 0.35f + c * 0.35f), Vec3f.ZERO));
                    case "leftArm" -> Optional.of(new AdjustmentModifier.PartModifier(
                            new Vec3f(-1.35f - s * 0.65f, -0.25f - c * 0.45f, -0.35f - c * 0.35f), Vec3f.ZERO));
                    default -> Optional.empty();
                };
            }

            if (current == State.IDLE) return Optional.empty();
            float tv = Mth.clamp(turnVel, -1.0f, 1.0f);
            float absTv = Math.abs(tv);

            // Vertical wall-running pose: tilt body strongly upward along the wall while sprinting
            if (wallRunning) {
                return switch (part) {
                    case "body" -> Optional.of(new AdjustmentModifier.PartModifier(new Vec3f(-0.92f, 0f, tv * 0.12f), Vec3f.ZERO));
                    case "head" -> Optional.of(new AdjustmentModifier.PartModifier(new Vec3f(0.42f, 0f, 0f), Vec3f.ZERO));
                    default -> Optional.empty();
                };
            }

            // Real-time crouch-start pose: twists, banks, counter-balances arms & pivot-steps legs on mouse drag
            if (current == State.CHARGE) {
                float c = charge01;
                float tremor = c > 0.85f ? Mth.sin(owner.tickCount * 2.6f) * 0.025f * (c - 0.85f) / 0.15f : 0f;
                float step = Mth.sin(pivotPhase * 4.2f) * Math.min(1f, absTv * 2.2f);
                return switch (part) {
                    case "head" -> Optional.of(new AdjustmentModifier.PartModifier(
                            new Vec3f(-0.42f - 0.14f * c, tv * 0.34f, tv * 0.16f), Vec3f.ZERO));
                    case "body" -> Optional.of(new AdjustmentModifier.PartModifier(
                            new Vec3f(0.14f * c + tremor, tv * 0.12f, tv * 0.22f),
                            new Vec3f(0f, -1.2f * c, 0.35f * c)));
                    case "torso" -> Optional.of(new AdjustmentModifier.PartModifier(
                            new Vec3f(0.08f * c, tv * 0.44f, tv * 0.14f), Vec3f.ZERO));
                    case "rightArm" -> Optional.of(new AdjustmentModifier.PartModifier(
                            new Vec3f(-0.18f * c + tv * 0.32f, tv * 0.28f, 0.10f * c - tv * 0.26f), Vec3f.ZERO));
                    case "leftArm" -> Optional.of(new AdjustmentModifier.PartModifier(
                            new Vec3f(-0.18f * c - tv * 0.32f, tv * 0.28f, -0.10f * c - tv * 0.26f), Vec3f.ZERO));
                    case "rightLeg" -> Optional.of(new AdjustmentModifier.PartModifier(
                            new Vec3f(step * 0.36f + 0.10f * c, -tv * 0.22f, tv * 0.10f), Vec3f.ZERO));
                    case "leftLeg" -> Optional.of(new AdjustmentModifier.PartModifier(
                            new Vec3f(-step * 0.36f - 0.08f * c, -tv * 0.22f, tv * 0.10f), Vec3f.ZERO));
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
            return owner.isAlive() && !owner.isRemoved() && !owner.isSpectator() && !owner.isPassenger()
                    && !owner.isSwimming() && !owner.isSleeping() && !owner.isFallFlying()
                    && !owner.isAutoSpinAttack() && !owner.isUsingItem()
                    && (Quicksilver.speedforceActive(owner)
                        || QuicksilverStrikeClient.isDashing(owner)
                        || QuicksilverStrikeClient.isCharging(owner)
                        || QuicksilverStrikeClient.isBursting(owner));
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

            if (!eligible()) {
                peakSpeed = 0f; skidTicks = 0; pivotPhase = 0f;
                armVortexing = wallRunning = orbitRunning = false;
                transition(State.IDLE, 3, 1.0f);
                return;
            }

            if (armVortexing) {
                transition(smoothSpeed > 0.08f ? State.RUN : State.SKID, 2, 0.85f);
                return;
            }
            if (wallRunning) {
                transition(State.SUPER_RUN, 2, 2.0f);
                return;
            }
            if (orbitRunning) {
                transition(State.SUPER_RUN, 1, 2.4f);
                return;
            }
            if (QuicksilverStrikeClient.isCharging(owner)) {
                pivotPhase += Math.abs(dyaw) * 0.045f;
                peakSpeed = 0f;
                skidTicks = 0;
                transition(State.CHARGE, 2, 1.0f + charge01 * 0.55f);
                return;
            }
            pivotPhase = 0f;

            boolean dashing = QuicksilverStrikeClient.isDashing(owner);
            boolean bursting = QuicksilverStrikeClient.isBursting(owner);
            boolean onGround = owner.onGround();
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
            if (dashing) { transition(State.TARGET_DASH, 2, 1.0f); return; }
            if (bursting) { transition(State.SUPER_RUN, 2, 1.65f + 0.85f * burstDecay); return; }
            if (skidTicks > 0) { transition(State.SKID, 2, 1.0f); return; }
            if (!onGround && (smoothSpeed > 0.24f || Math.abs(owner.getDeltaMovement().y) > 0.14)) { transition(State.LEAP, 3, 1.0f); return; }
            if (backward) { transition(State.BACKPEDAL, 2, Mth.clamp(0.95f + smoothSpeed * 0.85f, 0.95f, 1.95f)); return; }
            if (onGround && smoothSpeed > 0.16f) {
                boolean superFast = QuicksilverClient.gear(owner.getUUID(), Quicksilver.Gear.STRIDE).ordinal() >= Quicksilver.Gear.SONIC.ordinal() && smoothSpeed > 0.45f;
                transition(superFast ? State.SUPER_RUN : State.RUN, 3, Mth.clamp(0.95f + smoothSpeed * (superFast ? 0.55f : 0.90f), 0.95f, 2.15f));
                return;
            }
            transition(State.IDLE, 4, 1.0f);
        }

        private void transition(State next, int fade, float spd) {
            speedMod.speed = spd;
            if (next != current) play(next, fade);
        }

        private void play(State next, int fade) {
            current = next;
            var clip = next.clip == null ? null : PlayerAnimationRegistry.getAnimation(next.clip);
            IAnimation anim = clip == null ? null : new KeyframeAnimationPlayer(clip).setFirstPersonMode(FirstPersonMode.VANILLA);
            replaceAnimationWithFade(AbstractFadeModifier.standardFadeIn(fade, Ease.OUTSINE), anim);
        }
    }
}
