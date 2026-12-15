package dev.xgeneration.genetics;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=XGeneration.ID,bus=Mod.EventBusSubscriber.Bus.MOD,value=Dist.CLIENT)
public final class GeneStorageRenderer implements BlockEntityRenderer<Genetics.StorageBay> {
    GeneStorageRenderer(BlockEntityRendererProvider.Context ctx){}
    @SubscribeEvent public static void register(EntityRenderersEvent.RegisterRenderers e){
        e.registerBlockEntityRenderer(Genetics.BAY.get(),GeneStorageRenderer::new);
    }
    @Override public boolean shouldRenderOffScreen(Genetics.StorageBay bay){return true;}
    @Override public void render(Genetics.StorageBay bay,float partialTick,PoseStack pose,MultiBufferSource buffers,int light,int overlay){
        if(bay.getLevel()==null||!bay.getBlockState().is(Genetics.EDITOR.get()))return;
        var facing=bay.getBlockState().getValue(HorizontalDirectionalBlock.FACING);
        float yaw=switch(facing){case EAST->-90;case SOUTH->180;case WEST->90;default->0;};
        pose.pushPose();
        pose.translate(.5,0,.5);
        pose.mulPose(Axis.YP.rotationDegrees(yaw));
        GeneMonitorRenderer.render(bay,partialTick,pose,buffers);
        GeneSpecimenRenderer.render(bay,partialTick,pose,buffers);
        for(int i=0;i<2;i++){
            var stack=bay.get(i);
            if(stack.isEmpty())continue;
            pose.pushPose();
            // Facing the workstation front, +X is player-left: LEFT_BAY (0) at 15/16, RIGHT_BAY (1) at 11/16.
            pose.translate((i==Genetics.LEFT_BAY?15:11)/16.0,.5,1/16.0);
            // The exported hand model is centered in a 16-unit box, scaled uniformly.
            pose.scale(.52f,.52f,.52f);
            Minecraft.getInstance().getItemRenderer().renderStatic(stack,ItemDisplayContext.NONE,light,
                OverlayTexture.NO_OVERLAY,pose,buffers,bay.getLevel(),0);
            pose.popPose();
        }
        pose.popPose();
    }
}
