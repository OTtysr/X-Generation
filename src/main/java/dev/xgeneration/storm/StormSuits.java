package dev.xgeneration.storm;

import dev.xgeneration.XGeneration;
import dev.xgeneration.storm.client.StormSuitClient;
import java.util.EnumMap;
import java.util.function.Consumer;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterials;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.MissingMappingsEvent;
import net.minecraftforge.registries.RegistryObject;

/** Independent wearable pieces. Neither suit changes the player's head or toggles Storm's powers. */
public final class StormSuits {
    public enum Style {
        ANIMATED_97("97"), MOVIE("movie");

        public final String key;

        Style(String key) {
            this.key = key;
        }
    }

    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(Registries.ITEM, XGeneration.ID);
    private static final EnumMap<Style, EnumMap<ArmorItem.Type, RegistryObject<Item>>> SUITS = new EnumMap<>(Style.class);

    private static final ArmorItem.Type[] WORN_PIECES = {
        ArmorItem.Type.CHESTPLATE, ArmorItem.Type.LEGGINGS, ArmorItem.Type.BOOTS
    };

    static {
        for (Style style : Style.values()) {
            var pieces = new EnumMap<ArmorItem.Type, RegistryObject<Item>>(ArmorItem.Type.class);
            for (ArmorItem.Type type : WORN_PIECES) {
                pieces.put(type, ITEMS.register("storm_suit_" + style.key + "_" + type.getName(), () -> new Piece(style, type)));
            }
            SUITS.put(style, pieces);
        }
    }

    private StormSuits() {}

    public static void init(IEventBus bus) {
        ITEMS.register(bus);
        MinecraftForge.EVENT_BUS.addListener(StormSuits::ignoreRetiredHeadpieces);
    }

    // Dev builds briefly exposed two headpieces. Retire their exact saved IDs without replacing them.
    private static void ignoreRetiredHeadpieces(MissingMappingsEvent event) {
        for (var mapping : event.getMappings(Registries.ITEM, XGeneration.ID)) {
            if (mapping.getKey().equals(XGeneration.id("storm_suit_97_helmet"))
                    || mapping.getKey().equals(XGeneration.id("storm_suit_movie_helmet"))) {
                mapping.ignore();
            }
        }
    }

    public static void fillTab(CreativeModeTab.Output output) {
        SUITS.values().forEach(pieces -> pieces.values().forEach(piece -> output.accept(piece.get())));
    }

    public static final class Piece extends ArmorItem {
        public final Style style;

        private Piece(Style style, Type type) {
            super(ArmorMaterials.LEATHER, type, new Item.Properties());
            this.style = style;
        }

        @Override
        public String getArmorTexture(ItemStack stack, Entity wearer, EquipmentSlot slot, String overlay) {
            return StormSuitClient.texture(style, wearer, slot);
        }

        @Override
        public void initializeClient(Consumer<IClientItemExtensions> consumer) {
            consumer.accept(StormSuitClient.extension(this));
        }
    }
}
