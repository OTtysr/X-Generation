package dev.xgeneration.storm;

import java.util.Arrays;
import java.util.Comparator;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** An aim-placed local precipitation cylinder, with no passive damage, terrain, or world-weather edits. */
final class StormConductiveRain {
    static final double RANGE=24, RADIUS=7, HEIGHT=7, JUMP_RANGE=4, COST=18;
    static final double CLOUD_MIN_RISE=HEIGHT+2.0;
    static final double WIND_EYE_ELEVATION=2.0, CLOUD_CLEARANCE=1.25;
    private static final double MAX_CROWN_HEIGHT=StormReverseVortexSize.MAX_HEIGHT_TWO+3;
    static final double CLOUD_MAX_RISE=WIND_EYE_ELEVATION+MAX_CROWN_HEIGHT+CLOUD_CLEARANCE;
    static final int LIFE=200, COOLDOWN=280, CHAIN_COOLDOWN=20;
    static final float JUMP_DAMAGE=3f;
    static final int MAX_HOPS=3, MAX_HOPS_TWO=5, PARALYSIS_TICKS=12;
    private static final int SNAPSHOT_BEAT=20, MAX_RAYS=24;
    private static final int[] NO_HITS=new int[0];
    private final ServerLevel level;
    private final int owner;
    private final Vec3 anchor;
    private final long castId,expires;
    private final boolean hail;
    private long nextUpdate,nextChain;
    private boolean started,stopped,chaining;
    private Vec3 cloudCenter;

    private StormConductiveRain(ServerPlayer player,Vec3 anchor,long now) {
        level=player.serverLevel();
        owner=player.getId();
        this.anchor=anchor;
        BlockPos air=BlockPos.containing(player.getEyePosition());
        // Native snowfall climate, not player-placed ice or the observer's biome. Lock for the whole cast.
        hail=level.hasChunkAt(air) && level.getBiome(air).value().getPrecipitationAt(air)==Biome.Precipitation.SNOW;
        cloudCenter=anchor.add(0,CLOUD_MIN_RISE,0);
        castId=now;
        expires=now+LIFE;
        nextUpdate=now+SNAPSHOT_BEAT;
    }

    static StormConductiveRain atCaster(ServerPlayer player,long now) {
        if (!player.isAlive() || player.isRemoved() || player.isSpectator()) return null;
        ServerLevel level=player.serverLevel();
        Vec3 eye=player.getEyePosition(), end=eye.add(player.getLookAngle().scale(RANGE));
        if (!loaded(level,eye,end)) return null;
        BlockHitResult hit=clip(level,player,eye,end);
        if (hit.getType()!=HitResult.Type.BLOCK) return null;
        if (hit.getDirection()!=Direction.UP) {
            // A wall may select the ground on its visible side, but the cast never snaps through it.
            Vec3 near=hit.getLocation().add(Vec3.atLowerCornerOf(hit.getDirection().getNormal()).scale(.14));
            Vec3 start=near.add(0,.04,0), floor=near.add(0,-8,0);
            if (!loaded(level,start,floor)) return null;
            hit=clip(level,player,start,floor);
            if (hit.getType()!=HitResult.Type.BLOCK || hit.getDirection()!=Direction.UP) return null;
        }
        Vec3 anchor=hit.getLocation().add(0,.06,0);
        if (eye.distanceToSqr(anchor)>RANGE*RANGE || !loaded(level,anchor,anchor.add(0,HEIGHT,0))) return null;
        return new StormConductiveRain(player,anchor,now);
    }

    /** Side-effect-free choice before the first snapshot; only the decorative cloud is raised/moved. */
    boolean setCloudAbove(Vec3 windEye,double crownHeight) {
        if (started || stopped || !coversWindEyePosition(windEye) || !Double.isFinite(crownHeight)
                || crownHeight<=0 || crownHeight>MAX_CROWN_HEIGHT) return false;
        Vec3 candidate=new Vec3(windEye.x,
                Math.max(anchor.y+CLOUD_MIN_RISE,windEye.y+crownHeight+CLOUD_CLEARANCE),windEye.z);
        if (!loaded(level,windEye,candidate)) return false;
        cloudCenter=candidate;
        return true;
    }

    Vec3 cloudCenter() { return cloudCenter; }

    void begin() {
        if (started || stopped) return;
        started=true;
        send(LIFE);
        if (hail) hailPatters();
        else level.playSound(null,anchor.x,anchor.y+2,anchor.z,SoundEvents.WEATHER_RAIN,SoundSource.WEATHER,.56f,1.04f);
    }

