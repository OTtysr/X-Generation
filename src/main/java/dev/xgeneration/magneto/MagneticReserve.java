package dev.xgeneration.magneto;

import dev.xgeneration.XGeneration;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Persistent, server-owned magnetic reserve. An orb is a separate, transient paid shape. */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class MagneticReserve {
    private static final String KEY = "xgeneration.magneto.reserve";
    private MagneticReserve() {}

    public static int capacity(ServerPlayer p) {
        return MagnetoProgression.level(p) >= 2 ? MagneticGather.ADVANCED_CAPACITY : MagneticGather.CAPACITY;
    }

    public static int amount(ServerPlayer p) {
        return balance(p,capacity(p));
    }

    static int balance(ServerPlayer p,int cap) {
        return Mth.clamp(p.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG).getInt(KEY),0,cap);
    }

    /** Called only after an actual world debit or item arrival, never from network/presentation input. */
    static int credit(ServerPlayer p,int cap,int paid) {
        if (paid <= 0) return 0;
        int before = balance(p,cap);
        int received=Math.min(paid,cap-before);
        write(p,before+received);
        return received;
    }

    /**
     * Spend exactly the requested amount from the server-owned personal reserve, or spend nothing.
     * The caller decides when to charge for a gameplay action. A negative/oversized request cannot
     * mint points or cause a partial debit, and no ball or shield balance is read here.
     */
    public static int spend(ServerPlayer p,int requested) {
        if (p==null || requested<=0 || p.getServer()==null || !p.getServer().isSameThread()) return 0;
        int before=amount(p);
        if (before<requested) return 0;
        write(p,before-requested);
        return requested;
    }

    /** Debit only the actual trickle; unspent energy remains independent of a retained orb. */
    static int withdrawUpTo(ServerPlayer p,int cap,int limit) {
        int before = balance(p,cap);
        int result = Math.min(before,Math.max(0,limit));
        if (result > 0) write(p,before-result);
        return result;
    }

    private static void write(ServerPlayer p,int value) {
        var root = p.getPersistentData();
        var persisted = root.getCompound(Player.PERSISTED_NBT_TAG);
        if (persisted.getInt(KEY) == value) return;
        if (value == 0) persisted.remove(KEY); else persisted.putInt(KEY,value);
        root.put(Player.PERSISTED_NBT_TAG,persisted);
        MagnetoReserveSync.changed(p);
    }

    @SubscribeEvent public static void clonePlayer(PlayerEvent.Clone e) {
        if (!(e.getEntity() instanceof ServerPlayer to)) return;
        var from = e.getOriginal().getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
        // Replace rather than add: Forge may already have copied other PlayerPersisted fields.
        if (from.contains(KEY,Tag.TAG_ANY_NUMERIC))
            write(to,Mth.clamp(from.getInt(KEY),0,MagneticGather.ADVANCED_CAPACITY));
    }
}
