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

/** Weight is carried over the ice with staggered, planted feet instead of a flying walk cycle. */
final class IceSurfPose {
    private static final Map<Player, Glide> GLIDES = new WeakHashMap<>();

    private IceSurfPose() {}

    static boolean hand(Minecraft mc, Player player, RenderHandEvent event) {
        InteractionHand leftSlot = player.getMainArm() == HumanoidArm.LEFT
            ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
        if (event.getHand() != leftSlot || player.isUsingItem() || !event.getItemStack().isEmpty()
                || (player.swingingArm == leftSlot && (player.swinging || event.getSwingProgress() > .01f))) return false;
        float blend = sample(player, event.getPartialTick());
        if (blend < .002f) return false;
        var renderer = (VanillaHandInvoker) mc.getEntityRenderDispatcher().getItemInHandRenderer();
        var stack = event.getPoseStack();
        stack.pushPose();
        try {
            // Always render the real left palm, low at the edge of the camera. The arm
            // rotates around the wrist so changing view does not steer the jet off the deck.
            stack.translate(.335f * blend, .06f * blend, .11f * blend);
            if (leftSlot == InteractionHand.OFF_HAND) stack.translate(0, -.61f * (1f - blend), 0);
            stack.translate(-.71f, -.52f, -1.10f);
            stack.mulPose(Axis.YP.rotationDegrees(-30f * blend));
            stack.mulPose(Axis.ZP.rotationDegrees(6f * blend));
            float viewPitch = player.getViewXRot(event.getPartialTick());
            stack.mulPose(Axis.XP.rotationDegrees((-49f + Mth.clamp(viewPitch * .32f, -20f, 24f)) * blend));
            stack.translate(.71f, .52f, 1.10f);
            renderer.xgeneration$renderPlayerArm(stack, event.getMultiBufferSource(), event.getPackedLight(),
                event.getEquipProgress() * (1f - blend), event.getSwingProgress() * (1f - blend), HumanoidArm.LEFT);
            event.setCanceled(true);
            return true;
        } finally {
            stack.popPose();
        }
    }

    static boolean pose(PlayerModel<?> model, Player player, float partial, boolean armsFree, boolean manualSpray) {
        float blend = sample(player, partial);
        if (blend < .002f) return false;

        boolean rightLead = player.getMainArm() == HumanoidArm.RIGHT;
        int side = rightLead ? 1 : -1;
        float rhythm = Mth.sin((player.tickCount + partial) * .19f);
        float bank = Mth.clamp(Mth.wrapDegrees(player.getYRot() - player.yRotO) * .032f, -.20f, .20f);
        // The hip/shoulder settle is small; Minecraft legs are rigid and cannot bend at the knee.
        float load = 1.35f + rhythm * .17f;
        float lean = .19f + rhythm * .029f;
        model.body.y += blend * load;
        model.body.xRot = Mth.lerp(blend, model.body.xRot, lean);
        model.body.yRot = Mth.lerp(blend, model.body.yRot, side * .15f - bank * .42f);
        model.jacket.copyFrom(model.body);

        model.head.y += blend * load * .85f;
        model.hat.copyFrom(model.head);
        leg(rightLead ? model.rightLeg : model.leftLeg, rightLead ? model.rightPants : model.leftPants,
            blend, -.39f + rhythm * .035f, side * -.080f, side * .080f, -.72f);
        leg(rightLead ? model.leftLeg : model.rightLeg, rightLead ? model.leftPants : model.rightPants,
            blend, .32f + rhythm * .032f, side * .11f, side * -.095f, .65f);

        if (armsFree) {
            InteractionHand leftSlot = player.getMainArm() == HumanoidArm.LEFT
                ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
            // Small forward/inward lean of a hanging arm; the palm points at the ice underfoot,
            // independent of the head and of the player's handedness.
            boolean swinging = player.swinging || player.getAttackAnim(partial) > .01f;
            if (player.getItemInHand(leftSlot).isEmpty() && !(swinging && player.swingingArm == leftSlot))
                arm(model.leftArm, model.leftSleeve, blend, load, -.34f, .025f, .11f);
            InteractionHand rightSlot = leftSlot == InteractionHand.MAIN_HAND
                ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
            boolean idle = !manualSpray && !swinging
                && player.getItemInHand(rightSlot).isEmpty();
            float idleBlend = idleWeight(player, partial, idle) * blend;
            if (idleBlend > .002f)
                arm(model.rightArm, model.rightSleeve, idleBlend, load,
                    -.16f + rhythm * .045f, .15f, .59f + bank * .65f);
        } else {
            idleWeight(player, partial, false);
        }
        return true;
    }

    private static void leg(ModelPart leg, ModelPart pants, float blend, float pitch, float yaw,
            float spread, float stagger) {
        leg.xRot = Mth.lerp(blend, leg.xRot, pitch);
        leg.yRot = Mth.lerp(blend, leg.yRot, yaw);
        leg.zRot = Mth.lerp(blend, leg.zRot, spread);
        // Keep both soles on roughly the same plane as the leg angles change.
        leg.y += blend * 12f * (1f - Mth.cos(pitch) * Mth.cos(spread));
        leg.z += blend * stagger;
        pants.copyFrom(leg);
    }

    private static void arm(ModelPart arm, ModelPart sleeve, float blend, float load,
            float pitch, float yaw, float spread) {
        arm.y += blend * load;
        arm.xRot = Mth.lerp(blend, arm.xRot, pitch);
        arm.yRot = Mth.lerp(blend, arm.yRot, yaw);
        arm.zRot = Mth.lerp(blend, arm.zRot, spread);
        sleeve.copyFrom(arm);
    }

    /** Release to combat immediately, ease back into the idle balance after the swing ends. */
    private static float idleWeight(Player player, float partial, boolean eligible) {
        Glide glide = GLIDES.get(player);
        if (glide == null) return 0f;
        double now = player.tickCount + (double) partial;
        float dt = glide.idleSample < 0 ? .5f : (float) Mth.clamp(now - glide.idleSample, 0, 4);
        glide.idleSample = now;
        glide.idleAmount = eligible ? Math.min(1f, glide.idleAmount + .31f * dt) : 0f;
        float t = glide.idleAmount;
        return t * t * (3f - 2f * t);
    }

    private static float sample(Player player, float partial) {
        boolean gliding = IceStatus.clientGliding(player)
            && player.isAlive() && !player.isPassenger() && !player.isSleeping();
        Glide glide = GLIDES.get(player);
        if (glide == null) {
            if (!gliding) return 0f;
            glide = new Glide();
            GLIDES.put(player, glide);
        }
        double now = player.tickCount + (double) partial;
        float dt = glide.sampled < 0 ? .5f : (float) Mth.clamp(now - glide.sampled, 0, 7);
        glide.sampled = now;
        glide.amount = Mth.clamp(glide.amount + (gliding ? .17f : -.20f) * dt, 0f, 1f);
        if (!gliding && glide.amount == 0f) GLIDES.remove(player);
        return glide.amount * glide.amount * (3f - 2f * glide.amount);
    }

    private static final class Glide {
        double sampled = -1, idleSample = -1;
        float amount, idleAmount;
    }
}