    boolean tick(ServerPlayer caster,long now) {
        if (!active(caster,now)) {
            stop();
            return true;
        }
        if (now>=nextUpdate) {
            send((int)(expires-now));
            if (hail) hailPatters();
            nextUpdate=now+SNAPSHOT_BEAT;
        }
        return false;
    }

    void stop() {
        if (stopped) return;
        stopped=true;
        send(0);
    }

    private boolean active(ServerPlayer caster,long now) {
        return !stopped && now>=castId && now<expires && caster.isAlive() && caster.getId()==owner
                && caster.serverLevel()==level && level.hasChunkAt(BlockPos.containing(anchor));
    }

    private void send(int remaining) {
        StormConductiveRainFx.emit(level,owner,castId,anchor,remaining,cloudCenter,hail);
    }

    private void hailPatters() {
        // One quiet localized sound at most once per renewal; never replaces vanilla world weather.
        level.playSound(null,anchor.x,anchor.y+.65,anchor.z,SoundEvents.SNOW_HIT,SoundSource.WEATHER,
                .34f,1.22f+level.random.nextFloat()*.14f);
    }

    long castId() { return castId; }

    boolean coversWindEye(ServerPlayer caster,Vec3 base,long now) {
        return active(caster,now) && coversWindEyePosition(base);
    }

    private boolean coversWindEyePosition(Vec3 base) {
        if (!finite(base)) return false;
        // The rain circle has to actually cover the wind eye, at the same layer of terrain.
        double x=base.x-anchor.x,z=base.z-anchor.z;
        return Math.abs(base.y-anchor.y)<=WIND_EYE_ELEVATION && x*x+z*z<=RADIUS*RADIUS;
    }

    boolean wetAt(ServerPlayer caster,Vec3 body,long now) {
        return active(caster,now) && locallyWet(caster,body);
    }

    private boolean locallyWet(ServerPlayer caster,Vec3 body) {
        if (!finite(body)) return false;
        double dy=body.y-anchor.y, dx=body.x-anchor.x, dz=body.z-anchor.z;
        if (dy<0 || dy>HEIGHT || dx*dx+dz*dz>RADIUS*RADIUS) return false;
        // Same top and fluid/collider profile as the visible drops. No imaginary rain below a roof.
        Vec3 top=new Vec3(body.x,anchor.y+HEIGHT,body.z);
        return loaded(level,top,body) && level.clip(new ClipContext(top,body,ClipContext.Block.COLLIDER,
                ClipContext.Fluid.ANY,caster)).getType()==HitResult.Type.MISS;
    }

    record Relay(Vec3 body,StormConductiveWater.Contact water,StormConductiveGround.Contact ground) {}
    private record Target(LivingEntity entity,Vec3 body,StormConductiveWater.Route water,
                          StormConductiveGround.Route ground) {}
    private enum Medium { AIR, WATER, GROUND }

    StormConductiveWater.Contact waterContact(ServerPlayer caster,Vec3 eye,Vec3 clippedEnd,long now) {
        if (!active(caster,now)) return null;
        // Contact is safe to render while the actual attack/chain is on cooldown.
        return StormConductiveWater.trace(level,caster,anchor,eye,clippedEnd);
    }

    StormConductiveGround.Contact floorContact(ServerPlayer caster,Vec3 clippedEnd,BlockHitResult surface,long now) {
        return chaining || now<nextChain || !active(caster,now) ? null
                : StormConductiveGround.strike(level,caster,anchor,clippedEnd,surface);
    }

    Relay relayFrom(ServerPlayer caster,LivingEntity primary,StormConductiveWater.Contact rayWater,long now) {
        if (chaining || now<nextChain || !active(caster,now)) return null;
        Vec3 body=primary.getBoundingBox().getCenter();
        StormConductiveWater.Contact water=rayWater!=null ? rayWater
                : StormConductiveWater.immersion(level,anchor,primary.getBoundingBox());
        var ground=water==null ? StormConductiveGround.standing(level,caster,anchor,primary) : null;
        boolean wet=locallyWet(caster,body);
        return wet || water!=null || ground!=null ? new Relay(wet?body:null,water,ground) : null;
    }

    int[] tryChain(ServerPlayer caster,Vec3 eye,Relay from,int primaryId,long now,BooleanSupplier stillStriking) {
        return conduct(caster,eye,from,primaryId,now,stillStriking,false);
    }

    boolean tryWaterStrike(ServerPlayer caster,Vec3 eye,StormConductiveWater.Contact water,long now,
                           BooleanSupplier stillStriking) {
        return conduct(caster,eye,new Relay(null,water,null),-1,now,stillStriking,true).length>0;
    }

