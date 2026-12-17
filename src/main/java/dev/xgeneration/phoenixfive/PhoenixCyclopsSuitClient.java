package dev.xgeneration.phoenixfive;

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
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.resources.ResourceLocation;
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
 * 3D SuitRig armor renderer for Y-Harness Cyclops & Phoenix Cyclops cosmetic suits.
 * Automatically switches Phoenix Cyclops suit pieces between PhoenixPixel (red-gold)
 * and DarkPhoenixCyclops (emissive cyan-white) whenever the wearer enters Dark Phoenix Form,
 * and hides covered player-skin cubes while preserving the independent armor rig.
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class PhoenixCyclopsSuitClient {
    private static final ModelLayerLocation CYCLOPS_LAYER = new ModelLayerLocation(XGeneration.id("cyclops_cosmetic_suit"), "main");
    private static final ModelLayerLocation PHOENIX_FULL_LAYER = new ModelLayerLocation(XGeneration.id("phoenix_cyclops_full_suit"), "main");
    private static final ModelLayerLocation DARK_PHOENIX_LAYER = new ModelLayerLocation(XGeneration.id("dark_phoenix_full_suit"), "main");
    private static final ModelLayerLocation DUMMY_HUMANOID = new ModelLayerLocation(XGeneration.id("phoenix_cyclops_suit_dummy"), "main");

    private static SuitArmorModel cyclopsModel,cyclopsHandModel;
    private static SuitArmorModel phoenixModel;
    private static SuitArmorModel darkPhoenixModel;

    private PhoenixCyclopsSuitClient() {}

    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
    public static final class SkinLayerHider {
        @SubscribeEvent
        public static void onRenderPlayerPre(RenderPlayerEvent.Pre e) {
            var player = e.getEntity();
            PlayerModel<?> model = e.getRenderer().getModel();
            boolean helmet = phoenixPiece(player, EquipmentSlot.HEAD);
            boolean chest = phoenixPiece(player, EquipmentSlot.CHEST);
            boolean legs = phoenixPiece(player, EquipmentSlot.LEGS);
            boolean boots = phoenixPiece(player, EquipmentSlot.FEET);
            if (helmet) model.hat.visible = false; // Keep the inner head and face.
            if (chest) {
                model.body.visible = false;
                model.rightArm.visible = false;
                model.leftArm.visible = false;
            }
            if (chest || dev.xgeneration.cyclops.CyclopsSuits.isClassicChest(player.getItemBySlot(EquipmentSlot.CHEST))) {
                model.jacket.visible = false;
                model.rightSleeve.visible = false;
                model.leftSleeve.visible = false;
            }
            if (legs || boots) {
                model.rightPants.visible = false;
                model.leftPants.visible = false;
            }
            // Vanilla's foot and thigh share one cube. Only hide it when both armor pieces cover it.
            if (legs && boots) {
                model.rightLeg.visible = false;
                model.leftLeg.visible = false;
            }
        }
    }

    private static boolean phoenixPiece(LivingEntity player, EquipmentSlot slot) {
        return player.getItemBySlot(slot).getItem() instanceof PhoenixCyclopsSuits.Piece piece
            && piece.kind() == PhoenixCyclopsSuits.SetKind.PHOENIX_CYCLOPS
            && piece.getEquipmentSlot() == slot;
    }

    /** Substitute the suit arm itself, not a second shell over the vanilla skin hand. */
    public static boolean phoenixSleeve(PoseStack pose, MultiBufferSource buffers, int light,
                                        AbstractClientPlayer player, ModelPart anchor, boolean right) {
        if (player.isInvisible() || !phoenixPiece(player, EquipmentSlot.CHEST)) return false;
        ensureModels();
        boolean dark = PhoenixFiveClient.isDarkPhoenix(player);
        SuitArmorModel m = dark ? darkPhoenixModel : phoenixModel;
        ItemStack stack = player.getItemBySlot(EquipmentSlot.CHEST);
        var atlas = ResourceLocation.parse(((PhoenixCyclopsSuits.Piece)stack.getItem())
            .getArmorTexture(stack, player, EquipmentSlot.CHEST, null));
        SuitArmorModel.renderOn(pose, anchor, right ? m.rigRightArm : m.rigLeftArm,
            buffers.getBuffer(RenderType.entityCutoutNoCull(atlas)), dark ? LightTexture.FULL_BRIGHT : light,
            OverlayTexture.NO_OVERLAY, 1, 1, 1, 1, 1.08f);
        return true;
    }

    @SubscribeEvent
    public static void registerLayers(EntityRenderersEvent.RegisterLayerDefinitions e) {
        e.registerLayerDefinition(DUMMY_HUMANOID, () -> LayerDefinition.create(HumanoidModel.createMesh(CubeDeformation.NONE, 0f), 64, 64));
        e.registerLayerDefinition(CYCLOPS_LAYER, () -> SuitRig.bake(XGeneration.ID, "cyclops_suit"));
        e.registerLayerDefinition(PHOENIX_FULL_LAYER, () -> SuitRig.bake(XGeneration.ID, "phoenix_cyclops_full"));
        e.registerLayerDefinition(DARK_PHOENIX_LAYER, () -> SuitRig.bake(XGeneration.ID, "dark_phoenix_cyclops"));
    }

    static IClientItemExtensions extensions(PhoenixCyclopsSuits.Piece piece) {
        return new IClientItemExtensions() {
            @Override
            public HumanoidModel<?> getHumanoidArmorModel(LivingEntity wearer, ItemStack stack,
                                                          EquipmentSlot slot, HumanoidModel<?> original) {
                ensureModels();
                SuitArmorModel m = PhoenixFiveClient.isDarkPhoenix(wearer) ? darkPhoenixModel : phoenixModel;
                m.prepare(slot);
                return m;
            }
        };
    }

    /** The original Y-harness body pieces use the donor rig; the Classic helmet is separate. */
    public static HumanoidModel<?> classicArmor(EquipmentSlot slot, boolean slim){
        ensureModels();
        cyclopsModel.prepare(slot);
        cyclopsModel.slimSleeves=slim;
        return cyclopsModel;
    }
    public static void classicSleeve(boolean right,boolean slim,ModelPart anchor,PoseStack pose,VertexConsumer out,int light){
        ensureModels();
        SuitArmorModel.renderOn(pose,anchor,right?cyclopsHandModel.rigRightArm:cyclopsHandModel.rigLeftArm,
            out,light,net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY,1,1,1,1,1.08f,slim?(right?1:-1):0);
    }
    private static void ensureModels() {
        if (cyclopsModel != null) return;
        var set = Minecraft.getInstance().getEntityModels();
        ModelPart dummy = set.bakeLayer(DUMMY_HUMANOID);
        cyclopsModel = new SuitArmorModel(dummy, set.bakeLayer(CYCLOPS_LAYER), true, false);
        cyclopsHandModel = new SuitArmorModel(set.bakeLayer(DUMMY_HUMANOID), set.bakeLayer(CYCLOPS_LAYER), true, false);
        phoenixModel = new SuitArmorModel(set.bakeLayer(DUMMY_HUMANOID), set.bakeLayer(PHOENIX_FULL_LAYER), true, false);
        darkPhoenixModel = new SuitArmorModel(set.bakeLayer(DUMMY_HUMANOID), set.bakeLayer(DARK_PHOENIX_LAYER), true, true);
    }

    private static final class SuitArmorModel extends HumanoidModel<LivingEntity> {
        private final ModelPart rigHead, rigBody, rigRightArm, rigLeftArm;
        private final ModelPart rigRightLeg, rigLeftLeg, rigRightBoot, rigLeftBoot;
        private final boolean splitBoots;
        private final boolean emissive;
        private boolean slimSleeves;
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
                    renderOn(pose, this.rightArm, rigRightArm, vc, renderLight, overlay, r, g, b, a, 1.08f, slimSleeves?1:0);
                    renderOn(pose, this.leftArm, rigLeftArm, vc, renderLight, overlay, r, g, b, a, 1.08f, slimSleeves?-1:0);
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
            renderOn(pose,anchor,rigPart,vc,light,overlay,r,g,b,a,scale,0);
        }
        private static void renderOn(PoseStack pose, ModelPart anchor, ModelPart rigPart,
                                     VertexConsumer vc, int light, int overlay,
                                     float r, float g, float b, float a, float scale, int slimSide) {
            dev.xgeneration.colossus.ColossusAutoArmor.enterProcedural(anchor,pose,vc);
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
            dev.xgeneration.colossus.ColossusAutoArmor.exit(anchor,vc);
        }
    }
}
