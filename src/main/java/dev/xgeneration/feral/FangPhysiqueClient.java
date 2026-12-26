package dev.xgeneration.feral;

import dev.xgeneration.XGeneration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Match authoritative size snapshots to the exact tracked entity and world. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
final class FangPhysiqueClient {
    private record Pending(int actor,UUID owner,boolean sized,long expires) {}
    private static final Map<UUID,Pending> PENDING=new HashMap<>();
    private static ClientLevel world;

    private FangPhysiqueClient(){}

    private static ClientLevel current(){
        var level=Minecraft.getInstance().level;
        if(level!=world){
            world=level;PENDING.clear();FangPhysique.clearClient();
        }
        return level;
    }

    static void accept(ResourceLocation dimension,int actor,UUID owner,boolean sized){
        var level=current();
        if(level==null||!level.dimension().location().equals(dimension))return;
        if(level.getEntity(actor) instanceof Player p && p.getUUID().equals(owner)){
            PENDING.remove(owner);
            FangPhysique.receive(p,sized);
        }else PENDING.put(owner,new Pending(actor,owner,sized,level.getGameTime()+40));
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e){
        if(e.phase!=TickEvent.Phase.END)return;
        var level=current();
        if(level==null)return;
        PENDING.values().removeIf(pending->{
            if(level.getEntity(pending.actor) instanceof Player p && p.getUUID().equals(pending.owner)){
                FangPhysique.receive(p,pending.sized);
                return true;
            }
            return level.getGameTime()>pending.expires;
        });
    }

    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e){
        world=null;PENDING.clear();FangPhysique.clearClient();
    }
}
