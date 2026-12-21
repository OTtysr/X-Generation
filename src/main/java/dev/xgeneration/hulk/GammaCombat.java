package dev.xgeneration.hulk;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingFallEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * 管理伽马变身后的 ARPG 式三段连击挥拳攻击（输入缓冲、命中帧判定、范围横扫击退）
 * 与强化跳跃 / 长按空格蓄力超级跳跃。
 *
 * <p>全部伤害、击退与跳跃速度均在服务端权威结算，客户端仅上报输入与播放对应 Blockbench 动画。
 */
public final class GammaCombat {
    /**
     * 完整单次重击时长（tick，17 tick = 0.85 秒，与 {@code animation.hulk.attack} 对齐）。
     */
    public static final int ATTACK_DURATION_TICKS = 17;

    /**
     * 蓄力超级跳跃达到满蓄所需时长（tick，32 tick = 1.6 秒，与 {@code animation.hulk.jump_charge} 对齐）。
     */
    public static final int MAX_CHARGE_TICKS = 32;

    /**
     * 右键蓄力拳达到满蓄所需时长（tick，30 tick = 1.5 秒）。
     */
    public static final int MAX_PUNCH_CHARGE_TICKS = 30;

    /**
     * 服务端按玩家 UUID 保存的当前攻击与蓄力状态。
     */
    private static final Map<UUID, ServerCombatState> SERVER_STATES = new ConcurrentHashMap<>();

    /**
     * 客户端按玩家 UUID 保存的已同步动作与蓄力状态。
     */
    private static final Map<UUID, ClientActionState> CLIENT_STATES = new ConcurrentHashMap<>();

    /**
     * 避免自发伤害触发 {@link AttackEntityEvent} 递归取消的线程标记。
     */
    private static final ThreadLocal<Boolean> APPLYING_DAMAGE = ThreadLocal.withInitial(() -> false);

    /**
     * 客户端动作同步回调，隔离公共类对客户端 {@code Minecraft} 类的直接依赖。
     */
    private static volatile ClientActionHandler clientHandler;

    private static SimpleChannel channel;

    private GammaCombat() {
    }

    /**
     * 接收服务端同步的连击/蓄力状态的客户端处理契约。
     */
    @FunctionalInterface
    public interface ClientActionHandler {
        /**
         * 将服务端同步的动作状态写入目标客户端实体。
         *
         * @param entityId 目标玩家实体网络 ID
         * @param attackSeq 单调递增的攻击序号
         * @param comboStep 当前连击段数（{@code 0..2}）
         * @param charging 是否处于长按空格跳跃蓄力
         * @param charge 归一化跳跃蓄力比例（{@code 0.0F..1.0F}）
         * @param punchCharging 是否处于长按右键蓄力拳
         * @param punchCharge 归一化蓄力拳比例（{@code 0.0F..1.0F}）
         * @param chargedRelease 当前攻击序号是否为释放蓄力拳
         */
        void accept(
            int entityId, int attackSeq, int comboStep,
            boolean charging, float charge,
            boolean punchCharging, float punchCharge, boolean chargedRelease,
            boolean holding, float throwCharge, int slamState, boolean chargeRush, boolean roaring
        );
    }

    /**
     * 注册客户端动作同步回调（仅客户端初始化调用）。
     */
    public static void setClientHandler(ClientActionHandler handler) {
        clientHandler = handler;
    }

    /**
     * 将服务端同步的动作数据写入指定客户端玩家。
     */
    public static void applyClientAction(
        Player player, int attackSeq, int comboStep,
        boolean charging, float charge,
        boolean punchCharging, float punchCharge, boolean chargedRelease,
        boolean holding, float throwCharge, int slamState, boolean chargeRush, boolean roaring
    ) {
        ClientActionState state = CLIENT_STATES.computeIfAbsent(player.getUUID(), ignored -> new ClientActionState());
        state.attackSeq = attackSeq;
        state.comboStep = comboStep;
        state.charging = charging;
        state.charge = Mth.clamp(charge, 0F, 1.0F);
        state.punchCharging = punchCharging;
        state.punchCharge = Mth.clamp(punchCharge, 0F, 1.0F);
        state.chargedRelease = chargedRelease;
        state.holding = holding;
        state.throwCharge = Mth.clamp(throwCharge, 0F, 1.0F);
        state.slamState = slamState;
        state.chargeRush = chargeRush;
        state.roaring = roaring;
    }

