package dev.xgeneration.quicksilver;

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
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.ForgeMod;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingEntityUseItemEvent;
import net.minecraftforge.event.entity.living.LivingFallEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.threetag.palladium.power.IPowerHolder;
import net.threetag.palladium.power.ability.Ability;
import net.threetag.palladium.power.ability.AbilityInstance;
import net.threetag.palladium.util.property.IntegerProperty;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * 6-slot Palladium ability implementation for Movie Quicksilver:
 *   0: Speed Gear (NORMAL / 1-DASH / 2-SONIC / 3-SUPERSONIC) + Water-Run + Wall-Run + Momentum
 *   1: Rapid Afterimage Blitz (tap) / Flash-Through Line Strike (sneak + tap)
 *   2: Sonic Vortex (hold: swirling cyclone, pulls enemies, flings projectiles, puts out fires)
 *   3: Phase Vibration (2.5s physical/projectile intangibility + safe 1-2 block wall phasing)
 *   4: Mach Slam (consumes Momentum for scaling sonic shockwave cone & projectile shatter, zero block damage)
 *   5: Bullet Time · Time in a Bottle (6s / 8s with goggles: 95% time-slow dome, hand-deflect frozen projectiles,
 *      stack delayed damage that detonates simultaneously when time resumes, and high-speed rescue carry!)
 */
public final class QuicksilverAbility extends Ability {
    private static final DeferredRegister<Ability> REG =
        DeferredRegister.create(Ability.REGISTRY.getRegistryKey(), XGeneration.ID);
    private static final IntegerProperty SLOT =
        (IntegerProperty) new IntegerProperty("slot").configurable("Quicksilver skill slot");

    private static final UUID SPEED_MOD_UUID = UUID.fromString("6f48c9a1-2e54-4f88-a2b7-9c12015a7701");
    private static final UUID STEP_MOD_UUID = UUID.fromString("6f48c9a1-2e54-4f88-a2b7-9c12015a7702");

    private static final DustParticleOptions SILVER_DUST = new DustParticleOptions(new Vector3f(0.80f, 0.90f, 1.0f), 1.1f);
    private static final DustParticleOptions CYAN_DUST = new DustParticleOptions(new Vector3f(0.32f, 0.84f, 1.0f), 1.25f);

    private static final Map<ServerPlayer, State> STATES = new WeakHashMap<>();

    private static final class SavedProj {
        final Projectile proj;
        Vec3 velocity;
        boolean deflected;
        final boolean origNoGravity;

        SavedProj(Projectile proj, Vec3 velocity, boolean origNoGravity) {
            this.proj = proj;
            this.velocity = velocity;
            this.origNoGravity = origNoGravity;
        }
    }

    private static final class DelayedHit {
        final LivingEntity target;
        float totalDamage;
        int hitCount;
        Vec3 knockDir = Vec3.ZERO;

        DelayedHit(LivingEntity target) {
            this.target = target;
        }
    }

    private static final class FlashPop {
        final LivingEntity target;
        final float damage;
        final Vec3 pushDir;
        int ticksLeft;

        FlashPop(LivingEntity target, float damage, Vec3 pushDir, int ticksLeft) {
            this.target = target;
            this.damage = damage;
            this.pushDir = pushDir;
            this.ticksLeft = ticksLeft;
        }
    }

    private static final class State {
        Quicksilver.Gear gear = Quicksilver.Gear.NORMAL;
        float momentum = 0.0f;
        Vec3 lastPos;

        long nextBlitz;
        long nextPhase;
        long nextMach;
        long nextBulletTime;
        long lastActionTick = Long.MIN_VALUE;
        int lastActionSlot = -1;

        // Multi-angle Rapid Blitz state
        UUID blitzTargetUuid;
        int blitzHitsLeft;
        int blitzTickGap;
        Vec3 blitzReturnPos;

        // Flash-Through delayed pops
        final List<FlashPop> flashPops = new ArrayList<>();

        // Sonic Vortex held state
        boolean vortexHeld;
        int vortexTicks;

        // Phase Vibration state
        int phaseTicks;
        int phaseWallCooldown;

        // Bullet Time ("Time in a Bottle") state
        int bulletTimeTicks;
        int bulletTimeMax;
        final Map<UUID, SavedProj> frozenProjectiles = new HashMap<>();
        final Set<UUID> frozenMobs = new HashSet<>();
        final Map<UUID, DelayedHit> delayedHits = new HashMap<>();
        UUID carryingUuid;

        int afterimageTick;
        int syncTick;
    }

    public QuicksilverAbility() {
        withProperty(SLOT, 0);
    }

    public static void init(IEventBus modBus) {
        REG.register("quicksilver_power", QuicksilverAbility::new);
        REG.register(modBus);
        QuicksilverFx.register();
        var forge = MinecraftForge.EVENT_BUS;
        forge.addListener(QuicksilverAbility::onPlayerTick);
        forge.addListener(QuicksilverAbility::onLivingAttack);
        forge.addListener(QuicksilverAbility::onLivingFall);
        forge.addListener(QuicksilverAbility::onUseItemStart);
        forge.addListener(QuicksilverAbility::onEntityInteract);
        forge.addListener(QuicksilverAbility::onRightClickItem);
        forge.addListener(QuicksilverAbility::onLogout);
        forge.addListener(QuicksilverAbility::onChangedDim);
        forge.addListener(QuicksilverAbility::onDeath);
        forge.addListener(QuicksilverAbility::onServerStopping);
    }

    private static State state(ServerPlayer p) {
        return STATES.computeIfAbsent(p, k -> new State());
    }

    // --- Public helpers for QA & external hooks ---
    public static Quicksilver.Gear getGear(ServerPlayer p) {
        State st = STATES.get(p);
        return st == null ? Quicksilver.Gear.NORMAL : st.gear;
    }

    public static void setGear(ServerPlayer p, Quicksilver.Gear gear) {
        State st = state(p);
        st.gear = gear;
        applyAttributes(p, st);
        sync(p, st);
    }

    public static float getMomentum(ServerPlayer p) {
        State st = STATES.get(p);
        return st == null ? 0f : st.momentum;
    }

    public static void setMomentum(ServerPlayer p, float value) {
        State st = state(p);
        st.momentum = Mth.clamp(value, 0f, Quicksilver.MAX_MOMENTUM);
        sync(p, st);
    }

    public static boolean isInBulletTime(ServerPlayer p) {
        State st = STATES.get(p);
        return st != null && st.bulletTimeTicks > 0;
    }

    public static boolean isPhasing(ServerPlayer p) {
        State st = STATES.get(p);
        return st != null && st.phaseTicks > 0;
    }

    public static int delayedHitCount(ServerPlayer p) {
        State st = STATES.get(p);
        if (st == null) return 0;
        int sum = 0;
        for (DelayedHit h : st.delayedHits.values()) sum += h.hitCount;
        return sum;
    }

