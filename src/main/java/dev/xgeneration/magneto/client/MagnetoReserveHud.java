package dev.xgeneration.magneto.client;

import dev.xgeneration.HudEnergyAnchor;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.PalladiumConfig;
import net.threetag.palladium.client.screen.AbilityBarRenderer;

/** The balance remains visible even at zero or full; held metal isn't counted twice. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class MagnetoReserveHud {
    private static final int WIDTH=6;
    private MagnetoReserveHud(){}
    @SubscribeEvent public static void render(RenderGuiOverlayEvent.Post event){
        if(event.getOverlay()!=VanillaGuiOverlay.HOTBAR.type())return;
        var mc=Minecraft.getInstance();var p=mc.player;
        if(p==null||mc.level==null||mc.options.hideGui||mc.screen!=null)return;
        int capacity=MagnetoReserveClient.capacity(p);
        if(capacity==0)return;
        var corner=PalladiumConfig.Client.ABILITY_BAR_POSITION.get();
        if(corner==AbilityBarRenderer.Position.HIDDEN)return;
        int value=MagnetoReserveClient.amount(p);
        int sw=event.getWindow().getGuiScaledWidth(),sh=event.getWindow().getGuiScaledHeight();
        boolean top=corner==AbilityBarRenderer.Position.TOP_LEFT||corner==AbilityBarRenderer.Position.TOP_RIGHT;
        int h=Math.min(77,sh-52);
        if(h<10)return;
        int y=top?30:sh-29-h,bottom=y+h;
        // rightX needs the whole outlined rectangle for overlap tests, not only the interior fill.
        int left=HudEnergyAnchor.rightX(sw,sh,y-1,h+2,WIDTH+2,sw-34),x=left+1;
        var g=event.getGuiGraphics();
        g.fill(left,y-1,x+WIDTH+1,bottom+1,0xdd89637b);
        g.fill(x,y,x+WIDTH,bottom,0xea251923);
        if(value>0){
            int fill=Math.max(1,Math.round(h*(value/(float)capacity)));
            g.fillGradient(x,bottom-fill,x+WIDTH,bottom,0xfff2c7de,0xff964d79);
            g.fill(x,bottom-fill,x+WIDTH,bottom-fill+1,0xffffe3f1);
        }
    }
}
