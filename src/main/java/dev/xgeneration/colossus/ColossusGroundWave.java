package dev.xgeneration.colossus;

import dev.xgeneration.XGeneration;
import java.util.Optional;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;

final class ColossusGroundWave {
    private static final String VERSION="2";
    private static final net.minecraftforge.network.simple.SimpleChannel CHANNEL=NetworkRegistry.newSimpleChannel(
        XGeneration.id("colossus_ground_wave"),()->VERSION,VERSION::equals,VERSION::equals);
    private ColossusGroundWave(){}

    static void register(){
        CHANNEL.registerMessage(0,Packet.class,Packet::write,Packet::read,Packet::handle,Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }
    static void windup(ServerPlayer p){send(p,false);}
    static void broadcast(ServerPlayer p){send(p,true);}
    private static void send(ServerPlayer p,boolean impact){
        var level=p.serverLevel();
        var origin=p.position();
        var packet=new Packet(level.dimension().location(),origin,p.getId(),level.getGameTime(),impact);
        for(var viewer:level.players())if(viewer.connection!=null&&viewer.distanceToSqr(origin)<=56*56)
            CHANNEL.send(PacketDistributor.PLAYER.with(()->viewer),packet);
    }

    record Packet(ResourceLocation dimension,Vec3 origin,int entityId,long start,boolean impact){
        void write(FriendlyByteBuf b){
            b.writeResourceLocation(dimension);b.writeDouble(origin.x);b.writeDouble(origin.y);b.writeDouble(origin.z);
            b.writeVarInt(entityId);b.writeLong(start);b.writeBoolean(impact);
        }
        static Packet read(FriendlyByteBuf b){
            return new Packet(b.readResourceLocation(),new Vec3(b.readDouble(),b.readDouble(),b.readDouble()),
                b.readVarInt(),b.readLong(),b.readBoolean());
        }
        void handle(Supplier<NetworkEvent.Context> supplier){
            var ctx=supplier.get();
            ctx.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->{
                if(impact){ColossusGroundWaveClient.play(this);ColossusClient.stompShake(origin,entityId);}
                else ColossusStompPose.play(dimension,entityId,start);
            }));
            ctx.setPacketHandled(true);
        }
    }
}
