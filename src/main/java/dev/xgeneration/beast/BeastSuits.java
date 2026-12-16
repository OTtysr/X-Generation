package dev.xgeneration.beast;

import dev.xgeneration.XGeneration;
import java.util.EnumMap;
import java.util.function.Consumer;
import net.minecraft.core.registries.Registries;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.ArmorMaterials;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;

public final class BeastSuits {
    public enum Style {
        X_SUIT("x_suit"), LAB_COAT("lab_coat"), FIELD_TROUSERS("field_trousers");
        final String key;
        Style(String key){this.key=key;}
    }

    private static final DeferredRegister<Item> ITEMS=DeferredRegister.create(Registries.ITEM,XGeneration.ID);
    private static final EnumMap<Style,EnumMap<ArmorItem.Type,RegistryObject<Item>>> SUITS=new EnumMap<>(Style.class);
    static{
        for(Style style:Style.values()){
            var pieces=new EnumMap<ArmorItem.Type,RegistryObject<Item>>(ArmorItem.Type.class);
            var material=new Material(style);
            for(var type:ArmorItem.Type.values()){
                if(style==Style.FIELD_TROUSERS&&type!=ArmorItem.Type.LEGGINGS)continue;
                if(style==Style.X_SUIT&&type==ArmorItem.Type.HELMET)continue;
                if(style==Style.LAB_COAT&&type!=ArmorItem.Type.CHESTPLATE&&type!=ArmorItem.Type.HELMET)continue;
                pieces.put(type,ITEMS.register("beast_"+style.key+"_"+type.getName(),()->new Piece(style,type,material)));
            }
            SUITS.put(style,pieces);
        }
    }
    private record Material(Style style) implements ArmorMaterial {
        @Override public int getDurabilityForType(ArmorItem.Type type){
            return switch(type){case HELMET -> 84;case CHESTPLATE -> style==Style.X_SUIT?228:132;case LEGGINGS -> style==Style.FIELD_TROUSERS?110:204;case BOOTS -> 144;};
        }
        @Override public int getDefenseForType(ArmorItem.Type type){
            return switch(type){case HELMET -> 0;case CHESTPLATE -> style==Style.X_SUIT?3:1;case LEGGINGS -> style==Style.FIELD_TROUSERS?1:2;case BOOTS -> 1;};
        }
        @Override public int getEnchantmentValue(){return ArmorMaterials.LEATHER.getEnchantmentValue();}
        @Override public SoundEvent getEquipSound(){return ArmorMaterials.LEATHER.getEquipSound();}
        @Override public Ingredient getRepairIngredient(){return ArmorMaterials.LEATHER.getRepairIngredient();}
        @Override public String getName(){return "xgeneration:beast_"+style.key;}
        @Override public float getToughness(){return 0;}
        @Override public float getKnockbackResistance(){return 0;}
    }

    private BeastSuits(){}
    public static void init(IEventBus bus){
        ITEMS.register(bus);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(BeastSuits::remapGlasses);
    }
    private static void remapGlasses(net.minecraftforge.registries.MissingMappingsEvent event){
        for(var mapping:event.getMappings(Registries.ITEM,XGeneration.ID))
            if(mapping.getKey().equals(XGeneration.id("beast_x_suit_helmet")))
                mapping.remap(SUITS.get(Style.LAB_COAT).get(ArmorItem.Type.HELMET).get());
    }
    public static void fillTab(CreativeModeTab.Output out){SUITS.values().forEach(ps->ps.values().forEach(p->out.accept(p.get())));}
    public static boolean is(ItemStack stack,Style style){return stack.getItem() instanceof Piece piece&&piece.style==style;}
    public static boolean glasses(ItemStack stack){return stack.getItem() instanceof Piece piece&&piece.getEquipmentSlot()==EquipmentSlot.HEAD;}
    public static int wearStage(ItemStack stack){
        float worn=stack.getDamageValue()/(float)Math.max(1,stack.getMaxDamage());
        return worn>=.80f?3:worn>=.55f?2:worn>=.25f?1:0;
    }
    public static final class Piece extends ArmorItem {
        public final Style style;
        private Piece(Style style,Type type,ArmorMaterial material){super(material,type,new Item.Properties());this.style=style;}
        @Override public void appendHoverText(ItemStack stack,net.minecraft.world.level.Level level,
            java.util.List<net.minecraft.network.chat.Component> lines,net.minecraft.world.item.TooltipFlag flag){
            super.appendHoverText(stack,level,lines,flag);
            if(style==Style.LAB_COAT)lines.add(net.minecraft.network.chat.Component.translatable(
                "item.xgeneration.beast_lab_coat.set_bonus").withStyle(net.minecraft.ChatFormatting.AQUA));
        }
        @Override public boolean isValidRepairItem(ItemStack stack,ItemStack material){
            return glasses(stack)?material.is(net.minecraft.world.item.Items.GOLD_NUGGET):super.isValidRepairItem(stack,material);
        }
        @Override public String getArmorTexture(ItemStack stack,Entity wearer,EquipmentSlot slot,String overlay){
            boolean slim=BeastSuitsClient.slim(wearer);
            int wear=wearStage(stack);
            String section=slot==EquipmentSlot.FEET?"_boots":slot==EquipmentSlot.LEGS?"_legs":"";
            return XGeneration.ID+":textures/models/armor/beast_"+style.key+(slim?"_slim":"_classic")
                +section+(wear==0?"":"_wear"+wear)+".png";
        }
        @Override public void initializeClient(Consumer<IClientItemExtensions> consumer){consumer.accept(BeastSuitsClient.extension(this));}
    }
}