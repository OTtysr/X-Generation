package dev.xgeneration.hulk;

import dev.xgeneration.XGeneration;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;
import net.threetag.palladium.power.SuperpowerUtil;
import net.threetag.palladium.power.ability.AbilityUtil;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * 管理伽马能力的变身进度、网络同步、死亡保留与碰撞箱缩放。
 *
 * <p>超能力本身与 1 号技能切换由 Palladium 数据包
 * {@code data/heroes/palladium/powers/gamma.json} 的 {@code palladium:toggle} 驱动；
 * 本类仅通过 Forge 原生 {@link SimpleChannel} 同步 0 至 50 tick 的渐进变身进度，
 * 避免编译期直接依赖 {@code palladiumcore} 事件类，同时保持专用服务端安全。
 */
public final class GammaPower {
    /**
     * 伽马超能力的 Palladium 注册标识，供炸弹授予、技能判定与克隆保留共用。
     */
    public static final ResourceLocation POWER_ID = XGeneration.id("gamma");

    /**
     * 伽马变身技能的完整渐进时长（单位：tick，50 tick = 2.5 秒）。
     */
    public static final int TRANSFORM_TICKS = 50;

    /**
     * 仅同步伽马变身进度的轻量 Forge 网络通道。
     */
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
        XGeneration.id("gamma_sync"),
        () -> "1",
        "1"::equals,
        "1"::equals
    );

    /**
     * 服务端按玩家 UUID 保存的当前变身进度（0 至 {@link #TRANSFORM_TICKS}）。
     */
    private static final Map<UUID, Integer> SERVER_PROGRESS = new ConcurrentHashMap<>();

    /**
     * 客户端按玩家 UUID 保存的已同步变身进度；通过回调隔离客户端类依赖。
     */
    private static final Map<UUID, Integer> CLIENT_PROGRESS = new ConcurrentHashMap<>();

    /**
     * 由客户端模块注册的进度更新回调，参数为（实体网络 ID，最新进度值）。
     */
    private static volatile ClientProgressHandler clientHandler;

    private GammaPower() {
    }

    /**
     * 定义接收服务端变身进度同步包的客户端处理契约，避免公共类直接引用客户端类型。
     *
     * <p>调用点为 {@link #handleSync} 在主线程分发同步包时；禁止在逻辑服务端注册实现。
     */
    @FunctionalInterface
    public interface ClientProgressHandler {
        /**
         * 将服务端同步的变身进度应用到当前客户端世界中的目标玩家。
         *
         * @param entityId 目标玩家在客户端世界中的实体网络 ID
         * @param progress 钳制在 {@code 0..TRANSFORM_TICKS} 的最新进度值
         */
        void accept(int entityId, int progress);
    }

    /**
     * 初始化伽马同步通道并注册 Forge 公共事件监听器。
     */
    public static void register() {
        CHANNEL.registerMessage(
            0,
            SyncProgressPacket.class,
            SyncProgressPacket::encode,
            SyncProgressPacket::decode,
            GammaPower::handleSync,
            Optional.of(NetworkDirection.PLAY_TO_CLIENT)
        );
        GammaCombat.register(CHANNEL);
        GammaVfx.register(CHANNEL);
        GammaGrab.register();
        GammaSlam.register();
        GammaCharge.register();
        GammaRoar.register();
        MinecraftForge.EVENT_BUS.addListener(GammaPower::onPlayerTick);
        MinecraftForge.EVENT_BUS.addListener(GammaPower::onPlayerClone);
        MinecraftForge.EVENT_BUS.addListener(GammaPower::onPlayerLoggedIn);
        MinecraftForge.EVENT_BUS.addListener(GammaPower::onPlayerLoggedOut);
        MinecraftForge.EVENT_BUS.addListener(GammaPower::onPlayerRespawn);
        MinecraftForge.EVENT_BUS.addListener(GammaPower::onPlayerChangedDimension);
        MinecraftForge.EVENT_BUS.addListener(GammaPower::onStartTracking);
        MinecraftForge.EVENT_BUS.addListener(GammaPower::onEntitySize);
    }

    /**
     * 注册客户端同步回调，仅应在客户端初始化时调用。
     *
     * @param handler 客户端处理实现，不可为 {@code null}
     */
    public static void setClientHandler(ClientProgressHandler handler) {
        clientHandler = handler;
    }

    /**
     * 在客户端写入已解析的目标玩家变身进度并按需刷新其碰撞箱。
     *
     * @param player 目标客户端玩家
     * @param progress 钳制后的进度值
     */
    public static void applyClientProgress(Player player, int progress) {
        int clamped = clampProgress(progress);
        Integer old = CLIENT_PROGRESS.put(player.getUUID(), clamped);
        if (old == null || old != clamped) {
            player.refreshDimensions();
        }
    }

    /**
     * 清空客户端缓存（如断开连接或资源重载时调用）。
     */
    public static void clearClientProgress() {
        CLIENT_PROGRESS.clear();
    }

    /**
     * 读取指定玩家当前变身进度（自动区分逻辑服务端与客户端映射）。
     *
     * @param player 目标玩家
     * @return 位于 {@code 0..TRANSFORM_TICKS} 的进度值
     */
    public static int getProgress(Player player) {
        Map<UUID, Integer> map = player.level().isClientSide ? CLIENT_PROGRESS : SERVER_PROGRESS;
        return map.getOrDefault(player.getUUID(), 0);
    }

    /**
     * 将线性进度归一化并应用 smoothstep 缓动，使体型与头部滤镜起止更自然。
     *
     * @param rawProgress 原始连续进度（允许带 partialTick 插值小数）
     * @return 位于 {@code 0.0F..1.0F} 的平滑系数
     */
    public static float smoothFactor(float rawProgress) {
        float t = Math.max(0F, Math.min(1.0F, rawProgress / TRANSFORM_TICKS));
        return t * t * (3.0F - 2.0F * t);
    }

    private static int clampProgress(int value) {
        return Math.max(0, Math.min(TRANSFORM_TICKS, value));
    }

    private static void syncToTracking(ServerPlayer player, int progress) {
        CHANNEL.send(
            PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> player),
            new SyncProgressPacket(player.getId(), progress)
        );
    }

    private static void syncToViewer(ServerPlayer viewer, Player target) {
        int progress = SERVER_PROGRESS.getOrDefault(target.getUUID(), 0);
        CHANNEL.send(
            PacketDistributor.PLAYER.with(() -> viewer),
            new SyncProgressPacket(target.getId(), progress)
        );
    }

    private static void handleSync(SyncProgressPacket packet, Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        context.enqueueWork(() -> {
            ClientProgressHandler handler = clientHandler;
            if (handler != null) {
                handler.accept(packet.entityId, clampProgress(packet.progress));
            }
        });
        context.setPacketHandled(true);
    }

    private static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer serverPlayer)) {
            return;
        }
        boolean active = SuperpowerUtil.hasSuperpower(serverPlayer, POWER_ID)
            && AbilityUtil.isEnabled(serverPlayer, POWER_ID, "gamma_transform");
        UUID id = serverPlayer.getUUID();
        int current = SERVER_PROGRESS.getOrDefault(id, 0);
        int next = active
            ? Math.min(TRANSFORM_TICKS, current + 1)
            : Math.max(0, current - 1);
        if (next != current) {
            SERVER_PROGRESS.put(id, next);
            serverPlayer.refreshDimensions();
            syncToTracking(serverPlayer, next);
        }
    }

    private static void onPlayerClone(PlayerEvent.Clone event) {
        if (!event.isWasDeath()) {
            return;
        }
        Player original = event.getOriginal();
        Player respawned = event.getEntity();
        // 即使玩家在伽马爆炸中阵亡，重生后仍保留已获得的伽马超能力。
        // Forge 克隆事件中原始实体的 Capability 默认处于失效状态，需临时恢复后读取。
        original.reviveCaps();
        try {
            if (SuperpowerUtil.hasSuperpower(original, POWER_ID)
                && !SuperpowerUtil.hasSuperpower(respawned, POWER_ID)) {
                SuperpowerUtil.addSuperpower(respawned, POWER_ID);
            }
        } finally {
            original.invalidateCaps();
        }
        SERVER_PROGRESS.put(respawned.getUUID(), 0);
    }

    private static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            int progress = SERVER_PROGRESS.getOrDefault(player.getUUID(), 0);
            syncToTracking(player, progress);
        }
    }

    private static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        SERVER_PROGRESS.remove(event.getEntity().getUUID());
    }

    private static void onPlayerRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            SERVER_PROGRESS.put(player.getUUID(), 0);
            syncToTracking(player, 0);
        }
    }

    private static void onPlayerChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            syncToTracking(player, SERVER_PROGRESS.getOrDefault(player.getUUID(), 0));
        }
    }

    private static void onStartTracking(PlayerEvent.StartTracking event) {
        Entity target = event.getTarget();
        if (target instanceof Player targetPlayer && event.getEntity() instanceof ServerPlayer viewer) {
            syncToViewer(viewer, targetPlayer);
        }
    }

    // Forge 1.20.1 中 EntityEvent.Size 仍为动态修改实体尺寸与眼高的官方挂钩。
    @SuppressWarnings("removal")
    private static void onEntitySize(EntityEvent.Size event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        int progress = getProgress(player);
        if (progress <= 0) {
            return;
        }
        Pose pose = event.getPose();
        if (pose != Pose.STANDING && pose != Pose.CROUCHING) {
            return;
        }
        float t = smoothFactor(progress);
        float widthScale = 1.0F + 0.50F * t;
        float heightScale = 1.0F + 0.46F * t;
        // 每次 refreshDimensions 都会传入原版基准尺寸，在此基于当前基准缩放避免累积放大。
        EntityDimensions base = event.getNewSize();
        event.setNewSize(EntityDimensions.scalable(base.width * widthScale, base.height * heightScale), false);
        event.setNewEyeHeight(event.getNewEyeHeight() * heightScale);
    }

    /**
     * 向客户端同步单个玩家当前伽马变身进度的网络数据包。
     */
    private record SyncProgressPacket(int entityId, int progress) {
        private static void encode(SyncProgressPacket packet, FriendlyByteBuf buf) {
            buf.writeVarInt(packet.entityId);
            buf.writeVarInt(packet.progress);
        }

        private static SyncProgressPacket decode(FriendlyByteBuf buf) {
            return new SyncProgressPacket(buf.readVarInt(), buf.readVarInt());
        }
    }
}
