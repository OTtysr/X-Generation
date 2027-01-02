package dev.xgeneration.feral;

import dev.xgeneration.combat.ActionLibrary;
import dev.xgeneration.r6.*;
import dev.xgeneration.r6.client.R6RenderBridge;
import dev.xgengine.core.EngineId;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.player.Player;

import static dev.xgeneration.r6.R6Bone.*;

/** One spring per actor, including consecutive opposite-hand cuts. No client hit events. */
final class WolverineStrike {
    private static final Map<AbstractClientPlayer,WolverineStrike> ACTIVE=new HashMap<>();
    private static final Map<String,ActionLibrary.Take> TAKES=new HashMap<>();
    private static final R6Curve TEMPO=R6Curve.cubicBezier(.27,.32,.69,.77);
    private final R6RenderBridge.Binding binding;
    private ActionLibrary.Take take;
    private R6MonotonicClock clock;
    private String name;
    private int start;
    private boolean left, special;
    private float pitch;

    private WolverineStrike(AbstractClientPlayer player){
        binding=R6RenderBridge.bindSpringLayeredAction(player,R6PoseMode.ADAPTIVE,
            R6PoseSpring.Profile.CRISP_COMBAT,R6PoseSpring.Profile.SILKY_ELASTIC,this::sample);
    }

    static void play(Player player,String name,boolean right,float pitch){
        if(!(player instanceof AbstractClientPlayer p) || WolverineWallPose.climbing(p) || FangCombat.canSlash(p) || FangEngineMotion.owns(p))return;
        WolverineWallPose.releaseIfDetached(p);
        var current=ACTIVE.get(p);
        boolean skill=name.equals("spin")||name.equals("pounce");
        if(!skill && current!=null && current.special && current.live(p))return;
        var next=TAKES.computeIfAbsent(name,key->{
            var asset=ActionLibrary.take(new EngineId("xgeneration","feral/"+key));
            asset.verifyVisual();
            if(R6ClipSanitizer.audit(asset.clip()).hasSevereDiscontinuity())
                throw new IllegalStateException("Discontinuous claw clip: "+key);
            return asset;
        });
        var actor=ACTIVE.computeIfAbsent(p,WolverineStrike::new);
        actor.name=name;
        actor.take=next;
        actor.special=skill;
        actor.left=!right;
        actor.pitch=pitch;
        actor.start=p.tickCount;
        actor.clock=new R6MonotonicClock(next.clip().length(),false,
            p==Minecraft.getInstance().player?R6MonotonicClock.Settings.local():R6MonotonicClock.Settings.remote());
        actor.clock.reset(0,System.nanoTime());
    }

    private boolean live(Player p){return p.tickCount-start<take.action().durationTicks();}

    static boolean playing(Player p){
        var actor=ACTIVE.get(p);
        return actor!=null && actor.live(p);
    }

    private R6Pose sample(AbstractClientPlayer p,float partial,R6Pose base,R6PoseSpring spring){
        if(!live(p))return null;
        double tick=Math.min(take.action().durationTicks(),seconds(p,partial)*20);
        var pose=take.action().sampleCurved(tick,left?mirror(base):base,TEMPO);
        if(pitch!=0){
            double aim=Math.toRadians(pitch)*.55*Math.sin(Math.PI*clock.progress());
            var offset=R6Transform.axisAngle(1,0,0,aim);
            pose=pose.with(RIGHT_UPPER_ARM,offset.compose(pose.get(RIGHT_UPPER_ARM)))
                     .with(LEFT_UPPER_ARM,offset.compose(pose.get(LEFT_UPPER_ARM)));
        }
        return left?mirror(pose):pose;
    }

    private double seconds(AbstractClientPlayer p,float partial){
        long now=System.nanoTime();
        double age=Math.max(0,p.tickCount-start+partial)/20.0;
        if(Minecraft.getInstance().isPaused())clock.reset(clock.positionSeconds(),now);
        clock.syncAuthoritative(age,now);
        return clock.advanceNanos(now);
    }

    static R6Pose hands(AbstractClientPlayer p,float partial,R6Bone off,R6Transform lowered){
        var actor=ACTIVE.get(p);
        if(actor==null || !actor.live(p))return null;
        double time=actor.seconds(p,partial);
        var pose=WolverineHands.clip(actor.name).sampleWarped(time,TEMPO);
        if(actor.left)pose=mirror(pose);
        boolean offStrike=actor.left==(off==LEFT_UPPER_ARM);
        double u=actor.clock.progress();
        double show=actor.special||offStrike?R6Curve.SMOOTHSTEP.evalClamped(Math.min(u/.23,(1-u)/.26)):0;
        return pose.with(off,lowered.interpolate(pose.get(off),show));
    }

    private static R6Transform reflect(R6Transform t){
        return new R6Transform(-t.tx(),t.ty(),t.tz(),t.qx(),-t.qy(),-t.qz(),t.qw());
    }

    static R6Pose mirror(R6Pose pose){
        return pose.with(TORSO,reflect(pose.get(TORSO)))
            .with(LEFT_UPPER_ARM,reflect(pose.get(RIGHT_UPPER_ARM)))
            .with(RIGHT_UPPER_ARM,reflect(pose.get(LEFT_UPPER_ARM)))
            .with(LEFT_UPPER_LEG,reflect(pose.get(RIGHT_UPPER_LEG)))
            .with(RIGHT_UPPER_LEG,reflect(pose.get(LEFT_UPPER_LEG)));
    }

    static void tick(Minecraft mc){
        ACTIVE.entrySet().removeIf(entry->{
            var p=entry.getKey();
            var actor=entry.getValue();
            if(mc.level==p.level() && !p.isRemoved() && p.isAlive() && !p.isSpectator()
                    && FeralAbility.clawsOut(p) && !FangCombat.canSlash(p) && !FangEngineMotion.owns(p) && !FeralDowned.isDown(p) && !FeralTraversalClient.wallVisual(p)
                    && !p.isUsingItem() && p.getOffhandItem().isEmpty()
                    && p.tickCount-actor.start<actor.take.action().durationTicks()+12)return false;
            actor.binding.close();
            return true;
        });
    }

    static void clear(){
        ACTIVE.values().forEach(actor->actor.binding.close());
        ACTIVE.clear();
    }
}
