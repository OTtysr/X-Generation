package dev.xgeneration.feral;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

/** Owner-only HUD feedback. The damage/combo counter remains in the attack handler. */
public final class FangClawRecovery {
    private static final Set<ServerPlayer> WAITING = Collections.newSetFromMap(new WeakHashMap<>());
    // Only accessed on the client game thread. A newly created player starts hidden.
    private static WeakReference<Player> localOwner = new WeakReference<>(null);

    private FangClawRecovery() {}

    public static void update(Player player, boolean waiting) {
        if (player instanceof ServerPlayer server) {
            if (waiting ? WAITING.add(server) : WAITING.remove(server))
                FeralClawVfx.syncRecovery(server, waiting);
        } else if (!waiting && player.level().isClientSide && localOwner.get() == player) {
            localOwner.clear(); // A fully charged local attack starts the next series immediately.
        }
    }

    static void tick(ServerPlayer player) {
        if (WAITING.contains(player) && (!FangCombat.canSlash(player) || player.getAttackStrengthScale(.5f) >= 1f))
            update(player, false);
    }

    static void receive(Player player, boolean waiting) {
        if (waiting) localOwner = new WeakReference<>(player);
        else localOwner.clear();
    }

    public static boolean waitingForFifth(Player player) { return localOwner.get() == player; }

    public static boolean shouldHide(boolean canSlash, boolean waitingForFifth, float vanillaCharge) {
        return canSlash && (!waitingForFifth || vanillaCharge >= 1f);
    }
}
