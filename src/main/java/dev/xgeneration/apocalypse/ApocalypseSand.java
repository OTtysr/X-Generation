package dev.xgeneration.apocalypse;

import com.mojang.math.Transformation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.ElderGuardian;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.Tags;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.*;

/** 黄沙敕令. Only the server moves the wave and selects targets. No real falling sand or explosions. */
public final class ApocalypseSand {
    private static final int DURATION = 80, COOLDOWN = 160, LIMIT = 16;
    private static final String TIMER = "XGenerationApocalypseSandUntil";
    private static final UUID SNARE = UUID.fromString("24e86f21-2144-5c1b-b0e9-0cfd5ec43ec1");
    private static final Map<UUID, Wave> ACTIVE = new HashMap<>();
    private static final BlockParticleOption SAND = new BlockParticleOption(ParticleTypes.BLOCK, Blocks.SAND.defaultBlockState());
    private static final DustParticleOptions GOLD = new DustParticleOptions(new Vector3f(.99f,.66f,.19f),1.18f);

    private ApocalypseSand() {}

    private static final class Wave {
        final ServerLevel level;
        final Vec3 goal, normal, start, tangent;
        final int steps;
        final long expiry;
        final Map<UUID, Tomb> captives = new LinkedHashMap<>();
        int progress;
        boolean queued;

        Wave(ServerPlayer owner, BlockHitResult hit) {
            level = owner.serverLevel();
            expiry = level.getGameTime() + DURATION;
            goal = hit.getLocation();
            normal = Vec3.atLowerCornerOf(hit.getDirection().getNormal());
            // Project the caster onto the aimed plane. At a wall, run up from the floor
            // or across from the side instead of drawing a beam through open air.
            Vec3 offset = owner.position().subtract(goal);
            Vec3 plane = offset.subtract(normal.scale(offset.dot(normal)));
            if (hit.getDirection().getAxis().isHorizontal()) {
                if (plane.lengthSqr() < 4) plane = new Vec3(0,-3,0);
                if (plane.lengthSqr() > 144) plane = plane.normalize().scale(12);
            }
            start = goal.add(plane);
            tangent = plane.lengthSqr() < .001 ? new Vec3(1,0,0) : normal.cross(plane).normalize();
            steps = Math.max(2, (int)Math.ceil(plane.length() / 1.65));
        }

        void remove() {
            captives.values().forEach(Tomb::remove);
            captives.clear();
        }
    }

    // A vanilla display packet gives clients a solid-looking lower-body shell even with
    // particles disabled. Never save an unregistered custom type, or leave a block on unload.
    private static final class Shell extends Display.BlockDisplay {
        private final long expiry;

        Shell(ServerLevel level, Mob mob, long until) {
            super(EntityType.BLOCK_DISPLAY, level);
            expiry = until;
            float w = Math.min(4f, mob.getBbWidth() + .28f);
            float h = Math.min(3f, mob.getBbHeight() * .52f);
            CompoundTag data = new CompoundTag();
            data.put("block_state", NbtUtils.writeBlockState(Blocks.SAND.defaultBlockState()));
            Transformation transform = new Transformation(new Vector3f(-w/2,0,-w/2),
                    new Quaternionf(),new Vector3f(w,h,w),new Quaternionf());
            Transformation.EXTENDED_CODEC.encodeStart(NbtOps.INSTANCE,transform).result()
                    .ifPresent(t -> data.put("transformation",t));
            readAdditionalSaveData(data);
            setPos(mob.position());
        }

        @Override public boolean shouldBeSaved() { return false; }
        @Override public void tick() {
            super.tick();
            if (level().getGameTime() >= expiry) discard();
        }
    }

    private static final class Tomb {
        final Mob mob;
        final Shell shell;
        final Vec3 origin;
        final boolean bound;

        Tomb(Wave wave, Mob m) {
            mob = m;
            origin = m.position();
            shell = new Shell(wave.level,m,wave.expiry);
            wave.level.addFreshEntity(shell);
            var speed = m.getAttribute(Attributes.MOVEMENT_SPEED);
            bound = !boss(m) && speed != null && speed.getModifier(SNARE) == null;
            if (bound) {
                speed.addTransientModifier(new AttributeModifier(SNARE,"Apocalypse sand",
                        -1, AttributeModifier.Operation.MULTIPLY_TOTAL));
                restrain();
            }
        }

        void restrain() {
            if (bound) {
                mob.getNavigation().stop();
                Vec3 v = mob.getDeltaMovement();
                mob.setDeltaMovement(0,Math.min(0,v.y),0);
            }
            if (!shell.isRemoved()) shell.setPos(mob.position());
        }

