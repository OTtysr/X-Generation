package dev.xgeneration.phoenixfive;

import java.util.List;
import net.minecraft.world.phys.Vec3;

/** Intersection and hit testing for two server-recorded Phoenix aim strokes. */
final class PhoenixCrossGeometry {
    private static final double MIN_SEGMENT_SQR = 1e-12;
    private static final double MIN_ANGLE_SIN_SQR = 1e-12;
    private static final double ENDPOINT_EPS = 1e-7;
    private static final double HEIGHT_EPS = 1e-7;

    private PhoenixCrossGeometry() {}

    /**
     * Finds a discrete XZ intersection, if any, whose two interpolated heights
     * differ by no more than maxVerticalGap. Returns the midpoint of those
     * heights at the crossing. The smallest vertical gap wins, with more
     * interior segments as the deterministic tie-break. A shared non-collinear
     * endpoint counts; parallel and collinear overlaps are not intersections.
     * Keep both stroke lists bounded at the recording/network boundary.
     */
    static Vec3 findCrossing(List<Vec3> first, List<Vec3> second, double maxVerticalGap) {
        if (first == null || second == null || first.size() < 2 || second.size() < 2
                || !Double.isFinite(maxVerticalGap) || maxVerticalGap < 0.0) return null;
        Vec3[] as = first.toArray(Vec3[]::new);
        Vec3[] bs = second.toArray(Vec3[]::new);
        Vec3 best = null;
        double bestGap = Double.POSITIVE_INFINITY;
        double bestInteriority = Double.NEGATIVE_INFINITY;
        for (int i = 1; i < as.length; i++) {
            Vec3 a = as[i - 1], a1 = as[i];
            if (!finite(a) || !finite(a1)) continue;
            double ux = a1.x - a.x, uz = a1.z - a.z;
            double uLenSqr = ux * ux + uz * uz;
            if (uLenSqr <= MIN_SEGMENT_SQR) continue;
            for (int j = 1; j < bs.length; j++) {
                Vec3 b = bs[j - 1], b1 = bs[j];
                if (!finite(b) || !finite(b1)) continue;
                double vx = b1.x - b.x, vz = b1.z - b.z;
                double vLenSqr = vx * vx + vz * vz;
                if (vLenSqr <= MIN_SEGMENT_SQR) continue;
                double det = cross(ux, uz, vx, vz);
                if (det * det <= MIN_ANGLE_SIN_SQR * uLenSqr * vLenSqr) continue;
                double dx = b.x - a.x, dz = b.z - a.z;
                double t = cross(dx, dz, vx, vz) / det;
                double s = cross(dx, dz, ux, uz) / det;
                if (t < -ENDPOINT_EPS || t > 1.0 + ENDPOINT_EPS
                        || s < -ENDPOINT_EPS || s > 1.0 + ENDPOINT_EPS) continue;
                t = clamp01(t);
                s = clamp01(s);
                double ya = a.y + t * (a1.y - a.y);
                double yb = b.y + s * (b1.y - b.y);
                double gap = Math.abs(ya - yb);
                if (gap > maxVerticalGap + HEIGHT_EPS) continue;
                double interiority = Math.min(Math.min(t, 1.0 - t), Math.min(s, 1.0 - s));
                if (gap > bestGap + HEIGHT_EPS
                        || (Math.abs(gap - bestGap) <= HEIGHT_EPS && interiority <= bestInteriority)) continue;
                double ax = a.x + t * ux, az = a.z + t * uz;
                double bx = b.x + s * vx, bz = b.z + s * vz;
                best = new Vec3(ax + 0.5 * (bx - ax), ya + 0.5 * (yb - ya), az + 0.5 * (bz - az));
                bestGap = gap;
                bestInteriority = interiority;
            }
        }
        return best;
    }

    /** True 3D squared distance, including endpoints and degenerate samples. */
    static double distanceToPolylineSqr(Vec3 point, List<Vec3> stroke) {
        if (!finite(point) || stroke == null) return Double.POSITIVE_INFINITY;
        Vec3 prev = null;
        double min = Double.POSITIVE_INFINITY;
        for (Vec3 next : stroke) {
            if (!finite(next)) {
                prev = null;
                continue;
            }
            min = Math.min(min, prev == null ? point.distanceToSqr(next) : distanceToSegmentSqr(point, prev, next));
            if (min == 0.0) return 0.0;
            prev = next;
        }
        return min;
    }

    private static double distanceToSegmentSqr(Vec3 point, Vec3 a, Vec3 b) {
        double vx = b.x - a.x, vy = b.y - a.y, vz = b.z - a.z;
        double wx = point.x - a.x, wy = point.y - a.y, wz = point.z - a.z;
        double lenSqr = vx * vx + vy * vy + vz * vz;
        if (lenSqr <= MIN_SEGMENT_SQR) return point.distanceToSqr(a);
        double t = clamp01((wx * vx + wy * vy + wz * vz) / lenSqr);
        double dx = wx - t * vx, dy = wy - t * vy, dz = wz - t * vz;
        return dx * dx + dy * dy + dz * dz;
    }

    private static double cross(double ax, double az, double bx, double bz) {
        return ax * bz - az * bx;
    }

    private static boolean finite(Vec3 p) {
        return p != null && Double.isFinite(p.x) && Double.isFinite(p.y) && Double.isFinite(p.z);
    }

    private static double clamp01(double x) {
        return Math.max(0.0, Math.min(1.0, x));
    }
}
