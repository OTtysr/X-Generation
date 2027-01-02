package dev.xgeneration.combat;

import dev.xgengine.action.EngineActionAsset;
import dev.xgengine.action.EngineActionSession;
import dev.xgeneration.r6.*;
import java.util.EnumMap;
import java.util.List;

/** Handedness is applied in actor space, never by reflecting the world about X = 0. */
public final class SkeletalContact {
    private SkeletalContact() {}
    private static final R6Bone[] MIRRORED = new R6Bone[R6Bone.values().length];
    static {
        for (R6Bone bone : R6Bone.values()) {
            String name = bone.name();
            MIRRORED[bone.ordinal()] = R6Bone.valueOf(name.startsWith("RIGHT_") ? "LEFT_"+name.substring(6) :
                name.startsWith("LEFT_") ? "RIGHT_"+name.substring(5) : name);
        }
    }

    public static R6Transform mirror(R6Transform t) {
        return new R6Transform(-t.tx(), t.ty(), t.tz(), t.qx(), -t.qy(), -t.qz(), t.qw());
    }

    public static R6Pose mirror(R6Pose pose) {
        var out = new EnumMap<R6Bone, R6Transform>(R6Bone.class);
        for (var b : R6Bone.values()) out.put(MIRRORED[b.ordinal()], mirror(pose.get(b)));
        return new R6Pose(out);
    }

    public static R6BoneCollider.Obb mirror(R6BoneCollider.Obb box, R6Transform root) {
        var local = root.inverse().compose(box.frame());
        return new R6BoneCollider.Obb(root.compose(mirror(local)), box.hx(), box.hy(), box.hz());
    }

    public static List<R6BoneCollider.Obb> boxes(EngineActionSession.WorldFrame frame, R6BoneCollider.Role role, boolean left) {
        return frame.colliders().stream().filter(box -> box.role() == role).map(box ->
            left ? mirror(box.worldBox(), frame.actorState().modelRootWorld()) : box.worldBox()).toList();
    }

    public static EngineActionSession.Step mirrorCues(EngineActionSession.Step step) {
        var frame = step.frame();
        var reflected = new EngineActionSession.WorldFrame(frame.activation(), frame.action(), frame.serverTick(),
            frame.actionTick(), mirror(frame.pose()), frame.poseMode(), frame.actorState(), List.of());
        var cues = step.events().stream().map(e -> {
            String socket = "right_hand".equals(e.socket()) ? "left_hand" :
                "left_hand".equals(e.socket()) ? "right_hand" : e.socket();
            return new EngineActionAsset.ActionEvent(e.tick(), e.kind(), e.id(), socket, e.volume(), e.pitch());
        }).toList();
        return new EngineActionSession.Step(reflected, cues, step.terminal());
    }
}
