package dev.xgeneration.phoenix;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.RenderPlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Renders Phoenix flight poses using the player's own skin and vanilla wide/slim player model
 * instead of forcing the legacy Jean Grey suit mesh. Ground Dark Phoenix leaves vanilla rendering untouched.
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class PhoenixFlightPose {
    private static PlayerModel<AbstractClientPlayer> wideModel;
    private static PlayerModel<AbstractClientPlayer> slimModel;
    static final Set<Integer> DRAWN = new LinkedHashSet<>();
    static int edged;

    static float speed(Player p) {
        return (float) Math.max(p.getDeltaMovement().horizontalDistance(), Math.hypot(p.getX() - p.xOld, p.getZ() - p.zOld));
    }

    static float lean(Player p, int style) {
        float running = Mth.clamp(speed(p) * 3.2f, 0, 1);
        return switch (style) {
            case PhoenixFlight.TELEKINETIC -> Mth.lerp(running, 2, 23);
            case PhoenixFlight.JET -> Mth.lerp(running, 14, 65);
            case PhoenixFlight.WING -> Mth.lerp(running, 8, 37);
            default -> 0;
        };
    }

    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class Reload {
        @SubscribeEvent
        public static void reload(EntityRenderersEvent.AddLayers event) {
            wideModel = null;
            slimModel = null;
        }
    }

    private static PlayerModel<AbstractClientPlayer> modelFor(AbstractClientPlayer p) {
        boolean slim = "slim".equals(p.getModelName());
        if (slim) {
            if (slimModel == null) {
                slimModel = new PlayerModel<>(Minecraft.getInstance().getEntityModels().bakeLayer(ModelLayers.PLAYER_SLIM), true);
                slimModel.young = false;
            }
            return slimModel;
        }
        if (wideModel == null) {
            wideModel = new PlayerModel<>(Minecraft.getInstance().getEntityModels().bakeLayer(ModelLayers.PLAYER), false);
            wideModel.young = false;
        }
        return wideModel;
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void draw(RenderPlayerEvent.Pre ev) {
        if (!(ev.getEntity() instanceof AbstractClientPlayer p) || !p.isAlive() || p.isInvisible()) return;
        int style = PhoenixFlight.visual(p);
        // On the ground (including Dark Phoenix form), keep the vanilla PlayerRenderer & player's own skin/armor intact.
        if (style == PhoenixFlight.NONE) return;

        PlayerModel<AbstractClientPlayer> m = modelFor(p);
        m.setAllVisible(true);
        m.hat.visible = p.isModelPartShown(PlayerModelPart.HAT)
            && !dev.xgeneration.clothing.SuitHeadCoverage.hidesHat(p);
        m.jacket.visible = p.isModelPartShown(PlayerModelPart.JACKET);
        m.leftPants.visible = p.isModelPartShown(PlayerModelPart.LEFT_PANTS_LEG);
        m.rightPants.visible = p.isModelPartShown(PlayerModelPart.RIGHT_PANTS_LEG);
        m.leftSleeve.visible = p.isModelPartShown(PlayerModelPart.LEFT_SLEEVE);
        m.rightSleeve.visible = p.isModelPartShown(PlayerModelPart.RIGHT_SLEEVE);

        float pt = ev.getPartialTick(), t = p.tickCount + pt;
        float yaw = Mth.rotLerp(pt, p.yBodyRotO, p.yBodyRot);
        float tilt = lean(p, style), pulse = Mth.sin(t * .22F), active = Mth.clamp(speed(p) * 2.2f, 0, 1);
        m.body.xRot = m.body.yRot = m.body.zRot = 0;
        m.head.yRot = Mth.clamp(Mth.wrapDegrees(p.getViewYRot(pt) - yaw), -58, 58) * Mth.DEG_TO_RAD;
        m.head.xRot = Mth.clamp(p.getViewXRot(pt) - tilt * .62f, -50, 43) * Mth.DEG_TO_RAD;
        m.head.zRot = 0;

        switch (style) {
            case PhoenixFlight.TELEKINETIC -> {
                arm(m.rightArm, -.24f + .06f * pulse, -.23f, .38f + .06f * pulse);
                arm(m.leftArm, -.18f - .06f * pulse, .22f, -.39f - .06f * pulse);
                leg(m.rightLeg, -.10f - .06f * pulse, .055f);
                leg(m.leftLeg, .19f + .055f * pulse, -.09f);
            }
            case PhoenixFlight.JET -> {
                arm(m.rightArm, .30f + .19f * active, -.08f, .14f);
                arm(m.leftArm, .34f + .19f * active, .08f, -.14f);
                leg(m.rightLeg, .055f + .07f * pulse, .027f);
                leg(m.leftLeg, .095f - .07f * pulse, -.027f);
            }
            case PhoenixFlight.WING -> {
                arm(m.rightArm, -.33f + .14f * pulse, .04f, .59f + .08f * pulse);
                arm(m.leftArm, -.33f + .14f * pulse, -.04f, -.59f - .08f * pulse);
                leg(m.rightLeg, .17f + .06f * pulse, .065f);
                leg(m.leftLeg, .20f - .04f * pulse, -.065f);
            }
            default -> {
                return;
            }
        }

        var attack = p.getAttackAnim(pt);
        if (attack > 0) {
            (p.getMainArm() == HumanoidArm.LEFT ? m.leftArm : m.rightArm).xRot -= .95f * Mth.sin(attack * Mth.PI);
        }
        // Keep outer skin layers locked to the posed limbs
        m.hat.copyFrom(m.head);
        m.jacket.copyFrom(m.body);
        m.leftSleeve.copyFrom(m.leftArm);
        m.rightSleeve.copyFrom(m.rightArm);
        m.leftPants.copyFrom(m.leftLeg);
        m.rightPants.copyFrom(m.rightLeg);

        PoseStack poses = ev.getPoseStack();
        var buffers = ev.getMultiBufferSource();
        ev.setCanceled(true);
        poses.pushPose();
        try {
            poses.mulPose(Axis.YP.rotationDegrees(180 - yaw));
            poses.translate(0, .94, 0);
            poses.mulPose(Axis.XP.rotationDegrees(-tilt));
            poses.translate(0, -.94 + .022 * pulse, 0);
            poses.scale(-1, -1, 1);
            poses.translate(0, -1.501, 0);
            m.renderToBuffer(poses, buffers.getBuffer(RenderType.entityTranslucent(p.getSkinTextureLocation())),
                ev.getPackedLight(), OverlayTexture.NO_OVERLAY, 1, 1, 1, 1);
            if (style == PhoenixFlight.JET) {
                PhoenixVolumes.jet(poses, buffers, p, t, m.leftLeg, m.rightLeg);
            } else if (style == PhoenixFlight.TELEKINETIC) {
                VertexConsumer wire = buffers.getBuffer(RenderType.entityTranslucentEmissive(
                    XGeneration.id("textures/fx/phx_outline.png"), false));
                int a = 220 + (int) (19 * pulse);
                PhoenixSilhouette.render(poses, wire, a, m.head, m.body, m.leftArm, m.rightArm, m.leftLeg, m.rightLeg);
                edged++;
            }
            var left = p.getMainArm() == HumanoidArm.LEFT ? p.getMainHandItem() : p.getOffhandItem();
            var right = p.getMainArm() == HumanoidArm.RIGHT ? p.getMainHandItem() : p.getOffhandItem();
            item(poses, buffers, m.leftArm, p, left, true, ev.getPackedLight());
            item(poses, buffers, m.rightArm, p, right, false, ev.getPackedLight());
        } finally {
            poses.popPose();
        }
        DRAWN.add(style);
    }

    private static void arm(ModelPart p, float pitch, float yaw, float roll) {
        p.xRot = pitch;
        p.yRot = yaw;
        p.zRot = roll;
    }

    private static void leg(ModelPart p, float pitch, float roll) {
        p.xRot = pitch;
        p.yRot = 0;
        p.zRot = roll;
    }

    private static void item(PoseStack p, net.minecraft.client.renderer.MultiBufferSource buffers, ModelPart arm,
                             AbstractClientPlayer who, net.minecraft.world.item.ItemStack stack, boolean left, int light) {
        if (stack.isEmpty()) return;
        p.pushPose();
        try {
            arm.translateAndRotate(p);
            p.mulPose(Axis.XP.rotationDegrees(-90));
            p.mulPose(Axis.YP.rotationDegrees(180));
            p.translate(left ? -.0625 : .0625, .125, -.625);
            Minecraft.getInstance().getItemRenderer().renderStatic(who, stack,
                left ? ItemDisplayContext.THIRD_PERSON_LEFT_HAND : ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                left, p, buffers, who.level(), light, OverlayTexture.NO_OVERLAY, who.getId() + 17);
        } finally {
            p.popPose();
        }
    }
}
