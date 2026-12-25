package dev.xgeneration.quicksilver.client;

import dev.kosmx.playerAnim.api.firstPerson.FirstPersonMode;
import dev.kosmx.playerAnim.api.layered.IAnimation;
import dev.kosmx.playerAnim.api.layered.KeyframeAnimationPlayer;
import dev.kosmx.playerAnim.api.layered.ModifierLayer;
import dev.kosmx.playerAnim.api.layered.modifier.AbstractFadeModifier;
import dev.kosmx.playerAnim.api.layered.modifier.SpeedModifier;
import dev.kosmx.playerAnim.core.util.Ease;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationAccess;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationFactory;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationRegistry;
import dev.xgeneration.XGeneration;
import dev.xgeneration.quicksilver.Quicksilver;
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

/**
 * Blockbench keyframe animation controller for Quicksilver, powered by player-animation-lib
 * (assets/xgeneration/player_animation/quicksilver.json).
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class QuicksilverAnim {
    public static final ResourceLocation LAYER_ID = XGeneration.id("quicksilver_anim");
    private static final ResourceLocation CLIP_RUN = XGeneration.id("quicksilver_run");
    private static final ResourceLocation CLIP_SUPER_RUN = XGeneration.id("quicksilver_super_run");
    private static final ResourceLocation CLIP_BACKPEDAL = XGeneration.id("quicksilver_backpedal");
    private static final ResourceLocation CLIP_CHARGE = XGeneration.id("quicksilver_charge");
    private static final ResourceLocation CLIP_DASH = XGeneration.id("quicksilver_dash");
    private static final ResourceLocation CLIP_TARGET_DASH = XGeneration.id("quicksilver_target_dash");
    private static final ResourceLocation CLIP_PUNCH_RIGHT = XGeneration.id("quicksilver_punch_right");
    private static final ResourceLocation CLIP_PUNCH_LEFT = XGeneration.id("quicksilver_punch_left");
    private static final ResourceLocation CLIP_LEAP = XGeneration.id("quicksilver_leap");
    private static final ResourceLocation CLIP_SKID = XGeneration.id("quicksilver_skid");

    private enum State { IDLE, RUN, SUPER_RUN, BACKPEDAL, CHARGE, LEAP, DASH, TARGET_DASH, PUNCH_RIGHT, PUNCH_LEFT, SKID }

    private QuicksilverAnim() {}

    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        @SubscribeEvent
        public static void client(FMLClientSetupEvent event) {
            PlayerAnimationFactory.ANIMATION_DATA_FACTORY.registerFactory(LAYER_ID, 42, Track::new);
        }
    }

    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof AbstractClientPlayer p)) return;
        var raw = PlayerAnimationAccess.getPlayerAssociatedData(p).get(LAYER_ID);
        if (raw instanceof Track track) track.update();
    }

    private static final class Track extends ModifierLayer<IAnimation> {
        private final AbstractClientPlayer owner;
        private final SpeedModifier speedMod = new SpeedModifier(1.0f);
        private State current = State.IDLE;
        private double prevX, prevZ;
        private boolean hasPrev;
        private float smoothSpeed;
        private float peakSpeed;
        private int skidTicks;
        private long lastHandledPunchTick = Long.MIN_VALUE;

        Track(AbstractClientPlayer owner) {
            this.owner = owner;
            addModifierLast(speedMod);
        }

        private boolean eligible() {
            if (!owner.isAlive() || owner.isRemoved() || owner.isSpectator() || owner.isPassenger()
                    || owner.isSwimming() || owner.isSleeping() || owner.isFallFlying()
                    || owner.isAutoSpinAttack() || owner.isUsingItem() || !Quicksilver.powered(owner)) {
                return false;
            }
            Quicksilver.Gear gear = QuicksilverClient.gear(owner.getUUID(), Quicksilver.Gear.NORMAL);
            return gear.ordinal() >= Quicksilver.Gear.STRIDE.ordinal()
                    || QuicksilverStrikeClient.isDashing(owner)
                    || QuicksilverStrikeClient.isCharging(owner);
        }

        void update() {
            double x = owner.getX(), z = owner.getZ();
            double dx = hasPrev ? (x - prevX) : 0.0;
            double dz = hasPrev ? (z - prevZ) : 0.0;
            double horiz = Math.hypot(dx, dz);
            if (horiz > 12.0) horiz = 0.0;
            prevX = x;
            prevZ = z;
            hasPrev = true;
            smoothSpeed = Mth.lerp(0.42f, smoothSpeed, (float) horiz);

            if (!eligible()) {
                peakSpeed = 0f;
                skidTicks = 0;
                transition(State.IDLE, 3);
                return;
            }

            boolean dashing = QuicksilverStrikeClient.isDashing(owner);
            boolean charging = QuicksilverStrikeClient.isCharging(owner);
            boolean onGround = owner.onGround();
            Quicksilver.Gear gear = QuicksilverClient.gear(owner.getUUID(), Quicksilver.Gear.NORMAL);

            // Detect backward running (velocity opposite to facing vector).
            Vec3 look = owner.getLookAngle();
            double flatLen = Math.hypot(look.x, look.z);
            double fwdDot = (horiz > 0.06 && flatLen > 1e-4)
                    ? ((dx * look.x + dz * look.z) / (horiz * flatLen))
                    : 0.0;
            boolean movingBackward = onGround && !dashing && !charging && smoothSpeed > 0.14f && fwdDot < -0.25;

            // Backward speed-slip VFX: crisp silver-white air wake & sparks kicking forward from heels when backing up fast.
            if (movingBackward && owner.tickCount % 2 == 0) {
                double fx = look.x / flatLen, fz = look.z / flatLen;
                owner.level().addParticle(ParticleTypes.CLOUD,
                        owner.getX() + fx * 0.35, owner.getY() + 0.12, owner.getZ() + fz * 0.35,
                        fx * 0.12, 0.03, fz * 0.12);
                owner.level().addParticle(ParticleTypes.ELECTRIC_SPARK,
                        owner.getX() + (owner.getRandom().nextDouble() - 0.5) * 0.45,
                        owner.getY() + 0.25 + owner.getRandom().nextDouble() * 0.5,
                        owner.getZ() + (owner.getRandom().nextDouble() - 0.5) * 0.45,
                        fx * 0.18, 0.04, fz * 0.18);
            }

            // Track high-speed braking skid.
            if (onGround && !dashing && !charging && !movingBackward && smoothSpeed > 0.36f) {
                peakSpeed = Math.max(peakSpeed * 0.92f, smoothSpeed);
            } else if (onGround && !dashing && !charging && peakSpeed > 0.55f && smoothSpeed < 0.18f) {
                skidTicks = 6;
                peakSpeed = 0f;
            } else {
                peakSpeed *= 0.85f;
            }
            if (skidTicks > 0 && (!onGround || smoothSpeed > 0.32f || dashing || charging)) {
                skidTicks = 0;
            } else if (skidTicks > 0) {
                skidTicks--;
            }

            // Priority 1: Snappy alternating strike punch (6 ticks).
            float punchAge = QuicksilverStrikeClient.punchAge(owner, 0f);
            if (punchAge >= 0f && punchAge < 6.0f) {
                State punchState = QuicksilverStrikeClient.lastPunchLeft(owner) ? State.PUNCH_LEFT : State.PUNCH_RIGHT;
                long nowTick = owner.level().getGameTime();
                if (current != punchState || nowTick - lastHandledPunchTick >= 4) {
                    lastHandledPunchTick = nowTick;
                    speedMod.speed = 1.0f;
                    play(punchState, 1);
                }
                return;
            }

            // Priority 2: Right-click free dash / target-lock dash.
            if (dashing) {
                speedMod.speed = 1.0f;
                transition(QuicksilverStrikeClient.isTargetDash(owner) ? State.TARGET_DASH : State.DASH, 2);
                return;
            }

            // Priority 3: Crouch-start dash charge windup.
            if (charging) {
                speedMod.speed = 1.0f;
                transition(State.CHARGE, 2);
                return;
            }

            // Priority 4: High-speed braking skid.
            if (skidTicks > 0) {
                speedMod.speed = 1.0f;
                transition(State.SKID, 2);
                return;
            }

            // Priority 5: Airborne speed-scaled leap.
            if (!onGround && (smoothSpeed > 0.24f || Math.abs(owner.getDeltaMovement().y) > 0.14)) {
                speedMod.speed = 1.0f;
                transition(State.LEAP, 3);
                return;
            }

            // Priority 6: Backward speedster backpedal.
            if (movingBackward) {
                speedMod.speed = Mth.clamp(0.95f + smoothSpeed * 0.85f, 0.95f, 1.95f);
                transition(State.BACKPEDAL, 2);
                return;
            }

            // Priority 7: Forward ground running (LEGO sprinter Run vs Super Run).
            if (onGround && smoothSpeed > 0.16f) {
                boolean superFast = gear.ordinal() >= Quicksilver.Gear.SONIC.ordinal() && smoothSpeed > 0.45f;
                speedMod.speed = Mth.clamp(0.95f + smoothSpeed * (superFast ? 0.55f : 0.90f), 0.95f, 2.15f);
                transition(superFast ? State.SUPER_RUN : State.RUN, 3);
                return;
            }

            speedMod.speed = 1.0f;
            transition(State.IDLE, 4);
        }

        private void transition(State next, int fadeTicks) {
            if (next == current) return;
            play(next, fadeTicks);
        }

        private void play(State next, int fadeTicks) {
            current = next;
            if (next == State.IDLE) {
                replaceAnimationWithFade(AbstractFadeModifier.standardFadeIn(fadeTicks, Ease.OUTSINE), null);
                return;
            }
            ResourceLocation id = switch (next) {
                case RUN -> CLIP_RUN;
                case SUPER_RUN -> CLIP_SUPER_RUN;
                case BACKPEDAL -> CLIP_BACKPEDAL;
                case CHARGE -> CLIP_CHARGE;
                case DASH -> CLIP_DASH;
                case TARGET_DASH -> CLIP_TARGET_DASH;
                case PUNCH_RIGHT -> CLIP_PUNCH_RIGHT;
                case PUNCH_LEFT -> CLIP_PUNCH_LEFT;
                case LEAP -> CLIP_LEAP;
                case SKID -> CLIP_SKID;
                default -> null;
            };
            var clip = id == null ? null : PlayerAnimationRegistry.getAnimation(id);
            if (clip == null) {
                replaceAnimationWithFade(AbstractFadeModifier.standardFadeIn(fadeTicks, Ease.OUTSINE), null);
                return;
            }
            var player = new KeyframeAnimationPlayer(clip).setFirstPersonMode(FirstPersonMode.VANILLA);
            replaceAnimationWithFade(AbstractFadeModifier.standardFadeIn(fadeTicks, Ease.OUTSINE), player);
        }
    }
}
