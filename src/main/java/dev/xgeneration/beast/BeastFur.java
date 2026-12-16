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
    private static final int MUZZLE=24, MANE=36, UNDER=60, EAR=72, TOOTH=84;
    private static final float MUSCLE=.20f+.80f*BeastSilhouette.MUSCLE_BLEND;
    private static final RenderType TEXTURE=RenderType.entityCutoutNoCull(XGeneration.id("textures/entity/beast/fur.png"));
    private static final RenderType GRAY_TEXTURE=RenderType.entityCutoutNoCull(XGeneration.id("textures/entity/beast/gray_fur.png"));
    private static final ModelPart HEAD=head(false,true), FACE=head(true,true);
    private static final ModelPart BLUE_HEAD=head(false,false), BLUE_FACE=head(true,false);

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

    private static ModelPart head(boolean underHelmet,boolean gray){
        MeshDefinition m=new MeshDefinition();
        for(int s:new int[]{-1,1}){
            String k=s<0?"r":"l";
            if(!underHelmet)box(m,k+"ear_base",EAR,s*(gray?4.12f:3.98f),-4.60f,-.04f,gray?1.15f:.88f,gray?2.22f:1.95f,1.33f,0,-s*.26f,-s*.40f);
            if(!underHelmet)box(m,k+"ear_tip",MUZZLE,s*(gray?4.57f:4.3f),gray?-5.49f:-5.35f,.16f,.74f,gray?1.42f:.91f,.86f,0,-s*.26f,-s*.49f);
            if(gray&&!underHelmet)box(m,k+"brow",MANE,s*1.58f,-5.16f,-3.99f,2.50f,.68f,.72f,0,0,-s*.20f);
            box(m,k+"fang",TOOTH,s*(gray?1.47f:1.40f),gray?-1.81f:-1.45f,gray?-4.27f:-4.02f,.38f,gray?.66f:.43f,gray?.37f:.25f,0,0,-s*.15f);
        }
        if(gray){
            box(m,"nose_bridge",MUZZLE,0,-3.72f,-4.03f,1.15f,1.63f,1.16f,.18f,0,0);
            box(m,"upper_muzzle",MUZZLE,0,-2.52f,-4.06f,3.82f,.93f,1.05f,.11f,0,0);
            box(m,"chin",UNDER,0,-.52f,-3.90f,3.78f,1.76f,1.60f,-.18f,0,0);
        }else{
            // Paint the bridge into the face; a low, broad tip breaks the side silhouette without a raised strip.
            box(m,"nose_tip",MUZZLE,0,-2.57f,-3.98f,1.10f,.56f,.42f,.14f,0,0);
            for(int side:new int[]{-1,1})
                box(m,side<0?"right_nose_wing":"left_nose_wing",MUZZLE,side*.48f,-2.52f,-3.91f,.43f,.51f,.28f,.09f,side*.33f,-side*.18f);
        }
        return finish(m);
    }

    private static final net.minecraft.tags.TagKey<net.minecraft.world.item.Item> CLOSED_HELMETS=net.minecraft.tags.TagKey.create(
        net.minecraft.core.registries.Registries.ITEM,XGeneration.id("beast_closed_face_helmets"));

    public static boolean exposesFace(net.minecraft.world.item.ItemStack helmet){
        if(helmet.isEmpty())return true;
        var item=helmet.getItem();
        if(helmet.is(CLOSED_HELMETS)||item instanceof net.minecraft.world.item.StandingAndWallBlockItem||helmet.is(net.minecraft.world.item.Items.CARVED_PUMPKIN))return false;
        return !(item instanceof dev.xgeneration.cyclops.CyclopsSuits.Piece && dev.xgeneration.cyclops.CyclopsSuits.integratedVisor(helmet));
    }

    private static boolean slim(AbstractClientPlayer p){return "slim".equals(p.getModelName());}

    private static void headStrands(ModelPart bone,BeastSoftFur fur,PoseStack pose,
                                    MultiBufferSource buffers,int light,int overlay,boolean underHelmet){
        if(!bone.visible)return;
        pose.pushPose();
        try {
            bone.translateAndRotate(pose);
            (fur.gray()?(underHelmet?FACE:HEAD):(underHelmet?BLUE_FACE:BLUE_HEAD)).render(pose,buffers.getBuffer(fur.gray()?GRAY_TEXTURE:TEXTURE),light,overlay);
            BeastHeadStrands.render(fur,underHelmet);
        } finally { pose.popPose(); }
    }

    private static void torsoStrands(ModelPart bone,BeastSoftFur fur,PoseStack pose,boolean openCoat){
        if(!bone.visible)return;
        pose.pushPose();
        try { bone.translateAndRotate(pose); BeastBodyStrands.torso(fur,openCoat); }
        finally { pose.popPose(); }
    }

    private static void armStrands(ModelPart bone,BeastSoftFur fur,PoseStack pose,boolean right,boolean slim,boolean bracers){
        armStrands(bone,fur,pose,right,slim,bracers,false);
    }

    private static void armStrands(ModelPart bone,BeastSoftFur fur,PoseStack pose,boolean right,boolean slim,boolean bracers,boolean forearmOnly){
        if(!bone.visible)return;
        pose.pushPose();
        try { bone.translateAndRotate(pose); BeastBodyStrands.arm(fur,right,slim,bracers,forearmOnly); }
        finally { pose.popPose(); }
    }

    private static void legStrands(ModelPart bone,BeastSoftFur fur,PoseStack pose,boolean right,boolean boots,boolean pants,boolean shinGuard,boolean coatTails,boolean longTrousers){
        if(!bone.visible)return;
        pose.pushPose();
        try { bone.translateAndRotate(pose); BeastBodyStrands.leg(fur,right,boots,pants,shinGuard,coatTails,longTrousers); }
        finally { pose.popPose(); }
    }

    @Override public void render(PoseStack pose,MultiBufferSource buffers,int light,AbstractClientPlayer p,
                                 float gait,float swing,float partial,float age,float yaw,float pitch){
        if(!Beast.appearance(p)||p.isInvisible())return;
        var model=getParentModel();
        boolean narrow=slim(p);
        int overlay=LivingEntityRenderer.getOverlayCoords(p,0);
        var fur=new BeastSoftFur(pose,buffers,light,overlay,p,partial);
        var helmet=p.getItemBySlot(EquipmentSlot.HEAD);
        if(exposesFace(helmet))headStrands(model.head,fur,pose,buffers,light,overlay,!helmet.isEmpty()&&!BeastSuits.glasses(helmet));
        var chest=p.getItemBySlot(EquipmentSlot.CHEST);
        var legs=p.getItemBySlot(EquipmentSlot.LEGS);
        var feet=p.getItemBySlot(EquipmentSlot.FEET);
        boolean openCoat=BeastSuits.is(chest,BeastSuits.Style.LAB_COAT),bracers=BeastSuits.is(chest,BeastSuits.Style.X_SUIT);
        boolean fittedLegs=BeastSuits.is(legs,BeastSuits.Style.X_SUIT),shinGuard=BeastSuits.is(feet,BeastSuits.Style.X_SUIT);
        boolean longTrousers=BeastSuits.is(legs,BeastSuits.Style.FIELD_TROUSERS);
        boolean vanillaSleeve=BeastSilhouette.vanillaOpenArms(chest);
        boolean showTorso=chest.isEmpty()||openCoat||bracers,showArms=chest.isEmpty()||openCoat||bracers||vanillaSleeve;
        if(showTorso||showArms){
            var skin=buffers.getBuffer(RenderType.entityCutoutNoCull(p.getSkinTextureLocation()));
            if(showTorso)ColossusMuscles.bareTorso(model.body,pose,skin,light,overlay,MUSCLE);
            if(showArms){
                ColossusMuscles.bareArm(model.rightArm,true,narrow,pose,skin,light,overlay,MUSCLE);
                ColossusMuscles.bareArm(model.leftArm,false,narrow,pose,skin,light,overlay,MUSCLE);
            }
            if(showTorso&&!bracers)torsoStrands(model.body,fur,pose,openCoat);
            if(showArms&&!openCoat){
                armStrands(model.rightArm,fur,pose,true,narrow,bracers,vanillaSleeve);
                armStrands(model.leftArm,fur,pose,false,narrow,bracers,vanillaSleeve);
            }
        }
        if(showArms){
            BeastNails.hands(model.rightArm,pose,buffers,light,overlay,true,narrow);
            BeastNails.hands(model.leftArm,pose,buffers,light,overlay,false,narrow);
        }
        if(legs.isEmpty()||fittedLegs||longTrousers){
            var skin=buffers.getBuffer(RenderType.entityCutoutNoCull(p.getSkinTextureLocation()));
            ColossusMuscles.bareLeg(model.rightLeg,true,pose,skin,light,overlay);
            ColossusMuscles.bareLeg(model.leftLeg,false,pose,skin,light,overlay);
            boolean boots=!feet.isEmpty()&&!shinGuard;
            legStrands(model.rightLeg,fur,pose,true,boots,fittedLegs,shinGuard,openCoat,longTrousers);
            legStrands(model.leftLeg,fur,pose,false,boots,fittedLegs,shinGuard,openCoat,longTrousers);
            if(!boots){
                BeastNails.feet(model.rightLeg,pose,buffers,light,overlay);
                BeastNails.feet(model.leftLeg,pose,buffers,light,overlay);
            }
        }
    }

    static void armoredHand(PoseStack pose,MultiBufferSource buffers,int light,AbstractClientPlayer p,ModelPart bone,boolean right,boolean drawSkin){
        int overlay=OverlayTexture.NO_OVERLAY;
        boolean narrow=slim(p);
        if(drawSkin){
            var skin=buffers.getBuffer(RenderType.entityCutoutNoCull(p.getSkinTextureLocation()));
            ColossusMuscles.bareArm(bone,right,narrow,pose,skin,light,overlay,MUSCLE);
            return;
        }
        var strands=new BeastSoftFur(pose,buffers,light,overlay,p,net.minecraft.client.Minecraft.getInstance().getFrameTime());
        armStrands(bone,strands,pose,right,narrow,false,true);
        BeastNails.hands(bone,pose,buffers,light,overlay,right,narrow);
    }

    public static void hand(PoseStack pose,MultiBufferSource buffers,int light,AbstractClientPlayer p,ModelPart bone,boolean right){
        if(!Beast.appearance(p)||p.isInvisible())return;
        var chest=p.getItemBySlot(EquipmentSlot.CHEST);
        boolean bracers=BeastSuits.is(chest,BeastSuits.Style.X_SUIT);
        if(BeastSuits.is(chest,BeastSuits.Style.LAB_COAT)){
            BeastNails.hands(bone,pose,buffers,light,OverlayTexture.NO_OVERLAY,right,slim(p));
            return;
        }
        if(!chest.isEmpty()&&!bracers)return;
        boolean slim=slim(p);
        var skin=buffers.getBuffer(RenderType.entityCutoutNoCull(p.getSkinTextureLocation()));
        ColossusMuscles.bareArm(bone,right,slim,pose,skin,light,OverlayTexture.NO_OVERLAY,MUSCLE);
        var fur=new BeastSoftFur(pose,buffers,light,OverlayTexture.NO_OVERLAY,p,net.minecraft.client.Minecraft.getInstance().getFrameTime());
        armStrands(bone,fur,pose,right,slim,bracers);
        BeastNails.hands(bone,pose,buffers,light,OverlayTexture.NO_OVERLAY,right,slim);
    }
}