    /**
     * 由服务端广播伽马怒吼状态，供 {@code GammaBodyClient} 切换仰天咆哮动作。
     */
    static void syncRoaring(ServerPlayer player, boolean roaring) {
        ServerCombatState state = SERVER_STATES.computeIfAbsent(player.getUUID(), ignored -> new ServerCombatState());
        state.roaring = roaring;
        syncAction(player, state);
    }

    /**
     * 由服务端广播浩克冲撞状态，供 {@code GammaBodyClient} 切换肩撞冲锋动作。
     */
    static void syncChargeRush(ServerPlayer player, boolean chargeRush) {
        ServerCombatState state = SERVER_STATES.computeIfAbsent(player.getUUID(), ignored -> new ServerCombatState());
        state.chargeRush = chargeRush;
        syncAction(player, state);
    }

    /**
     * 由服务端广播抓取举起与投掷蓄力状态，供 {@code GammaBodyClient} 抬起浩克双臂。
     */
    static void syncHoldingState(ServerPlayer player, boolean holding, float throwCharge) {
        ServerCombatState state = SERVER_STATES.computeIfAbsent(player.getUUID(), ignored -> new ServerCombatState());
        state.holding = holding;
        state.throwCharge = Mth.clamp(throwCharge, 0F, 1.0F);
        syncAction(player, state);
    }

    /**
     * 由服务端广播砸地技能动作阶段，供 {@code GammaBodyClient} 混合高举、俯冲与砸地动作。
     */
    static void syncSlamState(ServerPlayer player, int slamState) {
        ServerCombatState state = SERVER_STATES.computeIfAbsent(player.getUUID(), ignored -> new ServerCombatState());
        state.slamState = slamState;
        syncAction(player, state);
    }

    /**
     * 在公共网络通道上注册战斗与跳跃同步包，并挂载 Forge 公共事件监听器。
     *
     * @param networkChannel {@link GammaPower} 创建的轻量通道
     */
    public static void register(SimpleChannel networkChannel) {
        channel = networkChannel;
        networkChannel.registerMessage(
            1,
            HulkAttackPacket.class,
            HulkAttackPacket::encode,
            HulkAttackPacket::decode,
            GammaCombat::handleAttackPacket,
            Optional.of(NetworkDirection.PLAY_TO_SERVER)
        );
        networkChannel.registerMessage(
            2,
            HulkLeapPacket.class,
            HulkLeapPacket::encode,
            HulkLeapPacket::decode,
            GammaCombat::handleLeapPacket,
            Optional.of(NetworkDirection.PLAY_TO_SERVER)
        );
        networkChannel.registerMessage(
            3,
            HulkChargePacket.class,
            HulkChargePacket::encode,
            HulkChargePacket::decode,
            GammaCombat::handleChargePacket,
            Optional.of(NetworkDirection.PLAY_TO_SERVER)
        );
        networkChannel.registerMessage(
            4,
            HulkActionSyncPacket.class,
            HulkActionSyncPacket::encode,
            HulkActionSyncPacket::decode,
            GammaCombat::handleActionSync,
            Optional.of(NetworkDirection.PLAY_TO_CLIENT)
        );
        networkChannel.registerMessage(
            5,
            HulkPunchChargePacket.class,
            HulkPunchChargePacket::encode,
            HulkPunchChargePacket::decode,
            GammaCombat::handlePunchChargePacket,
            Optional.of(NetworkDirection.PLAY_TO_SERVER)
        );
        networkChannel.registerMessage(
            6,
            HulkPunchReleasePacket.class,
            HulkPunchReleasePacket::encode,
            HulkPunchReleasePacket::decode,
            GammaCombat::handlePunchReleasePacket,
            Optional.of(NetworkDirection.PLAY_TO_SERVER)
        );
        MinecraftForge.EVENT_BUS.addListener(GammaCombat::onPlayerTick);
        MinecraftForge.EVENT_BUS.addListener(GammaCombat::onAttackEntity);
        MinecraftForge.EVENT_BUS.addListener(GammaCombat::onLivingFall);
        MinecraftForge.EVENT_BUS.addListener(GammaCombat::onPlayerLoggedOut);
    }

    /**
     * 判断玩家是否已基本完成伽马变身（>= 84% 进度），可触发 ARPG 重击与强化跳跃。
     */
    public static boolean isFullyTransformed(Player player) {
        return GammaPower.getProgress(player) >= 42;
    }

