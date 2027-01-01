package dev.xgeneration.hulk;

import com.mojang.logging.LogUtils;
import dev.xgeneration.hulk.client.HulkClient;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.DistExecutor;
import org.slf4j.Logger;

/**
 * 浩克（伽马能力）模块入口，独立注册投掷方块实体、超能力同步与客户端渲染/Photon 特效。
 */
public final class Hulk {
    public static final Logger LOGGER = LogUtils.getLogger();

    private Hulk() {
    }

    /**
     * 在主模组构造期间初始化浩克的全部公共与客户端组件。
     */
    public static void init(IEventBus modBus) {
        HulkEntities.register(modBus);
        CrimsonRuby.register(modBus);
        JuggernautSuits.register(modBus);
        GammaPower.register();
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> HulkClient.register(modBus));
    }
}