    boolean tryFloorStrike(ServerPlayer caster,Vec3 eye,StormConductiveGround.Contact floor,long now,
                           BooleanSupplier stillStriking) {
        return conduct(caster,eye,new Relay(null,null,floor),-1,now,stillStriking,true).length>0;
    }

    private int[] conduct(ServerPlayer caster,Vec3 eye,Relay from,int primaryId,long now,
                          BooleanSupplier stillStriking,boolean unpaid) {
        // The primary's wet/immersed points are already captured before the hit, including lethal hits.
        if (chaining || from==null || now<nextChain || !active(caster,now)
                || !stillStriking.getAsBoolean()) return NO_HITS;
        var damage=new DamageSource(caster.damageSources().lightningBolt().typeHolder(),caster);
        int hopLimit=StormProgression.isLevelTwo(caster) ? MAX_HOPS_TWO : MAX_HOPS;
        int[] hits=new int[hopLimit];
        int count=0;
        int[] airBudget={MAX_RAYS};
        Medium medium=from.body!=null ? Medium.AIR : from.water!=null ? Medium.WATER : Medium.GROUND;
        chaining=true;
        try {
            while (count<hopLimit && active(caster,now) && stillStriking.getAsBoolean()) {
                Target next=medium==Medium.GROUND ? null : waterHop(caster,eye,from.water,primaryId,hits,count);
                if (next==null && medium!=Medium.WATER)
                    next=floorHop(caster,eye,from.ground,primaryId,hits,count);
                if (next==null && medium==Medium.AIR && from.body!=null && locallyWet(caster,from.body))
                    next=airHop(caster,eye,from.body,primaryId,hits,count,airBudget);
                if (next==null) break;
                LivingEntity target=next.entity;
                StormConductiveWater.Contact water=next.water!=null ? next.water.contact()
                        : next.ground==null ? StormConductiveWater.immersion(level,anchor,target.getBoundingBox()) : null;
                StormConductiveGround.Contact ground=next.ground!=null ? next.ground.contact()
                        : water==null ? StormConductiveGround.standing(level,caster,anchor,target) : null;
                float strength=Math.max(1f,JUMP_DAMAGE-count);
                // Only a real, viable first pool target can reserve the usual hand-arc charge.
                // A hit canceled by immunity or a Forge hook gives that reservation back.
                boolean accepted=unpaid && count==0
                        ? StormEnergy.spendOnAcceptedHit(caster,Storm.LIGHTNING_COST,()->target.hurt(damage,strength))
                        : target.hurt(damage,strength);
                if (!accepted) break;
                hits[count++]=target.getId();
                if (count==1) nextChain=now+CHAIN_COOLDOWN;
                // A verified physical surface route stays in that medium for the remaining links.
                if (next.water!=null) medium=Medium.WATER;
                if (next.ground!=null) medium=Medium.GROUND;
                if (active(caster,now)) {
                    if (target.level()==level && Storm.valid(caster,target)) {
                        StormParalysis.apply(target,PARALYSIS_TICKS);
                        target.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN,
                                PARALYSIS_TICKS,1,false,false,true));
                    }
                    if (next.water!=null) StormConductiveRainFx.waterChain(level,owner,castId,anchor,next.water.points());
                    else if (next.ground!=null) StormConductiveRainFx.floorChain(level,owner,castId,anchor,next.ground.points());
                    else StormConductiveRainFx.chain(level,owner,castId,anchor,from.body,next.body);
                    if (count==1) {
                        Vec3 at=next.water!=null ? water.point() : next.ground!=null ? ground.point() : next.body;
                        level.playSound(null,at.x,at.y,at.z,SoundEvents.LIGHTNING_BOLT_IMPACT,
                                SoundSource.PLAYERS,.28f,1.74f);
                    }
                }
                from=new Relay(next.body,water,ground);
            }
        } finally {
            chaining=false;
        }
        return count==0 ? NO_HITS : Arrays.copyOf(hits,count);
    }

    private Target airHop(ServerPlayer caster,Vec3 eye,Vec3 origin,int primaryId,int[] hits,int count,int[] budget) {
        if (budget[0]<=0) return null;
        var candidates=nearby(caster,eye,origin,primaryId,hits,count,JUMP_RANGE);
        for (LivingEntity candidate:candidates) {
            if (budget[0]--<=0) return null;
            Vec3 body=candidate.getBoundingBox().getCenter();
            if (body.distanceToSqr(origin)>JUMP_RANGE*JUMP_RANGE || !locallyWet(caster,body)
                    || !clear(caster,origin,body)) continue;
            return new Target(candidate,body,null,null);
        }
        return null;
    }

    private Target waterHop(ServerPlayer caster,Vec3 eye,StormConductiveWater.Contact origin,int primaryId,
                            int[] hits,int count) {
        if (origin==null) return null;
        var water=StormConductiveWater.search(level,anchor,origin);
        if (water==null) return null;
        Target best=null;
        int preferred=2,steps=Integer.MAX_VALUE;
        double distance=Double.POSITIVE_INFINITY;
        int checked=0;
        for (LivingEntity candidate:nearby(caster,eye,origin.point(),primaryId,hits,count,JUMP_RANGE+1)) {
            if (++checked>MAX_RAYS) break;
            int priority=count==0 && Storm.lightningReachContains(caster,eye,candidate)?1:0;
            if (priority>preferred) break;
            var route=water.route(candidate.getBoundingBox());
            if (route==null) continue;
            double sq=route.contact().point().distanceToSqr(origin.point());
            if (priority<preferred || route.steps()<steps || route.steps()==steps && sq<distance) {
                best=new Target(candidate,candidate.getBoundingBox().getCenter(),route,null);
                preferred=priority; steps=route.steps(); distance=sq;
            }
        }
        return best;
    }

    private Target floorHop(ServerPlayer caster,Vec3 eye,StormConductiveGround.Contact origin,int primaryId,
                            int[] hits,int count) {
        if (origin==null) return null;
        var ground=StormConductiveGround.search(level,caster,anchor,origin);
        if (ground==null) return null;
        Target best=null;
        int preferred=2,steps=Integer.MAX_VALUE;
        double distance=Double.POSITIVE_INFINITY;
        int checked=0;
        for (LivingEntity candidate:nearby(caster,eye,origin.point(),primaryId,hits,count,JUMP_RANGE+1)) {
            if (++checked>MAX_RAYS) break;
            int priority=count==0 && Storm.lightningReachContains(caster,eye,candidate)?1:0;
            if (priority>preferred) break;
            var route=ground.route(candidate);
            if (route==null) continue;
            double sq=route.contact().point().distanceToSqr(origin.point());
            if (priority<preferred || route.steps()<steps || route.steps()==steps && sq<distance) {
                best=new Target(candidate,candidate.getBoundingBox().getCenter(),null,route);
                preferred=priority; steps=route.steps(); distance=sq;
            }
        }
        return best;
    }

    private java.util.List<LivingEntity> nearby(ServerPlayer caster,Vec3 eye,Vec3 origin,int primaryId,
                                               int[] hits,int count,double reach) {
        var candidates=level.getEntitiesOfClass(LivingEntity.class,new AABB(origin,origin).inflate(reach),
                e->Storm.valid(caster,e) && e.getId()!=primaryId && !contains(hits,count,e.getId()));
        candidates.sort(Comparator
                .comparingInt((LivingEntity e)->count==0 && Storm.lightningReachContains(caster,eye,e)?1:0)
                .thenComparingDouble(e->e.getBoundingBox().getCenter().distanceToSqr(origin))
                .thenComparingInt(LivingEntity::getId));
        return candidates;
    }

    private static boolean contains(int[] ids,int count,int candidate) {
        for (int i=0;i<count;i++) if (ids[i]==candidate) return true;
        return false;
    }

    private boolean clear(ServerPlayer caster,Vec3 from,Vec3 to) {
        return loaded(level,from,to) && clip(level,caster,from,to).getType()==HitResult.Type.MISS;
    }

    private static BlockHitResult clip(ServerLevel level,ServerPlayer player,Vec3 from,Vec3 to) {
        return level.clip(new ClipContext(from,to,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,player));
    }

    private static boolean finite(Vec3 pos) {
        return pos!=null && Double.isFinite(pos.x) && Double.isFinite(pos.y) && Double.isFinite(pos.z);
    }

    private static boolean loaded(ServerLevel level,Vec3 from,Vec3 to) {
        if (!finite(from) || !finite(to)) return false;
        BlockPos a=BlockPos.containing(from),b=BlockPos.containing(to);
        if (!level.getWorldBorder().isWithinBounds(a) || !level.getWorldBorder().isWithinBounds(b)) return false;
        for (int x=Math.min(a.getX(),b.getX())>>4;x<=Math.max(a.getX(),b.getX())>>4;x++)
            for (int z=Math.min(a.getZ(),b.getZ())>>4;z<=Math.max(a.getZ(),b.getZ())>>4;z++)
                if (!level.getChunkSource().hasChunk(x,z)) return false;
        return true;
    }
}
