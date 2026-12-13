package dev.xgeneration.magneto;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.ElderGuardian;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.entity.projectile.Snowball;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.Tags;
import net.minecraftforge.event.entity.ProjectileImpactEvent;
import org.joml.Vector3f;

import java.util.*;

/** 铁幕降临. Server-thread only. No persistent AI, gravity, collision or invulnerability changes. */
final class MagneticCurtain {
    private static final int HOLD = 80, COOLDOWN = 700, MOB_LIMIT = 32, SHOT_LIMIT = 48;
    private static final String NEXT = "xgeneration.magneto.curtainUntil";
    private static final DustParticleOptions VIOLET = new DustParticleOptions(new Vector3f(.65f, .13f, .96f), 1.35f);
    private static final Map<UUID, Cast> ACTIVE = new HashMap<>();
    private static final Map<UUID, Cast> RESERVED = new HashMap<>();
    // Original projectiles, never replacements. Don't turn redirected enemy arrows into a PvP bypass.
    private static final Set<Projectile> REDIRECTED = Collections.newSetFromMap(new WeakHashMap<>());

    static {
        MinecraftForge.EVENT_BUS.addListener(MagneticCurtain::impact);
    }

    private MagneticCurtain() {}

    private record Captured(Vec3 anchor, Vec3 oldMotion, float oldFall) {}

    private static final class Cast {
        final ServerLevel level;
        final long deadline;
        final Map<UUID, Captured> targets = new LinkedHashMap<>();
        final Set<UUID> hit = new HashSet<>();
        Vec3 point, direction;
        int flight;
        boolean burst;

        Cast(ServerLevel level) {
            this.level = level;
            this.deadline = level.getGameTime() + HOLD;
        }

        void add(Entity e, Vec3 anchor) {
            if (RESERVED.putIfAbsent(e.getUUID(), this) != null) return;
            if (e instanceof Mob) MagneticZone.free(e);
            targets.put(e.getUUID(), new Captured(anchor, e.getDeltaMovement(), e.fallDistance));
            move(e, Vec3.ZERO);
        }
    }

    private static boolean hostile(ServerPlayer caster, Entity e) {
        return e instanceof Mob m && (m instanceof Enemy || m.getTarget() == caster)
                && m.isAlive() && !m.isInvulnerable() && !m.isSpectator()
                && !m.isAlliedTo(caster) && !caster.isAlliedTo(m)
                && !(m instanceof OwnableEntity owned && owned.getOwnerUUID() != null)
                && !m.getPersistentData().contains("VenomMinion");
    }

    private static boolean boss(Mob m) {
        return m instanceof EnderDragon || m instanceof WitherBoss || m instanceof Warden
                || m instanceof ElderGuardian || m.getMaxHealth() >= 150
                || m.getType().is(Tags.EntityTypes.BOSSES);
    }

    private static void impact(ProjectileImpactEvent event) {
        Projectile shot = event.getProjectile();
        if (!(shot.level() instanceof ServerLevel level)) return;
        Cast owner = RESERVED.get(shot.getUUID());
        if (owner != null && owner.level == level && owner.direction == null) {
            event.setCanceled(true);
        } else if (REDIRECTED.contains(shot) && event.getRayTraceResult() instanceof EntityHitResult hit
                && !(hit.getEntity() instanceof Enemy)) {
            event.setCanceled(true);
        }
    }

    static boolean controls(Entity e) {
        Cast c = RESERVED.get(e.getUUID());
        return c != null && c.level == e.level() && e.isAlive();
    }

    static boolean holding(Entity e) {
        return controls(e);
    }

    static int remaining(ServerPlayer p) {
        Cast c = ACTIVE.get(p.getUUID());
        if (c != null && c.direction == null) return 0;
        long left = p.getPersistentData().getLong(NEXT) - p.server.overworld().getGameTime();
        return (int) Math.max(0L, Math.min(COOLDOWN, left));
    }

