package dev.xgeneration.magneto;

import dev.xgeneration.XGeneration;
import java.util.Arrays;
import java.util.Set;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TieredItem;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;

/** Source materials are driven by regular Forge tags without relying on installed mod IDs. */
public final class MagnetoMetal {
    private static final TagKey<Item> ITEM_METAL = TagKey.create(Registries.ITEM, XGeneration.id("magneto/metal"));
    private static final TagKey<Item> ITEM_NONMETAL = TagKey.create(Registries.ITEM, XGeneration.id("magneto/nonmetal"));
    private static final TagKey<Block> BLOCK_METAL = TagKey.create(Registries.BLOCK, XGeneration.id("magneto/metal"));
    private static final TagKey<Block> BLOCK_NONMETAL = TagKey.create(Registries.BLOCK, XGeneration.id("magneto/nonmetal"));
    private static final Set<String> COMMON_METALS = Set.of(
        "iron", "gold", "copper", "netherite", "steel", "stainless_steel", "tin", "zinc", "lead", "silver",
        "nickel", "bronze", "brass", "aluminum", "aluminium", "titanium", "uranium", "osmium", "iridium",
        "platinum", "cobalt", "tungsten", "electrum", "constantan", "invar", "adamantium", "vibranium",
        "alubrass", "cast_iron", "pig_iron", "cupronickel", "boron", "lithium", "magnesium", "mercury",
        "manganese", "palladium", "rhodium", "ruthenium", "thorium", "zinc_alloy");
    // Keep these specifically supported vanilla materials even if a mod omits/replaces Forge tags.
    private static final Set<String> VANILLA_PRIORITY_BLOCKS = Set.of("netherite_block", "ancient_debris");
    private static final Set<String> VANILLA_PRIORITY_ITEMS = Set.of(
        "gold_nugget", "netherite_ingot", "netherite_scrap", "netherite_block", "ancient_debris",
        "netherite_sword", "netherite_pickaxe", "netherite_axe", "netherite_shovel", "netherite_hoe",
        "netherite_helmet", "netherite_chestplate", "netherite_leggings", "netherite_boots");
    private static final Set<String> DIRECT_FORMS = Set.of("ingots", "raw_materials", "nuggets");
    // Forge's umbrella ingots tag contains clay bricks or nether bricks too.
    private static final Set<String> NONMETAL_INGOTS = Set.of("brick", "bricks", "nether_brick", "nether_bricks");
    private static final Set<String> MATERIAL_BLOCKS = Set.of(
        "ores", "raw_ores", "storage_blocks", "raw_storage_blocks", "raw_metal_blocks", "metal_ores", "metal_blocks");
    private static final Set<String> PROCESSED_ITEMS = Set.of(
        "plates", "rods", "sticks", "dusts", "gears", "wires", "sheets", "crushed_ores", "crushed_raw_materials",
        "crushed", "refined_raw_materials", "refined_ores", "purified_ores", "ore_chunks", "dirty_dusts",
        "scraps", "metal_scraps", "refined_scraps");
    private static final Set<String> EQUIPMENT_FORMS = Set.of(
        "equipment", "armors", "armor", "tools", "weapons", "swords", "pickaxes", "axes", "shovels", "hoes",
        "helmets", "chestplates", "leggings", "boots", "shields");
    private static final Set<String> EQUIPMENT_PARTS = Set.of(
        "tools", "weapons", "armor", "armors", "sword", "swords", "pickaxe", "pickaxes", "axe", "axes",
        "shovel", "shovels", "hoe", "hoes", "helmet", "helmets", "chestplate", "chestplates",
        "leggings", "boots", "shield", "shields", "horse_armor", "horse_armors");
    // Priority (ordinal) matters when an ore, raw block, or thin subform has multiple tags.
    private enum BlockForm {
        ORE(.35F), RAW(.65F), THIN(.55F), STEPPED(.65F), SHELL(.70F), SHAPED(.80F), FULL(1.0F);
        final float weight;
        BlockForm(float weight) { this.weight = weight; }
    }
    private static final Set<String> MATERIAL_NAMESPACES = Set.of("forge", "c");

    private static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(Registries.BLOCK, XGeneration.ID);
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(Registries.ITEM, XGeneration.ID);
    public static final RegistryObject<Block> SCRAP_BLOCK = BLOCKS.register("magnetic_scrap", () ->
        new Block(BlockBehaviour.Properties.of().mapColor(MapColor.COLOR_GRAY).strength(1.2F)
            .sound(SoundType.DEEPSLATE).noLootTable()));
    public static final RegistryObject<Item> SCRAP_ITEM = ITEMS.register("magnetic_scrap",
        () -> new BlockItem(SCRAP_BLOCK.get(), new Item.Properties()));

    private MagnetoMetal() {}

