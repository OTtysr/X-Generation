package dev.xgeneration.feral;

import com.mojang.math.Axis;
import dev.xgeneration.XGeneration;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.HitResult;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.client.event.RenderPlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class FeralCombatClient {
    private record PouncePose(int start,float pitch) {}
    private static final Map<Player,PouncePose> POUNCES=new WeakHashMap<>();
    private static final Map<Player,Integer> SPINS=new WeakHashMap<>();
    private static final java.util.Set<java.util.UUID> SPIN_POSES=new java.util.HashSet<>();
    private record BasicSwing(HumanoidArm arm,int began,boolean running) {}
    private static final Map<Player,BasicSwing> BASIC_SWINGS=new WeakHashMap<>();
    private static boolean useLatched;

    static void reset(){POUNCES.clear();SPINS.clear();SPIN_POSES.clear();BASIC_SWINGS.clear();useLatched=false;}

    static void pounce(int id,float pitch){
        var level=Minecraft.getInstance().level;
        if(level!=null && level.getEntity(id) instanceof Player p)POUNCES.put(p,new PouncePose(p.tickCount,pitch));
    }

    static void spin(int id){
        var level=Minecraft.getInstance().level;
        if(level!=null && level.getEntity(id) instanceof Player p)SPINS.put(p,p.tickCount);
    }

    private static float spinFrame(Player p,float partial){
        var start=SPINS.get(p);
        return start==null?-1:Mth.clamp((p.tickCount-start+partial)/FeralSpin.DURATION,0,1);
    }

    static void endThirdPerson(RenderPlayerEvent.Post event){
        if(SPIN_POSES.remove(event.getEntity().getUUID()))event.getPoseStack().popPose();
    }

    static float pounceFrame(Player p,float partial){
        var start=POUNCES.get(p);
        return start==null?-1:Mth.clamp((p.tickCount-start.start+partial)/14f,0,1);
    }

    static int pounceWallToken(Player p){
        var pose=POUNCES.get(p);
        return pose!=null && p.tickCount-pose.start<=FeralPounce.WINDOW+2?pose.start:Integer.MIN_VALUE;
    }

    static void tick(Minecraft mc){
        if(!mc.options.keyUse.isDown())useLatched=false;
    }

    static void interact(InputEvent.InteractionKeyMappingTriggered e,Player p,boolean grip){
        if(p==null || !e.isUseItem())return;
        // Keep repeated right-clicks from firing again until the player releases the button.
        if(useLatched){
            e.setCanceled(true);
            e.setSwingHand(false);
            return;
        }
        if(grip || !p.isShiftKeyDown() || !FeralPounce.eligible(p))return;
        useLatched=true;
        e.setCanceled(true);
        e.setSwingHand(false);
        if(e.getHand()==InteractionHand.MAIN_HAND)FeralPounce.request(p.getYRot(),p.getXRot());
    }

    private static float reach(float frame){
        if(frame<0 || frame>=1)return 0;
        return (float)Math.pow(Mth.sin(frame*Mth.PI),.65);
    }

    static void basicSwing(Player p,boolean right,boolean running){
        BASIC_SWINGS.put(p,new BasicSwing(right?HumanoidArm.RIGHT:HumanoidArm.LEFT,p.tickCount,running));
    }

    static HumanoidArm basicArm(Player player,float partial){
        return basicProgress(player,partial)<0?null:BASIC_SWINGS.get(player).arm;
    }

    private static float basicProgress(Player player,float partial){
        var swing=BASIC_SWINGS.get(player);
        if(swing==null)return -1;
        float age=player.tickCount-swing.began+partial;
        int duration=swing.running?WolverineRunningAnimation.ticks(swing.arm):WolverineRunningAnimation.basicTicks(swing.arm);
        return age>=duration?-1:Mth.clamp(age/duration,0,1);
    }

    static HumanoidArm firstPersonClawArm(Player player,float partial){
        var swing=BASIC_SWINGS.get(player);
        if(swing==null)return null;
        float age=player.tickCount-swing.began+partial;
        // The native swing progress drives the viewmodel, not a third-person .bbmodel duration.
        return age>=0 && age<8 ? swing.arm : null;
    }

    private static boolean localAirOrEntityAttack(Player p){
        var mc=Minecraft.getInstance();
        return p==mc.player && p.swinging &&
            (mc.hitResult==null || mc.hitResult.getType()!=HitResult.Type.BLOCK);
    }

    public static boolean poseAlternateClaw(HumanoidModel<?> model,LivingEntity entity,float partial){
        if(!(entity instanceof Player p) || !FeralAbility.clawsOut(p) || !p.getOffhandItem().isEmpty()
            || p.isUsingItem() || FeralClimb.mode(p)!=0)return false;
        if(reach(spinFrame(p,partial))>0 || reach(pounceFrame(p,partial))>0)return false;

        float frame=basicProgress(p,partial);
        if(frame<0)return localAirOrEntityAttack(p);
        var arm=basicArm(p,partial);
        var part=arm==HumanoidArm.RIGHT?model.rightArm:model.leftArm;
        if(runningSwing(p,partial)){
            poseRunningDiagonalArm(part,arm,frame);
            return true;
        }
        float side=arm==HumanoidArm.RIGHT?1:-1;
        float push=reach(frame);
        var keyed=WolverineRunningAnimation.basicSample(arm,frame);
        if(keyed!=null){
            part.xRot+=keyed.x();
            part.yRot+=keyed.y();
            part.zRot+=keyed.z();
            return true;
        }
        part.xRot-=(1.82f+.39f*frame)*push;
        part.yRot-=side*push*(.35f+.68f*frame);
        part.zRot+=side*.52f*push;
        // Do not run the vanilla main-hand swing on top of the selected arm.
        return true;
    }

    private static float crossCut(float frame){
        float t=Mth.clamp((frame-.11f)/.55f,0,1);
        return t*t*(3-2*t);
    }

    private static float crossWeight(float frame){
        return Mth.clamp(frame/.14f,0,1)*Mth.clamp((1-frame)/.23f,0,1);
    }

    private static void poseRunningDiagonalArm(net.minecraft.client.model.geom.ModelPart part,HumanoidArm arm,float frame){
        var keyed=WolverineRunningAnimation.sample(arm,frame);
        if(keyed!=null){
            float weight=crossWeight(frame);
            part.xRot=Mth.lerp(weight,part.xRot,keyed.x());
            part.yRot=Mth.lerp(weight,part.yRot,keyed.y());
            part.zRot=Mth.lerp(weight,part.zRot,keyed.z());
            return;
        }
        int side=arm==HumanoidArm.RIGHT?-1:1;
        float cut=crossCut(frame), weight=crossWeight(frame);
        // Endpoint travels inward and down in front of the chest, never over the head.
        float dx=side*Mth.lerp(cut,2.85f,-8.65f);
        float dy=Mth.lerp(cut,1.55f,6.35f)+(side==1?.43f:0);
        float dz=-8.2f-1.55f*reach(frame);
        part.xRot=Mth.lerp(weight,part.xRot,(float)Math.atan2(dz,Math.hypot(dx,dy)));
        part.yRot=Mth.lerp(weight,part.yRot,0);
        part.zRot=Mth.lerp(weight,part.zRot,(float)Math.atan2(-dx,dy));
    }

    static boolean runningSwing(Player player,float partial){
        return basicProgress(player,partial)>=0 && BASIC_SWINGS.get(player).running;
    }

    public static UpperBodyOffsets poseRunningClawLean(HumanoidModel<?> model,LivingEntity entity,float partial){
        if(!(entity instanceof Player p) || !runningSwing(p,partial) || !FeralAbility.clawsOut(p)
            || !p.getOffhandItem().isEmpty() || p.isUsingItem() || p.isCrouching() || FeralClimb.mode(p)!=0
            || reach(spinFrame(p,partial))>0 || reach(pounceFrame(p,partial))>0)return null;
        float push=reach(basicProgress(p,partial));
        if(push<=0)return null;

        // This is an upper-body pose around the waist. Pitching the torso in place around
        // its shoulder pivot moves its lower edge away from the hips while the legs run.
        float bend=.15f*push;
        float hipY=model.body.y+12*Mth.cos(model.body.xRot);
        float hipZ=model.body.z+12*Mth.sin(model.body.xRot);
        var offsets=new UpperBodyOffsets(model,bend,hipY,hipZ);
        model.body.xRot+=bend;
        model.head.xRot+=.05f*push;
        model.hat.copyFrom(model.head);
        return offsets;
    }

    static UpperBodyOffsets pivotTorso(HumanoidModel<?> model,float pitch,float yaw,float roll){
        var torso=model.body;
        var current=new org.joml.Quaternionf().rotationZYX(torso.zRot,torso.yRot,torso.xRot);
        var hip=current.transform(new org.joml.Vector3f(0,12,0)).add(torso.x,torso.y,torso.z);
        torso.xRot+=pitch;
        torso.yRot+=yaw;
        torso.zRot+=roll;
        var delta=new org.joml.Quaternionf().rotationZYX(torso.zRot,torso.yRot,torso.xRot).mul(current.invert());
        return new UpperBodyOffsets(model,delta,hip.x,hip.y,hip.z);
    }

    public static final class UpperBodyOffsets {
        private final net.minecraft.client.model.geom.ModelPart[] parts;
        private final org.joml.Vector3f[] previous,applied;

        UpperBodyOffsets(HumanoidModel<?> model,float bend,float hipY,float hipZ){
            this(model,new org.joml.Quaternionf().rotationX(bend),model.body.x,hipY,hipZ);
        }

        UpperBodyOffsets(HumanoidModel<?> model,org.joml.Quaternionf delta,float hipX,float hipY,float hipZ){
            parts=new net.minecraft.client.model.geom.ModelPart[]{model.body,model.head,model.leftArm,model.rightArm,model.hat};
            previous=new org.joml.Vector3f[parts.length];applied=new org.joml.Vector3f[parts.length];
            for(int i=0;i<parts.length;i++){
                var part=parts[i];
                previous[i]=new org.joml.Vector3f(part.x,part.y,part.z);
                var result=delta.transform(new org.joml.Vector3f(part.x-hipX,part.y-hipY,part.z-hipZ))
                    .add(hipX,hipY,hipZ);
                applied[i]=result;
                part.setPos(result.x,result.y,result.z);
            }
        }

        public void restore(){
            for(int i=0;i<parts.length;i++){
                var part=parts[i];
                // Don't overwrite a position set by a different model hook after our render.
                if(part.x==applied[i].x)part.x=previous[i].x;
                if(part.y==applied[i].y)part.y=previous[i].y;
                if(part.z==applied[i].z)part.z=previous[i].z;
            }
        }
    }

    private static final HumanoidModel.ArmPose CLAW_POUNCE=HumanoidModel.ArmPose.create("XGENERATION_CLAW_POUNCE",false,
        FeralCombatClient::blendPounceArm);

    static void blendPounceArm(HumanoidModel<?> model,LivingEntity entity,HumanoidArm hand){
            if(!(entity instanceof Player p))return;
            var arm=hand==HumanoidArm.RIGHT?model.rightArm:model.leftArm;
            float sign=hand==HumanoidArm.RIGHT?1:-1;
            float frame=pounceFrame(p,Minecraft.getInstance().getFrameTime());
            float push=reach(frame);
            var pose=POUNCES.get(p);
            float pitch=pose==null?0:pose.pitch;
            float aim=Mth.clamp(pitch/90f,-1f,1f);
            arm.xRot=Mth.lerp(push,arm.xRot,-1.94f+frame*.39f+aim*.87f);
            arm.yRot=Mth.lerp(push,arm.yRot,-sign*.22f);
            arm.zRot=Mth.lerp(push,arm.zRot,sign*.33f);
            var leg=hand==HumanoidArm.RIGHT?model.rightLeg:model.leftLeg;
            leg.xRot=Mth.lerp(push,leg.xRot,hand==p.getMainArm()?-.64f:.46f);
            if(hand==HumanoidArm.RIGHT)model.body.xRot+=(.31f+.22f*aim)*push;
    }

    private static final HumanoidModel.ArmPose CLAW_SPIN=HumanoidModel.ArmPose.create("XGENERATION_CLAW_SPIN",false,
        (model,entity,hand)->{
            if(!(entity instanceof Player p))return;
            var arm=hand==HumanoidArm.RIGHT?model.rightArm:model.leftArm;
            float sign=hand==HumanoidArm.RIGHT?1:-1;
            float frame=spinFrame(p,Minecraft.getInstance().getFrameTime());
            float openness=reach(frame);
            boolean lead=hand==p.getMainArm();
            arm.xRot=Mth.lerp(openness,arm.xRot,lead?-1.02f:-.69f);
            arm.yRot=Mth.lerp(openness,arm.yRot,-sign*(lead?.31f:.49f));
            arm.zRot=Mth.lerp(openness,arm.zRot,sign*(lead?1.24f:1.01f));
            if(hand==HumanoidArm.RIGHT)model.body.xRot+=.15f*openness;
        });

    static void thirdPerson(RenderPlayerEvent.Pre event){
        var p=event.getEntity();
        if(!FeralAbility.clawsOut(p) || !p.getOffhandItem().isEmpty() || p.isUsingItem())return;
        var model=event.getRenderer().getModel();
        float spin=spinFrame(p,event.getPartialTick());
        if(spin>=0 && spin<1){
            var stack=event.getPoseStack();
            stack.pushPose();
            SPIN_POSES.add(p.getUUID());
            float angle=FeralSpin.spinDegrees(spin);
            stack.mulPose(Axis.YP.rotationDegrees(angle));
            model.leftArmPose=model.rightArmPose=CLAW_SPIN;
            return;
        }
        float leap=pounceFrame(p,event.getPartialTick());
        if(leap>=0 && leap<1)model.leftArmPose=model.rightArmPose=CLAW_POUNCE;
    }

    @SubscribeEvent
    public static void firstPerson(RenderHandEvent event){
        var mc=Minecraft.getInstance();
        var p=mc.player;
        if(p==null || p.isInvisible() || p.isUsingItem() || !event.getItemStack().isEmpty()
                || !FeralAbility.clawsOut(p) || !p.getOffhandItem().isEmpty())return;
        boolean main=event.getHand()==InteractionHand.MAIN_HAND;
        float frame=pounceFrame(p,event.getPartialTick());
        float spin=spinFrame(p,event.getPartialTick());
        float sweep=reach(spin);
        float dive=reach(frame);
        if(sweep>.01f){
            if(!(mc.getEntityRenderDispatcher().getRenderer(p) instanceof PlayerRenderer renderer))return;
            var arm=main?p.getMainArm():p.getMainArm().getOpposite();
            float follow=sweep*(.72f+.28f*Mth.sin((spin*FeralSpin.TURNS+(main?0:.5f))*Mth.TWO_PI));
            renderArm(renderer,p,event,arm,main?follow:follow*.76f,(main?.31f:.16f)*sweep);
            event.setCanceled(true);
            return;
        }
        if(dive<=.01f){
            var arm=firstPersonClawArm(p,event.getPartialTick());
            float progress=event.getSwingProgress();
            if(arm==null || progress<=0)return;
            if(main)renderFirstPersonThrust(mc,event,arm,progress);
            event.setCanceled(true);
            return;
        }
        if(!(mc.getEntityRenderDispatcher().getRenderer(p) instanceof PlayerRenderer renderer))return;
        var arm=main?p.getMainArm():p.getMainArm().getOpposite();
        renderArm(renderer,p,event,arm,0,dive);
        event.setCanceled(true);
    }

    static float firstPersonThrust(float swing){
        // Fast extension, with a slightly longer recoil into the vanilla idle pose.
        float t=Mth.clamp(swing<.34f?swing/.34f:(1-swing)/.66f,0,1);
        return t*t*(3-2*t);
    }

    private static void renderFirstPersonThrust(Minecraft mc,RenderHandEvent event,HumanoidArm arm,float frame){
        var renderer=(dev.xgeneration.mixin.VanillaHandInvoker)mc.getEntityRenderDispatcher().getItemInHandRenderer();
        float extension=firstPersonThrust(frame);
        int side=arm==HumanoidArm.RIGHT?1:-1;
        var pose=event.getPoseStack();
        pose.pushPose();
        try{
            pose.translate(-side*.31f*extension,.07f*extension,-.57f*extension);
            // Move the wrist forward along depth. Tilt the claws around the wrist, not around the camera.
            pose.translate(side*.65f,-.60f,-.78f);
            pose.mulPose(Axis.XP.rotationDegrees(-38f*extension));
            pose.translate(-side*.65f,.60f,.78f);
            renderer.xgeneration$renderPlayerArm(pose,event.getMultiBufferSource(),event.getPackedLight(),
                event.getEquipProgress(),0,arm);
        }finally{
            pose.popPose();
        }
    }

    private static void renderArm(PlayerRenderer renderer,AbstractClientPlayer p,RenderHandEvent event,
            HumanoidArm arm,float follow,float dive) {
        var pose=event.getPoseStack();
        int side=arm==HumanoidArm.RIGHT?1:-1;
        float drive=Math.max(follow*.9f,dive);
        // Vanilla empty-hand anchor plus a mirrored raise and diagonal slash.
        pose.pushPose();
        pose.translate(side*(.64f-.28f*drive-.11f*follow),-.60f-.50f*(1-drive)+.25f*follow-event.getEquipProgress()*.3f,-.72f-.18f*dive);
        pose.mulPose(Axis.YP.rotationDegrees(side*(45+57*follow-20*dive)));
        pose.mulPose(Axis.ZP.rotationDegrees(side*(-19*follow+7*dive)));
        drawAnchoredHand(renderer,p,event,arm,side);
        pose.popPose();
    }

    private static void drawAnchoredHand(PlayerRenderer renderer,AbstractClientPlayer p,RenderHandEvent event,
            HumanoidArm arm,int side){
        var pose=event.getPoseStack();
        pose.translate(side*-1,3.6,3.5);
        pose.mulPose(Axis.ZP.rotationDegrees(side*120));
        pose.mulPose(Axis.XP.rotationDegrees(200));
        pose.mulPose(Axis.YP.rotationDegrees(side*-135));
        pose.translate(side*5.6,0,0);
        if(arm==HumanoidArm.RIGHT)renderer.renderRightHand(pose,event.getMultiBufferSource(),event.getPackedLight(),p);
        else renderer.renderLeftHand(pose,event.getMultiBufferSource(),event.getPackedLight(),p);
    }
}
