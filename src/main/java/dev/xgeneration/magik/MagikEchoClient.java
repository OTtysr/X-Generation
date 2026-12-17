package dev.xgeneration.magik;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

final class MagikEchoClient {
    private static boolean warned;
    private MagikEchoClient() {}
    static void play(MagikEchoNet.Packet packet){
        var lvl=Minecraft.getInstance().level;
        if(lvl==null||!lvl.dimension().location().equals(packet.dimension())
                ||!MagikEchoNet.finite(packet.origin())||!MagikEchoNet.finite(packet.direction()))return;
        int style=packet.style();
        if(style<0||style>2)return;
        try{
            MagikEchoPhoton.play(lvl,packet.origin(),packet.direction(),style!=1,packet.release(),packet.dark(),style);
            if(Boolean.getBoolean("xgeneration.magikEchoPhotonQA"))
                System.out.println("MAGIK_ECHO_PHOTON_DELIVERED release="+packet.release()+" style="+style);
        }catch(LinkageError|RuntimeException ex){
            if(!warned){warned=true;LogUtils.getLogger().warn("Could not render Limbo Echo with Photon",ex);}
            Vec3 axis=MagikEchoNet.axis(packet.direction());
            var color=MagikEchoNet.dust(packet.release(),packet.dark(),style);
            for(int i=0;i<=12;i++){
                Vec3 at=MagikEchoNet.fallbackPoint(packet.origin(),axis,packet.release(),style,i/6.0-1);
                lvl.addParticle(color,at.x,at.y,at.z,0,0,0);
            }
        }
    }
}
