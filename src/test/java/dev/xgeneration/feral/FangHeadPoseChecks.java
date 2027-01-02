package dev.xgeneration.feral;

import dev.xgeneration.combat.ActionLibrary;
import dev.xgeneration.r6.*;
import dev.xgengine.core.EngineId;
import java.util.EnumMap;

import static dev.xgeneration.r6.R6Bone.*;

/** Recreate Minecraft's real sibling head/body arrangement before checking the engine projection. */
public final class FangHeadPoseChecks {
    private static int samples;
    private static double maxAngle, maxPivot, combatMax,pounceMax;

    public static void main(String... args) {
        var leap = R6Clip.load(ActionLibrary.data("engine_motion", new EngineId("xgeneration","fang/traversal/leap")));
        for (boolean crouch : new boolean[]{false,true})
            for (double yaw : new double[]{-80,-40,0,40,80})
                for (double pitch : new double[]{-70,-25,0,25,70})
                    for (boolean right : new boolean[]{false,true}) {
                        var base = vanilla(crouch,yaw,pitch);
                        for (var move : FangCombatMotion.Move.values()) {
                            int ticks=FangCombatMotion.ticks(move);
                            if (FangCombatMotion.body(move,right,0,base,crouch)!=base ||
                                FangCombatMotion.body(move,right,ticks,base,crouch)!=base)
                                throw new AssertionError("endpoint must hand control back to unchanged vanilla base");
                            for (int n=1;n<20;n++) {
                                double tick=ticks*n/20.0;
                                double tuck=crouch?Math.toRadians(3)*Math.sin(Math.PI*tick/ticks):0;
                                var actual=FangCombatMotion.body(move,right,tick,base,crouch);
                                checkOrientation(base,actual,tuck,"combat "+move);
                                checkUnchanged(base.get(HEAD),actual.get(HEAD),"combat head pivot");
                                samples++;
                            }
                        }
                        for(int n=0;n<=20;n++) {
                            double u=n/20.0;
                            var authored=leap.sampleCurved(u*leap.length());
                            var torso=authored.get(TORSO);
                            if(!right) torso=reflect(torso);
                            // Leap targets retain the original head attachment and change torso orientation.
                            var target=base.with(TORSO,torso).with(RIGHT_UPPER_ARM,authored.get(RIGHT_UPPER_ARM))
                                           .with(LEFT_UPPER_ARM,authored.get(LEFT_UPPER_ARM));
                            double tuck=Math.toRadians(8)*Math.sin(Math.PI*u);
                            var actual=FangHeadPose.track(base,target,tuck);
                            checkOrientation(base,actual,tuck,"pounce");
                            checkUnchanged(target.get(HEAD),actual.get(HEAD),"pounce head pivot");
                            var raw=R6AdaptiveRig.projectRigid(target).get(HEAD);
                            var corrected=R6AdaptiveRig.projectRigid(actual).get(HEAD);
                            checkUnchanged(raw,corrected,"pounce projected pivot");
                            for(var bone:R6Bone.values())if(bone!=HEAD && !target.get(bone).equals(actual.get(bone)))
                                throw new AssertionError("head compensation changed "+bone);
                            samples++;
                        }
                    }
        System.out.printf(java.util.Locale.ROOT,"FangHeadPoseChecks PASS: %d sample poses, maximum projected angle error %.6f deg, maximum pivot drift %.6f px.%n",samples,maxAngle,maxPivot); System.out.printf(java.util.Locale.ROOT,"combat angle error=%.6f deg, pounce angle error=%.6f deg%n",combatMax,pounceMax);
    }
    private static R6Pose vanilla(boolean crouch,double yaw,double pitch) {
        var m=new EnumMap<R6Bone,R6Transform>(R6Bone.class);
        m.put(HEAD,R6VanillaBase.sibling(0,crouch?4.2:0,0,Math.toRadians(pitch),Math.toRadians(yaw),0));
        m.put(TORSO,R6VanillaBase.sibling(0,crouch?3.2:0,0,crouch?.5:0,0,0));
        m.put(RIGHT_UPPER_ARM,R6VanillaBase.sibling(-5,crouch?5.2:2,0,crouch?.4:0,0,0));
        m.put(LEFT_UPPER_ARM,R6VanillaBase.sibling(5,crouch?5.2:2,0,crouch?.4:0,0,0));
        m.put(RIGHT_UPPER_LEG,R6VanillaBase.sibling(-1.9,crouch?12.2:12,crouch?4:0,0,0,0));
        m.put(LEFT_UPPER_LEG,R6VanillaBase.sibling(1.9,crouch?12.2:12,crouch?4:0,0,0,0));
        return R6VanillaBase.fromSiblings(m);
    }
    private static void checkOrientation(R6Pose base,R6Pose target,double tuck,String label) {
        var expected=R6AdaptiveRig.projectRigid(base).get(HEAD).compose(R6Transform.axisAngle(1,0,0,tuck));
        var actual=R6AdaptiveRig.projectRigid(target).get(HEAD);
        double error=R6ClipSanitizer.geodesicAngleDeg(expected,actual);
        maxAngle=Math.max(maxAngle,error); if(label.startsWith("combat"))combatMax=Math.max(combatMax,error);else pounceMax=Math.max(pounceMax,error);
        if(!Double.isFinite(error)||error>.08)throw new AssertionError(label+" projected head angle error "+error);
    }
    private static void checkUnchanged(R6Transform a,R6Transform b,String label) {
        double d=Math.sqrt(Math.pow(a.tx()-b.tx(),2)+Math.pow(a.ty()-b.ty(),2)+Math.pow(a.tz()-b.tz(),2));
        maxPivot=Math.max(maxPivot,d);
        if(!Double.isFinite(d)||d>1e-5)throw new AssertionError(label+" pivot drift "+d);
    }
    private static R6Transform reflect(R6Transform t){return new R6Transform(-t.tx(),t.ty(),t.tz(),t.qx(),-t.qy(),-t.qz(),t.qw());}
}
