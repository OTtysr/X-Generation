package dev.xgeneration.deadpool;

import com.google.gson.JsonObject;
import dev.xgeneration.XGeneration;
import dev.xgeneration.deadpool.client.DeadpoolSuitClient;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterials;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;
import net.threetag.palladium.condition.Condition;
import net.threetag.palladium.condition.ConditionSerializer;
import net.threetag.palladium.util.context.DataContext;

/** Separate wardrobe items that equip through the four vanilla armor slots. */
public final class DeadpoolSuits {
    public enum Style {
        MCU("mcu");

        public final String key;

        Style(String key) {
            this.key = key;
        }
    }

    private static final ArmorItem.Type[] TAB_ORDER = {
        ArmorItem.Type.HELMET, ArmorItem.Type.CHESTPLATE, ArmorItem.Type.LEGGINGS, ArmorItem.Type.BOOTS
    };
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(Registries.ITEM, XGeneration.ID);
    public static final RegistryObject<Item> BELT = ITEMS.register("deadpool_belt",
        () -> new Item(new Item.Properties().stacksTo(1)));
    static final boolean HAS_CURIOS = net.minecraftforge.fml.ModList.get().isLoaded("curios");
    private static final DeferredRegister<ConditionSerializer> CONDITIONS =
        DeferredRegister.create(ConditionSerializer.REGISTRY.getRegistryKey(), XGeneration.ID);
    public static final RegistryObject<ConditionSerializer> SUIT_CONDITION =
        CONDITIONS.register("deadpool_suit", SuitCondition.Serializer::new);
    private static final List<RegistryObject<Item>> PIECES = new ArrayList<>();

    static {
        for (Style style : Style.values()) {
            for (ArmorItem.Type type : TAB_ORDER) {
                String id = "deadpool_suit_" + style.key + "_" + type.getName();
                PIECES.add(ITEMS.register(id, () -> new Piece(style, type)));
            }
        }
    }

    private DeadpoolSuits() {}

    public static void register(IEventBus bus) {
        ITEMS.register(bus);
        CONDITIONS.register(bus);
        if (HAS_CURIOS) DeadpoolBelt.register();
    }

    /** 是否穿戴完整死侍套装（头盔、胸甲、护腿、靴子四件齐备）。 */
    public static boolean wearingFullSuit(LivingEntity entity) {
        if (entity == null) return false;
        return entity.getItemBySlot(EquipmentSlot.HEAD).getItem() instanceof Piece
            && entity.getItemBySlot(EquipmentSlot.CHEST).getItem() instanceof Piece
            && entity.getItemBySlot(EquipmentSlot.LEGS).getItem() instanceof Piece
            && entity.getItemBySlot(EquipmentSlot.FEET).getItem() instanceof Piece;
    }

    public static void fillTab(CreativeModeTab.Output output) {
        if (HAS_CURIOS) output.accept(BELT.get());
        PIECES.forEach(piece -> output.accept(piece.get()));
    }

    private static final class SuitCondition extends Condition {
        @Override
        public boolean active(DataContext context) {
            return wearingFullSuit(context.getLivingEntity());
        }

        @Override
        public ConditionSerializer getSerializer() {
            return SUIT_CONDITION.get();
        }

        private static final class Serializer extends ConditionSerializer {
            @Override
            public Condition make(JsonObject json) {
                return new SuitCondition();
            }

            @Override
            public String getDocumentationDescription() {
                return "Requires wearing the full Deadpool suit.";
            }
        }
    }

    public static final class Piece extends ArmorItem {
        public final Style style;

        private Piece(Style style, Type type) {
            super(ArmorMaterials.LEATHER, type, new Item.Properties());
            this.style = style;
        }

        @Override
        public String getArmorTexture(ItemStack stack, Entity wearer, EquipmentSlot slot, String overlay) {
            return DeadpoolSuitClient.texture(style, wearer, slot).toString();
        }

        @Override
        public void initializeClient(Consumer<IClientItemExtensions> consumer) {
            consumer.accept(DeadpoolSuitClient.extension());
        }
    }
}