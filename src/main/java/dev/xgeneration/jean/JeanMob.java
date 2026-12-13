package dev.xgeneration.jean;

import dev.xgeneration.genetics.GeneSurvey;
import dev.xgeneration.mutant.MutantNpc;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerLevelAccessor;

public final class JeanMob extends PathfinderMob implements NeutralMob, MutantNpc {
    @Override public GeneSurvey.Lineage geneLineage() { return GeneSurvey.Lineage.PHOENIX; }
    private static final EntityDataAccessor<Boolean> PHOENIX =
            SynchedEntityData.defineId(JeanMob.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Integer> CAST =
            SynchedEntityData.defineId(JeanMob.class, EntityDataSerializers.INT);
    private static final int ANGER_DURATION = 30 * 20;
    private UUID aggressor;
    private int anger, unseen, calmTicks;
    private BlockPos origin;

    public JeanMob(EntityType<? extends JeanMob> type, Level level) {
        super(type, level);
    }

    public static AttributeSupplier.Builder attributes() {
        return Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 120)
                .add(Attributes.MOVEMENT_SPEED, .29)
                .add(Attributes.FOLLOW_RANGE, 40)
                .add(Attributes.ARMOR, 6)
                .add(Attributes.KNOCKBACK_RESISTANCE, .3)
                .add(Attributes.ATTACK_DAMAGE, 5);
    }

    public static boolean canSpawn(EntityType<JeanMob> type, ServerLevelAccessor level,
                                   MobSpawnType reason, BlockPos pos, RandomSource random) {
        return Mob.checkMobSpawnRules(type, level, reason, pos, random)
                && (reason == MobSpawnType.SPAWNER ||
                    (level.getBlockState(pos.below()).is(BlockTags.ANIMALS_SPAWNABLE_ON)
                    && level.getMaxLocalRawBrightness(pos) >= 9));
    }

    @Override protected void registerGoals() {
        goalSelector.addGoal(0, new FloatGoal(this));
        goalSelector.addGoal(1, new JeanCombat(this));
        goalSelector.addGoal(4, new WaterAvoidingRandomStrollGoal(this, .8));
        goalSelector.addGoal(5, new LookAtPlayerGoal(this, Player.class, 8));
        goalSelector.addGoal(6, new RandomLookAroundGoal(this));
    }

    @Override protected void defineSynchedData() {
        super.defineSynchedData();
        entityData.define(PHOENIX, false);
        entityData.define(CAST, 0);
    }

    public boolean isPhoenix() { return entityData.get(PHOENIX); }
    public void setPhoenix(boolean value) { entityData.set(PHOENIX, value); }
    public int getCastKind() { return entityData.get(CAST); }
    public void setCastKind(int value) { entityData.set(CAST, value); }

    @Override public int getRemainingPersistentAngerTime() { return anger; }
    @Override public void setRemainingPersistentAngerTime(int value) {
        anger = Math.min(ANGER_DURATION, Math.max(0, value));
    }
    @Override public UUID getPersistentAngerTarget() { return aggressor; }
    @Override public void setPersistentAngerTarget(UUID value) { aggressor = value; }
    @Override public void startPersistentAngerTimer() { anger = ANGER_DURATION; }

    private boolean eligible(LivingEntity entity) {
        return entity != null && !(entity instanceof JeanMob) && entity.isAlive()
                && entity.level() == level() && !entity.isRemoved() && !entity.isSpectator()
                && !(entity instanceof Player player && player.isCreative())
                && !isAlliedTo(entity) && super.canAttack(entity);
    }

    @Override public boolean canAttack(LivingEntity entity) {
        return anger > 0 && eligible(entity) && entity.getUUID().equals(aggressor)
                && distanceToSqr(entity) <= 40 * 40
                && (origin == null || origin.closerToCenterThan(position(), 40));
    }

    @Override public boolean hurt(DamageSource damage, float amount) {
        if (!super.hurt(damage, amount)) return false;
        if (!level().isClientSide && isAlive()) {
            calmTicks = 0;
            // getEntity resolves a projectile's shooter, not the projectile or nearest player.
            if (amount > 0 && damage.getEntity() instanceof LivingEntity attacker
                    && eligible(attacker) && distanceToSqr(attacker) <= 40 * 40) {
                if (origin == null) origin = blockPosition();
                aggressor = attacker.getUUID();
                startPersistentAngerTimer();
                unseen = 0;
                if (getTarget() != attacker) setTarget(attacker);
            }
        }
        return true;
    }

    @Override public void stopBeingAngry() {
        NeutralMob.super.stopBeingAngry();
        getNavigation().stop();
        setCastKind(0);
        setPhoenix(false);
        origin = null;
        unseen = calmTicks = 0;
    }

    @Override protected void customServerAiStep() {
        super.customServerAiStep();
        if (aggressor == null) {
            if (getTarget() != null || anger != 0 || isPhoenix()) stopBeingAngry();
            if (++calmTicks >= 100 && calmTicks % 40 == 0 && getHealth() < getMaxHealth()) heal(2);
            return;
        }
        if (--anger <= 0) {
            stopBeingAngry();
            return;
        }
        LivingEntity target = getTarget();
        if (target == null) {
            // Loaded chunks only. Allow a short grace period for entity load order.
            Entity loaded = ((ServerLevel)level()).getEntity(aggressor);
            if (loaded == null) {
                if (++unseen >= 120) stopBeingAngry();
                return;
            }
            if (loaded instanceof LivingEntity living && canAttack(living)) {
                setTarget(living);
                target = getTarget();
            }
        }
        if (!canAttack(target)) {
            stopBeingAngry();
        } else if (hasLineOfSight(target)) {
            unseen = 0;
        } else if (++unseen >= 120) {
            stopBeingAngry();
        }
    }

    @Override protected InteractionResult mobInteract(Player player, InteractionHand hand) {
        ItemStack held = player.getItemInHand(hand);
        if (held.is(GeneSurvey.EXTRACTOR.get())) return InteractionResult.PASS;
        boolean feed = held.is(Items.APPLE) && getHealth() < getMaxHealth();
        if (!held.isEmpty() && !feed) return super.mobInteract(player, hand);
        if (!level().isClientSide) {
            if (!isAngry()) {
                getNavigation().stop();
                getLookControl().setLookAt(player, 30, 30);
                if (feed) {
                    if (!player.getAbilities().instabuild) held.shrink(1);
                    heal(8);
                    playSound(SoundEvents.GENERIC_EAT, .8f, 1);
                }
            }
            player.displayClientMessage(Component.translatable("entity.xgeneration.jean_grey."
                    + (isAngry() ? "warning" : "greeting")), true);
        }
        return InteractionResult.sidedSuccess(level().isClientSide);
    }

    @Override public boolean canBeLeashed(Player player) { return false; }
    @Override protected int calculateFallDamage(float distance, float multiplier) {
        return isPhoenix() ? 0 : super.calculateFallDamage(distance, multiplier * .25f);
    }

    @Override public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        addPersistentAngerSaveData(tag);
        if (origin != null) tag.putLong("JeanOrigin", origin.asLong());
        tag.putBoolean("JeanPhoenix", isPhoenix());
    }

    @Override public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        readPersistentAngerSaveData(level(), tag);
        origin = tag.contains("JeanOrigin") ? BlockPos.of(tag.getLong("JeanOrigin")) : null;
        setPhoenix(aggressor != null && anger > 0 && tag.getBoolean("JeanPhoenix"));
        // Target acquisition and attack windups restart after load; never replay a queued cast.
        setCastKind(0);
    }
}
