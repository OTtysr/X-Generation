package dev.xgeneration.feral;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.EntityModelSet;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.DyeableLeatherItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.armortrim.ArmorTrim;
import net.minecraftforge.client.ForgeHooksClient;

/** First-person counterpart to Forge's worn humanoid armor. Reuse the already fitted hand pose. */
public final class FangArmorHand {
    private static EntityModelSet bakedFrom;
    private static HumanoidModel<AbstractClientPlayer> fallback;
    private FangArmorHand(){}

    public static void render(PoseStack pose,MultiBufferSource buffers,int light,
                              AbstractClientPlayer player,ModelPart hand,boolean right){
        if(!FangPhysique.appearance(player) || player.isInvisible() || player.isSpectator() || !hand.visible)return;
        var slot=EquipmentSlot.CHEST;
        var stack=player.getItemBySlot(slot);
        if(!(stack.getItem() instanceof ArmorItem armor) || armor.getEquipmentSlot()!=slot)return;
        // Existing X-Generation suits (including Fang's two outfits) have their own arm renderer
        // in the same hand hook. Those already copy this fitted anchor; do not draw them twice.
        if(BuiltInRegistries.ITEM.getKey(stack.getItem()).getNamespace().equals(XGeneration.ID))return;

        var mc=Minecraft.getInstance();
        var models=mc.getEntityModels();
        if(models!=bakedFrom || fallback==null){
            fallback=new HumanoidModel<>(models.bakeLayer(ModelLayers.PLAYER_OUTER_ARMOR));
            bakedFrom=models;
        }
        var source=right?fallback.rightArm:fallback.leftArm;
        source.copyFrom(hand);
        fallback.setAllVisible(false);
        source.visible=true;
        fallback.young=false;

        Model selected=ForgeHooksClient.getArmorModel(player,stack,slot,fallback);
        // Non-humanoid custom renderers have no separable sleeve contract; preserve their native
        // third-person path rather than drawing an entire custom model in front of the camera.
        if(!(selected instanceof HumanoidModel<?> model))return;
        var arm=right?model.rightArm:model.leftArm;
        var parts=new ModelPart[]{model.head,model.hat,model.body,model.rightArm,model.leftArm,model.rightLeg,model.leftLeg};
        boolean[] visibility=new boolean[parts.length];
        boolean oldYoung=model.young,oldSkip=arm.skipDraw;
        PartPose oldPose=arm.storePose();
        float oldX=arm.xScale,oldY=arm.yScale,oldZ=arm.zScale;
        for(int i=0;i<parts.length;i++){
            visibility[i]=parts[i].visible;
            parts[i].visible=parts[i]==arm;
        }
        try{
            // Native copyFrom includes XYZ scale. No extra Fang or root scaling belongs here.
            arm.copyFrom(hand);
            arm.skipDraw=false;
            model.young=false;
            if(armor instanceof DyeableLeatherItem dye){
                int rgb=dye.getColor(stack);
                draw(model,pose,buffers.getBuffer(layer(player,stack,armor,null)),light,
                        ((rgb>>16)&255)/255f,((rgb>>8)&255)/255f,(rgb&255)/255f);
                draw(model,pose,buffers.getBuffer(layer(player,stack,armor,"overlay")),light,1,1,1);
            }else{
                draw(model,pose,buffers.getBuffer(layer(player,stack,armor,null)),light,1,1,1);
            }
            ArmorTrim.getTrim(player.level().registryAccess(),stack).ifPresent(trim->{
                var sprite=mc.getModelManager().getAtlas(Sheets.ARMOR_TRIMS_SHEET).getSprite(trim.outerTexture(armor.getMaterial()));
                draw(model,pose,sprite.wrap(buffers.getBuffer(Sheets.armorTrimsSheet())),light,1,1,1);
            });
            if(stack.hasFoil())draw(model,pose,buffers.getBuffer(RenderType.armorEntityGlint()),light,1,1,1);
        }finally{
            // Selected models may be cached by their mod and reused for a different entity.
            arm.loadPose(oldPose);
            arm.xScale=oldX;arm.yScale=oldY;arm.zScale=oldZ;arm.skipDraw=oldSkip;
            model.young=oldYoung;
            for(int i=0;i<parts.length;i++)parts[i].visible=visibility[i];
        }
    }

    private static RenderType layer(AbstractClientPlayer player,ItemStack stack,ArmorItem armor,String suffix){
        var material=ResourceLocation.parse(armor.getMaterial().getName());
        String base=material.getNamespace()+":textures/models/armor/"+material.getPath()+"_layer_1"
                +(suffix==null?"":"_"+suffix)+".png";
        return RenderType.armorCutoutNoCull(ResourceLocation.parse(
                ForgeHooksClient.getArmorTexture(player,stack,base,EquipmentSlot.CHEST,suffix)));
    }

    private static void draw(Model model,PoseStack pose,VertexConsumer output,int light,float r,float g,float b){
        model.renderToBuffer(pose,output,light,OverlayTexture.NO_OVERLAY,r,g,b,1);
    }
}
