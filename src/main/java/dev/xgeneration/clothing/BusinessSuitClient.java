package dev.xgeneration.clothing;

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
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
public final class BusinessSuitClient {
    private static final Map<ModelLayerLocation,HumanoidModel<LivingEntity>> ARMOR=new HashMap<>(),HANDS=new HashMap<>();
    private static final EquipmentSlot[] SLOTS={EquipmentSlot.CHEST,EquipmentSlot.LEGS,EquipmentSlot.FEET};
    static int wornDraws, sleeveDraws;
    private BusinessSuitClient(){}
    public static boolean slim(Entity e){return e instanceof AbstractClientPlayer p && "slim".equals(p.getModelName());}
    private static ModelLayerLocation key(EquipmentSlot slot,boolean slim){
        return new ModelLayerLocation(XGeneration.id("business_suit"),slot.getName()+(slim?"_slim":""));
    }
    @SubscribeEvent public static void layers(EntityRenderersEvent.RegisterLayerDefinitions event){
        for(var slot:SLOTS)for(boolean slim:new boolean[]{false,true})
            event.registerLayerDefinition(key(slot,slim),()->mesh(slot,slim));
    }
    private static HumanoidModel<LivingEntity> load(Map<ModelLayerLocation,HumanoidModel<LivingEntity>> cache,EquipmentSlot slot,boolean slim){
        return cache.computeIfAbsent(key(slot,slim),k->new HumanoidModel<>(Minecraft.getInstance().getEntityModels().bakeLayer(k)));
    }
    private static LayerDefinition mesh(EquipmentSlot slot,boolean slim){
        var mesh=HumanoidModel.createMesh(CubeDeformation.NONE,0);
        var root=mesh.getRoot();
        root.addOrReplaceChild("head",CubeListBuilder.create(),PartPose.ZERO);
        root.addOrReplaceChild("hat",CubeListBuilder.create(),PartPose.ZERO);
        var body=CubeListBuilder.create();
        if(slot==EquipmentSlot.CHEST)body.texOffs(16,16).addBox(-4,0,-2,8,12,4,new CubeDeformation(.27f,.12f,.31f))
                .texOffs(16,32).addBox(-4,0,-2,8,12,4,new CubeDeformation(.43f,.21f,.47f));
        root.addOrReplaceChild("body",body,PartPose.ZERO);
        for(boolean right:new boolean[]{true,false}){
            var arm=CubeListBuilder.create();
            if(slot==EquipmentSlot.CHEST){
                int w=slim?3:4;float x=right?1-w:-1;
                arm.texOffs(right?40:32,right?16:48).addBox(x,-2,-2,w,12,4,new CubeDeformation(.28f,.10f,.28f))
                        .texOffs(right?40:48,right?32:48).addBox(x,-2,-2,w,12,4,new CubeDeformation(.42f,.19f,.42f));
            }
            root.addOrReplaceChild(right?"right_arm":"left_arm",arm,PartPose.offset(right?-5:5,slim?2.5f:2,0));
            var leg=CubeListBuilder.create();
            int u=right?0:16, v=right?16:48;
            if(slot==EquipmentSlot.LEGS)leg.texOffs(u,v).addBox(-2,0,-2,4,9,4,new CubeDeformation(.30f,.03f,.30f));
            if(slot==EquipmentSlot.FEET)leg.texOffs(u,v).addBox(-2,9,-2,4,3,4,new CubeDeformation(.32f,.045f,.39f))
                    .texOffs(0,right?32:48).addBox(-2,9,-2,4,3,4,new CubeDeformation(.41f,.065f,.48f));
            root.addOrReplaceChild(right?"right_leg":"left_leg",leg,PartPose.offset(right?-1.9f:1.9f,12,0));
        }
        return LayerDefinition.create(mesh,64,64);
    }
    public static IClientItemExtensions extension(){
        return new IClientItemExtensions(){
            @Override public HumanoidModel<?> getHumanoidArmorModel(LivingEntity entity,ItemStack stack,EquipmentSlot slot,HumanoidModel<?> original){
                wornDraws++;
                return load(ARMOR,slot,slim(entity));
            }
        };
    }
    public static void sleeve(PoseStack pose,MultiBufferSource buffers,int light,AbstractClientPlayer owner,ModelPart anchor,boolean right){
        if(owner.isInvisible() || !owner.getItemBySlot(EquipmentSlot.CHEST).is(BusinessSuit.JACKET.get()))return;
        boolean slim=slim(owner);
        var model=load(HANDS,EquipmentSlot.CHEST,slim);
        var arm=right?model.rightArm:model.leftArm;
        arm.copyFrom(anchor);arm.visible=true;
        var tex=ResourceLocation.parse(BusinessSuit.texture(EquipmentSlot.CHEST,slim));
        arm.render(pose,buffers.getBuffer(RenderType.entityCutoutNoCull(tex)),light,OverlayTexture.NO_OVERLAY);
        sleeveDraws++;
    }
}
