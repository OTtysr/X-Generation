package dev.xgeneration.genetics;

import com.mojang.blaze3d.vertex.*;
import dev.xgeneration.XGeneration;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.entity.*;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=XGeneration.ID,bus=Mod.EventBusSubscriber.Bus.MOD,value=Dist.CLIENT)
public final class TerrigenVisuals {
    static final ResourceLocation MATERIAL=XGeneration.id("textures/effect/terrigen_mist.png");
    @SubscribeEvent public static void register(EntityRenderersEvent.RegisterRenderers event){event.registerEntityRenderer(Terrigen.MIST.get(),Renderer::new);}
    static final class Renderer extends EntityRenderer<Terrigen.Mist>{
        Renderer(EntityRendererProvider.Context c){super(c);shadowRadius=0;}
        @Override public ResourceLocation getTextureLocation(Terrigen.Mist e){return MATERIAL;}
        @Override public void render(Terrigen.Mist e,float yaw,float delta,PoseStack pose,MultiBufferSource buffers,int packedLight){
            float age=e.clock(delta), spread=Terrigen.Mist.spread(age);
            float fade=Mth.clamp((Terrigen.Mist.LIFETIME-age)/28,0,1)*Mth.clamp(age/9,0,1);
            if(fade<=0)return;
            var vc=buffers.getBuffer(RenderType.entityTranslucent(MATERIAL));
            if(e.chamber()){
                for(int i=0;i<12;i++){
                    float phase=(age/59+i/12f)%1f;
                    float theta=age*.074f+i*2.4f;
                    sphere(vc,pose.last(),.34f*Mth.cos(theta),phase*2.12f-.95f,.34f*Mth.sin(theta),
                        .44f,.62f,.44f,i,age,fade*.21f,true);
                }
                return;
            }
            for(int i=0;i<10;i++){
                float angle=i*2.3999632f+.004f*age;
                float ring=i==0?0:i<5?.92f:1.76f;
                float x=Mth.cos(angle)*ring*spread,z=Mth.sin(angle)*ring*spread;
                float drift=Mth.sin(i*3.3f+age*.036f);
                float h=(i==0?.15f:-.13f)+.23f*drift;
                float scale=spread*(i<5?1.22f:.93f);
                for(int layer=0;layer<3;layer++){
                    float s=1-layer*.19f;
                    float a=fade*(layer==0?.028f:layer==1?.039f:.049f);
                    sphere(vc,pose.last(),x,h,z,scale*s,scale*s*(.49f+.08f*drift),scale*s*.9f, i, age,a,false);
                }
            }
            for(int i=0;i<4;i++){
                float phase=(age/16+i*.25f)%1f;
                float drift=Mth.sin(age*.09f+i*1.6f)*phase*.16f;
                sphere(vc,pose.last(),drift,-.1f+phase*.72f,-drift*.8f,
                    .15f+.32f*phase,.21f+.07f*phase,.15f+.29f*phase,i,age,fade*(.090f-.052f*phase),false);
            }
            super.render(e,yaw,delta,pose,buffers,packedLight);
        }
        static void sphere(VertexConsumer v,PoseStack.Pose pose,float cx,float cy,float cz,float rx,float ry,float rz,int seed,float time,float opacity,boolean pink){
            final int rings=8,segments=16;
            for(int j=0;j<rings;j++)for(int i=0;i<segments;i++){
                point(v,pose,cx,cy,cz,rx,ry,rz,seed,time,opacity,pink,j,i,rings,segments);
                point(v,pose,cx,cy,cz,rx,ry,rz,seed,time,opacity,pink,j+1,i,rings,segments);
                point(v,pose,cx,cy,cz,rx,ry,rz,seed,time,opacity,pink,j+1,i+1,rings,segments);
                point(v,pose,cx,cy,cz,rx,ry,rz,seed,time,opacity,pink,j,i+1,rings,segments);
            }
        }
        static void point(VertexConsumer v,PoseStack.Pose pose,float cx,float cy,float cz,float rx,float ry,float rz,int seed,float time,float opacity,boolean pink,int j,int i,int rings,int segments){
            float lat=Mth.PI*j/rings-Mth.HALF_PI,phi=Mth.TWO_PI*i/segments;
            float flat=Mth.cos(lat),nx=Mth.cos(phi)*flat,ny=Mth.sin(lat),nz=Mth.sin(phi)*flat;
            float wobble=1+.11f*Mth.sin(3*phi+seed+time*.08f)*flat+.045f*Mth.cos(lat*4+seed);
            float high=.5f+.5f*ny;
            int alpha=Mth.clamp(Math.round(opacity*(.48f+flat*.52f)*255),1,255);
            v.vertex(pose.pose(),cx+nx*rx*wobble,cy+ny*ry*wobble,cz+nz*rz*wobble)
                .color(pink?255:177+Math.round(high*62),pink?45+Math.round(high*90):219+Math.round(high*31),pink?183:255,alpha).uv((float)i/segments,(float)j/rings)
                .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LightTexture.FULL_BRIGHT)
                .normal(pose.normal(),nx,ny,nz).endVertex();
        }
    }
}
