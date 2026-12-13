package dev.xgeneration.magneto;

import dev.xgeneration.SuitFlight;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.ElderGuardian;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.Tags;
import org.joml.Vector3f;

import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/** Two presses, two poles. Preserve entity identity, AI, effects and any running fuse. */
final class MagneticSwap {
    private static final int RANGE = 36, WINDOW = 100, COOLDOWN = 80;
    private static final String READY = "XGenerationMagneticSwapReady";
    private static final DustParticleOptions NORTH = new DustParticleOptions(new Vector3f(.95f, .14f, .36f), 1.2f);
    private static final DustParticleOptions SOUTH = new DustParticleOptions(new Vector3f(.65f, .25f, 1f), 1.2f);
    private record Mark(ResourceKey<Level> dimension, UUID target, long expires) {}
    private static final Map<ServerPlayer, Mark> MARKS = new WeakHashMap<>();

    private MagneticSwap() {}

    static int remaining(ServerPlayer p) {
        return (int)Math.min(COOLDOWN, Math.max(0L, p.getPersistentData().getLong(READY) - p.level().getGameTime()));
    }

    static void clear(ServerPlayer p) {
        // Cooldown belongs to the wearer, not the equipped items. Never clear it on unequip.
        MARKS.remove(p);
    }

    static void release(ServerPlayer p) {} // Both stages are edge-triggered.

    static void tick(ServerPlayer p) {
        if (!MARKS.containsKey(p)) return;
        LivingEntity marked = resolve(p);
        if (marked != null && p.tickCount % 5 == 0) {
            Vec3 pos = marked.position().add(0, marked.getBbHeight() + .25, 0);
            p.serverLevel().sendParticles(NORTH, pos.x, pos.y, pos.z, 4, .15, .04, .15, 0);
        }
    }

    static void press(ServerPlayer p) {
        if (!available(p)) {
            clear(p);
            return;
        }
        long now = p.serverLevel().getGameTime();
        long remaining = p.getPersistentData().getLong(READY) - now;
        if (remaining > 0) {
            hint(p, "双极互换 · " + ((remaining + 19) / 20) + " 秒");
            return;
        }
        LivingEntity first = resolve(p);
        LivingEntity next = p.isShiftKeyDown() ? p : aim(p);
        if (next == null) {
            hint(p, "瞄准敌人，或潜行选中自己");
            return;
        }
        if (next != p && boss(next)) {
            clear(p);
            Vec3 exit = flank(p, next);
            if (exit == null) {
                hint(p, "目标身侧没有安全落点");
                return;
            }
            Vec3 start = p.position();
            MagneticZone.free(p);
            relocate(p, exit, Vec3.ZERO);
            complete(p, now, start, exit);
            return;
        }
        if (first == null) {
            MARKS.put(p, new Mark(p.level().dimension(), next.getUUID(), now + WINDOW));
            hint(p, "首极：" + next.getName().getString() + " · 5 秒内选另一极");
            p.level().playSound(null, next.blockPosition(), SoundEvents.BEACON_POWER_SELECT,
                    SoundSource.PLAYERS, .55f, 1.55f);
            return;
        }
        if (first == next) {
            clear(p);
            hint(p, "已取消双极标记");
            return;
        }

        Vec3 a = first.position(), b = next.position();
        // Both checks precede either move. Ignore only the vacating partner, never a third party.
        if ((first != p && !visible(p, first.getBoundingBox().getCenter()))
                || !fits(first, b, next) || !fits(next, a, first)
                || at(first, b).intersects(at(next, a))) {
            hint(p, "换位受阻，重新选择另一极");
            return;
        }
        Vec3 velocityA = first.getDeltaMovement(), velocityB = next.getDeltaMovement();
        MagneticZone.free(first);
        MagneticZone.free(next);
        relocate(first, b, velocityB);
        relocate(next, a, velocityA);
        MagneticHand.swapped(p, first, next);
        complete(p, now, a, b);
    }

    private static void complete(ServerPlayer p, long now, Vec3 a, Vec3 b) {
        clear(p);
        p.getPersistentData().putLong(READY, now + COOLDOWN);
        burst(p.serverLevel(), a, NORTH);
        burst(p.serverLevel(), b, SOUTH);
    }

    private static void hint(ServerPlayer p, String message) {
        p.displayClientMessage(Component.literal(message), true);
    }

    private static void burst(ServerLevel level, Vec3 pos, DustParticleOptions dust) {
        level.sendParticles(dust, pos.x, pos.y + .9, pos.z, 24, .36, .68, .36, .02);
        level.playSound(null, pos.x, pos.y, pos.z, SoundEvents.ENDERMAN_TELEPORT,
                SoundSource.PLAYERS, .7f, 1.2f);
    }

    private static boolean available(LivingEntity e) {
        return e.isAlive() && !e.isSpectator() && !e.isRemoved() && !e.isSleeping()
                && !e.isPassenger() && !e.isVehicle();
    }

    private static boolean boss(LivingEntity e) {
        return e instanceof EnderDragon || e instanceof WitherBoss || e instanceof Warden
                || e instanceof ElderGuardian || e.getMaxHealth() >= 150 || e.getType().is(Tags.EntityTypes.BOSSES);
    }

    private static boolean eligible(ServerPlayer p, Mob m) {
        return available(m) && !MagneticHand.holding(m) && !MagneticCurtain.holding(m) && !m.isInvulnerable() && !p.isAlliedTo(m) && !m.isAlliedTo(p)
                && !(m instanceof OwnableEntity owned && owned.getOwnerUUID() != null)
                && !m.getPersistentData().contains("VenomMinion")
                && (m instanceof Enemy || m.getTarget() == p || boss(m));
    }

