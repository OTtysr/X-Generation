package dev.xgeneration.flight;

import dev.xgeneration.XGeneration;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;

/** A permanent X-gene acquired from the editor, an activator, or Palladium's normal power API. */
public final class AngelFlightGene {
    public static final ResourceLocation ID = XGeneration.id("angel");
    private static boolean initialized;

    private AngelFlightGene() {}

    public static synchronized void init() {
        if (initialized) return;
        FlightRegistry.registerPower(100, FlightProfile.angel(), ID);
        initialized = true;
    }

    public static boolean hasGene(Player player) {
        return FlightRegistry.hasPower(player, ID);
    }
}
