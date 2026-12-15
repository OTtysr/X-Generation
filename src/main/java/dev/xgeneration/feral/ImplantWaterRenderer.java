
package dev.xgeneration.feral;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class ImplantWaterRenderer implements BlockEntityRenderer<ImplantChamber.Tank> {
    private static final ResourceLocation WATER = ResourceLocation.parse("minecraft:block/water_still");
    static final float FLOOR = .31f;
    static final float FULL = 2.02f;

    public ImplantWaterRenderer(BlockEntityRendererProvider.Context context) {}

    @SubscribeEvent
    public static void register(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(ImplantChamber.TANK.get(),ImplantWaterRenderer::new);
    }

    @Override public void render(ImplantChamber.Tank tank, float partial, PoseStack poses, MultiBufferSource buffers,
                                 int light, int overlay) {
        float fill=tank.visualWater(partial);
        if(fill<=.001f)return;
        var sprite=Minecraft.getInstance().getTextureAtlas(TextureAtlas.LOCATION_BLOCKS).apply(WATER);
        var out=buffers.getBuffer(RenderType.entityTranslucent(TextureAtlas.LOCATION_BLOCKS));
        var pose=poses.last();
        float x=.102f,X=.898f,z=.154f,Z=.735f,y=FLOOR,Y=y+(FULL-y)*fill;
        // Four inner walls and the free surface; this is sealed visual liquid, never a world fluid block.
        quad(out,pose,sprite,new float[]{x,y,z, X,y,z, X,Y,z, x,Y,z},0,0,-1,45,150,217,112,light,overlay);
        quad(out,pose,sprite,new float[]{X,y,Z, x,y,Z, x,Y,Z, X,Y,Z},0,0,1,37,129,190,95,light,overlay);
        quad(out,pose,sprite,new float[]{x,y,Z, x,y,z, x,Y,z, x,Y,Z},-1,0,0,39,139,199,99,light,overlay);
        quad(out,pose,sprite,new float[]{X,y,z, X,y,Z, X,Y,Z, X,Y,z},1,0,0,39,139,199,99,light,overlay);
        quad(out,pose,sprite,new float[]{x,Y,z, X,Y,z, X,Y,Z, x,Y,Z},0,1,0,99,200,235,150,light,overlay);
    }

    private static void quad(VertexConsumer out, PoseStack.Pose p, TextureAtlasSprite s,float[] xyz,
                             int nx,int ny,int nz,int r,int g,int b,int a,int light,int overlay) {
        for(int i=0;i<4;i++){
            float u=i==0||i==3?s.getU0():s.getU1(),v=i<2?s.getV1():s.getV0();
            int j=i*3;
            out.vertex(p.pose(),xyz[j],xyz[j+1],xyz[j+2]).color(r,g,b,a).uv(u,v)
                .overlayCoords(overlay).uv2(light).normal(p.normal(),nx,ny,nz).endVertex();
        }
    }
}
