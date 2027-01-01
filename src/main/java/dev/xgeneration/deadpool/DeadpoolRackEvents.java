package dev.xgeneration.deadpool;

import dev.xgeneration.XGeneration;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * 死侍武器挂架的服务端生命周期同步：登录、重生、换维度、死亡克隆保留数据，
 * 以及旁观者开始追踪时立即下发目标玩家的六槽内容。
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class DeadpoolRackEvents {
    private DeadpoolRackEvents() {}

    @SubscribeEvent
    public static void onLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) DeadpoolRackNet.syncTracking(player);
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) DeadpoolRackNet.syncTracking(player);
    }

    @SubscribeEvent
    public static void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) DeadpoolRackNet.syncTracking(player);
    }

    /** 死亡或末地返回克隆玩家实体时保留挂架内容，只复制一次，不复制旧实体。 */
    @SubscribeEvent
    public static void onClone(PlayerEvent.Clone event) {
        DeadpoolRack.copyOnClone(event.getOriginal(), event.getEntity());
    }

    /** 旁观者/其他玩家开始追踪死侍玩家时，把挂架内容同步给该观察者。 */
    @SubscribeEvent
    public static void onStartTracking(PlayerEvent.StartTracking event) {
        if (event.getTarget() instanceof ServerPlayer target
                && event.getEntity() instanceof ServerPlayer tracker) {
            DeadpoolRackNet.syncTo(target, tracker);
        }
    }
}