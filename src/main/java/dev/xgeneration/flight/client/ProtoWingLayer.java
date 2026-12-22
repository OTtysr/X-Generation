package dev.xgeneration.flight.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.xgeneration.XGeneration;
import dev.xgeneration.flight.FlightProfile;
import dev.xgeneration.flight.FlightRegistry;
import dev.xgeneration.flight.FlightSnapshot;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** One dispatcher per player skin. Appearance can persist when another owner controls movement. */
public final class ProtoWingLayer extends RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {
    public ProtoWingLayer(RenderLayerParent<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> parent) {
        super(parent);
    }

    @Override public void render(PoseStack pose, MultiBufferSource buffers, int packedLight,
            AbstractClientPlayer player, float limbSwing, float limbSwingAmount,
            float partialTick, float ageInTicks, float netHeadYaw, float headPitch) {
        FlightProfile profile=FlightRegistry.appearanceProfile(player);
        if(profile==null || player.isInvisible()) return;
        var attachment=FlightVisuals.forProfile(profile.id()).attachment();
        if(attachment==FlightVisuals.Attachment.NONE) return;
        FlightSnapshot snap=FlightClientState.snapshotFor(player);
        attachment.render(new FlightVisuals.Frame(player,profile,snap,partialTick),pose,buffers,packedLight,getParentModel());
    }

    @Mod.EventBusSubscriber(modid = XGeneration.ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
    public static final class Register {
        private Register() {}

        @SubscribeEvent
        public static void onAddLayers(EntityRenderersEvent.AddLayers event) {
            for (String skin : event.getSkins()) {
                PlayerRenderer renderer = event.getSkin(skin);
                if (renderer != null) {
                    renderer.addLayer(new ProtoWingLayer(renderer));
                }
            }
        }
    }
}
