package dev.xgeneration;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.threetag.palladium.PalladiumConfig;
import net.threetag.palladium.client.screen.AbilityBarRenderer;
import net.threetag.palladium.client.screen.AbilityBarRenderer.Position;

/** Shared right-side anchor for vertical X-Generation gauges, in scaled GUI pixels. */
public final class HudEnergyAnchor {
    private static final int OUTER_INSET=9;
    private static final int STACK_WIDTH=24, FULL_HEIGHT=112, COMPACT_HEIGHT=24;
    private static final int FULL_TOP=27, FULL_BOTTOM_INSET=139;
    private static final int INDICATOR_WIDTH=52, INDICATOR_HEIGHT=28;

    private HudEnergyAnchor() {}

    /**
     * Returns the left X of the outermost pixel of the primary bar. Keep Y and
     * style unchanged; pass the displayed rectangle including any frame/rim.
     */
    public static int rightX(int sw,int sh,int y,int h,int w,int legacyX){
        var mc=Minecraft.getInstance();
        var position=PalladiumConfig.Client.ABILITY_BAR_POSITION.get();
        var selected=AbilityBarRenderer.getSelectedList();
        boolean live=mc.player!=null&&!mc.options.hideGui&&selected!=null;
        if(position==Position.TOP_RIGHT&&mc.options.renderDebug)live=false;
        if(position==Position.BOTTOM_RIGHT&&mc.screen instanceof ChatScreen)position=Position.TOP_RIGHT;
        boolean compact=selected!=null&&selected.simple&&AbilityBarRenderer.getAbilityLists().size()<=1;
        return rightXForLayout(sw,sh,y,h,w,legacyX,position,live,compact);
    }

    /**
     * Pure form for renderer regression checks. Full lists draw all five
     * frames even when a slot has no ability. Compact draws just one icon.
     */
    public static int rightXForLayout(int sw,int sh,int y,int h,int w,int legacyX,
                                     Position position,boolean visible,boolean compact){
        int maxX=Math.max(0,sw-Math.max(0,w)-1);
        int outer=Math.max(0,Math.min(sw-OUTER_INSET,maxX));
        int inset=Math.max(0,Math.min(legacyX,maxX));
        if(!visible||h<=0||w<=0||(position!=Position.TOP_RIGHT&&position!=Position.BOTTOM_RIGHT))return outer;

        boolean top=position==Position.TOP_RIGHT;
        if(!compact&&intersects(outer,y,w,h,sw-INDICATOR_WIDTH,top?0:sh-INDICATOR_HEIGHT,
                                INDICATOR_WIDTH,INDICATOR_HEIGHT))return inset;
        int stackTop=compact?(top?0:sh-COMPACT_HEIGHT):(top?FULL_TOP:sh-FULL_BOTTOM_INSET);
        int stackHeight=compact?COMPACT_HEIGHT:FULL_HEIGHT;
        // Palladium overlays a continuous painted border around the 18px
        // slots, including the gaps between icons. Use its full sprite size.
        return intersects(outer,y,w,h,sw-STACK_WIDTH,stackTop,STACK_WIDTH,stackHeight)?inset:outer;
    }

    // Strict rectangle overlap: abutting pixels do not force an unnecessary shift.
    private static boolean intersects(int x,int y,int w,int h,int u,int v,int aw,int ah){
        return x<u+aw&&x+w>u&&y<v+ah&&y+h>v;
    }
}
