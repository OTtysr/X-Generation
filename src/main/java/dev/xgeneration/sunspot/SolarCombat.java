package dev.xgeneration.sunspot;

import java.util.Map;

import dev.xgeneration.XGeneration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.Tags;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Server-side controller for Sunspot's comic-accurate physical powers:
 * - 黑体蓄势 · 怪力重拳 / 擒抱甩投 (Solar Haymaker / Grab & Throw)
 * - 陨星砸地 (Meteor Drop)
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class SolarCombat {
    private SolarCombat() {}

    static final int ACTION_NONE = 0;
    static final int ACTION_HAYMAKER_CHARGE = 1;
    static final int ACTION_HAYMAKER_PUNCH = 2;
    static final int ACTION_GRAB_HOLD = 3;
    static final int ACTION_THROW = 4;
    static final int ACTION_METEOR_LEAP = 5;
    static final int ACTION_METEOR_DIVE = 6;
    static final int ACTION_METEOR_LAND = 7;
    static final int ACTION_MINISUN_CHARGE = 8;
    static final int ACTION_MINISUN_THROW = 9;

    static final int FX_PUNCH = 1;
    static final int FX_WALL_SLAM = 2;
    static final int FX_LEAP = 3;
    static final int FX_THROW = 4;

    private static final int GRAB_HOLD_TRIGGER_TICKS = 3;
    private static final int MAX_GRAB_TICKS = 50; // 2.5s
    private static final int MAX_CHARGE_TICKS = 18; // 0.9s
    private static final int PUNCH_DURATION = 11;
    private static final int THROW_DURATION = 12; // windup 3 ticks -> explosive grab-punch impact!
    private static final int LEAP_DURATION = 8;
    private static final int MAX_DIVE_TICKS = 46;
    private static final int LAND_DURATION = 10;
    private static final int PUNCH_COOLDOWN = 16;
    private static final int THROW_COOLDOWN = 30;
    private static final int METEOR_COOLDOWN = 44;

    private static final class State {
        int action = ACTION_NONE;
        int actionTick;
        int actionDuration;
        int actionParam; // target entity ID for grab, or charge ticks
        boolean prevHaymakerHeld;
        boolean prevMeteorHeld;
        boolean pendingTapOrGrab;
        int pendingTicks;
        LivingEntity pendingTarget;
        LivingEntity grabbed;
        LivingEntity punchVictim;
        boolean punchFired;
        int punchCooldown;
        int meteorCooldown;
        long fallProofUntil = -100;
        long lastGrabBurn = -100;
        Vec3 diveTarget = Vec3.ZERO;
        double peakY;
        float storedPowerMul;
        int meteorEnergySpent;
    }

    private static final class Launched {
        final LivingEntity target;
        final UUID ownerId;
        final ServerLevel level;
        final long born;
        final long expire;
        final boolean thrown;
        final float powerMul;
        final Set<Integer> hitIds = new HashSet<>();
        double prevHorizSpeed;
        boolean impacted;

        Launched(LivingEntity target, UUID ownerId, ServerLevel level, long now, int life,
                 boolean thrown, float powerMul, double initSpeed) {
            this.target = target;
            this.ownerId = ownerId;
            this.level = level;
            this.born = now;
            this.expire = now + life;
            this.thrown = thrown;
            this.powerMul = powerMul;
            this.prevHorizSpeed = initSpeed;
            this.hitIds.add(target.getId());
        }
    }

    private static final Map<ServerPlayer, State> STATES = SunspotLifeState.newMap();
    private static final List<Launched> LAUNCHED = new ArrayList<>();

    static boolean busy(ServerPlayer p) {
        State s = STATES.get(p);
        return (s != null && s.action != ACTION_NONE) || SolarMiniSun.charging(p);
    }

    static void syncActionExternal(ServerPlayer p, int action, int duration, int param) {
        SolarFire.syncCombatAction(p, action, duration, param, Vec3.ZERO);
    }

    private static void setAction(ServerPlayer p, State s, int action, int duration, int param) {
        s.action = action;
        s.actionTick = 0;
        s.actionDuration = duration;
        s.actionParam = param;
        SolarFire.syncCombatAction(p, action, duration, param, s.diveTarget);
    }

    private static boolean grabbable(ServerPlayer p, LivingEntity e) {
        if (!SolarAim.eligible(p, e)) return false;
        if (e instanceof EnderDragon || e instanceof WitherBoss) return false;
        if (e.getType().is(Tags.EntityTypes.BOSSES)) return false;
        return e.getBbWidth() <= 2.4f && e.getBbHeight() <= 3.6f;
    }

    private static LivingEntity findGrabTarget(ServerPlayer p, double reach) {
        Vec3 eye = p.getEyePosition();
        Vec3 look = p.getLookAngle();
        AABB box = new AABB(eye, eye.add(look.scale(reach))).inflate(1.2);
        LivingEntity best = null;
        double bestScore = Double.MAX_VALUE;
        for (LivingEntity e : p.serverLevel().getEntitiesOfClass(LivingEntity.class, box, t -> grabbable(p, t))) {
            Vec3 center = e.getBoundingBox().getCenter();
            Vec3 delta = center.subtract(eye);
            double dist = delta.length();
            if (dist > reach || dist < 0.01) continue;
            double dot = delta.scale(1.0 / dist).dot(look);
            if (dot < 0.48) continue;
            if (!p.hasLineOfSight(e)) continue;
            double score = dist * (1.35 - dot);
            if (score < bestScore) {
                bestScore = score;
                best = e;
            }
        }
        return best;
    }

    private static void executeHaymaker(ServerPlayer p, State s, float chargeFrac) {
        ServerLevel level = p.serverLevel();
        long now = level.getGameTime();
        float powerMul = SolarAbsorption.power(p);
        int energyCost = Math.min(SolarFire.energy(p), Math.round(14 + 14 * chargeFrac));
        boolean empowered = energyCost >= 10;
        if (energyCost > 0) SolarFire.spendEnergy(p, energyCost);

        Vec3 look = p.getLookAngle();
        Vec3 horiz = new Vec3(look.x, 0, look.z);
        if (horiz.lengthSqr() < 1e-5) horiz = Vec3.directionFromRotation(0, p.getYRot());
        else horiz = horiz.normalize();

        // Forward athletic punch lunge.
        double lunge = 0.58 + 0.34 * chargeFrac;
        p.setDeltaMovement(p.getDeltaMovement().add(horiz.x * lunge, p.onGround() ? 0.08 : 0.03, horiz.z * lunge));
        p.hurtMarked = true;

        // Impact sweep cone in front of Sunspot's right shoulder.
        Vec3 eye = p.getEyePosition();
        double reach = 3.8 + 0.8 * chargeFrac;
        Vec3 hitCenter = eye.add(look.scale(1.9));
        AABB box = new AABB(eye, eye.add(look.scale(reach))).inflate(1.35);
        DamageSource source = SolarFire.damageSource(p);

        float dmg = (empowered ? 9.5f : 5.5f) * (1f + 0.85f * chargeFrac) * (1f + powerMul);
        double kbHoriz = (1.35 + 0.85 * chargeFrac) * (empowered ? 1.0 : 0.65);
        double kbUp = 0.32 + 0.22 * chargeFrac;

        // Punching near your own flying Mini-Sun spikes it forward into a crowd!
        boolean hitAny = SolarMiniSun.tryPunchSpike(p);
        boolean hitAnyEntity = false;
        for (LivingEntity target : level.getEntitiesOfClass(LivingEntity.class, box, e -> SolarAim.eligible(p, e))) {
            Vec3 delta = target.getBoundingBox().getCenter().subtract(eye);
            double dist = delta.length();
            if (dist > reach + 0.65) continue;
            if (dist > 0.05 && delta.scale(1.0 / dist).dot(look) < 0.38) continue;
            if (!p.hasLineOfSight(target)) continue;

            target.hurt(source, dmg);
            target.setSecondsOnFire(chargeFrac > 0.4f ? 3 : 2);
            target.setDeltaMovement(horiz.x * kbHoriz, kbUp, horiz.z * kbHoriz);
            target.hurtMarked = true;
            hitAnyEntity = true;

            LAUNCHED.add(new Launched(target, p.getUUID(), level, now, 24, false, powerMul, kbHoriz));
        }
        hitAny = hitAny || hitAnyEntity;

        // Dramatic punch FX + sound.
        SolarFire.syncCombatFx(p, FX_PUNCH, hitCenter, look, 0.7f + 0.8f * chargeFrac + (hitAny ? 0.3f : 0f));
        level.playSound(null, p.blockPosition(), SoundEvents.PLAYER_ATTACK_STRONG,
                SoundSource.PLAYERS, 0.9f, 0.65f - 0.15f * chargeFrac);
        if (hitAny || chargeFrac > 0.35f) {
            level.playSound(null, p.blockPosition(), SoundEvents.GENERIC_EXPLODE,
                    SoundSource.PLAYERS, 0.45f + 0.4f * chargeFrac, 1.35f - 0.25f * chargeFrac);
        }

        s.punchCooldown = PUNCH_COOLDOWN;
        setAction(p, s, ACTION_HAYMAKER_PUNCH, PUNCH_DURATION, Math.round(chargeFrac * 100));
    }

    private static void startGrabPunch(ServerPlayer p, State s) {
        LivingEntity victim = s.grabbed;
        s.grabbed = null;
        if (victim == null || !victim.isAlive() || victim.isRemoved()) {
            setAction(p, s, ACTION_NONE, 0, 0);
            return;
        }
        // Keep victim locked in front of Sunspot's left hand for the brief 3-tick windup before the right fist connects!
        s.punchVictim = victim;
        s.punchFired = false;
        s.punchCooldown = THROW_COOLDOWN;
        setAction(p, s, ACTION_THROW, THROW_DURATION, victim.getId());
    }

    private static void fireGrabPunchImpact(ServerPlayer p, State s) {
        s.punchFired = true;
        LivingEntity victim = s.punchVictim;
        s.punchVictim = null;
        if (victim == null || !victim.isAlive() || victim.isRemoved()) return;

        ServerLevel level = p.serverLevel();
        long now = level.getGameTime();
        float powerMul = SolarAbsorption.power(p);
        SolarFire.spendEnergy(p, Math.min(SolarFire.energy(p), 16));

        Vec3 look = p.getLookAngle().normalize();
        double speed = 2.25 + 0.45 * Math.min(2f, powerMul);
        double upAdd = look.y > -0.25 ? 0.30 : 0.0;
        Vec3 launch = new Vec3(look.x * speed, look.y * speed + upAdd, look.z * speed);

        victim.setNoGravity(false);
        victim.hurt(SolarFire.damageSource(p), 14.0f * (1f + powerMul));
        victim.setSecondsOnFire(3);
        victim.setDeltaMovement(launch);
        victim.hurtMarked = true;

        double horizSpd = Math.hypot(launch.x, launch.z);
        LAUNCHED.add(new Launched(victim, p.getUUID(), level, now, 32, true, powerMul, horizSpd));

        SolarFire.syncCombatFx(p, FX_PUNCH, victim.getBoundingBox().getCenter(), look, 1.45f);
        level.playSound(null, p.blockPosition(), SoundEvents.PLAYER_ATTACK_STRONG,
                SoundSource.PLAYERS, 1.1f, 0.58f);
        level.playSound(null, p.blockPosition(), SoundEvents.GENERIC_EXPLODE,
                SoundSource.PLAYERS, 0.9f, 1.05f);
        level.playSound(null, p.blockPosition(), SoundEvents.ANVIL_LAND,
                SoundSource.PLAYERS, 0.45f, 0.72f);
    }

    private static void positionAtLeftHand(ServerPlayer p, LivingEntity victim, float pullIn) {
        Vec3 look = p.getLookAngle();
        Vec3 holdDir = new Vec3(look.x, Mth.clamp(look.y, -0.35, 0.72), look.z).normalize();
        Vec3 right = SolarAim.screenRight(p.getYRot());
        // Exact left shoulder pivot (-0.31m lateral, -0.22m below eyes) + extended left arm length (0.64m) + chest surface offset!
        Vec3 shoulder = p.getEyePosition().add(0, -0.22, 0).add(right.scale(-0.31 * (1f - pullIn * 0.5f)));
        double dist = 0.64 + Math.max(0.18, victim.getBbWidth() * 0.42) - pullIn * 0.16;
        Vec3 desired = shoulder.add(holdDir.scale(dist));
        BlockHitResult wall = p.serverLevel().clip(new ClipContext(shoulder, desired,
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        if (wall.getType() == HitResult.Type.BLOCK) {
            desired = wall.getLocation().subtract(holdDir.scale(Math.max(0.28, victim.getBbWidth() * 0.45)));
        }
        // Align victim's upper chest/collar directly with Sunspot's left hand and face them toward Sunspot.
        victim.setPos(desired.x, desired.y - victim.getBbHeight() * 0.68, desired.z);
        float faceYaw = p.getYRot() + 180f;
        victim.setYRot(faceYaw);
        victim.setYBodyRot(faceYaw);
        victim.setYHeadRot(faceYaw);
        victim.setDeltaMovement(Vec3.ZERO);
        victim.fallDistance = 0;
        victim.hurtMarked = true;
    }

    private static void releaseGrabSafe(State s) {
        if (s.grabbed != null) {
            if (s.grabbed.isAlive()) s.grabbed.setNoGravity(false);
            s.grabbed = null;
        }
        if (s.punchVictim != null) {
            if (s.punchVictim.isAlive()) s.punchVictim.setNoGravity(false);
            s.punchVictim = null;
        }
        s.punchFired = false;
    }

    private static Vec3 computeDiveTarget(ServerPlayer p) {
        ServerLevel level = p.serverLevel();
        Vec3 eye = p.getEyePosition();
        Vec3 look = p.getLookAngle();
        BlockHitResult hit = level.clip(new ClipContext(eye, eye.add(look.scale(48.0)),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        if (hit.getType() == HitResult.Type.BLOCK && hit.getLocation().y <= p.getY() + 1.5) {
            return hit.getLocation();
        }
        // Fallback: project forward and scan straight down to solid ground.
        Vec3 horiz = new Vec3(look.x, 0, look.z);
        if (horiz.lengthSqr() < 1e-4) horiz = Vec3.directionFromRotation(0, p.getYRot());
        else horiz = horiz.normalize();
        double fwd = look.y < -0.25 ? 8.0 : 16.0;
        Vec3 columnTop = new Vec3(p.getX() + horiz.x * fwd, p.getY() + 2.0, p.getZ() + horiz.z * fwd);
        BlockHitResult down = level.clip(new ClipContext(columnTop, columnTop.add(0, -64.0, 0),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        return down.getType() == HitResult.Type.BLOCK ? down.getLocation() : p.position().add(horiz.scale(fwd)).add(0, -12, 0);
    }

    private static double heightAboveGround(ServerPlayer p) {
        Vec3 pos = p.position();
        BlockHitResult hit = p.serverLevel().clip(new ClipContext(pos, pos.add(0, -8.0, 0),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        return hit.getType() == HitResult.Type.BLOCK ? pos.y - hit.getLocation().y : 8.0;
    }

    private static void startMeteorDrop(ServerPlayer p, State s) {
        ServerLevel level = p.serverLevel();
        int energy = SolarFire.energy(p);
        if (energy < 15) return;
        int spent = Math.min(energy, 30);
        SolarFire.spendEnergy(p, spent);
        s.meteorEnergySpent = spent;
        s.storedPowerMul = SolarAbsorption.power(p);
        s.fallProofUntil = level.getGameTime() + 75;
        s.diveTarget = computeDiveTarget(p);
        s.peakY = p.getY();

        if (!p.onGround() && heightAboveGround(p) >= 2.2) {
            beginDive(p, s);
        } else {
            // Explosive leap from the ground first.
            Vec3 look = p.getLookAngle();
            Vec3 horiz = new Vec3(look.x, 0, look.z);
            if (horiz.lengthSqr() < 1e-4) horiz = Vec3.directionFromRotation(0, p.getYRot());
            else horiz = horiz.normalize();
            p.setDeltaMovement(horiz.x * 0.32, 1.38, horiz.z * 0.32);
            p.hurtMarked = true;
            p.setOnGround(false);
            SolarFire.syncCombatFx(p, FX_LEAP, p.position().add(0, 0.1, 0), new Vec3(0, 1, 0), 1.0f);
            level.playSound(null, p.blockPosition(), SoundEvents.FIRECHARGE_USE,
                    SoundSource.PLAYERS, 0.9f, 0.65f);
            setAction(p, s, ACTION_METEOR_LEAP, LEAP_DURATION, 0);
        }
    }

    private static void beginDive(ServerPlayer p, State s) {
        if (p.getAbilities().flying) {
            p.getAbilities().flying = false;
            p.onUpdateAbilities();
        }
        s.diveTarget = computeDiveTarget(p);
        s.peakY = Math.max(s.peakY, p.getY());
        p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.ELYTRA_FLYING,
                SoundSource.PLAYERS, 0.65f, 0.5f);
        setAction(p, s, ACTION_METEOR_DIVE, MAX_DIVE_TICKS, 0);
    }

    private static void detonateMeteor(ServerPlayer p, State s) {
        ServerLevel level = p.serverLevel();
        Vec3 impact = p.position();
        float dropHeight = Mth.clamp((float) (s.peakY - impact.y), 4f, 30f);
        float energyScale = s.meteorEnergySpent / 30f;
        float radius = (4.8f + Math.min(3.2f, dropHeight * 0.14f)) * (0.85f + 0.15f * energyScale);
        float baseDmg = (8.0f + Math.min(18.0f, dropHeight * 0.65f)) * (0.8f + 0.2f * energyScale) * (1f + s.storedPowerMul);
        DamageSource source = SolarFire.damageSource(p);

        AABB area = new AABB(impact, impact).inflate(radius, 3.5, radius);
        for (LivingEntity target : level.getEntitiesOfClass(LivingEntity.class, area, e -> SolarAim.eligible(p, e))) {
            double dist = target.position().distanceTo(impact);
            if (dist > radius) continue;
            float falloff = 1f - 0.6f * (float) (dist / radius);
            float coreBonus = dist <= 2.6 ? 1.25f : 1.0f;
            target.hurt(source, baseDmg * falloff * coreBonus);
            target.setSecondsOnFire(3);

            Vec3 push = target.position().subtract(impact);
            Vec3 horiz = new Vec3(push.x, 0, push.z);
            if (horiz.lengthSqr() < 1e-4) horiz = new Vec3(1, 0, 0);
            else horiz = horiz.normalize();
            double kb = (0.75 + 0.55 * falloff);
            target.setDeltaMovement(horiz.x * kb, 0.52 + 0.34 * falloff, horiz.z * kb);
            target.hurtMarked = true;
        }

        // Dramatic visual crater wave + explosion particles (non-destructive to terrain!).
        SolarFire.syncMeteorWave(p, impact, radius, dropHeight);
        level.sendParticles(ParticleTypes.EXPLOSION_EMITTER, impact.x, impact.y + 0.4, impact.z, 1, 0, 0, 0, 0);
        level.sendParticles(ParticleTypes.FLAME, impact.x, impact.y + 0.3, impact.z, 45, radius * 0.35, 0.3, radius * 0.35, 0.16);
        level.playSound(null, p.blockPosition(), SoundEvents.GENERIC_EXPLODE,
                SoundSource.PLAYERS, 1.5f, 0.72f);
        level.playSound(null, p.blockPosition(), SoundEvents.ANVIL_LAND,
                SoundSource.PLAYERS, 0.65f, 0.52f);

        p.fallDistance = 0;
        p.setDeltaMovement(0, 0, 0);
        p.hurtMarked = true;
        s.fallProofUntil = level.getGameTime() + 16;
        s.meteorCooldown = METEOR_COOLDOWN;
        setAction(p, s, ACTION_METEOR_LAND, LAND_DURATION, Math.round(radius * 10));
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void preventMeteorFallDamage(LivingAttackEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p)) return;
        if (!event.getSource().is(DamageTypeTags.IS_FALL)) return;
        State s = STATES.get(p);
        if (s != null && p.serverLevel().getGameTime() <= s.fallProofUntil) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void playerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer p)) return;
        ServerLevel level = p.serverLevel();
        long now = level.getGameTime();
        State s = STATES.get(p);
        boolean powered = SolarFlight.powered(p);
        boolean hayHeld = powered && SolarFire.holdingHaymaker(p);
        boolean canMeteor = powered && SolarFire.mastered(p);
        boolean metHeld = canMeteor && SolarFire.holdingMeteor(p);

        if (s == null && !hayHeld && !metHeld) return;
        if (s == null) {
            s = new State();
            STATES.put(p, s);
        }

        if (!p.isAlive() || p.isSpectator() || !powered) {
            releaseGrabSafe(s);
            if (s.action != ACTION_NONE) setAction(p, s, ACTION_NONE, 0, 0);
            s.pendingTapOrGrab = false;
            s.prevHaymakerHeld = hayHeld;
            s.prevMeteorHeld = metHeld;
            return;
        }

        if (!canMeteor && (s.action == ACTION_METEOR_LEAP || s.action == ACTION_METEOR_DIVE || s.action == ACTION_METEOR_LAND)) {
            // Losing mastery during a wind-up is a cancel, never an impact.
            s.meteorEnergySpent = 0;
            setAction(p, s, ACTION_NONE, 0, 0);
        }
        if (s.punchCooldown > 0) s.punchCooldown--;
        if (s.meteorCooldown > 0) s.meteorCooldown--;

        boolean hayEdge = hayHeld && !s.prevHaymakerHeld;
        boolean hayReleased = !hayHeld && s.prevHaymakerHeld;
        boolean metEdge = metHeld && !s.prevMeteorHeld;
        s.prevHaymakerHeld = hayHeld;
        s.prevMeteorHeld = metHeld;

        // 1. Initiate Meteor Drop on fresh key press.
        if (metEdge && s.action == ACTION_NONE && s.meteorCooldown <= 0
                && !SolarAbsorption.absorbing(p) && !SolarMiniSun.charging(p)) {
            startMeteorDrop(p, s);
        }

        // 2. Initiate Haymaker / Grab on fresh key press.
        if (hayEdge && s.action == ACTION_NONE && s.punchCooldown <= 0
                && !SolarAbsorption.absorbing(p) && !SolarMiniSun.charging(p)
                && SolarFire.availableHands(p) != 0) {
            LivingEntity target = findGrabTarget(p, 4.6);
            if (target != null) {
                s.pendingTapOrGrab = true;
                s.pendingTicks = 0;
                s.pendingTarget = target;
            } else {
                setAction(p, s, ACTION_HAYMAKER_CHARGE, MAX_CHARGE_TICKS, 0);
            }
        }

        // Resolve tap (instant Haymaker) vs hold (Grab) when an enemy was in front.
        if (s.pendingTapOrGrab) {
            s.pendingTicks++;
            if (hayReleased) {
                s.pendingTapOrGrab = false;
                s.pendingTarget = null;
                executeHaymaker(p, s, 0.0f);
            } else if (s.pendingTicks >= GRAB_HOLD_TRIGGER_TICKS) {
                s.pendingTapOrGrab = false;
                LivingEntity target = s.pendingTarget;
                s.pendingTarget = null;
                if (target != null && target.isAlive() && grabbable(p, target) && p.distanceTo(target) <= 4.6) {
                    s.grabbed = target;
                    s.lastGrabBurn = now;
                    SolarFire.spendEnergy(p, Math.min(SolarFire.energy(p), 12));
                    target.setNoGravity(true);
                    level.playSound(null, target.blockPosition(), SoundEvents.IRON_GOLEM_ATTACK,
                            SoundSource.PLAYERS, 0.7f, 1.15f);
                    setAction(p, s, ACTION_GRAB_HOLD, MAX_GRAB_TICKS, target.getId());
                } else {
                    setAction(p, s, ACTION_HAYMAKER_CHARGE, MAX_CHARGE_TICKS, 0);
                }
            }
        }

        // 3. Advance active action state machine.
        if (s.action != ACTION_NONE) {
            s.actionTick++;
            switch (s.action) {
                case ACTION_HAYMAKER_CHARGE -> {
                    if (hayReleased) {
                        float chargeFrac = Mth.clamp((float) s.actionTick / MAX_CHARGE_TICKS, 0f, 1f);
                        executeHaymaker(p, s, chargeFrac);
                    } else if (s.actionTick >= MAX_CHARGE_TICKS) {
                        // Hold briefly at peak, or auto-release after +6 ticks for punchy feel.
                        if (s.actionTick >= MAX_CHARGE_TICKS + 12) executeHaymaker(p, s, 1.0f);
                    }
                }
                case ACTION_HAYMAKER_PUNCH, ACTION_METEOR_LAND -> {
                    if (s.actionTick >= s.actionDuration) setAction(p, s, ACTION_NONE, 0, 0);
                }
                case ACTION_THROW -> {
                    // Keep victim gripped by the left hand pulling slightly inward during the 3-tick windup!
                    if (!s.punchFired && s.punchVictim != null && s.punchVictim.isAlive()) {
                        positionAtLeftHand(p, s.punchVictim, 0.14f * (s.actionTick / 3f));
                    }
                    if (!s.punchFired && s.actionTick >= 3) {
                        fireGrabPunchImpact(p, s);
                    }
                    if (s.actionTick >= s.actionDuration) setAction(p, s, ACTION_NONE, 0, 0);
                }
                case ACTION_GRAB_HOLD -> {
                    LivingEntity victim = s.grabbed;
                    if (victim == null || !victim.isAlive() || victim.isRemoved() || p.distanceTo(victim) > 7.5) {
                        releaseGrabSafe(s);
                        setAction(p, s, ACTION_NONE, 0, 0);
                    } else if (hayReleased || s.actionTick >= MAX_GRAB_TICKS) {
                        startGrabPunch(p, s);
                    } else {
                        // Lock victim directly onto Sunspot's extended LEFT hand face-to-face!
                        positionAtLeftHand(p, victim, 0.0f);
                        victim.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 10, 3, false, false));
                        if (now - s.lastGrabBurn >= 12) {
                            s.lastGrabBurn = now;
                            victim.hurt(SolarFire.damageSource(p), 1.5f);
                            victim.setSecondsOnFire(1);
                        }
                    }
                }
                case ACTION_METEOR_LEAP -> {
                    s.peakY = Math.max(s.peakY, p.getY());
                    p.fallDistance = 0;
                    if (s.actionTick >= LEAP_DURATION || (s.actionTick >= 4 && p.getDeltaMovement().y <= 0.12)) {
                        beginDive(p, s);
                    }
                }
                case ACTION_METEOR_DIVE -> {
                    s.peakY = Math.max(s.peakY, p.getY());
                    p.fallDistance = 0;
                    if (p.getAbilities().flying) {
                        p.getAbilities().flying = false;
                        p.onUpdateAbilities();
                    }
                    Vec3 to = s.diveTarget.subtract(p.position());
                    double dist = to.length();
                    if (p.onGround() || p.verticalCollision || p.horizontalCollision
                            || dist <= 1.75 || s.actionTick >= MAX_DIVE_TICKS) {
                        detonateMeteor(p, s);
                    } else {
                        double speed = Math.min(2.45, 1.55 + s.actionTick * 0.085);
                        Vec3 vel = to.scale(speed / Math.max(0.001, dist));
                        p.setDeltaMovement(vel);
                        p.hurtMarked = true;
                    }
                }
            }
        }
    }

    @SubscribeEvent
    public static void serverTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || LAUNCHED.isEmpty()) return;
        var server = event.getServer();

        Iterator<Launched> it = LAUNCHED.iterator();
        while (it.hasNext()) {
            Launched l = it.next();
            long now = l.level.getGameTime();
            LivingEntity target = l.target;
            if (!target.isAlive() || target.isRemoved() || now >= l.expire || l.impacted) {
                it.remove();
                continue;
            }
            ServerPlayer owner = server.getPlayerList().getPlayer(l.ownerId);
            if (owner == null) {
                it.remove();
                continue;
            }
            long age = now - l.born;
            Vec3 vel = target.getDeltaMovement();
            double horizSpeed = Math.hypot(vel.x, vel.z);

            // Bowling collision into other enemies along the path.
            if (age >= 1) {
                AABB hitBox = target.getBoundingBox().inflate(0.55);
                for (LivingEntity other : l.level.getEntitiesOfClass(LivingEntity.class, hitBox,
                        e -> !l.hitIds.contains(e.getId()) && SolarAim.eligible(owner, e))) {
                    l.hitIds.add(other.getId());
                    DamageSource src = SolarFire.damageSource(owner);
                    other.hurt(src, (l.thrown ? 7.0f : 5.0f) * (1f + l.powerMul));
                    other.setSecondsOnFire(2);
                    Vec3 away = other.position().subtract(target.position());
                    Vec3 push = new Vec3(away.x, 0, away.z);
                    if (push.lengthSqr() < 1e-4) push = vel;
                    double plen = Math.max(0.01, push.length());
                    other.push(push.x / plen * 0.75, 0.32, push.z / plen * 0.75);
                    other.hurtMarked = true;
                    if (l.thrown) {
                        SolarFire.syncCombatFx(owner, FX_WALL_SLAM, other.getBoundingBox().getCenter(), Vec3.ZERO, 0.8f);
                    }
                    l.level.playSound(null, other.blockPosition(), SoundEvents.PLAYER_ATTACK_KNOCKBACK,
                            SoundSource.PLAYERS, 0.75f, 0.85f);
                }
            }

            // Wall-slam / ground-slam detonation.
            boolean suddenStop = age >= 2 && l.prevHorizSpeed > 0.52 && horizSpeed < l.prevHorizSpeed * 0.42;
            boolean hitGround = age >= 3 && l.thrown && target.onGround();
            if (age >= 2 && (target.horizontalCollision || suddenStop || hitGround)) {
                l.impacted = true;
                Vec3 center = target.getBoundingBox().getCenter();
                DamageSource src = SolarFire.damageSource(owner);
                float slamDmg = (l.thrown ? 8.5f : 5.5f) * (1f + l.powerMul);
                target.hurt(src, slamDmg);
                target.setSecondsOnFire(l.thrown ? 3 : 2);

                double splashRadius = l.thrown ? 3.5 : 2.1;
                for (LivingEntity near : l.level.getEntitiesOfClass(LivingEntity.class,
                        target.getBoundingBox().inflate(splashRadius),
                        e -> e != target && SolarAim.eligible(owner, e))) {
                    if (near.position().distanceTo(center) > splashRadius) continue;
                    near.hurt(src, (l.thrown ? 5.0f : 3.0f) * (1f + l.powerMul));
                    Vec3 out = near.position().subtract(center);
                    double olen = Math.max(0.01, out.horizontalDistance());
                    near.push(out.x / olen * 0.65, 0.28, out.z / olen * 0.65);
                    near.hurtMarked = true;
                }

                SolarFire.syncCombatFx(owner, FX_WALL_SLAM, center, vel.normalize(), l.thrown ? 1.25f : 0.85f);
                l.level.playSound(null, target.blockPosition(), SoundEvents.GENERIC_EXPLODE,
                        SoundSource.PLAYERS, l.thrown ? 0.9f : 0.55f, l.thrown ? 0.9f : 1.2f);
                it.remove();
            } else {
                l.prevHorizSpeed = horizSpeed;
            }
        }
    }

    // Respawn may replace the player before an END tick processes death.
    @SubscribeEvent
    public static void clonePlayer(PlayerEvent.Clone event) {
        if (event.isWasDeath() && event.getOriginal() instanceof ServerPlayer original) {
            State s = STATES.remove(original);
            if (s != null) releaseGrabSafe(s);
        }
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) {
            State s = STATES.remove(p);
            if (s != null) releaseGrabSafe(s);
            LAUNCHED.removeIf(l -> l.ownerId.equals(p.getUUID()));
        }
    }

    @SubscribeEvent
    public static void dimChange(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) {
            State s = STATES.remove(p);
            if (s != null) releaseGrabSafe(s);
        }
    }
}
