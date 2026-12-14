package dev.xgeneration.feral;

import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.world.entity.player.Player;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraftforge.event.entity.living.LivingFallEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingEvent.LivingJumpEvent;

final class FeralJump {
    private static final int MAX_CHARGE = 80;
    private static final double BASE_BONUS = .35, BLOCKS_PER_SECOND = .85;
    private static final Map<Player, Charge> SERVER = new WeakHashMap<>();
    private static final Map<Player, Charge> CLIENT = new WeakHashMap<>();

    private static final Map<ServerPlayer, Flight> LANDINGS = new WeakHashMap<>();
    private static final class Flight {
        final Level level;
        double ground, origin;
        int groundedTicks;
        boolean hasGround, jumped;
        Flight(Level level){this.level=level;}
    }

    private FeralJump() {}

    static void register() {
        MinecraftForge.EVENT_BUS.addListener(FeralJump::tick);
        MinecraftForge.EVENT_BUS.addListener(FeralJump::jump);
        MinecraftForge.EVENT_BUS.addListener(FeralJump::fall);
    }

    private static Map<Player, Charge> charges(Player player) {
        return player.level().isClientSide ? CLIENT : SERVER;
    }

    private static boolean eligible(Player player) {
        return player.isAlive() && !player.isSpectator() && !player.isPassenger() && !FeralDowned.isDown(player)
            && !player.getAbilities().flying && !player.isFallFlying() && !player.onClimbable()
            && !player.isInWater() && !player.isInLava();
    }

    private static void tick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Player player = event.player;
        if (player instanceof ServerPlayer server) track(server);
        var charges = charges(player);
        if (!eligible(player) || !player.onGround() || !FeralAbility.clawsOut(player)) {
            charges.remove(player);
            return;
        }
        if (player.isShiftKeyDown()) {
            var charge = charges.computeIfAbsent(player, ignored -> new Charge());
            charge.ticks = Math.min(MAX_CHARGE, charge.ticks + 1);

        }
    }

    private static void jump(LivingJumpEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        var charge = charges(player).remove(player);
        if (!eligible(player) || !FeralImplants.hasPower(player)) return;
        var movement = player.getDeltaMovement();
        int ticks = charge != null && FeralAbility.clawsOut(player) ? charge.ticks : 0;
        player.setDeltaMovement(movement.x, launch(movement.y, ticks), movement.z);
    }

    // Movement packets can be the only sign of a player jump on the logical server.
    // Remember the last grounded Y and require an actual upward leg, so walking off a ledge stays vanilla.
    private static void track(ServerPlayer player) {
        if(!eligible(player) || !FeralImplants.hasPower(player)){
            LANDINGS.remove(player);
            return;
        }
        var flight=LANDINGS.get(player);
        if(flight==null || flight.level!=player.level()){
            flight=new Flight(player.level());
            LANDINGS.put(player,flight);
        }
        if(player.onGround()){
            flight.ground=player.getY();
            flight.hasGround=true;
            if(++flight.groundedTicks>5) flight.jumped=false;
        }else{
            if(flight.hasGround && player.getY()>flight.ground+.12 &&
                (!flight.jumped || flight.groundedTicks>0)){
                flight.origin=flight.ground;
                flight.jumped=true;
            }
            flight.groundedTicks=0;
        }
    }
    private static void fall(LivingFallEvent event) {
        if(!(event.getEntity() instanceof ServerPlayer player))return;
        var start=LANDINGS.get(player);
        if(start==null || !start.jumped || start.level!=player.level() || !FeralImplants.hasPower(player))return;
        start.jumped=false;
        float extra=(float)Math.max(0,start.origin-player.getY());
        event.setDistance(Math.min(event.getDistance(),extra));
    }
    // Solve for height instead of scaling velocity: the apex then grows linearly with charge time.
    static double launch(double normalVelocity, int ticks) {
        double target = apex(normalVelocity) + BASE_BONUS
            + BLOCKS_PER_SECOND * Math.max(0, Math.min(MAX_CHARGE, ticks)) / 20;
        double lo = normalVelocity, hi = normalVelocity + 1;
        while (apex(hi) < target) hi += 1;
        for (int i=0; i<18; i++) {
            double middle = (lo + hi) * .5;
            if (apex(middle) < target) lo = middle; else hi = middle;
        }
        return hi;
    }

    private static double apex(double velocity) {
        double height = 0;
        while (velocity > 0) {
            height += velocity;
            velocity = (velocity - .08) * .98;
        }
        return height;
    }

    private static final class Charge {
        int ticks;
    }
}
