package dev.xgeneration.tailoring;

import dev.xgeneration.XGeneration;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.ForgeRegistries;

/** Stable catalogue order is shared by the menu and screen. */
public final class TailoringCatalog {
    public record Entry(String key, List<ItemStack> pieces, int cloth, int pigment) {
        public Entry {
            pieces = pieces.stream().map(ItemStack::copy).toList();
        }

        @Override
        public List<ItemStack> pieces() {
            return pieces.stream().map(ItemStack::copy).toList();
        }
    }

    private TailoringCatalog() {}

    public static List<Entry> entries() {
        return Holder.ENTRIES;
    }

    private static final class Holder {
        private static final List<Entry> ENTRIES = create();
    }

    private static List<Entry> create() {
        List<Entry> entries = new ArrayList<>();
        add(entries, "cyclops", "classic", "astonishing", "gold_x");
        add(entries, "wolverine", "classic", "brown", "ultimate", "astonishing", "xforce");
        add(entries, "nightcrawler", "classic", "modern", "x_force");
        add(entries, "colossus", "classic", "navy_sash", "modern", "phoenix", "film");
        entries.add(entry("tailoring.xgeneration.cyclops.y_harness", "cyclops", true));
        entries.add(entry("tailoring.xgeneration.phoenix_cyclops.classic", "phoenix_cyclops", true));
        return List.copyOf(entries);
    }

    private static void add(List<Entry> entries, String character, String... styles) {
        for (String style : styles) {
            boolean helmet = !character.equals("colossus") && !character.equals("nightcrawler")
                && !(character.equals("wolverine") && style.equals("ultimate"));
            entries.add(entry("tailoring.xgeneration." + character + "." + style, character + "_" + style, helmet));
        }
    }

    private static Entry entry(String key, String prefix, boolean helmet) {
        List<ItemStack> pieces = new ArrayList<>();
        for (ArmorItem.Type type : ArmorItem.Type.values()) {
            if (!helmet && type == ArmorItem.Type.HELMET) continue;
            ResourceLocation id = XGeneration.id(prefix + "_" + type.getName());
            var item = ForgeRegistries.ITEMS.getValue(id);
            if (!(item instanceof ArmorItem)) throw new IllegalStateException("Missing wardrobe armor: " + id);
            pieces.add(new ItemStack(item));
        }
        return new Entry(key, pieces, pieces.size() * 8, pieces.size());
    }
}
