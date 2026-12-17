package dev.xgeneration.phoenixfive;

import dev.xgeneration.XGeneration;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.ForgeMod;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;
import net.threetag.palladium.power.IPowerHolder;
import net.threetag.palladium.power.ability.Ability;
import net.threetag.palladium.power.ability.AbilityInstance;
import net.threetag.palladium.util.property.IntegerProperty;
import net.threetag.palladium.util.property.PalladiumProperty;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Phoenix Cyclops v2 Combat & Passive Engine:
 *  Passives:
 *   - Rage (0..100): gained on taking damage, landing melee hits, or landing skill hits (NEVER on miss!).
 *     Higher rage boosts windup/recovery speed, damage, skill damage, range, AND incoming damage.
 *   - Dark Phoenix Form (100% Rage): +50% windup/recovery speed, damage, skill damage, range & incoming damage,
 *     grants flight, and continuously drains HP down to 50% max health.
 *  Skill 1 (Laser - NO CD!):
 *   - Normal Hold: Continuous Laser (near-zero windup/recovery) with 15% auto-ricochet off entities OR blocks!
 *   - Sneak + Hold: Charged Laser Cannon (up to 5s: 2.5s = 100% normal dmg, 5.0s = 150% dmg; longer charge = higher dmg/range/rage/windup).
 *   - Jump + Press: Suppressing Laser Sweep (long startup, near-zero recovery; light dmg + Suppressed debuff: -95% speed & cannot attack 2s).
 *  Skill 2 (Fire - Cosmic Fire):
 *   - Instant buff (no windup): melee hits gain fire dmg, +reach, 1.8.9-style rapid 10-hit combo with 5% max-HP damage on every 10th hit!
 *  Skill 3 (Phoenix):
 *   - Normal Hold: Phoenix's Gentleness (flame cocoon: immobile, minor dmg reduction, drains rage -> heal & cleanse; burst knockback on end).
 *   - Sneak + Press: Phoenix's Embrace (spread wings, unbreakable forced grab lifting caster + target skyward 5s, 0 dmg, refreshes all skills!).
 *   - Jump + Press: Phoenix's Wrath (+50% rage, spread wings skyward 8s: Continuous Laser gets 2x range & full 5s Charged Cannon damage!).
 */
public final class PhoenixCyclopsAbility extends Ability {
    public static final PalladiumProperty<Integer> MODE =
        new IntegerProperty("mode").configurable("0=laser, 1=cosmic_fire, 2=phoenix, 3=passive_rage, 4=passive_dark");

    private static final DeferredRegister<Ability> ABILITIES =
        DeferredRegister.create(Ability.REGISTRY.getRegistryKey(), XGeneration.ID);
    public static final RegistryObject<Ability> TYPE =
        ABILITIES.register("phoenix_cyclops", PhoenixCyclopsAbility::new);

    private static final UUID REACH_MOD_ID = UUID.fromString("e45a13d8-2f93-4e2c-9a67-88a5c1d07401");

    // Base tuning (Continuous/Suppress kept moderate; Charged Laser Cannon reverted to full high-impact power!)
    private static final float BASE_CONT_LASER_DMG = 2.0f;
    private static final float BASE_CANNON_NORMAL_DMG = 18.0f; // at 2.5s charge (5.0s = 1.5x = 27.0f!)
    private static final float BASE_CANNON_FULL_DMG = BASE_CANNON_NORMAL_DMG * 1.5f;
    private static final float BASE_SUPPRESS_DMG = 1.2f;
    private static final float BASE_FIRE_BONUS_DMG = 4.0f;

    private static final int CD_COSMIC_FIRE = 20 * 16;
    private static final int CD_GENTLENESS = 20 * 6;
    private static final int CD_EMBRACE = 20 * 18;
    private static final int CD_WRATH = 20 * 20;

    private static final Map<UUID, State> STATES = new HashMap<>();
    private static final Set<UUID> COMBO_STRIKE_GUARD = new HashSet<>();

    private enum LaserMode { NONE, CONTINUOUS, CHARGING, SUPPRESS_WINDUP }

    private static final class State {
        float rage; // 0..100
        boolean darkPhoenix;
        long lastCombatTick;
        int darkDrainAccum;

        // Action locking / windup-recovery
        long recoveryUntil;
        LaserMode laserMode = LaserMode.NONE;
        int laserTicks;
        int suppressReadyTicks;
        boolean suppressFired;

        // Skill 2: Cosmic Fire
        int cosmicFireTicks;
        int comboCount; // 0..10
        long lastComboTick;
        long comboExpireTick;
        long nextFire;

        // Skill 3: Phoenix (Gentleness / Embrace / Wrath)
        boolean holdingGentleness;
        int cocoonTicks;
        long nextGentleness;

        int embraceTicks;
        UUID embraceTargetId;
        double embraceStartY;
        long nextEmbrace;

        int wrathTicks;
        double wrathTargetY;
        long nextWrath;

        // Flight & ambient animation tracking
        boolean flightGranted;
        String lastFlightAnim = "";
        int syncTick;
    }

    public PhoenixCyclopsAbility() {
        this.withProperty(MODE, 0);
    }

    public static void init(IEventBus bus) {
        ABILITIES.register(bus);
        MinecraftForge.EVENT_BUS.addListener(PhoenixCyclopsAbility::onPlayerTick);
        MinecraftForge.EVENT_BUS.addListener(PhoenixCyclopsAbility::onLivingHurt);
        MinecraftForge.EVENT_BUS.addListener(PhoenixCyclopsAbility::onAttackEntity);
        MinecraftForge.EVENT_BUS.addListener(PhoenixCyclopsAbility::onLogout);
    }

    private static State state(Player p) {
        return STATES.computeIfAbsent(p.getUUID(), k -> new State());
    }

