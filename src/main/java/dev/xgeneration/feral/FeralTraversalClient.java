package dev.xgeneration.feral;

import com.mojang.math.Axis;
import dev.xgeneration.XGeneration;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.MovementInputUpdateEvent;
import net.minecraftforge.client.event.RenderPlayerEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=XGeneration.ID, value=Dist.CLIENT)
public final class FeralTraversalClient {
    private static boolean localGrip;
    private static int localMode;
    private static int faceDelay;
    private static double climbSpeed, sideSpeed;
    private static net.minecraft.core.Direction heldWall;
    private static final java.util.Map<net.minecraft.world.entity.LivingEntity, ClimbPose> CLIMB_POSES = new java.util.WeakHashMap<>();
    private static final class ClimbPose {
        float age=-1, attach, climb, side, pull, phase, pullTime, pace, hang, turn;
        int gripHand=1;
        net.minecraft.core.Direction wall;
        void step(float now,int mode,float travel,float mantlePhase){
            float dt=age<0?.5f:Mth.clamp(now-age,0,8);
            age=now;
            float a=1-(float)Math.pow(.62,dt);
            attach=Mth.lerp(a,attach,mode==0?0:1);
            boolean hanging=mode==1 || mode==6;
            // Positive Minecraft yaw turns toward the player's right, putting the wall at
            // their left shoulder. The render-stack correction uses the opposite yaw sign.
            if(hanging)gripHand=mode==1?-1:1;
            hang=Mth.lerp(a,hang,hanging?1:0);
            turn=Mth.lerp(a,turn,hanging?gripHand:0);
            climb=Mth.lerp(a,climb,mode==2?1:0);
            side=Mth.lerp(a,side,mode==3?-1:mode==4?1:0);
            pull=Mth.lerp(a,pull,mode==5?1:0);
            pullTime=mode==5 && mantlePhase>=0?Mth.lerp(a,pullTime,mantlePhase):
                Mth.clamp(pullTime+(mode==5?dt/10:-dt/4),0,1);
            float velocity=mode>=2 && mode<=4?Mth.clamp((travel-.007f)/.16f,0,1):0;
            pace=Mth.lerp(a,pace,velocity);
            phase=(phase+dt*pace*.47f)%(2*Mth.PI);
        }
    }

    static int idleWallMode(net.minecraft.core.Direction wall,float lookYaw){
        if(wall==null)return FeralClimb.FRONT_HANG;
        float turn=Mth.wrapDegrees(lookYaw-wall.toYRot());
        // Strafing history is not a stance. When looking into the wall both claws remain planted.
        if(Math.abs(turn)<50f)return FeralClimb.FRONT_HANG;
        return turn>0?1:6;
    }

    private static void clearGrip(){
        localGrip=false;localMode=0;mantle=null;heldWall=null;climbSpeed=sideSpeed=0;retriedMantle=false;faceDelay=0;
    }
    private static FeralWallMotion.Ledge mantle;
    private static int mantleTicks;
    private static net.minecraft.world.phys.Vec3 pullStart;
    private static boolean retriedMantle;
    private static final Set<UUID> ALIGNED = new HashSet<>();
    private static final Set<UUID> COLLAPSED = new HashSet<>();
    private static final java.util.Map<net.minecraft.world.entity.player.Player, FallPose> FALLS = new java.util.WeakHashMap<>();
    private static final java.util.Map<UUID, boolean[]> SKIN = new java.util.HashMap<>();
    private static final class FallPose { float progress; float lastAge; boolean started; }

