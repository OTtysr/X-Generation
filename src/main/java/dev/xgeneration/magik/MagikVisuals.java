package dev.xgeneration.magik;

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
import net.minecraft.world.entity.HumanoidArm;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Non-equipment visual: silver sword-arm armor; Darkchylde's black armor and swept horns. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
public final class MagikVisuals extends RenderLayer<AbstractClientPlayer,PlayerModel<AbstractClientPlayer>> {
    private static final RenderType ARMOR=RenderType.entityCutoutNoCull(XGeneration.id("textures/entity/magik/armor.png"));
    private static final ModelPart RIGHT=arm(true,false,false),LEFT=arm(false,false,false),
        RIGHT_SLIM=arm(true,true,false),LEFT_SLIM=arm(false,true,false);
    private static final ModelPart DARK_RIGHT=arm(true,false,true),DARK_LEFT=arm(false,false,true),
        DARK_RIGHT_SLIM=arm(true,true,true),DARK_LEFT_SLIM=arm(false,true,true);
    private static final ModelPart HORNS=horns(), CHEST=chest();

    private MagikVisuals(PlayerRenderer p){super(p);}
    @SubscribeEvent public static void layers(EntityRenderersEvent.AddLayers e) {
        for(String key:e.getSkins()) if(e.getSkin(key) instanceof PlayerRenderer renderer) renderer.addLayer(new MagikVisuals(renderer));
    }
    private static void add(MeshDefinition m,String slot,int v,float x,float y,float z,float w,float h,float d,float rx,float ry,float rz) {
        m.getRoot().addOrReplaceChild(slot,CubeListBuilder.create().texOffs(0,v).addBox(
            -w*.5f,-h*.5f,-d*.5f,w,h,d),PartPose.offsetAndRotation(x,y,z,rx,ry,rz));
    }
    private static ModelPart build(MeshDefinition m){return LayerDefinition.create(m,64,64).bakeRoot();}
    private static ModelPart arm(boolean right,boolean slim,boolean dark){
        var m=new MeshDefinition();
        float x=(right?-1:1)*(slim?.5f:1f), y=slim?.5f:0f;
        float w=slim?3.64f:4.64f;
        int a=dark?32:0, b=dark?48:16;
        add(m,"bracer",a,x,y+7.22f,0,w,5.70f,4.63f,0,0,0);
        add(m,"wrist_cuff",b,x,y+9.33f,0,w+.20f,1.22f,4.84f,0,0,0);
        add(m,"raised_steel",b,x,y+6.77f,-2.29f,w*.58f,3.96f,.58f,0,0,0);
        if(dark){
            float side=right?-1:1;
            add(m,"pauldron",32,x+side*.44f,y-.45f,0,w+1.3f,2.62f,5.0f,0,0,side*.18f);
            add(m,"pauldron_tip",48,x+side*(w*.5f+1.1f),y-1.41f,0,1.48f,3.46f,2.26f,0,0,side*.55f);
        }
        return build(m);
    }
    private static ModelPart horns(){
        var m=new MeshDefinition();
        for(int k : new int[]{-1,1}) {
            add(m,"horn_base"+k,32,k*3.08f,-7.25f,1.63f,2.11f,3.15f,2.12f,-.44f,0,k*.40f);
            add(m,"horn_mid"+k,48,k*4.10f,-9.32f,2.18f,1.43f,3.72f,1.54f,-.28f,0,k*.49f);
            add(m,"horn_tip"+k,32,k*4.70f,-11.29f,3.06f,.66f,2.36f,.81f,-.50f,0,k*.12f);
        }
        return build(m);
    }
    private static ModelPart chest(){
        var m=new MeshDefinition();
        add(m,"vest",32,0,4.55f,0,8.55f,8.70f,4.68f,0,0,0);
        for(int k:new int[]{-1,1}) add(m,"burnished_strap"+k,48,k*1.67f,3.19f,-2.50f,1.14f,6.22f,.59f,0,0,k*.28f);
        return build(m);
    }
    private static void draw(ModelPart bone,ModelPart armor,PoseStack pose,MultiBufferSource buffers,int light,int overlay){
        if(!bone.visible)return;
        pose.pushPose();
        try{bone.translateAndRotate(pose);armor.render(pose,buffers.getBuffer(ARMOR),light,overlay);}
        finally{pose.popPose();}
    }
    @Override public void render(PoseStack pose, MultiBufferSource buffers,int light,AbstractClientPlayer p,
                                 float limb,float swing,float tick,float age,float yaw,float pitch){
        if(p.isInvisible()||!Magik.powered(p))return;
        var model=getParentModel();
        boolean slim="slim".equals(p.getModelName());
        boolean dark=Magik.darkchylde(p);
        int overlay=LivingEntityRenderer.getOverlayCoords(p,0);
        if(dark){
            draw(model.head,HORNS,pose,buffers,light,overlay);
            draw(model.body,CHEST,pose,buffers,light,overlay);
            draw(model.rightArm,slim?DARK_RIGHT_SLIM:DARK_RIGHT,pose,buffers,light,overlay);
            draw(model.leftArm,slim?DARK_LEFT_SLIM:DARK_LEFT,pose,buffers,light,overlay);
        }else{
            HumanoidArm side=Magik.sword(p.getMainHandItem())==2?p.getMainArm()
                :Magik.sword(p.getOffhandItem())==2?p.getMainArm().getOpposite():null;
            if(side==HumanoidArm.RIGHT)draw(model.rightArm,slim?RIGHT_SLIM:RIGHT,pose,buffers,light,overlay);
            if(side==HumanoidArm.LEFT)draw(model.leftArm,slim?LEFT_SLIM:LEFT,pose,buffers,light,overlay);
        }
    }
}
