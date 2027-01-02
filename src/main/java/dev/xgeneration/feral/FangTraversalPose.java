package dev.xgeneration.feral;

import dev.xgeneration.combat.ActionLibrary;
import dev.xgeneration.r6.R6Bone;
import dev.xgeneration.r6.R6Clip;
import dev.xgeneration.r6.R6ClipSanitizer;
import dev.xgeneration.r6.R6Pose;
import dev.xgeneration.r6.R6Transform;
import dev.xgengine.core.EngineId;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;

import static dev.xgeneration.r6.R6Bone.*;

/** Pure pose targets for the shared Fang spring. No movement, camera, damage or input writes. */
final class FangTraversalPose {
    private FangTraversalPose() {}
    private enum Take {
        GUARD, GAIT, RUN, LEAP, WALL_HOLD, WALL_STRIDE, WALL_HANG, WALL_SLIDE, WALL_VAULT,
        RELAXED_IDLE, CROUCH_HOLD, CROUCH_GAIT, JUMP_RISE, JUMP_FALL, JUMP_LAND,
        VIEW_GAIT, VIEW_RUN, VIEW_LEAP, VIEW_WALL_HOLD, VIEW_WALL_STRIDE, VIEW_WALL_HANG, VIEW_WALL_SLIDE, VIEW_WALL_VAULT,
        VIEW_CROUCH_HOLD, VIEW_CROUCH_GAIT, VIEW_JUMP_RISE, VIEW_JUMP_FALL, VIEW_JUMP_LAND;
        final R6Clip clip;
        Take(){
            var id=new EngineId("xgeneration","fang/traversal/"+name().toLowerCase(java.util.Locale.ROOT));
            clip=R6Clip.load(ActionLibrary.data("engine_motion",id));
            if(!id.toString().equals(clip.id()) || !clip.isRootHorizontalInPlace(.0001)
                    || R6ClipSanitizer.audit(clip).hasSevereDiscontinuity())
                throw new IllegalStateException("Invalid Fang movement take: "+id);
        }
        R6Pose at(double cycle){return clip.sampleCurved(clip.length()*cycle);}
    }
    private static final double TAU=Math.PI*2;
    private static final R6Bone[] BODY={TORSO,RIGHT_UPPER_ARM,LEFT_UPPER_ARM,RIGHT_UPPER_LEG,LEFT_UPPER_LEG};
    private static R6Transform reflect(R6Transform t){
        return new R6Transform(-t.tx(),t.ty(),t.tz(),t.qx(),-t.qy(),-t.qz(),t.qw());
    }
    private static R6Pose mirrored(R6Pose p){
        return p.with(TORSO,reflect(p.get(TORSO)))
            .with(RIGHT_UPPER_ARM,reflect(p.get(LEFT_UPPER_ARM))).with(LEFT_UPPER_ARM,reflect(p.get(RIGHT_UPPER_ARM)))
            .with(RIGHT_UPPER_LEG,reflect(p.get(LEFT_UPPER_LEG))).with(LEFT_UPPER_LEG,reflect(p.get(RIGHT_UPPER_LEG)));
    }
    private static R6Pose body(R6Pose base,R6Pose p,double weight,double tuckRadians){
        R6Pose goal=base;
        for(var b:BODY)goal=goal.with(b,p.get(b));
        // Base head is already torso-local. Track the original look in world/body space
        // AFTER blending the torso, so neither gait nor partial wall attach doubles the compensation.
        return FangHeadPose.track(base,base.blend(goal,weight),tuckRadians);
    }
    private static R6Pose wall(FeralTraversalClient.ClimbPose s){
        double cycle=s.phase/TAU;
        double moving=Mth.clamp(s.pace*1.65,0,1);
        R6Pose p=Take.WALL_HOLD.at(0).blend(Take.WALL_STRIDE.at(cycle),moving);
        if(Math.abs(s.side)>.001){
            var turn=R6Transform.axisAngle(0,0,1,s.side*.09);
            p=p.with(TORSO,turn.compose(p.get(TORSO)));
        }
        if(s.hang>.001f){
            var hang=Take.WALL_HANG.at(0);
            p=p.blend(s.turn>=0?hang:mirrored(hang),s.hang);
        }
        if(s.sliding>.001f)p=p.blend(Take.WALL_SLIDE.at(0),s.sliding);
        if(s.pull>.001f)p=p.blend(Take.WALL_VAULT.at(s.pullTime),s.pull);
        // Authored contact targets are wall-relative. Counterrotate the torso so moving the hips
        // cannot drag the planted palm, which is especially visible in the one-handed hang.
        var inv=p.get(TORSO).inverse();
        return p.with(RIGHT_UPPER_ARM,inv.compose(p.get(RIGHT_UPPER_ARM)))
                .with(LEFT_UPPER_ARM,inv.compose(p.get(LEFT_UPPER_ARM)));
    }
    private static boolean permitted(AbstractClientPlayer p){
        return FangCombat.canSlash(p) && !p.isSleeping() && !p.isFallFlying() && !p.isInWater()
            && !p.isInLava() && !p.getAbilities().flying;
    }
    private static boolean inLeap(Player p,float frame){
        return frame>=0 && frame<1 && (!p.onGround() || frame<.12f);
    }
    static boolean special(Player p,float partial){
        return FeralTraversalClient.wallVisual(p) || FeralTraversalClient.quadPounce(p)
            || !FeralTraversalClient.quadPounceOrigin(p) && inLeap(p,FeralCombatClient.fangPounceFrame(p,partial));
    }
    private static boolean vanillaHandsBusy(AbstractClientPlayer p){
        var mc=Minecraft.getInstance();
        return p.swinging || p==mc.player && mc.gameMode!=null && mc.gameMode.isDestroying();
    }
    private static double gaitPhase(AbstractClientPlayer p,float partial){
        // Distance driven and continuous through a walk-to-run transition; no idle foot skating.
        return p.walkAnimation.position(partial)*.6662/TAU;
    }
    /**
     * Tick-driven authoring state. Previous/current targets always interpolate from the last
     * published target, even on a double jump, landing while sneaking, or a remote actor
     * crossing a render threshold. The shared engine spring adds visual inertia on top.
     */
    static final class Locomotion {
        private R6Pose previousBody,currentBody,previousView,currentView,launchBody,launchView,landBody,landView;
        private double crouchWeight,runWeight,clawWeight,fallBlend,peakFall,impactStrength;
        private int ageInAir,landingAge=-1;
        private boolean wasGround,leadRight,upwardLaunch;
        int lastTick=Integer.MIN_VALUE;