    static void register(IEventBus bus) {
        BLOCKS.register(bus);
        ITEMS.register(bus);
    }

    public static boolean isMetal(ItemStack stack) {
        if (excludedItem(stack)) return false;
        if (stack.getItem() instanceof BlockItem blockItem) {
            BlockState state = blockItem.getBlock().defaultBlockState();
            if (excludedBlock(state)) return false;
            if (isMetal(state)) return true;
        }
        if (taggedItem(stack)) return true;
        // A modded tool or armor may expose its metal only through the native repair material.
        if (stack.getItem() instanceof TieredItem tool) return metalRepairMaterial(tool.getTier().getRepairIngredient());
        if (stack.getItem() instanceof ArmorItem armor) return metalRepairMaterial(armor.getMaterial().getRepairIngredient());
        return false;
    }

    private static boolean metalRepairMaterial(Ingredient ingredient) {
        var materials = ingredient.getItems();
        // A repair tag allowing genuinely different materials isn't evidence the whole tool is metallic.
        return materials.length > 0 && Arrays.stream(materials).allMatch(MagnetoMetal::taggedItem);
    }

    public static boolean isMetal(BlockState state) {
        return !excludedBlock(state) && (state.is(BLOCK_METAL)
            || vanillaMatch(BuiltInRegistries.BLOCK.getKey(state.getBlock()), VANILLA_PRIORITY_BLOCKS)
            || state.getTags().anyMatch(tag -> taggedMetal(tag.location(), false))
            // Some Forge mods tag only a block's inventory form in the ore/storage families.
            || taggedItem(state.getBlock().asItem().getDefaultInstance()));
    }

    private static boolean taggedItem(ItemStack stack) {
        if (excludedItem(stack)) return false;
        if (stack.getItem() instanceof BlockItem blockItem && excludedBlock(blockItem.getBlock().defaultBlockState()))
            return false;
        return stack.is(ITEM_METAL)
            || vanillaMatch(BuiltInRegistries.ITEM.getKey(stack.getItem()), VANILLA_PRIORITY_ITEMS)
            || stack.getTags().anyMatch(tag -> taggedMetal(tag.location(), true));
    }

    private static boolean vanillaMatch(ResourceLocation id, Set<String> paths) {
        return id != null && id.getNamespace().equals("minecraft") && paths.contains(id.getPath());
    }

    private static boolean excludedItem(ItemStack stack) {
        return stack.isEmpty() || stack.is(SCRAP_ITEM.get()) || stack.is(ITEM_NONMETAL)
            || stack.getTags().anyMatch(tag -> {
                var id = tag.location();
                String path = id.getPath();
                return MATERIAL_NAMESPACES.contains(id.getNamespace()) && path.startsWith("ingots/")
                    && NONMETAL_INGOTS.contains(path.substring("ingots/".length()));
            });
    }

    public static boolean isMetal(BlockState state, BlockEntity blockEntity) {
        return blockEntity == null && isMetal(state);
    }

    private static boolean excludedBlock(BlockState state) {
        return state.isAir() || state.hasBlockEntity() || state.is(SCRAP_BLOCK.get()) || state.is(BLOCK_NONMETAL);
    }

    /** Hardness is multiplied by this form weight. A denied state has no mass. */
    public static float blockFormWeight(BlockState state) {
        if (!isMetal(state)) return 0.0F;
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        BlockForm form = vanillaForm(id);
        for (var tag : state.getTags().toList()) form = prefer(form, taggedForm(tag.location()));
        for (var tag : state.getBlock().asItem().getDefaultInstance().getTags().toList())
            form = prefer(form, taggedForm(tag.location()));
        return form.weight;
    }

    private static BlockForm prefer(BlockForm first, BlockForm second) {
        return first.ordinal() < second.ordinal() ? first : second;
    }

    private static BlockForm vanillaForm(ResourceLocation id) {
        String name = id.getPath();
        if (XGeneration.ID.equals(id.getNamespace()) && name.equals("alien_metal_ore")) return BlockForm.ORE;
        if (!id.getNamespace().equals("minecraft")) return BlockForm.FULL;
        if (name.endsWith("_ore") || name.equals("ancient_debris")) return BlockForm.ORE;
        if (name.startsWith("raw_") && name.endsWith("_block")) return BlockForm.RAW;
        if (name.endsWith("_stairs") || name.endsWith("_slab")) return BlockForm.STEPPED;
        if (name.equals("iron_bars") || name.equals("chain") || name.equals("lightning_rod")
                || name.endsWith("_rail") || name.equals("rail") || name.endsWith("_trapdoor")
                || name.endsWith("_pressure_plate")) return BlockForm.THIN;
        if (name.startsWith("waxed_") || name.contains("cut_copper") || name.endsWith("anvil")) return BlockForm.SHAPED;
        return BlockForm.FULL;
    }

