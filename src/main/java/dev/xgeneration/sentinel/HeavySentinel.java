package dev.xgeneration.sentinel;

import dev.xgeneration.XGeneration;
import dev.xgeneration.genetics.GeneSurvey;
import dev.xgeneration.genetics.Genetics;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.ForgeSpawnEggItem;
import net.minecraftforge.event.entity.EntityAttributeCreationEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import org.joml.Vector3f;

import java.util.UUID;

/**
 * Heavy Sentinel factory guardian:
 *  - Supports pre-placed dormant standby mode (lights off, head bowed) & permanent console shutdown lock
 *  - X-Gene mutant scanner (wider aggro, mutant threat warning, crimson reactor pulse)
 *  - Anti-kite Chest Reactor Plasma Beam with 22-tick dodgeable charge telegraph + hurt retaliation up to 28 blocks
 *  - Reload-safe wake state (never replays wake animation when already awake on chunk reload)
 *  - Metallic audio, improved melee reach/unstuck pathing, and combat salvage loot + random X-Gene sample drop
 */
public final class HeavySentinel extends PathfinderMob {
    public static final String ID = "heavy_sentinel";
    private static final DeferredRegister<EntityType<?>> TYPES = DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, XGeneration.ID);
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, XGeneration.ID);
    public static final RegistryObject<EntityType<HeavySentinel>> TYPE = TYPES.register(ID, () ->
        EntityType.Builder.of(HeavySentinel::new, MobCategory.MONSTER).sized(3.5f, 6f)
            .clientTrackingRange(10).updateInterval(2).build(XGeneration.id(ID).toString()));
    public static final RegistryObject<ForgeSpawnEggItem> EGG = ITEMS.register(ID + "_spawn_egg", () ->
        new ForgeSpawnEggItem(TYPE, 0x273e69, 0x9960ac, new Item.Properties()));

    private static final DustParticleOptions MUTANT_DUST = new DustParticleOptions(new Vector3f(1.0f, 0.16f, 0.36f), 1.35f);
    private static final DustParticleOptions PLASMA_DUST = new DustParticleOptions(new Vector3f(1.0f, 0.56f, 0.12f), 1.35f);

    public static void register(IEventBus bus) {
        TYPES.register(bus);
        ITEMS.register(bus);
        SentinelFx.register();
        bus.addListener((EntityAttributeCreationEvent e) -> e.put(TYPE.get(), Mob.createMobAttributes()
            .add(Attributes.MAX_HEALTH, 120).add(Attributes.ARMOR, 10)
            .add(Attributes.MOVEMENT_SPEED, .22).add(Attributes.KNOCKBACK_RESISTANCE, .9)
            .add(Attributes.ATTACK_DAMAGE, 9).add(Attributes.FOLLOW_RANGE, 28).build()));
    }

    private static final EntityDataAccessor<Boolean> ASLEEP = SynchedEntityData.defineId(HeavySentinel.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Long> WAKE = SynchedEntityData.defineId(HeavySentinel.class, EntityDataSerializers.LONG);
    private static final EntityDataAccessor<Long> STRIKE = SynchedEntityData.defineId(HeavySentinel.class, EntityDataSerializers.LONG);
    private static final EntityDataAccessor<Boolean> MUTANT_ALERT = SynchedEntityData.defineId(HeavySentinel.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Boolean> CHARGING = SynchedEntityData.defineId(HeavySentinel.class, EntityDataSerializers.BOOLEAN);

    private static final EntityDataAccessor<Boolean> MAGNETIZED = SynchedEntityData.defineId(HeavySentinel.class, EntityDataSerializers.BOOLEAN);
    private BlockPos station;
    private int radius = 24;
    private int cooldown;
    private int beamCooldown = 40;
    private int beamChargeTicks;
    private Vec3 lockedBeamPoint;
    private boolean beamAgainstMutant;
    private LivingEntity victim;

    private boolean awakened;
    private boolean permanentlyDisabled;
    private boolean orbitalHunter;
    private boolean orbitalDescending;
    private int hunterLifetime;
    private UUID retaliateUuid;
    private long retaliateUntil;
    private UUID announcedMutantUuid;
    private int stallTicks;
    private Vec3 lastPos = Vec3.ZERO;

    public HeavySentinel(EntityType<? extends HeavySentinel> type, Level level) {
        super(type, level);
        setPersistenceRequired();
        this.xpReward = 45;
    }

    @Override
    protected void defineSynchedData() {
        super.defineSynchedData();
        entityData.define(MAGNETIZED, false);
        entityData.define(ASLEEP, false);
        entityData.define(WAKE, -1L);
        entityData.define(STRIKE, -1L);
        entityData.define(MUTANT_ALERT, false);
        entityData.define(CHARGING, false);
    }

    public boolean dormant() { return entityData.get(ASLEEP) && !entityData.get(MAGNETIZED); }
    public boolean permanentlyDisabled() { return permanentlyDisabled; }
    public boolean mutantAlert() { return entityData.get(MUTANT_ALERT); }
    public boolean chargingBeam() { return entityData.get(CHARGING); }

    public long wakeAge() {
        if (entityData.get(MAGNETIZED)) return 1000L;
        long w = entityData.get(WAKE);
        if (w < -100L) return 1000L; // Already awake prior to world reload
        if (w < 0L) return 0L;
        return level().getGameTime() - w;
    }

    public long strikeAge() {
        long start = entityData.get(STRIKE);
        return start < 0 ? Long.MAX_VALUE : level().getGameTime() - start;
    }

    @Override
    public boolean removeWhenFarAway(double distSqr) {
        return false;
    }

    @Override
    protected SoundEvent getHurtSound(DamageSource source) {
        return SoundEvents.IRON_GOLEM_HURT;
    }

    @Override
    protected SoundEvent getDeathSound() {
        return SoundEvents.IRON_GOLEM_DEATH;
    }

    @Override
    protected void playStepSound(BlockPos pos, BlockState state) {
        playSound(SoundEvents.IRON_GOLEM_STEP, 0.9f, 0.68f);
    }

    @Override
    public float getVoicePitch() {
        return 0.72f;
    }

    /** Position the guardian on its dock (dormant or active). */
    public void guard(BlockPos center, int blocks, boolean asleep) {
        station = center.immutable();
        radius = Math.max(4, Math.min(64, blocks));
        permanentlyDisabled = false;
        entityData.set(ASLEEP, asleep);
        if (asleep) {
            awakened = false;
            entityData.set(WAKE, -1L);
        } else {
            awakened = true;
            entityData.set(WAKE, level().getGameTime());
        }
        entityData.set(STRIKE, -1L);
        entityData.set(CHARGING, false);
        entityData.set(MUTANT_ALERT, false);
        beamChargeTicks = 0;
        victim = null;
        setTarget(null);
        getNavigation().stop();
    }

    /** Permanently power down a dormant factory sentinel via the service console. */
    public void disablePermanently() {
        permanentlyDisabled = true;
        awakened = false;
        entityData.set(ASLEEP, true);
        entityData.set(WAKE, -1L);
        entityData.set(STRIKE, -1L);
        entityData.set(CHARGING, false);
        entityData.set(MUTANT_ALERT, false);
        beamChargeTicks = 0;
        victim = null;
        setTarget(null);
        getNavigation().stop();
        if (level() instanceof ServerLevel srv) {
            srv.sendParticles(ParticleTypes.CLOUD, getX(), getY() + 3.2, getZ(), 18, 1.1, 1.2, 1.1, 0.04);
            srv.playSound(null, blockPosition(), SoundEvents.BEACON_DEACTIVATE, SoundSource.HOSTILE, 1.0f, 0.75f);
        }
    }

    public void alert() {
        if (permanentlyDisabled) return;
        if (dormant()) {
            guard(station == null ? blockPosition() : station, radius, false);
            if (level() instanceof ServerLevel srv) {
                srv.playSound(null, blockPosition(), SoundEvents.BEACON_ACTIVATE, SoundSource.HOSTILE, 1.3f, 0.65f);
                srv.playSound(null, blockPosition(), SoundEvents.IRON_GOLEM_REPAIR, SoundSource.HOSTILE, 1.1f, 0.6f);
                srv.sendParticles(ParticleTypes.ELECTRIC_SPARK, getX(), getY() + 3.5, getZ(), 22, 1.2, 1.4, 1.2, 0.12);
            }
        }
    }

    /** Marks this Sentinel as an orbital sky-drop hunter (zero landing fall damage, shockwave slam, timed retreat). */
    public void markOrbitalHunter(UUID targetUuid, int maxLifetimeTicks) {
        this.orbitalHunter = true;
        this.orbitalDescending = true;
        this.hunterLifetime = Math.max(400, maxLifetimeTicks);
        this.retaliateUuid = targetUuid;
        this.retaliateUntil = level().getGameTime() + hunterLifetime;
        this.entityData.set(WAKE, -1000L); // Instant combat readiness upon touchdown!
        this.entityData.set(MUTANT_ALERT, true);
    }

    public boolean availableForMagneto() { return !permanentlyDisabled && !orbitalDescending; }

    /** Temporary, synced pose only. Do not overwrite the saved guard post, asleep flag, or orbital mission. */
    public void setMagneticallyCommanded(boolean on) {
        entityData.set(MAGNETIZED, on);
        entityData.set(CHARGING, false);
        entityData.set(MUTANT_ALERT, false);
        entityData.set(STRIKE, -1L);
        victim = null;
        lockedBeamPoint = null;
        beamChargeTicks = 0;
        cooldown = 0;
    }

    private void commandedMelee() {
        if (cooldown > 0) cooldown--;
        LivingEntity target = getTarget();
        if (victim != null && strikeAge() >= 9) {
            if (victim == target && target.isAlive() && distanceToSqr(target) <= 22 && hasLineOfSight(target)) {
                if (doHurtTarget(target)) playSound(SoundEvents.IRON_GOLEM_ATTACK, 1.1f, .74f);
            }
            victim = null;
        }
        if (target == null || !target.isAlive() || strikeAge() < 18) return;
        getLookControl().setLookAt(target, 28, 25);
        if (distanceToSqr(target) > 18 || !hasLineOfSight(target)) {
            if (tickCount % 5 == 0) getNavigation().moveTo(target, 1.08);
        } else if (cooldown == 0) {
            getNavigation().stop();
            victim = target;
            entityData.set(STRIKE, level().getGameTime());
            playSound(SoundEvents.PLAYER_ATTACK_SWEEP, 1.0f, .65f);
            cooldown = 36;
        }
    }

    public boolean isOrbitalHunter() { return orbitalHunter; }

    @Override
    public boolean causeFallDamage(float fallDistance, float multiplier, DamageSource source) {
        if (orbitalHunter || orbitalDescending) return false;
        return super.causeFallDamage(fallDistance, multiplier, source);
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        boolean damaged = super.hurt(source, amount);
        if (damaged && !level().isClientSide) {
            if (!entityData.get(MAGNETIZED) && source.getEntity() instanceof Player attacker && !attacker.isCreative() && !attacker.isSpectator()) {
                if (dormant() && !permanentlyDisabled) {
                    alert();
                }
                if (!permanentlyDisabled) {
                    retaliateUuid = attacker.getUUID();
                    retaliateUntil = level().getGameTime() + 140L;
                    setTarget(attacker);
                }
            }
            if (level() instanceof ServerLevel srv) {
                srv.sendParticles(ParticleTypes.ELECTRIC_SPARK, getX(), getY() + 3.2, getZ(), 8, 0.9, 1.0, 0.9, 0.1);
            }
        }
        return damaged;
    }

    @Override
    protected void dropCustomDeathLoot(DamageSource source, int looting, boolean recentlyHit) {
        super.dropCustomDeathLoot(source, looting, recentlyHit);
        if (recentlyHit && level() instanceof ServerLevel srv) {
            // Recover a raw, unidentified sample rather than a preassigned gene.
            spawnAtLocation(GeneSurvey.RAW_SAMPLE.get());
            if (orbitalHunter) {
                // Extra bonus Sentinel Core for defeating an orbital hunter unit!
                spawnAtLocation(new net.minecraft.world.item.ItemStack(MutantAlert.SENTINEL_CORE.get()));
            }
            if (source.getEntity() instanceof ServerPlayer killer && !orbitalHunter) {
                MutantAlert.addExposure(killer, 25.0f, false);
            }
            srv.playSound(null, blockPosition(), SoundEvents.GENERIC_EXPLODE, SoundSource.HOSTILE, 0.85f, 0.72f);
            srv.sendParticles(ParticleTypes.EXPLOSION_EMITTER, getX(), getY() + 2.8, getZ(), 1, 0, 0, 0, 0);
        }
    }

    private boolean isMutant(Player p) {
        return Genetics.active(p) != null;
    }

    private boolean inside(Entity e, double extra) {
        double r = radius + extra;
        return station.distToCenterSqr(e.position()) <= r * r;
    }

    private boolean isRetaliatingAgainst(Player p) {
        return retaliateUuid != null && retaliateUuid.equals(p.getUUID())
            && level().getGameTime() <= retaliateUntil && distanceToSqr(p) <= 28.0 * 28.0;
    }

    private boolean eligible(Player p) {
        if (!p.isAlive() || p.isSpectator() || p.isCreative() || isAlliedTo(p)) return false;
        if (!hasLineOfSight(p)) return false;
        if (isRetaliatingAgainst(p)) return true;
        double extra = isMutant(p) ? 4.0 : 0.0;
        double maxDist = isMutant(p) ? 24.0 : 20.0;
        return inside(p, extra) && distanceToSqr(p) <= maxDist * maxDist;
    }

    private Vec3 reactorOrigin() {
        Vec3 forward = Vec3.directionFromRotation(0, yBodyRot).normalize();
        return position().add(forward.x * 1.15, 3.85, forward.z * 1.15);
    }

    @Override
    protected void customServerAiStep() {
        super.customServerAiStep();
        if (station == null) guard(blockPosition(), radius, dormant());

        // Handle dramatic orbital descent thrusters & non-destructive landing shockwave
        if (orbitalDescending && level() instanceof ServerLevel srv) {
            resetFallDistance();
            srv.sendParticles(ParticleTypes.FLAME, getX(), getY() + 0.8, getZ(), 8, 1.1, 0.4, 1.1, 0.06);
            srv.sendParticles(ParticleTypes.LARGE_SMOKE, getX(), getY() + 1.5, getZ(), 6, 1.0, 0.6, 1.0, 0.04);
            if (onGround() || getDeltaMovement().y > -0.08) {
                orbitalDescending = false;
                station = blockPosition();
                srv.playSound(null, blockPosition(), SoundEvents.GENERIC_EXPLODE, SoundSource.HOSTILE, 1.3f, 0.7f);
                srv.playSound(null, blockPosition(), SoundEvents.ANVIL_LAND, SoundSource.HOSTILE, 1.2f, 0.55f);
                srv.sendParticles(ParticleTypes.EXPLOSION_EMITTER, getX(), getY() + 0.5, getZ(), 1, 0, 0, 0, 0);
                srv.sendParticles(ParticleTypes.CLOUD, getX(), getY() + 0.6, getZ(), 24, 2.8, 0.4, 2.8, 0.08);
                for (Player nearby : srv.getEntitiesOfClass(Player.class, getBoundingBox().inflate(5.5),
                    pl -> pl.isAlive() && !pl.isCreative() && !pl.isSpectator())) {
                    Vec3 away = nearby.position().subtract(position());
                    Vec3 push = away.lengthSqr() < 1e-4 ? new Vec3(0, 0, 1) : away.normalize();
                    nearby.push(push.x * 1.15, 0.42, push.z * 1.15);
                    nearby.hurtMarked = true;
                    nearby.displayClientMessage(Component.translatable("message.xgeneration.alert.drop_landed"), true);
                }
            }
            return;
        }
        if (orbitalHunter) {
            if (--hunterLifetime <= 0) {
                Player nearest = level().getNearestPlayer(this, 42.0);
                if (nearest == null || nearest.isCreative() || nearest.isSpectator()) {
                    if (level() instanceof ServerLevel srv) {
                        srv.sendParticles(ParticleTypes.CLOUD, getX(), getY() + 3.0, getZ(), 20, 1.4, 1.5, 1.4, 0.05);
                    }
                    discard();
                    return;
                }
            }
        }
        if (entityData.get(MAGNETIZED)) {
            commandedMelee();
            return;
        }
        if (permanentlyDisabled || dormant() || wakeAge() < 32) {
            entityData.set(CHARGING, false);
            return;
        }
        if (cooldown > 0) cooldown--;
        if (beamCooldown > 0) beamCooldown--;

        // Handle active melee strike hit frame
        if (victim != null && strikeAge() >= 9) {
            if (strikeAge() < 18 && victim instanceof Player p && p.isAlive() && !p.isCreative() && !p.isSpectator()
                && distanceToSqr(p) <= 22.0) {
                playSound(SoundEvents.IRON_GOLEM_ATTACK, 1.2f, 0.72f);
                if (doHurtTarget(p)) {
                    Vec3 away = p.position().subtract(position());
                    if (away.lengthSqr() > 1e-4) {
                        Vec3 push = away.normalize().scale(0.75);
                        p.push(push.x, 0.28, push.z);
                        p.hurtMarked = true;
                    }
                }
            }
            victim = null;
        }
        if (strikeAge() < 18) {
            if (getTarget() instanceof Player tp && !eligible(tp)) setTarget(null);
            return;
        }

        // Validate or acquire target (prioritizing mutants & retaliate attackers)
        if (!(getTarget() instanceof Player target) || !eligible(target)) {
            setTarget(null);
            entityData.set(MUTANT_ALERT, false);
        }
        if (getTarget() == null && tickCount % 8 == 0) {
            Player found = level().getNearestPlayer(getX(), getY(), getZ(), 24,
                e -> e instanceof Player p && eligible(p));
            if (found != null) {
                setTarget(found);
            }
        }

        LivingEntity curTarget = getTarget();
        if (!(curTarget instanceof Player target)) {
            beamChargeTicks = 0;
            entityData.set(CHARGING, false);
            entityData.set(MUTANT_ALERT, false);
            if (station.distToCenterSqr(position()) > 16) {
                if (tickCount % 10 == 0) {
                    getNavigation().moveTo(station.getX() + .5, station.getY(), station.getZ() + .5, 1);
                }
            } else {
                getNavigation().stop();
            }
            return;
        }

        boolean mutant = isMutant(target);
        entityData.set(MUTANT_ALERT, mutant);
        if (mutant && target instanceof ServerPlayer sp && !sp.getUUID().equals(announcedMutantUuid)) {
            announcedMutantUuid = sp.getUUID();
            ResourceLocation gene = Genetics.active(sp);
            Component geneName = gene != null ? Genetics.name(gene) : Component.literal("X");
            sp.displayClientMessage(Component.translatable("message.xgeneration.sentinel.mutant_detected", geneName), true);
            level().playSound(null, blockPosition(), SoundEvents.BEACON_POWER_SELECT, SoundSource.HOSTILE, 1.2f, 0.72f);
        }

        getLookControl().setLookAt(target, 32, 24);
        double distSqr = distanceToSqr(target);

        // --- Ranged Chest Reactor Plasma Beam (anti-kite / anti-air / outside patrol ring) ---
        if (beamChargeTicks > 0) {
            getNavigation().stop();
            beamChargeTicks--;
            // Lock aim 4 ticks before firing so attentive players can strafe & dodge
            if (beamChargeTicks > 4 || lockedBeamPoint == null) {
                lockedBeamPoint = target.getBoundingBox().getCenter();
            }
            if (level() instanceof ServerLevel srv) {
                Vec3 origin = reactorOrigin();
                srv.sendParticles(beamAgainstMutant ? MUTANT_DUST : PLASMA_DUST,
                    origin.x, origin.y, origin.z, 5, 0.45, 0.45, 0.45, 0.02);
                if (beamChargeTicks == 18 || beamChargeTicks == 10) {
                    srv.playSound(null, blockPosition(), SoundEvents.BEACON_ACTIVATE, SoundSource.HOSTILE, 0.9f, 1.25f + (22 - beamChargeTicks) * 0.03f);
                }
                if (beamChargeTicks == 0) {
                    fireReactorBeam(srv, origin, lockedBeamPoint, beamAgainstMutant);
                    entityData.set(CHARGING, false);
                    beamCooldown = beamAgainstMutant ? 72 : 90;
                }
            }
            return;
        }

        boolean targetOutsidePatrol = !inside(target, mutant ? 2.0 : 0.0);
        boolean targetElevated = target.getY() - getY() > 2.6;
        if (beamCooldown <= 0 && distSqr >= 5.2 * 5.2 && distSqr <= 28.0 * 28.0
            && (targetOutsidePatrol || targetElevated || distSqr >= 8.5 * 8.5 || isRetaliatingAgainst(target))) {
            beamChargeTicks = 22;
            beamAgainstMutant = mutant;
            lockedBeamPoint = target.getBoundingBox().getCenter();
            entityData.set(CHARGING, true);
            getNavigation().stop();
            level().playSound(null, blockPosition(), SoundEvents.GUARDIAN_ATTACK, SoundSource.HOSTILE, 1.1f, 0.75f);
            return;
        }

        // --- Melee Pursuit & Strike (only chase inside patrol zone) ---
        if (!inside(this, 2.0) && !inside(target, 0.0)) {
            if (tickCount % 10 == 0) {
                getNavigation().moveTo(station.getX() + .5, station.getY(), station.getZ() + .5, 1);
            }
            return;
        }

        if (distSqr > 18.0) {
            if (tickCount % 5 == 0) getNavigation().moveTo(target, mutant ? 1.08 : 1.0);
            if (getNavigation().isDone() && distSqr < 42.0 && inside(target, 2.0)) {
                getMoveControl().setWantedPosition(target.getX(), target.getY(), target.getZ(), 1.0);
            }
            // Anti-stall nudge for 3.5-wide giant around factory pillars
            if (position().distanceToSqr(lastPos) < 0.0025) {
                if (++stallTicks >= 16) {
                    stallTicks = 0;
                    getMoveControl().setWantedPosition(target.getX(), target.getY(), target.getZ(), 1.05);
                }
            } else {
                stallTicks = 0;
                lastPos = position();
            }
        } else {
            getNavigation().stop();
            if (cooldown == 0) {
                victim = target;
                entityData.set(STRIKE, level().getGameTime());
                playSound(SoundEvents.PLAYER_ATTACK_SWEEP, 1.1f, 0.55f);
                cooldown = mutant ? 36 : 42;
            }
        }
    }

    private void fireReactorBeam(ServerLevel srv, Vec3 from, Vec3 aimPoint, boolean mutant) {
        Vec3 dir = aimPoint.subtract(from);
        if (dir.lengthSqr() < 1e-4) dir = getLookAngle();
        dir = dir.normalize();
        Vec3 maxEnd = from.add(dir.scale(30.0));
        Vec3 hitPos = srv.clip(new ClipContext(from, maxEnd, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this)).getLocation();

        SentinelFx.broadcastBeam(srv, from, hitPos, mutant, 12);
        srv.playSound(null, blockPosition(), SoundEvents.WARDEN_SONIC_BOOM, SoundSource.HOSTILE, 1.05f, 1.35f);
        srv.playSound(null, blockPosition(), SoundEvents.BLAZE_SHOOT, SoundSource.HOSTILE, 0.9f, 0.72f);
        srv.sendParticles(mutant ? MUTANT_DUST : PLASMA_DUST, hitPos.x, hitPos.y, hitPos.z, 18, 0.45, 0.45, 0.45, 0.08);
        srv.sendParticles(ParticleTypes.FLAME, hitPos.x, hitPos.y, hitPos.z, 10, 0.3, 0.3, 0.3, 0.05);

        // Non-destructive line-segment damage check
        double len = hitPos.distanceTo(from);
        if (len < 0.2) return;
        Vec3 axis = hitPos.subtract(from).scale(1.0 / len);
        AABB box = new AABB(from, hitPos).inflate(1.2);
        float dmg = mutant ? 10.0f : 8.0f;
        for (Player p : srv.getEntitiesOfClass(Player.class, box, pl -> pl.isAlive() && !pl.isCreative() && !pl.isSpectator())) {
            Vec3 center = p.getBoundingBox().getCenter();
            double proj = Mth.clamp(center.subtract(from).dot(axis), 0.0, len);
            Vec3 closest = from.add(axis.scale(proj));
            if (closest.distanceToSqr(center) <= 1.25 * 1.25) {
                p.hurt(damageSources().mobAttack(this), dmg);
                Vec3 push = axis.scale(0.85);
                p.push(push.x, 0.26, push.z);
                p.hurtMarked = true;
            }
        }
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        if (station != null) tag.putLong("Station", station.asLong());
        tag.putInt("GuardRadius", radius);
        tag.putBoolean("Dormant", entityData.get(ASLEEP));
        tag.putBoolean("Awakened", awakened);
        tag.putBoolean("Disabled", permanentlyDisabled);
        tag.putBoolean("OrbitalHunter", orbitalHunter);
        tag.putInt("HunterLife", hunterLifetime);
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        station = tag.contains("Station") ? BlockPos.of(tag.getLong("Station")) : blockPosition();
        radius = tag.contains("GuardRadius") ? Mth.clamp(tag.getInt("GuardRadius"), 4, 64) : 24;
        boolean dorm = tag.getBoolean("Dormant");
        permanentlyDisabled = tag.getBoolean("Disabled");
        awakened = tag.contains("Awakened") ? tag.getBoolean("Awakened") : !dorm;
        orbitalHunter = tag.getBoolean("OrbitalHunter");
        hunterLifetime = tag.contains("HunterLife") ? tag.getInt("HunterLife") : 1800;

        entityData.set(ASLEEP, dorm || permanentlyDisabled);
        // Never replay wake animation on reload if Sentinel was already awake!
        entityData.set(WAKE, (!dorm && awakened) ? -1000L : -1L);
        entityData.set(STRIKE, -1L);
        entityData.set(CHARGING, false);
        entityData.set(MUTANT_ALERT, false);
    }
}