        void advance(boolean grounded,boolean crouching,boolean sprinting,double paws,
                     double speed,double phase,double velocityY,double clock) {
            boolean first=currentBody==null;
            var oldBody=currentBody;
            var oldView=currentView;
            speed=Mth.clamp(speed,0,1);
            crouchWeight=first?(crouching?1:0):approach(crouchWeight,crouching?1:0,.24);
            runWeight=first?(sprinting?1:0):approach(runWeight,sprinting?1:0,.24);
            clawWeight=first?Mth.clamp(paws,0,1):approach(clawWeight,Mth.clamp(paws,0,1),.24);
            double crouch=smooth(crouchWeight);
            double run=smooth(runWeight)*smooth((speed-.20)/.65);
            double stride=smooth(speed/.82);
            var idle=Take.RELAXED_IDLE.at(clock/64.).blend(Take.GUARD.at(clock/56.),smooth(clawWeight));
            double feral=smooth(clawWeight);
            var moving=relax(Take.GAIT.at(phase).blend(Take.RUN.at(phase),run),feral);
            var crouchedBody=relax(Take.CROUCH_HOLD.at(clock/44.).blend(Take.CROUCH_GAIT.at(phase),smooth(speed/.52)),feral);
            var groundBody=idle.blend(moving,stride).blend(crouchedBody,crouch);
            var viewIdle=R6Pose.IDENTITY.with(LEFT_UPPER_ARM,R6Transform.translation(0,-11,0));
            var viewMove=Take.VIEW_GAIT.at(phase).blend(Take.VIEW_RUN.at(phase),run);
            viewMove=viewMove.with(LEFT_UPPER_ARM,viewIdle.get(LEFT_UPPER_ARM).interpolate(viewMove.get(LEFT_UPPER_ARM),.30+.70*feral));
            var crouchedView=Take.VIEW_CROUCH_HOLD.at(clock/44.).blend(Take.VIEW_CROUCH_GAIT.at(phase),smooth(speed/.52));
            var groundView=viewIdle.blend(viewMove,stride).blend(crouchedView,crouch);
            if(grounded){
                if(!first&&!wasGround){
                    landBody=oldBody;landView=oldView;landingAge=0;
                    impactStrength=Mth.clamp((peakFall-.12)/.43,.16,.83);
                }
                if(landingAge>=0){
                    landingAge++;
                    double contact=smooth(landingAge/2.);
                    double recover=smooth((landingAge-1.5)/5.5);
                    double stage=Math.min(1,landingAge/7.);
                    var brace=groundBody.blend(Take.JUMP_LAND.at(stage),impactStrength);
                    var viewBrace=groundView.blend(Take.VIEW_JUMP_LAND.at(stage),impactStrength);
                    currentBody=landBody.blend(brace,contact).blend(groundBody,recover);
                    currentView=landView.blend(viewBrace,contact).blend(groundView,recover);
                    if(landingAge>=7){landingAge=-1;landBody=landView=null;}
                }else{
                    currentBody=groundBody;currentView=groundView;
                }
                peakFall=0;
            }else{
                if(first||wasGround){
                    launchBody=first?groundBody:oldBody;
                    launchView=first?groundView:oldView;
                    ageInAir=0;
                    peakFall=0;
                    upwardLaunch=velocityY>.055;
                    fallBlend=upwardLaunch?0:1;
                    leadRight=Math.cos(phase*TAU)>0;
                    landingAge=-1;landBody=landView=null;
                }
                ageInAir++;
                peakFall=Math.max(peakFall,-velocityY);
                // Transition around the apex, not only after a large downward speed.
                // Remote actors use observed position delta; falling off an edge skips the launch.
                double descent=smooth((.06-velocityY)/.17);
                fallBlend=upwardLaunch?approach(fallBlend,descent,.30):1;
                double riseTime=Mth.clamp(ageInAir/5.,0,1);
                double fallTime=Mth.clamp((ageInAir-1)/6.,0,1);
                var rising=Take.JUMP_RISE.at(riseTime);
                var falling=Take.JUMP_FALL.at(fallTime);
                var viewRise=Take.VIEW_JUMP_RISE.at(riseTime);
                var viewFall=Take.VIEW_JUMP_FALL.at(fallTime);
                if(!leadRight){rising=mirrored(rising);falling=mirrored(falling);}
                var airborne=relax(rising.blend(falling,fallBlend),feral);
                var airborneView=viewRise.blend(viewFall,fallBlend);
                double lift=smooth(ageInAir/(upwardLaunch?4.:5.));
                currentBody=launchBody.blend(airborne,lift);
                currentView=launchView.blend(airborneView,lift);
            }
            wasGround=grounded;
            previousBody=first?currentBody:oldBody;
            previousView=first?currentView:oldView;
        }

