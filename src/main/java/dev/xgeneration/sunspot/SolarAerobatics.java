package dev.xgeneration.sunspot;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;

/** Sunspot's camera-relative powered flight. Owns movement only, never the camera or model. */
public final class SolarAerobatics {
    /** Latest client simulation sample for first/third-person flight presentation. */
    public record FlightMotion(boolean flying, boolean sprinting, float forward, float strafe,
                               float vertical, float speed, float launch, float recovery) {}

    private static final FlightMotion IDLE = new FlightMotion(false, false, 0, 0, 0, 0, 0, 0);
    private static final double CRUISE_FORWARD = 0.32, CRUISE_BACK = 0.24, CRUISE_SIDE = 0.27, CRUISE_VERTICAL = 0.25;
    private static final double BOOST_FORWARD = 0.90, BOOST_BACK = 0.57, BOOST_SIDE = 0.48, BOOST_VERTICAL = 0.59;
    private static LocalPlayer owner;
    private static ClientLevel world;
    private static Vec3 inertia = Vec3.ZERO;
    private static FlightMotion motion = IDLE;
    private static int motionTick = -1;
    private static final FlightMotion HOVER_POSE = new FlightMotion(true, false, 0, 0, 0, 0, 0, 0);

    private SolarAerobatics() {}

    public static FlightMotion sample(LocalPlayer p) {
        return p != null && p == owner && Minecraft.getInstance().level == world && isFlight(p) ? motion : IDLE;
    }

    /**
     * Read-only presentation sample. Keep the raw movement state for the original camera/QA;
     * an idle GUI, skipped travel, or collision must not leave the third-person rig diving
     * using last frame's intent. Pose code separately interpolates adjacent tick samples.
     */
    static FlightMotion samplePose(LocalPlayer p) {
        var mc = Minecraft.getInstance();
        if (p == null || !isFlight(p)) return IDLE;
        if (SolarFireClient.absorbing(p)) return HOVER_POSE;
        if (p != owner || mc.level != world || !SolarFlightClient.ready(mc, p))
            return HOVER_POSE;
        long age = (long) p.tickCount - motionTick;
        if (motionTick < 0 || age < 0 || age > 1 || !motion.flying())
            return HOVER_POSE;

        // At a wall or the start of motion, the rig should lean with actual travel,
        // not assume full forward/side speed from the keys. Do not project the
        // old velocity against the new camera aim: that creates false side-banks.
        float speed = Float.isFinite(motion.speed()) ? Math.max(0, motion.speed()) : 0;
        float u = Math.min(1f, speed / .16f);
        float moving = u*u*(3f - 2f*u);
        return new FlightMotion(true, motion.sprinting(), motion.forward()*moving,
                motion.strafe()*moving, motion.vertical()*moving, speed,
                motion.launch()*moving, motion.recovery());
    }

    private static boolean isFlight(LocalPlayer player) {
        return SolarFlight.canBoost(player) && !player.isFallFlying() && !player.isSwimming();
    }

    private static void reset(LocalPlayer player) {
        owner = player;
        world = player == null ? null : Minecraft.getInstance().level;
        inertia = Vec3.ZERO;
        motion = IDLE;
        motionTick = -1;
    }

