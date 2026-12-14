package dev.xgeneration.sentinel;

import dev.xgeneration.XGeneration;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import net.minecraftforge.common.ForgeSpawnEggItem;
import net.minecraftforge.event.entity.EntityAttributeCreationEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.*;

public final class HeavySentinel extends PathfinderMob {
    public static final String ID = "heavy_sentinel";
    private static final DeferredRegister<EntityType<?>> TYPES = DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, XGeneration.ID);
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, XGeneration.ID);
    public static final RegistryObject<EntityType<HeavySentinel>> TYPE = TYPES.register(ID, () ->
        EntityType.Builder.of(HeavySentinel::new, MobCategory.CREATURE).sized(3.5f, 6f)
            .clientTrackingRange(10).updateInterval(2).build(XGeneration.id(ID).toString()));
    public static final RegistryObject<ForgeSpawnEggItem> EGG = ITEMS.register(ID + "_spawn_egg", () ->
        new ForgeSpawnEggItem(TYPE, 0x273e69, 0x9960ac, new Item.Properties()));

    public static void register(IEventBus bus) {
        TYPES.register(bus);
        ITEMS.register(bus);
        bus.addListener((EntityAttributeCreationEvent e) -> e.put(TYPE.get(), Mob.createMobAttributes()
            .add(Attributes.MAX_HEALTH, 120).add(Attributes.ARMOR, 10)
            .add(Attributes.MOVEMENT_SPEED, .22).add(Attributes.KNOCKBACK_RESISTANCE, .9)
            .add(Attributes.ATTACK_DAMAGE, 9).add(Attributes.FOLLOW_RANGE, 20).build()));
    }

    private static final EntityDataAccessor<Boolean> ASLEEP = SynchedEntityData.defineId(HeavySentinel.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Long> WAKE = SynchedEntityData.defineId(HeavySentinel.class, EntityDataSerializers.LONG);
    private static final EntityDataAccessor<Long> STRIKE = SynchedEntityData.defineId(HeavySentinel.class, EntityDataSerializers.LONG);
    private BlockPos station;
    private int radius = 24;
    private int cooldown;
    private LivingEntity victim;

    public HeavySentinel(EntityType<? extends HeavySentinel> type, Level level) {
        super(type, level);
        setPersistenceRequired();
    }

    @Override protected void defineSynchedData() {
        super.defineSynchedData();
        entityData.define(ASLEEP, false);
        entityData.define(WAKE, -1L);
        entityData.define(STRIKE, -1L);
    }

    public boolean dormant() { return entityData.get(ASLEEP); }
    public long wakeAge() { return level().getGameTime() - entityData.get(WAKE); }
    public long strikeAge() {
        long start = entityData.get(STRIKE);
        return start < 0 ? Long.MAX_VALUE : level().getGameTime() - start;
    }

    // A factory controller can position the guard asleep, then signal an alarm.
    public void guard(BlockPos center, int blocks, boolean asleep) {
        station = center.immutable();
        radius = Math.max(4, Math.min(64, blocks));
        entityData.set(ASLEEP, asleep);
        entityData.set(WAKE, level().getGameTime());
        entityData.set(STRIKE, -1L);
        victim = null;
        setTarget(null);
        getNavigation().stop();
    }

    public void alert() {
        if (dormant()) guard(station == null ? blockPosition() : station, radius, false);
    }

    private boolean inside(Entity e) {
        return station.distToCenterSqr(e.position()) <= radius * radius;
    }

    private boolean eligible(Player p) {
        return p.isAlive() && !p.isSpectator() && !p.isCreative() && !isAlliedTo(p)
            && inside(p) && distanceToSqr(p) <= 400 && hasLineOfSight(p);
    }

    @Override protected void customServerAiStep() {
        super.customServerAiStep();
        if (station == null) guard(blockPosition(), radius, dormant());
        if (dormant() || wakeAge() < 32) return;
        if (cooldown > 0) cooldown--;
        if (victim != null && strikeAge() >= 9) {
            if (strikeAge() < 18 && inside(this) && victim instanceof Player p && eligible(p)
                && distanceToSqr(p) <= 16) doHurtTarget(p);
            victim = null;
        }
        if (strikeAge() < 18) {
            if (getTarget() != null && !inside(getTarget())) setTarget(null);
            return;
        }
        if (!(getTarget() instanceof Player target) || !eligible(target) || !inside(this)) setTarget(null);
        if (getTarget() == null && tickCount % 10 == 0 && inside(this))
            setTarget(level().getNearestPlayer(getX(), getY(), getZ(), 18, e -> e instanceof Player p && eligible(p)));
        LivingEntity target = getTarget();
        if (target == null) {
            if (station.distToCenterSqr(position()) > 16) {
                if (tickCount % 10 == 0) getNavigation().moveTo(station.getX()+.5, station.getY(), station.getZ()+.5, 1);
            } else getNavigation().stop();
            return;
        }
        getLookControl().setLookAt(target, 25, 20);
        if (distanceToSqr(target) > 12.25) {
            if (tickCount % 5 == 0) getNavigation().moveTo(target, 1);
            // Wide mobs can finish their path one node short of melee range.
            if (getNavigation().isDone() && distanceToSqr(target) < 36)
                getMoveControl().setWantedPosition(target.getX(), target.getY(), target.getZ(), 1);
        } else {
            getNavigation().stop();
            if (cooldown == 0) {
                victim = target;
                entityData.set(STRIKE, level().getGameTime());
                cooldown = 42;
            }
        }
    }

    @Override public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        if (station != null) tag.putLong("Station", station.asLong());
        tag.putInt("GuardRadius", radius);
        tag.putBoolean("Dormant", dormant());
    }

    @Override public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        guard(tag.contains("Station") ? BlockPos.of(tag.getLong("Station")) : blockPosition(),
            tag.contains("GuardRadius") ? tag.getInt("GuardRadius") : 24, tag.getBoolean("Dormant"));
    }
}
