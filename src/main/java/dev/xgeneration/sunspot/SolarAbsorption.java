package dev.xgeneration.sunspot;

import java.util.Map;

import dev.xgeneration.XGeneration;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.AbstractHurtingProjectile;
import net.minecraft.world.entity.projectile.DragonFireball;
import net.minecraft.world.entity.projectile.Fireball;
import net.minecraft.world.entity.projectile.WitherSkull;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * 吸光暗域 (Blackout) — replaces Solar Absorption.
 * Sunspot's blackbody form drinks ambient light, fire, lava heat, burning enemies,
 * incoming fire projectiles, and direct sunlight. Advanced ambient intake needs daytime.
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class SolarAbsorption {
    static final int ABSORB = 1, POWER = 2, LEAK = 3;
    // Rank-three states in the existing Sun packet. Warning is a presentation of actual drawing.
    static final int SPARK_ABSORB = 4, SPARKING = 5, SPARK_WARNING = 6;
    static final int SPARK_THRESHOLD = 120, SPARK_WARNING_THRESHOLD = 200, SPARK_EXPLOSION_THRESHOLD = 320;
    static final int SPARK_WARNING_TICKS = 30, SPARK_DURATION = 600;
    private static final int SPARK_MAX_CHARGE_PER_TICK = 5;
    static final double DRAIN_RADIUS = 12.0;
    private static final double ADVANCED_DRAIN_RADIUS = 18.0;
    private static final double PROJECTILE_RADIUS = 6.5;
    private static final double ADVANCED_PROJECTILE_RADIUS = 9.0;
    private static final int SCAN_INTERVAL = 2;

    static boolean ambientDay(ServerPlayer p) {
        var level = p.serverLevel();
        var dimension = level.dimensionType();
        long time = dimension.fixedTime().orElse(level.getDayTime());
        return dimension.natural() && dimension.hasSkyLight()
                && Math.floorMod(time, 24000L) < 12000L;
    }

    static int ambientPerTick(ServerPlayer p) {
        // Only the advanced no-source fallback loses its daytime supply at night.
        // Actual fire/light sources and the ordinary idle recovery remain independent.
        if (!ambientDay(p)) return 0;
        return SolarFire.sparkingUnlocked(p) ? 2 : SolarFire.mastered(p) ? 1 : 0;
    }

    static double drainRadius(ServerPlayer p) {
        return SolarFire.mastered(p) ? ADVANCED_DRAIN_RADIUS : DRAIN_RADIUS;
    }

    static int blockVerticalRadius(ServerPlayer p) {
        return SolarFire.mastered(p) ? 9 : 6;
    }

    static double projectileRadius(ServerPlayer p) {
        return SolarFire.mastered(p) ? ADVANCED_PROJECTILE_RADIUS : PROJECTILE_RADIUS;
    }

    private static final Map<ServerPlayer, State> STATES = SunspotLifeState.newMap();
    private static final Map<ServerPlayer, Boolean> AWAIT_RELEASE = SunspotLifeState.newMap();

    private static final class State {
        final boolean rankThree;
        int mode, remaining, syncedMode;
        long charge;
        boolean interrupted;
        long lastScanTick = -100;
        long lastSoundTick = -100;
        boolean thermalAtLastScan, realDrawing, drawing;
        int chargeGrantedThisTick, warningTicks;
        boolean overchargeInput, sessionCharged, sessionIntake, expiredSparkRehold;

        State(boolean rankThree) {
            this.rankThree = rankThree;
            mode = rankThree ? SPARK_ABSORB : ABSORB;
        }
    }

    // A held search is not necessarily a successful intake. Passive recharge must not
    // masquerade as a successful drain, even before a source enters the radius.
    static boolean seekingSource(ServerPlayer p) {
        return SolarFlight.powered(p) && SolarFire.holdingBlackout(p);
    }

    static boolean absorbing(ServerPlayer p) {
        var s = STATES.get(p);
        return s != null && (s.mode == ABSORB || s.mode == SPARK_ABSORB) && s.drawing;
    }

    static float power(ServerPlayer p) {
        var s = STATES.get(p);
        return s != null && (s.mode == POWER || s.mode == SPARKING
                || (s.mode == SPARK_ABSORB && !s.drawing && s.remaining > 0 && s.charge >= SPARK_THRESHOLD))
                ? gain(s.charge) : 0;
    }

    static long sparkingCharge(ServerPlayer p) {
        var s = STATES.get(p);
        return s != null && s.rankThree ? s.charge : 0;
    }

    static int sparkingRemaining(ServerPlayer p) {
        var s = STATES.get(p);
        return s != null && (s.mode == SPARKING || s.mode == SPARK_ABSORB) ? s.remaining : 0;
    }

    static Vec3 sun(float angle) {
        return new Vec3(-Math.sin(angle), Math.cos(angle), 0);
    }

    private static boolean exposed(ServerPlayer p) {
        var level = p.serverLevel();
        if (!level.dimensionType().natural() || !level.dimensionType().hasSkyLight()
                || level.isRaining() || p.isUnderWater()) return false;
        Vec3 sun = sun(level.getSunAngle(1));
        if (sun.y <= 0 || p.getLookAngle().dot(sun) < 0.72) return false;
        Vec3 eye = p.getEyePosition();
        double toSky = (level.getMaxBuildHeight() - eye.y) / sun.y;
        if (toSky <= 0) return true;

        // The sun vector has zero Z, so the bounded ray crosses only X chunks.
        // Never load missing chunks for a drain request.
        double distance = Math.min(128, toSky);
        Vec3 end = eye.add(sun.scale(distance));
        int chunkZ = BlockPos.containing(eye).getZ() >> 4;
        // Clip traverses the segment with a tiny endpoint extension.
        double epsilon = Math.copySign(0.0001D, sun.x);
        int startX = BlockPos.containing(eye.x - epsilon, eye.y, eye.z).getX() >> 4;
        int endX = BlockPos.containing(end.x + epsilon, end.y, end.z).getX() >> 4;
        for (int x = Math.min(startX, endX); x <= Math.max(startX, endX); x++) {
            if (level.getChunkSource().getChunkNow(x, chunkZ) == null) return false;
        }
        // A MISS on a truncated ray inside a deep roofed chamber isn't sunlight.
        // A genuine light path may enter a cave mouth, so check the ray's endpoint,
        // not the player's sky column.
        if (distance < toSky && !level.canSeeSky(BlockPos.containing(end))) return false;
        return level.clip(new ClipContext(eye, end, ClipContext.Block.VISUAL,
                ClipContext.Fluid.NONE, p)).getType() == HitResult.Type.MISS;
    }

    // Eight seconds doubles output. Every further doubling of (1 + seconds/8)
    // adds another base unit of power. No charge tier or time ceiling.
    static float gain(long ticks) { return (float) (Math.log1p(ticks / 160.0) / Math.log(2)); }
    static float threshold(long ticks) { return 10f / (1 + ticks / 32f); }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void hurt(LivingDamageEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p)) return;
        State s = STATES.get(p);
        if (s == null) return;
        float protection = power(p);
        if (protection > 0 && !e.getSource().is(DamageTypeTags.BYPASSES_INVULNERABILITY))
            e.setAmount(e.getAmount() / (1 + 0.54f * protection));
        // Preserve legacy interruption bursts for ranks one/two. Rank three's new
        // automatic overload requires actual continued over-cap intake, never a stray hit.
        if (!s.rankThree && s.mode == ABSORB && s.realDrawing && s.charge > 0 && e.getAmount() >= threshold(s.charge)
                && SolarFire.holdingBlackout(p)) s.interrupted = true;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void death(LivingDeathEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) {
            State s = STATES.remove(p);
            AWAIT_RELEASE.remove(p);
            if (s != null) SolarFire.syncSun(p, 0, 0, 0);
            if (s != null && !s.rankThree && s.interrupted) {
                SolarFire.setEnergy(p, 0);
                SolarFire.syncEnergyNow(p);
                burst(p, s);
            }
        }
    }

    private static void burst(ServerPlayer p, State s) {
        var level = p.serverLevel();
        float fraction = gain(s.charge);
        double radius = 3 + 5 * Math.sqrt(fraction);
        Vec3 center = p.getBoundingBox().getCenter();
        level.sendParticles(ParticleTypes.EXPLOSION_EMITTER, center.x, center.y, center.z, 1, 0, 0, 0, 0);
        level.sendParticles(ParticleTypes.FLAME, center.x, center.y, center.z, 100, 0.4, 0.6, 0.4, 0.32);
        if (s.rankThree) {
            // Native in-game expanding burst with a brief outward shell of embers.
            SolarFire.syncMiniSunBurst(level, center, (float) radius, true);
            level.sendParticles(ParticleTypes.LARGE_SMOKE, center.x, center.y, center.z, 32, .55, .65, .55, .15);
            for (int i = 0; i < 36; i++) {
                double angle = Math.PI * 2 * i / 36;
                level.sendParticles(ParticleTypes.FLAME, center.x, center.y, center.z, 0,
                        Math.cos(angle), (i % 3 - 1) * .18, Math.sin(angle), .55);
            }
        }
        level.playSound(null, p.blockPosition(), SoundEvents.GENERIC_EXPLODE, SoundSource.PLAYERS, 2, 0.8f);
        var damage = p.damageSources().explosion(p, p);
        for (var target : level.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(radius),
                t -> SolarAim.eligible(p, t) && p.distanceTo(t) < radius && p.hasLineOfSight(t))) {
            float falloff = 1 - 0.7f * p.distanceTo(target) / (float) radius;
            target.hurt(damage, (8 + 32 * fraction) * falloff);
        }
        if (!p.isAlive()) return;
        p.invulnerableTime = 0;
        p.hurt(p.damageSources().magic(), s.rankThree ? 12f : 4 + 16 * fraction);
    }

    private static void clear(ServerPlayer p) {
        if (STATES.remove(p) != null) SolarFire.syncSun(p, 0, 0, 0);
    }

    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e) {
        STATES.remove(e.getEntity());
        AWAIT_RELEASE.remove(e.getEntity());
    }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) {
            clear(p);
            AWAIT_RELEASE.remove(p);
        }
    }
    @SubscribeEvent public static void clonePlayer(PlayerEvent.Clone e) {
        STATES.remove(e.getOriginal());
        AWAIT_RELEASE.remove(e.getOriginal());
    }

    private static void grantEnergyOrCharge(ServerPlayer p, State s, int energyGain, int chargeGain) {
        int energy = SolarFire.energy(p);
        int over = chargeGain;
        if (energy < SolarFire.ENERGY_CAP) {
            int next = Math.min(SolarFire.ENERGY_CAP, energy + energyGain);
            SolarFire.setEnergy(p, next);
            over = energy + energyGain > SolarFire.ENERGY_CAP ? Math.max(1, chargeGain) : 0;
        }
        if (!s.rankThree) {
            s.charge += over;
        } else if (over > 0) {
            // True intake still counts for warning grace when already clamped at maximum.
            s.overchargeInput = true;
            s.sessionIntake = true;
            int allowed = Math.min(over, SPARK_MAX_CHARGE_PER_TICK - s.chargeGrantedThisTick);
            s.chargeGrantedThisTick += allowed;
            long before = s.charge;
            s.charge = Math.min(SPARK_EXPLOSION_THRESHOLD, before + allowed);
            if (s.charge > before) s.sessionCharged = true;
        }
    }

    private static boolean swallowProjectiles(ServerLevel level, ServerPlayer p, State s, List<Vec3> drainPoints) {
        Vec3 chest = p.position().add(0, p.getBbHeight() * 0.58, 0);
        double radius = projectileRadius(p);
        double radiusSqr = radius * radius;
        AABB box = new AABB(chest, chest).inflate(radius);
        boolean swallowed = false;

        for (var proj : level.getEntitiesOfClass(AbstractHurtingProjectile.class, box, e ->
                e.isAlive() && e.getOwner() != p && (e instanceof Fireball || e instanceof DragonFireball || e instanceof WitherSkull))) {
            if (proj.position().distanceToSqr(chest) > radiusSqr) continue;
            if (drainPoints.size() < 12) drainPoints.add(proj.position());
            proj.discard();
            grantEnergyOrCharge(p, s, 20, 8);
            swallowed = true;
        }
        for (var arrow : level.getEntitiesOfClass(AbstractArrow.class, box, e ->
                e.isAlive() && e.isOnFire() && e.getOwner() != p && !e.onGround())) {
            if (arrow.position().distanceToSqr(chest) > radiusSqr) continue;
            arrow.clearFire();
            if (drainPoints.size() < 12) drainPoints.add(arrow.position());
            grantEnergyOrCharge(p, s, 8, 3);
            swallowed = true;
        }
        if (swallowed) {
            level.playSound(null, p.blockPosition(), SoundEvents.FIRE_EXTINGUISH,
                    SoundSource.PLAYERS, 0.7f, 0.65f);
        }
        return swallowed;
    }

    private static boolean scanThermalSources(ServerLevel level, ServerPlayer p, State s, long now, List<Vec3> drainPoints) {
        Vec3 chest = p.position().add(0, p.getBbHeight() * 0.58, 0);
        BlockPos center = p.blockPosition();
        double radius = drainRadius(p);
        int vertical = blockVerticalRadius(p);
        int r = (int) Math.ceil(radius);
        double rSqr = radius * radius;

        int dimming = 0;
        int energyTotal = 0;
        int chargeTotal = 0;
        boolean orbTick = (now % 4 == 0);

        if (now % 40 == 0) SunspotDimming.pruneAir(level);

        // Snapshot the loaded chunk neighborhood once. The advanced scan has more
        // positions; do not force-load/generate chunks or ask the level for each one.
        int minCX = (center.getX() - r) >> 4, maxCX = (center.getX() + r) >> 4;
        int minCZ = (center.getZ() - r) >> 4, maxCZ = (center.getZ() + r) >> 4;
        LevelChunk[][] chunks = new LevelChunk[maxCX - minCX + 1][maxCZ - minCZ + 1];
        for (int cx = minCX; cx <= maxCX; cx++)
            for (int cz = minCZ; cz <= maxCZ; cz++)
                chunks[cx - minCX][cz - minCZ] = level.getChunkSource().getChunkNow(cx, cz);

        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        // Smoothly dim only bona fide vanilla/modded light or lava/fire sources.
        scan:
        for (int dy = -vertical; dy <= vertical; dy++) {
            int y = center.getY() + dy;
            if (y < level.getMinBuildHeight() || y >= level.getMaxBuildHeight()) continue;
            for (int dz = -r; dz <= r; dz++) {
                double available = rSqr - dy * dy - dz * dz;
                if (available < 0) continue;
                int dxLimit = (int) Math.floor(Math.sqrt(available));
                int z = center.getZ() + dz;
                int chunkZ = (z >> 4) - minCZ;
                for (int dx = -dxLimit; dx <= dxLimit; dx++) {
                    int x = center.getX() + dx;
                    var chunk = chunks[(x >> 4) - minCX][chunkZ];
                    if (chunk == null) continue;
                    cursor.set(x, y, z);
                    BlockState st = chunk.getBlockState(cursor);
                    if (st.isAir()) continue;
                    int distSqr = dx * dx + dy * dy + dz * dz;
                    if (SunspotDimming.drainStep(p, level, cursor, st, SCAN_INTERVAL, Math.sqrt(distSqr), now)) {
                        dimming++;
                        energyTotal += 2;
                        chargeTotal += 1;
                        if (orbTick && drainPoints.size() < 8) {
                            drainPoints.add(Vec3.atCenterOf(cursor));
                        }
                        // Preserve the original cap and traversal order without scanning
                        // the rest of the sphere after the entire pulse budget is spent.
                        if (dimming >= 28) break scan;
                    }
                }
            }
        }

        // An ordinary creature is not a heat battery. Taking heat here actually extinguishes it.
        AABB entityBox = new AABB(chest, chest).inflate(radius);
        for (LivingEntity entity : level.getEntitiesOfClass(LivingEntity.class, entityBox,
                e -> e.isOnFire() && SolarAim.eligible(p, e) && e.position().distanceToSqr(chest) <= rSqr)) {
            entity.clearFire();
            entity.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 36, 1, false, true));
            entity.hurt(SolarFire.damageSource(p), 2.0f);
            energyTotal += 14;
            chargeTotal += 5;
            if (drainPoints.size() < 12) drainPoints.add(entity.getBoundingBox().getCenter());
        }

        // Cap per-scan gain so standing next to a lava ocean feels huge without instant overflow spam.
        energyTotal = Math.min(energyTotal, 32);
        chargeTotal = Math.min(chargeTotal, 9);
        if (energyTotal > 0 || chargeTotal > 0) {
            grantEnergyOrCharge(p, s, energyTotal, chargeTotal);
            return true;
        }
        return false;
    }

    private static void publish(ServerPlayer p, State s, int mode, int remaining) {
        // Live effects are refreshed while active, but silent searches don't spam mode-zero packets.
        if (mode != 0 || s.syncedMode != 0) SolarFire.syncSun(p, mode, mode == 0 ? 0 : s.charge, remaining);
        s.syncedMode = mode;
    }

    private static int sparkRemainingPercent(State s) {
        // Sun.remaining uses an unsigned byte. Only rank-three modes define this
        // as percentage of the 600 server ticks; legacy POWER still sends 0..100 ticks.
        return Math.min(100, Math.max(0, (s.remaining * 100 + SPARK_DURATION - 1) / SPARK_DURATION));
    }

    private static boolean drawTick(ServerPlayer p, State s) {
        ServerLevel level = p.serverLevel();
        long now = level.getGameTime();
        List<Vec3> drainPoints = new ArrayList<>();
        s.chargeGrantedThisTick = 0;
        s.overchargeInput = false;

        boolean sunlight = exposed(p);
        if (sunlight) grantEnergyOrCharge(p, s, 6, 2);
        boolean projectile = swallowProjectiles(level, p, s, drainPoints);
        if (now - s.lastScanTick >= SCAN_INTERVAL) {
            s.lastScanTick = now;
            s.thermalAtLastScan = scanThermalSources(level, p, s, now, drainPoints);
        }

        // Keep real-source visuals continuous between the 2-tick block scans.
        // The cached source also prevents ambient fallback from stacking between scans.
        s.realDrawing = sunlight || projectile || s.thermalAtLastScan;
        s.drawing = s.realDrawing;
        if (!s.realDrawing) {
            int rate = ambientPerTick(p);
            int current = SolarFire.energy(p);
            int next = Math.min(SolarFire.ENERGY_CAP, current + rate);
            if (next > current) {
                // Ambient intake is slow basic replenishment only. Never route it
                // through the overcharge/warning/session-renewal credit path.
                SolarFire.setEnergy(p, next);
                s.drawing = true;
            }
        }
        if (!s.drawing) return false; // no positive intake: no pose, hum or immobilization

        // A legal existing hover can channel in place without dropping out of the sky.
        // Never start flying for a grounded or falling player as a side effect of drawing.
        boolean hovering = SolarFlight.activeHover(p);
        Vec3 vel = p.getDeltaMovement();
        double yVelocity = hovering ? 0 : Math.min(0, vel.y);
        if (Math.abs(vel.x) > 1e-4 || Math.abs(vel.z) > 1e-4 || Math.abs(vel.y - yVelocity) > 1e-4) {
            p.setDeltaMovement(0, yVelocity, 0);
            p.hurtMarked = true;
        }
        if (hovering) p.fallDistance = 0;
        if (!drainPoints.isEmpty()) SolarFire.syncDrainFx(p, drainPoints);

        if (now - s.lastSoundTick >= 18) {
            s.lastSoundTick = now;
            level.playSound(null, p.blockPosition(), SoundEvents.BEACON_AMBIENT,
                    SoundSource.PLAYERS, 0.35f, 0.45f);
        }
        SolarFire.syncEnergyNow(p);
        return true;
    }

    private static void leakTick(ServerPlayer p, State s) {
        SolarFire.spendEnergy(p, 5);
        if (SolarFire.energy(p) == 0) clear(p);
        else publish(p, s, LEAK, s.remaining);
    }

    private static void overload(ServerPlayer p, State s) {
        // Consume the state BEFORE any damage event; both damage and death can
        // re-enter event listeners. Require a fresh key release before taking more energy.
        if (!STATES.remove(p, s)) return;
        AWAIT_RELEASE.put(p, Boolean.TRUE);
        SolarFire.setEnergy(p, 0);
        SolarFire.syncEnergyNow(p);
        SolarFire.syncSun(p, 0, 0, 0);
        burst(p, s);
    }

    private static void tickSpark(ServerPlayer p, State s, boolean form, boolean ready) {
        if (!form) {
            if (s.mode == SPARK_ABSORB && s.charge > 0 && s.charge < SPARK_THRESHOLD) {
                s.mode = LEAK;
                s.remaining = 100;
                leakTick(p, s);
            } else clear(p);
            return;
        }

        if (s.mode == SPARKING) {
            if (--s.remaining <= 0) { clear(p); return; }
            if (!ready) {
                publish(p, s, SPARKING, sparkRemainingPercent(s));
                return;
            }
            // A second deliberate hold can add to the live charge and its danger.
            // Dry holding cannot renew the duration or restart a warning.
            s.mode = SPARK_ABSORB;
            s.sessionCharged = false;
            s.sessionIntake = false;
            s.expiredSparkRehold = false;
            s.warningTicks = 0;
            s.drawing = false;
            s.realDrawing = false;
            s.thermalAtLastScan = false;
            s.lastScanTick = -100;
        } else if (s.remaining > 0 && --s.remaining <= 0 && !s.sessionCharged) {
            // Don't erase a genuine ongoing warning at maximum charge merely
            // because numerical growth is clamped. Defer the decision until
            // this tick's actual draw; never renew without new numerical charge.
            s.expiredSparkRehold = true;
        }

        if (!ready) {
            s.warningTicks = 0;
            s.drawing = false;
            if (s.charge == 0 || (s.expiredSparkRehold && !s.sessionCharged)) { clear(p); return; }
            if (s.charge >= SPARK_THRESHOLD) {
                if (s.sessionCharged || s.remaining == 0) s.remaining = SPARK_DURATION;
                s.sessionCharged = false;
                s.expiredSparkRehold = false;
                s.mode = SPARKING;
                publish(p, s, SPARKING, sparkRemainingPercent(s));
            } else {
                // Below the Sparking threshold use the ordinary five-second power mode.
                s.mode = POWER;
                s.remaining = 100;
                publish(p, s, POWER, s.remaining);
            }
            return;
        }

        if (!drawTick(p, s)) {
            s.warningTicks = 0;
            if (s.expiredSparkRehold && !s.sessionCharged) { clear(p); return; }
            if (s.remaining > 0 && s.charge >= SPARK_THRESHOLD)
                publish(p, s, SPARKING, sparkRemainingPercent(s));
            else
                publish(p, s, 0, 0);
            return;
        }

        if (s.expiredSparkRehold && !s.sessionCharged && (!s.sessionIntake || !s.realDrawing)) {
            // Basic or ambient replenishment after expiry cannot retain a previous warning.
            s.charge = 0;
            s.warningTicks = 0;
            s.sessionIntake = false;
            s.expiredSparkRehold = false;
        }
        boolean warning = s.realDrawing && s.charge >= SPARK_WARNING_THRESHOLD;
        if (!warning) s.warningTicks = 0;
        else if (s.overchargeInput) {
            // Count real additional intake ticks, not the two-tick cached animation
            // or numerical charge growth once the cap is reached.
            s.warningTicks = Math.min(SPARK_WARNING_TICKS, s.warningTicks + 1);
            if (s.charge >= SPARK_EXPLOSION_THRESHOLD && s.warningTicks >= SPARK_WARNING_TICKS) {
                overload(p, s);
                return;
            }
        }
        publish(p, s, warning ? SPARK_WARNING : SPARK_ABSORB, sparkRemainingPercent(s));
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void tick(TickEvent.PlayerTickEvent e) {
        if (e.phase != TickEvent.Phase.END || !(e.player instanceof ServerPlayer p)) return;
        State s = STATES.get(p);
        boolean form = SolarFlight.powered(p);
        if (!p.isAlive() || p.isSpectator()) {
            clear(p);
            AWAIT_RELEASE.remove(p);
            return;
        }
        boolean rankThree = SolarFire.sparkingUnlocked(p);
        if (s != null && s.rankThree != rankThree) {
            // Never inherit an unbounded legacy charge into rank-three overload,
            // and never retain Sparking after a rank loss.
            clear(p);
            s = null;
        }

        boolean holding = form && SolarFire.holdingBlackout(p);
        if (!holding) AWAIT_RELEASE.remove(p);
        else if (AWAIT_RELEASE.containsKey(p)) return;

        boolean ready = (s == null || s.mode == ABSORB || s.mode == SPARK_ABSORB || s.mode == SPARKING)
                && holding
                && SolarFire.availableHands(p) == SolarFire.BOTH
                && !SolarCombat.busy(p)
                && !p.isUsingItem()
                && !p.isPassenger()
                && !p.isSleeping();

        if (s == null) {
            if (!ready) return;
            s = new State(rankThree);
            STATES.put(p, s);
        }

        if (s.interrupted) {
            s.interrupted = false;
            s.mode = LEAK;
            SolarFire.setEnergy(p, 0);
            SolarFire.syncEnergyNow(p);
            SolarFire.syncSun(p, 0, 0, 0);
            STATES.remove(p);
            burst(p, s);
            return;
        }

        if (s.mode == SPARK_ABSORB || s.mode == SPARKING) {
            tickSpark(p, s, form, ready);
            return;
        }

        if (s.mode == ABSORB) {
            if (!ready) {
                if (s.charge == 0) { clear(p); return; }
                s.mode = form ? POWER : LEAK;
                s.remaining = 100;
                s.drawing = false;
            } else if (!drawTick(p, s)) {
                publish(p, s, 0, 0);
                return;
            }
        } else if (s.mode == POWER && (!form || --s.remaining <= 0)) {
            s.mode = LEAK;
        }

        if (s.mode == LEAK) leakTick(p, s);
        else publish(p, s, s.mode, s.remaining);
    }
}
