package dev.xgeneration.genetics;

import dev.xgeneration.XGeneration;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.BiomeTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegisterEvent;

import java.util.Set;

@Mod.EventBusSubscriber(modid = XGeneration.ID, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class BuriedFossilFeature extends Feature<NoneFeatureConfiguration> {
    private static final Set<Block> GROUND = Set.of(
            Blocks.GRASS_BLOCK, Blocks.DIRT, Blocks.COARSE_DIRT, Blocks.ROOTED_DIRT, Blocks.PODZOL,
            Blocks.SAND, Blocks.RED_SAND, Blocks.GRAVEL, Blocks.SANDSTONE, Blocks.RED_SANDSTONE,
            Blocks.STONE, Blocks.ANDESITE, Blocks.GRANITE, Blocks.DIORITE, Blocks.TERRACOTTA,
            Blocks.ORANGE_TERRACOTTA, Blocks.YELLOW_TERRACOTTA, Blocks.RED_TERRACOTTA,
            Blocks.BROWN_TERRACOTTA, Blocks.WHITE_TERRACOTTA, Blocks.LIGHT_GRAY_TERRACOTTA);

    private BuriedFossilFeature() {
        super(NoneFeatureConfiguration.CODEC);
    }

    @SubscribeEvent
    public static void register(RegisterEvent event) {
        event.register(ForgeRegistries.Keys.FEATURES, XGeneration.id("buried_mutant_fossil"), BuriedFossilFeature::new);
    }

    @Override
    public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> context) {
        var level = context.level();
        var surface = context.origin();
        var height = level instanceof WorldGenRegion ? Heightmap.Types.WORLD_SURFACE_WG : Heightmap.Types.WORLD_SURFACE;
        if (level.getLevel().dimension() != Level.OVERWORLD || !level.isEmptyBlock(surface)
                || level.getHeight(height, surface.getX(), surface.getZ()) != surface.getY()) return false;

        // The placed feature has already applied the common 1-in-5 roll.
        var biome = level.getBiome(surface);
        if (!biome.is(Biomes.DESERT) && !biome.is(BiomeTags.IS_BADLANDS)
                && context.random().nextInt(4) != 0 && !onBank(level, surface, height)) return false;

        int cover = 1 + context.random().nextInt(3);
        var buried = surface.below(cover + 1);
        for (int i = 1; i <= cover + 2; i++) {
            if (!GROUND.contains(level.getBlockState(surface.below(i)).getBlock())) return false;
        }
        for (var side : Direction.Plane.HORIZONTAL) {
            var neighbor = buried.relative(side);
            var state = level.getBlockState(neighbor);
            if (!state.getFluidState().isEmpty() || !state.isFaceSturdy(level, neighbor, side.getOpposite())) return false;
        }

        // Query structure starts through the generation region, never by loading server chunks.
        var structures = level.getLevel().structureManager();
        if (level instanceof WorldGenRegion region) structures = structures.forWorldGenRegion(region);
        var column = BoundingBox.fromCorners(buried, surface);
        for (var start : structures.startsForStructure(new ChunkPos(surface), s -> true)) {
            if (start.getBoundingBox().intersects(column)) return false;
        }

        var clue = GeneSurvey.FOSSIL_CLUE.get().defaultBlockState();
        var fossil = GeneSurvey.FOSSIL.get().defaultBlockState();
        if (!clue.canSurvive(level, surface) || !fossil.canSurvive(level, buried)) return false;
        var original = level.getBlockState(buried);
        if (!level.setBlock(buried, fossil, Block.UPDATE_CLIENTS)) return false;
        if (level.setBlock(surface, clue, Block.UPDATE_CLIENTS)) return true;
        level.setBlock(buried, original, Block.UPDATE_CLIENTS);
        return false;
    }

    private static boolean onBank(WorldGenLevel level, BlockPos surface, Heightmap.Types height) {
        // Banks can lie on either side of a river biome boundary. Ignore buried water pockets.
        for (var p : BlockPos.withinManhattan(surface, 4, 0, 4)) {
            if (surface.distManhattan(p) > 4 || !level.hasChunkAt(p)) continue;
            int y = level.getHeight(height, p.getX(), p.getZ());
            if (y <= surface.getY() && y >= surface.getY() - 2
                    && level.getFluidState(p.atY(y - 1)).is(FluidTags.WATER)) return true;
        }
        return false;
    }
}
