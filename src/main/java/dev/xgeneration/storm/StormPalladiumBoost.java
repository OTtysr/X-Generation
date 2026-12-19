package dev.xgeneration.storm;

import java.util.UUID;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.player.Player;
import net.threetag.palladium.entity.FlightHandler;
import net.threetag.palladium.entity.PalladiumAttributes;
import net.threetag.palladium.entity.PalladiumPlayerExtension;

/** Short owned handoff to the real Palladium 4.5.10 flight controller, not a velocity simulation. */
final class StormPalladiumBoost {
    private static final UUID MODIFIER=UUID.fromString("0875a170-0279-43dd-84b2-b5de1cbdbd3f");
    private static final double BASE=.8;
    // Palladium's native flight vector targets half this attribute: 1.68 blocks/tick at full sprint.
    private static final double SPRINT=3.36;
    private static final String LABEL="X-Generation Storm propulsion";

    private StormPalladiumBoost() {}

    static boolean begin(Player player) {
        FlightHandler flight=handler(player);
        AttributeInstance speed=player.getAttribute(PalladiumAttributes.FLIGHT_SPEED.get());
        AttributeInstance sprint=player.getAttribute(PalladiumAttributes.FLIGHT_SPRINT_SPEED.get());
        AttributeInstance heroic=player.getAttribute(PalladiumAttributes.HEROIC_FLIGHT_TYPE.get());
        if (flight==null || speed==null || sprint==null || heroic==null) return false;
        boolean marked=speed.getModifier(MODIFIER)!=null;
        if ((!marked && (flight.getFlightType()!=FlightHandler.FlightType.NONE
                || FlightHandler.getAvailableFlightType(player)!=FlightHandler.FlightType.NONE
                || sprint.getValue()>0)) || foreignActive(player)) return false;
        add(speed,BASE);
        add(sprint,SPRINT);
        add(heroic,1);
        if (FlightHandler.getAvailableFlightType(player)!=FlightHandler.FlightType.NORMAL) {
            end(player);
            return false;
        }
        if (flight.getFlightType()==FlightHandler.FlightType.NONE)
            flight.setFlightType(FlightHandler.FlightType.NORMAL);
        return active(player);
    }

    static boolean active(Player player) {
        FlightHandler flight=handler(player);
        AttributeInstance speed=player.getAttribute(PalladiumAttributes.FLIGHT_SPEED.get());
        return speed!=null && speed.getModifier(MODIFIER)!=null && flight!=null
                && flight.getFlightType()==FlightHandler.FlightType.NORMAL;
    }

    static boolean foreignActive(Player player) {
        FlightHandler flight=handler(player);
        if (flight==null || flight.getFlightType()==FlightHandler.FlightType.NONE) return false;
        AttributeInstance speed=player.getAttribute(PalladiumAttributes.FLIGHT_SPEED.get());
        AttributeInstance sprint=player.getAttribute(PalladiumAttributes.FLIGHT_SPRINT_SPEED.get());
        return flight.getFlightType()!=FlightHandler.FlightType.NORMAL || speed==null
                || speed.getModifier(MODIFIER)==null || speed.getValue()>BASE+1.0E-5
                || (sprint!=null && sprint.getValue()>SPRINT+1.0E-5);
    }

    static void end(Player player) {
        if (player==null) return;
        AttributeInstance speed=player.getAttribute(PalladiumAttributes.FLIGHT_SPEED.get());
        AttributeInstance sprint=player.getAttribute(PalladiumAttributes.FLIGHT_SPRINT_SPEED.get());
        AttributeInstance heroic=player.getAttribute(PalladiumAttributes.HEROIC_FLIGHT_TYPE.get());
        boolean marked=speed!=null && speed.getModifier(MODIFIER)!=null;
        remove(speed);
        remove(sprint);
        remove(heroic);
        FlightHandler flight=handler(player);
        if (marked && flight!=null && flight.getFlightType()==FlightHandler.FlightType.NORMAL
                && FlightHandler.getAvailableFlightType(player)!=FlightHandler.FlightType.NORMAL)
            flight.setFlightType(FlightHandler.FlightType.NONE);
    }

    private static FlightHandler handler(Player p) {
        return p instanceof PalladiumPlayerExtension extension ? extension.palladium$getFlightHandler() : null;
    }

    private static void add(AttributeInstance instance,double amount) {
        if (instance.getModifier(MODIFIER)==null)
            instance.addTransientModifier(new AttributeModifier(MODIFIER,LABEL,amount,AttributeModifier.Operation.ADDITION));
    }

    private static void remove(AttributeInstance instance) {
        if (instance!=null && instance.getModifier(MODIFIER)!=null) instance.removeModifier(MODIFIER);
    }
}
