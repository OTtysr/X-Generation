package dev.xgeneration.apocalypse;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.xgeneration.SuitRig;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.RenderPlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

import java.util.EnumMap;

/** Normal form follows the vanilla armor pose. The psychic giant has its own absolute joint layout. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class ApocalypseClient {
    private static final ResourceLocation GIANT_TEXTURE = XGeneration.id("textures/armor/apocalypse_giant.png");
    private static final ModelLayerLocation GIANT = new ModelLayerLocation(XGeneration.id("apocalypse_giant"), "main");
    private static HumanoidModel<AbstractClientPlayer> giant;

    private ApocalypseClient() {}

    @SubscribeEvent
    public static void layers(EntityRenderersEvent.RegisterLayerDefinitions event) {
        event.registerLayerDefinition(GIANT, () -> SuitRig.bake(XGeneration.ID, "apocalypse_giant"));
    }

    @SubscribeEvent
    public static void reload(EntityRenderersEvent.AddLayers event){giant=null;}
    static boolean giantVisible(AbstractClientPlayer p) {
        return p != null && p.isAlive() && !p.isSpectator() && !p.isInvisible()
                && Apocalypse.worn(p) && (ApocalypseGiantForm.active(p) || ApocalypseMindGiantClient.active(p.getId()));
    }

    private static HumanoidModel<AbstractClientPlayer> giantModel() {
        if (giant == null) {
            giant = new HumanoidModel<>(Minecraft.getInstance().getEntityModels().bakeLayer(GIANT));
            giant.young = false;
        }
        return giant;
    }

    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
    public static final class Projection {
        private Projection() {}

        @SubscribeEvent(priority = EventPriority.HIGH)
        public static void draw(RenderPlayerEvent.Pre event) {
            if (!(event.getEntity() instanceof AbstractClientPlayer p) || !giantVisible(p)) return;
            HumanoidModel<AbstractClientPlayer> m = giantModel();
            event.setCanceled(true);
            float partial = event.getPartialTick();
            float yaw = Mth.rotLerp(partial, p.yBodyRotO, p.yBodyRot);
            float age = p.tickCount + partial;
            float stride = Mth.cos(p.walkAnimation.position(partial) * .55F)
                    * Mth.clamp(p.walkAnimation.speed(partial), 0F, 1F);
            float breath = .025F * Mth.sin(age * .105F);
            // Vanilla setupAnim() rewrites hip/arm origins for a regular 32-unit player.
            // Only animate rotations here so the final oversized pivots and feet stay anchored.
            m.head.yRot = Mth.clamp(Mth.wrapDegrees(Mth.rotLerp(partial, p.yHeadRotO, p.yHeadRot) - yaw),
                    -65F, 65F) * Mth.DEG_TO_RAD;
            m.head.xRot = Mth.clamp(p.getViewXRot(partial), -37F, 40F) * Mth.DEG_TO_RAD;
            m.rightLeg.xRot = -.48F * stride;
            m.leftLeg.xRot = .48F * stride;
            m.rightArm.xRot = -.19F + .21F * stride;
            m.leftArm.xRot = -.19F - .21F * stride;
            m.rightArm.zRot = .13F + breath;
            m.leftArm.zRot = -.13F - breath;
            (p.getMainArm() == HumanoidArm.LEFT ? m.leftArm : m.rightArm).xRot -=
                    1.16F * Mth.sin(p.getAttackAnim(partial) * Mth.PI);
            PoseStack poses = event.getPoseStack();
            poses.pushPose();
            try {
                poses.mulPose(Axis.YP.rotationDegrees(180F - yaw));
                poses.scale(-1F, -1F, 1F);
                // Both source files are converted around a 24-unit reference height.
                // No global scale: the giant's 58-unit frame is already baked into the mesh.
                poses.translate(0, -1.501, 0);
                m.renderToBuffer(poses, event.getMultiBufferSource().getBuffer(RenderType.entityCutoutNoCull(GIANT_TEXTURE)),
                        event.getPackedLight(), OverlayTexture.NO_OVERLAY, 1F, 1F, 1F, 1F);
            } finally {
                poses.popPose();
            }
        }
    }
}

