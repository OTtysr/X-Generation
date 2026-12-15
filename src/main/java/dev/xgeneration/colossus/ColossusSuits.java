package dev.xgeneration.colossus;

import dev.xgeneration.XGeneration;
import java.util.EnumMap;
import java.util.function.Consumer;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.ArmorMaterials;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;

public final class ColossusSuits {
    private static final DeferredRegister<Item> ITEMS=DeferredRegister.create(Registries.ITEM,XGeneration.ID);
    private static final EnumMap<Style,EnumMap<ArmorItem.Type,RegistryObject<Item>>> SUITS=new EnumMap<>(Style.class);
    private static final ArmorMaterial MATERIAL=new ArmorMaterial(){
        private final ArmorMaterials base=ArmorMaterials.LEATHER;
        @Override public int getDurabilityForType(ArmorItem.Type t){
            return switch(t){case HELMET->185;case CHESTPLATE->360;case LEGGINGS->320;case BOOTS->250;};
        }
        @Override public int getDefenseForType(ArmorItem.Type t){return base.getDefenseForType(t);}
        @Override public int getEnchantmentValue(){return base.getEnchantmentValue();}
        @Override public net.minecraft.sounds.SoundEvent getEquipSound(){return base.getEquipSound();}
        @Override public net.minecraft.world.item.crafting.Ingredient getRepairIngredient(){return base.getRepairIngredient();}
        @Override public String getName(){return "xgeneration:colossus_suit";}
        @Override public float getToughness(){return 0;}
        @Override public float getKnockbackResistance(){return 0;}
    };
    public enum Style {
        CLASSIC("classic"), NAVY_SASH("navy_sash"), MODERN("modern"), PHOENIX("phoenix"), FILM("film");
        public final String key;
        Style(String key){this.key=key;}
    }
    static {
        for(var style:Style.values()){
            var pieces=new EnumMap<ArmorItem.Type,RegistryObject<Item>>(ArmorItem.Type.class);
            for(var type:ArmorItem.Type.values()){
                if(type==ArmorItem.Type.HELMET)continue;
                pieces.put(type,ITEMS.register("colossus_"+style.key+"_"+type.getName(),()->new Piece(style,type)));
            }
            SUITS.put(style,pieces);
        }
    }
    private ColossusSuits(){}
    public static void init(IEventBus bus){ITEMS.register(bus);}
    public static Item piece(Style s,ArmorItem.Type t){return SUITS.get(s).get(t).get();}
    public static void fillTab(CreativeModeTab.Output out){SUITS.values().forEach(ps->ps.values().forEach(p->out.accept(p.get())));}

    public static final class Piece extends ArmorItem {
        public final Style style;
        private Piece(Style style,Type type){super(MATERIAL,type,new Item.Properties());this.style=style;}
        @Override public String getArmorTexture(ItemStack stack,Entity wearer,EquipmentSlot slot,String overlay){
            return XGeneration.ID+":textures/armor/colossus/"+style.key+".png";
        }
        @Override public void initializeClient(Consumer<IClientItemExtensions> consumer){consumer.accept(ColossusSuitClient.extension(this));}
    }
}
