package dev.xgeneration.jeangrey;

import dev.xgeneration.XGeneration;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.AnvilBlock;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.CraftingTableBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.GameMasterBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.eventbus.api.IEventBus;
import net.threetag.palladium.power.PowerUtil;
import net.threetag.palladium.power.ability.AbilityUtil;

/**
 * 琴·葛蕾角色模块入口与客户端/服务端共享的念力目标判定工具。
 */
public final class JeanGrey {
    /** 琴·葛蕾 Palladium 能力注册标识。 */
    public static final ResourceLocation POWER = XGeneration.id("jean_grey");
    /** 一技能按储弹、纯体素、普通人的顺序切换。 */
    public static final String ATTACK_MODE_ABILITY = "attack_mode";
    /** 二技能「心灵错乱」在 Palladium 能力表中的键名。 */
    public static final String MIND_SCRAMBLE_ABILITY = "mind_scramble";
    /** 三技能「念力重压场」在 Palladium 能力表中的键名。 */
    public static final String GRAVITY_WELL_ABILITY = "gravity_well";
    /** 念力瞄准与操控的最大有效射程（格）。 */
    public static final double TELEKINESIS_REACH = 20.0;
    /** 二技能「心灵错乱」的最大施放射程（格）。 */
    public static final double MIND_SCRAMBLE_REACH = 24.0;
    /** 三技能「念力重压场」的最大布置射程（格）。 */
    public static final double GRAVITY_WELL_REACH = 24.0;
    /** 三技能「念力重压场」的水平作用半径（格）。 */
    public static final double GRAVITY_WELL_RADIUS = 5.5;
    /** 念力分裂单个方块后生成的悬浮碎片数量。 */
    public static final int SPLIT_SHARD_COUNT = 4;
    /** 琴·葛蕾可储存的念力方块碎片弹药上限。 */
    public static final int MAX_STORED_SHARDS = 64;
    /** 右键+左键将储存碎片拼接成组合弹幕前的聚合时长（刻）。 */
    public static final int ASSEMBLE_TICKS = 5;
    /** 空手左键拖动提拉地形的最大有效射程（格）。 */
    public static final double TERRAIN_PULL_REACH = 14.0;
    /** 单次空手左键拖动提拉地形的最大拉升高度（格）。 */
    public static final int TERRAIN_PULL_MAX_HEIGHT = 4;

    private static boolean initialized;

    private JeanGrey() {}

    /**
     * 在模组构造期初始化琴·葛蕾模块并注册网络通道。
     *
     * @param bus 模组事件总线
     */
    public static synchronized void init(IEventBus bus) {
        if (initialized) {
            return;
        }
        initialized = true;
        JeanGreyNet.register();
        JeanGreyPsychicSkills.init(bus);
    }

    /**
     * 判断生物当前是否拥有琴·葛蕾能力。
     *
     * @param entity 待检查的生物，可为 {@code null}
     * @return 拥有能力时返回 {@code true}
     */
    public static boolean hasPower(LivingEntity entity) {
        return entity != null && PowerUtil.hasPower(entity, POWER);
    }

    static final int BARRAGE = 0, VOXEL = 1, HUMAN = 2;

    public static int mode(LivingEntity entity) {
        if (!hasPower(entity)) return HUMAN;
        var entry = AbilityUtil.getInstance(entity, POWER, ATTACK_MODE_ABILITY);
        return entry == null ? HUMAN : entry.getProperty(JeanGreyPsychicSkills.MODE);
    }

    public static boolean active(LivingEntity entity) {
        return mode(entity) != HUMAN;
    }

    public static boolean isVoxelMode(LivingEntity entity) {
        return mode(entity) == VOXEL;
    }

    /**
     * 判断玩家当前是否满足发动空手右键念力操控的前置条件。
     *
     * @param player 待检查的玩家，可为 {@code null}
     * @return 满足空手、存活、非旁观且持有能力时返回 {@code true}
     */
    public static boolean canUseTelekinesis(Player player) {
        return player != null
                && active(player)
                && player.isAlive()
                && !player.isRemoved()
                && !player.isSpectator()
                && !player.isSleeping()
                && player.getMainHandItem().isEmpty()
                && !player.isUsingItem();
    }

    /**
     * 判断方块是否属于应保留原版近距右键交互的容器或机关方块。
     *
     * @param level 方块所在维度
     * @param pos 方块坐标
     * @param state 方块状态
     * @return 属于常规右键交互方块时返回 {@code true}
     */
    public static boolean isInteractiveBlock(Level level, BlockPos pos, BlockState state) {
        if (state == null || state.isAir()) {
            return false;
        }
        return state.hasBlockEntity()
                || level.getBlockEntity(pos) != null
                || state.getBlock() instanceof DoorBlock
                || state.getBlock() instanceof TrapDoorBlock
                || state.getBlock() instanceof FenceGateBlock
                || state.getBlock() instanceof ButtonBlock
                || state.getBlock() instanceof LeverBlock
                || state.getBlock() instanceof BedBlock
                || state.getBlock() instanceof CraftingTableBlock
                || state.getBlock() instanceof AnvilBlock;
    }

