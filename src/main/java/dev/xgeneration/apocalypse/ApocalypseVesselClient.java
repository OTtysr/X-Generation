package dev.xgeneration.apocalypse;

import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Mob;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.client.event.RenderLivingEvent;
import net.minecraftforge.client.event.RenderPlayerEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.HashMap;
import java.util.Map;

/** Render the actual host, never a second player or a reconstructed entity. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class ApocalypseVesselClient {
    private record Link(int host,long expiry) {}
    private static final Map<Integer,Link> LINKS=new HashMap<>();

    static void accept(int id,int host) {
        var level=Minecraft.getInstance().level;
        if (host<0 || level==null) LINKS.remove(id);
        else LINKS.put(id,new Link(host,level.getGameTime()+50));
    }
    @SubscribeEvent public static void reset(ClientPlayerNetworkEvent.LoggingOut event) { LINKS.clear(); }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e) {
        if (e.phase!=TickEvent.Phase.END || LINKS.isEmpty()) return;
        var level=Minecraft.getInstance().level;
        LINKS.entrySet().removeIf(pair -> level==null || level.getGameTime()>pair.getValue().expiry()
                || level.getEntity(pair.getKey())==null);
    }
    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void player(RenderPlayerEvent.Pre event) {
        var p=event.getEntity();
        Link link=LINKS.get(p.getId());
        if (link!=null && p.level().getEntity(link.host()) instanceof Mob m && m.isAlive() && p.distanceToSqr(m)<16)
            event.setCanceled(true);
    }
    @SubscribeEvent public static void hideHost(RenderLivingEvent.Pre<?,?> event) {
        if (LINKS.isEmpty()) return;
        var mc=Minecraft.getInstance();
        if (mc.player==null || !mc.options.getCameraType().isFirstPerson()) return;
        Link link=LINKS.get(mc.player.getId());
        if (link!=null && event.getEntity().getId()==link.host()) event.setCanceled(true);
    }
    @SubscribeEvent public static void hand(RenderHandEvent event) {
        var p=Minecraft.getInstance().player;
        if (p!=null && LINKS.containsKey(p.getId())) event.setCanceled(true);
    }
}
