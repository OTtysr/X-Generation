package dev.xgeneration.deadpool;

import dev.xgeneration.XGeneration;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;

/** Optional fit hints. Unclassified items still use the standard fixed transform. */
public final class RackItems {
    private RackItems() {}

    public static final TagKey<Item> PISTOLS = tag("pistols");
    public static final TagKey<Item> LONG_GUNS = tag("long_guns");
    public static final TagKey<Item> HEAVY_GUNS = tag("heavy_guns");
    public static final TagKey<Item> KATANAS = tag("katanas");

    private static TagKey<Item> tag(String kind) {
        return TagKey.create(Registries.ITEM, XGeneration.id("rack/" + kind));
    }
}
