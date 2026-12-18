package dev.xgeneration.shadowcat;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;

/** Save at most ten completed traversal sites. Completed means clear on the far side, not merely unclipped. */
public final class ShadowcatProgress {
    public static final int REQUIRED = 10;
    private static final String SITES = "xgeneration.shadowcat.crossings";

    private ShadowcatProgress() {}

    public static int count(Player player) {
        if (player.level().isClientSide) return Mth.clamp(ShadowcatNet.clientProgress(player), 0, REQUIRED);
        var persisted = player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
        return Math.min(REQUIRED, persisted.getList(SITES, Tag.TAG_COMPOUND).size());
    }

    public static int level(Player player) { return count(player) >= REQUIRED ? 2 : 1; }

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
            if (!dimension.equals(entry.getString("world"))) continue;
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
