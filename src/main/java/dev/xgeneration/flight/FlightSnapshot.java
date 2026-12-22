package dev.xgeneration.flight;

/**
 * Standardized simulation state and pose/wing animation signals emitted by {@link AeroPhysicsSolver}.
 * Multi-segment wing renderers and player pose layers consume these normalized fields directly.
 */
public record FlightSnapshot(
        FlightState state,
        float speed,
        float verticalSpeed,
        float pitchDeg,
        float yawDeg,
        float bankDeg,
        float flapPhase,
        float spread,
        float sweepBack,
        float brakeBlend,
        float hoverBlend,
        float flapPulse,
        float diveEnergy,
        int burstRemaining,
        int flapCooldown,
        int burstCooldown,
        int updraftCooldown,
        int tickCount
) {
    public static final FlightSnapshot IDLE = new FlightSnapshot(
            FlightState.GROUND,
            0f, 0f, 0f, 0f, 0f,
            0f, 0f, 0f, 0f, 0f, 0f, 0f,
            0, 0, 0, 0, 0
    );

    public boolean isFlying() {
        return state.isAirborne();
    }

    public FlightSnapshot withAngleAndState(
            FlightState newState, float newSpeed, float newVerticalSpeed,
            float newPitchDeg, float newYawDeg, float newBankDeg,
            float newFlapPhase, float newSpread, float newSweepBack,
            float newBrakeBlend, float newHoverBlend, float newFlapPulse
    ) {
        return new FlightSnapshot(
                newState, newSpeed, newVerticalSpeed,
                newPitchDeg, newYawDeg, newBankDeg,
                newFlapPhase, newSpread, newSweepBack,
                newBrakeBlend, newHoverBlend, newFlapPulse,
                diveEnergy, burstRemaining, flapCooldown, burstCooldown, updraftCooldown, tickCount
        );
    }

    public static FlightSnapshot lerp(FlightSnapshot a, FlightSnapshot b, float t) {
        float k = Math.max(0f, Math.min(1f, t));
        return new FlightSnapshot(
                b.state,
                lerpF(a.speed, b.speed, k),
                lerpF(a.verticalSpeed, b.verticalSpeed, k),
                lerpF(a.pitchDeg, b.pitchDeg, k),
                lerpAngleDeg(a.yawDeg, b.yawDeg, k),
                lerpF(a.bankDeg, b.bankDeg, k),
                lerpPhase(a.flapPhase, b.flapPhase, k),
                lerpF(a.spread, b.spread, k),
                lerpF(a.sweepBack, b.sweepBack, k),
                lerpF(a.brakeBlend, b.brakeBlend, k),
                lerpF(a.hoverBlend, b.hoverBlend, k),
                lerpF(a.flapPulse, b.flapPulse, k),
                lerpF(a.diveEnergy, b.diveEnergy, k),
                b.burstRemaining,
                b.flapCooldown,
                b.burstCooldown,
                b.updraftCooldown,
                b.tickCount
        );
    }

    private static float lerpF(float a, float b, float t) {
        return a + (b - a) * t;
    }

    private static float lerpAngleDeg(float a, float b, float t) {
        float delta = ((b - a + 540f) % 360f) - 180f;
        return a + delta * t;
    }

    private static float lerpPhase(float a, float b, float t) {
        float delta = b - a;
        if (delta > 0.5f) delta -= 1f;
        if (delta < -0.5f) delta += 1f;
        float out = a + delta * t;
        return out < 0f ? out + 1f : (out >= 1f ? out - 1f : out);
    }
}
