package dev.xgeneration.magneto.client;

import dev.xgeneration.XGeneration;
import dev.xgeneration.magneto.MagnetoPreview;
import dev.xgeneration.magneto.MagnetoReserveSync;
import java.lang.ref.WeakReference;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.power.PowerUtil;

/** Read-only mirror bound to the actual local player and world. No predictions or value-setting actions. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class MagnetoReserveClient {
    private static WeakReference<Player> owner=new WeakReference<>(null), requested=new WeakReference<>(null);
    private static int balance,limit;
    private MagnetoReserveClient(){}
    public static void accept(ResourceLocation dimension,int id,UUID uuid,int value,int capacity){
        var mc=Minecraft.getInstance();var p=mc.player;
        if(p==null||p.level()!=mc.level||p.getId()!=id||!p.getUUID().equals(uuid)
                ||!p.level().dimension().location().equals(dimension)
                ||(capacity!=0&&capacity!=300&&capacity!=600)||value<0||value>capacity)return;
        owner=new WeakReference<>(p);balance=value;limit=capacity;
    }
    private static boolean current(Player p){
        var mc=Minecraft.getInstance();
        return p!=null&&p==owner.get()&&p==mc.player&&p.level()==mc.level&&p.isAlive()&&!p.isSpectator()
            &&PowerUtil.hasPower(p,MagnetoPreview.POWER_ID);
    }
    public static int amount(Player p){return current(p)?balance:0;}
    public static int capacity(Player p){return current(p)?limit:0;}
    public static boolean positive(Player p){return amount(p)>0;}
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e){
        if(e.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();var p=mc.player;
        if(p==null||p.level()!=mc.level){owner.clear();requested.clear();balance=limit=0;return;}
        if(mc.getConnection()!=null && requested.get()!=p && p.isAlive() && !p.isSpectator()
                &&PowerUtil.hasPower(p,MagnetoPreview.POWER_ID)){
            requested=new WeakReference<>(p);
            if(owner.get()!=p || limit==0)MagnetoReserveSync.requestOwnerSnapshot();
        }
    }
}
