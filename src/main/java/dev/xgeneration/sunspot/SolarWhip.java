package dev.xgeneration.sunspot;

import dev.xgeneration.XGeneration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Solar Whip / Arc Sweep:
 * Automatically triggered when either hand sweeps its firing direction quickly
 * (manual mouse flick, fast tracking switch, or dual-hand pull-apart).
 * Deals a swept slash hit and leaves a lingering burning plasma arc in world space.
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
final class SolarWhip {
    private SolarWhip() {}

    private static final double SWEEP_MIN_DOT = 0.9954; // ~5.5 deg per tick
    private static final double SWEEP_MIN_ANGLE = Math.acos(SWEEP_MIN_DOT);
    private static final double SWEEP_MAX_ANGLE = 1.65; // ~95 deg safety clamp
    private static final int MAX_TICK_GAP = 2;
    private static final int MAX_ARCS_PER_PLAYER = 42;
    private static final int SLASH_COOLDOWN_TICKS = 6;
    private static final int BURN_INTERVAL_TICKS = 10;
    private static final int SOUND_COOLDOWN_TICKS = 4;
    private static final int BASE_ARC_LIFE = 52; // ~2.6s

    private static final class HandState {
        long lastTick = -100;
        Vec3 eye = Vec3.ZERO;
        Vec3 dir = Vec3.ZERO;
        double reach;
        float focus;
    }

    private static final class PlayerState {
        final HandState[] hands = {new HandState(), new HandState()};
        final Map<Integer, Long> slashCooldowns = new HashMap<>();
        long lastSoundTick = -100;
    }

    private static final class ResidualArc {
        final UUID ownerId;
        final ResourceKey<Level> dimension;
        final Vec3 a;
        final Vec3 b;
        final float focus;
        final long bornTick;
        final long expireTick;
        final float intensity;
        final float powerMul;

        ResidualArc(UUID ownerId, ResourceKey<Level> dimension, Vec3 a, Vec3 b,
                    float focus, long bornTick, int life, float intensity, float powerMul) {
            this.ownerId = ownerId;
            this.dimension = dimension;
            this.a = a;
            this.b = b;
            this.focus = focus;
            this.bornTick = bornTick;
            this.expireTick = bornTick + life;
            this.intensity = intensity;
            this.powerMul = powerMul;
        }
    }

    private static final WeakHashMap<ServerPlayer, PlayerState> STATES = new WeakHashMap<>();
    private static final Map<UUID, Deque<ResidualArc>> ARCS = new HashMap<>();

    static void onFire(ServerPlayer p, int activeHands, SolarAim.Plan plan, float focus, long now) {
        if (p == null || activeHands == 0) return;
        ServerLevel level = p.serverLevel();
        Vec3 eye = p.getEyePosition();
        double maxRange = SolarFire.range(focus);
        PlayerState state = STATES.computeIfAbsent(p, k -> new PlayerState());
        float powerMul = SolarAbsorption.power(p);
        DamageSource source = null;

        for (int slot = 0; slot < 2; slot++) {
            if ((activeHands & (1 << slot)) == 0) continue;
            SolarAim.Ray ray = plan.ray(slot);
            Vec3 dir = ray.direction();
            if (dir.lengthSqr() < 1e-6) continue;
            dir = dir.normalize();

            ClipResult curr = clipRay(level, p, eye, dir, maxRange, ray.target());
            HandState prev = state.hands[slot];
            long gap = now - prev.lastTick;

            if (gap > 0 && gap <= MAX_TICK_GAP && prev.dir.lengthSqr() > 0.5) {
                double dot = Mth.clamp(prev.dir.dot(dir), -1.0, 1.0);
                if (dot <= SWEEP_MIN_DOT) {
                    double rawAngle = Math.acos(dot);
                    double angle = Math.min(rawAngle, SWEEP_MAX_ANGLE);
                    float intensity = Mth.clamp((float) ((angle - SWEEP_MIN_ANGLE) / 0.42), 0.25f, 1.4f);

                    ClipResult prevClip = clipRay(level, p, eye, prev.dir, Math.min(prev.reach, maxRange), -1);
                    Vec3 a = prevClip.end;
                    Vec3 b = curr.end;
                    double segLen = a.distanceTo(b);

                    if (segLen >= 0.35) {
                        if (source == null) source = SolarFire.damageSource(p);
                        // Immediate swept slash hit (subdivided to avoid tunneling fast flicks).
                        applySweepSlash(level, p, state, eye, prev.dir, dir, prevClip.rawDist, curr.rawDist,
                                angle, focus, intensity, powerMul, source, now, a, b);

                        // Spawn lingering residual arc floating slightly off impacted surfaces.
                        int life = Mth.clamp(Math.round(BASE_ARC_LIFE + 12f * intensity), 44, 68);
                        addResidualArc(p.getUUID(), level.dimension(), a, b, focus, now, life, intensity, powerMul);

                        SolarFire.syncArcFx(p, slot, a, b, eye,
                                (float) prevClip.rawDist, (float) curr.rawDist, focus, life, intensity);

                        if (now - state.lastSoundTick >= SOUND_COOLDOWN_TICKS) {
                            state.lastSoundTick = now;
                            level.playSound(null, p.blockPosition(), SoundEvents.FIRECHARGE_USE,
                                    SoundSource.PLAYERS, 0.22f + 0.14f * Math.min(1f, intensity),
                                    1.52f + 0.28f * Math.min(1f, intensity));
                        }
                    }
                }
            }

            prev.lastTick = now;
            prev.eye = eye;
            prev.dir = dir;
            prev.reach = curr.rawDist;
            prev.focus = focus;
        }

        // Keep slash cooldown map tidy.
        if (state.slashCooldowns.size() > 64) {
            state.slashCooldowns.entrySet().removeIf(e -> now - e.getValue() > SLASH_COOLDOWN_TICKS * 2L);
        }
    }

