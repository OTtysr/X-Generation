package dev.xgeneration.sentinel;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.xgeneration.XGeneration;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureType;
import net.minecraft.world.level.levelgen.structure.pools.JigsawPlacement;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;

/**
 * Single rigid Sentinel Factory structure.
 * Samples the actual rotated structure BoundingBox (corners, midpoints, and center) so slopes
 * never leave floating corners or buried hangar entrances.
 */
public final class FactoryStructure extends Structure {
    public static final DeferredRegister<StructureType<?>> TYPES =
        DeferredRegister.create(Registries.STRUCTURE_TYPE, XGeneration.ID);
    private static final Codec<FactoryStructure> CODEC = RecordCodecBuilder.create(instance ->
        instance.group(settingsCodec(instance), StructureTemplatePool.CODEC.fieldOf("start_pool")
            .forGetter((FactoryStructure s) -> s.pool)).apply(instance, FactoryStructure::new));
    private static final RegistryObject<StructureType<FactoryStructure>> TYPE =
        TYPES.register("sentinel_factory", () -> () -> CODEC);
    private final Holder<StructureTemplatePool> pool;

    private FactoryStructure(StructureSettings settings, Holder<StructureTemplatePool> pool) {
        super(settings);
        this.pool = pool;
    }

    @Override
    public StructureType<?> type() {
        return TYPE.get();
    }

    @Override
    public Optional<GenerationStub> findGenerationPoint(GenerationContext context) {
        BlockPos start = context.chunkPos().getBlockAt(0, -11, 0);
        Optional<GenerationStub> candidate = JigsawPlacement.addPieces(context, pool, Optional.empty(), 1, start, false,
            Optional.of(Heightmap.Types.WORLD_SURFACE_WG), 64);
        return candidate.filter(stub -> {
            BoundingBox bb = stub.getPiecesBuilder().getBoundingBox();
            var generator = context.chunkGenerator();
            int cx = (bb.minX() + bb.maxX()) / 2;
            int cz = (bb.minZ() + bb.maxZ()) / 2;
            int surface = generator.getBaseHeight(cx, cz, Heightmap.Types.WORLD_SURFACE_WG,
                context.heightAccessor(), context.randomState());
            if (surface <= generator.getSeaLevel()) return false;

            // Sample a 4x4 grid across the actual rotated footprint (minX..maxX, minZ..maxZ)
            int steps = 3;
            for (int ix = 0; ix <= steps; ix++) {
                int x = bb.minX() + (bb.maxX() - bb.minX()) * ix / steps;
                for (int iz = 0; iz <= steps; iz++) {
                    int z = bb.minZ() + (bb.maxZ() - bb.minZ()) * iz / steps;
                    int y = generator.getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG,
                        context.heightAccessor(), context.randomState());
                    if (y <= generator.getSeaLevel() - 1) return false;
                    if (y < surface - 4 || y > surface + 3) return false;
                }
            }
            return true;
        });
    }
}
