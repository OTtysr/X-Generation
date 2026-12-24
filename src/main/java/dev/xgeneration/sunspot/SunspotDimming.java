package dev.xgeneration.sunspot;

import dev.xgeneration.XGeneration;
import java.util.Collection;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.CandleBlock;
import net.minecraft.world.level.block.CandleCakeBlock;
import net.minecraft.world.level.block.CarvedPumpkinBlock;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.WallTorchBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Universal linear light-dimming engine for Sunspot's Blackout (吸光暗域).
 * Supports BOTH vanilla and arbitrary modded light-emitting blocks by smoothly
 * stepping each block's emitted light down from originalLight -> 0 via BlockLightEngine.
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class SunspotDimming {
    private SunspotDimming() {}

    private static final class Entry {
        final BlockPos pos;
        final int originalLight;
        final int durationTicks;
        int currentLight;
        int elapsedTicks;
        long lastTouchedTick;
        boolean finalized;

        Entry(BlockPos pos, int originalLight, int durationTicks, long now) {
            this.pos = pos.immutable();
            this.originalLight = originalLight;
            this.currentLight = originalLight;
            this.durationTicks = Math.max(8, durationTicks);
            this.lastTouchedTick = now - 1; // allow the first actual drain this tick
        }
    }

    /** Client-side smooth dimming state so the block itself fades linearly at full framerate. */
    static final class ClientDim {
        final BlockPos pos;
        int light;
        int originalLight;
        int durationTicks;
        int elapsedTicks;
        float lastPacketTime;
        boolean awaitingSwap;
        float swapStartTime;
        float swapConfirmedTime = -1f;

        ClientDim(BlockPos pos, int light, int originalLight, int durationTicks, int elapsedTicks, float nowTime) {
            this.pos = pos.immutable();
            this.light = light;
            this.originalLight = Math.max(1, originalLight);
            this.durationTicks = Math.max(1, durationTicks);
            this.elapsedTicks = Math.max(0, elapsedTicks);
            this.lastPacketTime = nowTime;
        }
    }

    // Separate server/client maps eliminate singleplayer race conditions when swapping vanilla lights.
    private static final Map<ResourceKey<Level>, Map<Long, Integer>> SERVER_LEVELS = new ConcurrentHashMap<>();
    private static final Map<ResourceKey<Level>, Map<Long, Integer>> CLIENT_LEVELS = new ConcurrentHashMap<>();
    private static final Map<ResourceKey<Level>, Map<Long, Entry>> SERVER_ENTRIES = new ConcurrentHashMap<>();
    private static final Map<Long, ClientDim> CLIENT_DIMS = new ConcurrentHashMap<>();

    /** Called by SunspotLightDimMixin on BlockLightEngine.getEmission. */
    public static int apply(Level level, long packedPos, int baseEmission) {
        Map<ResourceKey<Level>, Map<Long, Integer>> table = level.isClientSide ? CLIENT_LEVELS : SERVER_LEVELS;
        Map<Long, Integer> dimMap = table.get(level.dimension());
        if (dimMap == null || dimMap.isEmpty()) return baseEmission;
        Integer override = dimMap.get(packedPos);
        if (override == null) return baseEmission;
        return Math.min(baseEmission, Math.max(0, override));
    }

    /**
     * Client-side receiver for DimLight packets.
     * - light < 0 && elapsedTicks < 0: immediate clear (break / relight / air prune).
     * - light < 0 && elapsedTicks >= 0: vanilla light extinguished — hold dark shroud & light=0
     *   until the unlit blockstate arrives AND Embeddium finishes remeshing (zero bright flash!).
     */
    public static void receiveClientDim(Level level, BlockPos pos, int light,
                                        int originalLight, int durationTicks, int elapsedTicks, float nowTime) {
        if (level == null) return;
        ResourceKey<Level> dim = level.dimension();
        long key = pos.asLong();
        boolean lightChanged;
        if (light < 0) {
            if (elapsedTicks < 0) {
                CLIENT_DIMS.remove(key);
                Map<Long, Integer> map = CLIENT_LEVELS.get(dim);
                Integer prev = map != null ? map.remove(key) : null;
                if (map != null && map.isEmpty()) CLIENT_LEVELS.remove(dim);
                lightChanged = prev != null;
            } else {
                ClientDim cd = CLIENT_DIMS.get(key);
                if (cd == null) {
                    cd = new ClientDim(pos, 0, originalLight, durationTicks, durationTicks, nowTime);
                    CLIENT_DIMS.put(key, cd);
                }
                cd.light = 0;
                cd.elapsedTicks = cd.durationTicks;
                cd.awaitingSwap = true;
                cd.swapStartTime = nowTime;
                cd.swapConfirmedTime = -1f;
                cd.lastPacketTime = nowTime;
                // Keep light pinned at 0 on client until the new unlit blockstate actually arrives!
                Integer prev = CLIENT_LEVELS.computeIfAbsent(dim, k -> new ConcurrentHashMap<>()).put(key, 0);
                lightChanged = prev == null || prev != 0;
            }
        } else {
            ClientDim cd = CLIENT_DIMS.get(key);
            if (cd == null) {
                CLIENT_DIMS.put(key, new ClientDim(pos, light, originalLight, durationTicks, elapsedTicks, nowTime));
            } else {
                cd.light = light;
                cd.originalLight = Math.max(1, originalLight);
                cd.durationTicks = Math.max(1, durationTicks);
                cd.elapsedTicks = Math.max(0, elapsedTicks);
                cd.awaitingSwap = false;
                cd.swapConfirmedTime = -1f;
                cd.lastPacketTime = nowTime;
            }
            Integer prev = CLIENT_LEVELS.computeIfAbsent(dim, k -> new ConcurrentHashMap<>()).put(key, light);
            lightChanged = prev == null || prev != light;
        }
        if (lightChanged) {
            level.getChunkSource().getLightEngine().checkBlock(pos);
        }
    }

    /** Clears client light override once the unlit vanilla blockstate has arrived. */
    static void releaseClientLightOverride(Level level, BlockPos pos) {
        if (level == null) return;
        Map<Long, Integer> map = CLIENT_LEVELS.get(level.dimension());
        if (map != null && map.remove(pos.asLong()) != null) {
            if (map.isEmpty()) CLIENT_LEVELS.remove(level.dimension());
            level.getChunkSource().getLightEngine().checkBlock(pos);
        }
    }

    static void removeClientDim(Level level, BlockPos pos) {
        CLIENT_DIMS.remove(pos.asLong());
        releaseClientLightOverride(level, pos);
    }

    static boolean hasClientDims() {
        return !CLIENT_DIMS.isEmpty();
    }

    static Collection<ClientDim> clientDims() {
        return CLIENT_DIMS.values();
    }

    static boolean isAlreadyDrained(ServerLevel level, BlockPos pos) {
        Map<Long, Entry> entries = SERVER_ENTRIES.get(level.dimension());
        if (entries == null) return false;
        Entry e = entries.get(pos.asLong());
        return e != null && e.finalized;
    }

    static void clearClient() {
        CLIENT_LEVELS.clear();
        CLIENT_DIMS.clear();
    }

    private static void setServerLight(ServerLevel level, BlockPos pos, int light,
                                       int originalLight, int durationTicks, int elapsedTicks, boolean updateLightEngine) {
        ResourceKey<Level> dim = level.dimension();
        long key = pos.asLong();
        if (updateLightEngine) {
            if (light < 0) {
                Map<Long, Integer> map = SERVER_LEVELS.get(dim);
                if (map != null) {
                    map.remove(key);
                    if (map.isEmpty()) SERVER_LEVELS.remove(dim);
                }
            } else {
                SERVER_LEVELS.computeIfAbsent(dim, k -> new ConcurrentHashMap<>()).put(key, light);
            }
            level.getChunkSource().getLightEngine().checkBlock(pos);
        }
        SolarFire.syncDimLight(level, pos, light, originalLight, durationTicks, elapsedTicks);
    }

    static boolean isDimmedModdedOrVanilla(ServerLevel level, BlockPos pos, BlockState st) {
        if (st.isAir()) return false;
        if (st.getLightEmission(level, pos) > 0) return true;
        return st.getFluidState().is(Fluids.LAVA) || st.getFluidState().is(Fluids.FLOWING_LAVA);
    }

    /**
     * Advances linear light absorption on one block by `stepTicks`.
     * Returns true if the block was actively dimmed or extinguished this step.
     */
    static boolean drainStep(ServerPlayer player, ServerLevel level, BlockPos pos, BlockState st,
                             int stepTicks, double dist, long now) {
        if (!isDimmedModdedOrVanilla(level, pos, st)) return false;
        Map<Long, Entry> entries = SERVER_ENTRIES.computeIfAbsent(level.dimension(), k -> new ConcurrentHashMap<>());
        long key = pos.asLong();
        Entry entry = entries.get(key);

        if (entry != null && entry.finalized) return false;

        if (entry == null) {
            int base = Math.max(1, st.getLightEmission(level, pos));
            // 2.0s–3.2s linear ramp staggered by distance so the blackout visibly sweeps outward and drains smoothly.
            int dur = Mth.clamp(Math.round(40f + (float) dist * 2.0f), 40, 64);
            entry = new Entry(pos, base, dur, now);
            entries.put(key, entry);
        }

        if (entry.lastTouchedTick == now) return false;
        entry.lastTouchedTick = now;
        entry.elapsedTicks += stepTicks;

        float ratio = 1f - Mth.clamp((float) entry.elapsedTicks / entry.durationTicks, 0f, 1f);
        int nextLight = Mth.clamp(Math.round(entry.originalLight * ratio), 0, entry.originalLight);
        boolean lightChanged = nextLight != entry.currentLight;
        entry.currentLight = nextLight;

        if (entry.elapsedTicks >= entry.durationTicks || nextLight <= 0) {
            entry.finalized = true;
            Vec3 mid = Vec3.atCenterOf(entry.pos);
            level.sendParticles(ParticleTypes.SMOKE, mid.x, mid.y + 0.15, mid.z, 2, 0.08, 0.12, 0.08, 0.01);
            if (replaceWithUnlitVanilla(level, entry.pos, st)) {
                // Vanilla block now natively emits 0 light — clear dynamic override & client shroud cleanly.
                entries.remove(key);
                setServerLight(level, entry.pos, -1, entry.originalLight, entry.durationTicks, entry.durationTicks, true);
            } else {
                // Modded or special light block: keep block intact and pinned at light level 0 with dark shroud!
                entry.currentLight = 0;
                setServerLight(level, entry.pos, 0, entry.originalLight, entry.durationTicks, entry.durationTicks, true);
            }
            level.playSound(null, entry.pos, SoundEvents.FIRE_EXTINGUISH, SoundSource.PLAYERS, 0.35f, 0.85f);
        } else {
            setServerLight(level, entry.pos, nextLight, entry.originalLight, entry.durationTicks, entry.elapsedTicks, lightChanged);
        }
        return true;
    }

    /** Replaces known vanilla light/heat blocks with their dark extinguished form. Returns false for modded/other blocks. */
    private static boolean replaceWithUnlitVanilla(ServerLevel level, BlockPos pos, BlockState st) {
        Block b = st.getBlock();
        if (b == Blocks.FIRE || b == Blocks.SOUL_FIRE) {
            return level.removeBlock(pos, false);
        }
        if (b == Blocks.TORCH) {
            return level.setBlock(pos, SunspotBlocks.UNLIT_TORCH.get().defaultBlockState(), 3);
        }
        if (b == Blocks.WALL_TORCH) {
            return level.setBlock(pos, SunspotBlocks.UNLIT_WALL_TORCH.get().defaultBlockState()
                    .setValue(WallTorchBlock.FACING, st.getValue(WallTorchBlock.FACING)), 3);
        }
        if (b == Blocks.SOUL_TORCH) {
            return level.setBlock(pos, SunspotBlocks.UNLIT_SOUL_TORCH.get().defaultBlockState(), 3);
        }
        if (b == Blocks.SOUL_WALL_TORCH) {
            return level.setBlock(pos, SunspotBlocks.UNLIT_SOUL_WALL_TORCH.get().defaultBlockState()
                    .setValue(WallTorchBlock.FACING, st.getValue(WallTorchBlock.FACING)), 3);
        }
        if (b == Blocks.LANTERN) {
            return level.setBlock(pos, SunspotBlocks.UNLIT_LANTERN.get().defaultBlockState()
                    .setValue(LanternBlock.HANGING, st.getValue(LanternBlock.HANGING))
                    .setValue(LanternBlock.WATERLOGGED, st.getValue(LanternBlock.WATERLOGGED)), 3);
        }
        if (b == Blocks.SOUL_LANTERN) {
            return level.setBlock(pos, SunspotBlocks.UNLIT_SOUL_LANTERN.get().defaultBlockState()
                    .setValue(LanternBlock.HANGING, st.getValue(LanternBlock.HANGING))
                    .setValue(LanternBlock.WATERLOGGED, st.getValue(LanternBlock.WATERLOGGED)), 3);
        }
        if (b instanceof CampfireBlock && st.hasProperty(CampfireBlock.LIT) && st.getValue(CampfireBlock.LIT)) {
            return level.setBlock(pos, st.setValue(CampfireBlock.LIT, false), 3);
        }
        if (b instanceof CandleBlock && st.hasProperty(CandleBlock.LIT) && st.getValue(CandleBlock.LIT)) {
            return level.setBlock(pos, st.setValue(CandleBlock.LIT, false), 3);
        }
        if (b instanceof CandleCakeBlock && st.hasProperty(CandleCakeBlock.LIT) && st.getValue(CandleCakeBlock.LIT)) {
            return level.setBlock(pos, st.setValue(CandleCakeBlock.LIT, false), 3);
        }
        if (b instanceof RedstoneLampBlock && st.hasProperty(RedstoneLampBlock.LIT) && st.getValue(RedstoneLampBlock.LIT)) {
            return level.setBlock(pos, st.setValue(RedstoneLampBlock.LIT, false), 3);
        }
        if (b == Blocks.JACK_O_LANTERN) {
            return level.setBlock(pos, Blocks.CARVED_PUMPKIN.defaultBlockState()
                    .setValue(CarvedPumpkinBlock.FACING, st.getValue(CarvedPumpkinBlock.FACING)), 3);
        }
        if (b == Blocks.MAGMA_BLOCK) {
            return level.setBlock(pos, Blocks.BASALT.defaultBlockState(), 3);
        }
        if (st.getFluidState().is(Fluids.LAVA)) {
            return level.setBlock(pos, Blocks.OBSIDIAN.defaultBlockState(), 3);
        }
        if (st.getFluidState().is(Fluids.FLOWING_LAVA)) {
            return level.setBlock(pos, Blocks.BASALT.defaultBlockState(), 3);
        }
        return false;
    }

    /** Clean up stale entries when a dimmed block is broken. */
    @SubscribeEvent
    public static void onBlockBreak(BlockEvent.BreakEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        Map<Long, Entry> entries = SERVER_ENTRIES.get(level.dimension());
        if (entries != null && entries.remove(event.getPos().asLong()) != null) {
            setServerLight(level, event.getPos(), -1, 15, 1, -1, true);
        }
    }

    /** Allow players to relight any dimmed modded/vanilla light block with Flint & Steel or Fire Charge! */
    @SubscribeEvent
    public static void onRelightModded(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        ItemStack stack = event.getItemStack();
        if (!stack.is(Items.FLINT_AND_STEEL) && !stack.is(Items.FIRE_CHARGE)) return;
        BlockPos pos = event.getPos();
        Map<Long, Entry> entries = SERVER_ENTRIES.get(level.dimension());
        if (entries == null || entries.remove(pos.asLong()) == null) return;
        setServerLight(level, pos, -1, 15, 1, -1, true);
        level.playSound(null, pos, SoundEvents.FLINTANDSTEEL_USE, SoundSource.BLOCKS, 1.0f, 1.0f);
        event.setCanceled(true);
    }

    /** Drop entries whose chunks were unloaded / replaced with air. */
    static void pruneAir(ServerLevel level) {
        Map<Long, Entry> entries = SERVER_ENTRIES.get(level.dimension());
        if (entries == null || entries.isEmpty()) return;
        Iterator<Map.Entry<Long, Entry>> it = entries.entrySet().iterator();
        while (it.hasNext()) {
            Entry e = it.next().getValue();
            if (!level.hasChunkAt(e.pos)) continue;
            if (level.getBlockState(e.pos).isAir()) {
                it.remove();
                setServerLight(level, e.pos, -1, e.originalLight, e.durationTicks, -1, true);
            }
        }
    }
}