    private static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) {
        STATES.remove(e.getEntity().getUUID());
        if (e.getEntity() instanceof ServerPlayer p) PhoenixCross.logout(p);
    }

    // ==================== STAT MULTIPLIERS (RAGE & DARK PHOENIX) ====================

    public static float speedMult(State st) {
        return st.darkPhoenix ? 1.50f : (1.0f + 0.35f * (st.rage / 100.0f));
    }

    public static float damageMult(State st) {
        return st.darkPhoenix ? 1.50f : (1.0f + 0.35f * (st.rage / 100.0f));
    }

    public static float rangeMult(State st) {
        return st.darkPhoenix ? 1.50f : (1.0f + 0.35f * (st.rage / 100.0f));
    }

    public static float vulnMult(State st) {
        return st.darkPhoenix ? 1.50f : (1.0f + 0.35f * (st.rage / 100.0f));
    }

    private static void addRage(ServerPlayer p, State st, float amount) {
        if (amount <= 0f) return;
        st.lastCombatTick = p.serverLevel().getGameTime();
        st.rage = Mth.clamp(st.rage + amount, 0f, 100f);
        if (st.rage >= 100f && !st.darkPhoenix) {
            enterDarkPhoenix(p, st);
        }
    }

    private static void enterDarkPhoenix(ServerPlayer p, State st) {
        st.darkPhoenix = true;
        st.rage = 100f;
        st.darkDrainAccum = 0;
        if (!p.getAbilities().mayfly) {
            p.getAbilities().mayfly = true;
            p.onUpdateAbilities();
            st.flightGranted = true;
        }
        ServerLevel lvl = p.serverLevel();
        PhoenixFiveFx.broadcastAnim(p, "dark_phoenix_transform", speedMult(st), 32, true);
        PhoenixFiveFx.broadcastBeam(lvl, PhoenixFiveFx.BeamType.DARK_TRANSFORM,
            p.position(), p.position().add(0, 14, 0), 1.6f, true);
        lvl.playSound(null, p.blockPosition(), SoundEvents.WITHER_SPAWN, SoundSource.PLAYERS, 0.9f, 1.35f);
        lvl.playSound(null, p.blockPosition(), SoundEvents.BEACON_ACTIVATE, SoundSource.PLAYERS, 1.4f, 0.7f);
        p.displayClientMessage(Component.translatable("message.xgeneration.phoenix_five.dark_enter"), false);
        sync(p, st, 0.85f);
    }

    private static void exitDarkPhoenix(ServerPlayer p, State st) {
        if (!st.darkPhoenix) return;
        st.darkPhoenix = false;
        st.darkDrainAccum = 0;
        p.displayClientMessage(Component.translatable("message.xgeneration.phoenix_five.dark_exit"), true);
        sync(p, st, 0.25f);
    }

    // ==================== PALLADIUM LIFECYCLE ====================

    @Override
    public void firstTick(LivingEntity entity, AbilityInstance entry, IPowerHolder holder, boolean enabled) {
        if (!enabled || !(entity instanceof ServerPlayer p) || !PhoenixFive.worn(p)) return;
        int mode = entry.getProperty(MODE);
        if (mode >= 3 && mode != PhoenixCross.MODE) return;
        State st = state(p);
        long now = p.serverLevel().getGameTime();

        switch (mode) {
            case 0 -> startLaser(p, st, now, p.isShiftKeyDown(), !p.onGround() && !p.isInWater());
            case 1 -> activateCosmicFire(p, st, now);
            case PhoenixCross.MODE -> PhoenixCross.begin(p, now, damageMult(st));
            case 2 -> startPhoenixSkill(p, st, now, p.isShiftKeyDown(),
                Boolean.TRUE.equals(net.threetag.palladium.util.property.PalladiumProperties.JUMP_KEY_DOWN.get(p)));
        }
    }

    @Override
    public void tick(LivingEntity entity, AbilityInstance entry, IPowerHolder holder, boolean enabled) {
        if (!enabled || !(entity instanceof ServerPlayer p) || !PhoenixFive.worn(p)) return;
        int mode = entry.getProperty(MODE);
        State st = state(p);
        long now = p.serverLevel().getGameTime();

        if (mode == PhoenixCross.MODE) {
            PhoenixCross.held(p, now);
        } else if (mode == 0) {
            tickLaserHeld(p, st, now);
        } else if (mode == 2 && st.holdingGentleness) {
            tickGentlenessHeld(p, st, now);
        }
    }

    @Override
    public void lastTick(LivingEntity entity, AbilityInstance entry, IPowerHolder holder, boolean enabled) {
        if (!(entity instanceof ServerPlayer p)) return;
        int mode = entry.getProperty(MODE);
        State st = state(p);
        long now = p.serverLevel().getGameTime();

        if (mode == PhoenixCross.MODE) {
            PhoenixCross.release(p, now);
        } else if (mode == 0) {
            releaseLaser(p, st, now);
        } else if (mode == 2 && st.holdingGentleness) {
            finishGentleness(p, st, now);
        }
    }

    // ==================== SKILL 1: LASER (NO CD — 3 MODES) ====================

    private static void startLaser(ServerPlayer p, State st, long now, boolean sneaking, boolean jumping) {
        if (st.holdingGentleness) return;
        if (now < st.recoveryUntil) return;

        st.laserTicks = 0;
        st.suppressFired = false;

        // Actual flight takes priority over crouch/descent and ordinary airborne inputs.
        // Wrath still gets its independent damage/range multipliers in fireContinuousPulse.
        if (requiresContinuousLaser(p, st)) {
            beginContinuousLaser(p, st);
            return;
        }

        if (sneaking) {
            // 1 + Sneak: Charged Laser Cannon (up to 5.0s = 100 ticks!)
            st.laserMode = LaserMode.CHARGING;
            PhoenixFiveFx.broadcastAnim(p, "laser_charged_charge", speedMult(st), -1, true);
            p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.BEACON_AMBIENT, SoundSource.PLAYERS, 0.8f, 1.2f);
            sync(p, st, 0.12f);
        } else if (jumping) {
            // 1 + Jump: Suppressing Laser Sweep (long startup, near-zero recovery!)
            st.laserMode = LaserMode.SUPPRESS_WINDUP;
            st.suppressReadyTicks = Math.max(4, Math.round(16.0f / speedMult(st)));
            PhoenixFiveFx.broadcastAnim(p, "laser_suppress", speedMult(st), st.suppressReadyTicks + 14, true);
            p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.GUARDIAN_ATTACK, SoundSource.PLAYERS, 0.9f, 1.35f);
            sync(p, st, 0.14f);
        } else {
            // 1 Normal: Continuous Laser (near-zero startup & recovery, 15% auto-ricochet!)
            beginContinuousLaser(p, st);
        }
    }

    private static boolean requiresContinuousLaser(ServerPlayer p, State st) {
        return st.wrathTicks > 0 || p.getAbilities().flying || p.isFallFlying();
    }

    private static void beginContinuousLaser(ServerPlayer p, State st) {
        st.laserMode = LaserMode.CONTINUOUS;
        st.laserTicks = 0;
        st.suppressReadyTicks = 0;
        st.suppressFired = false;
        PhoenixFiveFx.broadcastAnim(p, "laser_continuous", speedMult(st), -1, true);
        fireContinuousPulse(p, st);
    }

    private static void tickLaserHeld(ServerPlayer p, State st, long now) {
        if (st.laserMode == LaserMode.NONE) return;
        if (st.laserMode != LaserMode.CONTINUOUS && requiresContinuousLaser(p, st)) {
            beginContinuousLaser(p, st); // The pulse syncs zero charge with the new mode.
            return;
        }
        st.laserTicks++;

        switch (st.laserMode) {
            case CONTINUOUS -> {
                int dmgCadence = st.wrathTicks > 0 ? 10 : 3;
                if (st.laserTicks % dmgCadence == 0) {
                    fireContinuousPulse(p, st);
                } else if (st.wrathTicks > 0 && st.laserTicks % 3 == 0) {
                    // Keep visual Wrath beam continuous every 3 ticks between full-cannon damage ticks!
                    broadcastWrathVisualBeam(p, st);
                }
            }
            case CHARGING -> {
                int clamped = Math.min(100, st.laserTicks);
                ServerLevel lvl = p.serverLevel();
                if (st.laserTicks % 3 == 0) {
                    Vec3 eye = p.getEyePosition().add(p.getLookAngle().scale(1.25)).add(0, -0.20, 0);
                    lvl.sendParticles(st.darkPhoenix ? ParticleTypes.SOUL_FIRE_FLAME : ParticleTypes.FLAME,
                        eye.x, eye.y, eye.z, 3 + clamped / 20, 0.12, 0.08, 0.12, 0.025);
                }
                if (st.laserTicks == 50) {
                    lvl.playSound(null, p.blockPosition(), SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.9f, 1.15f);
                    p.displayClientMessage(Component.translatable("message.xgeneration.phoenix_five.charge_normal"), true);
                } else if (st.laserTicks == 100) {
                    lvl.playSound(null, p.blockPosition(), SoundEvents.END_PORTAL_FRAME_FILL, SoundSource.PLAYERS, 1.2f, 1.35f);
                    p.displayClientMessage(Component.translatable("message.xgeneration.phoenix_five.charge_max"), true);
                }
                if (st.laserTicks % 2 == 0) sync(p, st, 0.04f + 0.12f * (clamped / 100f));
            }
            case SUPPRESS_WINDUP -> {
                if (!st.suppressFired && st.laserTicks >= st.suppressReadyTicks) {
                    st.suppressFired = true;
                    fireSuppressSweep(p, st, now);
                }
            }
            default -> {}
        }
    }

    private static void releaseLaser(ServerPlayer p, State st, long now) {
        if (st.laserMode == LaserMode.CHARGING) {
            if (requiresContinuousLaser(p, st)) {
                // A takeoff and key release can arrive before the next held tick.
                PhoenixFiveFx.broadcastAnim(p, "", 1.0f, 0, false);
            } else {
                fireChargedCannon(p, st, now, Math.min(100, Math.max(1, st.laserTicks)));
            }
        } else if (st.laserMode == LaserMode.CONTINUOUS) {
            st.recoveryUntil = now + Math.max(1, Math.round(2.0f / speedMult(st)));
            PhoenixFiveFx.broadcastAnim(p, "", 1.0f, 0, false);
        } else if (st.laserMode == LaserMode.SUPPRESS_WINDUP) {
            if (!st.suppressFired) {
                PhoenixFiveFx.broadcastAnim(p, "", 1.0f, 0, false);
            }
        }
        st.laserMode = LaserMode.NONE;
        st.laserTicks = 0;
        sync(p, st, 0f);
    }

    private static void broadcastWrathVisualBeam(ServerPlayer p, State st) {
        ServerLevel lvl = p.serverLevel();
        double maxDist = 60.0 * rangeMult(st);
        Vec3 eye = p.getEyePosition().add(0, -0.04, 0);
        Vec3 dir = p.getLookAngle().normalize();
        Vec3 far = eye.add(dir.scale(maxDist));
        HitResult blockHit = lvl.clip(new ClipContext(eye, far, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        Vec3 end = blockHit.getType() == HitResult.Type.BLOCK ? blockHit.getLocation() : far;
        PhoenixFiveFx.broadcastBeam(lvl, PhoenixFiveFx.BeamType.WRATH_CONTINUOUS_LASER, p.getId(),
            eye.add(dir.scale(0.35)), end, 2.4f, st.darkPhoenix);
    }

    private static void fireContinuousPulse(ServerPlayer p, State st) {
        ServerLevel lvl = p.serverLevel();
        boolean wrath = st.wrathTicks > 0;
        float rMult = rangeMult(st) * (wrath ? 2.0f : 1.0f);
        float dMult = damageMult(st);

        double maxDist = 30.0 * rMult;
        double hitRadius = 0.95 * rMult;
        double ricochetRadius = 7.5 * rMult;
        float primaryDmg = (wrath ? BASE_CANNON_FULL_DMG : BASE_CONT_LASER_DMG) * dMult;
        float ricochetDmg = primaryDmg * 0.15f;

        Vec3 eye = p.getEyePosition().add(0, -0.04, 0);
        Vec3 dir = p.getLookAngle().normalize();
        Vec3 far = eye.add(dir.scale(maxDist));

        HitResult blockHit = lvl.clip(new ClipContext(eye, far, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        Vec3 end = blockHit.getType() == HitResult.Type.BLOCK ? blockHit.getLocation() : far;
        boolean hitBlock = blockHit.getType() == HitResult.Type.BLOCK;

        // Find entities along ray
        List<LivingEntity> candidates = lvl.getEntitiesOfClass(LivingEntity.class,
            new AABB(eye, end).inflate(hitRadius + 1.0), c -> validTarget(p, c));
        candidates.sort(Comparator.comparingDouble(c -> c.distanceToSqr(eye)));

        Set<UUID> hitEntities = new HashSet<>();
        Vec3 ricochetOrigin = null;
        for (LivingEntity target : candidates) {
            if (distanceToSegment(target.getBoundingBox().getCenter(), eye, end) <= hitRadius + target.getBbWidth() * 0.5) {
                target.invulnerableTime = 0;
                target.hurt(PhoenixFive.phoenixDamage(lvl, p), primaryDmg);
                target.setSecondsOnFire(wrath ? 5 : 2);
                hitEntities.add(target.getUUID());
                if (ricochetOrigin == null) {
                    ricochetOrigin = target.getBoundingBox().getCenter();
                }
                if (!wrath && hitEntities.size() >= 1) {
                    // Normal continuous laser terminates & refracts at first hit; Wrath pierces and refracts!
                    end = ricochetOrigin;
                    break;
                }
            }
        }

        if (ricochetOrigin == null && hitBlock) {
            ricochetOrigin = end;
        }

        PhoenixFiveFx.broadcastBeam(lvl,
            wrath ? PhoenixFiveFx.BeamType.WRATH_CONTINUOUS_LASER : PhoenixFiveFx.BeamType.CONTINUOUS_LASER,
            p.getId(), eye.add(dir.scale(0.35)), end, wrath ? 2.4f : 1.0f, st.darkPhoenix);

        // Sequential Chain-Ricochet (15% dmg): Impact -> Entity 1 -> Entity 2 -> Entity 3!
        if (ricochetOrigin != null) {
            Vec3 currentOrigin = ricochetOrigin;
            for (int bounce = 0; bounce < 3; bounce++) {
                final Vec3 fromPos = currentOrigin;
                List<LivingEntity> nearby = lvl.getEntitiesOfClass(LivingEntity.class,
                    new AABB(fromPos, fromPos).inflate(ricochetRadius),
                    c -> validTarget(p, c) && !hitEntities.contains(c.getUUID()));
                if (nearby.isEmpty()) break;
                nearby.sort(Comparator.comparingDouble(c -> c.distanceToSqr(fromPos)));
                LivingEntity nextTarget = nearby.get(0);
                Vec3 nextPos = nextTarget.getBoundingBox().getCenter();
                nextTarget.invulnerableTime = 0;
                nextTarget.hurt(PhoenixFive.phoenixDamage(lvl, p), ricochetDmg);
                nextTarget.setSecondsOnFire(2);
                hitEntities.add(nextTarget.getUUID());
                PhoenixFiveFx.broadcastBeam(lvl, PhoenixFiveFx.BeamType.RICOCHET_ARC,
                    fromPos, nextPos, wrath ? 1.35f : 0.78f, st.darkPhoenix);
                currentOrigin = nextPos;
            }
        }

        // Strict rule: ONLY add rage when at least 1 entity was hit!
        if (!hitEntities.isEmpty()) {
            addRage(p, st, wrath ? 2.4f : 1.6f);
        }

        if (st.laserTicks % 6 == 0) {
            lvl.playSound(null, p.blockPosition(), SoundEvents.BLAZE_SHOOT, SoundSource.PLAYERS,
                wrath ? 1.2f : 0.65f, wrath ? 0.65f : 1.35f);
        }
        sync(p, st, wrath ? 0.25f : 0.08f);
    }

    private static void fireChargedCannon(ServerPlayer p, State st, long now, int chargeTicks) {
        ServerLevel lvl = p.serverLevel();
        float sec = Mth.clamp(chargeTicks / 20.0f, 0.05f, 5.0f);
        // Exact spec: 2.5s = 100% normal dmg; 5.0s = +50% more than 2.5s (150% dmg!)
        float chargeFactor = sec <= 2.5f
            ? (0.35f + 0.65f * (sec / 2.5f))
            : (1.00f + 0.50f * ((sec - 2.5f) / 2.5f));
        float chargePct = sec / 5.0f; // 0..1

        float dmg = BASE_CANNON_NORMAL_DMG * chargeFactor * damageMult(st);
        float rMult = rangeMult(st);
        double maxDist = (24.0 + 28.0 * chargePct) * rMult;
        double radius = (1.2 + 3.0 * chargePct) * rMult;

        Vec3 eye = p.getEyePosition().add(0, -0.04, 0);
        Vec3 dir = p.getLookAngle().normalize();
        Vec3 far = eye.add(dir.scale(maxDist));
        HitResult blockHit = lvl.clip(new ClipContext(eye, far, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        Vec3 end = blockHit.getType() == HitResult.Type.BLOCK ? blockHit.getLocation() : far;

        List<LivingEntity> targets = lvl.getEntitiesOfClass(LivingEntity.class,
            new AABB(eye, end).inflate(radius + 1.5), c -> validTarget(p, c));
        int hits = 0;
        for (LivingEntity target : targets) {
            if (distanceToSegment(target.getBoundingBox().getCenter(), eye, end) <= radius + target.getBbWidth() * 0.5) {
                target.invulnerableTime = 0;
                target.hurt(PhoenixFive.phoenixDamage(lvl, p), dmg);
                target.setSecondsOnFire(4 + Math.round(sec));
                Vec3 push = dir.scale(0.8 + 1.4 * chargePct).add(0, 0.25 + 0.35 * chargePct, 0);
                target.setDeltaMovement(target.getDeltaMovement().add(push));
                target.hurtMarked = true;
                hits++;
            }
        }

        // Strict rule: ONLY add rage on entity hit! Scales strongly with charge duration!
        if (hits > 0) {
            addRage(p, st, 4.0f + 18.0f * chargePct);
        }

        // Longer charge = longer recovery lock (accelerated by Rage/Dark Phoenix speedMult!)
        int recoveryTicks = Math.max(4, Math.round((8.0f + 22.0f * chargePct) / speedMult(st)));
        st.recoveryUntil = now + recoveryTicks;

        int animTicks = Math.max(12, Math.round(36.0f / speedMult(st)));
        PhoenixFiveFx.broadcastAnim(p, "laser_charged_fire", speedMult(st), animTicks, true);
        PhoenixFiveFx.broadcastBeam(lvl, PhoenixFiveFx.BeamType.CHARGED_CANNON, p.getId(),
            eye.add(dir.scale(0.35)), end, 1.0f + 1.6f * chargePct, st.darkPhoenix);

        // Dramatic recoil pushback on heavy charge
        if (chargePct > 0.35f) {
            p.setDeltaMovement(p.getDeltaMovement().add(dir.scale(-0.45 * chargePct).add(0, 0.08, 0)));
            p.hurtMarked = true;
        }
        lvl.playSound(null, p.blockPosition(), SoundEvents.GENERIC_EXPLODE, SoundSource.PLAYERS, 0.9f + 0.8f * chargePct, 1.15f - 0.35f * chargePct);
        lvl.playSound(null, p.blockPosition(), SoundEvents.WARDEN_SONIC_BOOM, SoundSource.PLAYERS, 0.6f + 0.7f * chargePct, 0.95f);
        sync(p, st, 0.35f + 0.55f * chargePct);
    }

    private static void fireSuppressSweep(ServerPlayer p, State st, long now) {
        ServerLevel lvl = p.serverLevel();
        float rMult = rangeMult(st);
        double range = 18.0 * rMult;
        float dmg = BASE_SUPPRESS_DMG * damageMult(st);

        Vec3 eye = p.getEyePosition();
        Vec3 look = p.getLookAngle().normalize();
        Vec3 horiz = new Vec3(look.x, 0, look.z);
        if (horiz.lengthSqr() < 1e-4) horiz = new Vec3(0, 0, 1);
        horiz = horiz.normalize();

        List<LivingEntity> candidates = lvl.getEntitiesOfClass(LivingEntity.class,
            p.getBoundingBox().inflate(range, 6.0, range), c -> validTarget(p, c));
        int hits = 0;
        for (LivingEntity target : candidates) {
            Vec3 to = target.getBoundingBox().getCenter().subtract(eye);
            double dist = to.length();
            if (dist > range || dist < 0.2) continue;
            Vec3 toNorm = to.normalize();
            if (toNorm.dot(look) < 0.64) continue; // ~100 deg total wide sweep cone
            target.invulnerableTime = 0;
            target.hurt(PhoenixFive.phoenixDamage(lvl, p), dmg);
            // Apply Suppressed debuff: -95% speed + cannot attack for 2 seconds (40 ticks)!
            target.addEffect(new MobEffectInstance(PhoenixFive.SUPPRESSED.get(), 40, 0, false, true, true));
            hits++;
        }

        if (hits > 0) {
            addRage(p, st, 3.0f);
            p.displayClientMessage(Component.translatable("message.xgeneration.phoenix_five.suppressed_hits", hits), true);
        }

        // Near-zero recovery!
        st.recoveryUntil = now + Math.max(1, Math.round(2.0f / speedMult(st)));
        PhoenixFiveFx.broadcastBeam(lvl, PhoenixFiveFx.BeamType.SUPPRESS_SWEEP, p.getId(),
            eye.add(look.scale(0.5)), eye.add(look.scale(range)), rMult, st.darkPhoenix);
        lvl.playSound(null, p.blockPosition(), SoundEvents.ILLUSIONER_CAST_SPELL, SoundSource.PLAYERS, 1.1f, 1.45f);
        sync(p, st, 0.22f);
    }

    // ==================== SKILL 2: COSMIC FIRE (INSTANT BUFF + 1.8.9 10-HIT COMBO) ====================

    private static void activateCosmicFire(ServerPlayer p, State st, long now) {
        if (now < st.nextFire) {
            p.displayClientMessage(Component.translatable("message.xgeneration.phoenix_five.cd",
                String.format(java.util.Locale.ROOT, "%.1f", (st.nextFire - now) / 20.0)), true);
            return;
        }
        // Instant buff — ZERO startup/recovery lock!
        st.cosmicFireTicks = 20 * 12;
        st.comboCount = 0;
        st.nextFire = now + CD_COSMIC_FIRE;
        ServerLevel lvl = p.serverLevel();
        PhoenixFiveFx.broadcastAnim(p, "cosmic_fire_buff", speedMult(st), 11, true);
        lvl.sendParticles(st.darkPhoenix ? ParticleTypes.SOUL_FIRE_FLAME : ParticleTypes.FLAME,
            p.getX(), p.getY() + 0.40, p.getZ(), 28, 0.72, 0.20, 0.72, 0.06);
        lvl.playSound(null, p.blockPosition(), SoundEvents.FIRECHARGE_USE, SoundSource.PLAYERS, 1.1f, 1.15f);
        p.displayClientMessage(Component.translatable("message.xgeneration.phoenix_five.cosmic_fire_on"), true);
        sync(p, st, 0.16f);
    }

    /** 1.8.9-style uninterrupted combo attacks while Cosmic Fire is active! */
    private static void onAttackEntity(AttackEntityEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || !PhoenixFive.worn(p)) return;
        if (!(e.getTarget() instanceof LivingEntity target) || !target.isAlive()) return;
        State st = state(p);
        if (st.cosmicFireTicks <= 0) return;

        long now = p.serverLevel().getGameTime();
        // Rapid 1.8.9 cadence: allow up to ~5 hits/sec regardless of 1.9+ attack cooldown bar!
        if (now - st.lastComboTick < 4) {
            e.setCanceled(true);
            return;
        }

        // Cancel vanilla 1.9+ weakened attack and execute our crisp full-power 1.8.9 combo strike!
        e.setCanceled(true);
        executeCosmicComboHit(p, st, target, now);
    }

    public static void executeCosmicComboHit(ServerPlayer p, State st, LivingEntity target, long now) {
        ServerLevel lvl = p.serverLevel();
        st.lastComboTick = now;
        st.comboExpireTick = now + 50;
        st.comboCount = (st.comboCount % 10) + 1;
        boolean finisher = st.comboCount >= 10;

        float baseAtk = (float) p.getAttributeValue(Attributes.ATTACK_DAMAGE);
        float dmg = (baseAtk + BASE_FIRE_BONUS_DMG) * damageMult(st);
        if (finisher) {
            // Every 10th hit deals +5% of target's max health percentage damage!
            float pctDmg = Mth.clamp(target.getMaxHealth() * 0.05f, 2.0f, 60.0f);
            dmg += pctDmg;
        }

        target.invulnerableTime = 0;
        COMBO_STRIKE_GUARD.add(p.getUUID());
        try {
            target.hurt(PhoenixFive.phoenixDamage(lvl, p), dmg);
        } finally {
            COMBO_STRIKE_GUARD.remove(p.getUUID());
        }
        target.invulnerableTime = 3; // Short 1.8.9 i-frames so continuous combo feels buttery smooth!
        target.setSecondsOnFire(finisher ? 6 : 3);
        p.resetAttackStrengthTicker();

        // Add slight rage on hit
        addRage(p, st, finisher ? 4.5f : 2.2f);

        String anim = finisher ? "cosmic_fire_finisher" : switch ((st.comboCount - 1) % 4) {
            case 0 -> "cosmic_fire_combo_1";
            case 1 -> "cosmic_fire_combo_2";
            case 2 -> "cosmic_fire_combo_3";
            default -> "cosmic_fire_combo_4";
        };
        int animTicks = finisher ? Math.max(8, Math.round(14f / speedMult(st))) : Math.max(5, Math.round(8f / speedMult(st)));
        PhoenixFiveFx.broadcastAnim(p, anim, speedMult(st), animTicks, true);

        Vec3 hitPos = target.getBoundingBox().getCenter();
        lvl.sendParticles(st.darkPhoenix ? ParticleTypes.SOUL_FIRE_FLAME : ParticleTypes.FLAME,
            hitPos.x, hitPos.y, hitPos.z, finisher ? 28 : 8, 0.4, 0.4, 0.4, finisher ? 0.18 : 0.06);
        if (finisher) {
            PhoenixFiveFx.broadcastBeam(lvl, PhoenixFiveFx.BeamType.FIRE_FINISHER,
                p.getEyePosition(), hitPos, 1.35f, st.darkPhoenix);
            lvl.playSound(null, target.blockPosition(), SoundEvents.GENERIC_EXPLODE, SoundSource.PLAYERS, 0.85f, 1.35f);
            p.displayClientMessage(Component.translatable("message.xgeneration.phoenix_five.combo_finisher"), true);
            st.comboCount = 0;
        } else {
            lvl.playSound(null, target.blockPosition(), SoundEvents.PLAYER_ATTACK_STRONG, SoundSource.PLAYERS, 0.8f, 1.05f + st.comboCount * 0.06f);
        }
        sync(p, st, finisher ? 0.30f : 0.07f);
    }

    // ==================== SKILL 3: PHOENIX (GENTLENESS / EMBRACE / WRATH) ====================

    private static void startPhoenixSkill(ServerPlayer p, State st, long now, boolean sneaking, boolean jumpHeld) {
        if (sneaking) {
            startPhoenixEmbrace(p, st, now);
        } else if (jumpHeld) {
            startPhoenixGentleness(p, st, now);
        } else {
            startPhoenixWrath(p, st, now);
        }
    }

    /** 3 + held Jump: Phoenix's Gentleness (flame cocoon: immobile, minor dmg reduction, drains rage -> heal & cleanse; burst knockback). */
    private static void startPhoenixGentleness(ServerPlayer p, State st, long now) {
        if (now < st.nextGentleness) {
            p.displayClientMessage(Component.translatable("message.xgeneration.phoenix_five.cd",
                String.format(java.util.Locale.ROOT, "%.1f", (st.nextGentleness - now) / 20.0)), true);
            return;
        }
        if (st.rage < 2.0f) {
            p.displayClientMessage(Component.translatable("message.xgeneration.phoenix_five.need_rage"), true);
            return;
        }
        st.holdingGentleness = true;
        st.cocoonTicks = 1;
        st.laserMode = LaserMode.NONE;
        PhoenixFiveFx.broadcastAnim(p, "phoenix_gentleness_cocoon", speedMult(st), -1, true);
        p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 1.1f, 0.85f);
        sync(p, st, 0.10f);
    }

    private static void tickGentlenessHeld(ServerPlayer p, State st, long now) {
        st.cocoonTicks++;
        // Immobile during cocoon channeling
        p.setDeltaMovement(0.0, Math.min(0.0, p.getDeltaMovement().y), 0.0);
        p.hurtMarked = true;

        // Rapidly convert Rage -> Health + Cleanse negative effects!
        float drain = Math.min(st.rage, 1.25f);
        st.rage = Math.max(0f, st.rage - drain);
        if (drain > 0f) {
            p.heal(drain * 0.24f); // ~6 HP/sec at 25 rage/sec
        }
        if (st.cocoonTicks % 5 == 0) {
            List<MobEffect> bad = new ArrayList<>();
            for (MobEffectInstance inst : p.getActiveEffects()) {
                if (inst.getEffect().getCategory() == MobEffectCategory.HARMFUL) bad.add(inst.getEffect());
            }
            for (MobEffect eff : bad) p.removeEffect(eff);

            ServerLevel lvl = p.serverLevel();
            lvl.sendParticles(ParticleTypes.FLAME, p.getX(), p.getY() + 0.35, p.getZ(), 8, 0.66, 0.14, 0.66, 0.02);
            lvl.sendParticles(ParticleTypes.HEART, p.getX(), p.getY() + 0.55, p.getZ(), 2, 0.45, 0.12, 0.45, 0.015);
        }

        // Consuming Rage below 25% exits Dark Phoenix Form cleanly
        if (st.darkPhoenix && st.rage < 25.0f) {
            exitDarkPhoenix(p, st);
        }

        if (st.rage <= 0.01f) {
            finishGentleness(p, st, now);
            return;
        }
        if (st.cocoonTicks % 2 == 0) sync(p, st, 0f);
    }

    private static void finishGentleness(ServerPlayer p, State st, long now) {
        if (!st.holdingGentleness) return;
        st.holdingGentleness = false;
        st.cocoonTicks = 0;
        st.nextGentleness = now + CD_GENTLENESS;

        ServerLevel lvl = p.serverLevel();
        double radius = 6.5 * rangeMult(st);
        List<LivingEntity> foes = lvl.getEntitiesOfClass(LivingEntity.class,
            p.getBoundingBox().inflate(radius), c -> validTarget(p, c));
        for (LivingEntity f : foes) {
            Vec3 away = f.position().subtract(p.position());
            Vec3 push = (away.horizontalDistanceSqr() < 1e-4 ? new Vec3(1, 0, 0) : away.multiply(1, 0, 1).normalize())
                .scale(1.65).add(0, 0.55, 0);
            f.setDeltaMovement(push);
            f.hurtMarked = true;
        }

        PhoenixFiveFx.broadcastAnim(p, "phoenix_gentleness_burst", speedMult(st), 17, true);
        PhoenixFiveFx.broadcastBeam(lvl, PhoenixFiveFx.BeamType.COCOON_BURST,
            p.position().add(0, 1.0, 0), p.position().add(0, 1.0, 0), (float) radius, st.darkPhoenix);
        lvl.playSound(null, p.blockPosition(), SoundEvents.GENERIC_EXPLODE, SoundSource.PLAYERS, 0.9f, 1.45f);
        sync(p, st, 0.30f);
    }

    /** 3 + Sneak: Phoenix's Embrace (spread wings, forced unbreakable grab lifting caster & target skyward 5s, 0 dmg, refreshes ALL skills!). */
    private static void startPhoenixEmbrace(ServerPlayer p, State st, long now) {
        if (now < st.nextEmbrace) {
            p.displayClientMessage(Component.translatable("message.xgeneration.phoenix_five.cd",
                String.format(java.util.Locale.ROOT, "%.1f", (st.nextEmbrace - now) / 20.0)), true);
            return;
        }
        ServerLevel lvl = p.serverLevel();
        double range = 14.0 * rangeMult(st);
        Vec3 eye = p.getEyePosition();
        Vec3 far = eye.add(p.getLookAngle().normalize().scale(range));

        // Lock target along crosshair or nearest within 7 blocks
        List<LivingEntity> foes = lvl.getEntitiesOfClass(LivingEntity.class,
            new AABB(eye, far).inflate(4.5), c -> validTarget(p, c));
        LivingEntity chosen = null;
        double bestScore = Double.MAX_VALUE;
        for (LivingEntity c : foes) {
            double rayDist = distanceToSegment(c.getBoundingBox().getCenter(), eye, far);
            double playerDist = c.distanceTo(p);
            if (rayDist <= 3.0 || playerDist <= 7.0) {
                double score = rayDist * 3.0 + playerDist * 0.4;
                if (score < bestScore) {
                    bestScore = score;
                    chosen = c;
                }
            }
        }
        if (chosen == null) {
            p.displayClientMessage(Component.translatable("message.xgeneration.phoenix_five.embrace_none"), true);
            return;
        }

        st.embraceTicks = 100; // Exact 5.0 seconds!
        st.embraceTargetId = chosen.getUUID();
        st.embraceStartY = p.getY();
        st.nextEmbrace = now + 100 + CD_EMBRACE;

        // REFRESH ALL CASTER SKILLS IMMEDIATELY!
        st.nextFire = 0;
        st.nextGentleness = 0;
        st.nextWrath = 0;
        st.recoveryUntil = 0;

        PhoenixFiveFx.broadcastAnim(p, "phoenix_embrace", speedMult(st), 100, true);
        PhoenixFiveFx.broadcastBeam(lvl, PhoenixFiveFx.BeamType.EMBRACE_LIFT,
            p.position(), p.position().add(0, 7.5, 0), 1.4f, st.darkPhoenix);
        lvl.playSound(null, p.blockPosition(), SoundEvents.BEACON_POWER_SELECT, SoundSource.PLAYERS, 1.2f, 1.25f);
        p.displayClientMessage(Component.translatable("message.xgeneration.phoenix_five.embrace_on"), true);
        sync(p, st, 0.28f);
    }

    /** 3 alone: Phoenix's Wrath (+50% Rage, spread wings skyward 8s, Continuous Laser gets 2x range & full 5s Charged Cannon damage!). */
    private static void startPhoenixWrath(ServerPlayer p, State st, long now) {
        if (now < st.nextWrath) {
            p.displayClientMessage(Component.translatable("message.xgeneration.phoenix_five.cd",
                String.format(java.util.Locale.ROOT, "%.1f", (st.nextWrath - now) / 20.0)), true);
            return;
        }
        st.wrathTicks = 20 * 8; // 8 seconds of aerial supremacy
        st.wrathTargetY = p.getY() + 5.5;
        st.nextWrath = now + CD_WRATH;

        // Immediately grant +50% Rage (may trigger Dark Phoenix Form!) and enable aerial flight!
        addRage(p, st, 50.0f);
        if (!p.getAbilities().mayfly) {
            p.getAbilities().mayfly = true;
            p.onUpdateAbilities();
            st.flightGranted = true;
        }

        ServerLevel lvl = p.serverLevel();
        p.setDeltaMovement(p.getDeltaMovement().x * 0.5, 0.95, p.getDeltaMovement().z * 0.5);
        p.hurtMarked = true;
        PhoenixFiveFx.broadcastAnim(p, "phoenix_wrath", speedMult(st), 32, true);
        PhoenixFiveFx.broadcastBeam(lvl, PhoenixFiveFx.BeamType.WRATH_ASCEND,
            p.position(), p.position().add(0, 10, 0), 1.6f, st.darkPhoenix);
        lvl.playSound(null, p.blockPosition(), SoundEvents.ENDER_DRAGON_FLAP, SoundSource.PLAYERS, 1.4f, 0.85f);
        lvl.playSound(null, p.blockPosition(), SoundEvents.BLAZE_AMBIENT, SoundSource.PLAYERS, 1.3f, 0.75f);
        p.displayClientMessage(Component.translatable("message.xgeneration.phoenix_five.wrath_on"), false);
        sync(p, st, 0.55f);
    }

    // ==================== TICK, DAMAGE & COMBAT HOOKS ====================

    private static void onPlayerTick(TickEvent.PlayerTickEvent e) {
        if (e.phase != TickEvent.Phase.END || !(e.player instanceof ServerPlayer p)) return;
        boolean hasPower = PhoenixFive.worn(p);
        State st = STATES.get(p.getUUID());

        if (!hasPower) {
            PhoenixCross.losePower(p);
            if (st != null) {
                removeReachModifier(p);
                revokeFlightIfGranted(p, st);
                STATES.remove(p.getUUID());
            }
            return;
        }
        if (st == null) st = state(p);

        ServerLevel lvl = p.serverLevel();
        long now = lvl.getGameTime();

        PhoenixCross.tickServer(p, now);
        // 1. Cosmic Fire buff & Reach attribute
        if (st.cosmicFireTicks > 0) {
            st.cosmicFireTicks--;
            applyReachModifier(p, 2.5 * rangeMult(st));
            if (st.comboCount > 0 && now > st.comboExpireTick) {
                st.comboCount = 0;
            }
        } else {
            removeReachModifier(p);
            st.comboCount = 0;
        }

        // 2. Phoenix's Embrace active 5s unbreakable skyward grab (ZERO damage!)
        if (st.embraceTicks > 0) {
            st.embraceTicks--;
            Entity rawTarget = st.embraceTargetId != null ? lvl.getEntity(st.embraceTargetId) : null;
            if (rawTarget instanceof LivingEntity target && target.isAlive()) {
                double progress = 1.0 - (st.embraceTicks / 100.0);
                double desiredY = st.embraceStartY + 7.0 * Math.min(1.0, progress * 4.5);
                double nextY = Mth.lerp(0.30, p.getY(), desiredY);
                if (Math.abs(nextY - p.getY()) > 0.04) {
                    p.teleportTo(p.getX(), nextY, p.getZ());
                }
                p.setDeltaMovement(0.0, 0.0, 0.0);
                p.fallDistance = 0f;
                p.hurtMarked = true;

                Vec3 lookH = p.getLookAngle().multiply(1, 0, 1);
                if (lookH.lengthSqr() < 1e-4) lookH = new Vec3(0, 0, 1);
                Vec3 holdPos = p.position().add(lookH.normalize().scale(1.45)).add(0, 0.2, 0);
                target.teleportTo(holdPos.x, holdPos.y, holdPos.z);
                target.setDeltaMovement(Vec3.ZERO);
                target.fallDistance = 0f;
                target.hurtMarked = true;
                if (st.embraceTicks % 4 == 0) {
                    lvl.sendParticles(st.darkPhoenix ? ParticleTypes.SOUL_FIRE_FLAME : ParticleTypes.FLAME,
                        holdPos.x, holdPos.y + 0.55, holdPos.z, 6, 0.62, 0.22, 0.62, 0.025);
                }
            } else {
                st.embraceTicks = 0;
                st.embraceTargetId = null;
            }
            if (st.embraceTicks == 0) {
                st.embraceTargetId = null;
                // The finite embrace pose expires on its own; do not cut off a newer attack pose.
            }
        }

        // 3. Phoenix's Wrath aerial state (8s)
        if (st.wrathTicks > 0) {
            st.wrathTicks--;
            p.fallDistance = 0f;
            if (st.wrathTicks > 140 && p.getY() < st.wrathTargetY) {
                p.setDeltaMovement(p.getDeltaMovement().x, 0.35, p.getDeltaMovement().z);
                p.hurtMarked = true;
            }
            if (st.wrathTicks % 4 == 0) {
                lvl.sendParticles(st.darkPhoenix ? ParticleTypes.SOUL_FIRE_FLAME : ParticleTypes.FLAME,
                    p.getX(), p.getY() + 0.32, p.getZ(), 5, 0.87, 0.15, 0.87, 0.025);
            }
        }

        // 4. Flight Management: Dark Phoenix Form OR Phoenix's Wrath grants creative-style flight!
        boolean wantFlight = st.darkPhoenix || st.wrathTicks > 0;
        if (wantFlight) {
            if (!p.getAbilities().mayfly) {
                p.getAbilities().mayfly = true;
                p.onUpdateAbilities();
                st.flightGranted = true;
            }
            if (st.wrathTicks > 0 && !p.getAbilities().flying && !p.onGround()) {
                p.getAbilities().flying = true;
                p.onUpdateAbilities();
            }
        } else {
            revokeFlightIfGranted(p, st);
        }

        // 5. Dark Phoenix Form continuous self-damage until 50% HP + flight animations!
        if (st.darkPhoenix) {
            st.darkDrainAccum++;
            if (st.darkDrainAccum >= 20) {
                st.darkDrainAccum = 0;
                float health = p.getHealth();
                float halfHp = p.getMaxHealth() * 0.5f;
                if (p.isAlive() && !p.isCreative() && !p.isSpectator() && health > halfHp) {
                    // This is a real-health cost, not combat damage. Absorption and damage immunity
                    // must not consume this tick of the cost or move the half-health floor.
                    p.setHealth(Math.max(halfHp, health - 1.0f));
                    lvl.broadcastDamageEvent(p, PhoenixFive.phoenixDamage(lvl, null));
                }
            }
            if (now % 5 == 0) {
                // Feet-height ambient flames keep nearby billboard sprites below the camera.
                lvl.sendParticles(ParticleTypes.SOUL_FIRE_FLAME, p.getX(), p.getY() + 0.27, p.getZ(), 3, 0.62, 0.12, 0.62, 0.02);
            }
            // Ambient Dark Phoenix Flight animation when flying & no active skill animation
            if (p.getAbilities().flying && st.laserMode == LaserMode.NONE && !st.holdingGentleness && st.embraceTicks <= 0 && st.wrathTicks <= 0 && now >= st.recoveryUntil) {
                String desired = p.getDeltaMovement().horizontalDistanceSqr() > 0.09 ? "dark_phoenix_fly_boost" : "dark_phoenix_fly_idle";
                if (!desired.equals(st.lastFlightAnim)) {
                    st.lastFlightAnim = desired;
                    PhoenixFiveFx.broadcastAnim(p, desired, 1.0f, -1, false);
                }
            } else if (!st.lastFlightAnim.isEmpty()) {
                st.lastFlightAnim = "";
                if (st.laserMode == LaserMode.NONE && !st.holdingGentleness && st.embraceTicks <= 0) {
                    PhoenixFiveFx.broadcastAnim(p, "", 1.0f, 0, false);
                }
            }
        } else if (!st.lastFlightAnim.isEmpty()) {
            st.lastFlightAnim = "";
        }

        // 6. Gentle out-of-combat Rage decay (only after 8 seconds idle out of combat)
        if (!st.holdingGentleness && now - st.lastCombatTick > 160 && st.rage > 0f) {
            st.rage = Math.max(0f, st.rage - 0.15f);
            if (st.darkPhoenix && st.rage < 25f) {
                exitDarkPhoenix(p, st);
            }
        }

        st.syncTick++;
        if (st.syncTick % 4 == 0) sync(p, st, 0f);
    }

    private static void onLivingHurt(LivingHurtEvent e) {
        if (e.getEntity().level().isClientSide) return;

        // A. Phoenix Cyclops TAKING damage -> vulnerability scales with Rage / +50% Dark Phoenix, adds slight Rage!
        if (e.getEntity() instanceof ServerPlayer victim && PhoenixFive.worn(victim)) {
            State st = state(victim);
            float mult = vulnMult(st);
            if (st.holdingGentleness) {
                mult *= 0.75f; // Flame Cocoon minor damage reduction!
            }
            e.setAmount(e.getAmount() * mult);
            addRage(victim, st, 4.0f);
            sync(victim, st, 0.12f);
        }

        // B. Phoenix Cyclops DEALING standard melee/non-skill damage -> boost by Rage/Dark Phoenix & add Rage on hit!
        if (e.getSource().getEntity() instanceof ServerPlayer attacker && PhoenixFive.worn(attacker) && e.getEntity() != attacker) {
            if (COMBO_STRIKE_GUARD.contains(attacker.getUUID())) return;
            if (e.getSource().is(PhoenixFive.PHOENIX_FIRE_DAMAGE)) return; // Skill damage already scaled & accounted for!
            State st = state(attacker);
            e.setAmount(e.getAmount() * damageMult(st));
            addRage(attacker, st, 2.5f);
            sync(attacker, st, 0.05f);
        }
    }

    private static void applyReachModifier(ServerPlayer p, double bonus) {
        AttributeInstance inst = p.getAttribute(ForgeMod.ENTITY_REACH.get());
        if (inst == null) return;
        AttributeModifier existing = inst.getModifier(REACH_MOD_ID);
        if (existing != null && Math.abs(existing.getAmount() - bonus) < 0.05) return;
        if (existing != null) inst.removeModifier(REACH_MOD_ID);
        inst.addTransientModifier(new AttributeModifier(REACH_MOD_ID, "phoenix_cosmic_fire_reach", bonus, AttributeModifier.Operation.ADDITION));
    }

    private static void removeReachModifier(ServerPlayer p) {
        AttributeInstance inst = p.getAttribute(ForgeMod.ENTITY_REACH.get());
        if (inst != null && inst.getModifier(REACH_MOD_ID) != null) {
            inst.removeModifier(REACH_MOD_ID);
        }
    }

    private static void revokeFlightIfGranted(ServerPlayer p, State st) {
        if (!st.flightGranted) return;
        st.flightGranted = false;
        if (!p.isCreative() && !p.isSpectator()) {
            p.getAbilities().mayfly = false;
            p.getAbilities().flying = false;
            p.onUpdateAbilities();
        }
    }

    private static boolean validTarget(ServerPlayer caster, LivingEntity c) {
        return c != caster && c.isAlive() && !c.isSpectator() && !caster.isAlliedTo(c);
    }

    private static double distanceToSegment(Vec3 pt, Vec3 a, Vec3 b) {
        Vec3 ab = b.subtract(a);
        double len2 = ab.lengthSqr();
        if (len2 < 1e-6) return pt.distanceTo(a);
        double t = Mth.clamp(pt.subtract(a).dot(ab) / len2, 0.0, 1.0);
        return pt.distanceTo(a.add(ab.scale(t)));
    }

    private static void sync(ServerPlayer p, State st, float shake) {
        long now = p.serverLevel().getGameTime();
        int embraceTargetNumId = -1;
        if (st.embraceTicks > 0 && st.embraceTargetId != null) {
            Entity ent = p.serverLevel().getEntity(st.embraceTargetId);
            if (ent != null) embraceTargetNumId = ent.getId();
        }
        float chargeRatio = st.laserMode == LaserMode.CHARGING ? Mth.clamp(st.laserTicks / 100.0f, 0f, 1f) : 0f;
        PhoenixFiveFx.broadcastStatus(
            p, st.rage, st.darkPhoenix,
            st.cosmicFireTicks, st.comboCount, st.wrathTicks,
            st.cocoonTicks, st.embraceTicks, embraceTargetNumId, chargeRatio,
            Math.max(0f, (st.nextFire - now) / 20.0f),
            Math.max(0f, (st.nextGentleness - now) / 20.0f),
            Math.max(0f, (st.nextEmbrace - now) / 20.0f),
            Math.max(0f, (st.nextWrath - now) / 20.0f),
            shake
        );
    }

    // ==================== QA / TEST HOOKS ====================

    public static float getRage(ServerPlayer p) { return state(p).rage; }
    public static boolean isDarkPhoenix(ServerPlayer p) { return state(p).darkPhoenix; }
    public static int getCosmicFireTicks(ServerPlayer p) { return state(p).cosmicFireTicks; }
    public static int getComboCount(ServerPlayer p) { return state(p).comboCount; }
    public static int getWrathTicks(ServerPlayer p) { return state(p).wrathTicks; }
    public static int getEmbraceTicks(ServerPlayer p) { return state(p).embraceTicks; }
    public static boolean isHoldingGentleness(ServerPlayer p) { return state(p).holdingGentleness; }
    public static void setRageForTest(ServerPlayer p, float rage) {
        State st = state(p);
        st.rage = Mth.clamp(rage, 0f, 100f);
        if (st.rage >= 100f && !st.darkPhoenix) enterDarkPhoenix(p, st);
        sync(p, st, 0f);
    }
    public static void triggerContinuousLaserForTest(ServerPlayer p) {
        State st = state(p);
        st.laserMode = LaserMode.CONTINUOUS;
        PhoenixFiveFx.broadcastAnim(p, "laser_continuous", speedMult(st), 18, true);
        fireContinuousPulse(p, st);
        st.laserMode = LaserMode.NONE;
    }
    public static void triggerChargedCannonForTest(ServerPlayer p, int chargeTicks) {
        State st = state(p);
        fireChargedCannon(p, st, p.serverLevel().getGameTime(), chargeTicks);
    }
    public static void triggerSuppressForTest(ServerPlayer p) {
        State st = state(p);
        PhoenixFiveFx.broadcastAnim(p, "laser_suppress", speedMult(st), 24, true);
        fireSuppressSweep(p, st, p.serverLevel().getGameTime());
    }
    public static void triggerCosmicFireForTest(ServerPlayer p) {
        activateCosmicFire(p, state(p), p.serverLevel().getGameTime());
    }
    public static void triggerComboHitForTest(ServerPlayer p, LivingEntity target) {
        State st = state(p);
        executeCosmicComboHit(p, st, target, p.serverLevel().getGameTime());
    }
    public static void triggerGentlenessStepForTest(ServerPlayer p, int ticks) {
        State st = state(p);
        long now = p.serverLevel().getGameTime();
        startPhoenixGentleness(p, st, now);
        for (int i = 0; i < ticks && st.holdingGentleness; i++) {
            tickGentlenessHeld(p, st, now + i);
        }
        finishGentleness(p, st, now + ticks);
    }
    public static void triggerEmbraceForTest(ServerPlayer p) {
        startPhoenixEmbrace(p, state(p), p.serverLevel().getGameTime());
    }
    public static void triggerWrathForTest(ServerPlayer p) {
        startPhoenixWrath(p, state(p), p.serverLevel().getGameTime());
    }
}
