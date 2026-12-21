package dev.xgeneration.storm;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * A server-owned, one-way wind projectile. The axis is fixed by the crosshair at cast time:
 * only the visible wind spins, not the damaging trajectory.
 */
final class StormCycloneDrill {
    static final double COST=14.0;
    static final int COOLDOWN=80;
    private static final double SPEED=1.5, HIT_MARGIN=.24, WALL_MARGIN=.045;
    private static final int LIFETIME=12, MAX_CANDIDATES=32;
    private static final float DAMAGE=5.0F;
    private static final int TRAVEL=0, END=2, CONTACT=3, SPAWN=4;

    private final ServerLevel level;
    private final Vec3 step;
    private final boolean cold;
    private final Set<UUID> contacts=new HashSet<>();
    private boolean progressionCounted;
    private Vec3 position;
    private int age;
    private long nextImpactCue;
    private boolean closed;

    private StormCycloneDrill(ServerPlayer owner) {
        level=owner.serverLevel();
        position=owner.getEyePosition();
        step=owner.getLookAngle().normalize().scale(SPEED);
        cold=StormColdGust.local(owner);
    }

    static StormCycloneDrill launch(ServerPlayer owner) {
        StormCycloneDrill drill=new StormCycloneDrill(owner);
        drill.emit(owner,SPAWN,drill.position,drill.step);
        StormWindFeedback.drillRelease(owner,drill.position);
        return drill;
    }

    boolean tick(ServerPlayer owner) {
        if (closed) return true;
        if (owner.serverLevel()!=level || !owner.isAlive()) return finish(owner);

        Vec3 next=position.add(step);
        if (!loaded(position,next)) return finish(owner);

        // Clip the central axis first so targets behind walls aren't reached by the inflated sweep.
        var wall=level.clip(new ClipContext(position,next,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,owner));
        boolean blocked=wall.getType()!=HitResult.Type.MISS;
        if (blocked) {
            double distance=Math.max(0,position.distanceTo(wall.getLocation())-WALL_MARGIN);
            next=position.add(step.scale(distance/SPEED));
        }
        if (position.distanceToSqr(next)>1e-8) hitAlong(owner,position,next,step);
        if (closed) return true; // Hurt hooks can revoke the power synchronously.
        position=next;
        age++;
        if (blocked) impactCue(next,true);
        if (blocked || age>=LIFETIME) return finish(owner);
        if ((age & 1)==0) emit(owner,TRAVEL,position,step);
        return false;
    }

    void stop(ServerPlayer owner) {
        if (closed) return;
        closed=true;
        if (owner.serverLevel()==level) emit(owner,END,position,step);
    }

    private boolean finish(ServerPlayer owner) {
        stop(owner);
        return true;
    }

    private boolean loaded(Vec3 from,Vec3 to) {
        BlockPos a=BlockPos.containing(from), b=BlockPos.containing(to);
        if (!level.getWorldBorder().isWithinBounds(a) || !level.getWorldBorder().isWithinBounds(b)) return false;
        for (int x=Math.min(a.getX(),b.getX())>>4;x<=Math.max(a.getX(),b.getX())>>4;x++)
            for (int z=Math.min(a.getZ(),b.getZ())>>4;z<=Math.max(a.getZ(),b.getZ())>>4;z++)
                if (!level.getChunkSource().hasChunk(x,z)) return false;
        return true;
    }

    private void hitAlong(ServerPlayer player,Vec3 start,Vec3 end,Vec3 step) {
        var targets=new ArrayList<LivingEntity>();
        level.getEntities(EntityTypeTest.forClass(LivingEntity.class),new AABB(start,end).inflate(HIT_MARGIN),
                e->Storm.valid(player,e) && !contacts.contains(e.getUUID())
                        && contact(e.getBoundingBox().inflate(HIT_MARGIN),start,end)!=null,
                targets,MAX_CANDIDATES);
        int feedback=0;
        for (LivingEntity target:targets) {
            AABB body=target.getBoundingBox();
            Vec3 hit=contact(body.inflate(HIT_MARGIN),start,end);
            if (hit==null) continue;
            Vec3 bodyPoint=new Vec3(Mth.clamp(hit.x,body.minX,body.maxX),Mth.clamp(hit.y,body.minY,body.maxY),
                    Mth.clamp(hit.z,body.minZ,body.maxZ));
            // Inflation must not reach through a corner into a target behind solid collision.
            if (bodyPoint.distanceToSqr(hit)>1e-8 && (!loaded(hit,bodyPoint)
                    || level.clip(new ClipContext(hit,bodyPoint,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,player))
                    .getType()!=HitResult.Type.MISS)) continue;
            contacts.add(target.getUUID());
            // Not the legacy wind-blade damage type: vanilla armor and i-frames apply.
            boolean damaged=target.hurt(player.damageSources().playerAttack(player),DAMAGE);
            if (damaged && !progressionCounted) {
                progressionCounted=true;
                StormProgression.recordWind(player);
            }
            if (closed) return;
            if (damaged && cold) StormColdGust.apply(player,target);
            if (damaged && feedback++<2) {
                emit(player,CONTACT,hit,step);
                impactCue(hit,false);
            }
        }
    }

    private void impactCue(Vec3 point, boolean wall) {
        long now=level.getGameTime();
        if (now<nextImpactCue) return;
        nextImpactCue=now+4;
        StormWindFeedback.drillContact(level,point,wall);
    }

    private static Vec3 contact(AABB box,Vec3 start,Vec3 end) {
        return box.contains(start) ? start : box.clip(start,end).orElse(null);
    }

    private void emit(ServerPlayer player,int kind,Vec3 pos,Vec3 motion) {
        StormReturningBladeFx.emit(player,kind,pos,motion);
    }
}
