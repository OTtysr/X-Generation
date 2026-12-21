package dev.xgeneration.hulk;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.entity.IEntityAdditionalSpawnData;
import net.minecraftforge.network.NetworkHooks;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 承载被浩克抓起的树木、方块簇或结构残片实体，支持举过头顶跟随与沿准星高速投掷碎裂造成范围伤害。
 */
public final class HulkThrownEntity extends Entity implements IEntityAdditionalSpawnData {
    private static final EntityDataAccessor<Boolean> DATA_HELD =
        SynchedEntityData.defineId(HulkThrownEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Integer> DATA_OWNER_ID =
        SynchedEntityData.defineId(HulkThrownEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Float> DATA_CHARGE =
        SynchedEntityData.defineId(HulkThrownEntity.class, EntityDataSerializers.FLOAT);

    private final List<BlockEntry> blocks = new ArrayList<>();
    @Nullable
    private UUID ownerUuid;
    private int flightTicks;

    public HulkThrownEntity(EntityType<? extends HulkThrownEntity> type, Level level) {
        super(type, level);
        this.noPhysics = true;
    }

    /**
     * 设置抓起的方块列表（坐标为相对抓起中心点的整数偏移）。
     */
    public void setBlocks(List<BlockEntry> entries) {
        blocks.clear();
        blocks.addAll(entries);
    }

    /**
     * 获取当前承载的方块列表供客户端渲染器绘制。
     */
    public List<BlockEntry> getBlocks() {
        return blocks;
    }

    /**
     * 绑定举起该物体的玩家。
     */
    public void setOwner(Player player) {
        ownerUuid = player.getUUID();
        entityData.set(DATA_OWNER_ID, player.getId());
    }

    /**
     * 返回绑定玩家的实体 ID（未绑定时返回 {@code -1}）。
     */
    public int getOwnerId() {
        return entityData.get(DATA_OWNER_ID);
    }

    /**
     * 返回当前是否正被举在玩家头顶。
     */
    public boolean isHeld() {
        return entityData.get(DATA_HELD);
    }

    /**
     * 返回当前飞行蓄力值（{@code 0.0F..1.0F}）。
     */
    public float getCharge() {
        return entityData.get(DATA_CHARGE);
    }

    /**
     * 沿指定方向与速度投掷出去。
     */
    public void launch(Vec3 direction, float charge) {
        float c = Mth.clamp(charge, 0F, 1.0F);
        entityData.set(DATA_HELD, false);
        entityData.set(DATA_CHARGE, c);
        double speed = Mth.lerp(c, 1.65F, 3.35F);
        Vec3 norm = direction.normalize();
        setDeltaMovement(norm.x * speed, norm.y * speed + 0.14, norm.z * speed);
        flightTicks = 0;
    }

    /**
     * 获取已存在的玩家引用（未加载或已离线返回 {@code null}）。
     */
    @Nullable
    private Player resolveOwner() {
        int id = entityData.get(DATA_OWNER_ID);
        if (id >= 0 && level().getEntity(id) instanceof Player player) {
            return player;
        }
        if (ownerUuid != null && level() instanceof ServerLevel serverLevel) {
            return serverLevel.getPlayerByUUID(ownerUuid);
        }
        return null;
    }

    @Override
    protected void defineSynchedData() {
        entityData.define(DATA_HELD, true);
        entityData.define(DATA_OWNER_ID, -1);
        entityData.define(DATA_CHARGE, 0F);
    }

    @Override
    public void tick() {
        super.tick();
        if (isHeld()) {
            Player owner = resolveOwner();
            if (owner == null || !owner.isAlive()) {
                if (!level().isClientSide) {
                    shatter(position(), 0F, null);
                }
                return;
            }
            Vec3 look = owner.getLookAngle();
            double hLen = Math.hypot(look.x, look.z);
            double fx = hLen > 0.001 ? look.x / hLen : 0.0;
            double fz = hLen > 0.001 ? look.z / hLen : 0.0;
            setPos(owner.getX() + fx * 0.18, owner.getY() + 2.86, owner.getZ() + fz * 0.18);
            setDeltaMovement(Vec3.ZERO);
            return;
        }

        Vec3 vel = getDeltaMovement();
        Vec3 next = position().add(vel);
        if (!level().isClientSide) {
            flightTicks++;
            Player owner = resolveOwner();
            // 射线检测避免高速投掷穿透薄墙。
            BlockHitResult blockHit = level().clip(new ClipContext(
                position(), next, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this));
            if (blockHit.getType() == HitResult.Type.BLOCK) {
                shatter(blockHit.getLocation(), getCharge(), owner);
                return;
            }
            AABB sweep = getBoundingBox().expandTowards(vel).inflate(0.55);
            List<LivingEntity> hitEntities = level().getEntitiesOfClass(
                LivingEntity.class,
                sweep,
                e -> e.isAlive() && !e.isSpectator() && e != owner
            );
            if (!hitEntities.isEmpty()) {
                shatter(next, getCharge(), owner);
                return;
            }
            if (flightTicks > 160 || getY() < level().getMinBuildHeight() - 16) {
                shatter(position(), getCharge(), owner);
                return;
            }
        }

        setPos(next.x, next.y, next.z);
        setDeltaMovement(vel.x * 0.99, vel.y - 0.055, vel.z * 0.99);
        if (level().isClientSide && flightTicks % 2 == 0) {
            level().addParticle(ParticleTypes.CAMPFIRE_COSY_SMOKE, getX(), getY(), getZ(), 0.0, 0.02, 0.0);
        }
    }

    /**
     * 在撞击点碎裂所有承载方块并结算范围伤害、击退与碎屑音效。
     */
    public void shatter(Vec3 impactPos, float charge, @Nullable Player owner) {
        if (isRemoved()) {
            return;
        }
        if (level() instanceof ServerLevel serverLevel) {
            float c = Mth.clamp(charge, 0F, 1.0F);
            int count = Math.max(1, blocks.size());
            float massBonus = Math.min(10.0F, count * 0.35F);
            float damage = Mth.lerp(c, 12.0F, 30.0F) + massBonus;
            double radius = Mth.lerp(c, 2.8F, 4.4F) + Math.min(1.5, count * 0.04);
            double knockback = Mth.lerp(c, 1.1F, 2.4F);

            AABB area = new AABB(
                impactPos.x - radius, impactPos.y - radius * 0.75, impactPos.z - radius,
                impactPos.x + radius, impactPos.y + radius * 0.75, impactPos.z + radius
            );
            List<LivingEntity> targets = serverLevel.getEntitiesOfClass(
                LivingEntity.class,
                area,
                e -> e.isAlive() && !e.isSpectator() && e != owner
            );
            for (LivingEntity target : targets) {
                Vec3 diff = target.position().subtract(impactPos);
                double dist = Math.hypot(diff.x, diff.z);
                if (dist > radius) {
                    continue;
                }
                if (owner != null) {
                    target.hurt(serverLevel.damageSources().playerAttack(owner), damage);
                } else {
                    target.hurt(serverLevel.damageSources().generic(), damage);
                }
                double kx = dist > 0.001 ? diff.x / dist : 0.0;
                double kz = dist > 0.001 ? diff.z / dist : 0.0;
                Vec3 tv = target.getDeltaMovement();
                target.setDeltaMovement(tv.x * 0.25 + kx * knockback, Math.max(tv.y, 0.45 + 0.4 * c), tv.z * 0.25 + kz * knockback);
                target.hurtMarked = true;
            }

            serverLevel.playSound(null, impactPos.x, impactPos.y, impactPos.z,
                SoundEvents.GENERIC_EXPLODE, SoundSource.PLAYERS, 0.75F + 0.45F * c, 0.65F);
            serverLevel.sendParticles(ParticleTypes.EXPLOSION, impactPos.x, impactPos.y, impactPos.z, 2 + Math.round(c * 2), 0.5, 0.3, 0.5, 0.0);
            serverLevel.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, impactPos.x, impactPos.y, impactPos.z,
                12 + Math.round(c * 20), 0.7 + 0.5 * c, 0.35, 0.7 + 0.5 * c, 0.08);
            BlockPos bp = BlockPos.containing(impactPos);
            int step = Math.max(1, blocks.size() / 6);
            for (int i = 0; i < blocks.size(); i += step) {
                serverLevel.levelEvent(2001, bp, Block.getId(blocks.get(i).state()));
            }
        }
        discard();
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        entityData.set(DATA_HELD, tag.getBoolean("Held"));
        entityData.set(DATA_CHARGE, tag.getFloat("Charge"));
        if (tag.hasUUID("Owner")) {
            ownerUuid = tag.getUUID("Owner");
        }
        flightTicks = tag.getInt("FlightTicks");
        blocks.clear();
        ListTag list = tag.getList("Blocks", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag entry = list.getCompound(i);
            BlockState state = Block.stateById(entry.getInt("State"));
            if (!state.isAir()) {
                blocks.add(new BlockEntry(entry.getInt("X"), entry.getInt("Y"), entry.getInt("Z"), state));
            }
        }
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        tag.putBoolean("Held", isHeld());
        tag.putFloat("Charge", getCharge());
        if (ownerUuid != null) {
            tag.putUUID("Owner", ownerUuid);
        }
        tag.putInt("FlightTicks", flightTicks);
        ListTag list = new ListTag();
        for (BlockEntry entry : blocks) {
            CompoundTag item = new CompoundTag();
            item.putInt("X", entry.dx());
            item.putInt("Y", entry.dy());
            item.putInt("Z", entry.dz());
            item.putInt("State", Block.getId(entry.state()));
            list.add(item);
        }
        tag.put("Blocks", list);
    }

    @Override
    public void writeSpawnData(FriendlyByteBuf buffer) {
        buffer.writeVarInt(blocks.size());
        for (BlockEntry entry : blocks) {
            buffer.writeByte(entry.dx());
            buffer.writeByte(entry.dy());
            buffer.writeByte(entry.dz());
            buffer.writeVarInt(Block.getId(entry.state()));
        }
    }

    @Override
    public void readSpawnData(FriendlyByteBuf additionalData) {
        blocks.clear();
        int count = additionalData.readVarInt();
        for (int i = 0; i < count; i++) {
            int dx = additionalData.readByte();
            int dy = additionalData.readByte();
            int dz = additionalData.readByte();
            BlockState state = Block.stateById(additionalData.readVarInt());
            if (!state.isAir()) {
                blocks.add(new BlockEntry(dx, dy, dz, state));
            }
        }
        if (blocks.isEmpty()) {
            blocks.add(new BlockEntry(0, 0, 0, Blocks.STONE.defaultBlockState()));
        }
    }

    @Override
    public Packet<ClientGamePacketListener> getAddEntityPacket() {
        return NetworkHooks.getEntitySpawningPacket(this);
    }

    @Override
    public boolean isPickable() {
        return false;
    }

    /**
     * 抓起方块簇中的单个方块条目。
     */
    public record BlockEntry(int dx, int dy, int dz, BlockState state) {
    }
}
