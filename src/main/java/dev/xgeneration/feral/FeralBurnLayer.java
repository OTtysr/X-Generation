package dev.xgeneration.feral;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;

final class FeralBurnLayer extends RenderLayer<AbstractClientPlayer,PlayerModel<AbstractClientPlayer>> {
    private static final RenderType SOLID=RenderType.entityCutoutNoCull(XGeneration.id("textures/misc/feral_pixel.png"));
    // Arms first, then thighs and head. The chest maintains visible tissue until the most severe stage.
    private static final int[] BREAKS={89,96,62,68,78,83};

    private static final RenderType SKELETON=RenderType.entityCutoutNoCull(
        new net.minecraft.resources.ResourceLocation("minecraft","textures/entity/skeleton/skeleton.png"));
    private final ModelPart[] skeleton;

    FeralBurnLayer(PlayerRenderer renderer) {
        super(renderer);
        var root=net.minecraft.client.Minecraft.getInstance().getEntityModels()
            .bakeLayer(net.minecraft.client.model.geom.ModelLayers.SKELETON);
        skeleton=new ModelPart[]{root.getChild("head"),root.getChild("body"),root.getChild("right_arm"),
            root.getChild("left_arm"),root.getChild("right_leg"),root.getChild("left_leg")};
    }

    static ModelPart[] bodyParts(PlayerModel<?> m) {
        return new ModelPart[]{m.head,m.body,m.rightArm,m.leftArm,m.rightLeg,m.leftLeg,
            m.hat,m.jacket,m.rightSleeve,m.leftSleeve,m.rightPants,m.leftPants};
    }

    static boolean bonePart(int i,int heat) { return heat>=BREAKS[i]; }

    @Override
    public void render(PoseStack pose, MultiBufferSource buffers, int light, AbstractClientPlayer p,
                       float walk,float amount,float partial,float age,float yaw,float pitch) {
        int heat=FeralBurn.visualHeat(p.getUUID());
        if(heat<=0 || p.isInvisible() || p.isSpectator())return;
        int color=FeralClient.pigment(p);
        var limbs=bodyParts(getParentModel());
        var brush=buffers.getBuffer(SOLID);
        for(int i=0;i<6;i++){
            ModelPart part=limbs[i];
            if(!part.visible)continue;
            if(bonePart(i,heat)){
                var bone=skeleton[i];
                bone.copyFrom(part);
                bone.render(pose,buffers.getBuffer(SKELETON),light,OverlayTexture.NO_OVERLAY,
                    (color>>16&255)/255f,(color>>8&255)/255f,(color&255)/255f,1f);
                continue;
            }
            pose.pushPose();
            part.translateAndRotate(pose);
            pose.scale(1f/16,1f/16,1f/16);
            int seed=p.getUUID().hashCode();
            drawAsh(pose.last(),brush,light,i,heat,seed,FeralWoundFace.FRONT,0);
            drawAshFace(pose,brush,light,i,heat,seed+31,FeralWoundFace.BACK,0);
            float arm=FeralWoundFace.armOutside("slim".equals(p.getModelName()));
            if(i!=3&&i!=5)drawAshFace(pose,brush,light,i,heat,seed+65,FeralWoundFace.SIDE_NEGATIVE_X,arm);
            if(i!=2&&i!=4)drawAshFace(pose,brush,light,i,heat,seed+97,FeralWoundFace.SIDE_POSITIVE_X,arm);
            pose.popPose();
        }
    }

    private static void drawAshFace(PoseStack stack,VertexConsumer mesh,int light,int part,int heat,
                                    int seed,FeralWoundFace face,float arm){
        stack.pushPose();
        face.orient(stack);
        drawAsh(stack.last(),mesh,light,part,heat,seed,face,arm);
        stack.popPose();
    }

    private static void drawAsh(PoseStack.Pose p,VertexConsumer v,int light,int part,int heat,int seed,
                                FeralWoundFace face,float arm){
        float px=.76f;
        boolean lateral=face==FeralWoundFace.SIDE_NEGATIVE_X||face==FeralWoundFace.SIDE_POSITIVE_X;
        float z=part==0?-4.57f:lateral&&part==1?-4.34f:lateral&&(part==2||part==3)?-arm:-2.34f;
        float center=part==0?-4.75f:5.2f;
        float cx=lateral?0:(part==2?-.55f:part==3?.55f:0)*(face==FeralWoundFace.BACK?-1:1);
        int reach=part==0||part==1&&!lateral?4:2;
        for(int dy=-4;dy<=4;dy++)for(int dx=-reach;dx<=reach;dx++){
            int noise=Math.floorMod(seed+109*dx+131*dy+17*dx*dy+61*part,29);
            int threshold=2+Math.abs(dx)*4+Math.abs(dy)*3+noise+part*2;
            if(heat<threshold)continue;
            int c=heat-threshold>22?(noise<10?0x262129:0x40323a):(noise%3==0?0x8e493f:0x563239);
            float x=cx+dx*px,y=center+dy*px;
            quad(p,v,light,c,0,0,-1,x-.375f,y-.375f,z,x-.375f,y+.375f,z,x+.375f,y+.375f,z,x+.375f,y-.375f,z);
        }
    }

    private static void quad(PoseStack.Pose p,VertexConsumer v,int l,int rgb,float nx,float ny,float nz,
                             float x0,float y0,float z0,float x1,float y1,float z1,
                             float x2,float y2,float z2,float x3,float y3,float z3){
        vertex(p,v,l,rgb,nx,ny,nz,x0,y0,z0,0,0);
        vertex(p,v,l,rgb,nx,ny,nz,x1,y1,z1,0,1);
        vertex(p,v,l,rgb,nx,ny,nz,x2,y2,z2,1,1);
        vertex(p,v,l,rgb,nx,ny,nz,x3,y3,z3,1,0);
    }

    private static void vertex(PoseStack.Pose p,VertexConsumer v,int l,int rgb,float nx,float ny,float nz,
                               float x,float y,float z,float u,float w){
        v.vertex(p.pose(),x,y,z).color(255&(rgb>>16),255&(rgb>>8),rgb&255,255).uv(u,w)
            .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(l).normal(p.normal(),nx,ny,nz).endVertex();
    }
}
