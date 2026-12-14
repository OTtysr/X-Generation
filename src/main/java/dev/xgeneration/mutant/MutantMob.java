package dev.xgeneration.mutant;

import dev.xgeneration.genetics.GeneSurvey;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.NeutralMob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal;
import net.minecraft.world.entity.ai.goal.WaterAvoidingRandomStrollGoal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerLevelAccessor;

import java.util.UUID;

public abstract class MutantMob extends PathfinderMob implements NeutralMob, MutantNpc {
    private static final EntityDataAccessor<Integer> CAST =
        SynchedEntityData.defineId(MutantMob.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Boolean> ALTERNATE =
        SynchedEntityData.defineId(MutantMob.class, EntityDataSerializers.BOOLEAN);
    private static final int ANGER_DURATION = 30 * 20;

    private UUID aggressor;
    private int anger;
    private int unseen;
    private int calmTicks;
    private BlockPos origin;

    protected MutantMob(EntityType<? extends MutantMob> type, Level level) {
        super(type, level);
    }

    public abstract String profileKey();

    public boolean supportsAlternateForm() {
        return false;
    }

    public static <T extends MutantMob> boolean canSpawn(EntityType<T> type, ServerLevelAccessor level,
                                                         MobSpawnType reason, BlockPos pos, RandomSource random) {
        return Mob.checkMobSpawnRules(type, level, reason, pos, random)
            && (reason == MobSpawnType.SPAWNER
                || ((level.getBlockState(pos.below()).is(BlockTags.ANIMALS_SPAWNABLE_ON)
                    || level.getBlockState(pos.below()).is(BlockTags.SAND)
                    || level.getBlockState(pos.below()).is(BlockTags.TERRACOTTA))
                    && level.getMaxLocalRawBrightness(pos) >= 9));
    }

    @Override
    protected void registerGoals() {
        goalSelector.addGoal(0, new FloatGoal(this));
        goalSelector.addGoal(1, new MutantCombat(this));
        goalSelector.addGoal(4, new WaterAvoidingRandomStrollGoal(this, 0.8));
        goalSelector.addGoal(5, new LookAtPlayerGoal(this, Player.class, 8.0f));
        goalSelector.addGoal(6, new RandomLookAroundGoal(this));
    }

    @Override
    protected void defineSynchedData() {
        super.defineSynchedData();
        entityData.define(CAST, 0);
        entityData.define(ALTERNATE, false);
    }

    public int getCastKind() { return entityData.get(CAST); }
    public void setCastKind(int value) { entityData.set(CAST, value); }
    public boolean isAlternate() { return entityData.get(ALTERNATE); }
    public void setAlternate(boolean value) {
        if (entityData.get(ALTERNATE) != value) {
            entityData.set(ALTERNATE, value);
            refreshDimensions();
        }
    }

    @Override
    public void onSyncedDataUpdated(EntityDataAccessor<?> key) {
        super.onSyncedDataUpdated(key);
        if (ALTERNATE.equals(key)) {
            refreshDimensions();
        }
    }

    @Override public int getRemainingPersistentAngerTime() { return anger; }
    @Override public void setRemainingPersistentAngerTime(int value) {
        anger = Math.min(ANGER_DURATION, Math.max(0, value));
    }
    @Override public UUID getPersistentAngerTarget() { return aggressor; }
    @Override public void setPersistentAngerTarget(UUID value) { aggressor = value; }
    @Override public void startPersistentAngerTimer() { anger = ANGER_DURATION; }

    private boolean eligible(LivingEntity entity) {
        return entity != null && entity != this && !(entity instanceof MutantNpc) && entity.isAlive()
            && entity.level() == level() && !entity.isRemoved() && !entity.isSpectator()
            && !(entity instanceof Player player && player.isCreative())
            && !isAlliedTo(entity) && super.canAttack(entity);
    }

    @Override
    public boolean canAttack(LivingEntity entity) {
        return anger > 0 && eligible(entity) && entity.getUUID().equals(aggressor)
            && distanceToSqr(entity) <= 40 * 40
            && (origin == null || origin.closerToCenterThan(position(), 40));
    }

    @Override
    public boolean hurt(DamageSource damage, float amount) {
        if (!super.hurt(damage, amount)) return false;
        if (!level().isClientSide && isAlive()) {
            calmTicks = 0;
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

    @Override
    public void stopBeingAngry() {
        NeutralMob.super.stopBeingAngry();
        getNavigation().stop();
        setCastKind(0);
        if (supportsAlternateForm()) setAlternate(false);
        origin = null;
        unseen = calmTicks = 0;
    }

    @Override
    protected void customServerAiStep() {
        super.customServerAiStep();
        if (aggressor == null) {
            if (getTarget() != null || anger != 0 || isAlternate()) stopBeingAngry();
            if (++calmTicks >= 100 && calmTicks % 40 == 0 && getHealth() < getMaxHealth()) heal(2);
            return;
        }
        if (--anger <= 0) {
            stopBeingAngry();
            return;
        }
        LivingEntity target = getTarget();
        if (target == null) {
            Entity loaded = ((ServerLevel) level()).getEntity(aggressor);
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

    @Override
    protected InteractionResult mobInteract(Player player, InteractionHand hand) {
        ItemStack held = player.getItemInHand(hand);
        if (held.is(GeneSurvey.EXTRACTOR.get())) {
            return InteractionResult.PASS;
        }
        if (!held.isEmpty()) {
            return super.mobInteract(player, hand);
        }
        if (!level().isClientSide) {
            if (!isAngry()) {
                getNavigation().stop();
                getLookControl().setLookAt(player, 30, 30);
            }
            player.displayClientMessage(Component.translatable("entity.xgeneration." + profileKey() + "."
                + (isAngry() ? "warning" : "greeting")), true);
        }
        return InteractionResult.sidedSuccess(level().isClientSide);
    }

    @Override public boolean canBeLeashed(Player player) { return false; }

    @Override
    protected int calculateFallDamage(float distance, float multiplier) {
        return super.calculateFallDamage(distance, multiplier * 0.25f);
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        addPersistentAngerSaveData(tag);
        if (origin != null) tag.putLong("MutantOrigin", origin.asLong());
        tag.putBoolean("MutantAlternate", isAlternate());
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        readPersistentAngerSaveData(level(), tag);
        origin = tag.contains("MutantOrigin") ? BlockPos.of(tag.getLong("MutantOrigin")) : null;
        setAlternate(supportsAlternateForm() && aggressor != null && anger > 0 && tag.getBoolean("MutantAlternate"));
        setCastKind(0);
    }

    public static final class MagnetoMob extends MutantMob {
        public MagnetoMob(EntityType<? extends MagnetoMob> type, Level level) { super(type, level); }
        @Override public GeneSurvey.Lineage geneLineage() { return GeneSurvey.Lineage.MAGNETO; }
        @Override public String profileKey() { return "magneto"; }
        @Override protected int calculateFallDamage(float distance, float multiplier) { return 0; }

        public static AttributeSupplier.Builder attributes() {
            return Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 125)
                .add(Attributes.MOVEMENT_SPEED, 0.29)
                .add(Attributes.FOLLOW_RANGE, 40)
                .add(Attributes.ARMOR, 8)
                .add(Attributes.KNOCKBACK_RESISTANCE, 0.35)
                .add(Attributes.ATTACK_DAMAGE, 5);
        }
    }

    public static final class XavierMob extends MutantMob {
        public XavierMob(EntityType<? extends XavierMob> type, Level level) { super(type, level); }
        @Override public GeneSurvey.Lineage geneLineage() { return GeneSurvey.Lineage.XAVIER; }
        @Override public String profileKey() { return "xavier"; }

        public static AttributeSupplier.Builder attributes() {
            return Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 100)
                .add(Attributes.MOVEMENT_SPEED, 0.27)
                .add(Attributes.FOLLOW_RANGE, 40)
                .add(Attributes.ARMOR, 4)
                .add(Attributes.KNOCKBACK_RESISTANCE, 0.25)
                .add(Attributes.ATTACK_DAMAGE, 4);
        }
    }

    public static final class ApocalypseMob extends MutantMob {
        private static final EntityDimensions GIANT_SIZE = EntityDimensions.scalable(1.05f, 3.10f);

        public ApocalypseMob(EntityType<? extends ApocalypseMob> type, Level level) { super(type, level); }
        @Override public GeneSurvey.Lineage geneLineage() { return GeneSurvey.Lineage.APOCALYPSE; }
        @Override public String profileKey() { return "apocalypse"; }
        @Override public boolean supportsAlternateForm() { return true; }

        @Override
        public EntityDimensions getDimensions(Pose pose) {
            return isAlternate() ? GIANT_SIZE : super.getDimensions(pose);
        }

        public static AttributeSupplier.Builder attributes() {
            return Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 160)
                .add(Attributes.MOVEMENT_SPEED, 0.27)
                .add(Attributes.FOLLOW_RANGE, 42)
                .add(Attributes.ARMOR, 10)
                .add(Attributes.KNOCKBACK_RESISTANCE, 0.5)
                .add(Attributes.ATTACK_DAMAGE, 7);
        }
    }

    public static final class CyclopsMob extends MutantMob {
        public CyclopsMob(EntityType<? extends CyclopsMob> type, Level level) { super(type, level); }
        @Override public GeneSurvey.Lineage geneLineage() { return GeneSurvey.Lineage.CYCLOPS; }
        @Override public String profileKey() { return "cyclops"; }

        public static AttributeSupplier.Builder attributes() {
            return Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 120)
                .add(Attributes.MOVEMENT_SPEED, 0.30)
                .add(Attributes.FOLLOW_RANGE, 42)
                .add(Attributes.ARMOR, 6)
                .add(Attributes.KNOCKBACK_RESISTANCE, 0.3)
                .add(Attributes.ATTACK_DAMAGE, 5);
        }
    }

    public static final class QuicksilverMob extends MutantMob {
        public QuicksilverMob(EntityType<? extends QuicksilverMob> type, Level level) { super(type, level); }
        @Override public GeneSurvey.Lineage geneLineage() { return GeneSurvey.Lineage.QUICKSILVER; }
        @Override public String profileKey() { return "quicksilver"; }
        @Override public boolean supportsAlternateForm() { return true; }
        @Override protected int calculateFallDamage(float distance, float multiplier) { return 0; }

        public static AttributeSupplier.Builder attributes() {
            return Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 110)
                .add(Attributes.MOVEMENT_SPEED, 0.44)
                .add(Attributes.FOLLOW_RANGE, 44)
                .add(Attributes.ARMOR, 4)
                .add(Attributes.KNOCKBACK_RESISTANCE, 0.25)
                .add(Attributes.ATTACK_DAMAGE, 5);
        }
    }

