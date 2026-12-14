package dev.xgeneration.feral;

import dev.xgeneration.XGeneration;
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
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;

public final class WolverineSuits {
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(Registries.ITEM, XGeneration.ID);
    private static final EnumMap<Style, EnumMap<ArmorItem.Type, RegistryObject<Item>>> SUITS = new EnumMap<>(Style.class);

    public enum Style {
        CLASSIC("classic"), BROWN("brown"), ULTIMATE("ultimate"), ASTONISHING("astonishing"), XFORCE("xforce");

        public final String key;
        Style(String key) { this.key = key; }
    }

    static {
        for (Style style : Style.values()) {
            var pieces = new EnumMap<ArmorItem.Type, RegistryObject<Item>>(ArmorItem.Type.class);
            for (ArmorItem.Type type : ArmorItem.Type.values()) {
                if (style == Style.ULTIMATE && type == ArmorItem.Type.HELMET) continue;
                pieces.put(type, ITEMS.register("wolverine_" + style.key + "_" + type.getName(),
                        () -> new Piece(style, type)));
            }
            SUITS.put(style, pieces);
        }
    }

    private WolverineSuits() {}

    public static void register(IEventBus bus) { ITEMS.register(bus); }

    public static void fillTab(CreativeModeTab.Output output) {
        SUITS.values().forEach(pieces -> pieces.values().forEach(piece -> output.accept(piece.get())));
    }

    public static final class Piece extends ArmorItem {
        private final Style style;

        private Piece(Style style, Type type) {
            super(ArmorMaterials.LEATHER, type, new Item.Properties());
            this.style = style;
        }

        Style style() { return style; }

        @Override
        public String getArmorTexture(ItemStack stack, Entity wearer, EquipmentSlot slot, String type) {
            return XGeneration.ID + ":textures/armor/wolverine/" + style.key
                    + (slot == EquipmentSlot.LEGS ? "_layer_2.png" : "_layer_1.png");
        }

        @Override
        public void initializeClient(Consumer<IClientItemExtensions> consumer) {
            consumer.accept(WolverineSuitClient.armor(this));
        }
    }
}