    static float fallFrame(FallPose f, boolean down, float age) {
        float dt=f.started?Mth.clamp(age-f.lastAge,0,15):.35f;
        f.started=true;
        f.lastAge=age;
        f.progress=Mth.clamp(f.progress+(down?dt/8:-dt/12),0,1);
        return f.progress*f.progress*(3-2*f.progress);
    }
    private static final HumanoidModel.ArmPose CLIMB=HumanoidModel.ArmPose.create("XGENERATION_WALL_CLIMB",false,
        (model, entity, hand) -> {
            var arm=hand==HumanoidArm.RIGHT?model.rightArm:model.leftArm;
            var pose=CLIMB_POSES.get(entity);
            if(pose==null)return;
            float sign=hand==HumanoidArm.RIGHT?1:-1;
            float reach=Mth.sin(pose.phase)*sign;
            float transfer=Mth.sin(pose.phase+Mth.HALF_PI)*sign;
            float stride=reach*.68f+.25f*Mth.sin(2*pose.phase)*sign;
            float moving=Math.min(1,pose.climb+Math.abs(pose.side))*Math.min(1,pose.pace*1.9f);
            boolean anchored=sign==pose.gripHand;
            float hanging=anchored?-2.38f:.08f;
            float movingArm=-1.89f-stride*.86f+pose.side*sign*.28f;
            float push=Mth.clamp((pose.pullTime-.32f)/.58f,0,1);
            push=push*push*(3-2*push);
            float mantleArm=Mth.lerp(push,-2.65f,-.83f);
            arm.xRot=Mth.lerp(pose.attach,arm.xRot,Mth.lerp(pose.pull,Mth.lerp(pose.hang,Mth.lerp(moving,-1.95f,movingArm),hanging),mantleArm));
            arm.yRot=Mth.lerp(pose.attach,arm.yRot,Mth.lerp(pose.hang,sign*(.11f+moving*transfer*.13f)+pose.side*.30f,anchored?sign*.29f:0));
            arm.zRot=Mth.lerp(pose.attach,arm.zRot,Mth.lerp(pose.hang,sign*(.23f+moving*(.13f+transfer*.12f))+pose.side*.22f,sign*(anchored?.48f:.09f)));
        });
    public static FeralCombatClient.UpperBodyOffsets poseClimbBody(HumanoidModel<?> model,
            net.minecraft.world.entity.LivingEntity entity){
        var pose=CLIMB_POSES.get(entity);
        if(pose==null || pose.attach<=.02f || (model.rightArmPose!=CLIMB && model.leftArmPose!=CLIMB))return null;
        float activity=Math.min(1,pose.pace*1.8f)*(1-pose.hang)*(1-pose.pull);
        float upward=activity*pose.climb;
        float sideways=activity*Math.abs(pose.side);
        poseClimbFoot(model.rightLeg,pose,1,upward,sideways);
        poseClimbFoot(model.leftLeg,pose,-1,upward,sideways);

        float push=Mth.clamp((pose.pullTime-.32f)/.58f,0,1);
        float pitch=pose.attach*(Mth.lerp(pose.hang,.11f,.035f)+pose.pull*(.16f+push*.22f));
        float yaw=pose.attach*(Mth.sin(pose.phase)*upward*.055f+pose.side*.075f*sideways);
        float roll=pose.attach*(pose.side*.06f*sideways+Mth.sin(pose.phase)*upward*.036f+pose.turn*.065f);
        // Balance above the hips, never drag the legs away from the pelvis.
        return FeralCombatClient.pivotTorso(model,pitch,yaw,roll);
    }

    private static void poseClimbFoot(net.minecraft.client.model.geom.ModelPart leg,ClimbPose pose,
            int side,float upward,float sideways){
        float step=pose.phase+(side>0?0:Mth.PI);
        float cycle=(step/Mth.TWO_PI)%1f;
        // Hold the support side through most of its step, then recover without throwing the heel out.
        float lift=cycle<=.57f?0:Mth.sin((cycle-.57f)/.43f*Mth.PI);
        float transfer=Mth.sin(step);
        float pitch=-.24f-upward*(.07f+.28f*lift)-sideways*.11f*(.5f+.5f*transfer);
        float spread=.055f+upward*.027f*lift+sideways*(.031f+.06f*Math.max(0,transfer*pose.side));
        boolean support=side==pose.gripHand;
        pitch=Mth.lerp(pose.hang,pitch,support?-.27f:-.09f);
        spread=Mth.lerp(pose.hang,spread,support?.11f:.058f);
        float rise=Mth.clamp((pose.pullTime-.26f)/.54f,0,1);
        pitch=Mth.lerp(pose.pull,pitch,side>0?Mth.lerp(rise,-.52f,-1.04f):Mth.lerp(rise,-.43f,-.29f));
        leg.xRot=Mth.lerp(pose.attach,leg.xRot,pitch);
        leg.yRot=Mth.lerp(pose.attach,leg.yRot,side*.035f);
        leg.zRot=Mth.lerp(pose.attach,leg.zRot,side*spread);
    }

