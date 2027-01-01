package dev.xgeneration.jeangrey;

import dev.xgeneration.XGeneration;
import dev.xgeneration.jeangrey.client.JeanGreyClient;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/**
 * 琴·葛蕾念力能力的客户端与服务端网络通道。
 *
 * <p>负责同步右键引导姿态、左键分裂/发射请求、滚轮控物距离微调，
 * 以及向追踪客户端广播念力状态、剩余碎片弹药掩码、方块飞行弹幕和发射动作。
 */
public final class JeanGreyNet {
    /** 琴·葛蕾专用 Forge 简单网络通道（协议版本 7：新增心灵错乱与念力重压场双技能同步）。 */
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            XGeneration.id("jean_grey"),
            () -> "7",
            "7"::equals,
            "7"::equals);
    /** 发射动作类型：左键单发方块（轻巧甩指前推）。 */
    public static final byte CAST_SINGLE = 0;
    /** 发射动作类型：4 块碎片节奏连发。 */
    public static final byte CAST_BARRAGE = 1;
    /** 发射动作类型：对着方块左键分裂抓取与回拉。 */
    public static final byte CAST_SPLIT_GRAB = 2;
    /** 发射动作类型：左键蓄力重推发射受控实体。 */
    public static final byte CAST_ENTITY_THROW = 3;
    /** 地形提拉协议动作：开始左键拖动地形。 */
    public static final byte TERRAIN_DRAG_START = 0;
    /** 地形提拉协议动作：拖动中请求推进提拉档位。 */
    public static final byte TERRAIN_DRAG_STEP = 1;
    /** 地形提拉协议动作：结束左键/右键拖动地形。 */
    public static final byte TERRAIN_DRAG_END = 2;
    /** 地形提拉协议动作（形态二）：达到提拉上限后继续提拉，将提拉出的地形块碎裂收集为体素弹药。 */
    public static final byte TERRAIN_DRAG_SHATTER = 3;

    private static boolean registered;

    private JeanGreyNet() {}

    /**
     * 服务端广播给客户端的琴·葛蕾念力完整快照（支持最多 64 块多材质碎片储存、左键体素流与拼接聚合态）。
     */
    public record SyncState(
            UUID playerId,
            int entityId,
            ResourceLocation dimension,
            boolean aiming,
            boolean terrainDragging,
            boolean swarming,
            int heldEntityId,
            int[] shardStateIds,
            BlockPos latestOrigin,
            long latestSplitTick,
            int latestBatchCount,
            long assembleStartTick) {
        /**
         * 判断快照中是否仍存在至少一块储存的方块碎片。
         */
        public boolean hasShards() {
            return shardStateIds != null && shardStateIds.length > 0;
        }

        /**
         * 返回储存的方块碎片总数（0 至 64）。
         */
        public int shardCount() {
            return shardStateIds == null ? 0 : shardStateIds.length;
        }

        /**
         * 判断当前是否正处于右键+左键拼接聚合动画阶段。
         */
        public boolean isAssembling() {
            return assembleStartTick >= 0L && hasShards();
        }

        void encode(FriendlyByteBuf buf) {
            buf.writeUUID(playerId);
            buf.writeVarInt(entityId);
            buf.writeResourceLocation(dimension);
            buf.writeBoolean(aiming);
            buf.writeBoolean(terrainDragging);
            buf.writeBoolean(swarming);
            buf.writeVarInt(heldEntityId);
            int count = shardStateIds == null ? 0 : Math.min(JeanGrey.MAX_STORED_SHARDS, shardStateIds.length);
            buf.writeByte(count);
            if (count > 0) {
                for (int i = 0; i < count; i++) {
                    buf.writeVarInt(shardStateIds[i]);
                }
                buf.writeBlockPos(latestOrigin);
                buf.writeVarLong(latestSplitTick);
                buf.writeByte(Math.max(0, Math.min(count, latestBatchCount)));
                buf.writeBoolean(assembleStartTick >= 0L);
                if (assembleStartTick >= 0L) {
                    buf.writeVarLong(assembleStartTick);
                }
            }
        }

        static SyncState decode(FriendlyByteBuf buf) {
            UUID playerId = buf.readUUID();
            int entityId = buf.readVarInt();
            ResourceLocation dimension = buf.readResourceLocation();
            boolean aiming = buf.readBoolean();
            boolean terrainDragging = buf.readBoolean();
            boolean swarming = buf.readBoolean();
            int heldEntityId = buf.readVarInt();
            int count = Math.min(JeanGrey.MAX_STORED_SHARDS, buf.readUnsignedByte());
            int[] ids = new int[count];
            BlockPos origin = BlockPos.ZERO;
            long splitTick = 0L;
            int batchCount = 0;
            long assembleTick = -1L;
            if (count > 0) {
                for (int i = 0; i < count; i++) {
                    ids[i] = buf.readVarInt();
                }
                origin = buf.readBlockPos();
                splitTick = buf.readVarLong();
                batchCount = Math.min(count, buf.readUnsignedByte());
                if (buf.readBoolean()) {
                    assembleTick = buf.readVarLong();
                }
            }
            return new SyncState(
                    playerId, entityId, dimension, aiming, terrainDragging, swarming, heldEntityId,
                    ids, origin, splitTick, batchCount, assembleTick);
        }
    }

    /**
     * 服务端向周围玩家发送的一次性念力粒子特效包。
     *
     * @param dimension 维度标识
     * @param x 特效中心 X 坐标
     * @param y 特效中心 Y 坐标
     * @param z 特效中心 Z 坐标
     * @param blockStateId 方块状态注册 ID（实体撞击时为 0）
     * @param kind 特效类型（0 表示分裂瞬间，1 表示碎片消散，2 表示方块弹幕/实体撞击爆裂）
     */
    public record BurstFx(
            ResourceLocation dimension,
            double x,
            double y,
            double z,
            int blockStateId,
            byte kind) {
        void encode(FriendlyByteBuf buf) {
            buf.writeResourceLocation(dimension);
            buf.writeDouble(x);
            buf.writeDouble(y);
            buf.writeDouble(z);
            buf.writeVarInt(blockStateId);
            buf.writeByte(kind);
        }

        static BurstFx decode(FriendlyByteBuf buf) {
            return new BurstFx(
                    buf.readResourceLocation(),
                    buf.readDouble(),
                    buf.readDouble(),
                    buf.readDouble(),
                    buf.readVarInt(),
                    buf.readByte());
        }
    }

    /**
     * 服务端广播的念力方块飞行弹幕同步包（支持单发 1 块与拼接 2..64 块多材质组合弹幕）。
     */
    public record ProjectileSync(
            ResourceLocation dimension,
            int projectileId,
            int ownerEntityId,
            byte shardSlot,
            int[] blockStateIds,
            double x,
            double y,
            double z,
            double vx,
            double vy,
            double vz,
            boolean ended) {
        void encode(FriendlyByteBuf buf) {
            buf.writeResourceLocation(dimension);
            buf.writeVarInt(projectileId);
            buf.writeBoolean(ended);
            if (!ended) {
                buf.writeVarInt(ownerEntityId);
                buf.writeByte(shardSlot);
                int count = blockStateIds == null ? 0 : Math.min(JeanGrey.MAX_STORED_SHARDS, blockStateIds.length);
                buf.writeByte(count);
                for (int i = 0; i < count; i++) {
                    buf.writeVarInt(blockStateIds[i]);
                }
                buf.writeDouble(x);
                buf.writeDouble(y);
                buf.writeDouble(z);
                buf.writeFloat((float) vx);
                buf.writeFloat((float) vy);
                buf.writeFloat((float) vz);
            }
        }

        static ProjectileSync decode(FriendlyByteBuf buf) {
            ResourceLocation dim = buf.readResourceLocation();
            int id = buf.readVarInt();
            boolean ended = buf.readBoolean();
            if (ended) {
                return new ProjectileSync(dim, id, -1, (byte) 0, new int[0], 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, true);
            }
            int owner = buf.readVarInt();
            byte slot = buf.readByte();
            int count = Math.min(JeanGrey.MAX_STORED_SHARDS, buf.readUnsignedByte());
            int[] stateIds = new int[count];
            for (int i = 0; i < count; i++) {
                stateIds[i] = buf.readVarInt();
            }
            return new ProjectileSync(
                    dim,
                    id,
                    owner,
                    slot,
                    stateIds,
                    buf.readDouble(),
                    buf.readDouble(),
                    buf.readDouble(),
                    buf.readFloat(),
                    buf.readFloat(),
                    buf.readFloat(),
                    false);
        }
    }

    /**
     * 服务端广播的琴·葛蕾念力动作指令包。
     *
     * @param playerId 施放玩家 UUID
     * @param entityId 施放玩家实体 ID
     * @param dimension 维度标识
     * @param kind 动作类型（见 {@link #CAST_SINGLE}、{@link #CAST_BARRAGE}、{@link #CAST_SPLIT_GRAB}、{@link #CAST_ENTITY_THROW}）
     */
    public record CastAction(
            UUID playerId,
            int entityId,
            ResourceLocation dimension,
            byte kind) {
        void encode(FriendlyByteBuf buf) {
            buf.writeUUID(playerId);
            buf.writeVarInt(entityId);
            buf.writeResourceLocation(dimension);
            buf.writeByte(kind);
        }

        static CastAction decode(FriendlyByteBuf buf) {
            return new CastAction(
                    buf.readUUID(),
                    buf.readVarInt(),
                    buf.readResourceLocation(),
                    buf.readByte());
        }
    }

    /**
     * 服务端广播的地形平滑滑入/下沉视觉过渡包（用于消除方块向内收缩或回推时的瞬间消失生硬感）。
     *
     * @param dimension 维度标识
     * @param fromPos 方块原始世界坐标
     * @param dirOrdinal 滑动目标方向序号（{@link Direction#get3DDataValue()}）
     * @param blockStateId 被滑移方块的注册状态 ID
     * @param delayTicks 波浪错峰延迟刻数（0 至 3）
     */
    public record TerrainSlideFx(
            ResourceLocation dimension,
            BlockPos fromPos,
            byte dirOrdinal,
            int blockStateId,
            byte delayTicks) {
        void encode(FriendlyByteBuf buf) {
            buf.writeResourceLocation(dimension);
            buf.writeBlockPos(fromPos);
            buf.writeByte(dirOrdinal);
            buf.writeVarInt(blockStateId);
            buf.writeByte(delayTicks);
        }

        static TerrainSlideFx decode(FriendlyByteBuf buf) {
            return new TerrainSlideFx(
                    buf.readResourceLocation(),
                    buf.readBlockPos(),
                    buf.readByte(),
                    buf.readVarInt(),
                    buf.readByte());
        }
    }

    /**
     * 服务端广播的琴·葛蕾念力飞行状态同步包（驱动八向飞行动作与自身平滑青色发光描边）。
     *
     * @param playerId 玩家 UUID
     * @param entityId 玩家实体 ID
     * @param dimension 维度标识
     * @param flying 当前是否处于离地念力飞行状态
     */
    public record FlightSync(
            UUID playerId,
            int entityId,
            ResourceLocation dimension,
            boolean flying) {
        void encode(FriendlyByteBuf buf) {
            buf.writeUUID(playerId);
            buf.writeVarInt(entityId);
            buf.writeResourceLocation(dimension);
            buf.writeBoolean(flying);
        }

        static FlightSync decode(FriendlyByteBuf buf) {
            return new FlightSync(
                    buf.readUUID(),
                    buf.readVarInt(),
                    buf.readResourceLocation(),
                    buf.readBoolean());
        }
    }

    /**
     * 服务端广播的「心灵错乱」状态同步包（驱动受害者客户端方向反向/镜头微倾与他视角头顶细灵能环）。
     *
     * @param dimension 维度标识
     * @param targetEntityId 受影响实体 ID
     * @param remainingTicks 剩余持续刻数（0 表示结束）
     * @param totalTicks 总持续刻数（用于平滑淡入淡出）
     * @param blockedByHelmet 是否被防心灵头盔弹反（仅触发一次短促金属折返光环）
     */
    public record MindScrambleSync(
            ResourceLocation dimension,
            int targetEntityId,
            int remainingTicks,
            int totalTicks,
            boolean blockedByHelmet) {
        void encode(FriendlyByteBuf buf) {
            buf.writeResourceLocation(dimension);
            buf.writeVarInt(targetEntityId);
            buf.writeVarInt(Math.max(0, remainingTicks));
            buf.writeVarInt(Math.max(1, totalTicks));
            buf.writeBoolean(blockedByHelmet);
        }

        static MindScrambleSync decode(FriendlyByteBuf buf) {
            return new MindScrambleSync(
                    buf.readResourceLocation(),
                    buf.readVarInt(),
                    buf.readVarInt(),
                    Math.max(1, buf.readVarInt()),
                    buf.readBoolean());
        }
    }

    /**
     * 服务端广播的「念力重压场」空间区域同步包（驱动克制青色地面压力涟漪与客户端起跳/飞翼抑制）。
     */
    public record GravityWellSync(
            int wellId,
            ResourceLocation dimension,
            int ownerEntityId,
            double x,
            double y,
            double z,
            float radius,
            int remainingTicks,
            int totalTicks,
            boolean removed) {
        void encode(FriendlyByteBuf buf) {
            buf.writeVarInt(wellId);
            buf.writeResourceLocation(dimension);
            buf.writeBoolean(removed);
            if (!removed) {
                buf.writeVarInt(ownerEntityId);
                buf.writeDouble(x);
                buf.writeDouble(y);
                buf.writeDouble(z);
                buf.writeFloat(radius);
                buf.writeVarInt(Math.max(0, remainingTicks));
                buf.writeVarInt(Math.max(1, totalTicks));
            }
        }

        static GravityWellSync decode(FriendlyByteBuf buf) {
            int wellId = buf.readVarInt();
            ResourceLocation dim = buf.readResourceLocation();
            boolean removed = buf.readBoolean();
            if (removed) {
                return new GravityWellSync(wellId, dim, -1, 0.0, 0.0, 0.0, 0.0F, 0, 1, true);
            }
            return new GravityWellSync(
                    wellId,
                    dim,
                    buf.readVarInt(),
                    buf.readDouble(),
                    buf.readDouble(),
                    buf.readDouble(),
                    buf.readFloat(),
                    buf.readVarInt(),
                    Math.max(1, buf.readVarInt()),
                    false);
        }
    }

    private record AimState(boolean aiming) {}

    private record SwarmState(boolean active) {}

    private record PrimaryAction() {}

    private record AdjustDistance(byte delta) {}

    private record TerrainDrag(byte action, BlockPos anchorPos, byte axisOrdinal, byte targetStep) {
        void encode(FriendlyByteBuf buf) {
            buf.writeByte(action);
            if (action == TERRAIN_DRAG_START) {
                buf.writeBlockPos(anchorPos);
            } else if (action == TERRAIN_DRAG_STEP) {
                buf.writeByte(axisOrdinal);
                buf.writeByte(targetStep);
            }
        }

        static TerrainDrag decode(FriendlyByteBuf buf) {
            byte action = buf.readByte();
            BlockPos pos = action == TERRAIN_DRAG_START ? buf.readBlockPos() : BlockPos.ZERO;
            byte axis = action == TERRAIN_DRAG_STEP ? buf.readByte() : 1;
            byte step = action == TERRAIN_DRAG_STEP ? buf.readByte() : 0;
            return new TerrainDrag(action, pos, axis, step);
        }
    }

    /**
     * 注册琴·葛蕾网络通道的全部消息编解码器与处理器。
     */
    public static synchronized void register() {
        if (registered) {
            return;
        }
        registered = true;

        CHANNEL.registerMessage(
                0,
                AimState.class,
                (msg, buf) -> buf.writeBoolean(msg.aiming()),
                buf -> new AimState(buf.readBoolean()),
                (msg, ctxSupplier) -> {
                    var ctx = ctxSupplier.get();
                    ServerPlayer sender = ctx.getSender();
                    if (sender != null) {
                        ctx.enqueueWork(() -> JeanGreyTelekinesis.handleAimState(sender, msg.aiming()));
                    }
                    ctx.setPacketHandled(true);
                },
                Optional.of(NetworkDirection.PLAY_TO_SERVER));

        CHANNEL.registerMessage(
                1,
                PrimaryAction.class,
                (msg, buf) -> {},
                buf -> new PrimaryAction(),
                (msg, ctxSupplier) -> {
                    var ctx = ctxSupplier.get();
                    ServerPlayer sender = ctx.getSender();
                    if (sender != null) {
                        ctx.enqueueWork(() -> JeanGreyTelekinesis.handlePrimaryAction(sender));
                    }
                    ctx.setPacketHandled(true);
                },
                Optional.of(NetworkDirection.PLAY_TO_SERVER));

        CHANNEL.registerMessage(
                2,
                AdjustDistance.class,
                (msg, buf) -> buf.writeByte(msg.delta()),
                buf -> new AdjustDistance(buf.readByte()),
                (msg, ctxSupplier) -> {
                    var ctx = ctxSupplier.get();
                    ServerPlayer sender = ctx.getSender();
                    if (sender != null) {
                        ctx.enqueueWork(() -> JeanGreyTelekinesis.handleAdjustDistance(sender, msg.delta()));
                    }
                    ctx.setPacketHandled(true);
                },
                Optional.of(NetworkDirection.PLAY_TO_SERVER));

        CHANNEL.registerMessage(
                3,
                SyncState.class,
                SyncState::encode,
                SyncState::decode,
                (msg, ctxSupplier) -> {
                    var ctx = ctxSupplier.get();
                    ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(
                            Dist.CLIENT, () -> () -> ClientBridge.receiveSync(msg)));
                    ctx.setPacketHandled(true);
                },
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));

        CHANNEL.registerMessage(
                4,
                BurstFx.class,
                BurstFx::encode,
                BurstFx::decode,
                (msg, ctxSupplier) -> {
                    var ctx = ctxSupplier.get();
                    ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(
                            Dist.CLIENT, () -> () -> ClientBridge.receiveBurst(msg)));
                    ctx.setPacketHandled(true);
                },
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));

        CHANNEL.registerMessage(
                5,
                ProjectileSync.class,
                ProjectileSync::encode,
                ProjectileSync::decode,
                (msg, ctxSupplier) -> {
                    var ctx = ctxSupplier.get();
                    ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(
                            Dist.CLIENT, () -> () -> ClientBridge.receiveProjectile(msg)));
                    ctx.setPacketHandled(true);
                },
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));

        CHANNEL.registerMessage(
                6,
                CastAction.class,
                CastAction::encode,
                CastAction::decode,
                (msg, ctxSupplier) -> {
                    var ctx = ctxSupplier.get();
                    ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(
                            Dist.CLIENT, () -> () -> ClientBridge.receiveCastAction(msg)));
                    ctx.setPacketHandled(true);
                },
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));

        CHANNEL.registerMessage(
                7,
                TerrainDrag.class,
                TerrainDrag::encode,
                TerrainDrag::decode,
                (msg, ctxSupplier) -> {
                    var ctx = ctxSupplier.get();
                    ServerPlayer sender = ctx.getSender();
                    if (sender != null) {
                        ctx.enqueueWork(() -> JeanGreyTelekinesis.handleTerrainDrag(
                                sender, msg.action(), msg.anchorPos(), msg.axisOrdinal(), msg.targetStep()));
                    }
                    ctx.setPacketHandled(true);
                },
                Optional.of(NetworkDirection.PLAY_TO_SERVER));

        CHANNEL.registerMessage(
                8,
                TerrainSlideFx.class,
                TerrainSlideFx::encode,
                TerrainSlideFx::decode,
                (msg, ctxSupplier) -> {
                    var ctx = ctxSupplier.get();
                    ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(
                            Dist.CLIENT, () -> () -> ClientBridge.receiveTerrainSlide(msg)));
                    ctx.setPacketHandled(true);
                },
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));

        CHANNEL.registerMessage(
                9,
                FlightSync.class,
                FlightSync::encode,
                FlightSync::decode,
                (msg, ctxSupplier) -> {
                    var ctx = ctxSupplier.get();
                    ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(
                            Dist.CLIENT, () -> () -> ClientBridge.receiveFlight(msg)));
                    ctx.setPacketHandled(true);
                },
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));

        CHANNEL.registerMessage(
                10,
                SwarmState.class,
                (msg, buf) -> buf.writeBoolean(msg.active()),
                buf -> new SwarmState(buf.readBoolean()),
                (msg, ctxSupplier) -> {
                    var ctx = ctxSupplier.get();
                    ServerPlayer sender = ctx.getSender();
                    if (sender != null) {
                        ctx.enqueueWork(() -> JeanGreyTelekinesis.handleSwarmState(sender, msg.active()));
                    }
                    ctx.setPacketHandled(true);
                },
                Optional.of(NetworkDirection.PLAY_TO_SERVER));

        CHANNEL.registerMessage(
                11,
                MindScrambleSync.class,
                MindScrambleSync::encode,
                MindScrambleSync::decode,
                (msg, ctxSupplier) -> {
                    var ctx = ctxSupplier.get();
                    ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(
                            Dist.CLIENT, () -> () -> ClientBridge.receiveMindScramble(msg)));
                    ctx.setPacketHandled(true);
                },
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));

        CHANNEL.registerMessage(
                12,
                GravityWellSync.class,
                GravityWellSync::encode,
                GravityWellSync::decode,
                (msg, ctxSupplier) -> {
                    var ctx = ctxSupplier.get();
                    ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(
                            Dist.CLIENT, () -> () -> ClientBridge.receiveGravityWell(msg)));
                    ctx.setPacketHandled(true);
                },
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    /**
     * 向服务端上报当前客户端的右键念力引导状态。
     *
     * @param aiming 是否处于按住右键瞄准状态
     */
    public static void sendAimState(boolean aiming) {
        CHANNEL.sendToServer(new AimState(aiming));
    }

    /**
     * 向服务端上报形态二左键体素洪流开关状态。
     */
    public static void sendSwarmState(boolean active) {
        CHANNEL.sendToServer(new SwarmState(active));
    }

    /**
     * 向服务端发送左键操作请求（分裂方块、发射受控实体、单发方块或连发 4 块）。
     */
    public static void sendPrimaryAction() {
        CHANNEL.sendToServer(new PrimaryAction());
    }

    /**
     * 向服务端发送实体控物时的滚轮距离调整增量。
     *
     * @param delta 正值推远、负值拉近
     */
    public static void sendAdjustDistance(int delta) {
        byte clamped = (byte) Math.max(-1, Math.min(1, delta));
        if (clamped != 0) {
            CHANNEL.sendToServer(new AdjustDistance(clamped));
        }
    }

    /**
     * 向服务端请求开始空手左键地形提拉会话。
     *
     * @param anchorPos 初始选中的合法方块坐标
     */
    public static void sendTerrainDragStart(BlockPos anchorPos) {
        if (anchorPos != null) {
            CHANNEL.sendToServer(new TerrainDrag(TERRAIN_DRAG_START, anchorPos.immutable(), (byte) 1, (byte) 0));
        }
    }

    /**
     * 向服务端请求将当前地形提拉沿指定轴向推进至目标有符号档位（正值拉出、负值反向/向内回缩）。
     *
     * @param axis 锁定的主轴（X、Y 或 Z）
     * @param signedStep 目标有符号档位（-{@link JeanGrey#TERRAIN_PULL_MAX_HEIGHT} 至 +{@link JeanGrey#TERRAIN_PULL_MAX_HEIGHT}）
     */
    public static void sendTerrainDragStep(Direction.Axis axis, int signedStep) {
        if (axis == null) {
            return;
        }
        int clamped = Math.max(-JeanGrey.TERRAIN_PULL_MAX_HEIGHT, Math.min(JeanGrey.TERRAIN_PULL_MAX_HEIGHT, signedStep));
        CHANNEL.sendToServer(new TerrainDrag(TERRAIN_DRAG_STEP, BlockPos.ZERO, (byte) axis.ordinal(), (byte) clamped));
    }

    /**
     * 向服务端通知结束当前地形提拉会话。
     */
    public static void sendTerrainDragEnd() {
        CHANNEL.sendToServer(new TerrainDrag(TERRAIN_DRAG_END, BlockPos.ZERO, (byte) 1, (byte) 0));
    }

    /**
     * 向服务端请求（形态二）：达到提拉上限后继续提拉，将提拉出的地形块碎裂收集为体素弹药。
     */
    public static void sendTerrainDragShatter() {
        CHANNEL.sendToServer(new TerrainDrag(TERRAIN_DRAG_SHATTER, BlockPos.ZERO, (byte) 1, (byte) 0));
    }

    /**
     * 向正在追踪该玩家的所有客户端（包含自身）广播完整念力状态。
     */
    static void broadcastState(ServerPlayer actor, SyncState state) {
        if (actor == null || actor.connection == null) {
            return;
        }
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> actor), state);
    }

    /**
     * 向单个观察者补发目标玩家的念力状态（用于新进入视野时的联机同步）。
     */
    static void sendStateTo(ServerPlayer viewer, SyncState state) {
        if (viewer == null || viewer.connection == null) {
            return;
        }
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> viewer), state);
    }

    /**
     * 向附近玩家发送一次性分裂、消散或命中爆裂粒子特效包。
     */
    static void broadcastBurst(ServerLevel level, double x, double y, double z, int blockStateId, byte kind) {
        CHANNEL.send(
                PacketDistributor.NEAR.with(() -> new PacketDistributor.TargetPoint(x, y, z, 48.0, level.dimension())),
                new BurstFx(level.dimension().location(), x, y, z, blockStateId, kind));
    }

    /**
     * 向附近玩家广播方块弹幕的发射或结束事件（单块或多块拼接）。
     */
    static void broadcastProjectile(
            ServerLevel level,
            int projectileId,
            int ownerEntityId,
            int shardSlot,
            int[] blockStateIds,
            Vec3 pos,
            Vec3 vel,
            boolean ended) {
        CHANNEL.send(
                PacketDistributor.NEAR.with(() -> new PacketDistributor.TargetPoint(pos.x, pos.y, pos.z, 64.0, level.dimension())),
                new ProjectileSync(
                        level.dimension().location(),
                        projectileId,
                        ownerEntityId,
                        (byte) shardSlot,
                        blockStateIds == null ? new int[0] : blockStateIds,
                        pos.x,
                        pos.y,
                        pos.z,
                        vel.x,
                        vel.y,
                        vel.z,
                        ended));
    }

    /**
     * 向追踪该玩家的所有客户端（含自身）广播念力发射动作。
     */
    static void broadcastCastAction(ServerPlayer actor, byte kind) {
        if (actor == null || actor.connection == null) {
            return;
        }
        CHANNEL.send(
                PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> actor),
                new CastAction(actor.getUUID(), actor.getId(), actor.level().dimension().location(), kind));
    }

    /**
     * 向附近玩家广播地形向内收缩/回推时的平滑滑移视觉过渡包。
     */
    static void broadcastTerrainSlide(ServerLevel level, BlockPos fromPos, Direction moveDir, int blockStateId, int delayTicks) {
        Vec3 center = Vec3.atCenterOf(fromPos);
        CHANNEL.send(
                PacketDistributor.NEAR.with(() -> new PacketDistributor.TargetPoint(center.x, center.y, center.z, 48.0, level.dimension())),
                new TerrainSlideFx(
                        level.dimension().location(),
                        fromPos.immutable(),
                        (byte) moveDir.get3DDataValue(),
                        blockStateId,
                        (byte) Math.max(0, Math.min(3, delayTicks))));
    }

    /**
     * 向追踪该玩家的所有客户端（含自身）广播念力飞行状态。
     */
    static void broadcastFlightState(ServerPlayer actor, boolean flying) {
        if (actor == null || actor.connection == null) {
            return;
        }
        CHANNEL.send(
                PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> actor),
                new FlightSync(actor.getUUID(), actor.getId(), actor.level().dimension().location(), flying));
    }

    /**
     * 向新进入视野的单个观察者补发目标玩家的念力飞行状态。
     */
    static void sendFlightStateTo(ServerPlayer viewer, ServerPlayer actor, boolean flying) {
        if (viewer == null || viewer.connection == null || actor == null) {
            return;
        }
        CHANNEL.send(
                PacketDistributor.PLAYER.with(() -> viewer),
                new FlightSync(actor.getUUID(), actor.getId(), actor.level().dimension().location(), flying));
    }

    /**
     * 向目标附近客户端（及目标自身）广播「心灵错乱」状态。
     */
    static void broadcastMindScramble(
            ServerLevel level,
            net.minecraft.world.entity.LivingEntity target,
            int remainingTicks,
            int totalTicks,
            boolean blockedByHelmet) {
        if (level == null || target == null) {
            return;
        }
        MindScrambleSync msg = new MindScrambleSync(
                level.dimension().location(), target.getId(), remainingTicks, totalTicks, blockedByHelmet);
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> target), msg);
    }

    /**
     * 向单个玩家发送「心灵错乱」状态（用于清理或新追踪同步）。
     */
    static void sendMindScrambleTo(
            ServerPlayer viewer,
            ResourceLocation dimension,
            int targetEntityId,
            int remainingTicks,
            int totalTicks) {
        if (viewer == null || viewer.connection == null) {
            return;
        }
        CHANNEL.send(
                PacketDistributor.PLAYER.with(() -> viewer),
                new MindScrambleSync(dimension, targetEntityId, remainingTicks, totalTicks, false));
    }

    /**
     * 向附近玩家广播「念力重压场」生成、刷新或移除。
     */
    static void broadcastGravityWell(
            ServerLevel level,
            int wellId,
            int ownerEntityId,
            Vec3 center,
            float radius,
            int remainingTicks,
            int totalTicks,
            boolean removed) {
        if (level == null || center == null) {
            return;
        }
        CHANNEL.send(
                PacketDistributor.NEAR.with(() -> new PacketDistributor.TargetPoint(
                        center.x, center.y, center.z, 64.0, level.dimension())),
                new GravityWellSync(
                        wellId,
                        level.dimension().location(),
                        ownerEntityId,
                        center.x,
                        center.y,
                        center.z,
                        radius,
                        remainingTicks,
                        totalTicks,
                        removed));
    }

    /**
     * 向单个玩家补发「念力重压场」快照（用于登录或进入范围同步）。
     */
    static void sendGravityWellTo(
            ServerPlayer viewer,
            int wellId,
            ResourceLocation dimension,
            int ownerEntityId,
            Vec3 center,
            float radius,
            int remainingTicks,
            int totalTicks,
            boolean removed) {
        if (viewer == null || viewer.connection == null || center == null) {
            return;
        }
        CHANNEL.send(
                PacketDistributor.PLAYER.with(() -> viewer),
                new GravityWellSync(
                        wellId, dimension, ownerEntityId,
                        center.x, center.y, center.z,
                        radius, remainingTicks, totalTicks, removed));
    }

    /**
     * 隔离客户端类引用的私有桥接类，防止专用服务端触发客户端类加载。
     */
    private static final class ClientBridge {
        private static void receiveSync(SyncState state) {
            JeanGreyClient.receiveSync(state);
        }

        private static void receiveBurst(BurstFx fx) {
            JeanGreyClient.receiveBurst(fx);
        }

        private static void receiveProjectile(ProjectileSync sync) {
            JeanGreyClient.receiveProjectile(sync);
        }

        private static void receiveCastAction(CastAction action) {
            JeanGreyClient.receiveCastAction(action);
        }

        private static void receiveTerrainSlide(TerrainSlideFx fx) {
            JeanGreyClient.receiveTerrainSlide(fx);
        }

        private static void receiveFlight(FlightSync sync) {
            JeanGreyClient.receiveFlight(sync);
        }

        private static void receiveMindScramble(MindScrambleSync sync) {
            JeanGreyClient.receiveMindScramble(sync);
        }

        private static void receiveGravityWell(GravityWellSync sync) {
            JeanGreyClient.receiveGravityWell(sync);
        }
    }
}
