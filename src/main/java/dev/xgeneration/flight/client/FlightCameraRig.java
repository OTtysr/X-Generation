package dev.xgeneration.flight.client;

import dev.xgeneration.XGeneration;
import dev.xgeneration.flight.FlightMode;
import dev.xgeneration.flight.FlightProfile;
import dev.xgeneration.flight.FlightRegistry;
import dev.xgeneration.flight.FlightSnapshot;
import dev.xgeneration.flight.FlightState;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.fml.common.Mod;

/**
 * Render-only bank and airspeed response. No writes to the player's aim, view
 * mode or mouse input; configured world FOV and hand FOV are kept separate.
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class FlightCameraRig {
    private static LocalPlayer owner;
    private static ClientLevel level;
    private static net.minecraft.resources.ResourceLocation cameraProfile;
    private static long lastFrameNanos;
    private static float visibleRoll;
    private static float visibleFovBoost;

    private static int lastSimTick = -1;
    private static float previousBank, bankRate;
    private static float appliedRoll, appliedFov;

    private FlightCameraRig() {}

    /** Actual additions in the Forge WORLD viewport callbacks, not the unconstrained targets. */
    public static float lastAppliedRollDegrees() { return appliedRoll; }
    public static float lastAppliedFovDegrees() { return appliedFov; }

    public static float currentRollDeg() { return visibleRoll; }
    public static float currentFovBoost() { return visibleFovBoost; }

    @SubscribeEvent
    public static void onRenderTick(TickEvent.RenderTickEvent event) {
        if (event.phase != TickEvent.Phase.START) return;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (owner != p || level != mc.level) {
            owner = p;
            level = mc.level;
            reset();
        }
        // No easing carried into another power, mount, elytra, scope, menu or spectator view.
        if (p == null || level == null || mc.getCameraEntity() != p || mc.isPaused() ||
                mc.screen != null || p.isScoping() || p.isSleeping() || p.isInWater() || p.isInLava()) {
            reset();
            return;
        }
        FlightProfile profile = FlightRegistry.activeProfile(p);
        if (profile == null) {
            reset();
            return;
        }
        if (!profile.id().equals(cameraProfile)) {
            reset();
            cameraProfile = profile.id();
        }
        long now = System.nanoTime();
        float dt = lastFrameNanos == 0 ? 0f : Mth.clamp((now - lastFrameNanos) * 1e-9f, 0f, 0.1f);
        lastFrameNanos = now;
        FlightSnapshot s = FlightClientState.localSnapshot(p);
        boolean aero = FlightClientState.mode() == FlightMode.AEROBATIC_ROLL;
        boolean cruising = s.isFlying() && s.state() != FlightState.HOVER &&
                s.state() != FlightState.TAKEOFF && s.state() != FlightState.BRAKE;
        // One angular-rate sample per simulation tick, never per render pass/frame.
        if (s.tickCount() != lastSimTick) {
            int ticks = s.tickCount() - lastSimTick;
            bankRate = lastSimTick >= 0 && ticks > 0 && ticks <= 4 && cruising
                    ? Mth.clamp((s.bankDeg() - previousBank) / (ticks * .05f), -120f, 120f) : 0;
            previousBank = s.bankDeg();
            lastSimTick = s.tickCount();
        }
        float bankTarget = 0, fovTarget = 0;
        if (cruising && !p.isUsingItem()) {
            // Physical bank is shared between camera modes: J only changes how much the
            // view follows. Emphasize a sustained ordinary turn without amplifying jitter.
            float speed = speedFraction(s.speed(), (float) profile.cruiseSpeed(), (float) profile.maxDiveSpeed());
            if (mc.options.getCameraType() != CameraType.THIRD_PERSON_FRONT)
                // Forge applies roll to the WORLD matrix (Z+), not to the aircraft.
                // A right-wing-down bank therefore makes the horizon rise to the right.
                bankTarget = bankTarget(-s.bankDeg(), -bankRate, speed, aero);
            fovTarget = fovTarget(s.speed(), (float)profile.cruiseSpeed(),
                    (float)profile.maxDiveSpeed(), profile.maxFovBoost(), aero);
        }
        // Separate vanilla accessibility controls, including an immediate real zero.
        float bankScale = Mth.clamp(mc.options.screenEffectScale().get().floatValue(), 0f, 1f);
        float fovScale = Mth.clamp(mc.options.fovEffectScale().get().floatValue(), 0f, 1f);
        visibleRoll = bankScale == 0 ? 0 : advance(visibleRoll, bankTarget * bankScale, dt,
                Math.max(0.16f, profile.rollTimeConstant()), aero ? 45f : 32f, 0.015f);
        visibleFovBoost = fovScale == 0 ? 0 : advance(visibleFovBoost, fovTarget * fovScale, dt,
                Math.max(0.22f, profile.fovTimeConstant()), 0.19f, 0.00005f);
    }

    static float bankTarget(float degrees, float rate, float speed, boolean strong) {
        float t = Mth.clamp((Math.abs(degrees) - .65f) / 44f, 0f, 1f);
        // Ease-out preserves mid-stick/A-D turns, unlike scaling by dive speed twice.
        float cap = strong ? 21f : 14.5f;
        return Mth.clamp(Math.copySign(cap * t * (2f - t) * (.82f + .18f * speed), degrees)
                + .012f * rate, -cap, cap);
    }

    static float fovTarget(float airspeed, float cruise, float dive, float profileCap, boolean strong) {
        float ratio = airspeed / Math.max(.12f, cruise);
        float ordinary = smooth((ratio - .24f) / .78f);
        float fast = smooth((ratio - .87f) / .71f);
        float peak = smooth((airspeed / Math.max(.18f,dive) - .69f) / .31f);
        float target = .036f*ordinary + .082f*fast + .012f*peak;
        return Math.min(Math.max(0f,profileCap), target * (strong ? 1.10f : 1f));
    }

    private static float smooth(float x) {float t=Mth.clamp(x,0f,1f);return t*t*(3f-2f*t);}

    /** A little movement is not a zoom trigger: enter gradually above the launch threshold. */
    static float speedFraction(float speed, float cruise, float dive) {
        float onset = Math.max(0.10f, cruise * 0.45f);
        return Mth.clamp((speed - onset) / Math.max(0.10f, dive - onset), 0f, 1f);
    }

    /**
     * Integrate a rate-limited first-order response over real frame time. Far
     * from the target the horizon moves at a capped speed; inside rate*tau it
     * converges exponentially. Solving across the boundary avoids FPS-dependent
     * steps and cannot overshoot when a turn reverses or the player lands.
     */
    static float advance(float value, float target, float dt, float tau, float rate, float epsilon) {
        if (dt <= 0f) return value;
        float error = target - value, distance = Math.abs(error);
        if (distance <= epsilon) return target;
        float threshold = rate * tau;
        float linearTime = Math.max(0f, (distance - threshold) / rate);
        float remaining = dt <= linearTime ? distance - rate * dt :
                Math.min(distance, threshold) * (float) Math.exp(-(dt - linearTime) / tau);
        return remaining <= epsilon ? target : target - Math.copySign(remaining, error);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onComputeFov(ViewportEvent.ComputeFov event) {
        if (!event.usedConfiguredFov() || event.getCamera().getEntity() != owner) return;
        double baseline = event.getFOV();
        appliedFov = baseline > 0 && baseline < 170
                ? (float)Math.max(0,Math.min(Math.min(10.0,170.0-baseline),baseline*visibleFovBoost)) : 0f;
        if (appliedFov != 0f) event.setFOV(baseline + appliedFov);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onComputeCameraAngles(ViewportEvent.ComputeCameraAngles event) {
        if (event.getCamera().getEntity() != owner) return;
        appliedRoll = visibleRoll;
        if (appliedRoll != 0f) event.setRoll(event.getRoll() + appliedRoll);
    }

    private static void reset() {
        cameraProfile = null;
        lastFrameNanos = 0L;
        visibleRoll = 0f;
        visibleFovBoost = 0f;
        lastSimTick = -1; previousBank = bankRate = appliedRoll = appliedFov = 0f;
    }
}