    public static void triggerSkillForTest(ServerPlayer p, int slot, boolean sneak) {
        State st = state(p);
        long now = p.serverLevel().getGameTime();
        switch (slot) {
            case 0 -> stepGear(p, st, sneak ? -1 : 1);
            case 1 -> {
                if (sneak) performFlashThrough(p, st, now);
                else startRapidBlitz(p, st, now);
            }
            case 2 -> {
                st.vortexHeld = true;
                tickSonicVortex(p, st, now);
                st.vortexHeld = false;
            }
            case 3 -> startPhaseVibration(p, st, now);
            case 4 -> performMachSlam(p, st, now);
            case 5 -> toggleBulletTime(p, st, now);
        }
    }

    // ==================== PALLADIUM LIFECYCLE ====================
    @Override
    public void firstTick(LivingEntity entity, AbilityInstance entry, IPowerHolder holder, boolean enabled) {
        if (!enabled || !(entity instanceof ServerPlayer p)) return;
        int slot = entry.getProperty(SLOT);
        State st = state(p);
        long now = p.serverLevel().getGameTime();

        if (slot == 2) {
            st.vortexHeld = true;
            st.vortexTicks = 0;
            QuicksilverFx.broadcastPose(p, QuicksilverFx.Pose.VORTEX_SPIN, 14, st.gear.ordinal(), st.bulletTimeTicks > 0);
            return;
        }

        // Guard against double-firing in same tick
        if (st.lastActionTick == now && st.lastActionSlot == slot) return;
        st.lastActionTick = now;
        st.lastActionSlot = slot;

        switch (slot) {
            case 0 -> stepGear(p, st, p.isShiftKeyDown() ? -1 : 1);
            case 1 -> {
                if (p.isShiftKeyDown()) performFlashThrough(p, st, now);
                else startRapidBlitz(p, st, now);
            }
            case 3 -> startPhaseVibration(p, st, now);
            case 4 -> performMachSlam(p, st, now);
            case 5 -> toggleBulletTime(p, st, now);
        }
    }

    @Override
    public void tick(LivingEntity entity, AbilityInstance entry, IPowerHolder holder, boolean enabled) {
        if (!(entity instanceof ServerPlayer p)) return;
        int slot = entry.getProperty(SLOT);
        if (slot == 2) {
            State st = state(p);
            st.vortexHeld = enabled;
        }
    }

    @Override
    public void lastTick(LivingEntity entity, AbilityInstance entry, IPowerHolder holder, boolean enabled) {
        if (!(entity instanceof ServerPlayer p)) return;
        int slot = entry.getProperty(SLOT);
        State st = STATES.get(p);
        if (st != null && slot == 2) {
            st.vortexHeld = false;
        }
    }

