package dev.xgeneration.genetics;

import com.mojang.blaze3d.vertex.*;
import com.mojang.math.Axis;
import dev.xgeneration.XGeneration;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.blockentity.*;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=XGeneration.ID,bus=Mod.EventBusSubscriber.Bus.MOD,value=Dist.CLIENT)
public final class TerrigenCoreRenderer implements BlockEntityRenderer<Terrigen.SublimationCore>{
    TerrigenCoreRenderer(BlockEntityRendererProvider.Context ctx){}
    @SubscribeEvent public static void register(EntityRenderersEvent.RegisterRenderers e){
        e.registerBlockEntityRenderer(Terrigen.CORE.get(),TerrigenCoreRenderer::new);
    }
    @Override public void render(Terrigen.SublimationCore be,float pt,PoseStack spec,MultiBufferSource buffers,int light,int overlay){
        if(be.getLevel()==null || be.getBlockState().getValue(Terrigen.Sublimator.PHASE)!=1)return;
        float age=be.began()<0?0:be.getLevel().getGameTime()-be.began()+pt;
        float f=Mth.clamp(age/Terrigen.Sublimator.CHARGE_TICKS,0,1);
        spec.pushPose();
        spec.translate(.5,.46+.45*Mth.clamp(f*3.25f,0,1)+.13*f,.5);
        spec.mulPose(Axis.YP.rotationDegrees(age*8.2f));
        float scl=1-.78f*f*f;
        spec.scale(scl,scl,scl);
        var pose=spec.last();
        var out=buffers.getBuffer(RenderType.entitySolid(TerrigenVisuals.MATERIAL));
        float pulse=.045f*Mth.sin(age*.56f);
        float shine=Mth.clamp(.21f+.76f*f+pulse,.12f,1);
        octa(out,pose,0,0,.151f,.216f,.145f,shine);
        octa(out,pose,-.115f,.027f,.066f,.093f,.046f,shine*.81f);
        octa(out,pose,.113f,-.044f,.055f,.077f,.088f,shine*.90f);
        spec.popPose();
    }
    private static void octa(VertexConsumer vc,PoseStack.Pose pose,float x,float y,float r,float height,float z,float shine){
        float[][] vs={{x,y+height,z},{x+r,y,z},{x,y,z+r},{x-r,y,z},{x,y,z-r},{x,y-height*.77f,z}};
        float[] facets={.9f,.77f,.67f,.97f,.66f,.59f,.48f,.82f};
        for(int i=0;i<4;i++){
            int j=1+i,next=1+(i+1)%4;
            tri(vc,pose,vs[0],vs[next],vs[j],facets[i],shine);
            tri(vc,pose,vs[5],vs[j],vs[next],facets[4+i],shine);
        }
    }
    private static void tri(VertexConsumer vc,PoseStack.Pose pose,float[] a,float[] b,float[] c,float shade,float glow){
        var norm=new org.joml.Vector3f(b[0]-a[0],b[1]-a[1],b[2]-a[2])
            .cross(c[0]-a[0],c[1]-a[1],c[2]-a[2]).normalize();
        int r=Mth.clamp((int)(55*shade+158*glow),0,255),g=Mth.clamp((int)(143*shade+101*glow),0,255),
            bl=Mth.clamp((int)(188*shade+76*glow),0,255);
        for(var v:new float[][]{a,b,c,c})vc.vertex(pose.pose(),v[0],v[1],v[2]).color(r,g,bl,255)
            .uv(.5f,.5f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LightTexture.FULL_BRIGHT)
            .normal(pose.normal(),norm.x,norm.y,norm.z).endVertex();
    }
}
