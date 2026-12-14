package dev.xgeneration.scarletwitch;

import dev.xgeneration.XGeneration;
import dev.xgeneration.sentinel.HeavySentinel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityTeleportEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingFallEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.threetag.palladium.power.IPowerHolder;
import net.threetag.palladium.power.ability.Ability;
import net.threetag.palladium.power.ability.AbilityInstance;
import net.threetag.palladium.util.property.IntegerProperty;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * 6-slot Flagship Omega-level Chaos Magic implementation for Scarlet Witch (Wanda Maximoff):
 *   0: Hex Barrage (hold for alternating rapid homing Chaos Bolts; every 3rd shot fires a piercing Double-Helix Beam; applies Chaos Mark +25% dmg)
 *   1: Telekinetic Hex Crush (grab up to 5 enemies mid-air -> press to slam into aim, or sneak+press for "What mouth?" armor-piercing Reality Crush)
 *   2: Scarlet Levitation (toggle anti-gravity hover & boosted flight w/ 3D floor rune circle & passive projectile deflection)
 *   3: Runic Ward (tap to hijack & reflect hostile projectiles + cleanse; hold to raise 3D Hex Shield blocking frontal damage and blasting it back)
 *   4: Reality Erasure (tear open a 3D black-crimson Reality Rift pulling & suppressing foes, executing Marked or <35% HP targets)
 *   5: The Hex · Chaos Ascension (18s Chaos Form + 22-block 3D Crimson Hex Dome: -45% CD, +35% dmg, enemy confusion/corrosion, press again for "No More..." Finale!)
 */
public final class ScarletWitchAbility extends Ability {
    public static final float HEX_RADIUS = 22.0f;

    private static final DeferredRegister<Ability> REG =
        DeferredRegister.create(Ability.REGISTRY.getRegistryKey(), XGeneration.ID);
    private static final IntegerProperty SLOT =
        (IntegerProperty) new IntegerProperty("slot").configurable("Scarlet Witch skill slot");

    private static final DustParticleOptions SCARLET_CORE = new DustParticleOptions(new Vector3f(1.0f, 0.12f, 0.28f), 1.35f);
    private static final DustParticleOptions DARK_CHAOS = new DustParticleOptions(new Vector3f(0.58f, 0.02f, 0.14f), 1.45f);
    private static final DustParticleOptions HEX_GOLD = new DustParticleOptions(new Vector3f(1.0f, 0.56f, 0.68f), 1.15f);

    private static final Map<ServerPlayer, State> STATES = new WeakHashMap<>();
    private static final Map<UUID, Long> CHAOS_MARKS = new java.util.HashMap<>();
    private static final Map<UUID, Long> RIFT_LOCKED = new java.util.HashMap<>();

    private static final class ActiveRift {
        final Vec3 center;
        int ticksLeft;
        ActiveRift(Vec3 center, int ticksLeft) {
            this.center = center;
            this.ticksLeft = ticksLeft;
        }
    }

    private static final class State {
        boolean flightEnabled;
        boolean barrageHeld;
        int barrageTimer;
        int barrageShotCount;

        final List<UUID> heldTargets = new ArrayList<>();
        int heldTicks;

        boolean shieldActive;
        int shieldHeldTicks;
        float shieldAbsorbed;

        int riftGatherTicks;
        Vec3 pendingRiftPos;
        ActiveRift activeRift;

        int hexTicks;
        Vec3 hexCenter;

        int castingTicks;
        int syncTick;

        long nextBolt;
        long nextCrush;
        long nextWard;
        long nextRift;
        long nextHex;

        long lastActionTick = Long.MIN_VALUE;
        int lastActionSlot = -1;
    }

    public ScarletWitchAbility() {
        withProperty(SLOT, 0);
    }

    public static void init(IEventBus modBus) {
        REG.register("scarlet_witch_power", ScarletWitchAbility::new);
        REG.register(modBus);
        ScarletWitchFx.register();
        var forge = MinecraftForge.EVENT_BUS;
        forge.addListener(ScarletWitchAbility::onPlayerTick);
        forge.addListener(ScarletWitchAbility::onLivingFall);
        forge.addListener(ScarletWitchAbility::onLivingHurt);
        forge.addListener(ScarletWitchAbility::onTeleport);
        forge.addListener(ScarletWitchAbility::onLogout);
        forge.addListener(ScarletWitchAbility::onChangedDim);
        forge.addListener(ScarletWitchAbility::onDeath);
        forge.addListener(ScarletWitchAbility::onServerStopping);
    }

    private static State state(ServerPlayer p) {
        return STATES.computeIfAbsent(p, k -> new State());
    }

    public static boolean isFlightEnabled(ServerPlayer p) {
        State st = STATES.get(p);
        return st != null && (st.flightEnabled || st.hexTicks > 0);
    }

    public static boolean isInChaosForm(ServerPlayer p) {
        State st = STATES.get(p);
        return st != null && st.hexTicks > 0;
    }

    public static boolean isChaosMarked(LivingEntity target, long now) {
        Long until = CHAOS_MARKS.get(target.getUUID());
        return until != null && now < until;
    }

    public static int heldCount(ServerPlayer p) {
        State st = STATES.get(p);
        return st == null ? 0 : st.heldTargets.size();
    }

    public static void triggerSkillForTest(ServerPlayer p, int slot, boolean sneak) {
        State st = state(p);
        long now = p.serverLevel().getGameTime();
        switch (slot) {
            case 0 -> fireBarrageShot(p, st, now);
            case 1 -> handleTelekineticCrush(p, st, now, sneak);
            case 2 -> setFlight(p, st, !st.flightEnabled);
            case 3 -> triggerRunicWardPulse(p, st, now);
            case 4 -> startRealityErasure(p, st, now);
            case 5 -> toggleTheHex(p, st, now);
        }
    }

    private static int cd(State st, int baseTicks) {
        return st.hexTicks > 0 ? Math.max(4, Math.round(baseTicks * 0.55f)) : baseTicks;
    }

    private static float dmgScale(State st, LivingEntity target, long now) {
        float mult = st.hexTicks > 0 ? 1.35f : 1.0f;
        if (target != null && isChaosMarked(target, now)) mult *= 1.25f;
        return mult;
    }

