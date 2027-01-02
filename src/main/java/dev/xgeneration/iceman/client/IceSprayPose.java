package dev.xgeneration.iceman.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.xgeneration.XGeneration;
import dev.xgeneration.iceman.IceStatus;
import dev.xgeneration.forge.mixin.VanillaHandInvoker;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** The sustained push gesture is visual only; IceCombat owns the spray timing. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class IceSprayPose {
    private static final Map<Player, Blend> BLENDS = new WeakHashMap<>();

    private IceSprayPose() {}

    @SubscribeEvent
    public static void renderHand(RenderHandEvent event) {
        var mc = Minecraft.getInstance();
        var player = mc.player;
        if (player == null || player.isInvisible() || player.isSpectator()) return;
        if (IceCushionPose.hand(mc, player, event)) return;
        if (IceArcPose.hand(mc, player, event)) return;
        boolean main = event.getHand() == InteractionHand.MAIN_HAND;
        if (main && IceStompPose.hand(mc, player, event)) return;
        float strength = main && !player.isUsingItem() ? sample(player, event.getPartialTick()) : 0;
        if (IceStatus.clientGliding(player) && main && (player.swinging || event.getSwingProgress() > .01f)) return;
        if (strength <= 0) {
            IceSurfPose.hand(mc, player, event);
            return;
        }

        HumanoidArm arm = player.getMainArm();
        int sign = arm == HumanoidArm.RIGHT ? 1 : -1;
        float time = player.tickCount + event.getPartialTick();
        var renderer = (VanillaHandInvoker) mc.getEntityRenderDispatcher().getItemInHandRenderer();
        var stack = event.getPoseStack();
        stack.pushPose();
        try {
            firstPersonPose(stack, sign, strength, time);
            // This pose supplies its own transition, independent of attack/equip animations.
            renderer.xgeneration$renderPlayerArm(stack, event.getMultiBufferSource(), event.getPackedLight(), 0, 0, arm);
            event.setCanceled(true);
        } finally {
            stack.popPose();
        }
    }

    @SubscribeEvent
    public static void stompCamera(ViewportEvent.ComputeCameraAngles event) {
        IceStompPose.camera(event);
    }

    public static void apply(PlayerModel<?> model, Player player, float partialTick) {
        if (player.isSpectator()) return;
        if (IceCushionPose.model(model, player, partialTick)) return;
        if (IceArcPose.model(model, player, partialTick)) return;
        if (IceStompPose.model(model, player, partialTick)) return;
        boolean usingItem = player.isUsingItem();
        float strength = usingItem ? 0 : sample(player, partialTick);
        IceSurfPose.pose(model, player, partialTick, !usingItem, strength > 0);
        if (IceStatus.clientGliding(player) && (player.swinging || player.getAttackAnim(partialTick) > .01f)) return;
        if (strength <= 0) return;

        boolean right = player.getMainArm() == HumanoidArm.RIGHT;
        int sign = right ? 1 : -1;
        var arm = right ? model.rightArm : model.leftArm;
        var sleeve = right ? model.rightSleeve : model.leftSleeve;
        float time = player.tickCount + partialTick;
        arm.xRot = Mth.lerp(strength, arm.xRot, aimPitch(model.head.xRot, time));
        arm.yRot = Mth.lerp(strength, arm.yRot, aimYaw(model.head.yRot, sign));
        arm.zRot = Mth.lerp(strength, arm.zRot, sign * .035f);
        sleeve.copyFrom(arm);
    }

    private static void firstPersonPose(PoseStack stack, int side, float strength, float time) {
        stack.translate(-side * .36f * strength, (.42f + .007f * Mth.sin(time * .42f)) * strength, .10f * strength);
        stack.translate(side * .52f, -.56f, -.70f);
        stack.mulPose(Axis.YP.rotationDegrees(side * 24f * strength));
        stack.mulPose(Axis.XP.rotationDegrees(-23f * strength));
        stack.translate(-side * .52f, .56f, .70f);
    }

    private static float aimPitch(float headPitch, float time) {
        return -Mth.HALF_PI + Mth.clamp(headPitch, -1.37f, 1.37f) + Mth.sin(time * .42f) * .012f;
    }

    private static float aimYaw(float headYaw, int side) {
        // Keep the shoulder forward when the crosshair swivels before the torso.
        return Mth.clamp(headYaw * .62f + side * .055f, -.38f, .38f);
    }

    /** Visual palm only: current camera and arm pose, with no previous-frame samples. */
    static Vec3 outlet(Player player, float partialTick, boolean firstPerson) {
        int side = player.getMainArm() == HumanoidArm.RIGHT ? 1 : -1;
        boolean slim = player instanceof AbstractClientPlayer client && "slim".equals(client.getModelName());
        float time = player.tickCount + partialTick;
        if (firstPerson) {
            var stack = new PoseStack();
            firstPersonPose(stack, side, sample(player, partialTick), time);
            // Neutral distal center of the pinned vanilla hand pass, before our shared transform.
            Vector3f palm = stack.last().pose().transformPosition(
                side * .7552f, slim ? -.4446f : -.4380f, slim ? -1.1411f : -1.0952f, new Vector3f());
            Vec3 look = player.getViewVector(partialTick);
            Vec3 right = Vec3.directionFromRotation(0, player.getViewYRot(partialTick) + 90);
            return player.getEyePosition(partialTick).add(right.scale(palm.x))
                .add(right.cross(look).scale(palm.y)).add(look.scale(-palm.z));
        }
        float bodyYaw = Mth.rotLerp(partialTick, player.yBodyRotO, player.yBodyRot);
        float headYaw = Mth.wrapDegrees(player.getViewYRot(partialTick) - bodyYaw) * Mth.DEG_TO_RAD;
        float pitch = aimPitch(player.getViewXRot(partialTick) * Mth.DEG_TO_RAD, time);
        Vector3f palm = new Quaternionf().rotationZYX(side * .035f, aimYaw(headYaw, side), pitch)
            .transform(new Vector3f(-side * (slim ? .5f : 1f) / 16f, .625f, 0));
        Vec3 forward = Vec3.directionFromRotation(0, bodyYaw);
        Vec3 right = Vec3.directionFromRotation(0, bodyYaw + 90);
        float shoulderY = (slim ? 2.5f : 2f) + (player.isCrouching() ? 3.2f : 0f);
        return player.getPosition(partialTick).add(0, .9375 * (1.501 - shoulderY / 16f - palm.y), 0)
            .add(right.scale(.9375 * (side * .3125 - palm.x))).add(forward.scale(-.9375 * palm.z));
    }

    private static float sample(Player player, float partialTick) {
        boolean spraying = IceStatus.clientSpraying(player);
        Blend blend = BLENDS.get(player);
        if (blend == null) {
            if (!spraying) return 0;
            blend = new Blend();
            BLENDS.put(player, blend);
        }
        // Relative tick delta keeps the motion consistent across frame rates and camera modes.
        // The first sampled frame still starts moving if it was the first press after idling.
        double now = player.tickCount + (double) partialTick;
        float dt = blend.last < 0 ? .5f : (float) Mth.clamp(now - blend.last, 0, 4);
        blend.last = now;
        float speed = spraying ? .5f : .34f;
        blend.raw = Mth.clamp(blend.raw + (spraying ? 1 : -1) * speed * dt, 0, 1);
        if (!spraying && blend.raw == 0) BLENDS.remove(player);
        return blend.raw * blend.raw * (3 - 2 * blend.raw);
    }

    private static final class Blend {
        double last = -1;
        float raw;
    }
}
