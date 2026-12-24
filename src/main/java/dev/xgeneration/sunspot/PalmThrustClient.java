package dev.xgeneration.sunspot;

import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** A manual aim adjustment takes priority until sneak is released. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
final class PalmThrustClient {
    private record Grant(PalmThrust thrust, int tick) {}
    private static final java.util.Map<AbstractClientPlayer,Grant> GRANTS =
            SunspotLifeState.newMap();
    private static LocalPlayer owner;
    private static ClientLevel world;
    private static final int HOLD_TICKS = 5;
    private static int heldTicks;
    private static boolean aiming;
    private static int predictUntil = -1;
    private static boolean consumed;
    private static PalmThrust sent = PalmThrust.OFF;

    private PalmThrustClient() {}

    static void consumedSneakScroll() {
        aiming = true;
    }

    static boolean adjustingAim() { return aiming; }

    static void receive(int id, PalmThrust thrust) {
        var level = Minecraft.getInstance().level;
        if (level == null || !(level.getEntity(id) instanceof AbstractClientPlayer p)) return;
        if (p == owner && (!thrust.active() || thrust.hands() == sent.hands())) predictUntil = -1;
        if (thrust.active()) GRANTS.put(p, new Grant(thrust, p.tickCount));
        else GRANTS.remove(p);
        if (thrust.active()) SolarFireClient.startJetSound(p);
    }

    static boolean hasGrants() { return sent.active() || !GRANTS.isEmpty(); }

    static PalmThrust current(AbstractClientPlayer p) {
        Grant grant = GRANTS.get(p);
        if (p instanceof LocalPlayer) {
            if (p != owner || consumed || aiming || !sent.active() || SolarFireClient.currentEnergy() <= 0
                    || !SolarFlight.canThrust(p) || p.containerMenu != p.inventoryMenu) return PalmThrust.OFF;
            int hands = SolarFire.availableHands(p) & sent.hands() & ~SolarFireClient.held(Minecraft.getInstance());
            if (p.tickCount <= predictUntil) return sent.withHands(hands);
            if (grant == null || p.tickCount - grant.tick > 8) return PalmThrust.OFF;
            return sent.withHands(hands & grant.thrust.hands());
        }
        if (grant == null || p.tickCount - grant.tick > 8 || !SolarFlight.canThrust(p)) return PalmThrust.OFF;
        return grant.thrust.withHands(SolarFire.availableHands(p) & grant.thrust.hands());
    }

    private static int axis(boolean positive, boolean negative) {
        return (positive ? 1 : 0) - (negative ? 1 : 0);
    }

    private static PalmThrust sample(Minecraft mc, LocalPlayer p) {
        if (!mc.options.keyShift.isDown()) {
            heldTicks = 0;
            aiming = false;
            consumed = false;
            return PalmThrust.OFF;
        }
        if (mc.screen != null || mc.isPaused() || !mc.isWindowActive() || !SolarFlight.canThrust(p)
                || SolarFireClient.currentEnergy() <= 0) consumed = true;
        if (consumed || aiming || ++heldTicks < HOLD_TICKS) return PalmThrust.OFF;
        if (SolarFireClient.absorbing(p)) return PalmThrust.OFF;
        var keys = mc.options;
        int hands = SolarFire.availableHands(p) & ~SolarFireClient.held(mc);
        if (hands == 0) return PalmThrust.OFF;
        int f = axis(keys.keyUp.isDown(), keys.keyDown.isDown());
        int s = axis(keys.keyRight.isDown(), keys.keyLeft.isDown());
        int v = keys.keyJump.isDown() ? 1 : 0;
        if (f == 0 && s == 0 && v == 0) v = 1;
        if (s != 0 && f == 0 && v == 0 && hands == SolarFire.BOTH)
            hands = s > 0 ? SolarFire.LEFT : SolarFire.RIGHT;
        return new PalmThrust(hands, f, s, v, SolarFireClient.focusByte());
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.START) return;
        var mc = Minecraft.getInstance();
        if (owner != mc.player || world != mc.level) {
            owner = mc.player;
            world = mc.level;
            GRANTS.clear();
            predictUntil = -1;
            heldTicks = 0;
            aiming = false;
            consumed = mc.options.keyShift.isDown();
            sent = PalmThrust.OFF;
        }
        if (owner == null || mc.getConnection() == null) return;
        PalmThrust next = sample(mc, owner);
        if (!next.equals(sent) || (next.active() && owner.tickCount % 3 == 0)) {
            if (!next.active()) predictUntil = -1;
            else if (!sent.active() || (next.hands() != sent.hands() && GRANTS.containsKey(owner)))
                predictUntil = owner.tickCount + 5;
            SolarFire.sendThrust(next);
            sent = next;
            if (next.active()) SolarFireClient.startJetSound(owner);
            if (!next.active()) GRANTS.remove(owner);
        }
    }
}
