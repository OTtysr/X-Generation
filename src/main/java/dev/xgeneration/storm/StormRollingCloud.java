package dev.xgeneration.storm;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** A short moving cloud and independent, avoidable strikes. No entity, fire, block or weather mutations. */
final class StormRollingCloud {
    static final double COST=20, RADIUS=48, STRIKE_RADIUS=1.2;
    static final int COOLDOWN=280, DURATION=320, DURATION_TWO=440;
    private static final float DAMAGE=5f;
    static final int WARNING_TICKS=14, MAX_BRANCHES_TWO=3;
    private static final int MAX_STRIKES=5, FIRST_WARNING=12, WARNING_BEAT=68, SNAPSHOT_BEAT=4;
    private static final double SPEED=.09, WALL_GAP=.045;
    private static final int SNAPSHOT=0, WARN=1, STRIKE=2, CLEAR=3;

    private final ServerLevel level;
    private final int owner;
    private final long castId, expires;
    private final int lifetime, strikeLimit;
    private final boolean upgraded;
    private final Vec3 heading;
    private Vec3 center;
    private long lastMove, nextSnapshot, nextWarning;
    private int warnings;
    private List<Warning> warning=List.of();
    private Vec3 lastStrikeOffset;
    private boolean stoppedTravel, closed;

    private record Warning(Vec3 point,Vec3 cloudOffset,long at,int branch,int targetId) {}
    private static final class OriginRayBudget { int left=48; }

    private StormRollingCloud(ServerPlayer caster,Vec3 center,Vec3 heading,long now) {
        this.level=caster.serverLevel();
        this.owner=caster.getId();
        this.center=center;
        this.heading=heading;
        this.castId=now;
        this.upgraded=StormProgression.isLevelTwo(caster);
        this.lifetime=upgraded ? DURATION_TWO : DURATION;
        this.strikeLimit=upgraded ? 7 : MAX_STRIKES;
        this.expires=now+lifetime;
        this.lastMove=now;
        this.nextSnapshot=now+SNAPSHOT_BEAT;
        this.nextWarning=now+FIRST_WARNING;
    }

    static StormRollingCloud atCaster(ServerPlayer caster,long now) {
        Vec3 eye=caster.getEyePosition();
        Vec3 heading=Vec3.directionFromRotation(0,caster.getYRot()).normalize();
        ServerLevel level=caster.serverLevel();
        // The vanilla Overworld cloud layer starts at Y=192. Hang the dark base just below it.
        double height=level.dimensionType().effectsLocation().equals(BuiltinDimensionTypes.OVERWORLD_EFFECTS)
                ? Math.max(188,eye.y+24) : eye.y+64;
        Vec3 center=new Vec3(eye.x,height,eye.z);
        if (heading.lengthSqr()<.99 || !finite(heading) || !loaded(level,eye,center)
                || !clear(level,caster,eye,center)) return null;
        return new StormRollingCloud(caster,center,heading,now);
    }

    void begin() {
        send(SNAPSHOT,heading,lifetime);
        // A low close cue confirms the cast without a thunderclap or shake at an unstruck location.
        if (level.getEntity(owner) instanceof ServerPlayer caster)
            level.playSound(null,caster.getX(),caster.getEyeY(),caster.getZ(),
                    SoundEvents.TRIDENT_THUNDER,SoundSource.PLAYERS,.55f,.67f);
    }

    boolean tick(ServerPlayer caster,long now) {
        if (closed) return true;
        if (caster.serverLevel()!=level || !caster.isAlive() || now>=expires) {
            stop();
            return true;
        }
        if (now>lastMove) {
            lastMove=now;
            move(caster);
        }
        if (!warning.isEmpty() && now>=warning.get(0).at) {
            List<Warning> due=warning;
            warning=List.of();
            var attempted=new HashSet<Integer>();
            boolean rollPlayed=false;
            for (Warning bolt:due) {
                if (strike(caster,bolt,attempted,!rollPlayed)) rollPlayed=true;
                if (closed) return true;
                if (!caster.isAlive() || caster.serverLevel()!=level) { stop(); return true; }
            }
        }
        if (warnings<strikeLimit && now>=nextWarning && now+WARNING_TICKS<expires) {
            List<Warning> next=mark(caster,now+WARNING_TICKS);
            nextWarning=now+(next.isEmpty() ? SNAPSHOT_BEAT : WARNING_BEAT);
            if (!next.isEmpty()) {
                warnings++;
                warning=next;
                for (Warning bolt:next) {
                    emit(WARN,bolt.point,WARNING_TICKS,null,bolt.branch,(upgraded && StormFx.sparkingLightning(caster)));
                    // Each locked patch is audible; repeated close warnings are weaker than the first.
                    level.playSound(null,bolt.point.x,bolt.point.y+.16,bolt.point.z,SoundEvents.FIRE_EXTINGUISH,
                            SoundSource.PLAYERS,bolt.branch==0?.29f:.21f,1.66f);
                }
            }
        }
        if (now>=nextSnapshot) {
            send(SNAPSHOT,heading,(int)(expires-now));
            nextSnapshot=now+SNAPSHOT_BEAT;
        }
        return false;
    }

