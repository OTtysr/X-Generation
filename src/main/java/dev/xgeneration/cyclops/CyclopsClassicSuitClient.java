package dev.xgeneration.cyclops;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.SuitRig;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.RenderPlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Rig renderer for the classic Cyclops suit body pieces. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class CyclopsClassicSuitClient {
    private static final ModelLayerLocation CYCLOPS_LAYER =
        new ModelLayerLocation(XGeneration.id("cyclops_cosmetic_suit"), "main");
    private static final ModelLayerLocation DUMMY_HUMANOID =
        new ModelLayerLocation(XGeneration.id("cyclops_suit_dummy"), "main");

    private static SuitArmorModel cyclopsModel, cyclopsHandModel;

    private CyclopsClassicSuitClient() {}

    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
    public static final class SkinLayerHider {
        @SubscribeEvent
        public static void onRenderPlayerPre(RenderPlayerEvent.Pre e) {
            var player = e.getEntity();
            PlayerModel<?> model = e.getRenderer().getModel();
            if (CyclopsSuits.isClassicChest(player.getItemBySlot(EquipmentSlot.CHEST))) {
                model.jacket.visible = false;
                model.rightSleeve.visible = false;
                model.leftSleeve.visible = false;
            }
        }
    }

    @SubscribeEvent
    public static void registerLayers(EntityRenderersEvent.RegisterLayerDefinitions e) {
        e.registerLayerDefinition(DUMMY_HUMANOID,
            () -> LayerDefinition.create(HumanoidModel.createMesh(CubeDeformation.NONE, 0f), 64, 64));
        e.registerLayerDefinition(CYCLOPS_LAYER, () -> SuitRig.bake(XGeneration.ID, "cyclops_suit"));
    }

    /** The original Y-harness body pieces use the donor rig; the Classic helmet is separate. */
    public static HumanoidModel<?> classicArmor(EquipmentSlot slot, boolean slim) {
        ensureModels();
        cyclopsModel.prepare(slot);
        cyclopsModel.slimSleeves = slim;
        return cyclopsModel;
    }

    public static void classicSleeve(boolean right, boolean slim, ModelPart anchor, PoseStack pose,
                                     VertexConsumer out, int light) {
        ensureModels();
        SuitArmorModel.renderOn(pose, anchor,
            right ? cyclopsHandModel.rigRightArm : cyclopsHandModel.rigLeftArm,
            out, light, OverlayTexture.NO_OVERLAY, 1, 1, 1, 1, 1.08f, slim ? (right ? 1 : -1) : 0);
    }

    private static void ensureModels() {
        if (cyclopsModel != null) return;
        var set = Minecraft.getInstance().getEntityModels();
        ModelPart dummy = set.bakeLayer(DUMMY_HUMANOID);
        cyclopsModel = new SuitArmorModel(dummy, set.bakeLayer(CYCLOPS_LAYER));
        cyclopsHandModel = new SuitArmorModel(set.bakeLayer(DUMMY_HUMANOID), set.bakeLayer(CYCLOPS_LAYER));
    }

    private static final class SuitArmorModel extends HumanoidModel<LivingEntity> {
        private final ModelPart rigHead, rigBody, rigRightArm, rigLeftArm;
        private final ModelPart rigRightLeg, rigLeftLeg;
        private boolean slimSleeves;
        private EquipmentSlot activeSlot = EquipmentSlot.CHEST;

        SuitArmorModel(ModelPart dummyRoot, ModelPart rigRoot) {
            super(dummyRoot);
            this.rigHead = child(rigRoot, "head");
            this.rigBody = child(rigRoot, "body");
            this.rigRightArm = child(rigRoot, "right_arm");
            this.rigLeftArm = child(rigRoot, "left_arm");
            this.rigRightLeg = child(rigRoot, "right_leg");
            this.rigLeftLeg = child(rigRoot, "left_leg");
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
            switch (activeSlot) {
                case HEAD -> renderOn(pose, this.head, rigHead, vc, light, overlay, r, g, b, a, 1.06f);
                case CHEST -> {
                    renderOn(pose, this.body, rigBody, vc, light, overlay, r, g, b, a, 1.058f);
                    renderOn(pose, this.rightArm, rigRightArm, vc, light, overlay, r, g, b, a, 1.08f,
                        slimSleeves ? 1 : 0);
                    renderOn(pose, this.leftArm, rigLeftArm, vc, light, overlay, r, g, b, a, 1.08f,
                        slimSleeves ? -1 : 0);
                }
                case LEGS -> {
                    renderOn(pose, this.rightLeg, rigRightLeg, vc, light, overlay, r, g, b, a, 1.055f);
                    renderOn(pose, this.leftLeg, rigLeftLeg, vc, light, overlay, r, g, b, a, 1.055f);
                }
                case FEET -> {
                    renderOn(pose, this.rightLeg, rigRightLeg, vc, light, overlay, r, g, b, a, 1.068f);
                    renderOn(pose, this.leftLeg, rigLeftLeg, vc, light, overlay, r, g, b, a, 1.068f);
                }
                default -> {}
            }
        }

        private static void renderOn(PoseStack pose, ModelPart anchor, ModelPart rigPart,
                                     VertexConsumer vc, int light, int overlay,
                                     float r, float g, float b, float a, float scale) {
            renderOn(pose, anchor, rigPart, vc, light, overlay, r, g, b, a, scale, 0);
        }

        private static void renderOn(PoseStack pose, ModelPart anchor, ModelPart rigPart,
                                     VertexConsumer vc, int light, int overlay,
                                     float r, float g, float b, float a, float scale, int slimSide) {
            dev.xgeneration.colossus.ColossusAutoArmor.enterProcedural(anchor, pose, vc);
            pose.pushPose();
            anchor.translateAndRotate(pose);
            PartPose saved = rigPart.storePose();
            rigPart.setPos(0f, 0f, 0f);
            rigPart.xRot = 0f;
            rigPart.yRot = 0f;
            rigPart.zRot = 0f;
            pose.scale(scale, scale, scale);
            if (slimSide != 0) {
                // Keep the inner sleeve edge fixed at the shoulder. Retain the original atlas and cuff depth.
                pose.translate(slimSide * .25f / 16f, 0f, 0f);
                pose.scale(.75f, 1f, 1f);
            }
            rigPart.render(pose, vc, light, overlay, r, g, b, a);
            rigPart.loadPose(saved);
            pose.popPose();
            dev.xgeneration.colossus.ColossusAutoArmor.exit(anchor, vc);
        }
    }
}