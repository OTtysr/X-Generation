package dev.xgeneration.magneto;

import dev.xgeneration.HudEnergyAnchor;
import io.netty.buffer.Unpooled;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.threetag.palladium.client.screen.AbilityBarRenderer.Position;

/** Verifies the production energy packet and the right-hand collision anchor used by the HUD. */
public final class MagnetoReserveHudChecks {
    static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    public static void main(String... args){
        int cases=0;
        var dim=ResourceLocation.tryParse("minecraft:the_nether");
        var id=UUID.fromString("5a4abaf6-18e1-41ba-9cc5-af71150395f3");
        for(int cap:new int[]{-1,0,299,300,301,599,600,601,4096})
            for(int mass:new int[]{-1,0,1,144,299,300,301,457,599,600,601,Integer.MAX_VALUE}){
                var snap=new MagnetoReserveSync.Snapshot(dim,317,id,mass,cap);
                boolean ok=(cap==0||cap==300||cap==600)&&mass>=0&&mass<=cap;
                var b=new FriendlyByteBuf(Unpooled.buffer());
                try{
                    snap.write(b);var copy=MagnetoReserveSync.Snapshot.read(b);
                    check(copy.equals(snap)&&b.readableBytes()==0,"roundtrip");check(copy.valid()==ok,"bounds");
                }finally{b.release();}
                cases++;
            }
        int layouts=0;
        for(int sw:new int[]{160,320,768})for(int sh:new int[]{100,180,400}){
            int h=Math.min(77,sh-52),y=sh-29-h;
            int outside=HudEnergyAnchor.rightXForLayout(sw,sh,y-1,h+2,8,sw-34,Position.BOTTOM_RIGHT,false,false);
            int occupied=HudEnergyAnchor.rightXForLayout(sw,sh,y-1,h+2,8,sw-34,Position.BOTTOM_RIGHT,true,false);
            int compact=HudEnergyAnchor.rightXForLayout(sw,sh,y-1,h+2,8,sw-34,Position.BOTTOM_RIGHT,true,true);
            int leftSlots=HudEnergyAnchor.rightXForLayout(sw,sh,y-1,h+2,8,sw-34,Position.BOTTOM_LEFT,true,false);
            check(occupied==sw-34 && outside==sw-9 && compact==outside && leftSlots==outside,"overlap or gap");
            layouts++;
        }
        System.out.println("OK "+cases+" reserve packet combinations, "+layouts+" HUD sizes (four layouts each)");
    }
}