    /**
     * 客户端请求发起或缓冲一次 ARPG 浩克重击。
     */
    public static void sendClientAttack() {
        if (channel != null) {
            channel.sendToServer(new HulkAttackPacket());
        }
    }

    /**
     * 客户端请求执行一次普通强化跳跃或蓄力超级跳跃。
     *
     * @param charge 归一化蓄力比例（{@code 0.0F} 为短按强化跳，{@code 1.0F} 为满蓄超级跳）
     */
    public static void sendClientLeap(float charge) {
        if (channel != null) {
            channel.sendToServer(new HulkLeapPacket(Mth.clamp(charge, 0F, 1.0F)));
        }
    }

    /**
     * 客户端同步当前是否正在长按空格蓄力跳跃（供多人旁观者同步播放 {@code jump_charge} 动作）。
     */
    public static void sendClientCharge(boolean charging, float charge) {
        if (channel != null) {
            channel.sendToServer(new HulkChargePacket(charging, Mth.clamp(charge, 0F, 1.0F)));
        }
    }

    /**
     * 读取指定玩家在客户端已同步的最新动作状态（无记录时返回 {@code null}）。
     */
    public static ClientActionState getClientState(Player player) {
        return CLIENT_STATES.get(player.getUUID());
    }

    /**
     * 在客户端本地立即写入跳跃蓄力状态以消除网络回包延迟。
     */
    public static void setLocalCharging(Player player, boolean charging, float charge) {
        ClientActionState state = CLIENT_STATES.computeIfAbsent(player.getUUID(), ignored -> new ClientActionState());
        state.charging = charging;
        state.charge = Mth.clamp(charge, 0F, 1.0F);
    }

    /**
     * 客户端同步当前右键蓄力拳状态。
     */
    public static void sendClientPunchCharge(boolean charging, float charge) {
        if (channel != null) {
            channel.sendToServer(new HulkPunchChargePacket(charging, Mth.clamp(charge, 0F, 1.0F)));
        }
    }

    /**
     * 客户端松开右键释放蓄力拳。
     */
    public static void sendClientPunchRelease(float charge) {
        if (channel != null) {
            channel.sendToServer(new HulkPunchReleasePacket(Mth.clamp(charge, 0F, 1.0F)));
        }
    }

    /**
     * 在客户端本地立即写入右键蓄力拳状态以消除网络回包延迟。
     */
    public static void setLocalPunchCharging(Player player, boolean charging, float charge) {
        ClientActionState state = CLIENT_STATES.computeIfAbsent(player.getUUID(), ignored -> new ClientActionState());
        state.punchCharging = charging;
        state.punchCharge = Mth.clamp(charge, 0F, 1.0F);
    }

    /**
     * 清理客户端登出后的动作缓存。
     */
    public static void clearClientStates() {
        CLIENT_STATES.clear();
    }