    private static void markTarget(LivingEntity target, long now) {
        CHAOS_MARKS.put(target.getUUID(), now + 200); // 10s Chaos Mark
    }

    // ==================== PALLADIUM LIFECYCLE ====================
    @Override
    public void firstTick(LivingEntity entity, AbilityInstance entry, IPowerHolder holder, boolean enabled) {
        if (!enabled || !(entity instanceof ServerPlayer p)) return;
        int slot = entry.getProperty(SLOT);
        State st = state(p);
        long now = p.serverLevel().getGameTime();

        if (slot == 0) {
            st.barrageHeld = true;
            st.barrageTimer = 0;
            fireBarrageShot(p, st, now);
            return;
        }
        if (slot == 2) {
            setFlight(p, st, true);
            return;
        }
        if (slot == 3) {
            st.shieldActive = true;
            st.shieldHeldTicks = 0;
            st.shieldAbsorbed = 0f;
            triggerRunicWardPulse(p, st, now);
            return;
        }

        if (st.lastActionTick == now && st.lastActionSlot == slot) return;
        st.lastActionTick = now;
        st.lastActionSlot = slot;

        switch (slot) {
            case 1 -> handleTelekineticCrush(p, st, now, p.isShiftKeyDown());
            case 4 -> startRealityErasure(p, st, now);
            case 5 -> toggleTheHex(p, st, now);
        }
    }

    @Override
    public void tick(LivingEntity entity, AbilityInstance entry, IPowerHolder holder, boolean enabled) {
        if (!(entity instanceof ServerPlayer p) || !enabled) return;
        int slot = entry.getProperty(SLOT);
        State st = state(p);
        long now = p.serverLevel().getGameTime();

        if (slot == 0 && st.barrageHeld) {
            int interval = st.hexTicks > 0 ? 4 : 6;
            if (++st.barrageTimer >= interval) {
                st.barrageTimer = 0;
                fireBarrageShot(p, st, now);
            }
        } else if (slot == 2 && !st.flightEnabled) {
            setFlight(p, st, true);
        } else if (slot == 3 && st.shieldActive) {
            st.shieldHeldTicks++;
            st.castingTicks = Math.max(st.castingTicks, 8);
            if (st.shieldHeldTicks % 10 == 1) {
                ScarletWitchFx.broadcastPose(p, ScarletWitchFx.Pose.WARD_HOLD, 12);
            }
        }
    }

    @Override
    public void lastTick(LivingEntity entity, AbilityInstance entry, IPowerHolder holder, boolean enabled) {
        if (!(entity instanceof ServerPlayer p)) return;
        int slot = entry.getProperty(SLOT);
        State st = STATES.get(p);
        if (st == null) return;

        if (slot == 0) {
            st.barrageHeld = false;
            st.barrageTimer = 0;
        } else if (slot == 2) {
            setFlight(p, st, false);
        } else if (slot == 3 && st.shieldActive) {
            boolean shouldBlast = st.shieldHeldTicks >= 6;
            float absorbed = st.shieldAbsorbed;
            st.shieldActive = false;
            st.shieldHeldTicks = 0;
            st.shieldAbsorbed = 0f;
            if (shouldBlast) {
                releaseWardBlast(p, st, p.serverLevel().getGameTime(), absorbed);
            }
            sync(p, st, 0f);
        }
    }