    private static BlockForm taggedForm(ResourceLocation tag) {
        String ns = tag.getNamespace(), path = tag.getPath();
        if (ns.equals("minecraft")) {
            return switch (path) {
                case "slabs", "stairs" -> BlockForm.STEPPED;
                case "walls" -> BlockForm.SHAPED;
                case "rails", "trapdoors", "fences", "pressure_plates" -> BlockForm.THIN;
                default -> BlockForm.FULL;
            };
        }
        if (!MATERIAL_NAMESPACES.contains(ns)) return BlockForm.FULL;
        int split = path.indexOf('/');
        String form = split < 0 ? path : path.substring(0, split);
        if (form.equals("storage_blocks") && (path.startsWith("storage_blocks/raw_")
                || path.startsWith("storage_blocks/raw/"))) return BlockForm.RAW;
        return structuralForm(form);
    }

    private static BlockForm structuralForm(String form) {
        return switch (form) {
            case "ores", "raw_ores", "metal_ores" -> BlockForm.ORE;
            case "raw_metal_blocks", "raw_storage_blocks" -> BlockForm.RAW;
            case "plates", "sheets", "bars", "rods", "chains", "meshes", "wire_meshes", "grates",
                 "fences", "fence_gates", "rails", "trapdoors", "pressure_plates" -> BlockForm.THIN;
            case "slabs", "stairs" -> BlockForm.STEPPED;
            case "pipes", "tubes", "frames", "scaffoldings", "scaffolding", "casings",
                 "machine_casings", "catwalks" -> BlockForm.SHELL;
            case "cut_blocks", "shaped_blocks", "structural_blocks", "doors", "walls", "panels",
                 "beams", "pillars", "bricks", "columns", "cladding" -> BlockForm.SHAPED;
            default -> BlockForm.FULL;
        };
    }

    private static boolean taggedMetal(ResourceLocation tag, boolean item) {
        if (!MATERIAL_NAMESPACES.contains(tag.getNamespace())) return false;
        String path = tag.getPath();
        if (item && (path.equals("diamonds") || path.equals("netherite_scraps")
                || path.equals("netherite_nuggets"))) return true;
        if (path.equals("metal") || path.equals("metals") || (item && path.equals("metal_equipment"))
                || path.equals("metal_blocks") || path.equals("metal_ores") || path.equals("raw_metal_blocks")) return true;
        int split = path.indexOf('/');
        String form = split < 0 ? path : path.substring(0, split);
        if (item && DIRECT_FORMS.contains(form)) return true;
        if (split < 0) return false;
        String material = path.substring(split + 1);
        // Diamond is an explicit gameplay exception; no other gems are opted in by category.
        if (item && form.equals("gems")) return material.equals("diamond");
        if (MATERIAL_BLOCKS.contains(form)) {
            material = normalizeMaterial(material);
            return material.equals("diamond") || COMMON_METALS.contains(material) || knownMaterialTag(material, false);
        }
        if (item && EQUIPMENT_FORMS.contains(form)) {
            for (String segment : material.split("/")) {
                if (!EQUIPMENT_PARTS.contains(segment) && processedMaterial(segment)) return true;
            }
            return false;
        }
        return ((item && PROCESSED_ITEMS.contains(form)) || structuralForm(form) != BlockForm.FULL)
            && processedMaterial(normalizeMaterial(material));
    }

    private static String normalizeMaterial(String material) {
        if (material.startsWith("raw_") || material.startsWith("raw/")) material = material.substring(4);
        if (material.startsWith("deepslate/") || material.startsWith("deepslate_")) material = material.substring(10);
        return switch (material) {
            case "ancient_debris", "netherite_scrap" -> "netherite";
            default -> material;
        };
    }

    private static boolean processedMaterial(String material) {
        return material.equals("diamond") || material.equals("netherite") || knownMaterialTag(material, true);
    }

    private static boolean knownMaterialTag(String material, boolean needsIngot) {
        if (NONMETAL_INGOTS.contains(material)) return false;
        // Generic ores and storage also contain coal, minerals, and crops. Pair by material instead.
        // Processed forms additionally need a genuine ingot family (e.g. dusts/steel + ingots/steel).
        for (String namespace : MATERIAL_NAMESPACES) {
            if (needsIngot) {
                if (hasItemTag(namespace, "ingots", material)) return true;
            } else {
                for (String form : DIRECT_FORMS) {
                    if (hasItemTag(namespace, form, material)) return true;
                }
            }
        }
        return false;
    }

    private static boolean hasItemTag(String namespace, String form, String material) {
        var key = TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath(namespace, form + "/" + material));
        return BuiltInRegistries.ITEM.getTag(key).map(items -> items.size() > 0).orElse(false);
    }
}
