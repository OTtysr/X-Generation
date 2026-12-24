package dev.xgeneration.cyclops;

import com.google.common.collect.MapMaker;
import dev.xgeneration.XGeneration;
import dev.xgeneration.iceman.IceWallEntity;
import dev.xgeneration.xavier.XavierAbility;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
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
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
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
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 6-key Palladium ability implementation for Cyclops (original semantic slot IDs retained):
 *   0: Optic Blast (hold/tap, governed by 25/50/75/100% gear + 0-100 heat CD; uncontrolled burst if eyes closed)
 *      Sneak + press = Kinetic Recoil (air soft-landing / ground slide + close knockback)
 *   1: Aperture Gear (tap = gear up, sneak+tap = gear down; 0 CD)
 *   2: Retired independent Kinetic Recoil slot; only the slot-0 modifier can activate it
 *   3: Ricochet Geometry (hold = live 3-bounce preview -> release to fire) / Sneak+tap = 80m Piercing Lance
 *   4: Wide-Angle Sweep (65 deg ruby-quartz wall clearing crowds & projectiles)
 *   5: Tactical Lock (mark target for +25% beam dmg & ricochet homing) / Sneak+tap = Thermal Vent shockwave
 *   6: Visor Off · Full Power (0.45s charge + 2.4s gigantic torrent + recoil slide -> 100 heat / 5s overheat CD)
 */
public final class CyclopsAbility extends Ability {
    private static final DeferredRegister<Ability> REG =
        DeferredRegister.create(Ability.REGISTRY.getRegistryKey(), XGeneration.ID);
    private static final IntegerProperty SLOT =
        (IntegerProperty) new IntegerProperty("slot").configurable("Cyclops skill slot");
    // Entity equality uses reusable network IDs; a physical press belongs to one live player.
    private static final Map<ServerPlayer, State> STATES = new MapMaker().weakKeys().makeMap();
    private enum PrimaryPress { NONE, OPTIC, RECOIL }

    private static final DustParticleOptions RUBY_DUST = new DustParticleOptions(new Vector3f(1.00f, 0.22f, 0.68f), 1.25f);
    private static final DustParticleOptions CORE_DUST = new DustParticleOptions(new Vector3f(1.00f, 0.84f, 0.95f), 0.9f);

    private static final class State {
        Cyclops.Gear gear = Cyclops.Gear.P50;
        float heat = 0.0f;
        boolean overheated;
        long cooldownUntil;
        long idleCoolStart;
        long nextRecoil;
        long nextSweep;
        long nextVent;
        long nextVisorOff;
        long lastActionTick = Long.MIN_VALUE;
        int lastActionSlot = -1;

        // Latch the physical key edge, NEVER the current sneak state during a hold.
        PrimaryPress primaryPress=PrimaryPress.NONE;
        java.lang.ref.WeakReference<AbilityInstance> primaryEntry;
        long lastPrimaryPress=Long.MIN_VALUE;
        boolean firingPrimary;
        int firingTicks;
        int windupRemaining;

        // Uncontrolled eyes-closed burst (24 ticks = 1.2s)
        int uncontrolledTicks;

        // Visor Off ultimate (9t charge + 48t torrent)
        int visorChargeTicks;
        int visorTorrentTicks;

        // Ricochet aiming
        boolean aimingRicochet;

        // Tactical Lock
        UUID lockedUuid;
        int lockedEntityId = -1;
        long lockUntil;

        // Soft-landing grace after Kinetic Recoil
        long fallSafeUntil;
        int syncTick;
    }

    public CyclopsAbility() {
        withProperty(SLOT, 0);
    }

    public static void init(IEventBus modBus) {
        REG.register("cyclops_power", CyclopsAbility::new);
        REG.register(modBus);
        CyclopsFx.register();
        var forge = MinecraftForge.EVENT_BUS;
        forge.addListener(CyclopsAbility::onPlayerTick);
        forge.addListener(CyclopsAbility::onLogout);
        forge.addListener(CyclopsAbility::onChangedDim);
        forge.addListener(CyclopsAbility::onDeath);
        forge.addListener(CyclopsAbility::onServerStop);
    }

    private static State state(ServerPlayer p) {
        return STATES.computeIfAbsent(p, k -> new State());
    }

    private static long now(ServerPlayer p) {
        return p.server.overworld().getGameTime();
    }

    // --- Public helpers for QA smoke tests & integration ---
    public static Cyclops.Gear currentGear(ServerPlayer p) { return state(p).gear; }
    public static float currentHeat(ServerPlayer p) { return state(p).heat; }
    public static int remainingLaserCooldown(ServerPlayer p) {
        return (int) Math.max(0L, state(p).cooldownUntil - now(p));
    }
    public static void setGearForTest(ServerPlayer p, Cyclops.Gear gear) {
        state(p).gear = gear;
        syncStatus(p, state(p), 0f);
    }
    public static void addHeatAndSettleForTest(ServerPlayer p, float delta) {
        State s = state(p);
        addHeat(p, s, delta);
        settleLaserCooldown(p, s, s.heat >= Cyclops.MAX_HEAT - 0.001f);
        syncStatus(p, s, 0f);
    }
    public static void triggerBeamForTest(ServerPlayer p, Cyclops.Gear gear) {
        State s = state(p);
        s.gear = gear;
        Vec3 from = beamOrigin(p);
        Vec3 to = traceSolid(p, from, from.add(p.getLookAngle().normalize().scale(gear.range))).getLocation();
        CyclopsFx.broadcastBeam(p, CyclopsFx.Kind.BEAM, List.of(from, to), gear.beamRadius, 12, gear.percent);
        CyclopsFx.broadcastPose(p, CyclopsFx.Pose.OPTIC_BLAST, 14, gear.ordinal());
        syncStatus(p, s, 0.15f);
    }
    public static void triggerVentForTest(ServerPlayer p) {
        State s = state(p);
        s.heat = 85.0f;
        s.nextVent = 0L;
        castThermalVent(p, s);
    }