    // ==================== SLOT 0: HEX BARRAGE · CHAOS BOLTS & DOUBLE-HELIX BEAM ====================
    private static void fireBarrageShot(ServerPlayer p, State st, long now) {
        if (now < st.nextBolt) return;
        ServerLevel lvl = p.serverLevel();
        st.nextBolt = now + (st.hexTicks > 0 ? 3 : 5);
        st.barrageShotCount++;
        st.castingTicks = Math.max(st.castingTicks, 24);

        boolean spiral = (st.barrageShotCount % 3 == 0);
        boolean leftHand = (st.barrageShotCount % 2 == 0);
        Vec3 dir = p.getLookAngle().normalize();
        Vec3 right = dir.cross(new Vec3(0, 1, 0));
        right = right.lengthSqr() < 1e-4 ? new Vec3(1, 0, 0) : right.normalize();
        Vec3 origin = p.getEyePosition().add(0, -0.22, 0).add(dir.scale(0.65))
            .add(right.scale(spiral ? 0.0 : (leftHand ? -0.35 : 0.35)));

        if (spiral) {
            // Piercing Crimson Double-Helix Beam!
            double maxRange = 34.0;
            Vec3 end = origin.add(dir.scale(maxRange));
            HitResult hit = lvl.clip(new ClipContext(origin, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
            double reach = hit.getType() == HitResult.Type.MISS ? maxRange : Math.max(1.5, hit.getLocation().distanceTo(origin));
            Vec3 tip = origin.add(dir.scale(reach));

            ScarletWitchFx.broadcastVfx(lvl, ScarletWitchFx.VfxKind.SPIRAL_BEAM, p.getId(), origin, tip, 0.52f, 14);
            ScarletWitchFx.broadcastPose(p, ScarletWitchFx.Pose.SPIRAL_BEAM, 12);
            lvl.playSound(null, p.blockPosition(), SoundEvents.BEACON_POWER_SELECT, SoundSource.PLAYERS, 0.9f, 1.45f);
            lvl.playSound(null, p.blockPosition(), SoundEvents.BLAZE_SHOOT, SoundSource.PLAYERS, 0.7f, 0.75f);

            DamageSource src = chaosSource(lvl, p);
            AABB box = new AABB(origin, tip).inflate(1.5);
            for (LivingEntity e : lvl.getEntitiesOfClass(LivingEntity.class, box, c -> validTarget(p, c))) {
                if (distanceToSegment(e.getBoundingBox().getCenter(), origin, tip) <= 1.35) {
                    float dmg = 13.5f * dmgScale(st, e, now);
                    e.invulnerableTime = 0;
                    e.hurt(src, dmg);
                    markTarget(e, now);
                    e.setDeltaMovement(dir.scale(0.95).add(0, 0.25, 0));
                    e.hurtMarked = true;
                    lvl.sendParticles(SCARLET_CORE, e.getX(), e.getY() + e.getBbHeight() * 0.5, e.getZ(), 10, 0.35, 0.35, 0.35, 0.06);
                }
            }
            sync(p, st, 0.20f);
            return;
        }

        // Homing Crimson Chaos Bolt!
        double range = 28.0;
        LivingEntity homed = findBestTargetInCone(lvl, p, origin, dir, range, 0.88);
        Vec3 impact;
        if (homed != null) {
            impact = homed.getBoundingBox().getCenter();
        } else {
            Vec3 far = origin.add(dir.scale(range));
            HitResult hit = lvl.clip(new ClipContext(origin, far, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
            impact = hit.getType() == HitResult.Type.MISS ? far : hit.getLocation();
        }

        ScarletWitchFx.broadcastVfx(lvl, ScarletWitchFx.VfxKind.CHAOS_BOLT, p.getId(), origin, impact, 1.55f, 11);
        ScarletWitchFx.broadcastPose(p, leftHand ? ScarletWitchFx.Pose.BOLT_LEFT : ScarletWitchFx.Pose.BOLT_RIGHT, 9);
        lvl.playSound(null, p.blockPosition(), SoundEvents.EVOKER_CAST_SPELL, SoundSource.PLAYERS, 0.65f, leftHand ? 1.35f : 1.18f);

        DamageSource src = chaosSource(lvl, p);
        if (homed != null) {
            float dmg = 8.5f * dmgScale(st, homed, now);
            homed.invulnerableTime = 0;
            homed.hurt(src, dmg);
            markTarget(homed, now);
            Vec3 knock = impact.subtract(origin).normalize().scale(0.42);
            homed.setDeltaMovement(knock.x, 0.22, knock.z);
            homed.hurtMarked = true;
            lvl.sendParticles(SCARLET_CORE, impact.x, impact.y, impact.z, 12, 0.35, 0.35, 0.35, 0.05);
        } else {
            // Splash impact at aim hit
            for (LivingEntity e : lvl.getEntitiesOfClass(LivingEntity.class, new AABB(impact, impact).inflate(2.2), c -> validTarget(p, c))) {
                e.invulnerableTime = 0;
                e.hurt(src, 7.5f * dmgScale(st, e, now));
                markTarget(e, now);
            }
            lvl.sendParticles(SCARLET_CORE, impact.x, impact.y, impact.z, 10, 0.4, 0.4, 0.4, 0.05);
        }
        sync(p, st, 0.08f);
    }

    // ==================== SLOT 1: TELEKINETIC HEX CRUSH ====================
    private static void handleTelekineticCrush(ServerPlayer p, State st, long now, boolean crushMode) {
        ServerLevel lvl = p.serverLevel();
        pruneHeld(lvl, st);

        if (!st.heldTargets.isEmpty()) {
            // Release grabbed targets: either SLAM toward aim or SNEAK+PRESS "What mouth?" Reality Crush!
            Vec3 dir = p.getLookAngle().normalize();
            Vec3 aimSpot = rayPoint(lvl, p, 18.0);
            DamageSource src = chaosSource(lvl, p);
            st.castingTicks = Math.max(st.castingTicks, 26);

            List<LivingEntity> targets = resolveHeld(lvl, st);
            st.heldTargets.clear();
            st.heldTicks = 0;
            st.nextCrush = now + cd(st, crushMode ? 110 : 75);

            ScarletWitchFx.broadcastPose(p, ScarletWitchFx.Pose.CRUSH_SLAM, 16);
            if (crushMode) {
                lvl.playSound(null, p.blockPosition(), SoundEvents.WITHER_BREAK_BLOCK, SoundSource.PLAYERS, 1.15f, 0.65f);
                lvl.playSound(null, p.blockPosition(), SoundEvents.WARDEN_SONIC_BOOM, SoundSource.PLAYERS, 0.95f, 1.35f);
                for (LivingEntity e : targets) {
                    Vec3 c = e.getBoundingBox().getCenter();
                    ScarletWitchFx.broadcastVfx(lvl, ScarletWitchFx.VfxKind.REALITY_CRUSH, p.getId(), c, c, 2.8f, 16);
                    float dmg = 22.0f * dmgScale(st, e, now);
                    e.invulnerableTime = 0;
                    e.hurt(src, dmg);
                    e.setDeltaMovement(0, -0.55, 0);
                    e.hurtMarked = true;
                    lvl.sendParticles(DARK_CHAOS, c.x, c.y, c.z, 22, 0.55, 0.65, 0.55, 0.08);
                    lvl.sendParticles(SCARLET_CORE, c.x, c.y, c.z, 18, 0.45, 0.55, 0.45, 0.08);
                    if (e instanceof HeavySentinel hs) {
                        hs.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 80, 4, false, false));
                        hs.getNavigation().stop();
                    }
                }
                p.displayClientMessage(Component.translatable("message.xgeneration.scarlet_witch.crushed", targets.size()), true);
                sync(p, st, 0.55f);
            } else {
                lvl.playSound(null, p.blockPosition(), SoundEvents.GENERIC_EXPLODE, SoundSource.PLAYERS, 0.9f, 1.15f);
                for (LivingEntity e : targets) {
                    Vec3 c = e.getBoundingBox().getCenter();
                    Vec3 throwVec = aimSpot.subtract(c);
                    Vec3 vel = (throwVec.lengthSqr() < 0.2 ? dir : throwVec.normalize()).scale(2.05).add(0, -0.25, 0);
                    e.setDeltaMovement(vel);
                    e.hurtMarked = true;
                    e.invulnerableTime = 0;
                    e.hurt(src, 14.0f * dmgScale(st, e, now));
                    ScarletWitchFx.broadcastVfx(lvl, ScarletWitchFx.VfxKind.TELEKINESIS_SLAM, p.getId(), c, aimSpot, 3.2f, 14);
                }
                p.displayClientMessage(Component.translatable("message.xgeneration.scarlet_witch.slammed", targets.size()), true);
                sync(p, st, 0.35f);
            }
            return;
        }

        if (now < st.nextCrush) {
            p.displayClientMessage(Component.translatable("message.xgeneration.scarlet_witch.cd",
                String.format(java.util.Locale.ROOT, "%.1f", (st.nextCrush - now) / 20.0)), true);
            return;
        }

        // Grab up to 5 enemies near reticle within 24 blocks!
        Vec3 eye = p.getEyePosition();
        Vec3 dir = p.getLookAngle().normalize();
        Vec3 end = eye.add(dir.scale(24.0));
        AABB search = new AABB(eye, end).inflate(5.5);
        List<LivingEntity> candidates = lvl.getEntitiesOfClass(LivingEntity.class, search, c -> validTarget(p, c));
        candidates.sort((a, b) -> Double.compare(
            distanceToSegment(a.getBoundingBox().getCenter(), eye, end),
            distanceToSegment(b.getBoundingBox().getCenter(), eye, end)));

        for (LivingEntity c : candidates) {
            if (distanceToSegment(c.getBoundingBox().getCenter(), eye, end) <= 5.5) {
                st.heldTargets.add(c.getUUID());
                markTarget(c, now);
                if (st.heldTargets.size() >= 5) break;
            }
        }
        if (st.heldTargets.isEmpty()) {
            p.displayClientMessage(Component.translatable("message.xgeneration.scarlet_witch.no_target"), true);
            return;
        }

        st.heldTicks = 140; // 7 seconds max telekinetic hold
        st.castingTicks = Math.max(st.castingTicks, 30);
        ScarletWitchFx.broadcastPose(p, ScarletWitchFx.Pose.GRAB_HOLD, 30);
        lvl.playSound(null, p.blockPosition(), SoundEvents.ILLUSIONER_PREPARE_MIRROR, SoundSource.PLAYERS, 1.0f, 0.78f);
        p.displayClientMessage(Component.translatable("message.xgeneration.scarlet_witch.grabbed", st.heldTargets.size()), true);
        sync(p, st, 0.16f);
    }

    private static void tickHeldTargets(ServerPlayer p, State st) {
        ServerLevel lvl = p.serverLevel();
        pruneHeld(lvl, st);
        if (st.heldTargets.isEmpty()) {
            st.heldTicks = 0;
            return;
        }
        if (--st.heldTicks <= 0) {
            st.heldTargets.clear();
            return;
        }
        st.castingTicks = Math.max(st.castingTicks, 12);
        Vec3 dir = p.getLookAngle().normalize();
        Vec3 right = dir.cross(new Vec3(0, 1, 0));
        right = right.lengthSqr() < 1e-4 ? new Vec3(1, 0, 0) : right.normalize();
        Vec3 anchor = p.getEyePosition().add(dir.scale(6.2)).add(0, 0.85, 0);

        List<LivingEntity> held = resolveHeld(lvl, st);
        int count = held.size();
        for (int i = 0; i < count; i++) {
            LivingEntity e = held.get(i);
            double spread = count == 1 ? 0.0 : ((i - (count - 1) * 0.5) * 1.9);
            Vec3 goal = anchor.add(right.scale(spread));
            Vec3 diff = goal.subtract(e.position());
            e.setDeltaMovement(diff.scale(0.32));
            e.fallDistance = 0f;
            e.hurtMarked = true;
            if (e instanceof Mob mob) mob.getNavigation().stop();
            if (p.tickCount % 4 == 0) {
                lvl.sendParticles(SCARLET_CORE, e.getX(), e.getY() + e.getBbHeight() * 0.5, e.getZ(), 2, 0.35, 0.35, 0.35, 0.02);
            }
        }
    }

    // ==================== SLOT 2: SCARLET LEVITATION ====================
    private static void setFlight(ServerPlayer p, State st, boolean enable) {
        st.flightEnabled = enable;
        boolean effective = enable || st.hexTicks > 0;
        if (!p.isCreative() && !p.isSpectator()) {
            p.getAbilities().mayfly = effective;
            if (effective) {
                p.getAbilities().flying = true;
                p.getAbilities().setFlyingSpeed(0.092f);
            } else {
                p.getAbilities().flying = false;
                p.getAbilities().setFlyingSpeed(0.05f);
            }
            p.onUpdateAbilities();
        }
        if (enable) {
            p.setDeltaMovement(p.getDeltaMovement().x, Math.max(p.getDeltaMovement().y, 0.34), p.getDeltaMovement().z);
            p.hurtMarked = true;
            p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.ILLUSIONER_CAST_SPELL, SoundSource.PLAYERS, 0.75f, 0.85f);
        }
        sync(p, st, 0f);
    }

    // ==================== SLOT 3: RUNIC WARD · PROJECTILE HIJACK & HEX SHIELD ====================
    private static void triggerRunicWardPulse(ServerPlayer p, State st, long now) {
        if (now < st.nextWard) {
            p.displayClientMessage(Component.translatable("message.xgeneration.scarlet_witch.cd",
                String.format(java.util.Locale.ROOT, "%.1f", (st.nextWard - now) / 20.0)), true);
            st.shieldActive = false;
            return;
        }
        ServerLevel lvl = p.serverLevel();
        st.nextWard = now + cd(st, 95);
        st.castingTicks = Math.max(st.castingTicks, 28);

        // 1. Hijack & reflect ALL hostile projectiles within 10 blocks straight back at their owners!
        Vec3 center = p.position().add(0, 1.1, 0);
        int reflected = 0;
        for (Projectile proj : lvl.getEntitiesOfClass(Projectile.class, p.getBoundingBox().inflate(10.0),
            pr -> pr.isAlive() && pr.getOwner() != p)) {
            Entity oldOwner = proj.getOwner();
            Vec3 backDir = oldOwner != null && oldOwner.isAlive()
                ? oldOwner.getBoundingBox().getCenter().subtract(proj.position()).normalize()
                : proj.position().subtract(center).normalize();
            proj.setOwner(p);
            proj.setDeltaMovement(backDir.scale(Math.max(1.85, proj.getDeltaMovement().length() * 1.65)));
            proj.hurtMarked = true;
            lvl.sendParticles(SCARLET_CORE, proj.getX(), proj.getY(), proj.getZ(), 8, 0.15, 0.15, 0.15, 0.05);
            reflected++;
        }

        // 2. Cleanse negative status effects & grant Absorption II
        List<net.minecraft.world.effect.MobEffect> toRemove = new ArrayList<>();
        for (MobEffectInstance inst : p.getActiveEffects()) {
            if (!inst.getEffect().isBeneficial()) toRemove.add(inst.getEffect());
        }
        toRemove.forEach(p::removeEffect);
        p.addEffect(new MobEffectInstance(MobEffects.ABSORPTION, 80, 1, false, false));

        // 3. Mild radial knockback pulse on close enemies
        DamageSource src = chaosSource(lvl, p);
        for (LivingEntity e : lvl.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(5.2), c -> validTarget(p, c))) {
            Vec3 away = e.position().subtract(p.position());
            Vec3 push = (away.lengthSqr() < 0.01 ? p.getLookAngle() : away.normalize()).scale(1.15);
            e.setDeltaMovement(push.x, 0.35, push.z);
            e.hurtMarked = true;
            e.hurt(src, 6.0f * dmgScale(st, e, now));
        }

        ScarletWitchFx.broadcastVfx(lvl, ScarletWitchFx.VfxKind.WARD_PULSE, p.getId(), center, center, 10.0f, 16);
        ScarletWitchFx.broadcastPose(p, ScarletWitchFx.Pose.WARD_PULSE, 14);
        lvl.playSound(null, p.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 1.1f, 0.72f);
        lvl.playSound(null, p.blockPosition(), SoundEvents.RESPAWN_ANCHOR_CHARGE, SoundSource.PLAYERS, 0.7f, 1.35f);
        if (reflected > 0) {
            p.displayClientMessage(Component.translatable("message.xgeneration.scarlet_witch.reflected", reflected), true);
        }
        sync(p, st, 0.25f);
    }

