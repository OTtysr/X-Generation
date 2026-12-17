package dev.xgeneration.magik;

import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** A local, view-only recoil pulse for confirmed Magik sword impacts. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class MagikCameraShake {
    private static final long LIGHT_NANOS = 150_000_000L;
    private static final long HEAVY_NANOS = 220_000_000L;

    private record Pulse(ClientLevel level, LocalPlayer player, long start, boolean heavy, float direction) {
        long duration() {
            return heavy ? HEAVY_NANOS : LIGHT_NANOS;
        }
    }

    private static Pulse pulse;

    private MagikCameraShake() {}

    // Invoked on the client game thread after the local attacker's successful hit is confirmed.
    static void hit(boolean heavy, int variant) {
        Minecraft mc = Minecraft.getInstance();
        long now = System.nanoTime();
        if (!canShake(mc) || mc.options.screenEffectScale().get() <= 0.0) {
            pulse = null;
            return;
        }
        // Multiple targets or combo hits must not stack amplitudes or extend a running pulse.
        if (activePulse(mc, now) != null) return;
        pulse = new Pulse(mc.level, mc.player, now, heavy, (variant & 1) == 0 ? 1.0f : -1.0f);
    }

    @SubscribeEvent
    public static void cameraAngles(ViewportEvent.ComputeCameraAngles event) {
        if (pulse == null) return;
        Minecraft mc = Minecraft.getInstance();
        long now = System.nanoTime();
        Pulse active = activePulse(mc, now);
        if (active == null || event.getCamera().getEntity() != active.player()) return;

        float scale = Mth.clamp(mc.options.screenEffectScale().get().floatValue(), 0.0f, 1.0f);
        if (scale <= 0.0f) {
            pulse = null;
            return;
        }

        double t = (double) (now - active.start()) / active.duration();
        double decay = (1.0 - t) * (1.0 - t);
        float wave = (float) (Math.sin(t * Math.PI * 3.0) * decay) * scale;
        float roll = active.heavy() ? 0.82f : 0.45f;
        float pitch = active.heavy() ? 0.46f : 0.24f;
        // Modify only the render event. Entity rotation, crosshair targeting and attacks are untouched.
        event.setRoll(event.getRoll() + wave * roll * active.direction());
        event.setPitch(event.getPitch() - wave * pitch);
    }

    @SubscribeEvent
    public static void clientTick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.END && pulse != null)
            activePulse(Minecraft.getInstance(), System.nanoTime());
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        pulse = null;
    }

    private static Pulse activePulse(Minecraft mc, long now) {
        if (pulse != null && (!canShake(mc) || pulse.level() != mc.level || pulse.player() != mc.player
                || now - pulse.start() >= pulse.duration())) {
            pulse = null;
        }
        return pulse;
    }

    private static boolean canShake(Minecraft mc) {
        return mc.level != null && mc.player != null && mc.player.isAlive() && !mc.isPaused()
                && mc.getCameraEntity() == mc.player;
    }
}
