package dev.xgeneration.hulk.client;

import dev.xgeneration.hulk.HulkEntities;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.ModList;

/**
 * 浩克客户端初始化入口：注册投掷残片渲染器、Blockbench 体型与动画层，以及可选 Photon 泛光特效。
 */
public final class HulkClient {
    private HulkClient() {
    }

    public static void register(IEventBus modBus) {
        modBus.addListener(HulkClient::registerEntityRenderers);
        GammaBodyClient.register(modBus);
        CrimsonRubyClient.register(modBus);
        JuggernautSuitClient.register(modBus);
        if (ModList.get().isLoaded("photon")) {
            GammaPhotonVfx.register();
        }
    }

    private static void registerEntityRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(HulkEntities.HULK_THROWN.get(), HulkThrownRenderer::new);
    }
}
