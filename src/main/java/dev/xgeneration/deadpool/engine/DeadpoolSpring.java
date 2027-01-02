package dev.xgeneration.deadpool.engine;

import dev.xgeneration.r6.R6Bone;
import dev.xgeneration.r6.R6Pose;
import dev.xgeneration.r6.R6Transform;
import java.util.EnumMap;
import java.util.Map;

/**
 * Unconditionally stable, sub-stepped Lie-algebra {@code so(3)} second-order spring solver for {@link R6Pose}.
 * Converts piecewise-linear animation frames and vanilla pose changes into C2-continuous curved motion
 * with organic anticipation, snappy whip-overshoot, and Q-elastic landing/rebound bounce.
 */
public final class DeadpoolSpring {
    private static final double MAX_FRAME_DT = 0.05;
    private static final double MAX_SUBSTEP = 1.0 / 120.0;
    private static final double MAX_ANG_VEL = 42.0;   // rad/s safety clamp
    private static final double MAX_LIN_VEL = 120.0;  // model px/s safety clamp

    private static final class BoneState {
        double tx, ty, tz;
        double vx, vy, vz;
        double qx, qy, qz, qw = 1.0;
        double wx, wy, wz;

        void snapTo(R6Transform t) {
            tx = t.tx(); ty = t.ty(); tz = t.tz();
            vx = vy = vz = 0.0;
            qx = t.qx(); qy = t.qy(); qz = t.qz(); qw = t.qw();
            wx = wy = wz = 0.0;
        }

        R6Transform toTransform() {
            return new R6Transform(tx, ty, tz, qx, qy, qz, qw);
        }
    }

    private final EnumMap<R6Bone, BoneState> states = new EnumMap<>(R6Bone.class);
    private boolean initialized;

    public DeadpoolSpring() {
        for (R6Bone bone : R6Bone.values()) {
            states.put(bone, new BoneState());
        }
    }

    public boolean isInitialized() {
        return initialized;
    }

    public void reset() {
        initialized = false;
        for (BoneState s : states.values()) {
            s.snapTo(R6Transform.IDENTITY);
        }
    }

    public void snap(R6Pose pose) {
        R6Pose safe = pose != null ? pose : R6Pose.IDENTITY;
        for (R6Bone bone : R6Bone.values()) {
            states.get(bone).snapTo(safe.get(bone));
        }
        initialized = true;
    }

    /**
     * Injects a Q-elastic velocity impulse into a bone's translation (model px/s) and angular velocity (rad/s).
     * Used for juicy squash-and-rebound on jump launch, ground landing, and roll pop-up.
     */
    public void addImpulse(R6Bone bone, double dvx, double dvy, double dvz, double dwx, double dwy, double dwz) {
        if (!initialized) return;
        BoneState s = states.get(bone);
        s.vx = clamp(s.vx + dvx, -MAX_LIN_VEL, MAX_LIN_VEL);
        s.vy = clamp(s.vy + dvy, -MAX_LIN_VEL, MAX_LIN_VEL);
        s.vz = clamp(s.vz + dvz, -MAX_LIN_VEL, MAX_LIN_VEL);
        s.wx = clamp(s.wx + dwx, -MAX_ANG_VEL, MAX_ANG_VEL);
        s.wy = clamp(s.wy + dwy, -MAX_ANG_VEL, MAX_ANG_VEL);
        s.wz = clamp(s.wz + dwz, -MAX_ANG_VEL, MAX_ANG_VEL);
    }

