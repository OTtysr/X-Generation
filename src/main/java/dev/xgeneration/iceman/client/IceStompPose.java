package dev.xgeneration.iceman.client;

import com.mojang.math.Axis;
import dev.xgeneration.iceman.IceStatus;
import dev.xgeneration.iceman.Iceman;
import dev.xgeneration.mixin.VanillaHandInvoker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.client.event.ViewportEvent;

/** An actual lead-leg stamp; the existing synchronized pulse is the only clock. */
final class IceStompPose {
    private static final Frame IDLE = new Frame(0, 0, 0, 0, 0, 0, 0);
    // Weight, lead pitch, boot height (pixels), torso pitch/shift, arm brace, camera brace.
    private static final Frame COIL = new Frame(.88f, -.045f, .39f, .10f, .042f, .045f, .07f);
    private static final Frame LIFT = new Frame(1f, -.28f, 2.62f, .035f, .080f, -.075f, -.08f);
    private static final Frame CONTACT = new Frame(1f, -.025f, 0f, .165f, .012f, .090f, .22f);
    private static final Frame REBOUND = new Frame(.50f, -.035f, 0f, .045f, .010f, .022f, .027f);

    private static net.minecraft.client.multiplayer.ClientLevel impactWorld;
    private static int impactActor = -1;
    private static long impactTick = Long.MIN_VALUE;

    private IceStompPose() {}

