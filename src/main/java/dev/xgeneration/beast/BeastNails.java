package dev.xgeneration.beast;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.xgeneration.XGeneration;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;

/** Short, separately modeled nails, not light stripes on the limb. */
final class BeastNails {
    private BeastNails(){}
    private static final RenderType TEXTURE=RenderType.entityCutoutNoCull(XGeneration.id("textures/entity/beast/claw_tips.png"));
    private static final ModelPart FEET=makeFoot(), RIGHT=hand(true,false), LEFT=hand(false,false);
    private static final ModelPart RIGHT_SLIM=hand(true,true), LEFT_SLIM=hand(false,true);

    private static void nail(MeshDefinition m,String id,float x,float y,float z,float w,float h,float d,float rx,float ry){
        var cubes=CubeListBuilder.create().texOffs(0,0).addBox(-w/2,-h/2,-d/2,w,h,d)
            .texOffs(3,0).addBox(-w*.28f,-h*.36f,-d*.75f,w*.56f,h*.68f,d*.54f);
        m.getRoot().addOrReplaceChild(id,cubes,PartPose.offsetAndRotation(x,y,z,rx,ry,0));
    }

    private static ModelPart makeFoot(){
        MeshDefinition m=new MeshDefinition();
        for(int i=0;i<5;i++){
            float x=(i-2)*.86f;
            nail(m,"toe"+i,x,11.40f,-2.78f,.59f,.37f,.52f,-.19f,x*.04f);
        }
        return LayerDefinition.create(m,16,16).bakeRoot();
    }

    private static ModelPart hand(boolean right,boolean slim){
        MeshDefinition m=new MeshDefinition();
        float side=right?-1:1;
        // Four short tips sit on the distal edge of the palm; the thumb stays inside.
        // Positive local Y extends down from the fingertips. No roll or sideways yaw.
        float outside=side*(slim?2.15f:3.15f);
        for(int i=0;i<4;i++){
            fingerTip(m,"finger"+i,outside,(i-1.5f)*.83f,.31f,.36f,i==0||i==3?.30f:.37f);
        }
        fingerTip(m,"thumb",side*(slim?.22f:.36f),-1.80f,.28f,.31f,.26f);
        return LayerDefinition.create(m,16,16).bakeRoot();
    }

    private static void fingerTip(MeshDefinition m,String key,float x,float z,float w,float d,float length) {
        // Inset the base under the distal face; the thinner second segment tapers forward.
        var cubes=CubeListBuilder.create().texOffs(0,0).addBox(-w*.5f,-.16f,-d*.5f,w,length*.66f+.16f,d)
            .texOffs(3,0).addBox(-w*.31f,length*.66f,-d*.34f,w*.62f,length*.34f,d*.68f);
        m.getRoot().addOrReplaceChild(key,cubes,PartPose.offset(x,10,z));
    }

    static void feet(ModelPart bone,PoseStack pose,MultiBufferSource buffers,int light,int overlay){
        draw(bone,FEET,pose,buffers,light,overlay);
    }
    static void hands(ModelPart bone,PoseStack pose,MultiBufferSource buffers,int light,int overlay,boolean right,boolean slim){
        draw(bone,slim?(right?RIGHT_SLIM:LEFT_SLIM):(right?RIGHT:LEFT),pose,buffers,light,overlay);
    }
    private static void draw(ModelPart bone,ModelPart nails,PoseStack pose,MultiBufferSource buffers,int light,int overlay){
        if(!bone.visible)return;
        pose.pushPose();
        try{
            bone.translateAndRotate(pose);
            nails.render(pose,buffers.getBuffer(TEXTURE),light,overlay);
        }finally{pose.popPose();}
    }
}
