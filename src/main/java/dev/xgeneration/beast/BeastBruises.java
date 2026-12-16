package dev.xgeneration.beast;

import dev.xgeneration.XGeneration;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.resources.ResourceLocation;

/** Health-only skin variants of the furred forms; armor still occludes the skin naturally. */
public final class BeastBruises {
    private static final ResourceLocation[][][] SKINS=new ResourceLocation[2][2][4];
    static {
        for(int form=0;form<2;form++)for(int model=0;model<2;model++)for(int stage=0;stage<4;stage++){
            String name=(form==1?"gray_":"")+(model==1?"slim":"classic");
            SKINS[form][model][stage]=XGeneration.id("textures/entity/beast/"+name+(stage==0?"":"_wounds_"+stage)+".png");
        }
    }
    private BeastBruises(){}
    public static int stage(float health,float maxHealth){
        if(maxHealth<=0f||health>=maxHealth-.001f)return 0;
        float ratio=health/maxHealth;
        return ratio<=.40f?3:ratio<=.72f?2:1;
    }
    public static ResourceLocation skin(AbstractClientPlayer player){
        return SKINS[Beast.gray(player)?1:0]["slim".equals(player.getModelName())?1:0]
            [stage(player.getHealth(),player.getMaxHealth())];
    }
}
