package dev.xgeneration.storm;

import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

/** Storm's server-owned, persistent energy pool. Only the active charge can refill it. */
final class StormEnergy {
    static final double MAX=100.0;
    private static final double CHARGE_PER_TICK=1.25;
    private static final double EPSILON=1e-7;
    private static final String ENERGY="XGenerationStormEnergy";

    private StormEnergy() {}

    /** Reserve the full cost, or leave the pool unchanged if it cannot be paid. */
    static boolean spend(ServerPlayer p,double cost) {
        if (!Storm.powered(p) || !Double.isFinite(cost) || cost<0 || cost>MAX) return false;
        if (cost==0) return true;
        double energy=stored(p);
        if (energy+EPSILON<cost) return false;
        set(p,Math.max(0.0,energy-cost));
        return true;
    }

    /** One recharge tick, called only by the server while the charge action is active. */
    static boolean recharge(ServerPlayer p) {
        if (!Storm.powered(p)) return false;
        double previous=stored(p);
        if (previous>=MAX) return false;
        set(p,Math.min(MAX,previous+CHARGE_PER_TICK));
        return true;
    }

    static double available(ServerPlayer p) {
        return Storm.powered(p) ? stored(p) : 0.0;
    }

    static int percentage(ServerPlayer p) {
        double energy=available(p);
        return energy<=0.0 ? 0 : Math.max(1,(int)Math.floor(energy+EPSILON));
    }

    /** Explicit fresh-pool reset for test setup; normal player transitions keep the balance. */
    static void clear(ServerPlayer p) {
        p.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG).remove(ENERGY);
    }

    private static double stored(ServerPlayer p) {
        var data=p.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
        // Existing players have no saved balance until the first successful spend.
        if (!data.contains(ENERGY,Tag.TAG_ANY_NUMERIC)) return MAX;
        double energy=data.getDouble(ENERGY);
        if (!Double.isFinite(energy) || energy<EPSILON) return 0.0;
        return energy>=MAX-EPSILON ? MAX : energy;
    }

    private static void set(ServerPlayer p,double energy) {
        if (energy>=MAX-EPSILON) {
            clear(p);
            return;
        }
        var root=p.getPersistentData();
        var persisted=root.getCompound(Player.PERSISTED_NBT_TAG);
        persisted.putDouble(ENERGY,energy<EPSILON ? 0.0 : energy);
        root.put(Player.PERSISTED_NBT_TAG,persisted);
    }
}
