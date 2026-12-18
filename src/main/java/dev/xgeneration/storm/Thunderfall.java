package dev.xgeneration.storm;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Server-owned storm zone. No lightning entities, ignition, or block mutations. */
final class Thunderfall {
    private static final int MAX_CHARGE = 60;
    private static final int BOLT_INTERVAL = 10;
    private static final int CHARGE_FX_INTERVAL = 4;
    private static final int MAX_ZONES = 2;
    private static final int MARK_TICKS = 120;
    private static final int MAX_MARKS = 32;
    private static final int MAX_VISIBILITY_CHECKS = 24;
    private static final int MAX_SECONDARY_SHATTERS = 4;
    private static final double SHATTER_RADIUS = 3.0;
    private static final Map<ServerPlayer, State> STATES = new WeakHashMap<>();

    private Thunderfall() {}

    private static final class State {
        final ResourceKey<Level> dimension;
        final LinkedHashMap<UUID, Long> marks = new LinkedHashMap<>();
        final List<Zone> zones = new ArrayList<>(MAX_ZONES);
        int nextZone;
        long nextBolt;
        long nextChargeFx;

        void removeZone(int slot) {
            zones.remove(slot);
            if (nextZone > slot) --nextZone;
            if (nextZone >= zones.size()) nextZone = 0;
        }

        State(ServerPlayer p) {
            dimension = p.serverLevel().dimension();
        }
    }

    private static final class Zone {
        final Vec3 center;
        final Vec3 sightOrigin;
        final float radius;
        final float damage;
        final boolean infusedVisual;
        final float visualCharge;
        final Map<UUID, Integer> hits = new HashMap<>();
        int remaining;

        Zone(ServerPlayer p, Vec3 center, int age) {
            this.center = center;
            // Nudge away from the aimed block face before casting visibility rays.
            sightOrigin = center.add(p.getEyePosition().subtract(center).normalize().scale(.15)).add(0, .12, 0);
            radius = radius(age);
            damage = 7f + 3f * age / MAX_CHARGE;
            // Keep a released storm's visual identity even when its caster toggles form.
            infusedVisual = Storm.infused(p);
            visualCharge = age / (float) MAX_CHARGE;
            remaining = 3 + age / 15;
        }
    }

    private static int clampAge(int age) {
        return Math.max(0, Math.min(MAX_CHARGE, age));
    }

    private static float radius(int age) {
        return 2.5f + 5.5f * clampAge(age) / MAX_CHARGE;
    }

    private static State state(ServerPlayer p) {
        State state = STATES.get(p);
        if (state == null || !state.dimension.equals(p.serverLevel().dimension())) {
            state = new State(p);
            STATES.put(p, state);
        }
        return state;
    }

    static void charge(ServerPlayer p, Vec3 center, int age) {
        ServerLevel level = p.serverLevel();
        if (!level.hasChunkAt(BlockPos.containing(center))) return;
        State state = state(p);
        long now = level.getGameTime();
        if (now < state.nextChargeFx) return;
        state.nextChargeFx = now + CHARGE_FX_INTERVAL;
        if (Storm.infused(p)) {
            StormInfusionFx.emit(level, StormInfusionFx.Kind.SKY_CHARGE, p.getId(),
                    center, p.getEyePosition(), clampAge(age) / (float) MAX_CHARGE);
        } else StormRightFx.emit(level, 2, center, radius(age));
    }

    static void cast(ServerPlayer p, Vec3 center, int age) {
        if (!p.serverLevel().hasChunkAt(BlockPos.containing(center))) return;
        State state = state(p);
        // Releasing always creates a zone, but never increases the per-caster strike budget.
        // Keep the most recently released zone when there is pressure on the two-zone cap.
        if (state.zones.size() == MAX_ZONES) state.removeZone(0);
        state.zones.add(new Zone(p, center, clampAge(age)));
    }

    static void mark(ServerPlayer p, LivingEntity e) {
        if (p.level() != e.level() || !Storm.valid(p, e)) return;
        State state = state(p);
        long now = p.serverLevel().getGameTime();
        state.marks.values().removeIf(expires -> expires <= now);
        UUID id = e.getUUID();
        state.marks.remove(id);
        if (state.marks.size() >= MAX_MARKS) {
            state.marks.remove(state.marks.keySet().iterator().next());
        }
        state.marks.put(id, now + MARK_TICKS);
    }