    // --- Palladium Ability lifecycle ---
    @Override
    public void firstTick(LivingEntity entity, AbilityInstance entry, IPowerHolder holder, boolean enabled) {
        if (!enabled || !(entity instanceof ServerPlayer p) || !p.isAlive() || p.isSpectator() || !Cyclops.worn(p)) return;
        int slot = entry.getProperty(SLOT);
        State s = state(p);
        long t = now(p);

        if (slot == 0) {
            // Only the native remappable held-key edge starts either branch. A
            // cooldown-denied or completed recoil cannot turn into a blast mid-hold.
            if (!entry.keyPressed || s.primaryPress!=PrimaryPress.NONE || s.lastPrimaryPress==t) return;
            s.lastPrimaryPress=t;
            s.primaryEntry=new java.lang.ref.WeakReference<>(entry);
            s.primaryPress=p.isShiftKeyDown()?PrimaryPress.RECOIL:PrimaryPress.OPTIC;
            if (s.primaryPress==PrimaryPress.RECOIL) castKineticRecoil(p,s);
            else beginPrimary(p,s);
            return;
        }
        if (slot == 2) return; // Retired key: no independent recoil path, even from a legacy power file.
        if (slot == 3) {
            if (Cyclops.eyesClosed(p)) {
                warnNeedVisor(p);
                return;
            }
            if (p.isShiftKeyDown()) {
                firePiercingLance(p, s);
            } else {
                if (t < s.cooldownUntil || s.overheated || s.visorTorrentTicks > 0 || s.visorChargeTicks > 0) {
                    warnCooling(p, s);
                    return;
                }
                s.aimingRicochet = true;
                CyclopsFx.broadcastPose(p, CyclopsFx.Pose.RICOCHET_AIM, 120, s.gear.ordinal());
                syncStatus(p, s, 0f);
            }
            return;
        }

        // Action slots (1, 4, 5, 6): guard against duplicate edge triggers in the same tick
        if (s.lastActionSlot == slot && s.lastActionTick == t) return;
        s.lastActionSlot = slot;
        s.lastActionTick = t;

        switch (slot) {
            case 1 -> cycleGear(p, s, p.isShiftKeyDown() ? -1 : 1);
            case 4 -> castWideSweep(p, s);
            case 5 -> {
                if (p.isShiftKeyDown()) castThermalVent(p, s);
                else castTacticalLock(p, s);
            }
            case 6 -> castVisorOff(p, s);
        }
    }

    @Override
    public void tick(LivingEntity entity, AbilityInstance entry, IPowerHolder holder, boolean enabled) {
        if (!(entity instanceof ServerPlayer p) || entry.getProperty(SLOT)!=0) return;
        State s=STATES.get(p);
        if (s==null || s.primaryEntry==null || s.primaryEntry.get()!=entry) return;
        if (!enabled || !entry.keyPressed || !p.isAlive() || p.isSpectator() || !Cyclops.worn(p)) {
            endPrimaryPress(p,s,entry);
            return;
        }
        if (s.primaryPress==PrimaryPress.OPTIC && s.firingPrimary) tickPrimary(p,s);
    }

    @Override
    public void lastTick(LivingEntity entity, AbilityInstance entry, IPowerHolder holder, boolean enabled) {
        if (!(entity instanceof ServerPlayer p)) return;
        State s = STATES.get(p);
        if (s == null) return;
        int slot = entry.getProperty(SLOT);
        if (slot == 0) {
            endPrimaryPress(p,s,entry);
        } else if (slot == 3 && s.aimingRicochet) {
            s.aimingRicochet = false;
            if (p.isAlive() && !p.isSpectator() && Cyclops.hasVisor(p)) {
                fireRicochet(p, s);
            } else {
                CyclopsFx.broadcastPose(p, CyclopsFx.Pose.NONE, 0, s.gear.ordinal());
                syncStatus(p, s, 0f);
            }
        }
    }

    private static void endPrimaryPress(ServerPlayer p,State s,AbilityInstance entry) {
        if (s.primaryEntry==null || s.primaryEntry.get()!=entry) return;
        s.primaryEntry=null;
        s.primaryPress=PrimaryPress.NONE;
        if (s.firingPrimary) stopPrimary(p,s,false);
    }

