package dev.xgeneration.magneto.client;

import net.minecraft.world.phys.Vec3;

/** Render-only path between authoritative endpoints of a single straight flight. Times are fractional client ticks. */
final class MagnetoFlightMotion {
    private Vec3 from, target;
    private double at = Double.NEGATIVE_INFINITY, speed, soft, firstMotion = Double.NaN;

    MagnetoFlightMotion(Vec3 origin) {
        from = target = origin;
    }

    /** No tick-sized restarts: continue from the exact old path at this packet's fractional timestamp. */
    boolean step(Vec3 previous, Vec3 current, double stamp) {
        Vec3 delta = current.subtract(previous);
        double size = delta.length();
        // Duplicate/older endpoints must not rewind the orb or extend its lifetime.
        if (size <= 1e-6 || delta.dot(current.subtract(target)) <= 1e-9) return false;
        stamp = Math.max(at, stamp);
        from = center(stamp);
        double gap = from.distanceTo(current);
        target = current;
        at = stamp;
        // A small cushion absorbs ordinary jitter. Catch up gradually if several updates arrived together.
        speed = size * Math.max(.74, Math.min(1.65, 1 + .38 * (gap / size - 1.55)));
        soft = size * .42;
        if (Double.isNaN(firstMotion)) firstMotion = stamp;
        return true;
    }

    Vec3 center(double stamp) {
        if (speed <= 0) return from;
        double gap = from.distanceTo(target);
        if (gap < 1e-9) return target;
        double travel = Math.max(0, stamp - at) * speed;
        double tail = Math.min(gap, soft), linear = gap - tail;
        // Normally stay on the linear part. With a late packet, decelerate continuously
        // instead of stopping for a frame or predicting past a wall or entity.
        double done = travel <= linear ? travel : gap - tail * Math.exp(-(travel - linear) / tail);
        return from.lerp(target, Math.max(0, Math.min(1, done / gap)));
    }

    double age(double stamp) {
        return Double.isNaN(firstMotion) ? 0 : Math.max(0, stamp - firstMotion);
    }
}
