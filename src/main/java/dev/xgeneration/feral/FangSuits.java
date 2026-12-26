package dev.xgeneration.feral;

import dev.xgeneration.XGeneration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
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

/** The two cloth outfits use ordinary Forge equipment slots, with no headpiece. */
public final class FangSuits {
    public enum Style {
        FIRST("first"), CLASSIC_90("classic90");
        public final String key;
        Style(String key){this.key=key;}
    }

    private static final DeferredRegister<Item> ITEMS=DeferredRegister.create(Registries.ITEM,XGeneration.ID);
    private static final List<RegistryObject<Item>> PIECES=new ArrayList<>();
    static {
        for(Style style:Style.values()){
            for(ArmorItem.Type type:List.of(ArmorItem.Type.CHESTPLATE,ArmorItem.Type.LEGGINGS,ArmorItem.Type.BOOTS)){
                PIECES.add(ITEMS.register("fang_suit_"+style.key+"_"+type.getName(),()->new Piece(style,type)));
            }
        }
    }

    private FangSuits(){}

    public static void register(IEventBus bus){ITEMS.register(bus);}
    public static void fillTab(CreativeModeTab.Output output){PIECES.forEach(piece->output.accept(piece.get()));}

    public static ResourceLocation texture(Style style){
        return XGeneration.id("textures/entity/fang/suits/authored/"+style.key+".png");
    }

    public static final class Piece extends ArmorItem {
        public final Style style;

        private Piece(Style style,Type type){
            super(ArmorMaterials.LEATHER,type,new Item.Properties());
            this.style=style;
        }

        @Override public String getArmorTexture(ItemStack stack,Entity wearer,EquipmentSlot slot,String overlay){
            return texture(style).toString();
        }

        @Override public void initializeClient(Consumer<IClientItemExtensions> consumer){
            // Resolve the style only from the finished equipped stack, not during super().
            consumer.accept(FangSuitClient.extension());
        }
    }
}
