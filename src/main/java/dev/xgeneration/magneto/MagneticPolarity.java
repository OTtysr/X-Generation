package dev.xgeneration.magneto;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.ElderGuardian;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.Tags;
import org.joml.Vector3f;

import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;

/** Server-only: short release pulls to the reticle, hold and release repels.
 * Uses ordinary collision-aware mob movement; never turns off gravity/AI or edits terrain. */
final class MagneticPolarity {
    private static final int HOLD = 8, COOLDOWN = 80, MAX_TARGETS = 24, RANGE = 32, DRIVE = 10;
    private static final String TIMER = "XGenerationMagnetoPolarityUntil";
    private static final DustParticleOptions PULL = new DustParticleOptions(new Vector3f(.65f,.22f,.94f), 1.1f);
    private static final DustParticleOptions PUSH = new DustParticleOptions(new Vector3f(1f,.14f,.32f), 1.2f);
    private static final Map<ServerPlayer, Field> ACTIVE = new WeakHashMap<>();

    private MagneticPolarity() {}

    private static final class Field {
        final ResourceKey<Level> dimension;
        final Map<UUID, Long> marked = new LinkedHashMap<>();
        final Map<UUID, Flight> flight = new LinkedHashMap<>();
        final Map<UUID, Integer> hits = new HashMap<>();
        final Set<Long> pairs = new HashSet<>();
        long pressed = -1;
        long launched;
        boolean repel;
        Vec3 focus;

        Field(ServerPlayer p) { dimension = p.level().dimension(); }
    }

    private static final class Flight {
        Vec3 previous;
        Vec3 impulse;
        int mobTick;
    }

    static int remaining(ServerPlayer p) {
        return (int)Math.min(COOLDOWN, Math.max(0L,
                p.getPersistentData().getLong(TIMER) - p.serverLevel().getGameTime()));
    }

    static void clear(ServerPlayer p) {
        ACTIVE.remove(p); // Keep the expiry across quick equipment changes.
    }

    private static Field field(ServerPlayer p) {
        Field f = ACTIVE.get(p);
        if (f == null || f.dimension != p.level().dimension()) {
            f = new Field(p);
            ACTIVE.put(p, f);
        }
        return f;
    }

    static void press(ServerPlayer p) {
        if (!p.isAlive() || p.isSpectator() || remaining(p) > 0) return;
        Field f = field(p);
        if (f.pressed >= 0) return;
        long now = p.serverLevel().getGameTime();
        f.marked.values().removeIf(t -> now - t > 20);
        f.pressed = now;
        scan(p, f, now);
    }

