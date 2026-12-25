package dev.xgeneration.angel.client;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import dev.xgeneration.XGeneration;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterShadersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Registers the volumetric angel-wash core shader on the mod event bus. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class AngelWashShader {
    private static final Logger LOG = LoggerFactory.getLogger("xgeneration-angelwash");
    private static volatile ShaderInstance instance;

    private AngelWashShader() {}

    public static ShaderInstance get() {
        return instance;
    }

    @SubscribeEvent
    public static void register(RegisterShadersEvent event) throws java.io.IOException {
        event.registerShader(new ShaderInstance(event.getResourceProvider(), XGeneration.id("angel_wash"),
                DefaultVertexFormat.POSITION_TEX), shader -> {
            instance = shader;
            LOG.info("angel_wash core shader registered: {}", shader != null);
        });
    }
}