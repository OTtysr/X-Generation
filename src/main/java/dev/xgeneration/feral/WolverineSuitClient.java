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
    private static final ModelLayerLocation UNDER = new ModelLayerLocation(XGeneration.id("wolverine_underlayer"), "legs");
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
        event.registerLayerDefinition(UNDER, () -> LayerDefinition.create(HumanoidModel.createMesh(new CubeDeformation(.085f), 0), 64, 64));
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
        if (style == WolverineSuits.Style.CLASSIC) {
            head.addOrReplaceChild("temple_wrap",
                CubeListBuilder.create().texOffs(32, 0).addBox(-4, -8, -4, 8, 8, 8,
                    new CubeDeformation(.43f)), PartPose.ZERO);
        }

        for (int side : new int[]{-1, 1}) {
            boolean right = side < 0;
            var width = slim ? 3 : 4;
            float armX = right ? (slim ? -2 : -3) : -1;
            var armBox = CubeListBuilder.create().texOffs(slim?32:40,slim?48:16);
            if (!right) armBox.mirror();
            var arm = root.addOrReplaceChild(right ? "right_arm" : "left_arm",
                armBox.addBox(armX, -2, -2, width, 12, 4, fit), PartPose.offset(side*5,slim?2.5f:2,0));
            for (int i = 0; i < FeralClient.CLAWS_PER_HAND; i++) {
                // A narrow three-port insert on the same outer wrist wall as the blade roots.
                float wall = FeralClient.wristSide(slim);
                float portX = right ? -wall - .33f : wall + .16f;
                arm.addOrReplaceChild("claw_port_" + i,
                    CubeListBuilder.create().texOffs(59, 59).addBox(portX, FeralClient.wristEnd(slim) - 1.36f,
                            FeralClient.clawDepth(i) - .36f, .17f, .82f, .72f), PartPose.ZERO);
            }
            // Only the outer texture paints shin guards. The inner leggings atlas leaves these UVs transparent.
            var leg = root.getChild(right ? "right_leg" : "left_leg");
            if (style == WolverineSuits.Style.CLASSIC) leg.addOrReplaceChild("boot_shin",
                CubeListBuilder.create().texOffs(32,33).addBox(-1.2f,-1.3f,-.5f,2,3,1),
                PartPose.offsetAndRotation(.15f*side,8.55f,-2.21f,.09f,0,.08f*side));
        }
        if (style == WolverineSuits.Style.CLASSIC) root.getChild("body").addOrReplaceChild("belt_buckle",
            CubeListBuilder.create().texOffs(40,34).addBox(-1.1f,-.72f,-.68f,2,2,1),
            PartPose.offset(.1f,10.5f,-2.11f));
        return LayerDefinition.create(mesh, 64, 64);
    }


    static IClientItemExtensions armor(WolverineSuits.Piece piece) {
        return new IClientItemExtensions() {
            @Override
            public HumanoidModel<?> getHumanoidArmorModel(LivingEntity entity, ItemStack stack, EquipmentSlot slot,
                                                         HumanoidModel<?> original) {
                return load(MODELS, slot == EquipmentSlot.LEGS ? UNDER : layer(piece.style(), slim(entity)));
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
        var model = load(FIRST_PERSON, layer(piece.style(), slim(player)));
        var arm = right ? model.rightArm : model.leftArm;
        arm.copyFrom(hand);
        var texture = ResourceLocation.parse(piece.getArmorTexture(chest, player, EquipmentSlot.CHEST, null));
        arm.render(pose, buffers.getBuffer(RenderType.entityCutoutNoCull(texture)), light, OverlayTexture.NO_OVERLAY);
    }
}
