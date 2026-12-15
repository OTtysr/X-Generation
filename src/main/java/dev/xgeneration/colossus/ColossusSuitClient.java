package dev.xgeneration.colossus;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.xgeneration.XGeneration;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelPart;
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
public final class ColossusSuitClient {
    private static final Map<ModelLayerLocation,ColossusSuitFit> ARMOR=new HashMap<>(),HAND=new HashMap<>();
    private ColossusSuitClient(){}
    private static ModelLayerLocation layer(ColossusSuits.Style s,EquipmentSlot slot,boolean slim){
        return new ModelLayerLocation(XGeneration.id("colossus_"+s.key),slot.getName()+(slim?"_slim":""));
    }
    private static boolean slim(LivingEntity e){return e instanceof AbstractClientPlayer p&&"slim".equals(p.getModelName());}
    @SubscribeEvent public static void layers(EntityRenderersEvent.RegisterLayerDefinitions e){
        for(var s:ColossusSuits.Style.values())for(var slot:new EquipmentSlot[]{EquipmentSlot.CHEST,EquipmentSlot.LEGS,EquipmentSlot.FEET}){
            for(boolean slim:new boolean[]{false,true})e.registerLayerDefinition(layer(s,slot,slim),()->ColossusSuitShapes.bake(s,slot,slim));
        }
    }
    private static ColossusSuitFit model(Map<ModelLayerLocation,ColossusSuitFit> map,ColossusSuits.Style style,EquipmentSlot slot,boolean slim){
        var key=layer(style,slot,slim);
        return map.computeIfAbsent(key,k->new ColossusSuitFit(Minecraft.getInstance().getEntityModels().bakeLayer(k),style,slot,slim));
    }
    private static float form(LivingEntity wearer){
        return wearer instanceof net.minecraft.world.entity.player.Player p?Colossus.form(p,Minecraft.getInstance().getFrameTime()):0;
    }
    public static IClientItemExtensions extension(ColossusSuits.Piece piece){
        return new IClientItemExtensions(){
            @Override public HumanoidModel<?> getHumanoidArmorModel(LivingEntity wearer,ItemStack stack,EquipmentSlot slot,HumanoidModel<?> original){
                return model(ARMOR,piece.style,slot,slim(wearer)).phase(form(wearer),ColossusDamage.wear(stack));
            }
        };
    }
    public static void hand(PoseStack pose,MultiBufferSource buffers,int light,AbstractClientPlayer p,ModelPart anchor,boolean right){
        var stack=p.getItemBySlot(EquipmentSlot.CHEST);
        if(p.isInvisible()||!(stack.getItem() instanceof ColossusSuits.Piece piece))return;
        var model=model(HAND,piece.style,EquipmentSlot.CHEST,slim(p)).phase(form(p),ColossusDamage.wear(stack));
        var arm=right?model.rightArm:model.leftArm;
        arm.copyFrom(anchor);
        ResourceLocation atlas=ResourceLocation.parse(piece.getArmorTexture(stack,p,EquipmentSlot.CHEST,null));
        model.drawArm(right,pose,buffers.getBuffer(RenderType.entityCutoutNoCull(atlas)),light);
    }
}
