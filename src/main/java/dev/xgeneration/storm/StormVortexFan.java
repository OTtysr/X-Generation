package dev.xgeneration.storm;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Three independently clipped travelling funnel lanes; one shared application per target. */
final class StormVortexFan {
    static final int COUNT=3,LIFE=64;
    static final double FAN_ANGLE=Math.PI/8;
    private static final int SNAPSHOT_BEAT=4, TARGETS_PER_LANE=16, HIT_PERIOD=18;
    private static final float GUST_DAMAGE=2f;
    private static final double FOOT=.06, STEP_UP=.56, STEP_DOWN=.85;
    private final ServerLevel level;
    private final int owner;
    private final long id,start;
    private final int charge;
    private final boolean followsGround, cold;
    private final Lane[] lanes;
    private final Map<UUID,Long> nextHit=new HashMap<>();
    private long lastStep,nextContactCue=Long.MIN_VALUE;
    private boolean stopped;

    private static final class Lane {
        private Vec3 center;
        private final Vec3 direction;
        private Lane(Vec3 center,Vec3 direction) { this.center=center; this.direction=direction; }
    }

    private StormVortexFan(ServerPlayer caster,long id,long now,int charge,boolean followsGround,Lane[] lanes) {
        level=caster.serverLevel();
        owner=caster.getId();
        this.id=id;
        start=lastStep=now;
        this.charge=charge;
        this.followsGround=followsGround;
        cold=StormColdGust.local(caster);
        this.lanes=lanes;
    }

    static double height(double charge) { return blend(charge,7.0,10.0); }
    static double radius(double charge) { return blend(charge,2.1,3.0); }
    static double speed(double charge) { return blend(charge,.44,.56); }

    private static double blend(double charge,double low,double high) {
        return Mth.lerp(Mth.clamp(charge/StormReverseVortexSize.MAX_CHARGE,0,1),low,high);
    }

    static Vec3 heading(ServerPlayer caster) {
        return Vec3.directionFromRotation(0,caster.getYRot());
    }

    static Vec3 gatherCenter(ServerPlayer caster) {
        return caster.position().add(heading(caster).scale(1.15)).add(0,.24,0);
    }

    static boolean canGather(ServerPlayer caster) {
        Vec3 base=caster.position(), at=gatherCenter(caster);
        return loaded(caster.serverLevel(),base,at);
    }

    /** Build but do not send anything until the caller has paid once for the full fan. */
    static StormVortexFan prepare(ServerPlayer caster,long id,long now,int charge) {
        ServerLevel level=caster.serverLevel();
        Vec3 forward=heading(caster), side=new Vec3(forward.z,0,-forward.x);
        Vec3 feet=caster.position().add(0,FOOT,0);
        if (!loaded(level,feet,feet) || !finite(forward) || forward.horizontalDistanceSqr()<.95) return null;
        Vec3 floor=floor(level,caster,feet,.45,1.4);
        if (caster.onGround() && floor==null) return null;
        boolean followsGround=floor!=null;
        Vec3 base=followsGround?floor:feet;
        Lane[] lanes=new Lane[COUNT];
        int ready=0;
        for (int i=0;i<COUNT;i++) {
            int split=i-1;
            Vec3 direction=forward.yRot((float)(split*FAN_ANGLE));
            Vec3 seed=base.add(forward.scale(1.48)).add(side.scale(split*1.23)).add(direction.scale(.52));
            if (followsGround) seed=floor(level,caster,seed,STEP_UP,STEP_DOWN);
            if (seed==null || !laneClear(level,caster,base,seed,direction,height(charge))) continue;
            lanes[i]=new Lane(seed,direction);
            ready++;
        }
        return ready==0?null:new StormVortexFan(caster,id,now,charge,followsGround,lanes);
    }

    void begin(ServerPlayer caster) {
        publish(LIFE);
        level.playSound(null,caster.getX(),caster.getEyeY(),caster.getZ(),SoundEvents.TRIDENT_RIPTIDE_2,
                SoundSource.PLAYERS,1.03f,.83f);
        level.playSound(null,caster.getX(),caster.getEyeY(),caster.getZ(),SoundEvents.PLAYER_ATTACK_SWEEP,
                SoundSource.PLAYERS,.72f,.92f);
    }

