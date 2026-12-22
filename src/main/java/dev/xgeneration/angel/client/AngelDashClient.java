package dev.xgeneration.angel.client;

import dev.xgeneration.XGeneration;
import dev.xgeneration.angel.AngelCombat;
import dev.xgeneration.angel.AngelCombatNetwork;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Follows the server's collision-resolved foot positions by ordinary travel; never sets the player position. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class AngelDashClient {
    private AngelDashClient(){}
    private static LocalPlayer owner;
    private static long newest=Long.MIN_VALUE,active=Long.MIN_VALUE,lastUpdate;
    private static boolean ending;
    private static Vec3 target=Vec3.ZERO,lastStep=Vec3.ZERO;
    public static void accept(LocalPlayer p,long token,int stage,Vec3 pos){
        if(p==null || p!=Minecraft.getInstance().player || stage<0 || stage>2 ||
                !Double.isFinite(pos.x)||!Double.isFinite(pos.y)||!Double.isFinite(pos.z))return;
        if(owner!=p){clear();owner=p;}
        if(stage==0){
            if(token<=newest)return;newest=active=token;ending=false;lastStep=Vec3.ZERO;
        }else if(token!=active) return;
        target=pos;ending=stage==2;lastUpdate=p.tickCount;
        if(ending && !AngelCombat.authorized(p))finish();
    }
    public static boolean owns(LocalPlayer p){return p==owner&&active!=Long.MIN_VALUE;}
    public static Vec3 motion(LocalPlayer p,Vec3 ordinary){
        if(!owns(p))return ordinary;
        Vec3 diff=target.subtract(p.position());
        // Multiple snapshots may arrive at once. Even then do not jump or cut a wall.
        double n=diff.length();return n>1.90?diff.scale(1.90/n):diff;
    }
    public static Vec3 after(LocalPlayer p,Vec3 resolved,Vec3 actual){
        if(!owns(p))return resolved;
        if(actual.lengthSqr()>.00001)lastStep=actual;
        if(ending&&target.distanceToSqr(p.position())<.00001){
            Vec3 last=lastStep;finish();
            double n=last.length();
            // Re-enter the normal solver with modest actual momentum, not the dash speed cap.
            return n>.40?last.scale(.40/n):last;
        }
        return resolved;
    }
    private static void finish(){
        long id=active;active=Long.MIN_VALUE;ending=false;lastStep=Vec3.ZERO;
        if(id!=Long.MIN_VALUE&&Minecraft.getInstance().getConnection()!=null)AngelCombatNetwork.ackDash(id);
    }
    private static void clear(){owner=null;newest=active=Long.MIN_VALUE;ending=false;lastStep=target=Vec3.ZERO;}
    @SubscribeEvent public static void onTick(TickEvent.ClientTickEvent e){
        if(e.phase!=TickEvent.Phase.END || active==Long.MIN_VALUE)return;
        if(owner==null||owner!=Minecraft.getInstance().player||owner.isRemoved()){clear();return;}
        if(!AngelCombat.authorized(owner)||owner.tickCount-lastUpdate>24)finish();
    }
    @SubscribeEvent public static void quit(ClientPlayerNetworkEvent.LoggingOut e){clear();}
}
