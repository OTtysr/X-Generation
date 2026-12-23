package dev.xgeneration.flight.client;

import dev.xgeneration.XGeneration;
import dev.xgeneration.flight.FlightProfile;
import dev.xgeneration.flight.FlightRegistry;
import dev.xgeneration.flight.FlightSnapshot;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Minimal telemetry HUD shown only while an aerodynamic flight profile is active.
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class FlightHudOverlay {
    private FlightHudOverlay() {}

    @SubscribeEvent
    public static void onRenderGui(RenderGuiOverlayEvent.Post event) {
        if (event.getOverlay() != VanillaGuiOverlay.HOTBAR.type()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.options.hideGui || mc.screen != null) return;
        FlightProfile profile = FlightRegistry.activeProfile(mc.player);
        if (profile == null) return;

        FlightSnapshot s = FlightClientState.localSnapshot(mc.player);
        GuiGraphics g = event.getGuiGraphics();
        int width = event.getWindow().getGuiScaledWidth(), height = event.getWindow().getGuiScaledHeight();
        if (!s.isFlying()) {
            if (FlightClientState.isPoised(mc.player)) {
                Component poised = Component.translatable("hud.xgeneration.flight.poised",
                        mc.options.keyJump.getTranslatedKeyMessage());
                g.drawString(mc.font, poised, 6, height - 14, 0xB8F0FF, true);
            } else if (mc.player.onGround() && mc.player.isShiftKeyDown()) {
                Component takeoff = Component.translatable("hud.xgeneration.flight.takeoff_hint",
                        mc.options.keyJump.getTranslatedKeyMessage());
                g.drawCenteredString(mc.font, takeoff, width / 2, height - 68, 0xC0C8D5);
            }
            return;
        }
        // A single line out of the sightline; no per-tick status messages, debug angle or cooldown clocks.
        Component state = s.state() == dev.xgeneration.flight.FlightState.STALL
                ? Component.translatable("hud.xgeneration.flight.stall", mc.options.keyUp.getTranslatedKeyMessage())
                : Component.translatable("hud.xgeneration.flight." + s.state().name().toLowerCase(Locale.ROOT));
        Component speed = Component.translatable("hud.xgeneration.flight.readout", state, Math.round(s.speed() * 20));
        g.drawString(mc.font, speed, 6, height - 14, 0xD4E7EE, true);
    }
}