    static void tick(ServerPlayer p) {
        if (!p.isAlive() || p.isSpectator()) { clear(p); return; }
        long now = p.serverLevel().getGameTime();
        Field f = field(p);
        if (!f.flight.isEmpty()) {
            updateFlights(p, f, now);
            if (f.flight.isEmpty()) {
                f.pairs.clear();
                f.hits.clear();
            }
        }
        if (remaining(p) > 0) return;
        if (f.pressed < 0) {
            // Sample before key-down, so quick taps also remember a one-second sweep.
            if ((now & 1) == 0) {
                f.marked.values().removeIf(t -> now - t > 20);
                scan(p, f, now);
            }
            return;
        }
        long held = now - f.pressed;
        if (held > 100) { f.pressed = -1; f.marked.clear(); return; }
        if (held == HOLD) {
            p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.BEACON_ACTIVATE,
                    SoundSource.PLAYERS, .5f, 1.75f);
        }
        if ((held & 1) == 0) scan(p, f, now);
        if ((held & 3) == 0) {
            for (UUID id : f.marked.keySet()) {
                if (p.serverLevel().getEntity(id) instanceof Mob mob && target(p, mob)) {
                    Vec3 v = mob.getBoundingBox().getCenter();
                    p.serverLevel().sendParticles(held >= HOLD ? PUSH : PULL,
                            v.x, v.y, v.z, 3, .28, .48, .28, .01);
                }
            }
        }
    }

    static void release(ServerPlayer p) {
        Field f = ACTIVE.get(p);
        if (f == null || f.pressed < 0) return;
        if (!p.isAlive() || p.isSpectator() || f.dimension != p.level().dimension()) { clear(p); return; }
        long now = p.serverLevel().getGameTime();
        long held = now - f.pressed;
        f.pressed = -1;
        if (held < 0 || held > 100 || remaining(p) > 0) { f.marked.clear(); return; }
        f.repel = held >= HOLD;
        f.focus = scan(p, f, now);
        f.launched = now;
        f.flight.clear();
        f.hits.clear();
        f.pairs.clear();
        for (UUID id : f.marked.keySet()) {
            if (!(p.serverLevel().getEntity(id) instanceof Mob m) || !target(p,m) || boss(m)
                    || p.distanceToSqr(m) > RANGE * RANGE || !p.hasLineOfSight(m)) continue;
            Vec3 center = m.getBoundingBox().getCenter();
            Vec3 direction = f.repel ? center.subtract(p.getEyePosition()) : f.focus.subtract(center);
            if (direction.lengthSqr() < .01) continue;
            Vec3 velocity = f.repel ? direction.normalize().scale(2.4).add(0, .38, 0) : pull(direction);
            Flight flight = new Flight();
            if (drive(m, flight, velocity)) {
                MagneticZone.free(m);
                f.flight.put(id, flight);
            }
        }
        f.marked.clear();
        if (f.flight.isEmpty()) {
            p.displayClientMessage(Component.literal("磁极倒转：准星扫过可移动的敌人后再释放"), true);
            return;
        }
        p.getPersistentData().putLong(TIMER, now + COOLDOWN);
        p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.TRIDENT_THROW,
                SoundSource.PLAYERS, .9f, f.repel ? .75f : 1.4f);
        Vec3 origin = f.repel ? p.getEyePosition() : f.focus;
        p.serverLevel().sendParticles(f.repel ? PUSH : PULL, origin.x, origin.y, origin.z,
                24, .5, .55, .5, .04);
    }

    private static boolean target(ServerPlayer p, Mob m) {
        return m.isAlive() && !m.isInvulnerable() && !m.isSpectator()
                && (m instanceof Enemy || m.getTarget() == p || boss(m))
                && !m.isPassenger() && !m.isVehicle()
                && !m.isAlliedTo(p) && !p.isAlliedTo(m)
                && !(m instanceof OwnableEntity owned && owned.getOwnerUUID() != null)
                && !m.getPersistentData().contains("VenomMinion")
                && !MagneticCurtain.controls(m) && !MagneticHand.holding(m)
                && !controlledByOther(p, m);
    }

    private static boolean controlledByOther(ServerPlayer p, Mob mob) {
        for (var pair : ACTIVE.entrySet()) {
            if (pair.getKey() != p && pair.getValue().dimension == mob.level().dimension()
                    && pair.getValue().flight.containsKey(mob.getUUID())) return true;
        }
        return false;
    }

    private static boolean boss(Mob m) {
        return m instanceof EnderDragon || m instanceof WitherBoss || m instanceof Warden
                || m instanceof ElderGuardian || m.getMaxHealth() >= 150
                || m.getType().is(Tags.EntityTypes.BOSSES);
    }

    /** The first directly aimed boss anchors the field but is never one of its moving bodies. */
    private static Vec3 scan(ServerPlayer p, Field f, long now) {
        Vec3 eye = p.getEyePosition(), look = p.getLookAngle();
        int range = RANGE;
        while (range > 0 && !p.level().hasChunkAt(BlockPos.containing(eye.add(look.scale(range))))) range -= 4;
        var block = p.level().clip(new ClipContext(eye, eye.add(look.scale(range)),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        Vec3 end = block.getLocation();
        Vec3 focus = block.getType() == HitResult.Type.MISS ? eye.add(look.scale(Math.min(range, 12))) : end;
        double nearestBoss = Double.POSITIVE_INFINITY;
        var mobs = p.serverLevel().getEntitiesOfClass(Mob.class, new AABB(eye, end).inflate(1.5),
                m -> target(p, m) && m.distanceToSqr(p) <= RANGE * RANGE
                        && m.getBoundingBox().inflate(1.25).clip(eye, end).isPresent());
        mobs.sort(Comparator.comparingDouble(m -> m.distanceToSqr(p)));
        for (Mob m : mobs) {
            if (!p.hasLineOfSight(m)) continue;
            if (boss(m)) {
                var hit = m.getBoundingBox().inflate(.2).clip(eye, end);
                if (hit.isPresent() && eye.distanceToSqr(hit.get()) < nearestBoss) {
                    nearestBoss = eye.distanceToSqr(hit.get());
                    focus = m.getBoundingBox().getCenter();
                }
            } else if (f.marked.size() < MAX_TARGETS || f.marked.containsKey(m.getUUID())) {
                f.marked.put(m.getUUID(), now);
            }
        }
        return focus;
    }

    private static Vec3 pull(Vec3 delta) {
        return delta.normalize().scale(Math.min(3.2, delta.length()));
    }

    private static boolean drive(Mob m, Flight flight, Vec3 v) {
        if (!m.level().hasChunkAt(BlockPos.containing(m.position().add(v)))
                || !m.level().getWorldBorder().isWithinBounds(m.getBoundingBox().move(v))) return false;
        flight.previous = m.getBoundingBox().getCenter();
        flight.impulse = v;
        flight.mobTick = m.tickCount;
        m.setDeltaMovement(v);
        m.hurtMarked = true;
        m.fallDistance = 0;
        return true;
    }

    private static void updateFlights(ServerPlayer p, Field f, long now) {
        if (now - f.launched > DRIVE + 2) { f.flight.clear(); return; }
        var it = f.flight.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            if (!(p.serverLevel().getEntity(entry.getKey()) instanceof Mob m) || !target(p, m) || boss(m)) {
                it.remove();
                continue;
            }
            Flight flight = entry.getValue();
            if (flight.mobTick == m.tickCount) continue;
            Vec3 center = m.getBoundingBox().getCenter();
            Vec3 motion = center.subtract(flight.previous);
            Vec3 v = flight.impulse;
            if (motion.lengthSqr() > 25) { it.remove(); continue; } // Another ability teleported it.
            boolean wall = m.horizontalCollision && v.horizontalDistanceSqr() > .12
                    && motion.horizontalDistanceSqr() < v.horizontalDistanceSqr() * .88;
            boolean vertical = m.verticalCollision && Math.abs(v.y) > .25 && Math.abs(motion.y) < Math.abs(v.y) * .93;
            if (wall || vertical) {
                float speed = (float)Math.min(3, v.length());
                damage(p, f, m, (vertical && v.y > 0 ? 14 : 10) + 2 * speed);
                impact(p, center);
                it.remove();
                continue;
            }
            if (motion.lengthSqr() > .09) collide(p, f, m, flight.previous, center);
            Vec3 delta = f.focus.subtract(center);
            if (!m.isAlive() || now - f.launched >= DRIVE || (!f.repel && delta.lengthSqr() < .12)) {
                if (m.isAlive() && !f.repel) { m.setDeltaMovement(Vec3.ZERO); m.hurtMarked = true; }
                it.remove();
                continue;
            }
            Vec3 next = f.repel ? v.scale(.91) : pull(delta);
            if (!drive(m, flight, next)) it.remove();
        }
    }

    /** Sweep the distance actually travelled; a fast-moving mob can cross another in a single tick. */
    private static void collide(ServerPlayer p, Field f, Mob m, Vec3 from, Vec3 to) {
        if (f.hits.getOrDefault(m.getUUID(), 0) >= 2) return;
        double w = m.getBbWidth() / 2.0 + .04, h = m.getBbHeight() / 2.0;
        AABB sweep = new AABB(from, to).inflate(w, h, w);
        for (Mob other : p.serverLevel().getEntitiesOfClass(Mob.class, sweep, e -> e != m && target(p, e))) {
            AABB box = other.getBoundingBox().inflate(w, h, w);
            if (!box.contains(to) && box.clip(from, to).isEmpty()) continue;
            if (box.contains(from) && to.distanceToSqr(other.getBoundingBox().getCenter())
                    >= from.distanceToSqr(other.getBoundingBox().getCenter())) continue;
            int a = Math.min(m.getId(), other.getId()), b = Math.max(m.getId(), other.getId());
            if (!f.pairs.add(((long)a << 32) | (b & 0xffffffffL))) continue;
            damage(p, f, m, 12);
            damage(p, f, other, 12);
            impact(p, to);
            break;
        }
    }

    private static void damage(ServerPlayer p, Field f, Mob m, float amount) {
        int count = f.hits.getOrDefault(m.getUUID(), 0);
        if (count >= 2 || !m.isAlive()) return;
        f.hits.put(m.getUUID(), count + 1);
        Vec3 before = m.getDeltaMovement();
        m.hurt(p.damageSources().indirectMagic(p, p), amount);
        if (boss(m)) { m.setDeltaMovement(before); m.hurtMarked = true; }
    }

    private static void impact(ServerPlayer p, Vec3 at) {
        p.serverLevel().sendParticles(ParticleTypes.CRIT, at.x, at.y, at.z, 10, .3, .3, .3, .16);
        p.serverLevel().playSound(null, at.x, at.y, at.z, SoundEvents.ANVIL_LAND, SoundSource.PLAYERS, .3f, 1.5f);
    }
}
