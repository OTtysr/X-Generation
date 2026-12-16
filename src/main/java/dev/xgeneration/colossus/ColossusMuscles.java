package dev.xgeneration.colossus;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
public final class ColossusMuscles extends RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {
    private ColossusMuscles(PlayerRenderer parent){super(parent);}

    @SubscribeEvent public static void playerLayers(EntityRenderersEvent.AddLayers e){
        for(String skin:e.getSkins())if(e.getSkin(skin) instanceof PlayerRenderer renderer)
            renderer.addLayer(new ColossusMuscles(renderer));
    }

    // Cross-sections share their entire rim. No end caps between muscle groups.
    // Local Y, outward extension, front bulge, rear bulge (model pixels).
    static final float[][] ARM={
        {-2,0,0,0}, {-1.45f,.57f,.46f,.4f}, {-.45f,.82f,.67f,.59f},
        {.65f,.74f,.63f,.56f}, {1.45f,.51f,.54f,.45f},
        {2.55f,.53f,.83f,.57f}, {3.5f,.33f,.46f,.39f}, {4.1f,.15f,.15f,.22f},
        {5.15f,.45f,.43f,.38f}, {6.1f,.42f,.38f,.34f},
        {7.7f,.17f,.17f,.16f}, {8.8f,0,0,0}
    };
    // Y, chest/ab depth, back depth. Outer columns fade into the torso.
    static final float[][] TORSO={
        {0,0,0}, {.9f,.64f,.28f}, {2.3f,1.02f,.45f}, {3.55f,.92f,.41f},
        {4.2f,.27f,.35f}, {4.95f,.44f,.31f}, {5.9f,.28f,.21f},
        {6.6f,.35f,.12f}, {7.9f,0,0}
    };
    static final float[] X={-4,-3.25f,-1.1f,-.24f,0,.24f,1.1f,3.25f,4};
    static final float[] PROFILE={0,.82f,1,.86f,.48f,.86f,1,.82f,0};

