package dev.xgeneration.iceman;

import dev.xgeneration.XGeneration;
import dev.xgeneration.iceman.client.IcemanSuitClient;
import java.util.EnumMap;
import java.util.function.Consumer;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterials;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;

/** Iceman's cosmetic styles use the ordinary armor slots and leather stats. */
public final class IcemanSuits {
    public enum Style {
        BLUE_BLACK("blue_black"), WHITE_CYAN("white_cyan"),
        RED_BLACK("red_black"), CLASSIC("classic");

        public final String key;

        Style(String key) {
            this.key = key;
        }
    }

    private static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(Registries.ITEM, XGeneration.ID);
    private static final EnumMap<Style, EnumMap<ArmorItem.Type, RegistryObject<Item>>> SUITS =
            new EnumMap<>(Style.class);

    static {
        for (Style style : Style.values()) {
            var pieces = new EnumMap<ArmorItem.Type, RegistryObject<Item>>(ArmorItem.Type.class);
            for (ArmorItem.Type type : ArmorItem.Type.values()) {
                if (type == ArmorItem.Type.HELMET) continue;
                String name = "iceman_suit_" + style.key + "_" + type.getName();
                pieces.put(type, ITEMS.register(name, () -> new Piece(style, type)));
            }
            SUITS.put(style, pieces);
        }
    }

    private IcemanSuits() {}

    public static void init(IEventBus bus) {
        ITEMS.register(bus);
    }

    public static void fillTab(CreativeModeTab.Output out) {
        SUITS.values().forEach(pieces -> pieces.values().forEach(piece -> out.accept(piece.get())));
    }

    public static final class Piece extends ArmorItem {
        public final Style style;

        private Piece(Style style, Type type) {
            super(ArmorMaterials.LEATHER, type, new Item.Properties());
            this.style = style;
        }

        @Override
        public String getArmorTexture(ItemStack stack, Entity wearer, EquipmentSlot slot, String overlay) {
            return IcemanSuitClient.texture(style, wearer, slot);
        }

        @Override
        public void initializeClient(Consumer<IClientItemExtensions> consumer) {
            consumer.accept(IcemanSuitClient.extension(this));
        }
    }
}
