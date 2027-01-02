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
import net.minecraft.world.entity.player.Player;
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
    private static boolean localGrip, beastHeldJump, wallHeldSneak, wallJumped, wallWasAirborne;
    private static int wallGrabUntil=-1;
    private static boolean wallRegrab;
    private static long spentPounceTick=Long.MIN_VALUE;
    private static double brakeSpeed;
    private static final BeastWallHold BEAST_HOLD = new BeastWallHold();
    private static final FeralGripFeedback WOLVERINE_FEEDBACK = new FeralGripFeedback();
    private static net.minecraft.client.player.LocalPlayer beastHoldOwner;
    private static double beastGripStride;
    private static boolean beastGripWarned;

    private static void resetBeastHold() {
        BEAST_HOLD.reset();
        beastGripStride=0;
        beastGripWarned=false;
    }

    private static void beastWallSound(net.minecraft.client.player.LocalPlayer p,
            net.minecraft.sounds.SoundEvent sound,float volume,float pitch) {
        p.level().playLocalSound(p.getX(),p.getY()+1.0,p.getZ(),sound,
            net.minecraft.sounds.SoundSource.PLAYERS,volume,pitch,false);
    }

    private static void beastWallContact(net.minecraft.client.player.LocalPlayer p,
            net.minecraft.core.Direction wall,boolean initial) {
        if(wall==null)return;
        double hand=p.getBbWidth()*.5;
        double x=p.getX()+hand*wall.getStepX(),y=p.getY()+1.12,z=p.getZ()+hand*wall.getStepZ();
        var pos=net.minecraft.core.BlockPos.containing(x+.14*wall.getStepX(),y,z+.14*wall.getStepZ());
        var block=p.level().getBlockState(pos);
        if(block.isAir())block=p.level().getBlockState(pos.below());
        if(!block.isAir()){
            beastWallSound(p,block.getSoundType().getStepSound(),initial?.52f:.24f,initial?.76f:1.15f);
            var dust=new net.minecraft.core.particles.BlockParticleOption(net.minecraft.core.particles.ParticleTypes.BLOCK,block);
            for(int i=0;i<(initial?5:2);i++)p.level().addParticle(dust,x,y,z,
                -.075*wall.getStepX()+p.getRandom().nextGaussian()*.035,-.035,
                -.075*wall.getStepZ()+p.getRandom().nextGaussian()*.035);
        }else if(initial)beastWallSound(p,net.minecraft.sounds.SoundEvents.HUSK_STEP,.43f,.78f);
    }
    private static int localMode;
    private static int faceDelay;
    private static double climbSpeed, sideSpeed;
    private static net.minecraft.core.Direction heldWall;
    private static final java.util.Map<net.minecraft.world.entity.LivingEntity, ClimbPose> CLIMB_POSES = new java.util.WeakHashMap<>();
    static ClimbPose climbPose(net.minecraft.world.entity.player.Player p){return CLIMB_POSES.get(p);}
    static final class ClimbPose {
        float age=-1, attach, climb, side, descent, pull, phase, pullTime, pace, hang, turn, turnVelocity, sliding;
        boolean smoothHang,wolverine;
        int gripHand=1;
        net.minecraft.core.Direction wall;
        void step(float now,int mode,float travel,float mantlePhase){
            float dt=age<0?.5f:Mth.clamp(now-age,0,8);
            age=now;
            float a=1-(float)Math.pow(mode==0?.76:.62,dt);
            attach=Mth.lerp(a,attach,mode==0?0:1);
            boolean hanging=mode==1 || mode==6;
            // Positive Minecraft yaw turns toward the player's right, putting the wall at
            // their left shoulder. The render-stack correction uses the opposite yaw sign.
            if(hanging)gripHand=mode==1?-1:1;
            float sideTarget=hanging?gripHand:0;
            if(smoothHang){
                // A critically damped turn retains its current angle and velocity when
                // the player changes their mind. No snap across the center line.
                float error=turn-sideTarget;
                float damping=.74f;
                float carry=turnVelocity+damping*error;
                float decay=(float)Math.exp(-damping*dt);
                turn=sideTarget+(error+carry*dt)*decay;
                turnVelocity=(turnVelocity-damping*carry*dt)*decay;
                hang=blendWindow(Math.abs(turn),0,1);
            }else{
                hang=Mth.lerp(a,hang,hanging?1:0);
                turn=Mth.lerp(a,turn,sideTarget);
            }
            climb=Mth.lerp(a,climb,FeralClimb.vertical(mode)?1:0);
            descent=Mth.lerp(a,descent,FeralClimb.descending(mode)?1:0);
            sliding=Mth.lerp(a,sliding,mode==FeralClimb.CLAW_SLIDE?1:0);
            side=Mth.lerp(a,side,FeralClimb.lateral(mode));
            pull=Mth.lerp(a,pull,mode==5?1:0);
            pullTime=mode==5 && mantlePhase>=0?Mth.lerp(a,pullTime,mantlePhase):
                Mth.clamp(pullTime+(mode==5?dt/10:-dt/4),0,1);
            float velocity=FeralClimb.vertical(mode)||FeralClimb.lateral(mode)!=0?Mth.clamp((travel-.007f)/.16f,0,1):0;
            pace=Mth.lerp(a,pace,velocity);
            float rate=smoothHang?Math.max(0,travel-.009f)*(float)(Math.PI/FeralGripFeedback.STRIDE)*(FeralClimb.descending(mode)?-1:1):pace*.47f*(1-2*descent);
            if(!smoothHang || FeralClimb.vertical(mode) || FeralClimb.lateral(mode)!=0)
                phase=(phase+dt*rate+Mth.TWO_PI)%Mth.TWO_PI;
        }
    }

    private static float blendWindow(float value,float start,float end){
        float u=Mth.clamp((value-start)/(end-start),0,1);
        return u*u*(3-2*u);
    }

    static int idleWallMode(net.minecraft.core.Direction wall,float lookYaw){
        if(wall==null)return FeralClimb.FRONT_HANG;
        float turn=Mth.wrapDegrees(lookYaw-wall.toYRot());
        // Strafing history is not a stance. When looking into the wall both claws remain planted.
        if(Math.abs(turn)<50f)return FeralClimb.FRONT_HANG;
        return turn>0?1:6;
    }

    private static int stableIdleWallMode(net.minecraft.core.Direction wall,float lookYaw,int prior){
        if(wall==null)return FeralClimb.FRONT_HANG;
        float angle=Mth.wrapDegrees(lookYaw-wall.toYRot());
        // Enter and leave at slightly different angles so tiny changes of aim don't
        // alternate the supporting claw every tick.
        if((prior==1 && angle>=42f)||(prior==6 && angle<=-42f))return prior;
        return idleWallMode(wall,lookYaw);
    }

    private static void clearGrip(){
        localGrip=false;localMode=0;mantle=null;heldWall=null;climbSpeed=sideSpeed=0;retriedMantle=false;faceDelay=0;
        WOLVERINE_FEEDBACK.reset();brakeSpeed=0;wallRegrab=false;spentPounceTick=Long.MIN_VALUE;
    }
    private static FeralWallMotion.Ledge mantle;
    private static int mantleTicks;
    private static net.minecraft.world.phys.Vec3 pullStart;
    private static boolean retriedMantle;
    private static final Set<UUID> ALIGNED = new HashSet<>();
    private static final Set<UUID> COLLAPSED = new HashSet<>();
    private static final java.util.Map<net.minecraft.world.entity.player.Player, FallPose> FALLS = new java.util.WeakHashMap<>();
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
            if(pose.smoothHang)stride+=.22f*blendWindow(reach,.03f,.8f);
            float moving=Math.min(1,pose.climb+Math.abs(pose.side))*Math.min(1,pose.pace*1.9f);
            if(pose.wolverine){
                // A planted claw stays extended while the opposite arm clears the wall.
                float swing=(float)dev.xgeneration.r6.R6Curve.SMOOTHERSTEP.evalClamped((reach+1)*.5);
                stride=Mth.lerp(swing,-.62f,.92f);
            }
            boolean anchored=sign==pose.gripHand;
            float hanging=anchored?-2.38f:.08f;
            float yHang=anchored?sign*.29f:0;
            float zHang=sign*(anchored?.48f:.09f);
            float movingArm=-1.89f-stride*.86f+pose.side*sign*.28f
                +pose.descent*.15f;
            float push=Mth.clamp((pose.pullTime-.32f)/.58f,0,1);
            push=push*push*(3-2*push);
            float mantleArm=Mth.lerp(push,-2.65f,-.83f);
            float x=Mth.lerp(moving,-1.95f,movingArm);
            float y=sign*(.11f+moving*transfer*.13f)+pose.side*.30f;
            float z=sign*(.23f+moving*(.13f+transfer*.12f))+pose.side*.22f;
            if(pose.wolverine){
                z+=sign*.21f*moving*Math.max(0,transfer);
                y+=pose.side*.12f*moving;
            }
            if(pose.smoothHang){
                // Establish support early. The other hand stays up until the
                // torso has begun to turn; reversing raises it before changing sides.
                float signed=pose.turn*sign;
                float plant=blendWindow(signed,0,.69f);
                float release=blendWindow(-signed,.19f,1);
                x=Mth.lerp(release,Mth.lerp(plant,x,-2.38f),.08f);
                y=Mth.lerp(release,Mth.lerp(plant,y,sign*.29f),0);
                z=Mth.lerp(release,Mth.lerp(plant,z,sign*.48f),sign*.09f);
            }else{
                x=Mth.lerp(pose.hang,x,hanging);y=Mth.lerp(pose.hang,y,yHang);z=Mth.lerp(pose.hang,z,zHang);
            }
            if(pose.smoothHang)FeralCombatClient.blendPounceArm(model,entity,hand);
            x=Mth.lerp(pose.sliding,x,sign>0?-2.27f+.08f*reach:-1.32f);
            y=Mth.lerp(pose.sliding,y,sign*.16f);
            z=Mth.lerp(pose.sliding,z,sign*.33f);
            arm.xRot=Mth.lerp(pose.attach,arm.xRot,Mth.lerp(pose.pull,x,mantleArm));
            arm.yRot=Mth.lerp(pose.attach,arm.yRot,y);
            arm.zRot=Mth.lerp(pose.attach,arm.zRot,z);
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
        if(pose.smoothHang)pitch+=activity*(.055f+.055f*Mth.cos(2*pose.phase))+pose.sliding*.14f;
        float yaw=pose.attach*(Mth.sin(pose.phase)*upward*.055f+pose.side*.075f*sideways);
        float roll=pose.attach*(pose.side*.06f*sideways+Mth.sin(pose.phase)*upward*.036f+pose.turn*.065f);
        return FeralCombatClient.pivotTorso(model,pitch,yaw,roll);
    }

    private static void poseClimbFoot(net.minecraft.client.model.geom.ModelPart leg,ClimbPose pose,
            int side,float upward,float sideways){
        float step=pose.phase+(side>0?0:Mth.PI);
        float cycle=(step/Mth.TWO_PI)%1f;
        // Hold the support side through most of its step, then recover without throwing the heel out.
        float lift=cycle<=.57f?0:Mth.sin((cycle-.57f)/.43f*Mth.PI);
        if(pose.wolverine)lift=lift*lift;
        float transfer=Mth.sin(step);
        float pitch=-.24f-upward*(.07f+.28f*lift)-sideways*.11f*(.5f+.5f*transfer);
        float spread=.055f+upward*.027f*lift+sideways*(.031f+.06f*Math.max(0,transfer*pose.side));
        boolean support=side==pose.gripHand;
        if(pose.smoothHang){
            float plant=blendWindow(pose.turn*side,0,1),release=blendWindow(-pose.turn*side,0,1);
            pitch=Mth.lerp(release,Mth.lerp(plant,pitch,-.27f),-.09f);
            spread=Mth.lerp(release,Mth.lerp(plant,spread,.11f),.058f);
        }else{
            pitch=Mth.lerp(pose.hang,pitch,support?-.27f:-.09f);
            spread=Mth.lerp(pose.hang,spread,support?.11f:.058f);
        }
        pitch=Mth.lerp(pose.sliding,pitch,side>0?-.19f:.15f);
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
    public static void jumped(net.minecraftforge.event.entity.living.LivingEvent.LivingJumpEvent e){
        var mc=Minecraft.getInstance();
        if(e.getEntity()==mc.player && mc.screen==null && !localGrip)wallJumped=true;
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent e) {
        if (e.phase!=TickEvent.Phase.END) return;
        var mc=Minecraft.getInstance();
        var p=mc.player;
        if(p!=beastHoldOwner){
            clearGrip();FeralWallCamera.clear();resetBeastHold();beastHoldOwner=p;beastHeldJump=false;
            wallHeldSneak=mc.options.keyShift.isDown();wallJumped=false;wallWasAirborne=false;
            wallGrabUntil=-1;
        }
        if(p==null)return;
        FeralCombatClient.tick(mc);
        boolean fang=FeralWallMotion.fangClimbing(p);
        boolean beast=FeralWallMotion.beastClimbing(p);
        boolean sneak=mc.options.keyShift.isDown();
        boolean ready=mc.screen==null&&FeralWallMotion.eligible(p)&&!FeralDowned.isDown(p);
        boolean airborne=!p.onGround();
        int clawPounce=beast?Integer.MIN_VALUE:FeralCombatClient.pounceWallToken(p);
        long pounceToken=beast?dev.xgeneration.beast.BeastActionPose.wallCatchToken(p)
            :clawPounce==Integer.MIN_VALUE?Long.MIN_VALUE:clawPounce;
        if(!ready || !airborne){wallJumped=false;wallGrabUntil=-1;wallRegrab=false;if(wallWasAirborne)spentPounceTick=pounceToken;}
        else if(!localGrip && sneak && !wallHeldSneak && wallWasAirborne && (wallJumped||wallRegrab)){
            // A short buffer lets an intentional midair press catch the nearby wall.
            wallGrabUntil=p.tickCount+4;
            wallJumped=false;
        }
        if(!sneak)wallGrabUntil=-1;
        wallHeldSneak=sneak;
        wallWasAirborne=airborne;
        if(!beast || (!localGrip && p.onGround()))resetBeastHold();
        int gripRemaining=BEAST_HOLD.remaining(p.tickCount);
        if(beast && gripRemaining==0){
            if(localGrip){
                beastWallSound(p,net.minecraft.sounds.SoundEvents.HUSK_STEP,.55f,.58f);
                var old=p.getDeltaMovement();
                p.setDeltaMovement(old.x*.25,Math.min(-.08,old.y),old.z*.25);
                FeralClimb.sendIntent(0);
                clearGrip();
            }
            beastHeldJump=mc.options.keyJump.isDown();
            return;
        }
        if(beast && localGrip && gripRemaining<=BeastWallHold.WARNING && !beastGripWarned){
            beastGripWarned=true;
            beastWallSound(p,net.minecraft.sounds.SoundEvents.HUSK_STEP,.49f,.57f);
        }
        boolean jump=mc.options.keyJump.isDown();
        boolean fromPounce=pounceToken!=Long.MIN_VALUE&&pounceToken!=spentPounceTick;
        boolean freshGrab=!localGrip&&airborne&&(p.tickCount<=wallGrabUntil||fromPounce);
        boolean forward=ready&&sneak&&airborne&&(freshGrab||localGrip);
        boolean tappedJump=jump&&!beastHeldJump;
        beastHeldJump=jump;
        // A side hang already turns the player's body away from the wall.
        // Use horizontal aim, not pitch, so jumping while looking down still works.
        if(beast&&ready&&sneak&&localGrip&&tappedJump&&airborne&&heldWall!=null
                &&!mc.options.keyDown.isDown()&&!mc.options.keyLeft.isDown()&&!mc.options.keyRight.isDown()
                &&stableIdleWallMode(heldWall,p.getYRot(),localMode)!=FeralClimb.FRONT_HANG
                &&FeralWallMotion.stillAgainst(p,heldWall)){
            dev.xgeneration.beast.BeastWallKick.requestKick(p);
            clearGrip();
            wallRegrab=true;
            spentPounceTick=pounceToken;
            return;
        }
        var wall=forward?(FeralWallMotion.stillAgainst(p,heldWall)?heldWall:FeralWallMotion.wall(p,heldWall)):null;
        boolean descending=localGrip&&airborne&&mc.options.keyDown.isDown();
        boolean climbing=jump&&!descending;
        boolean canAttach=wall!=null&&(freshGrab||localGrip&&airborne);
        if(!forward||descending)mantle=null;
        if(!forward||!climbing){retriedMantle=false;faceDelay=0;}
        else if(localMode==1||localMode==6)faceDelay=3;
        else if(faceDelay>0)faceDelay--;
        boolean braking=canAttach&&sneak&&airborne
            &&(localMode==FeralClimb.CLAW_SLIDE?brakeSpeed>0
                : !localGrip && p.getDeltaMovement().y<=-FeralWallMotion.BRAKE_THRESHOLD);
        if(braking){
            if(localMode!=FeralClimb.CLAW_SLIDE)brakeSpeed=-p.getDeltaMovement().y;
            mantle=null;
        }
        if(!braking&&canAttach&&climbing&&localGrip&&mantle==null&&!retriedMantle&&!p.onGround()&&faceDelay==0){
            mantle=FeralWallMotion.findLedge(p,wall);
            if(mantle!=null){mantleTicks=0;retriedMantle=true;pullStart=p.position();}
        }
        boolean pulling=mantle!=null&&mantleTicks++<18&&FeralWallMotion.mantle(p,mantle);
        if(!pulling)mantle=null;
        int sideways=(mc.options.keyRight.isDown()?1:0)-(mc.options.keyLeft.isDown()?1:0);
        boolean grip=pulling||canAttach;
        int mode=!grip?0:braking?FeralClimb.CLAW_SLIDE:pulling?5:descending?(sideways<0?FeralClimb.DOWN_LEFT:sideways>0?FeralClimb.DOWN_RIGHT:FeralClimb.DESCEND)
            :climbing?(beast&&sideways<0?FeralClimb.UP_LEFT:beast&&sideways>0?FeralClimb.UP_RIGHT:2)
            :sideways<0?3:sideways>0?4:stableIdleWallMode(wall,p.getYRot(),localMode);
        if(beast && grip){
            BEAST_HOLD.begin(p.tickCount);
            if(!localGrip){
                beastGripStride=0;
                beastWallContact(p,wall,true);
            }else if(!pulling){
                beastGripStride+=Math.hypot(p.getY()-p.yOld,Math.hypot(p.getX()-p.xOld,p.getZ()-p.zOld));
                if(beastGripStride>=(braking?.40:.61)){beastGripStride=0;beastWallContact(p,wall,false);}
            }
        }
        if(mode!=localMode || (mode!=0 && p.tickCount%4==0))FeralClimb.sendIntent(mode);
        if(!beast)WOLVERINE_FEEDBACK.tick(p,wall,mode);
        else WOLVERINE_FEEDBACK.reset();
        if(grip){
            wallGrabUntil=-1;wallRegrab=airborne;
            if(fromPounce)spentPounceTick=pounceToken;
        }
        if(!braking)brakeSpeed=0;
        localGrip=grip;
        localMode=mode;
        // Keep a geometrically valid face for an intentional same-wall regrab,
        // without pushing the player into the wall or changing gravity when released.
        if(mode!=0){if(wall!=null)heldWall=wall;}
        else if(!ready||!airborne||!wallRegrab||!FeralWallMotion.stillAgainst(p,heldWall))heldWall=null;
        if(grip){
            if(braking){
                brakeSpeed=FeralWallMotion.brakeStep(brakeSpeed);
                FeralWallMotion.grip(p,wall,-brakeSpeed,0);
            }else if(!pulling){
                climbSpeed=Mth.lerp(descending?.39:climbing?.34:.62,climbSpeed,FeralWallMotion.climbTarget(fang,climbing,descending));
                sideSpeed=Mth.lerp(.42,sideSpeed,FeralWallMotion.sidewaysTarget(fang,beast,sideways));
                if(Math.abs(climbSpeed)<.003)climbSpeed=0;
                if(Math.abs(sideSpeed)<.003)sideSpeed=0;
                FeralWallMotion.grip(p,wall,faceDelay>0?0:climbSpeed,sideSpeed);
            }
            p.resetFallDistance();
        } else climbSpeed=sideSpeed=0;
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void updateWallBindings(TickEvent.ClientTickEvent event){
        if(event.phase==TickEvent.Phase.END){
            var mc=Minecraft.getInstance();
            tickQuadPounces(mc);
            WolverineWallPose.tick(mc);
            FangEngineMotion.tick(mc);
        }
    }

    // The ground lease can be revoked before the pounce packet arrives. Latch its
    // accepted origin once and publish one pose clock for body and camera hands.
    private static final java.util.Map<Player,QuadPouncePose> QUAD_POUNCES=new java.util.WeakHashMap<>();

    static final class QuadPouncePose {
        static final int LAND_TICKS=6;
        final int began;
        boolean seenAir,cancelled;
        int landingAt=-1;
        double landingFrom;
        QuadPouncePose(int began,boolean grounded){this.began=began;seenAir=!grounded;}
        boolean retained(int tick){return tick>=began && tick-began<=FeralPounce.flightWindow(true)+LAND_TICKS+4;}
        boolean live(int tick){
            if(cancelled || !retained(tick))return false;
            return landingAt<0 || tick-landingAt<LAND_TICKS;
        }
        void advance(int tick,boolean grounded,boolean allowed){
            if(!allowed || !retained(tick)){cancelled=true;return;}
            if(cancelled)return;
            int age=tick-began;
            if(landingAt>=0){
                // A fresh jump after the accepted contact is never a replay of this pounce.
                // Five ticks of launch grace above cover normal delayed remote position updates.
                if(!grounded)cancelled=true;
                return;
            }
            if(!grounded){
                seenAir=true;
                if(age>FeralPounce.flightWindow(true))cancelled=true;
            }else if(seenAir || age>=5){
                // Observe the real grounded contact, including a short collision-stopped leap.
                // A longer drop does not play the landing stroke in midair.
                landingFrom=airPhase(age);
                landingAt=tick;
            }
        }
        float phase(int tick,float partial){
            if(!live(tick))return -1;
            double age=Math.max(0,tick-began+Mth.clamp(partial,0f,1f));
            if(landingAt<0)return (float)airPhase(age);
            double landAge=Math.max(0,tick-landingAt+Mth.clamp(partial,0f,1f));
            if(landAge<2)return (float)Mth.lerp(ease(landAge/2),landingFrom,.82);
            return (float)(.82+.18*ease((landAge-2)/(LAND_TICKS-2)));
        }
        private static double airPhase(double age){return .82*Mth.clamp(age/16.,0,1);}
        private static double ease(double v){v=Mth.clamp(v,0,1);return v*v*(3-2*v);}
    }

    static void acceptPounceAnimation(int entityId,UUID owner,float pitch,boolean fang,boolean quadOrigin){
        var mc=Minecraft.getInstance();
        if(mc.level==null || !(mc.level.getEntity(entityId) instanceof Player p)
                || !p.getUUID().equals(owner))return;
        QUAD_POUNCES.remove(p);
        if(fang && quadOrigin)QUAD_POUNCES.put(p,new QuadPouncePose(p.tickCount,p.onGround()));
        // Existing camera kick, skill token, ordinary Fang and Wolverine pounce remain intact.
        FeralCombatClient.pounce(entityId,pitch,fang);
    }

    private static boolean permittedQuadPounce(Player p){
        var mc=Minecraft.getInstance();
        return mc.level!=null && p.level()==mc.level && p.isAlive() && !p.isRemoved() && !p.isSpectator()
            && FangCombat.canSlash(p) && !FeralDowned.isDown(p) && !wallVisual(p) && !p.isSleeping()
            && !p.isInWaterOrBubble() && !p.isInLava() && !p.onClimbable()
            && !p.getAbilities().flying && !p.isFallFlying()
            && !dev.xgeneration.storm.StormParalysis.active(p);
    }

    private static void tickQuadPounces(Minecraft mc){
        QUAD_POUNCES.entrySet().removeIf(entry->{
            var p=entry.getKey();
            var pose=entry.getValue();
            if(mc.level==null || p.level()!=mc.level || p.isRemoved() || !pose.retained(p.tickCount))return true;
            if(!mc.isPaused())pose.advance(p.tickCount,p.onGround(),permittedQuadPounce(p));
            return false;
        });
    }

    // Keep origin until the old ordinary pounce frame is expired, even if the new
    // action was interrupted. Otherwise wall detach/revival could replay that old leap.
    static boolean quadPounceOrigin(Player p){
        var pose=QUAD_POUNCES.get(p);
        return pose!=null && pose.retained(p.tickCount);
    }

    static boolean quadPounce(Player p){return quadPouncePhase(p,0)>=0;}
    static float quadPouncePhase(Player p,float partial){
        var pose=QUAD_POUNCES.get(p);
        if(pose==null)return -1;
        // Tick and render both observe real cancellation. Keep the origin marker so
        // a quick retract/re-extend cannot expose the older, ordinary pounce frame.
        if(!permittedQuadPounce(p))pose.cancelled=true;
        return pose.phase(p.tickCount,partial);
    }
    static boolean quadPounceLanding(Player p){
        var pose=QUAD_POUNCES.get(p);
        return pose!=null && pose.landingAt>=0 && quadPounce(p);
    }
    static float quadPouncePitch(Player p){return FeralCombatClient.fangPouncePitch(p);}

    /** A server-accepted grounded attack may cancel the cosmetic recovery tail, never the flight. */
    static boolean interruptQuadPounceLanding(Player p){
        if(!p.onGround() || !quadPounceLanding(p))return false;
        QUAD_POUNCES.get(p).cancelled=true;
        return true;
    }

    static int gripMode(){return localMode;}
    static float gripPhase(float partial){return WOLVERINE_FEEDBACK.phase(partial);}
    static float pullProgress(float partial){
        var p=Minecraft.getInstance().player;
        if(mantle==null || pullStart==null || p==null)return 0;
        double t=partial;
        double y=Mth.lerp(t,p.yOld,p.getY()),x=Mth.lerp(t,p.xOld,p.getX()),z=Mth.lerp(t,p.zOld,p.getZ());
        double rise=Mth.clamp((y-pullStart.y)/Math.max(.1,mantle.y()-pullStart.y),0,1);
        double total=Math.hypot(mantle.x()-pullStart.x,mantle.z()-pullStart.z);
        double across=Mth.clamp(Math.hypot(x-pullStart.x,z-pullStart.z)/Math.max(.1,total),0,1);
        return (float)(rise*.52+across*.48);
    }

    public static boolean wallVisual(net.minecraft.world.entity.player.Player p){
        return (p==Minecraft.getInstance().player?localMode:FeralClimb.mode(p))!=0;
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
        boolean down=FeralDowned.isDown(p);
        var animation=FALLS.get(p);
        if(down && animation==null){animation=new FallPose();FALLS.put(p,animation);}
        float fall=animation==null?0:fallFrame(animation,down,p.tickCount+e.getPartialTick());
        if(!down && fall<=0) FALLS.remove(p);
        if (down || fall>0) {
            if(!FangEngineMotion.owns(p) && !FangEngineMotion.powered(p))model.leftArmPose=model.rightArmPose=DOWN;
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
            // Both share the continuous side-hang transition. Beast keeps its own cadence.
            boolean beast=FeralWallMotion.beastClimbing(p);
            int visualMode=FeralClimb.climbVisualMode(mode);
            float travel=(float)(FeralClimb.vertical(visualMode)?Math.abs(p.getY()-p.yOld):
                Math.hypot(p.getX()-p.xOld,p.getZ()-p.zOld));
            float mantlePhase=-1;
            if(mode==5 && p==Minecraft.getInstance().player)mantlePhase=pullProgress(e.getPartialTick());
            if(mode!=0){
                var contact=p==Minecraft.getInstance().player?heldWall:
                    FeralClimb.renderWall(p);
                if(contact!=null)pose.wall=contact;
            }
            pose.wolverine=!beast && FeralAbility.clawsOut(p);
            pose.smoothHang=true;
            pose.step(p.tickCount+e.getPartialTick(),visualMode,travel,mantlePhase);
            if(!beast && mode!=0 && p==Minecraft.getInstance().player)
                pose.phase=WOLVERINE_FEEDBACK.phase(e.getPartialTick());
            if(mode==0 && pose.attach<.02f)CLIMB_POSES.remove(p);
            else {
                if(!WolverineWallPose.bound(p) && !FangEngineMotion.owns(p))model.leftArmPose=model.rightArmPose=CLIMB;

                if(pose.wall!=null){
                    float yaw=Mth.rotLerp(e.getPartialTick(),p.yBodyRotO,p.yBodyRot);
                    float smoothAttach=(float)dev.xgeneration.r6.R6Curve.SMOOTHERSTEP.evalClamped(pose.attach);
                    float angle=(Mth.wrapDegrees(yaw-pose.wall.toYRot())+(WolverineWallPose.bound(p)?58f:74f)*pose.turn)*smoothAttach;
                    e.getPoseStack().pushPose();
                    double plant=WolverineWallPose.bound(p)
                        ?-(.26+.11*pose.hang)*smoothAttach*(1-pose.pull*pose.pullTime)
                        :.036*smoothAttach*pose.hang;
                    e.getPoseStack().translate(pose.wall.getStepX()*plant,0,pose.wall.getStepZ()*plant);
                    e.getPoseStack().mulPose(Axis.YP.rotationDegrees(angle));
                    ALIGNED.add(p.getUUID());
                }
            }
        }
        if(!WolverineWallPose.bound(p) && !FangEngineMotion.owns(p) && model.leftArmPose!=CLIMB && model.rightArmPose!=CLIMB)FeralCombatClient.thirdPerson(e);
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void post(RenderPlayerEvent.Post e) {
        FeralCombatClient.endThirdPerson(e);
        var id=e.getEntity().getUUID();
        if(ALIGNED.remove(id))e.getPoseStack().popPose();
        if (COLLAPSED.remove(id)) e.getPoseStack().popPose();
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut e) {
        COLLAPSED.clear(); ALIGNED.clear(); FALLS.clear(); QUAD_POUNCES.clear();
        FeralClimb.clearClient();
        FeralWallCamera.clear();
        WolverineWallPose.clear();
        CLIMB_POSES.clear();
        clearGrip();
    }
}