    @Override public void render(PoseStack pose, MultiBufferSource buffers,int light,AbstractClientPlayer p,
            float limb,float swing,float partial,float age,float yaw,float pitch){
        float amount=Colossus.form(p,partial);
        if(amount<=.20f||p.isInvisible())return;
        var model=getParentModel();
        var buffer=buffers.getBuffer(RenderType.entityCutoutNoCull(p.getSkinTextureLocation()));
        boolean slim="slim".equals(p.getModelName());
        // The underlying wide-shouldered shape remains; visible chest equipment draws above it
        // without the exposed muscle shell clipping through the surface of the armor.
        var worn=p.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST);
        if(p.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.LEGS).isEmpty()){
            int legOverlay=LivingEntityRenderer.getOverlayCoords(p,0);
            ColossusSuitFit.skinLeg(model.rightLeg,true,pose,buffer,light,legOverlay,amount,0);
            ColossusSuitFit.skinLeg(model.leftLeg,false,pose,buffer,light,legOverlay,amount,0);
        }
        int overlay=LivingEntityRenderer.getOverlayCoords(p,0);
        int marks=ColossusDamage.marks(p);
        if(worn.isEmpty()||worn.getItem() instanceof ColossusSuits.Piece){
            ColossusSuitFit.skinTorso(model.body,pose,buffer,light,overlay,amount,marks,true);
            ColossusSuitFit.skinArm(model.rightArm,true,slim,pose,buffer,light,overlay,amount*.90f,marks);
            ColossusSuitFit.skinArm(model.leftArm,false,slim,pose,buffer,light,overlay,amount*.90f,marks);
        }else if(ColossusAutoArmor.fitted(p)){
            ColossusSuitFit.skinArm(model.rightArm,true,slim,pose,buffer,light,overlay,amount*.90f,marks);
            ColossusSuitFit.skinArm(model.leftArm,false,slim,pose,buffer,light,overlay,amount*.90f,marks);
        }
    }

    private static void part(PoseStack pose,VertexConsumer buffer,int light,int overlay,ModelPart bone,float amount,int side,boolean slim,float low,float high){
        if(!bone.visible)return;
        pose.pushPose();
        bone.translateAndRotate(pose);
        float blend=Math.min(1,(amount-.20f)/.80f);
        pose.scale(1/16f,1/16f,1/16f);
        if(side==0){
            for(int sign=-1;sign<=1;sign+=2){
                for(int i=1;i<TORSO.length;i++)for(int j=1;j<X.length;j++){
                    int a=sign<0?j-1:j,b=sign<0?j:j-1;
                    chestPoint(pose,buffer,light,overlay,i-1,a,sign,blend);
                    chestPoint(pose,buffer,light,overlay,i,a,sign,blend);
                    chestPoint(pose,buffer,light,overlay,i,b,sign,blend);
                    chestPoint(pose,buffer,light,overlay,i-1,b,sign,blend);
                }
            }
        }else{
            for(int i=1;i<ARM.length;i++)if(ARM[i-1][0]>=low&&ARM[i][0]<=high)for(int face=0;face<4;face++){
                armPoint(pose,buffer,light,overlay,i-1,face,0,side,slim,blend);
                armPoint(pose,buffer,light,overlay,i,face,0,side,slim,blend);
                armPoint(pose,buffer,light,overlay,i,face,1,side,slim,blend);
                armPoint(pose,buffer,light,overlay,i-1,face,1,side,slim,blend);
            }
        }
        pose.popPose();
    }

    private static void chestPoint(PoseStack pose,VertexConsumer buf,int light,int overlay,int row,int col,int sign,float blend){
        float[] r=TORSO[row];
        float x=X[col],depth=r[sign<0?1:2]*PROFILE[col]*blend;
        float u=sign<0?24+x:36-x;
        vertex(pose,buf,light,overlay,x,r[0],sign*(2+depth),u,20+r[0],0,sign);
    }

    private static void armPoint(PoseStack pose,VertexConsumer buf,int light,int overlay,int row,int face,int end,int side,boolean slim,float blend){
        float[] r=ARM[row];
        int corner=(face+end)%4;
        int sx=corner==1||corner==2?1:-1,sz=corner<2?-1:1;
        int width=slim?3:4;
        float x=sx*(sx==side?width-1+r[1]*blend:1-.035f*r[1]*blend);
        float z=sz*(2+r[sz<0?2:3]*blend);
        // Unwrap the standard arm UV strip in front, inside, back, outside order.
        float u=(side<0?40:32)+switch(face){
            case 0 -> 4+end*width;
            case 1 -> 4+width+end*4;
            case 2 -> 8+width+end*width;
            default -> end*4;
        };
        vertex(pose,buf,light,overlay,x,r[0],z,u,(side<0?22:54)+r[0],
            face==1?1:face==3?-1:0,face==0?-1:face==2?1:0);
    }

    private static void vertex(PoseStack pose,VertexConsumer buf,int light,int overlay,float x,float y,float z,
                               float u,float v,int nx,int nz){
        var transform=pose.last();
        buf.vertex(transform.pose(),x,y,z).color(255,255,255,255).uv(u/64f,v/64f)
            .overlayCoords(overlay).uv2(light).normal(transform.normal(),nx,0,nz).endVertex();
    }

    // A reusable continuous human muscle contour, without the steel texture or dents.
    public static void bareTorso(ModelPart part,PoseStack pose,VertexConsumer out,int light,int overlay,float form){
        ColossusSuitFit.skinTorso(part,pose,out,light,overlay,form,0,false);
    }
    public static void bareArm(ModelPart part,boolean right,boolean slim,PoseStack pose,VertexConsumer out,int light,int overlay,float form){
        ColossusSuitFit.skinArm(part,right,slim,pose,out,light,overlay,form,0,true);
    }

    public static void bareLeg(ModelPart part,boolean right,PoseStack pose,VertexConsumer out,int light,int overlay){
        ColossusSuitFit.skinLeg(part,right,pose,out,light,overlay,1,0,true);
    }

    public static void hand(PoseStack pose,MultiBufferSource buffers,int light,AbstractClientPlayer p,ModelPart bone,boolean right){
        float amount=Colossus.form(p,Minecraft.getInstance().getFrameTime());
        if(amount<=.20f||p.isInvisible())return;
        var buffer=buffers.getBuffer(RenderType.entityCutoutNoCull(p.getSkinTextureLocation()));
        boolean slim="slim".equals(p.getModelName());
        int marks=ColossusDamage.marks(p);
        if(marks!=0||p.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).getItem() instanceof ColossusSuits.Piece)
            ColossusSuitFit.skinArm(bone,right,slim,pose,buffer,light,OverlayTexture.NO_OVERLAY,amount,marks);
        else part(pose,buffer,light,OverlayTexture.NO_OVERLAY,bone,amount,right?-1:1,slim,-3,10);
    }
}
