package dev.xgeneration.iceman.client;

import com.mojang.math.Axis;
import dev.xgeneration.forge.mixin.VanillaHandInvoker;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.client.event.RenderHandEvent;

/** A short follow-through on a confirmed ice cushion, with no camera or movement control. */
final class IceCushionPose {
    private static final float DURATION = 11f;
    private static final Map<Integer, Long> STARTED = new HashMap<>();
    private static ClientLevel world;
    // Blend, arm angle, torso bend, compression (model pixels), wrist height, wrist pitch.
    private static final Frame IDLE = new Frame(0, 0, 0, 0, 0, 0);
    private static final Frame REACH = new Frame(.84f, -.90f, .12f, .45f, .31f, -25f);
    private static final Frame PRESS = new Frame(1f, -.37f, .27f, 1.20f, .12f, 31f);
    private static final Frame REBOUND = new Frame(.69f, -.49f, .12f, .47f, .15f, 7f);

    private IceCushionPose() {}

    static void begin(int sourceId) {
        var level = Minecraft.getInstance().level;
        if (level != world) { world = level; STARTED.clear(); }
        if (level == null) return;
        long now = level.getGameTime();
        STARTED.values().removeIf(t -> now - t >= DURATION);
        STARTED.put(sourceId, now);
    }

    static boolean hand(Minecraft mc, Player player, RenderHandEvent event) {
        Frame frame = state(player, event.getPartialTick());
        if (frame == IDLE || frame.blend < .003f || player.isUsingItem() || !event.getItemStack().isEmpty())
            return false;
        boolean main = event.getHand() == InteractionHand.MAIN_HAND;
        HumanoidArm arm = main ? player.getMainArm() : player.getMainArm().getOpposite();
        int side = arm == HumanoidArm.RIGHT ? 1 : -1;
        var renderer = (VanillaHandInvoker) mc.getEntityRenderDispatcher().getItemInHandRenderer();
        var stack = event.getPoseStack();
        stack.pushPose();
        try {
            // Both palms briefly close toward the center, then sweep down without camera tilt.
            stack.translate(-side * .19f * frame.blend, frame.wristHeight
                - (main ? 0 : .67f * (1f - frame.blend)), -.12f * frame.blend);
            stack.translate(side * .71f, -.52f, -1.10f);
            stack.mulPose(Axis.YP.rotationDegrees(side * 19f * frame.blend));
            stack.mulPose(Axis.XP.rotationDegrees(frame.wristPitch));
            stack.translate(-side * .71f, .52f, 1.10f);
            renderer.xgeneration$renderPlayerArm(stack, event.getMultiBufferSource(), event.getPackedLight(),
                event.getEquipProgress() * (1f - frame.blend), event.getSwingProgress() * (1f - frame.blend), arm);
            event.setCanceled(true);
            return true;
        } finally {
            stack.popPose();
        }
    }

    static boolean model(PlayerModel<?> model, Player player, float partial) {
        Frame frame = state(player, partial);
        if (frame == IDLE || frame.blend < .003f) return false;
        model.body.xRot = Mth.lerp(frame.blend, model.body.xRot, frame.torso);
        model.body.y += frame.compression;
        model.head.y += frame.compression * .68f;
        model.jacket.copyFrom(model.body);
        model.hat.copyFrom(model.head);
        // Keep vanilla gait. When holding an item, leave that arm's use/swing pose alone.
        if (!player.isUsingItem()) {
            HumanoidArm main = player.getMainArm();
            if ((main == HumanoidArm.RIGHT ? player.getMainHandItem() : player.getOffhandItem()).isEmpty())
                arm(model.rightArm, model.rightSleeve, frame, 1);
            if ((main == HumanoidArm.LEFT ? player.getMainHandItem() : player.getOffhandItem()).isEmpty())
                arm(model.leftArm, model.leftSleeve, frame, -1);
        }
        return true;
    }

    private static void arm(ModelPart arm, ModelPart sleeve, Frame frame, int side) {
        arm.y += frame.compression * .87f;
        arm.xRot = Mth.lerp(frame.blend, arm.xRot, frame.arm);
        arm.yRot = Mth.lerp(frame.blend, arm.yRot, -side * .12f);
        arm.zRot = Mth.lerp(frame.blend, arm.zRot, side * .10f);
        sleeve.copyFrom(arm);
    }

    private static Frame state(Player player, float partial) {
        if (player.level() != world || !player.isAlive()) return IDLE;
        Long started = STARTED.get(player.getId());
        if (started == null) return IDLE;
        float age = world.getGameTime() - started + partial;
        if (age < 0 || age >= DURATION) {
            STARTED.remove(player.getId());
            return IDLE;
        }
        if (age < .85f) return mix(IDLE, REACH, smooth(age / .85f));
        if (age < 2.8f) return mix(REACH, PRESS, smooth((age - .85f) / 1.95f));
        if (age < 5f) return mix(PRESS, REBOUND, smooth((age - 2.8f) / 2.2f));
        return mix(REBOUND, IDLE, smooth((age - 5f) / 6f));
    }

    private static Frame mix(Frame a, Frame b, float t) {
        return new Frame(Mth.lerp(t, a.blend, b.blend), Mth.lerp(t, a.arm, b.arm),
            Mth.lerp(t, a.torso, b.torso), Mth.lerp(t, a.compression, b.compression),
            Mth.lerp(t, a.wristHeight, b.wristHeight), Mth.lerp(t, a.wristPitch, b.wristPitch));
    }

    private static float smooth(float t) { return t * t * (3f - 2f * t); }

    private record Frame(float blend, float arm, float torso, float compression, float wristHeight, float wristPitch) {}
}