        // Only the view pose is mirrored for a left-hand camera. The physical jump lead is
        // already selected from the preceding gait, so changing the main hand cannot flip it.
        R6Pose pose(float partial,boolean view,boolean leftMain) {
            if(currentBody==null)return R6Pose.IDENTITY;
            var result=(view?previousView:previousBody).blend(view?currentView:currentBody,Mth.clamp(partial,0,1));
            return view&&leftMain?mirrored(result):result;
        }

        private static R6Pose relax(R6Pose pose,double claws){
            double ease=.22*(1-claws);
            for(var arm:new R6Bone[]{RIGHT_UPPER_ARM,LEFT_UPPER_ARM}){
                var hand=pose.get(arm);
                pose=pose.with(arm,hand.interpolate(R6Transform.IDENTITY,ease).withTranslation(hand.tx(),hand.ty(),hand.tz()));
            }
            return pose;
        }
        private static double approach(double from,double to,double step){
            return from+Mth.clamp(to-from,-step,step);
        }
    }

    private static final java.util.Map<AbstractClientPlayer,Locomotion> LOCOMOTION=new java.util.WeakHashMap<>();

    static boolean locomotionEligible(AbstractClientPlayer p){
        return FangEngineMotion.powered(p) && !FeralDowned.isDown(p) && !p.isRemoved()
            && !p.isSleeping() && !p.isPassenger() && !p.isFallFlying() && !p.isSwimming() && !p.isInWater()
            && !p.isInLava() && !p.getAbilities().flying && !p.onClimbable();
    }
    static void forget(Player p){LOCOMOTION.remove(p);}
    static void clear(){LOCOMOTION.clear();}
    static void tick(AbstractClientPlayer p){
        if(!locomotionEligible(p)){forget(p);return;}
        var state=LOCOMOTION.get(p);
        if(state==null || state.lastTick>p.tickCount || p.tickCount-state.lastTick>4){
            state=new Locomotion();LOCOMOTION.put(p,state);
        }
        if(state.lastTick==p.tickCount)return;
        state.lastTick=p.tickCount;
        boolean local=p==Minecraft.getInstance().player;
        double vy=local?p.getDeltaMovement().y:p.getY()-p.yOld;
        if(!Double.isFinite(vy))vy=0;
        state.advance(p.onGround(),p.isShiftKeyDown()||p.isCrouching(),p.isSprinting(),FangClaws.presence(p,1),
            p.walkAnimation.speed(1),gaitPhase(p,1),Mth.clamp(vy,-4,4),p.tickCount);
    }
    private static Locomotion motion(AbstractClientPlayer p){
        var m=LOCOMOTION.get(p);
        if(m==null){tick(p);m=LOCOMOTION.get(p);}
        return m;
    }
    /** Combat consumes the same lower-body/torso background as ordinary locomotion. */
    static R6Pose locomotion(AbstractClientPlayer p,float partial,R6Pose base,boolean confirmedAttack){
        if(!locomotionEligible(p))return null;
        double presence=FangClaws.presence(p,partial);
        if(presence<=0)return base; // Fully retracted is exactly native ordinary locomotion.
        var state=motion(p);
        if(state==null)return base;
        var target=state.pose(partial,false,false);
        if(!confirmedAttack && vanillaHandsBusy(p)){
            target=target.with(RIGHT_UPPER_ARM,base.get(RIGHT_UPPER_ARM))
                .with(LEFT_UPPER_ARM,base.get(LEFT_UPPER_ARM));
        }
        return body(base,target,smooth(presence),0);
    }
    static R6Pose sample(AbstractClientPlayer p,float partial,R6Pose base){
        if(permitted(p) && FeralTraversalClient.wallVisual(p)){
            var s=FeralTraversalClient.climbPose(p);
            return s==null?base:body(base,wall(s),s.attach,0);
        }
        float frame=FeralCombatClient.fangPounceFrame(p,partial);
        if(permitted(p) && !FeralTraversalClient.quadPounceOrigin(p) && inLeap(p,frame)){
            var pose=Take.LEAP.at(frame);
            if(p.getMainArm()==HumanoidArm.LEFT)pose=mirrored(pose);
            double aim=Math.toRadians(Mth.clamp(FeralCombatClient.fangPouncePitch(p),-75f,75f))
                *.58*Math.sin(frame*Math.PI);
            var tilt=R6Transform.axisAngle(1,0,0,aim);
            pose=pose.with(RIGHT_UPPER_ARM,tilt.compose(pose.get(RIGHT_UPPER_ARM)))
                     .with(LEFT_UPPER_ARM,tilt.compose(pose.get(LEFT_UPPER_ARM)));
            // A slight, continuous chin tuck adds weight to the leap without changing real aim.
            return body(base,pose,1,Math.toRadians(8)*Math.sin(frame*Math.PI));
        }
        return locomotion(p,partial,base,false);
    }
    private static double smooth(double v){v=Mth.clamp(v,0,1);return v*v*(3-2*v);}

