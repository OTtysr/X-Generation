package dev.xgeneration.iceman.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.xgeneration.XGeneration;
import dev.xgeneration.iceman.IcemanSuits;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;

/** Close-fitting cloth models; intentional cutouts retain the player's human or ice-form skin. */
public final class IcemanSuitClient {
    private static final Map<FitKey, HumanoidModel<LivingEntity>> ARMOR = new HashMap<>();
    private static final Map<FitKey, HumanoidModel<LivingEntity>> HAND = new HashMap<>();
    private record FitKey(IcemanSuits.Style style, EquipmentSlot slot, boolean slim) {}
    private record Relief(String parent, String detail, float w, float h, float d) {}

    private IcemanSuitClient() {}

    public static boolean slim(Entity wearer) {
        return wearer instanceof AbstractClientPlayer player && "slim".equals(player.getModelName());
    }

    public static String texture(IcemanSuits.Style style, Entity wearer, EquipmentSlot slot) {
        String section = switch (slot) {
            case LEGS -> "_leggings";
            case FEET -> "_boots";
            default -> slim(wearer) ? "_slim" : "_wide";
        };
        return XGeneration.ID + ":textures/entity/iceman/suits/" + style.key + section + ".png";
    }

    public static IClientItemExtensions extension(IcemanSuits.Piece piece) {
        return new IClientItemExtensions() {
            @Override
            public HumanoidModel<?> getHumanoidArmorModel(LivingEntity wearer, ItemStack stack,
                                                          EquipmentSlot slot, HumanoidModel<?> original) {
                return ARMOR.computeIfAbsent(new FitKey(piece.style, slot, slim(wearer)), IcemanSuitClient::model);
            }
        };
    }

    private static HumanoidModel<LivingEntity> model(FitKey key) {
        EquipmentSlot slot = key.slot();
        boolean slim = key.slim(), red = key.style() == IcemanSuits.Style.RED_BLACK;
        boolean white = key.style() == IcemanSuits.Style.WHITE_CYAN;
        var mesh = HumanoidModel.createMesh(CubeDeformation.NONE, 0f);
        var root = mesh.getRoot();
        List<Relief> details = new ArrayList<>();
        root.addOrReplaceChild("head", CubeListBuilder.create(), PartPose.ZERO);
        root.addOrReplaceChild("hat", CubeListBuilder.create(), PartPose.ZERO);
        var torso = CubeListBuilder.create();
        if (slot == EquipmentSlot.CHEST)
            torso.texOffs(16, 16).addBox(-4, 0, -2, 8, 12, 4, new CubeDeformation(.31f, .075f, .31f));
        var body = root.addOrReplaceChild("body", torso, PartPose.ZERO);

        for (boolean right : new boolean[]{true, false}) {
            int sign = right ? -1 : 1;
            int width = slim ? 3 : 4;
            float armX = right ? 1 - width : -1;
            String armName = right ? "right_arm" : "left_arm";
            String legName = right ? "right_leg" : "left_leg";
            var sleeve = CubeListBuilder.create();
            if (slot == EquipmentSlot.CHEST)
                sleeve.texOffs(right ? 40 : 32, right ? 16 : 48)
                    .addBox(armX, -2, -2, width, red ? 3 : 12, 4, new CubeDeformation(.33f, .07f, .33f));
            var sleevePart = root.addOrReplaceChild(armName, sleeve,
                PartPose.offset(right ? -5 : 5, slim ? 2.5f : 2f, 0));

            var leg = CubeListBuilder.create();
            boolean shorts = slot == EquipmentSlot.LEGS && red;
            boolean boot = slot == EquipmentSlot.FEET && !red;
            if (slot == EquipmentSlot.LEGS || boot) {
                float bulk = boot ? .37f : .29f;
                leg.texOffs(right ? 0 : 16, right ? 16 : 48)
                    .addBox(-2, 0, -2, 4, shorts ? 5 : 12, 4, new CubeDeformation(bulk, .03f, bulk));
            }
            var legPart = root.addOrReplaceChild(legName, leg, PartPose.offset(right ? -1.9f : 1.9f, 12, 0));

            if (slot == EquipmentSlot.CHEST) {
                // Low-profile stitching stays off the front of the torso and its badges.
                seam(body, details, "body", right ? "waist_r" : "waist_l", false,
                    sign * 4.34f, 10.58f, .02f, .13f, .63f, 3.70f);
                seam(sleevePart, details, armName, "shoulder", false,
                    armX + width * .5f, -2.075f, .18f, width - .31f, .19f, 3.42f);
                seam(sleevePart, details, armName, "shoulder_edge", true,
                    armX + width * .5f, -2.148f, -.97f, width - .60f, .105f, .27f);
                float cuffY = red ? .78f : white ? 7.77f : 9.64f;
                seam(sleevePart, details, armName, "front_cuff", true,
                    armX + width * .5f, cuffY, -2.364f, width - .16f, .30f, .13f);
                seam(sleevePart, details, armName, "side_cuff", false,
                    right ? armX - .362f : armX + width + .362f, cuffY, .05f, .13f, .35f, 3.25f);
            } else if (shorts) {
                seam(legPart, details, legName, "shorts_hem", false,
                    0, 4.79f, -2.323f, 3.76f, .34f, .13f);
            } else if (boot) {
                seam(legPart, details, legName, "ankle_piping", false,
                    sign * 2.399f, 8.25f, 0, .13f, .44f, 3.70f);
                seam(legPart, details, legName, "heel_edge", true,
                    0, 11.50f, 2.399f, 3.56f, .31f, .13f);
            }
        }
        // HD art retains normalized vanilla UV; relief tiles sit in unused columns 56–63.
        ModelPart baked = LayerDefinition.create(mesh, 64, 64).bakeRoot();
        for (Relief detail : details) {
            ModelPart child = baked.getChild(detail.parent()).getChild(detail.detail());
            child.xScale = detail.w();
            child.yScale = detail.h();
            child.zScale = detail.d();
        }
        return new HumanoidModel<>(baked);
    }

    private static void seam(PartDefinition parent, List<Relief> details, String parentName, String name,
                             boolean light, float x, float y, float z, float w, float h, float d) {
        parent.addOrReplaceChild(name, CubeListBuilder.create().texOffs(light ? 60 : 56, 16)
            .addBox(-.5f, -.5f, -.5f, 1, 1, 1), PartPose.offset(x, y, z));
        details.add(new Relief(parentName, name, w, h, d));
    }

    public static void hand(PoseStack pose, MultiBufferSource buffers, int light, AbstractClientPlayer player,
                            ModelPart anchor, boolean right) {
        if (!anchor.visible || player.isInvisible()
            || !(player.getItemBySlot(EquipmentSlot.CHEST).getItem() instanceof IcemanSuits.Piece piece)) return;
        var key = new FitKey(piece.style, EquipmentSlot.CHEST, slim(player));
        var model = HAND.computeIfAbsent(key, IcemanSuitClient::model);
        var sleeve = right ? model.rightArm : model.leftArm;
        sleeve.copyFrom(anchor);
        sleeve.visible = true;
        var atlas = ResourceLocation.parse(texture(piece.style, player, EquipmentSlot.CHEST));
        sleeve.render(pose, buffers.getBuffer(RenderType.entityCutoutNoCull(atlas)), light, OverlayTexture.NO_OVERLAY);
    }
}