        void remove() {
            if (bound) {
                var speed = mob.getAttribute(Attributes.MOVEMENT_SPEED);
                if (speed != null) speed.removeModifier(SNARE);
            }
            if (!shell.isRemoved()) shell.discard();
        }
    }

    public static int remaining(ServerPlayer p) {
        Wave w = ACTIVE.get(p.getUUID());
        if (w != null && w.level == p.level() && w.expiry > w.level.getGameTime()) return 0;
        return (int)Math.max(0,Math.min(COOLDOWN,
                p.getPersistentData().getLong(TIMER) - p.server.overworld().getGameTime()));
    }

    public static boolean activate(ServerPlayer p) {
        if (!p.isAlive() || p.isSpectator()) { clear(p); return false; }
        Wave current = ACTIVE.get(p.getUUID());
        if (current != null) {
            if (current.level != p.level() || current.expiry <= current.level.getGameTime()) clear(p);
            else if (!current.captives.isEmpty()) { detonate(p,current); return true; }
            else if (current.progress < current.steps && !current.queued) {
                current.queued = true; // A fast double tap waits for the wave to arrive.
                return true;
            } else return false;
        }
        if (remaining(p) != 0) return false;
        Vec3 eye = p.getEyePosition(), look = p.getLookAngle();
        BlockHitResult hit = trace(p,eye,eye.add(look.scale(32)));
        if (hit == null) {
            // A horizontal aim over a flat arena should still catch the front rank.
            Vec3 ahead = eye.add(look.scale(15));
            hit = trace(p,ahead,ahead.add(0,-14,0));
        }
        if (hit == null || eye.distanceToSqr(hit.getLocation()) > 32*32) return false;
        Wave wave = new Wave(p,hit);
        ACTIVE.put(p.getUUID(),wave);
        p.getPersistentData().putLong(TIMER,p.server.overworld().getGameTime()+COOLDOWN);
        wave.level.playSound(null,p.blockPosition(),SoundEvents.SAND_PLACE,SoundSource.PLAYERS,1.4f,.5f);
        advance(p,wave);
        return true;
    }

    /** Refuse unloaded segments rather than asking the server to generate terrain. */
    private static BlockHitResult trace(ServerPlayer p, Vec3 from, Vec3 to) {
        ServerLevel level = p.serverLevel();
        AABB bounds = new AABB(from,to);
        if (!level.hasChunksAt(BlockPos.containing(bounds.minX,bounds.minY,bounds.minZ),
                BlockPos.containing(bounds.maxX,bounds.maxY,bounds.maxZ))) return null;
        BlockHitResult hit = level.clip(new ClipContext(from,to,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p));
        return hit.getType() == HitResult.Type.BLOCK && level.getWorldBorder().isWithinBounds(hit.getBlockPos()) ? hit : null;
    }

    private static boolean eligible(ServerPlayer p, Mob m) {
        return m.isAlive() && !m.isSpectator() && !m.isInvulnerable() && m.level() == p.level()
                && (m instanceof Enemy || m.getTarget() == p)
                && !m.isAlliedTo(p) && !p.isAlliedTo(m) && !(m instanceof OwnableEntity a && a.getOwnerUUID() != null)
                && !ApocalypsePossession.occupied(m) && !ApocalypseMindGiant.carrying(m)
                && !ApocalypseHorsemen.isHorseman(m) && !m.getPersistentData().contains("VenomMinion");
    }

    private static boolean boss(Mob m) {
        return m instanceof EnderDragon || m instanceof WitherBoss || m instanceof Warden
                || m instanceof ElderGuardian || m.getMaxHealth() >= 150 || m.getType().is(Tags.EntityTypes.BOSSES);
    }

    private static void advance(ServerPlayer p, Wave w) {
        double t = ++w.progress / (double)w.steps;
        Vec3 at = w.start.lerp(w.goal,t);
        for (int side = -1; side <= 1; side++) {
            Vec3 sample = at.add(w.tangent.scale(side*(.45+1.1*t)));
            BlockHitResult face = trace(p,sample.add(w.normal.scale(1.75)),sample.subtract(w.normal.scale(2.35)));
            if (face == null || Vec3.atLowerCornerOf(face.getDirection().getNormal()).dot(w.normal) < .5) continue;
            Vec3 surface = face.getLocation().add(w.normal.scale(.16));
            w.level.sendParticles(SAND,surface.x,surface.y,surface.z,12,.43,.17,.43,.075);
            w.level.sendParticles(GOLD,surface.x,surface.y,surface.z,4,.26,.12,.26,.03);
            if (side == 0) capture(p,w,surface,w.progress==w.steps ? 5.5 : 2.65);
        }
        if (w.progress == w.steps) {
            Vec3 center = w.goal.add(w.normal.scale(.15));
            capture(p,w,center,5.5);
            w.level.playSound(null,BlockPos.containing(center),SoundEvents.SAND_BREAK,SoundSource.PLAYERS,1.85f,.6f);
            w.level.sendParticles(SAND,center.x,center.y,center.z,80,1.5,.65,1.5,.16);
            if (w.queued && !w.captives.isEmpty()) detonate(p,w);
            else if (w.captives.isEmpty()) clear(p);
        }
    }

