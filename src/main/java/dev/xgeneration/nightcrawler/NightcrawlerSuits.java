package dev.xgeneration.nightcrawler;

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

public final class NightcrawlerSuits {
    public enum Style {
        CLASSIC("classic",8), MODERN("modern",7), X_FORCE("x_force",8);
        public final String key;
        final int bootRow;
        Style(String key,int bootRow){this.key=key;this.bootRow=bootRow;}
    }
    private static final DeferredRegister<Item> ITEMS=DeferredRegister.create(Registries.ITEM,XGeneration.ID);
    private static final EnumMap<Style,EnumMap<ArmorItem.Type,RegistryObject<Item>>> SUITS=new EnumMap<>(Style.class);
    private static final ArmorMaterial MATERIAL=new ArmorMaterial(){
        private final ArmorMaterials base=ArmorMaterials.LEATHER;
        @Override public int getDurabilityForType(ArmorItem.Type t){
            return switch(t){case HELMET->185;case CHESTPLATE->360;case LEGGINGS->320;case BOOTS->250;};
        }
        @Override public int getDefenseForType(ArmorItem.Type t){return base.getDefenseForType(t);}
        @Override public int getEnchantmentValue(){return base.getEnchantmentValue();}
        @Override public SoundEvent getEquipSound(){return base.getEquipSound();}
        @Override public Ingredient getRepairIngredient(){return base.getRepairIngredient();}
        @Override public String getName(){return "xgeneration:nightcrawler_suit";}
        @Override public float getToughness(){return 0;}
        @Override public float getKnockbackResistance(){return 0;}
    };
    static{
        for(var style:Style.values()){
            var pieces=new EnumMap<ArmorItem.Type,RegistryObject<Item>>(ArmorItem.Type.class);
            for(var type:new ArmorItem.Type[]{ArmorItem.Type.CHESTPLATE,ArmorItem.Type.LEGGINGS,ArmorItem.Type.BOOTS}){
                pieces.put(type,ITEMS.register("nightcrawler_"+style.key+"_"+type.getName(),()->new Piece(style,type)));
            }
            SUITS.put(style,pieces);
        }
    }
    private NightcrawlerSuits(){}
    public static void init(IEventBus bus){ITEMS.register(bus);}
    public static Item piece(Style s,ArmorItem.Type t){return SUITS.get(s).get(t).get();}
    public static void fillTab(CreativeModeTab.Output out){SUITS.values().forEach(ps->ps.values().forEach(p->out.accept(p.get())));}

    public static int wearStage(ItemStack stack){
        int max=stack.getMaxDamage(); if(max<=0)return 0;
        int remaining=100*(max-stack.getDamageValue());
        return remaining<=20*max?3:remaining<=45*max?2:remaining<=75*max?1:0;
    }
    public static final class Piece extends ArmorItem {
        public final Style style;
        private Piece(Style style,Type type){super(MATERIAL,type,new Item.Properties());this.style=style;}
        @Override public String getArmorTexture(ItemStack stack,Entity wearer,EquipmentSlot slot,String overlay){
            int wear=wearStage(stack);
            return XGeneration.ID+":textures/armor/nightcrawler/"+style.key+(wear==0?"":"_wear"+wear)+".png";
        }
        @Override public void initializeClient(Consumer<IClientItemExtensions> consumer){consumer.accept(NightcrawlerSuitClient.extension(this));}
    }
}