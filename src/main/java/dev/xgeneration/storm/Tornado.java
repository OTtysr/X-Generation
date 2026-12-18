package dev.xgeneration.storm;

import java.util.LinkedHashMap;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** The held vortex and its bounded, server-side landing follow-up. */
final class Tornado {
    private static final double RADIUS=5;
    private static final double STEER_SPEED=1.25;
    private static final int MAX_TARGETS=16, MAX_VISIBILITY_CHECKS=48, MAX_LANDINGS=64, MAX_LANDING_TICKS=80;
    private static final Map<ServerPlayer,Vortex> ACTIVE=new WeakHashMap<>();
    private static final Map<ServerPlayer,Map<LivingEntity,Landing>> LANDINGS=new WeakHashMap<>();

    private static final class Vortex {
        final ServerLevel level;
        Vec3 center;
        boolean emit=true;
        List<LivingEntity> caught=List.of();

        Vortex(ServerLevel level,Vec3 center) {
            this.level=level;
            this.center=center;
        }
    }

    private record Landing(ServerLevel level,long launchedAt) {}

    private Tornado() {}

    static void start(ServerPlayer p) {
        ServerLevel level=p.serverLevel();
        Vec3 center=aim(p);
        if (!loaded(level,center)) return;
        ACTIVE.put(p,new Vortex(level,center));
    }

    static void tick(ServerPlayer p,boolean held) {
        Vortex vortex=ACTIVE.get(p);
        if (vortex==null || !held) {
            tickLandings(p,List.of());
            return;
        }
        ServerLevel level=p.serverLevel();
        if (vortex.level!=level || !loaded(level,vortex.center)) {
            cancel(p);
            tickLandings(p,List.of());
            return;
        }

        Vec3 goal=aim(p);
        // Lifting a target out of the reticle must not fling the vortex to max range.
        Vec3 eye=p.getEyePosition();
        if (goal.distanceTo(eye)>31.9)
            goal=eye.add(p.getLookAngle().scale(Math.min(32,eye.distanceTo(vortex.center))));
        Vec3 delta=goal.subtract(vortex.center);
        if (delta.lengthSqr()>STEER_SPEED*STEER_SPEED) delta=delta.normalize().scale(STEER_SPEED);
        Vec3 next=vortex.center.add(delta);
        if (delta.lengthSqr()>1.0e-8 && loaded(level,next)) {
            var wall=level.clip(new ClipContext(vortex.center,next,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p));
            vortex.center=wall.getType()==HitResult.Type.MISS ? next : wall.getLocation().subtract(delta.normalize().scale(.05));
        }

        Vec3 center=vortex.center;
        vortex.caught=level.getEntitiesOfClass(LivingEntity.class,new AABB(center,center).inflate(RADIUS),
                        e->Storm.valid(p,e) && e.getBoundingBox().getCenter().distanceToSqr(center)<=RADIUS*RADIUS)
                .stream().sorted(Comparator.comparingDouble(e->e.position().distanceToSqr(center)))
                .limit(MAX_VISIBILITY_CHECKS).filter(e->visible(p,center,e.getBoundingBox().getCenter()))
                .limit(MAX_TARGETS).toList();
        for (LivingEntity e:vortex.caught) {
            Vec3 velocity=e.getDeltaMovement();
            Vec3 towards=center.subtract(e.position());
            Vec3 horizontal=new Vec3(towards.x,0,towards.z);
            double pull=Math.min(.37,horizontal.length()*.18);
            Vec3 carry=horizontal.normalize().scale(pull);
            double lift=Math.max(-.16,Math.min(.38,(center.y+2.5-e.getY())*.23));
            // Ordinary forced movement drives the existing movement/bleed logic.
            e.setDeltaMovement(velocity.x*.30+carry.x,lift,velocity.z*.30+carry.z);
            e.hurtMarked=true;
            e.fallDistance=0;
        }
        if (vortex.emit) StormRightFx.emit(level,1,center,(float)RADIUS);
        vortex.emit=!vortex.emit;
        tickLandings(p,vortex.caught);
    }

    static void release(ServerPlayer p) {
        Vortex vortex=ACTIVE.remove(p);
        if (vortex==null || vortex.level!=p.serverLevel()) return;
        ServerLevel level=vortex.level;
        long now=level.getGameTime();
        Vec3 toss=p.getLookAngle().scale(1.24).add(0,.31,0);
        Map<LivingEntity,Landing> landings=LANDINGS.computeIfAbsent(p,key->new LinkedHashMap<>());
        boolean launched=false;
        for (LivingEntity e:vortex.caught) {
            if (e.level()!=level || !Storm.valid(p,e)
                    || e.getBoundingBox().getCenter().distanceToSqr(vortex.center)>RADIUS*RADIUS
                    || !visible(p,vortex.center,e.getBoundingBox().getCenter())) continue;
            e.setDeltaMovement(toss);
            e.hurtMarked=true;
            e.fallDistance=0;
            // Rapid recasts can throw every current target. Keep only the latest toss per
            // target, and shed the oldest follow-up before exceeding the tracking budget.
            landings.remove(e);
            if (landings.size()>=MAX_LANDINGS) {
                Iterator<LivingEntity> oldest=landings.keySet().iterator();
                oldest.next();
                oldest.remove();
            }
            landings.put(e,new Landing(level,now));
            launched=true;
        }
        if (landings.isEmpty()) LANDINGS.remove(p);
        if (launched) StormRightFx.emit(level,5,vortex.center,(float)RADIUS);
    }

    private static void tickLandings(ServerPlayer p,List<LivingEntity> caught) {
        Map<LivingEntity,Landing> landings=LANDINGS.get(p);
        if (landings==null) return;
        ServerLevel level=p.serverLevel();
        long now=level.getGameTime();
        for (Iterator<Map.Entry<LivingEntity,Landing>> i=landings.entrySet().iterator();i.hasNext();) {
            Map.Entry<LivingEntity,Landing> entry=i.next();
            Landing landing=entry.getValue();
            LivingEntity e=entry.getKey();
            long age=now-landing.launchedAt();
            if (landing.level()!=level || e.level()!=level || !Storm.valid(p,e) || e.isRemoved()
                    || age>=MAX_LANDING_TICKS) {
                i.remove();
            } else if (age>=3 && e.onGround() && !caught.contains(e)) {
                WeatherEffects.shatterNow(e);
                i.remove();
            }
        }
        if (landings.isEmpty()) LANDINGS.remove(p);
    }

    static void cancel(ServerPlayer p) {
        ACTIVE.remove(p);
    }

    static void clear(ServerPlayer p) {
        cancel(p);
        LANDINGS.remove(p);
    }

    private static Vec3 aim(ServerPlayer p) {
        // Nudge the anchor to the near side of a clipped block face.
        return StormRight.aim(p).subtract(p.getLookAngle().scale(.08));
    }

    private static boolean loaded(ServerLevel level,Vec3 pos) {
        return level.hasChunkAt(BlockPos.containing(pos));
    }

    private static boolean visible(ServerPlayer p,Vec3 from,Vec3 to) {
        return p.serverLevel().clip(new ClipContext(from,to,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p))
                .getType()==HitResult.Type.MISS;
    }
}
