package dev.xgeneration.sunspot;

import net.minecraft.world.phys.Vec3;

/** Continuous overlap between a Minecraft flame spray and an in-game entity's movement. */
final class SolarSprayMeltMath {
    private static final double EPS = 1e-9;
    private SolarSprayMeltMath() {}

    /**
     * Earliest t in [0,1] at which the segment enters the forward, spherical-reach
     * spray. Padding allows for the size of the in-game entity without including
     * the space behind the flame origin. NaN denotes no overlap.
     */
    static double firstIntersection(Vec3 start, Vec3 direction, double reach, double slope,
                                    Vec3 segA, Vec3 segB, double pad) {
        if (!finite(start) || !finite(direction) || !finite(segA) || !finite(segB)
                || !Double.isFinite(reach) || reach <= 0 || !Double.isFinite(slope) || slope < 0
                || !Double.isFinite(pad) || pad < 0) return Double.NaN;
        double axisLength = direction.length();
        if (!Double.isFinite(axisLength) || axisLength < EPS) return Double.NaN;
        Vec3 axis = direction.scale(1 / axisLength);
        Vec3 w = segA.subtract(start);
        Vec3 v = segB.subtract(segA);
        double depth0 = w.dot(axis), depthV = v.dot(axis);
        double lo = 0, hi = 1;

        // Clip to the forward half-space first.
        if (depthV > 0) lo = Math.max(lo, -depth0 / depthV);
        else if (depthV < 0) hi = Math.min(hi, -depth0 / depthV);
        else if (depth0 < 0) return Double.NaN;
        if (lo > hi) return Double.NaN;

        // Every normalized spray ray has the same radial reach, not the same
        // axial depth: the end is spherical even for the broadest focus setting.
        double reachSquared = (reach + pad) * (reach + pad);
        double speedSquared = v.lengthSqr();
        if (speedSquared == 0) {
            if (w.lengthSqr() > reachSquared + EPS) return Double.NaN;
        } else {
            double center = -w.dot(v) / speedSquared;
            double closest = Math.max(lo, Math.min(hi, center));
            double closestDistance = w.add(v.scale(closest)).lengthSqr();
            if (closestDistance > reachSquared + EPS) return Double.NaN;
            double clearance = reachSquared - w.add(v.scale(center)).lengthSqr();
            if (clearance < -EPS) return Double.NaN;
            double half = Math.sqrt(Math.max(0, clearance) / speedSquared);
            lo = Math.max(lo, center - half);
            hi = Math.min(hi, center + half);
            if (lo > hi) return Double.NaN;
        }

        // Inside the cone when transverse distance <= slope * depth + pad.
        // The squared margin along a segment is a quadratic, including the
        // concave and linear cases. Bisect its first crossing, not a sampled ray.
        Vec3 across0 = w.subtract(axis.scale(depth0));
        Vec3 acrossV = v.subtract(axis.scale(depthV));
        double radius0 = slope * depth0 + pad, radiusV = slope * depthV;
        if (margin(across0, acrossV, radius0, radiusV, lo) <= EPS) return lo;
        double a = acrossV.lengthSqr() - radiusV * radiusV;
        double bHalf = across0.dot(acrossV) - radius0 * radiusV;
        double minimum = a > 0 ? Math.max(lo, Math.min(hi, -bHalf / a)) : hi;
        if (margin(across0, acrossV, radius0, radiusV, minimum) > EPS) return Double.NaN;
        for (int i = 0; i < 40; i++) {
            double mid = (lo + minimum) * 0.5;
            if (margin(across0, acrossV, radius0, radiusV, mid) <= EPS) minimum = mid;
            else lo = mid;
        }
        return minimum;
    }

    private static double margin(Vec3 w, Vec3 v, double r0, double rv, double t) {
        double x = Math.fma(v.x, t, w.x);
        double y = Math.fma(v.y, t, w.y);
        double z = Math.fma(v.z, t, w.z);
        double r = Math.fma(rv, t, r0);
        return x*x + y*y + z*z - r*r;
    }

    private static boolean finite(Vec3 v) {
        return v != null && Double.isFinite(v.x) && Double.isFinite(v.y) && Double.isFinite(v.z);
    }
}