    boolean tick(ServerPlayer caster,long now) {
        if (stopped) return true;
        if (!caster.isAlive() || caster.getId()!=owner || caster.serverLevel()!=level || now-start>=LIFE) {
            stop(); return true;
        }
        if (now<=lastStep) return false;
        lastStep=now;
        boolean changed=false;
        int active=0;
        for (int i=0;i<COUNT;i++) {
            Lane lane=lanes[i];
            if (lane==null) continue;
            Vec3 next=lane.center.add(lane.direction.scale(speed(charge)));
            if (followsGround) next=floor(level,caster,next,STEP_UP,STEP_DOWN);
            if (next==null || !laneClear(level,caster,lane.center,next,lane.direction,height(charge))) {
                lanes[i]=null;
                changed=true;
                continue;
            }
            lane.center=next;
            active++;
        }
        if (active==0) { stop(); return true; }
        if (changed || (now-start)%SNAPSHOT_BEAT==0) publish((int)(start+LIFE-now));
        if ((now-start)%2==0) affect(caster,now);
        return stopped;
    }

    Vec3[] centers() {
        Vec3[] result=new Vec3[COUNT];
        for (int i=0;i<COUNT;i++) if (lanes[i]!=null) result[i]=lanes[i].center;
        return result;
    }

    void stop() {
        if (stopped) return;
        stopped=true;
        StormVortexFanFx.fan(level,owner,id,0,charge,new Vec3[COUNT]);
    }

    private void publish(int remaining) {
        StormVortexFanFx.fan(level,owner,id,remaining,charge,centers());
    }

