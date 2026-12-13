package dev.xgeneration.xavier;
import dev.xgeneration.XGeneration;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.*;
import net.minecraftforge.network.simple.SimpleChannel;
import java.util.Optional;
import java.util.function.Supplier;

final class XavierFx{
    private static final SimpleChannel NET=NetworkRegistry.newSimpleChannel(XGeneration.id("xavier_fx"),()->"1","1"::equals,"1"::equals);
    static void register(){NET.registerMessage(0,Cue.class,Cue::write,Cue::read,Cue::handle,Optional.of(NetworkDirection.PLAY_TO_CLIENT));}
    static void local(ServerPlayer p,int kind,int target,int duration){send(p,new Cue(kind,p.level().dimension().location(),p.getId(),target,p.position(),p.position(),duration));}
    static void broadcast(ServerPlayer p,int kind,Vec3 a,Vec3 b,int target,int duration){
        var c=new Cue(kind,p.level().dimension().location(),p.getId(),target,a,b,duration);
        for(var who:p.serverLevel().players())if(who==p||who.distanceToSqr(p)<=128*128)send(who,c);
    }
    private static void send(ServerPlayer p,Cue c){if(p.connection!=null)NET.send(PacketDistributor.PLAYER.with(()->p),c);}
    record Cue(int kind,ResourceLocation dimension,int source,int target,Vec3 a,Vec3 b,int time){
        private static void vec(FriendlyByteBuf b,Vec3 a){b.writeDouble(a.x).writeDouble(a.y).writeDouble(a.z);}
        private static Vec3 vec(FriendlyByteBuf b){return new Vec3(b.readDouble(),b.readDouble(),b.readDouble());}
        void write(FriendlyByteBuf b){b.writeVarInt(kind).writeResourceLocation(dimension).writeVarInt(source).writeVarInt(target);vec(b,a);vec(b,this.b);b.writeVarInt(time);}
        static Cue read(FriendlyByteBuf b){return new Cue(b.readVarInt(),b.readResourceLocation(),b.readVarInt(),b.readVarInt(),vec(b),vec(b),b.readVarInt());}
        void handle(Supplier<NetworkEvent.Context> supplier){
            var c=supplier.get();c.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->XavierClient.receive(this)));c.setPacketHandled(true);
        }
    }
}