    /**
     * 判断方块是否允许被琴·葛蕾念力高亮描边及分裂抓取。
     *
     * <p>排除空气、流体、带方块实体的容器、不可破坏方块以及多格结构方块，
     * 避免破坏容器数据或导致多格方块状态异常。
     *
     * @param level 方块所在维度
     * @param pos 方块坐标
     * @param state 方块状态
     * @return 允许念力分裂时返回 {@code true}
     */
    public static boolean isTelekineticBlock(Level level, BlockPos pos, BlockState state) {
        if (level == null || pos == null || state == null || state.isAir() || !state.getFluidState().isEmpty()) {
            return false;
        }
        if (state.hasBlockEntity() || level.getBlockEntity(pos) != null) {
            return false;
        }
        if (state.is(Blocks.BEDROCK)
                || state.is(Blocks.REINFORCED_DEEPSLATE)
                || state.getBlock() instanceof GameMasterBlock
                || state.getBlock() instanceof BedBlock
                || state.getBlock() instanceof DoorBlock
                || state.getBlock() instanceof DoublePlantBlock
                || state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)
                || state.hasProperty(BlockStateProperties.BED_PART)
                || state.hasProperty(BlockStateProperties.EXTENDED)
                || state.hasProperty(BlockStateProperties.PISTON_TYPE)) {
            return false;
        }
        for (var property : state.getProperties()) {
            String propName = property.getName();
            if ("part".equals(propName) || "multiblock".equals(propName)) {
                return false;
            }
        }
        float hardness = state.getDestroySpeed(level, pos);
        return hardness >= 0F && Float.isFinite(hardness);
    }

    /**
     * 判断实体是否满足念力操控的基础资格（不含服务端 PvP 与领地事件校验）。
     *
     * @param actor 施放念力的玩家
     * @param target 待检测的目标实体
     * @return 属于可操控实体时返回 {@code true}
     */
    public static boolean isTelekineticEntity(Player actor, Entity target) {
        if (actor == null || target == null || target == actor || !target.isAlive() || target.isRemoved()) {
            return false;
        }
        if (target.level() != actor.level() || target.isSpectator() || target.isInvulnerable()
                || target.isPassenger() || target.isVehicle()) {
            return false;
        }
        if (target instanceof EnderDragon || target instanceof WitherBoss) {
            return false;
        }
        if (target instanceof Player other) {
            return !other.isCreative()
                    && !other.isSpectator()
                    && !other.getAbilities().invulnerable
                    && !other.isSleeping()
                    && !actor.isAlliedTo(other)
                    && !other.isAlliedTo(actor);
        }
        if (target instanceof LivingEntity living) {
            return !actor.isAlliedTo(living) && !living.isAlliedTo(actor);
        }
        return target instanceof ItemEntity
                || target instanceof Boat
                || target instanceof AbstractMinecart
                || target instanceof FallingBlockEntity;
    }

    /**
     * 沿玩家视线检测射程内的首个方块命中结果。
     *
     * @param actor 施放玩家
     * @param reach 最大检测距离（格）
     * @return 命中有效已加载方块时返回命中结果，否则返回 {@code null}
     */
    public static BlockHitResult raycastBlock(Player actor, double reach) {
        if (actor == null || reach <= 0.0) {
            return null;
        }
        Level level = actor.level();
        Vec3 eye = actor.getEyePosition();
        Vec3 look = actor.getLookAngle();
        if (look.lengthSqr() < 1.0E-6) {
            return null;
        }
        Vec3 end = loadedRayEnd(level, eye, look.normalize(), reach);
        BlockHitResult hit = level.clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, actor));
        if (hit.getType() != HitResult.Type.BLOCK || !level.hasChunkAt(hit.getBlockPos())) {
            return null;
        }
        return hit;
    }

    /**
     * 沿玩家视线检测未被实心方块遮挡的首个可操控实体。
     *
     * @param actor 施放玩家
     * @param reach 最大检测距离（格）
     * @return 命中可操控实体时返回命中结果，否则返回 {@code null}
     */
    public static EntityHitResult raycastEntity(Player actor, double reach) {
        if (actor == null || reach <= 0.0) {
            return null;
        }
        Level level = actor.level();
        Vec3 eye = actor.getEyePosition();
        Vec3 look = actor.getLookAngle();
        if (look.lengthSqr() < 1.0E-6) {
            return null;
        }
        Vec3 dir = look.normalize();
        Vec3 maxEnd = loadedRayEnd(level, eye, dir, reach);
        BlockHitResult blocker = level.clip(new ClipContext(eye, maxEnd, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, actor));
        Vec3 clipEnd = blocker.getType() == HitResult.Type.BLOCK ? blocker.getLocation() : maxEnd;
        double maxDistSqr = eye.distanceToSqr(clipEnd);
        AABB searchBox = new AABB(eye, clipEnd).inflate(0.5);
        return ProjectileUtil.getEntityHitResult(
                actor,
                eye,
                clipEnd,
                searchBox,
                entity -> isTelekineticEntity(actor, entity),
                maxDistSqr);
    }

    /**
     * 将射线终点截断在已加载区块范围内，避免远程检测触发区块加载或越界采样。
     */
    public static Vec3 loadedRayEnd(Level level, Vec3 start, Vec3 dir, double maxDistance) {
        final double stepSize = 2.0;
        double safeDist = 0.0;
        for (double d = stepSize; d <= maxDistance; d += stepSize) {
            Vec3 sample = start.add(dir.scale(d));
            if (!level.hasChunkAt(BlockPos.containing(sample))) {
                return start.add(dir.scale(safeDist));
            }
            safeDist = d;
        }
        Vec3 end = start.add(dir.scale(maxDistance));
        return level.hasChunkAt(BlockPos.containing(end)) ? end : start.add(dir.scale(safeDist));
    }
}
