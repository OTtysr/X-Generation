package dev.xgeneration.flight;

/**
 * Unified aerodynamic flight states shared by wing, glide, and aerobatic characters.
 * Profiles opt in to the states they support via {@link FlightProfile}.
 */
public enum FlightState {
    /** Resting on ground or swimming; wings fold naturally. */
    GROUND(false),
    /** Short updraft launch impulse from ground (inspired by Wind Born Updraft). */
    TAKEOFF(true),
    /** Standard aerodynamic glide converting pitch/altitude to airspeed and lift. */
    GLIDE(true),
    /** Steep nose-down acceleration building kinetic dive energy. */
    DIVE(true),
    /** Air brake / flare: upright stance, wide wings, rapid forward deceleration. */
    BRAKE(true),
    /** Low-speed active wing-beat hover for aiming, casting, or rescuing allies. */
    HOVER(true),
    /** Short forward/upward lunge burst (inspired by Wind Born Tempest). */
    BURST(true),
    /** Active wingbeats: forward cruise or a sustained climbing stroke. */
    POWERED(true),
    /** Fast powered flight; wider radius and a swept wing posture. */
    SPRINT(true),
    /** Lift loss with a separate recovery threshold; never a free automatic hover. */
    STALL(true);

    private final boolean airborne;

    FlightState(boolean airborne) {
        this.airborne = airborne;
    }

    public boolean isAirborne() {
        return airborne;
    }

    public static FlightState fromOrdinal(int ordinal) {
        FlightState[] values = values();
        return ordinal >= 0 && ordinal < values.length ? values[ordinal] : GROUND;
    }
}
