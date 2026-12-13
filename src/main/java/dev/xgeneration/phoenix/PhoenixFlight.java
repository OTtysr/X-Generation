package dev.xgeneration.phoenix;
import dev.xgeneration.SuitFlight;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import java.util.WeakHashMap;

final class PhoenixFlight {
    private static final WeakHashMap<ServerPlayer,Integer> LAST=new WeakHashMap<>();
    static final int NONE=0,TELEKINETIC=1,JET=2,WING=3,RED=4;
    static int mode(boolean flying,boolean red,boolean descent){
        return !flying?NONE:!red?TELEKINETIC:descent?WING:JET;
    }
    static void sync(ServerPlayer p,boolean available,boolean red,boolean descent){
        int look=available ? mode(!p.isPassenger()&&!p.isSleeping()&&SuitFlight.isFlying(p),red,descent)|(red?RED:0) : 0;
        int last=LAST.getOrDefault(p,0);
        if(last!=look || look!=0&&p.tickCount%20==0){
            if(look==0)LAST.remove(p);else LAST.put(p,look);
            PhoenixFx.track(p,PhoenixFx.Kind.VISUAL,look);
        }
    }
    static int visual(Player p){
        if(!Phoenix.worn(p)||p.isSpectator()||!p.isAlive()||p.isPassenger()||p.isSleeping())return NONE;
        return PhoenixEffects.looks.getOrDefault(p.getId(),0)&3;
    }
    static boolean redClient(Player p){return Phoenix.worn(p)&&(PhoenixEffects.looks.getOrDefault(p.getId(),0)&RED)!=0;}
}
