package dev.xgeneration.feral;

import dev.xgeneration.combat.ActionLibrary;
import dev.xgeneration.forge.mixin.VanillaHandInvoker;
import dev.xgeneration.r6.*;
import dev.xgengine.core.EngineId;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraftforge.client.event.RenderHandEvent;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import static dev.xgeneration.r6.R6Bone.LEFT_UPPER_ARM;
import static dev.xgeneration.r6.R6Bone.RIGHT_UPPER_ARM;

/** Camera-relative wrist offsets in model pixels. Both hands advance on the same frame. */
final class WolverineHands {
    private static final Map<String,R6Clip> CLIPS=new HashMap<>();
    private static final R6PoseSpring SPRING=new R6PoseSpring();
    private static final R6Transform LOWERED=R6Transform.translation(0,-11,0);

    static R6Clip clip(String name){
        return CLIPS.computeIfAbsent(name,key->{
            var id=new EngineId("xgeneration","feral/view_"+key);
            var clip=R6Clip.load(ActionLibrary.data("engine_motion",id));
            if(!clip.id().equals(id.toString()) || R6ClipSanitizer.audit(clip).hasSevereDiscontinuity())
                throw new IllegalStateException("Invalid hand clip "+id);
            return clip;
        });
    }

    static void reset(){SPRING.reset();}

    static boolean render(LocalPlayer p,RenderHandEvent event,float kick,float impact){
        float partial=event.getPartialTick();
        int mode=FeralTraversalClient.gripMode();
        boolean right=p.getMainArm()==HumanoidArm.RIGHT;
        var off=right?LEFT_UPPER_ARM:RIGHT_UPPER_ARM;
        var idle=R6Pose.IDENTITY.with(off,LOWERED);
        var target=mode!=0?wall(mode,partial):WolverineStrike.hands(p,partial,off,LOWERED);
        if(target==null && !SPRING.isInitialized())return false;
        if(!SPRING.isInitialized())SPRING.snap(idle);
        var pose=SPRING.stepFrame(target==null?idle:target,System.nanoTime(),
            target==null?R6PoseSpring.Profile.SILKY_ELASTIC
                :mode!=0?R6PoseSpring.Profile.CRITICALLY_DAMPED:R6PoseSpring.Profile.CRISP_COMBAT);
        if(target==null && SPRING.isSettled(idle,.03,.01)){
            reset();
            return false;
        }
        for(var arm:HumanoidArm.values()){
            var part=arm==HumanoidArm.RIGHT?RIGHT_UPPER_ARM:LEFT_UPPER_ARM;
            var wrist=pose.get(part);
            if(part==off && wrist.ty()<-10.9)continue;
            draw(event,arm,wrist,mode==0?kick:0,mode==0?impact:0);
        }
        return true;
    }

    private static R6Pose wall(int mode,float partial){
        double phase=FeralTraversalClient.gripPhase(partial)/(2*Math.PI);
        var stride=clip("climb").sampleCurved(phase);
        var pose=R6Pose.IDENTITY;
        for(int side=1;side>=-1;side-=2){
            var bone=side==1?RIGHT_UPPER_ARM:LEFT_UPPER_ARM;
            var hand=stride.get(bone);
            int lateral=FeralClimb.lateral(mode);
            if(mode==1||mode==6){
                hand=side==(mode==1?-1:1)?plant(side,6.2,-27):LOWERED;
            }else if(mode==5){
                double pull=R6Curve.SMOOTHERSTEP.evalClamped(FeralTraversalClient.pullProgress(partial));
                hand=plant(side,6.5-11*pull,-27+24*pull);
            }else if(mode==FeralClimb.CLAW_SLIDE){
                hand=plant(side,side>0?6:2.5,side>0?-30:-19);
            }else if(mode==FeralClimb.FRONT_HANG){
                hand=plant(side,5.3+side*.7,-25);
            }else if(lateral!=0){
                hand=hand.withTranslation(hand.tx()+lateral*1.45,5+(hand.ty()-5.6)*.5,hand.tz());
            }
            pose=pose.with(bone,hand);
        }
        return pose;
    }

    private static R6Transform plant(int side,double height,double angle){
        return R6Transform.axisAngle(1,0,0,Math.toRadians(angle)).withTranslation(-3.4*side,height,-3.2);
    }

    private static void draw(RenderHandEvent event,HumanoidArm arm,R6Transform hand,float kick,float impact){
        var renderer=(VanillaHandInvoker)Minecraft.getInstance().getEntityRenderDispatcher().getItemInHandRenderer();
        int side=arm==HumanoidArm.RIGHT?1:-1;
        var stack=event.getPoseStack();
        stack.pushPose();
        try{
            // Vanilla empty-arm pass, in camera units. Steer the rigid sleeve back towards
            // its own lower corner while keeping the authored wrist path and axial twist.
            var rotation=new Quaternionf((float)hand.qx(),(float)hand.qy(),(float)hand.qz(),(float)hand.qw())
                .rotateX((float)Math.toRadians(-12*kick-14*impact));
            var offset=new Vector3f((float)hand.tx()/16-side*.08f*kick,(float)hand.ty()/16-.04f*kick,
                (float)hand.tz()/16-.14f*kick-.20f*impact);
            float reach=Math.min(1,Math.max(0,-offset.z*5));
            var forearm=new Vector3f(.209f*side,.294f,-.511f);
            var direction=rotation.transform(new Vector3f(forearm));
            var goal=forearm.add(offset).sub(side*.24f*reach,.05f*reach,0);
            if(reach>0 && goal.lengthSquared()>.001f){
                var correction=new Quaternionf().rotationTo(direction,goal);
                rotation.premul(new Quaternionf().slerp(correction,reach));
            }
            stack.translate(side*.694+offset.x,-.538+offset.y,-1.036+offset.z);
            // Keep the sleeve opening below the viewport on deep thrusts without stretching the mesh.
            float scale=1+.65f*Math.max(0,-offset.z-.12f);
            stack.scale(scale,scale,scale);
            stack.mulPose(rotation);
            stack.translate(-side*.694,.538,1.036);
            renderer.xgeneration$renderPlayerArm(stack,event.getMultiBufferSource(),event.getPackedLight(),
                event.getEquipProgress(),0,arm);
        }finally{stack.popPose();}
    }
}
