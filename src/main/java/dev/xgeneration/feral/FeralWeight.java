package dev.xgeneration.feral;

import dev.xgeneration.XGeneration;
import java.util.List;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;

import net.minecraftforge.registries.ForgeRegistries;

/** Gameplay weight, not kilograms and not a proxy for claw hardness. */
public final class FeralWeight {
    static final int MAX=7;
    private static final List<TagKey<Item>> OVERRIDES=java.util.stream.IntStream.rangeClosed(1,MAX)
        .mapToObj(n->TagKey.create(Registries.ITEM,XGeneration.id("implant_weight/"+n))).toList();

    private record MaterialTag(TagKey<Item> key,int weight){}
    private static final List<MaterialTag> GROUPS=java.util.stream.Stream.of(
        "vibranium","aluminum","aluminium","titanium","magnesium","mithril","mythril",
        "tin","copper","bronze","zinc","adamantium","admantium","adamantine","netherite","uranium",
        "gold","lead","tungsten","osmium")
        .map(n->new MaterialTag(TagKey.create(Registries.ITEM,new ResourceLocation("forge","ingots/"+n)),profile(n))).toList();

    private FeralWeight(){}

    public static int weight(ResourceLocation id){
        if(id==null)return 0;
        var item=ForgeRegistries.ITEMS.getValue(id);
        var holder=item==null?null:item.builtInRegistryHolder();
        if(holder!=null){
            for(int n=MAX;n>=1;n--)if(holder.is(OVERRIDES.get(n-1)))return n;
            int tagged=0;
            for(var group:GROUPS)if(holder.is(group.key))tagged=Math.max(tagged,group.weight);
            if(tagged>0)return tagged;
        }
        String material=id.getPath();
        if(material.startsWith("ingot_"))material=material.substring(6);
        if(material.endsWith("_ingot"))material=material.substring(0,material.length()-6);
        return profile(material);
    }

    private static int profile(String material){
        return switch(material){
            case "vibranium","aluminum","aluminium" -> 1;
            case "diamond","titanium","magnesium","mithril","mythril" -> 2;
            case "tin","copper","bronze","zinc" -> 3;
            case "adamantium","admantium","adamantine" -> 5;
            case "netherite","uranium" -> 6;
            case "gold","lead","tungsten","osmium" -> 7;
            default -> 4;
        };
    }

    // Forge applies this multiplier to water propulsion and vertical swimming.
    static int swimPercent(int weight){return 20-7*Math.max(0,Math.min(MAX,weight));}

    static String signedPercent(int percent){return (percent>=0?"+":"")+percent;}

    static int bonusPercent(ResourceLocation id){return bonusPercent(weight(id));}
    static int bonusPercent(int weight){return 60-4*Math.max(0,Math.min(MAX,weight));}
}