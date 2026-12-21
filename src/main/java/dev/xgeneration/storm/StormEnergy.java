package dev.xgeneration.storm;

import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

/** Storm's server-owned, persistent energy pool. Cloud overflow is accounted for separately. */
final class StormEnergy {
    static final double MAX=100.0; // Base capacity and maximum nominal skill cost.
    private static final double MASTERY_CAPACITY=150.0;
    private static final double REST_RECOVERY=1.25, LV3_REST_RECOVERY=2.0, LV3_COMBAT_RECOVERY=.5;
    private static final double MASTERY_COST_FACTOR=.85;
    private static final double EPSILON=1e-7;
    private static final String ENERGY="XGenerationStormEnergy";

    private StormEnergy() {}

    static double capacity(Player p) {
        return StormProgression.isLevelThree(p) ? MASTERY_CAPACITY : MAX;
    }

    /** Quote a nominal skill cost without mutating the pool or rounding for the HUD. */
    static double quote(ServerPlayer p,double baseCost) {
        if (!validCost(baseCost,MAX)) return Double.NaN;
        return baseCost*(StormProgression.isLevelTwo(p) ? MASTERY_COST_FACTOR : 1.0);
    }

    static boolean canSpend(ServerPlayer p,double baseCost) {
        if (!Storm.powered(p)) return false;
        double cost=quote(p,baseCost);
        return cost>=0.0 && stored(p,capacity(p))+EPSILON>=cost;
    }

    /** Reserve the quoted skill cost, or leave the pool unchanged if it cannot be paid. */
    static boolean spend(ServerPlayer p,double baseCost) {
        return !Double.isNaN(debit(p,quote(p,baseCost)));
    }

    /** Balance operations take an actual amount, never a nominal skill cost. */
    static boolean spendExact(ServerPlayer p,double amount) {
        return !Double.isNaN(debit(p,amount));
    }

    /** Reserve an impact-only cost; a rejected hit returns only what this reservation removed. */
    static boolean spendOnAcceptedHit(ServerPlayer p,double baseCost,java.util.function.BooleanSupplier impact) {
        double paid=debit(p,quote(p,baseCost));
        if (Double.isNaN(paid)) return false;
        boolean accepted=false;
        try {
            accepted=impact.getAsBoolean();
            return accepted;
        } finally {
            // Preserve other synchronous Forge energy changes and any mastery gained during the hit.
            if (!accepted && paid>0.0) {
                double cap=capacity(p);
                set(p,stored(p,cap)+paid,cap);
            }
        }
    }

    private static boolean validCost(double cost,double cap) {
        return Double.isFinite(cost) && cost>=0.0 && cost<=cap;
    }

    /** NaN means refused; otherwise return the exact amount removed from the pool. */
    private static double debit(ServerPlayer p,double cost) {
        if (!Storm.powered(p)) return Double.NaN;
        double cap=capacity(p);
        if (!validCost(cost,cap)) return Double.NaN;
        if (cost==0.0) return 0.0;
        double before=stored(p,cap);
        if (before+EPSILON<cost) return Double.NaN;
        return before-set(p,before-cost,cap);
    }

    /** Five-tick passive pulse: no cloud reserves, overflow or activation feedback. */
    static void tickPassive(ServerPlayer p,boolean combat,boolean absorbing) {
        if (p.tickCount%5!=0 || absorbing) return;
        if (StormProgression.isLevelThree(p)) {
            receive(p,combat ? LV3_COMBAT_RECOVERY : LV3_REST_RECOVERY);
        } else if (!combat) {
            recharge(p);
        }
    }

    static boolean recharge(ServerPlayer p) {
        return receive(p,REST_RECOVERY)>0.0;
    }

    /** Adds only the amount that fits in the persistent pool and returns the actual accepted charge. */
    static double receive(ServerPlayer p,double offered) {
        if (!Storm.powered(p) || !Double.isFinite(offered) || offered<=EPSILON) return 0;
        double cap=capacity(p);
        double previous=stored(p,cap);
        double next=Math.min(cap,previous+offered);
        if (next<=previous+EPSILON) return 0;
        return set(p,next,cap)-previous;
    }

    static boolean fill(ServerPlayer p) {
        if (!Storm.powered(p)) return false;
        double cap=capacity(p);
        if (stored(p,cap)>=cap) return false;
        set(p,cap,cap);
        return true;
    }

    static double available(ServerPlayer p) {
        return Storm.powered(p) ? stored(p,capacity(p)) : 0.0;
    }

    /** Absolute points for the owner HUD; its maximum is synchronized separately. */
    static int points(ServerPlayer p) {
        return visibleWhole(available(p));
    }

    static int percentage(ServerPlayer p) {
        return visibleWhole(100.0*available(p)/capacity(p));
    }

    private static int visibleWhole(double value) {
        return value<=0.0 ? 0 : Math.max(1,(int)Math.floor(value+EPSILON));
    }

    /** Explicit new-player balance for test setup; normal player transitions keep the balance. */
    static void clear(ServerPlayer p) {
        p.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG).remove(ENERGY);
    }

    private static double stored(ServerPlayer p,double cap) {
        var data=p.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
        // An absent legacy balance means exactly 100, never the new Lv3 capacity.
        if (!data.contains(ENERGY,Tag.TAG_ANY_NUMERIC)) return MAX;
        double energy=data.getDouble(ENERGY);
        if (!Double.isFinite(energy) || energy<EPSILON) return 0.0;
        return Math.min(cap,energy);
    }

    private static double set(ServerPlayer p,double amount,double cap) {
        double energy=amount<EPSILON ? 0.0 : Math.min(cap,amount);
        var root=p.getPersistentData();
        var persisted=root.getCompound(Player.PERSISTED_NBT_TAG);
        // Always record actual points, even a full pool. Promotion does not rebase them.
        persisted.putDouble(ENERGY,energy);
        root.put(Player.PERSISTED_NBT_TAG,persisted);
        return energy;
    }
}