    static void tick(ServerPlayer p) {
        State state = STATES.get(p);
        if (state == null) return;
        ServerLevel level = p.serverLevel();
        if (!p.isAlive() || !state.dimension.equals(level.dimension())) {
            clear(p);
            return;
        }

        long now = level.getGameTime();
        state.marks.values().removeIf(expires -> expires <= now);
        if (state.zones.isEmpty()) {
            if (state.marks.isEmpty() && now >= Math.max(state.nextBolt, state.nextChargeFx)) clear(p);
            return;
        }
        if (now < state.nextBolt) return;
        while (!state.zones.isEmpty()) {
            int slot = state.nextZone;
            Zone zone = state.zones.get(slot);
            if (!level.hasChunkAt(BlockPos.containing(zone.center))) {
                state.removeZone(slot);
                continue;
            }
            state.nextBolt = now + BOLT_INTERVAL;
            strike(p, level, state, zone);
            if (--zone.remaining <= 0) state.removeZone(slot);
            else state.nextZone = (slot + 1) % state.zones.size();
            break;
        }
    }

    private static void strike(ServerPlayer p, ServerLevel level, State state, Zone zone) {
        LivingEntity victim = level.getEntitiesOfClass(LivingEntity.class,
                        new AABB(zone.center, zone.center).inflate(zone.radius),
                        e -> Storm.valid(p, e) && e.distanceToSqr(zone.center) <= zone.radius * zone.radius)
                .stream()
                .sorted(Comparator
                        .comparingInt((LivingEntity e) -> state.marks.containsKey(e.getUUID()) ? 0 : 1)
                        .thenComparingInt(e -> zone.hits.getOrDefault(e.getUUID(), 0))
                        .thenComparingDouble(e -> e.distanceToSqr(zone.center))
                        .thenComparingInt(LivingEntity::getId))
                .limit(MAX_VISIBILITY_CHECKS)
                .filter(e -> visible(level, p, zone.sightOrigin, e))
                .findFirst().orElse(null);

        Vec3 impact = victim == null ? emptyImpact(level, zone) : victim.position();
        if (zone.infusedVisual) {
            StormInfusionFx.emit(level, StormInfusionFx.Kind.SKY_STRIKE, p.getId(),
                    impact, zone.center, zone.visualCharge);
        } else StormRightFx.emit(level, 3, impact, 1f);
        level.playSound(null, impact.x, impact.y, impact.z, SoundEvents.TRIDENT_THUNDER,
                SoundSource.PLAYERS, .55f, .95f + level.random.nextFloat() * .2f);
        if (victim == null) return;

        UUID id = victim.getUUID();
        int prior = zone.hits.getOrDefault(id, 0);
        float damage = zone.damage * Math.max(.25f, (float) Math.pow(.65, prior));
        if (victim.hurt(p.damageSources().indirectMagic(p, p), damage)) {
            zone.hits.put(id, prior + 1);
            if (victim.isAlive() && WeatherEffects.shatterNow(victim,!zone.infusedVisual)) {
                Vec3 at = victim.getBoundingBox().getCenter();
                if(!zone.infusedVisual) StormRightFx.emit(level, 4, at, (float) SHATTER_RADIUS);
                shatterNearby(p, level, victim, at,!zone.infusedVisual);
            }
        }
    }

    private static boolean visible(ServerLevel level, ServerPlayer p, Vec3 from, LivingEntity target) {
        return level.clip(new ClipContext(from, target.getBoundingBox().getCenter(), ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, p)).getType() == HitResult.Type.MISS;
    }

    private static void shatterNearby(ServerPlayer p, ServerLevel level, LivingEntity victim, Vec3 center,boolean legacyRing) {
        int remaining = MAX_SECONDARY_SHATTERS;
        var targets = level.getEntitiesOfClass(LivingEntity.class, new AABB(center, center).inflate(SHATTER_RADIUS),
                e -> e != victim && Storm.valid(p, e) && e.distanceToSqr(center) <= SHATTER_RADIUS * SHATTER_RADIUS
                        && e.hasEffect(WeatherEffects.ICE.get()));
        // Do not let a chain fracture recurse or repeatedly affect the same targets.
        targets.sort(Comparator.comparingDouble(e -> e.distanceToSqr(center)));
        int seen = 0;
        for (LivingEntity target : targets) {
            if (++seen > MAX_VISIBILITY_CHECKS || remaining == 0) break;
            if (!visible(level, p, center, target) || !WeatherEffects.shatterNow(target,legacyRing)) continue;
            --remaining;
        }
    }

    private static Vec3 emptyImpact(ServerLevel level, Zone zone) {
        double theta = level.random.nextDouble() * Math.PI * 2;
        double offset = Math.sqrt(level.random.nextDouble()) * zone.radius * .8;
        Vec3 point = zone.center.add(Math.cos(theta) * offset, 0, Math.sin(theta) * offset);
        return level.hasChunkAt(BlockPos.containing(point)) ? point : zone.center;
    }

    static void clear(ServerPlayer p) {
        STATES.remove(p);
    }
}