    public static final class BlackBoltMob extends MutantMob {
        public BlackBoltMob(EntityType<? extends BlackBoltMob> type, Level level) { super(type, level); }
        @Override public GeneSurvey.Lineage geneLineage() { return GeneSurvey.Lineage.BLACK_BOLT; }
        @Override public String profileKey() { return "black_bolt"; }
        @Override public boolean supportsAlternateForm() { return true; }
        @Override protected int calculateFallDamage(float distance, float multiplier) { return 0; }

        public static AttributeSupplier.Builder attributes() {
            return Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 145)
                .add(Attributes.MOVEMENT_SPEED, 0.30)
                .add(Attributes.FOLLOW_RANGE, 44)
                .add(Attributes.ARMOR, 8)
                .add(Attributes.KNOCKBACK_RESISTANCE, 0.5)
                .add(Attributes.ATTACK_DAMAGE, 7);
        }
    }

    public static final class ScarletWitchMob extends MutantMob {
        public ScarletWitchMob(EntityType<? extends ScarletWitchMob> type, Level level) { super(type, level); }
        @Override public GeneSurvey.Lineage geneLineage() { return GeneSurvey.Lineage.SCARLET_WITCH; }
        @Override public String profileKey() { return "scarlet_witch"; }
        @Override public boolean supportsAlternateForm() { return true; }
        @Override protected int calculateFallDamage(float distance, float multiplier) { return 0; }

        public static AttributeSupplier.Builder attributes() {
            return Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 150)
                .add(Attributes.MOVEMENT_SPEED, 0.30)
                .add(Attributes.FOLLOW_RANGE, 44)
                .add(Attributes.ARMOR, 6)
                .add(Attributes.KNOCKBACK_RESISTANCE, 0.45)
                .add(Attributes.ATTACK_DAMAGE, 7);
        }
    }
}
