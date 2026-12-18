package dev.xgeneration.nightcrawler;

import dev.xgeneration.XGeneration;
import java.util.Optional;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;

public final class NightcrawlerMotion {
    private static final String VERSION="7";
    public static final int RUSH=0,WALL_JUMP=1;
    private static final net.minecraftforge.network.simple.SimpleChannel CHANNEL=NetworkRegistry.newSimpleChannel(
        XGeneration.id("nightcrawler_motion"),()->VERSION,VERSION::equals,VERSION::equals);
    static void register(){
        CHANNEL.registerMessage(0,Motion.class,
            (m,b)->{b.writeResourceLocation(m.dimension);b.writeVarInt(m.id);},
            b->new Motion(b.readResourceLocation(),b.readVarInt()),
            (m,s)->{
                var ctx=s.get();
                ctx.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->NightcrawlerTail.blink(m.dimension,m.id)));
                ctx.setPacketHandled(true);
            },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(1,Action.class,(m,b)->b.writeByte(m.action),b->new Action(b.readUnsignedByte()),
            (m,s)->{
                var ctx=s.get();
                ctx.enqueueWork(()->{
                    var p=ctx.getSender();if(p==null || dev.xgeneration.storm.StormParalysis.active(p))return;
                    if(m.action==RUSH)NightcrawlerRush.start(p);
                    else if(m.action==WALL_JUMP)NightcrawlerAgility.wallKick(p);
                });
                ctx.setPacketHandled(true);
            },Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(2,Status.class,(m,b)->{b.writeByte(m.kind);b.writeByte(m.value);},
            b->new Status(b.readUnsignedByte(),b.readUnsignedByte()),
            (m,s)->{
                var ctx=s.get();
                ctx.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->NightcrawlerControls.sync(m.kind,m.value)));
                ctx.setPacketHandled(true);
            },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(3,Wall.class,
            (m,b)->{b.writeResourceLocation(m.dimension);b.writeVarInt(m.id);b.writeLong(m.at);b.writeByte(m.stage);b.writeByte(m.facing);b.writeByte(m.side);},
            b->new Wall(b.readResourceLocation(),b.readVarInt(),b.readLong(),b.readUnsignedByte(),b.readUnsignedByte(),b.readByte()),
            (m,s)->{
                var ctx=s.get();
                ctx.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->NightcrawlerWallPose.accept(m.dimension,m.id,m.at,m.stage,m.facing,m.side)));
                ctx.setPacketHandled(true);
            },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(4,Sting.class,
            (m,b)->{b.writeResourceLocation(m.dimension);b.writeVarInt(m.caster);b.writeVarInt(m.target);},
            b->new Sting(b.readResourceLocation(),b.readVarInt(),b.readVarInt()),
            (m,s)->{
                var ctx=s.get();
                ctx.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->NightcrawlerTail.sting(m.dimension,m.caster,m.target)));
                ctx.setPacketHandled(true);
            },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    static void sting(ServerPlayer p,int target){
        if(p.connection!=null)CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),
            new Sting(p.level().dimension().location(),p.getId(),target));
    }
    static void wall(ServerPlayer p,int stage,net.minecraft.core.Direction facing,int side){
        if(p.connection!=null&&facing!=null)CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),wallMessage(p,stage,facing,side));
    }
    static void wallTo(ServerPlayer viewer,ServerPlayer p,int stage,net.minecraft.core.Direction facing,int side){
        if(viewer.connection!=null)CHANNEL.send(PacketDistributor.PLAYER.with(()->viewer),wallMessage(p,stage,facing,side));
    }
    private static Wall wallMessage(ServerPlayer p,int stage,net.minecraft.core.Direction facing,int side){
        return new Wall(p.level().dimension().location(),p.getId(),p.level().getGameTime(),stage,facing.get3DDataValue(),side);
    }
    public static void request(int action){CHANNEL.sendToServer(new Action(action));}
    static void status(ServerPlayer p,int kind,int value){
        if(p.connection!=null)CHANNEL.send(PacketDistributor.PLAYER.with(()->p),new Status(kind,value));
    }
    static void blink(ServerPlayer p){
        if(p.connection!=null)CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),
            new Motion(p.level().dimension().location(),p.getId()));
    }
    private record Sting(ResourceLocation dimension,int caster,int target){}
    private record Motion(ResourceLocation dimension,int id){}
    private record Action(int action){}
    private record Status(int kind,int value){}
    private record Wall(ResourceLocation dimension,int id,long at,int stage,int facing,int side){}
}