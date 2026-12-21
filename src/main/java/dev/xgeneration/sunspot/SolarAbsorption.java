package dev.xgeneration.sunspot;

import dev.xgeneration.XGeneration;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;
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
 * incoming fire projectiles, and sunlight anywhere (day, night, caves, Nether).
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class SolarAbsorption {
    static final int ABSORB = 1, POWER = 2, LEAK = 3;
    static final double DRAIN_RADIUS = 12.0;
    private static final double PROJECTILE_RADIUS = 6.5;
    private static final int SCAN_INTERVAL = 2;

    private static final WeakHashMap<ServerPlayer, State> STATES = new WeakHashMap<>();

    private static final class State {
        int mode = ABSORB, remaining;
        long charge;
        boolean interrupted;
        long lastScanTick = -100;
        long lastSoundTick = -100;
        long lastChillTick = -100;
    }

    static boolean absorbing(ServerPlayer p) {
        var s = STATES.get(p);
        return s != null && s.mode == ABSORB;
    }

    static float power(ServerPlayer p) {
        var s = STATES.get(p);
        return s != null && s.mode == POWER ? gain(s.charge) : 0;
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
        double distance = Math.min(128, Math.max(1, (level.getMaxBuildHeight() - eye.y) / sun.y));
        return level.clip(new ClipContext(eye, eye.add(sun.scale(distance)), ClipContext.Block.VISUAL,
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
        if (s.mode == POWER && !e.getSource().is(DamageTypeTags.BYPASSES_INVULNERABILITY))
            e.setAmount(e.getAmount() / (1 + 0.54f * power(p)));
        if (s.mode == ABSORB && s.charge > 0 && e.getAmount() >= threshold(s.charge)
                && SolarFire.holdingBlackout(p)) s.interrupted = true;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void death(LivingDeathEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) {
            State s = STATES.remove(p);
            if (s != null && s.interrupted) {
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
        level.playSound(null, p.blockPosition(), SoundEvents.GENERIC_EXPLODE, SoundSource.PLAYERS, 2, 0.8f);
        var damage = p.damageSources().explosion(p, p);
        for (var target : level.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(radius),
                t -> SolarAim.eligible(p, t) && p.distanceTo(t) < radius && p.hasLineOfSight(t))) {
            float falloff = 1 - 0.7f * p.distanceTo(target) / (float) radius;
            target.hurt(damage, (8 + 32 * fraction) * falloff);
        }
        if (!p.isAlive()) return;
        p.invulnerableTime = 0;
        p.hurt(p.damageSources().magic(), 4 + 16 * fraction);
    }

    private static void clear(ServerPlayer p) {
        if (STATES.remove(p) != null) SolarFire.syncSun(p, 0, 0, 0);
    }

    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e) { STATES.remove(e.getEntity()); }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) clear(p);
    }

    private static void grantEnergyOrCharge(ServerPlayer p, State s, int energyGain, int chargeGain) {
        int energy = SolarFire.energy(p);
        if (energy < SolarFire.ENERGY_CAP) {
            int next = Math.min(SolarFire.ENERGY_CAP, energy + energyGain);
            SolarFire.setEnergy(p, next);
            if (energy + energyGain > SolarFire.ENERGY_CAP) {
                s.charge += Math.max(1, chargeGain);
            }
        } else {
            s.charge += chargeGain;
        }
    }

    private static void swallowProjectiles(ServerLevel level, ServerPlayer p, State s, List<Vec3> drainPoints) {
        Vec3 chest = p.position().add(0, p.getBbHeight() * 0.58, 0);
        AABB box = new AABB(chest, chest).inflate(PROJECTILE_RADIUS);
        boolean swallowed = false;

        for (var proj : level.getEntitiesOfClass(AbstractHurtingProjectile.class, box, e ->
                e.isAlive() && e.getOwner() != p && (e instanceof Fireball || e instanceof DragonFireball || e instanceof WitherSkull))) {
            if (proj.position().distanceToSqr(chest) > PROJECTILE_RADIUS * PROJECTILE_RADIUS) continue;
            if (drainPoints.size() < 12) drainPoints.add(proj.position());
            proj.discard();
            grantEnergyOrCharge(p, s, 20, 8);
            swallowed = true;
        }
        for (var arrow : level.getEntitiesOfClass(AbstractArrow.class, box, e ->
                e.isAlive() && e.isOnFire() && e.getOwner() != p && !e.onGround())) {
            if (arrow.position().distanceToSqr(chest) > PROJECTILE_RADIUS * PROJECTILE_RADIUS) continue;
            arrow.clearFire();
            if (drainPoints.size() < 12) drainPoints.add(arrow.position());
            grantEnergyOrCharge(p, s, 8, 3);
            swallowed = true;
        }
        if (swallowed) {
            level.playSound(null, p.blockPosition(), SoundEvents.FIRE_EXTINGUISH,
                    SoundSource.PLAYERS, 0.7f, 0.65f);
        }
    }

    private static void scanThermalSources(ServerLevel level, ServerPlayer p, State s, long now, List<Vec3> drainPoints) {
        Vec3 chest = p.position().add(0, p.getBbHeight() * 0.58, 0);
        BlockPos center = p.blockPosition();
        int r = (int) Math.ceil(DRAIN_RADIUS);
        double rSqr = DRAIN_RADIUS * DRAIN_RADIUS;

        int dimming = 0;
        int energyTotal = 0;
        int chargeTotal = 0;
        boolean orbTick = (now % 4 == 0);

        if (now % 40 == 0) SunspotDimming.pruneAir(level);

        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        // Smoothly and linearly dim ANY vanilla or modded light-emitting block (and lava/fire) from full brightness -> 0!
        for (int dy = -6; dy <= 6; dy++) {
            for (int dz = -r; dz <= r; dz++) {
                for (int dx = -r; dx <= r; dx++) {
                    int distSqr = dx * dx + dy * dy + dz * dz;
                    if (distSqr > rSqr) continue;
                    cursor.set(center.getX() + dx, center.getY() + dy, center.getZ() + dz);
                    if (!level.hasChunkAt(cursor)) continue;
                    BlockState st = level.getBlockState(cursor);
                    if (st.isAir()) continue;
                    if (dimming >= 28) continue;
                    if (SunspotDimming.drainStep(p, level, cursor, st, SCAN_INTERVAL, Math.sqrt(distSqr), now)) {
                        dimming++;
                        energyTotal += 2;
                        chargeTotal += 1;
                        if (orbTick && drainPoints.size() < 8) {
                            drainPoints.add(Vec3.atCenterOf(cursor));
                        }
                    }
                }
            }
        }

        // Drain heat from nearby burning entities & chill them.
        boolean chillTick = now - s.lastChillTick >= 12;
        if (chillTick) s.lastChillTick = now;
        AABB entityBox = new AABB(chest, chest).inflate(DRAIN_RADIUS);
        for (LivingEntity entity : level.getEntitiesOfClass(LivingEntity.class, entityBox,
                e -> SolarAim.eligible(p, e) && e.position().distanceToSqr(chest) <= rSqr)) {
            if (entity.isOnFire()) {
                entity.clearFire();
                entity.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 36, 1, false, true));
                entity.hurt(SolarFire.damageSource(p), 2.0f);
                energyTotal += 14;
                chargeTotal += 5;
                if (drainPoints.size() < 12) drainPoints.add(entity.getBoundingBox().getCenter());
            } else if (chillTick && entity.position().distanceToSqr(chest) <= 6.5 * 6.5) {
                // Even non-burning enemies inside the Blackout dome lose body warmth slightly.
                entity.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 22, 0, false, false));
                energyTotal += 2;
                chargeTotal += 1;
                if (drainPoints.size() < 12) drainPoints.add(entity.getBoundingBox().getCenter());
            }
        }

        // Cap per-scan gain so standing next to a lava ocean feels huge without instant overflow spam.
        energyTotal = Math.min(energyTotal, 32);
        chargeTotal = Math.min(chargeTotal, 9);
        if (energyTotal > 0 || chargeTotal > 0) {
            grantEnergyOrCharge(p, s, energyTotal, chargeTotal);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void tick(TickEvent.PlayerTickEvent e) {
        if (e.phase != TickEvent.Phase.END || !(e.player instanceof ServerPlayer p)) return;
        State s = STATES.get(p);
        boolean form = SolarFlight.powered(p);
        if (!p.isAlive() || p.isSpectator()) { clear(p); return; }

        boolean holding = form && SolarFire.holdingBlackout(p);
        boolean ready = (s == null || s.mode == ABSORB)
                && holding
                && SolarFire.availableHands(p) == SolarFire.BOTH
                && !SolarCombat.busy(p)
                && !p.isUsingItem()
                && !p.isPassenger()
                && !p.isSleeping();

        if (s == null) {
            if (!ready) return;
            s = new State();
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

        if (s.mode == ABSORB) {
            if (!ready) {
                if (s.charge == 0) { clear(p); return; }
                s.mode = form ? POWER : LEAK;
                s.remaining = 100;
            } else {
                // Lock movement, flight, and jetting while channeling Blackout.
                if (p.getAbilities().flying) {
                    p.getAbilities().flying = false;
                    p.onUpdateAbilities();
                }
                Vec3 vel = p.getDeltaMovement();
                if (Math.abs(vel.x) > 1e-4 || Math.abs(vel.z) > 1e-4 || vel.y > 1e-4) {
                    p.setDeltaMovement(0, Math.min(0, vel.y), 0);
                    p.hurtMarked = true;
                }
                ServerLevel level = p.serverLevel();
                long now = level.getGameTime();
                List<Vec3> drainPoints = new ArrayList<>();

                // Ambient darkness drain always ticks slowly; sunlight adds strong direct boost.
                if (exposed(p)) {
                    grantEnergyOrCharge(p, s, 6, 2);
                } else {
                    grantEnergyOrCharge(p, s, 2, 1);
                }

                // Swallow hostile fire projectiles every tick.
                swallowProjectiles(level, p, s, drainPoints);

                // Scan thermal/light blocks and burning entities every SCAN_INTERVAL ticks.
                if (now - s.lastScanTick >= SCAN_INTERVAL) {
                    s.lastScanTick = now;
                    scanThermalSources(level, p, s, now, drainPoints);
                }

                if (!drainPoints.isEmpty()) {
                    SolarFire.syncDrainFx(p, drainPoints);
                }

                // Deep pulsing blackbody hum.
                if (now - s.lastSoundTick >= 18) {
                    s.lastSoundTick = now;
                    level.playSound(null, p.blockPosition(), SoundEvents.BEACON_AMBIENT,
                            SoundSource.PLAYERS, 0.35f, 0.45f);
                }
                SolarFire.syncEnergyNow(p);
            }
        } else if (s.mode == POWER && (!form || --s.remaining <= 0)) {
            s.mode = LEAK;
        }

        if (s.mode == LEAK) {
            SolarFire.spendEnergy(p, 5);
            if (SolarFire.energy(p) == 0) { clear(p); return; }
        }
        SolarFire.syncSun(p, s.mode, s.charge, s.remaining);
    }
}
