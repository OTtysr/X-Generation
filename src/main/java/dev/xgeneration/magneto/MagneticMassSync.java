package dev.xgeneration.magneto;

import dev.xgeneration.XGeneration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.function.BiConsumer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraftforge.event.level.ChunkWatchEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/** Chunk-scoped authoritative cracks and metal-only mining multipliers. */
public final class MagneticMassSync {
    private static final int BATCH = 128;
    private static final String VERSION = "3";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
        XGeneration.id("magnetic_mass"), () -> VERSION, VERSION::equals, VERSION::equals);

    private MagneticMassSync() {}

    @Mod.EventBusSubscriber(modid=XGeneration.ID, bus=Mod.EventBusSubscriber.Bus.MOD)
    public static final class Bootstrap {
        @SubscribeEvent public static void commonSetup(FMLCommonSetupEvent event) {
            event.enqueueWork(() -> {
                CHANNEL.registerMessage(0, Update.class, Update::write, Update::read, Update::handle,
                    Optional.of(NetworkDirection.PLAY_TO_CLIENT));
            });
        }
    }

    public static void change(ServerLevel level, BlockPos pos, BlockState state, float factor) {
        publish(level,pos,state,factor,MagneticBlockMass.depletion(level,pos,state),false);
    }

    /** Natural fractures never affect the vanilla break-speed check. */
    public static void changeNatural(ServerLevel level,BlockPos pos,BlockState state,float depletion) {
        publish(level,pos,state,1,depletion,true);
    }

    private static void publish(ServerLevel level,BlockPos pos,BlockState state,float factor,float depletion,boolean natural) {
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null) return;
        CHANNEL.send(PacketDistributor.TRACKING_CHUNK.with(() -> chunk),
            new Update(level.dimension().location(), List.of(entry(pos,state,factor,depletion,natural))));
    }

    private static Factor entry(BlockPos position,BlockState state,float multiplier,float depletion,boolean natural) {
        return new Factor(position.asLong(),BuiltInRegistries.BLOCK.getId(state.getBlock()),multiplier,depletion,natural);
    }

    @Mod.EventBusSubscriber(modid=XGeneration.ID)
    public static final class Watchers {
        @SubscribeEvent public static void watch(ChunkWatchEvent.Watch event) {
            var level = event.getLevel();
            var values = new ArrayList<Factor>(BATCH);
            var target = PacketDistributor.PLAYER.with(event::getPlayer);
            var dimension = level.dimension().location();
            java.util.function.Consumer<Factor> add = factor -> {
                values.add(factor);
                if (values.size() == BATCH) {
                    CHANNEL.send(target,new Update(dimension,List.copyOf(values)));
                    values.clear();
                }
            };
            MagneticBlockMass.forEachChanged(level,event.getPos(),(pos,multiplier) -> {
                var state=level.getBlockState(pos);
                add.accept(entry(pos,state,multiplier,MagneticBlockMass.depletion(level,pos,state),false));
            });
            MagneticBlockMass.forEachNaturalChanged(level,event.getPos(),(pos,depletion) ->
                add.accept(entry(pos,level.getBlockState(pos),1,depletion,true)));
            if (!values.isEmpty()) CHANNEL.send(target, new Update(dimension, List.copyOf(values)));
        }
    }

    private record Factor(long position, int state, float multiplier, float depletion, boolean natural) {
        private Factor(long position,int state,float multiplier,float depletion) {
            this(position,state,multiplier,depletion,false);
        }
    }
    private record Update(ResourceLocation dimension, List<Factor> entries) {
        void write(FriendlyByteBuf out) {
            out.writeResourceLocation(dimension);
            out.writeVarInt(entries.size());
            for (var factor : entries) {
                out.writeLong(factor.position);
                out.writeVarInt(factor.state);
                out.writeFloat(factor.multiplier);
                out.writeFloat(factor.depletion);
                out.writeBoolean(factor.natural);
            }
        }

        static Update read(FriendlyByteBuf in) {
            var dimension = in.readResourceLocation();
            int count = in.readVarInt();
            if (count < 0 || count > BATCH) throw new IllegalArgumentException("Invalid magnetic block snapshot size");
            var result = new ArrayList<Factor>(count);
            for (int i = 0; i < count; i++)
                result.add(new Factor(in.readLong(),in.readVarInt(),in.readFloat(),in.readFloat(),in.readBoolean()));
            return new Update(dimension, result);
        }

        void handle(Supplier<NetworkEvent.Context> supplier) {
            var ctx = supplier.get();
            ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientMirror.accept(this)));
            ctx.setPacketHandled(true);
        }
    }

    @Mod.EventBusSubscriber(modid=XGeneration.ID, value=Dist.CLIENT)
    public static final class ClientMirror {
        private static final Map<Long, Map<Long, Factor>> CHUNKS = new HashMap<>();
        private static final Map<Long, Map<Long, Factor>> NATURAL = new HashMap<>();
        private static ClientLevel current;
        private static final int LIMIT_PER_CHUNK = 4096;

        private static void swapWorld(ClientLevel level) {
            if (current != level) {
                CHUNKS.clear();
                NATURAL.clear();
                current = level;
            }
        }

        static void accept(Update packet) {
            var level = net.minecraft.client.Minecraft.getInstance().level;
            swapWorld(level);
            if (level == null || !level.dimension().location().equals(packet.dimension)) return;
            for (var factor : packet.entries) {
                var pos = BlockPos.of(factor.position);
                long chunk = ChunkPos.asLong(pos);
                var cache = factor.natural ? NATURAL : CHUNKS;
                if (!Float.isFinite(factor.depletion) || factor.depletion <= 0f) {
                    var values = cache.get(chunk);
                    if (values == null) continue;
                    values.remove(factor.position);
                    if (values.isEmpty()) cache.remove(chunk);
                } else if (factor.depletion <= 1f && (factor.natural || Float.isFinite(factor.multiplier) && factor.multiplier>=1f)) {
                    var values = cache.computeIfAbsent(chunk, ignored -> new HashMap<>());
                    if (values.size() < LIMIT_PER_CHUNK || values.containsKey(factor.position))
                        values.put(factor.position, factor);
                }
            }
        }

        public static void forEachVisible(ClientLevel level, BlockPos center, int radius,
                                          BiConsumer<BlockPos, Float> sink) {
            eachVisible(level,center,radius,false,sink);
        }

        public static void forEachNaturalVisible(ClientLevel level,BlockPos center,int radius,
                                                BiConsumer<BlockPos,Float> sink) {
            eachVisible(level,center,radius,true,sink);
        }

        private static void eachVisible(ClientLevel level,BlockPos center,int radius,boolean natural,
                                        BiConsumer<BlockPos,Float> sink) {
            swapWorld(level);
            var cache=natural?NATURAL:CHUNKS;
            int range = Math.max(1, Math.min(radius, 32));
            int minX = (center.getX() - range) >> 4, maxX = (center.getX() + range) >> 4;
            int minZ = (center.getZ() - range) >> 4, maxZ = (center.getZ() + range) >> 4;
            int maxDistance = range * range;
            for (int x = minX; x <= maxX; x++) for (int z = minZ; z <= maxZ; z++) {
                long chunk=ChunkPos.asLong(x,z);
                var values=cache.get(chunk);
                var metal=natural?CHUNKS.get(chunk):null;
                if (values == null) continue;
                for (var factor : values.values()) {
                    var pos = BlockPos.of(factor.position);
                    if (center.distSqr(pos) > maxDistance || !level.hasChunkAt(pos)) continue;
                    var state = level.getBlockState(pos);
                    int expected=BuiltInRegistries.BLOCK.getId(state.getBlock());
                    if (state.isAir() || factor.state!=expected) continue;
                    // A formerly metal-tagged state keeps its actual metal ledger after a data-pack reload.
                    // Never draw a second cosmetic natural decal over that older authoritative one.
                    var metalEntry=metal==null?null:metal.get(factor.position);
                    if (metalEntry==null || metalEntry.state!=expected) sink.accept(pos,factor.depletion);
                }
            }
        }

        @SubscribeEvent public static void mining(PlayerEvent.BreakSpeed event) {
            if (!(event.getEntity().level() instanceof ClientLevel level)) return;
            swapWorld(level);
            var pos = event.getPosition().orElse(null);
            if (pos == null) return;
            var values = CHUNKS.get(ChunkPos.asLong(pos));
            if (values == null) return;
            var factor = values.get(pos.asLong());
            if (factor != null && factor.state == BuiltInRegistries.BLOCK.getId(event.getState().getBlock()))
                event.setNewSpeed(event.getNewSpeed() * factor.multiplier);
        }

        @SubscribeEvent public static void unloadChunk(ChunkEvent.Unload event) {
            if (event.getLevel() == current) {
                long chunk=event.getChunk().getPos().toLong();
                CHUNKS.remove(chunk);
                NATURAL.remove(chunk);
            }
        }

        @SubscribeEvent public static void unloadLevel(net.minecraftforge.event.level.LevelEvent.Unload event) {
            if (event.getLevel() == current) swapWorld(null);
        }
    }
}
