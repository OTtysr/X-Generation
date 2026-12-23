package dev.xgeneration.hulk.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.colossus.ColossusAutoArmor;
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
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.DyeableLeatherItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.armortrim.ArmorTrim;
import net.minecraftforge.client.ForgeHooksClient;

/** Only the first-person arm. The vanilla armor layer already renders all equipped slots in third person. */
final class GammaArmorHand {
    private static EntityModelSet bakedFrom;
    private static HumanoidModel<AbstractClientPlayer> fallback;
    private GammaArmorHand() {}

    static void invalidate() { bakedFrom = null; fallback = null; }

    static void render(PoseStack pose, MultiBufferSource buffers, int light,
                       AbstractClientPlayer player, boolean right, float factor) {
        ItemStack stack = player.getItemBySlot(EquipmentSlot.CHEST);
        if (player.isInvisible() || !(stack.getItem() instanceof ArmorItem armor)
                || armor.getEquipmentSlot() != EquipmentSlot.CHEST) return;
        var mc = Minecraft.getInstance();
        var models = mc.getEntityModels();
        if (fallback == null || models != bakedFrom) {
            fallback = new HumanoidModel<>(models.bakeLayer(ModelLayers.PLAYER_OUTER_ARMOR));
            bakedFrom = models;
        }
        var src = right ? fallback.rightArm : fallback.leftArm;
        fallback.setAllVisible(false);
        fallback.young = false;
        src.visible = true;
        src.setPos(0F, 2F, 0F);
        src.setRotation(0F, 0F, 0F);
        src.xScale = src.zScale = Mth.lerp(factor, 1F, 1.28F);
        src.yScale = Mth.lerp(factor, 1F, 1.24F);

        Model selected = ForgeHooksClient.getArmorModel(player, stack, EquipmentSlot.CHEST, fallback);
        // A completely custom Model has no arm contract. Never draw its entire body in front of the camera.
        if (!(selected instanceof HumanoidModel<?> model)) return;
        var arm = right ? model.rightArm : model.leftArm;
        var parts = new ModelPart[]{model.head, model.hat, model.body, model.rightArm, model.leftArm,
            model.rightLeg, model.leftLeg};
        boolean[] visible = new boolean[parts.length];
        boolean young = model.young, skip = arm.skipDraw;
        PartPose previousPose = arm.storePose();
        float sx = arm.xScale, sy = arm.yScale, sz = arm.zScale;
        for (int i = 0; i < parts.length; i++) {
            visible[i] = parts[i].visible;
            parts[i].visible = parts[i] == arm;
        }
        try {
            model.young = false;
            arm.copyFrom(src);
            arm.skipDraw = false;
            Model fitted = ColossusAutoArmor.forJuggernaut(model, player, factor);
            if (armor instanceof DyeableLeatherItem dye) {
                int rgb = dye.getColor(stack);
                draw(fitted, pose, buffers.getBuffer(layer(player, stack, armor, null)), light,
                    ((rgb >> 16) & 255) / 255F, ((rgb >> 8) & 255) / 255F, (rgb & 255) / 255F);
                draw(fitted, pose, buffers.getBuffer(layer(player, stack, armor, "overlay")), light, 1F, 1F, 1F);
            } else {
                draw(fitted, pose, buffers.getBuffer(layer(player, stack, armor, null)), light, 1F, 1F, 1F);
            }
            ArmorTrim.getTrim(player.level().registryAccess(), stack).ifPresent(trim -> {
                var sprite = mc.getModelManager().getAtlas(Sheets.ARMOR_TRIMS_SHEET)
                    .getSprite(trim.outerTexture(armor.getMaterial()));
                draw(fitted, pose, sprite.wrap(buffers.getBuffer(Sheets.armorTrimsSheet())), light, 1F, 1F, 1F);
            });
            if (stack.hasFoil()) draw(fitted, pose, buffers.getBuffer(RenderType.armorEntityGlint()), light, 1F, 1F, 1F);
        } finally {
            model.young = young;
            arm.loadPose(previousPose);
            arm.xScale = sx; arm.yScale = sy; arm.zScale = sz; arm.skipDraw = skip;
            for (int i = 0; i < parts.length; i++) parts[i].visible = visible[i];
        }
    }

    private static RenderType layer(AbstractClientPlayer player, ItemStack stack, ArmorItem armor, String suffix) {
        var material = ResourceLocation.parse(armor.getMaterial().getName());
        String base = material.getNamespace() + ":textures/models/armor/" + material.getPath() + "_layer_1"
            + (suffix == null ? "" : "_" + suffix) + ".png";
        return RenderType.armorCutoutNoCull(ResourceLocation.parse(
            ForgeHooksClient.getArmorTexture(player, stack, base, EquipmentSlot.CHEST, suffix)));
    }

    private static void draw(Model model, PoseStack pose, VertexConsumer out, int light, float r, float g, float b) {
        model.renderToBuffer(pose, out, light, OverlayTexture.NO_OVERLAY, r, g, b, 1F);
    }
}
