package dev.xgeneration.cyclops;

import dev.xgeneration.XGeneration;
import java.util.EnumMap;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvent;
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
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;

public final class CyclopsSuits {
    public enum Style {
        CLASSIC("classic"), ASTONISHING("astonishing"), GOLD_X("gold_x");
        public final String key;
        Style(String key){this.key=key;}
    }
    private static final DeferredRegister<Item> ITEMS=DeferredRegister.create(Registries.ITEM,XGeneration.ID);
    private static final EnumMap<Style,EnumMap<ArmorItem.Type,RegistryObject<Item>>> SUITS=new EnumMap<>(Style.class);
    private static final ArmorMaterial MATERIAL=new ArmorMaterial(){
        private final ArmorMaterials base=ArmorMaterials.LEATHER;
        @Override public int getDurabilityForType(ArmorItem.Type type){
            return switch(type){case HELMET->185;case CHESTPLATE->360;case LEGGINGS->320;case BOOTS->250;};
        }
        @Override public int getDefenseForType(ArmorItem.Type type){return type==ArmorItem.Type.HELMET?2:base.getDefenseForType(type);}
        @Override public int getEnchantmentValue(){return base.getEnchantmentValue();}
        @Override public SoundEvent getEquipSound(){return base.getEquipSound();}
        @Override public Ingredient getRepairIngredient(){return base.getRepairIngredient();}
        @Override public String getName(){return "xgeneration:cyclops_suit";}
        @Override public float getToughness(){return 0;}
        @Override public float getKnockbackResistance(){return 0;}
    };
    static {
        for(var style:Style.values()){
            var pieces=new EnumMap<ArmorItem.Type,RegistryObject<Item>>(ArmorItem.Type.class);
            for(var type:ArmorItem.Type.values())
                pieces.put(type,ITEMS.register("cyclops_"+style.key+"_"+type.getName(),()->new Piece(style,type)));
            SUITS.put(style,pieces);
        }
    }
    private CyclopsSuits(){}
    static void init(IEventBus bus){
        ITEMS.register(bus);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(CyclopsSuits::migrateLegacySuit);
    }
    private static void migrateLegacySuit(net.minecraftforge.registries.MissingMappingsEvent e){
        for(var mapping:e.getMappings(Registries.ITEM,XGeneration.ID)){
            for(var type:ArmorItem.Type.values()){
                if(mapping.getKey().equals(XGeneration.id("cyclops_"+type.getName()))){
                    mapping.remap(piece(Style.CLASSIC,type));
                    break;
                }
            }
        }
    }
    public static Item piece(Style style,ArmorItem.Type type){return SUITS.get(style).get(type).get();}
    static void fillTab(CreativeModeTab.Output out){SUITS.values().forEach(ps->ps.values().forEach(p->out.accept(p.get())));}
    public static boolean integratedVisor(ItemStack stack){
        return stack.getItem() instanceof Piece p&&p.getType()==ArmorItem.Type.HELMET;
    }
    public static int wearStage(ItemStack stack){
        int max=stack.getMaxDamage();if(max<=0)return 0;
        int left=(max-stack.getDamageValue())*100;
        return left<=20*max?3:left<=45*max?2:left<=75*max?1:0;
    }
    public static final class Piece extends ArmorItem{
        public final Style style;
        private Piece(Style style,Type type){super(MATERIAL,type,new Item.Properties());this.style=style;}
        @Override public String getArmorTexture(ItemStack stack,Entity wearer,EquipmentSlot slot,String overlay){
            int wear=wearStage(stack);
            String atlas=style==Style.CLASSIC&&getType()!=Type.HELMET?"cyclops_suit":"cyclops/"+style.key;
            return XGeneration.ID+":textures/armor/"+atlas+(wear==0?"":"_wear"+wear)+".png";
        }
        @Override public void initializeClient(Consumer<IClientItemExtensions> sink){sink.accept(CyclopsSuitClient.extension(this));}
        @Override public void appendHoverText(ItemStack stack,Level level,List<Component> tip,TooltipFlag flag){
            if(integratedVisor(stack))
                tip.add(Component.translatable("tooltip.xgeneration.ruby_quartz_visor").withStyle(ChatFormatting.GRAY));
        }
    }
    /** Classic's close-fit donor geometry replaces the skin's raised jacket and sleeves. */
    public static boolean isClassicChest(ItemStack stack) {
        return stack.is(piece(Style.CLASSIC, ArmorItem.Type.CHESTPLATE));
    }
}