    private static void capture(ServerPlayer p, Wave w, Vec3 at, double radius) {
        if (w.captives.size() >= LIMIT) return;
        for (Mob m : w.level.getEntitiesOfClass(Mob.class,new AABB(at,at).inflate(radius),
                m -> eligible(p,m) && !m.isPassenger() && !m.isVehicle() && !w.captives.containsKey(m.getUUID()))) {
            if (w.captives.size() >= LIMIT) return;
            Vec3 center = m.getBoundingBox().getCenter();
            if (center.distanceToSqr(at) > radius*radius || !p.hasLineOfSight(m)
                    || trace(p,at,center) != null || ACTIVE.values().stream().anyMatch(a -> a.captives.containsKey(m.getUUID()))) continue;
            w.captives.put(m.getUUID(),new Tomb(w,m));
            w.level.playSound(null,m.blockPosition(),SoundEvents.SAND_PLACE,SoundSource.PLAYERS,.85f,.68f);
            w.level.sendParticles(SAND,m.getX(),m.getY()+.4,m.getZ(),24,.4,.45,.4,.12);
        }
    }

    public static void tick(ServerPlayer p) {
        Wave w = ACTIVE.get(p.getUUID());
        if (w == null) return;
        if (p.level() != w.level || !p.isAlive() || p.isSpectator() || w.level.getGameTime() >= w.expiry) {
            clear(p); return;
        }
        for (var iter = w.captives.values().iterator(); iter.hasNext();) {
            Tomb tomb = iter.next();
            Mob mob = tomb.mob;
            if (!eligible(p,mob) || mob.isPassenger() || mob.isVehicle() || mob.distanceToSqr(tomb.origin) > 16
                    || w.level.getEntity(mob.getUUID()) != mob) {
                tomb.remove();
                iter.remove();
                continue;
            }
            tomb.restrain();
            if ((w.level.getGameTime()+mob.getId())%6==0)
                w.level.sendParticles(GOLD,mob.getX(),mob.getY()+mob.getBbHeight()*.5,mob.getZ(),5,.4,.1,.4,.01);
        }
        if (w.progress < w.steps) advance(p,w);
        else if (w.captives.isEmpty()) clear(p);
    }

    private static void detonate(ServerPlayer p, Wave w) {
        ACTIVE.remove(p.getUUID(),w);
        Set<Mob> direct = new LinkedHashSet<>(), splash = new LinkedHashSet<>();
        for (Tomb tomb : w.captives.values()) {
            Mob m = tomb.mob;
            if (eligible(p,m) && m.distanceToSqr(tomb.origin)<=16 && w.level.getEntity(m.getUUID())==m) direct.add(m);
        }
        w.remove();
        for (Mob m : direct) {
            Vec3 pos = m.getBoundingBox().getCenter();
            w.level.sendParticles(SAND,pos.x,pos.y,pos.z,42,.65,.65,.65,.22);
            w.level.sendParticles(GOLD,pos.x,pos.y,pos.z,12,.45,.35,.45,.1);
            w.level.playSound(null,m.blockPosition(),SoundEvents.GENERIC_EXPLODE,SoundSource.PLAYERS,.55f,1.35f);
            if (splash.size() >= LIMIT*2) continue;
            for (Mob other : w.level.getEntitiesOfClass(Mob.class,m.getBoundingBox().inflate(3),
                    e -> !direct.contains(e) && eligible(p,e) && m.distanceToSqr(e)<=9 && m.hasLineOfSight(e))) {
                splash.add(other);
                if (splash.size() >= LIMIT*2) break;
            }
        }
        for (Mob m : direct) strike(p,m,24);
        for (Mob m : splash) strike(p,m,12);
    }

    private static void strike(ServerPlayer p, Mob m, float amount) {
        Vec3 previous = m.getDeltaMovement();
        m.hurt(p.damageSources().indirectMagic(p,p),amount);
        if (boss(m)) { m.setDeltaMovement(previous); m.hurtMarked=true; }
    }

    public static void clear(ServerPlayer p) {
        Wave w = ACTIVE.remove(p.getUUID());
        if (w != null) w.remove();
    }
}
