package dev.xgeneration.magneto;

import dev.xgeneration.XGeneration;
import dev.xgeneration.magneto.client.MagnetoSuitClient;
import java.util.ArrayList;
import java.util.List;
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
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;

/** Separate wardrobe items that equip through the four vanilla armor slots. */
public final class MagnetoSuits {
    public enum Style {
        CLASSIC_97("97"), MOVIE("movie"), APOCALYPSE("apocalypse"), DOOMSDAY("doomsday");

        public final String key;

        Style(String key) {
            this.key = key;
        }
    }

    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(Registries.ITEM, XGeneration.ID);
    private static final List<RegistryObject<Item>> PIECES = new ArrayList<>();

    static {
        for (Style style : Style.values()) {
            for (ArmorItem.Type type : ArmorItem.Type.values()) {
                String id = "magneto_suit_" + style.key + "_" + type.getName();
                PIECES.add(ITEMS.register(id, () -> new Piece(style, type)));
            }
        }
    }

    private MagnetoSuits() {}

    public static void register(IEventBus bus) {
        ITEMS.register(bus);
    }

    public static void fillTab(CreativeModeTab.Output output) {
        PIECES.forEach(piece -> output.accept(piece.get()));
    }

    public static final class Piece extends ArmorItem {
        public final Style style;

        private Piece(Style style, Type type) {
            super(ArmorMaterials.LEATHER, type, new Item.Properties());
            this.style = style;
        }

        @Override
        public String getArmorTexture(ItemStack stack, Entity wearer, EquipmentSlot slot, String overlay) {
            return MagnetoSuitClient.texture(style, wearer, slot).toString();
        }

        @Override
        public void initializeClient(Consumer<IClientItemExtensions> consumer) {
            consumer.accept(MagnetoSuitClient.extension());
        }
    }
}
