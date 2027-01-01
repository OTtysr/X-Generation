package dev.xgeneration.jeangrey;

import dev.xgeneration.XGeneration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.projectile.Fireball;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.ThrownTrident;
import net.minecraft.world.entity.projectile.WitherSkull;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.ProjectileImpactEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * 琴·葛蕾第一个能力（念力操控）的服务端权威控制器。
 *
 * <p>负责管理右键引导姿态、方块 4 块分裂及松手后持续悬浮弹药状态、
 * 左键单发方块、按住右键对着实体或空气时的 4 块连发、实体纯念力控制与左键发射实体，
 * 以及服务端弹幕扫掠伤害与多人联机同步。
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class JeanGreyTelekinesis {
    /** 键为施放玩家的 UUID，值为该玩家当前的服务端念力状态。 */
    private static final Map<UUID, PlayerState> STATES = new HashMap<>();
    /** 服务端当前飞行中的念力方块弹幕列表。 */
    private static final List<FiredShard> PROJECTILES = new ArrayList<>();
    /** 服务端当前正在高速飞行的被发射实体追踪列表。 */
    private static final List<LaunchedEntity> LAUNCHED_ENTITIES = new ArrayList<>();
    /** 全局递增的方块弹幕唯一编号生成器。 */
    private static final AtomicInteger NEXT_PROJECTILE_ID = new AtomicInteger(1);

    private JeanGreyTelekinesis() {}

    /**
     * 描述储存在琴·葛蕾灵能弹药池中的单块方块碎片。
     */
    private record StoredShard(BlockState state, float hardness) {}

    /**
     * 描述一次空手左键拖动提拉/回缩地形的服务端会话状态（支持 6 个主方向与向内收缩）。
     */
    private static final class TerrainDragSession {
        final ResourceLocation dimension;
        BlockPos anchor;
        final long startTick;
        Direction.Axis axis;
        final BlockPos[] basePositions = new BlockPos[9];
        final int[] currentShift = new int[9];
        int currentStep;
        int totalMoved;
        long lastStepTick = -1L;

        TerrainDragSession(ResourceLocation dimension, BlockPos anchor, long startTick) {
            this.dimension = dimension;
            this.anchor = anchor;
            this.startTick = startTick;
        }
    }

    /**
     * 单个琴·葛蕾玩家在服务端维护的瞬态念力状态。
     */
    private static final class PlayerState {
        boolean aiming;
        Entity heldEntity;
        double holdDistance = 5.0;
        final List<StoredShard> storedShards = new ArrayList<>();
        ResourceLocation shardDimension;
        BlockPos latestOrigin = BlockPos.ZERO;
        long latestSplitTick;
        int latestBatchCount;
        long assembleStartTick = -1L;
        TerrainDragSession terrainDrag;
        long terrainCooldownUntil = -1L;
        long lastPrimaryTick = -1L;
        int hoverTargetId = -1;
        int hoverTicks;
        /** 形态一（弹幕连发）剩余连发计数与连发间隔冷却。 */
        int barrageRemaining;
        int barrageCooldown;
        /** 形态二（左键持弹分解体素流）的服务端活跃开关、持续消耗计时与轨迹链（索引 0 为最前端追踪头）。 */
        boolean swarming;
        int swarmDrainTicks;
        final Vec3[] swarmTrail = new Vec3[12];
        int swarmTrailLen;
        final Map<UUID, Long> swarmHitCooldowns = new HashMap<>();

        boolean hasShards() {
            return !storedShards.isEmpty();
        }

        boolean isAssembling() {
            return assembleStartTick >= 0L && !storedShards.isEmpty();
        }

        boolean isBarraging() {
            return barrageRemaining > 0;
        }

        void clearSwarm() {
            swarming = false;
            swarmDrainTicks = 0;
            swarmTrailLen = 0;
            swarmHitCooldowns.clear();
        }

        void clearShards() {
            storedShards.clear();
            shardDimension = null;
            latestOrigin = BlockPos.ZERO;
            latestSplitTick = 0L;
            latestBatchCount = 0;
            assembleStartTick = -1L;
            barrageRemaining = 0;
            barrageCooldown = 0;
            clearSwarm();
        }

        boolean isEmpty() {
            return !aiming && !swarming && heldEntity == null && !hasShards() && barrageRemaining <= 0 && terrainDrag == null;
        }
    }

    /**
     * 服务端权威推进的一枚念力发射方块弹幕（支持形态一单发/4 连发与形态二 2..64 块多材质拼接弹幕）。
     */
    private static final class FiredShard {
        final int id;
        final UUID ownerId;
        final ServerLevel level;
        final BlockState[] states;
        final float avgHardness;
        final boolean assembled;
        final boolean barrageShot;
        Vec3 pos;
        Vec3 vel;
        int age;

        FiredShard(
                int id,
                UUID ownerId,
                ServerLevel level,
                BlockState[] states,
                float avgHardness,
                boolean assembled,
                boolean barrageShot,
                Vec3 pos,
                Vec3 vel) {
            this.id = id;
            this.ownerId = ownerId;
            this.level = level;
            this.states = states;
            this.avgHardness = avgHardness;
            this.assembled = assembled;
            this.barrageShot = barrageShot;
            this.pos = pos;
            this.vel = vel;
        }

        int pieceCount() {
            return states.length;
        }

        BlockState primaryState() {
            return states.length > 0 ? states[0] : Blocks.STONE.defaultBlockState();
        }
    }

    /**
     * 被念力高速推射出去的实体撞击追踪记录。
     */
    private static final class LaunchedEntity {
        final UUID ownerId;
        final ServerLevel level;
        final Entity target;
        int age;
        boolean impacted;

        LaunchedEntity(UUID ownerId, ServerLevel level, Entity target) {
            this.ownerId = ownerId;
            this.level = level;
            this.target = target;
        }
    }

    /**
     * 处理客户端上报的右键引导开关状态。
     *
     * <p>松开右键只会结束引导并释放受控实体，不会清除右手上方已悬浮的方块碎片；
     * 当手上已有漂浮方块时，按住右键对着实体不再自动抓起实体，以便直接左键 4 连发攻击。
     *
     * @param player 发送请求的玩家
     * @param aiming 是否处于按住右键状态
     */
    static void handleAimState(ServerPlayer player, boolean aiming) {
        if (player == null || player.isRemoved()) {
            return;
        }
        PlayerState state = STATES.computeIfAbsent(player.getUUID(), unused -> new PlayerState());
        if (!aiming || !JeanGrey.canUseTelekinesis(player)) {
            boolean changed = state.aiming || state.heldEntity != null;
            state.aiming = false;
            state.hoverTargetId = -1;
            state.hoverTicks = 0;
            releaseHeldEntity(state);
            pruneIfEmpty(player, state);
            if (changed) {
                syncPlayer(player, state);
            }
            return;
        }

        boolean wasAiming = state.aiming;
        boolean endedDrag = endTerrainDrag(player, state, false);
        state.aiming = true;
        state.hoverTargetId = -1;
        state.hoverTicks = 0;
        if (!wasAiming && JeanGrey.isVoxelMode(player) && state.hasShards() && !state.isAssembling()) {
            // 形态二按住右键：立刻将周身体素块展开为不透明的正面体素护盾。
            state.clearSwarm();
            player.serverLevel().playSound(
                    null,
                    player.blockPosition(),
                    SoundEvents.AMETHYST_BLOCK_RESONATE,
                    SoundSource.PLAYERS,
                    0.75F,
                    1.15F);
            player.serverLevel().playSound(
                    null,
                    player.blockPosition(),
                    SoundEvents.BEACON_ACTIVATE,
                    SoundSource.PLAYERS,
                    0.28F,
                    1.55F);
        }
        boolean seized = false;
        // 仅当手上没有漂浮方块时，对着实体按住右键才立刻抓起控制实体。
        if (!wasAiming && state.heldEntity == null && !state.hasShards()) {
            seized = trySeizeLookedEntity(player, state);
        }
        if (!wasAiming || seized || endedDrag) {
            syncPlayer(player, state);
        }
    }

    /**
     * 处理形态二左键体素洪流开关状态：按住左键分解储弹为体素流追踪准星，松开左键变回悬浮弹药。
     */
    static void handleSwarmState(ServerPlayer player, boolean active) {
        if (player == null || player.isRemoved()) {
            return;
        }
        PlayerState state = STATES.get(player.getUUID());
        if (!active || !JeanGrey.canUseTelekinesis(player) || !JeanGrey.isVoxelMode(player)) {
            if (state != null && state.swarming) {
                state.clearSwarm();
                player.serverLevel().playSound(
                        null,
                        player.blockPosition(),
                        SoundEvents.AMETHYST_BLOCK_CHIME,
                        SoundSource.PLAYERS,
                        0.48F,
                        1.42F);
                syncPlayer(player, state);
                pruneIfEmpty(player, state);
            }
            return;
        }
        if (state == null || !state.hasShards() || state.isAssembling()
                || state.aiming || state.heldEntity != null || state.terrainDrag != null) {
            return;
        }
        if (!state.swarming) {
            state.swarming = true;
            player.serverLevel().playSound(
                    null,
                    player.blockPosition(),
                    SoundEvents.AMETHYST_BLOCK_RESONATE,
                    SoundSource.PLAYERS,
                    0.55F,
                    1.38F);
            syncPlayer(player, state);
        }
    }

    /**
     * 处理客户端左键操作请求：
     * <ul>
     *   <li>松开右键且手上有悬浮方块：单发发射 1 块方块；</li>
     *   <li>按住右键且正在控制实体：高速发射该受控实体；</li>
     *   <li>按住右键且准星对着实体：有悬浮方块时连发剩余全部方块，无悬浮方块时抓起控制该实体；</li>
     *   <li>按住右键且准星对着合法方块：分裂该方块为 4 块悬浮弹药飘到右手上；</li>
     *   <li>按住右键且对着没有东西（空气）且手上有悬浮方块：连发剩余全部方块（最多 4 块）。</li>
     * </ul>
     *
     * @param player 发送请求的玩家
     */
    static void handlePrimaryAction(ServerPlayer player) {
        if (player == null || !JeanGrey.canUseTelekinesis(player)) {
            return;
        }
        PlayerState state = STATES.get(player.getUUID());
        if (state == null) {
            return;
        }
        ServerLevel level = player.serverLevel();
        long now = level.getGameTime();
        if (state.lastPrimaryTick >= 0L && now - state.lastPrimaryTick < 2L) {
            return;
        }
        state.lastPrimaryTick = now;

        // 正在进行拼接聚合的 5 刻内忽略重复点击，等待拼接成型发射。
        if (state.isAssembling()) {
            return;
        }
        boolean voxelMode = JeanGrey.isVoxelMode(player);

        // 形态二：彻底移除旧版右键+左键发射/分裂补弹；体素块仅通过按住左键体素流使用并消耗，
        // 仅在无体素且抓控实体时允许左键发射受控实体。
        if (voxelMode) {
            if (state.aiming && state.heldEntity != null) {
                throwHeldEntity(player, level, state);
                syncPlayer(player, state);
                pruneIfEmpty(player, state);
                return;
            }
            if (state.aiming && !state.hasShards()) {
                EntityHitResult entityHit = JeanGrey.raycastEntity(player, JeanGrey.TELEKINESIS_REACH);
                if (entityHit != null && canSeizeEntity(player, entityHit.getEntity())) {
                    seizeEntity(player, entityHit.getEntity(), state);
                    syncPlayer(player, state);
                }
            }
            return;
        }

        // ---- 以下为形态一（默认 · 64 块储弹 + 右键+左键拼接发射）逻辑 ----
        // 1. 未按住右键时：只要弹药池中还有悬浮碎片，左键即单发发射 1 块弹药。
        if (!state.aiming) {
            if (state.hasShards()) {
                fireOneShard(player, level, state, false);
                syncPlayer(player, state);
                pruneIfEmpty(player, state);
            }
            return;
        }

        // 2. 按住右键且正在念力控制实体：按左键沿准星发射该实体。
        if (state.heldEntity != null) {
            throwHeldEntity(player, level, state);
            syncPlayer(player, state);
            pruneIfEmpty(player, state);
            return;
        }

        // 3. 按住右键且准星正对着实体：形态一将全部储弹拼接组合发射；无弹药则抓起控制实体。
        EntityHitResult entityHit = JeanGrey.raycastEntity(player, JeanGrey.TELEKINESIS_REACH);
        if (entityHit != null) {
            if (state.hasShards()) {
                startAssembledLaunch(player, level, state);
                syncPlayer(player, state);
                pruneIfEmpty(player, state);
            } else if (canSeizeEntity(player, entityHit.getEntity())) {
                seizeEntity(player, entityHit.getEntity(), state);
                syncPlayer(player, state);
            }
            return;
        }

        // 4. 按住右键且准星正对着可操控方块：未满 64 块时追加储存（不丢弃已有弹药）；已满 64 块直接拼接发射。
        BlockHitResult blockHit = JeanGrey.raycastBlock(player, JeanGrey.TELEKINESIS_REACH);
        if (blockHit != null) {
            BlockPos hitPos = blockHit.getBlockPos();
            if (JeanGrey.isTelekineticBlock(level, hitPos, level.getBlockState(hitPos))) {
                if (state.storedShards.size() < JeanGrey.MAX_STORED_SHARDS) {
                    if (trySplitBlock(player, level, hitPos, state)) {
                        syncPlayer(player, state);
                    }
                } else {
                    startAssembledLaunch(player, level, state);
                    syncPlayer(player, state);
                    pruneIfEmpty(player, state);
                }
                return;
            }
        }

        // 5. 按住右键且对着空气（或非可分裂目标）且有储存弹药：将全部储弹拼接发射。
        if (state.hasShards()) {
            startAssembledLaunch(player, level, state);
            syncPlayer(player, state);
            pruneIfEmpty(player, state);
        }
    }

    /**
     * 处理控物期间的滚轮微调距离请求。
     *
     * @param player 施放玩家
     * @param delta 滚轮方向（正值推远、负值拉近）
     */
    static void handleAdjustDistance(ServerPlayer player, int delta) {
        if (player == null || delta == 0 || !JeanGrey.canUseTelekinesis(player)) {
            return;
        }
        PlayerState state = STATES.get(player.getUUID());
        if (state == null || !state.aiming || state.heldEntity == null) {
            return;
        }
        state.holdDistance = JeanGreyTelekinesisMath.clampHoldDistance(state.holdDistance + delta * 1.25);
    }

    /**
     * 处理空手左键拖动提拉/回缩地形的起止与档位推进请求（支持 6 个方向，服务端权威校验与防刷方块执行）。
     *
     * @param player 施放玩家
     * @param action 协议动作（开始、推进或结束）
     * @param anchorPos 初始锚点方块坐标（仅开始动作有效）
     * @param axisOrdinal 拖动主轴序号（0=X、1=Y、2=Z，仅推进动作有效）
     * @param targetStep 客户端期望推进到的有符号档位（仅推进动作有效）
     */
    static void handleTerrainDrag(ServerPlayer player, byte action, BlockPos anchorPos, byte axisOrdinal, int targetStep) {
        if (player == null || player.isRemoved()) {
            return;
        }
        if (action == JeanGreyNet.TERRAIN_DRAG_END) {
            PlayerState state = STATES.get(player.getUUID());
            if (state != null && endTerrainDrag(player, state, true)) {
                pruneIfEmpty(player, state);
            }
            return;
        }

        if (!JeanGrey.canUseTelekinesis(player)) {
            PlayerState existing = STATES.get(player.getUUID());
            if (existing != null && endTerrainDrag(player, existing, true)) {
                pruneIfEmpty(player, existing);
            }
            return;
        }

        ServerLevel level = player.serverLevel();
        long now = level.getGameTime();
        PlayerState state = STATES.computeIfAbsent(player.getUUID(), unused -> new PlayerState());
        // 仅在未按住右键、无悬浮碎片且未抓控实体时允许触发地形提拉。
        if (state.aiming || state.hasShards() || state.heldEntity != null) {
            if (endTerrainDrag(player, state, true)) {
                pruneIfEmpty(player, state);
            }
            return;
        }

        if (action == JeanGreyNet.TERRAIN_DRAG_START) {
            if (anchorPos == null || now < state.terrainCooldownUntil) {
                return;
            }
            if (!canModifyBlockPos(player, level, anchorPos)) {
                return;
            }
            Vec3 anchorCenter = Vec3.atCenterOf(anchorPos);
            double maxReachSqr = JeanGrey.TERRAIN_PULL_REACH * JeanGrey.TERRAIN_PULL_REACH;
            if (player.getEyePosition().distanceToSqr(anchorCenter) > maxReachSqr) {
                return;
            }
            if (!JeanGrey.isTelekineticBlock(level, anchorPos, level.getBlockState(anchorPos))) {
                return;
            }

            state.terrainDrag = new TerrainDragSession(level.dimension().location(), anchorPos.immutable(), now);
            syncPlayer(player, state);
            return;
        }

        if (action == JeanGreyNet.TERRAIN_DRAG_SHATTER) {
            TerrainDragSession session = state.terrainDrag;
            if (!JeanGrey.isVoxelMode(player)
                    || state.hasShards()
                    || session == null
                    || session.axis == null
                    || !session.dimension.equals(level.dimension().location())
                    || Math.abs(session.currentStep) < JeanGrey.TERRAIN_PULL_MAX_HEIGHT) {
                return;
            }
            shatterTerrainDragToShards(player, level, state, session);
            syncPlayer(player, state);
            pruneIfEmpty(player, state);
            return;
        }

        if (action == JeanGreyNet.TERRAIN_DRAG_STEP) {
            TerrainDragSession session = state.terrainDrag;
            if (session == null || !session.dimension.equals(level.dimension().location())) {
                return;
            }
            Direction.Axis[] axes = Direction.Axis.values();
            if (axisOrdinal < 0 || axisOrdinal >= axes.length) {
                return;
            }
            // 服务端强制节流：相邻两档至少间隔 2 刻，且每次请求最多向目标档位推进 1 格。
            if (session.lastStepTick >= 0L && now - session.lastStepTick < 2L) {
                return;
            }
            int clampedTarget = Math.max(-JeanGrey.TERRAIN_PULL_MAX_HEIGHT, Math.min(JeanGrey.TERRAIN_PULL_MAX_HEIGHT, targetStep));
            double tetherReach = JeanGrey.TERRAIN_PULL_REACH + 4.0;
            if (player.getEyePosition().distanceToSqr(Vec3.atCenterOf(session.anchor)) > tetherReach * tetherReach) {
                endTerrainDrag(player, state, true);
                pruneIfEmpty(player, state);
                return;
            }
            Direction.Axis requestedAxis = axes[axisOrdinal];
            if (session.axis == null) {
                session.axis = requestedAxis;
                initTerrainGrid(level, session, clampedTarget > 0);
            } else if (session.axis != requestedAxis) {
                // 允许拖动中途纠偏或转向：以当前中心表面重新锚定并初始化新轴向的 3x3 切平面。
                Direction oldPosDir = positiveDirection(session.axis);
                session.anchor = session.anchor.relative(oldPosDir, session.currentShift[4]).immutable();
                session.axis = requestedAxis;
                session.currentStep = 0;
                for (int i = 0; i < 9; i++) {
                    session.currentShift[i] = 0;
                    session.basePositions[i] = null;
                }
                initTerrainGrid(level, session, clampedTarget > 0);
            }

            if (clampedTarget == session.currentStep) {
                return;
            }

            int nextStep = session.currentStep + Integer.signum(clampedTarget - session.currentStep);
            int movedThisStep = executeTerrainPullStep(player, level, session, nextStep);
            session.currentStep = nextStep;
            session.lastStepTick = now;
            if (movedThisStep > 0) {
                Direction posDir = positiveDirection(session.axis);
                BlockPos topPos = session.anchor.relative(posDir, session.currentShift[4]);
                BlockState topState = level.getBlockState(topPos);
                Vec3 fxPos = Vec3.atCenterOf(topPos);
                JeanGreyNet.broadcastBurst(level, fxPos.x, fxPos.y, fxPos.z, Block.getId(topState), (byte) 0);
                level.playSound(null, topPos, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.7F, 1.05F + Math.abs(nextStep) * 0.08F);
                level.playSound(
                        null,
                        topPos,
                        topState.isAir()
                                ? SoundEvents.STONE_BREAK
                                : topState.getSoundType(level, topPos, player).getPlaceSound(),
                        SoundSource.BLOCKS,
                        0.75F,
                        0.88F);
            }
        }
    }

    /**
     * 每游戏刻维护玩家控物牵引、4 连发节拍、悬停锁定与状态有效性。
     */
    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player)) {
            return;
        }
        boolean hasPower = JeanGrey.active(player) && player.isAlive() && !player.isRemoved() && !player.isSpectator();
        boolean voxelMode = hasPower && JeanGrey.isVoxelMode(player);
        PlayerState state = STATES.get(player.getUUID());
        if (state == null) {
            return;
        }
        ServerLevel level = player.serverLevel();

        if (!hasPower) {
            clearAll(player, true);
            return;
        }
        if (state.hasShards() && state.shardDimension != null
                && !state.shardDimension.equals(level.dimension().location())) {
            state.clearShards();
            syncPlayer(player, state);
        }

        // 维护空手左键地形提拉会话：超时、切手、跨维或远离锚点时自动收尾并进入冷却。
        if (state.terrainDrag != null) {
            TerrainDragSession drag = state.terrainDrag;
            double maxTether = JeanGrey.TERRAIN_PULL_REACH + 4.0;
            boolean dragInvalid = !JeanGrey.canUseTelekinesis(player)
                    || state.aiming
                    || state.hasShards()
                    || state.heldEntity != null
                    || !drag.dimension.equals(level.dimension().location())
                    || level.getGameTime() - drag.startTick > 60L
                    || player.getEyePosition().distanceToSqr(Vec3.atCenterOf(drag.anchor)) > maxTether * maxTether;
            if (dragInvalid) {
                endTerrainDrag(player, state, true);
                pruneIfEmpty(player, state);
            }
        }

        // 推进形态一 4 发连射队列：每 3 刻按实时准星射出一块。
        if (state.isBarraging()) {
            if (voxelMode || !JeanGrey.canUseTelekinesis(player) || !state.hasShards()) {
                state.barrageRemaining = 0;
                state.barrageCooldown = 0;
            } else if (--state.barrageCooldown <= 0) {
                fireOneShard(player, level, state, true);
                state.barrageRemaining--;
                if (state.barrageRemaining > 0 && state.hasShards()) {
                    state.barrageCooldown = 3;
                } else {
                    state.barrageRemaining = 0;
                    state.barrageCooldown = 0;
                }
                syncPlayer(player, state);
            }
        }

        // 推进形态一拼接组合发射：5 刻内将所有储存碎片磁吸拼合到掌前，到达刻数后整块推出发射。
        if (state.isAssembling()) {
            if (voxelMode || !JeanGrey.canUseTelekinesis(player)) {
                state.assembleStartTick = -1L;
                syncPlayer(player, state);
            } else if (level.getGameTime() - state.assembleStartTick >= JeanGrey.ASSEMBLE_TICKS) {
                launchAssembledProjectile(player, level, state);
                syncPlayer(player, state);
                pruneIfEmpty(player, state);
            }
        }

        // 推进形态二左键体素洪流：独立于右键 aiming，持续跟随准星切割碰到的生物。
        if (state.swarming) {
            if (!voxelMode || !JeanGrey.canUseTelekinesis(player) || !state.hasShards()
                    || state.aiming || state.isAssembling() || state.heldEntity != null || state.terrainDrag != null) {
                state.clearSwarm();
                syncPlayer(player, state);
            } else {
                tickVoxelSwarm(player, level, state);
            }
        } else if (voxelMode && state.hasShards() && !state.isAssembling()) {
            // 形态二体素块围绕玩家待机（或按住右键展开体素护盾）时，主动拦截飞来的敌方投掷物并消耗体素。
            tickVoxelOrbitShield(player, level, state, state.aiming);
        }

        // 切手持物/使用物品/睡眠时结束右键引导与实体控制，但保留储存的悬浮碎片。
        if (state.aiming && !JeanGrey.canUseTelekinesis(player)) {
            state.aiming = false;
            state.hoverTargetId = -1;
            state.hoverTicks = 0;
            state.assembleStartTick = -1L;
            state.barrageRemaining = 0;
            state.barrageCooldown = 0;
            state.clearSwarm();
            releaseHeldEntity(state);
            pruneIfEmpty(player, state);
            syncPlayer(player, state);
            return;
        }

        if (!state.aiming) {
            if (state.heldEntity != null) {
                releaseHeldEntity(state);
                syncPlayer(player, state);
            }
            pruneIfEmpty(player, state);
            return;
        }

        if (state.heldEntity != null) {
            state.clearSwarm();
            tickControlledEntity(player, level, state);
            return;
        }

        // 仅当手上没有悬浮方块时，持续稳瞄同一实体 4 刻后自动抓起控制。
        if (!state.hasShards()) {
            EntityHitResult entityHit = JeanGrey.raycastEntity(player, JeanGrey.TELEKINESIS_REACH);
            if (entityHit != null && canSeizeEntity(player, entityHit.getEntity())) {
                int candidateId = entityHit.getEntity().getId();
                if (state.hoverTargetId == candidateId) {
                    state.hoverTicks++;
                    if (state.hoverTicks >= 4) {
                        seizeEntity(player, entityHit.getEntity(), state);
                        syncPlayer(player, state);
                    }
                } else {
                    state.hoverTargetId = candidateId;
                    state.hoverTicks = 1;
                }
            } else {
                state.hoverTargetId = -1;
                state.hoverTicks = 0;
            }
        }
    }

    /**
     * 每服务端刻推进所有飞行中的方块弹幕与被发射实体的撞击检测。
     */
    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        MinecraftServer server = event.getServer();
        tickProjectiles(server);
        tickLaunchedEntities(server);
    }

    /**
     * 新观察者开始追踪某位玩家时，向其补发当前的念力引导、控物和剩余悬浮碎片状态。
     */
    @SubscribeEvent
    public static void onStartTracking(PlayerEvent.StartTracking event) {
        if (!(event.getEntity() instanceof ServerPlayer viewer)
                || !(event.getTarget() instanceof ServerPlayer actor)) {
            return;
        }
        PlayerState state = STATES.get(actor.getUUID());
        if (state == null || state.isEmpty()) {
            return;
        }
        JeanGreyNet.sendStateTo(viewer, snapshot(actor, state));
    }

    /**
     * 兜底拦截：防止极高速投掷物单刻跨越周身体素轨道直接命中正在形态二体素环绕待机的琴·葛蕾。
     */
    @SubscribeEvent
    public static void onProjectileImpact(ProjectileImpactEvent event) {
        Projectile proj = event.getProjectile();
        if (proj == null || proj.level().isClientSide() || !proj.isAlive()) {
            return;
        }
        if (!(event.getRayTraceResult() instanceof EntityHitResult entityHit)) {
            return;
        }
        if (!(entityHit.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (!JeanGrey.isVoxelMode(player) || !player.isAlive() || player.isSpectator()) {
            return;
        }
        if (proj.getOwner() == player) {
            return;
        }
        PlayerState state = STATES.get(player.getUUID());
        if (state == null || !state.hasShards() || state.swarming || state.isAssembling()) {
            return;
        }
        event.setImpactResult(ProjectileImpactEvent.ImpactResult.SKIP_ENTITY);
        consumeShieldBlock(player, player.serverLevel(), state, proj, state.aiming);
    }

    /**
     * 形态二按住右键展开体素护盾时：格挡来自正前方或爆炸的直接伤害，震退近战攻击者并按伤害消耗体素块。
     */
    @SubscribeEvent
    public static void onLivingAttack(LivingAttackEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.level().isClientSide()) {
            return;
        }
        if (!JeanGrey.isVoxelMode(player) || !player.isAlive() || player.isSpectator()) {
            return;
        }
        PlayerState state = STATES.get(player.getUUID());
        if (state == null || !state.aiming || !state.hasShards() || state.swarming || state.isAssembling()) {
            return;
        }
        DamageSource source = event.getSource();
        if (source.is(net.minecraft.tags.DamageTypeTags.BYPASSES_INVULNERABILITY)
                || source.is(net.minecraft.tags.DamageTypeTags.BYPASSES_SHIELD)) {
            return;
        }
        // 检查攻击方向是否处于体素护盾正面扇区（或无明确方向的爆炸/冲击）。
        Vec3 attackerPos = source.getSourcePosition();
        if (attackerPos != null) {
            Vec3 look = player.getLookAngle();
            Vec3 flatLook = new Vec3(look.x, 0.0, look.z);
            Vec3 toAttacker = attackerPos.subtract(player.position());
            Vec3 flatTo = new Vec3(toAttacker.x, 0.0, toAttacker.z);
            if (flatLook.lengthSqr() > 1.0E-5 && flatTo.lengthSqr() > 1.0E-5) {
                if (flatLook.normalize().dot(flatTo.normalize()) < -0.15) {
                    return;
                }
            }
        }

        event.setCanceled(true);
        ServerLevel level = player.serverLevel();
        int cost = JeanGreyTelekinesisMath.voxelActiveShieldDamageCost(event.getAmount());
        int sampleStateId = Block.getId(state.storedShards.get(state.storedShards.size() - 1).state);
        consumeShieldShards(player, level, state, cost);

        Vec3 look = player.getLookAngle().normalize();
        Vec3 shieldFxPos = player.getEyePosition().add(look.scale(1.35)).add(0.0, -0.10, 0.0);
        JeanGreyNet.broadcastBurst(level, shieldFxPos.x, shieldFxPos.y, shieldFxPos.z, sampleStateId, (byte) 1);
        level.playSound(null, player.blockPosition(), SoundEvents.SHIELD_BLOCK, SoundSource.PLAYERS, 0.85F, 1.25F);
        level.playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.70F, 1.35F);

        // 震退贴脸近战攻击者，给出扎实的护盾弹反手感。
        Entity direct = source.getDirectEntity();
        if (direct instanceof LivingEntity attacker && attacker != player && attacker.isAlive()
                && attacker.distanceToSqr(player) <= 25.0) {
            Vec3 push = attacker.position().subtract(player.position()).multiply(1.0, 0.0, 1.0);
            if (push.lengthSqr() > 1.0E-5) {
                Vec3 dir = push.normalize().scale(0.52);
                attacker.push(dir.x, 0.16, dir.z);
                attacker.hurtMarked = true;
            }
        }
    }

    /**
     * 玩家死亡时立即释放控物并清理手上的悬浮碎片。
     */
    @SubscribeEvent
    public static void onLivingDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            clearAll(player, true);
        }
    }

    /**
     * 玩家切换维度时释放受控实体并清理跨维度的旧碎片。
     */
    @SubscribeEvent
    public static void onDimensionChange(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            clearAll(player, true);
        }
    }

    /**
     * 玩家下线时清理服务端缓存并释放受控实体。
     */
    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            clearAll(player, false);
        }
    }

    /**
     * 服务端关闭时清空所有瞬态念力状态与飞行弹幕。
     */
    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        for (PlayerState state : STATES.values()) {
            releaseHeldEntity(state);
        }
        STATES.clear();
        PROJECTILES.clear();
        LAUNCHED_ENTITIES.clear();
    }

    /** 一技能切换攻击形式时的服务端切换反馈与进行中状态清理。 */
    static void onAttackModeSwitched(ServerPlayer player, int mode) {
        boolean voxelMode = mode == JeanGrey.VOXEL;
        if (mode == JeanGrey.HUMAN) {
            clearAll(player, true);
            PROJECTILES.removeIf(shard -> {
                if (!shard.ownerId.equals(player.getUUID())) return false;
                JeanGreyNet.broadcastProjectile(shard.level, shard.id, -1, 0, null, shard.pos, Vec3.ZERO, true);
                return true;
            });
            LAUNCHED_ENTITIES.removeIf(launch -> launch.ownerId.equals(player.getUUID()));
        }
        PlayerState state = STATES.get(player.getUUID());
        if (state != null) {
            boolean changed = state.isAssembling() || state.swarming;
            state.barrageRemaining = 0;
            state.barrageCooldown = 0;
            state.assembleStartTick = -1L;
            state.clearSwarm();
            if (changed) {
                syncPlayer(player, state);
            }
        }
        player.serverLevel().playSound(
                null,
                player.blockPosition(),
                SoundEvents.AMETHYST_BLOCK_CHIME,
                SoundSource.PLAYERS,
                0.70F,
                voxelMode ? 1.48F : 1.05F);
        player.displayClientMessage(
                Component.translatable(switch (mode) {
                    case JeanGrey.HUMAN -> "hud.xgeneration.jean_grey.mode.human";
                    case JeanGrey.VOXEL -> "hud.xgeneration.jean_grey.mode.voxel";
                    default -> "hud.xgeneration.jean_grey.mode.barrage";
                }),
                true);
    }

    /** 形态一：右键+左键从储弹池中连续发射最多 4 块碎片弹幕（每 3 刻一发）。 */
    private static void startBarrage(ServerPlayer player, ServerLevel level, PlayerState state) {
        if (!state.hasShards() || state.isBarraging()) {
            return;
        }
        int totalBurst = Math.min(JeanGrey.SPLIT_SHARD_COUNT, state.storedShards.size());
        JeanGreyNet.broadcastCastAction(player, JeanGreyNet.CAST_BARRAGE);
        fireOneShard(player, level, state, true);
        int left = totalBurst - 1;
        if (left > 0 && state.hasShards()) {
            state.barrageRemaining = left;
            state.barrageCooldown = 3;
        }
    }

    /**
     * 形态二：启动右键+左键的拼接发射：仅剩 1 块时直接单发；2..64 块时进入 5 刻磁吸拼合阶段，
     * 拼合成一整块多材质组合体后由 {@link #launchAssembledProjectile} 推出发射。
     */
    private static void startAssembledLaunch(ServerPlayer player, ServerLevel level, PlayerState state) {
        if (!state.hasShards() || state.isAssembling()) {
            return;
        }
        if (state.storedShards.size() == 1) {
            fireOneShard(player, level, state, false);
            return;
        }
        state.assembleStartTick = level.getGameTime();
        float countRatio = state.storedShards.size() / (float) JeanGrey.MAX_STORED_SHARDS;
        level.playSound(
                null,
                player.blockPosition(),
                SoundEvents.AMETHYST_BLOCK_RESONATE,
                SoundSource.PLAYERS,
                0.85F,
                1.10F + countRatio * 0.35F);
        level.playSound(
                null,
                player.blockPosition(),
                SoundEvents.BEACON_ACTIVATE,
                SoundSource.PLAYERS,
                0.35F,
                1.65F - countRatio * 0.35F);
    }

    /** 将弹药池中全部 2..64 块碎片正式拼接为一枚刚体组合弹幕沿准星高速发射。 */
    private static void launchAssembledProjectile(ServerPlayer player, ServerLevel level, PlayerState state) {
        int count = state.storedShards.size();
        if (count <= 0) {
            state.clearShards();
            return;
        }
        BlockState[] states = new BlockState[count];
        int[] stateIds = new int[count];
        float hardnessSum = 0.0F;
        for (int i = 0; i < count; i++) {
            StoredShard s = state.storedShards.get(i);
            states[i] = s.state;
            stateIds[i] = Block.getId(s.state);
            hardnessSum += Math.max(0.0F, s.hardness);
        }
        float avgHardness = hardnessSum / count;
        state.clearShards();

        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getLookAngle();
        Vec3 dir = look.lengthSqr() < 1.0E-6 ? new Vec3(0.0, 0.0, 1.0) : look.normalize();
        Vec3 right = Vec3.directionFromRotation(0F, player.getYRot() + 90.0F);
        Vec3 up = right.cross(dir).normalize();
        double forwardOff = 1.15 + Math.cbrt(count) * 0.14;
        Vec3 startPos = eye.add(right.scale(0.24)).add(up.scale(-0.08)).add(dir.scale(forwardOff));

        Vec3 aimPoint = resolveAimPoint(player, level, eye, dir, 44.0);
        Vec3 flightDir = aimPoint.subtract(startPos);
        if (flightDir.lengthSqr() < 1.0E-6 || flightDir.dot(dir) < 0.25) {
            flightDir = dir;
        } else {
            flightDir = flightDir.normalize();
        }
        double speed = JeanGreyTelekinesisMath.assembledLaunchSpeed(count);
        Vec3 velocity = flightDir.scale(speed);
        int projectileId = NEXT_PROJECTILE_ID.getAndIncrement();
        PROJECTILES.add(new FiredShard(
                projectileId,
                player.getUUID(),
                level,
                states,
                avgHardness,
                count >= 2,
                false,
                startPos,
                velocity));

        JeanGreyNet.broadcastCastAction(player, JeanGreyNet.CAST_ENTITY_THROW);
        JeanGreyNet.broadcastProjectile(level, projectileId, player.getId(), 0, stateIds, startPos, velocity, false);
        JeanGreyNet.broadcastBurst(level, startPos.x, startPos.y, startPos.z, stateIds[0], (byte) 0);
        float sizeRatio = count / (float) JeanGrey.MAX_STORED_SHARDS;
        level.playSound(
                null,
                player.blockPosition(),
                SoundEvents.TRIDENT_THROW,
                SoundSource.PLAYERS,
                0.95F,
                1.18F - sizeRatio * 0.35F);
        level.playSound(
                null,
                player.blockPosition(),
                SoundEvents.AMETHYST_CLUSTER_BREAK,
                SoundSource.PLAYERS,
                0.85F,
                1.25F - sizeRatio * 0.32F);
    }

    private static void fireOneShard(ServerPlayer player, ServerLevel level, PlayerState state, boolean fromBarrage) {
        if (!state.hasShards()) {
            return;
        }
        int lastIdx = state.storedShards.size() - 1;
        StoredShard shard = state.storedShards.remove(lastIdx);
        if (state.latestBatchCount > 0) {
            state.latestBatchCount = Math.max(0, state.latestBatchCount - 1);
        }
        if (state.storedShards.isEmpty()) {
            state.clearShards();
        }

        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getLookAngle();
        Vec3 dir = look.lengthSqr() < 1.0E-6 ? new Vec3(0.0, 0.0, 1.0) : look.normalize();
        Vec3 right = Vec3.directionFromRotation(0F, player.getYRot() + 90.0F);
        Vec3 up = right.cross(dir).normalize();
        Vec3 startPos = eye.add(right.scale(0.30)).add(up.scale(-0.07)).add(dir.scale(0.68));

        // 由准星目标落点反推发射方向，使右手偏置位置射出的方块依然精确命中屏幕准星。
        Vec3 aimPoint = resolveAimPoint(player, level, eye, dir, 36.0);
        Vec3 flightDir = aimPoint.subtract(startPos);
        if (flightDir.lengthSqr() < 1.0E-6 || flightDir.dot(dir) < 0.25) {
            flightDir = dir;
        } else {
            flightDir = flightDir.normalize();
        }
        Vec3 velocity = flightDir.scale(1.75);
        int projectileId = NEXT_PROJECTILE_ID.getAndIncrement();
        int blockStateId = Block.getId(shard.state);
        PROJECTILES.add(new FiredShard(
                projectileId,
                player.getUUID(),
                level,
                new BlockState[] {shard.state},
                shard.hardness,
                false,
                fromBarrage,
                startPos,
                velocity));

        if (!fromBarrage) {
            JeanGreyNet.broadcastCastAction(player, JeanGreyNet.CAST_SINGLE);
        }
        JeanGreyNet.broadcastProjectile(
                level, projectileId, player.getId(), lastIdx & 3, new int[] {blockStateId}, startPos, velocity, false);
        level.playSound(
                null,
                player.blockPosition(),
                SoundEvents.AMETHYST_CLUSTER_BREAK,
                SoundSource.PLAYERS,
                0.75F,
                fromBarrage ? 1.35F + (lastIdx & 3) * 0.06F : 1.25F);
    }

    /**
     * 形态二待机周身体素星环护盾 / 右键主动展开体素护盾：拦截飞来的敌方投掷物并消耗体素块。
     */
    private static void tickVoxelOrbitShield(ServerPlayer player, ServerLevel level, PlayerState state, boolean activeShield) {
        if (!state.hasShards()) {
            return;
        }
        Vec3 center = activeShield
                ? player.getEyePosition().add(player.getLookAngle().normalize().scale(0.65))
                : player.getBoundingBox().getCenter();
        double radius = activeShield ? JeanGreyTelekinesisMath.voxelShieldRadius() + 0.50 : JeanGreyTelekinesisMath.voxelShieldRadius();
        AABB box = new AABB(center, center).inflate(radius + 0.35);
        List<Projectile> incoming = level.getEntitiesOfClass(
                Projectile.class,
                box,
                p -> p.isAlive() && !p.isRemoved() && !p.onGround() && p.getOwner() != player);
        for (Projectile proj : incoming) {
            if (!state.hasShards()) {
                break;
            }
            if (!activeShield
                    && !JeanGreyTelekinesisMath.shouldVoxelShieldIntercept(center, proj.position(), proj.getDeltaMovement())) {
                continue;
            }
            if (activeShield && proj.getDeltaMovement().lengthSqr() < 1.0E-4) {
                continue;
            }
            consumeShieldBlock(player, level, state, proj, activeShield);
        }
    }

    private static void consumeShieldBlock(
            ServerPlayer player, ServerLevel level, PlayerState state, Projectile proj, boolean activeShield) {
        if (!state.hasShards() || !proj.isAlive()) {
            return;
        }
        Vec3 hitPos = proj.position();
        boolean heavy = proj instanceof Fireball || proj instanceof ThrownTrident || proj instanceof WitherSkull;
        int cost = activeShield
                ? JeanGreyTelekinesisMath.voxelActiveShieldProjectileCost(heavy)
                : JeanGreyTelekinesisMath.voxelShieldBlockCost(heavy);
        int sampleStateId = Block.getId(state.storedShards.get(state.storedShards.size() - 1).state);

        // 摧毁来袭投掷物（三叉戟等掉落类直接移除以免反复撞击或凭空刷物）。
        proj.discard();

        consumeShieldShards(player, level, state, cost);
        JeanGreyNet.broadcastBurst(level, hitPos.x, hitPos.y, hitPos.z, sampleStateId, (byte) 1);
        level.playSound(null, BlockPos.containing(hitPos), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.75F, 1.48F);
        level.playSound(null, BlockPos.containing(hitPos), SoundEvents.SHIELD_BLOCK, SoundSource.PLAYERS, activeShield ? 0.72F : 0.45F, 1.45F);
    }

    private static void consumeShieldShards(ServerPlayer player, ServerLevel level, PlayerState state, int cost) {
        int remove = Math.min(Math.max(1, cost), state.storedShards.size());
        for (int i = 0; i < remove; i++) {
            state.storedShards.remove(state.storedShards.size() - 1);
        }
        if (state.latestBatchCount > 0) {
            state.latestBatchCount = Math.max(0, state.latestBatchCount - remove);
        }
        if (state.storedShards.isEmpty()) {
            state.clearShards();
            level.playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_BREAK, SoundSource.PLAYERS, 0.72F, 1.32F);
        }
        syncPlayer(player, state);
        pruneIfEmpty(player, state);
    }

    /**
     * 服务端推进形态二左键体素洪流的准星追踪轨迹并结算碰触生物的持续切割伤害。
     */
    private static void tickVoxelSwarm(ServerPlayer player, ServerLevel level, PlayerState state) {
        int count = state.storedShards.size();
        if (count <= 0) {
            state.clearSwarm();
            return;
        }
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getLookAngle();
        Vec3 dir = look.lengthSqr() < 1.0E-6 ? new Vec3(0.0, 0.0, 1.0) : look.normalize();
        Vec3 target = resolveSwarmTargetPoint(player, level, eye, dir);

        if (state.swarmTrailLen <= 0) {
            Vec3 right = Vec3.directionFromRotation(0.0F, player.getYRot() + 90.0F);
            Vec3 start = eye.add(right.scale(0.32)).add(0.0, -0.10, 0.0).add(dir.scale(0.65));
            state.swarmTrail[0] = JeanGreyTelekinesisMath.stepVoxelSwarmHead(start, target);
            state.swarmTrail[1] = start;
            state.swarmTrailLen = 2;
        } else {
            Vec3 nextHead = JeanGreyTelekinesisMath.stepVoxelSwarmHead(state.swarmTrail[0], target);
            int newLen = Math.min(state.swarmTrail.length, state.swarmTrailLen + 1);
            for (int i = newLen - 1; i >= 1; i--) {
                state.swarmTrail[i] = state.swarmTrail[i - 1];
            }
            state.swarmTrail[0] = nextHead;
            state.swarmTrailLen = newLen;
        }

        int consumedShards = 0;
        if (++state.swarmDrainTicks >= 8) {
            state.swarmDrainTicks = 0;
            consumedShards++;
        }

        // 计算覆盖整个活跃体素拖尾链的粗筛包围盒。
        double radius = JeanGreyTelekinesisMath.voxelSwarmHitRadius(count);
        double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < state.swarmTrailLen; i++) {
            Vec3 p = state.swarmTrail[i];
            if (p.x < minX) minX = p.x;
            if (p.y < minY) minY = p.y;
            if (p.z < minZ) minZ = p.z;
            if (p.x > maxX) maxX = p.x;
            if (p.y > maxY) maxY = p.y;
            if (p.z > maxZ) maxZ = p.z;
        }
        AABB broadBox = new AABB(minX, minY, minZ, maxX, maxY, maxZ).inflate(radius + 0.5);
        List<LivingEntity> candidates = level.getEntitiesOfClass(
                LivingEntity.class, broadBox, e -> canDamageEntity(player, e));
        if (!candidates.isEmpty()) {
            long now = level.getGameTime();
            state.swarmHitCooldowns.entrySet().removeIf(entry -> entry.getValue() <= now);
            float hardnessSum = 0.0F;
            for (StoredShard s : state.storedShards) {
                hardnessSum += Math.max(0.0F, s.hardness);
            }
            float damage = JeanGreyTelekinesisMath.calculateVoxelSwarmDamage(hardnessSum / count, count);
            DamageSource source = level.damageSources().indirectMagic(player, player);
            int sampleStateId = Block.getId(state.storedShards.get(count - 1).state);

            for (LivingEntity victim : candidates) {
                Long nextAllowed = state.swarmHitCooldowns.get(victim.getUUID());
                if (nextAllowed != null && now < nextAllowed) {
                    continue;
                }
                AABB hitBox = victim.getBoundingBox().inflate(radius);
                int hitSeg = -1;
                for (int i = 0; i < state.swarmTrailLen; i++) {
                    Vec3 a = state.swarmTrail[i];
                    if (hitBox.contains(a)) {
                        hitSeg = i;
                        break;
                    }
                    if (i + 1 < state.swarmTrailLen && hitBox.clip(a, state.swarmTrail[i + 1]).isPresent()) {
                        hitSeg = i;
                        break;
                    }
                }
                if (hitSeg < 0) {
                    continue;
                }
                if (MinecraftForge.EVENT_BUS.post(new AttackEntityEvent(player, victim))) {
                    continue;
                }
                state.swarmHitCooldowns.put(victim.getUUID(), now + 6L);
                victim.invulnerableTime = 0;
                if (victim.hurt(source, damage)) {
                    player.setLastHurtMob(victim);
                    consumedShards++;
                    // 沿体素流局部切向施加轻度拖拽推力，避免把目标打飞出体素流。
                    if (hitSeg + 1 < state.swarmTrailLen) {
                        Vec3 flow = state.swarmTrail[hitSeg].subtract(state.swarmTrail[hitSeg + 1]);
                        if (flow.lengthSqr() > 1.0E-5) {
                            Vec3 nudge = flow.normalize().scale(0.09);
                            victim.push(nudge.x, 0.04, nudge.z);
                            victim.hurtMarked = true;
                        }
                    }
                    Vec3 at = victim.getBoundingBox().getCenter();
                    JeanGreyNet.broadcastBurst(level, at.x, at.y, at.z, sampleStateId, (byte) 1);
                    level.playSound(
                            null,
                            victim.blockPosition(),
                            SoundEvents.AMETHYST_BLOCK_HIT,
                            SoundSource.PLAYERS,
                            0.42F,
                            1.42F + level.random.nextFloat() * 0.25F);
                }
            }
        }

        // 体素流引导与切割会逐步消耗储存的体素块，直至完全用完归零后方可再次右键超拉地形补充。
        if (consumedShards > 0) {
            int remove = Math.min(consumedShards, state.storedShards.size());
            for (int r = 0; r < remove; r++) {
                state.storedShards.remove(state.storedShards.size() - 1);
            }
            if (state.latestBatchCount > 0) {
                state.latestBatchCount = Math.max(0, state.latestBatchCount - remove);
            }
            if (state.storedShards.isEmpty()) {
                state.clearShards();
                level.playSound(
                        null,
                        player.blockPosition(),
                        SoundEvents.AMETHYST_BLOCK_BREAK,
                        SoundSource.PLAYERS,
                        0.60F,
                        1.35F);
            }
            syncPlayer(player, state);
            pruneIfEmpty(player, state);
        }
    }

    /** 解析右键体素流的目标悬停点：优先锁定准星实体中心，其次停在实心墙面前 0.35 格处，空瞄时悬浮于准星 8.5 格前方。 */
    private static Vec3 resolveSwarmTargetPoint(ServerPlayer player, ServerLevel level, Vec3 eye, Vec3 dir) {
        final double maxRange = 16.0;
        final double defaultAirDist = 8.5;
        Vec3 maxEnd = JeanGrey.loadedRayEnd(level, eye, dir, maxRange);
        BlockHitResult blockHit = level.clip(new ClipContext(eye, maxEnd, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        Vec3 stopEnd = blockHit.getType() == HitResult.Type.BLOCK ? blockHit.getLocation() : maxEnd;
        double bestDistSqr = eye.distanceToSqr(stopEnd);
        Vec3 entityTarget = null;
        AABB box = new AABB(eye, stopEnd).inflate(0.55);
        for (LivingEntity candidate : level.getEntitiesOfClass(LivingEntity.class, box, e -> canDamageEntity(player, e))) {
            var hit = candidate.getBoundingBox().inflate(0.28).clip(eye, stopEnd);
            if (hit.isPresent()) {
                double d2 = eye.distanceToSqr(hit.get());
                if (d2 < bestDistSqr) {
                    bestDistSqr = d2;
                    entityTarget = candidate.getBoundingBox().getCenter();
                }
            }
        }
        if (entityTarget != null) {
            return entityTarget;
        }
        if (blockHit.getType() == HitResult.Type.BLOCK) {
            double hitDist = Math.max(1.8, eye.distanceTo(blockHit.getLocation()) - 0.38);
            return eye.add(dir.scale(hitDist));
        }
        return eye.add(dir.scale(defaultAirDist));
    }

    private static Vec3 resolveAimPoint(ServerPlayer player, ServerLevel level, Vec3 eye, Vec3 dir, double maxRange) {
        Vec3 maxEnd = JeanGrey.loadedRayEnd(level, eye, dir, maxRange);
        BlockHitResult blockHit = level.clip(new ClipContext(eye, maxEnd, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        Vec3 aimPoint = blockHit.getType() == HitResult.Type.BLOCK ? blockHit.getLocation() : maxEnd;
        double bestDistSqr = eye.distanceToSqr(aimPoint);
        AABB box = new AABB(eye, aimPoint).inflate(0.5);
        for (LivingEntity candidate : level.getEntitiesOfClass(LivingEntity.class, box, e -> canDamageEntity(player, e))) {
            var hit = candidate.getBoundingBox().inflate(0.18).clip(eye, aimPoint);
            if (hit.isPresent()) {
                double distSqr = eye.distanceToSqr(hit.get());
                if (distSqr < bestDistSqr) {
                    bestDistSqr = distSqr;
                    aimPoint = candidate.getBoundingBox().getCenter();
                }
            }
        }
        return aimPoint;
    }

    private static void throwHeldEntity(ServerPlayer player, ServerLevel level, PlayerState state) {
        Entity target = state.heldEntity;
        state.heldEntity = null;
        if (target == null || !target.isAlive() || target.isRemoved() || target.level() != level) {
            return;
        }
        if (target instanceof ServerPlayer otherPlayer && !canSeizeEntity(player, otherPlayer)) {
            return;
        }
        Vec3 look = player.getLookAngle();
        Vec3 dir = look.lengthSqr() < 1.0E-6 ? new Vec3(0.0, 0.0, 1.0) : look.normalize();
        target.setDeltaMovement(dir.scale(1.85).add(0.0, 0.24, 0.0));
        target.hurtMarked = true;
        target.fallDistance = 0F;

        LAUNCHED_ENTITIES.add(new LaunchedEntity(player.getUUID(), level, target));
        JeanGreyNet.broadcastCastAction(player, JeanGreyNet.CAST_ENTITY_THROW);
        Vec3 center = target.getBoundingBox().getCenter();
        JeanGreyNet.broadcastBurst(level, center.x, center.y, center.z, 0, (byte) 2);
        level.playSound(null, target.blockPosition(), SoundEvents.TRIDENT_THROW, SoundSource.PLAYERS, 0.95F, 1.15F);
    }

    private static void tickProjectiles(MinecraftServer server) {
        if (PROJECTILES.isEmpty()) {
            return;
        }
        Iterator<FiredShard> iterator = PROJECTILES.iterator();
        while (iterator.hasNext()) {
            FiredShard proj = iterator.next();
            proj.age++;
            ServerPlayer owner = server.getPlayerList().getPlayer(proj.ownerId);
            int maxAge = proj.assembled ? 36 : 28;
            if (proj.age > maxAge || !proj.level.hasChunkAt(BlockPos.containing(proj.pos))) {
                JeanGreyNet.broadcastProjectile(proj.level, proj.id, -1, 0, null, proj.pos, Vec3.ZERO, true);
                iterator.remove();
                continue;
            }

            Vec3 nextPos = proj.pos.add(proj.vel);
            BlockHitResult blockHit = proj.level.clip(new ClipContext(
                    proj.pos,
                    nextPos,
                    ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE,
                    owner));
            Vec3 endPos = blockHit.getType() == HitResult.Type.BLOCK ? blockHit.getLocation() : nextPos;

            LivingEntity hitLiving = findHitLiving(proj, owner, endPos);
            if (hitLiving != null) {
                Vec3 impactPos = hitLiving.getBoundingBox().getCenter();
                applyShardImpactDamage(proj, owner, hitLiving);
                impactShard(proj, impactPos, owner, hitLiving);
                iterator.remove();
                continue;
            }

            if (blockHit.getType() == HitResult.Type.BLOCK) {
                impactShard(proj, blockHit.getLocation(), owner, null);
                iterator.remove();
                continue;
            }

            proj.pos = nextPos;
            proj.vel = JeanGreyTelekinesisMath.projectileStepVelocity(proj.vel);
        }
    }

    private static LivingEntity findHitLiving(FiredShard proj, ServerPlayer owner, Vec3 endPos) {
        double radius = JeanGreyTelekinesisMath.assembledHitRadius(proj.pieceCount());
        AABB sweep = new AABB(proj.pos, endPos).inflate(radius + 0.12);
        LivingEntity best = null;
        double bestDistSqr = Double.MAX_VALUE;
        for (LivingEntity entity : proj.level.getEntitiesOfClass(LivingEntity.class, sweep, e -> canDamageEntity(owner, e))) {
            var hit = entity.getBoundingBox().inflate(radius).clip(proj.pos, endPos);
            if (hit.isPresent()) {
                double d2 = proj.pos.distanceToSqr(hit.get());
                if (d2 < bestDistSqr) {
                    bestDistSqr = d2;
                    best = entity;
                }
            }
        }
        return best;
    }

    private static void applyShardImpactDamage(FiredShard proj, ServerPlayer owner, LivingEntity victim) {
        if (owner != null && MinecraftForge.EVENT_BUS.post(new AttackEntityEvent(owner, victim))) {
            return;
        }
        float damage = JeanGreyTelekinesisMath.calculateAssembledDamage(proj.avgHardness, proj.pieceCount());
        if (proj.assembled || proj.barrageShot) {
            victim.invulnerableTime = 0;
        }
        DamageSource source = owner != null
                ? proj.level.damageSources().indirectMagic(owner, owner)
                : proj.level.damageSources().magic();
        if (victim.hurt(source, damage)) {
            Vec3 knock = proj.vel.multiply(1.0, 0.0, 1.0);
            if (knock.lengthSqr() > 1.0E-6) {
                double kb = proj.assembled
                        ? 0.48 + 0.65 * (Math.cbrt(proj.pieceCount()) / 4.0)
                        : (proj.barrageShot ? 0.24 : 0.42);
                double lift = proj.assembled ? 0.20 + 0.16 * (Math.cbrt(proj.pieceCount()) / 4.0) : 0.14;
                Vec3 push = knock.normalize().scale(kb);
                victim.push(push.x, lift, push.z);
                victim.hurtMarked = true;
            }
        }
    }

    private static void impactShard(FiredShard proj, Vec3 impactPos, ServerPlayer owner, LivingEntity directVictim) {
        BlockState primary = proj.primaryState();
        int stateId = Block.getId(primary);
        JeanGreyNet.broadcastProjectile(proj.level, proj.id, -1, 0, null, impactPos, Vec3.ZERO, true);
        JeanGreyNet.broadcastBurst(proj.level, impactPos.x, impactPos.y, impactPos.z, stateId, (byte) 2);

        // 拼接弹幕撞击时释放与块数成正比的念力范围冲击波和多材质碎裂特效。
        if (proj.assembled) {
            double splashRadius = JeanGreyTelekinesisMath.assembledSplashRadius(proj.pieceCount());
            float baseSplash = JeanGreyTelekinesisMath.calculateAssembledDamage(proj.avgHardness, proj.pieceCount()) * 0.55F;
            AABB splashBox = new AABB(impactPos, impactPos).inflate(splashRadius);
            DamageSource source = owner != null
                    ? proj.level.damageSources().indirectMagic(owner, owner)
                    : proj.level.damageSources().magic();
            for (LivingEntity nearby : proj.level.getEntitiesOfClass(
                    LivingEntity.class, splashBox, e -> e != directVictim && canDamageEntity(owner, e))) {
                double dist = nearby.getBoundingBox().getCenter().distanceTo(impactPos);
                if (dist > splashRadius) {
                    continue;
                }
                if (owner != null && MinecraftForge.EVENT_BUS.post(new AttackEntityEvent(owner, nearby))) {
                    continue;
                }
                float falloff = (float) Math.max(0.25, 1.0 - (dist / splashRadius) * 0.75);
                if (nearby.hurt(source, baseSplash * falloff)) {
                    Vec3 radial = nearby.getBoundingBox().getCenter().subtract(impactPos).multiply(1.0, 0.0, 1.0);
                    if (radial.lengthSqr() > 1.0E-5) {
                        Vec3 push = radial.normalize().scale(0.55 * falloff);
                        nearby.push(push.x, 0.22 * falloff, push.z);
                        nearby.hurtMarked = true;
                    }
                }
            }
            // 额外播报至多 2 种其他材质的碎裂粒子，让混合材质拼接块炸开更有层次感。
            int extraBursts = 0;
            for (int i = 1; i < proj.states.length && extraBursts < 2; i++) {
                int altId = Block.getId(proj.states[i]);
                if (altId != stateId) {
                    JeanGreyNet.broadcastBurst(proj.level, impactPos.x, impactPos.y, impactPos.z, altId, (byte) 2);
                    extraBursts++;
                }
            }
        }

        BlockPos soundPos = BlockPos.containing(impactPos);
        float sizeRatio = proj.pieceCount() / (float) JeanGrey.MAX_STORED_SHARDS;
        proj.level.playSound(
                null,
                soundPos,
                primary.getSoundType(proj.level, soundPos, owner).getBreakSound(),
                SoundSource.BLOCKS,
                proj.assembled ? 1.05F + sizeRatio * 0.35F : 0.85F,
                proj.assembled ? 0.96F - sizeRatio * 0.26F : 1.1F);
        proj.level.playSound(
                null,
                soundPos,
                SoundEvents.AMETHYST_BLOCK_HIT,
                SoundSource.PLAYERS,
                proj.assembled ? 0.85F : 0.65F,
                proj.assembled ? 1.18F - sizeRatio * 0.30F : 1.35F);
        if (proj.pieceCount() >= 8) {
            proj.level.playSound(
                    null,
                    soundPos,
                    SoundEvents.GENERIC_EXPLODE,
                    SoundSource.PLAYERS,
                    0.40F + sizeRatio * 0.45F,
                    1.28F - sizeRatio * 0.35F);
        }
    }

    private static void tickLaunchedEntities(MinecraftServer server) {
        if (LAUNCHED_ENTITIES.isEmpty()) {
            return;
        }
        Iterator<LaunchedEntity> iterator = LAUNCHED_ENTITIES.iterator();
        while (iterator.hasNext()) {
            LaunchedEntity entry = iterator.next();
            entry.age++;
            Entity target = entry.target;
            if (entry.impacted || entry.age > 24 || !target.isAlive() || target.isRemoved() || target.level() != entry.level) {
                iterator.remove();
                continue;
            }
            if (entry.age >= 2 && (target.horizontalCollision || target.verticalCollision)) {
                entry.impacted = true;
                ServerPlayer owner = server.getPlayerList().getPlayer(entry.ownerId);
                if (target instanceof LivingEntity living && canDamageEntity(owner, living)) {
                    DamageSource source = owner != null
                            ? entry.level.damageSources().indirectMagic(owner, owner)
                            : entry.level.damageSources().flyIntoWall();
                    living.hurt(source, 5.0F);
                }
                Vec3 at = target.getBoundingBox().getCenter();
                JeanGreyNet.broadcastBurst(entry.level, at.x, at.y, at.z, 0, (byte) 2);
                entry.level.playSound(null, target.blockPosition(), SoundEvents.PLAYER_ATTACK_KNOCKBACK, SoundSource.PLAYERS, 0.85F, 0.9F);
                iterator.remove();
            }
        }
    }

    private static boolean canDamageEntity(ServerPlayer owner, LivingEntity victim) {
        if (victim == null || !victim.isAlive() || victim.isRemoved() || victim.isSpectator() || victim.isInvulnerable()) {
            return false;
        }
        if (owner == null) {
            return true;
        }
        if (victim == owner || owner.isAlliedTo(victim) || victim.isAlliedTo(owner)) {
            return false;
        }
        if (victim instanceof ServerPlayer otherPlayer) {
            return !otherPlayer.isCreative()
                    && !otherPlayer.isSpectator()
                    && !otherPlayer.getAbilities().invulnerable
                    && owner.server.isPvpAllowed()
                    && owner.canHarmPlayer(otherPlayer)
                    && otherPlayer.canHarmPlayer(owner);
        }
        return true;
    }

    private static boolean trySeizeLookedEntity(ServerPlayer player, PlayerState state) {
        EntityHitResult hit = JeanGrey.raycastEntity(player, JeanGrey.TELEKINESIS_REACH);
        if (hit == null) {
            return false;
        }
        Entity target = hit.getEntity();
        if (!canSeizeEntity(player, target)) {
            return false;
        }
        seizeEntity(player, target, state);
        return true;
    }

    private static void seizeEntity(ServerPlayer player, Entity target, PlayerState state) {
        state.heldEntity = target;
        state.hoverTargetId = -1;
        state.hoverTicks = 0;
        double currentDist = player.getEyePosition().distanceTo(target.getBoundingBox().getCenter());
        state.holdDistance = JeanGreyTelekinesisMath.clampHoldDistance(currentDist);
        target.fallDistance = 0F;
        if (target instanceof Mob mob) {
            mob.getNavigation().stop();
        }
        player.serverLevel().playSound(
                null,
                target.blockPosition(),
                SoundEvents.AMETHYST_BLOCK_RESONATE,
                SoundSource.PLAYERS,
                0.55F,
                1.28F);
    }

    private static boolean canSeizeEntity(ServerPlayer actor, Entity target) {
        if (!JeanGrey.isTelekineticEntity(actor, target)) {
            return false;
        }
        for (var entry : STATES.entrySet()) {
            PlayerState other = entry.getValue();
            if (other.heldEntity == target || (other.heldEntity == actor && entry.getKey().equals(target.getUUID()))) {
                return false;
            }
        }
        if (target instanceof ServerPlayer otherPlayer) {
            if (otherPlayer.connection == null
                    || !actor.server.isPvpAllowed()
                    || !actor.canHarmPlayer(otherPlayer)
                    || !otherPlayer.canHarmPlayer(actor)
                    || otherPlayer.isInvulnerableTo(actor.damageSources().playerAttack(actor))) {
                return false;
            }
        }
        if (target instanceof LivingEntity) {
            if (MinecraftForge.EVENT_BUS.post(new AttackEntityEvent(actor, target))) {
                return false;
            }
        }
        return true;
    }

    private static void tickControlledEntity(ServerPlayer player, ServerLevel level, PlayerState state) {
        Entity target = state.heldEntity;
        if (target == null || !JeanGrey.isTelekineticEntity(player, target) || target.level() != level) {
            releaseHeldEntity(state);
            syncPlayer(player, state);
            return;
        }
        Vec3 eye = player.getEyePosition();
        Vec3 center = target.getBoundingBox().getCenter();
        final double maxTetherDistance = 26.0;
        if (eye.distanceToSqr(center) > maxTetherDistance * maxTetherDistance) {
            releaseHeldEntity(state);
            syncPlayer(player, state);
            return;
        }

        Vec3 look = player.getLookAngle();
        if (look.lengthSqr() < 1.0E-6) {
            return;
        }
        Vec3 dir = look.normalize();
        Vec3 desiredPoint = JeanGrey.loadedRayEnd(level, eye, dir, state.holdDistance);
        BlockHitResult wallHit = level.clip(new ClipContext(eye, desiredPoint, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        if (wallHit.getType() == HitResult.Type.BLOCK) {
            double safeBackoff = Math.max(0.65, target.getBbWidth() * 0.55 + 0.25);
            double hitDist = eye.distanceTo(wallHit.getLocation());
            desiredPoint = eye.add(dir.scale(Math.max(1.2, hitDist - safeBackoff)));
        }

        Vec3 nextVel = JeanGreyTelekinesisMath.computeControlVelocity(center, target.getDeltaMovement(), desiredPoint);
        target.setDeltaMovement(nextVel);
        target.hurtMarked = true;
        target.fallDistance = 0F;
        if (target instanceof Mob mob) {
            mob.getNavigation().stop();
        }
    }

    private static boolean canModifyBlockPos(ServerPlayer player, ServerLevel level, BlockPos pos) {
        return player.mayBuild()
                && level.isInWorldBounds(pos)
                && level.hasChunkAt(pos)
                && level.getWorldBorder().isWithinBounds(pos)
                && level.mayInteract(player, pos)
                && !player.blockActionRestricted(level, pos, player.gameMode.getGameModeForPlayer());
    }

    private static Direction positiveDirection(Direction.Axis axis) {
        return switch (axis) {
            case X -> Direction.EAST;
            case Y -> Direction.UP;
            case Z -> Direction.SOUTH;
        };
    }

    private static Direction[] tangentAxes(Direction.Axis axis) {
        return switch (axis) {
            case X -> new Direction[] {Direction.UP, Direction.SOUTH};
            case Y -> new Direction[] {Direction.EAST, Direction.SOUTH};
            case Z -> new Direction[] {Direction.EAST, Direction.UP};
        };
    }

    private static void initTerrainGrid(ServerLevel level, TerrainDragSession session, boolean positiveFirst) {
        Direction posDir = positiveDirection(session.axis);
        Direction moveDir = positiveFirst ? posDir : posDir.getOpposite();
        Direction[] uv = tangentAxes(session.axis);
        int idx = 0;
        for (int du = -1; du <= 1; du++) {
            for (int dv = -1; dv <= 1; dv++) {
                if (du == 0 && dv == 0) {
                    session.basePositions[idx] = session.anchor;
                } else {
                    BlockPos colBase = session.anchor.relative(uv[0], du).relative(uv[1], dv);
                    session.basePositions[idx] = findNeighborBasePos(level, colBase, moveDir);
                }
                idx++;
            }
        }
    }

    private static BlockPos findNeighborBasePos(ServerLevel level, BlockPos colBase, Direction moveDir) {
        int[] offsets = {0, 1, -1};
        for (int offset : offsets) {
            BlockPos candidate = colBase.relative(moveDir, offset);
            if (!level.isInWorldBounds(candidate) || !level.hasChunkAt(candidate)) {
                continue;
            }
            if (!JeanGrey.isTelekineticBlock(level, candidate, level.getBlockState(candidate))) {
                continue;
            }
            BlockPos front = candidate.relative(moveDir);
            BlockPos back = candidate.relative(moveDir.getOpposite());
            boolean frontAir = level.isInWorldBounds(front) && level.getBlockState(front).isAir();
            boolean backAir = level.isInWorldBounds(back) && level.getBlockState(back).isAir();
            if (frontAir || backAir) {
                return candidate.immutable();
            }
        }
        return null;
    }

    private static int executeTerrainPullStep(ServerPlayer player, ServerLevel level, TerrainDragSession session, int targetStep) {
        final int maxTotalMoves = 24;
        Direction posDir = positiveDirection(session.axis);
        int movedColumns = 0;
        int idx = 0;
        for (int du = -1; du <= 1; du++) {
            for (int dv = -1; dv <= 1; dv++) {
                BlockPos base = session.basePositions[idx];
                if (base != null && session.totalMoved < maxTotalMoves) {
                    int desiredShift = JeanGreyTelekinesisMath.terrainColumnTargetShift(du, dv, targetStep);
                    int curShift = session.currentShift[idx];
                    if (curShift != desiredShift) {
                        int deltaSign = desiredShift > curShift ? 1 : -1;
                        Direction moveDir = deltaSign > 0 ? posDir : posDir.getOpposite();
                        BlockPos curSurface = base.relative(posDir, curShift);
                        int waveDelay = Math.abs(du) + Math.abs(dv);
                        if (tryMoveColumnOneBlock(player, level, curSurface, moveDir, waveDelay)) {
                            session.currentShift[idx] = curShift + deltaSign;
                            session.totalMoved++;
                            movedColumns++;
                        }
                    }
                }
                idx++;
            }
        }
        return movedColumns;
    }

    /**
     * 沿指定方向单格推进地形列：前方为空气时整体拉出（最多 4 格深守恒移位），
     * 前方为实心时优先整体推入 4 格内空腔回缩，无空腔则向内压缩凹陷 1 格，绝不复制刷方块。
     */
    private static boolean tryMoveColumnOneBlock(
            ServerPlayer player, ServerLevel level, BlockPos curSurface, Direction moveDir, int waveDelay) {
        final int maxColumnDepth = 4;
        BlockPos destPos = curSurface.relative(moveDir);
        if (!level.isInWorldBounds(destPos) || !level.hasChunkAt(destPos)) {
            return false;
        }

        // 1. 向前方空气拉出：将背向连续最多 4 格合法方块整体前移 1 格并置空尾部。
        if (level.getBlockState(destPos).isAir()) {
            if (!canModifyBlockPos(player, level, destPos)) {
                return false;
            }
            Direction backDir = moveDir.getOpposite();
            List<BlockState> stack = new ArrayList<>(maxColumnDepth);
            for (int depth = 0; depth < maxColumnDepth; depth++) {
                BlockPos srcPos = curSurface.relative(backDir, depth);
                if (!canModifyBlockPos(player, level, srcPos)) {
                    break;
                }
                BlockState srcState = level.getBlockState(srcPos);
                if (!JeanGrey.isTelekineticBlock(level, srcPos, srcState)) {
                    break;
                }
                stack.add(srcState);
            }
            if (stack.isEmpty()) {
                return false;
            }
            BlockPos tailPos = curSurface.relative(backDir, stack.size() - 1);
            if (MinecraftForge.EVENT_BUS.post(new BlockEvent.BreakEvent(level, tailPos, stack.get(stack.size() - 1), player))) {
                return false;
            }
            BlockSnapshot snapshot = BlockSnapshot.create(level.dimension(), level, destPos);
            if (MinecraftForge.EVENT_BUS.post(new BlockEvent.EntityPlaceEvent(snapshot, stack.get(0), player))) {
                return false;
            }
            if (!level.getBlockState(destPos).isAir() || level.getBlockState(curSurface) != stack.get(0)) {
                return false;
            }

            displaceEntitiesForExtrusion(level, curSurface, destPos, moveDir);
            for (int i = 0; i < stack.size(); i++) {
                BlockPos targetPos = curSurface.relative(backDir, i).relative(moveDir);
                level.setBlock(targetPos, stack.get(i), Block.UPDATE_ALL);
            }
            level.setBlock(tailPos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            return true;
        }

        // 2. 向实心方向推进/回缩：先检测前方 4 格内是否存在空腔，有空腔则整列完整回推入空腔。
        if (!canModifyBlockPos(player, level, curSurface)) {
            return false;
        }
        BlockState surfaceState = level.getBlockState(curSurface);
        if (!JeanGrey.isTelekineticBlock(level, curSurface, surfaceState)) {
            return false;
        }

        List<BlockState> forwardStack = new ArrayList<>(maxColumnDepth);
        forwardStack.add(surfaceState);
        BlockPos pocketPos = null;
        for (int depth = 1; depth <= maxColumnDepth; depth++) {
            BlockPos probe = curSurface.relative(moveDir, depth);
            if (!canModifyBlockPos(player, level, probe)) {
                break;
            }
            BlockState probeState = level.getBlockState(probe);
            if (probeState.isAir()) {
                pocketPos = probe;
                break;
            }
            if (depth == maxColumnDepth || !JeanGrey.isTelekineticBlock(level, probe, probeState)) {
                break;
            }
            forwardStack.add(probeState);
        }

        if (pocketPos != null) {
            if (MinecraftForge.EVENT_BUS.post(new BlockEvent.BreakEvent(level, curSurface, forwardStack.get(0), player))) {
                return false;
            }
            BlockSnapshot snapshot = BlockSnapshot.create(level.dimension(), level, pocketPos);
            if (MinecraftForge.EVENT_BUS.post(new BlockEvent.EntityPlaceEvent(snapshot, forwardStack.get(forwardStack.size() - 1), player))) {
                return false;
            }
            if (!level.getBlockState(pocketPos).isAir() || level.getBlockState(curSurface) != forwardStack.get(0)) {
                return false;
            }
            for (int i = forwardStack.size() - 1; i >= 0; i--) {
                BlockPos targetPos = curSurface.relative(moveDir, i + 1);
                level.setBlock(targetPos, forwardStack.get(i), Block.UPDATE_ALL);
            }
            level.setBlock(curSurface, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            JeanGreyNet.broadcastTerrainSlide(level, curSurface, moveDir, Block.getId(forwardStack.get(0)), waveDelay);
            return true;
        }

        // 3. 前方全为实心地形且无空腔：将表层向内压缩凹陷 1 格（不掉落物品、不复制方块）。
        if (MinecraftForge.EVENT_BUS.post(new BlockEvent.BreakEvent(level, curSurface, surfaceState, player))) {
            return false;
        }
        if (level.getBlockState(curSurface) != surfaceState) {
            return false;
        }
        level.setBlock(curSurface, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        JeanGreyNet.broadcastTerrainSlide(level, curSurface, moveDir, Block.getId(surfaceState), waveDelay);
        return true;
    }

    private static void displaceEntitiesForExtrusion(ServerLevel level, BlockPos curSurface, BlockPos destPos, Direction moveDir) {
        if (moveDir == Direction.UP) {
            AABB standingBox = new AABB(
                    curSurface.getX(), curSurface.getY() + 0.85, curSurface.getZ(),
                    curSurface.getX() + 1.0, curSurface.getY() + 2.1, curSurface.getZ() + 1.0);
            double liftedY = curSurface.getY() + 2.01;
            for (Entity standing : level.getEntities((Entity) null, standingBox, e -> e.isAlive() && !e.isSpectator())) {
                if (standing.getY() < liftedY) {
                    moveEntitySafely(standing, standing.getX(), liftedY, standing.getZ());
                }
            }
            return;
        }
        AABB destBox = new AABB(destPos).inflate(0.05);
        for (Entity entity : level.getEntities((Entity) null, destBox, e -> e.isAlive() && !e.isSpectator())) {
            moveEntitySafely(
                    entity,
                    entity.getX() + moveDir.getStepX(),
                    entity.getY() + moveDir.getStepY(),
                    entity.getZ() + moveDir.getStepZ());
        }
    }

    private static void moveEntitySafely(Entity entity, double x, double y, double z) {
        if (entity instanceof ServerPlayer standingPlayer && standingPlayer.connection != null) {
            standingPlayer.connection.teleport(x, y, z, standingPlayer.getYRot(), standingPlayer.getXRot());
        } else {
            entity.setPos(x, y, z);
            entity.hurtMarked = true;
        }
        entity.fallDistance = 0F;
    }

    /**
     * 形态二：右键提拉地形至上限（±4 格）后继续提拉，将提拉出的 3×3 阶梯地形块震碎并转化为体素弹药（上限 64）。
     */
    private static void shatterTerrainDragToShards(
            ServerPlayer player, ServerLevel level, PlayerState state, TerrainDragSession session) {
        Direction posDir = positiveDirection(session.axis);
        BlockPos originCenter = session.anchor.relative(posDir, session.currentShift[4]).immutable();
        int brokenBlocks = 0;
        int firstStateId = 0;
        int secondStateId = 0;

        for (int idx = 0; idx < 9; idx++) {
            BlockPos base = session.basePositions[idx];
            int shift = session.currentShift[idx];
            if (base == null || shift == 0) {
                continue;
            }
            int stepSign = Integer.signum(shift);
            int absShift = Math.abs(shift);
            // 从最外端往锚点方向依次粉碎本次拉出的突出地形块，避免残留浮空断层。
            for (int s = absShift; s >= 1; s--) {
                BlockPos p = base.relative(posDir, s * stepSign);
                if (!canModifyBlockPos(player, level, p)) {
                    continue;
                }
                BlockState bs = level.getBlockState(p);
                if (!JeanGrey.isTelekineticBlock(level, p, bs)) {
                    continue;
                }
                if (MinecraftForge.EVENT_BUS.post(new BlockEvent.BreakEvent(level, p, bs, player))) {
                    continue;
                }
                if (level.getBlockState(p) != bs) {
                    continue;
                }
                float hardness = bs.getDestroySpeed(level, p);
                if (!level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL)) {
                    continue;
                }
                brokenBlocks++;
                int id = Block.getId(bs);
                if (firstStateId == 0) firstStateId = id;
                else if (secondStateId == 0 && id != firstStateId) secondStateId = id;

                int room = JeanGrey.MAX_STORED_SHARDS - state.storedShards.size();
                int add = Math.min(JeanGrey.SPLIT_SHARD_COUNT, room);
                for (int k = 0; k < add; k++) {
                    state.storedShards.add(new StoredShard(bs, hardness));
                }
            }
        }

        // 若推入方向没有外突方块，则保底粉碎中心锚点块，确保超拉必定产出体素弹药。
        if (state.storedShards.isEmpty() && canModifyBlockPos(player, level, originCenter)) {
            BlockState bs = level.getBlockState(originCenter);
            if (JeanGrey.isTelekineticBlock(level, originCenter, bs)
                    && !MinecraftForge.EVENT_BUS.post(new BlockEvent.BreakEvent(level, originCenter, bs, player))
                    && level.setBlock(originCenter, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL)) {
                float hardness = bs.getDestroySpeed(level, originCenter);
                firstStateId = Block.getId(bs);
                brokenBlocks++;
                for (int k = 0; k < JeanGrey.SPLIT_SHARD_COUNT; k++) {
                    state.storedShards.add(new StoredShard(bs, hardness));
                }
            }
        }

        state.terrainDrag = null;
        state.terrainCooldownUntil = level.getGameTime() + 16L;
        if (!state.storedShards.isEmpty()) {
            state.shardDimension = level.dimension().location();
            state.latestOrigin = originCenter;
            state.latestSplitTick = level.getGameTime();
            state.latestBatchCount = state.storedShards.size();
            // 拉起超拉碎形后立刻无缝进入左键体素洪流态，体素直接从碎裂地形处涌向准星。
            state.swarming = true;
            state.swarmDrainTicks = 0;
            Vec3 originVec = Vec3.atCenterOf(originCenter);
            state.swarmTrail[0] = originVec;
            state.swarmTrail[1] = originVec;
            state.swarmTrailLen = 2;

            JeanGreyNet.broadcastCastAction(player, JeanGreyNet.CAST_SPLIT_GRAB);
            JeanGreyNet.broadcastBurst(level, originVec.x, originVec.y, originVec.z, firstStateId, (byte) 0);
            if (secondStateId != 0) {
                JeanGreyNet.broadcastBurst(level, originVec.x, originVec.y + 0.35, originVec.z, secondStateId, (byte) 0);
            }
            level.playSound(null, originCenter, SoundEvents.AMETHYST_CLUSTER_BREAK, SoundSource.PLAYERS, 1.0F, 1.18F);
            level.playSound(null, originCenter, SoundEvents.AMETHYST_BLOCK_RESONATE, SoundSource.PLAYERS, 0.9F, 1.32F);
            if (brokenBlocks > 0) {
                level.playSound(null, originCenter, SoundEvents.STONE_BREAK, SoundSource.BLOCKS, 0.85F, 0.92F);
            }
        }
    }

    private static boolean endTerrainDrag(ServerPlayer player, PlayerState state, boolean sync) {
        TerrainDragSession session = state.terrainDrag;
        if (session == null) {
            return false;
        }
        state.terrainDrag = null;
        if (session.totalMoved > 0) {
            state.terrainCooldownUntil = player.serverLevel().getGameTime() + 16L;
        }
        if (sync) {
            syncPlayer(player, state);
        }
        return true;
    }

    private static boolean trySplitBlock(ServerPlayer player, ServerLevel level, BlockPos pos, PlayerState state) {
        if (state.isAssembling() || state.storedShards.size() >= JeanGrey.MAX_STORED_SHARDS) {
            return false;
        }
        if (!canModifyBlockPos(player, level, pos)) {
            return false;
        }
        BlockState blockState = level.getBlockState(pos);
        if (!JeanGrey.isTelekineticBlock(level, pos, blockState)) {
            return false;
        }
        BlockEvent.BreakEvent breakEvent = new BlockEvent.BreakEvent(level, pos, blockState, player);
        if (MinecraftForge.EVENT_BUS.post(breakEvent)) {
            return false;
        }
        if (level.getBlockState(pos) != blockState) {
            return false;
        }
        float hardness = blockState.getDestroySpeed(level, pos);
        if (!level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL)) {
            return false;
        }

        // 保留已储存的弹药，按上限 64 追加本次分裂所得的新碎片。
        int remainingSpace = JeanGrey.MAX_STORED_SHARDS - state.storedShards.size();
        int addCount = Math.min(JeanGrey.SPLIT_SHARD_COUNT, remainingSpace);
        for (int i = 0; i < addCount; i++) {
            state.storedShards.add(new StoredShard(blockState, hardness));
        }
        state.shardDimension = level.dimension().location();
        state.latestOrigin = pos.immutable();
        state.latestSplitTick = level.getGameTime();
        state.latestBatchCount = addCount;

        Vec3 center = Vec3.atCenterOf(pos);
        int stateId = Block.getId(blockState);
        float fillRatio = state.storedShards.size() / (float) JeanGrey.MAX_STORED_SHARDS;
        JeanGreyNet.broadcastCastAction(player, JeanGreyNet.CAST_SPLIT_GRAB);
        JeanGreyNet.broadcastBurst(level, center.x, center.y, center.z, stateId, (byte) 0);
        level.playSound(null, pos, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.9F, 1.18F + fillRatio * 0.48F);
        level.playSound(null, pos, blockState.getSoundType(level, pos, player).getBreakSound(), SoundSource.BLOCKS, 0.55F, 1.25F);
        return true;
    }

    private static void releaseHeldEntity(PlayerState state) {
        if (state.heldEntity == null) {
            return;
        }
        Entity released = state.heldEntity;
        state.heldEntity = null;
        if (released.isAlive() && !released.isRemoved()) {
            released.fallDistance = 0F;
            Vec3 vel = released.getDeltaMovement();
            released.setDeltaMovement(vel.scale(0.35));
            released.hurtMarked = true;
        }
    }

    private static void clearAll(ServerPlayer player, boolean broadcast) {
        PlayerState removed = STATES.remove(player.getUUID());
        if (removed == null) {
            return;
        }
        releaseHeldEntity(removed);
        removed.aiming = false;
        removed.clearShards();
        removed.terrainDrag = null;
        if (broadcast && player.connection != null) {
            JeanGreyNet.broadcastState(player, snapshot(player, removed));
        }
    }

    private static void pruneIfEmpty(ServerPlayer player, PlayerState state) {
        if (state.isEmpty()) {
            STATES.remove(player.getUUID());
        }
    }

    private static void syncPlayer(ServerPlayer player, PlayerState state) {
        JeanGreyNet.broadcastState(player, snapshot(player, state));
    }

    private static JeanGreyNet.SyncState snapshot(ServerPlayer player, PlayerState state) {
        int heldId = (state.aiming && state.heldEntity != null && state.heldEntity.isAlive())
                ? state.heldEntity.getId()
                : -1;
        int count = state.storedShards.size();
        int[] ids = new int[count];
        for (int i = 0; i < count; i++) {
            ids[i] = Block.getId(state.storedShards.get(i).state);
        }
        return new JeanGreyNet.SyncState(
                player.getUUID(),
                player.getId(),
                player.level().dimension().location(),
                state.aiming,
                state.terrainDrag != null,
                state.swarming,
                heldId,
                ids,
                count > 0 ? state.latestOrigin : BlockPos.ZERO,
                count > 0 ? state.latestSplitTick : 0L,
                count > 0 ? Math.min(count, state.latestBatchCount) : 0,
                state.isAssembling() ? state.assembleStartTick : -1L);
    }
}
