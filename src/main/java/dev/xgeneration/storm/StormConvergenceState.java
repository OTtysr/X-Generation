package dev.xgeneration.storm;

import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** Server-side accounting for one held, repeatedly verified convergence channel. */
final class StormConvergenceState {
    static final int REQUIRED_TICKS = 100, AIM_GRACE_TICKS = 6;
    private static final int MAX_ADJACENT_TICKS = 2;

    private ResourceKey<Level> dimension;
    private long vortexId, rainId, began = -1, lastHit = -1;
    private Vec3 anchor;
    private int progress;
    private boolean adjacent;

    /**
     * Call only after the authoritative direct hand ray has reached the same live vortex
     * inside the caster's live rain field. The anchor is the stable vortex anchor, not
     * the continuously moving spot where the ray intersects it.
     */
    int hit(long now, ResourceKey<Level> dimension, long vortexId, long rainId, Vec3 anchor) {
        if (now < 0 || dimension == null || anchor == null
                || !Double.isFinite(anchor.x) || !Double.isFinite(anchor.y) || !Double.isFinite(anchor.z)) {
            reset();
            return 0;
        }
        if (lastHit < 0 || now < lastHit || now - lastHit > AIM_GRACE_TICKS
                || !dimension.equals(this.dimension) || vortexId != this.vortexId || rainId != this.rainId
                || !anchor.equals(this.anchor)) {
            this.dimension = dimension;
            this.vortexId = vortexId;
            this.rainId = rainId;
            this.anchor = anchor;
            began = lastHit = now;
            progress = 0; // The first verified sample is not elapsed channel time.
            adjacent = true;
            return 0;
        }

        long elapsed = now - lastHit;
        if (adjacent && elapsed > 0 && elapsed <= MAX_ADJACENT_TICKS)
            progress = Math.min(REQUIRED_TICKS, progress + (int) elapsed);
        // A skipped interval can keep the preview alive but never counts as channel time.
        lastHit = now;
        adjacent = true;
        return progress;
    }

    /** A real ray miss breaks adjacency, even while the existing total remains in aim grace. */
    void miss(long now) {
        adjacent = false;
        if (lastHit >= 0 && (now < lastHit || now - lastHit > AIM_GRACE_TICKS)) reset();
    }

    int progress() { return progress; }
    boolean ready() { return progress >= REQUIRED_TICKS; }
    long began() { return began; }
    Vec3 anchor() { return anchor; }

    void reset() {
        dimension = null;
        anchor = null;
        vortexId = rainId = 0;
        began = lastHit = -1;
        progress = 0;
        adjacent = false;
    }
}