    void stop() {
        if (closed) return;
        closed=true;
        warning=List.of();
        send(CLEAR,center,0);
    }

    private void move(ServerPlayer caster) {
        if (stoppedTravel) return;
        Vec3 next=center.add(heading.scale(SPEED));
        if (!loaded(level,center,next)) {
            stoppedTravel=true;
            return;
        }
        var wall=level.clip(new ClipContext(center,next,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,caster));
        if (wall.getType()==HitResult.Type.MISS) {
            center=next;
        } else {
            center=center.add(heading.scale(Math.max(0,center.distanceTo(wall.getLocation())-WALL_GAP)));
            stoppedTravel=true;
        }
    }

    private List<Warning> mark(ServerPlayer caster,long at) {
        AABB footprint=new AABB(center.x-RADIUS,level.getMinBuildHeight(),center.z-RADIUS,
                center.x+RADIUS,center.y,center.z+RADIUS);
        var targets=level.getEntitiesOfClass(LivingEntity.class,footprint,e->Storm.valid(caster,e));
        targets.sort(Comparator.comparingDouble(e->horizontalDistanceSqr(center,e.position())));
        OriginRayBudget budget=new OriginRayBudget();
        int cap=upgraded?MAX_BRANCHES_TWO:1, considered=0;
        var out=new ArrayList<Warning>(cap);
        for (var target:targets) {
            if (budget.left<=0 || out.size()>=cap || upgraded && ++considered>48) break;
            Vec3 feet=target.position().add(0,.06,0);
            if (horizontalDistanceSqr(center,feet)>RADIUS*RADIUS || feet.y>=center.y) continue;
            Vec3 point=upgraded?floorBelow(caster,feet):feet;
            if (point==null || target.getBoundingBox().distanceToSqr(point)>STRIKE_RADIUS*STRIKE_RADIUS
                    || !clear(level,caster,above(point),point)) continue;
            // Keep two telegraphs from sharing one ground point. Overlap between their radii is allowed.
            if (out.stream().anyMatch(other->other.targetId==target.getId()
                    || other.point.distanceToSqr(point)<.32*.32)) continue;
            Vec3 offset=chooseOriginOffset(caster,point,budget,out);
            if (offset!=null) out.add(new Warning(point,offset,at,out.size(),target.getId()));
        }
        return List.copyOf(out);
    }

    private Vec3 floorBelow(ServerPlayer caster,Vec3 feet) {
        BlockHitResult floor=groundBetween(caster,feet.add(0,.28,0),feet.add(0,-STRIKE_RADIUS,0));
        return floor==null?null:floor.getLocation().add(0,.06,0);
    }

    private boolean floorStillPresent(ServerPlayer caster,Vec3 point) {
        BlockHitResult floor=groundBetween(caster,point.add(0,.12,0),point.add(0,-.15,0));
        return floor!=null && Math.abs(floor.getLocation().y+.06-point.y)<=.06;
    }

    private BlockHitResult groundBetween(ServerPlayer caster,Vec3 a,Vec3 b) {
        if (!loaded(level,a,b)) return null;
        BlockHitResult result=level.clip(new ClipContext(a,b,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,caster));
        return result.getType()==HitResult.Type.BLOCK && result.getDirection()==Direction.UP && !result.isInside()
                ? result:null;
    }

    private Vec3 above(Vec3 point) {
        return new Vec3(point.x,center.y,point.z);
    }

    private Vec3 chooseOriginOffset(ServerPlayer caster,Vec3 point,OriginRayBudget budget,List<Warning> wave) {
        var random=level.getRandom();
        for (int i=0;i<16 && budget.left>0;i++) {
            // Wide picks first. In tight cover try closer to the target, but never a fixed outlet.
            double dx,dz;
            if (i<10) {
                dx=(random.nextDouble()-.5)*StormCloudBank.COLS*StormCloudBank.CELL;
                dz=(random.nextDouble()-.5)*StormCloudBank.ROWS*StormCloudBank.CELL;
            } else {
                dx=point.x-center.x+(random.nextDouble()-.5)*24;
                dz=point.z-center.z+(random.nextDouble()-.5)*24;
            }
            double bottom=StormCloudBank.bottomOffset(dx,dz);
            if (!Double.isFinite(bottom)) continue; // Never spawn lightning in a gap between clouds.
            Vec3 offset=new Vec3(dx,bottom,dz);
            if (lastStrikeOffset!=null && horizontalDistanceSqr(offset,lastStrikeOffset)<12*12
                    || wave.stream().anyMatch(bolt->horizontalDistanceSqr(offset,bolt.cloudOffset)<12*12)) continue;
            budget.left--;
            if (clear(level,caster,center.add(offset),point)) return offset;
        }
        return null;
    }

