package dev.xgeneration.quicksilver;

import dev.xgeneration.XGeneration;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.Level;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import net.threetag.palladium.power.PowerUtil;
import net.threetag.palladium.power.SuperpowerUtil;

import java.util.List;

/**
 * Core Quicksilver registry:
 *  - Optional Quicksilver Goggles ArmorItem (rests on forehead at low speed, slides over eyes at high speed / Bullet Time)
 *  - 4 Speed Gears (NORMAL / DASH / SONIC / SUPERSONIC) and 0-100 Momentum energy
 *  - Custom sonic_impact damage type
 */
public final class Quicksilver {
    public static final ResourceKey<DamageType> SONIC_DAMAGE =
        ResourceKey.create(Registries.DAMAGE_TYPE, XGeneration.id("sonic_impact"));

    private static final DeferredRegister<Item> ITEMS =
        DeferredRegister.create(ForgeRegistries.ITEMS, XGeneration.ID);

    public static final RegistryObject<Item> GOGGLES = ITEMS.register("quicksilver_goggles",
        () -> new QuicksilverGogglesItem(new Item.Properties().stacksTo(1)));

    public static final float MAX_MOMENTUM = 100.0f;

    /**
     * Four selectable speed gears so indoor precision and supersonic traversal both feel effortless.
     */
    public enum Gear {
        NORMAL(0, "normal", 0.00, 0.0f, false, false, 0.0f, 0.0f),
        DASH(1, "dash", 0.085, 0.50f, false, false, 1.5f, 1.0f),
        SONIC(2, "sonic", 0.175, 0.75f, true, true, 3.0f, 1.35f),
        SUPERSONIC(3, "supersonic", 0.275, 1.00f, true, true, 4.8f, 1.75f);

        public final int tier;
        public final String id;
        public final double speedBonus;
        public final float stepBonus;
        public final boolean waterRun;
        public final boolean wallRun;
        public final float momentumPerTick;
        public final float impactScale;

        Gear(int tier, String id, double speedBonus, float stepBonus, boolean waterRun, boolean wallRun,
             float momentumPerTick, float impactScale) {
            this.tier = tier;
            this.id = id;
            this.speedBonus = speedBonus;
            this.stepBonus = stepBonus;
            this.waterRun = waterRun;
            this.wallRun = wallRun;
            this.momentumPerTick = momentumPerTick;
            this.impactScale = impactScale;
        }

        public Gear step(int delta) {
            Gear[] all = values();
            return all[Math.floorMod(ordinal() + delta, all.length)];
        }

        public static Gear byOrdinal(int idx) {
            Gear[] all = values();
            return all[Mth.clamp(idx, 0, all.length - 1)];
        }

        public Component label() {
            return Component.translatable("hud.xgeneration.quicksilver.gear." + id);
        }
    }

    private Quicksilver() {}

    public static void init(IEventBus bus) {
        ITEMS.register(bus);
        QuicksilverAbility.init(bus);
    }

    public static void fillTab(CreativeModeTab.Output out) {
        out.accept(GOGGLES.get());
    }

    public static boolean worn(LivingEntity entity) {
        if (entity == null) return false;
        var id = XGeneration.id("quicksilver");
        return PowerUtil.hasPower(entity, id) || SuperpowerUtil.getSuperpowerIds(entity).contains(id);
    }

    public static boolean hasGoggles(LivingEntity entity) {
        return entity != null && entity.getItemBySlot(EquipmentSlot.HEAD).is(GOGGLES.get());
    }

    private static final ArmorMaterial GOGGLES_MATERIAL = new ArmorMaterial() {
        @Override public int getDurabilityForType(ArmorItem.Type type) { return 0; }
        @Override public int getDefenseForType(ArmorItem.Type type) { return 1; }
        @Override public int getEnchantmentValue() { return 14; }
        @Override public SoundEvent getEquipSound() { return SoundEvents.ARMOR_EQUIP_LEATHER; }
        @Override public Ingredient getRepairIngredient() { return Ingredient.EMPTY; }
        @Override public String getName() { return XGeneration.ID + ":quicksilver_goggles"; }
        @Override public float getToughness() { return 0.0f; }
        @Override public float getKnockbackResistance() { return 0.0f; }
    };

    /**
     * Optional speedster goggles & headphones.
     * Extends ArmorItem with empty vanilla armor texture so QuicksilverClient.HeadgearRenderLayer
     * draws the fitted 3D goggles + headphones directly onto the player's own head without hiding skin/hair.
     */
    public static final class QuicksilverGogglesItem extends ArmorItem {
        public QuicksilverGogglesItem(Properties props) {
            super(GOGGLES_MATERIAL, Type.HELMET, props);
        }

        @Override
        public boolean isDamageable(ItemStack stack) {
            return false;
        }

        @Override
        public String getArmorTexture(ItemStack stack, Entity entity, EquipmentSlot slot, String type) {
            return XGeneration.ID + ":textures/armor/empty.png";
        }

        @Override
        public void appendHoverText(ItemStack stack, Level level, List<Component> tip, TooltipFlag flag) {
            tip.add(Component.translatable("tooltip.xgeneration.quicksilver_goggles").withStyle(ChatFormatting.AQUA));
        }
    }
}
