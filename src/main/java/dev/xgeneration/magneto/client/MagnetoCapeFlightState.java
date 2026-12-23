package dev.xgeneration.magneto.client;

import dev.xgeneration.magneto.MagnetoFlightSync;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.threetag.palladium.entity.PalladiumPlayerExtension;

import static dev.xgeneration.magneto.MagnetoFlightKinematics.*;

/**
 * Stateless, tick-oriented visual measurements for the Magneto wardrobe.
 *
 * The magnetic lease, including level-one hover time/controlled descent and the level-two/three
 * native sprint handoff, has an existing server-to-tracker snapshot. Use that rather than the
 * camera, local keybindings, {@code mayfly}, or an assumed sprint/crouch animation state.
 * No input, movement, abilities, packet, entity or model state is written here.
 */
public final class MagnetoCapeFlightState {
    public enum Kind {
        GROUND, RISING, HOVER, DESCENDING, GLIDE, BOOST, FALL, OTHER_FLIGHT
    }

    /**
     * Horizontal speed, forward, lateral and vertical are blocks / tick. Forward is positive
     * towards the player's front (-Z in body/model space); lateral is positive model +X.
     * Vertical is positive upwards. Turn is wrapped body-yaw change in degrees / tick.
     * Crouch, advancedFlight and flightWeight are unitless 0..1.
     */
    public record Sample(Kind kind, float speed, float forward, float lateral,
                         float vertical, float turn, float crouch,
                         float advancedFlight, float flightWeight) {}

    private static final Sample IDLE = new Sample(Kind.GROUND, 0, 0, 0, 0, 0, 0, 0, 0);
    private static final double MAX_DISPLACEMENT = 4.5;
    private static final double MAX_VERTICAL = 3.0;

    private MagnetoCapeFlightState() {}

    /**
     * Use whole tick's position delta, not a fractional render delta or the local input. A
     * RemotePlayer is moved by vanilla position interpolation: its getDeltaMovement() often
     * remains zero (or a stale motion packet), while these tick positions are accurate. The
     * cloth integrator interpolates its OWN previous/current sample; this method is identical
     * at partial=0 and partial=1 for the same tick and therefore safe across render passes.
     */
    public static Sample sample(LivingEntity wearer, float partial) {
        if (wearer == null || !wearer.isAlive() || wearer.isRemoved()
                || wearer.isPassenger() || wearer.isSleeping() || wearer.isSwimming()
                || wearer.isInWaterOrBubble() || wearer.isInLava() || wearer.onClimbable()
                || wearer.isSpectator()) return IDLE;

        boolean grounded = wearer.onGround();
        int phase = OFF;
        boolean advanced = false;
        boolean otherFlying = wearer.isFallFlying();
        if (!grounded && wearer instanceof Player player) {
            boolean vanillaFlying = player.getAbilities().flying;
            // While the server's lease is valid, use its phase even if another render/flight
            // layer reports a vanilla-looking pose or transient ability flags. Palladium may
            // present a FALL_FLYING model pose during native propelled flight. Creative and
            // spectator are excluded immediately; the server clears other invalid leases.
            if (!player.isCreative()) {
                phase = MagnetoFlightSync.clientMode(player);
                advanced = phase != OFF && MagnetoFlightSync.clientAdvanced(player);
            }
            // Only interpret generic flight indicators when there is no magnetic phase.
            if (phase == OFF) otherFlying |= vanillaFlying || nativeOtherFlight(player);
        }

        double dx = wearer.getX() - wearer.xo, dy = wearer.getY() - wearer.yo, dz = wearer.getZ() - wearer.zo;
        return resolve(grounded, phase, advanced, otherFlying, wearer.isCrouching(),
                dx, dy, dz, wearer.yBodyRot, wearer.yBodyRotO);
    }

    private static boolean nativeOtherFlight(Player player) {
        if (!player.level().isClientSide || !(player instanceof PalladiumPlayerExtension ext)) return false;
        var handler = ext.palladium$getFlightHandler();
        // Merely possessing a provider does not mean an entity is flying. This also recognizes
        // the remote native propulsion pose during a brief magnetic/custom pose hand-off.
        return handler != null && handler.getFlightType().isNotNull()
                && handler.getHoveringAnimation(1.0f) > .025f;
    }

