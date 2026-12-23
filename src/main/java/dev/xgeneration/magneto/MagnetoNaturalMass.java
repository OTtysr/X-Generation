package dev.xgeneration.magneto;

import dev.xgeneration.XGeneration;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.BushBlock;
import net.minecraft.world.level.block.state.BlockState;

/** Tiny, renewable terrain reserves; never changes metal or dropped-item eligibility. */
public final class MagnetoNaturalMass {
    private static final TagKey<Block> SEDIMENT = key("sediment");
    private static final TagKey<Block> EARTH = key("earth");
    private static final TagKey<Block> SOFT_ROCK = key("soft_rock");
    private static final TagKey<Block> STONE = key("stone");
    private static final TagKey<Block> HARD_ROCK = key("hard_rock");
    private static final TagKey<Block> EXCLUDED = key("excluded");
    private static final Set<String> PROTECTED_VANILLA = Set.of(
        "bedrock", "reinforced_deepslate", "barrier", "light", "structure_block", "structure_void",
        "jigsaw", "command_block", "chain_command_block", "repeating_command_block", "end_portal_frame",
        "end_portal", "nether_portal", "end_gateway", "moving_piston", "piston_head", "portal",
        "spawner", "farmland", "dirt_path", "suspicious_sand", "suspicious_gravel", "powder_snow");
    private static final Set<String> CRAFTED_TAGS = Set.of(
        "slabs", "stairs", "walls", "buttons", "pressure_plates", "fences", "fence_gates",
        "doors", "trapdoors", "signs", "all_signs", "wool", "wool_carpets");
    private static final Set<String> CRAFTED_SUFFIXES = Set.of(
        "_slab", "_stairs", "_wall", "_button", "_pressure_plate", "_fence", "_fence_gate",
        "_door", "_trapdoor", "_sign", "_bricks", "_brick", "_tiles", "_tile", "_wood", "_hyphae");

    private MagnetoNaturalMass() {}

    private static TagKey<Block> key(String name) {
        return TagKey.create(Registries.BLOCK, XGeneration.id("magneto/natural/" + name));
    }

    /**
     * Total reserve includes the last retained point, so a grass block with capacity 3
     * contributes at most two points before its terrain reserve starts recovering.
     */
    public static int capacity(BlockState state) {
        if (state.isAir() || state.hasBlockEntity() || !state.getFluidState().isEmpty()
                || state.getBlock() instanceof BushBlock || state.is(EXCLUDED)) return 0;
        int max = state.is(HARD_ROCK) ? 6 : state.is(SOFT_ROCK) ? 4 : state.is(EARTH) ? 3
            : state.is(SEDIMENT) ? 2 : state.is(STONE) ? 5 : 0;
        if (max == 0 || unsafeForm(state) || MagnetoMetal.isMetal(state)) return 0;
        try {
            // Context-dependent or non-solid states are not worth extracting as terrain.
            // A no-world lookup is safe for ordinary terrain but mods may require world context.
            var empty = EmptyBlockGetter.INSTANCE;
            float hardness = state.getDestroySpeed(empty, BlockPos.ZERO);
            if (!Float.isFinite(hardness) || hardness < 0) return 0;
            var shape = state.getCollisionShape(empty, BlockPos.ZERO);
            return shape.isEmpty() || shape.bounds().getYsize() < .25 ? 0 : max;
        } catch (RuntimeException ignored) {
            return 0;
        }
    }

    private static boolean unsafeForm(BlockState state) {
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        String path = id.getPath();
        if (id.getNamespace().equals("minecraft") && PROTECTED_VANILLA.contains(path)) return true;
        // Forge's broad stone/cobble groups include polished and infested variants.
        if (path.startsWith("infested_") || path.startsWith("polished_") || path.startsWith("smooth_")
                || path.startsWith("chiseled_") || path.startsWith("stripped_")) return true;
        for (String suffix : CRAFTED_SUFFIXES) if (path.endsWith(suffix)) return true;
        return state.getTags().anyMatch(tag -> tag.location().getNamespace().equals("minecraft")
            && CRAFTED_TAGS.contains(tag.location().getPath()));
    }
}
