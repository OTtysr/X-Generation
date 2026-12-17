package dev.xgeneration.iceman.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.xgeneration.XGeneration;
import dev.xgeneration.iceman.IceStatus;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** A little faceted shell on the last four pixels of the actual right hand, not an arm pose. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class IceFistAppearance extends RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {
    private static final RenderType ICE = RenderType.entityCutoutNoCull(
        XGeneration.id("textures/entity/iceman/right_fist.png"));
    private static final ModelPart WIDE = fist(4), SLIM = fist(3);

    private IceFistAppearance(PlayerRenderer parent) { super(parent); }

    @SubscribeEvent
    public static void layers(EntityRenderersEvent.AddLayers event) {
        for (String skin : event.getSkins()) {
            if (event.getSkin(skin) instanceof PlayerRenderer renderer)
                renderer.addLayer(new IceFistAppearance(renderer));
        }
    }

    private static ModelPart fist(int width) {
        var mesh = new MeshDefinition();
        var root = mesh.getRoot();
        // Alex's narrow right arm starts one pixel inward from Steve's.
        float minX = width == 3 ? -2f : -3f;
        root.addOrReplaceChild("crust", CubeListBuilder.create().texOffs(0, 0)
            .addBox(minX, 6.55f, -2f, width, 3.45f, 4f, new CubeDeformation(.32f)), PartPose.ZERO);
        root.addOrReplaceChild("outer_facet", CubeListBuilder.create().texOffs(18, 0)
            .addBox(-.49f, -.84f, -.56f, .98f, 1.68f, 1.12f),
            PartPose.offsetAndRotation(minX - .04f, 8.30f, -.58f, -.21f, .30f, -.35f));
        root.addOrReplaceChild("knuckle_facet", CubeListBuilder.create().texOffs(18, 0)
            .addBox(-.58f, -.65f, -.53f, 1.16f, 1.30f, 1.06f),
            PartPose.offsetAndRotation(minX + width * .54f, 8.72f, -2.16f, .32f, -.25f, -.18f));
        return LayerDefinition.create(mesh, 32, 16).bakeRoot();
    }

    @Override
    public void render(PoseStack pose, MultiBufferSource buffers, int light, AbstractClientPlayer player,
            float limb, float distance, float partial, float age, float yaw, float pitch) {
        draw(pose, buffers, light, LivingEntityRenderer.getOverlayCoords(player, 0), player, getParentModel().rightArm);
    }

    /** Called after the actual first-person anatomical right arm draws, so swings follow vanilla. */
    public static void firstPerson(PoseStack pose, MultiBufferSource buffers, int light,
            AbstractClientPlayer player, ModelPart arm, boolean right) {
        if (right) draw(pose, buffers, light, OverlayTexture.NO_OVERLAY, player, arm);
    }

    private static void draw(PoseStack pose, MultiBufferSource buffers, int light, int overlay,
            AbstractClientPlayer player, ModelPart arm) {
        if (!arm.visible || player.isInvisible() || !IceStatus.clientIcedFist(player)) return;
        pose.pushPose();
        try {
            arm.translateAndRotate(pose);
            ("slim".equals(player.getModelName()) ? SLIM : WIDE)
                .render(pose, buffers.getBuffer(ICE), light, overlay);
        } finally {
            pose.popPose();
        }
    }
}
