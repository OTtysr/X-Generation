package dev.xgeneration.feral;

import dev.xgeneration.combat.ActionLibrary;
import dev.xgeneration.r6.*;
import dev.xgeneration.r6.client.R6RenderBridge;
import dev.xgengine.core.EngineId;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;

import static dev.xgeneration.r6.R6Bone.*;

/** The planted arm is level in wall space even when the torso leans away. */
final class WolverineWallPose {
    private static final int RELEASE_TICKS = 14;
    private static final class Entry {
        final R6RenderBridge.Binding binding;
        int releaseTick = -1;
        boolean exitImpulsed;
        Entry(R6RenderBridge.Binding binding){this.binding=binding;}
    }
    private static final Map<AbstractClientPlayer,Entry> BINDINGS=new HashMap<>();
    private static final R6Clip STRIDE=load("wall_stride"), BRACE=load("wall_brace"), VAULT=load("wall_vault");

    private static R6Clip load(String name){
        var id=new EngineId("xgeneration","feral/"+name);
        var clip=R6Clip.load(ActionLibrary.data("engine_motion",id));
        if(!clip.id().equals(id.toString()) || R6ClipSanitizer.audit(clip).hasSevereDiscontinuity())
            throw new IllegalStateException("Invalid wall motion "+id);
        return clip;
    }

    static void tick(Minecraft mc){
        BINDINGS.entrySet().removeIf(entry->{
            var p=entry.getKey();
            var data=entry.getValue();
            if(p.isRemoved() || p.level()!=mc.level || !eligible(p)){
                data.binding.close();
                return true;
            }
            if(FeralTraversalClient.wallVisual(p)){
                data.releaseTick=-1;
                data.exitImpulsed=false;
                return false;
            }
            // 取消爬墙后保留短窗，让 SDK 0.28.0 R6PoseSpring 完成从墙面姿态到原版站姿的丝滑回弹过渡
            if(data.releaseTick<0)data.releaseTick=p.tickCount;
            if(p.tickCount-data.releaseTick<RELEASE_TICKS)return false;
            data.binding.close();
            return true;
        });
        if(mc.level!=null)for(var p:mc.level.players()){
            if(FeralTraversalClient.wallVisual(p) && eligible(p))
                BINDINGS.computeIfAbsent(p,actor->new Entry(R6RenderBridge.bindSpringLayeredAction(actor,
                    R6PoseMode.ADAPTIVE,R6PoseSpring.Profile.CRISP_COMBAT,
                    R6PoseSpring.Profile.SILKY_ELASTIC,WolverineWallPose::sample)));
        }
    }

    private static boolean eligible(AbstractClientPlayer p){
        return FeralAbility.clawsOut(p) && !FeralWallMotion.fangClimbing(p) && !FangEngineMotion.owns(p) && !FeralWallMotion.beastClimbing(p);
    }

    static boolean bound(net.minecraft.world.entity.player.Player player){return BINDINGS.containsKey(player);}

    static boolean climbing(net.minecraft.world.entity.player.Player player){
        var entry=BINDINGS.get(player);
        return entry!=null && entry.releaseTick<0 && FeralTraversalClient.wallVisual(player);
    }

    static void releaseIfDetached(AbstractClientPlayer player){
        var entry=BINDINGS.get(player);
        if(entry!=null && entry.releaseTick>=0){
            entry.binding.close();
            BINDINGS.remove(player);
        }
    }

    static void clear(){
        BINDINGS.values().forEach(entry->entry.binding.close());
        BINDINGS.clear();
    }

    private static R6Pose sample(AbstractClientPlayer player,float partial,R6Pose base,R6PoseSpring spring){
        var entry=BINDINGS.get(player);
        if(!FeralTraversalClient.wallVisual(player)){
            if(entry!=null && !entry.exitImpulsed){
                entry.exitImpulsed=true;
                if(spring!=null)spring.impulseActionExit(0.45);
            }
            return null;
        }
        var state=FeralTraversalClient.climbPose(player);
        if(state==null)return null;
        double cycle=state.phase/(2*Math.PI);
        double travel=Math.min(1,state.pace*2)*(1-state.sliding);
        var pose=STRIDE.sampleCurved(STRIDE.length()*cycle);
        var rest=R6Pose.IDENTITY;
        for(int side=1;side>=-1;side-=2){
            var arm=side==1?RIGHT_UPPER_ARM:LEFT_UPPER_ARM;
            var leg=side==1?RIGHT_UPPER_LEG:LEFT_UPPER_LEG;
            var palm=R6Transform.axisAngle(0,1,0,side*Math.toRadians(10))
                .compose(R6Transform.axisAngle(1,0,0,-Math.PI/2))
                .compose(R6Transform.axisAngle(0,1,0,-side*Math.PI/2));
            double pitch=-53+side*(17+state.sliding*20);
            rest=rest.with(arm,palm).with(leg,R6Transform.axisAngle(1,0,0,Math.toRadians(pitch)));
        }
        rest=rest.with(TORSO,R6Transform.axisAngle(1,0,0,Math.toRadians(-15)));
        pose=rest.blend(pose,travel);
        if(state.hang>0){
            var grip=BRACE.sampleCurved((player.tickCount+partial)/20.0);
            pose=pose.blend(state.turn<0?WolverineStrike.mirror(grip):grip,state.hang);
        }
        if(state.pull>0)pose=pose.blend(VAULT.sampleCurved(state.pullTime*VAULT.length()),state.pull);
        var inverse=pose.get(TORSO).inverse();
        pose=pose.with(RIGHT_UPPER_ARM,inverse.compose(pose.get(RIGHT_UPPER_ARM)))
            .with(LEFT_UPPER_ARM,inverse.compose(pose.get(LEFT_UPPER_ARM)))
            .with(HEAD,inverse.compose(base.get(HEAD)));
        return base.blend(pose,state.attach);
    }
}
