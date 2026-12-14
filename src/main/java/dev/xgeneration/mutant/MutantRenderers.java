package dev.xgeneration.mutant;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.xgeneration.SuitRig;
import dev.xgeneration.XGeneration;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class MutantRenderers {
    private static final ModelLayerLocation MAGNETO_LAYER = new ModelLayerLocation(XGeneration.id("magneto_npc"), "main");
    private static final ModelLayerLocation XAVIER_LAYER = new ModelLayerLocation(XGeneration.id("xavier_npc"), "main");
    private static final ModelLayerLocation APOCALYPSE_LAYER = new ModelLayerLocation(XGeneration.id("apocalypse_npc"), "main");
    private static final ModelLayerLocation APOCALYPSE_GIANT_LAYER = new ModelLayerLocation(XGeneration.id("apocalypse_giant_npc"), "main");
    private static final ModelLayerLocation CYCLOPS_LAYER = new ModelLayerLocation(XGeneration.id("cyclops_npc"), "main");
    private static final ModelLayerLocation QUICKSILVER_LAYER = new ModelLayerLocation(XGeneration.id("quicksilver_npc"), "main");
    private static final ModelLayerLocation QUICKSILVER_GOGGLES_LAYER = new ModelLayerLocation(XGeneration.id("quicksilver_goggles_npc"), "main");
    private static final ModelLayerLocation BLACK_BOLT_LAYER = new ModelLayerLocation(XGeneration.id("black_bolt_npc"), "main");
    private static final ModelLayerLocation BLACK_BOLT_FLIGHT_LAYER = new ModelLayerLocation(XGeneration.id("black_bolt_flight_npc"), "main");
    private static final ModelLayerLocation SCARLET_WITCH_LAYER = new ModelLayerLocation(XGeneration.id("scarlet_witch_npc"), "main");
    private static final ModelLayerLocation SCARLET_WITCH_CHAOS_LAYER = new ModelLayerLocation(XGeneration.id("scarlet_witch_chaos_npc"), "main");

    private static final ResourceLocation MAGNETO_TEX = XGeneration.id("textures/armor/magneto.png");
    private static final ResourceLocation XAVIER_TEX = XGeneration.id("textures/entity/xavier_film.png");
    private static final ResourceLocation APOCALYPSE_TEX = XGeneration.id("textures/armor/apocalypse.png");
    private static final ResourceLocation APOCALYPSE_GIANT_TEX = XGeneration.id("textures/armor/apocalypse_giant.png");
    private static final ResourceLocation CYCLOPS_TEX = XGeneration.id("textures/armor/cyclops.png");
    private static final ResourceLocation QUICKSILVER_TEX = XGeneration.id("textures/armor/quicksilver.png");
    private static final ResourceLocation BLACK_BOLT_TEX = XGeneration.id("textures/armor/black_bolt.png");
    private static final ResourceLocation SCARLET_WITCH_TEX = XGeneration.id("textures/armor/scarlet_witch.png");
    private static final ResourceLocation SCARLET_WITCH_CHAOS_TEX = XGeneration.id("textures/armor/scarlet_witch_chaos.png");

    private MutantRenderers() {}

    @SubscribeEvent
    public static void layers(EntityRenderersEvent.RegisterLayerDefinitions e) {
        e.registerLayerDefinition(MAGNETO_LAYER, () -> SuitRig.bake(XGeneration.ID, "magneto"));
        e.registerLayerDefinition(XAVIER_LAYER, () -> LayerDefinition.create(PlayerModel.createMesh(CubeDeformation.NONE, false), 64, 64));
        e.registerLayerDefinition(APOCALYPSE_LAYER, () -> SuitRig.bake(XGeneration.ID, "apocalypse"));
        e.registerLayerDefinition(APOCALYPSE_GIANT_LAYER, () -> SuitRig.bake(XGeneration.ID, "apocalypse_giant"));
        e.registerLayerDefinition(CYCLOPS_LAYER, () -> SuitRig.bake(XGeneration.ID, "cyclops"));
        e.registerLayerDefinition(QUICKSILVER_LAYER, () -> SuitRig.bake(XGeneration.ID, "quicksilver"));
        e.registerLayerDefinition(QUICKSILVER_GOGGLES_LAYER, () -> SuitRig.bake(XGeneration.ID, "quicksilver_goggles"));
        e.registerLayerDefinition(BLACK_BOLT_LAYER, () -> SuitRig.bake(XGeneration.ID, "black_bolt"));
        e.registerLayerDefinition(BLACK_BOLT_FLIGHT_LAYER, () -> SuitRig.bake(XGeneration.ID, "black_bolt_flight"));
        e.registerLayerDefinition(SCARLET_WITCH_LAYER, () -> SuitRig.bake(XGeneration.ID, "scarlet_witch"));
        e.registerLayerDefinition(SCARLET_WITCH_CHAOS_LAYER, () -> SuitRig.bake(XGeneration.ID, "scarlet_witch_chaos"));
    }

    @SubscribeEvent
    public static void renderers(EntityRenderersEvent.RegisterRenderers e) {
        e.registerEntityRenderer(MutantMobs.MAGNETO.get(),
            ctx -> new SimpleMutantRenderer<>(ctx, new RigModel<>(ctx.bakeLayer(MAGNETO_LAYER)), MAGNETO_TEX, 0.36f));
        e.registerEntityRenderer(MutantMobs.XAVIER.get(),
            ctx -> new SimpleMutantRenderer<>(ctx, new ClassicPlayerModel<>(ctx.bakeLayer(XAVIER_LAYER)), XAVIER_TEX, 0.34f));
        e.registerEntityRenderer(MutantMobs.APOCALYPSE.get(), ApocalypseRenderer::new);
        e.registerEntityRenderer(MutantMobs.CYCLOPS.get(),
            ctx -> new SimpleMutantRenderer<>(ctx, new RigModel<>(ctx.bakeLayer(CYCLOPS_LAYER)), CYCLOPS_TEX, 0.35f));
        e.registerEntityRenderer(MutantMobs.QUICKSILVER.get(), QuicksilverRenderer::new);
        e.registerEntityRenderer(MutantMobs.BLACK_BOLT.get(), BlackBoltRenderer::new);
        e.registerEntityRenderer(MutantMobs.SCARLET_WITCH.get(), ScarletWitchRenderer::new);
    }

    private static void applyCastPose(HumanoidModel<? extends MutantMob> model, MutantMob e, float age) {
        int cast = e.getCastKind();
        if (cast == 0) return;
        float pulse = Mth.sin(age * 0.28f) * 0.06f;
        if (cast == 4 || cast == 5) {
            model.rightArm.xRot = model.leftArm.xRot = (cast == 5 ? -1.55f : -1.08f) + pulse;
            model.rightArm.zRot = cast == 5 ? -0.68f : -0.26f;
            model.leftArm.zRot = -model.rightArm.zRot;
        } else {
            model.rightArm.xRot = -1.42f + model.head.xRot * 0.55f + pulse;
            model.rightArm.yRot = model.head.yRot * 0.55f - 0.10f;
            model.rightArm.zRot = -0.12f;
            model.leftArm.xRot = (cast == 2 ? -1.12f : -0.50f) - pulse;
        }
    }

    private static class RigModel<T extends MutantMob> extends HumanoidModel<T> {
        RigModel(ModelPart root) { super(root); }

        @Override
        public void setupAnim(T e, float swing, float amount, float age, float yaw, float pitch) {
            super.setupAnim(e, swing, amount, age, yaw, pitch);
            applyCastPose(this, e, age);
        }
    }

    private static final class ClassicPlayerModel<T extends MutantMob> extends PlayerModel<T> {
        ClassicPlayerModel(ModelPart root) { super(root, false); }

        @Override
        public void setupAnim(T e, float swing, float amount, float age, float yaw, float pitch) {
            super.setupAnim(e, swing, amount, age, yaw, pitch);
            applyCastPose(this, e, age);
        }
    }

    private static final class SimpleMutantRenderer<T extends MutantMob, M extends HumanoidModel<T>> extends MobRenderer<T, M> {
        private final ResourceLocation texture;

        SimpleMutantRenderer(EntityRendererProvider.Context ctx, M model, ResourceLocation texture, float shadow) {
            super(ctx, model, shadow);
            this.texture = texture;
        }

        @Override
        public ResourceLocation getTextureLocation(T entity) {
            return texture;
        }
    }

    private static final class ApocalypseRenderer extends MobRenderer<MutantMob.ApocalypseMob, RigModel<MutantMob.ApocalypseMob>> {
        private final RigModel<MutantMob.ApocalypseMob> normalModel;
        private final RigModel<MutantMob.ApocalypseMob> giantModel;

        ApocalypseRenderer(EntityRendererProvider.Context ctx) {
            super(ctx, new RigModel<>(ctx.bakeLayer(APOCALYPSE_LAYER)), 0.42f);
            this.normalModel = this.model;
            this.giantModel = new RigModel<>(ctx.bakeLayer(APOCALYPSE_GIANT_LAYER));
        }

        @Override
        public void render(MutantMob.ApocalypseMob mob, float yaw, float partialTick, PoseStack pose,
                           MultiBufferSource buffers, int light) {
            this.model = mob.isAlternate() ? giantModel : normalModel;
            this.shadowRadius = mob.isAlternate() ? 0.68f : 0.42f;
            super.render(mob, yaw, partialTick, pose, buffers, light);
        }

        @Override
        public ResourceLocation getTextureLocation(MutantMob.ApocalypseMob mob) {
            return mob.isAlternate() ? APOCALYPSE_GIANT_TEX : APOCALYPSE_TEX;
        }
    }

    private static final class QuicksilverRenderer extends MobRenderer<MutantMob.QuicksilverMob, RigModel<MutantMob.QuicksilverMob>> {
        private final RigModel<MutantMob.QuicksilverMob> gogglesUp;
        private final RigModel<MutantMob.QuicksilverMob> gogglesDown;

        QuicksilverRenderer(EntityRendererProvider.Context ctx) {
            super(ctx, new RigModel<>(ctx.bakeLayer(QUICKSILVER_LAYER)), 0.35f);
            this.gogglesUp = this.model;
            this.gogglesDown = new RigModel<>(ctx.bakeLayer(QUICKSILVER_GOGGLES_LAYER));
        }

        @Override
        public void render(MutantMob.QuicksilverMob mob, float yaw, float partialTick, PoseStack pose,
                           MultiBufferSource buffers, int light) {
            this.model = (mob.isAlternate() || mob.getTarget() != null) ? gogglesDown : gogglesUp;
            super.render(mob, yaw, partialTick, pose, buffers, light);
        }

        @Override
        public ResourceLocation getTextureLocation(MutantMob.QuicksilverMob mob) {
            return QUICKSILVER_TEX;
        }
    }

    private static final class BlackBoltFlightModel extends RigModel<MutantMob.BlackBoltMob> {
        BlackBoltFlightModel(ModelPart root) { super(root); }

        @Override
        public void setupAnim(MutantMob.BlackBoltMob e, float swing, float amount, float age, float yaw, float pitch) {
            super.setupAnim(e, swing, amount, age, yaw, pitch);
            if (e.getCastKind() == 0) {
                float sway = Mth.sin(age * 0.14f) * 0.04f;
                this.rightArm.xRot = 0.06f;
                this.leftArm.xRot = 0.06f;
                this.rightArm.zRot = 1.15f + sway;
                this.leftArm.zRot = -1.15f - sway;
            }
        }
    }

    private static final class BlackBoltRenderer extends MobRenderer<MutantMob.BlackBoltMob, RigModel<MutantMob.BlackBoltMob>> {
        private final RigModel<MutantMob.BlackBoltMob> foldedWings;
        private final RigModel<MutantMob.BlackBoltMob> spreadWings;

        BlackBoltRenderer(EntityRendererProvider.Context ctx) {
            super(ctx, new RigModel<>(ctx.bakeLayer(BLACK_BOLT_LAYER)), 0.36f);
            this.foldedWings = this.model;
            this.spreadWings = new BlackBoltFlightModel(ctx.bakeLayer(BLACK_BOLT_FLIGHT_LAYER));
        }

        @Override
        public void render(MutantMob.BlackBoltMob mob, float yaw, float partialTick, PoseStack pose,
                           MultiBufferSource buffers, int light) {
            this.model = (mob.isAlternate() || mob.isNoGravity() || (!mob.onGround() && Math.abs(mob.getDeltaMovement().y) > 0.08))
                ? spreadWings : foldedWings;
            super.render(mob, yaw, partialTick, pose, buffers, light);
        }

        @Override
        public ResourceLocation getTextureLocation(MutantMob.BlackBoltMob mob) {
            return BLACK_BOLT_TEX;
        }
    }

    private static final class ScarletWitchChaosModel extends RigModel<MutantMob.ScarletWitchMob> {
        ScarletWitchChaosModel(ModelPart root) { super(root); }

        @Override
        public void setupAnim(MutantMob.ScarletWitchMob e, float swing, float amount, float age, float yaw, float pitch) {
            super.setupAnim(e, swing, amount, age, yaw, pitch);
            if (e.getCastKind() == 0) {
                float wave = Mth.sin(age * 0.16f) * 0.08f;
                this.rightArm.xRot = -1.36f + wave;
                this.rightArm.zRot = 0.61f;
                this.leftArm.xRot = -0.73f - wave;
                this.leftArm.zRot = -1.01f;
            }
        }
    }

    private static final class ScarletWitchRenderer extends MobRenderer<MutantMob.ScarletWitchMob, RigModel<MutantMob.ScarletWitchMob>> {
        private final RigModel<MutantMob.ScarletWitchMob> normalModel;
        private final RigModel<MutantMob.ScarletWitchMob> chaosModel;

        ScarletWitchRenderer(EntityRendererProvider.Context ctx) {
            super(ctx, new RigModel<>(ctx.bakeLayer(SCARLET_WITCH_LAYER)), 0.35f);
            this.normalModel = this.model;
            this.chaosModel = new ScarletWitchChaosModel(ctx.bakeLayer(SCARLET_WITCH_CHAOS_LAYER));
        }

        private boolean isChaos(MutantMob.ScarletWitchMob mob) {
            return mob.isAlternate() || mob.isNoGravity() || mob.getTarget() != null;
        }

        @Override
        public void render(MutantMob.ScarletWitchMob mob, float yaw, float partialTick, PoseStack pose,
                           MultiBufferSource buffers, int light) {
            this.model = isChaos(mob) ? chaosModel : normalModel;
            super.render(mob, yaw, partialTick, pose, buffers, light);
        }

        @Override
        public ResourceLocation getTextureLocation(MutantMob.ScarletWitchMob mob) {
            return isChaos(mob) ? SCARLET_WITCH_CHAOS_TEX : SCARLET_WITCH_TEX;
        }
    }
}
