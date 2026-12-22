package dev.xgeneration.magneto;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;

/** World-space Photon feedback for intercepting and relaunching real projectiles. */
public final class MagnetoFieldFx {
    private MagnetoFieldFx() {}
    private static final java.util.Map<ServerLevel,BeatBudget> BEATS=new java.util.WeakHashMap<>();
    private static final class BeatBudget{
        long tick=Long.MIN_VALUE;
        final java.util.Set<Long> cells=new java.util.HashSet<>();
    }
    // Co-located volleys have a single audible catch beat, not thirty-two simultaneous chains.
    private static boolean beat(ServerLevel world,Vec3 p){
        BeatBudget b=BEATS.computeIfAbsent(world,k->new BeatBudget());
        long now=world.getGameTime();
        if(b.tick!=now){b.tick=now;b.cells.clear();}
        var cell=net.minecraft.core.BlockPos.containing(p);
        return b.cells.size()<16&&b.cells.add(net.minecraft.core.BlockPos.asLong(cell.getX()>>3,cell.getY()>>3,cell.getZ()>>3));
    }

    public static void catchProjectile(ServerLevel level, Entity projectile) {
        Vec3 center = centerOf(projectile);
        MagnetoPhotonFxSync.capture(level,projectile.getId(),center,arrowAxis(projectile));
        if(beat(level,center))level.playSound(null, center.x, center.y, center.z, SoundEvents.CHAIN_HIT,
            SoundSource.PLAYERS, .58f, 1.09f + level.getRandom().nextFloat() * .16f);
    }

    /** One cue per actual recovered projectile; the client renders a volley in one shared effect. */
    public static void retrieve(ServerLevel level,Vec3 source,Vec3 slot,Projectile projectile){
        if(projectile==null||projectile.level()!=level||source==null||slot==null)return;
        MagnetoPhotonFxSync.retrieve(level,projectile.getId(),source,slot);
        if(beat(level,slot))level.playSound(null,slot.x,slot.y,slot.z,SoundEvents.CHAIN_PLACE,
            SoundSource.PLAYERS,.43f,1.18f+level.getRandom().nextFloat()*.10f);
    }

    public static void hover(ServerLevel level, Entity projectile) {
        int id = projectile.getId();
        // Stagger snapshots; the client owns the ring motion between them.
        if (Math.floorMod(level.getGameTime() + id, 5) != 0) return;
        MagnetoPhotonFxSync.held(level,id,centerOf(projectile),arrowAxis(projectile));
    }

    public static void release(ServerLevel level, ServerPlayer caster, Vec3 lookDirection, int count) {
        if (count <= 0) return;
        Vec3 forward = lookDirection.normalize();
        if (!Double.isFinite(forward.lengthSqr()) || forward.lengthSqr() < .5) {
            forward = caster.getLookAngle();
        }
        Vec3 root = caster.getEyePosition().add(0, -.33, 0);
        MagnetoPhotonFxSync.reflect(level,root,forward,count);
        Vec3 source = root.add(forward.scale(.64));
        level.playSound(null, source.x, source.y, source.z, SoundEvents.TRIDENT_THROW,
            SoundSource.PLAYERS, .48f + Math.min(count, 7) * .045f, .79f);
        level.playSound(null, source.x, source.y, source.z, SoundEvents.BEACON_POWER_SELECT,
            SoundSource.PLAYERS, .28f, 1.36f);
    }

    private static Vec3 centerOf(Entity projectile) {
        return projectile.position().add(0, projectile.getBbHeight() * .38, 0);
    }

    private static Vec3 arrowAxis(Entity projectile) {
        return Vec3.directionFromRotation(-projectile.getXRot(), -projectile.getYRot());
    }
}
