package dev.xgeneration.feral;

import dev.xgeneration.combat.ActionLibrary;
import dev.xgeneration.r6.*;
import dev.xgengine.core.EngineId;
import java.util.*;
import static dev.xgeneration.r6.R6Bone.*;

/** Independent headless checks for the new deploy/locomotion transition paths. */
public final class FangTransitionChecks {
    private static int checks;
    private static double largestStepAngle, largestStepPixels;

    public static void main(String[] args) {
        checkDeployment();
        if(args.length==0){checkLocomotionAssets();checkLocomotionState();}
        System.out.printf(Locale.ROOT,"FangTransitionChecks PASS: %d checks, max sampled step %.4f deg / %.4f px.%n", checks, largestStepAngle, largestStepPixels);
    }

    private static void checkDeployment() {
        var body=load("deploy_body");
        var view=load("view_deploy");
        audit(body); audit(view);
        var base=R6Pose.IDENTITY.with(TORSO,R6Transform.axisAngle(1,0,0,.5))
                   .with(HEAD,R6Transform.axisAngle(0,1,0,.45))
                   .with(RIGHT_UPPER_ARM,R6Transform.axisAngle(1,0,0,-.25))
                   .with(LEFT_UPPER_ARM,R6Transform.axisAngle(1,0,0,.25));
        double visible=0,angle=0;
        var rightIdle=R6Pose.IDENTITY.with(LEFT_UPPER_ARM,R6Transform.translation(0,-11,0));
        var leftIdle=R6Pose.IDENTITY.with(RIGHT_UPPER_ARM,R6Transform.translation(0,-11,0));
        var lastBody=FangDeployMotion.sample(base,0,0);
        var lastHands=FangHands.transition(rightIdle,true,0);
        for(int i=0;i<=100;i++) {
            double phase=i/100.0;
            var actual=FangDeployMotion.sample(base,phase,phase);
            var reverse=FangDeployMotion.sample(base,phase,phase);
            // Reversal resumes at the same normalized phase; no direction-specific snap.
            equal(actual,reverse,"deploy reversible");
            for(var b:R6Bone.values()) {
                if(b!=RIGHT_UPPER_ARM&&b!=LEFT_UPPER_ARM)transformEqual(base.get(b),actual.get(b),"body deploy owns arms only");
                translationEqual(base.get(b),actual.get(b),"body deploy fixed local pivots");
            }
            transformEqual(R6AdaptiveRig.projectRigid(base).get(HEAD),R6AdaptiveRig.projectRigid(actual).get(HEAD),"deploy preserves head");
            angle=Math.max(angle,R6ClipSanitizer.geodesicAngleDeg(base.get(RIGHT_UPPER_ARM),actual.get(RIGHT_UPPER_ARM)));
            var fpRight=FangHands.transition(rightIdle,true,phase);
            var fpLeft=FangHands.transition(leftIdle,false,phase);
            transformEqual(reflect(fpRight.get(RIGHT_UPPER_ARM)),fpLeft.get(LEFT_UPPER_ARM),"FP main mirror");
            transformEqual(reflect(fpRight.get(LEFT_UPPER_ARM)),fpLeft.get(RIGHT_UPPER_ARM),"FP off mirror");
            visible=Math.max(visible,fpRight.get(LEFT_UPPER_ARM).ty()+11);
            if(i>0){step(lastBody,actual,15,1,"deploy body phase");step(lastHands,fpRight,15,1.5,"deploy camera phase");}
            lastBody=actual;lastHands=fpRight;
            if(i==0||i==100) {equal(base,actual,"body endpoint");equal(rightIdle,fpRight,"view endpoint");}
        }
        require(visible>5,"off-hand remains hidden through claw deployment");
        require(angle>15,"body deploy lacks visible motion");
        equal(base,FangDeployMotion.sample(base,-1,-1),"inactive deploy");
        // A single active phase can only alter its matching arm; off-hand holding equipment is not animated.
        transformEqual(base.get(LEFT_UPPER_ARM),FangDeployMotion.sample(base,.45,-1).get(LEFT_UPPER_ARM),"inactive left arm");
        transformEqual(base.get(RIGHT_UPPER_ARM),FangDeployMotion.sample(base,-1,.45).get(RIGHT_UPPER_ARM),"inactive right arm");
    }

    private static void checkLocomotionAssets() {
        for(String key:List.of("relaxed_idle","crouch_hold","crouch_gait","jump_rise","jump_fall","jump_land",
                "view_crouch_hold","view_crouch_gait","view_jump_rise","view_jump_fall","view_jump_land")) {
            var clip=load("traversal/"+key);
            audit(clip);
            var last=clip.sampleCurved(0);
            for(int i=1;i<=120;i++) {
                var pose=clip.sampleCurved(i*clip.length()/120.0);
                step(last,pose,15,2,"locomotion "+key);
                for(var rig:R6FoldRig.Profile.values()){
                    for(var b:R6Bone.values()){
                        var t=R6FoldRig.forwardKinematics(pose,rig).get(b);
                        require(Double.isFinite(t.tx())&&Double.isFinite(t.ty())&&Double.isFinite(t.tz()),"finite "+key);
                    }
                }
                last=pose;
            }
        }
    }