    // Called by the existing ground-impact effect packet, not by the windup.
    static void confirmGroundImpact(int sourceId) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.player.getId() != sourceId) return;
        impactWorld = mc.level;
        impactActor = sourceId;
        impactTick = mc.level.getGameTime();
    }

    static boolean hand(Minecraft mc, Player player, RenderHandEvent event) {
        float time = time(player, event.getPartialTick());
        if (time < 0f || !event.getItemStack().isEmpty() || player.isUsingItem()) return false;
        Frame frame = frame(time);
        if (frame.weight < .003f) return false;

        HumanoidArm arm = player.getMainArm();
        int side = arm == HumanoidArm.RIGHT ? 1 : -1;
        var renderer = (VanillaHandInvoker) mc.getEntityRenderDispatcher().getItemInHandRenderer();
        var pose = event.getPoseStack();
        pose.pushPose();
        try {
            // The hands are just a low balance brace; the foot supplies the actual attack.
            pose.translate(side * .021f * frame.weight, -.135f * frame.brace, .023f * frame.weight);
            pose.translate(side * .71f, -.52f, -1.10f);
            pose.mulPose(Axis.ZP.rotationDegrees(side * 2.6f * frame.weight));
            pose.mulPose(Axis.XP.rotationDegrees(10f * frame.brace));
            pose.translate(-side * .71f, .52f, 1.10f);
            renderer.xgeneration$renderPlayerArm(pose, event.getMultiBufferSource(), event.getPackedLight(),
                event.getEquipProgress(), event.getSwingProgress() * (1f - frame.weight), arm);
            event.setCanceled(true);
            return true;
        } finally {
            pose.popPose();
        }
    }

    static void camera(ViewportEvent.ComputeCameraAngles event) {
        var mc = Minecraft.getInstance();
        if (mc.level != impactWorld) {
            impactWorld = null;
            impactActor = -1;
            impactTick = Long.MIN_VALUE;
        }
        if (mc.player == null || mc.level == null || event.getCamera().getEntity() != mc.player) return;
        float partial = (float) event.getPartialTick();
        float tilt = (float) (double) mc.options.damageTiltStrength().get();
        if (tilt <= 0f) return;

        boolean firstPerson = mc.options.getCameraType().isFirstPerson();
        float time = time(mc.player, partial);
        float pitch = time >= 0f && time < Iceman.PUNCH_IMPACT && firstPerson ? frame(time).brace * 1.4f : 0f;
        if (impactActor == mc.player.getId() && impactTick != Long.MIN_VALUE) {
            float sinceImpact = mc.level.getGameTime() - impactTick + partial;
            pitch += impactKick(sinceImpact) * (firstPerson ? 1f : .63f);
        }
        // Affect only the rendered camera, never player rotation, cursor input or the server.
        if (pitch != 0f) event.setPitch(event.getPitch() + pitch * tilt);
    }

    private static float impactKick(float age) {
        if (age < 0f || age >= 5.6f) return 0f;
        if (age < .48f) return 4.6f * smooth(age / .48f);
        if (age < 2.45f) return Mth.lerp(smooth((age - .48f) / 1.97f), 4.6f, -.94f);
        return -.94f * (1f - smooth((age - 2.45f) / 3.15f));
    }

    static boolean model(PlayerModel<?> model, Player player, float partialTick) {
        float time = time(player, partialTick);
        if (time < 0f) return false;
        Frame frame = frame(time);
        if (frame.weight < .003f) return false;

        boolean right = player.getMainArm() == HumanoidArm.RIGHT;
        int side = right ? 1 : -1;
        var lead = right ? model.rightLeg : model.leftLeg;
        var support = right ? model.leftLeg : model.rightLeg;
        var leadBoot = right ? model.rightPants : model.leftPants;
        var supportBoot = right ? model.leftPants : model.rightPants;
        var leadArm = right ? model.rightArm : model.leftArm;
        var balanceArm = right ? model.leftArm : model.rightArm;
        var leadSleeve = right ? model.rightSleeve : model.leftSleeve;
        var balanceSleeve = right ? model.leftSleeve : model.rightSleeve;

        // Vanilla has no knee. Raising the hip pivot by a few pixels keeps the boot below
        // the body instead of pointing it forward. The supporting foot never leaves the ground.
        lead.y -= frame.bootLift;
        lead.z += frame.bootLift * .53f;
        pose(lead, leadBoot, frame.weight, frame.lead, side * .025f, side * .025f);
        pose(support, supportBoot, frame.weight, 0f, 0f, 0f);
        pose(leadArm, leadSleeve, frame.weight, frame.armBrace * .70f, 0f, side * .075f);
        pose(balanceArm, balanceSleeve, frame.weight, frame.armBrace, 0f, -side * .095f);
        model.body.xRot = Mth.lerp(frame.weight, model.body.xRot, frame.torso);
        model.body.yRot = Mth.lerp(frame.weight, model.body.yRot, side * frame.shift * .75f);
        model.jacket.copyFrom(model.body);
        return true;
    }

    private static void pose(ModelPart part, ModelPart layer, float weight, float x, float y, float z) {
        part.xRot = Mth.lerp(weight, part.xRot, x);
        part.yRot = Mth.lerp(weight, part.yRot, y);
        part.zRot = Mth.lerp(weight, part.zRot, z);
        layer.copyFrom(part);
    }

    private static float time(Player player, float partialTick) {
        float progress = IceStatus.clientPunchProgress(player, partialTick);
        return progress < 0f || progress >= 1f ? -1f : progress * Iceman.PUNCH_DURATION;
    }

    private static Frame frame(float t) {
        float impact = Iceman.PUNCH_IMPACT;
        float peak = impact - 2f, rebound = impact + 3f;
        if (t < 2f) return mix(IDLE, COIL, smooth(t / 2f));
        if (t < peak) return mix(COIL, LIFT, smooth((t - 2f) / (peak - 2f)));
        if (t < impact) {
            float drop = (t - peak) / (impact - peak);
            return mix(LIFT, CONTACT, drop * drop * (2f - drop)); // accelerate into hard contact
        }
        if (t < rebound) return mix(CONTACT, REBOUND, smooth((t - impact) / (rebound - impact)));
        return mix(REBOUND, IDLE, smooth((t - rebound) / (Iceman.PUNCH_DURATION - rebound)));
    }

    private static Frame mix(Frame a, Frame b, float t) {
        return new Frame(Mth.lerp(t, a.weight, b.weight), Mth.lerp(t, a.lead, b.lead),
            Mth.lerp(t, a.bootLift, b.bootLift), Mth.lerp(t, a.torso, b.torso),
            Mth.lerp(t, a.shift, b.shift), Mth.lerp(t, a.armBrace, b.armBrace), Mth.lerp(t, a.brace, b.brace));
    }

    private static float smooth(float x) {
        x = Mth.clamp(x, 0f, 1f);
        return x * x * (3f - 2f * x);
    }

    private record Frame(float weight, float lead, float bootLift, float torso, float shift, float armBrace, float brace) {}
}
