package dev.xgeneration.magik;

import dev.xgeneration.XGeneration;
import java.util.Optional;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;
import org.joml.Vector3f;

/** Optional cosmetic packet; legacy game/network protocol stays on version 4. */
final class MagikEchoNet {
    private static final String VERSION="1";
    private static final SimpleChannel CHANNEL=NetworkRegistry.newSimpleChannel(XGeneration.id("magik_echo_fx"),
            ()->VERSION,MagikEchoNet::compatible,MagikEchoNet::compatible);
    private static boolean compatible(String remote){
        return VERSION.equals(remote)||NetworkRegistry.ABSENT.version().equals(remote);
    }
    private MagikEchoNet() {}
    record Packet(ResourceLocation dimension,Vec3 origin,Vec3 direction,boolean release,boolean dark,int style) {}
    static void register(){
        CHANNEL.registerMessage(0,Packet.class,(m,b)->{
            b.writeResourceLocation(m.dimension());
            b.writeDouble(m.origin().x);b.writeDouble(m.origin().y);b.writeDouble(m.origin().z);
            b.writeFloat((float)m.direction().x);b.writeFloat((float)m.direction().y);b.writeFloat((float)m.direction().z);
            b.writeBoolean(m.release());b.writeBoolean(m.dark());b.writeByte(m.style());
        },b->new Packet(b.readResourceLocation(),
                new Vec3(b.readDouble(),b.readDouble(),b.readDouble()),new Vec3(b.readFloat(),b.readFloat(),b.readFloat()),
                b.readBoolean(),b.readBoolean(),b.readUnsignedByte()),(m,c)->{
            var ctx=c.get();
            ctx.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->MagikEchoClient.play(m)));
            ctx.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }
    static boolean finite(Vec3 v){return v!=null&&Double.isFinite(v.x)&&Double.isFinite(v.y)&&Double.isFinite(v.z);}
    static Vec3 axis(Vec3 v){
        Vec3 flat=new Vec3(v.x,0,v.z);
        return flat.horizontalDistanceSqr()<1e-6?new Vec3(0,0,1):flat.normalize();
    }
    static DustParticleOptions dust(boolean release,boolean dark,int style){
        Vector3f rgb=!release?(dark?new Vector3f(.92f,.24f,.68f):new Vector3f(.66f,.29f,1)):
                style==1?(dark?new Vector3f(.71f,.30f,1):new Vector3f(.35f,.80f,1)):
                        (dark?new Vector3f(1,.39f,.45f):new Vector3f(1,.72f,.27f));
        return new DustParticleOptions(rgb,.85f);
    }
    static Vec3 fallbackPoint(Vec3 origin,Vec3 dir,boolean release,int style,double t){
        Vec3 right=new Vec3(dir.z,0,-dir.x);
        Vec3 center=origin.add(0,1.0,0);
        if(!release)return center.add(right.scale(.2*t)).add(0,.93*t,0);
        if(style==2)return center.add(dir.scale(1.3+.35*(1-t*t))).add(right.scale(.35*t)).add(0,.72*t,0);
        return center.add(right.scale((style==1?1.0:2.65)*t))
                .add(dir.scale(.8+(style==1?.45:1.25)*(1-t*t))).add(0,.27*t,0);
    }
    static void send(ServerLevel lvl,Vec3 origin,Vec3 forward,boolean release,boolean dark,int variant){
        if(!finite(origin)||!finite(forward))return;
        int style=Math.max(0,Math.min(2,variant));
        var packet=new Packet(lvl.dimension().location(),origin,forward,release,dark,style);
        for(var viewer:lvl.players()){
            if(viewer.connection==null||viewer.distanceToSqr(origin)>4096)continue;
            if(CHANNEL.isRemotePresent(viewer.connection.connection)){
                CHANNEL.send(PacketDistributor.PLAYER.with(()->viewer),packet);
            }else{
                var color=dust(release,dark,style);
                for(int i=0;i<=12;i++){
                    Vec3 at=fallbackPoint(origin,axis(forward),release,style,i/6.0-1);
                    lvl.sendParticles(viewer,color,false,at.x,at.y,at.z,1,0,0,0,0);
                }
            }
        }
    }
}
