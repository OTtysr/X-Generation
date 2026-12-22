package dev.xgeneration.flight.client;

import dev.xgeneration.flight.FlightSnapshot;

/**
 * Visual pose of a three-segment wing, relative to the player body, in radians.
 * FlightSnapshot owns physical state and phase. Evaluating a pose does not advance a clock,
 * so drawing two wings, a preview, or a second render pass cannot speed up the animation.
 */
public interface WingRigAdapter {
    record WingPose(
            float shoulderYaw,
            float shoulderPitch,
            float shoulderRoll,
            float innerBend,
            float outerLagBend,
            float flareSpread
    ) {
        public static WingPose fromSnapshot(FlightSnapshot s, boolean leftWing) {
            final float side = leftWing ? -1f : 1f;
            // Blend continuous solver channels, not abrupt enum switches. As in Alex's Mobs'
            // eagle rig, a glide/swoop pose and the amount of active wingbeat are independent.
            float open = ease01(s.spread());
            float tuck = ease01(s.sweepBack());
            float brake = ease01(s.brakeBlend()) * open;
            float hover = ease01(s.hoverBlend()) * open;
            float pulse = clamp(s.flapPulse(), 0f, 1f);
            // Flight-path angle is not body pitch (JSBSim FGAuxiliary). When the pilot
            // pulls the nose up while the trajectory is still sinking, load the feathers.
            float h2 = Math.max(0f, s.speed()*s.speed() - s.verticalSpeed()*s.verticalSpeed());
            float pathPitch = (float)-Math.toDegrees(Math.atan2(s.verticalSpeed(), Math.sqrt(h2)));
            float pull = ease01((pathPitch - s.pitchDeg() - 2f)/25f)
                    * ease01(s.speed()/.65f)*open*(1f-hover)*(1f-brake);
            float pressure = ease01((s.speed()-.68f)/.83f)*open;
            // Low airspeed + nose above the sinking path: open the elbow and let the
            // tips sag under lost support. No random shaking and no fake hovering.
            float separation = ease01((pathPitch-s.pitchDeg()-16f)/27f)
                    * (1f-ease01((s.speed()-.3f)/.5f)) * open*(1f-hover)*(1f-brake);
            float folded = 1f - open;
            // Park by doubling the outer segments back rather than merely pitching a long straight wing into the ground.
            float parked = folded * (1f - 0.94f * tuck);
            float unfurl = 4f * folded * open * (1f - tuck) * (1f - brake) * (1f - hover);
            float bank = smoothSigned(s.bankDeg() / 51f) * open;
            float inside = bank * side;

            // Cruise holds the leading edge nearly still. On a hover/manual stroke the
            // wing root leads the elbow and primaries; a recovered wing folds a little
            // on its way back. All phases are periodic (including at a network wrap).
            double phase = 2.0 * Math.PI * s.flapPhase();
            float demand = Math.min(1f, 0.055f + 0.80f * hover + 0.91f * pulse);
            float stroke = open * demand * (1f - 0.82f * tuck) * (1f - 0.74f * brake);
            float main = beat(phase);
            float elbow = beat(phase - 0.41);
            float tips = beat(phase - 0.93);
            float recovery = stroke * (0.5f - 0.5f * (float) Math.cos(phase - 0.41));

            // Model space is +Y down, +Z aft. A positive lateral arm must yaw NEGATIVE
            // to sweep behind its shoulder. Banking is signed once in the common roll axis:
            // the inside wing lowers/tucks and the outside wing rises/opens.
            float yawMag = clamp(0.14f + 0.16f * parked + 0.38f * unfurl + 0.82f * tuck - 0.11f * brake
                    + 0.085f * inside + 0.13f * recovery + 0.20f * pressure - 0.21f * pull - 0.12f * separation, 0.015f, 1.21f);
            float yaw = -side * yawMag;
            float pitch = 0.13f - 0.13f * parked + 0.20f * unfurl - 0.08f * tuck + 0.51f * brake
                    + 0.13f * hover + 0.11f * stroke * main + 0.15f * pull + 0.18f * separation;
            float roll = side * (0.57f * parked - 0.65f * unfurl - 0.11f * open - 0.14f * brake
                    + 0.58f * stroke * main - 0.12f * pull) + 0.080f * bank;
            float inner = side * (0.12f + 1.48f * parked - 0.28f * tuck - 0.13f * brake
                    + stroke * 0.30f * elbow + 0.14f * recovery - 0.10f * pull + 0.18f * separation) + 0.07f * bank;
            float outer = side * (0.10f + 2.93f * parked - 0.32f * tuck - 0.20f * brake
                    + stroke * 0.48f * tips + 0.18f * recovery - 0.26f * pull - 0.10f * pressure + 0.46f * separation) + 0.14f * bank;
            return new WingPose(yaw, pitch, roll, inner, outer, brake);
        }

        private static float beat(double p) {
            // Smooth, slightly faster power stroke and longer recovery, without a corner
            // at either reversal or the end of the normalized cycle.
            return (float) Math.sin(p + 0.23 * Math.sin(p));
        }

        private static float ease01(float x) {
            float t = clamp(x, 0f, 1f);
            return t * t * (3f - 2f * t);
        }

        private static float smoothSigned(float x) {
            // Smooth saturation without a dead band around straight flight.
            float t = clamp(x, -1f, 1f);
            return t * (1.5f - 0.5f * t * t);
        }

        private static float clamp(float x, float lo, float hi) {
            return Math.max(lo, Math.min(hi, x));
        }
    }

    void apply(WingPose left, WingPose right, FlightSnapshot snapshot);
}

