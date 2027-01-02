package dev.xgeneration.feral;

import dev.xgeneration.combat.ActionLibrary;
import dev.xgeneration.r6.*;
import dev.xgengine.action.EngineMotionAsset;
import dev.xgengine.core.EngineId;
import java.util.EnumMap;
import static dev.xgeneration.r6.R6Bone.*;

/** Headless check of the actual engine leap take; server physics validated by the guarded live fixture. */
public final class FangQuadJumpChecks {
    private static int assertions;
    private static double maxAngle,maxHeadError;
    public static void main(String[] args){
        var id=new EngineId("xgeneration","fang/quadruped/jump");
        var asset=EngineMotionAsset.decode(id,ActionLibrary.bytes("data","engine_motion",id));
        require(asset.matchesClient(ActionLibrary.bytes("assets","r6",id)),"client/data jump mismatch");
        var clip=asset.clip();
        require(!clip.loop(),"native leap must be a single nonlooping take");
        require(clip.isRootHorizontalInPlace(.0001),"native leap root must not drive gameplay");
        require(!R6ClipSanitizer.audit(clip).hasSevereDiscontinuity(),"jump authored severe discontinuity");
        require(FangQuadruped.LAND_TICKS==6&&FangQuadruped.MAX_AIR_TICKS==80,"bounded flight state");
        for(boolean crouch:new boolean[]{false,true})
            for(double yaw:new double[]{-65,0,65})
                for(double pitch:new double[]{-45,0,45}){
                    var b=base(crouch,yaw,pitch);
                    var background=FangQuadrupedMotion.pose(b,b,.43,.6);
                    for(int w=0;w<=10;w++){
                        double weight=w/10.0;
                        R6Pose last=null;
                        for(int n=0;n<=100;n++){
                            double phase=n/100.0;
                            var p=FangQuadrupedMotion.jumpPose(b,background,phase,weight);
                            if(w==0)equalPose(background,p,"zero weight returns original");
                            else{
                                var expected=R6AdaptiveRig.projectRigid(b).get(HEAD).compose(R6Transform.axisAngle(1,0,0,Math.toRadians(3)*Math.sin(Math.PI*phase)*weight));
                                var error=R6ClipSanitizer.geodesicAngleDeg(expected,R6AdaptiveRig.projectRigid(p).get(HEAD));maxHeadError=Math.max(maxHeadError,error);
                                require(error<.08,"jump world-facing head "+error);
                            }
                            require(Math.abs(p.get(ROOT).tx()-background.get(ROOT).tx())<.0001&&Math.abs(p.get(ROOT).tz()-background.get(ROOT).tz())<.0001,"root shift");
                            for(var bone:R6Bone.values()){
                                var tr=p.get(bone);
                                require(Double.isFinite(tr.tx())&&Double.isFinite(tr.ty())&&Double.isFinite(tr.tz()),"finite "+bone);
                                if(last!=null){
                                    double a=R6ClipSanitizer.geodesicAngleDeg(last.get(bone),tr);
                                    maxAngle=Math.max(maxAngle,a);require(a<18,"jump phase snap "+bone+" "+a);
                                }
                            }
                            for(var rig:R6FoldRig.Profile.values())
                                for(var tr:R6AdaptiveRig.project(p,rig).values())require(Double.isFinite(tr.tx()),"finite projected "+rig);
                            last=p;
                        }
                    }
                    // A real jump rapidly changes the fore/hind load, not a repeating ground gait.
                    var launch=FangQuadrupedMotion.jumpPose(b,background,.05,1);
                    var rise=FangQuadrupedMotion.jumpPose(b,background,.40,1);
                    var fall=FangQuadrupedMotion.jumpPose(b,background,.75,1);
                    require(R6ClipSanitizer.geodesicAngleDeg(launch.get(TORSO),rise.get(TORSO))>3,"launch/rise torso must vary");
                    require(R6ClipSanitizer.geodesicAngleDeg(rise.get(RIGHT_UPPER_LEG),fall.get(RIGHT_UPPER_LEG))>3||R6ClipSanitizer.geodesicAngleDeg(rise.get(LEFT_UPPER_LEG),fall.get(LEFT_UPPER_LEG))>3,"distinct aerial legs");
                }
        System.out.printf(java.util.Locale.ROOT,"FangQuadJumpChecks PASS: %d assertions, max phase step %.4f deg, max projected head error %.6f deg.%n",assertions,maxAngle,maxHeadError);
    }
    private static R6Pose base(boolean crouch,double yaw,double pitch){
        var m=new EnumMap<R6Bone,R6Transform>(R6Bone.class);
        m.put(HEAD,R6VanillaBase.sibling(0,crouch?4.2:0,0,Math.toRadians(pitch),Math.toRadians(yaw),0));
        m.put(TORSO,R6VanillaBase.sibling(0,crouch?3.2:0,0,crouch?.5:0,0,0));
        m.put(RIGHT_UPPER_ARM,R6VanillaBase.sibling(-5,crouch?5.2:2,0,0,0,0));
        m.put(LEFT_UPPER_ARM,R6VanillaBase.sibling(5,crouch?5.2:2,0,0,0,0));
        m.put(RIGHT_UPPER_LEG,R6VanillaBase.sibling(-1.9,crouch?12.2:12,crouch?4:0,0,0,0));
        m.put(LEFT_UPPER_LEG,R6VanillaBase.sibling(1.9,crouch?12.2:12,crouch?4:0,0,0,0));
        return R6VanillaBase.fromSiblings(m);
    }
    private static void equalPose(R6Pose a,R6Pose b,String l){
        for(var bone:R6Bone.values()){
            var x=a.get(bone);var y=b.get(bone);
            require(Math.abs(x.tx()-y.tx())<.0001&&Math.abs(x.ty()-y.ty())<.0001&&Math.abs(x.tz()-y.tz())<.0001&&R6ClipSanitizer.geodesicAngleDeg(x,y)<.01,l);
        }
    }
    private static void require(boolean b,String l){assertions++;if(!b)throw new AssertionError(l);}
}
