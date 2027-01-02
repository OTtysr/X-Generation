package dev.xgeneration.feral;

import dev.xgeneration.combat.ActionLibrary;
import dev.xgeneration.forge.mixin.VanillaHandInvoker;
import dev.xgeneration.r6.*;
import dev.xgengine.core.EngineId;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraftforge.client.event.RenderHandEvent;
import org.joml.Quaternionf;

import static dev.xgeneration.r6.R6Bone.*;

/** Local view layer. The engine samples wrist positions in model pixels; the vanilla arm draw
 * retains the existing skin, classic/slim sleeve, suit, armor and fingertip-claw passes. */
final class FangHands {
    private FangHands() {}
    private static final R6Transform LOWERED=R6Transform.translation(0,-11,0);
    private static final R6Pose RIGHT_IDLE=R6Pose.IDENTITY.with(LEFT_UPPER_ARM,LOWERED);
    private static final R6Pose LEFT_IDLE=R6Pose.IDENTITY.with(RIGHT_UPPER_ARM,LOWERED);
    private static final R6PoseSpring SPRING=new R6PoseSpring();
    private static LocalPlayer owner;
    private static HumanoidArm primary;

    private static final class Clips {
        static final R6Clip SLASH=load("view_slash");
        static final R6Clip RUSH=load("view_rush");
        static final R6Clip CROSS=load("view_cross");
        static final R6Clip DEPLOY=load("claw_deploy");
        static final R6Clip VIEW_DEPLOY=load("view_deploy");
    }
    private static R6Clip load(String path){
        var id=new EngineId("xgeneration","fang/"+path);
        var clip=R6Clip.load(ActionLibrary.data("engine_motion",id));
        if(!clip.id().equals(id.toString()) || clip.loop() || R6ClipSanitizer.audit(clip).hasSevereDiscontinuity())
            throw new IllegalStateException("Invalid Fang wrist take: "+id);
        return clip;
    }
    static R6Pose idle(LocalPlayer p){return p.getMainArm()==HumanoidArm.RIGHT?RIGHT_IDLE:LEFT_IDLE;}
    static void reset(){owner=null;primary=null;SPRING.reset();}
    static R6Pose deploy(double phase){return Clips.DEPLOY.sampleCurved(Mth.clamp(phase,0,1));}
    static R6Pose strike(boolean running,boolean right,double progress){
        var clip=running?Clips.RUSH:Clips.SLASH;
        double t=Mth.clamp(progress,0,1);
        var authored=clip.sampleCurved(t*clip.length());
        var striker=authored.get(RIGHT_UPPER_ARM);
        var guard=authored.get(LEFT_UPPER_ARM);
        if(!right){striker=mirror(striker);guard=mirror(guard);}
        var p=Minecraft.getInstance().player;
        boolean rightMain=p==null || p.getMainArm()==HumanoidArm.RIGHT;
        double show=R6Curve.SMOOTHSTEP.evalClamped(Math.min(t/.16,(1-t)/.22));
        if(right!=rightMain)striker=LOWERED.interpolate(striker,show);
        else guard=LOWERED.interpolate(guard,show*(running?.74:.56));
        return R6Pose.IDENTITY.with(right?RIGHT_UPPER_ARM:LEFT_UPPER_ARM,striker)
                              .with(right?LEFT_UPPER_ARM:RIGHT_UPPER_ARM,guard);
    }
    static R6Pose quadStrike(R6Pose background,boolean right,double progress){
        return FangQuadrupedHands.swipe(background,right,progress);
    }
    static R6Pose cross(double progress){
        var clip=Clips.CROSS;
        var t=Mth.clamp(progress,0,1);
        var pose=clip.sampleCurved(t*clip.length());
        var p=Minecraft.getInstance().player;
        var off=p!=null && p.getMainArm()==HumanoidArm.LEFT?RIGHT_UPPER_ARM:LEFT_UPPER_ARM;
        double show=R6Curve.SMOOTHSTEP.evalClamped(Math.min(t/.18,(1-t)/.22));
        return pose.with(off,LOWERED.interpolate(pose.get(off),show));
    }
    /** A conspicuous two-wrist reveal, not a tiny additive flick on the lowered off-hand.
     * The authored envelope preserves the actual gait at both ends and is reversible. */
    static R6Pose transition(R6Pose target,boolean rightMain,double phase){
        if(phase<=0 || phase>=1)return target;
        var pose=Clips.VIEW_DEPLOY.sampleCurved(phase);
        double weight=Mth.clamp(pose.get(LEFT_HAND).ty(),0,1);
        var right=pose.get(RIGHT_UPPER_ARM);
        var left=pose.get(LEFT_UPPER_ARM);
        if(!rightMain){
            var main=right;
            right=mirror(left);left=mirror(main);
        }
        return target.with(RIGHT_UPPER_ARM,target.get(RIGHT_UPPER_ARM).interpolate(right,weight))
                     .with(LEFT_UPPER_ARM,target.get(LEFT_UPPER_ARM).interpolate(left,weight));
    }
    private static R6Transform mirror(R6Transform t){
        return new R6Transform(-t.tx(),t.ty(),t.tz(),t.qx(),-t.qy(),-t.qz(),t.qw());
    }
    // Called for both Forge hand events: advance the shared spring and draw both arms only once.
    // The other event can be swallowed only while both arms are empty.
    static boolean render(LocalPlayer p,RenderHandEvent e,R6Pose target,boolean combat){
        if(owner!=p || primary!=p.getMainArm()){reset();owner=p;primary=p.getMainArm();}
        var mc=Minecraft.getInstance();
        if(!mc.options.getCameraType().isFirstPerson() || mc.getCameraEntity()!=p || p.isUsingItem()
                || !p.isAlive() || p.isSpectator() || p.isInvisible() || p.isSleeping()
                || !p.getMainHandItem().isEmpty() || !p.getOffhandItem().isEmpty()){
            reset();return false;
        }
        float partial=e.getPartialTick();
        var rest=idle(p);
        // Use exactly the physical claw transition, also when beginning from a vanilla idle.
        // A reversed switch retains its phase; no restarted hand clip or nail snapping.
        float deployPhase=FangClaws.transitionPhase(p,partial);
        boolean revealing=!combat && !FeralDowned.isDown(p) && deployPhase>0 && deployPhase<1;
        // Retracted claws do not own an ordinary vanilla punch. Otherwise a lingering
        // camera spring may briefly suppress that non-Fang action after sheathing.
        if(!combat && !FangCombat.canSlash(p) && p.swinging){
            reset();return false;
        }
        // Once the actual nail mesh is fully retracted no authored gait is allowed
        // to keep the empty-hand pass alive. Finish any existing reveal/retract tail
        // continuously toward native rest, then release the pass to vanilla.
        if(!combat && FangClaws.presence(p,partial)<=0)target=null;
        if(revealing)target=transition(target==null?rest:target,primary==HumanoidArm.RIGHT,deployPhase);
        if(target==null && !SPRING.isInitialized())return false;
        if(e.getHand()!=InteractionHand.MAIN_HAND)return true;
        if(!SPRING.isInitialized())SPRING.snap(rest);
        var goal=target==null?rest:target;
        var profile=target==null?R6PoseSpring.Profile.SILKY_ELASTIC:
                (combat||revealing)?R6PoseSpring.Profile.CRISP_COMBAT:R6PoseSpring.Profile.CRITICALLY_DAMPED;
        var pose=mc.isPaused()?SPRING.currentPose():SPRING.stepFrame(goal,System.nanoTime(),profile);
        if(target==null && SPRING.isSettled(rest,.025,.01)){reset();return false;}
        for(var side:HumanoidArm.values()){
            var wrist=pose.get(side==HumanoidArm.RIGHT?RIGHT_UPPER_ARM:LEFT_UPPER_ARM);
            if(side!=p.getMainArm() && wrist.ty()<=-10.9)continue;
            draw(e,side,wrist);
        }
        return true;
    }
    private static void draw(RenderHandEvent event,HumanoidArm arm,R6Transform wrist){
        var stack=event.getPoseStack();
        int side=arm==HumanoidArm.RIGHT?1:-1;
        // Vanilla empty-arm wrist in camera space. Rotate about the hand, never the camera.
        var rotation=new Quaternionf((float)wrist.qx(),(float)wrist.qy(),(float)wrist.qz(),(float)wrist.qw());
        stack.pushPose();
        try{
            stack.translate(side*.694+wrist.tx()/16,-.538+wrist.ty()/16,-1.036+wrist.tz()/16);
            stack.mulPose(rotation);
            stack.translate(-side*.694,.538,1.036);
            ((VanillaHandInvoker)Minecraft.getInstance().getEntityRenderDispatcher().getItemInHandRenderer())
                .xgeneration$renderPlayerArm(stack,event.getMultiBufferSource(),event.getPackedLight(),
                        event.getEquipProgress(),0,arm);
        }finally{stack.popPose();}
    }
}
