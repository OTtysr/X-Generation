package dev.xgeneration.jeangrey.client;

import dev.xgeneration.XGeneration;
import dev.xgeneration.jeangrey.JeanGrey;
import dev.xgeneration.jeangrey.JeanGreyFlight;
import dev.xgeneration.jeangrey.JeanGreyNet;
import dev.xgeneration.jeangrey.JeanGreyPsychicSkills;
import dev.xgeneration.jeangrey.JeanGreyTelekinesisMath;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.Input;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.MovementInputUpdateEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import org.joml.Vector3f;

/**
 * 琴·葛蕾客户端总控：负责输入捕获、念力状态镜像、飞行弹幕外推、发射动作状态以及动画层注册。
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class JeanGreyClient {
    /** 键为玩家 UUID，值为服务端同步到本客户端的念力状态快照。 */
    private static final Map<UUID, SyncedState> STATES = new ConcurrentHashMap<>();
    /** 键为玩家 UUID，值为服务端同步到本客户端的念力飞行状态快照。 */
    private static final Map<UUID, SyncedFlight> FLIGHT_STATES = new ConcurrentHashMap<>();
    /** 键为弹幕唯一 ID，值为客户端平滑外推中的飞行方块弹幕状态。 */
    private static final Map<Integer, ClientProjectile> PROJECTILES = new ConcurrentHashMap<>();
    /** 键为玩家 UUID，值为当前正在播放的发射推掌或连发动作状态。 */
    private static final Map<UUID, CastAnimState> CAST_ANIMS = new ConcurrentHashMap<>();
    /** 客户端正在播放平滑滑入/下沉过渡动画的地形块列表。 */
    private static final List<ClientTerrainSlide> TERRAIN_SLIDES = new CopyOnWriteArrayList<>();
    /** 键为玩家 UUID，值为形态二体素流轨迹与体素护盾形变过渡状态（同步支持本地与旁观者）。 */
    private static final Map<UUID, VoxelSwarmVisual> VOXEL_SWARMS = new ConcurrentHashMap<>();
    /** 键为目标实体 ID，值为客户端正在展示的「心灵错乱」状态（支持受害者自身与他视角）。 */
    private static final Map<Integer, ClientMindScramble> SCRAMBLED_ENTITIES = new ConcurrentHashMap<>();
    /** 键为重压场 ID，值为客户端同步的「念力重压场」空间区域。 */
    private static final Map<Integer, ClientGravityWell> GRAVITY_WELLS = new ConcurrentHashMap<>();

    static final class ClientMindScramble {
        final ResourceLocation dimension;
        final int targetEntityId;
        final int totalTicks;
        final boolean blockedByHelmet;
        long expireGameTime;

        ClientMindScramble(
                ResourceLocation dimension,
                int targetEntityId,
                int totalTicks,
                boolean blockedByHelmet,
                long expireGameTime) {
            this.dimension = dimension;
            this.targetEntityId = targetEntityId;
            this.totalTicks = Math.max(1, totalTicks);
            this.blockedByHelmet = blockedByHelmet;
            this.expireGameTime = expireGameTime;
        }
    }

    static final class ClientGravityWell {
        final int wellId;
        final ResourceLocation dimension;
        final int ownerEntityId;
        final Vec3 center;
        final double radius;
        final int totalTicks;
        long startGameTime;
        long expireGameTime;

        ClientGravityWell(
                int wellId,
                ResourceLocation dimension,
                int ownerEntityId,
                Vec3 center,
                double radius,
                int totalTicks,
                long startGameTime,
                long expireGameTime) {
            this.wellId = wellId;
            this.dimension = dimension;
            this.ownerEntityId = ownerEntityId;
            this.center = center;
            this.radius = radius;
            this.totalTicks = Math.max(1, totalTicks);
            this.startGameTime = startGameTime;
            this.expireGameTime = expireGameTime;
        }
    }

    private static boolean localAiming;
    private static boolean localSwarming;
    private static boolean attackLatched;
    private static boolean terrainDragActive;
    private static int terrainOverPullTicks;
    private static long terrainShatterLockUntil = -1L;
    private static boolean terrainSettling;
    private static BlockPos terrainAnchorPos;
    private static Direction terrainHitFace;
    private static Direction terrainStartFacing;
    private static Vec3 terrainDragBaseCenter;
    private static Vec3 terrainDragRightVec;
    private static Vec3 terrainDragUpVec;
    private static double terrainDragDistance;
    private static Direction.Axis terrainDragAxis;
    private static int terrainSentStep;
    private static double terrainTargetContinuous;
    private static double terrainPrevContinuous;
    private static double terrainCurrContinuous;
    private static long terrainLastStepTick = -1L;
    private static BlockPos hoveredBlockPos;
    private static int hoveredEntityId = -1;
    private static ClientLevel trackedLevel;

    private JeanGreyClient() {}

    /**
     * MOD 总线客户端初始化入口，用于注册玩家手臂与上半身念力动画工厂。
     */
    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        private Setup() {}

        /**
         * 在客户端初始化阶段注册琴·葛蕾念力姿态与发射动作轨道。
         */
        @SubscribeEvent
        public static void onClientSetup(FMLClientSetupEvent event) {
            JeanGreyPose.register();
        }
    }

    /**
     * 单个琴·葛蕾玩家在客户端维护的只读同步状态（支持最多 64 块多材质碎片储存与拼接聚合态）。
     */
    public record SyncedState(
            UUID playerId,
            int entityId,
            ResourceLocation dimension,
            boolean aiming,
            boolean terrainDragging,
            boolean swarming,
            int heldEntityId,
            BlockState[] shardStates,
            BlockPos originPos,
            long splitGameTime,
            long serverSplitTick,
            int latestBatchCount,
            long assembleGameTime,
            long serverAssembleTick) {
        /**
         * 判断当前是否仍持有至少一块储存的悬浮碎片。
         */
        public boolean hasShards() {
            return shardStates != null && shardStates.length > 0;
        }

        /**
         * 返回当前储存的悬浮碎片数量（0 至 64）。
         */
        public int remainingShards() {
            return shardStates == null ? 0 : shardStates.length;
        }

        /**
         * 判断当前是否处于右键+左键拼接聚合动画阶段。
         */
        public boolean isAssembling() {
            return assembleGameTime >= 0L && hasShards();
        }
    }

    /**
     * 客户端平滑插值渲染的一枚高速飞行念力方块弹幕（支持单块与 2..64 块拼接组合体）。
     */
    static final class ClientProjectile {
        final int id;
        final ResourceLocation dimension;
        final int shardSlot;
        final BlockState[] blockStates;
        Vec3 prevPos;
        Vec3 pos;
        Vec3 vel;
        int age;

        ClientProjectile(int id, ResourceLocation dimension, int shardSlot, BlockState[] blockStates, Vec3 pos, Vec3 vel) {
            this.id = id;
            this.dimension = dimension;
            this.shardSlot = shardSlot;
            this.blockStates = blockStates;
            this.prevPos = pos;
            this.pos = pos;
            this.vel = vel;
        }

        boolean isAssembled() {
            return blockStates.length >= 2;
        }
    }

    /**
     * 单个玩家的发射或抓取动作播放状态。
     *
     * @param kind 动作类型（见 {@link JeanGreyNet} 动作常量）
     * @param startGameTime 客户端本地开始播放该动作的游戏刻
     * @param shotCount 连发动作本次对应的实际弹药数（1 至 4），非连发动作固定为 1
     */
    record CastAnimState(byte kind, long startGameTime, int shotCount) {}

    /**
     * 客户端正在平滑滑移/下沉的一枚地形过渡块。
     */
    static final class ClientTerrainSlide {
        final ResourceLocation dimension;
        final BlockPos fromPos;
        final Direction moveDir;
        final BlockState blockState;
        final long startGameTime;
        final int delayTicks;

        ClientTerrainSlide(
                ResourceLocation dimension,
                BlockPos fromPos,
                Direction moveDir,
                BlockState blockState,
                long startGameTime,
                int delayTicks) {
            this.dimension = dimension;
            this.fromPos = fromPos;
            this.moveDir = moveDir;
            this.blockState = blockState;
            this.startGameTime = startGameTime;
            this.delayTicks = delayTicks;
        }
    }

    /**
     * 当前帧插值后的本地地形拖动连续视觉快照（供渲染器逐帧绘制丝滑拉出方块与跟随描边）。
     *
     * @param anchor 初始锚点方块坐标
     * @param axis 锁定的三维主轴
     * @param committedStep 服务端已提交的整数档位
     * @param continuousOffset 经弹簧插值后的连续浮点偏移（格）
     */
    record TerrainDragVisual(BlockPos anchor, Direction.Axis axis, int committedStep, double continuousOffset) {}

    /**
     * 单个琴·葛蕾玩家右键持弹分解出的体素洪流客户端平滑轨迹状态（16 节点拖尾链 + 0..1 渐变形变）。
     */
    static final class VoxelSwarmVisual {
        static final int TRAIL_NODES = 22;
        final ResourceLocation dimension;
        final Vec3[] prevTrail = new Vec3[TRAIL_NODES];
        final Vec3[] currTrail = new Vec3[TRAIL_NODES];
        int trailLen;
        float prevMorph;
        float currMorph;
        float prevShieldMorph;
        float currShieldMorph;
        boolean active;
        boolean shieldActive;

        VoxelSwarmVisual(ResourceLocation dimension) {
            this.dimension = dimension;
        }

        float interpolatedMorph(float partialTick) {
            return prevMorph + (currMorph - prevMorph) * partialTick;
        }

        float interpolatedShieldMorph(float partialTick) {
            return prevShieldMorph + (currShieldMorph - prevShieldMorph) * partialTick;
        }

        /** 按归一化拖尾进度 {@code u ∈ [0, 1]}（0=最前端，1=尾端）插值采样平滑拖尾世界坐标。 */
        Vec3 sampleTrail(float u, float partialTick) {
            if (trailLen <= 0) {
                return Vec3.ZERO;
            }
            if (trailLen == 1) {
                return prevTrail[0].lerp(currTrail[0], partialTick);
            }
            float f = Math.max(0.0F, Math.min(1.0F, u)) * (trailLen - 1);
            int i0 = Math.min(trailLen - 2, (int) Math.floor(f));
            float local = f - i0;
            Vec3 p0 = prevTrail[i0].lerp(currTrail[i0], partialTick);
            Vec3 p1 = prevTrail[i0 + 1].lerp(currTrail[i0 + 1], partialTick);
            return p0.lerp(p1, local);
        }

        /** 采样归一化位置 {@code u} 处的拖尾前进切向单位向量。 */
        Vec3 sampleTangent(float u, float partialTick) {
            if (trailLen < 2) {
                return new Vec3(0.0, 0.0, 1.0);
            }
            float f = Math.max(0.0F, Math.min(1.0F, u)) * (trailLen - 1);
            int i0 = Math.min(trailLen - 2, (int) Math.floor(f));
            Vec3 p0 = prevTrail[i0].lerp(currTrail[i0], partialTick);
            Vec3 p1 = prevTrail[i0 + 1].lerp(currTrail[i0 + 1], partialTick);
            Vec3 d = p0.subtract(p1);
            return d.lengthSqr() > 1.0E-6 ? d.normalize() : new Vec3(0.0, 0.0, 1.0);
        }
    }

    /**
     * 单个琴·葛蕾玩家在客户端维护的只读飞行同步状态。
     *
     * @param playerId 玩家 UUID
     * @param entityId 玩家实体 ID
     * @param dimension 所属维度标识
     * @param flying 当前是否处于离地念力飞行状态
     */
    public record SyncedFlight(
            UUID playerId,
            int entityId,
            ResourceLocation dimension,
            boolean flying) {}

    /**
     * 接收服务端广播的念力飞行状态快照并更新客户端缓存。
     *
     * @param msg 服务端飞行同步消息
     */
    public static void receiveFlight(JeanGreyNet.FlightSync msg) {
        if (msg == null || msg.playerId() == null) {
            return;
        }
        if (!msg.flying()) {
            FLIGHT_STATES.remove(msg.playerId());
            return;
        }
        FLIGHT_STATES.put(
                msg.playerId(),
                new SyncedFlight(msg.playerId(), msg.entityId(), msg.dimension(), true));
    }

    /**
     * 判断指定玩家当前是否处于活跃的琴·葛蕾念力飞行状态（本地实时判定 + 联机远端同步）。
     *
     * @param player 目标玩家
     * @return 正在念力飞行时返回 {@code true}
     */
    public static boolean isFlying(Player player) {
        if (player == null || !player.isAlive() || player.isRemoved() || player.isSpectator() || player.onGround()) {
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        if (player == mc.player) {
            return JeanGreyFlight.isFlying(player);
        }
        SyncedFlight synced = FLIGHT_STATES.get(player.getUUID());
        return synced != null
                && synced.flying()
                && player.level() != null
                && player.level().dimension().location().equals(synced.dimension());
    }

    /**
     * 接收服务端广播的念力状态快照并更新客户端缓存。
     *
     * @param msg 服务端同步消息
     */
    public static void receiveSync(JeanGreyNet.SyncState msg) {
        if (msg == null || msg.playerId() == null) {
            return;
        }
        int[] rawIds = msg.shardStateIds();
        List<BlockState> resolvedStates = new java.util.ArrayList<>(rawIds == null ? 0 : rawIds.length);
        if (rawIds != null) {
            for (int id : rawIds) {
                BlockState st = Block.BLOCK_STATE_REGISTRY.byId(id);
                if (st != null && !st.isAir()) {
                    resolvedStates.add(st);
                }
            }
        }
        BlockState[] shardArray = resolvedStates.toArray(new BlockState[0]);
        if (!msg.aiming() && !msg.terrainDragging() && !msg.swarming() && msg.heldEntityId() < 0 && shardArray.length == 0) {
            STATES.remove(msg.playerId());
            return;
        }
        SyncedState previous = STATES.get(msg.playerId());
        long clientSplitTick = msg.latestSplitTick();
        long clientAssembleTick = -1L;
        Minecraft mc = Minecraft.getInstance();
        if (shardArray.length > 0 && mc.level != null) {
            long localNow = mc.level.getGameTime();
            boolean sameBatch = previous != null
                    && previous.hasShards()
                    && previous.originPos().equals(msg.latestOrigin())
                    && previous.serverSplitTick() == msg.latestSplitTick();
            if (sameBatch) {
                clientSplitTick = previous.splitGameTime();
            } else if (localNow - msg.latestSplitTick() > 15L) {
                clientSplitTick = localNow - 100L;
            } else {
                clientSplitTick = localNow;
            }

            if (msg.assembleStartTick() >= 0L) {
                boolean sameAssemble = previous != null
                        && previous.isAssembling()
                        && previous.serverAssembleTick() == msg.assembleStartTick();
                clientAssembleTick = sameAssemble ? previous.assembleGameTime() : localNow;
            }
        }
        STATES.put(
                msg.playerId(),
                new SyncedState(
                        msg.playerId(),
                        msg.entityId(),
                        msg.dimension(),
                        msg.aiming(),
                        msg.terrainDragging(),
                        msg.swarming(),
                        msg.heldEntityId(),
                        shardArray,
                        msg.latestOrigin(),
                        clientSplitTick,
                        msg.latestSplitTick(),
                        Math.min(shardArray.length, Math.max(0, msg.latestBatchCount())),
                        clientAssembleTick,
                        msg.assembleStartTick()));
    }

    /**
     * 接收服务端的一次性分裂、消散或撞击特效消息。
     *
     * @param fx 特效数据包
     */
    public static void receiveBurst(JeanGreyNet.BurstFx fx) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || fx == null || !mc.level.dimension().location().equals(fx.dimension())) {
            return;
        }
        JeanGreyTelekinesisRenderer.spawnBurst(mc.level, fx);
    }

    /**
     * 接收服务端同步的方块飞行弹幕起止消息。
     *
     * @param msg 弹幕同步消息
     */
    public static void receiveProjectile(JeanGreyNet.ProjectileSync msg) {
        if (msg == null) {
            return;
        }
        if (msg.ended()) {
            PROJECTILES.remove(msg.projectileId());
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || !mc.level.dimension().location().equals(msg.dimension())) {
            return;
        }
        int[] rawIds = msg.blockStateIds();
        List<BlockState> states = new java.util.ArrayList<>(rawIds == null ? 0 : rawIds.length);
        if (rawIds != null) {
            for (int id : rawIds) {
                BlockState st = Block.BLOCK_STATE_REGISTRY.byId(id);
                if (st != null && !st.isAir()) {
                    states.add(st);
                }
            }
        }
        if (states.isEmpty()) {
            return;
        }
        PROJECTILES.put(
                msg.projectileId(),
                new ClientProjectile(
                        msg.projectileId(),
                        msg.dimension(),
                        msg.shardSlot(),
                        states.toArray(new BlockState[0]),
                        new Vec3(msg.x(), msg.y(), msg.z()),
                        new Vec3(msg.vx(), msg.vy(), msg.vz())));
    }

    /**
     * 接收服务端广播的发射推掌、分裂抓取或 4 连发动作事件。
     *
     * @param action 动作消息
     */
    public static void receiveCastAction(JeanGreyNet.CastAction action) {
        Minecraft mc = Minecraft.getInstance();
        if (action == null || action.playerId() == null || mc.level == null
                || !mc.level.dimension().location().equals(action.dimension())) {
            return;
        }
        int shots = 1;
        if (action.kind() == JeanGreyNet.CAST_BARRAGE) {
            SyncedState synced = STATES.get(action.playerId());
            int remaining = synced != null ? synced.remainingShards() : 0;
            shots = remaining > 0 ? Math.min(JeanGrey.SPLIT_SHARD_COUNT, remaining) : JeanGrey.SPLIT_SHARD_COUNT;
        }
        CAST_ANIMS.put(action.playerId(), new CastAnimState(action.kind(), mc.level.getGameTime(), shots));
    }

    /**
     * 接收服务端广播的地形平滑滑移/下沉视觉过渡包。
     *
     * @param fx 地形滑移过渡数据
     */
    public static void receiveTerrainSlide(JeanGreyNet.TerrainSlideFx fx) {
        Minecraft mc = Minecraft.getInstance();
        if (fx == null || mc.level == null || !mc.level.dimension().location().equals(fx.dimension())) {
            return;
        }
        BlockState state = Block.BLOCK_STATE_REGISTRY.byId(fx.blockStateId());
        if (state == null || state.isAir()) {
            return;
        }
        Direction dir = Direction.from3DDataValue(fx.dirOrdinal());
        TERRAIN_SLIDES.add(new ClientTerrainSlide(
                fx.dimension(),
                fx.fromPos().immutable(),
                dir,
                state,
                mc.level.getGameTime(),
                Math.max(0, fx.delayTicks())));
    }

    /**
     * 返回当前正在播放平滑滑移/下沉动画的地形块集合。
     *
     * @return 只读地形滑移集合
     */
    static Collection<ClientTerrainSlide> activeTerrainSlides() {
        return Collections.unmodifiableList(TERRAIN_SLIDES);
    }

    /**
     * 返回当前帧插值后的本地地形拖动连续视觉状态；未处于拖动或回弹收尾时返回 {@code null}。
     *
     * @param partialTick 帧插值进度
     * @return 连续视觉状态或 {@code null}
     */
    static TerrainDragVisual terrainDragVisual(float partialTick) {
        if ((!terrainDragActive && !terrainSettling) || terrainAnchorPos == null || terrainDragAxis == null) {
            return null;
        }
        double pt = Math.max(0.0, Math.min(1.0, partialTick));
        double interpolated = terrainPrevContinuous + (terrainCurrContinuous - terrainPrevContinuous) * pt;
        return new TerrainDragVisual(terrainAnchorPos, terrainDragAxis, terrainSentStep, interpolated);
    }

    /**
     * 返回用于第一人称右手微幅跟手的平滑拖动归一化分量（-1 至 +1）。
     *
     * @param partialTick 帧插值进度
     * @return 归一化平滑手势分量
     */
    static float terrainHandOffset(float partialTick) {
        TerrainDragVisual visual = terrainDragVisual(partialTick);
        if (visual == null) {
            return 0.0F;
        }
        double frac = visual.continuousOffset() / JeanGrey.TERRAIN_PULL_MAX_HEIGHT;
        return (float) Math.max(-1.0, Math.min(1.0, frac));
    }

    /**
     * 返回当前所有存在活跃念力状态的客户端快照集合（供渲染器遍历）。
     *
     * @return 只读状态集合
     */
    static Collection<SyncedState> activeStates() {
        return Collections.unmodifiableCollection(STATES.values());
    }

    /**
     * 返回当前所有正在飞行中的念力方块弹幕集合（供渲染器遍历）。
     *
     * @return 只读弹幕集合
     */
    static Collection<ClientProjectile> activeProjectiles() {
        return Collections.unmodifiableCollection(PROJECTILES.values());
    }

    /**
     * 查询指定玩家的右键体素洪流渲染轨迹状态；无活跃或回收中体素流时返回 {@code null}。
     */
    static VoxelSwarmVisual voxelSwarm(UUID playerId) {
        return playerId == null ? null : VOXEL_SWARMS.get(playerId);
    }

    /**
     * 查询指定玩家当前活跃的发射动作状态。
     *
     * @param player 目标玩家
     * @return 动作状态，无活跃动作时返回 {@code null}
     */
    static CastAnimState castAnim(Player player) {
        return player == null ? null : CAST_ANIMS.get(player.getUUID());
    }

    /**
     * 判断指定玩家当前是否处于右键念力指向状态。
     *
     * @param player 目标玩家
     * @return 正在按住右键指向准星时返回 {@code true}
     */
    public static boolean isAiming(Player player) {
        if (player == null) {
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        if (player == mc.player) {
            return localAiming || localSwarming;
        }
        SyncedState synced = STATES.get(player.getUUID());
        return synced != null && (synced.aiming() || synced.swarming()) && matchesDimension(player, synced);
    }

    /**
     * 判断指定玩家当前是否正在念力控制某个实体。
     *
     * @param player 目标玩家
     * @return 存在有效受控实体时返回 {@code true}
     */
    public static boolean isHoldingEntity(Player player) {
        if (player == null) {
            return false;
        }
        SyncedState synced = STATES.get(player.getUUID());
        return synced != null && synced.aiming() && synced.heldEntityId() >= 0 && matchesDimension(player, synced);
    }

    /**
     * 解析指定玩家当前正被念力控制的客户端实体实例（用于实时距离推拉与跟随动作反馈）。
     *
     * @param player 施放念力的玩家
     * @return 受控实体；无有效受控实体时返回 {@code null}
     */
    static Entity heldEntity(Player player) {
        if (player == null || player.level() == null) {
            return null;
        }
        SyncedState synced = STATES.get(player.getUUID());
        if (synced == null || !synced.aiming() || synced.heldEntityId() < 0 || !matchesDimension(player, synced)) {
            return null;
        }
        Entity entity = player.level().getEntity(synced.heldEntityId());
        return (entity != null && entity.isAlive() && !entity.isRemoved()) ? entity : null;
    }

    /**
     * 判断指定玩家当前是否正在空手左键拖动提拉地形。
     *
     * @param player 目标玩家
     * @return 正在拖动提拉地形时返回 {@code true}
     */
    public static boolean isTerrainDragging(Player player) {
        if (player == null) {
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        if (player == mc.player) {
            return terrainDragActive;
        }
        SyncedState synced = STATES.get(player.getUUID());
        return synced != null && synced.terrainDragging() && matchesDimension(player, synced);
    }

    /**
     * 判断指定实体当前是否应渲染琴·葛蕾念力青色发光轮廓描边（包含正被念力控制的实体与本地准星常驻指向的合法实体）。
     *
     * @param entity 待检测实体
     * @return 应渲染青色发光描边时返回 {@code true}
     */
    public static boolean shouldOutlineEntity(Entity entity) {
        if (isTelekineticallyHeldEntity(entity)) {
            return true;
        }
        if (entity == null || !entity.isAlive() || entity.level() == null || !entity.level().isClientSide()) {
            return false;
        }
        return hoveredEntityId >= 0 && entity.getId() == hoveredEntityId;
    }

    /**
     * 判断指定实体当前是否正被任意琴·葛蕾玩家念力控制（用于渲染贴合生物模型的青色发光描边）。
     *
     * @param entity 待检测实体
     * @return 正在被念力控制时返回 {@code true}
     */
    public static boolean isTelekineticallyHeldEntity(Entity entity) {
        if (entity == null || !entity.isAlive() || entity.level() == null || !entity.level().isClientSide()) {
            return false;
        }
        int id = entity.getId();
        ResourceLocation dim = entity.level().dimension().location();
        for (SyncedState synced : STATES.values()) {
            if (synced.aiming() && synced.heldEntityId() == id && dim.equals(synced.dimension())) {
                return true;
            }
        }
        return false;
    }

    /**
     * 判断指定玩家右手上方是否悬浮着形态一的实体方块弹药（形态二体素块环绕周身，不抬起右手待机）。
     */
    public static boolean hasHandFloatingShards(Player player) {
        return hasFloatingShards(player) && !JeanGrey.isVoxelMode(player);
    }

    /**
     * 判断指定玩家当前是否储存有任意数量的碎片/体素块。
     */
    public static boolean hasFloatingShards(Player player) {
        return remainingShardCount(player) > 0;
    }

    /**
     * 查询指定玩家当前储存的念力方块碎片数量（0 至 64）。
     */
    public static int remainingShardCount(Player player) {
        if (player == null) {
            return 0;
        }
        SyncedState synced = STATES.get(player.getUUID());
        return (synced != null && matchesDimension(player, synced)) ? synced.remainingShards() : 0;
    }

    /**
     * 查询指定玩家是否正处于右键+左键拼接聚合阶段。
     */
    public static boolean isAssembling(Player player) {
        if (player == null) {
            return false;
        }
        SyncedState synced = STATES.get(player.getUUID());
        return synced != null && matchesDimension(player, synced) && synced.isAssembling();
    }

    /**
     * 返回本地玩家当前应绘制青色发光描边的合法方块坐标（常驻生效，不限于按住右键）。
     *
     * @param mc 客户端实例
     * @return 需要高亮描边的方块坐标；无目标时返回 {@code null}
     */
    static BlockPos findHighlightedBlock(Minecraft mc) {
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        if (player == null || level == null || !JeanGrey.canUseTelekinesis(player)) {
            return null;
        }
        if (isHoldingEntity(player)) {
            return null;
        }
        if (terrainDragActive && terrainAnchorPos != null) {
            // 锁定轴向后由渲染器绘制逐帧平滑滑动的青色描边，避免与静态网格描边重叠闪烁。
            if (terrainDragAxis != null) {
                return null;
            }
            if (level.hasChunkAt(terrainAnchorPos) && JeanGrey.isTelekineticBlock(level, terrainAnchorPos, level.getBlockState(terrainAnchorPos))) {
                return terrainAnchorPos;
            }
        }
        return hoveredBlockPos;
    }

    /**
     * 每渲染帧起始刷新一次本地准星常驻高亮目标（实体优先于方块），避免在每个实体渲染回调中重复射线检测。
     */
    @SubscribeEvent
    public static void onRenderTick(TickEvent.RenderTickEvent event) {
        if (event.phase != TickEvent.Phase.START) {
            return;
        }
        refreshHoveredTarget(Minecraft.getInstance());
    }

    private static void refreshHoveredTarget(Minecraft mc) {
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        if (player == null || level == null || !JeanGrey.canUseTelekinesis(player)) {
            hoveredEntityId = -1;
            hoveredBlockPos = null;
            return;
        }
        if (isHoldingEntity(player)) {
            hoveredEntityId = -1;
            hoveredBlockPos = null;
            return;
        }
        if (terrainDragActive) {
            hoveredEntityId = -1;
            hoveredBlockPos = null;
            return;
        }
        EntityHitResult entityHit = JeanGrey.raycastEntity(player, JeanGrey.TELEKINESIS_REACH);
        if (entityHit != null) {
            hoveredEntityId = entityHit.getEntity().getId();
            hoveredBlockPos = null;
            return;
        }
        hoveredEntityId = -1;
        BlockHitResult blockHit = JeanGrey.raycastBlock(player, JeanGrey.TELEKINESIS_REACH);
        if (blockHit != null) {
            BlockPos pos = blockHit.getBlockPos();
            if (JeanGrey.isTelekineticBlock(level, pos, level.getBlockState(pos))) {
                hoveredBlockPos = pos.immutable();
                return;
            }
        }
        hoveredBlockPos = null;
    }

    /**
     * 拦截琴·葛蕾空手右键交互以及持弹药/引导期间的左键挖掘或普攻输入。
     */
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onInteraction(InputEvent.InteractionKeyMappingTriggered event) {
        if (event.isCanceled()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null || mc.screen != null
                || (!mc.isWindowActive() && mc.options.pauseOnLostFocus) || mc.isPaused()) {
            return;
        }
        if (!JeanGrey.canUseTelekinesis(player)) {
            return;
        }

        boolean voxelMode = JeanGrey.isVoxelMode(player);
        boolean hasShards = hasFloatingShards(player);

        if (event.isUseItem()) {
            if (!localAiming && !localSwarming && !terrainDragActive && aimingAtCloseInteractiveBlock(mc)) {
                return;
            }
            if (voxelMode) {
                // 形态二：有体素块时按住右键展开正面不透明体素护盾（不再触发旧版右键+左键发射）；
                // 无体素块时右键用于实体念力控制。
                if (terrainDragActive) {
                    endLocalTerrainDrag(true);
                }
                event.setCanceled(true);
                event.setSwingHand(false);
                if (hasShards && localSwarming) {
                    localSwarming = false;
                    JeanGreyNet.sendSwarmState(false);
                }
                if (!localAiming) {
                    localAiming = true;
                    JeanGreyNet.sendAimState(true);
                }
                return;
            }

            // 形态一：右键引导指向（先结束可能存在的左键地形提拉）。
            if (terrainDragActive) {
                endLocalTerrainDrag(true);
            }
            event.setCanceled(true);
            event.setSwingHand(false);
            if (!localAiming) {
                localAiming = true;
                JeanGreyNet.sendAimState(true);
            }
            return;
        }

        if (event.isAttack()) {
            if (voxelMode) {
                if (hasShards) {
                    // 形态二：持有体素块时，按住左键直接进入不透明纯体素拖尾洪流。
                    event.setCanceled(true);
                    event.setSwingHand(false);
                    if (!localSwarming) {
                        localSwarming = true;
                        JeanGreyNet.sendSwarmState(true);
                    }
                    return;
                }
                if (localAiming) {
                    event.setCanceled(true);
                    event.setSwingHand(false);
                    if (!attackLatched) {
                        attackLatched = true;
                        JeanGreyNet.sendPrimaryAction();
                    }
                    return;
                }
                // 形态二无体素块时：按住左键提拉地形，拉至 4 格上限继续提拉直接震碎并无缝进入体素洪流！
                if (!isHoldingEntity(player)) {
                    if (terrainDragActive) {
                        event.setCanceled(true);
                        event.setSwingHand(false);
                        return;
                    }
                    if (mc.level.getGameTime() < terrainShatterLockUntil) {
                        event.setCanceled(true);
                        event.setSwingHand(false);
                        return;
                    }
                    if (tryStartLocalTerrainDrag(mc, player)) {
                        event.setCanceled(true);
                        event.setSwingHand(false);
                    }
                }
                return;
            }

            // 形态一：按住右键期间或右手正悬浮着方块弹药时，左键由念力系统处理。
            if (localAiming || hasShards) {
                event.setCanceled(true);
                event.setSwingHand(false);
                if (!attackLatched) {
                    attackLatched = true;
                    JeanGreyNet.sendPrimaryAction();
                }
                return;
            }

            // 形态一：空手、未按住右键、无漂浮方块且未抓控实体时，左键对着合法方块进入地形提拉拖动。
            if (!isHoldingEntity(player)) {
                if (terrainDragActive) {
                    event.setCanceled(true);
                    event.setSwingHand(false);
                    return;
                }
                if (tryStartLocalTerrainDrag(mc, player)) {
                    event.setCanceled(true);
                    event.setSwingHand(false);
                }
            }
        }
    }

    /**
     * 在按住右键念力控制实体期间，使用鼠标滚轮平滑拉近或推远目标实体。
     */
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onScroll(InputEvent.MouseScrollingEvent event) {
        if (event.isCanceled() || event.getScrollDelta() == 0.0) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null || mc.screen != null
                || (!mc.isWindowActive() && mc.options.pauseOnLostFocus)) {
            return;
        }
        if (!localAiming || !isHoldingEntity(player)) {
            return;
        }
        event.setCanceled(true);
        int delta = event.getScrollDelta() > 0.0 ? 1 : -1;
        JeanGreyPose.onLocalDistanceNudge(player, delta);
        JeanGreyNet.sendAdjustDistance(delta);
    }

    /**
     * 每客户端刻同步按住右键状态、兜底左键触发、推进弹幕预测位置并清理过期状态。
     */
    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        LocalPlayer player = mc.player;
        if (level != trackedLevel) {
            trackedLevel = level;
            reset();
        }
        if (level == null || player == null || mc.getConnection() == null) {
            return;
        }

        if (!mc.options.keyAttack.isDown()) {
            attackLatched = false;
        }

        boolean inGame = mc.screen == null
                && (mc.isWindowActive() || !mc.options.pauseOnLostFocus)
                && !mc.isPaused();
        boolean canTelekinesis = JeanGrey.canUseTelekinesis(player);
        boolean voxelMode = canTelekinesis && JeanGrey.isVoxelMode(player);
        boolean hasShards = hasFloatingShards(player);
        if (hasShards) {
            terrainShatterLockUntil = -1L;
        }

        // 形态二持有体素块时按住右键进入「体素护盾」态（localAiming = true，不触发旧版右键+左键发射）。
        boolean wantAiming = inGame
                && mc.options.keyUse.isDown()
                && canTelekinesis
                && (localAiming || !aimingAtCloseInteractiveBlock(mc));
        if (wantAiming != localAiming) {
            localAiming = wantAiming;
            if (localAiming && terrainDragActive) {
                endLocalTerrainDrag(true);
            }
            if (!localAiming) {
                attackLatched = false;
            }
            JeanGreyNet.sendAimState(localAiming);
        }

        // 形态二：按住左键持续体素洪流（若同时按住右键护盾则护盾优先）；超拉震碎后的 1 刻同步窗口内保持 localSwarming。
        boolean awaitingShatter = level.getGameTime() < terrainShatterLockUntil && mc.options.keyAttack.isDown();
        boolean wantSwarming = inGame
                && voxelMode
                && (hasShards || awaitingShatter)
                && !localAiming
                && !isAssembling(player)
                && !isHoldingEntity(player)
                && !terrainDragActive
                && mc.options.keyAttack.isDown();
        if (wantSwarming != localSwarming) {
            localSwarming = wantSwarming;
            JeanGreyNet.sendSwarmState(localSwarming);
        }

        // 形态一：在右键引导或持有悬浮方块期间检测左键上升沿；形态二：仅在无体素且控物瞄准时允许左键发射实体。
        boolean primaryKeyContext = voxelMode ? (localAiming && !hasShards) : (localAiming || hasShards);
        if (inGame && canTelekinesis && primaryKeyContext
                && mc.options.keyAttack.isDown() && !attackLatched) {
            attackLatched = true;
            JeanGreyNet.sendPrimaryAction();
        }

        tickLocalTerrainDrag(mc, level, player, inGame, canTelekinesis);
        refreshHoveredTarget(mc);

        ResourceLocation currentDim = level.dimension().location();
        STATES.entrySet().removeIf(entry -> {
            SyncedState synced = entry.getValue();
            if (!currentDim.equals(synced.dimension())) {
                return true;
            }
            Entity resolved = level.getEntity(synced.entityId());
            return resolved != null && (!(resolved instanceof Player) || !resolved.getUUID().equals(synced.playerId()));
        });
        FLIGHT_STATES.entrySet().removeIf(entry -> {
            SyncedFlight synced = entry.getValue();
            if (!currentDim.equals(synced.dimension())) {
                return true;
            }
            Entity resolved = level.getEntity(synced.entityId());
            return resolved != null && (!(resolved instanceof Player) || !resolved.getUUID().equals(synced.playerId()));
        });

        long now = level.getGameTime();
        CAST_ANIMS.entrySet().removeIf(entry -> {
            CastAnimState anim = entry.getValue();
            long maxAge = switch (anim.kind()) {
                case JeanGreyNet.CAST_BARRAGE -> anim.shotCount() * 3L + 8L;
                case JeanGreyNet.CAST_SPLIT_GRAB -> 14L;
                case JeanGreyNet.CAST_ENTITY_THROW -> 16L;
                default -> 12L;
            };
            return now < anim.startGameTime() || now - anim.startGameTime() > maxAge;
        });

        tickClientProjectiles(level, currentDim);
        tickClientVoxelSwarms(mc, level, currentDim);
        TERRAIN_SLIDES.removeIf(slide -> !currentDim.equals(slide.dimension)
                || now < slide.startGameTime
                || now - slide.startGameTime > slide.delayTicks + 8L);
        SCRAMBLED_ENTITIES.values().removeIf(s -> !currentDim.equals(s.dimension) || now >= s.expireGameTime);
        GRAVITY_WELLS.values().removeIf(w -> !currentDim.equals(w.dimension) || now >= w.expireGameTime);
    }

    /** 接收服务端广播的「心灵错乱」状态同步。 */
    public static void receiveMindScramble(JeanGreyNet.MindScrambleSync sync) {
        if (sync == null) {
            return;
        }
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null || !level.dimension().location().equals(sync.dimension())) {
            SCRAMBLED_ENTITIES.remove(sync.targetEntityId());
            return;
        }
        if (sync.remainingTicks() <= 0) {
            SCRAMBLED_ENTITIES.remove(sync.targetEntityId());
            return;
        }
        long expire = level.getGameTime() + sync.remainingTicks();
        SCRAMBLED_ENTITIES.put(
                sync.targetEntityId(),
                new ClientMindScramble(
                        sync.dimension(),
                        sync.targetEntityId(),
                        sync.totalTicks(),
                        sync.blockedByHelmet(),
                        expire));
    }

    /** 接收服务端广播的「念力重压场」状态同步。 */
    public static void receiveGravityWell(JeanGreyNet.GravityWellSync sync) {
        if (sync == null) {
            return;
        }
        if (sync.removed() || sync.remainingTicks() <= 0) {
            GRAVITY_WELLS.remove(sync.wellId());
            return;
        }
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null || !level.dimension().location().equals(sync.dimension())) {
            return;
        }
        long now = level.getGameTime();
        long expire = now + sync.remainingTicks();
        ClientGravityWell existing = GRAVITY_WELLS.get(sync.wellId());
        long start = existing != null
                ? existing.startGameTime
                : now - Math.max(0, sync.totalTicks() - sync.remainingTicks());
        GRAVITY_WELLS.put(
                sync.wellId(),
                new ClientGravityWell(
                        sync.wellId(),
                        sync.dimension(),
                        sync.ownerEntityId(),
                        new Vec3(sync.x(), sync.y(), sync.z()),
                        sync.radius(),
                        sync.totalTicks(),
                        start,
                        expire));
    }

    static Collection<ClientMindScramble> activeMindScrambles() {
        return Collections.unmodifiableCollection(SCRAMBLED_ENTITIES.values());
    }

    static Collection<ClientGravityWell> activeGravityWells() {
        return Collections.unmodifiableCollection(GRAVITY_WELLS.values());
    }

    /**
     * 客户端查询：判断指定玩家当前是否位于敌方「念力重压场」内（用于飞翼起飞抑制与本地防跳抖动）。
     */
    public static boolean isGravitySuppressed(Player player) {
        if (player == null || player.isCreative() || player.isSpectator() || GRAVITY_WELLS.isEmpty()) {
            return false;
        }
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) {
            return false;
        }
        ResourceLocation dim = level.dimension().location();
        long now = level.getGameTime();
        for (ClientGravityWell well : GRAVITY_WELLS.values()) {
            if (now >= well.expireGameTime || !dim.equals(well.dimension)) {
                continue;
            }
            if (well.ownerEntityId == player.getId()) {
                continue;
            }
            Entity owner = level.getEntity(well.ownerEntityId);
            if (owner != null && (owner.isAlliedTo(player) || player.isAlliedTo(owner))) {
                continue;
            }
            if (JeanGreyTelekinesisMath.isInsideGravityWell(
                    well.center,
                    player.position(),
                    well.radius,
                    JeanGreyPsychicSkills.GRAVITY_WELL_MIN_Y_OFFSET,
                    JeanGreyPsychicSkills.GRAVITY_WELL_MAX_Y_OFFSET)) {
                return true;
            }
        }
        return false;
    }

    private static float localMindScrambleIntensity(float partialTick) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        if (player == null || level == null) {
            return 0.0F;
        }
        ClientMindScramble state = SCRAMBLED_ENTITIES.get(player.getId());
        if (state == null || state.blockedByHelmet || !level.dimension().location().equals(state.dimension)) {
            return 0.0F;
        }
        double rem = state.expireGameTime - (level.getGameTime() + partialTick);
        if (rem <= 0.0) {
            return 0.0F;
        }
        double elapsed = Math.max(0.0, state.totalTicks - rem);
        float fadeIn = Mth.clamp((float) (elapsed / 6.0), 0.0F, 1.0F);
        float fadeOut = Mth.clamp((float) (rem / 10.0), 0.0F, 1.0F);
        return Math.min(fadeIn, fadeOut);
    }

    /**
     * 受害者客户端在「心灵错乱」期间反转 WASD 移动方向；在敌方「念力重压场」内抑制起跳抖动。
     */
    @SubscribeEvent(priority = EventPriority.LOW)
    public static void onMovementInput(MovementInputUpdateEvent event) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || event.getEntity() != player) {
            return;
        }
        Input input = event.getInput();
        if (localMindScrambleIntensity(0.0F) > 0.01F) {
            input.forwardImpulse = -input.forwardImpulse;
            input.leftImpulse = -input.leftImpulse;
            boolean up = input.up;
            input.up = input.down;
            input.down = up;
            boolean left = input.left;
            input.left = input.right;
            input.right = left;
        }
        if (isGravitySuppressed(player)) {
            input.jumping = false;
        }
    }

    /**
     * 受害者客户端在「心灵错乱」期间施加克制、平滑淡入淡出的轻微镜头倾斜（±3.5°）。
     */
    @SubscribeEvent
    public static void onComputeCameraAngles(ViewportEvent.ComputeCameraAngles event) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) {
            return;
        }
        float pt = (float) event.getPartialTick();
        float intensity = localMindScrambleIntensity(pt);
        if (intensity <= 0.001F) {
            return;
        }
        double time = level.getGameTime() + pt;
        float roll = JeanGreyTelekinesisMath.mindScrambleCameraRollDeg(time, intensity);
        event.setRoll(event.getRoll() + roll);
    }

    /**
     * 受害者客户端在「心灵错乱」期间叠加克制的屏幕边缘紫青色精神晕影（不遮挡准星与中心视野）。
     */
    @SubscribeEvent
    public static void onRenderGuiOverlay(RenderGuiOverlayEvent.Post event) {
        if (!VanillaGuiOverlay.VIGNETTE.id().equals(event.getOverlay().id())) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.options.hideGui) {
            return;
        }
        float intensity = localMindScrambleIntensity(event.getPartialTick());
        if (intensity <= 0.01F) {
            return;
        }
        int w = event.getWindow().getGuiScaledWidth();
        int h = event.getWindow().getGuiScaledHeight();
        float pulse = 0.85F + 0.15F * Mth.sin((float) (level.getGameTime() + event.getPartialTick()) * 0.35F);
        int edgeAlpha = Math.round(78.0F * intensity * pulse);
        int edgeColor = (edgeAlpha << 24) | 0x6E32B8;
        int clearColor = 0x006E32B8;
        int bandH = Math.max(22, h / 6);
        int bandW = Math.max(26, w / 8);
        GuiGraphics g = event.getGuiGraphics();
        // 顶部与底部柔和渐隐边缘
        g.fillGradient(0, 0, w, bandH, edgeColor, clearColor);
        g.fillGradient(0, h - bandH, w, h, clearColor, edgeColor);
        // 左右两侧薄边压暗提示（用极低透明度青紫细边）
        int sideAlpha = Math.round(44.0F * intensity * pulse);
        int sideColor = (sideAlpha << 24) | 0x2AB8D8;
        g.fill(0, 0, bandW / 3, h, sideColor);
        g.fill(w - bandW / 3, 0, w, h, sideColor);
    }

    /**
     * 退出世界或断开联机时清空全部客户端状态镜像。
     */
    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        trackedLevel = null;
        reset();
    }

    private static void tickClientProjectiles(ClientLevel level, ResourceLocation currentDim) {
        if (PROJECTILES.isEmpty()) {
            return;
        }
        DustParticleOptions trailDust = new DustParticleOptions(new Vector3f(0.10F, 0.92F, 1.0F), 0.72F);
        DustParticleOptions assembledDust = new DustParticleOptions(new Vector3f(0.16F, 0.96F, 1.0F), 1.15F);
        Iterator<ClientProjectile> iterator = PROJECTILES.values().iterator();
        while (iterator.hasNext()) {
            ClientProjectile proj = iterator.next();
            proj.age++;
            int maxAge = proj.isAssembled() ? 38 : 30;
            if (proj.age > maxAge || !currentDim.equals(proj.dimension)) {
                iterator.remove();
                continue;
            }
            proj.prevPos = proj.pos;
            proj.pos = proj.pos.add(proj.vel);
            proj.vel = JeanGreyTelekinesisMath.projectileStepVelocity(proj.vel);
            if (proj.isAssembled()) {
                double spread = Math.min(0.45, 0.14 + Math.cbrt(proj.blockStates.length) * 0.07);
                int trails = Math.min(4, 1 + proj.blockStates.length / 16);
                for (int k = 0; k < trails; k++) {
                    double ox = (level.random.nextDouble() - 0.5) * spread;
                    double oy = (level.random.nextDouble() - 0.5) * spread;
                    double oz = (level.random.nextDouble() - 0.5) * spread;
                    level.addParticle(assembledDust, proj.prevPos.x + ox, proj.prevPos.y + oy, proj.prevPos.z + oz, 0.0, 0.0, 0.0);
                }
            } else {
                level.addParticle(trailDust, proj.prevPos.x, proj.prevPos.y, proj.prevPos.z, 0.0, 0.0, 0.0);
            }
        }
    }

    private static void tickClientVoxelSwarms(Minecraft mc, ClientLevel level, ResourceLocation currentDim) {
        boolean firstPersonLocal = mc.options.getCameraType().isFirstPerson() && !mc.options.hideGui;

        for (SyncedState s : STATES.values()) {
            if (!currentDim.equals(s.dimension()) || !s.hasShards()) {
                continue;
            }
            Entity resolved = level.getEntity(s.entityId());
            if (!(resolved instanceof Player owner) || !owner.getUUID().equals(s.playerId()) || owner.isSpectator()) {
                continue;
            }
            boolean isVoxelMode = JeanGrey.isVoxelMode(owner);
            boolean isSwarmingNow = (owner == mc.player) ? localSwarming : s.swarming();
            boolean isShieldingNow = (owner == mc.player) ? localAiming : s.aiming();
            boolean shouldShield = isShieldingNow && isVoxelMode && !s.isAssembling() && s.heldEntityId() < 0;
            boolean shouldSwarm = isSwarmingNow && isVoxelMode && !shouldShield && !s.isAssembling() && s.heldEntityId() < 0;
            VoxelSwarmVisual vis = VOXEL_SWARMS.get(s.playerId());
            if (!shouldSwarm && !shouldShield && vis == null) {
                continue;
            }
            if (vis == null) {
                vis = new VoxelSwarmVisual(currentDim);
                VOXEL_SWARMS.put(s.playerId(), vis);
            }
            vis.active = shouldSwarm;
            vis.shieldActive = shouldShield;
            vis.prevMorph = vis.currMorph;
            vis.prevShieldMorph = vis.currShieldMorph;
            vis.currShieldMorph = shouldShield
                    ? Math.min(1.0F, vis.currShieldMorph + 0.28F)
                    : Math.max(0.0F, vis.currShieldMorph - 0.22F);
            if (shouldSwarm) {
                boolean justShattered = vis.trailLen <= 0
                        && s.originPos().distSqr(BlockPos.ZERO) > 0.0
                        && (level.getGameTime() - s.splitGameTime()) <= 4L;
                if (justShattered) {
                    // 刚由左键超拉震碎地形：直接以 100% 不透明体素洪流态从碎裂地形处涌向准星！
                    vis.prevMorph = 1.0F;
                    vis.currMorph = 1.0F;
                } else {
                    vis.currMorph = Math.min(1.0F, vis.currMorph + 0.25F);
                }
                Vec3 target = resolveClientSwarmTarget(owner, level);
                if (vis.trailLen <= 0) {
                    Vec3 start;
                    if (justShattered) {
                        start = Vec3.atCenterOf(s.originPos());
                    } else {
                        Vec3 look = owner.getLookAngle();
                        Vec3 dir = look.lengthSqr() < 1.0E-6 ? new Vec3(0.0, 0.0, 1.0) : look.normalize();
                        start = owner.getEyePosition().add(dir.scale(1.15)).add(0.0, -0.18, 0.0);
                    }
                    Vec3 head = JeanGreyTelekinesisMath.stepVoxelSwarmHead(start, target);
                    vis.prevTrail[0] = start;
                    vis.currTrail[0] = head;
                    vis.prevTrail[1] = start;
                    vis.currTrail[1] = start;
                    vis.trailLen = 2;
                } else {
                    int nextLen = Math.min(VoxelSwarmVisual.TRAIL_NODES, vis.trailLen + 1);
                    for (int i = 0; i < vis.trailLen; i++) {
                        vis.prevTrail[i] = vis.currTrail[i];
                    }
                    if (nextLen > vis.trailLen) {
                        vis.prevTrail[nextLen - 1] = vis.currTrail[vis.trailLen - 1];
                    }
                    Vec3 nextHead = JeanGreyTelekinesisMath.stepVoxelSwarmHead(vis.currTrail[0], target);
                    for (int i = nextLen - 1; i >= 1; i--) {
                        vis.currTrail[i] = vis.currTrail[i - 1];
                    }
                    vis.currTrail[0] = nextHead;
                    vis.trailLen = nextLen;
                }
            } else if (!s.isAssembling()) {
                // 松开左键后：体素流平滑收缩回环绕玩家周身的半透明体素轨道。
                vis.currMorph = Math.max(0.0F, vis.currMorph - 0.17F);
                Vec3 bodyCenter = new Vec3(owner.getX(), owner.getY() + owner.getBbHeight() * 0.56, owner.getZ());
                for (int i = 0; i < vis.trailLen; i++) {
                    vis.prevTrail[i] = vis.currTrail[i];
                    vis.currTrail[i] = vis.currTrail[i].lerp(bodyCenter, 0.22);
                }
            } else {
                // 进入拼接发射阶段时冻结当前拖尾坐标，便于体素直接向掌前拼合成型。
                for (int i = 0; i < vis.trailLen; i++) {
                    vis.prevTrail[i] = vis.currTrail[i];
                }
            }
        }

        // 清理已失去弹药、跨维度或完全恢复为碎片的体素流视觉缓存。
        VOXEL_SWARMS.entrySet().removeIf(entry -> {
            SyncedState s = STATES.get(entry.getKey());
            VoxelSwarmVisual v = entry.getValue();
            if (s == null || !s.hasShards() || !currentDim.equals(v.dimension)) {
                return true;
            }
            return !v.active && !v.shieldActive && !s.isAssembling()
                    && v.currMorph <= 0.001F && v.prevMorph <= 0.001F
                    && v.currShieldMorph <= 0.001F && v.prevShieldMorph <= 0.001F;
        });
    }

    private static Vec3 resolveClientSwarmTarget(Player owner, ClientLevel level) {
        final double maxRange = 16.0;
        final double defaultAirDist = 8.5;
        Vec3 eye = owner.getEyePosition();
        Vec3 look = owner.getLookAngle();
        Vec3 dir = look.lengthSqr() < 1.0E-6 ? new Vec3(0.0, 0.0, 1.0) : look.normalize();
        Vec3 maxEnd = JeanGrey.loadedRayEnd(level, eye, dir, maxRange);
        net.minecraft.world.phys.BlockHitResult blockHit = level.clip(new net.minecraft.world.level.ClipContext(
                eye, maxEnd, net.minecraft.world.level.ClipContext.Block.COLLIDER,
                net.minecraft.world.level.ClipContext.Fluid.NONE, owner));
        Vec3 stopEnd = blockHit.getType() == HitResult.Type.BLOCK ? blockHit.getLocation() : maxEnd;
        double bestDistSqr = eye.distanceToSqr(stopEnd);
        Vec3 entityTarget = null;
        net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(eye, stopEnd).inflate(0.55);
        for (net.minecraft.world.entity.LivingEntity candidate : level.getEntitiesOfClass(
                net.minecraft.world.entity.LivingEntity.class, box,
                e -> e != owner && e.isAlive() && !e.isSpectator() && !owner.isAlliedTo(e))) {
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

    private static boolean aimingAtCloseInteractiveBlock(Minecraft mc) {
        if (mc.level == null || !(mc.hitResult instanceof BlockHitResult blockHit)
                || blockHit.getType() != HitResult.Type.BLOCK) {
            return false;
        }
        BlockPos pos = blockHit.getBlockPos();
        return JeanGrey.isInteractiveBlock(mc.level, pos, mc.level.getBlockState(pos));
    }

    private static boolean matchesDimension(Player player, SyncedState synced) {
        return player.level().dimension().location().equals(synced.dimension());
    }

    private static boolean tryStartLocalTerrainDrag(Minecraft mc, LocalPlayer player) {
        ClientLevel level = mc.level;
        if (level == null || !JeanGrey.canUseTelekinesis(player)) {
            return false;
        }
        // 准星先命中生物时保留原版左键近战攻击，不误触发地形提拉。
        if (JeanGrey.raycastEntity(player, JeanGrey.TERRAIN_PULL_REACH) != null) {
            return false;
        }
        BlockHitResult blockHit = JeanGrey.raycastBlock(player, JeanGrey.TERRAIN_PULL_REACH);
        if (blockHit == null) {
            return false;
        }
        BlockPos pos = blockHit.getBlockPos();
        if (!JeanGrey.isTelekineticBlock(level, pos, level.getBlockState(pos))) {
            return false;
        }
        Vec3 anchorCenter = Vec3.atCenterOf(pos);
        Vec3 initLook = player.getLookAngle();
        if (initLook.lengthSqr() < 1.0E-6) {
            return false;
        }
        Vec3 normLook = initLook.normalize();
        Vec3 initRight = Vec3.directionFromRotation(0F, player.getYRot() + 90.0F).normalize();
        Vec3 initUp = initRight.cross(normLook);
        initUp = initUp.lengthSqr() < 1.0E-6 ? new Vec3(0.0, 1.0, 0.0) : initUp.normalize();

        terrainDragActive = true;
        terrainOverPullTicks = 0;
        terrainSettling = false;
        terrainAnchorPos = pos.immutable();
        terrainHitFace = blockHit.getDirection();
        terrainStartFacing = player.getDirection();
        terrainDragBaseCenter = anchorCenter;
        terrainDragRightVec = initRight;
        terrainDragUpVec = initUp;
        terrainDragDistance = Math.max(1.5, player.getEyePosition().distanceTo(anchorCenter));
        terrainDragAxis = null;
        terrainSentStep = 0;
        terrainTargetContinuous = 0.0;
        terrainPrevContinuous = 0.0;
        terrainCurrContinuous = 0.0;
        terrainLastStepTick = level.getGameTime() - 2L;
        JeanGreyNet.sendTerrainDragStart(terrainAnchorPos);
        return true;
    }

    private static void tickLocalTerrainDrag(
            Minecraft mc,
            ClientLevel level,
            LocalPlayer player,
            boolean inGame,
            boolean canTelekinesis) {
        if (!terrainDragActive) {
            if (terrainSettling) {
                terrainPrevContinuous = terrainCurrContinuous;
                terrainCurrContinuous = JeanGreyTelekinesisMath.terrainSmoothSpring(
                        terrainCurrContinuous, terrainSentStep, 0.45);
                if (Math.abs(terrainCurrContinuous - terrainSentStep) < 0.015) {
                    clearTerrainDragVisualState();
                }
            }
            return;
        }
        if (!inGame
                || !canTelekinesis
                || localAiming
                || hasFloatingShards(player)
                || isHoldingEntity(player)
                || !mc.options.keyAttack.isDown()
                || terrainAnchorPos == null
                || terrainHitFace == null
                || terrainStartFacing == null
                || terrainDragBaseCenter == null
                || terrainDragRightVec == null
                || terrainDragUpVec == null) {
            endLocalTerrainDrag(true);
            return;
        }
        Vec3 look = player.getLookAngle();
        if (look.lengthSqr() < 1.0E-6) {
            return;
        }
        Vec3 dragPoint = player.getEyePosition().add(look.normalize().scale(terrainDragDistance));
        Vec3 rawDelta = dragPoint.subtract(terrainDragBaseCenter);
        double rightAmt = rawDelta.dot(terrainDragRightVec);
        double upAmt = rawDelta.dot(terrainDragUpVec);
        Vec3 delta = JeanGreyTelekinesisMath.resolveFaceDragVector(terrainHitFace, terrainStartFacing, rightAmt, upAmt);
        Direction.Axis resolvedAxis = JeanGreyTelekinesisMath.resolveTerrainDragAxis(delta, terrainDragAxis, terrainSentStep != 0);
        if (resolvedAxis == null) {
            return;
        }
        if (terrainDragAxis != null && resolvedAxis != terrainDragAxis) {
            // 发生起手纠偏或拖动中途转向：以当前已落位的表面方块重新锚定，平滑切换到新轴向。
            if (terrainSentStep != 0) {
                Direction oldPosDir = switch (terrainDragAxis) {
                    case X -> Direction.EAST;
                    case Y -> Direction.UP;
                    case Z -> Direction.SOUTH;
                };
                terrainAnchorPos = terrainAnchorPos.relative(oldPosDir, terrainSentStep).immutable();
                terrainDragBaseCenter = Vec3.atCenterOf(terrainAnchorPos);
                terrainSentStep = 0;
                // 重新基于新锚点计算新轴向位移，保证切轴瞬间连续不跳变。
                rawDelta = dragPoint.subtract(terrainDragBaseCenter);
                rightAmt = rawDelta.dot(terrainDragRightVec);
                upAmt = rawDelta.dot(terrainDragUpVec);
                delta = JeanGreyTelekinesisMath.resolveFaceDragVector(terrainHitFace, terrainStartFacing, rightAmt, upAmt);
            }
            terrainPrevContinuous = 0.0;
            terrainCurrContinuous = 0.0;
        }
        terrainDragAxis = resolvedAxis;
        double signedAxisDelta = switch (terrainDragAxis) {
            case X -> delta.x;
            case Y -> delta.y;
            case Z -> delta.z;
        };
        final double stepSpan = 0.72;
        terrainTargetContinuous = Math.max(
                -JeanGrey.TERRAIN_PULL_MAX_HEIGHT,
                Math.min(JeanGrey.TERRAIN_PULL_MAX_HEIGHT, signedAxisDelta / stepSpan));
        terrainPrevContinuous = terrainCurrContinuous;
        terrainCurrContinuous = JeanGreyTelekinesisMath.terrainSmoothSpring(
                terrainCurrContinuous, terrainTargetContinuous, 0.52);

        int desiredStep = JeanGreyTelekinesisMath.terrainPullSignedStep(signedAxisDelta);
        long now = level.getGameTime();
        if (desiredStep != terrainSentStep && now - terrainLastStepTick >= 2L) {
            terrainSentStep += Integer.signum(desiredStep - terrainSentStep);
            terrainLastStepTick = now;
            terrainOverPullTicks = 0;
            JeanGreyNet.sendTerrainDragStep(terrainDragAxis, terrainSentStep);
            return;
        }

        // 形态二：按住左键拉满 4 格上限后继续往同方向超拉（或顶满蓄拉 0.5 秒），
        // 直接把地形碎成不透明体素块并无缝衔接进入左键体素洪流！
        if (JeanGrey.isVoxelMode(player) && Math.abs(terrainSentStep) >= JeanGrey.TERRAIN_PULL_MAX_HEIGHT) {
            boolean sameSign = Math.signum(signedAxisDelta) == Math.signum(terrainSentStep);
            boolean instantRip = JeanGreyTelekinesisMath.isTerrainOverPulled(signedAxisDelta, terrainSentStep);
            if (sameSign && Math.abs(signedAxisDelta) >= JeanGrey.TERRAIN_PULL_MAX_HEIGHT * stepSpan) {
                terrainOverPullTicks++;
            } else {
                terrainOverPullTicks = 0;
            }
            if (instantRip || terrainOverPullTicks >= 10) {
                terrainShatterLockUntil = now + 8L;
                localSwarming = true;
                JeanGreyNet.sendTerrainDragShatter();
                endLocalTerrainDrag(false);
            }
        } else {
            terrainOverPullTicks = 0;
        }
    }

    private static void endLocalTerrainDrag(boolean notifyServer) {
        if (!terrainDragActive) {
            return;
        }
        terrainDragActive = false;
        terrainOverPullTicks = 0;
        terrainHitFace = null;
        terrainStartFacing = null;
        terrainDragBaseCenter = null;
        terrainDragRightVec = null;
        terrainDragUpVec = null;
        terrainDragDistance = 0.0;
        terrainLastStepTick = -1L;
        if (terrainDragAxis != null && Math.abs(terrainCurrContinuous - terrainSentStep) > 0.02) {
            terrainSettling = true;
        } else {
            clearTerrainDragVisualState();
        }
        if (notifyServer && Minecraft.getInstance().getConnection() != null) {
            JeanGreyNet.sendTerrainDragEnd();
        }
    }

    private static void clearTerrainDragVisualState() {
        terrainSettling = false;
        terrainAnchorPos = null;
        terrainDragAxis = null;
        terrainSentStep = 0;
        terrainTargetContinuous = 0.0;
        terrainPrevContinuous = 0.0;
        terrainCurrContinuous = 0.0;
    }

    private static void reset() {
        localAiming = false;
        localSwarming = false;
        attackLatched = false;
        terrainDragActive = false;
        terrainOverPullTicks = 0;
        terrainShatterLockUntil = -1L;
        terrainHitFace = null;
        terrainStartFacing = null;
        terrainDragBaseCenter = null;
        terrainDragRightVec = null;
        terrainDragUpVec = null;
        terrainDragDistance = 0.0;
        terrainLastStepTick = -1L;
        clearTerrainDragVisualState();
        hoveredBlockPos = null;
        hoveredEntityId = -1;
        STATES.clear();
        FLIGHT_STATES.clear();
        PROJECTILES.clear();
        CAST_ANIMS.clear();
        TERRAIN_SLIDES.clear();
        VOXEL_SWARMS.clear();
        SCRAMBLED_ENTITIES.clear();
        GRAVITY_WELLS.clear();
    }
}