    static void press(ServerPlayer p) {
        ServerLevel level = p.serverLevel();
        Cast old = ACTIVE.get(p.getUUID());
        if (old != null) {
            if (old.level != level) clear(p);
            else if (old.direction == null) launch(p, old);
            return;
        }
        long now = p.server.overworld().getGameTime();
        long left = p.getPersistentData().getLong(NEXT) - now;
        if (left > 0) {
            p.displayClientMessage(Component.literal("铁幕降临 · " + ((left + 19) / 20) + "s"), true);
            return;
        }
        Cast c = new Cast(level);
        AABB field = p.getBoundingBox().inflate(20);
        List<Mob> mobs = level.getEntitiesOfClass(Mob.class, field, m -> hostile(p, m) && !boss(m)
                && !m.isPassenger() && !m.isVehicle() && m.distanceToSqr(p) <= 400
                && !RESERVED.containsKey(m.getUUID()) && !MagneticHand.holding(m) && p.hasLineOfSight(m));
        mobs.sort(Comparator.comparingDouble(m -> m.distanceToSqr(p)));
        for (Mob m : mobs) {
            if (c.targets.size() >= MOB_LIMIT) break;
            // Check the entire ascent, not just the end point. Vanilla handles movement afterwards.
            int rise = 10;
            while (rise > 0 && !level.noCollision(m, m.getBoundingBox().expandTowards(0, rise * .5, 0))) rise--;
            c.add(m, m.position().add(0, rise * .5, 0));
        }
        // Restrict redirection to non-explosive vanilla projectile families. No TNT, fireballs or splash potions.
        int shots = 0;
        for (Projectile shot : level.getEntitiesOfClass(Projectile.class, field,
                q -> (q instanceof AbstractArrow || q instanceof Snowball) && q.isAlive()
                        && q.distanceToSqr(p) <= 400 && q.getDeltaMovement().lengthSqr() > .0001
                        && hostile(p, q.getOwner()) && p.hasLineOfSight(q)
                        && !RESERVED.containsKey(q.getUUID()) && !REDIRECTED.contains(q))) {
            if (shots++ >= SHOT_LIMIT) break;
            c.add(shot, shot.position());
        }
        if (c.targets.isEmpty()) {
            p.displayClientMessage(Component.literal("铁幕降临 · 附近没有可捕获的目标"), true);
            return;
        }
        ACTIVE.put(p.getUUID(), c);
        p.getPersistentData().putLong(NEXT, now + COOLDOWN);
        level.playSound(null, p.blockPosition(), SoundEvents.BEACON_ACTIVATE, SoundSource.PLAYERS, 1f, .65f);
        p.displayClientMessage(Component.literal("铁幕降临 · 4s | 再按：对地砸落 / 对空横扫"), true);
    }

    static void release(ServerPlayer p) {
        // The second key-down chooses the destination, not the key-up.
    }