    private static void releaseWardBlast(ServerPlayer p, State st, long now, float absorbed) {
        ServerLevel lvl = p.serverLevel();
        Vec3 dir = p.getLookAngle().normalize();
        Vec3 origin = p.getEyePosition().add(dir.scale(1.2));
        float dmg = Math.min(32.0f, 10.0f + absorbed * 1.4f);

        ScarletWitchFx.broadcastVfx(lvl, ScarletWitchFx.VfxKind.WARD_PULSE, p.getId(), origin, origin.add(dir.scale(8.0)), 8.5f, 14);
        ScarletWitchFx.broadcastPose(p, ScarletWitchFx.Pose.WARD_PULSE, 12);
        lvl.playSound(null, p.blockPosition(), SoundEvents.WARDEN_SONIC_BOOM, SoundSource.PLAYERS, 0.9f, 1.25f);

        DamageSource src = chaosSource(lvl, p);
        for (LivingEntity e : lvl.getEntitiesOfClass(LivingEntity.class, new AABB(origin, origin.add(dir.scale(10.0))).inflate(4.5),
            c -> validTarget(p, c))) {
            Vec3 to = e.getBoundingBox().getCenter().subtract(p.getEyePosition());
            if (to.normalize().dot(dir) >= 0.30) {
                e.invulnerableTime = 0;
                e.hurt(src, dmg * dmgScale(st, e, now));
                e.setDeltaMovement(dir.scale(1.55).add(0, 0.42, 0));
                e.hurtMarked = true;
            }
        }
        sync(p, st, 0.35f);
    }

