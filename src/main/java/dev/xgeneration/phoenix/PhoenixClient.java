package dev.xgeneration.phoenix;
import dev.xgeneration.SuitRig;
import dev.xgeneration.XGeneration;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
public final class PhoenixClient {
    static final ModelLayerLocation LAYER=new ModelLayerLocation(XGeneration.id("phoenix"),"main");
    @SubscribeEvent public static void layer(EntityRenderersEvent.RegisterLayerDefinitions e){
        e.registerLayerDefinition(LAYER,()->SuitRig.bake(XGeneration.ID,"phoenix"));
    }
}
