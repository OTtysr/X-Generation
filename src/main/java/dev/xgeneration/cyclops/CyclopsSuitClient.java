package dev.xgeneration.cyclops;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.SuitRig;
import dev.xgeneration.XGeneration;
import dev.xgeneration.phoenixfive.PhoenixFiveClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.RenderPlayerEvent;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * 3D SuitRig armor renderer for Cyclops & Phoenix Cyclops cosmetic suits.
 * Automatically switches Phoenix Cyclops suit pieces between PhoenixPixel (red-gold)
 * and DarkPhoenixCyclops (emissive cyan-white) whenever the wearer enters Dark Phoenix Form!
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class CyclopsSuitClient {
    private static final ModelLayerLocation CYCLOPS_LAYER = new ModelLayerLocation(XGeneration.id("cyclops_cosmetic_suit"), "main");
    private static final ModelLayerLocation PHOENIX_FULL_LAYER = new ModelLayerLocation(XGeneration.id("phoenix_cyclops_full_suit"), "main");
    private static final ModelLayerLocation DARK_PHOENIX_LAYER = new ModelLayerLocation(XGeneration.id("dark_phoenix_full_suit"), "main");
    private static final ModelLayerLocation DUMMY_HUMANOID = new ModelLayerLocation(XGeneration.id("cyclops_suit_dummy"), "main");

    private static SuitArmorModel cyclopsModel;
    private static SuitArmorModel phoenixModel;
    private static SuitArmorModel darkPhoenixModel;

    private CyclopsSuitClient() {}

    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
    public static final class SkinLayerHider {
        @SubscribeEvent
        public static void onRenderPlayerPre(RenderPlayerEvent.Pre e) {
            var player = e.getEntity();
            PlayerModel<?> model = e.getRenderer().getModel();
            if (player.getItemBySlot(EquipmentSlot.HEAD).getItem() instanceof CyclopsSuits.Piece) {
                model.hat.visible = false;
            }
            if (player.getItemBySlot(EquipmentSlot.CHEST).getItem() instanceof CyclopsSuits.Piece) {
                model.jacket.visible = false;
                model.rightSleeve.visible = false;
                model.leftSleeve.visible = false;
            }
            if (player.getItemBySlot(EquipmentSlot.LEGS).getItem() instanceof CyclopsSuits.Piece
                || player.getItemBySlot(EquipmentSlot.FEET).getItem() instanceof CyclopsSuits.Piece) {
                model.rightPants.visible = false;
                model.leftPants.visible = false;
            }
        }
    }

    @SubscribeEvent
    public static void registerLayers(EntityRenderersEvent.RegisterLayerDefinitions e) {
        e.registerLayerDefinition(DUMMY_HUMANOID, () -> LayerDefinition.create(HumanoidModel.createMesh(CubeDeformation.NONE, 0f), 64, 64));
        e.registerLayerDefinition(CYCLOPS_LAYER, () -> SuitRig.bake(XGeneration.ID, "cyclops_suit"));
        e.registerLayerDefinition(PHOENIX_FULL_LAYER, () -> SuitRig.bake(XGeneration.ID, "phoenix_cyclops_full"));
        e.registerLayerDefinition(DARK_PHOENIX_LAYER, () -> SuitRig.bake(XGeneration.ID, "dark_phoenix_cyclops"));
    }

    static IClientItemExtensions extensions(CyclopsSuits.Piece piece) {
        return new IClientItemExtensions() {
            @Override
            public HumanoidModel<?> getHumanoidArmorModel(LivingEntity wearer, ItemStack stack,
                                                          EquipmentSlot slot, HumanoidModel<?> original) {
                ensureModels();
                SuitArmorModel m;
                if (piece.kind() == CyclopsSuits.SetKind.CYCLOPS) {
                    m = cyclopsModel;
                } else {
                    m = PhoenixFiveClient.isDarkPhoenix(wearer) ? darkPhoenixModel : phoenixModel;
                }
                m.prepare(slot);
                return m;
            }
        };
    }

    private static void ensureModels() {
        if (cyclopsModel != null) return;
        var set = Minecraft.getInstance().getEntityModels();
        ModelPart dummy = set.bakeLayer(DUMMY_HUMANOID);
        cyclopsModel = new SuitArmorModel(dummy, set.bakeLayer(CYCLOPS_LAYER), true, false);
        phoenixModel = new SuitArmorModel(set.bakeLayer(DUMMY_HUMANOID), set.bakeLayer(PHOENIX_FULL_LAYER), true, false);
        darkPhoenixModel = new SuitArmorModel(set.bakeLayer(DUMMY_HUMANOID), set.bakeLayer(DARK_PHOENIX_LAYER), true, true);
    }

    private static final class SuitArmorModel extends HumanoidModel<LivingEntity> {
        private final ModelPart rigHead, rigBody, rigRightArm, rigLeftArm;
        private final ModelPart rigRightLeg, rigLeftLeg, rigRightBoot, rigLeftBoot;
        private final boolean splitBoots;
        private final boolean emissive;
        private EquipmentSlot activeSlot = EquipmentSlot.CHEST;

        SuitArmorModel(ModelPart dummyRoot, ModelPart rigRoot, boolean splitBoots, boolean emissive) {
            super(dummyRoot);
            this.splitBoots = splitBoots;
            this.emissive = emissive;
            this.rigHead = child(rigRoot, "head");
            this.rigBody = child(rigRoot, "body");
            this.rigRightArm = child(rigRoot, "right_arm");
            this.rigLeftArm = child(rigRoot, "left_arm");
            this.rigRightLeg = child(rigRoot, "right_leg");
            this.rigLeftLeg = child(rigRoot, "left_leg");
            this.rigRightBoot = rigRoot.hasChild("right_boot") ? rigRoot.getChild("right_boot") : rigRightLeg;
            this.rigLeftBoot = rigRoot.hasChild("left_boot") ? rigRoot.getChild("left_boot") : rigLeftLeg;
        }

        private static ModelPart child(ModelPart root, String name) {
            return root.hasChild(name) ? root.getChild(name) : root;
        }

        void prepare(EquipmentSlot slot) {
            this.activeSlot = slot;
        }

        @Override
        public void renderToBuffer(PoseStack pose, VertexConsumer vc, int light, int overlay,
                                   float r, float g, float b, float a) {
            int renderLight = emissive ? LightTexture.FULL_BRIGHT : light;
            switch (activeSlot) {
                case HEAD -> renderOn(pose, this.head, rigHead, vc, renderLight, overlay, r, g, b, a, 1.06f);
                case CHEST -> {
                    renderOn(pose, this.body, rigBody, vc, renderLight, overlay, r, g, b, a, 1.058f);
                    renderOn(pose, this.rightArm, rigRightArm, vc, renderLight, overlay, r, g, b, a, 1.08f);
                    renderOn(pose, this.leftArm, rigLeftArm, vc, renderLight, overlay, r, g, b, a, 1.08f);
                }
                case LEGS -> {
                    renderOn(pose, this.rightLeg, rigRightLeg, vc, renderLight, overlay, r, g, b, a, 1.055f);
                    renderOn(pose, this.leftLeg, rigLeftLeg, vc, renderLight, overlay, r, g, b, a, 1.055f);
                }
                case FEET -> {
                    if (splitBoots) {
                        renderOn(pose, this.rightLeg, rigRightBoot, vc, renderLight, overlay, r, g, b, a, 1.065f);
                        renderOn(pose, this.leftLeg, rigLeftBoot, vc, renderLight, overlay, r, g, b, a, 1.065f);
                    } else {
                        renderOn(pose, this.rightLeg, rigRightBoot, vc, renderLight, overlay, r, g, b, a, 1.068f);
                        renderOn(pose, this.leftLeg, rigLeftBoot, vc, renderLight, overlay, r, g, b, a, 1.068f);
                    }
                }
                default -> {}
            }
        }

        private static void renderOn(PoseStack pose, ModelPart anchor, ModelPart rigPart,
                                     VertexConsumer vc, int light, int overlay,
                                     float r, float g, float b, float a, float scale) {
            pose.pushPose();
            anchor.translateAndRotate(pose);
            // Reset rigPart's own pivot offset because anchor.translateAndRotate ALREADY moved to the limb pivot!
            PartPose saved = rigPart.storePose();
            rigPart.setPos(0f, 0f, 0f);
            rigPart.xRot = 0f;
            rigPart.yRot = 0f;
            rigPart.zRot = 0f;
            pose.scale(scale, scale, scale);
            rigPart.render(pose, vc, light, overlay, r, g, b, a);
            rigPart.loadPose(saved);
            pose.popPose();
        }
    }
}
