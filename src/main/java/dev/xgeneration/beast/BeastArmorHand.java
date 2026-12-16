package dev.xgeneration.beast;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.xgeneration.colossus.Colossus;
import dev.xgeneration.colossus.ColossusAutoArmor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.DyeableLeatherItem;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.client.ForgeHooksClient;

/** First person uses the same armor fit, pose and material rules as the worn model. */
public final class BeastArmorHand {
    private BeastArmorHand() {}
    private static net.minecraft.client.model.geom.EntityModelSet bakedFrom;
    private static HumanoidModel<?> fallbackModel;

    public static boolean render(PoseStack pose, MultiBufferSource buffers, int light,
                                 AbstractClientPlayer player, HumanoidModel<?> skinModel, ModelPart hand, boolean right) {
        boolean human=BeastHuman.appearance(player);
        if ((!human&&!Beast.appearance(player)) || player.isInvisible()
                || Colossus.form(player, Minecraft.getInstance().getFrameTime()) > 0) return false;
        var slot = EquipmentSlot.CHEST;
        var stack = player.getItemBySlot(slot);
        if (!(stack.getItem() instanceof ArmorItem armor) || armor.getEquipmentSlot() != slot) return false;
        // Decode the original Forge armor model, not a substitute sleeve using the player skin.
        var models = Minecraft.getInstance().getEntityModels();
        if (models != bakedFrom || fallbackModel == null) {
            fallbackModel = new HumanoidModel<>(models.bakeLayer(ModelLayers.PLAYER_OUTER_ARMOR));
            bakedFrom = models;
        }
        var fallback = fallbackModel;
        var source = right ? fallback.rightArm : fallback.leftArm;
        source.copyFrom(hand);
        fallback.setAllVisible(false);
        source.visible = true;
        if (!(ForgeHooksClient.getArmorModel(player, stack, slot, fallback) instanceof HumanoidModel<?> model)) return false;
        var arm = right ? model.rightArm : model.leftArm;
        // Forge copies the common pose, but a custom model may opt out of that copy.
        arm.copyFrom(hand);
        boolean openHand=stack.getItem() instanceof BeastSuits.Piece;
        boolean vanillaSleeve=BeastSilhouette.vanillaOpenArms(stack);
        if(human){
            hand.render(pose,buffers.getBuffer(RenderType.entityCutoutNoCull(player.getSkinTextureLocation())),light,OverlayTexture.NO_OVERLAY);
        }
        else if(vanillaSleeve)BeastFur.armoredHand(pose,buffers,light,player,hand,right,true);
        else if(openHand){
            var skin=buffers.getBuffer(RenderType.entityCutoutNoCull(player.getSkinTextureLocation()));
            ColossusAutoArmor.beastHand(skinModel,player,hand,pose,skin,light,OverlayTexture.NO_OVERLAY);
        }
        var parts = new ModelPart[]{model.head,model.hat,model.body,model.rightArm,model.leftArm,model.rightLeg,model.leftLeg};
        boolean[] visible = new boolean[parts.length];
        boolean oldYoung=model.young;
        // Vanilla draws the hand directly. A fresh armor model defaults to the baby body transform.
        model.young=false;
        for (int i = 0; i < parts.length; i++) {
            visible[i] = parts[i].visible;
            parts[i].visible = parts[i] == arm;
        }
        try {
            if (armor instanceof DyeableLeatherItem dye) {
                int c = dye.getColor(stack);
                pass(pose,buffers,light,player,model,stack,armor,human,null,(c>>16&255)/255f,(c>>8&255)/255f,(c&255)/255f);
                pass(pose,buffers,light,player,model,stack,armor,human,"overlay",1,1,1);
            } else {
                pass(pose,buffers,light,player,model,stack,armor,human,null,1,1,1);
            }
            if(!human&&vanillaSleeve)BeastFur.armoredHand(pose,buffers,light,player,hand,right,false);
            else if(!human&&openHand)BeastNails.hands(hand,pose,buffers,light,OverlayTexture.NO_OVERLAY,right,"slim".equals(player.getModelName()));
            return true;
        } finally {
            model.young=oldYoung;
            for (int i = 0; i < parts.length; i++) parts[i].visible = visible[i];
        }
    }

    private static void pass(PoseStack pose, MultiBufferSource buffers, int light,
                             AbstractClientPlayer player, HumanoidModel<?> model, ItemStack stack,
                             ArmorItem armor, boolean human, String overlay, float red, float green, float blue) {
        var material = ResourceLocation.parse(armor.getMaterial().getName());
        String fallback = material.getNamespace()+":textures/models/armor/"+material.getPath()
            +"_layer_1"+(overlay==null?"":"_"+overlay)+".png";
        var texture = ResourceLocation.parse(ForgeHooksClient.getArmorTexture(player,stack,fallback,EquipmentSlot.CHEST,overlay));
        var buffer = ItemRenderer.getArmorFoilBuffer(buffers,RenderType.armorCutoutNoCull(texture),false,stack.hasFoil());
        (human?model:ColossusAutoArmor.forBeast(model,player)).renderToBuffer(pose,buffer,light,OverlayTexture.NO_OVERLAY,red,green,blue,1);
    }
}
