package dev.xgeneration.flight;

/**
 * Camera and banking presentation mode for the aerodynamic flight engine.
 * Inspired by Do a Barrel Roll while keeping a combat-friendly default.
 */
public enum FlightMode {
    /** Default: standard look aim with gentle turn banking (±15°) and subtle speed FOV. */
    COMBAT_STABLE,
    /** Optional: stronger dynamic banking and livelier horizon tilt for aerobatic flight. */
    AEROBATIC_ROLL;

    public FlightMode next() {
        return this == COMBAT_STABLE ? AEROBATIC_ROLL : COMBAT_STABLE;
    }

    public static FlightMode fromOrdinal(int ordinal) {
        FlightMode[] values = values();
        return ordinal >= 0 && ordinal < values.length ? values[ordinal] : COMBAT_STABLE;
    }
}
