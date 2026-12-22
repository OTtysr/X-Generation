package dev.xgeneration.flight;

/**
 * Per-tick control inputs consumed by {@link AeroPhysicsSolver}.
 */
public record FlightInput(
        boolean jumpPressed,
        boolean jumpHeld,
        boolean brakeHeld,
        boolean burstPressed,
        float forward,
        float strafe,
        boolean sneaking,
        boolean sprinting,
        float yawDeg,
        float pitchDeg
) {
    public static final FlightInput NEUTRAL = new FlightInput(
            false, false, false, false, 0f, 0f, false, false, 0f, 0f);
}
