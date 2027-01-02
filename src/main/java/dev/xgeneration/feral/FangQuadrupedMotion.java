package dev.xgeneration.feral;

import dev.xgeneration.combat.ActionLibrary;
import dev.xgeneration.r6.R6Bone;
import dev.xgeneration.r6.R6Clip;
import dev.xgeneration.r6.R6ClipSanitizer;
import dev.xgeneration.r6.R6Pose;
import dev.xgeneration.r6.R6Transform;
import dev.xgengine.core.EngineId;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;

import static dev.xgeneration.r6.R6Bone.*;

/** Cosmetic, distance-clocked four-foot sprint. Physics and combo authority are separate. */
final class FangQuadrupedMotion {
    private FangQuadrupedMotion(){}
    private static final double STRIDE_BLOCKS=2.70;
    private static final Map<Player,State> ACTORS=new WeakHashMap<>();
    private static final R6Bone[] BONES={PELVIS,TORSO,RIGHT_UPPER_ARM,RIGHT_LOWER_ARM,LEFT_UPPER_ARM,
        LEFT_LOWER_ARM,RIGHT_HAND,LEFT_HAND,RIGHT_UPPER_LEG,RIGHT_LOWER_LEG,LEFT_UPPER_LEG,LEFT_LOWER_LEG};
    private static final class Take {
        static final R6Clip GALLOP=load("gallop",true);
        static final R6Clip JUMP=load("jump",false);
        static final R6Clip POUNCE=load("pounce",false);
        private static R6Clip load(String name,boolean loop){
            var id=new EngineId("xgeneration","fang/quadruped/"+name);
            var clip=R6Clip.load(ActionLibrary.data("engine_motion",id));
            if(!clip.id().equals(id.toString())||clip.loop()!=loop||!clip.isRootHorizontalInPlace(.0001)
                    ||R6ClipSanitizer.audit(clip).hasSevereDiscontinuity())
                throw new IllegalStateException("Invalid Fang quadruped take: "+id);
            return clip;
        }
    }
    static final class State {
        double x,z,phase,previousPhase,weight,previousWeight;
        double jumpWeight,previousJumpWeight,jumpPhase,previousJumpPhase;
        int flightState,lastTick,lastQuadTick=Integer.MIN_VALUE;
        State(double x,double z,int tick){this.x=x;this.z=z;lastTick=tick-1;}
        void advance(double nextX,double nextZ,int tick,boolean running){
            if(tick<=lastTick)return;
            double delta=Math.hypot(nextX-x,nextZ-z);
            x=nextX;z=nextZ;lastTick=tick;
            previousWeight=weight;previousPhase=phase;
            if(!Double.isFinite(delta)||delta>1.4)delta=0; // Don't spin up on teleports.
            if(running)lastQuadTick=tick;
            boolean moving=running&&delta>.012;
            // Keep the crouched run silhouette during a brief server interpolation pause;
            // freeze the stride when there's no measured movement.
            if(running&&moving)weight=Math.min(1,weight+.23);
            else if(!running)weight=Math.max(0,weight-.26);
            else if(weight>0&&delta<.012)weight=Math.max(0,weight-.09);
            if((running||weight>0)&&delta>.012)phase+=delta/STRIDE_BLOCKS;
        }
        /** Accepted flight is independent of the ground sprint lease. Interpolate all
         * stage changes without resetting the current visual pose on a late packet. */
        void advanceFlight(int accepted,double age){
            previousJumpWeight=jumpWeight;previousJumpPhase=jumpPhase;
            age=Double.isFinite(age)?Math.max(0,age):0;
            if(accepted==1){
                if(flightState!=1){
                    jumpPhase=previousJumpPhase=0;
                }
                // The higher native leap typically takes ~13–14 ticks; hold preparation
                // at .82 on a longer fall rather than playing the landing before contact.
                double target=.82*Mth.clamp((age+1)/14.,0,1);
                jumpPhase=Math.max(jumpPhase,Math.min(target,jumpPhase+.15));
                jumpWeight=Math.min(1,jumpWeight+.44);
            }else if(accepted==2){
                if(flightState==0&&jumpWeight<=.001)jumpPhase=previousJumpPhase=.82;
                double target=.82+.18*Mth.clamp((age+1)/6.,0,1);
                jumpPhase=Math.max(jumpPhase,Math.min(target,jumpPhase+.20));
                double desired=age<2?1:1-Mth.clamp((age-2)/4.,0,1);
                jumpWeight+=Mth.clamp(desired-jumpWeight,-.36,.44);
            }else{
                jumpWeight=Math.max(0,jumpWeight-.30);
                if(jumpWeight>0)jumpPhase=Math.min(1,jumpPhase+.12);
            }
            flightState=accepted;
        }
        double jumpAt(float partial){return mix(previousJumpPhase,jumpPhase,partial);}
        double jumpStrength(float partial){return smooth(mix(previousJumpWeight,jumpWeight,partial));}
        double phase(float partial){return Mth.lerp(Mth.clamp((double)partial,0,1),previousPhase,phase);}
        double weight(float partial){
            double w=Mth.lerp(Mth.clamp((double)partial,0,1),previousWeight,weight);
            return w*w*(3-2*w);
        }
    }
    static void tick(AbstractClientPlayer p){
        if(p==null||!p.isAlive()||p.isRemoved()||p.isSpectator()){forget(p);return;}
        var state=ACTORS.get(p);
        if(state==null||state.lastTick>p.tickCount||p.tickCount-state.lastTick>5){
            state=new State(p.getX(),p.getZ(),p.tickCount);ACTORS.put(p,state);
        }
        boolean claws=FangCombat.canSlash(p);
        if(!claws)state.lastQuadTick=Integer.MIN_VALUE;
        boolean active=claws&&FangQuadrupedClient.active(p)&&p.onGround()&&!p.isUsingItem()&&!p.isPassenger()
            &&p.getMainHandItem().isEmpty()&&p.getOffhandItem().isEmpty()&&!FeralDowned.isDown(p)
            &&!p.isSleeping()&&!p.isInWater()&&!p.isInLava()&&!p.isFallFlying()&&!p.getAbilities().flying
            &&!p.onClimbable()&&!FeralTraversalClient.wallVisual(p);
        int previousTick=state.lastTick;
        state.advance(p.getX(),p.getZ(),p.tickCount,active);
        // Authoritative synced phase/age includes a brief bounded local launch prediction;
        // release of W/sprint/sneak cannot prematurely cancel the aerial animation.
        if(previousTick!=state.lastTick)state.advanceFlight(claws?FangQuadrupedClient.flightPhase(p):0,claws?FangQuadrupedClient.flightAge(p,0):0);
    }
    static double phase(Player p,float partial){
        var state=ACTORS.get(p);return state==null?0:state.phase(partial);
    }
    static double weight(Player p,float partial){
        var state=ACTORS.get(p);return state==null?0:state.weight(partial)*visualPresence(p,partial);
    }
    static double jumpPhase(Player p,float partial){
        var state=ACTORS.get(p);return state==null?0:state.jumpAt(partial);
    }
    static double jumpWeight(Player p,float partial){
        var state=ACTORS.get(p);return state==null?0:state.jumpStrength(partial)*visualPresence(p,partial);
    }
    /** Render-only wrist articulation. A contact is fully spread/flat only
     * during the supported portion; toe-off and midair gradually release it. */
    static float palmPlant(Player p,boolean right,float partial){
        var state=ACTORS.get(p);
        if(state==null)return 0;
        double cycle=phase(p,partial)-(right?0:.105);
        cycle-=Math.floor(cycle);
        double support=cycle<.40?smooth(Math.min(cycle/.065,(.40-cycle)/.095)):0;
        double jump=jumpWeight(p,partial);
        double ground=weight(p,partial)*(.40+.60*support)*(1-jump);
        double landing=state.flightState==2&&p.onGround()?jump*smooth((jumpPhase(p,partial)-.76)/.10):0;
        return (float)Mth.clamp(Math.max(ground,landing),0,1);
    }
    private static double visualPresence(Player p,float partial){
        return p instanceof AbstractClientPlayer actor?smooth(FangClaws.presence(actor,partial)):0;
    }
    private static double smooth(double w){w=Mth.clamp(w,0,1);return w*w*(3-2*w);}
    private static double mix(double a,double b,float partial){return Mth.lerp(Mth.clamp((double)partial,0,1),a,b);}
    // Visual compatibility packets without explicit origin never infer a quad
    // attack from speed or raw key bindings.
    static boolean recentlyQuadruped(Player p){
        if(p==null||!FangCombat.canSlash(p))return false;
        if(FangQuadrupedClient.active(p))return true;
        var s=ACTORS.get(p);
        if(s==null)return false;
        long elapsed=(long)p.tickCount-s.lastQuadTick;
        return s.lastQuadTick!=Integer.MIN_VALUE && (elapsed>=0&&elapsed<=5 || s.jumpStrength(0)>.25);
    }
    static void forget(Player p){ACTORS.remove(p);}
    static void clear(){ACTORS.clear();}
    static R6Pose blend(AbstractClientPlayer p,float partial,R6Pose nativeBase,R6Pose upright){
        return blendAtLeast(p,partial,nativeBase,upright,0);
    }
    /** Keep continuously advancing gait/air state even while a server-accepted
     * quadruped strike briefly owns the front limb. Never change motion physics. */
    static R6Pose blendAtLeast(AbstractClientPlayer p,float partial,R6Pose nativeBase,R6Pose upright,double minimum){
        if(upright==null)return null;
        var ground=groundAtLeast(p,partial,nativeBase,upright,minimum);
        return jumpPose(nativeBase,ground,jumpPhase(p,partial),jumpWeight(p,partial));
    }
    private static R6Pose groundAtLeast(AbstractClientPlayer p,float partial,R6Pose nativeBase,R6Pose upright,double minimum){
        return pose(nativeBase,upright,phase(p,partial),Math.max(weight(p,partial),minimum));
    }
    static double pounceCarry(double phase){
        return .92*smooth((1-phase)/.20);
    }
    private static double pounceEnvelope(double phase){
        return smooth(Math.min(phase/.09,(1-phase)/.16));
    }
    /** Explicit combat-skill origin: keep the accepted low stance during launch and
     * fade back to the live gallop or ordinary stance after real touchdown. */
    static R6Pose skillPounce(AbstractClientPlayer p,float partial,R6Pose nativeBase,R6Pose upright,double phase,float pitch){
        var ground=groundAtLeast(p,partial,nativeBase,upright,pounceCarry(phase));
        return pouncePose(nativeBase,ground,phase,pounceEnvelope(phase),pitch);
    }
    static R6Pose pouncePose(R6Pose nativeBase,R6Pose background,double phase,double weight,float pitch){
        weight=Mth.clamp(weight,0,1);
        if(weight<=0)return background;
        phase=Mth.clamp(phase,0,1);
        var motion=Take.POUNCE.sampleCurved(Take.POUNCE.length()*phase);
        var target=background;
        for(var bone:BONES)target=target.with(bone,motion.get(bone));
        double aim=Math.toRadians(Mth.clamp(pitch,-65f,65f))*.42*Math.sin(Math.PI*phase);
        var parent=target.get(TORSO).withTranslation(0,0,0);
        var swivel=parent.inverse().compose(R6Transform.axisAngle(1,0,0,aim)).compose(parent);
        for(var bone:new R6Bone[]{RIGHT_UPPER_ARM,LEFT_UPPER_ARM}){
            var original=target.get(bone);
            target=target.with(bone,swivel.compose(original).withTranslation(original.tx(),original.ty(),original.tz()));
        }
        return FangHeadPose.track(nativeBase,background.blend(target,weight),
            Math.toRadians(5)*Math.sin(Math.PI*phase)*weight);
    }

    static R6Pose jumpPose(R6Pose nativeBase,R6Pose background,double phase,double weight){
        weight=Mth.clamp(weight,0,1);
        if(weight<=0)return background;
        phase=Mth.clamp(phase,0,1);
        var motion=Take.JUMP.sampleCurved(Take.JUMP.length()*phase);
        var target=background;
        for(var bone:BONES)target=target.with(bone,motion.get(bone));
        return FangHeadPose.track(nativeBase,background.blend(target,weight),
            Math.toRadians(3)*Math.sin(Math.PI*phase)*weight);
    }
    /** Full blend endpoint is an authored skeleton; weight zero is exactly ordinary locomotion. */
    static R6Pose pose(R6Pose nativeBase,R6Pose upright,double phase,double weight){
        weight=Mth.clamp(weight,0,1);
        if(weight<=0)return upright;
        var clip=Take.GALLOP;
        var motion=clip.sampleCurved(clip.length()*phase);
        var target=upright;
        for(var bone:BONES)target=target.with(bone,motion.get(bone));
        // Keep the original look even as the chest rotates almost horizontal.
        // A slight chin tuck suits the powerful running stance.
        return FangHeadPose.track(nativeBase,upright.blend(target,weight),Math.toRadians(4)*weight);
    }
}
