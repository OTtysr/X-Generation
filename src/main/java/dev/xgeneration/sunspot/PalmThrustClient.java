package dev.xgeneration.sunspot;

import com.mojang.blaze3d.platform.InputConstants;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

/** Predict the initial push immediately. A wheel event takes priority for the rest of this Alt hold. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
final class PalmThrustClient {
    private record Grant(PalmThrust thrust, int tick) {}
    private static final java.util.WeakHashMap<AbstractClientPlayer,Grant> GRANTS =
            new java.util.WeakHashMap<>();
    private static LocalPlayer owner;
    private static ClientLevel world;
    private static long rightAltStart;
    private static int predictUntil = -1;
    private static boolean consumed;
    private static PalmThrust sent = PalmThrust.OFF;

    private PalmThrustClient() {}

    private static boolean alt(Minecraft mc) {
        long window = mc.getWindow().getWindow();
        return InputConstants.isKeyDown(window, GLFW.GLFW_KEY_LEFT_ALT)
                || InputConstants.isKeyDown(window, GLFW.GLFW_KEY_RIGHT_ALT);
    }

    static void consumedAltScroll() {
        consumed = true;
        SolarFlightClient.ignorePairedAltGrControl(rightAltStart);
    }

    @SubscribeEvent public static void key(InputEvent.Key event) {
        if (event.getKey() == GLFW.GLFW_KEY_RIGHT_ALT && event.getAction() == GLFW.GLFW_PRESS)
            rightAltStart = System.nanoTime();
    }

    static void receive(int id, PalmThrust thrust) {
        var level = Minecraft.getInstance().level;
        if (level == null || !(level.getEntity(id) instanceof AbstractClientPlayer p)) return;
        if (p == owner && (!thrust.active() || thrust.hands() == sent.hands())) predictUntil = -1;
        if (thrust.active()) GRANTS.put(p, new Grant(thrust, p.tickCount));
        else GRANTS.remove(p);
    }

    static boolean hasGrants() { return sent.active() || !GRANTS.isEmpty(); }

    static PalmThrust current(AbstractClientPlayer p) {
        Grant grant = GRANTS.get(p);
        if (p instanceof LocalPlayer) {
            if (p != owner || consumed || !sent.active() || SolarFireClient.currentEnergy() <= 0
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
        if (!alt(mc)) {
            rightAltStart = 0;
            consumed = false;
            return PalmThrust.OFF;
        }
        if (mc.screen != null || mc.isPaused() || !mc.isWindowActive() || !SolarFlight.canThrust(p)
                || SolarFireClient.currentEnergy() <= 0) consumed = true;
        if (consumed) return PalmThrust.OFF;
        SolarFlightClient.ignorePairedAltGrControl(rightAltStart);
        if (SolarFireClient.absorbing(p)) return PalmThrust.OFF;
        var keys = mc.options;
        int hands = SolarFire.availableHands(p) & ~SolarFireClient.held(mc);
        if (hands == 0) return PalmThrust.OFF;
        int f = axis(keys.keyUp.isDown(), keys.keyDown.isDown());
        int s = axis(keys.keyRight.isDown(), keys.keyLeft.isDown());
        int v = axis(keys.keyJump.isDown(), keys.keyShift.isDown());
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
            consumed = alt(mc);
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
            if (!next.active()) GRANTS.remove(owner);
        }
    }
}