    /**
     * Steps all 16 R6 bones smoothly toward {@code target} over {@code dtSeconds}.
     * {@code actionMode = true} gives snappier whip-overshoot for UE4 combat slashes & rolls;
     * {@code actionMode = false} gives silky, bouncy Q-elastic curves over upright vanilla movement.
     */
    public R6Pose step(R6Pose target, double dtSeconds, boolean actionMode) {
        R6Pose safeTarget = target != null ? target : R6Pose.IDENTITY;
        if (!initialized) {
            snap(safeTarget);
            return safeTarget;
        }
        double clampedDt = Math.max(0.0, Math.min(MAX_FRAME_DT, dtSeconds));
        if (clampedDt < 1.0E-6) {
            return currentPose();
        }

        int steps = Math.max(1, (int) Math.ceil(clampedDt / MAX_SUBSTEP));
        double h = clampedDt / steps;

        for (R6Bone bone : R6Bone.values()) {
            BoneState s = states.get(bone);
            R6Transform tgt = safeTarget.get(bone);
            if (bone == R6Bone.ROOT) {
                // Keep ROOT strictly locked to exact target (ROOT X/Z zero contract).
                s.snapTo(tgt);
                continue;
            }
            double freq = frequencyHz(bone, actionMode);
            double zeta = dampingRatio(bone, actionMode);
            double omega = 2.0 * Math.PI * freq;
            double k = omega * omega;
            double c = 2.0 * zeta * omega;

            for (int i = 0; i < steps; i++) {
                // 1. Translation spring (semi-implicit Euler)
                double ax = k * (tgt.tx() - s.tx) - c * s.vx;
                double ay = k * (tgt.ty() - s.ty) - c * s.vy;
                double az = k * (tgt.tz() - s.tz) - c * s.vz;
                s.vx = clamp(s.vx + ax * h, -MAX_LIN_VEL, MAX_LIN_VEL);
                s.vy = clamp(s.vy + ay * h, -MAX_LIN_VEL, MAX_LIN_VEL);
                s.vz = clamp(s.vz + az * h, -MAX_LIN_VEL, MAX_LIN_VEL);
                s.tx += s.vx * h;
                s.ty += s.vy * h;
                s.tz += s.vz * h;

                // 2. Rotation spring in Lie algebra so(3): err = log(q_target * conj(q))
                double ex, ey, ez;
                double dqx = tgt.qw() * (-s.qx) + tgt.qx() * s.qw + tgt.qy() * (-s.qz) - tgt.qz() * (-s.qy);
                double dqy = tgt.qw() * (-s.qy) - tgt.qx() * (-s.qz) + tgt.qy() * s.qw + tgt.qz() * (-s.qx);
                double dqz = tgt.qw() * (-s.qz) + tgt.qx() * (-s.qy) - tgt.qy() * (-s.qx) + tgt.qz() * s.qw;
                double dqw = tgt.qw() * s.qw - tgt.qx() * (-s.qx) - tgt.qy() * (-s.qy) - tgt.qz() * (-s.qz);
                if (dqw < 0.0) {
                    dqx = -dqx; dqy = -dqy; dqz = -dqz; dqw = -dqw;
                }
                double sinHalf = Math.sqrt(dqx * dqx + dqy * dqy + dqz * dqz);
                if (sinHalf > 1.0E-7) {
                    double angle = 2.0 * Math.atan2(sinHalf, Math.min(1.0, dqw));
                    double scale = angle / sinHalf;
                    ex = dqx * scale;
                    ey = dqy * scale;
                    ez = dqz * scale;
                } else {
                    ex = 2.0 * dqx;
                    ey = 2.0 * dqy;
                    ez = 2.0 * dqz;
                }

                double awx = k * ex - c * s.wx;
                double awy = k * ey - c * s.wy;
                double awz = k * ez - c * s.wz;
                s.wx = clamp(s.wx + awx * h, -MAX_ANG_VEL, MAX_ANG_VEL);
                s.wy = clamp(s.wy + awy * h, -MAX_ANG_VEL, MAX_ANG_VEL);
                s.wz = clamp(s.wz + awz * h, -MAX_ANG_VEL, MAX_ANG_VEL);

                // Integrate q = normalize(exp(0.5 * w * h) * q)
                double wNorm = Math.sqrt(s.wx * s.wx + s.wy * s.wy + s.wz * s.wz);
                double halfAngle = 0.5 * wNorm * h;
                if (halfAngle > 1.0E-8) {
                    double sh = Math.sin(halfAngle) / wNorm;
                    double ch = Math.cos(halfAngle);
                    double rx = s.wx * sh, ry = s.wy * sh, rz = s.wz * sh, rw = ch;
                    double nqx = rw * s.qx + rx * s.qw + ry * s.qz - rz * s.qy;
                    double nqy = rw * s.qy - rx * s.qz + ry * s.qw + rz * s.qx;
                    double nqz = rw * s.qz + rx * s.qy - ry * s.qx + rz * s.qw;
                    double nqw = rw * s.qw - rx * s.qx - ry * s.qy - rz * s.qz;
                    double invN = 1.0 / Math.max(1.0E-12, Math.sqrt(nqx * nqx + nqy * nqy + nqz * nqz + nqw * nqw));
                    if (nqw < 0.0) invN = -invN;
                    s.qx = nqx * invN;
                    s.qy = nqy * invN;
                    s.qz = nqz * invN;
                    s.qw = nqw * invN;
                }
            }
        }
        return currentPose();
    }

