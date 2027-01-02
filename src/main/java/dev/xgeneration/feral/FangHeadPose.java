package dev.xgeneration.feral;

import dev.xgeneration.r6.R6AdaptiveRig;
import dev.xgeneration.r6.R6Pose;
import dev.xgeneration.r6.R6Transform;
import static dev.xgeneration.r6.R6Bone.HEAD;
import static dev.xgeneration.r6.R6Bone.TORSO;

/** Keep the native world-facing look while a Fang clip turns the upper body.
 * R6 vanilla base already stores its head relative to the original torso. */
final class FangHeadPose {
    private FangHeadPose() {}

    static R6Pose track(R6Pose base, R6Pose target, double tuckRadians) {
        var worldLook = rotation(R6AdaptiveRig.bodyFit(base).sourceWorldRotation())
            .compose(rotation(base.get(HEAD)));
        // Minecraft positive X pitch looks downward. Apply the subtle chin tuck
        // around the head's own horizontal axis, preserving its head yaw.
        if (Double.isFinite(tuckRadians) && tuckRadians != 0) {
            worldLook = worldLook.compose(R6Transform.axisAngle(1,0,0,tuckRadians));
        }
        var head = target.get(HEAD);
        // The adaptive projector can straighten small chest tilts; compensate the
        // resolved parent, not the authored chest, so the rendered head follows the gaze.
        var local = rotation(R6AdaptiveRig.bodyFit(target).resolvedWorldRotation()).inverse().compose(worldLook);
        // Rotation correction must not orbit the neck or alter the authored pivot.
        return target.with(HEAD,local.withTranslation(head.tx(),head.ty(),head.tz()));
    }

    private static R6Transform rotation(R6Transform t) {
        return t.withTranslation(0,0,0);
    }
}