    // --- Slot 0: Primary Optic Blast (25/50/75/100% Gear + Heat) ---
    private static void beginPrimary(ServerPlayer p, State s) {
        long t = now(p);
        if (t < s.cooldownUntil || s.visorChargeTicks > 0 || s.visorTorrentTicks > 0 || s.uncontrolledTicks > 0) {
            warnCooling(p, s);
            return;
        }
        if (Cyclops.eyesClosed(p)) {
            triggerUncontrolledBurst(p, s);
            return;
        }
        s.firingPrimary = true;
        s.firingTicks = 0;
        s.windupRemaining = s.gear.windupTicks;
        if (s.windupRemaining > 0) {
            p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.BEACON_ACTIVATE, SoundSource.PLAYERS, 0.55f, s.gear.soundPitch + 0.35f);
        }
        CyclopsFx.broadcastPose(p, CyclopsFx.Pose.OPTIC_BLAST, 10, s.gear.ordinal());
        syncStatus(p, s, 0.12f);
    }

    private static void tickPrimary(ServerPlayer p, State s) {
        if (Cyclops.eyesClosed(p)) {
            stopPrimary(p, s, false);
            return;
        }
        Cyclops.Gear g = s.gear;
        if (s.windupRemaining > 0) {
            s.windupRemaining--;
            return;
        }
        s.firingTicks++;
        boolean dealDamage = (s.firingTicks == 1) || ((s.firingTicks - 1) % g.hitIntervalTicks == 0);
        Vec3 from = beamOrigin(p);
        Vec3 dir = p.getLookAngle().normalize();
        Vec3 to = traceSolid(p, from, from.add(dir.scale(g.range))).getLocation();

        CyclopsFx.broadcastBeam(p, CyclopsFx.Kind.BEAM, List.of(from, to), g.beamRadius, 3, g.percent);
        if (dealDamage) {
            p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.BLAZE_SHOOT, SoundSource.PLAYERS,
                0.42f + g.percent * 0.004f, g.soundPitch);
            damageAlongSegment(p, s, from, to, g.beamRadius, g.damagePerHit, g.knockback, g.percent >= 75, true, false);
            spawnImpactSparks(p.serverLevel(), to, g.beamRadius);
        }

        // Recoil scales up at higher gears (75% moderate, 100% heavy slide!)
        if (g.recoilPerTick > 0.0f) {
            Vec3 push = dir.scale(-g.recoilPerTick);
            p.push(push.x, Math.max(-0.08, push.y * 0.85), push.z);
            p.hurtMarked = true;
            if (dir.y < -0.55) {
                p.resetFallDistance();
                s.fallSafeUntil = now(p) + 25;
            }
        }

        // Heat increases per tick based on gear & firing duration
        addHeat(p, s, g.heatPerTick);
        if (s.heat >= Cyclops.MAX_HEAT - 0.001f) {
            stopPrimary(p, s, true);
            return;
        }
        if (s.firingTicks >= g.maxDurationTicks) {
            stopPrimary(p, s, false);
            return;
        }
        if ((s.firingTicks & 1) == 0) {
            CyclopsFx.broadcastPose(p, CyclopsFx.Pose.OPTIC_BLAST, 8, g.ordinal());
            syncStatus(p, s, g.percent >= 75 ? 0.35f : 0.12f);
        }
    }

    private static void stopPrimary(ServerPlayer p, State s, boolean overheatedNow) {
        s.firingPrimary = false;
        s.firingTicks = 0;
        s.windupRemaining = 0;
        settleLaserCooldown(p, s, overheatedNow || s.heat >= Cyclops.MAX_HEAT - 0.001f);
        CyclopsFx.broadcastPose(p, CyclopsFx.Pose.NONE, 0, s.gear.ordinal());
        syncStatus(p, s, 0f);
    }

    // --- Uncontrolled Eyes-Closed Burst ---
    private static void triggerUncontrolledBurst(ServerPlayer p, State s) {
        s.uncontrolledTicks = 24;
        CyclopsFx.broadcastPose(p, CyclopsFx.Pose.VISOR_OFF_TORRENT, 26, 3);
        p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.WARDEN_SONIC_BOOM, SoundSource.PLAYERS, 0.95f, 1.35f);
        p.displayClientMessage(Component.translatable("message.xgeneration.cyclops.uncontrolled"), true);
        syncStatus(p, s, 0.85f);
    }

    // --- Slot 1: Aperture Gear Switch (25 / 50 / 75 / 100%) ---
    private static void cycleGear(ServerPlayer p, State s, int delta) {
        if (Cyclops.eyesClosed(p)) {
            warnNeedVisor(p);
            return;
        }
        s.gear = s.gear.step(delta);
        CyclopsFx.broadcastPose(p, delta >= 0 ? CyclopsFx.Pose.GEAR_UP : CyclopsFx.Pose.GEAR_DOWN, 10, s.gear.ordinal());
        p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.UI_BUTTON_CLICK.value(),
            SoundSource.PLAYERS, 0.7f, 0.85f + s.gear.ordinal() * 0.22f);
        p.displayClientMessage(Component.translatable("message.xgeneration.cyclops.gear", s.gear.percent), true);
        syncStatus(p, s, 0f);
    }

    // --- Slot 0 sneak press: Kinetic Recoil (X-Men '97 soft landing / reverse slide) ---
    private static void castKineticRecoil(ServerPlayer p, State s) {
        if (Cyclops.eyesClosed(p)) { warnNeedVisor(p); return; }
        long t = now(p);
        if (t < s.nextRecoil || s.overheated || t < s.cooldownUntil) {
            warnCooling(p, s);
            return;
        }
        Cyclops.Gear g = s.gear;
        Vec3 from = beamOrigin(p);
        Vec3 dir = p.getLookAngle().normalize();
        double reach = 14.0 + g.ordinal() * 3.0;
        Vec3 to = traceSolid(p, from, from.add(dir.scale(reach))).getLocation();

        float powerScale = 0.75f + g.ordinal() * 0.30f; // 0.75 .. 1.65
        Vec3 impulse = dir.scale(-0.95 * powerScale);
        double vy = Math.max(impulse.y, p.onGround() ? 0.32 : 0.42 * powerScale);
        p.setDeltaMovement(impulse.x, Mth.clamp(vy, -0.4, 1.15), impulse.z);
        p.hurtMarked = true;
        p.resetFallDistance();
        s.fallSafeUntil = t + 45;
        s.nextRecoil = t + 28;

        CyclopsFx.broadcastBeam(p, CyclopsFx.Kind.RECOIL_PULSE, List.of(from, to), 0.32f + g.ordinal() * 0.14f, 9, g.percent);
        CyclopsFx.broadcastPose(p, CyclopsFx.Pose.KINETIC_RECOIL, 18, g.ordinal());
        p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.GENERIC_EXPLODE, SoundSource.PLAYERS, 0.65f, 1.45f - g.ordinal() * 0.12f);
        damageAlongSegment(p, s, from, to, 0.55 + g.ordinal() * 0.18, 3.0f + g.damagePerHit * 0.45f, 0.95f + g.ordinal() * 0.25f, true, true, false);
        spawnImpactSparks(p.serverLevel(), to, 0.7f);

        float recoilHeat = 4.0f + g.ordinal() * 9.0f; // 4, 13, 22, 31
        addHeat(p, s, recoilHeat);
        if (s.heat >= Cyclops.MAX_HEAT - 0.001f) {
            settleLaserCooldown(p, s, true);
        }
        syncStatus(p, s, 0.42f);
    }

    // --- Slot 3 (Hold->Release): 3-Bounce Ricochet Geometry ---
    static List<Vec3> computeRicochetPath(Level level, Player p, Vec3 start, Vec3 initialDir, LivingEntity lockedTarget) {
        List<Vec3> points = new ArrayList<>(5);
        points.add(start);
        Vec3 cur = start;
        Vec3 dir = initialDir.normalize();
        double remaining = 64.0;

        for (int seg = 0; seg < 4 && remaining > 1.0; seg++) {
            double segLen = Math.min(remaining, seg == 0 ? 28.0 : 22.0);
            BlockHitResult hit = level.clip(new ClipContext(cur, cur.add(dir.scale(segLen)),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
            Vec3 end = hit.getLocation();
            points.add(end);
            double traveled = cur.distanceTo(end);
            remaining -= traveled;
            if (hit.getType() != HitResult.Type.BLOCK || seg == 3) break;

            // Mirror reflect across block face normal
            Direction face = hit.getDirection();
            Vec3 normal = Vec3.atLowerCornerOf(face.getNormal());
            Vec3 reflected = dir.subtract(normal.scale(2.0 * dir.dot(normal))).normalize();

            // Tactical Lock homing assist after bounce (up to 28 deg cone!)
            if (lockedTarget != null && lockedTarget.isAlive() && !lockedTarget.isRemoved()) {
                Vec3 toTarget = lockedTarget.getBoundingBox().getCenter().subtract(end);
                if (toTarget.lengthSqr() > 0.25) {
                    Vec3 aim = toTarget.normalize();
                    if (aim.dot(reflected) >= Math.cos(Math.toRadians(28.0)) && aim.dot(normal) > 0.05) {
                        reflected = aim;
                    }
                }
            }

            cur = end.add(normal.scale(0.06));
            dir = reflected;
        }
        return points;
    }

    private static void fireRicochet(ServerPlayer p, State s) {
        long t = now(p);
        if (t < s.cooldownUntil || s.overheated) { warnCooling(p, s); return; }
        Cyclops.Gear g = s.gear;
        LivingEntity locked = resolveLocked(p, s);
        List<Vec3> path = computeRicochetPath(p.serverLevel(), p, beamOrigin(p), p.getLookAngle().normalize(), locked);
        if (path.size() < 2) return;

        CyclopsFx.broadcastBeam(p, CyclopsFx.Kind.RICOCHET, path, Math.max(0.24f, g.beamRadius * 0.72f), 14, g.percent);
        CyclopsFx.broadcastPose(p, CyclopsFx.Pose.RICOCHET_FIRE, 12, g.ordinal());
        p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 1.0f, 1.35f);
        p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.BLAZE_SHOOT, SoundSource.PLAYERS, 0.75f, g.soundPitch);

        float[] bounceMult = {1.0f, 1.35f, 1.75f, 2.20f};
        Set<UUID> hitOnce = new HashSet<>();
        for (int i = 0; i < path.size() - 1; i++) {
            float mult = bounceMult[Math.min(i, bounceMult.length - 1)];
            float dmg = (6.0f + g.damagePerHit * 0.75f) * mult;
            damageAlongSegment(p, s, path.get(i), path.get(i + 1), Math.max(0.45, g.beamRadius * 0.85),
                dmg, 0.45f + g.ordinal() * 0.15f, i > 0, true, false, hitOnce);
            spawnImpactSparks(p.serverLevel(), path.get(i + 1), 0.45f);
        }

        float ricHeat = 6.0f + g.ordinal() * 14.0f; // 6, 20, 34, 48
        addHeat(p, s, ricHeat);
        settleLaserCooldown(p, s, s.heat >= Cyclops.MAX_HEAT - 0.001f);
        syncStatus(p, s, 0.30f);
    }

    // --- Slot 3 (Sneak + Tap): 80-Block Piercing Lance ---
    private static void firePiercingLance(ServerPlayer p, State s) {
        long t = now(p);
        if (t < s.cooldownUntil || s.overheated) { warnCooling(p, s); return; }
        Cyclops.Gear g = s.gear;
        Vec3 from = beamOrigin(p);
        Vec3 dir = p.getLookAngle().normalize();
        Vec3 to = traceSolid(p, from, from.add(dir.scale(80.0))).getLocation();

        CyclopsFx.broadcastBeam(p, CyclopsFx.Kind.LANCE, List.of(from, to), 0.16f + g.ordinal() * 0.04f, 14, g.percent);
        CyclopsFx.broadcastPose(p, CyclopsFx.Pose.PIERCING_LANCE, 14, g.ordinal());
        p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.WARDEN_SONIC_BOOM, SoundSource.PLAYERS, 0.75f, 1.65f);
        float dmg = 9.0f + g.damagePerHit * 1.15f;
        damageAlongSegment(p, s, from, to, 0.50, dmg, 0.55f, false, true, true);
        spawnImpactSparks(p.serverLevel(), to, 0.5f);

        float lanceHeat = 8.0f + g.ordinal() * 16.0f; // 8, 24, 40, 56
        addHeat(p, s, lanceHeat);
        settleLaserCooldown(p, s, s.heat >= Cyclops.MAX_HEAT - 0.001f);
        syncStatus(p, s, 0.38f);
    }

    // --- Slot 4: Wide-Angle Sweep (65 deg fan clearing crowds & projectiles) ---
    private static void castWideSweep(ServerPlayer p, State s) {
        if (Cyclops.eyesClosed(p)) { warnNeedVisor(p); return; }
        long t = now(p);
        if (t < s.nextSweep || t < s.cooldownUntil || s.overheated) { warnCooling(p, s); return; }
        Cyclops.Gear g = s.gear;
        Vec3 from = beamOrigin(p);
        Vec3 dir = p.getLookAngle().normalize();
        double range = 14.0 + g.ordinal() * 2.0; // 14..20 blocks
        Vec3 endCenter = from.add(dir.scale(range));

        // Send fan anchor + direction tip for 3D wide-sweep cone renderer
        CyclopsFx.broadcastBeam(p, CyclopsFx.Kind.WIDE_SWEEP, List.of(from, endCenter), (float) range, 12, g.percent);
        CyclopsFx.broadcastPose(p, CyclopsFx.Pose.WIDE_SWEEP, 14, g.ordinal());
        p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.WARDEN_SONIC_BOOM, SoundSource.PLAYERS, 0.85f, g.soundPitch);

        double cosHalf = Math.cos(Math.toRadians(34.0));
        AABB box = new AABB(from, from).inflate(range);
        // Destroy / deflect hostile projectiles in the cone
        for (Projectile proj : p.serverLevel().getEntitiesOfClass(Projectile.class, box, Entity::isAlive)) {
            if (proj.getOwner() == p) continue;
            Vec3 toProj = proj.position().subtract(from);
            if (toProj.lengthSqr() <= range * range && toProj.normalize().dot(dir) >= cosHalf) {
                p.serverLevel().sendParticles(ParticleTypes.CRIT, proj.getX(), proj.getY(), proj.getZ(), 5, 0.1, 0.1, 0.1, 0.08);
                proj.discard();
            }
        }
        float dmg = 5.0f + g.damagePerHit * 0.85f;
        float kb = 0.85f + g.ordinal() * 0.30f;
        for (LivingEntity target : p.serverLevel().getEntitiesOfClass(LivingEntity.class, box, e -> validTarget(p, e))) {
            Vec3 toTarget = target.getBoundingBox().getCenter().subtract(from);
            double dist = toTarget.length();
            if (dist > range || dist < 0.05) continue;
            Vec3 norm = toTarget.scale(1.0 / dist);
            if (norm.dot(dir) < cosHalf) continue;
            if (traceSolid(p, from, target.getBoundingBox().getCenter()).getType() != HitResult.Type.MISS) continue;
            applyOpticHit(p, s, target, norm, dmg, kb, true, false);
        }

        s.nextSweep = t + 36;
        float sweepHeat = 10.0f + g.ordinal() * 15.0f; // 10, 25, 40, 55
        addHeat(p, s, sweepHeat);
        settleLaserCooldown(p, s, s.heat >= Cyclops.MAX_HEAT - 0.001f);
        syncStatus(p, s, 0.48f);
    }

    // --- Slot 5 (Tap): Tactical Lock ---
    private static void castTacticalLock(ServerPlayer p, State s) {
        if (Cyclops.eyesClosed(p)) { warnNeedVisor(p); return; }
        long t = now(p);
        Vec3 from = p.getEyePosition();
        Vec3 dir = p.getLookAngle().normalize();
        double range = 42.0;
        LivingEntity best = null;
        double bestScore = -1.0;

        for (LivingEntity candidate : p.serverLevel().getEntitiesOfClass(LivingEntity.class,
            new AABB(from, from).inflate(range), e -> validTarget(p, e))) {
            Vec3 diff = candidate.getBoundingBox().getCenter().subtract(from);
            double dist = diff.length();
            if (dist > range || dist < 0.5) continue;
            double dot = diff.scale(1.0 / dist).dot(dir);
            if (dot < 0.90) continue;
            if (traceSolid(p, from, candidate.getBoundingBox().getCenter()).getType() != HitResult.Type.MISS) continue;
            double score = dot - dist * 0.002;
            if (score > bestScore) {
                bestScore = score;
                best = candidate;
            }
        }

        if (best == null || best.getUUID().equals(s.lockedUuid)) {
            if (s.lockedUuid != null) {
                s.lockedUuid = null;
                s.lockedEntityId = -1;
                s.lockUntil = 0;
                p.displayClientMessage(Component.translatable("message.xgeneration.cyclops.unlock"), true);
            } else {
                p.displayClientMessage(Component.translatable("message.xgeneration.cyclops.no_target"), true);
            }
        } else {
            s.lockedUuid = best.getUUID();
            s.lockedEntityId = best.getId();
            s.lockUntil = t + 240; // 12 seconds
            p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.65f, 1.45f);
            CyclopsFx.broadcastPose(p, CyclopsFx.Pose.TACTICAL_LOCK, 12, s.gear.ordinal());
            p.displayClientMessage(Component.translatable("message.xgeneration.cyclops.locked", best.getDisplayName()), true);
        }
        syncStatus(p, s, 0f);
    }

    // --- Slot 5 (Sneak + Tap): Thermal Vent Shockwave ---
    private static void castThermalVent(ServerPlayer p, State s) {
        if (Cyclops.eyesClosed(p)) { warnNeedVisor(p); return; }
        long t = now(p);
        if (t < s.nextVent) {
            p.displayClientMessage(Component.translatable("message.xgeneration.cyclops.vent_cd",
                Math.max(1, (s.nextVent - t + 19) / 20)), true);
            return;
        }
        if (s.heat < 15.0f) {
            p.displayClientMessage(Component.translatable("message.xgeneration.cyclops.vent_low"), true);
            return;
        }
        float ratio = Mth.clamp(s.heat / Cyclops.MAX_HEAT, 0.15f, 1.0f);
        double radius = 4.0 + ratio * 5.0; // 4..9 blocks
        float dmg = 4.0f + ratio * 16.0f;
        float kb = 0.7f + ratio * 1.1f;

        Vec3 center = p.position().add(0, 1.0, 0);
        CyclopsFx.broadcastBeam(p, CyclopsFx.Kind.VENT_RING, List.of(center, center.add(radius, 0, 0)), (float) radius, 16, Math.round(s.heat));
        CyclopsFx.broadcastPose(p, CyclopsFx.Pose.THERMAL_VENT, 18, s.gear.ordinal());
        p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.FIRE_EXTINGUISH, SoundSource.PLAYERS, 1.0f, 0.85f);
        p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.GENERIC_EXPLODE, SoundSource.PLAYERS, 0.7f, 1.25f);
        p.serverLevel().sendParticles(ParticleTypes.CLOUD, center.x, center.y, center.z, 24, radius * 0.35, 0.4, radius * 0.35, 0.08);
        p.serverLevel().sendParticles(RUBY_DUST, center.x, center.y, center.z, 32, radius * 0.45, 0.3, radius * 0.45, 0.05);

        for (LivingEntity target : p.serverLevel().getEntitiesOfClass(LivingEntity.class,
            new AABB(center, center).inflate(radius), e -> validTarget(p, e))) {
            Vec3 away = target.position().subtract(p.position());
            if (away.lengthSqr() > radius * radius) continue;
            Vec3 norm = away.lengthSqr() < 1e-4 ? new Vec3(0, 0, 1) : away.normalize();
            applyOpticHit(p, s, target, norm, dmg, kb, true, false);
        }

        // Clear 70% of current heat and slash overheat lockout!
        s.heat *= 0.30f;
        s.overheated = false;
        if (s.cooldownUntil > t) {
            s.cooldownUntil = t + Math.max(4, (s.cooldownUntil - t) / 4);
        }
        s.nextVent = t + 100; // 5s cooldown on Vent itself
        p.displayClientMessage(Component.translatable("message.xgeneration.cyclops.vented"), true);
        syncStatus(p, s, 0.45f);
    }

    // --- Slot 6: Visor Off · Full Power Ultimate ---
    private static void castVisorOff(ServerPlayer p, State s) {
        long t = now(p);
        if (s.visorChargeTicks > 0 || s.visorTorrentTicks > 0 || s.uncontrolledTicks > 0) return;
        if (Cyclops.eyesClosed(p)) {
            if (t < s.cooldownUntil) { warnCooling(p, s); return; }
            triggerUncontrolledBurst(p, s);
            return;
        }
        if (t < s.nextVisorOff || s.overheated || t < s.cooldownUntil) {
            long rem = Math.max(s.nextVisorOff - t, s.cooldownUntil - t);
            p.displayClientMessage(Component.translatable("message.xgeneration.cyclops.ult_cd", Math.max(1, (rem + 19) / 20)), true);
            return;
        }
        s.firingPrimary = false;
        s.aimingRicochet = false;
        s.visorChargeTicks = 9;   // 0.45s charge-up
        s.visorTorrentTicks = 48; // 2.4s torrent
        s.nextVisorOff = t + 360; // 18s ultimate cooldown
        CyclopsFx.broadcastPose(p, CyclopsFx.Pose.VISOR_OFF_CHARGE, 10, 3);
        p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.BEACON_POWER_SELECT, SoundSource.PLAYERS, 1.1f, 0.7f);
        p.displayClientMessage(Component.translatable("message.xgeneration.cyclops.visor_off"), true);
        syncStatus(p, s, 0.45f);
    }

    // --- Server Player Tick: Heat Cooling, Overheat Venting, Active Ultimate / Uncontrolled Bursts ---
    private static void onPlayerTick(TickEvent.PlayerTickEvent e) {
        if (e.phase != TickEvent.Phase.END || !(e.player instanceof ServerPlayer p)) return;
        State s = STATES.get(p);
        if (!p.isAlive() || p.isRemoved() || !Cyclops.worn(p)) {
            if (s != null) STATES.remove(p);
            return;
        }
        if (s!=null && s.primaryEntry!=null && s.primaryEntry.get()==null) {
            // The native ability instance was removed, so its held receipt is no longer valid.
            s.primaryEntry=null;
            s.primaryPress=PrimaryPress.NONE;
            if (s.firingPrimary) stopPrimary(p,s,false);
        }
        if (s == null) s = state(p);
        long t = now(p);

        if (t < s.fallSafeUntil) {
            p.resetFallDistance();
        }
        if (s.lockedUuid != null && (t >= s.lockUntil || resolveLocked(p, s) == null)) {
            s.lockedUuid = null;
            s.lockedEntityId = -1;
            s.lockUntil = 0;
        }

        // 1. Uncontrolled eyes-closed burst
        if (s.uncontrolledTicks > 0) {
            s.uncontrolledTicks--;
            Vec3 from = beamOrigin(p);
            Vec3 dir = p.getLookAngle().normalize();
            Vec3 to = traceSolid(p, from, from.add(dir.scale(44.0))).getLocation();
            CyclopsFx.broadcastBeam(p, CyclopsFx.Kind.VISOR_OFF, List.of(from, to), 1.15f, 3, 100);
            if (s.uncontrolledTicks % 4 == 0) {
                p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.BLAZE_SHOOT, SoundSource.PLAYERS, 0.85f, 0.65f);
                damageAlongSegment(p, s, from, to, 1.15, 13.0f, 1.35f, true, true, false);
                spawnImpactSparks(p.serverLevel(), to, 1.2f);
            }
            Vec3 push = dir.scale(-0.22);
            p.push(push.x, Math.max(-0.05, push.y * 0.6), push.z);
            p.hurtMarked = true;
            s.heat = Cyclops.MAX_HEAT;
            if (s.uncontrolledTicks == 0) {
                settleLaserCooldown(p, s, true);
            }
            syncStatus(p, s, 0.70f);
            return;
        }

        // 2. Visor Off Ultimate (charge -> 2.4s torrent -> 100 heat / 5s overheat CD)
        if (s.visorChargeTicks > 0) {
            s.visorChargeTicks--;
            Vec3 eye = beamOrigin(p);
            p.serverLevel().sendParticles(RUBY_DUST, eye.x, eye.y, eye.z, 6, 0.25, 0.25, 0.25, 0.02);
            if (s.visorChargeTicks == 0) {
                CyclopsFx.broadcastPose(p, CyclopsFx.Pose.VISOR_OFF_TORRENT, 50, 3);
                p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.WARDEN_SONIC_BOOM, SoundSource.PLAYERS, 1.35f, 0.68f);
            }
            syncStatus(p, s, 0.35f);
            return;
        }
        if (s.visorTorrentTicks > 0) {
            s.visorTorrentTicks--;
            Vec3 from = beamOrigin(p);
            Vec3 dir = p.getLookAngle().normalize();
            Vec3 eye = p.getEyePosition();
            BlockHitResult stop = traceSolid(p, eye, from.add(dir.scale(52.0)));
            Vec3 to = stop.getLocation();
            IceWallEntity shieldHit = null;
            if (IceWallEntity.hasRoundShields(p.level())) {
                double nearest = eye.distanceToSqr(to) + (stop.getType() == HitResult.Type.MISS ? 1e-8 : -1e-8);
                for (var shield : p.serverLevel().getEntitiesOfClass(IceWallEntity.class,
                        new AABB(eye,to).inflate(.001), v -> v.roundShield() && !v.isRemoved() && v.remainingTicks() > 0)) {
                    var contact = shield.shieldProjectileBox().clip(eye, stop.getLocation());
                    if (contact.isEmpty()) continue;
                    double distance = eye.distanceToSqr(contact.get());
                    if (distance >= nearest) continue;
                    nearest = distance;
                    shieldHit = shield;
                    to = contact.get();
                }
                if (shieldHit != null) shieldHit.damageRoundShield(24f);
            }
            // Trace from the eyes, not the visual muzzle, so close solid cover still wins.
            if (to.subtract(from).dot(dir) > .015)
                CyclopsFx.broadcastBeam(p, CyclopsFx.Kind.VISOR_OFF, List.of(from, to), 1.55f, 3, 100);
            if (s.visorTorrentTicks % 4 == 0) {
                p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.BLAZE_SHOOT, SoundSource.PLAYERS, 1.0f, 0.60f);
                if (shieldHit == null && to.subtract(from).dot(dir) > .015)
                    damageAlongSegment(p, s, from, to, 1.60, 16.0f, 1.55f, true, true, true);
                spawnImpactSparks(p.serverLevel(), to, 1.6f);
            }
            // Heavy kinetic recoil slide during ultimate!
            Vec3 push = dir.scale(-0.26);
            p.push(push.x, Math.max(-0.06, push.y * 0.55), push.z);
            p.hurtMarked = true;
            if (dir.y < -0.5) {
                p.resetFallDistance();
                s.fallSafeUntil = t + 30;
            }
            s.heat = Math.min(Cyclops.MAX_HEAT, s.heat + 2.6f);
            if (s.visorTorrentTicks == 0) {
                s.heat = Cyclops.MAX_HEAT;
                settleLaserCooldown(p, s, true);
                CyclopsFx.broadcastPose(p, CyclopsFx.Pose.NONE, 0, s.gear.ordinal());
            }
            syncStatus(p, s, 0.85f);
            return;
        }

        // 3. Passive heat cooling & overheat steam venting
        if (!s.firingPrimary) {
            if (s.overheated) {
                long rem = s.cooldownUntil - t;
                if (rem <= 0) {
                    s.overheated = false;
                    s.heat = 0.0f;
                    p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.5f, 1.3f);
                } else {
                    s.heat = Math.max(0.0f, (rem / (float) Cyclops.OVERHEAT_COOLDOWN_TICKS) * Cyclops.MAX_HEAT);
                    if (rem % 6 == 0) {
                        Vec3 eye = beamOrigin(p);
                        p.serverLevel().sendParticles(ParticleTypes.SMOKE, eye.x, eye.y, eye.z, 2, 0.14, 0.08, 0.14, 0.01);
                    }
                }
            } else if (s.heat > 0.0f && t >= s.idleCoolStart) {
                s.heat = Math.max(0.0f, s.heat - 0.70f); // 14 heat/s natural cooling
            }
        }

        if (++s.syncTick >= 4) {
            s.syncTick = 0;
            syncStatus(p, s, 0f);
        }
    }

    // --- Heat & Cooldown Helpers ---
    private static void addHeat(ServerPlayer p, State s, float amount) {
        s.heat = Mth.clamp(s.heat + amount, 0.0f, Cyclops.MAX_HEAT);
        s.idleCoolStart = now(p) + 12; // 0.6s pause before passive cooling begins
    }

    private static void settleLaserCooldown(ServerPlayer p, State s, boolean overheat) {
        long t = now(p);
        if (overheat || s.heat >= Cyclops.MAX_HEAT - 0.001f) {
            s.heat = Cyclops.MAX_HEAT;
            s.overheated = true;
            s.cooldownUntil = t + Cyclops.OVERHEAT_COOLDOWN_TICKS; // Exact 5.0 seconds
            p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.FIRE_EXTINGUISH, SoundSource.PLAYERS, 0.9f, 1.15f);
            p.displayClientMessage(Component.translatable("message.xgeneration.cyclops.overheat"), true);
        } else {
            int cd = Cyclops.cooldownForHeat(s.heat);
            s.cooldownUntil = Math.max(s.cooldownUntil, t + cd);
        }
    }

    private static void warnNeedVisor(ServerPlayer p) {
        p.displayClientMessage(Component.translatable("message.xgeneration.cyclops.need_visor"), true);
    }

    private static void warnCooling(ServerPlayer p, State s) {
        long rem = Math.max(1L, s.cooldownUntil - now(p));
        String sec = String.format(java.util.Locale.ROOT, "%.1f", rem / 20.0);
        p.displayClientMessage(Component.translatable(
            s.overheated ? "message.xgeneration.cyclops.overheat_wait" : "message.xgeneration.cyclops.cooling", sec), true);
    }

    private static void syncStatus(ServerPlayer p, State s, float shake) {
        int cd = (int) Math.max(0L, s.cooldownUntil - now(p));
        int visorOpen = s.visorChargeTicks + s.visorTorrentTicks + s.uncontrolledTicks;
        CyclopsFx.sendStatus(p, s.gear.ordinal(), s.heat, cd, s.overheated,
            s.firingPrimary || s.visorTorrentTicks > 0 || s.uncontrolledTicks > 0,
            s.aimingRicochet, s.lockedEntityId, visorOpen, shake);
    }

    // --- Damage, Wall-Slam, and Trace Helpers ---
    private static Vec3 beamOrigin(Player p) {
        return p.getEyePosition().add(p.getLookAngle().scale(0.35));
    }

    private static BlockHitResult traceSolid(Player p, Vec3 from, Vec3 to) {
        return p.level().clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
    }

    private static LivingEntity resolveLocked(ServerPlayer p, State s) {
        if (s.lockedUuid == null) return null;
        Entity e = p.serverLevel().getEntity(s.lockedUuid);
        if (e instanceof LivingEntity liv && liv.isAlive() && !liv.isRemoved() && liv.level() == p.level()) {
            s.lockedEntityId = liv.getId();
            return liv;
        }
        return null;
    }

    private static boolean validTarget(ServerPlayer p, LivingEntity e) {
        if (e == null || e == p || !e.isAlive() || e.isSpectator() || e.isInvulnerable() || e.level() != p.level()) return false;
        if (e instanceof Player pl && pl.isCreative()) return false;
        if (e.isAlliedTo(p) || p.isAlliedTo(e)) return false;
        if (e instanceof OwnableEntity tame && p.getUUID().equals(tame.getOwnerUUID())) return false;
        return true;
    }

    private static void damageAlongSegment(ServerPlayer p, State s, Vec3 from, Vec3 to, double radius,
                                           float damage, float knockback, boolean wallSlam, boolean breakProj, boolean pierceShield) {
        damageAlongSegment(p, s, from, to, radius, damage, knockback, wallSlam, breakProj, pierceShield, new HashSet<>());
    }

    private static void damageAlongSegment(ServerPlayer p, State s, Vec3 from, Vec3 to, double radius,
                                           float damage, float knockback, boolean wallSlam, boolean breakProj,
                                           boolean pierceShield, Set<UUID> visited) {
        Vec3 delta = to.subtract(from);
        double len = delta.length();
        if (len < 0.05) return;
        Vec3 axis = delta.scale(1.0 / len);
        ServerLevel level = p.serverLevel();
        AABB broad = new AABB(from, to).inflate(radius + 0.5);

        if (breakProj) {
            for (Projectile proj : level.getEntitiesOfClass(Projectile.class, broad, Entity::isAlive)) {
                if (proj.getOwner() == p) continue;
                double along = Mth.clamp(proj.position().subtract(from).dot(axis), 0.0, len);
                Vec3 closest = from.add(axis.scale(along));
                if (closest.distanceToSqr(proj.position()) <= (radius + 0.65) * (radius + 0.65)) {
                    level.sendParticles(ParticleTypes.CRIT, proj.getX(), proj.getY(), proj.getZ(), 4, 0.08, 0.08, 0.08, 0.08);
                    proj.discard();
                }
            }
        }

        List<LivingEntity> mobs = level.getEntitiesOfClass(LivingEntity.class, broad, e -> validTarget(p, e));
        mobs.sort(Comparator.comparingDouble(m -> m.distanceToSqr(from)));
        for (LivingEntity target : mobs) {
            if (!visited.add(target.getUUID())) continue;
            AABB box = target.getBoundingBox().inflate(radius * 0.65);
            double along = Mth.clamp(box.getCenter().subtract(from).dot(axis), 0.0, len);
            Vec3 core = from.add(axis.scale(along));
            Vec3 contact = new Vec3(Mth.clamp(core.x, box.minX, box.maxX),
                Mth.clamp(core.y, box.minY, box.maxY), Mth.clamp(core.z, box.minZ, box.maxZ));
            if (core.distanceToSqr(contact) > radius * radius + 0.12) continue;
            applyOpticHit(p, s, target, axis, damage, knockback, wallSlam, pierceShield);
        }
    }

    private static void applyOpticHit(ServerPlayer p, State s, LivingEntity target, Vec3 dir,
                                      float baseDamage, float knockback, boolean wallSlam, boolean pierceShield) {
        if (XavierAbility.inDuel(p, target)) {
            XavierAbility.opponentSpell(p, target, baseDamage);
            return;
        }
        float dmg = baseDamage;
        if (s.lockedUuid != null && s.lockedUuid.equals(target.getUUID())) {
            dmg *= 1.25f;
        }
        var holder = p.serverLevel().registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).getHolder(Cyclops.OPTIC_DAMAGE);
        DamageSource src = holder.map(h -> new DamageSource(h, p)).orElseGet(() -> p.damageSources().indirectMagic(p, p));
        if (pierceShield && target instanceof Player tp && tp.isBlocking()) {
            tp.disableShield(true);
        }
        target.invulnerableTime = Math.min(target.invulnerableTime, 3);
        if (target.hurt(src, dmg)) {
            target.push(dir.x * knockback, Math.max(0.18, dir.y * knockback * 0.45 + 0.16), dir.z * knockback);
            target.hurtMarked = true;
            // Wall-slam bonus when slammed directly into a solid block behind the target!
            if (wallSlam && knockback >= 0.7f) {
                BlockPos behind = BlockPos.containing(target.position().add(dir.x * 1.15, 0.6, dir.z * 1.15));
                if (!p.serverLevel().getBlockState(behind).getCollisionShape(p.serverLevel(), behind).isEmpty()) {
                    target.invulnerableTime = 0;
                    target.hurt(src, dmg * 0.40f);
                    p.serverLevel().playSound(null, behind, SoundEvents.ANVIL_LAND, SoundSource.PLAYERS, 0.45f, 1.35f);
                    p.serverLevel().sendParticles(RUBY_DUST, target.getX(), target.getY() + 0.9, target.getZ(), 10, 0.3, 0.3, 0.3, 0.04);
                }
            }
        }
    }

    private static void spawnImpactSparks(ServerLevel level, Vec3 at, float radius) {
        level.sendParticles(RUBY_DUST, at.x, at.y, at.z, 8, radius * 0.3, radius * 0.3, radius * 0.3, 0.04);
        level.sendParticles(CORE_DUST, at.x, at.y, at.z, 4, radius * 0.2, radius * 0.2, radius * 0.2, 0.03);
        level.sendParticles(ParticleTypes.FLAME, at.x, at.y, at.z, 3, 0.12, 0.12, 0.12, 0.05);
    }

    private static void clear(ServerPlayer p) { STATES.remove(p); }
    private static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) { if (e.getEntity() instanceof ServerPlayer p) clear(p); }
    private static void onChangedDim(PlayerEvent.PlayerChangedDimensionEvent e) { if (e.getEntity() instanceof ServerPlayer p) clear(p); }
    private static void onDeath(LivingDeathEvent e) { if (e.getEntity() instanceof ServerPlayer p) clear(p); }
    private static void onServerStop(ServerStoppingEvent e) { STATES.clear(); }
}
