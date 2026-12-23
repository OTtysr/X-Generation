package dev.xgeneration.magneto;

import java.util.UUID;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.player.Player;
import net.threetag.palladium.entity.FlightHandler;
import net.threetag.palladium.entity.PalladiumAttributes;
import net.threetag.palladium.entity.PalladiumPlayerExtension;

/** A temporary, owned native propulsion handoff. Never grants vanilla flight or copies Storm's UUID. */
public final class MagnetoPalladiumBoost {
    private static final UUID MARKER=UUID.fromString("a9e31bc2-c683-42a3-97d3-a617490ae4ec");
    private static final String LABEL="X-Generation Magneto propulsion";
    private static final double BASE=.58, SPRINT=2.5, MASTER_BASE=.75, MASTER_SPRINT=3.2;
    public static double baseSpeed(int rank){return rank>=3?MASTER_BASE:BASE;}
    public static double sprintSpeed(int rank){return rank>=3?MASTER_SPRINT:SPRINT;}

    private MagnetoPalladiumBoost() {}

    public static boolean begin(Player p) {return begin(p,2);}
    public static boolean begin(Player p,int rank) {
        if (rank<2 || p==null || !p.isAlive() || p.isRemoved() || p.isCreative() || p.isSpectator() || p.isPassenger()
                || p.getAbilities().flying || p.getAbilities().mayfly || foreignActive(p)) return false;
        FlightHandler flight=handler(p);
        var speed=p.getAttribute(PalladiumAttributes.FLIGHT_SPEED.get());
        var sprint=p.getAttribute(PalladiumAttributes.FLIGHT_SPRINT_SPEED.get());
        // Older sessions may have our single-arm cosmetic marker. Leave all foreign styles untouched.
        remove(p.getAttribute(PalladiumAttributes.HEROIC_FLIGHT_TYPE.get()));
        if (flight==null || speed==null || sprint==null) return false;
        update(speed,baseSpeed(rank)); update(sprint,sprintSpeed(rank));
        if (FlightHandler.getAvailableFlightType(p)!=FlightHandler.FlightType.NORMAL) {
            end(p);
            return false;
        }
        if (flight.getFlightType()==FlightHandler.FlightType.NONE)
            flight.setFlightType(FlightHandler.FlightType.NORMAL);
        return active(p);
    }

    public static boolean active(Player p) {
        if (p==null) return false;
        var flight=handler(p);
        var speed=p.getAttribute(PalladiumAttributes.FLIGHT_SPEED.get());
        return flight!=null && flight.getFlightType()==FlightHandler.FlightType.NORMAL && owns(speed);
    }

    /** Leave another mod's flight, including an intact but currently idle flight provider, alone. */
    public static boolean foreignActive(Player p) {
        if (p==null) return false;
        var speed=p.getAttribute(PalladiumAttributes.FLIGHT_SPEED.get());
        var sprint=p.getAttribute(PalladiumAttributes.FLIGHT_SPRINT_SPEED.get());
        var levitation=p.getAttribute(PalladiumAttributes.LEVITATION_SPEED.get());
        FlightHandler flight=handler(p);
        if (p.getAbilities().mayfly || p.getAbilities().flying || (levitation!=null && levitation.getValue()>0)
                || external(speed) || external(sprint)) return true;
        return flight!=null && flight.getFlightType()!=FlightHandler.FlightType.NONE
                && (!owns(speed) || flight.getFlightType()!=FlightHandler.FlightType.NORMAL);
    }

    public static void end(Player p) {
        if (p==null) return;
        var speed=p.getAttribute(PalladiumAttributes.FLIGHT_SPEED.get());
        boolean owned=owns(speed);
        remove(speed);
        remove(p.getAttribute(PalladiumAttributes.FLIGHT_SPRINT_SPEED.get()));
        remove(p.getAttribute(PalladiumAttributes.HEROIC_FLIGHT_TYPE.get()));
        var flight=handler(p);
        if (owned && flight!=null && flight.getFlightType()==FlightHandler.FlightType.NORMAL
                && FlightHandler.getAvailableFlightType(p)!=FlightHandler.FlightType.NORMAL)
            flight.setFlightType(FlightHandler.FlightType.NONE);
    }

    private static FlightHandler handler(Player p) {
        return p instanceof PalladiumPlayerExtension ext ? ext.palladium$getFlightHandler() : null;
    }
    private static boolean owns(AttributeInstance a) {return a!=null && a.getModifier(MARKER)!=null;}
    private static boolean external(AttributeInstance a) {
        if (a==null) return false;
        if (a.getBaseValue()>1e-5) return true;
        for (var m:a.getModifiers()) if (!MARKER.equals(m.getId()) && m.getAmount()!=0) return true;
        return false;
    }
    private static void update(AttributeInstance a,double value) {
        var previous=a.getModifier(MARKER);
        if(previous!=null&&previous.getAmount()==value&&previous.getOperation()==AttributeModifier.Operation.ADDITION)
            return;
        // Same owner UUID, never layer a new rank bonus over the existing one.
        if(previous!=null)a.removeModifier(MARKER);
        a.addTransientModifier(new AttributeModifier(MARKER,LABEL,value,AttributeModifier.Operation.ADDITION));
    }
    private static void remove(AttributeInstance a) {if (owns(a)) a.removeModifier(MARKER);}
}
