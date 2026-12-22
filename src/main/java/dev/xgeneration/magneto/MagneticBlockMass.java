package dev.xgeneration.magneto;

import dev.xgeneration.XGeneration;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.GameMasterBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.level.PistonEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;

/** A sparse, dimensional ledger. Unchanged blocks have no saved record or client mirror. */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class MagneticBlockMass {
    private static final String DATA = "xgeneration_magneto_block_mass";
    private static final String NATURAL_DATA = "xgeneration_magneto_natural_mass";
    private static final int NATURAL_REGEN_DELAY = 100, NATURAL_REGEN_STEP = 30, NATURAL_HEALS_PER_TICK = 64;
    private static final int NATURAL_LEVEL_LIMIT = 8192, NATURAL_CHUNK_LIMIT = 192;
    private static final Reserve INELIGIBLE = new Reserve(0,0,0);
    private static final ThreadLocal<Boolean> CHECKING_PERMISSION = ThreadLocal.withInitial(() -> false);

    public record Reserve(int remaining,int capacity,float hardness) {}
    private record Entry(ResourceLocation block,int left,int capacity) {}

    private static final class Ledger extends SavedData {
        final Map<Long,Entry> active = new HashMap<>();
        final Map<Long,Set<Long>> chunks = new HashMap<>();
        final Map<Long,Entry> currentBreaks = new HashMap<>();
        long breakTick = Long.MIN_VALUE;

        static Ledger load(CompoundTag source) {
            Ledger data = new Ledger();
            for (Tag raw : source.getList("blocks",Tag.TAG_COMPOUND)) {
                if (!(raw instanceof CompoundTag tag) || !tag.contains("pos",Tag.TAG_LONG)) continue;
                var block = ResourceLocation.tryParse(tag.getString("block"));
                int left = tag.getInt("left"), size = tag.getInt("capacity");
                if (block != null && left >= 1 && left < size) data.put(BlockPos.of(tag.getLong("pos")),new Entry(block,left,size));
            }
            return data;
        }

        @Override public CompoundTag save(CompoundTag result) {
            var list = new ListTag();
            for (var pair : active.entrySet()) {
                var entry = pair.getValue();
                var tag = new CompoundTag();
                tag.putLong("pos",pair.getKey());
                tag.putString("block",entry.block().toString());
                tag.putInt("left",entry.left());
                tag.putInt("capacity",entry.capacity());
                list.add(tag);
            }
            result.put("blocks",list);
            return result;
        }

        void put(BlockPos pos,Entry entry) {
            long key = pos.asLong();
            active.put(key,entry);
            chunks.computeIfAbsent(new ChunkPos(pos).toLong(),ignored -> new HashSet<>()).add(key);
        }

        Entry remove(BlockPos pos) {
            long key = pos.asLong(), chunk=new ChunkPos(pos).toLong();
            Entry entry = active.remove(key);
            var keys = chunks.get(chunk);
            if (keys != null && keys.remove(key) && keys.isEmpty()) chunks.remove(chunk);
            return entry;
        }

        void forgetBreak(BlockPos pos) { currentBreaks.remove(pos.asLong()); }

        void rememberBreak(BlockPos pos, Entry entry, long now) {
            if (breakTick != now) {
                currentBreaks.clear();
                breakTick = now;
            }
            currentBreaks.put(pos.asLong(),entry);
        }
    }

    private record NaturalEntry(ResourceLocation block, int left, int capacity, long healAt) {}
    private record NaturalDue(long pos, long at) {}
    private static final class NaturalLedger extends SavedData {
        final Map<Long,NaturalEntry> active = new HashMap<>();
        final Map<Long,Set<Long>> byChunk = new HashMap<>();
        final TreeSet<NaturalDue> due = new TreeSet<>(Comparator.comparingLong(NaturalDue::at).thenComparingLong(NaturalDue::pos));

        static NaturalLedger load(CompoundTag source) {
            var data = new NaturalLedger();
            for (Tag raw : source.getList("traces",Tag.TAG_COMPOUND)) {
                if (data.active.size() >= NATURAL_LEVEL_LIMIT) break;
                if (!(raw instanceof CompoundTag tag) || !tag.contains("pos",Tag.TAG_LONG)) continue;
                var pos = BlockPos.of(tag.getLong("pos"));
                var id = ResourceLocation.tryParse(tag.getString("block"));
                int left = tag.getInt("left"), cap = tag.getInt("capacity");
                long healAt = tag.getLong("heal");
                if (id != null && cap >= 2 && cap <= 6 && left >= 1 && left < cap && healAt >= 0 && data.canTrack(pos)) {
                    data.put(pos,new NaturalEntry(id,left,cap,healAt));
                }
            }
            return data;
        }

        @Override public CompoundTag save(CompoundTag result) {
            var list = new ListTag();
            for (var entry : active.entrySet()) {
                var value = entry.getValue();
                var tag = new CompoundTag();
                tag.putLong("pos",entry.getKey());
                tag.putString("block",value.block().toString());
                tag.putInt("left",value.left());
                tag.putInt("capacity",value.capacity());
                tag.putLong("heal",value.healAt());
                list.add(tag);
            }
            result.put("traces",list);
            return result;
        }

        boolean canTrack(BlockPos pos) {
            if (active.containsKey(pos.asLong())) return true;
            var members = byChunk.get(ChunkPos.asLong(pos));
            return active.size() < NATURAL_LEVEL_LIMIT && (members == null || members.size() < NATURAL_CHUNK_LIMIT);
        }

        void put(BlockPos pos,NaturalEntry entry) {
            long key = pos.asLong();
            var previous = active.put(key,entry);
            if (previous != null) due.remove(new NaturalDue(key,previous.healAt()));
            else byChunk.computeIfAbsent(ChunkPos.asLong(pos),ignored -> new HashSet<>()).add(key);
            due.add(new NaturalDue(key,entry.healAt()));
        }

        NaturalEntry remove(BlockPos pos) {
            long key = pos.asLong();
            var entry = active.remove(key);
            if (entry == null) return null;
            due.remove(new NaturalDue(key,entry.healAt()));
            long chunk = ChunkPos.asLong(pos);
            var members = byChunk.get(chunk);
            if (members != null && members.remove(key) && members.isEmpty()) byChunk.remove(chunk);
            return entry;
        }
    }

    private MagneticBlockMass() {}

    private static Ledger ledger(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(Ledger::load,Ledger::new,DATA);
    }

    private static ResourceLocation key(BlockState state) { return ForgeRegistries.BLOCKS.getKey(state.getBlock()); }

    private static boolean matches(Entry entry, BlockState state) {
        return entry != null && entry.block().equals(key(state));
    }

    private static int capacity(BlockState state,float nativeHardness) {
        float form = MagnetoMetal.blockFormWeight(state);
        return nativeHardness>0 && Float.isFinite(nativeHardness) && form>0 && Float.isFinite(form)
            ? Math.max(1,Math.round(nativeHardness*60f*form)) : 0;
    }

    private static float effective(float nativeHardness,int left,int max) {
        if (max <= 1 || left >= max) return nativeHardness;
        float endpoint = nativeHardness >= 1 ? 1 : nativeHardness*.2f;
        return endpoint + (nativeHardness-endpoint)*((left-1f)/(max-1f));
    }

    private static float speedFactor(ServerLevel level,BlockPos pos,BlockState state,Entry entry) {
        float original=state.getDestroySpeed(level,pos);
        float now=effective(original,entry.left(),entry.capacity());
        return original > 0 && now > 0 && Float.isFinite(original) ? original/now : 1;
    }

    public static Reserve peek(ServerLevel level,BlockPos pos) {
        if (!level.hasChunkAt(pos) || !level.getWorldBorder().isWithinBounds(pos)) return INELIGIBLE;
        BlockState state = level.getBlockState(pos);
        if (state.hasBlockEntity() || !MagnetoMetal.isMetal(state,level.getBlockEntity(pos))) return INELIGIBLE;
        float hardness=state.getDestroySpeed(level,pos);
        int nativeCapacity=capacity(state,hardness);
        if (nativeCapacity==0) return INELIGIBLE;
        Entry entry=ledger(level).active.get(pos.asLong());
        if (!matches(entry,state)) return new Reserve(nativeCapacity,nativeCapacity,hardness);
        return new Reserve(entry.left(),entry.capacity(),effective(hardness,entry.left(),entry.capacity()));
    }

    /** Verify a relocation can retain the exact partial reserve before changing the destination. */
    static boolean canReattach(ServerLevel level, BlockPos pos, boolean natural, int left, int capacity) {
        return left > 0 && left <= capacity && (!natural || left == capacity || naturalLedger(level).canTrack(pos));
    }

    /** Restore the source's own reserve, never a new block's full reserve or an item drop. */
    static void reattach(ServerLevel level, BlockPos pos, BlockState state, boolean natural, int left, int capacity) {
        if (level.getBlockState(pos) != state || !canReattach(level,pos,natural,left,capacity))
            throw new IllegalStateException("Magnetic escrow reserve changed during placement");
        ledger(level).forgetBreak(pos);
        if (left == capacity) return;
        if (natural) {
            var data = naturalLedger(level);
            data.put(pos,new NaturalEntry(key(state),left,capacity,level.getGameTime()+NATURAL_REGEN_DELAY));
            data.setDirty();
            MagneticMassSync.changeNatural(level,pos,state,naturalRatio(left,capacity));
        } else {
            var data = ledger(level);
            var entry = new Entry(key(state),left,capacity);
            data.put(pos,entry);
            data.setDirty();
            MagneticMassSync.change(level,pos,state,speedFactor(level,pos,state,entry));
        }
    }

    /** Returns units actually removed. Native world spawn protection and Forge block claim hooks must allow it. */
    public static int drain(ServerPlayer player,BlockPos pos,int requested) {
        if (requested<=0 || !player.isAlive() || player.isSpectator() || !player.mayBuild()
                || CHECKING_PERMISSION.get()) return 0;
        ServerLevel level=player.serverLevel();
        if (!level.hasChunkAt(pos) || !level.getWorldBorder().isWithinBounds(pos) || !level.mayInteract(player,pos)
                || player.blockActionRestricted(level,pos,player.gameMode.getGameModeForPlayer())) return 0;
        BlockState state=level.getBlockState(pos);
        if (state.getBlock() instanceof GameMasterBlock && !player.canUseGameMasterBlocks()) return 0;
        Reserve before=peek(level,pos);
        int taken=Math.min(requested,Math.max(0,before.remaining()-1));
        if (taken==0 || key(state)==null) return 0;
        // This permission probe posts the standard event, without simulating a dig, sending packets,
        // changing a block, granting XP, or consuming tool durability. Claim mods can veto normally.
        CHECKING_PERMISSION.set(true);
        try {
            var permission = new BlockEvent.BreakEvent(level,pos,state,player);
            permission.setExpToDrop(0);
            if (MinecraftForge.EVENT_BUS.post(permission)) return 0;
        } finally {
            CHECKING_PERMISSION.remove();
        }
        if (state != level.getBlockState(pos)) return 0;
        Ledger data=ledger(level);
        Entry entry=new Entry(key(state),before.remaining()-taken,before.capacity());
        data.put(pos,entry);
        data.setDirty();
        MagneticMassSync.change(level,pos,state,speedFactor(level,pos,state,entry));
        return taken;
    }

    private static NaturalLedger naturalLedger(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(NaturalLedger::load,NaturalLedger::new,NATURAL_DATA);
    }

    private static int naturalCapacity(BlockState state) {
        if (state.isAir() || state.hasBlockEntity() || MagnetoMetal.isMetal(state)) return 0;
        return Math.max(0,Math.min(6,MagnetoNaturalMass.capacity(state)));
    }

    private static boolean matchesNatural(NaturalEntry entry,BlockState state) {
        return entry != null && entry.block().equals(key(state)) && naturalCapacity(state) == entry.capacity();
    }

    private static int recovered(NaturalEntry entry,long now) {
        if (now < entry.healAt()) return entry.left();
        long add = 1 + (now-entry.healAt())/NATURAL_REGEN_STEP;
        return entry.left() + (int)Math.min(entry.capacity()-entry.left(),add);
    }

    private static float naturalRatio(int left,int capacity) {
        return capacity <= 1 ? 0 : (capacity-left)/(capacity-1f);
    }

    /** A transient trace pool, entirely separate from metal hardness, loot and saved mining records. */
    public static Reserve peekNatural(ServerLevel level,BlockPos pos) {
        if (!level.hasChunkAt(pos) || !level.getWorldBorder().isWithinBounds(pos)) return INELIGIBLE;
        var state = level.getBlockState(pos);
        int cap = naturalCapacity(state);
        float hardness = state.getDestroySpeed(level,pos);
        if (cap < 2 || !(hardness > 0) || !Float.isFinite(hardness) || level.getBlockEntity(pos) != null)
            return INELIGIBLE;
        var entry = naturalLedger(level).active.get(pos.asLong());
        int left = matchesNatural(entry,state) ? recovered(entry,level.getGameTime()) : cap;
        return new Reserve(left,cap,hardness);
    }

    /** Pull a single temporary trace point, preserving the block and its native mine/loot behavior. */
    public static int drainNatural(ServerPlayer player,BlockPos pos) {
        ServerLevel level = player.serverLevel();
        if (!player.isAlive() || player.isSpectator() || !player.mayBuild() || CHECKING_PERMISSION.get()
                || !level.hasChunkAt(pos) || !level.getWorldBorder().isWithinBounds(pos)
                || !level.mayInteract(player,pos)
                || player.blockActionRestricted(level,pos,player.gameMode.getGameModeForPlayer())) return 0;
        var state = level.getBlockState(pos);
        if (state.getBlock() instanceof GameMasterBlock && !player.canUseGameMasterBlocks()) return 0;
        var before = peekNatural(level,pos);
        if (before.remaining() <= 1 || key(state) == null) return 0;
        var data = naturalLedger(level);
        if (!data.canTrack(pos)) return 0;
        CHECKING_PERMISSION.set(true);
        try {
            var permission = new BlockEvent.BreakEvent(level,pos,state,player);
            permission.setExpToDrop(0);
            if (MinecraftForge.EVENT_BUS.post(permission)) return 0;
        } finally {
            CHECKING_PERMISSION.remove();
        }
        if (!level.hasChunkAt(pos) || player.serverLevel() != level || !player.isAlive()
                || state != level.getBlockState(pos) || !data.canTrack(pos)) return 0;
        int left = before.remaining()-1;
        data.put(pos,new NaturalEntry(key(state),left,before.capacity(),level.getGameTime()+NATURAL_REGEN_DELAY));
        data.setDirty();
        MagneticMassSync.changeNatural(level,pos,state,naturalRatio(left,before.capacity()));
        return 1;
    }

    public static float naturalDepletion(ServerLevel level,BlockPos pos,BlockState state) {
        var entry = naturalLedger(level).active.get(pos.asLong());
        return matchesNatural(entry,state) ? naturalRatio(recovered(entry,level.getGameTime()),entry.capacity()) : 0;
    }

    public static void forEachNaturalChanged(ServerLevel level,ChunkPos chunk,BiConsumer<BlockPos,Float> sink) {
        var members = naturalLedger(level).byChunk.get(chunk.toLong());
        if (members == null) return;
        for (long packed : List.copyOf(members)) {
            var pos = BlockPos.of(packed);
            if (!level.hasChunkAt(pos)) continue;
            float depletion = naturalDepletion(level,pos,level.getBlockState(pos));
            if (depletion > 0) sink.accept(pos,depletion);
        }
    }

    /** Due entries only; unloaded blocks recover in the ledger without forcing chunks or rendering packets. */
    @SubscribeEvent public static void recoverNatural(TickEvent.LevelTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.level instanceof ServerLevel level)) return;
        var data = naturalLedger(level);
        long now = level.getGameTime();
        for (int n=0; n<NATURAL_HEALS_PER_TICK && !data.due.isEmpty() && data.due.first().at()<=now; n++) {
            var next = data.due.pollFirst();
            var entry = data.active.get(next.pos());
            if (entry == null || entry.healAt() != next.at()) continue;
            var pos = BlockPos.of(next.pos());
            var state = level.hasChunkAt(pos) ? level.getBlockState(pos) : null;
            int restored = recovered(entry,now);
            boolean clear = restored >= entry.capacity() || state != null && !matchesNatural(entry,state);
            if (clear) data.remove(pos);
            else data.put(pos,new NaturalEntry(entry.block(),restored,entry.capacity(),
                entry.healAt()+(restored-entry.left())*(long)NATURAL_REGEN_STEP));
            data.setDirty();
            if (state != null) MagneticMassSync.changeNatural(level,pos,state,
                clear ? 0 : naturalRatio(restored,entry.capacity()));
        }
    }

    /** Persisted material loss for client feedback; survives tag/weight tweaks without inventing new damage. */
    public static float depletion(ServerLevel level,BlockPos pos,BlockState state) {
        Entry entry=ledger(level).active.get(pos.asLong());
        if (!matches(entry,state) || entry.capacity()<=1) return 0;
        return (entry.capacity()-entry.left())/(entry.capacity()-1f);
    }

    public static void forEachChanged(ServerLevel level,ChunkPos chunk,BiConsumer<BlockPos,Float> sink) {
        Ledger data=ledger(level);
        Set<Long> keys=data.chunks.get(chunk.toLong());
        if (keys==null) return;
        for (long key : keys) {
            BlockPos pos=BlockPos.of(key);
            BlockState current=level.getBlockState(pos);
            Entry entry=data.active.get(key);
            if (matches(entry,current)) sink.accept(pos,speedFactor(level,pos,current,entry));
        }
    }

    /** Called only after the native loaded chunk actually changed the block at the position. */
    public static void blockChanged(ServerLevel level, BlockPos pos, BlockState old, BlockState current) {
        if (old.getBlock()==current.getBlock()) return;
        NaturalLedger traces = naturalLedger(level);
        if (traces.remove(pos) != null) {
            traces.setDirty();
            MagneticMassSync.changeNatural(level,pos,old,0);
        }
        Ledger data=ledger(level);
        data.forgetBreak(pos);
        Entry entry=data.remove(pos);
        if (entry==null) return;
        data.setDirty();
        // ServerPlayerGameMode removes the block before invoking Block.playerDestroy/getDrops.
        // Keep the source record for that vanilla synchronous loot lookup, not any later placement.
        if (matches(entry,old) && (current.isAir()
                || (!current.getFluidState().isEmpty() && current.getFluidState().createLegacyBlock()==current)))
            data.rememberBreak(pos,entry,level.getGameTime());
        MagneticMassSync.change(level,pos,old,1);
    }

    /** Null = untouched; non-null overrides the entire result, after native loot/Forge global modifiers. */
    public static List<ItemStack> replacementDrops(BlockState source, LootParams.Builder params) {
        Vec3 origin=params.getOptionalParameter(LootContextParams.ORIGIN);
        if (origin==null) return null;
        ServerLevel world=params.getLevel();
        BlockPos pos=BlockPos.containing(origin);
        Ledger data=ledger(world);
        Entry entry=data.active.get(pos.asLong());
        if (!matches(entry,source) && data.breakTick==world.getGameTime()) entry=data.currentBreaks.get(pos.asLong());
        if (!matches(entry,source)) return null;
        return entry.left()<=1 ? List.of() : List.of(new ItemStack(MagnetoMetal.SCRAP_ITEM.get()));
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void mineFaster(PlayerEvent.BreakSpeed event) {
        if (!(event.getEntity().level() instanceof ServerLevel level)) return;
        event.getPosition().ifPresent(pos -> {
            Entry entry=ledger(level).active.get(pos.asLong());
            if (matches(entry,event.getState()))
                event.setNewSpeed(event.getNewSpeed()*speedFactor(level,pos,event.getState(),entry));
        });
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void suppressOreXp(BlockEvent.BreakEvent event) {
        if (CHECKING_PERMISSION.get() || !(event.getLevel() instanceof ServerLevel level)) return;
        if (matches(ledger(level).active.get(event.getPos().asLong()),event.getState())) event.setExpToDrop(0);
    }

    @SubscribeEvent(priority=EventPriority.HIGH)
    public static void preventPistonLaundering(PistonEvent.Pre event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        Ledger data=ledger(level);
        if (data.active.isEmpty()) return;
        var structure=event.getStructureHelper();
        if (structure==null || !structure.resolve()) return;
        for (var pos : structure.getToPush()) {
            if (matches(data.active.get(pos.asLong()),level.getBlockState(pos))) { event.setCanceled(true); return; }
        }
        for (var pos : structure.getToDestroy()) {
            if (matches(data.active.get(pos.asLong()),level.getBlockState(pos))) { event.setCanceled(true); return; }
        }
    }
}