    private static void handleAttackPacket(HulkAttackPacket packet, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null || player.isSpectator() || !isFullyTransformed(player)) {
                return;
            }
            ServerCombatState state = SERVER_STATES.computeIfAbsent(player.getUUID(), ignored -> new ServerCombatState());
            if (state.attackTicks <= 0) {
                startAttack(player, state);
            } else if (state.attackTicks <= 13) {
                // 动作中后段接受输入缓冲，在收招窗口自动衔接下一段连击。
                state.buffered = true;
            }
        });
        ctx.setPacketHandled(true);
    }

    private static void startAttack(ServerPlayer player, ServerCombatState state) {
        long now = player.level().getGameTime();
        int nextStep = (now - state.lastAttackEndTick <= 20L) ? ((state.comboStep + 1) % 3) : 0;
        state.comboStep = nextStep;
        state.attackTicks = ATTACK_DURATION_TICKS;
        state.hitTickRemaining = ATTACK_DURATION_TICKS - 7;
        state.chargedRelease = false;
        state.releaseCharge = 0F;
        state.hitFired = false;
        state.buffered = false;
        state.attackSeq++;
        player.swing(InteractionHand.MAIN_HAND, true);
        syncAction(player, state);
    }

    private static void handlePunchChargePacket(HulkPunchChargePacket packet, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null) {
                return;
            }
            ServerCombatState state = SERVER_STATES.computeIfAbsent(player.getUUID(), ignored -> new ServerCombatState());
            boolean allowed = isFullyTransformed(player) && !player.isSpectator()
                && player.getMainHandItem().isEmpty() && !state.charging;
            boolean wasFull = state.punchCharge >= 0.99F;
            state.punchCharging = allowed && packet.charging;
            state.punchCharge = allowed ? Mth.clamp(packet.charge, 0F, 1.0F) : 0F;
            if (state.punchCharging) {
                ServerLevel level = player.serverLevel();
                if (player.tickCount % 3 == 0 && state.punchCharge > 0.08F) {
                    Vec3 look = player.getLookAngle();
                    double rx = -look.z * 0.55;
                    double rz = look.x * 0.55;
                    level.sendParticles(
                        state.punchCharge >= 0.95F ? ParticleTypes.CRIT : ParticleTypes.HAPPY_VILLAGER,
                        player.getX() + rx, player.getY() + 1.45, player.getZ() + rz,
                        2, 0.18, 0.18, 0.18, 0.02
                    );
                }
                if (!wasFull && state.punchCharge >= 0.99F) {
                    level.playSound(null, player.getX(), player.getY(), player.getZ(),
                        SoundEvents.PLAYER_ATTACK_STRONG, SoundSource.PLAYERS, 0.65F, 0.52F);
                }
            }
            syncAction(player, state);
        });
        ctx.setPacketHandled(true);
    }

    private static void handlePunchReleasePacket(HulkPunchReleasePacket packet, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null || player.isSpectator() || !isFullyTransformed(player)) {
                return;
            }
            ServerCombatState state = SERVER_STATES.computeIfAbsent(player.getUUID(), ignored -> new ServerCombatState());
            float charge = Mth.clamp(packet.charge, 0F, 1.0F);
            state.punchCharging = false;
            state.punchCharge = 0F;
            // 从蓄力起手帧（0.15s）直接挥出重拳，第 4 tick（0.20s）即达拳峰命中。
            state.comboStep = 0;
            state.attackTicks = 14;
            state.hitTickRemaining = 10;
            state.chargedRelease = true;
            state.releaseCharge = charge;
            state.hitFired = false;
            state.buffered = false;
            state.attackSeq++;
            player.swing(InteractionHand.MAIN_HAND, true);
            syncAction(player, state);
        });
        ctx.setPacketHandled(true);
    }

    private static void handleLeapPacket(HulkLeapPacket packet, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null || player.isSpectator() || !isFullyTransformed(player)) {
                return;
            }
            if (!player.onGround() || player.getAbilities().flying || player.isInWater() || player.isPassenger()) {
                return;
            }
            float charge = Mth.clamp(packet.charge, 0F, 1.0F);
            ServerCombatState state = SERVER_STATES.computeIfAbsent(player.getUUID(), ignored -> new ServerCombatState());
            state.charging = false;
            state.charge = 0F;
            syncAction(player, state);

            // 短按空格也有明显浩克弹跳高度与前跃距离；满蓄则发射大跨度超级跳跃。
            double upVel = Mth.lerp(charge, 0.68F, 1.28F);
            double fwdVel = Mth.lerp(charge, 0.40F, 1.38F);
            Vec3 look = player.getLookAngle();
            double hLen = Math.hypot(look.x, look.z);
            double fx = hLen > 0.001 ? look.x / hLen : 0.0;
            double fz = hLen > 0.001 ? look.z / hLen : 0.0;
            Vec3 current = player.getDeltaMovement();
            player.setDeltaMovement(current.x * 0.35 + fx * fwdVel, upVel, current.z * 0.35 + fz * fwdVel);
            player.hurtMarked = true;
            player.fallDistance = 0F;
            player.causeFoodExhaustion(0.15F + 0.35F * charge);

            ServerLevel level = player.serverLevel();
            level.playSound(
                null, player.getX(), player.getY(), player.getZ(),
                charge >= 0.4F ? SoundEvents.GENERIC_EXPLODE : SoundEvents.PLAYER_ATTACK_SWEEP,
                SoundSource.PLAYERS,
                charge >= 0.4F ? 0.55F + 0.35F * charge : 0.55F,
                charge >= 0.4F ? 0.72F : 0.68F
            );
            int burst = 10 + Math.round(charge * 26);
            level.sendParticles(
                ParticleTypes.CAMPFIRE_COSY_SMOKE,
                player.getX(), player.getY() + 0.15, player.getZ(),
                burst, 0.45 + 0.55 * charge, 0.08, 0.45 + 0.55 * charge, 0.06 + 0.08 * charge
            );
        });
        ctx.setPacketHandled(true);
    }

    private static void handleChargePacket(HulkChargePacket packet, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null) {
                return;
            }
            ServerCombatState state = SERVER_STATES.computeIfAbsent(player.getUUID(), ignored -> new ServerCombatState());
            boolean allowed = isFullyTransformed(player) && player.onGround()
                && !player.getAbilities().flying && !player.isInWater();
            state.charging = allowed && packet.charging;
            state.charge = allowed ? Mth.clamp(packet.charge, 0F, 1.0F) : 0F;
            if (state.charging && state.charge > 0.1F && player.tickCount % 4 == 0) {
                player.serverLevel().sendParticles(
                    ParticleTypes.HAPPY_VILLAGER,
                    player.getX(), player.getY() + 0.25, player.getZ(),
                    3, 0.45, 0.1, 0.45, 0.02
                );
            }
            syncAction(player, state);
        });
        ctx.setPacketHandled(true);
    }

    private static void handleActionSync(HulkActionSyncPacket packet, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ClientActionHandler handler = clientHandler;
            if (handler != null) {
                handler.accept(
                    packet.entityId, packet.attackSeq, packet.comboStep,
                    packet.charging, packet.charge,
                    packet.punchCharging, packet.punchCharge, packet.chargedRelease,
                    packet.holding, packet.throwCharge, packet.slamState, packet.chargeRush, packet.roaring
                );
            }
        });
        ctx.setPacketHandled(true);
    }

    private static void syncAction(ServerPlayer player, ServerCombatState state) {
        channel.send(
            PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> player),
            new HulkActionSyncPacket(
                player.getId(), state.attackSeq, state.comboStep,
                state.charging, state.charge,
                state.punchCharging, state.punchCharge, state.chargedRelease,
                state.holding, state.throwCharge, state.slamState, state.chargeRush, state.roaring
            )
        );
    }

    private static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player)) {
            return;
        }
        ServerCombatState state = SERVER_STATES.get(player.getUUID());
        if (state == null) {
            return;
        }
        if (state.charging) {
            if (!isFullyTransformed(player) || !player.onGround() || player.getAbilities().flying) {
                state.charging = false;
                state.charge = 0F;
                syncAction(player, state);
            } else {
                // 蓄力蹲伏期间在服务端收住水平位移，防止滑步。
                Vec3 v = player.getDeltaMovement();
                if (Math.hypot(v.x, v.z) > 0.005) {
                    player.setDeltaMovement(v.x * 0.15, v.y, v.z * 0.15);
                    player.hurtMarked = true;
                }
            }
        }
        if (state.punchCharging && (!isFullyTransformed(player) || !player.getMainHandItem().isEmpty() || state.charging)) {
            state.punchCharging = false;
            state.punchCharge = 0F;
            syncAction(player, state);
        }
        if (state.attackTicks <= 0) {
            return;
        }
        state.attackTicks--;
        // 普通连击在 0.35s（第 7 tick）命中；蓄力拳从蓄势姿态挥出，第 4 tick 命中。
        if (!state.hitFired && state.attackTicks == state.hitTickRemaining) {
            state.hitFired = true;
            if (state.chargedRelease) {
                executeChargedPunchImpact(player, state.releaseCharge);
            } else {
                executeImpact(player, state.comboStep);
            }
        }
        // 在收招窗口（剩余 4 tick）优先衔接已缓冲的下一段连击。
        if (state.buffered && state.attackTicks <= 4) {
            state.lastAttackEndTick = player.level().getGameTime();
            startAttack(player, state);
        } else if (state.attackTicks == 0) {
            state.chargedRelease = false;
            state.lastAttackEndTick = player.level().getGameTime();
        }
    }

    private static void executeChargedPunchImpact(ServerPlayer player, float charge) {
        if (!isFullyTransformed(player)) {
            return;
        }
        Vec3 look = player.getLookAngle();
        double hLen = Math.hypot(look.x, look.z);
        double fx = hLen > 0.001 ? look.x / hLen : 0.0;
        double fz = hLen > 0.001 ? look.z / hLen : 0.0;

        // 释放蓄力拳向前猛冲一段距离。
        double lunge = Mth.lerp(charge, 0.35F, 0.82F);
        Vec3 vel = player.getDeltaMovement();
        player.setDeltaMovement(vel.x * 0.3 + fx * lunge, Math.max(vel.y, 0.08), vel.z * 0.3 + fz * lunge);
        player.hurtMarked = true;

        double reach = Mth.lerp(charge, 2.2F, 2.6F);
        double radius = Mth.lerp(charge, 2.1F, 2.8F);
        Vec3 center = player.position().add(fx * reach, 1.25, fz * reach);
        AABB hitbox = new AABB(
            center.x - radius, center.y - 1.6, center.z - radius,
            center.x + radius, center.y + 1.6, center.z + radius
        );
        float damage = Mth.lerp(charge, 14.0F, 32.0F);
        double knockback = Mth.lerp(charge, 1.40F, 2.85F);
        double lift = Mth.lerp(charge, 0.45F, 0.90F);

        ServerLevel level = player.serverLevel();
        List<LivingEntity> targets = level.getEntitiesOfClass(
            LivingEntity.class,
            hitbox,
            entity -> entity != player && entity.isAlive() && !entity.isSpectator() && !player.isAlliedTo(entity)
        );
        APPLYING_DAMAGE.set(true);
        try {
            for (LivingEntity target : targets) {
                Vec3 toTarget = target.position().subtract(player.position());
                double distH = Math.hypot(toTarget.x, toTarget.z);
                if (distH > 4.8 + charge * 0.8) {
                    continue;
                }
                double dot = distH > 0.001 ? (toTarget.x * fx + toTarget.z * fz) / distH : 1.0;
                if (dot < -0.15) {
                    continue;
                }
                if (target.hurt(level.damageSources().playerAttack(player), damage)) {
                    double kx = distH > 0.001 ? toTarget.x / distH : fx;
                    double kz = distH > 0.001 ? toTarget.z / distH : fz;
                    Vec3 tVel = target.getDeltaMovement();
                    target.setDeltaMovement(tVel.x * 0.2 + kx * knockback, Math.max(tVel.y, lift), tVel.z * 0.2 + kz * knockback);
                    target.hurtMarked = true;
                    level.sendParticles(
                        ParticleTypes.CRIT,
                        target.getX(), target.getY() + target.getBbHeight() * 0.55, target.getZ(),
                        12 + Math.round(charge * 16), 0.45, 0.35, 0.45, 0.18
                    );
                }
            }
        } finally {
            APPLYING_DAMAGE.remove();
        }

        GammaVfx.broadcast(level, GammaVfx.VFX_GAMMA_PUNCH, center.x, center.y, center.z, Mth.lerp(charge, 0.85F, 1.35F));
        level.playSound(null, center.x, center.y, center.z, SoundEvents.GENERIC_EXPLODE, SoundSource.PLAYERS,
            0.55F + 0.55F * charge, 0.62F - 0.10F * charge);
        level.playSound(null, center.x, center.y, center.z, SoundEvents.PLAYER_ATTACK_STRONG, SoundSource.PLAYERS,
            0.95F, 0.55F);
    }

    private static void executeImpact(ServerPlayer player, int comboStep) {
        if (!isFullyTransformed(player)) {
            return;
        }
        boolean finisher = comboStep == 2;
        Vec3 look = player.getLookAngle();
        double hLen = Math.hypot(look.x, look.z);
        double fx = hLen > 0.001 ? look.x / hLen : 0.0;
        double fz = hLen > 0.001 ? look.z / hLen : 0.0;

        // ARPG 出拳前冲垫步，提升挥击打击感与追击手感。
        if (player.onGround() && !player.isCrouching()) {
            double lunge = finisher ? 0.36 : 0.22;
            Vec3 vel = player.getDeltaMovement();
            player.setDeltaMovement(vel.x * 0.4 + fx * lunge, vel.y, vel.z * 0.4 + fz * lunge);
            player.hurtMarked = true;
        }

        Vec3 center = player.position().add(fx * 2.1, 1.2, fz * 2.1);
        AABB hitbox = new AABB(
            center.x - 2.0, center.y - 1.4, center.z - 2.0,
            center.x + 2.0, center.y + 1.4, center.z + 2.0
        );
        float damage = finisher ? 16.0F : (comboStep == 1 ? 12.0F : 10.0F);
        double knockback = finisher ? 1.25 : 0.80;
        double lift = finisher ? 0.52 : 0.30;

        ServerLevel level = player.serverLevel();
        List<LivingEntity> targets = level.getEntitiesOfClass(
            LivingEntity.class,
            hitbox,
            entity -> entity != player && entity.isAlive() && !entity.isSpectator() && !player.isAlliedTo(entity)
        );
        boolean hitAny = false;
        APPLYING_DAMAGE.set(true);
        try {
            for (LivingEntity target : targets) {
                Vec3 toTarget = target.position().subtract(player.position());
                double distH = Math.hypot(toTarget.x, toTarget.z);
                if (distH > 4.2) {
                    continue;
                }
                double dot = distH > 0.001 ? (toTarget.x * fx + toTarget.z * fz) / distH : 1.0;
                if (dot < -0.2) {
                    continue;
                }
                boolean hurt = target.hurt(level.damageSources().playerAttack(player), damage);
                if (hurt) {
                    hitAny = true;
                    double kx = distH > 0.001 ? toTarget.x / distH : fx;
                    double kz = distH > 0.001 ? toTarget.z / distH : fz;
                    Vec3 tVel = target.getDeltaMovement();
                    target.setDeltaMovement(tVel.x * 0.25 + kx * knockback, Math.max(tVel.y, lift), tVel.z * 0.25 + kz * knockback);
                    target.hurtMarked = true;
                    level.sendParticles(
                        ParticleTypes.CRIT,
                        target.getX(), target.getY() + target.getBbHeight() * 0.55, target.getZ(),
                        finisher ? 14 : 7, 0.35, 0.3, 0.35, 0.12
                    );
                }
            }
        } finally {
            APPLYING_DAMAGE.remove();
        }

        level.playSound(
            null, center.x, center.y, center.z,
            hitAny ? SoundEvents.PLAYER_ATTACK_STRONG : SoundEvents.PLAYER_ATTACK_SWEEP,
            SoundSource.PLAYERS,
            finisher ? 0.95F : 0.72F,
            finisher ? 0.62F : (comboStep == 1 ? 0.78F : 0.72F)
        );
        if (finisher) {
            GammaVfx.broadcast(level, GammaVfx.VFX_GAMMA_PUNCH, center.x, center.y, center.z, 0.85F);
            level.playSound(null, center.x, center.y, center.z, SoundEvents.GENERIC_EXPLODE, SoundSource.PLAYERS, 0.42F, 0.75F);
        }
    }

    private static void onAttackEntity(AttackEntityEvent event) {
        if (APPLYING_DAMAGE.get()) {
            return;
        }
        Player player = event.getEntity();
        if (player.level().isClientSide || !(player instanceof ServerPlayer serverPlayer)) {
            return;
        }
        if (!isFullyTransformed(serverPlayer)) {
            return;
        }
        // 拦截原版“点一下立刻结算一次伤害”的机制，统一转交 ARPG 命中帧重击逻辑。
        event.setCanceled(true);
        ServerCombatState state = SERVER_STATES.computeIfAbsent(serverPlayer.getUUID(), ignored -> new ServerCombatState());
        if (state.attackTicks <= 0) {
            startAttack(serverPlayer, state);
        } else if (state.attackTicks <= 13) {
            state.buffered = true;
        }
    }

    private static void onLivingFall(LivingFallEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !isFullyTransformed(player)) {
            return;
        }
        if (GammaSlam.hasFallProtection(player) || GammaCharge.hasFallProtection(player)) {
            event.setDamageMultiplier(0F);
            return;
        }
        float distance = event.getDistance();
        if (distance <= 18.0F) {
            event.setDamageMultiplier(0F);
        } else {
            event.setDamageMultiplier(0.10F);
        }
        if (distance >= 4.5F) {
            ServerLevel level = player.serverLevel();
            level.playSound(
                null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.GENERIC_EXPLODE, SoundSource.PLAYERS,
                Math.min(0.75F, 0.25F + distance * 0.04F), 0.65F
            );
            level.sendParticles(
                ParticleTypes.CAMPFIRE_COSY_SMOKE,
                player.getX(), player.getY() + 0.1, player.getZ(),
                Math.min(28, 8 + Math.round(distance)), 0.7, 0.08, 0.7, 0.06
            );
        }
    }

    private static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        SERVER_STATES.remove(event.getEntity().getUUID());
    }

    /**
     * 向客户端展示简洁的跳跃蓄力百分比提示。
     */
    public static Component chargeText(float charge) {
        int percent = Math.round(Mth.clamp(charge, 0F, 1.0F) * 100);
        return Component.literal("§c红坦克蓄力跳 §e" + percent + "%");
    }

    /**
     * 向客户端展示简洁的右键蓄力拳百分比提示。
     */
    public static Component punchChargeText(float charge) {
        int percent = Math.round(Mth.clamp(charge, 0F, 1.0F) * 100);
        String color = percent >= 100 ? "§6" : "§e";
        return Component.literal("§c红坦克蓄力拳 " + color + percent + "%");
    }

    /**
     * 服务端单个玩家的连击、蓄力拳与跳跃蓄力运行时状态。
     */
    private static final class ServerCombatState {
        private int attackTicks;
        private int hitTickRemaining;
        private int comboStep;
        private int attackSeq;
        private boolean hitFired;
        private boolean buffered;
        private boolean chargedRelease;
        private float releaseCharge;
        private long lastAttackEndTick = -100L;
        private boolean charging;
        private float charge;
        private boolean punchCharging;
        private float punchCharge;
        private boolean holding;
        private float throwCharge;
        private int slamState;
        private boolean chargeRush;
        private boolean roaring;
    }

    /**
     * 客户端已同步的玩家动作与蓄力状态。
     */
    public static final class ClientActionState {
        public int attackSeq;
        public int comboStep;
        public boolean charging;
        public float charge;
        public boolean punchCharging;
        public float punchCharge;
        public boolean chargedRelease;
        public boolean holding;
        public float throwCharge;
        public int slamState;
        public boolean chargeRush;
        public boolean roaring;
    }

    private record HulkAttackPacket() {
        private static void encode(HulkAttackPacket packet, FriendlyByteBuf buf) {
        }

        private static HulkAttackPacket decode(FriendlyByteBuf buf) {
            return new HulkAttackPacket();
        }
    }

    private record HulkLeapPacket(float charge) {
        private static void encode(HulkLeapPacket packet, FriendlyByteBuf buf) {
            buf.writeFloat(packet.charge);
        }

        private static HulkLeapPacket decode(FriendlyByteBuf buf) {
            return new HulkLeapPacket(buf.readFloat());
        }
    }

    private record HulkChargePacket(boolean charging, float charge) {
        private static void encode(HulkChargePacket packet, FriendlyByteBuf buf) {
            buf.writeBoolean(packet.charging);
            buf.writeFloat(packet.charge);
        }

        private static HulkChargePacket decode(FriendlyByteBuf buf) {
            return new HulkChargePacket(buf.readBoolean(), buf.readFloat());
        }
    }

    private record HulkPunchChargePacket(boolean charging, float charge) {
        private static void encode(HulkPunchChargePacket packet, FriendlyByteBuf buf) {
            buf.writeBoolean(packet.charging);
            buf.writeFloat(packet.charge);
        }

        private static HulkPunchChargePacket decode(FriendlyByteBuf buf) {
            return new HulkPunchChargePacket(buf.readBoolean(), buf.readFloat());
        }
    }

    private record HulkPunchReleasePacket(float charge) {
        private static void encode(HulkPunchReleasePacket packet, FriendlyByteBuf buf) {
            buf.writeFloat(packet.charge);
        }

        private static HulkPunchReleasePacket decode(FriendlyByteBuf buf) {
            return new HulkPunchReleasePacket(buf.readFloat());
        }
    }

    private record HulkActionSyncPacket(
        int entityId, int attackSeq, int comboStep,
        boolean charging, float charge,
        boolean punchCharging, float punchCharge, boolean chargedRelease,
        boolean holding, float throwCharge, int slamState, boolean chargeRush, boolean roaring
    ) {
        private static void encode(HulkActionSyncPacket packet, FriendlyByteBuf buf) {
            buf.writeVarInt(packet.entityId);
            buf.writeVarInt(packet.attackSeq);
            buf.writeVarInt(packet.comboStep);
            buf.writeBoolean(packet.charging);
            buf.writeFloat(packet.charge);
            buf.writeBoolean(packet.punchCharging);
            buf.writeFloat(packet.punchCharge);
            buf.writeBoolean(packet.chargedRelease);
            buf.writeBoolean(packet.holding);
            buf.writeFloat(packet.throwCharge);
            buf.writeByte(packet.slamState);
            buf.writeBoolean(packet.chargeRush);
            buf.writeBoolean(packet.roaring);
        }

        private static HulkActionSyncPacket decode(FriendlyByteBuf buf) {
            return new HulkActionSyncPacket(
                buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
                buf.readBoolean(), buf.readFloat(),
                buf.readBoolean(), buf.readFloat(), buf.readBoolean(),
                buf.readBoolean(), buf.readFloat(), buf.readByte(), buf.readBoolean(), buf.readBoolean()
            );
        }
    }
}
