package dev.xgeneration.shadowcat;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;

/** Ten mastery entries at most: genuinely completed traversal sites and explicit hero-XP credits. */
public final class ShadowcatProgress {
    public static final int REQUIRED = 10;
    private static final String SITES = "xgeneration.shadowcat.crossings";
    private static final String HERO_XP_CREDIT = "hero_xp_credit";

    private ShadowcatProgress() {}

    public static int count(Player player) {
        if (player.level().isClientSide) return Mth.clamp(ShadowcatNet.clientProgress(player), 0, REQUIRED);
        var persisted = player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
        return Math.min(REQUIRED, persisted.getList(SITES, Tag.TAG_COMPOUND).size());
    }

    public static int level(Player player) { return count(player) >= REQUIRED ? 2 : 1; }

    /** Cumulative hero XP represented by the authoritative traversal count. */
    public static int heroXp(ServerPlayer p) { return count(p) * 100 / REQUIRED; }

    /**
     * Apply a persistent mastery grant without fabricating completed wall locations.
     * The same native level, stamina and sync path observes the updated count.
     * Exact lowering removes granted credits first, then recent real sites if needed.
     */
    public static void setHeroXp(ServerPlayer p, int xp, boolean preserve) {
        int current = count(p);
        int target = Mth.clamp(xp, 0, 100) * REQUIRED / 100;
        if (preserve) target = Math.max(current, target);
        if (target == current) return;
        var root = p.getPersistentData();
        if (!root.contains(Player.PERSISTED_NBT_TAG, Tag.TAG_COMPOUND))
            root.put(Player.PERSISTED_NBT_TAG, new CompoundTag());
        var persisted = root.getCompound(Player.PERSISTED_NBT_TAG);
        ListTag sites = persisted.getList(SITES, Tag.TAG_COMPOUND);
        for (int i = sites.size() - 1; i >= 0 && sites.size() > target; i--) {
            if (sites.getCompound(i).getBoolean(HERO_XP_CREDIT)) sites.remove(i);
        }
        while (sites.size() > target) sites.remove(sites.size() - 1);
        while (sites.size() < target) {
            var credit = new CompoundTag();
            credit.putBoolean(HERO_XP_CREDIT, true);
            sites.add(credit);
        }
        persisted.put(SITES, sites);
    }

    public static void recordCrossing(ServerPlayer player, BlockPos wall) { recordCrossing(player, wall, wall); }

    public static void recordCrossing(ServerPlayer player, BlockPos first, BlockPos last) {
        if (first == null || last == null) return;
        var root = player.getPersistentData();
        if (!root.contains(Player.PERSISTED_NBT_TAG, Tag.TAG_COMPOUND)) root.put(Player.PERSISTED_NBT_TAG, new CompoundTag());
        var persisted = root.getCompound(Player.PERSISTED_NBT_TAG);
        ListTag sites = persisted.getList(SITES, Tag.TAG_COMPOUND);
        if (sites.size() >= REQUIRED) return;
        String dimension = player.level().dimension().location().toString();
        for (int i = 0; i < sites.size(); i++) {
            var entry = sites.getCompound(i);
            if (entry.getBoolean(HERO_XP_CREDIT) || !dimension.equals(entry.getString("world"))) continue;
            BlockPos a = BlockPos.of(entry.getLong("a")), b = BlockPos.of(entry.getLong("b"));
            if (sameSite(first, a) || sameSite(first, b) || sameSite(last, a) || sameSite(last, b)) return;
        }
        var entry = new CompoundTag();
        entry.putString("world", dimension);
        entry.putLong("a", first.asLong());
        entry.putLong("b", last.asLong());
        sites.add(entry);
        persisted.put(SITES, sites);
    }

    private static boolean sameSite(BlockPos a, BlockPos b) {
        return a.getX() == b.getX() && a.getZ() == b.getZ() && Math.abs(a.getY() - b.getY()) <= 1;
    }
}
