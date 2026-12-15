package dev.xgeneration.colossus;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.RenderType;

/** Extends the actual armor surface, reusing its vanilla UVs, dye, trims and glint. */
public final class ColossusArmorContour extends Model {
    private static final float[] X={-4.95f,-3.45f,-1.25f,-.30f,0,.30f,1.25f,3.45f,4.95f};
    private static final float[] LOBE={0,.77f,1,.78f,.51f,.78f,1,.77f,0};
    private static final float[][] TORSO={
        {-.96f,0,0},{.48f,.60f,.23f},{1.85f,.90f,.36f},{3.25f,.78f,.3f},
        {4.22f,.30f,.26f},{5.27f,.40f,.15f},{6.5f,.24f,.08f},{7.75f,0,0}
    };
    private static final float[] ARM_Y={-2.94f,-1.8f,-.42f,1.04f,2.4f,4.0f,5.5f};
    private static final float[] ARM_SHAPE={0,.43f,.62f,.43f,.22f,.17f,0};
    private final HumanoidModel<?> base;
    private final float amount;

    public ColossusArmorContour(HumanoidModel<?> base,float amount){
        super(RenderType::armorCutoutNoCull);
        this.base=base;this.amount=amount;
    }
    @Override public void renderToBuffer(PoseStack pose,VertexConsumer buffer,int light,int overlay,float red,float green,float blue,float alpha){
        base.renderToBuffer(pose,buffer,light,overlay,red,green,blue,alpha);
        if(base.body.visible)chest(pose,buffer,light,overlay,red,green,blue,alpha);
        if(base.rightArm.visible)arm(base.rightArm,pose,buffer,light,overlay,red,green,blue,alpha,true);
        if(base.leftArm.visible)arm(base.leftArm,pose,buffer,light,overlay,red,green,blue,alpha,false);
    }
    private void chest(PoseStack pose,VertexConsumer buf,int light,int o,float r,float g,float b,float a){
        pose.pushPose();base.body.translateAndRotate(pose);pose.scale(.0625f,.0625f,.0625f);
        for(int sign=-1;sign<=1;sign+=2)
            for(int iy=1;iy<TORSO.length;iy++)for(int ix=1;ix<X.length;ix++){
                int left=sign<0?ix-1:ix,right=sign<0?ix:ix-1;
                chestPoint(pose,buf,light,o,r,g,b,a,iy-1,left,sign);
                chestPoint(pose,buf,light,o,r,g,b,a,iy,left,sign);
                chestPoint(pose,buf,light,o,r,g,b,a,iy,right,sign);
                chestPoint(pose,buf,light,o,r,g,b,a,iy-1,right,sign);
            }
        pose.popPose();
    }
    private void chestPoint(PoseStack st,VertexConsumer buf,int light,int o,float r,float g,float b,float a,int iy,int ix,int sign){
        float x=X[ix],y=TORSO[iy][0],p=TORSO[iy][sign<0?1:2]*LOBE[ix]*amount;
        // Mapping includes the normal outer-armor inflation and uses the same texture rectangle.
        float dx=(x*2/10f)*(ix<4?1:-1);
        vertex(st,buf,light,o,r,g,b,a,x,y,sign*(3.008f+p),
            sign<0?24+x*.8f:36-x*.8f,20+(y+1)*(12f/14f),dx*p,sign);
    }
    private void arm(ModelPart part,PoseStack pose,VertexConsumer buf,int light,int o,float r,float g,float b,float a,boolean right){
        pose.pushPose();part.translateAndRotate(pose);pose.scale(.0625f,.0625f,.0625f);
        for(int row=1;row<ARM_Y.length;row++)for(int face=0;face<4;face++){
            armPoint(pose,buf,light,o,r,g,b,a,row-1,face,false,right);
            armPoint(pose,buf,light,o,r,g,b,a,row,face,false,right);
            armPoint(pose,buf,light,o,r,g,b,a,row,face,true,right);
            armPoint(pose,buf,light,o,r,g,b,a,row-1,face,true,right);
        }
        pose.popPose();
    }
    private void armPoint(PoseStack pose,VertexConsumer buf,int light,int o,float r,float g,float b,float a,int row,int face,boolean end,boolean right){
        int corner=(face+(end?1:0))%4;
        int xSign=corner==1||corner==2?1:-1,zSign=corner<2?-1:1;
        float bump=ARM_SHAPE[row]*amount;
        float x=(right?-1:1)+xSign*(3.009f+(xSign==(right?-1:1)?bump:bump*.18f));
        float z=zSign*(3.009f+bump*.43f);
        int u0=right?switch(face){case 0->44;case 1->48;case 2->52;default->40;}
            :switch(face){case 0->44;case 1->40;case 2->52;default->48;};
        float u=u0+((end==right)?3.999f:0.001f);
        float nx=face==1?1:face==3?-1:0,nz=face==0?-1:face==2?1:0;
        vertex(pose,buf,light,o,r,g,b,a,x,ARM_Y[row],z,u,20+(ARM_Y[row]+3)*(12f/14f),nx,nz);
    }
    private static void vertex(PoseStack pose,VertexConsumer buf,int light,int o,float r,float g,float b,float a,
                               float x,float y,float z,float u,float v,float nx,float nz){
        var p=pose.last();
        buf.vertex(p.pose(),x,y,z).color(r,g,b,a).uv(u/64f,v/32f)
            .overlayCoords(o).uv2(light).normal(p.normal(),nx,0,nz).endVertex();
    }
}
