package dev.xgeneration.phoenixfive;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class PhoenixCross {
    static final int MODE = 5;
    static final int MAX_POINTS = 24;
    private static final double RANGE = 42.0, LENGTH_LIMIT = 34.0, MIN_LENGTH = 1.25, SPACING = 0.52;
    private static final double LINE_RADIUS = 1.45, CROSS_RADIUS = 2.30;
    private static final int DRAW = 46, WAIT = 80, IGNITE = 8, COOLDOWN = 900;
    private static final Map<UUID, Cast> CASTS = new HashMap<>();
    private enum Phase { READY, FIRST, BETWEEN, SECOND, IGNITING }

    private static final class Cast {
        Phase phase = Phase.READY;
        ResourceKey<Level> dimension;
        final List<Vec3> first = new ArrayList<>();
        final List<Vec3> second = new ArrayList<>();
        Vec3 junction, lastAim;
        double liftY, length;
        float strength;
        long until, allUntil, nextAvailable, lastSample = Long.MIN_VALUE;
    }

    private PhoenixCross() {}

    static void begin(ServerPlayer p, long now, float strength) {
        if (!usable(p)) return;
        Cast c = CASTS.computeIfAbsent(p.getUUID(), id -> new Cast());
        if (c.phase != Phase.READY && (!p.level().dimension().equals(c.dimension) || now >= c.allUntil)) {
            clear(p, c);
        }
        if (c.phase == Phase.BETWEEN && now < c.until) {
            c.second.clear();
            startStroke(p, c, Phase.SECOND, now);
            return;
        }
        if (c.phase != Phase.READY) return;
        if (now < c.nextAvailable) {
            p.displayClientMessage(Component.translatable("message.xgeneration.phoenix_five.cd",
                String.format(java.util.Locale.ROOT, "%.1f", (c.nextAvailable - now) / 20.0)), true);
            return;
        }
        c.dimension = p.level().dimension();
        c.liftY = p.getY() + 3.15;
        c.allUntil = now + 20 * 10;
        c.strength = strength;
        p.setDeltaMovement(p.getDeltaMovement().multiply(.55, 0, .55).add(0, .43, 0));
        p.hurtMarked = true;
        PhoenixFiveFx.broadcastAnim(p, "phoenix_wrath", 1.0f, 25, true);
        p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.ENDER_DRAGON_FLAP, SoundSource.PLAYERS, .56f, 1.18f);
        startStroke(p, c, Phase.FIRST, now);
        hint(p, "first");
    }

    private static void startStroke(ServerPlayer p, Cast c, Phase phase, long now) {
        c.phase = phase;
        c.until = now + DRAW;
        c.length = 0;
        c.lastSample = Long.MIN_VALUE;
        c.lastAim = null;
        sample(p, c, now, false);
    }

    static void held(ServerPlayer p, long now) {
        Cast c = CASTS.get(p.getUUID());
        if (c == null || (c.phase != Phase.FIRST && c.phase != Phase.SECOND)) return;
        if (now >= c.until) {
            finish(p, c, now);
            return;
        }
        sample(p, c, now, false);
    }

    static void release(ServerPlayer p, long now) {
        Cast c = CASTS.get(p.getUUID());
        if (c != null && (c.phase == Phase.FIRST || c.phase == Phase.SECOND)) {
            if (!usable(p) || !p.level().dimension().equals(c.dimension) || now >= c.allUntil) clear(p, c);
            else finish(p, c, now);
        }
    }

    private static void finish(ServerPlayer p, Cast c, long now) {
        sample(p, c, now, true);
        List<Vec3> path = c.phase == Phase.FIRST ? c.first : c.second;
        boolean first = c.phase == Phase.FIRST;
        if (path.size() < 2 || c.length < MIN_LENGTH) {
            if (first) {
                c.nextAvailable = now + 32;
                clear(p, c);
            } else {
                c.second.clear();
                c.phase = Phase.BETWEEN;
                c.until = now + 42;
                publish(p, c, false);
            }
            hint(p, "too_short");
            return;
        }
        if (first) {
            c.phase = Phase.BETWEEN;
            c.until = now + WAIT;
            hint(p, "second");
            publish(p, c, false);
        } else {
            c.junction = PhoenixCrossGeometry.findCrossing(c.first, c.second, 1.5);
            c.phase = Phase.IGNITING;
            c.until = now + IGNITE;
            c.nextAvailable = now + COOLDOWN;
            publish(p, c, false);
            p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.BEACON_POWER_SELECT, SoundSource.PLAYERS, .38f, 1.7f);
        }
    }

    private static void sample(ServerPlayer p, Cast c, long now, boolean tail) {
        if (!tail && c.lastSample != Long.MIN_VALUE && now - c.lastSample < 2) return;
        if (!usable(p) || !p.level().dimension().equals(c.dimension)) return;
        c.lastSample = now;
        List<Vec3> path = c.phase == Phase.FIRST ? c.first : c.second;
        if (path.size() >= MAX_POINTS) return;
        Vec3 aimDir = p.getLookAngle();
        // Rising moves the ray origin even with a still crosshair; don't count that drift as drawing.
        if (c.lastAim != null && aimDir.dot(c.lastAim) > .99996) return;
        Vec3 point = aim(p);
        if (point == null) return;
        if (!path.isEmpty()) {
            Vec3 prev = path.get(path.size() - 1);
            double delta = prev.distanceTo(point);
            if (delta < SPACING || Math.abs(point.y - prev.y) > 5.0) return;
            double available = LENGTH_LIMIT - c.length;
            if (available < SPACING) return;
            if (delta > available) {
                point = prev.lerp(point, available / delta);
                delta = available;
            }
            c.length += delta;
        }
        path.add(point);
        c.lastAim = aimDir;
        publish(p, c, false);
    }

    private static Vec3 aim(ServerPlayer p) {
        ServerLevel level = p.serverLevel();
        Vec3 eye = p.getEyePosition();
        Vec3 far = eye.add(p.getLookAngle().scale(RANGE));
        var solid = level.clip(new ClipContext(eye, far, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        Vec3 stop = solid.getType() == HitResult.Type.MISS ? far : solid.getLocation();
        LivingEntity aimed = null;
        Vec3 contact = null;
        double nearest = eye.distanceToSqr(stop);
        for (var ent : level.getEntitiesOfClass(LivingEntity.class, new AABB(eye, stop).inflate(1.0), t -> valid(p, t))) {
            var hit = ent.getBoundingBox().inflate(.10).clip(eye, stop);
            if (hit.isPresent() && eye.distanceToSqr(hit.get()) < nearest) {
                aimed = ent;
                contact = hit.get();
                nearest = eye.distanceToSqr(contact);
            }
        }
        if (aimed != null) return new Vec3(contact.x, aimed.getY() + .14, contact.z);
        if (solid.getType() == HitResult.Type.MISS) return null;
        return stop.add(0, .10, 0);
    }

    static void tickServer(ServerPlayer p, long now) {
        Cast c = CASTS.get(p.getUUID());
        if (c == null || c.phase == Phase.READY) return;
        if (!usable(p) || !p.level().dimension().equals(c.dimension)
            || (now >= c.allUntil && c.phase != Phase.IGNITING)) {
            if (c.nextAvailable < now) c.nextAvailable = now + 32;
            clear(p, c);
            return;
        }
        if (c.phase == Phase.BETWEEN && now >= c.until) {
            c.nextAvailable = now + 32;
            clear(p, c);
            hint(p, "expired");
            return;
        }
        if (c.phase == Phase.IGNITING && now >= c.until) {
            erupt(p, c);
            reset(c);
            return;
        }
        // Short, bounded lift without changing flight abilities or activating Wrath.
        Vec3 mv = p.getDeltaMovement();
        double dy = Mth.clamp((c.liftY - p.getY()) * .25 + .055, -.18, .40);
        p.setDeltaMovement(mv.x * .84, dy, mv.z * .84);
        p.fallDistance = 0;
        p.hurtMarked = true;
    }

    private static void erupt(ServerPlayer p, Cast c) {
        ServerLevel level = p.serverLevel();
        Vec3 anchor = c.junction != null ? c.junction
            : c.first.get(c.first.size() - 1).lerp(c.second.get(c.second.size() - 1), .5);
        AABB area = new AABB(c.first.get(0), c.first.get(0));
        for (Vec3 point : c.first) area = area.minmax(new AABB(point, point));
        for (Vec3 point : c.second) area = area.minmax(new AABB(point, point));
        area = area.inflate(4.5, 5, 4.5);
        for (var enemy : level.getEntitiesOfClass(LivingEntity.class, area, t -> valid(p, t))) {
            Vec3 foot = enemy.position().add(0, .12, 0);
            Vec3 mid = enemy.getBoundingBox().getCenter();
            boolean cross = c.junction != null && (insideCross(foot, c.junction, enemy) || insideCross(mid, c.junction, enemy));
            double reach = LINE_RADIUS + Math.min(enemy.getBbWidth() * .5, 1.6);
            boolean line = distance(c, foot) <= reach * reach || distance(c, mid) <= reach * reach;
            if (!cross && !line) continue;
            // One hit per creature, with a separate stronger value at the actual crossing.
            enemy.invulnerableTime = 0;
            if (enemy.hurt(PhoenixFive.phoenixDamage(level, p), (cross ? 60.0f : 24.0f) * c.strength)) {
                enemy.setSecondsOnFire(cross ? 6 : 4);
            }
        }
        publish(p, c, true);
        level.playSound(null, anchor.x, anchor.y, anchor.z, SoundEvents.GENERIC_EXPLODE,
            SoundSource.PLAYERS, 1.18f, .80f);
        level.playSound(null, anchor.x, anchor.y, anchor.z, SoundEvents.BLAZE_SHOOT,
            SoundSource.PLAYERS, 1.08f, .83f);
        if (c.junction != null) {
            level.sendParticles(ParticleTypes.FLAME, anchor.x, anchor.y + .18, anchor.z, 26, .52, .42, .52, .07);
        }
        // No explosion entity, block change, or terrain ignition.
    }

    private static boolean insideCross(Vec3 point, Vec3 origin, LivingEntity e) {
        double r = CROSS_RADIUS + Math.min(e.getBbWidth() * .5, 1.6);
        double x = origin.x - point.x, z = origin.z - point.z;
        return x*x + z*z <= r*r && Math.abs(origin.y - point.y) <= 2.25;
    }

    private static double distance(Cast c, Vec3 point) {
        return Math.min(PhoenixCrossGeometry.distanceToPolylineSqr(point, c.first),
                 PhoenixCrossGeometry.distanceToPolylineSqr(point, c.second));
    }

    private static boolean valid(ServerPlayer p, LivingEntity t) {
        return t != p && t.isAlive() && !t.isSpectator() && !p.isAlliedTo(t);
    }

    private static boolean usable(ServerPlayer p) {
        return p.isAlive() && !p.isSpectator() && !p.isPassenger() && !p.isInWater() && PhoenixFive.worn(p);
    }

    private static void hint(ServerPlayer p, String key) {
        p.displayClientMessage(Component.translatable("message.xgeneration.phoenix_cross." + key), true);
    }

    private static void publish(ServerPlayer p, Cast c, boolean erupt) {
        PhoenixCrossNet.send(p, c.first, c.second, c.junction, erupt);
    }

    private static void reset(Cast c) {
        c.first.clear();
        c.second.clear();
        c.junction = null;
        c.phase = Phase.READY;
    }

    private static void clear(ServerPlayer p, Cast c) {
        reset(c);
        publish(p, c, false);
    }

    static void losePower(ServerPlayer p) {
        Cast c = CASTS.get(p.getUUID());
        if (c != null && c.phase != Phase.READY) clear(p, c);
    }

    static void logout(ServerPlayer p) {
        CASTS.remove(p.getUUID());
    }
}
