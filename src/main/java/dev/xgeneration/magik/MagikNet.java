package dev.xgeneration.magik;

import dev.xgeneration.XGeneration;
import java.util.Optional;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.*;
import net.minecraftforge.network.simple.SimpleChannel;

final class MagikNet {
    private static final String VERSION="2";
    private static final SimpleChannel CHANNEL=NetworkRegistry.newSimpleChannel(XGeneration.id("magik_input"),()->VERSION,VERSION::equals,VERSION::equals);
    static void register(){
        CHANNEL.registerMessage(0,Input.class,(m,b)->b.writeByte(m.kind),b->new Input(b.readUnsignedByte()),(m,ctx)->{
            var a=ctx.get();a.enqueueWork(()->Magik.input(a.getSender(),m.kind));a.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(1,Status.class,(m,b)->{
            b.writeVarInt(m.portal);b.writeVarInt(m.demon);b.writeVarInt(m.form);b.writeVarInt(m.active);b.writeVarInt(m.followup);
        },b->new Status(b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt()),(m,ctx)->{
            var a=ctx.get();a.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->MagikControls.status(m)));
            a.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(2,Motion.class,(m,b)->{
            b.writeResourceLocation(m.dimension);b.writeVarInt(m.id);b.writeEnum(m.motion);
            b.writeLong(m.at);b.writeVarInt(m.duration);b.writeVarInt(m.interval);
        },b->new Motion(b.readResourceLocation(),b.readVarInt(),b.readEnum(MagikMotion.class),b.readLong(),b.readVarInt(),b.readVarInt()),
            (m,ctx)->{
                var a=ctx.get();a.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->MagikAnimation.accept(m)));
                a.setPacketHandled(true);
            },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }
    static void motion(ServerPlayer p,MagikMotion m,int length,int pace){
        if(p.connection!=null)CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),
            new Motion(p.level().dimension().location(),p.getId(),m,p.level().getGameTime(),length,pace));
    }
    record Motion(ResourceLocation dimension,int id,MagikMotion motion,long at,int duration,int interval){}
    static void input(int kind){CHANNEL.sendToServer(new Input(kind));}
    static void sync(ServerPlayer p,int a,int b,int c,int d,int e){
        if(p.connection!=null)CHANNEL.send(PacketDistributor.PLAYER.with(()->p),new Status(a,b,c,d,e));
    }
    private record Input(int kind){}
    record Status(int portal,int demon,int form,int active,int followup){}
}
