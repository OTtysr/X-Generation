package dev.xgeneration.sunspot;

import dev.xgeneration.XGeneration;
import java.util.UUID;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ComputeFovModifierEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** A rear-view lens cue. Aim, head direction, vanilla camera collision and position are untouched. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
final class SunspotFlightCamera {
    record Lens(float widen, float roll) {}

    private static final UUID VANILLA_SPRINT_SPEED = UUID.fromString("662a6b8d-da3e-4c1c-8813-96ea6097278d");
    private static final Lens NEUTRAL = new Lens(0, 0);
    private static Lens visible = NEUTRAL;
    private static LocalPlayer owner;
    private static ClientLevel level;
    private static long lastFrame;
    private static float widen;
    private static float roll;

    private SunspotFlightCamera() {}

    static Lens current() {
        return visible;
    }

    @SubscribeEvent
    public static void frame(TickEvent.RenderTickEvent event) {
        if (event.phase != TickEvent.Phase.START) return;
        var mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        long now = System.nanoTime();
        if (owner != player || level != mc.level) {
            owner = player;
            level = mc.level;
            reset();
        }
        if (!rearView(mc, player) || !SolarFlight.powered(player)) {
            reset();
            return;
        }

        float dt = lastFrame == 0 ? 0 : Math.min(0.10f, (now - lastFrame) * 1.0e-9f);
        lastFrame = now;
        var motion = SolarAerobatics.sample(player);
        float targetWiden = 0;
        float targetRoll = 0;
        if (motion.flying()) {
            float speed = motion.speed();
            float cruise = smoothstep(0.02f, 0.32f, speed);
            float moving = smoothstep(0.04f, 0.30f, speed);
            targetWiden = cruise * 0.023f;
            if (motion.sprinting()) {
                targetWiden += smoothstep(0.04f, 0.62f, speed) * 0.047f;
            }
            targetRoll = moving * motion.strafe() * (motion.sprinting() ? 2.25f : 0.90f);
        }

        widen = ease(widen, targetWiden, dt, targetWiden > widen ? 0.12f : 0.18f, 0.0001f);
        roll = ease(roll, targetRoll, dt, Math.abs(targetRoll) > Math.abs(roll) ? 0.10f : 0.15f, 0.01f);
        float fovScale = Mth.clamp(mc.options.fovEffectScale().get().floatValue(), 0, 1);
        float effectScale = Mth.clamp(mc.options.screenEffectScale().get().floatValue(), 0, 1);
        visible = new Lens(widen * fovScale, roll * effectScale);
    }

    @SubscribeEvent
    public static void fov(ViewportEvent.ComputeFov event) {
        // The fixed projection used for the hand must not acquire this FOV.
        if (!event.usedConfiguredFov() || event.getCamera().getEntity() != owner || visible.widen() == 0) return;
        double baseline = event.getFOV();
        if (baseline > 0 && baseline < 170) {
            event.setFOV(baseline + Math.min(7, baseline * visible.widen()));
        }
    }

    @SubscribeEvent
    public static void angles(ViewportEvent.ComputeCameraAngles event) {
        if (event.getCamera().getEntity() != owner || visible.roll() == 0) return;
        // Only rotate around the optical axis: the center ray does not move.
        event.setRoll(event.getRoll() + visible.roll());
    }

    /** Keep configured FOV and all view angles; remove only the vanilla sprint zoom from adjusted manual aim. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void stableManualSprintFov(ComputeFovModifierEvent event) {
        var mc = Minecraft.getInstance();
        var player = mc.player;
        if (player == null || event.getPlayer() != player || mc.getCameraEntity() != player
                || !mc.options.getCameraType().isFirstPerson() || !player.isSprinting()
                || player.isUsingItem() || !SolarFire.enabled(player)
                || !SolarFireClient.hasAdjustedManualAim()) return;

        var speed = player.getAttribute(Attributes.MOVEMENT_SPEED);
        var sprint = speed == null ? null : speed.getModifier(VANILLA_SPRINT_SPEED);
        if (sprint == null || sprint.getOperation() != AttributeModifier.Operation.MULTIPLY_TOTAL
                || !(sprint.getAmount() > 0)) return;

        double walk = player.getAbilities().getWalkingSpeed();
        if (!(walk > 0)) return;
        double speedRatio = speed.getValue() / walk;
        double unsprintedRatio = speedRatio / (1 + sprint.getAmount());
        float raw = event.getFovModifier();
        float scale = mc.options.fovEffectScale().get().floatValue();
        float expected = Mth.lerp(scale, 1, raw);
        // Preserve a deliberate projection override by another mod.
        if (!Float.isFinite(raw) || Math.abs(event.getNewFovModifier() - expected) > 0.0001f) return;
        float stable = (float) (raw * ((unsprintedRatio + 1) / (speedRatio + 1)));
        if (Float.isFinite(stable)) event.setNewFovModifier(Mth.lerp(scale, 1, stable));
    }
    private static boolean rearView(Minecraft mc, LocalPlayer player) {
        return player != null && mc.level != null && mc.getCameraEntity() == player
                && !mc.isPaused() && mc.screen == null && !player.isScoping()
                && mc.options.getCameraType() == CameraType.THIRD_PERSON_BACK;
    }

    private static void reset() {
        lastFrame = 0;
        widen = roll = 0;
        visible = NEUTRAL;
    }

    private static float smoothstep(float start, float end, float value) {
        float t = Mth.clamp((value - start) / (end - start), 0, 1);
        return t * t * (3 - 2 * t);
    }

    private static float ease(float value, float target, float dt, float timeConstant, float threshold) {
        float next = target + (value - target) * (float) Math.exp(-dt / timeConstant);
        return Math.abs(next - target) < threshold ? target : next;
    }
}
