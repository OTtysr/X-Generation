package dev.xgeneration.sentinel;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.xgeneration.XGeneration;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureType;
import net.minecraft.world.level.levelgen.structure.pools.JigsawPlacement;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;

/** Single rigid plant. Sample the rotated footprint before accepting the site. */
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

    @Override public StructureType<?> type() { return TYPE.get(); }

    @Override public Optional<GenerationStub> findGenerationPoint(GenerationContext context) {
        var start = context.chunkPos().getBlockAt(0, -11, 0);
        var candidate = JigsawPlacement.addPieces(context, pool, Optional.empty(), 1, start, false,
            Optional.of(Heightmap.Types.WORLD_SURFACE_WG), 64);
        return candidate.filter(stub -> {
            BlockPos center = stub.position();
            var generator = context.chunkGenerator();
            int surface = generator.getBaseHeight(center.getX(),center.getZ(),Heightmap.Types.WORLD_SURFACE_WG,
                context.heightAccessor(),context.randomState());
            if (surface <= generator.getSeaLevel()) return false;
            for (int dx=-24; dx<=24; dx+=12) {
                for (int dz=-24; dz<=24; dz+=12) {
                    int y = generator.getBaseHeight(center.getX()+dx,center.getZ()+dz,
                        Heightmap.Types.OCEAN_FLOOR_WG,context.heightAccessor(),context.randomState());
                    if (y < surface-5 || y > surface+3) return false;
                }
            }
            return true;
        });
    }
}
