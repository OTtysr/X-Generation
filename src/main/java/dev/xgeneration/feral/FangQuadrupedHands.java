package dev.xgeneration.feral;

import dev.xgeneration.combat.ActionLibrary;
import dev.xgeneration.r6.R6Clip;
import dev.xgeneration.r6.R6ClipSanitizer;
import dev.xgeneration.r6.R6Pose;
import dev.xgeneration.r6.R6Curve;
import dev.xgeneration.r6.R6Transform;
import dev.xgengine.core.EngineId;
import net.minecraft.client.player.LocalPlayer;

import static dev.xgeneration.r6.R6Bone.*;

/** Camera-relative hand presentation in the exact same measured stride and
 * transition weight as the body; no effect on the user's view pitch or movement. */
final class FangQuadrupedHands {
    private FangQuadrupedHands() {}

    private static final class Take {
        static final R6Clip CLIP=load("view_quad",true);
        static final R6Clip JUMP=load("view_quad_jump",false);
        static final R6Clip SWIPE=load("view_quad_slash",false);
        static final R6Clip POUNCE=load("view_quad_pounce",false);
    }

    private static R6Clip load(String name,boolean loop){
        var id=new EngineId("xgeneration","fang/"+name);
        var clip=R6Clip.load(ActionLibrary.data("engine_motion",id));
        if(!id.toString().equals(clip.id()) || clip.loop()!=loop
                || R6ClipSanitizer.audit(clip).hasSevereDiscontinuity())
            throw new IllegalStateException("Invalid Fang quadruped wrist gait");
        return clip;
    }

    static R6Pose sample(LocalPlayer p,float partial,R6Pose base){
        return sample(p,partial,base,0);
    }

    /** A server-confirmed quad-origin action can retain its low stance even after
     * the ground lease turns off; its caller fades this minimum on recovery. */
    static R6Pose sample(LocalPlayer p,float partial,R6Pose base,double minWeight){
        double weight=Math.max(Math.max(0,Math.min(1,minWeight)),FangQuadrupedMotion.weight(p,partial));
        double jump=FangQuadrupedMotion.jumpWeight(p,partial);
        var target=base;
        if(weight>0){
            var clip=Take.CLIP;
            target=blend(target,clip.sampleCurved(FangQuadrupedMotion.phase(p,partial)*clip.length()),weight);
        }
        if(jump>0){
            // Latched flight lasts independently of the ground-running chord.
            var clip=Take.JUMP;
            target=blend(target,clip.sampleCurved(FangQuadrupedMotion.jumpPhase(p,partial)*clip.length()),jump);
        }
        return target;
    }

    /** Existing 8-tick accepted claw swipe, authored right and mirrored on left.
     * Both wrists blend against the current gait: the non-striking paw bears weight,
     * and neither wrist snaps back to an upright ready stance at completion. */
    static R6Pose swipe(R6Pose background,boolean right,double progress){
        if(!Double.isFinite(progress)||progress<=0||progress>=1)return background;
        var clip=Take.SWIPE;
        var target=clip.sampleCurved(progress*clip.length());
        if(!right)target=target.with(RIGHT_UPPER_ARM,mirror(target.get(LEFT_UPPER_ARM)))
                              .with(LEFT_UPPER_ARM,mirror(target.get(RIGHT_UPPER_ARM)));
        double envelope=R6Curve.SMOOTHSTEP.evalClamped(Math.min(progress/.18,(1-progress)/.24));
        return blend(background,target,envelope);
    }

    /** Skill pounce, not the native high bound. The authoritative actual touchdown
     * phase supplied by traversal provides a continuous six-tick landing recovery. */
    static R6Pose pounce(R6Pose background,double progress){
        if(!Double.isFinite(progress)||progress<=0||progress>=1)return background;
        var clip=Take.POUNCE;
        var target=clip.sampleCurved(progress*clip.length());
        double envelope=R6Curve.SMOOTHSTEP.evalClamped(Math.min(progress/.12,(1-progress)/.20));
        return blend(background,target,envelope);
    }

    private static R6Transform mirror(R6Transform t){
        return new R6Transform(-t.tx(),t.ty(),t.tz(),t.qx(),-t.qy(),-t.qz(),t.qw());
    }

    static R6Pose blend(R6Pose base,R6Pose pose,double weight){
        weight=Math.max(0,Math.min(1,weight));
        return base.with(RIGHT_UPPER_ARM,base.get(RIGHT_UPPER_ARM).interpolate(pose.get(RIGHT_UPPER_ARM),weight))
                   .with(LEFT_UPPER_ARM,base.get(LEFT_UPPER_ARM).interpolate(pose.get(LEFT_UPPER_ARM),weight));
    }
}
