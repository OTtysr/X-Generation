package dev.xgeneration.beast;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.xgeneration.XGeneration;
import dev.xgeneration.colossus.ColossusMuscles;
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
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
public final class BeastFur extends RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {
    private static final int HAIR=0, EDGE=12, MUZZLE=24, MANE=36, FUR=48, UNDER=60, EAR=72, TOOTH=84;
    private static final float MUSCLE=.78f;
    private static final RenderType TEXTURE=RenderType.entityCutoutNoCull(XGeneration.id("textures/entity/beast/fur.png"));
    private static final ModelPart HEAD=head(), TORSO=torso(), RIGHT=arm(-1,false), LEFT=arm(1,false);
    private static final ModelPart RIGHT_SLIM=arm(-1,true), LEFT_SLIM=arm(1,true), LEG=leg();

    private BeastFur(PlayerRenderer r){super(r);}

    @SubscribeEvent public static void layers(EntityRenderersEvent.AddLayers event){
        for(String skin:event.getSkins())
            if(event.getSkin(skin) instanceof PlayerRenderer r)r.addLayer(new BeastFur(r));
    }

    private static ModelPart finish(MeshDefinition m){return LayerDefinition.create(m,64,96).bakeRoot();}

    private static void box(MeshDefinition m,String key,int tex,float x,float y,float z,
                            float w,float h,float d,float rx,float ry,float rz){
        m.getRoot().addOrReplaceChild(key,CubeListBuilder.create().texOffs(0,tex)
            .addBox(-w*.5f,-h*.5f,-d*.5f,w,h,d),PartPose.offsetAndRotation(x,y,z,rx,ry,rz));
    }

    private static void tuft(MeshDefinition m,String key,int tex,float x,float y,float z,
                             float w,float h,float d,float rx,float ry,float rz){
        // Three overlapping steps keep the pixel silhouette without an armor-like flat end.
        boolean up=key.contains("hair_point");
        float direction=up?-1:1;
        var bones=CubeListBuilder.create()
            .texOffs(0,tex).addBox(-w*.5f,-h*.28f-direction*h*.27f,-d*.5f,w,h*.56f,d)
            .texOffs(1,tex+1).addBox(-w*.34f,-h*.24f+direction*h*.01f,-d*.39f,w*.68f,h*.48f,d*.78f)
            .texOffs(3,tex+1).addBox(-w*.19f,-h*.20f+direction*h*.34f,-d*.25f,w*.38f,h*.40f,d*.50f);
        m.getRoot().addOrReplaceChild(key,bones,PartPose.offsetAndRotation(x,y,z,rx,ry,rz));
    }

    private static ModelPart head(){
        MeshDefinition m=new MeshDefinition();
        box(m,"crown",HAIR,0,-7.98f,.30f,8.0f,1.25f,7.68f,0,0,0);
        box(m,"quiff",EDGE,-.34f,-8.61f,-1.52f,4.9f,1.40f,3.55f,-.21f,-.15f,-.08f);
        box(m,"nape",HAIR,0,-4.10f,3.69f,7.45f,6.10f,1.42f,.03f,0,0);
        box(m,"nape_tip",MANE,.32f,-.87f,3.99f,4.28f,1.18f,1.00f,.19f,0,-.14f);
        for(int s:new int[]{-1,1}){
            String k=s<0?"r":"l";
            box(m,k+"swept_hair",HAIR,s*3.18f,-8.00f,1.15f,2.92f,1.86f,5.7f,-.18f,s*.22f,-s*.31f);
            tuft(m,k+"hair_point",EDGE,s*4.12f,-8.84f,2.73f,1.67f,1.91f,2.15f,-.52f,s*.26f,-s*.45f);
            box(m,k+"temple",HAIR,s*3.7f,-6.14f,-1.35f,1.15f,2.35f,3.81f,-.13f,s*.11f,s*.15f);
            box(m,k+"ear_base",EAR,s*4.12f,-4.60f,-.04f,1.15f,2.22f,1.33f,0,-s*.26f,-s*.40f);
            box(m,k+"ear_tip",MUZZLE,s*4.57f,-5.49f,.16f,.74f,1.42f,.86f,0,-s*.26f,-s*.49f);
            box(m,k+"sideburn",MANE,s*3.73f,-2.95f,-2.45f,1.25f,3.68f,2.92f,-.15f,-s*.13f,-s*.08f);
            tuft(m,k+"cheek_tip",UNDER,s*3.79f,-.67f,-2.05f,.83f,1.64f,1.95f,-.27f,-s*.15f,-s*.37f);
            box(m,k+"brow",MANE,s*1.58f,-5.16f,-3.99f,2.50f,.68f,.72f,0,0,-s*.20f);
            box(m,k+"fang",TOOTH,s*1.47f,-1.81f,-4.27f,.38f,.66f,.37f,0,0,-s*.15f);
        }
        box(m,"nose_bridge",MUZZLE,0,-3.72f,-4.03f,1.15f,1.63f,1.16f,.18f,0,0);
        box(m,"upper_muzzle",MUZZLE,0,-2.52f,-4.06f,3.82f,.93f,1.05f,.11f,0,0);
        box(m,"chin",UNDER,0,-.52f,-3.90f,3.78f,1.76f,1.60f,-.18f,0,0);
        box(m,"goatee",MANE,.06f,.54f,-4.15f,2.03f,1.32f,.95f,-.21f,0,-.04f);
        return finish(m);
    }

