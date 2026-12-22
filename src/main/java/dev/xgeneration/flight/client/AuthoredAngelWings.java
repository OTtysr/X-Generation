package dev.xgeneration.flight.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.logging.LogUtils;
import dev.xgeneration.XGeneration;
import java.io.Reader;
import java.util.Map;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Quaternionf;

/** Authored white feather attachment only. Never sets player movement, body orientation or clocks. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,bus=Mod.EventBusSubscriber.Bus.MOD,value=Dist.CLIENT)
public final class AuthoredAngelWings implements FlightVisuals.Attachment {
    static final ResourceLocation GEOMETRY=XGeneration.id("geo/entity/angel_wings.geo.json");
    static final ResourceLocation ATLAS=XGeneration.id("textures/entity/angel/angel_wings.png");
    private static final FlightVisuals.Attachment FALLBACK=new FeatheredFlightWings(XGeneration.id("textures/entity/angel/feather.png"));
    private static volatile AngelWingMesh baked;

    @SubscribeEvent public static void registerReload(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener)manager->{
            // Keep render hot path free of file access, allocations for quads or partial rebuilds.
            try(Reader reader=manager.openAsReader(GEOMETRY)){
                if(manager.getResource(ATLAS).isEmpty())throw new java.io.IOException("Missing "+ATLAS);
                baked=AngelWingMesh.read(reader);
            } catch(Exception ex){
                baked=null;
                LogUtils.getLogger().warn("Cannot load {}; using the legacy white wings until next reload",GEOMETRY,ex);
            }
        });
    }
    @Override public void render(FlightVisuals.Frame frame,PoseStack pose,MultiBufferSource buffers,
                                 int light,PlayerModel<AbstractClientPlayer> model){
        AngelWingMesh current=baked;
        if(current!=null){
            Map<String,Quaternionf> local=AngelWingAnimation.pose(frame);
            if(!local.isEmpty()){
                pose.pushPose();
                try {
                    // Player root was already applied by the body rig. Only inherit the wearing torso.
                    model.body.translateAndRotate(pose);
                    current.render(pose,buffers.getBuffer(RenderType.entityCutoutNoCull(ATLAS)),light,local);
                } finally {pose.popPose();}
                return;
            }
        }
        FALLBACK.render(frame,pose,buffers,light,model);
    }
}
