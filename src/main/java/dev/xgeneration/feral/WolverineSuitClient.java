package dev.xgeneration.feral;

import dev.xgeneration.XGeneration;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.MultiBufferSource;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class WolverineSuitClient {

    private static final ModelLayerLocation FITTED_LEGS = new ModelLayerLocation(XGeneration.id("wolverine_classic"), "pants");
    private static final Map<ModelLayerLocation, HumanoidModel<?>> MODELS = new HashMap<>();
    private static final Map<ModelLayerLocation, HumanoidModel<?>> FIRST_PERSON = new HashMap<>();

    private WolverineSuitClient() {}

    static boolean slim(LivingEntity entity) {
        return entity instanceof AbstractClientPlayer player && "slim".equals(player.getModelName());
    }

    static ModelLayerLocation layer(WolverineSuits.Style style, boolean slim) {
        return new ModelLayerLocation(XGeneration.id("wolverine_" + style.key), slim ? "slim" : "default");
    }

    @SubscribeEvent
    public static void layers(EntityRenderersEvent.RegisterLayerDefinitions event) {

        event.registerLayerDefinition(FITTED_LEGS, WolverineSuitClient::fittedLegs);
        for (var style : WolverineSuits.Style.values()) {
            event.registerLayerDefinition(layer(style, false), () -> tailor(style, false));
            event.registerLayerDefinition(layer(style, true), () -> tailor(style, true));
        }
    }

    static LayerDefinition tailor(WolverineSuits.Style style, boolean slim) {
        var fit = new CubeDeformation(.18f);
        var mesh = HumanoidModel.createMesh(fit, 0);
        var root = mesh.getRoot();
        var head = root.getChild("head");
        root.addOrReplaceChild("hat", CubeListBuilder.create(), PartPose.ZERO);
        // The classic cloth cowl has an independent raised eye/temple wrap.
        // Transparent atlas pixels leave the forehead and lower face uncovered by the wrap.
        if (style != WolverineSuits.Style.ULTIMATE) {
            head.addOrReplaceChild("temple_wrap",
                CubeListBuilder.create().texOffs(32, 0).addBox(-4, -8, -4, 8, 8, 8,
                    new CubeDeformation(.43f)), PartPose.ZERO);
        }

        for (int side : new int[]{-1, 1}) {
            boolean right = side < 0;
            if (style != WolverineSuits.Style.ULTIMATE) {
                // Blockbench to ModelPart reverses X and Y. Both fins share the same cutout.
                head.addOrReplaceChild(right ? "right_fin" : "left_fin",
                    CubeListBuilder.create().texOffs(0, 32).mirror(right)
                        .addBox(-2, -3, -.25f, 4, 6, .5f),
                    PartPose.offsetAndRotation(side * 5.2742f, -6.3f, -2.3962f,
                        -.8428317f, -side * .545953f, side * 1.2175626f));
            }
            var width = slim ? 3 : 4;
            float armX = right ? (slim ? -2 : -3) : -1;
            var armBox = CubeListBuilder.create().texOffs(slim?32:40,slim?48:16);
            if (!right) armBox.mirror();
            var arm = root.addOrReplaceChild(right ? "right_arm" : "left_arm",
                armBox.addBox(armX, -2, -2, width, 12, 4, fit), PartPose.offset(side*5,slim?2.5f:2,0));
            for (int i = 0; i < FeralClient.CLAWS_PER_HAND; i++) {
                // Open the steel rim toward the fingertips. The widest bone root fits between the rails.
                float rimX = right ? -.35f : .17f;
                var port = CubeListBuilder.create()
                    .texOffs(50, 16).addBox(right ? -.21f : .17f, -.84f, -.40f, .04f, .92f, .80f)
                    .texOffs(59, 59).addBox(rimX, -1.02f, -.48f, .18f, .18f, .96f)
                    .texOffs(59, 59).addBox(rimX, -.84f, -.48f, .18f, .94f, .09f)
                    .texOffs(59, 59).addBox(rimX, -.84f, .39f, .18f, .94f, .09f);
                arm.addOrReplaceChild("claw_port_" + i, port, PartPose.offset(
                    side * FeralClient.wristSide(slim), FeralClient.wristEnd(slim), FeralClient.clawDepth(i)));
            }
            {
                int atlas = slim ? 16 : 0;
                arm.addOrReplaceChild("skin_shoulder", CubeListBuilder.create().texOffs(atlas, 48)
                    .addBox(armX, -2f, -2f, width, 2f, 4f, new CubeDeformation(shoulderDepth(style))), PartPose.ZERO);
                // Raised glove edge stops above the first claw opening.
                arm.addOrReplaceChild("skin_gauntlet", CubeListBuilder.create().texOffs(atlas, 56)
                    .addBox(armX, 4.85f, -2f, width, 2.2f, 4f, new CubeDeformation(gauntletDepth(style))), PartPose.ZERO);
                var leg = root.getChild(right ? "right_leg" : "left_leg");
                leg.addOrReplaceChild("skin_boot_cuff", CubeListBuilder.create().texOffs(16, 40)
                    .addBox(-2f, 7.65f, -2f, 4f, 1.35f, 4f, new CubeDeformation(bootDepth(style))), PartPose.ZERO);
            }
        }
        {
            root.getChild("body").addOrReplaceChild("skin_chest", CubeListBuilder.create().texOffs(48, 32)
                .addBox(-3f, 1f, -2.39f, 6f, 4f, 1f), PartPose.ZERO);
        }
        return LayerDefinition.create(mesh, 64, 64);
    }


    private static float shoulderDepth(WolverineSuits.Style style) {
        return switch (style) {
            case BROWN -> .22f;
            case ULTIMATE -> .34f;
            case ASTONISHING -> .29f;
            case XFORCE -> .24f;
            default -> .32f;
        };
    }

    private static float gauntletDepth(WolverineSuits.Style style) {
        return style == WolverineSuits.Style.XFORCE ? .21f : style == WolverineSuits.Style.ASTONISHING ? .29f : .26f;
    }

    private static float bootDepth(WolverineSuits.Style style) {
        return style == WolverineSuits.Style.BROWN ? .23f : style == WolverineSuits.Style.XFORCE ? .25f : .3f;
    }

    private static LayerDefinition fittedLegs() {
        var mesh = HumanoidModel.createMesh(new CubeDeformation(.115f), 0);
        mesh.getRoot().getChild("body").addOrReplaceChild("skin_x_buckle", CubeListBuilder.create().texOffs(42, 40)
            .addBox(-2f, 9f, -2.42f, 4f, 3f, 1f), PartPose.ZERO);
        return LayerDefinition.create(mesh, 64, 64);
    }

    static IClientItemExtensions armor(WolverineSuits.Piece piece) {
        return new IClientItemExtensions() {
            @Override
            public HumanoidModel<?> getHumanoidArmorModel(LivingEntity entity, ItemStack stack, EquipmentSlot slot,
                                                         HumanoidModel<?> original) {
                return load(MODELS, slot == EquipmentSlot.LEGS ? FITTED_LEGS : layer(piece.style(), slim(entity)));
            }
        };
    }

    private static HumanoidModel<?> load(Map<ModelLayerLocation, HumanoidModel<?>> models, ModelLayerLocation key) {
        return models.computeIfAbsent(key, k -> new HumanoidModel<>(Minecraft.getInstance().getEntityModels().bakeLayer(k)));
    }

    public static void gloveOnHand(PoseStack pose, MultiBufferSource buffers, int light, AbstractClientPlayer player,
                                   ModelPart hand, boolean right) {
        var chest = player.getItemBySlot(EquipmentSlot.CHEST);
        if (player.isInvisible() || !(chest.getItem() instanceof WolverineSuits.Piece piece)) return;
        // 受损手臂交由 DeadpoolDamageRenderer.endHand 用同步体素挖空的战衣袖筒+血肉+骨骼绘制。
        if (dev.xgeneration.deadpool.Deadpool.usesLimbDamage(player)
                && dev.xgeneration.deadpool.client.DeadpoolDamageRenderer.isLimbVoxelDamaged(
                    player, dev.xgeneration.deadpool.DeadpoolLimbDamage.armLimb(right))) return;
        var model = load(FIRST_PERSON, layer(piece.style(), slim(player)));
        var arm = right ? model.rightArm : model.leftArm;
        arm.copyFrom(hand);
        var texture = ResourceLocation.parse(piece.getArmorTexture(chest, player, EquipmentSlot.CHEST, null));
        arm.render(pose, buffers.getBuffer(RenderType.entityCutoutNoCull(texture)), light, OverlayTexture.NO_OVERLAY);
    }
}