    /**
     * Continuous horizontal/prone pose weight for the render-time cape safety envelope.
     *
     * Unlike the authoritative logical phase, Palladium's native body rotation has eased
     * entry/exit (10-tick hovering animation, 14-tick propulsion, animation-state blend).
     * Root pitch makes the model's local +Z rear become world-up and +Y along trailing
     * feet at a level 80–90 degree flight. Follow that real pose, including after mode 5
     * releases: do not key this envelope on a binary BOOST flag or getFlightType().
     *
     * This mirrors ONLY the visual BODY-X pitch of Palladium FlightAnimation in both
     * 4.5.10 and 4.5.11. The actual render transform can take priority if available.
     * An ordinary forward hovering/moving pose leans at most 30 degrees and yields zero.
     */
    public static float proneWeight(LivingEntity wearer, float partial) {
        if (!(wearer instanceof Player player) || !wearer.isAlive() || wearer.isRemoved()
                || wearer.isSpectator() || !wearer.level().isClientSide) return 0f;
        if (!(player instanceof PalladiumPlayerExtension ext)) return 0f;
        var h = ext.palladium$getFlightHandler();
        if (h == null) return 0f;
        float t = unit(partial), hover = unit(h.getHoveringAnimation(t));
        if (hover <= 0f) return 0f;
        float prop = unit(h.getPropulsionScale(t));
        float f = h.getForwardMotion(t);
        float look = player.getViewXRot(t);
        if (!Float.isFinite(f)) f = 0f;
        if (!Float.isFinite(look)) look = 0f;
        f = Mth.clamp(f, -1f, 1f);
        look = Mth.clamp(look, -90f, 90f);
        float blendProgress = h.getBlendProgress(t);
        float blend = Float.isFinite(blendProgress)
                ? net.threetag.palladium.util.Easing.OUTSINE.apply(unit(blendProgress))
                : 1f;
        float before = nativeBodyPitch(h.getBlendFromState(), prop, f, look);
        float after = nativeBodyPitch(h.getAnimationState(), prop, f, look);
        // FlightAnimation.apply negates this pitch and uses hovering as its multiplier.
        float renderedPitch = hover * Mth.lerp(unit(blend), before, after);
        return proneFromPitch(renderedPitch);
    }

    private static float nativeBodyPitch(net.threetag.palladium.entity.FlightHandler.AnimationState state,
                                         float propulsion, float forward, float look) {
        if (state == null) return 0f;
        return switch (state) {
            case HOVERING, PROPELLED -> propulsion * (look + 80f)
                    + 30f * forward * (1f - propulsion);
            case MOVING -> 30f * forward;
            case ROLLING_LEFT, ROLLING_RIGHT -> look + 80f;
        };
    }

    /** At the ordinary 30-degree hover tilt leave the divine cape fan undisturbed. */
    static float proneFromPitch(float degrees) {
        if (!Float.isFinite(degrees)) return 0f;
        float x = unit((Math.abs(degrees) - 30f) / 40f);
        return x * x * (3f - 2f * x);
    }

    private static float unit(float f) {
        return Float.isFinite(f) ? Mth.clamp(f, 0f, 1f) : 0f;
    }

    /** Pure transform used by the renderer; package-visible for numeric checks. */
    static Sample resolve(boolean grounded, int phase, boolean advanced, boolean otherFlying,
                          boolean crouching, double dx, double dy, double dz,
                          float yaw, float oldYaw) {
        // Ground is immediate (always wins over an in-flight snapshot that is a tick late).
        Kind kind = grounded ? Kind.GROUND : switch (phase) {
            case RISE -> Kind.RISING;
            case HOVER -> Kind.HOVER;
            case DESCEND -> Kind.DESCENDING;
            case GLIDE -> Kind.GLIDE;
            case BOOST -> Kind.BOOST;
            default -> otherFlying ? Kind.OTHER_FLIGHT : Kind.FALL;
        };

        boolean magnetic = !grounded && phase >= RISE && phase <= BOOST;
        float flightWeight = switch (kind) {
            case RISING, HOVER, DESCENDING, BOOST, OTHER_FLIGHT -> 1.0f;
            case GLIDE -> .65f;
            case GROUND, FALL -> 0.0f; // gravity/free-fall air motion is represented by vertical
        };

        // Ignore discontinuities (teleports, respawn, dimension changes, first remote spawn)
        // instead of applying a massive fictitious gust; legitimate boosted travel is bounded.
        if (!Double.isFinite(dx) || !Double.isFinite(dy) || !Double.isFinite(dz)
                || Math.hypot(dx, dz) > MAX_DISPLACEMENT || Math.abs(dy) > MAX_DISPLACEMENT) {
            dx = dy = dz = 0;
        }
        if (!Float.isFinite(yaw)) yaw = 0;
        if (!Float.isFinite(oldYaw)) oldYaw = yaw;

        double angle = Math.toRadians(yaw);
        float forward = (float)(-dx * Math.sin(angle) + dz * Math.cos(angle));
        float lateral = (float)(dx * Math.cos(angle) + dz * Math.sin(angle));
        float speed = (float)Math.hypot(dx, dz);
        // Suppress replication/coordinate epsilon, keep a single consistent direction+speed.
        if (speed < .004f) forward = lateral = speed = 0;
        float vertical = grounded ? 0 : (float)Mth.clamp(dy, -MAX_VERTICAL, MAX_VERTICAL);
        if (Math.abs(vertical) < .004f) vertical = 0;
        float turn = Mth.clamp(Mth.wrapDegrees(yaw - oldYaw), -75f, 75f);

        return new Sample(kind, speed, forward, lateral, vertical, turn,
                grounded && crouching ? 1f : 0f, magnetic && advanced ? 1f : 0f, flightWeight);
    }
}

