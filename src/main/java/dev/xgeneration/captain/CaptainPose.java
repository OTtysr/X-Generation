package dev.xgeneration.captain;

import dev.xgeneration.r6.*;
import java.util.EnumMap;
import static dev.xgeneration.captain.CaptainAction.*;
import static dev.xgeneration.r6.R6Bone.RIGHT_HAND;

/** A single visual time for the body, item socket, and viewmodel. */
record CaptainPose(R6Pose body, R6Transform view, double stride, double rim) {
    private static final EnumMap<CaptainAction, R6Clip> CAMERAS = new EnumMap<>(CaptainAction.class);

    private static final R6Transform FACE_UP = R6Transform.axisAngle(1,0,0,-Math.PI/2);
    private static final R6Transform GRIP_TURN = R6Transform.axisAngle(0,0,1,Math.PI/2);

    R6Transform firstPerson(boolean left) {
        // Roll about the disc normal, keeping both the shield center and
        // the hand socket fixed. Mirror the completed grip for lefties.
        var grip = view.compose(GRIP_TURN);
        return left ? mirror(grip) : grip;
    }

    static final double RIM_RADIUS = 8 * 1.16;
    static final float VIEW_SCALE = .87f;
    private static final double VIEW_RADIUS = 8 * VIEW_SCALE;

    // The disc sits off-axis. Projecting its two horizontal tangents and
    // averaging gives the screen midpoint, independent of FOV or handedness.
    // Intersect that ray with the near half of the rim, never the far edge.
    private static R6Transform nearRim(R6Transform disc) {
        double x = disc.tx(), z = disc.tz(), r2 = VIEW_RADIUS * VIEW_RADIUS;
        double slope = x*z / (z*z - r2);
        double norm2 = 1 + slope*slope;
        double offset = x - slope*z;
        double depth = (x*slope + z - Math.sqrt(Math.max(0, r2*norm2 - offset*offset))) / norm2;
        return R6Transform.translation(slope*depth, disc.ty()-.85, depth);
    }
    private static double rimWeight(CaptainAction action, double age) {
        return switch (action) {
            case WINDUP -> ease((age-1)/4);
            case AIM, CAST -> 1;
            case FLIGHT -> 1-ease(age/3);
            default -> 0;
        };
    }

    // First person uses its own projection. The wrist stays behind the
    // forearm bands at rest and moves to the near rim as the disc turns.
    R6Transform firstPersonHand(boolean left) {
        var disc = firstPerson(left);
        var normal = disc.rotate(0,0,1);
        double side = left ? -1 : 1;
        double x = disc.tx() + normal[0]*3;
        double y = disc.ty() + normal[1]*3;
        double z = disc.tz() - normal[2]*3;
        double dx = x - side*7.2, dy = y+8.5, dz = z+1.28;
        double length = Math.sqrt(dx*dx + dy*dy + dz*dz);
        // A straight punch ends behind the dish. Only a tangential arm
        // can slide its full length through both straps.
        double incidence = Math.abs(dx*normal[0] + dy*normal[1] - dz*normal[2]) / length;
        double advance = (2.9 - 3.5*incidence) / length;
        var extended = R6Transform.translation(x+dx*advance,y+dy*advance,z+dz*advance);
        return rim <= 0 ? extended : extended.interpolate(nearRim(disc), rim);
    }

    static CaptainPose sample(CaptainAction action, double age) {
        var camera = CAMERAS.computeIfAbsent(action, CaptainAction::cameraClip);
        double stride = switch (action) {
            case READY, FLIGHT -> 1;
            case BASH, CUT, REVERSE, CAST -> .35;
            default -> .75;
        };
        return new CaptainPose(action.body(age), camera.sample(action.phase(age) / 20).get(RIGHT_HAND),
            stride, rimWeight(action,age));
    }

    CaptainPose blend(CaptainPose target, double weight) {
        if (weight >= 1) return target;
        if (weight <= 0) return this;
        return new CaptainPose(body.blend(target.body, weight), view.interpolate(target.view, weight),
            stride + (target.stride - stride) * weight, rim + (target.rim - rim) * weight);
    }

    R6Transform attachment(boolean slim, boolean left) {
        var grip = socket(body,slim,rim);
        return left ? mirror(grip) : grip;
    }

    float bandAngle(boolean left) {
        if (rim >= 1) return 0;
        // Project the arm down the back of the disc. Only the straps roll,
        // so turning the forearm never turns the star upside down.
        var axis = body.get(RIGHT_HAND).inverse().rotate(0,1,0);
        double angle = Math.atan2(axis[0],axis[1]);
        return (float)((left ? -1 : 1) * angle * (1-rim) * (1-axis[2]*axis[2]));
    }

    // Also used by the server. Never resolve any camera assets here.
    static R6Transform socket(CaptainAction action, double age, boolean left) {
        var grip = socket(action.body(age),false,rimWeight(action,age));
        return left ? mirror(grip) : grip;
    }

    static R6Transform fist(R6Transform tip, boolean slim) {
        // The vanilla sleeve is asymmetrical about its shoulder pivot.
        return tip.compose(R6Transform.translation(slim ? -.5 : -1, -1.2, 0));
    }

    private static R6Transform socket(R6Pose body, boolean slim, double rim) {
        var tip = frames(body,slim).anchor(RIGHT_HAND);
        var hand = fist(tip,slim);
        var face = tip.compose(body.get(RIGHT_HAND));
        // Center the bands between elbow and wrist. When the arm punches
        // straight out behind the shield, keep the hand behind the dish.
        var forward = face.inverse().compose(tip).rotate(0,1,0);
        double setback = 2.8 * (1 - Math.abs(forward[2]));
        var arm = hand.compose(R6Transform.translation(0,-setback,0));
        var mounted = face.withTranslation(arm.tx(),arm.ty(),arm.tz())
            .compose(R6Transform.translation(0,0,slim ? -2.8 : -3.15));
        if (rim <= 0) return mounted;
        // Sweep the center beyond the fist, leaving the near edge inside
        // the hand. Project into the ground plane so the star stays up.
        var reach = tip.rotate(0,1,0);
        double length = Math.hypot(reach[0],reach[2]);
        double dx = length < 1e-6 ? -1 : reach[0]/length;
        double dz = length < 1e-6 ? 0 : reach[2]/length;
        var edge = FACE_UP.withTranslation(hand.tx()+RIM_RADIUS*dx,hand.ty()-.35,hand.tz()+RIM_RADIUS*dz);
        return mounted.interpolate(edge,rim);
    }
}
