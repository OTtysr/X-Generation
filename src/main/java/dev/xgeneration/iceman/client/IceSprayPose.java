package dev.xgeneration.iceman.client;

import com.mojang.math.Axis;
import dev.xgeneration.XGeneration;
import dev.xgeneration.iceman.IceStatus;
import dev.xgeneration.mixin.VanillaHandInvoker;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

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
            // Bring the hand in from the lower corner, with the wrist facing the frost outlet.
            stack.translate(-sign * .27f * strength, (.34f + .007f * Mth.sin(time * .42f)) * strength,
                -.19f * strength);
            stack.translate(sign * .52f, -.56f, -.70f);
            stack.mulPose(Axis.YP.rotationDegrees(sign * -12f * strength));
            stack.mulPose(Axis.XP.rotationDegrees(-37f * strength));
            stack.translate(-sign * .52f, .56f, .70f);
            renderer.xgeneration$renderPlayerArm(stack, event.getMultiBufferSource(), event.getPackedLight(),
                event.getEquipProgress() * (1 - strength), event.getSwingProgress() * (1 - strength), arm);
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
        float pitch = -1.48f + Mth.clamp(model.head.xRot, -1.4f, 1.4f) + Mth.sin(time * .42f) * .021f;
        arm.xRot = Mth.lerp(strength, arm.xRot, pitch);
        arm.yRot = Mth.lerp(strength, arm.yRot, model.head.yRot * .75f + sign * -.12f);
        arm.zRot = Mth.lerp(strength, arm.zRot, sign * .12f);
        sleeve.copyFrom(arm);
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
