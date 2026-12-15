package dev.xgeneration.phoenixfive;

import dev.xgeneration.XGeneration;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.ArmorMaterials;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.Level;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

import java.util.List;
import java.util.function.Consumer;

/**
 * Purely cosmetic 3D SuitRig armor sets for Classic Y-Harness Cyclops & Phoenix Cyclops (grant NO superpowers!).
 * The Phoenix Cyclops suit dynamically transforms into Dark Phoenix Cyclops when the wearer enters Dark Phoenix Form!
 */
public final class PhoenixCyclopsSuits {
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, XGeneration.ID);

    public enum SetKind {
        CYCLOPS("cyclops"),
        PHOENIX_CYCLOPS("phoenix_cyclops");

        public final String key;
        SetKind(String key) { this.key = key; }
    }

    private static final ArmorMaterial COSMETIC_MATERIAL = new ArmorMaterial() {
        @Override public int getDurabilityForType(ArmorItem.Type type) {
            return switch (type) {
                case HELMET -> 220;
                case CHESTPLATE -> 360;
                case LEGGINGS -> 320;
                case BOOTS -> 260;
            };
        }
        @Override public int getDefenseForType(ArmorItem.Type type) { return ArmorMaterials.IRON.getDefenseForType(type); }
        @Override public int getEnchantmentValue() { return 12; }
        @Override public SoundEvent getEquipSound() { return SoundEvents.ARMOR_EQUIP_LEATHER; }
        @Override public Ingredient getRepairIngredient() { return ArmorMaterials.LEATHER.getRepairIngredient(); }
        @Override public String getName() { return XGeneration.ID + ":phoenix_cyclops_suit"; }
        @Override public float getToughness() { return 0.5f; }
        @Override public float getKnockbackResistance() { return 0.0f; }
    };

    // Classic Y-Harness Cyclops 4-piece cosmetic suit
    public static final RegistryObject<Item> CYCLOPS_HELMET = ITEMS.register("cyclops_helmet",
        () -> new Piece(SetKind.CYCLOPS, ArmorItem.Type.HELMET));
    public static final RegistryObject<Item> CYCLOPS_CHESTPLATE = ITEMS.register("cyclops_chestplate",
        () -> new Piece(SetKind.CYCLOPS, ArmorItem.Type.CHESTPLATE));
    public static final RegistryObject<Item> CYCLOPS_LEGGINGS = ITEMS.register("cyclops_leggings",
        () -> new Piece(SetKind.CYCLOPS, ArmorItem.Type.LEGGINGS));
    public static final RegistryObject<Item> CYCLOPS_BOOTS = ITEMS.register("cyclops_boots",
        () -> new Piece(SetKind.CYCLOPS, ArmorItem.Type.BOOTS));

    // Phoenix Cyclops 4-piece cosmetic suit (morphs into Dark Phoenix Cyclops in Dark Phoenix Form!)
    public static final RegistryObject<Item> PHOENIX_HELMET = ITEMS.register("phoenix_cyclops_helmet",
        () -> new Piece(SetKind.PHOENIX_CYCLOPS, ArmorItem.Type.HELMET));
    public static final RegistryObject<Item> PHOENIX_CHESTPLATE = ITEMS.register("phoenix_cyclops_chestplate",
        () -> new Piece(SetKind.PHOENIX_CYCLOPS, ArmorItem.Type.CHESTPLATE));
    public static final RegistryObject<Item> PHOENIX_LEGGINGS = ITEMS.register("phoenix_cyclops_leggings",
        () -> new Piece(SetKind.PHOENIX_CYCLOPS, ArmorItem.Type.LEGGINGS));
    public static final RegistryObject<Item> PHOENIX_BOOTS = ITEMS.register("phoenix_cyclops_boots",
        () -> new Piece(SetKind.PHOENIX_CYCLOPS, ArmorItem.Type.BOOTS));

    private PhoenixCyclopsSuits() {}

    public static void register(IEventBus bus) {
        ITEMS.register(bus);
    }

    public static void fillTab(CreativeModeTab.Output out) {
        out.accept(CYCLOPS_HELMET.get());
        out.accept(CYCLOPS_CHESTPLATE.get());
        out.accept(CYCLOPS_LEGGINGS.get());
        out.accept(CYCLOPS_BOOTS.get());
        out.accept(PHOENIX_HELMET.get());
        out.accept(PHOENIX_CHESTPLATE.get());
        out.accept(PHOENIX_LEGGINGS.get());
        out.accept(PHOENIX_BOOTS.get());
    }

    public static final class Piece extends ArmorItem {
        private final SetKind kind;

        private Piece(SetKind kind, Type type) {
            super(COSMETIC_MATERIAL, type, new Item.Properties());
            this.kind = kind;
        }

        public SetKind kind() {
            return kind;
        }

        @Override
        public String getArmorTexture(ItemStack stack, Entity wearer, EquipmentSlot slot, String type) {
            if (kind == SetKind.CYCLOPS) {
                return XGeneration.ID + ":textures/armor/cyclops_suit.png";
            }
            boolean dark = Boolean.TRUE.equals(
                DistExecutor.unsafeCallWhenOn(Dist.CLIENT, () -> () -> PhoenixFiveClient.isDarkPhoenix(wearer)));
            return dark
                ? (XGeneration.ID + ":textures/armor/dark_phoenix_cyclops.png")
                : (XGeneration.ID + ":textures/armor/phoenix_cyclops_full.png");
        }

        @Override
        public void appendHoverText(ItemStack stack, Level level, List<Component> tips, TooltipFlag flag) {
            tips.add(Component.translatable("tooltip.xgeneration.cosmetic_suit_no_power").withStyle(ChatFormatting.GRAY));
            if (kind == SetKind.PHOENIX_CYCLOPS) {
                tips.add(Component.translatable("tooltip.xgeneration.phoenix_suit_morph").withStyle(ChatFormatting.AQUA));
            }
        }

        @Override
        public void initializeClient(Consumer<IClientItemExtensions> consumer) {
            consumer.accept(PhoenixCyclopsSuitClient.extensions(this));
        }
    }
}
