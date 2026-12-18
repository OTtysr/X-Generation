package dev.xgeneration.colossus;

import dev.xgeneration.XGeneration;
import java.util.Optional;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;

public final class ColossusCombatNetwork {
    private static final String VERSION="5";
    static final int GUARD_START=3, GUARD_END=4, CHARGE_START=5, CHARGE_END=6, CHARGE_HIT=7;
    private static final net.minecraftforge.network.simple.SimpleChannel CHANNEL=NetworkRegistry.newSimpleChannel(
        XGeneration.id("colossus_combat"),()->VERSION,VERSION::equals,VERSION::equals);
    private ColossusCombatNetwork(){}

    static void register(){
        CHANNEL.registerMessage(0,Request.class,(v,b)->{},b->new Request(),Request::handle,Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(1,Energy.class,Energy::write,Energy::read,Energy::handle,Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(2,Pose.class,Pose::write,Pose::read,Pose::handle,Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }
    public static void requestPunch(){CHANNEL.sendToServer(new Request());}
    static void energy(ServerPlayer p,int value){
        if(p.connection!=null)CHANNEL.send(PacketDistributor.PLAYER.with(()->p),new Energy(value));
    }
    static void pose(ServerPlayer p,int phase){
        var level=p.serverLevel();
        var pose=new Pose(level.dimension().location(),p.getId(),level.getGameTime(),phase);
        for(var viewer:level.players())if(viewer.connection!=null&&viewer.distanceToSqr(p)<=56*56)
            CHANNEL.send(PacketDistributor.PLAYER.with(()->viewer),pose);
    }

    private record Request(){
        void handle(Supplier<NetworkEvent.Context> supplier){
            var ctx=supplier.get();
            ctx.enqueueWork(()->{
                var p=ctx.getSender();
                if(p!=null && !dev.xgeneration.storm.StormParalysis.active(p))Colossus.tryPunch(p);
            });
            ctx.setPacketHandled(true);
        }
    }
    private record Energy(int value){
        void write(FriendlyByteBuf b){b.writeVarInt(value);}
        static Energy read(FriendlyByteBuf b){return new Energy(b.readVarInt());}
        void handle(Supplier<NetworkEvent.Context> supplier){
            var ctx=supplier.get();
            ctx.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->ColossusClient.syncEnergy(value)));
            ctx.setPacketHandled(true);
        }
    }
    record Pose(ResourceLocation dimension,int entityId,long time,int phase){
        void write(FriendlyByteBuf b){b.writeResourceLocation(dimension);b.writeVarInt(entityId);b.writeLong(time);b.writeByte(phase);}
        static Pose read(FriendlyByteBuf b){return new Pose(b.readResourceLocation(),b.readVarInt(),b.readLong(),b.readUnsignedByte());}
        void handle(Supplier<NetworkEvent.Context> supplier){
            var ctx=supplier.get();
            ctx.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->ColossusClient.combatPose(this)));
            ctx.setPacketHandled(true);
        }
    }
}