    private static ModelPart torso(){
        MeshDefinition m=new MeshDefinition();
        tuft(m,"neck_tuft",MANE,0,1.12f,-2.21f,3.59f,1.95f,.61f,-.14f,0,0);
        tuft(m,"chest_tuft",FUR,.13f,2.73f,-2.70f,1.52f,2.03f,.78f,-.09f,0,-.15f);
        tuft(m,"back_tuft",FUR,-.17f,2.06f,2.33f,2.32f,2.62f,.78f,-.11f,0,-.18f);
        for(int s:new int[]{-1,1}){
            tuft(m,"collar"+s,FUR,s*2.59f,.99f,-2.19f,1.64f,2.43f,.58f,-.08f,0,s*.34f);
            tuft(m,"scapula"+s,FUR,s*2.62f,2.64f,2.24f,1.38f,2.55f,.73f,.12f,0,s*.35f);
        }
        return finish(m);
    }

    private static ModelPart arm(int side,boolean slim){
        MeshDefinition m=new MeshDefinition();
        float outer=side*(slim?2.0f:3.0f), middle=side*(slim?.52f:1.0f), dy=slim?.5f:0;
        box(m,"shoulder",FUR,outer-side*.16f,-.61f+dy,.55f,1.38f,2.75f,2.25f,-.25f,0,-side*.20f);
        tuft(m,"shoulder_end",UNDER,outer+side*.24f,.66f+dy,.98f,.81f,1.7f,1.26f,-.21f,0,side*.26f);
        tuft(m,"forearm",FUR,outer-side*.09f,5.85f+dy,1.30f,1.27f,2.70f,1.82f,.18f,0,side*.18f);
        tuft(m,"wrist_tip",UNDER,outer-.22f*side,7.14f+dy,1.89f,.69f,1.62f,1.03f,-.20f,0,side*.24f);
        box(m,"knuckle_fur",FUR,middle,8.63f+dy,-1.96f,1.86f,1.07f,.55f,.16f,0,side*.09f);
        return finish(m);
    }

    private static ModelPart leg(){
        MeshDefinition m=new MeshDefinition();
        tuft(m,"calf",FUR,.86f,7.12f,2.02f,1.28f,2.9f,.85f,-.21f,0,.24f);
        tuft(m,"shin",FUR,-1.22f,6.73f,-1.99f,1.17f,2.03f,.67f,.12f,0,-.19f);
        return finish(m);
    }

    private static void draw(ModelPart bone,ModelPart fur,PoseStack pose,MultiBufferSource buffers,int light,int overlay){
        if(!bone.visible)return;
        pose.pushPose();
        bone.translateAndRotate(pose);
        fur.render(pose,buffers.getBuffer(TEXTURE),light,overlay);
        pose.popPose();
    }

    private static boolean slim(AbstractClientPlayer p){return "slim".equals(p.getModelName());}
    private static ModelPart armFur(boolean right,boolean slim){
        return slim?(right?RIGHT_SLIM:LEFT_SLIM):(right?RIGHT:LEFT);
    }

    @Override public void render(PoseStack pose,MultiBufferSource buffers,int light,AbstractClientPlayer p,
                                 float gait,float swing,float partial,float age,float yaw,float pitch){
        if(!Beast.appearance(p)||p.isInvisible())return;
        var model=getParentModel();
        boolean narrow=slim(p);
        int overlay=LivingEntityRenderer.getOverlayCoords(p,0);
        if(p.getItemBySlot(EquipmentSlot.HEAD).isEmpty())draw(model.head,HEAD,pose,buffers,light,overlay);
        if(p.getItemBySlot(EquipmentSlot.CHEST).isEmpty()){
            var skin=buffers.getBuffer(RenderType.entityCutoutNoCull(p.getSkinTextureLocation()));
            ColossusMuscles.bareTorso(model.body,pose,skin,light,overlay,MUSCLE);
            ColossusMuscles.bareArm(model.rightArm,true,narrow,pose,skin,light,overlay,MUSCLE);
            ColossusMuscles.bareArm(model.leftArm,false,narrow,pose,skin,light,overlay,MUSCLE);
            draw(model.body,TORSO,pose,buffers,light,overlay);
            draw(model.rightArm,armFur(true,narrow),pose,buffers,light,overlay);
            draw(model.leftArm,armFur(false,narrow),pose,buffers,light,overlay);
        }
        if(p.getItemBySlot(EquipmentSlot.LEGS).isEmpty()&&p.getItemBySlot(EquipmentSlot.FEET).isEmpty()){
            draw(model.rightLeg,LEG,pose,buffers,light,overlay);
            draw(model.leftLeg,LEG,pose,buffers,light,overlay);
        }
    }

    public static void hand(PoseStack pose,MultiBufferSource buffers,int light,AbstractClientPlayer p,ModelPart bone,boolean right){
        if(!Beast.appearance(p)||p.isInvisible()||!p.getItemBySlot(EquipmentSlot.CHEST).isEmpty())return;
        boolean slim=slim(p);
        var skin=buffers.getBuffer(RenderType.entityCutoutNoCull(p.getSkinTextureLocation()));
        ColossusMuscles.bareArm(bone,right,slim,pose,skin,light,OverlayTexture.NO_OVERLAY,MUSCLE);
        draw(bone,armFur(right,slim),pose,buffers,light,OverlayTexture.NO_OVERLAY);
    }
}
