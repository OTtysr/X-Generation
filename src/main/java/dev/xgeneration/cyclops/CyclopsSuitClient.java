package dev.xgeneration.cyclops;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.xgeneration.XGeneration;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
public final class CyclopsSuitClient {
    private static final Map<ModelLayerLocation,CyclopsSuitContour> ARMOR=new HashMap<>(),HAND=new HashMap<>();
    private static final EquipmentSlot[] SLOTS={EquipmentSlot.HEAD,EquipmentSlot.CHEST,EquipmentSlot.LEGS,EquipmentSlot.FEET};
    static final float VISOR_SEATED_Z=-4.13f;
    static final float CLASSIC_SEATED_Z=-4.20f;
    static final float CLASSIC_SEATED_Y=-4.00f;
    static final float CLASSIC_LENS_HEIGHT=1.08f;
    static final float CLASSIC_LENS_INSET=.30f/.89f;
    private CyclopsSuitClient(){}
    private static ModelLayerLocation layer(CyclopsSuits.Style s,EquipmentSlot slot,boolean slim){
        return new ModelLayerLocation(XGeneration.id("cyclops_suit_"+s.key),slot.getName()+(slim?"_slim":""));
    }
    private static boolean slim(LivingEntity e){return e instanceof AbstractClientPlayer p&&"slim".equals(p.getModelName());}
    @SubscribeEvent public static void layers(EntityRenderersEvent.RegisterLayerDefinitions e){
        for(var s:CyclopsSuits.Style.values())for(var slot:SLOTS)for(boolean slim:new boolean[]{false,true})
            e.registerLayerDefinition(layer(s,slot,slim),()->mesh(s,slot,slim));
    }
    private static CyclopsSuitContour model(Map<ModelLayerLocation,CyclopsSuitContour> cache,
                                                    CyclopsSuits.Style style,EquipmentSlot slot,boolean slim){
        var key=layer(style,slot,slim);
        return cache.computeIfAbsent(key,k->new CyclopsSuitContour(Minecraft.getInstance().getEntityModels().bakeLayer(k),slot,slim,style));
    }
    private static LayerDefinition mesh(CyclopsSuits.Style style,EquipmentSlot slot,boolean slim){
        var mesh=HumanoidModel.createMesh(CubeDeformation.NONE,0);
        var root=mesh.getRoot();
        var hood=CubeListBuilder.create();
        if(slot==EquipmentSlot.HEAD)hood.texOffs(0,0).addBox(-4,-8,-4,8,8,8,new CubeDeformation(style==CyclopsSuits.Style.CLASSIC?.12f:.08f));
        var head=root.addOrReplaceChild("head",hood,PartPose.ZERO);
        root.addOrReplaceChild("hat",CubeListBuilder.create(),PartPose.ZERO);
        if(slot==EquipmentSlot.HEAD){
            var lens=CubeListBuilder.create().texOffs(80,0)
                .addBox(-4,-1.0f,-1+(style==CyclopsSuits.Style.CLASSIC?CLASSIC_LENS_INSET:0f),8,2,1,new CubeDeformation(.14f,.09f,.15f))
                .texOffs(100,0).addBox(-4.64f,-.95f,-.31f,1,2,2,new CubeDeformation(.07f,.10f,.12f))
                .texOffs(110,0).addBox(3.64f,-.95f,-.31f,1,2,2,new CubeDeformation(.07f,.10f,.12f));
            head.addOrReplaceChild("integrated_visor",lens,PartPose.offset(0,-4.08f,VISOR_SEATED_Z));
        }
        var torso=CubeListBuilder.create();
        if(slot==EquipmentSlot.CHEST)
            torso.texOffs(16,16).addBox(-4,0,-2,8,12,4,new CubeDeformation(.30f,.14f,.30f));
        if(slot==EquipmentSlot.LEGS)
            torso.texOffs(72,84).addBox(-4,10,-2,8,2,4,new CubeDeformation(.24f,.065f,.235f));
        root.addOrReplaceChild("body",torso,PartPose.ZERO);
        for(boolean right:new boolean[]{true,false}){
            var sleeve=CubeListBuilder.create();
            if(slot==EquipmentSlot.CHEST){
                int width=slim?3:4;
                int u=slim?(right?64:88):(right?40:32),v=slim?24:(right?16:48);
                sleeve.texOffs(u,v).addBox(right?1-width:-1,-2,-2,width,12,4,new CubeDeformation(.31f,.24f,.31f));
            }
            root.addOrReplaceChild(right?"right_arm":"left_arm",sleeve,PartPose.offset(right?-5:5,slim?2.5f:2,0));
            var leg=CubeListBuilder.create();
            if(slot==EquipmentSlot.LEGS)
                leg.texOffs(right?0:24,73).addBox(-2,0,-2,4,8,4,new CubeDeformation(.31f,.08f,.31f));
            else if(slot==EquipmentSlot.FEET)
                leg.texOffs(right?0:24,96).addBox(-2,8,-2,4,4,4,new CubeDeformation(.38f,.13f,.50f));
            root.addOrReplaceChild(right?"right_leg":"left_leg",leg,PartPose.offset(right?-1.9f:1.9f,12,0));
        }
        return LayerDefinition.create(mesh,128,128);
    }
    public static IClientItemExtensions extension(CyclopsSuits.Piece p){
        return new IClientItemExtensions(){
            @Override public HumanoidModel<?> getHumanoidArmorModel(LivingEntity wearer,ItemStack stack,EquipmentSlot slot,HumanoidModel<?> original){
                if(p.style==CyclopsSuits.Style.CLASSIC&&slot!=EquipmentSlot.HEAD)
                    return dev.xgeneration.phoenixfive.PhoenixCyclopsSuitClient.classicArmor(slot,slim(wearer));
                var fitted=model(ARMOR,p.style,slot,slim(wearer));
                fitted.vanillaContour(wearer instanceof AbstractClientPlayer player&&dev.xgeneration.colossus.Colossus.form(player,Minecraft.getInstance().getFrameTime())>.20f);
                if(slot==EquipmentSlot.HEAD){
                    var visor=fitted.head.getChild("integrated_visor");
                    float lift=wearer instanceof AbstractClientPlayer who?CyclopsClient.visorLift(who,Minecraft.getInstance().getFrameTime()):0f;
                    poseVisor(visor,lift,p.style==CyclopsSuits.Style.CLASSIC);
                }
                return fitted;
            }
        };
    }
    static void poseVisor(ModelPart visor,float lift){poseVisor(visor,lift,false);}
    static void poseVisor(ModelPart visor,float lift,boolean classic){
        visor.y=(classic?CLASSIC_SEATED_Y:-4.08f)-1.60f*lift;
        visor.z=(classic?CLASSIC_SEATED_Z:VISOR_SEATED_Z)-.40f*lift;
        visor.xRot=-.49f*lift;
        visor.xScale=.94f;visor.yScale=classic?CLASSIC_LENS_HEIGHT:.76f;visor.zScale=.89f;
    }
    static void integratedVisorTransform(PoseStack pose,float lift,boolean classic){
        pose.translate(0,((classic?CLASSIC_SEATED_Y:-4.08f)-1.60f*lift)/16f,
            ((classic?CLASSIC_SEATED_Z:VISOR_SEATED_Z)-.40f*lift)/16f);
        pose.mulPose(com.mojang.math.Axis.XP.rotation(-.49f*lift));
        pose.scale(.94f,classic?CLASSIC_LENS_HEIGHT:.76f,.89f);
    }
    public static void hand(PoseStack pose,MultiBufferSource buffers,int light,AbstractClientPlayer player,ModelPart anchor,boolean right){
        var stack=player.getItemBySlot(EquipmentSlot.CHEST);
        if(player.isInvisible()||!(stack.getItem() instanceof CyclopsSuits.Piece p))return;
        if(p.style==CyclopsSuits.Style.CLASSIC){
            var atlas=ResourceLocation.parse(p.getArmorTexture(stack,player,EquipmentSlot.CHEST,null));
            dev.xgeneration.phoenixfive.PhoenixCyclopsSuitClient.classicSleeve(right,slim(player),anchor,pose,
                buffers.getBuffer(RenderType.entityCutoutNoCull(atlas)),light);
            return;
        }
        var fitted=model(HAND,p.style,EquipmentSlot.CHEST,slim(player));
        var arm=right?fitted.rightArm:fitted.leftArm;
        arm.copyFrom(anchor);
        arm.visible=true;
        var atlas=ResourceLocation.parse(p.getArmorTexture(stack,player,EquipmentSlot.CHEST,null));
        fitted.sleeve(right,pose,buffers.getBuffer(RenderType.entityCutoutNoCull(atlas)),light,OverlayTexture.NO_OVERLAY,1,1,1,1);
    }
}