    private record ClipResult(Vec3 end, double rawDist) {}

    private static ClipResult clipRay(ServerLevel level, ServerPlayer p, Vec3 eye, Vec3 dir,
                                      double maxRange, int targetId) {
        double reach = maxRange;
        if (targetId >= 0 && level.getEntity(targetId) instanceof LivingEntity target && target.isAlive()) {
            double dist = eye.distanceTo(SolarAim.point(target, 1f));
            reach = Math.min(maxRange, Math.max(2.5, dist + 0.9));
        }
        Vec3 rawEnd = eye.add(dir.scale(reach));
        BlockHitResult hit = level.clip(new ClipContext(eye, rawEnd,
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        if (hit.getType() != HitResult.Type.MISS) {
            Vec3 loc = hit.getLocation();
            Vec3 normal = Vec3.atLowerCornerOf(hit.getDirection().getNormal());
            double d = eye.distanceTo(loc);
            // Push slightly off the wall/floor normal so the lingering arc never clips inside stone.
            return new ClipResult(loc.add(normal.scale(0.16)), d);
        }
        return new ClipResult(rawEnd, reach);
    }

    private static void applySweepSlash(ServerLevel level, ServerPlayer p, PlayerState state,
                                        Vec3 eye, Vec3 fromDir, Vec3 toDir,
                                        double fromReach, double toReach, double angle,
                                        float focus, float intensity, float powerMul,
                                        DamageSource source, long now, Vec3 a, Vec3 b) {
        double maxReach = Math.max(fromReach, toReach);
        double spread = SolarFire.spread(focus);
        AABB sweepBox = new AABB(eye, a).minmax(new AABB(eye, b)).inflate(0.9 + maxReach * spread * 0.45);
        List<LivingEntity> candidates = level.getEntitiesOfClass(LivingEntity.class, sweepBox,
                e -> SolarAim.eligible(p, e));
        if (candidates.isEmpty()) return;

        int steps = Mth.clamp((int) Math.ceil(angle / 0.14), 1, 6);
        Vec3 sweepTangent = b.subtract(a);
        if (sweepTangent.lengthSqr() > 1e-6) sweepTangent = sweepTangent.normalize();
        else sweepTangent = Vec3.ZERO;

        List<LivingEntity> hitNow = new ArrayList<>();
        double inflateBase = 0.35 + spread * 0.9;

        for (int i = 0; i <= steps; i++) {
            double t = (double) i / steps;
            Vec3 dir = slerpUnit(fromDir, toDir, t);
            double reach = Mth.lerp(t, fromReach, toReach);
            Vec3 end = eye.add(dir.scale(reach));
            double blockDistSqr = -1;

            for (LivingEntity target : candidates) {
                if (hitNow.contains(target)) continue;
                Long lastHit = state.slashCooldowns.get(target.getId());
                if (lastHit != null && now - lastHit < SLASH_COOLDOWN_TICKS) continue;

                AABB box = target.getBoundingBox().inflate(inflateBase);
                Vec3 hitPos = box.contains(eye) ? eye : box.clip(eye, end).orElse(null);
                if (hitPos == null) continue;

                if (blockDistSqr < 0) {
                    BlockHitResult clip = level.clip(new ClipContext(eye, end,
                            ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
                    blockDistSqr = clip.getLocation().distanceToSqr(eye);
                }
                if (hitPos.distanceToSqr(eye) >= blockDistSqr) continue;
                hitNow.add(target);
            }
        }

        if (hitNow.isEmpty()) return;
        float dmg = (3.2f + 2.6f * Math.min(1.4f, intensity)) * (1f + powerMul);
        for (LivingEntity target : hitNow) {
            state.slashCooldowns.put(target.getId(), now);
            target.hurt(source, dmg);
            target.setSecondsOnFire(2);
            if (sweepTangent.lengthSqr() > 0.5) {
                double kb = 0.22 + 0.16 * Math.min(1f, intensity);
                target.push(sweepTangent.x * kb, 0.11, sweepTangent.z * kb);
                target.hurtMarked = true;
            }
        }
    }

    private static Vec3 slerpUnit(Vec3 a, Vec3 b, double t) {
        double dot = Mth.clamp(a.dot(b), -1.0, 1.0);
        double theta = Math.acos(dot);
        if (theta < 1e-4) return a;
        double sinTheta = Math.sin(theta);
        double wa = Math.sin((1.0 - t) * theta) / sinTheta;
        double wb = Math.sin(t * theta) / sinTheta;
        return a.scale(wa).add(b.scale(wb)).normalize();
    }

    private static void addResidualArc(UUID ownerId, ResourceKey<Level> dimension, Vec3 a, Vec3 b,
                                       float focus, long bornTick, int life, float intensity, float powerMul) {
        Deque<ResidualArc> list = ARCS.computeIfAbsent(ownerId, k -> new ArrayDeque<>());
        while (list.size() >= MAX_ARCS_PER_PLAYER) list.pollFirst();
        list.addLast(new ResidualArc(ownerId, dimension, a, b, focus, bornTick, life, intensity, powerMul));
    }

    private static double distPointToSegmentSqr(Vec3 p, Vec3 a, Vec3 b) {
        Vec3 ab = b.subtract(a);
        double lenSqr = ab.lengthSqr();
        if (lenSqr < 1e-6) return p.distanceToSqr(a);
        double t = Mth.clamp(p.subtract(a).dot(ab) / lenSqr, 0.0, 1.0);
        return p.distanceToSqr(a.add(ab.scale(t)));
    }

    @SubscribeEvent
    public static void tick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || ARCS.isEmpty()) return;
        var server = event.getServer();

        Iterator<Map.Entry<UUID, Deque<ResidualArc>>> mapIt = ARCS.entrySet().iterator();
        while (mapIt.hasNext()) {
            var entry = mapIt.next();
            ServerPlayer owner = server.getPlayerList().getPlayer(entry.getKey());
            Deque<ResidualArc> list = entry.getValue();
            if (owner == null || !owner.isAlive()) {
                list.removeIf(arc -> {
                    ServerLevel lvl = server.getLevel(arc.dimension);
                    return lvl == null || lvl.getGameTime() >= arc.expireTick;
                });
                if (list.isEmpty()) mapIt.remove();
                continue;
            }
            DamageSource source = null;
            Iterator<ResidualArc> it = list.iterator();
            while (it.hasNext()) {
                ResidualArc arc = it.next();
                ServerLevel level = server.getLevel(arc.dimension);
                if (level == null) {
                    it.remove();
                    continue;
                }
                long levelNow = level.getGameTime();
                if (levelNow >= arc.expireTick) {
                    it.remove();
                    continue;
                }
                if (levelNow <= arc.bornTick || (levelNow - arc.bornTick) % BURN_INTERVAL_TICKS != 0) continue;

                double radius = 0.95 + SolarFire.spread(arc.focus) * 0.7;
                double radSqr = radius * radius;
                AABB box = new AABB(arc.a, arc.b).inflate(radius + 0.5);
                List<LivingEntity> victims = level.getEntitiesOfClass(LivingEntity.class, box,
                        e -> SolarAim.eligible(owner, e));
                if (victims.isEmpty()) continue;

                float burnDmg = (1.5f + 1.0f * Math.min(1.2f, arc.intensity)) * (1f + arc.powerMul);
                for (LivingEntity victim : victims) {
                    Vec3 center = victim.getBoundingBox().getCenter();
                    if (distPointToSegmentSqr(center, arc.a, arc.b) > radSqr) continue;
                    if (source == null) source = SolarFire.damageSource(owner);
                    victim.hurt(source, burnDmg);
                    victim.setSecondsOnFire(2);
                }
            }
            if (list.isEmpty()) mapIt.remove();
        }
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) {
            STATES.remove(p);
            ARCS.remove(p.getUUID());
        }
    }

    @SubscribeEvent
    public static void dimChange(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) {
            STATES.remove(p);
        }
    }
}
