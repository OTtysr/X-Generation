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
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.client.event.RenderPlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
final class FeralCombatClient {
    private static final Map<Player,Integer> POUNCES=new WeakHashMap<>();
    private static boolean useLatched;

    static void reset(){POUNCES.clear();useLatched=false;}

    static void pounce(int id){
        var level=Minecraft.getInstance().level;
        if(level!=null && level.getEntity(id) instanceof Player p)POUNCES.put(p,p.tickCount);
    }

    static float pounceFrame(Player p,float partial){
        var start=POUNCES.get(p);
        return start==null?-1:Mth.clamp((p.tickCount-start+partial)/12f,0,1);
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
        if(e.getHand()==InteractionHand.MAIN_HAND)FeralPounce.request();
    }

    static float followThrough(float attack){
        if(attack<=.16f || attack>=.99f)return 0;
        return Mth.sin(Mth.PI*(attack-.16f)/.83f);
    }

    private static float reach(float frame){
        if(frame<0 || frame>=1)return 0;
        return (float)Math.pow(Mth.sin(frame*Mth.PI),.65);
    }

    private static final HumanoidModel.ArmPose CLAW_SWING=HumanoidModel.ArmPose.create("XGENERATION_CLAW_SWING",false,
        (model,entity,hand)->{
            if(!(entity instanceof Player p) || hand==p.getMainArm())return;
            float follow=followThrough(model.attackTime);
            var arm=hand==HumanoidArm.RIGHT?model.rightArm:model.leftArm;
            float sign=hand==HumanoidArm.RIGHT?1:-1;
            arm.xRot-=1.52f*follow;
            arm.yRot-=sign*.56f*follow;
            arm.zRot+=sign*.30f*follow;
        });

    private static final HumanoidModel.ArmPose CLAW_POUNCE=HumanoidModel.ArmPose.create("XGENERATION_CLAW_POUNCE",false,
        (model,entity,hand)->{
            if(!(entity instanceof Player p))return;
            var arm=hand==HumanoidArm.RIGHT?model.rightArm:model.leftArm;
            float sign=hand==HumanoidArm.RIGHT?1:-1;
            float frame=pounceFrame(p,Minecraft.getInstance().getFrameTime());
            float push=reach(frame);
            arm.xRot=Mth.lerp(push,arm.xRot,-1.94f+frame*.39f);
            arm.yRot=Mth.lerp(push,arm.yRot,-sign*.22f);
            arm.zRot=Mth.lerp(push,arm.zRot,sign*.33f);
            var leg=hand==HumanoidArm.RIGHT?model.rightLeg:model.leftLeg;
            leg.xRot=Mth.lerp(push,leg.xRot,hand==p.getMainArm()?-.64f:.46f);
            if(hand==HumanoidArm.RIGHT)model.body.xRot+=.31f*push;
        });

    static void thirdPerson(RenderPlayerEvent.Pre event){
        var p=event.getEntity();
        if(!FeralAbility.clawsOut(p) || !p.getOffhandItem().isEmpty() || p.isUsingItem())return;
        var model=event.getRenderer().getModel();
        float leap=pounceFrame(p,event.getPartialTick());
        if(leap>=0 && leap<1)model.leftArmPose=model.rightArmPose=CLAW_POUNCE;
        else if(p.getAttackAnim(event.getPartialTick())>0){
            if(p.getMainArm()==HumanoidArm.RIGHT)model.leftArmPose=CLAW_SWING;
            else model.rightArmPose=CLAW_SWING;
        }
    }

    @SubscribeEvent
    public static void firstPerson(RenderHandEvent event){
        var mc=Minecraft.getInstance();
        var p=mc.player;
        if(p==null || p.isInvisible() || p.isUsingItem() || !event.getItemStack().isEmpty()
                || !FeralAbility.clawsOut(p) || !p.getOffhandItem().isEmpty())return;
        boolean main=event.getHand()==InteractionHand.MAIN_HAND;
        float frame=pounceFrame(p,event.getPartialTick());
        float dive=reach(frame);
        float follow=dive>.01f?0:followThrough(p.getAttackAnim(event.getPartialTick()));
        if(main ? dive<=.01f : Math.max(dive,follow)<=.025f)return;
        if(!(mc.getEntityRenderDispatcher().getRenderer(p) instanceof PlayerRenderer renderer))return;
        var arm=main?p.getMainArm():p.getMainArm().getOpposite();
        renderArm(renderer,p,event,arm,follow,dive);
        event.setCanceled(true);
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
        pose.translate(side*-1,3.6,3.5);
        pose.mulPose(Axis.ZP.rotationDegrees(side*120));
        pose.mulPose(Axis.XP.rotationDegrees(200));
        pose.mulPose(Axis.YP.rotationDegrees(side*-135));
        pose.translate(side*5.6,0,0);
        if(arm==HumanoidArm.RIGHT)renderer.renderRightHand(pose,event.getMultiBufferSource(),event.getPackedLight(),p);
        else renderer.renderLeftHand(pose,event.getMultiBufferSource(),event.getPackedLight(),p);
        pose.popPose();
    }
}
