package dev.xgeneration.sunspot;

import com.mojang.blaze3d.platform.InputConstants;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

/** One Ctrl gesture, one flight-mode toggle. No queued sprint after the pilot stops. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
final class SolarFlightClient {
    record Controls(float forward, float strafe, float vertical, boolean sprint) {}

    private static LocalPlayer owner;
    private static ClientLevel world;
    private static boolean ctrlDown, tap, usedWheel, pendingToggle, requested;
    private static boolean sentBoost, wasMoving;
    private static long ctrlStartNs;

    private SolarFlightClient() {}

    /** Ctrl+wheel is already a flame-concentration control, so it must not also start a boost. */
    static void consumedControlScroll() {
        usedWheel = true;
        pendingToggle = false;
    }

    static void consumedAltScroll() {
        PalmThrustClient.consumedAltScroll();
    }

    static void ignorePairedAltGrControl(long rightAltStart) {
        // On Windows ALT_GR may also report a left Ctrl edge. Only suppress a nearly
        // simultaneous left edge after right Alt actually did something.
        long window = Minecraft.getInstance().getWindow().getWindow();
        if (rightAltStart > 0L && ctrlStartNs > 0L && Math.abs(ctrlStartNs - rightAltStart) <= 25_000_000L
                && InputConstants.isKeyDown(window, GLFW.GLFW_KEY_LEFT_CONTROL)
                && !InputConstants.isKeyDown(window, GLFW.GLFW_KEY_RIGHT_CONTROL)) {
            tap = false;
        }
    }

    static void energyChanged(int amount) {
        if (amount <= 0) {
            requested = false;
            pendingToggle = false;
            tap = false;
        }
    }

    private static boolean controlDown(Minecraft mc, LocalPlayer player) {
        long window = mc.getWindow().getWindow();
        return SunspotFlightQa.simulatedControl(player)
                || InputConstants.isKeyDown(window, GLFW.GLFW_KEY_LEFT_CONTROL)
                || InputConstants.isKeyDown(window, GLFW.GLFW_KEY_RIGHT_CONTROL);
    }

    static boolean ready(Minecraft mc, LocalPlayer p) {
        return p != null && mc.screen == null && !mc.isPaused()
                && (mc.isWindowActive() || SunspotFlightQa.driving(p))
                && !SolarFireClient.absorbing(p)
                && SolarFlight.canBoost(p) && !p.isFallFlying() && !p.isSwimming();
    }

    private static void edge(LocalPlayer player, boolean down, boolean eligible) {
        ClientLevel level = Minecraft.getInstance().level;
        if (player != owner || level != world) {
            world = level;
            owner = player;
            ctrlDown = down;
            ctrlStartNs = 0;
            tap = usedWheel = pendingToggle = requested = sentBoost = wasMoving = false;
        }
        if (!eligible) {
            tap = pendingToggle = requested = wasMoving = false;
        } else if (down && !ctrlDown) {
            ctrlStartNs = System.nanoTime();
            tap = true;
            usedWheel = false;
        } else if (!down && ctrlDown) {
            if (tap && !usedWheel) pendingToggle = !pendingToggle;
            tap = false;
            usedWheel = false;
        }
        ctrlDown = down;
    }

    @SubscribeEvent
    public static void key(InputEvent.Key event) {
        if (event.getKey() != GLFW.GLFW_KEY_LEFT_CONTROL && event.getKey() != GLFW.GLFW_KEY_RIGHT_CONTROL) return;
        if (event.getAction() == GLFW.GLFW_REPEAT) return;
        var mc = Minecraft.getInstance();
        // Real key events retain short taps that can start and end between two world ticks.
        edge(mc.player, controlDown(mc, mc.player), ready(mc, mc.player));
    }

    static Controls sample(Minecraft mc, LocalPlayer p) {
        boolean eligible = ready(mc, p);
        edge(p, controlDown(mc, p), eligible);
        if (!eligible) {
            sync(p, false, false);
            return new Controls(0, 0, 0, false);
        }
        var keys = mc.options;
        int forward = axis(keys.keyUp.isDown(), keys.keyDown.isDown());
        int strafe = axis(keys.keyRight.isDown(), keys.keyLeft.isDown());
        int vertical = axis(keys.keyJump.isDown(), keys.keyShift.isDown());
        // Alt alone supplies lift and counts as movement even if WASD is released.
        boolean moving = forward != 0 || strafe != 0 || vertical != 0 || PalmThrustClient.current(p).active();

        if (wasMoving && !moving) {
            // Releasing the last direction disarms the previous run, even during a Ctrl gesture.
            // Direction keys cannot revive it. Another explicit Ctrl tap while hovering can.
            requested = false;
            tap = false;
        } else if (pendingToggle) {
            requested = !requested && SolarFireClient.canStartBoost();
        }
        pendingToggle = false;
        wasMoving = moving;
        boolean sprint = moving && requested && !SolarFireClient.absorbing(p);
        sync(p, sprint, true);
        return new Controls(forward, strafe, vertical, sprint);
    }

    private static int axis(boolean positive, boolean negative) {
        return (positive ? 1 : 0) - (negative ? 1 : 0);
    }

    private static void sync(LocalPlayer p, boolean active, boolean heartbeat) {
        if (p == null) return;
        if (active != sentBoost || (active && heartbeat && p.tickCount % 4 == 0)) {
            SolarFire.sendBoost(active, active);
            sentBoost = active;
        }
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        var mc = Minecraft.getInstance();
        var p = mc.player;
        if (!ready(mc, p)) {
            // Death, landing and UI focus loss can bypass the movement hook completely.
            edge(p, controlDown(mc, p), false);
            sync(p, false, false);
        }
    }
}
