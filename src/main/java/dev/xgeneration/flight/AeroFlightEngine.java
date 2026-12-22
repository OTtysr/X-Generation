package dev.xgeneration.flight;

import net.minecraftforge.eventbus.api.IEventBus;

/**
 * Entry point for the reusable aerodynamic flight engine.
 * Safe to call on both dedicated server and client.
 */
public final class AeroFlightEngine {
    private AeroFlightEngine() {}

    public static void init(IEventBus modBus) {
        FlightNetwork.init();
    }

    public static FlightProfile activeProfile(net.minecraft.world.entity.player.Player player) {
        return FlightRegistry.activeProfile(player);
    }
}