    private boolean strike(ServerPlayer caster,Warning due,Set<Integer> attempted,boolean first) {
        Vec3 point=due.point;
        // The bank may drift during the warning, but the telegraphed ground point stays put.
        Vec3 origin=center.add(due.cloudOffset);
        if ((upgraded && !floorStillPresent(caster,point)) || !clear(level,caster,above(point),point)
                || !clear(level,caster,origin,point)) return false;
        lastStrikeOffset=due.cloudOffset;
        boolean sparking=(upgraded && StormFx.sparkingLightning(caster));
        emit(STRIKE,point,0,origin,due.branch,sparking);
        playStrikeSound(point,origin,first,sparking);
        LivingEntity target=level.getEntitiesOfClass(LivingEntity.class,new AABB(point,point).inflate(STRIKE_RADIUS),
                        e->!attempted.contains(e.getId()) && Storm.valid(caster,e)
                                && e.getBoundingBox().distanceToSqr(point)<=STRIKE_RADIUS*STRIKE_RADIUS)
                .stream().sorted(Comparator.<LivingEntity>comparingInt(e->upgraded && e.getId()==due.targetId?0:1)
                        .thenComparingDouble(e->e.getBoundingBox().distanceToSqr(point)))
                .limit(16).filter(e -> {
                    Vec3 body=e.getBoundingBox().getCenter();
                    return clear(level,caster,above(body),body) && clear(level,caster,point,body);
                }).findFirst().orElse(null);
        if (target!=null && attempted.add(target.getId())
                && target.hurt(caster.damageSources().indirectMagic(caster,caster),DAMAGE))
            StormProgression.recordLightning(caster);
        return true;
    }

    private void playStrikeSound(Vec3 point,Vec3 origin,boolean first,boolean sparking) {
        float pitch=level.getRandom().nextFloat();
        // Ground crack stays at the impact. Give the low roll its own elevated position toward the
        // real bolt, close enough to be audible even when the Overworld cloud layer is far above.
        float crack=sparking?1.25f:upgraded?1.16f:1.10f;
        level.playSound(null,point.x,point.y+.10,point.z,SoundEvents.LIGHTNING_BOLT_IMPACT,
                SoundSource.PLAYERS,crack*(first?1f:.65f),1.08f+pitch*.08f);
        if (!first) return; // At most one low roll per wave, even when the ground cracks overlap.
        Vec3 horizontal=new Vec3(origin.x-point.x,0,origin.z-point.z);
        Vec3 roll=point.add(horizontal.scale(6/Math.max(6,horizontal.length()))).add(0,6,0);
        // This native variable-range event stays spatial (~32 blocks), never the vanilla 10,000-volume bolt.
        level.playSound(null,roll.x,roll.y,roll.z,SoundEvents.LIGHTNING_BOLT_THUNDER,
                SoundSource.WEATHER,sparking?2.15f:upgraded?2.06f:1.98f,.66f+pitch*.10f);
    }

    private void send(int cue,Vec3 point,int ticksLeft) {
        boolean sparking=level.getEntity(owner) instanceof ServerPlayer caster && (upgraded && StormFx.sparkingLightning(caster));
        emit(cue,point,ticksLeft,null,0,sparking);
    }

    private void emit(int cue,Vec3 point,int ticksLeft,Vec3 origin,int branch,boolean sparking) {
        StormRollingCloudFx.emit(level,owner,castId,cue,center,point,ticksLeft,origin,branch,upgraded,sparking);
    }

    private static boolean clear(ServerLevel level,ServerPlayer caster,Vec3 from,Vec3 to) {
        return loaded(level,from,to) && level.clip(new ClipContext(from,to,ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE,caster)).getType()==HitResult.Type.MISS;
    }

    private static boolean loaded(ServerLevel level,Vec3 from,Vec3 to) {
        if (!finite(from) || !finite(to)) return false;
        BlockPos a=BlockPos.containing(from), b=BlockPos.containing(to);
        if (!level.getWorldBorder().isWithinBounds(a) || !level.getWorldBorder().isWithinBounds(b)) return false;
        for (int x=Math.min(a.getX(),b.getX())>>4;x<=Math.max(a.getX(),b.getX())>>4;x++)
            for (int z=Math.min(a.getZ(),b.getZ())>>4;z<=Math.max(a.getZ(),b.getZ())>>4;z++)
                if (!level.getChunkSource().hasChunk(x,z)) return false;
        return true;
    }

    private static boolean finite(Vec3 pos) {
        return Double.isFinite(pos.x) && Double.isFinite(pos.y) && Double.isFinite(pos.z);
    }

    static double horizontalDistanceSqr(Vec3 a,Vec3 b) {
        double x=a.x-b.x,z=a.z-b.z;
        return x*x+z*z;
    }
}