    private static LivingEntity resolve(ServerPlayer p) {
        Mark mark = MARKS.get(p);
        if (mark == null) return null;
        if (available(p) && mark.dimension().equals(p.level().dimension()) && p.level().getGameTime() < mark.expires()) {
            if (p.getUUID().equals(mark.target())) return p;
            if (p.serverLevel().getEntity(mark.target()) instanceof Mob mob && eligible(p, mob)
                    && !boss(mob) && p.distanceToSqr(mob) <= RANGE * RANGE) return mob;
        }
        clear(p);
        return null;
    }

    private static Mob aim(ServerPlayer p) {
        Vec3 eye = p.getEyePosition(), end = eye.add(p.getLookAngle().scale(RANGE));
        Mob best = null;
        double nearest = Double.POSITIVE_INFINITY;
        // Do not clip the whole 36-block ray into unloaded terrain when there is no candidate.
        for (Mob m : p.level().getEntitiesOfClass(Mob.class, new AABB(eye, end).inflate(1),
                m -> eligible(p, m) && p.distanceToSqr(m) <= RANGE * RANGE)) {
            AABB box = m.getBoundingBox().inflate(.12);
            Vec3 hit = box.contains(eye) ? eye : box.clip(eye, end).orElse(null);
            if (hit == null || hit.distanceToSqr(eye) >= nearest || !visible(p, m.getBoundingBox().getCenter())) continue;
            nearest = hit.distanceToSqr(eye);
            best = m;
        }
        return best;
    }

    private static boolean visible(ServerPlayer p, Vec3 end) {
        Vec3 eye = p.getEyePosition();
        return loaded(p.level(), new AABB(eye, end)) && p.level().clip(new ClipContext(
                eye, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p)).getType() == HitResult.Type.MISS;
    }

    private static boolean loaded(Level level, AABB box) {
        int x0 = (int) Math.floor(box.minX) >> 4, x1 = (int) Math.floor(box.maxX) >> 4;
        int z0 = (int) Math.floor(box.minZ) >> 4, z1 = (int) Math.floor(box.maxZ) >> 4;
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++)
            if (!level.hasChunkAt(new BlockPos(x << 4, 0, z << 4))) return false;
        return true;
    }

    private static AABB at(Entity mover, Vec3 dest) {
        return mover.getBoundingBox().move(dest.subtract(mover.position())).deflate(.001);
    }

    private static boolean fits(LivingEntity mover, Vec3 dest, Entity partner) {
        Level level = mover.level();
        AABB box = at(mover, dest);
        BlockPos min = BlockPos.containing(box.minX, box.minY - .05, box.minZ);
        BlockPos max = BlockPos.containing(box.maxX, box.maxY, box.maxZ);
        if (box.minY < level.getMinBuildHeight() || box.maxY >= level.getMaxBuildHeight()
                || !level.getWorldBorder().isWithinBounds(min) || !level.getWorldBorder().isWithinBounds(max)
                || !loaded(level, box.inflate(1)) || level.getBlockCollisions(mover, box).iterator().hasNext()
                || level.containsAnyLiquid(box) || !level.getEntities(mover, box, other -> other != partner
                && !other.isSpectator() && other.isAlive() && (other instanceof LivingEntity || other.canBeCollidedWith())).isEmpty())
            return false;
        for (BlockPos pos : BlockPos.betweenClosed(min, max)) {
            var state = level.getBlockState(pos);
            if (state.is(Blocks.FIRE) || state.is(Blocks.SOUL_FIRE) || state.is(Blocks.LAVA)
                    || state.is(Blocks.CACTUS) || state.is(Blocks.MAGMA_BLOCK) || state.is(Blocks.POWDER_SNOW)
                    || state.is(Blocks.CAMPFIRE) || state.is(Blocks.SOUL_CAMPFIRE) || state.is(Blocks.SWEET_BERRY_BUSH)
                    || state.is(Blocks.END_PORTAL) || state.is(Blocks.NETHER_PORTAL) || state.is(Blocks.END_GATEWAY)) return false;
        }
        return true;
    }

    private static Vec3 flank(ServerPlayer p, LivingEntity boss) {
        // Prefer either flank. Look up or down one block in case the arena is uneven.
        boolean flying = p.getAbilities().flying || SuitFlight.isFlying(p);
        double radius = .5 * (boss.getBbWidth() + p.getBbWidth()) + 1.1;
        for (int angle : new int[]{90, -90, 135, -135, 45, -45, 180, 0}) {
            Vec3 offset = Vec3.directionFromRotation(0, boss.getYRot() + angle).scale(radius);
            for (int dy : new int[]{0, 1, -1}) {
                Vec3 dest = boss.position().add(offset).add(0, dy, 0);
                if (p.position().distanceToSqr(dest) > RANGE * RANGE || !fits(p, dest, null)
                        || !visible(p, dest.add(0, p.getEyeHeight(), 0))) continue;
                if (flying || p.level().getBlockCollisions(p, at(p, dest).move(0, -.45, 0)).iterator().hasNext())
                    return dest;
            }
        }
        return null;
    }

    private static void relocate(LivingEntity entity, Vec3 pos, Vec3 velocity) {
        if (entity instanceof ServerPlayer player) {
            player.connection.teleport(pos.x, pos.y, pos.z, player.getYRot(), player.getXRot());
        } else {
            if (entity instanceof Mob mob) mob.getNavigation().stop();
            entity.teleportTo(pos.x, pos.y, pos.z);
        }
        entity.setDeltaMovement(velocity);
        entity.hasImpulse = true;
        entity.hurtMarked = true;
        entity.fallDistance = 0;
    }
}