    // ==================== SLOT 0: SPEED GEAR ====================
    private static void stepGear(ServerPlayer p, State st, int delta) {
        st.gear = st.gear.step(delta);
        applyAttributes(p, st);
        float pitch = 0.85f + st.gear.tier * 0.25f;
        p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.75f, pitch);
        p.displayClientMessage(Component.translatable("message.xgeneration.quicksilver.gear", st.gear.label()), true);
        if (st.gear.tier >= 2) {
            QuicksilverFx.broadcastFx(p.serverLevel(), QuicksilverFx.FxKind.AFTERIMAGE, p.getId(),
                p.position(), p.position(), p.getYRot(), 1.0f, 10);
        }
        sync(p, st);
    }

    private static void applyAttributes(ServerPlayer p, State st) {
        AttributeInstance speed = p.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) {
            speed.removeModifier(SPEED_MOD_UUID);
            double bonus = st.gear.speedBonus + (st.bulletTimeTicks > 0 ? 0.10 : 0.0);
            if (bonus > 0.001) {
                speed.addTransientModifier(new AttributeModifier(SPEED_MOD_UUID, "Quicksilver Speed Gear",
                    bonus, AttributeModifier.Operation.ADDITION));
            }
        }
        AttributeInstance step = p.getAttribute(ForgeMod.STEP_HEIGHT_ADDITION.get());
        if (step != null) {
            step.removeModifier(STEP_MOD_UUID);
            float stepVal = st.gear.stepBonus;
            if (stepVal > 0.01f) {
                step.addTransientModifier(new AttributeModifier(STEP_MOD_UUID, "Quicksilver Step Assist",
                    stepVal, AttributeModifier.Operation.ADDITION));
            }
        }
    }

    private static void clearAttributes(ServerPlayer p) {
        AttributeInstance speed = p.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) speed.removeModifier(SPEED_MOD_UUID);
        AttributeInstance step = p.getAttribute(ForgeMod.STEP_HEIGHT_ADDITION.get());
        if (step != null) step.removeModifier(STEP_MOD_UUID);
    }

    // ==================== SLOT 1: RAPID AFTERIMAGE BLITZ / FLASH-THROUGH ====================
    private static void startRapidBlitz(ServerPlayer p, State st, long now) {
        if (now < st.nextBlitz) {
            p.displayClientMessage(Component.translatable("message.xgeneration.quicksilver.cd",
                String.format(java.util.Locale.ROOT, "%.1f", (st.nextBlitz - now) / 20.0)), true);
            return;
        }
        LivingEntity target = findLookTarget(p, 14.5, 0.72);
        if (target == null) {
            // If no lock target in crosshair, perform a snappy short sonic dash forward!
            performFlashThrough(p, st, now);
            return;
        }
        st.blitzTargetUuid = target.getUUID();
        st.blitzHitsLeft = 5;
        st.blitzTickGap = 0;
        st.blitzReturnPos = p.position();
        st.nextBlitz = now + 70; // 3.5s CD
        st.momentum = Math.min(Quicksilver.MAX_MOMENTUM, st.momentum + 16.0f);
        QuicksilverFx.broadcastPose(p, QuicksilverFx.Pose.RAPID_PUNCH, 14, st.gear.ordinal(), st.bulletTimeTicks > 0);
        p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.85f, 1.85f);
        sync(p, st);
    }

    private static void tickRapidBlitz(ServerPlayer p, State st) {
        if (st.blitzHitsLeft <= 0 || st.blitzTargetUuid == null) return;
        if (st.blitzTickGap > 0) {
            st.blitzTickGap--;
            return;
        }
        ServerLevel lvl = p.serverLevel();
        Entity ent = lvl.getEntity(st.blitzTargetUuid);
        if (!(ent instanceof LivingEntity target) || !target.isAlive() || target.distanceToSqr(p) > 24 * 24) {
            st.blitzHitsLeft = 0;
            st.blitzTargetUuid = null;
            return;
        }

        int stepIdx = 5 - st.blitzHitsLeft;
        double angle = (stepIdx * 2.25) + p.getYRot() * Mth.DEG_TO_RAD;
        double rad = Math.max(1.35, target.getBbWidth() * 0.9 + 0.85);
        Vec3 candidate = new Vec3(target.getX() + Math.cos(angle) * rad, target.getY(), target.getZ() + Math.sin(angle) * rad);
        Vec3 prevPos = p.position();

        if (isSafeStandPos(lvl, candidate)) {
            Vec3 toTarget = target.position().subtract(candidate);
            float yaw = (float) (Mth.atan2(-toTarget.x, toTarget.z) * Mth.RAD_TO_DEG);
            p.connection.teleport(candidate.x, candidate.y, candidate.z, yaw, 4.0f);
        }

        QuicksilverFx.broadcastFx(lvl, QuicksilverFx.FxKind.AFTERIMAGE, p.getId(), prevPos, prevPos, p.getYRot(), 1.0f, 14);
        QuicksilverFx.broadcastFx(lvl, QuicksilverFx.FxKind.BLITZ_STREAK, p.getId(),
            prevPos.add(0, 1.0, 0), target.position().add(0, target.getBbHeight() * 0.55, 0), p.getYRot(), 0.22f, 10);

        float dmg = 3.6f + st.momentum * 0.03f;
        Vec3 push = target.position().subtract(p.position()).normalize().scale(stepIdx == 4 ? 0.9 : 0.25);
        applyQuicksilverHit(p, st, target, dmg, push);

        lvl.playSound(null, target.blockPosition(), SoundEvents.PLAYER_ATTACK_SWEEP, SoundSource.PLAYERS, 0.9f, 1.45f + stepIdx * 0.12f);
        lvl.sendParticles(CYAN_DUST, target.getX(), target.getY() + target.getBbHeight() * 0.55, target.getZ(), 8, 0.35, 0.35, 0.35, 0.06);

        st.blitzHitsLeft--;
        st.blitzTickGap = 2;
        if (st.blitzHitsLeft <= 0) {
            st.blitzTargetUuid = null;
        }
    }

    private static void performFlashThrough(ServerPlayer p, State st, long now) {
        if (now < st.nextBlitz) {
            p.displayClientMessage(Component.translatable("message.xgeneration.quicksilver.cd",
                String.format(java.util.Locale.ROOT, "%.1f", (st.nextBlitz - now) / 20.0)), true);
            return;
        }
        ServerLevel lvl = p.serverLevel();
        Vec3 start = p.position();
        Vec3 look = p.getLookAngle();
        Vec3 horiz = new Vec3(look.x, look.y * 0.28, look.z);
        if (horiz.lengthSqr() < 1e-4) horiz = Vec3.directionFromRotation(0, p.getYRot());
        horiz = horiz.normalize();

        double maxDist = 18.0;
        Vec3 endEye = p.getEyePosition().add(horiz.scale(maxDist));
        HitResult hit = lvl.clip(new ClipContext(p.getEyePosition(), endEye, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        double dist = hit.getType() == HitResult.Type.MISS ? maxDist : Math.max(1.5, hit.getLocation().distanceTo(p.getEyePosition()) - 1.1);
        Vec3 dest = start.add(horiz.scale(dist));
        // Find safest landing spot stepping backwards if needed
        while (dist > 1.2 && !isSafeStandPos(lvl, dest)) {
            dist -= 0.8;
            dest = start.add(horiz.scale(dist));
        }

        // Spawn 4 afterimages along the corridor
        for (int i = 0; i < 4; i++) {
            Vec3 ghostPos = start.lerp(dest, i / 4.0);
            QuicksilverFx.broadcastFx(lvl, QuicksilverFx.FxKind.AFTERIMAGE, p.getId(), ghostPos, ghostPos, p.getYRot(), 1.0f, 16);
        }
        QuicksilverFx.broadcastFx(lvl, QuicksilverFx.FxKind.BLITZ_STREAK, p.getId(),
            start.add(0, 1.0, 0), dest.add(0, 1.0, 0), p.getYRot(), 0.42f, 14);
        QuicksilverFx.broadcastPose(p, QuicksilverFx.Pose.FLASH_THROUGH, 12, st.gear.ordinal(), st.bulletTimeTicks > 0);

        // Tag every enemy along corridor for a dramatic 8-tick delayed sonic pop!
        AABB box = new AABB(start, dest).inflate(2.4);
        float popDmg = 10.0f + st.momentum * 0.08f;
        int hitCnt = 0;
        for (LivingEntity mob : lvl.getEntitiesOfClass(LivingEntity.class, box, e -> validTarget(p, e))) {
            if (distanceToSegment(mob.position().add(0, mob.getBbHeight() * 0.5, 0), start.add(0, 1, 0), dest.add(0, 1, 0)) <= 2.35) {
                hitCnt++;
                if (st.bulletTimeTicks > 0) {
                    applyQuicksilverHit(p, st, mob, popDmg, horiz.scale(1.1).add(0, 0.45, 0));
                } else {
                    mob.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 12, 6, false, false));
                    st.flashPops.add(new FlashPop(mob, popDmg, horiz.scale(1.15).add(0, 0.48, 0), 8));
                    lvl.sendParticles(SILVER_DUST, mob.getX(), mob.getY() + 1.0, mob.getZ(), 10, 0.35, 0.45, 0.35, 0.04);
                }
            }
        }

        p.connection.teleport(dest.x, dest.y, dest.z, p.getYRot(), p.getXRot());
        p.fallDistance = 0f;
        st.nextBlitz = now + 75;
        st.momentum = Math.min(Quicksilver.MAX_MOMENTUM, st.momentum + 14.0f + hitCnt * 4.0f);
        lvl.playSound(null, BlockPos.containing(dest), SoundEvents.TRIDENT_RIPTIDE_3, SoundSource.PLAYERS, 1.05f, 1.65f);
        sync(p, st);
    }

    // ==================== SLOT 2: SONIC VORTEX (HELD) ====================
    private static void tickSonicVortex(ServerPlayer p, State st, long now) {
        ServerLevel lvl = p.serverLevel();
        st.vortexTicks++;
        Vec3 center = p.position();
        double radius = 8.0;

        if (st.vortexTicks % 4 == 1) {
            QuicksilverFx.broadcastFx(lvl, QuicksilverFx.FxKind.VORTEX_CYCLONE, p.getId(),
                center, center, p.getYRot(), (float) radius, 10);
            QuicksilverFx.broadcastPose(p, QuicksilverFx.Pose.VORTEX_SPIN, 10, st.gear.ordinal(), st.bulletTimeTicks > 0);
        }
        if (st.vortexTicks % 6 == 1) {
            lvl.playSound(null, p.blockPosition(), SoundEvents.ELYTRA_FLYING, SoundSource.PLAYERS, 0.45f, 1.55f);
            lvl.sendParticles(ParticleTypes.CLOUD, center.x, center.y + 0.5, center.z, 6, 2.2, 0.6, 2.2, 0.14);
        }

        // Swirl & shear hostile mobs within 8 blocks
        for (LivingEntity mob : lvl.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(radius), e -> validTarget(p, e))) {
            Vec3 rel = mob.position().subtract(center);
            double dist = Math.max(0.5, rel.horizontalDistance());
            if (dist > radius) continue;
            Vec3 tangent = new Vec3(-rel.z / dist, 0.0, rel.x / dist);
            Vec3 pullIn = new Vec3(-rel.x / dist, 0.0, -rel.z / dist);
            Vec3 vel = tangent.scale(0.52).add(pullIn.scale(dist > 2.4 ? 0.26 : -0.08)).add(0, 0.14, 0);
            if (st.bulletTimeTicks <= 0) {
                mob.setDeltaMovement(vel);
                mob.hurtMarked = true;
            }
            if (st.vortexTicks % 5 == 0) {
                applyQuicksilverHit(p, st, mob, 2.2f, tangent.scale(0.5).add(0, 0.25, 0));
            }
        }

        // Fling incoming hostile projectiles back outward!
        for (Projectile proj : lvl.getEntitiesOfClass(Projectile.class, p.getBoundingBox().inflate(radius),
            pr -> pr.isAlive() && pr.getOwner() != p)) {
            Vec3 out = proj.position().subtract(center).normalize().scale(Math.max(1.3, proj.getDeltaMovement().length() * 1.25));
            proj.setOwner(p);
            proj.setDeltaMovement(out.x, Math.max(0.12, out.y), out.z);
            proj.hurtMarked = true;
            lvl.sendParticles(CYAN_DUST, proj.getX(), proj.getY(), proj.getZ(), 5, 0.15, 0.15, 0.15, 0.04);
        }

        // Extinguish nearby fires & burning entities (classic rescue detail!)
        if (st.vortexTicks % 8 == 0) {
            BlockPos bp = p.blockPosition();
            for (BlockPos pos : BlockPos.betweenClosed(bp.offset(-7, -2, -7), bp.offset(7, 3, 7))) {
                BlockState bs = lvl.getBlockState(pos);
                if (bs.is(Blocks.FIRE) || bs.is(Blocks.SOUL_FIRE)) {
                    lvl.removeBlock(pos, false);
                }
            }
            for (LivingEntity ent : lvl.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(radius), Entity::isOnFire)) {
                ent.clearFire();
            }
        }

        st.momentum = Math.min(Quicksilver.MAX_MOMENTUM, st.momentum + 0.85f);
    }

    // ==================== SLOT 3: PHASE VIBRATION & WALL PHASING ====================
    private static void startPhaseVibration(ServerPlayer p, State st, long now) {
        if (now < st.nextPhase) {
            p.displayClientMessage(Component.translatable("message.xgeneration.quicksilver.cd",
                String.format(java.util.Locale.ROOT, "%.1f", (st.nextPhase - now) / 20.0)), true);
            return;
        }
        st.phaseTicks = 50; // 2.5s
        st.nextPhase = now + 150; // 7.5s CD
        QuicksilverFx.broadcastPose(p, QuicksilverFx.Pose.PHASE_VIBRATE, 50, st.gear.ordinal(), st.bulletTimeTicks > 0);
        p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.BEACON_ACTIVATE, SoundSource.PLAYERS, 0.8f, 1.85f);
        p.displayClientMessage(Component.translatable("message.xgeneration.quicksilver.phase_on"), true);
        sync(p, st);
    }

    private static void tickPhaseVibration(ServerPlayer p, State st) {
        if (st.phaseTicks <= 0) return;
        st.phaseTicks--;
        if (st.phaseWallCooldown > 0) st.phaseWallCooldown--;
        ServerLevel lvl = p.serverLevel();

        if (st.phaseTicks % 4 == 0) {
            lvl.sendParticles(SILVER_DUST, p.getX(), p.getY() + 1.0, p.getZ(), 5, 0.32, 0.55, 0.32, 0.02);
            QuicksilverFx.broadcastFx(lvl, QuicksilverFx.FxKind.AFTERIMAGE, p.getId(), p.position(), p.position(), p.getYRot(), 0.7f, 6);
        }

        // Safe 1-2 block wall phasing when pressing into a solid wall
        if (st.phaseWallCooldown <= 0 && (p.horizontalCollision || isFacingSolidWall(p))) {
            Vec3 look = Vec3.directionFromRotation(0, p.getYRot()).normalize();
            BlockPos front = BlockPos.containing(p.getX() + look.x * 0.75, p.getY() + 0.5, p.getZ() + look.z * 0.75);
            if (!lvl.getBlockState(front).getCollisionShape(lvl, front).isEmpty()) {
                for (double step = 1.4; step <= 2.9; step += 0.45) {
                    Vec3 cand = p.position().add(look.scale(step));
                    if (isSafeStandPos(lvl, cand)) {
                        QuicksilverFx.broadcastFx(lvl, QuicksilverFx.FxKind.AFTERIMAGE, p.getId(),
                            p.position(), p.position(), p.getYRot(), 1.0f, 12);
                        p.connection.teleport(cand.x, cand.y, cand.z, p.getYRot(), p.getXRot());
                        lvl.playSound(null, BlockPos.containing(cand), SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.65f, 1.9f);
                        lvl.sendParticles(CYAN_DUST, cand.x, cand.y + 1.0, cand.z, 12, 0.3, 0.5, 0.3, 0.05);
                        st.phaseWallCooldown = 8;
                        break;
                    }
                }
            }
        }
    }

    private static boolean isFacingSolidWall(ServerPlayer p) {
        Vec3 vel = p.getDeltaMovement();
        if (vel.horizontalDistanceSqr() < 0.002 && !p.isSprinting()) return false;
        Vec3 dir = Vec3.directionFromRotation(0, p.getYRot()).normalize();
        BlockPos bp = BlockPos.containing(p.getX() + dir.x * 0.7, p.getY() + 0.6, p.getZ() + dir.z * 0.7);
        return !p.level().getBlockState(bp).getCollisionShape(p.level(), bp).isEmpty();
    }

    // ==================== SLOT 4: MACH SLAM ====================
    private static void performMachSlam(ServerPlayer p, State st, long now) {
        if (now < st.nextMach) {
            p.displayClientMessage(Component.translatable("message.xgeneration.quicksilver.cd",
                String.format(java.util.Locale.ROOT, "%.1f", (st.nextMach - now) / 20.0)), true);
            return;
        }
        ServerLevel lvl = p.serverLevel();
        float ratio = Mth.clamp(st.momentum / Quicksilver.MAX_MOMENTUM, 0f, 1f);
        float radius = 5.5f + 5.5f * ratio;
        float damage = 8.5f + 11.5f * ratio;
        st.momentum *= 0.35f;
        st.nextMach = now + 110; // 5.5s CD

        Vec3 center = p.position();
        QuicksilverFx.broadcastFx(lvl, QuicksilverFx.FxKind.MACH_CONES, p.getId(), center, center, p.getYRot(), radius, 20);
        QuicksilverFx.broadcastPose(p, QuicksilverFx.Pose.MACH_SLAM, 16, st.gear.ordinal(), st.bulletTimeTicks > 0);
        lvl.playSound(null, p.blockPosition(), SoundEvents.GENERIC_EXPLODE, SoundSource.PLAYERS, 1.15f, 1.35f);
        lvl.playSound(null, p.blockPosition(), SoundEvents.LIGHTNING_BOLT_THUNDER, SoundSource.PLAYERS, 0.85f, 1.65f);
        lvl.sendParticles(ParticleTypes.EXPLOSION, center.x, center.y + 0.6, center.z, 3, 1.2, 0.4, 1.2, 0.0);
        lvl.sendParticles(CYAN_DUST, center.x, center.y + 0.5, center.z, 38, radius * 0.35, 0.5, radius * 0.35, 0.12);

        // Shatter all hostile projectiles inside Mach cone
        for (Projectile proj : lvl.getEntitiesOfClass(Projectile.class, p.getBoundingBox().inflate(radius),
            pr -> pr.isAlive() && pr.getOwner() != p)) {
            lvl.sendParticles(SILVER_DUST, proj.getX(), proj.getY(), proj.getZ(), 5, 0.15, 0.15, 0.15, 0.04);
            proj.discard();
        }

        // Knockback & damage enemies (ZERO block damage!)
        for (LivingEntity mob : lvl.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(radius), e -> validTarget(p, e))) {
            Vec3 away = mob.position().subtract(center);
            Vec3 dir = away.lengthSqr() < 0.01 ? Vec3.directionFromRotation(0, p.getYRot()) : away.normalize();
            applyQuicksilverHit(p, st, mob, damage, dir.scale(1.15 + 0.75 * ratio).add(0, 0.45 + 0.25 * ratio, 0));
            if (mob instanceof HeavySentinel hs && ratio >= 0.5f) {
                hs.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 50, 4, false, false));
                hs.getNavigation().stop();
                lvl.sendParticles(ParticleTypes.ELECTRIC_SPARK, hs.getX(), hs.getY() + 3.0, hs.getZ(), 18, 1.0, 1.4, 1.0, 0.12);
            }
        }
        sync(p, st);
    }

    // ==================== SLOT 5: BULLET TIME ("TIME IN A BOTTLE") ====================
    private static void toggleBulletTime(ServerPlayer p, State st, long now) {
        if (st.bulletTimeTicks > 0) {
            endBulletTime(p, st);
            return;
        }
        if (now < st.nextBulletTime) {
            p.displayClientMessage(Component.translatable("message.xgeneration.quicksilver.cd",
                String.format(java.util.Locale.ROOT, "%.1f", (st.nextBulletTime - now) / 20.0)), true);
            return;
        }
        int dur = Quicksilver.hasGoggles(p) ? 160 : 120; // 8s with goggles, 6s without!
        st.bulletTimeTicks = dur;
        st.bulletTimeMax = dur;
        st.nextBulletTime = now + dur + 240; // 12s recovery after Bullet Time finishes
        applyAttributes(p, st);

        ServerLevel lvl = p.serverLevel();
        QuicksilverFx.broadcastFx(lvl, QuicksilverFx.FxKind.BULLET_FREEZE, p.getId(),
            p.position().add(0, 1.0, 0), p.position(), p.getYRot(), 24.0f, 22);
        QuicksilverFx.broadcastPose(p, QuicksilverFx.Pose.BULLET_TIME_START, 14, st.gear.ordinal(), true);
        lvl.playSound(null, p.blockPosition(), SoundEvents.BEACON_DEACTIVATE, SoundSource.PLAYERS, 1.2f, 0.52f);
        lvl.playSound(null, p.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 1.0f, 0.65f);
        p.displayClientMessage(Component.translatable("message.xgeneration.quicksilver.bullet_time_on",
            dur / 20), true);
        // Freeze nearby mobs and mid-air projectiles immediately on the activation tick!
        freezeDomeEntities(p, st);
        sync(p, st);
    }

    private static void freezeDomeEntities(ServerPlayer p, State st) {
        ServerLevel lvl = p.serverLevel();
        AABB dome = p.getBoundingBox().inflate(24.0);
        for (Mob mob : lvl.getEntitiesOfClass(Mob.class, dome, m -> m.isAlive() && !m.getUUID().equals(st.carryingUuid))) {
            st.frozenMobs.add(mob.getUUID());
            Vec3 v = mob.getDeltaMovement();
            mob.setDeltaMovement(v.x * 0.03, Math.max(-0.04, v.y * 0.05), v.z * 0.03);
            mob.getNavigation().stop();
            mob.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 12, 6, false, false, false));
            if (mob instanceof Creeper creeper) {
                creeper.setSwellDir(-1);
            }
        }
        for (Projectile proj : lvl.getEntitiesOfClass(Projectile.class, dome, Projectile::isAlive)) {
            SavedProj sp = st.frozenProjectiles.get(proj.getUUID());
            if (sp == null) {
                Vec3 vel = proj.getDeltaMovement();
                if (vel.lengthSqr() < 0.002) continue;
                sp = new SavedProj(proj, vel, proj.isNoGravity());
                st.frozenProjectiles.put(proj.getUUID(), sp);
            }
            proj.setNoGravity(true);
            proj.setDeltaMovement(sp.velocity.scale(0.018));
            proj.hurtMarked = true;
            if (st.bulletTimeTicks % 5 == 0) {
                lvl.sendParticles(sp.deflected ? CYAN_DUST : SILVER_DUST,
                    proj.getX(), proj.getY(), proj.getZ(), 1, 0.05, 0.05, 0.05, 0.0);
            }
            if (!sp.deflected && p.isShiftKeyDown() && proj.distanceToSqr(p) <= 2.4 * 2.4) {
                deflectFrozenProjectile(p, sp);
            }
        }
    }

    private static void tickBulletTime(ServerPlayer p, State st) {
        if (st.bulletTimeTicks <= 0) return;
        st.bulletTimeTicks--;
        ServerLevel lvl = p.serverLevel();
        freezeDomeEntities(p, st);

        // 3. Maintain carried entity smoothly at Quicksilver's side
        if (st.carryingUuid != null) {
            Entity carried = lvl.getEntity(st.carryingUuid);
            if (carried instanceof LivingEntity liv && liv.isAlive()) {
                Vec3 right = Vec3.directionFromRotation(0, p.getYRot() + 90.0f).scale(0.88);
                Vec3 holdPos = p.position().add(right).add(0, 0.25, 0);
                liv.teleportTo(holdPos.x, holdPos.y, holdPos.z);
                liv.setDeltaMovement(Vec3.ZERO);
                liv.fallDistance = 0f;
            } else {
                st.carryingUuid = null;
            }
        }

        // 4. Shimmer particles on enemies queued for delayed detonation
        if (st.bulletTimeTicks % 4 == 0 && !st.delayedHits.isEmpty()) {
            for (DelayedHit dh : st.delayedHits.values()) {
                if (dh.target.isAlive()) {
                    lvl.sendParticles(CYAN_DUST, dh.target.getX(), dh.target.getY() + dh.target.getBbHeight() * 0.6,
                        dh.target.getZ(), 3, 0.3, 0.3, 0.3, 0.01);
                }
            }
        }

        if (st.bulletTimeTicks <= 0) {
            endBulletTime(p, st);
        }
    }

    private static boolean deflectFrozenProjectile(ServerPlayer p, SavedProj sp) {
        Projectile proj = sp.proj;
        if (!proj.isAlive()) return false;
        Entity origOwner = proj.getOwner();
        Vec3 newDir;
        if (origOwner != null && origOwner != p && origOwner.isAlive() && origOwner.distanceToSqr(p) <= 40 * 40) {
            // Aim straight back at original shooter!
            newDir = origOwner.position().add(0, origOwner.getBbHeight() * 0.55, 0).subtract(proj.position()).normalize();
        } else {
            newDir = p.getLookAngle().normalize();
        }
        double speed = Math.max(1.65, sp.velocity.length() * 1.35);
        sp.velocity = newDir.scale(speed);
        sp.deflected = true;
        proj.setOwner(p);

        ServerLevel lvl = p.serverLevel();
        QuicksilverFx.broadcastFx(lvl, QuicksilverFx.FxKind.DEFLECT_SPARK, p.getId(),
            proj.position(), proj.position().add(newDir.scale(1.6)), p.getYRot(), 0.75f, 12);
        lvl.playSound(null, proj.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.9f, 1.85f);
        p.displayClientMessage(Component.translatable("message.xgeneration.quicksilver.deflected"), true);
        return true;
    }

    public static void endBulletTime(ServerPlayer p, State st) {
        st.bulletTimeTicks = 0;
        applyAttributes(p, st);
        ServerLevel lvl = p.serverLevel();

        // 1. Release all frozen projectiles (deflected ones rocket off at boosted velocity!)
        for (SavedProj sp : st.frozenProjectiles.values()) {
            if (sp.proj.isAlive()) {
                sp.proj.setNoGravity(sp.origNoGravity);
                sp.proj.setDeltaMovement(sp.velocity);
                sp.proj.hurtMarked = true;
            }
        }
        st.frozenProjectiles.clear();
        st.frozenMobs.clear();

        // 2. Gently set down any carried rescue passenger
        if (st.carryingUuid != null) {
            Entity carried = lvl.getEntity(st.carryingUuid);
            if (carried != null) {
                carried.fallDistance = 0f;
                carried.setDeltaMovement(Vec3.ZERO);
            }
            st.carryingUuid = null;
        }

        // 3. SIMULTANEOUS DELAYED IMPACT DETONATION!
        int detonated = 0;
        DamageSource src = sonicSource(lvl, p);
        for (DelayedHit dh : st.delayedHits.values()) {
            if (!dh.target.isAlive() || dh.totalDamage <= 0f) continue;
            detonated++;
            dh.target.invulnerableTime = 0;
            dh.target.hurt(src, dh.totalDamage);
            Vec3 launch = dh.knockDir.lengthSqr() < 0.01
                ? dh.target.position().subtract(p.position()).normalize().scale(1.1)
                : dh.knockDir.normalize().scale(Math.min(2.2, 0.85 + dh.hitCount * 0.22));
            dh.target.setDeltaMovement(launch.x, Math.min(0.95, 0.35 + dh.hitCount * 0.08), launch.z);
            dh.target.hurtMarked = true;
            QuicksilverFx.broadcastFx(lvl, QuicksilverFx.FxKind.DELAYED_DETONATION, p.getId(),
                dh.target.position().add(0, dh.target.getBbHeight() * 0.5, 0), dh.target.position(),
                p.getYRot(), 1.6f + Math.min(2.0f, dh.hitCount * 0.25f), 16);
            lvl.sendParticles(ParticleTypes.EXPLOSION, dh.target.getX(), dh.target.getY() + 0.8, dh.target.getZ(), 1, 0.2, 0.2, 0.2, 0.0);
        }
        st.delayedHits.clear();

        if (detonated > 0) {
            lvl.playSound(null, p.blockPosition(), SoundEvents.GENERIC_EXPLODE, SoundSource.PLAYERS, 1.1f, 1.15f);
            lvl.playSound(null, p.blockPosition(), SoundEvents.BEACON_ACTIVATE, SoundSource.PLAYERS, 0.9f, 1.45f);
        } else {
            lvl.playSound(null, p.blockPosition(), SoundEvents.BEACON_POWER_SELECT, SoundSource.PLAYERS, 0.8f, 1.25f);
        }
        sync(p, st);
    }

    // ==================== DAMAGE & EVENT HOOKS ====================
    private static DamageSource sonicSource(ServerLevel lvl, ServerPlayer attacker) {
        var holder = lvl.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).getHolderOrThrow(Quicksilver.SONIC_DAMAGE);
        return new DamageSource(holder, attacker);
    }

    private static void applyQuicksilverHit(ServerPlayer attacker, State st, LivingEntity target, float damage, Vec3 knockDir) {
        if (st.bulletTimeTicks > 0) {
            DelayedHit dh = st.delayedHits.computeIfAbsent(target.getUUID(), k -> new DelayedHit(target));
            dh.totalDamage += damage;
            dh.hitCount++;
            dh.knockDir = dh.knockDir.add(knockDir);
            attacker.serverLevel().sendParticles(CYAN_DUST, target.getX(), target.getY() + target.getBbHeight() * 0.6,
                target.getZ(), 6, 0.25, 0.25, 0.25, 0.04);
            attacker.displayClientMessage(Component.translatable("message.xgeneration.quicksilver.delayed_stack",
                dh.hitCount, Math.round(dh.totalDamage)), true);
            sync(attacker, st);
            return;
        }
        target.invulnerableTime = 0;
        target.hurt(sonicSource(attacker.serverLevel(), attacker), damage);
        if (knockDir.lengthSqr() > 0.001) {
            target.setDeltaMovement(knockDir);
            target.hurtMarked = true;
        }
    }

    private static void onLivingAttack(LivingAttackEvent e) {
        // 1. Phase Vibration intangibility: arrows & physical attacks pass harmlessly through Quicksilver!
        if (e.getEntity() instanceof ServerPlayer victim && Quicksilver.worn(victim)) {
            State st = STATES.get(victim);
            if (st != null && st.phaseTicks > 0 && !e.getSource().is(DamageTypeTags.BYPASSES_INVULNERABILITY)) {
                e.setCanceled(true);
                victim.serverLevel().sendParticles(CYAN_DUST, victim.getX(), victim.getY() + 1.0, victim.getZ(),
                    10, 0.35, 0.5, 0.35, 0.05);
                victim.serverLevel().playSound(null, victim.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME,
                    SoundSource.PLAYERS, 0.7f, 1.95f);
                return;
            }
        }

        // 2. Melee attacks during Bullet Time convert into stacked Delayed Impacts!
        if (e.getSource().getEntity() instanceof ServerPlayer attacker && Quicksilver.worn(attacker)
            && !e.getSource().is(Quicksilver.SONIC_DAMAGE) && e.getEntity() != attacker) {
            State st = STATES.get(attacker);
            if (st != null && st.bulletTimeTicks > 0) {
                e.setCanceled(true);
                Vec3 push = e.getEntity().position().subtract(attacker.position()).normalize().scale(0.95).add(0, 0.35, 0);
                applyQuicksilverHit(attacker, st, e.getEntity(), Math.max(3.5f, e.getAmount() * 1.15f), push);
                attacker.serverLevel().playSound(null, e.getEntity().blockPosition(), SoundEvents.PLAYER_ATTACK_STRONG,
                    SoundSource.PLAYERS, 0.8f, 1.65f);
            }
        }
    }

    private static void onLivingFall(LivingFallEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || !Quicksilver.worn(p)) return;
        State st = STATES.get(p);
        if (st == null) return;
        if (st.bulletTimeTicks > 0 || st.phaseTicks > 0) {
            e.setDamageMultiplier(0.0f);
        } else if (st.gear.tier >= 2) {
            e.setDamageMultiplier(0.25f);
        } else if (st.gear.tier == 1) {
            e.setDamageMultiplier(0.55f);
        }
    }

    private static void onUseItemStart(LivingEntityUseItemEvent.Start e) {
        // Fast Metabolism passive: eats food 3x faster!
        if (e.getEntity() instanceof Player p && Quicksilver.worn(p) && e.getItem().isEdible()) {
            e.setDuration(Math.max(6, e.getDuration() / 3));
        }
    }

    private static void onEntityInteract(PlayerInteractEvent.EntityInteract e) {
        // Bullet Time Rescue Carry: Sneak + Right-Click any living entity to scoop them up / set them down!
        if (e.getLevel().isClientSide || !(e.getEntity() instanceof ServerPlayer sp) || !Quicksilver.worn(sp)) return;
        State st = STATES.get(sp);
        if (st == null || st.bulletTimeTicks <= 0 || !sp.isShiftKeyDown()) return;
        if (!(e.getTarget() instanceof LivingEntity target) || target == sp || !target.isAlive()) return;
        if (target.getBbHeight() > 3.2f) return; // Don't carry 6-meter Heavy Sentinels

        if (target.getUUID().equals(st.carryingUuid)) {
            st.carryingUuid = null;
            target.fallDistance = 0f;
            sp.displayClientMessage(Component.translatable("message.xgeneration.quicksilver.carry_drop", target.getDisplayName()), true);
        } else {
            st.carryingUuid = target.getUUID();
            sp.serverLevel().playSound(null, target.blockPosition(), SoundEvents.ARMOR_EQUIP_LEATHER, SoundSource.PLAYERS, 0.9f, 1.55f);
            sp.displayClientMessage(Component.translatable("message.xgeneration.quicksilver.carry_pick", target.getDisplayName()), true);
        }
        sync(sp, st);
        e.setCanceled(true);
    }

    private static void onRightClickItem(PlayerInteractEvent.RightClickItem e) {
        // Allow right-clicking toward a frozen projectile in Bullet Time to hand-deflect it!
        if (e.getLevel().isClientSide || !(e.getEntity() instanceof ServerPlayer sp) || !Quicksilver.worn(sp)) return;
        State st = STATES.get(sp);
        if (st == null || st.bulletTimeTicks <= 0 || st.frozenProjectiles.isEmpty()) return;
        Vec3 eye = sp.getEyePosition();
        Vec3 look = sp.getLookAngle();
        SavedProj best = null;
        double bestDist = 5.5;
        for (SavedProj proj : st.frozenProjectiles.values()) {
            if (proj.deflected || !proj.proj.isAlive()) continue;
            Vec3 to = proj.proj.position().subtract(eye);
            double d = to.length();
            if (d < bestDist && to.normalize().dot(look) > 0.78) {
                best = proj;
                bestDist = d;
            }
        }
        if (best != null) {
            deflectFrozenProjectile(sp, best);
        }
    }

    // ==================== PLAYER TICK LOOP ====================
    private static void onPlayerTick(TickEvent.PlayerTickEvent e) {
        if (e.phase != TickEvent.Phase.END || !(e.player instanceof ServerPlayer p)) return;
        boolean worn = Quicksilver.worn(p);
        State st = STATES.get(p);
        if (!worn) {
            if (st != null) {
                if (st.bulletTimeTicks > 0) endBulletTime(p, st);
                clearAttributes(p);
                STATES.remove(p);
            }
            return;
        }
        if (st == null) st = state(p);

        ServerLevel lvl = p.serverLevel();
        long now = lvl.getGameTime();
        Vec3 curPos = p.position();
        double moved = st.lastPos == null ? 0.0 : curPos.subtract(st.lastPos).horizontalDistance();
        st.lastPos = curPos;

        // 1. Momentum accumulation & smooth idle decay
        if (st.gear.tier > 0 && moved > 0.14) {
            st.momentum = Math.min(Quicksilver.MAX_MOMENTUM, st.momentum + st.gear.momentumPerTick * 0.35f);
            // Smooth flat Water-Running in Gear 2/3 (paired with client-side LocalPlayer tick -> zero bouncing!)
            if (st.gear.waterRun && !p.isShiftKeyDown()) {
                BlockPos waterPos = findWaterSurface(lvl, p);
                if (waterPos != null && p.getDeltaMovement().y <= 0.05) {
                    p.setOnGround(true);
                    p.fallDistance = 0f;
                    if (now % 2 == 0) {
                        lvl.sendParticles(ParticleTypes.SPLASH, p.getX(), waterPos.getY() + 0.92, p.getZ(), 6, 0.28, 0.04, 0.28, 0.06);
                    }
                }
            }
            // Wall-Running / Vertical Climb in Gear 2/3 (paired with client-side tick)
            if (st.gear.wallRun && !p.isShiftKeyDown() && p.horizontalCollision) {
                p.fallDistance = 0f;
                if (now % 3 == 0) {
                    lvl.sendParticles(SILVER_DUST, p.getX(), p.getY() + 0.6, p.getZ(), 3, 0.25, 0.3, 0.25, 0.02);
                }
            }
            // Sprint bump small hostile mobs in Gear 2/3
            if (st.gear.tier >= 2 && now % 4 == 0 && st.bulletTimeTicks <= 0) {
                for (LivingEntity mob : lvl.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(0.7),
                    m -> m instanceof Enemy && m.isAlive() && m.getBbHeight() <= 2.3f)) {
                    Vec3 side = mob.position().subtract(curPos).normalize().scale(0.65);
                    mob.hurt(sonicSource(lvl, p), 2.5f * st.gear.impactScale);
                    mob.setDeltaMovement(side.x, 0.28, side.z);
                    mob.hurtMarked = true;
                }
            }
            // Periodic 3D Afterimage trail (sprint animation runs smoothly on client synced to leg stride)
            int interval = st.gear.tier >= 3 ? 2 : (st.gear.tier == 2 ? 3 : 5);
            if (++st.afterimageTick >= interval) {
                st.afterimageTick = 0;
                Vec3 ghostPos = curPos;
                if (st.gear.waterRun) {
                    BlockPos wp = findWaterSurface(lvl, p);
                    if (wp != null && ghostPos.y < wp.getY() + 0.96) {
                        ghostPos = new Vec3(ghostPos.x, wp.getY() + 0.96, ghostPos.z);
                    }
                }
                QuicksilverFx.broadcastFx(lvl, QuicksilverFx.FxKind.AFTERIMAGE, p.getId(),
                    ghostPos, ghostPos, p.getYRot(), 0.7f + st.gear.tier * 0.15f, 9 + st.gear.tier * 2);
            }
        } else if (st.momentum > 0f && !st.vortexHeld && st.bulletTimeTicks <= 0) {
            st.momentum = Math.max(0f, st.momentum - 0.55f);
        }

        // 2. Tick active skills
        if (st.blitzHitsLeft > 0) tickRapidBlitz(p, st);
        if (st.vortexHeld) tickSonicVortex(p, st, now);
        if (st.phaseTicks > 0) tickPhaseVibration(p, st);
        if (st.bulletTimeTicks > 0) tickBulletTime(p, st);

        // 3. Resolve Flash-Through delayed sonic pops
        if (!st.flashPops.isEmpty()) {
            Iterator<FlashPop> it = st.flashPops.iterator();
            while (it.hasNext()) {
                FlashPop fp = it.next();
                fp.ticksLeft--;
                if (fp.ticksLeft <= 0) {
                    if (fp.target.isAlive()) {
                        fp.target.invulnerableTime = 0;
                        fp.target.hurt(sonicSource(lvl, p), fp.damage);
                        fp.target.setDeltaMovement(fp.pushDir);
                        fp.target.hurtMarked = true;
                        QuicksilverFx.broadcastFx(lvl, QuicksilverFx.FxKind.DELAYED_DETONATION, p.getId(),
                            fp.target.position().add(0, 0.9, 0), fp.target.position(), p.getYRot(), 1.5f, 12);
                        lvl.playSound(null, fp.target.blockPosition(), SoundEvents.GENERIC_EXPLODE, SoundSource.PLAYERS, 0.65f, 1.55f);
                    }
                    it.remove();
                }
            }
        }

        // 4. Sync HUD status smoothly
        if (++st.syncTick >= 3) {
            st.syncTick = 0;
            sync(p, st);
        }
    }

    private static void sync(ServerPlayer p, State st) {
        long now = p.serverLevel().getGameTime();
        int delayed = 0;
        for (DelayedHit h : st.delayedHits.values()) delayed += h.hitCount;
        int cdBt = (int) Math.max(0, st.nextBulletTime - now);
        int cdMach = (int) Math.max(0, st.nextMach - now);
        QuicksilverFx.sendStatus(p, st.gear.ordinal(), st.momentum, st.bulletTimeTicks, st.bulletTimeMax,
            st.phaseTicks, st.carryingUuid != null, delayed, cdBt, cdMach);
    }

    private static void cleanup(ServerPlayer p) {
        State st = STATES.remove(p);
        if (st != null && st.bulletTimeTicks > 0) {
            endBulletTime(p, st);
        }
        clearAttributes(p);
    }

    private static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) cleanup(p);
    }

    private static void onChangedDim(PlayerEvent.PlayerChangedDimensionEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) {
            State st = STATES.get(p);
            if (st != null && st.bulletTimeTicks > 0) endBulletTime(p, st);
        }
    }

    private static void onDeath(LivingDeathEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) cleanup(p);
    }

    private static void onServerStopping(ServerStoppingEvent e) {
        STATES.clear();
    }

    // ==================== GEOMETRY & TARGET HELPERS ====================
    private static boolean validTarget(ServerPlayer attacker, LivingEntity e) {
        if (e == attacker || !e.isAlive() || e.isSpectator()) return false;
        if (e instanceof Player && !attacker.serverLevel().getServer().isPvpAllowed()) return false;
        if (e instanceof OwnableEntity own && attacker.getUUID().equals(own.getOwnerUUID())) return false;
        return true;
    }

    private static LivingEntity findLookTarget(ServerPlayer p, double range, double minDot) {
        Vec3 eye = p.getEyePosition();
        Vec3 look = p.getLookAngle();
        LivingEntity best = null;
        double bestScore = -1.0;
        for (LivingEntity e : p.serverLevel().getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(range),
            cand -> validTarget(p, cand))) {
            Vec3 to = e.position().add(0, e.getBbHeight() * 0.55, 0).subtract(eye);
            double d = to.length();
            if (d > range || d < 0.3) continue;
            double dot = to.normalize().dot(look);
            if (dot < minDot) continue;
            double score = dot * 2.0 - d / range;
            if (score > bestScore && p.hasLineOfSight(e)) {
                bestScore = score;
                best = e;
            }
        }
        return best;
    }

    /** Returns the water surface BlockPos directly beneath/at player feet when skimming water, or null. */
    static BlockPos findWaterSurface(Level lvl, Player p) {
        if (p.isUnderWater()) return null;
        BlockPos feet = BlockPos.containing(p.getX(), p.getY() + 0.1, p.getZ());
        if (lvl.getFluidState(feet).is(FluidTags.WATER) && !lvl.getFluidState(feet.above()).is(FluidTags.WATER)) {
            return feet;
        }
        BlockPos below = BlockPos.containing(p.getX(), p.getY() - 0.15, p.getZ());
        if (lvl.getFluidState(below).is(FluidTags.WATER) && !lvl.getFluidState(below.above()).is(FluidTags.WATER)) {
            return below;
        }
        return null;
    }

    private static boolean isSafeStandPos(ServerLevel lvl, Vec3 pos) {
        BlockPos feet = BlockPos.containing(pos.x, pos.y + 0.05, pos.z);
        BlockPos head = feet.above();
        if (!lvl.isInWorldBounds(feet) || !lvl.isInWorldBounds(head)) return false;
        if (!lvl.getBlockState(feet).getCollisionShape(lvl, feet).isEmpty()) return false;
        if (!lvl.getBlockState(head).getCollisionShape(lvl, head).isEmpty()) return false;
        if (lvl.getFluidState(feet).is(FluidTags.LAVA) || lvl.getFluidState(head).is(FluidTags.LAVA)) return false;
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
