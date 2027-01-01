package dev.xgeneration.hulk;

import dev.xgeneration.XGeneration;
import dev.xgeneration.hulk.client.JuggernautSuitClient;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterials;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;
import net.threetag.palladium.power.SuperpowerUtil;

/** 两套仅限红坦克（伽马能力）穿戴的四槽套装。 */
public final class JuggernautSuits {
    public enum Style {
        ROUND_CUBE("round_cube"),
        DMC("dmc");

        public final String key;

        Style(String key) {
            this.key = key;
        }
    }

    private static final ArmorItem.Type[] TAB_ORDER = {
        ArmorItem.Type.HELMET, ArmorItem.Type.CHESTPLATE, ArmorItem.Type.LEGGINGS, ArmorItem.Type.BOOTS
    };
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(Registries.ITEM, XGeneration.ID);
    private static final List<RegistryObject<Item>> PIECES = new ArrayList<>();

    static {
        for (Style style : Style.values()) {
            for (ArmorItem.Type type : TAB_ORDER) {
                PIECES.add(ITEMS.register("juggernaut_" + style.key + "_" + type.getName(),
                    () -> new Piece(style, type)));
            }
        }
    }

    private JuggernautSuits() {
    }

    public static void register(IEventBus bus) {
        ITEMS.register(bus);
    }

    public static void fillTab(CreativeModeTab.Output output) {
        PIECES.forEach(piece -> output.accept(piece.get()));
    }

    /** 只有拥有红坦克（伽马）超能力的玩家才可穿戴。 */
    public static boolean canWear(Player player) {
        return SuperpowerUtil.hasSuperpower(player, GammaPower.POWER_ID);
    }

    /** 服务端兜底：若非红坦克玩家已装备专属部件，将其退回背包或掉落在脚边。 */
    public static void enforceRestriction(Player player) {
        if (canWear(player)) return;
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            if (slot.getType() != EquipmentSlot.Type.ARMOR) continue;
            ItemStack stack = player.getItemBySlot(slot);
            if (!(stack.getItem() instanceof Piece)) continue;
            player.setItemSlot(slot, ItemStack.EMPTY);
            if (!player.getInventory().add(stack)) {
                player.drop(stack, false);
            }
            if (!player.level().isClientSide) {
                player.displayClientMessage(Component.translatable("item.xgeneration.juggernaut_restricted"), false);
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
        public boolean canEquip(ItemStack stack, EquipmentSlot slot, Entity entity) {
            return entity instanceof Player player && canWear(player);
        }

        @Override
        public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
            if (!canWear(player)) {
                if (!level.isClientSide) {
                    player.displayClientMessage(Component.translatable("item.xgeneration.juggernaut_restricted"), false);
                }
                return InteractionResultHolder.fail(player.getItemInHand(hand));
            }
            return super.use(level, player, hand);
        }

        @Override
        public String getArmorTexture(ItemStack stack, Entity wearer, EquipmentSlot slot, String overlay) {
            return JuggernautSuitClient.texture(style).toString();
        }

        @Override
        public void initializeClient(Consumer<IClientItemExtensions> consumer) {
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> consumer.accept(JuggernautSuitClient.extension()));
        }
    }
}