    private static final HumanoidModel.ArmPose DOWN=HumanoidModel.ArmPose.create("XGENERATION_DOWNED",false,
        (model, entity, hand) -> {
            var arm=hand==HumanoidArm.RIGHT?model.rightArm:model.leftArm;
            arm.xRot=hand==HumanoidArm.RIGHT?-.23f:-.53f;
            arm.yRot=0;
            arm.zRot=hand==HumanoidArm.RIGHT?.16f:-.31f;
        });

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent e) {
        if (e.phase!=TickEvent.Phase.END) return;
        var mc=Minecraft.getInstance();
        var p=mc.player;
        if(p==null){clearGrip();return;}
        FeralCombatClient.tick(mc);
        boolean forward=mc.screen==null && mc.options.keyUp.isDown() && FeralWallMotion.eligible(p) && !FeralDowned.isDown(p);
        boolean jump=mc.options.keyJump.isDown();
        var wall=forward?FeralWallMotion.wall(p,heldWall):null;
        boolean canAttach=wall!=null && (jump || localGrip && !p.onGround());
        if(!forward)mantle=null;
        if(!forward || !jump){retriedMantle=false;faceDelay=0;}
        else if(localMode==1 || localMode==6)faceDelay=3;
        else if(faceDelay>0)faceDelay--;
        if(canAttach && jump && mantle==null && !retriedMantle && !p.onGround() && faceDelay==0){
            mantle=FeralWallMotion.findLedge(p,wall);
            if(mantle!=null){mantleTicks=0;retriedMantle=true;pullStart=p.position();}
        }
        boolean pulling=mantle!=null && mantleTicks++<18 && FeralWallMotion.mantle(p,mantle);
        if(!pulling)mantle=null;
        int sideways=(mc.options.keyRight.isDown()?1:0)-(mc.options.keyLeft.isDown()?1:0);
        boolean grip=pulling || canAttach;
        int mode=!grip?0:pulling?5:jump?2:sideways<0?3:sideways>0?4:idleWallMode(wall,p.getYRot());
        if(mode!=localMode || (grip && p.tickCount%4==0))FeralClimb.sendIntent(mode);
        localGrip=grip;
        localMode=mode;
        heldWall=grip?(wall!=null?wall:heldWall):null;
        if(grip){
            if(!pulling){
                climbSpeed=Mth.lerp(jump?.34:.62,climbSpeed,jump?.191:0);
                sideSpeed=Mth.lerp(.42,sideSpeed,sideways*.115);
                if(Math.abs(climbSpeed)<.003)climbSpeed=0;
                if(Math.abs(sideSpeed)<.003)sideSpeed=0;
                FeralWallMotion.grip(p,wall,faceDelay>0?0:climbSpeed,sideSpeed);
            }
            p.resetFallDistance();
        } else climbSpeed=sideSpeed=0;
    }

    @SubscribeEvent
    public static void input(MovementInputUpdateEvent e) {
        if(!FeralDowned.isDown(e.getEntity()) && !localGrip)return;
        var keys=e.getInput();
        keys.forwardImpulse=keys.leftImpulse=0;
        keys.up=keys.down=keys.left=keys.right=keys.jumping=keys.shiftKeyDown=false;
    }

    @SubscribeEvent
    public static void interact(InputEvent.InteractionKeyMappingTriggered e) {
        var p=Minecraft.getInstance().player;
        if (p!=null && FeralDowned.isDown(p)) { e.setCanceled(true); e.setSwingHand(false); return; }
        FeralCombatClient.interact(e,p,localGrip);
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void pre(RenderPlayerEvent.Pre e) {
        var p=e.getEntity();
        var model=e.getRenderer().getModel();
        int heat=FeralBurn.visualHeat(p.getUUID());
        if (heat>=62) {
            var parts=FeralBurnLayer.bodyParts(model);
            boolean[] prior=new boolean[parts.length];
            for(int i=0;i<parts.length;i++) {
                prior[i]=parts[i].skipDraw;
                if(FeralBurnLayer.bonePart(i%6,heat))parts[i].skipDraw=true;
            }
            SKIN.put(p.getUUID(),prior);
        }
        boolean down=FeralDowned.isDown(p);
        var animation=FALLS.get(p);
        if(down && animation==null){animation=new FallPose();FALLS.put(p,animation);}
        float fall=animation==null?0:fallFrame(animation,down,p.tickCount+e.getPartialTick());
        if(!down && fall<=0) FALLS.remove(p);
        if (down || fall>0) {
            model.leftArmPose=model.rightArmPose=DOWN;
            float yaw=Mth.rotLerp(e.getPartialTick(),p.yBodyRotO,p.yBodyRot);
            float crawl=p.getSwimAmount(e.getPartialTick());
            // A forced crawl already rotates part of the vanilla model. Finish the fall without doubling its angle.
            var stack=e.getPoseStack();
            stack.pushPose();
            COLLAPSED.add(p.getUUID());
            stack.translate(0,.18*fall,0);
            stack.mulPose(Axis.YP.rotationDegrees(-yaw));
            stack.mulPose(Axis.XP.rotationDegrees(90*(fall-crawl)));
            stack.mulPose(Axis.YP.rotationDegrees(yaw));
            return;
        }
        int mode=p==Minecraft.getInstance().player?localMode:FeralClimb.mode(p);
        var pose=CLIMB_POSES.get(p);
        if(mode!=0 && pose==null){pose=new ClimbPose();CLIMB_POSES.put(p,pose);}
        if(pose!=null){
            float travel=(float)(mode==2?Math.abs(p.getY()-p.yOld):
                Math.hypot(p.getX()-p.xOld,p.getZ()-p.zOld));
            float mantlePhase=-1;
            if(mode==5 && p==Minecraft.getInstance().player && mantle!=null && pullStart!=null){
                double t=e.getPartialTick();
                double y=Mth.lerp(t,p.yOld,p.getY()),x=Mth.lerp(t,p.xOld,p.getX()),z=Mth.lerp(t,p.zOld,p.getZ());
                double rise=Mth.clamp((y-pullStart.y)/Math.max(.1,mantle.y()-pullStart.y),0,1);
                double total=Math.hypot(mantle.x()-pullStart.x,mantle.z()-pullStart.z);
                double across=Mth.clamp(Math.hypot(x-pullStart.x,z-pullStart.z)/Math.max(.1,total),0,1);
                mantlePhase=(float)(rise*.52+across*.48);
            }
            pose.step(p.tickCount+e.getPartialTick(),mode,travel,mantlePhase);
            if(mode==0 && pose.attach<.02f)CLIMB_POSES.remove(p);
            else {
                model.leftArmPose=model.rightArmPose=CLIMB;
                if(mode!=0){
                    var contact=p==Minecraft.getInstance().player?heldWall:FeralWallMotion.wall(p,pose.wall);
                    if(contact!=null)pose.wall=contact;
                }
                if(pose.wall!=null){
                    float yaw=Mth.rotLerp(e.getPartialTick(),p.yBodyRotO,p.yBodyRot);
                    float angle=(Mth.wrapDegrees(yaw-pose.wall.toYRot())+74f*pose.turn)*pose.attach;
                    e.getPoseStack().pushPose();
                    double plant=.036*pose.attach*pose.hang;
                    e.getPoseStack().translate(pose.wall.getStepX()*plant,0,pose.wall.getStepZ()*plant);
                    e.getPoseStack().mulPose(Axis.YP.rotationDegrees(angle));
                    ALIGNED.add(p.getUUID());
                }
            }
        }
        if(model.leftArmPose!=CLIMB && model.rightArmPose!=CLIMB)FeralCombatClient.thirdPerson(e);
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void post(RenderPlayerEvent.Post e) {
        FeralCombatClient.endThirdPerson(e);
        var id=e.getEntity().getUUID();
        if(ALIGNED.remove(id))e.getPoseStack().popPose();
        if (COLLAPSED.remove(id)) e.getPoseStack().popPose();
        boolean[] prior=SKIN.remove(id);
        if(prior!=null){
            var parts=FeralBurnLayer.bodyParts(e.getRenderer().getModel());
            for(int i=0;i<parts.length;i++)parts[i].skipDraw=prior[i];
        }
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut e) {
        COLLAPSED.clear(); ALIGNED.clear(); SKIN.clear(); FALLS.clear();
        FeralClimb.clearClient();
        CLIMB_POSES.clear();
        clearGrip();
    }
}
