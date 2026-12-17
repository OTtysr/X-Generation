package dev.xgeneration.magik;

/** Wire-stable animation cues; never put client-only classes in this enum. */
enum MagikMotion {
    STOP, DRAW_GREAT, DRAW_LONG, SHEATHE,
    GREAT_SWEEP, LONG_CUT_A, LONG_CUT_B,
    GREAT_CHARGE, LONG_CHARGE, GREAT_RELEASE,
    DASH, COMBO, GATE_OPEN, GATE_STEP, GATE_DEMON, DEMON_CALL,
    FORM_IN, FORM_OUT, ARMOR_PULSE,
    GREAT_RETURN, GREAT_OVERHEAD, LONG_THRUST, LONG_LOW_CUT;
}