    /** Invoked from the local player's normal travel call; still uses Minecraft collision resolution. */
    public static boolean travel(LocalPlayer player) {
        boolean channeling = SolarFireClient.absorbing(player);
        if (channeling && SolarFlight.activeHover(player)) {
            // The server confirmed an actual source and this pilot was already flying.
            // Freeze in-place with no queued boost or momentum, keeping the native flight
            // flags intact. Release/loss of source immediately returns to normal travel.
            if (owner != player || world != Minecraft.getInstance().level) reset(player);
            SolarFlightClient.sample(Minecraft.getInstance(), player); // disarms sprint, sends stop if needed
            inertia = Vec3.ZERO;
            player.setDeltaMovement(Vec3.ZERO);
            player.fallDistance = 0;
            player.walkAnimation.update(0f, .4f);
            motion = HOVER_POSE;
            motionTick = player.tickCount;
            return true;
        }
        PalmThrust thrust = channeling ? PalmThrust.OFF : PalmThrustClient.current(player);
        float multiplier=1+.4f*SolarFireClient.sunPower(player);
        if (!isFlight(player)) {
            // Preserve vanilla collision, gravity and landing outside powered flight.
            if (channeling) {
                Vec3 velocity = player.getDeltaMovement();
                player.setDeltaMovement(0, Math.min(0, velocity.y), 0);
            }
            if (thrust.active()) {
                Vec3 velocity = player.getDeltaMovement();
                Vec3 wanted = thrust.velocity(player, 1).scale(multiplier);
                if (thrust.vertical() == 0 && Math.abs(wanted.y) < .01)
                    wanted = new Vec3(wanted.x, velocity.y, wanted.z);
                player.setDeltaMovement(velocity.lerp(wanted, .85));
                player.fallDistance = 0;
            }
            if (owner != null) reset(null);
            return false;
        }
        if (owner != player || world != Minecraft.getInstance().level) reset(player);

        var controls = SolarFlightClient.sample(Minecraft.getInstance(), player);
        float forward = controls.forward(), strafe = controls.strafe(), vertical = controls.vertical();
        boolean sprint = controls.sprint();
        if (thrust.active()) {
            forward = thrust.forward();
            strafe = thrust.side();
            vertical = thrust.vertical();
        }
        // A/D uses a steady target speed without a transient on start or reversal.
        float launch = sprint && (forward != 0 || vertical != 0)
                ? (!motion.sprinting() ? 1 : decay(motion.launch(), 0.65f)) : 0;
        float recovery = motion.sprinting() && !sprint ? 1 : decay(motion.recovery(), 0.66f);

        // Heading stays exactly with the player's aim. Strafe uses yaw only, so looking up
        // during a side-step never turns it into a corkscrew or adds vertical drift.
        Vec3 look = player.getLookAngle();
        Vec3 flat = Vec3.directionFromRotation(0, player.getYRot());
        Vec3 right = new Vec3(-flat.z, 0, flat.x);
        double forwardSpeed = forward >= 0
                ? (sprint ? BOOST_FORWARD : CRUISE_FORWARD) : (sprint ? BOOST_BACK : CRUISE_BACK);
        double strafeSpeed = sprint ? BOOST_SIDE : CRUISE_SIDE;
        double riseSpeed = sprint ? BOOST_VERTICAL : CRUISE_VERTICAL;
        double a = forward * forwardSpeed, b = strafe * strafeSpeed, c = vertical * riseSpeed;
        Vec3 target = look.scale(a).add(right.scale(b)).add(0, c, 0);
        double max = Math.max(Math.abs(a), Math.max(Math.abs(b), Math.abs(c)));
        double wantedSpeed = target.length();
        if (wantedSpeed > max) target = target.scale(max / wantedSpeed);

        // Intent can switch on the current tick; velocity subsequently eases into the new path.
        // Letting go brakes sooner than the boost accelerates, instead of making movement floaty.
        double acceleration = max == 0 ? 0.68 : inertia.dot(target) < 0 ? 0.57
                : sprint ? 0.45 : motion.sprinting() ? 0.64 : 0.46;
        Vec3 next = inertia.lerp(target.scale(multiplier), acceleration);
        if (thrust.active()) {
            Vec3 push = thrust.velocity(player, 1);
            // Keep sprint speed under the jet, with a bounded extra impulse along its axis.
            if (sprint) push = push.normalize().scale(Math.min(1.55, max + .72 * push.length()));
            next = inertia.lerp(push.scale(multiplier), .85);
        }
        if (next.lengthSqr() < 1.0e-5) next = Vec3.ZERO;

        Vec3 start = player.position();
        player.fallDistance = 0;
        player.setDeltaMovement(next);
        player.move(MoverType.SELF, next);
        Vec3 moved = player.position().subtract(start);
        // Reset blocked components so accumulated speed cannot fire the player out of a wall.
        inertia = new Vec3(unblocked(next.x, moved.x), unblocked(next.y, moved.y), unblocked(next.z, moved.z));
        // Custom travel skips vanilla's walk cycle update. Fade the last ground stride.
        player.walkAnimation.update(0f, .4f);
        player.setDeltaMovement(inertia);
        motion = new FlightMotion(true, sprint, forward, strafe, vertical, (float) inertia.length(), launch, recovery);
        motionTick = player.tickCount;
        return true;
    }

    private static double unblocked(double planned, double actual) {
        return Math.abs(planned - actual) <= 1.0e-5 ? planned : 0;
    }

    private static float decay(float value, float retention) {
        return value < 0.015f ? 0 : value * retention;
    }
}