    private void affect(ServerPlayer caster,long now) {
        double h=height(charge), maxRadius=radius(charge);
        nextHit.values().removeIf(t->t<=now);
        var affected=new HashSet<UUID>();
        var candidates=new ArrayList<LivingEntity>(TARGETS_PER_LANE);
        var damage=caster.damageSources().indirectMagic(caster,caster);
        Vec3 contact=null;
        for (Lane lane:lanes) {
            if (lane==null) continue;
            Vec3 a=lane.center;
            AABB bounds=new AABB(a.x-maxRadius,a.y-.30,a.z-maxRadius,
                    a.x+maxRadius,a.y+h,a.z+maxRadius);
            candidates.clear();
            level.getEntities(EntityTypeTest.forClass(LivingEntity.class),bounds,
                    target->Storm.valid(caster,target) && !target.isVehicle() && !target.isPassenger(),
                    candidates,TARGETS_PER_LANE);
            for (LivingEntity target:candidates) {
                if (stopped || !caster.isAlive() || caster.serverLevel()!=level) return;
                if (!Storm.valid(caster,target) || affected.contains(target.getUUID())) continue;
                Vec3 body=target.getBoundingBox().getCenter();
                double u=(body.y-a.y)/h;
                if (u<0 || u>1) continue;
                double dx=a.x-body.x,dz=a.z-body.z;
                double r=maxRadius*(.48+.52*u), d2=dx*dx+dz*dz;
                if (d2>r*r) continue;
                Vec3 spine=new Vec3(a.x,body.y,a.z);
                if (!clear(level,caster,a.add(0,.18,0),spine) || !clear(level,caster,spine,body)) continue;
                double force=1-Mth.clamp(target.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE),0,1);
                if (force<.04 || !affected.add(target.getUUID())) continue;
                double d=Math.sqrt(d2), nx=d<.08?lane.direction.x:dx/d, nz=d<.08?lane.direction.z:dz/d;
                double lift=(.28-.12*u)*force;
                Vec3 old=target.getDeltaMovement();
                Vec3 velocity=new Vec3(Mth.clamp(old.x+force*(.115*nx-.125*nz+.065*lane.direction.x),-.62,.62),
                        Math.max(old.y,lift),Mth.clamp(old.z+force*(.115*nz+.125*nx+.065*lane.direction.z),-.62,.62));
                target.setDeltaMovement(velocity);
                target.hasImpulse=true;
                target.fallDistance=0;
                if (target instanceof ServerPlayer) target.hurtMarked=true;
                if (!nextHit.containsKey(target.getUUID())) {
                    nextHit.put(target.getUUID(),now+HIT_PERIOD);
                    if (target.hurt(damage,GUST_DAMAGE) && !stopped) {
                        if (cold) StormColdGust.apply(caster,target);
                        if (!stopped && now>=nextContactCue
                                && (contact==null || body.distanceToSqr(caster.position())<contact.distanceToSqr(caster.position())))
                            contact=body;
                    }
                }
            }
        }
        if (contact!=null && !stopped) {
            nextContactCue=now+8;
            StormWindFeedback.fanContact(level,contact);
            StormVortexThunder.contact(level,owner,id,contact,now,Storm.sparkingTicks(caster)>0?3:1,false);
        }
    }

    private static boolean laneClear(ServerLevel level,ServerPlayer caster,Vec3 from,Vec3 to,Vec3 heading,double height) {
        Vec3 side=new Vec3(-heading.z,0,heading.x);
        double y=Math.max(from.y,to.y);
        if (!clear(level,caster,to.add(0,.18,0),to.add(0,height,0))) return false;
        // A narrow sweep follows the physical stem at three elevations; widening mist is cosmetic.
        for (int band=0;band<3;band++) {
            double up=band==0?.27:band==1?height*.43:height*.78;
            double width=band==0?.36:band==1?.54:.77;
            Vec3 a=new Vec3(from.x,y+up,from.z), b=new Vec3(to.x,y+up,to.z);
            for (int offset=-1;offset<=1;offset++) {
                Vec3 edge=side.scale(width*offset);
                if (!clear(level,caster,a.add(edge),b.add(edge))) return false;
            }
        }
        return true;
    }

    private static Vec3 floor(ServerLevel level,ServerPlayer caster,Vec3 seed,double stepUp,double stepDown) {
        Vec3 above=seed.add(0,stepUp,0), below=seed.add(0,-stepDown,0);
        if (!loaded(level,above,below)) return null;
        BlockHitResult h=clip(level,caster,above,below);
        if (h.getType()!=HitResult.Type.BLOCK || h.getDirection()!=Direction.UP || h.isInside()) return null;
        Vec3 base=h.getLocation().add(0,FOOT,0);
        return base.y<=seed.y+stepUp+1.0E-6 && base.y>=seed.y-stepDown ? base : null;
    }

    private static BlockHitResult clip(ServerLevel level,ServerPlayer caster,Vec3 a,Vec3 b) {
        return level.clip(new ClipContext(a,b,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,caster));
    }

    private static boolean clear(ServerLevel level,ServerPlayer caster,Vec3 a,Vec3 b) {
        return loaded(level,a,b) && clip(level,caster,a,b).getType()==HitResult.Type.MISS;
    }

    private static boolean loaded(ServerLevel level,Vec3 a,Vec3 b) {
        if (!finite(a) || !finite(b)) return false;
        BlockPos p=BlockPos.containing(a),q=BlockPos.containing(b);
        if (level.isOutsideBuildHeight(p) || level.isOutsideBuildHeight(q)
                || !level.getWorldBorder().isWithinBounds(p) || !level.getWorldBorder().isWithinBounds(q)) return false;
        for (int x=Math.min(p.getX(),q.getX())>>4;x<=Math.max(p.getX(),q.getX())>>4;x++)
            for (int z=Math.min(p.getZ(),q.getZ())>>4;z<=Math.max(p.getZ(),q.getZ())>>4;z++)
                if (!level.getChunkSource().hasChunk(x,z)) return false;
        return true;
    }

    private static boolean finite(Vec3 p) {
        return p!=null && Double.isFinite(p.x) && Double.isFinite(p.y) && Double.isFinite(p.z);
    }
}
