package dev.xgeneration;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.threetag.palladium.entity.FlightHandler;
import net.threetag.palladium.entity.PalladiumPlayerExtension;

/** Adapters for Palladium's own flight; no hooks for suits from other mods. */
public final class SuitFlight {
    private SuitFlight(){}
    public static boolean hasFlight(LivingEntity e) {
        return e!=null&&FlightHandler.getAvailableFlightType(e)!=FlightHandler.FlightType.NONE;
    }
    public static boolean isFlying(Player p) {
        return p instanceof PalladiumPlayerExtension ext
            &&ext.palladium$getFlightHandler().getFlightType()!=FlightHandler.FlightType.NONE;
    }
}
