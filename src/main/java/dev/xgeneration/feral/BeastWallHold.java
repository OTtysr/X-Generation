package dev.xgeneration.feral;

/** One six-second wall-grip window until the player lands. */
final class BeastWallHold {
    static final int LIMIT = 120;
    static final int WARNING = 20;
    private int startedAt = -1;

    boolean begin(int tick) {
        if (startedAt < 0) startedAt = tick;
        return remaining(tick) > 0;
    }

    int remaining(int tick) {
        return startedAt < 0 ? LIMIT : Math.max(0, LIMIT - (tick - startedAt));
    }

    void reset() { startedAt = -1; }
}