package dev.xgeneration.nightcrawler;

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
public final class NightcrawlerSuitClient {
    private static final Map<ModelLayerLocation,HumanoidModel<LivingEntity>> ARMOR=new HashMap<>(),HAND=new HashMap<>();
    private static final EquipmentSlot[] SLOTS={EquipmentSlot.CHEST,EquipmentSlot.LEGS,EquipmentSlot.FEET};
    private NightcrawlerSuitClient(){}
    private static ModelLayerLocation layer(NightcrawlerSuits.Style s,EquipmentSlot slot,boolean slim){
        return new ModelLayerLocation(XGeneration.id("nightcrawler_suit_"+s.key),slot.getName()+(slim?"_slim":""));
    }
    private static boolean slim(LivingEntity e){return e instanceof AbstractClientPlayer p&&"slim".equals(p.getModelName());}
    @SubscribeEvent public static void layers(EntityRenderersEvent.RegisterLayerDefinitions e){
        for(var s:NightcrawlerSuits.Style.values())for(var slot:SLOTS)for(boolean slim:new boolean[]{false,true})
            e.registerLayerDefinition(layer(s,slot,slim),()->mesh(s,slot,slim));
    }
    private static HumanoidModel<LivingEntity> model(Map<ModelLayerLocation,HumanoidModel<LivingEntity>> cache,
                                                    NightcrawlerSuits.Style style,EquipmentSlot slot,boolean slim){
        var key=layer(style,slot,slim);
        return cache.computeIfAbsent(key,k->new HumanoidModel<>(Minecraft.getInstance().getEntityModels().bakeLayer(k)));
    }
    private static LayerDefinition mesh(NightcrawlerSuits.Style style,EquipmentSlot slot,boolean slim){
        var mesh=HumanoidModel.createMesh(CubeDeformation.NONE,0);
        var root=mesh.getRoot();
        root.addOrReplaceChild("head",CubeListBuilder.create(),PartPose.ZERO);
        root.addOrReplaceChild("hat",CubeListBuilder.create(),PartPose.ZERO);
        var torso=CubeListBuilder.create();
        if(slot==EquipmentSlot.CHEST)
            torso.texOffs(16,16).addBox(-4,0,-2,8,12,4,new CubeDeformation(.28f,.14f,.30f));
        if(slot==EquipmentSlot.LEGS)
            torso.texOffs(72,84).addBox(-4,10,-2,8,2,4,new CubeDeformation(.23f,.065f,.235f));
        root.addOrReplaceChild("body",torso,PartPose.ZERO);
        for(boolean right:new boolean[]{true,false}){
            var sleeve=CubeListBuilder.create();
            if(slot==EquipmentSlot.CHEST){
                int width=slim?3:4;
                float x=right?1-width:-1;
                int u=slim?(right?40:32):(right?64:88),v=slim?(right?16:48):24;
                sleeve.texOffs(u,v).addBox(x,-2,-2,width,12,4,new CubeDeformation(.30f,.25f,.29f));
                // Match the reference silhouette. Modern has only the fitted sleeve.
                if(style!=NightcrawlerSuits.Style.MODERN){
                    float outward=style==NightcrawlerSuits.Style.CLASSIC?.55f:.43f;
                    float tipHeight=style==NightcrawlerSuits.Style.CLASSIC?-.72f:-.54f;
                    float shoulderX=x+(width-4)*.5f;
                    sleeve.texOffs(right?80:104,0).addBox(shoulderX,-2.10f+tipHeight,-2,4,3,4,
                        new CubeDeformation(outward,.04f,.37f));
                }
            }
            root.addOrReplaceChild(right?"right_arm":"left_arm",sleeve,PartPose.offset(right?-5:5,slim?2.5f:2,0));
            var pants=CubeListBuilder.create();
            if(slot==EquipmentSlot.LEGS)
                pants.texOffs(right?0:24,73).addBox(-2,0,-2,4,style.bootRow,4,new CubeDeformation(.305f,.075f,.305f));
            else if(slot==EquipmentSlot.FEET)
                pants.texOffs(right?0:24,96).addBox(-2,style.bootRow,-2,4,12-style.bootRow,4,new CubeDeformation(.36f,.13f,.51f));
            root.addOrReplaceChild(right?"right_leg":"left_leg",pants,PartPose.offset(right?-1.9f:1.9f,12,0));
        }
        return LayerDefinition.create(mesh,128,128);
    }
    public static IClientItemExtensions extension(NightcrawlerSuits.Piece p){
        return new IClientItemExtensions(){
            @Override public HumanoidModel<?> getHumanoidArmorModel(LivingEntity wearer,ItemStack stack,EquipmentSlot slot,HumanoidModel<?> original){
                var fitted=model(ARMOR,p.style,slot,slim(wearer));
                // Copy animated joints of the live model, including wall hang / kick.
                // Forge copies original joint pivots, rotations and active render parts.
                return fitted;
            }
        };
    }
    public static void hand(PoseStack pose,MultiBufferSource buffers,int light,AbstractClientPlayer player,ModelPart anchor,boolean right){
        var stack=player.getItemBySlot(EquipmentSlot.CHEST);
        if(player.isInvisible()||!(stack.getItem() instanceof NightcrawlerSuits.Piece p))return;
        var fitted=model(HAND,p.style,EquipmentSlot.CHEST,slim(player));
        var arm=right?fitted.rightArm:fitted.leftArm;
        arm.copyFrom(anchor);
        arm.visible=true;
        arm.render(pose,buffers.getBuffer(RenderType.entityCutoutNoCull(ResourceLocation.parse(
            p.getArmorTexture(stack,player,EquipmentSlot.CHEST,null)))),light,OverlayTexture.NO_OVERLAY);
    }
}