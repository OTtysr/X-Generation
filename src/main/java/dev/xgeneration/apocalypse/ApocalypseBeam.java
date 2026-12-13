package dev.xgeneration.apocalypse;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.Comparator;

/** Instant piercing pulse. No projectile, explosion, persistent entity or terrain edit. */
public final class ApocalypseBeam {
    private static final String READY = "XGenerationApocalypseBeamUntil";
    private static final int COOLDOWN = 120, RANGE = 64, LIMIT = 48;
    private static final DustParticleOptions GOLD = new DustParticleOptions(new Vector3f(1f,.70f,.14f),1.25f);
    private static final DustParticleOptions VIOLET = new DustParticleOptions(new Vector3f(.66f,.17f,1f),1.85f);
    private ApocalypseBeam() {}

    public static int remaining(ServerPlayer p) {
        long now = p.server.overworld().getGameTime();
        return (int)Mth.clamp(p.getPersistentData().getLong(READY)-now,0L,(long)COOLDOWN);
    }

    public static boolean activate(ServerPlayer p) {
        if (!p.isAlive() || p.isRemoved() || p.isSpectator() || !Apocalypse.worn(p) || remaining(p)>0) return false;
        boolean giant = ApocalypseGiantForm.active(p);
        double radius = giant ? 1.5 : .65;
        Vec3 from = p.getEyePosition(), axis = p.getLookAngle().normalize();
        var level = p.serverLevel();
        // Stop short of unloaded chunks. Check the whole segment, including diagonal chunk corners.
        Vec3 end = from;
        for (int i=1; i<=RANGE; ++i) {
            Vec3 next = from.add(axis.scale(i));
            if (!loaded(p,end,next) || !level.getWorldBorder().isWithinBounds(BlockPos.containing(next))) break;
            end = next;
        }
        var hit = trace(p,from,end);
        Vec3 to = hit.getLocation();
        double length = from.distanceTo(to);
        if (length<.05) return false;
        p.getPersistentData().putLong(READY,p.server.overworld().getGameTime()+COOLDOWN);
        level.playSound(null,p.blockPosition(),SoundEvents.WARDEN_SONIC_BOOM, SoundSource.PLAYERS,1.2f,giant?.7f:1.2f);
        draw(p,from,to,axis,length,radius);
        var mobs = level.getEntitiesOfClass(Mob.class,new AABB(from,to).inflate(radius),m -> hostile(p,m));
        mobs.sort(Comparator.comparingDouble(m -> m.distanceToSqr(from)));
        int hits=0;
        for (Mob m : mobs) {
            AABB box = m.getBoundingBox();
            double along = box.getCenter().subtract(from).dot(axis);
            if (along < 0 && !box.contains(from)) continue;
            Vec3 core = from.add(axis.scale(Mth.clamp(along,0,length)));
            Vec3 contact = new Vec3(Mth.clamp(core.x,box.minX,box.maxX),Mth.clamp(core.y,box.minY,box.maxY),
                    Mth.clamp(core.z,box.minZ,box.maxZ));
            // The broad phase alone would hit through cover on either side of the beam.
            if (core.distanceToSqr(contact)>radius*radius || contact.subtract(from).dot(axis)>length+.001
                    || !level.getWorldBorder().isWithinBounds(m.blockPosition()) || !loaded(p,from,contact)
                    || trace(p,from,contact).getType()!=HitResult.Type.MISS || !hostile(p,m)) continue;
            if (m.hurt(p.damageSources().indirectMagic(p,p),giant?64f:40f)) {
                level.sendParticles(ParticleTypes.ELECTRIC_SPARK,contact.x,contact.y,contact.z,12,.2,.25,.2,.13);
            }
            if (++hits==LIMIT) break;
        }
        return true;
    }

    private static boolean hostile(ServerPlayer p, Mob m) {
        return m.isAlive() && !m.isSpectator() && !m.isInvulnerable() && m.level()==p.level()
                && (m instanceof Enemy || m.getTarget()==p) && !m.isAlliedTo(p) && !p.isAlliedTo(m)
                && !(m instanceof OwnableEntity tame && tame.getOwnerUUID()!=null)
                && !ApocalypseHorsemen.isHorseman(m) && !ApocalypsePossession.occupied(m)
                && !ApocalypseMindGiant.carrying(m) && !m.getPersistentData().contains("VenomMinion");
    }

    private static boolean loaded(ServerPlayer p, Vec3 a, Vec3 b) {
        AABB box = new AABB(a,b).inflate(.001);
        return p.serverLevel().hasChunksAt(BlockPos.containing(box.minX,box.minY,box.minZ),
                BlockPos.containing(box.maxX,box.maxY,box.maxZ));
    }

    private static HitResult trace(ServerPlayer p, Vec3 a, Vec3 b) {
        return p.serverLevel().clip(new ClipContext(a,b,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p));
    }

    private static void draw(ServerPlayer p, Vec3 from, Vec3 to, Vec3 axis, double length, double radius) {
        var level = p.serverLevel();
        Vec3 right = axis.cross(Math.abs(axis.y)>.98 ? new Vec3(1,0,0) : new Vec3(0,1,0)).normalize();
        Vec3 up = right.cross(axis);
        for (double d=.45; d<length; d+=.42) {
            Vec3 c=from.add(axis.scale(d));
            double width = radius * .72 * Math.min(1,Math.min(d,length-d));
            Vec3 twist=right.scale(Math.cos(1.65*d)*width).add(up.scale(Math.sin(1.65*d)*width));
            Vec3 a=c.add(twist), b=c.subtract(twist);
            level.sendParticles(VIOLET,a.x,a.y,a.z,2,.05,.05,.05,0);
            level.sendParticles(GOLD,b.x,b.y,b.z,2,.04,.04,.04,0);
            level.sendParticles(ParticleTypes.END_ROD,c.x,c.y,c.z,2,.04,.04,.04,0);
        }
        level.sendParticles(VIOLET,to.x,to.y,to.z,25,radius*.4,radius*.4,radius*.4,.04);
        level.sendParticles(ParticleTypes.ELECTRIC_SPARK,to.x,to.y,to.z,32,.18,.18,.18,.22);
    }

    // Only a timestamp survives firing. Re-equipping or changing dimensions must not bypass it.
    public static void tick(ServerPlayer p) {}
    public static void clear(ServerPlayer p) {}
}