    // ==================== SLOT 4: REALITY ERASURE · 3D SPACE RIFT ====================
    private static void startRealityErasure(ServerPlayer p, State st, long now) {
        if (st.riftGatherTicks > 0 || st.activeRift != null) return;
        if (now < st.nextRift) {
            p.displayClientMessage(Component.translatable("message.xgeneration.scarlet_witch.cd",
                String.format(java.util.Locale.ROOT, "%.1f", (st.nextRift - now) / 20.0)), true);
            return;
        }
        st.riftGatherTicks = 7; // 0.35s dramatic gather before ripping space open!
        st.pendingRiftPos = rayPoint(p.serverLevel(), p, 24.0).add(0, 1.35, 0);
        st.nextRift = now + cd(st, 175);
        st.castingTicks = Math.max(st.castingTicks, 45);

        ScarletWitchFx.broadcastPose(p, ScarletWitchFx.Pose.RIFT_GATHER, 10);
        p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.END_PORTAL_FRAME_FILL, SoundSource.PLAYERS, 1.0f, 0.65f);
        sync(p, st, 0.22f);
    }

    private static void tickRealityRift(ServerPlayer p, State st, long now) {
        ServerLevel lvl = p.serverLevel();
        if (st.riftGatherTicks > 0) {
            st.riftGatherTicks--;
            if (st.riftGatherTicks == 0 && st.pendingRiftPos != null) {
                Vec3 center = st.pendingRiftPos;
                st.pendingRiftPos = null;
                st.activeRift = new ActiveRift(center, 34);

                ScarletWitchFx.broadcastVfx(lvl, ScarletWitchFx.VfxKind.REALITY_RIFT, p.getId(), center, p.getLookAngle().normalize(), 5.8f, 36);
                ScarletWitchFx.broadcastPose(p, ScarletWitchFx.Pose.RIFT_TEAR, 20);
                lvl.playSound(null, BlockPos.containing(center), SoundEvents.WITHER_SPAWN, SoundSource.PLAYERS, 0.9f, 0.72f);
                lvl.playSound(null, BlockPos.containing(center), SoundEvents.GLASS_BREAK, SoundSource.PLAYERS, 1.2f, 0.55f);
                sync(p, st, 0.55f);
            }
            return;
        }

        if (st.activeRift == null) return;
        ActiveRift rift = st.activeRift;
        rift.ticksLeft--;
        st.castingTicks = Math.max(st.castingTicks, 12);

        Vec3 center = rift.center;
        AABB pullBox = new AABB(center, center).inflate(11.5);
        List<LivingEntity> foes = lvl.getEntitiesOfClass(LivingEntity.class, pullBox, c -> validTarget(p, c));
        for (LivingEntity e : foes) {
            RIFT_LOCKED.put(e.getUUID(), now + 20); // Suppress teleportation (Endermen, etc.)
            Vec3 inward = center.subtract(e.getBoundingBox().getCenter());
            double dist = inward.length();
            if (dist > 1.2) {
                e.setDeltaMovement(inward.normalize().scale(Math.min(0.65, dist * 0.12)));
                e.hurtMarked = true;
            }
            e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 18, 4, false, false));
            if (e instanceof HeavySentinel hs) hs.getNavigation().stop();
        }

        if (rift.ticksLeft == 26 || rift.ticksLeft == 16 || rift.ticksLeft == 6) {
            DamageSource src = chaosSource(lvl, p);
            for (LivingEntity e : foes) {
                if (e.distanceToSqr(center) <= 7.5 * 7.5) {
                    e.invulnerableTime = 0;
                    e.hurt(src, 7.0f * dmgScale(st, e, now));
                    lvl.sendParticles(SCARLET_CORE, e.getX(), e.getY() + e.getBbHeight() * 0.5, e.getZ(), 10, 0.4, 0.5, 0.4, 0.06);
                }
            }
        }

        if (rift.ticksLeft <= 0) {
            // Final Reality Collapse & Execution on Marked or <35% HP targets!
            DamageSource src = chaosSource(lvl, p);
            int executed = 0;
            for (LivingEntity e : foes) {
                if (e.distanceToSqr(center) > 8.5 * 8.5) continue;
                boolean execute = isChaosMarked(e, now) || (e.getHealth() / Math.max(1f, e.getMaxHealth()) <= 0.35f);
                float dmg = (execute ? 28.0f : 12.0f) * dmgScale(st, e, now);
                e.invulnerableTime = 0;
                e.hurt(src, dmg);
                if (execute) {
                    executed++;
                    Vec3 ec = e.getBoundingBox().getCenter();
                    ScarletWitchFx.broadcastVfx(lvl, ScarletWitchFx.VfxKind.REALITY_EXECUTE, p.getId(), ec, ec, 3.0f, 16);
                    lvl.sendParticles(DARK_CHAOS, ec.x, ec.y, ec.z, 26, 0.6, 0.7, 0.6, 0.12);
                    lvl.sendParticles(HEX_GOLD, ec.x, ec.y, ec.z, 18, 0.5, 0.6, 0.5, 0.10);
                }
            }
            lvl.playSound(null, BlockPos.containing(center), SoundEvents.GENERIC_EXPLODE, SoundSource.PLAYERS, 1.3f, 0.65f);
            if (executed > 0) {
                p.displayClientMessage(Component.translatable("message.xgeneration.scarlet_witch.erased", executed), true);
            }
            st.activeRift = null;
            sync(p, st, 0.60f);
        }
    }

    // ==================== SLOT 5: THE HEX · CHAOS ASCENSION (ULTIMATE) ====================
    private static void toggleTheHex(ServerPlayer p, State st, long now) {
        ServerLevel lvl = p.serverLevel();
        if (st.hexTicks > 0) {
            // Press again mid-Hex -> "No More..." Cataclysmic Hex Finale!
            detonateHexFinale(p, st, now);
            return;
        }
        if (now < st.nextHex) {
            p.displayClientMessage(Component.translatable("message.xgeneration.scarlet_witch.cd",
                String.format(java.util.Locale.ROOT, "%.1f", (st.nextHex - now) / 20.0)), true);
            return;
        }

        st.hexTicks = 360; // 18 seconds of Chaos Witch Ascension + 22-block Crimson Hex Dome!
        st.hexCenter = p.position();
        st.nextHex = now + 760; // 38s CD (20s downtime after 18s active)
        st.castingTicks = 360;

        // Auto-levitate upward in full Chaos Ascension glory!
        if (!p.isCreative() && !p.isSpectator()) {
            p.getAbilities().mayfly = true;
            p.getAbilities().flying = true;
            p.getAbilities().setFlyingSpeed(0.10f);
            p.onUpdateAbilities();
        }
        p.setDeltaMovement(p.getDeltaMovement().x, 0.45, p.getDeltaMovement().z);
        p.hurtMarked = true;
        p.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 360, 1, false, false));

        ScarletWitchFx.broadcastVfx(lvl, ScarletWitchFx.VfxKind.HEX_ASCEND_PILLAR, p.getId(), st.hexCenter, st.hexCenter.add(0, 18, 0), HEX_RADIUS, 36);
        ScarletWitchFx.broadcastPose(p, ScarletWitchFx.Pose.HEX_ASCEND, 26);
        lvl.playSound(null, p.blockPosition(), SoundEvents.WITHER_SPAWN, SoundSource.PLAYERS, 1.3f, 0.58f);
        lvl.playSound(null, p.blockPosition(), SoundEvents.BEACON_ACTIVATE, SoundSource.PLAYERS, 1.5f, 0.72f);
        p.displayClientMessage(Component.translatable("message.xgeneration.scarlet_witch.hex_on"), true);
        sync(p, st, 0.85f);
    }

    private static void tickTheHex(ServerPlayer p, State st, long now) {
        if (st.hexTicks <= 0 || st.hexCenter == null) return;
        st.hexTicks--;
        st.castingTicks = Math.max(st.castingTicks, 16);
        ServerLevel lvl = p.serverLevel();
        Vec3 center = st.hexCenter;

        // 1. Dissolve hostile projectiles entering the Hex Dome!
        AABB domeBox = new AABB(center, center).inflate(HEX_RADIUS);
        for (Projectile proj : lvl.getEntitiesOfClass(Projectile.class, domeBox,
            pr -> pr.isAlive() && pr.getOwner() != p && pr.distanceToSqr(center) <= HEX_RADIUS * HEX_RADIUS)) {
            lvl.sendParticles(SCARLET_CORE, proj.getX(), proj.getY(), proj.getZ(), 6, 0.12, 0.12, 0.12, 0.04);
            proj.discard();
        }

        // 2. Every 12 ticks: Scarlet Mist slows, weakens, corrodes enemies & inflicts Chaos Marks
        if (st.hexTicks % 12 == 0) {
            DamageSource src = chaosSource(lvl, p);
            List<LivingEntity> foes = lvl.getEntitiesOfClass(LivingEntity.class, domeBox,
                c -> validTarget(p, c) && c.distanceToSqr(center) <= HEX_RADIUS * HEX_RADIUS);
            for (LivingEntity e : foes) {
                e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 30, 2, false, false));
                e.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 30, 1, false, false));
                markTarget(e, now);
                e.hurt(src, 2.5f);
                if (st.hexTicks % 24 == 0) {
                    lvl.sendParticles(DARK_CHAOS, e.getX(), e.getY() + e.getBbHeight() * 0.6, e.getZ(), 4, 0.35, 0.4, 0.35, 0.03);
                }
            }
            // Reality Confusion every 36 ticks: hostile mobs inside turn on each other!
            if (st.hexTicks % 36 == 0 && foes.size() >= 2) {
                for (int i = 0; i < foes.size(); i++) {
                    if (foes.get(i) instanceof Mob mob && mob instanceof Enemy) {
                        LivingEntity other = foes.get((i + 1) % foes.size());
                        if (other != mob && other.isAlive()) mob.setTarget(other);
                    }
                }
            }
        }

        if (st.hexTicks == 0) {
            endHexCleanly(p, st);
            p.displayClientMessage(Component.translatable("message.xgeneration.scarlet_witch.hex_end"), true);
        }
    }

    private static void detonateHexFinale(ServerPlayer p, State st, long now) {
        ServerLevel lvl = p.serverLevel();
        Vec3 center = st.hexCenter != null ? st.hexCenter : p.position();
        DamageSource src = chaosSource(lvl, p);
        AABB domeBox = new AABB(center, center).inflate(HEX_RADIUS);

        for (LivingEntity e : lvl.getEntitiesOfClass(LivingEntity.class, domeBox,
            c -> validTarget(p, c) && c.distanceToSqr(center) <= HEX_RADIUS * HEX_RADIUS)) {
            float dmg = 26.0f * dmgScale(st, e, now);
            e.invulnerableTime = 0;
            e.hurt(src, dmg);
            Vec3 away = e.position().subtract(center);
            Vec3 push = (away.lengthSqr() < 0.05 ? new Vec3(0, 0, 1) : away.normalize()).scale(1.9);
            e.setDeltaMovement(push.x, 0.72, push.z);
            e.hurtMarked = true;
            if (e instanceof HeavySentinel hs) {
                hs.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 90, 4, false, false));
                hs.getNavigation().stop();
            }
        }

        ScarletWitchFx.broadcastVfx(lvl, ScarletWitchFx.VfxKind.HEX_FINALE, p.getId(), center, center, HEX_RADIUS, 26);
        ScarletWitchFx.broadcastPose(p, ScarletWitchFx.Pose.HEX_FINALE, 22);
        lvl.playSound(null, BlockPos.containing(center), SoundEvents.WARDEN_SONIC_BOOM, SoundSource.PLAYERS, 2.0f, 0.52f);
        lvl.playSound(null, BlockPos.containing(center), SoundEvents.GENERIC_EXPLODE, SoundSource.PLAYERS, 1.8f, 0.62f);
        p.displayClientMessage(Component.translatable("message.xgeneration.scarlet_witch.hex_finale"), true);

        endHexCleanly(p, st);
        sync(p, st, 1.0f);
    }

    private static void endHexCleanly(ServerPlayer p, State st) {
        st.hexTicks = 0;
        st.hexCenter = null;
        if (!st.flightEnabled && !p.isCreative() && !p.isSpectator()) {
            p.getAbilities().mayfly = false;
            p.getAbilities().flying = false;
            p.getAbilities().setFlyingSpeed(0.05f);
            p.onUpdateAbilities();
        }
    }

    // ==================== TICK & EVENT HANDLERS ====================
    private static void onPlayerTick(TickEvent.PlayerTickEvent e) {
        if (e.phase != TickEvent.Phase.END || !(e.player instanceof ServerPlayer p)) return;
        boolean worn = ScarletWitch.worn(p);
        State st = STATES.get(p);
        if (!worn) {
            if (st != null) cleanup(p);
            return;
        }
        if (st == null) st = state(p);
        long now = p.serverLevel().getGameTime();
        if (st.castingTicks > 0) st.castingTicks--;

        // Levitation perks + passive airborne projectile deflection!
        boolean flying = st.flightEnabled || st.hexTicks > 0;
        if (flying) {
            if (!p.isCreative() && !p.isSpectator() && !p.getAbilities().mayfly) {
                p.getAbilities().mayfly = true;
                p.getAbilities().setFlyingSpeed(st.hexTicks > 0 ? 0.10f : 0.092f);
                p.onUpdateAbilities();
            }
            p.fallDistance = 0f;
            if (p.getAbilities().flying || !p.onGround()) {
                for (Projectile proj : p.serverLevel().getEntitiesOfClass(Projectile.class, p.getBoundingBox().inflate(3.2),
                    pr -> pr.isAlive() && pr.getOwner() != p)) {
                    Vec3 out = proj.position().subtract(p.position().add(0, 1.0, 0));
                    Vec3 away = out.lengthSqr() < 0.01 ? new Vec3(0, 0.5, 1) : out.normalize();
                    proj.setDeltaMovement(away.scale(1.4));
                    proj.setOwner(p);
                    proj.hurtMarked = true;
                    p.serverLevel().sendParticles(SCARLET_CORE, proj.getX(), proj.getY(), proj.getZ(), 5, 0.1, 0.1, 0.1, 0.03);
                    p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.AMETHYST_CLUSTER_HIT, SoundSource.PLAYERS, 0.55f, 1.6f);
                }
                if (p.tickCount % 4 == 0) {
                    p.serverLevel().sendParticles(SCARLET_CORE, p.getX(), p.getY() + 0.1, p.getZ(), 2, 0.55, 0.05, 0.55, 0.01);
                }
            }
        }

        if (!st.heldTargets.isEmpty()) tickHeldTargets(p, st);
        if (st.riftGatherTicks > 0 || st.activeRift != null) tickRealityRift(p, st, now);
        if (st.hexTicks > 0) tickTheHex(p, st, now);

        if (++st.syncTick >= 3) {
            st.syncTick = 0;
            sync(p, st, 0f);
        }
        if (now % 200 == 0) {
            CHAOS_MARKS.entrySet().removeIf(entry -> entry.getValue() < now);
            RIFT_LOCKED.entrySet().removeIf(entry -> entry.getValue() < now);
        }
    }

    private static void onLivingHurt(LivingHurtEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || !ScarletWitch.worn(p)) return;
        State st = STATES.get(p);
        if (st == null || !st.shieldActive) return;
        // Hex Shield absorbs 85% frontal damage and banks it for counter-blast!
        float amt = e.getAmount();
        st.shieldAbsorbed = Math.min(40.0f, st.shieldAbsorbed + amt);
        e.setAmount(amt * 0.15f);
        p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.SHIELD_BLOCK, SoundSource.PLAYERS, 0.9f, 1.35f);
        p.serverLevel().sendParticles(SCARLET_CORE, p.getX(), p.getY() + 1.2, p.getZ(), 8, 0.4, 0.4, 0.4, 0.05);
    }

    private static void onTeleport(EntityTeleportEvent e) {
        if (e.getEntity() == null) return;
        Long until = RIFT_LOCKED.get(e.getEntity().getUUID());
        if (until != null && e.getEntity().level().getGameTime() < until) {
            e.setCanceled(true);
        }
    }

    private static void onLivingFall(LivingFallEvent e) {
        if (e.getEntity() instanceof ServerPlayer p && ScarletWitch.worn(p)) {
            e.setDamageMultiplier(0.0f);
        }
    }

    private static void sync(ServerPlayer p, State st, float shake) {
        boolean airborne = (st.flightEnabled || st.hexTicks > 0) && (p.getAbilities().flying || !p.onGround());
        List<LivingEntity> held = resolveHeld(p.serverLevel(), st);
        int[] heldIds = new int[held.size()];
        for (int i = 0; i < held.size(); i++) heldIds[i] = held.get(i).getId();
        ScarletWitchFx.syncStatus(p, airborne, st.hexTicks > 0, st.shieldActive,
            st.castingTicks, st.hexTicks, st.hexCenter, heldIds, shake);
    }

    private static void cleanup(ServerPlayer p) {
        State st = STATES.remove(p);
        if (st == null) return;
        st.flightEnabled = false;
        endHexCleanly(p, st);
    }

    private static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) cleanup(p);
    }

    private static void onChangedDim(PlayerEvent.PlayerChangedDimensionEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) {
            State st = STATES.get(p);
            if (st != null) {
                st.hexTicks = 0;
                st.hexCenter = null;
                st.heldTargets.clear();
                sync(p, st, 0f);
            }
        }
    }

    private static void onDeath(LivingDeathEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) cleanup(p);
    }

    private static void onServerStopping(ServerStoppingEvent e) {
        STATES.clear();
        CHAOS_MARKS.clear();
        RIFT_LOCKED.clear();
    }

    // ==================== HELPERS ====================
    private static void pruneHeld(ServerLevel lvl, State st) {
        Iterator<UUID> it = st.heldTargets.iterator();
        while (it.hasNext()) {
            Entity ent = lvl.getEntity(it.next());
            if (!(ent instanceof LivingEntity le) || !le.isAlive() || le.isRemoved()) it.remove();
        }
    }

    private static List<LivingEntity> resolveHeld(ServerLevel lvl, State st) {
        List<LivingEntity> out = new ArrayList<>();
        for (UUID id : st.heldTargets) {
            if (lvl.getEntity(id) instanceof LivingEntity le && le.isAlive()) out.add(le);
        }
        return out;
    }

    private static LivingEntity findBestTargetInCone(ServerLevel lvl, ServerPlayer p, Vec3 origin, Vec3 dir,
                                                     double range, double minDot) {
        Vec3 end = origin.add(dir.scale(range));
        LivingEntity best = null;
        double bestScore = Double.MAX_VALUE;
        for (LivingEntity e : lvl.getEntitiesOfClass(LivingEntity.class, new AABB(origin, end).inflate(4.5), c -> validTarget(p, c))) {
            Vec3 to = e.getBoundingBox().getCenter().subtract(origin);
            double dist = to.length();
            if (dist < 0.5 || dist > range) continue;
            double dot = to.normalize().dot(dir);
            if (dot < minDot) continue;
            double score = (1.0 - dot) * 40.0 + dist * 0.25;
            if (score < bestScore) {
                bestScore = score;
                best = e;
            }
        }
        return best;
    }

    private static Vec3 rayPoint(ServerLevel lvl, ServerPlayer p, double maxRange) {
        Vec3 start = p.getEyePosition();
        Vec3 end = start.add(p.getLookAngle().normalize().scale(maxRange));
        HitResult hit = lvl.clip(new ClipContext(start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        return hit.getType() == HitResult.Type.MISS ? end : hit.getLocation();
    }

    private static DamageSource chaosSource(ServerLevel lvl, ServerPlayer attacker) {
        var holder = lvl.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).getHolderOrThrow(ScarletWitch.CHAOS_DAMAGE);
        return new DamageSource(holder, attacker);
    }

    private static boolean validTarget(ServerPlayer attacker, LivingEntity e) {
        if (e == attacker || !e.isAlive() || e.isSpectator()) return false;
        if (e instanceof Player && !attacker.serverLevel().getServer().isPvpAllowed()) return false;
        if (e instanceof OwnableEntity own && attacker.getUUID().equals(own.getOwnerUUID())) return false;
        return true;
    }

    private static double distanceToSegment(Vec3 p, Vec3 a, Vec3 b) {
        Vec3 ab = b.subtract(a);
        double len2 = ab.lengthSqr();
        if (len2 < 1e-5) return p.distanceTo(a);
        double t = Mth.clamp(p.subtract(a).dot(ab) / len2, 0.0, 1.0);
        return p.distanceTo(a.add(ab.scale(t)));
    }
}