    private static void launch(ServerPlayer p, Cast c) {
        Vec3 eye = p.getEyePosition();
        c.direction = p.getLookAngle().normalize();
        BlockHitResult block = c.level.clip(new ClipContext(eye, eye.add(c.direction.scale(40)),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        Vec3 end = block.getLocation();
        EntityHitResult aim = ProjectileUtil.getEntityHitResult(c.level, p, eye, end, new AABB(eye, end).inflate(1),
                e -> e instanceof Mob m && hostile(p, m) && boss(m));
        if (aim != null) c.point = aim.getEntity().position();
        else if (block.getType() == HitResult.Type.BLOCK && block.getDirection() == Direction.UP) c.point = end;
        c.level.playSound(null, p.blockPosition(), SoundEvents.BEACON_DEACTIVATE, SoundSource.PLAYERS, 1f, 1.35f);
        step(p, c);
    }

    static void tick(ServerPlayer p) {
        Cast c = ACTIVE.get(p.getUUID());
        if (c == null) return;
        if (!p.isAlive() || p.isSpectator() || c.level != p.serverLevel()) {
            clear(p);
            return;
        }
        long remaining = c.deadline - c.level.getGameTime();
        if (c.direction == null && remaining <= 0) {
            // No destination was confirmed. Return arrows to their previous course and let mobs fall normally.
            clear(p);
            return;
        }
        if (c.direction == null && remaining % 20 == 0)
            p.displayClientMessage(Component.literal("铁幕降临 · " + remaining / 20 + "s | 再按释放"), true);
        step(p, c);
    }

    private static void step(ServerPlayer p, Cast c) {
        boolean holding = c.direction == null;
        if (!holding) c.flight++;
        var it = c.targets.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            UUID id = entry.getKey();
            Captured captured = entry.getValue();
            Entity e = c.level.getEntity(id);
            boolean done = true;
            if (e != null && e.isAlive() && !e.isPassenger() && !e.isVehicle()
                    && (e instanceof Projectile || e instanceof Mob m && hostile(p, m) && !boss(m))) {
                if (holding) {
                    Vec3 delta = captured.anchor.subtract(e.position());
                    if (delta.lengthSqr() <= 49) {
                        move(e, limited(delta, .7));
                        if ((c.level.getGameTime() + e.getId()) % 5 == 0)
                            spark(c.level, e.getBoundingBox().getCenter(), 3);
                        done = false;
                    } else restore(e, captured);
                } else if (e instanceof Projectile shot) {
                    Vec3 dir = c.point == null ? c.direction : c.point.subtract(e.position()).normalize();
                    REDIRECTED.add(shot);
                    move(e, dir.scale(2.6));
                } else if (e instanceof Mob m) {
                    done = propel(p, c, m);
                }
            } else if (holding && e != null && e.isAlive()) restore(e, captured);
            if (done) {
                RESERVED.remove(id, c);
                it.remove();
            }
        }
        if (c.targets.isEmpty()) ACTIVE.remove(p.getUUID(), c);
    }

    private static boolean propel(ServerPlayer p, Cast c, Mob m) {
        boolean slam = c.point != null;
        Vec3 delta = slam ? c.point.subtract(m.position()) : c.direction;
        Vec3 motion = slam ? limited(delta, 2.8) : delta.scale(2.25);
        boolean arrived = slam && delta.lengthSqr() < 2.25;
        AABB path = m.getBoundingBox().expandTowards(motion);
        boolean blocked = !c.level.hasChunkAt(BlockPos.containing(m.position().add(motion)))
                || !c.level.getWorldBorder().isWithinBounds(path) || !c.level.noCollision(m, path);
        if (!arrived && !blocked && c.flight < (slam ? 30 : 14)) {
            move(m, motion);
            if (c.flight % 3 == 1) spark(c.level, m.position(), 2);
            if (!slam) {
                for (Mob other : c.level.getEntitiesOfClass(Mob.class, path,
                        t -> !c.targets.containsKey(t.getUUID()) && hostile(p, t) && !c.hit.contains(t.getUUID()))) {
                    if (c.hit.size() >= MOB_LIMIT * 2) break;
                    strike(p, c, other, 18);
                }
            }
            return false;
        }
        move(m, Vec3.ZERO);
        strike(p, c, m, slam ? 24 : 18);
        spark(c.level, m.position(), 9);
        if (slam && !c.burst && (arrived || delta.lengthSqr() <= 9)) {
            c.burst = true;
            c.level.playSound(null, BlockPos.containing(m.position()), SoundEvents.GENERIC_EXPLODE,
                    SoundSource.PLAYERS, .9f, .7f);
            for (Mob other : c.level.getEntitiesOfClass(Mob.class, m.getBoundingBox().inflate(5),
                    t -> !c.targets.containsKey(t.getUUID()) && hostile(p, t) && m.distanceToSqr(t) <= 25
                            && m.hasLineOfSight(t))) {
                if (c.hit.size() >= MOB_LIMIT * 2) break;
                strike(p, c, other, 20);
            }
        }
        return true;
    }

    private static void strike(ServerPlayer p, Cast c, Mob victim, float amount) {
        if (!c.hit.add(victim.getUUID())) return;
        Vec3 before = victim.getDeltaMovement();
        victim.hurt(p.damageSources().indirectMagic(p, p), amount);
        if (boss(victim)) {
            victim.setDeltaMovement(before);
            victim.hurtMarked = true;
        }
    }

    private static Vec3 limited(Vec3 vector, double max) {
        return vector.lengthSqr() > max * max ? vector.normalize().scale(max) : vector;
    }

    private static void move(Entity e, Vec3 velocity) {
        e.setDeltaMovement(velocity);
        e.hurtMarked = true;
        e.fallDistance = 0;
    }

    private static void restore(Entity e, Captured captured) {
        move(e, captured.oldMotion);
        e.fallDistance = captured.oldFall;
    }

    private static void spark(ServerLevel level, Vec3 pos, int count) {
        level.sendParticles(VIOLET, pos.x, pos.y, pos.z, count, .25, .35, .25, .01);
    }

    static void clear(ServerPlayer p) {
        Cast c = ACTIVE.remove(p.getUUID());
        if (c == null) return;
        c.targets.forEach((id, captured) -> {
            RESERVED.remove(id, c);
            Entity e = c.level.getEntity(id);
            if (e != null && e.isAlive()) {
                if (c.direction == null) restore(e, captured);
                else move(e, Vec3.ZERO);
            }
        });
    }
}
