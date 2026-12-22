package dev.xgeneration.magneto;

import dev.xgeneration.XGeneration;
import dev.xgeneration.magneto.MagnetoSpikeSync.Cue;
import dev.xgeneration.magneto.MagnetoSpikeSync.Kind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.entity.PartEntity;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Bounded, server-swept virtual spikes. Clients render confirmed positions but never decide hits. */
@Mod.EventBusSubscriber(modid=XGeneration.ID)
public final class MagnetoSpikeVolley {
    private static final Map<UUID,Volley> ACTIVE=new HashMap<>();
    private static final int MAX_VOLLEYS=64, MAX_PIERCE=3;
    private static final double EPS=1e-8, SPEED=1.85;
    private static int serial;
    private static final class Volley {
        final ServerLevel world;final UUID caster;final int actor,id,count;
        final List<Spike> spikes=new ArrayList<>(5);
        final Set<UUID> paid=new HashSet<>(15);
        long tick,wallSound=Long.MIN_VALUE;boolean mastered;
        Volley(ServerPlayer p,int count){
            this.world=p.serverLevel();this.caster=p.getUUID();this.actor=p.getId();this.count=count;this.tick=world.getGameTime();
            if(serial==Integer.MAX_VALUE)serial=0;this.id=++serial;
        }
    }
    private static final class Spike {
        final int index,mass;final Vec3 dir;final Set<UUID> seen=new HashSet<>(3);
        Vec3 pos;double remaining;boolean done;
        Spike(int index,int mass,Vec3 pos,Vec3 dir,double reach){this.index=index;this.mass=mass;this.pos=pos;this.dir=dir;remaining=reach;}
    }
    public record FlightView(int volleyId,int index,int count,int mass,Vec3 tip,Vec3 direction,int contacts){}
    public static List<FlightView> views(ServerPlayer actor){
        var v=ACTIVE.get(actor.getUUID());
        if(v==null || v.world!=actor.serverLevel()||v.actor!=actor.getId())return List.of();
        return v.spikes.stream().filter(s->!s.done)
            .map(s->new FlightView(v.id,s.index,v.count,s.mass,s.pos,s.dir,s.seen.size())).toList();
    }
    private record Contact(Entity body,Entity root,Vec3 at){}
    private MagnetoSpikeVolley(){}

