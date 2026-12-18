package dev.xgeneration.colossus;

import com.mojang.math.Axis;
import dev.xgeneration.HudEnergyAnchor;
import dev.xgeneration.XGeneration;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.PalladiumConfig;
import net.threetag.palladium.client.screen.AbilityBarRenderer;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class ColossusClient {
    private static final Map<Integer,Motion> MOTIONS=new HashMap<>();
    private static final Map<Integer,Long> GUARDS=new HashMap<>();
    private static final Map<Integer,Charge> CHARGES=new HashMap<>();
    private static final Map<Integer,Shake> SHAKE=new HashMap<>();
    private record Charge(long start,long end){}
    private record Shake(long at,float strength,boolean charge){}
    private record Motion(long start,long impact){}
    private static ClientLevel level;
    private static int energy=-1;
    private static float displayed=-1;
    private static boolean held;
    private ColossusClient(){}

    @SubscribeEvent public static void logout(net.minecraftforge.client.event.ClientPlayerNetworkEvent.LoggingOut e){
        ColossusSkin.clear();MOTIONS.clear();GUARDS.clear();CHARGES.clear();SHAKE.clear();level=null;energy=-1;displayed=-1;held=false;
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e){
        if(e.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();
        var world=mc.level;
        if(world!=level){MOTIONS.clear();GUARDS.clear();CHARGES.clear();SHAKE.clear();level=world;held=false;if(world==null){energy=-1;displayed=-1;}}
        if(!mc.options.keyUse.isDown())held=false;
        if(world!=null){
            long now=world.getGameTime();
            MOTIONS.values().removeIf(m->now-m.start()>24);
            GUARDS.values().removeIf(start->now-start>=Colossus.GUARD_TICKS);
            CHARGES.values().removeIf(m->now-m.start()>=14);
            SHAKE.values().removeIf(m->now-m.at()>8);
            for(var p:world.players())Colossus.refresh(p);
        }
        if(energy>=0)displayed=displayed<0?energy:Mth.approach(displayed,energy,8);
    }

    @SubscribeEvent public static void input(InputEvent.InteractionKeyMappingTriggered e){
        var mc=Minecraft.getInstance();
        var p=mc.player;
        if(!e.isUseItem()||p==null||mc.screen!=null||!Colossus.steel(p)||!p.isShiftKeyDown()
                ||!p.getMainHandItem().isEmpty()||p.isSpectator()||p.isPassenger()||p.isInWaterOrBubble()
                ||p.onClimbable()||p.getAbilities().flying||(!p.onGround()&&!held))return;
        e.setCanceled(true);e.setSwingHand(false);
        if(e.getHand()==InteractionHand.MAIN_HAND&&!held){
            held=true;
            ColossusCombatNetwork.requestPunch();
        }
    }

    static void syncEnergy(int value){energy=value;}
    public static int syncedEnergy(){return energy;}

    @SubscribeEvent public static void overlay(RenderGuiOverlayEvent.Post e){
        if(e.getOverlay()!=VanillaGuiOverlay.HOTBAR.type()||displayed<0)return;
        var mc=Minecraft.getInstance();
        if(mc.player==null||mc.player.isSpectator()||mc.options.hideGui||mc.screen!=null||!Colossus.powered(mc.player))return;
        var pos=PalladiumConfig.Client.ABILITY_BAR_POSITION.get();
        if(pos==AbilityBarRenderer.Position.HIDDEN)return;
        boolean left=pos==AbilityBarRenderer.Position.BOTTOM_LEFT||pos==AbilityBarRenderer.Position.TOP_LEFT;
        boolean top=pos==AbilityBarRenderer.Position.TOP_LEFT||pos==AbilityBarRenderer.Position.TOP_RIGHT;
        int sw=e.getWindow().getGuiScaledWidth(),sh=e.getWindow().getGuiScaledHeight();
        int h=Math.min(77,sh-52),w=6,y=top?30:sh-29-h;
        if(h<10)return;
        int x=left?27:HudEnergyAnchor.rightX(sw,sh,y-1,h+2,w+2,sw-34)+1;
        var g=e.getGuiGraphics();
        g.fill(x-1,y-1,x+w+1,y+h+1,0xD0667487);
        g.fill(x,y,x+w,y+h,0xE01B2330);
        int size=Mth.clamp(Math.round(h*displayed/Colossus.ENERGY_CAP),0,h);
        if(size>0){
            int head=y+h-size;
            g.fillGradient(x,head,x+w,y+h,0xFFCDF5FF,0xFF4581A8);
            g.fill(x,head,x+w,head+1,0xFFE7FBFF);
        }
        var label=Component.literal(energy+"%");
        int tx=left?x+9:x-3-mc.font.width(label);
        g.drawString(mc.font,label,tx,y+h-9,0xFFCFE6F5,true);
    }

    static void combatPose(ColossusCombatNetwork.Pose msg){
        var world=Minecraft.getInstance().level;
        if(world==null||!world.dimension().location().equals(msg.dimension()))return;
        if(world!=level){MOTIONS.clear();GUARDS.clear();CHARGES.clear();SHAKE.clear();level=world;}
        long time=Math.min(world.getGameTime(),Math.max(msg.time(),world.getGameTime()-2));
        if(msg.phase()==ColossusCombatNetwork.GUARD_START){GUARDS.put(msg.entityId(),time);return;}
        if(msg.phase()==ColossusCombatNetwork.GUARD_END){GUARDS.remove(msg.entityId());return;}
        if(msg.phase()==ColossusCombatNetwork.CHARGE_START){CHARGES.put(msg.entityId(),new Charge(time,-1));return;}
        if(msg.phase()==ColossusCombatNetwork.CHARGE_END){
            var c=CHARGES.get(msg.entityId());if(c!=null)CHARGES.put(msg.entityId(),new Charge(c.start(),time));return;
        }
        if(msg.phase()==ColossusCombatNetwork.CHARGE_HIT){
            var p=Minecraft.getInstance().player;
            if(p!=null&&p.getId()==msg.entityId())SHAKE.put(p.getId(),new Shake(time,.47f,true));
            return;
        }
        if(msg.phase()==0){MOTIONS.put(msg.entityId(),new Motion(time,-1));return;}
        if(msg.phase()==2){MOTIONS.remove(msg.entityId());return;}
        var m=MOTIONS.get(msg.entityId());
        MOTIONS.put(msg.entityId(),new Motion(m==null?time-7:m.start(),time));
    }
    private static float poseTime(Player p,float partial){
        if(p.level()!=level||!Colossus.steel(p))return -1;
        var m=MOTIONS.get(p.getId());
        if(m==null)return -1;
        float now=p.level().getGameTime()+partial-m.start();
        if(m.impact()>=0){
            float impact=p.level().getGameTime()+partial-m.impact();
            return 7.9f+Math.max(0,impact-1.4f);
        }
        return now;
    }
    private static float ease(float t){t=Mth.clamp(t,0,1);return t*t*(3-2*t);}
    private static float load(float t){return ease(t/4f)*(1-ease((t-5.4f)/1.9f));}
    private static float throwArm(float t){return ease((t-5.2f)/2.1f)*(1-ease((t-8.5f)/6.0f));}
    private static float weight(float t){return ease(t/1.4f)*(1-ease((t-10.5f)/5.0f));}

    public static void animatePunch(PlayerModel<?> m,Player p){
        float t=poseTime(p,Minecraft.getInstance().getFrameTime());
        if(t<0||t>=15.5f)return;
        float wind=load(t),drive=throwArm(t),blend=weight(t);
        boolean right=p.getMainArm()==HumanoidArm.RIGHT;
        float side=right?1:-1;
        var punch=right?m.rightArm:m.leftArm;
        var guard=right?m.leftArm:m.rightArm;
        var rear=right?m.rightLeg:m.leftLeg;
        var lead=right?m.leftLeg:m.rightLeg;
        punch.xRot=Mth.lerp(blend,punch.xRot,.52f*wind-1.75f*drive);
        punch.yRot=Mth.lerp(blend,punch.yRot,side*(-.30f*wind+.15f*drive));
        punch.zRot+=side*(.22f*wind+.10f*drive);
        guard.xRot=Mth.lerp(blend,guard.xRot,-.86f*wind-.34f*drive);
        guard.zRot-=side*(.12f*wind+.18f*drive);
        rear.xRot=Mth.lerp(blend,rear.xRot,.78f*wind+.48f*drive);
        lead.xRot=Mth.lerp(blend,lead.xRot,-1.08f*wind-.41f*drive);
        m.body.yRot+=side*(.39f*wind-.35f*drive);
        m.body.xRot+=.26f*drive-.12f*wind;
        m.head.xRot-=.13f*drive;
        m.hat.copyFrom(m.head);m.jacket.copyFrom(m.body);
        m.rightSleeve.copyFrom(m.rightArm);m.leftSleeve.copyFrom(m.leftArm);
        m.rightPants.copyFrom(m.rightLeg);m.leftPants.copyFrom(m.leftLeg);
    }


    public static float guardAmount(Player p,float partial){
        if(p.level()!=level||!Colossus.steel(p))return 0;
        Long at=GUARDS.get(p.getId());
        if(at==null)return 0;
        float age=p.level().getGameTime()-at+partial;
        return ease(age/4f)*ease((Colossus.GUARD_TICKS-age)/6f);
    }
    private static boolean animatingAnotherMove(Player p,float partial){
        float punch=poseTime(p,partial),stomp=ColossusStompPose.elapsed(p,partial);
        return punch>=0&&punch<15.5f||stomp>=0&&stomp<18||chargeAmount(p,partial)>.04f;
    }
    public static void animateGuard(PlayerModel<?> m,Player p){
        float partial=Minecraft.getInstance().getFrameTime();
        float amount=guardAmount(p,partial);
        if(amount<=0||p.isVisuallySwimming()||p.isFallFlying()||p.isUsingItem()||animatingAnotherMove(p,partial))return;
        // Shoulders forward, chin tucked, forearms crossed with one slightly higher.
        m.body.xRot+=.19f*amount;
        m.head.xRot+=.12f*amount;
        m.rightArm.xRot=Mth.lerp(amount,m.rightArm.xRot,-1.48f);
        m.leftArm.xRot=Mth.lerp(amount,m.leftArm.xRot,-1.70f);
        m.rightArm.yRot=Mth.lerp(amount,m.rightArm.yRot,-.76f);
        m.leftArm.yRot=Mth.lerp(amount,m.leftArm.yRot,.74f);
        m.rightArm.zRot=Mth.lerp(amount,m.rightArm.zRot,-.11f);
        m.leftArm.zRot=Mth.lerp(amount,m.leftArm.zRot,.10f);
        m.hat.copyFrom(m.head);m.jacket.copyFrom(m.body);
        m.rightSleeve.copyFrom(m.rightArm);m.leftSleeve.copyFrom(m.leftArm);
    }
    private static void firstPersonGuard(RenderHandEvent e,Minecraft mc,float amount){
        var stack=e.getPoseStack();
        var renderer=(dev.xgeneration.mixin.VanillaHandInvoker)mc.getEntityRenderDispatcher().getItemInHandRenderer();
        e.setCanceled(true);
        for(var arm:HumanoidArm.values()){
            int side=arm==HumanoidArm.RIGHT?1:-1;
            stack.pushPose();
            try{
                stack.translate(-side*.26f*amount,(side==1?.14f:.23f)*amount,-.16f*amount);
                stack.translate(side*.64,-.60,-.76);
                stack.mulPose(Axis.XP.rotationDegrees(-24f*amount));
                stack.mulPose(Axis.YP.rotationDegrees(side*25f*amount));
                stack.mulPose(Axis.ZP.rotationDegrees(side*16f*amount));
                stack.translate(-side*.64,.60,.76);
                renderer.xgeneration$renderPlayerArm(stack,e.getMultiBufferSource(),e.getPackedLight(),e.getEquipProgress(),0,arm);
            }finally{stack.popPose();}
        }
    }
    @SubscribeEvent public static void hand(RenderHandEvent e){
        var mc=Minecraft.getInstance();
        var p=mc.player;
        if(p==null||e.getHand()!=InteractionHand.MAIN_HAND||!e.getItemStack().isEmpty()||e.isCanceled())return;
        float t=poseTime(p,e.getPartialTick());
        if(t<0||t>=15.5f){
            float guard=guardAmount(p,e.getPartialTick());
            if(guard>.02f&&p.getOffhandItem().isEmpty()&&!p.isUsingItem()&&!animatingAnotherMove(p,e.getPartialTick()))
                firstPersonGuard(e,mc,guard);
            return;
        }
        var stack=e.getPoseStack();
        float wind=load(t),drive=throwArm(t);
        int side=p.getMainArm()==HumanoidArm.RIGHT?1:-1;
        e.setCanceled(true);
        stack.pushPose();
        try{
            stack.translate(side*(.09f*wind-.36f*drive),-.15f*wind+.18f*drive,.18f*wind-.64f*drive);
            stack.translate(side*.66,-.62,-.77);
            stack.mulPose(Axis.XP.rotationDegrees(13*wind-27*drive));
            stack.mulPose(Axis.YP.rotationDegrees(side*(12*wind-16*drive)));
            stack.translate(-side*.66,.62,.77);
            ((dev.xgeneration.mixin.VanillaHandInvoker)mc.getEntityRenderDispatcher().getItemInHandRenderer()).xgeneration$renderPlayerArm(
                stack,e.getMultiBufferSource(),e.getPackedLight(),e.getEquipProgress(),0,p.getMainArm());
        }finally{stack.popPose();}
    }


    static void stompShake(net.minecraft.world.phys.Vec3 origin,int source){
        var mc=Minecraft.getInstance();
        if(mc.player==null||mc.level==null)return;
        boolean own=mc.player.getId()==source;
        float distance=(float)mc.player.position().distanceTo(origin);
        float strength=own?1f:Mth.clamp((10f-distance)/13f,0,.65f);
        if(strength<=0)return;
        SHAKE.put(mc.player.getId(),new Shake(mc.level.getGameTime(),strength,false));
    }

    public static float chargeAmount(Player p,float partial){
        if(p.level()!=level||!Colossus.steel(p))return 0;
        var m=CHARGES.get(p.getId());
        if(m==null)return 0;
        float age=p.level().getGameTime()-m.start()+partial;
        float tail=m.end()<0?8:Math.min(8,m.end()-m.start());
        return ease(age/1.7f)*ease((tail+4-age)/4f);
    }

    public static void animateCharge(PlayerModel<?> m,Player p){
        float partial=Minecraft.getInstance().getFrameTime();
        float weight=chargeAmount(p,partial);
        if(weight<=0||p.isPassenger()||p.isFallFlying()||p.isVisuallySwimming())return;
        var charge=CHARGES.get(p.getId());
        float age=Math.max(0,p.level().getGameTime()-charge.start()+partial);
        float stop=charge.end()<0?Colossus.CHARGE_TICKS:Math.max(0,charge.end()-charge.start());
        // Finish the current contact pose and blend out instead of running in place after the stop.
        float stepTime=Math.min(age,stop);
        boolean right=p.getMainArm()==HumanoidArm.RIGHT;
        float side=right?1:-1;
        var lead=right?m.rightArm:m.leftArm;
        var rear=right?m.leftArm:m.rightArm;
        var drive=ColossusChargeGait.step(stepTime,right);
        float lean=.28f*weight, twist=side*.24f*weight;
        // Move the torso's origin around the hips. Shoulders and head move with it, not around separate roots.
        float hip=12.3f, along=Mth.sin(lean), vertical=Mth.cos(lean)-1;
        float fy=-hip*vertical, fz=-hip*along;
        m.body.xRot+=lean;
        m.body.yRot+=twist;
        m.body.y+=fy;
        m.body.z+=fz;
        m.head.y+=fy;
        m.head.z+=fz;
        m.head.xRot-=.13f*weight;
        for(var arm:new net.minecraft.client.model.geom.ModelPart[]{lead,rear}){
            arm.y+=fy+arm.y*vertical;
            arm.z+=fz+arm.y*along-arm.x*Mth.sin(twist);
        }
        lead.xRot=Mth.lerp(weight,lead.xRot,-.84f);
        lead.yRot=Mth.lerp(weight,lead.yRot,-side*.40f);
        lead.zRot=Mth.lerp(weight,lead.zRot,-side*.13f);
        rear.xRot=Mth.lerp(weight,rear.xRot,.48f+.19f*drive.pitch());
        rear.yRot=Mth.lerp(weight,rear.yRot,side*.12f);
        rear.zRot=Mth.lerp(weight,rear.zRot,side*.095f);
        float ground=p.onGround()?weight:weight*.28f;
        chargeLeg(m.rightLeg,ColossusChargeGait.step(stepTime,right),ground,p.onGround());
        chargeLeg(m.leftLeg,ColossusChargeGait.step(stepTime,!right),ground,p.onGround());
        m.hat.copyFrom(m.head);m.jacket.copyFrom(m.body);
        m.rightSleeve.copyFrom(m.rightArm);m.leftSleeve.copyFrom(m.leftArm);
        m.rightPants.copyFrom(m.rightLeg);m.leftPants.copyFrom(m.leftLeg);
    }

    private static void chargeLeg(net.minecraft.client.model.geom.ModelPart leg,ColossusChargeGait.Step step,
                                  float weight,boolean grounded){
        leg.xRot=Mth.lerp(weight,leg.xRot,step.pitch());
        leg.yRot*=1-weight;
        leg.zRot*=1-weight;
        if(grounded){
            // Compensate the projection of a rotated rigid leg; only the swinging foot is lifted.
            float extension=12*leg.yScale*(1-Mth.cos(leg.xRot));
            leg.y+=weight*(extension-step.lift());
        }
    }

    @SubscribeEvent public static void camera(ViewportEvent.ComputeCameraAngles e){
        var mc=Minecraft.getInstance();
        if(mc.player==null||mc.level!=level||level==null||e.getCamera().getEntity()!=mc.player)return;
        float partial=(float)e.getPartialTick();
        float charge=chargeAmount(mc.player,partial);
        if(charge>0&&mc.options.getCameraType().isFirstPerson()){
            e.setRoll(e.getRoll()+(mc.player.getMainArm()==HumanoidArm.RIGHT?-1:1)*charge*2.1f);
            e.setPitch(e.getPitch()+charge*.85f);
        }
        var hit=SHAKE.get(mc.player.getId());
        if(hit!=null){
            float t=(float)(level.getGameTime()-hit.at()+e.getPartialTick());
            float duration=hit.charge()?4:6.5f;
            if(t>=0&&t<duration){
                float envelope=(1-t/duration);
                float amplitude=hit.strength()*envelope*envelope*(float)(double)mc.options.damageTiltStrength().get();
                e.setPitch(e.getPitch()+Mth.cos(t*1.97f)*3.35f*amplitude);
                e.setRoll(e.getRoll()+Mth.sin(t*2.20f)*1.55f*amplitude);
                e.setYaw(e.getYaw()+Mth.sin(t*1.6f)*.73f*amplitude);
            }
        }
        var m=MOTIONS.get(mc.player.getId());
        if(m==null||m.impact()<0)return;
        float t=(float)(level.getGameTime()-m.impact()+e.getPartialTick());
        if(t<0||t>=5)return;
        float gain=1-t/5;
        e.setPitch(e.getPitch()+Mth.cos(t*2.45f)*1.9f*gain*gain);
        e.setRoll(e.getRoll()+Mth.sin(t*2.1f)*.85f*gain);
    }
}
