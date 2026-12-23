package dev.xgeneration.angel;

import dev.xgeneration.XGeneration;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/** One discrete intent, zero client-supplied target/kinematics/power. The old flight wire is untouched. */
public final class AngelCombatNetwork {
    private static final String VERSION="2";
    private static final SimpleChannel CHANNEL=NetworkRegistry.newSimpleChannel(XGeneration.id("angel_combat"),
            ()->VERSION,VERSION::equals,VERSION::equals);
    private static boolean started;
    private AngelCombatNetwork(){}
    public static synchronized void init(){
        if(started)return;
        started=true;
        CHANNEL.messageBuilder(Intent.class,0,NetworkDirection.PLAY_TO_SERVER)
                .encoder((m,b)->b.writeByte(m.code)).decoder(b->new Intent(b.readUnsignedByte()))
                .consumerMainThread((m,context)->{
                    AngelCombat.Action a=switch(m.code){
                        case 0->AngelCombat.Action.BUFFET;
                        case 1->AngelCombat.Action.CHARGE_BEGIN;
                        case 2->AngelCombat.Action.CHARGE_RELEASE;
                        case 3->AngelCombat.Action.CHARGE_CANCEL;
                        case 4->AngelCombat.Action.HEAVY_SLASH;
                        case 5->AngelCombat.Action.GUARD_BEGIN;
                        case 6->AngelCombat.Action.GUARD_END;
                        case 7->AngelCombat.Action.CARRY_TOGGLE;
                        case 8->AngelCombat.Action.GUST_DEFLECT;
                        default->null;
                    };
                    if(a!=null)AngelCombat.request(context.get().getSender(),a);
                }).add();
        CHANNEL.messageBuilder(Motion.class,1,NetworkDirection.PLAY_TO_CLIENT)
                .encoder(Motion::write).decoder(Motion::read)
                .consumerMainThread((m,context)->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                        ()->()->dev.xgeneration.angel.client.AngelCombatClient.receive(m))).add();
        CHANNEL.messageBuilder(DashFrame.class,2,NetworkDirection.PLAY_TO_CLIENT)
                .encoder(DashFrame::write).decoder(DashFrame::read).consumerMainThread((m,ctx)->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                        ()->()->dev.xgeneration.angel.client.AngelCombatClient.dash(m))).add();
        CHANNEL.messageBuilder(DashAck.class,3,NetworkDirection.PLAY_TO_SERVER)
                .encoder((m,b)->b.writeVarLong(m.token())).decoder(b->new DashAck(b.readVarLong()))
                .consumerMainThread((m,ctx)->{var p=ctx.get().getSender();if(p!=null)AngelDashMotion.ack(p,m.token());}).add();
        CHANNEL.messageBuilder(CarryLink.class,4,NetworkDirection.PLAY_TO_CLIENT)
                .encoder((m,b)->{b.writeVarInt(m.carrierId());b.writeVarInt(m.targetId());})
                .decoder(b->new CarryLink(b.readVarInt(),b.readVarInt()))
                .consumerMainThread((m,ctx)->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                        ()->()->dev.xgeneration.angel.client.AngelCarryClient.sync(m.carrierId(),m.targetId()))).add();
    }
    private record Intent(int code){}
    private record DashAck(long token){}
    private record CarryLink(int carrierId,int targetId){}
    public record DashFrame(ResourceLocation dimension,long token,int stage,double x,double y,double z){
        void write(FriendlyByteBuf b){b.writeResourceLocation(dimension);b.writeVarLong(token);b.writeByte(stage);b.writeDouble(x);b.writeDouble(y);b.writeDouble(z);}
        static DashFrame read(FriendlyByteBuf b){return new DashFrame(b.readResourceLocation(),b.readVarLong(),b.readUnsignedByte(),b.readDouble(),b.readDouble(),b.readDouble());}
    }
    public record Motion(ResourceLocation dimension,UUID uuid,int entityId,int cue,long serial,long start,int held,float dx,float dy,float dz){
        void write(FriendlyByteBuf b){b.writeResourceLocation(dimension);b.writeUUID(uuid);b.writeVarInt(entityId);
            b.writeByte(cue);b.writeVarLong(serial);b.writeLong(start);b.writeByte(held);b.writeFloat(dx);b.writeFloat(dy);b.writeFloat(dz);}
        static Motion read(FriendlyByteBuf b){return new Motion(b.readResourceLocation(),b.readUUID(),b.readVarInt(),
                b.readUnsignedByte(),b.readVarLong(),b.readLong(),b.readUnsignedByte(),b.readFloat(),b.readFloat(),b.readFloat());}
    }
    public static void request(AngelCombat.Action a){
        CHANNEL.sendToServer(new Intent(switch(a){
            case BUFFET->0;
            case CHARGE_BEGIN->1;
            case CHARGE_RELEASE->2;
            case CHARGE_CANCEL->3;
            case HEAVY_SLASH->4;
            case GUARD_BEGIN->5;
            case GUARD_END->6;
            case CARRY_TOGGLE->7;
            case GUST_DEFLECT->8;
        }));
    }
    public static void ackDash(long token){CHANNEL.sendToServer(new DashAck(token));}
    static void dash(ServerPlayer p,long token,int stage,net.minecraft.world.phys.Vec3 pos){
        if(p.connection!=null && p.server.getPlayerList().getPlayer(p.getUUID())==p)CHANNEL.send(PacketDistributor.PLAYER.with(()->p),
                new DashFrame(p.level().dimension().location(),token,stage,pos.x,pos.y,pos.z));
    }
    private static Motion msg(ServerPlayer p,AngelCombat.Cue cue,long serial,long start,int held,net.minecraft.world.phys.Vec3 v){
        return new Motion(p.level().dimension().location(),p.getUUID(),p.getId(),cue.ordinal(),serial,start,held,(float)v.x,(float)v.y,(float)v.z);
    }
    static void broadcast(ServerPlayer p,AngelCombat.Cue cue,long serial,long start,int held,net.minecraft.world.phys.Vec3 v){
        var m=msg(p,cue,serial,start,held,v);
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY.with(()->p),m);
        if(p.connection!=null && p.server.getPlayerList().getPlayer(p.getUUID())==p)
            CHANNEL.send(PacketDistributor.PLAYER.with(()->p),m);
    }
    static void sync(ServerPlayer viewer,ServerPlayer p,AngelCombat.Cue cue,long serial,long start,int held,net.minecraft.world.phys.Vec3 v){
        if(viewer.connection!=null)CHANNEL.send(PacketDistributor.PLAYER.with(()->viewer),msg(p,cue,serial,start,held,v));
    }
    static void broadcastCarry(ServerPlayer p,int targetId){
        var m=new CarryLink(p.getId(),targetId);
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY.with(()->p),m);
        if(p.connection!=null && p.server.getPlayerList().getPlayer(p.getUUID())==p)
            CHANNEL.send(PacketDistributor.PLAYER.with(()->p),m);
    }
}