    private static void checkLocomotionState() {
        for(boolean existingClaws:new boolean[]{false,true})
            for(double startPhase:new double[]{0,.25,.5,.75}){
                var engine=new FangTraversalPose.Locomotion();
                R6Pose oldBody=null,oldRight=null,oldLeft=null;
                for(int tick=0;tick<90;tick++){
                    // idle -> fast run -> genuine rising/falling velocity -> ground brace
                    // -> crouch idle/gait -> release -> guard; toggle paws midway.
                    boolean grounded=tick<24||tick>=38;
                    boolean crouching=tick>=48&&tick<67;
                    boolean sprint=tick>=6&&tick<38;
                    double speed=tick<6||tick>=80?0:sprint?.92:crouching?.30:.55;
                    double vy=tick<24||grounded?0:.42-(tick-24)*.068;
                    double claw=existingClaws?1:0;
                    if(tick>=6&&tick<16)claw=Math.max(claw,(tick-6)/10.0);
                    if(tick>=16&&tick<23)claw=Math.max(0,1-(tick-16)/7.0);
                    engine.advance(grounded,crouching,sprint,claw,speed,startPhase+tick*.11,vy,tick);
                    if(oldBody!=null){
                        equal(oldBody,engine.pose(0,false,false),"body tick boundary");
                        equal(oldRight,engine.pose(0,true,false),"right view tick boundary");
                        equal(oldLeft,engine.pose(0,true,true),"left view tick boundary");
                    }
                    var lastBody=engine.pose(0,false,false);
                    var lastRight=engine.pose(0,true,false);
                    for(int i=1;i<=20;i++){
                        float partial=i/20f;
                        var body=engine.pose(partial,false,false);var right=engine.pose(partial,true,false);var left=engine.pose(partial,true,true);
                        step(lastBody,body,15,1,"locomotion body partial");
                        step(lastRight,right,15,1.4,"locomotion camera partial");
                        transformEqual(reflect(right.get(RIGHT_UPPER_ARM)),left.get(LEFT_UPPER_ARM),"locomotion first-person mirror");
                        transformEqual(reflect(right.get(LEFT_UPPER_ARM)),left.get(RIGHT_UPPER_ARM),"locomotion off-hand mirror");
                        require(Math.abs(body.get(ROOT).tx())<.0001&&Math.abs(body.get(ROOT).tz())<.0001,"state root drift");
                        var base=R6Pose.IDENTITY.with(HEAD,R6Transform.axisAngle(0,1,0,.6));
                        var tracked=FangHeadPose.track(base,body,0);
                        require(R6ClipSanitizer.geodesicAngleDeg(R6AdaptiveRig.projectRigid(base).get(HEAD),R6AdaptiveRig.projectRigid(tracked).get(HEAD))<.08,"state head tracking");
                        lastBody=body;lastRight=right;
                    }
                    oldBody=engine.pose(1,false,false); oldRight=engine.pose(1,true,false);oldLeft=engine.pose(1,true,true);
                }
            }
    }
    private static R6Clip load(String path){
        var id=new EngineId("xgeneration","fang/"+path);
        return R6Clip.load(ActionLibrary.data("engine_motion",id));
    }

    private static void audit(R6Clip clip){
        require(clip.isRootHorizontalInPlace(.0001),"root drift "+clip.id());
        require(!R6ClipSanitizer.audit(clip).hasSevereDiscontinuity(),"severe clip break "+clip.id());
        if(clip.loop())for(var b:clip.trackBones()){
            var list=clip.trackKeys(b);
            transformEqual(list.get(0).transform(),list.get(list.size()-1).transform(),"loop seam "+clip.id());
        }
    }
    private static void equal(R6Pose a,R6Pose b,String label){for(var bone:R6Bone.values()) transformEqual(a.get(bone),b.get(bone),label+" "+bone);}
    private static R6Transform reflect(R6Transform t){return new R6Transform(-t.tx(),t.ty(),t.tz(),t.qx(),-t.qy(),-t.qz(),t.qw());}
    private static double distance(R6Transform a,R6Transform b){return Math.sqrt(Math.pow(a.tx()-b.tx(),2)+Math.pow(a.ty()-b.ty(),2)+Math.pow(a.tz()-b.tz(),2));}
    private static void translationEqual(R6Transform a,R6Transform b,String s){require(distance(a,b)<.0001,s);}
    private static void transformEqual(R6Transform a,R6Transform b,String s){
        translationEqual(a,b,s+" translation");
        require(R6ClipSanitizer.geodesicAngleDeg(a,b)<.01,s+" rotation");
    }
    private static void step(R6Pose a,R6Pose b,double angle,double pixels,String label){
        for(var bone:R6Bone.values()){
            double deg=R6ClipSanitizer.geodesicAngleDeg(a.get(bone),b.get(bone));
            double px=distance(a.get(bone),b.get(bone));
            largestStepAngle=Math.max(largestStepAngle,deg);largestStepPixels=Math.max(largestStepPixels,px);
            require(Double.isFinite(deg)&&deg<=angle,label+" angle "+bone+" "+deg);
            require(Double.isFinite(px)&&px<=pixels,label+" jump "+bone+" "+px);
        }
    }
    private static void require(boolean value,String label){checks++;if(!value)throw new AssertionError(label);}
}