    /** Background independent of the current accepted strike/wall/pounce overlay. */
    static R6Pose backgroundHands(AbstractClientPlayer p,float partial,R6Pose base){
        if(p!=Minecraft.getInstance().player || !locomotionEligible(p))return base;
        var state=motion(p);
        return state==null?base:base.blend(state.pose(partial,true,p.getMainArm()==HumanoidArm.LEFT),smooth(FangClaws.presence(p,partial)));
    }

    /** First-person takes live in camera-relative model pixels, NOT the world-space arm skeleton. */
    static R6Pose hands(AbstractClientPlayer p,float partial,R6Pose base){
        if(p!=Minecraft.getInstance().player || !locomotionEligible(p))return null;
        int mode=FeralTraversalClient.gripMode();
        if(permitted(p) && mode!=0){
            double phase=FeralTraversalClient.gripPhase(partial)/TAU;
            if(mode==5)return Take.VIEW_WALL_VAULT.at(FeralTraversalClient.pullProgress(partial));
            if(mode==1 || mode==6){
                var hanging=Take.VIEW_WALL_HANG.at(0);
                return mode==6?hanging:mirrored(hanging);
            }
            if(mode==FeralClimb.CLAW_SLIDE)return Take.VIEW_WALL_SLIDE.at(0);
            if(mode==FeralClimb.FRONT_HANG)return Take.VIEW_WALL_HOLD.at(0);
            return Take.VIEW_WALL_STRIDE.at(phase);
        }
        float frame=FeralCombatClient.fangPounceFrame(p,partial);
        if(permitted(p) && !FeralTraversalClient.quadPounceOrigin(p) && inLeap(p,frame)){
            var pose=Take.VIEW_LEAP.at(frame);
            return p.getMainArm()==HumanoidArm.RIGHT?pose:mirrored(pose);
        }
        if(vanillaHandsBusy(p)||FangClaws.presence(p,partial)<=0)return null;
        var state=motion(p);
        return state==null?base:base.blend(state.pose(partial,true,p.getMainArm()==HumanoidArm.LEFT),smooth(FangClaws.presence(p,partial)));
    }
}