    public static boolean launch(ServerPlayer actor,int totalMass,int capacity){
        if(actor==null || totalMass<=0 || totalMass>capacity || (capacity!=300 && capacity!=600)
                || ACTIVE.containsKey(actor.getUUID()) || ACTIVE.size()>=MAX_VOLLEYS
                || !MagnetoPreview.hasMagneticPower(actor) || actor.containerMenu!=actor.inventoryMenu
                || actor.server.getPlayerList().getPlayer(actor.getUUID())!=actor)return false;
        ServerLevel w=actor.serverLevel();Vec3 eye=actor.getEyePosition(), look=actor.getLookAngle().normalize();
        if(!finite(eye)||!finite(look)||look.lengthSqr()<.99)return false;
        var cell=net.minecraft.core.BlockPos.containing(eye);
        if(!w.hasChunkAt(cell)||!w.getWorldBorder().isWithinBounds(cell))return false;
        int count=MagneticGather.spikeCount(totalMass);
        if(count<1||count>5)return false;
        double range=MagnetoSpikeGeometry.range(totalMass);
        double aimDistance=MagnetoSpikeGeometry.aimDistance(actor,1,range);
        var volley=new Volley(actor,count);
        var cues=new ArrayList<Cue>(count);
        for(int i=0;i<count;i++){
            Vec3 tip=MagnetoSpikeGeometry.heldTip(actor,1,i,count,MagnetoGatherFx.spikeSeed(actor));
            Vec3 dir=MagnetoSpikeGeometry.volleyDirection(tip,eye,look,actor.getYRot(),i,count,aimDistance);
            Vec3 offset=tip.subtract(eye);double along=offset.dot(dir);
            double reach=Math.sqrt(Math.max(0,range*range-offset.lengthSqr()+along*along))-along;
            if(!finite(tip)||!finite(dir)||reach<EPS)return false;
            var s=new Spike(i,MagnetoSpikeGeometry.pieceMass(totalMass,i,count),tip,dir,reach);
            volley.spikes.add(s);cues.add(cue(volley,s,Kind.LAUNCH,tip,tip));
        }
        ACTIVE.put(actor.getUUID(),volley);
        MagnetoSpikeSync.send(w,cues);
        MagnetoSpikeAudio.launch(actor,count);
        return true;
    }
    private static boolean valid(ServerPlayer a,Volley v){
        return a!=null && a.getId()==v.actor && a.serverLevel()==v.world
            && ACTIVE.get(v.caster)==v && MagnetoPreview.hasMagneticPower(a);
    }
    private static boolean finite(Vec3 a){return a!=null&&Double.isFinite(a.lengthSqr());}
    private static Cue cue(Volley v,Spike s,Kind k,Vec3 prev,Vec3 cur){
        return new Cue(k,v.id,v.caster,v.actor,s.index,v.count,s.mass,prev,cur,s.dir);
    }
    private static void end(Volley v,Spike s,Kind kind,Vec3 at,List<Cue> events){
        events.add(cue(v,s,kind,s.pos,at));s.pos=at;s.done=true;
    }
    private static void credit(Volley v,ServerPlayer p){
        if(!v.mastered && valid(p,v)){v.mastered=true;MagnetoProgression.recordGatherHit(p);}
    }
    private static Contact first(ServerLevel w,ServerPlayer actor,Vec3 from,Vec3 end,boolean wall,Set<UUID> ignored){
        double toWall=from.distanceToSqr(end);if(toWall<EPS)return null;
        Contact best=null;double distance=Double.POSITIVE_INFINITY;
        // Actual box contact only: no radius inflation that could hit around block corners.
        for(var obj:w.getEntities(actor,new AABB(from,end).inflate(.01),e->e.isAlive()&&e.isPickable()&&!e.isSpectator()
                && !(e instanceof ItemEntity) && (e.getRootVehicle()!=actor.getRootVehicle()||e.canRiderInteract()))){
            var root=obj instanceof PartEntity<?> part?part.getParent():obj;
            if(root==actor||ignored.contains(root.getUUID()))continue;
            var box=obj.getBoundingBox();
            Vec3 edge=box.contains(from)?from:box.clip(from,end).orElse(null);
            if(edge==null)continue;
            double d=from.distanceToSqr(edge);
            if((wall&&d>=toWall-EPS)||d>distance||d==distance&&best!=null&&obj.getId()>=best.body.getId())continue;
            best=new Contact(obj,root,edge);distance=d;
        }
        return best;
    }
    private static boolean hurt(ServerPlayer actor,Volley v,Spike s,Contact c,Mob target){
        if(MinecraftForge.EVENT_BUS.post(new AttackEntityEvent(actor,target))||!valid(actor,v)
            ||!MagneticGather.hostileMob(actor,target)||c.body.isRemoved()||c.body.level()!=v.world||target.level()!=v.world)return false;
        float before=target.getHealth(),abs=target.getAbsorptionAmount();
        return c.body.hurt(actor.damageSources().thrown(actor,actor),MagnetoSpikeGeometry.damage(s.mass,s.seen.size()-1))
            && (target.getHealth()<before||target.getAbsorptionAmount()<abs);
    }
    private static void advance(ServerPlayer actor,Volley v,Spike s,List<Cue> events){
        double step=Math.min(SPEED,s.remaining);
        Vec3 last=s.pos,next=MagneticGather.loadedEnd(v.world,last,s.dir,step),cursor=last;
        double length=last.distanceTo(next);s.remaining-=length;
        // Re-evaluate both walls and hitboxes after native damage callbacks; each pass consumes a unique target or returns.
        while(valid(actor,v)&&s.seen.size()<MAX_PIERCE){
            var wall=v.world.clip(new ClipContext(cursor,next,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,actor));
            boolean solid=wall.getType()==HitResult.Type.BLOCK;
            var c=first(v.world,actor,cursor,wall.getLocation(),solid,s.seen);
            if(c==null){
                if(solid){
                    end(v,s,Kind.BLOCK,wall.getLocation(),events);credit(v,actor);
                    if(v.wallSound!=v.tick){
                        v.wallSound=v.tick;
                        var st=v.world.getBlockState(wall.getBlockPos());
                        var snd=st.getSoundType(v.world,wall.getBlockPos(),actor).getHitSound();
                        v.world.playSound(null,s.pos.x,s.pos.y,s.pos.z,snd,SoundSource.PLAYERS,.50f,1.25f);
                    }
                }else if(length+1e-5<step || s.remaining<EPS)end(v,s,Kind.STOP,next,events);
                else{events.add(cue(v,s,Kind.STEP,last,next));s.pos=next;}
                return;
            }
            if(!(c.root instanceof Mob mob)||!MagneticGather.hostileMob(actor,mob)){
                end(v,s,Kind.STOP,c.at,events);return; // allies, players and neutral bodies block, never take damage
            }
            UUID victim=mob.getUUID();
            s.seen.add(victim);
            if(!v.paid.contains(victim)){
                if(!hurt(actor,v,s,c,mob)){end(v,s,Kind.STOP,c.at,events);return;}
                v.paid.add(victim);credit(v,actor);
                events.add(cue(v,s,Kind.PIERCE,last,c.at));
                MagnetoSpikeAudio.pierce(v.world,actor,c.at,s.seen.size());
            }
            if(s.seen.size()==MAX_PIERCE){end(v,s,Kind.STOP,c.at,events);return;}
            cursor=c.at; // root, including all multipart pieces, is ignored on subsequent sweeps
        }
        if(!s.done)end(v,s,Kind.CANCEL,cursor,events);
    }
    @SubscribeEvent public static void tick(TickEvent.ServerTickEvent e){
        if(e.phase!=TickEvent.Phase.END||ACTIVE.isEmpty())return;
        for(var v:List.copyOf(ACTIVE.values())){
            if(v.world.getServer()!=e.getServer()||ACTIVE.get(v.caster)!=v)continue;
            var p=e.getServer().getPlayerList().getPlayer(v.caster);
            long now=v.world.getGameTime();
            boolean allowed=valid(p,v);
            if(allowed&&now==v.tick)continue;
            v.tick=now;
            var events=new ArrayList<Cue>(v.count*2);
            for(var s:v.spikes){
                if(s.done)continue;
                if(!allowed||!valid(p,v))end(v,s,Kind.CANCEL,s.pos,events);else advance(p,v,s,events);
            }
            if(v.spikes.stream().allMatch(s->s.done))ACTIVE.remove(v.caster,v);
            MagnetoSpikeSync.send(v.world,events);
        }
    }
    @SubscribeEvent public static void stop(ServerStoppingEvent e){
        ACTIVE.values().removeIf(v->v.world.getServer()==e.getServer());
    }
}
