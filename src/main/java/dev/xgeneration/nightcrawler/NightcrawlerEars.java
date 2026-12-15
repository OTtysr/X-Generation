package dev.xgeneration.nightcrawler;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.xgeneration.XGeneration;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
public final class NightcrawlerEars extends RenderLayer<AbstractClientPlayer,PlayerModel<AbstractClientPlayer>> {
    private static final RenderType BLUE=RenderType.entityCutoutNoCull(XGeneration.id("textures/entity/nightcrawler_tail.png"));
    private final ModelPart ears;

    private NightcrawlerEars(PlayerRenderer renderer) {
        super(renderer);
        MeshDefinition mesh=new MeshDefinition();
        for(int side:new int[]{-1,1}) {
            // Overlap the skin and sweep up and back in three tapering steps.
            CubeListBuilder ear=CubeListBuilder.create().mirror(side<0)
                .texOffs(0,0).addBox(side<0?-1.36f:0,-1.3f,-.64f,1.36f,2.35f,1.32f)
                .texOffs(0,0).addBox(side<0?-2.12f:1.19f,-1.97f,-.40f,.93f,1.72f,1.08f)
                .texOffs(0,0).addBox(side<0?-2.76f:2.03f,-2.57f,-.23f,.73f,1.09f,.78f)
                .texOffs(0,8).addBox(side<0?-1.15f:.43f,-.98f,-.70f,.72f,1.15f,.13f);
            mesh.getRoot().addOrReplaceChild(side<0?"right":"left",ear,
                PartPose.offsetAndRotation(side*3.83f,-3.12f,.12f,0,-side*.44f,0));
        }
        ears=LayerDefinition.create(mesh,16,16).bakeRoot();
    }

    @SubscribeEvent public static void layers(EntityRenderersEvent.AddLayers event) {
        for(String skin:event.getSkins()) if(event.getSkin(skin) instanceof PlayerRenderer renderer)
            renderer.addLayer(new NightcrawlerEars(renderer));
    }

    @Override public void render(PoseStack pose,MultiBufferSource buffers,int light,AbstractClientPlayer player,
                                 float gait,float strength,float partial,float age,float yaw,float pitch) {
        ModelPart head=getParentModel().head;
        if(!head.visible||player.isInvisible()||player.isSpectator()||!Nightcrawler.powered(player))return;
        pose.pushPose();
        head.translateAndRotate(pose);
        ears.render(pose,buffers.getBuffer(BLUE),light,LivingEntityRenderer.getOverlayCoords(player,0));
        pose.popPose();
    }
}