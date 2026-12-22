package dev.xgeneration.flight.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.xgeneration.XGeneration;
import dev.xgeneration.flight.FlightMode;
import dev.xgeneration.flight.FlightRegistry;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

/**
 * Optional, remappable shortcuts. Basic powered flight only uses the vanilla movement controls.
 */
public final class FlightKeybinds {
    public static final String CATEGORY = "key.categories.xgeneration.flight";
    public static final KeyMapping BURST = new KeyMapping(
            "key.xgeneration.flight_burst",
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_H,
            CATEGORY
    );
    public static final KeyMapping TOGGLE_MODE = new KeyMapping(
            "key.xgeneration.flight_mode",
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_J,
            CATEGORY
    );

    private FlightKeybinds() {}

    @Mod.EventBusSubscriber(modid = XGeneration.ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
    public static final class ModEvents {
        private ModEvents() {}

        @SubscribeEvent
        public static void registerKeys(RegisterKeyMappingsEvent event) {
            event.register(BURST);
            event.register(TOGGLE_MODE);
        }
    }

    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
    public static final class ForgeEvents {
        private ForgeEvents() {}

        @SubscribeEvent
        public static void onClientTick(TickEvent.ClientTickEvent event) {
            if (event.phase != TickEvent.Phase.END) return;
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.screen != null || !mc.isWindowActive() || FlightRegistry.activeProfile(mc.player) == null) {
                while (BURST.consumeClick()) {}
                while (TOGGLE_MODE.consumeClick()) {}
                return;
            }
            while (BURST.consumeClick()) {
                if (FlightClientState.localSnapshot(mc.player).isFlying()) FlightClientState.queueBurst();
            }
            while (TOGGLE_MODE.consumeClick()) {
                FlightMode next = FlightClientState.toggleMode();
                String key = next == FlightMode.COMBAT_STABLE
                        ? "message.xgeneration.flight.camera.stable" : "message.xgeneration.flight.camera.aero";
                mc.player.displayClientMessage(Component.translatable(key), true);
            }
        }
    }
}
