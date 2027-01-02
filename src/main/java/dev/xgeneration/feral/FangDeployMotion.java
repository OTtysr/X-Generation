package dev.xgeneration.feral;

import dev.xgeneration.combat.ActionLibrary;
import dev.xgeneration.r6.R6Bone;
import dev.xgeneration.r6.R6ClipSanitizer;
import dev.xgeneration.r6.R6Curve;
import dev.xgeneration.r6.R6Pose;
import dev.xgengine.core.EngineId;
import net.minecraft.client.player.AbstractClientPlayer;

import static dev.xgeneration.r6.R6Bone.*;

/** Additive deploy/retract take. Mesh extension and arms use the same reversible grip phase:
 * no extra trigger, timer, locomotion replacement or server-side ability. */
final class FangDeployMotion {
    private FangDeployMotion() {}

    private static class Take {
        static final ActionLibrary.Take DATA = load();
        private static ActionLibrary.Take load() {
            var take = ActionLibrary.take(new EngineId("xgeneration","fang/deploy_body"));
            take.verifyVisual();
            if (take.clip().loop() || R6ClipSanitizer.audit(take.clip()).hasSevereDiscontinuity())
                throw new IllegalStateException("Invalid Fang body deployment take");
            return take;
        }
    }

    static void validate() { Take.DATA.verifyVisual(); }

    static boolean active(AbstractClientPlayer player,float partial) {
        return FangClaws.changing(player,true,partial)>=0 || FangClaws.changing(player,false,partial)>=0;
    }

    static R6Pose sample(AbstractClientPlayer player,float partial,R6Pose base) {
        return sample(base,FangClaws.changing(player,true,partial),FangClaws.changing(player,false,partial));
    }

    // All transforms are additive shoulder-local rotations, with identity at both ends.
    // A stationary hand keeps its own pose. A mid-deploy reversal simply traverses
    // the identical path backwards; no shift in the head, torso, leg or hand anchor.
    static R6Pose sample(R6Pose base,double rightPhase,double leftPhase) {
        var pose=base;
        if (moving(rightPhase)) pose=apply(pose,RIGHT_UPPER_ARM,rightPhase);
        if (moving(leftPhase)) pose=apply(pose,LEFT_UPPER_ARM,leftPhase);
        return pose;
    }

    private static boolean moving(double phase) {
        return Double.isFinite(phase) && phase>0 && phase<1;
    }

    private static R6Pose apply(R6Pose base,R6Bone arm,double phase) {
        var action=Take.DATA.action();
        var accent=action.sampleCurved(action.durationTicks()*phase,R6Pose.IDENTITY,R6Curve.LINEAR).get(arm);
        return base.with(arm,base.get(arm).compose(accent));
    }
}
