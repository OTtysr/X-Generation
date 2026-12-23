package dev.xgeneration.magneto;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Optional orbit of real captured projectiles. Never used to generate the normal front fan. */
public final class MagnetoInterceptPattern {
    private MagnetoInterceptPattern() {}
    private static final double TAU = Math.PI * 2;
    private static final double MIN_RADIUS = .76;

    /** World-relative rather than camera-relative: turning the camera cannot whip arrows around.
     * Immutable, interleaved slot IDs fill every side and height before a tier fills up.
     * No per-tick RNG, target list size, view pitch, or player yaw participates in the phase. */
    public static Vec3 orbitPosition(Vec3 eye, int slot, double time) {
        int i = Math.floorMod(slot, 32), tier = i & 3;
        int sector = ((i >>> 2) * 3 + tier * 3) & 7;
        double jitter = noise(i, 1) - .5, seed = TAU * noise(i, 2);
        // Trimming complete rotations also keeps sub-tick precision in very old worlds.
        double cycle = (time % 56.0) / 56.0;
        double a = TAU * (cycle + (sector + .22 * tier + jitter * .16) / 8.0);
        double r = 1.60 + .29 * (tier & 1) + .09 * noise(i, 3);
        double y = -1.08 + tier * .47 + .05 * jitter + .06 * Math.sin(TAU * cycle + seed);
        return eye.add(r * Math.cos(a), y, r * Math.sin(a));
    }

    public static Vec3 orbitPosition(ServerPlayer owner, int slot, long tick) {
        Vec3 eye = owner.getEyePosition();
        Vec3 raw = orbitPosition(eye, slot, tick);
        // Retract radially instead of embedding the projectile in the wall.
        // slotClear still checks the real projectile box and last position before any server move.
        Vec3 hub = new Vec3(eye.x, raw.y, eye.z);
        Vec3 delta = raw.subtract(hub);
        double length = delta.length();
        Vec3 unit = delta.scale(1.0 / length);
        Vec3 end = MagneticGather.loadedEnd(owner.serverLevel(), hub, unit, length);
        if (end.distanceToSqr(hub) < 1e-6) return raw; // rejected by slotClear if unsafe
        var hit = owner.serverLevel().clip(new ClipContext(hub, end, ClipContext.Block.COLLIDER,
            ClipContext.Fluid.NONE, owner));
        double available = hit.getType() != HitResult.Type.MISS ? Math.max(0, hub.distanceTo(hit.getLocation()) - .32)
            : end.distanceToSqr(raw) > 1e-8 ? Math.max(0, hub.distanceTo(end) - .32) : length;
        return available >= MIN_RADIUS ? hub.add(unit.scale(available)) : raw;
    }

    /** 'blend' is the fraction of remaining separation advanced by this update; call only on
     * an orbit transition, not on a stationary berth. A straight lerp of opposite sides
     * would send the arrow through its controller, so interpolate azimuth, radius and height. */
    public static Vec3 transitionPosition(Vec3 eye, Vec3 previous, Vec3 desired, int slot, double blend) {
        if (!(blend > 0)) return previous;
        if (blend >= 1) return desired;
        Vec3 from = previous.subtract(eye), to = desired.subtract(eye);
        double r0 = Math.hypot(from.x, from.z), r1 = Math.hypot(to.x, to.z);
        double a = r0 > 1e-6 ? Math.atan2(from.z, from.x) : Math.atan2(to.z, to.x);
        double b = r1 > 1e-6 ? Math.atan2(to.z, to.x) : a;
        double diff = Math.IEEEremainder(b - a, TAU);
        if (Math.abs(Math.abs(diff) - Math.PI) < 1e-6) diff = (slot & 1) == 0 ? Math.PI : -Math.PI;
        double theta = a + diff * blend, r = r0 + (r1 - r0) * blend;
        double y = from.y + (to.y - from.y) * blend;
        // A vertical-aim front berth can legitimately lie above the head or below the feet.
        if (y > -1.87 && y < .34) r = Math.max(MIN_RADIUS, r);
        return eye.add(r * Math.cos(theta), y, r * Math.sin(theta));
    }

    /** Stay on the near side of obstructions throughout a transition. If a slot is truly
     * unavailable, the caller's existing authoritative slotClear/release handling wins. */
    public static Vec3 transitionPosition(ServerPlayer owner, Vec3 previous, Vec3 desired, int slot, double blend) {
        Vec3 eye = owner.getEyePosition();
        Vec3 next = transitionPosition(eye, previous, desired, slot, blend);
        if (next.distanceToSqr(previous) < 1e-8) return previous;
        if (!safeTravel(owner, previous, next)) return previous;
        return next;
    }

    private static boolean safeTravel(ServerPlayer owner, Vec3 from, Vec3 to) {
        var world = owner.serverLevel();
        if (from.distanceToSqr(to) > 100 || !world.hasChunkAt(BlockPos.containing(to))) return false;
        Vec3 dir = to.subtract(from);
        double dist = dir.length();
        if (MagneticGather.loadedEnd(world, from, dir.scale(1.0 / dist), dist).distanceToSqr(to) > 1e-7) return false;
        if (!world.noCollision(null, new AABB(to, to).inflate(.20))) return false;
        return world.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, owner))
            .getType() == HitResult.Type.MISS;
    }

    private static double noise(int i, int salt) {
        int k = (i + 23) * 0x9e3779b9 + salt * 0x85ebca77;
        k ^= k >>> 16; k *= 0x7feb352d; k ^= k >>> 15; k *= 0x846ca68b; k ^= k >>> 16;
        return Integer.toUnsignedLong(k) * 0x1.0p-32;
    }
}
