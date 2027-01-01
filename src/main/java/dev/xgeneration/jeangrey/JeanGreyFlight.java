package dev.xgeneration.jeangrey;

import dev.xgeneration.XGeneration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * 琴·葛蕾念力飞行的服务端权威控制器与联机状态同步。
 *
 * <p>为持有琴·葛蕾能力的玩家授予受管制的生存飞行资格（双击空格起飞/降落，WASD 全向悬停与八向移动，
 * 空格上升、Shift 下降），不覆盖创造/旁观模式或其他模组已授予的飞行权限，
 * 并将当前飞行状态可靠同步给追踪客户端以驱动八向动作与自身平滑发光描边。
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class JeanGreyFlight {
    /** 标记当前玩家的 {@code mayfly} 资格由琴·葛蕾模块授予，避免误回收创造或其他模组飞行。 */
    private static final String FLIGHT_GRANT_TAG = "XGenerationJeanGreyFlight";
    /** 记录已向追踪客户端广播为“飞行中”的玩家 UUID，便于状态变化与清理。 */
    private static final Map<UUID, Boolean> SYNCED_FLYING = new HashMap<>();

    private JeanGreyFlight() {}

    /**
     * 判断玩家当前是否满足琴·葛蕾念力飞行的前置生理与姿态条件。
     *
     * @param player 待检查的玩家
     * @return 允许念力飞行时返回 {@code true}
     */
    public static boolean canFly(Player player) {
        return player != null
                && JeanGrey.hasPower(player)
                && player.isAlive()
                && !player.isRemoved()
                && !player.isSpectator()
                && !player.isPassenger()
                && !player.isVehicle()
                && !player.isSleeping()
                && !player.isSwimming()
                && !player.isInWaterOrBubble()
                && !player.isInLava()
                && !player.isFallFlying()
                && !player.isAutoSpinAttack()
                && !JeanGreyPsychicSkills.isGravitySuppressed(player);
    }

    /**
     * 判断玩家当前是否处于活跃的琴·葛蕾念力飞行状态（兼容生存与创造模式）。
     *
     * @param player 待检查的玩家
     * @return 正在离地念力飞行时返回 {@code true}
     */
    public static boolean isFlying(Player player) {
        return canFly(player)
                && player.getAbilities().flying
                && !player.onGround();
    }

    /**
     * 每服务端玩家刻维护飞行资格授予/回收，清零飞行摔落累计并同步飞行状态。
     */
    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player)) {
            return;
        }
        if (updateFlightGrant(player)) {
            player.onUpdateAbilities();
        }
        boolean flying = isFlying(player);
        if (flying) {
            player.fallDistance = 0.0F;
        }
        boolean previous = Boolean.TRUE.equals(SYNCED_FLYING.get(player.getUUID()));
        if (flying != previous || (flying && player.tickCount % 20 == 0)) {
            if (flying) {
                SYNCED_FLYING.put(player.getUUID(), Boolean.TRUE);
            } else {
                SYNCED_FLYING.remove(player.getUUID());
            }
            JeanGreyNet.broadcastFlightState(player, flying);
        }
    }

    /**
     * 当其他玩家新进入视野开始追踪时，若目标正在飞行则立即补发飞行状态包。
     */
    @SubscribeEvent
    public static void onStartTracking(PlayerEvent.StartTracking event) {
        if (event.getEntity() instanceof ServerPlayer viewer
                && event.getTarget() instanceof ServerPlayer target
                && Boolean.TRUE.equals(SYNCED_FLYING.get(target.getUUID()))) {
            JeanGreyNet.sendFlightStateTo(viewer, target, true);
        }
    }

    /**
     * 玩家切维度时立即清理旧维度的飞行同步缓存。
     */
    @SubscribeEvent
    public static void onChangeDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            if (SYNCED_FLYING.remove(player.getUUID()) != null) {
                JeanGreyNet.broadcastFlightState(player, false);
            }
        }
    }

    /**
     * 玩家死亡时清理飞行状态并通知周围客户端结束发光描边与动作。
     */
    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            if (SYNCED_FLYING.remove(player.getUUID()) != null) {
                JeanGreyNet.broadcastFlightState(player, false);
            }
        }
    }

    /**
     * 玩家退出时移除内存缓存。
     */
    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            SYNCED_FLYING.remove(player.getUUID());
        }
    }

    /**
     * 服务端关闭时清空全部飞行状态缓存。
     */
    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        SYNCED_FLYING.clear();
    }

    private static boolean updateFlightGrant(ServerPlayer player) {
        var data = player.getPersistentData();
        var abilities = player.getAbilities();
        if (player.isCreative() || player.isSpectator()) {
            data.remove(FLIGHT_GRANT_TAG);
            return false;
        }
        if (!JeanGrey.hasPower(player) || !player.isAlive() || player.isRemoved()
                || JeanGreyPsychicSkills.isGravitySuppressed(player)) {
            return revokeFlightGrant(player);
        }
        if (abilities.mayfly) {
            return false;
        }
        data.putBoolean(FLIGHT_GRANT_TAG, true);
        abilities.mayfly = true;
        return true;
    }

    private static boolean revokeFlightGrant(ServerPlayer player) {
        var data = player.getPersistentData();
        if (!data.getBoolean(FLIGHT_GRANT_TAG)) {
            return false;
        }
        data.remove(FLIGHT_GRANT_TAG);
        if (player.isCreative() || player.isSpectator()) {
            return false;
        }
        var abilities = player.getAbilities();
        boolean changed = abilities.flying || abilities.mayfly;
        abilities.flying = false;
        abilities.mayfly = false;
        return changed;
    }
}
