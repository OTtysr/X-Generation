package dev.xgeneration.sunspot;

import dev.xgeneration.XGeneration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Solar Whip / Arc Sweep:
 * Automatically triggered when either hand sweeps its firing direction quickly
 * (manual mouse flick, fast tracking switch, or dual-hand pull-apart).
 * Deals a swept slash hit.
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
final class SolarWhip {
    private SolarWhip() {}

    private static final double SWEEP_MIN_DOT = 0.9954; // ~5.5 deg per tick
    private static final double SWEEP_MIN_ANGLE = Math.acos(SWEEP_MIN_DOT);
    private static final double SWEEP_MAX_ANGLE = 1.65; // ~95 deg safety clamp
    private static final int MAX_TICK_GAP = 2;
    private static final int SLASH_COOLDOWN_TICKS = 6;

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
    }

    private static final Map<ServerPlayer, PlayerState> STATES = SunspotLifeState.newMap();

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
            SolarFire.damageJet(p, target, source, dmg);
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

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) {
            STATES.remove(p);
        }
    }

    @SubscribeEvent
    public static void dimChange(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) {
            STATES.remove(p);
        }
    }
}
