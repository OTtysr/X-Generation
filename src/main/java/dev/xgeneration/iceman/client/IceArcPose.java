package dev.xgeneration.iceman.client;

import com.mojang.math.Axis;
import dev.xgeneration.iceman.IceStatus;
import dev.xgeneration.forge.mixin.VanillaHandInvoker;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.client.event.RenderHandEvent;

/** A two-handed lift. Minecraft's player arms have no separate finger joints. */
final class IceArcPose {
    private static final Map<Player, Blend> BLENDS = new WeakHashMap<>();

    private IceArcPose() {}

    static boolean hand(Minecraft mc, Player player, RenderHandEvent event) {
        float lift = sample(player, event.getPartialTick());
        if (lift <= .003f) return false;
        if (event.getHand() == InteractionHand.MAIN_HAND) {
            draw(mc, player, event, player.getMainArm(), lift, true);
            draw(mc, player, event, player.getMainArm().getOpposite(), lift, false);
        }
        event.setCanceled(true);
        return true;
    }

    private static void draw(Minecraft mc, Player player, RenderHandEvent event, HumanoidArm arm,
            float lift, boolean main) {
        int sign = arm == HumanoidArm.RIGHT ? 1 : -1;
        float ripple = Mth.sin((player.tickCount + event.getPartialTick()) * .38f) * .009f * lift;
        var renderer = (VanillaHandInvoker) mc.getEntityRenderDispatcher().getItemInHandRenderer();
        var stack = event.getPoseStack();
        stack.pushPose();
        try {
            // Rotate around the distal end of the vanilla arm, not the camera.
            // At full lift both palms frame the reticle, rather than spraying from the shoulders.
            stack.translate(-sign * .43f * lift,
                .27f * lift + ripple - (main ? 0 : .63f * (1f - lift)),
                .38f * lift);
            stack.translate(sign * .71f, -.52f, -1.10f);
            stack.mulPose(Axis.YP.rotationDegrees(sign * 34f * lift));
            stack.mulPose(Axis.ZP.rotationDegrees(-sign * 6f * lift));
            stack.mulPose(Axis.XP.rotationDegrees(-12f * lift));
            stack.translate(-sign * .71f, .52f, 1.10f);
            renderer.xgeneration$renderPlayerArm(stack, event.getMultiBufferSource(), event.getPackedLight(),
                event.getEquipProgress() * (1f - lift), event.getSwingProgress() * (1f - lift), arm);
        } finally {
            stack.popPose();
        }
    }

    static boolean model(PlayerModel<?> model, Player player, float partialTick) {
        float lift = sample(player, partialTick);
        if (lift <= .003f) return false;
        float ripple = Mth.sin((player.tickCount + partialTick) * .38f) * .022f;
        float pitch = -1.74f + Mth.clamp(model.head.xRot * .36f, -.34f, .32f) + ripple;
        float aim = Mth.clamp(model.head.yRot * .35f, -.20f, .20f);
        arm(model.rightArm, model.rightSleeve, lift, pitch, aim - .10f, .12f);
        arm(model.leftArm, model.leftSleeve, lift, pitch, aim + .10f, -.12f);
        return true;
    }

    private static void arm(ModelPart arm, ModelPart sleeve, float lift, float pitch, float yaw, float roll) {
        arm.xRot = Mth.lerp(lift, arm.xRot, pitch);
        arm.yRot = Mth.lerp(lift, arm.yRot, yaw);
        arm.zRot = Mth.lerp(lift, arm.zRot, roll);
        sleeve.copyFrom(arm);
    }

    private static float sample(Player player, float partialTick) {
        boolean active = IceStatus.clientChannelingArc(player);
        Blend blend = BLENDS.get(player);
        if (blend == null) {
            if (!active) return 0f;
            blend = new Blend();
            BLENDS.put(player, blend);
        }
        double now = player.level().getGameTime() + (double) partialTick;
        float dt = blend.last < 0 ? .45f : (float) Mth.clamp(now - blend.last, 0, 7);
        blend.last = now;
        blend.amount = Mth.clamp(blend.amount + (active ? 1f / 7f : -1f / 6f) * dt, 0f, 1f);
        if (!active && blend.amount == 0f) BLENDS.remove(player);
        float t = blend.amount;
        return t * t * t * (10f + t * (-15f + 6f * t));
    }

    private static final class Blend {
        double last = -1;
        float amount;
    }
}
