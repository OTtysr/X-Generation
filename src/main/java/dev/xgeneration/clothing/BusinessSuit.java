package dev.xgeneration.clothing;

import dev.xgeneration.XGeneration;
import java.util.function.Consumer;
import net.minecraft.core.registries.Registries;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;

public final class BusinessSuit {
    private static final DeferredRegister<Item> ITEMS=DeferredRegister.create(Registries.ITEM,XGeneration.ID);
    private static final ArmorMaterial CLOTH=new ArmorMaterial(){
        public int getDurabilityForType(ArmorItem.Type type){return 0;}
        public int getDefenseForType(ArmorItem.Type type){return 0;}
        public int getEnchantmentValue(){return 0;}
        public SoundEvent getEquipSound(){return SoundEvents.ARMOR_EQUIP_LEATHER;}
        public Ingredient getRepairIngredient(){return Ingredient.EMPTY;}
        public String getName(){return "xgeneration:business_suit";}
        public float getToughness(){return 0;}
        public float getKnockbackResistance(){return 0;}
    };
    public static final RegistryObject<Piece> JACKET=ITEMS.register("business_suit_jacket",()->new Piece(ArmorItem.Type.CHESTPLATE));
    public static final RegistryObject<Piece> TROUSERS=ITEMS.register("business_suit_trousers",()->new Piece(ArmorItem.Type.LEGGINGS));
    public static final RegistryObject<Piece> SHOES=ITEMS.register("business_suit_shoes",()->new Piece(ArmorItem.Type.BOOTS));
    private BusinessSuit(){}
    public static void register(IEventBus bus){ITEMS.register(bus);}
    public static void fillTab(CreativeModeTab.Output out){out.accept(JACKET.get());out.accept(TROUSERS.get());out.accept(SHOES.get());}
    static String texture(EquipmentSlot slot,boolean slim){
        return XGeneration.ID+":textures/armor/business_suit/"+switch(slot){
            case CHEST -> slim?"jacket_slim.png":"jacket.png";
            case LEGS -> "trousers.png";
            case FEET -> "shoes.png";
            default -> throw new IllegalArgumentException("Invalid business suit slot "+slot);
        };
    }
    public static final class Piece extends ArmorItem{
        private Piece(Type type){super(CLOTH,type,new Properties().stacksTo(1));}
        @Override public String getArmorTexture(ItemStack stack,Entity wearer,EquipmentSlot slot,String overlay){
            return texture(slot,BusinessSuitClient.slim(wearer));
        }
        @Override public void initializeClient(Consumer<IClientItemExtensions> consumer){
            consumer.accept(BusinessSuitClient.extension());
        }
    }
}
