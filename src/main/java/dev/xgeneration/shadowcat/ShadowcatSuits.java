package dev.xgeneration.shadowcat;

import dev.xgeneration.XGeneration;
import dev.xgeneration.shadowcat.client.ShadowcatSuitClient;
import java.util.EnumMap;
import java.util.function.Consumer;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterials;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;

/** Wearable costumes in vanilla equipment slots, independent of the wearer's powers or skin. */
public final class ShadowcatSuits {
    public enum Style {
        CLASSIC("classic",false), NINJA("ninja",true);

        public final String key;
        private final boolean helmet;

        Style(String key,boolean helmet) {
            this.key=key;
            this.helmet=helmet;
        }
    }

    private static final DeferredRegister<Item> ITEMS=DeferredRegister.create(Registries.ITEM,XGeneration.ID);
    private static final EnumMap<Style,EnumMap<ArmorItem.Type,RegistryObject<Item>>> SUITS=new EnumMap<>(Style.class);

    static {
        for(var style:Style.values()){
            var pieces=new EnumMap<ArmorItem.Type,RegistryObject<Item>>(ArmorItem.Type.class);
            for(var type:ArmorItem.Type.values()){
                if(type==ArmorItem.Type.HELMET&&!style.helmet)continue;
                pieces.put(type,ITEMS.register("shadowcat_suit_"+style.key+"_"+type.getName(),()->new Piece(style,type)));
            }
            SUITS.put(style,pieces);
        }
    }

    private ShadowcatSuits(){}

    public static void init(IEventBus bus){ITEMS.register(bus);}

    public static void fillTab(CreativeModeTab.Output out){
        SUITS.values().forEach(pieces->pieces.values().forEach(piece->out.accept(piece.get())));
    }

    public static final class Piece extends ArmorItem {
        public final Style style;

        private Piece(Style style,Type type){
            super(ArmorMaterials.LEATHER,type,new Item.Properties());
            this.style=style;
        }

        @Override public String getArmorTexture(ItemStack stack,Entity wearer,EquipmentSlot slot,String overlay){
            return ShadowcatSuitClient.texture(style,wearer,slot);
        }

        @Override public void initializeClient(Consumer<IClientItemExtensions> consumer){
            consumer.accept(ShadowcatSuitClient.extension(this));
        }
    }
}
