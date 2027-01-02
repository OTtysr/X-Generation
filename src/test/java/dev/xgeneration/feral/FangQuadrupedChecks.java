package dev.xgeneration.feral;

import dev.xgeneration.combat.ActionLibrary;
import dev.xgeneration.r6.*;
import dev.xgengine.action.EngineMotionAsset;
import dev.xgengine.core.EngineId;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import static dev.xgeneration.r6.R6Bone.*;

/** Headless engine QA; live keyboard, network lease and speed are separate in FangQuadrupedQa. */
public final class FangQuadrupedChecks {
    private static int assertions;
    private static double maxStep;
    public static void main(String[] args) throws Exception {
        var id=new EngineId("xgeneration","fang/quadruped/gallop");
        byte[] source=ActionLibrary.bytes("data","engine_motion",id);
        var take=EngineMotionAsset.decode(id,source);
        require(take.matchesClient(ActionLibrary.bytes("assets","r6",id)),"visual/server clip mismatch");
        var clip=take.clip();
        require(clip.loop(),"gallop loop missing");
        require(clip.isRootHorizontalInPlace(.001),"gallop must not move collision position");
        require(!R6ClipSanitizer.audit(clip).hasSevereDiscontinuity(),"gallop severe authored discontinuity");
        for(var bone:clip.trackBones()){
            var keys=clip.trackKeys(bone);
            equal(keys.get(0).transform(),keys.get(keys.size()-1).transform(),"gallop seam "+bone);
        }

        require(FangQuadruped.LEASE_TICKS==12&&FangQuadruped.REFRESH_TICKS==4,"bounded input lease");
        require(Math.abs(FangQuadruped.SPEED_FACTOR/1.30-1.30)<.00001,"sprint boost compared to vanilla must be 30%");
        for(boolean crouch:new boolean[]{false,true})
            for(double yaw:new double[]{-65,0,65})
                for(double pitch:new double[]{-45,0,45}){
                    R6Pose base=vanilla(crouch,yaw,pitch);
                    var upright=base.with(TORSO,base.get(TORSO).compose(R6Transform.axisAngle(0,0,1,.04)));
                    for(int w=0;w<=10;w++){
                        double weight=w/10.0;
                        R6Pose previous=null;
                        for(int n=0;n<=80;n++){
                            double u=n/80.0;
                            var pose=FangQuadrupedMotion.pose(base,upright,u,weight);
                            if(weight==0)poseEqual(upright,pose,"exit endpoint");
                            else {
                                var expected=R6AdaptiveRig.projectRigid(base).get(HEAD).compose(R6Transform.axisAngle(1,0,0,Math.toRadians(4)*weight));
                                var head=R6AdaptiveRig.projectRigid(pose).get(HEAD);
                                require(R6ClipSanitizer.geodesicAngleDeg(expected,head)<.08,"native gaze/tuck after final projection");
                            }
                            require(Math.abs(pose.get(ROOT).tx()-upright.get(ROOT).tx())<.0001&&Math.abs(pose.get(ROOT).tz()-upright.get(ROOT).tz())<.0001,"no horizontal root migration");
                            for(var b:R6Bone.values()){
                                var t=pose.get(b);
                                require(Double.isFinite(t.tx())&&Double.isFinite(t.ty())&&Double.isFinite(t.tz()),"finite "+b);
                                if(previous!=null){
                                    double angle=R6ClipSanitizer.geodesicAngleDeg(previous.get(b),t);
                                    maxStep=Math.max(maxStep,angle);
                                    require(Double.isFinite(angle)&&angle<18,"phase step "+b+": "+angle);
                                }
                            }
                            for(var rig:R6FoldRig.Profile.values()){
                                var world=R6AdaptiveRig.project(pose,rig);
                                for(var e:world.entrySet())require(Double.isFinite(e.getValue().tx()),"finite projection "+rig+":"+e.getKey());
                            }
                            previous=pose;
                        }
                        poseEqual(FangQuadrupedMotion.pose(base,upright,0,weight),FangQuadrupedMotion.pose(base,upright,1,weight),"full phase wrap");
                    }
                    // Weight transitions preserve native elbow and ankle alignment continuously.
                    for(int phase=0;phase<=8;phase++){
                        R6Pose last=FangQuadrupedMotion.pose(base,upright,phase/8.0,0);
                        for(int n=1;n<=40;n++){
                            var pose=FangQuadrupedMotion.pose(base,upright,phase/8.0,n/40.0);
                            for(var b:R6Bone.values()){
                                double a=R6ClipSanitizer.geodesicAngleDeg(last.get(b),pose.get(b));
                                require(Double.isFinite(a)&&a<15,"entry/exit abrupt body turn "+b);
                            }
                            last=pose;
                        }
                    }
                }
        System.out.printf(java.util.Locale.ROOT,"FangQuadrupedChecks PASS: %d assertions; maximum phase step %.4f deg.%n",assertions,maxStep);
    }
    private static R6Pose vanilla(boolean crouch,double yaw,double pitch){
        var m=new EnumMap<R6Bone,R6Transform>(R6Bone.class);
        m.put(HEAD,R6VanillaBase.sibling(0,crouch?4.2:0,0,Math.toRadians(pitch),Math.toRadians(yaw),0));
        m.put(TORSO,R6VanillaBase.sibling(0,crouch?3.2:0,0,crouch?.5:0,0,0));
        m.put(RIGHT_UPPER_ARM,R6VanillaBase.sibling(-5,crouch?5.2:2,0,.2,0,0));
        m.put(LEFT_UPPER_ARM,R6VanillaBase.sibling(5,crouch?5.2:2,0,-.2,0,0));
        m.put(RIGHT_UPPER_LEG,R6VanillaBase.sibling(-1.9,crouch?12.2:12,crouch?4:0,-.2,0,0));
        m.put(LEFT_UPPER_LEG,R6VanillaBase.sibling(1.9,crouch?12.2:12,crouch?4:0,.2,0,0));
        return R6VanillaBase.fromSiblings(m);
    }
    private static void equal(R6Transform a,R6Transform b,String label){
        require(Math.abs(a.tx()-b.tx())<.01&&Math.abs(a.ty()-b.ty())<.01&&Math.abs(a.tz()-b.tz())<.01&&R6ClipSanitizer.geodesicAngleDeg(a,b)<.04,label);
    }
    private static void poseEqual(R6Pose a,R6Pose b,String label){for(var bone:R6Bone.values())equal(a.get(bone),b.get(bone),label+" "+bone);}
    private static void require(boolean value,String label){assertions++;if(!value)throw new AssertionError(label);}
}