    public R6Pose currentPose() {
        Map<R6Bone, R6Transform> map = new EnumMap<>(R6Bone.class);
        for (R6Bone bone : R6Bone.values()) {
            map.put(bone, states.get(bone).toTransform());
        }
        return new R6Pose(map);
    }

    /**
     * Smooth organic S-curve time-warping for UE4 combat actions:
     * crisp anticipation -> accelerated whip through strike/tumble apex -> silky ease-out follow-through.
     */
    public static double curvedActionPhase(double u) {
        double c = clamp(u, 0.0, 1.0);
        // Subtle C1 smoothstep blend (30% S-curve + 70% linear) preserves hit timing while adding spline snap!
        double s = c * c * (3.0 - 2.0 * c);
        return c * 0.68 + s * 0.32;
    }

    /** Gentle elastic ease-out curve with subtle +7% Q-elastic overshoot for action stand-up exits. */
    public static double elasticOutBack(double u) {
        double c = clamp(u, 0.0, 1.0);
        double inv = c - 1.0;
        double c1 = 1.15; // subtle ~6.5% athletic pop-up bounce, never sloppy
        double c3 = c1 + 1.0;
        return 1.0 + c3 * inv * inv * inv + c1 * inv * inv;
    }

    private static double frequencyHz(R6Bone bone, boolean actionMode) {
        return switch (bone) {
            case PELVIS -> actionMode ? 4.5 : 3.8;
            case TORSO -> actionMode ? 4.8 : 4.2;
            case HEAD -> actionMode ? 4.2 : 3.8;
            case RIGHT_UPPER_ARM, RIGHT_LOWER_ARM, RIGHT_HAND,
                 LEFT_UPPER_ARM, LEFT_LOWER_ARM, LEFT_HAND -> actionMode ? 5.6 : 4.8;
            case RIGHT_UPPER_LEG, RIGHT_LOWER_LEG, RIGHT_FOOT,
                 LEFT_UPPER_LEG, LEFT_LOWER_LEG, LEFT_FOOT -> actionMode ? 5.1 : 5.0;
            default -> 6.0;
        };
    }

    private static double dampingRatio(R6Bone bone, boolean actionMode) {
        // Underdamped (0.50..0.64) yields juicy, silky Q-elastic overshoot & rebound without lingering wobble!
        return switch (bone) {
            case PELVIS -> actionMode ? 0.56 : 0.50;
            case TORSO -> actionMode ? 0.58 : 0.54;
            case HEAD -> actionMode ? 0.56 : 0.52;
            case RIGHT_UPPER_ARM, RIGHT_LOWER_ARM, RIGHT_HAND,
                 LEFT_UPPER_ARM, LEFT_LOWER_ARM, LEFT_HAND -> actionMode ? 0.52 : 0.54;
            case RIGHT_UPPER_LEG, RIGHT_LOWER_LEG, RIGHT_FOOT,
                 LEFT_UPPER_LEG, LEFT_LOWER_LEG, LEFT_FOOT -> actionMode ? 0.64 : 0.60;
            default -> 0.85;
        };
    }

    private static double clamp(double v, double lo, double hi) {
        if (!Double.isFinite(v)) return 0.0;
        return Math.max(lo, Math.min(hi, v));
    }
}
