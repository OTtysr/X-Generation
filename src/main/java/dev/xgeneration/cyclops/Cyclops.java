package dev.xgeneration.cyclops;

import dev.xgeneration.XGeneration;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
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
 * Core Cyclops registry, Ruby Quartz Visor equipment, 4-gear aperture tuning, and 0-100 heat cooldown formula.
 */
public final class Cyclops {
    public static final ResourceLocation POWER_ID = XGeneration.id("cyclops");
    public static final ResourceKey<DamageType> OPTIC_DAMAGE =
        ResourceKey.create(Registries.DAMAGE_TYPE, XGeneration.id("optic_force"));

    private static final DeferredRegister<Item> ITEMS =
        DeferredRegister.create(ForgeRegistries.ITEMS, XGeneration.ID);

    public static final RegistryObject<Item> VISOR = ITEMS.register("ruby_quartz_visor",
        () -> new RubyQuartzVisorItem(new Item.Properties().stacksTo(1)));

    public static final float MAX_HEAT = 100.0f;
    public static final int OVERHEAT_COOLDOWN_TICKS = 100; // Exact 5.0 seconds at 100 heat

    /**
     * Four selectable aperture gears:
     * Lower gear => longer duration, faster response/cadence, lower damage, no recoil, near-zero heat.
     * Higher gear => shorter burst, heavier cadence, higher damage/width, strong recoil, rapid heat buildup.
     */
    public enum Gear {
        P25(25, 80, 3, 0, 2.5f, 0.20f, 0.32f, 0.00f, 2.0f / 20.0f, 34.0, 1.35f),
        P50(50, 52, 4, 0, 5.5f, 0.36f, 0.58f, 0.03f, 15.0f / 20.0f, 40.0, 1.15f),
        P75(75, 34, 5, 2, 10.5f, 0.58f, 0.92f, 0.11f, 36.0f / 20.0f, 44.0, 0.95f),
        P100(100, 22, 5, 4, 18.0f, 0.95f, 1.35f, 0.24f, 82.0f / 20.0f, 48.0, 0.78f);

        public final int percent;
        public final int maxDurationTicks;
        public final int hitIntervalTicks;
        public final int windupTicks;
        public final float damagePerHit;
        public final float beamRadius;
        public final float knockback;
        public final float recoilPerTick;
        public final float heatPerTick;
        public final double range;
        public final float soundPitch;

        Gear(int percent, int maxDurationTicks, int hitIntervalTicks, int windupTicks,
             float damagePerHit, float beamRadius, float knockback, float recoilPerTick,
             float heatPerTick, double range, float soundPitch) {
            this.percent = percent;
            this.maxDurationTicks = maxDurationTicks;
            this.hitIntervalTicks = hitIntervalTicks;
            this.windupTicks = windupTicks;
            this.damagePerHit = damagePerHit;
            this.beamRadius = beamRadius;
            this.knockback = knockback;
            this.recoilPerTick = recoilPerTick;
            this.heatPerTick = heatPerTick;
            this.range = range;
            this.soundPitch = soundPitch;
        }

        public Gear step(int delta) {
            Gear[] all = values();
            return all[Math.floorMod(ordinal() + delta, all.length)];
        }

        public static Gear byOrdinal(int idx) {
            Gear[] all = values();
            return all[Mth.clamp(idx, 0, all.length - 1)];
        }
    }

    private Cyclops() {}

    public static void init(IEventBus bus) {
        ITEMS.register(bus);
        CyclopsSuits.init(bus);
        CyclopsAbility.init(bus);
    }

    public static void fillTab(CreativeModeTab.Output out) {
        out.accept(VISOR.get());
        CyclopsSuits.fillTab(out);
    }

    public static boolean worn(LivingEntity entity) {
        if (entity == null) return false;
        var id = XGeneration.id("cyclops");
        return PowerUtil.hasPower(entity, id) || SuperpowerUtil.getSuperpowerIds(entity).contains(id);
    }

    public static boolean hasVisor(LivingEntity entity) {
        if(entity==null)return false;
        var head=entity.getItemBySlot(EquipmentSlot.HEAD);
        return head.is(VISOR.get())||CyclopsSuits.integratedVisor(head);
    }

    /** When Cyclops gene is active without the Ruby Quartz Visor equipped, eyes stay forced shut. */
    public static boolean eyesClosed(LivingEntity entity) {
        return worn(entity) && !hasVisor(entity);
    }

    /** Maps current visor heat (0..100) to next laser cooldown in ticks; heat >= 100 is always exactly 100 ticks (5.0s). */
    public static int cooldownForHeat(float heat) {
        float h = Mth.clamp(heat, 0.0f, MAX_HEAT);
        if (h >= MAX_HEAT - 0.001f) {
            return OVERHEAT_COOLDOWN_TICKS;
        }
        return Mth.clamp(Math.round(6.0f + 94.0f * (float) Math.pow(h / MAX_HEAT, 1.35)), 6, OVERHEAT_COOLDOWN_TICKS);
    }

    private static final ArmorMaterial VISOR_MATERIAL = new ArmorMaterial() {
        @Override public int getDurabilityForType(ArmorItem.Type type) { return 0; }
        @Override public int getDefenseForType(ArmorItem.Type type) { return 2; }
        @Override public int getEnchantmentValue() { return 12; }
        @Override public SoundEvent getEquipSound() { return SoundEvents.ARMOR_EQUIP_IRON; }
        @Override public Ingredient getRepairIngredient() { return Ingredient.EMPTY; }
        @Override public String getName() { return XGeneration.ID + ":ruby_quartz_visor"; }
        @Override public float getToughness() { return 0.5f; }
        @Override public float getKnockbackResistance() { return 0.0f; }
    };

    /**
     * Extends ArmorItem so vanilla CustomHeadLayer never renders a floating 2D item sprite on the head.
     * Vanilla HumanoidArmorLayer receives an empty transparent texture while CyclopsClient.VisorRenderLayer
     * draws the fitted 3D ruby-quartz visor directly on the player's own head.
     */
    public static final class RubyQuartzVisorItem extends ArmorItem {
        public RubyQuartzVisorItem(Properties props) {
            super(VISOR_MATERIAL, Type.HELMET, props);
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
            tip.add(Component.translatable("tooltip.xgeneration.ruby_quartz_visor").withStyle(ChatFormatting.GRAY));
        }
    }
}
