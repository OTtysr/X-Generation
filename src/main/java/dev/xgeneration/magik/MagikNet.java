package dev.xgeneration.magik;

import dev.xgeneration.XGeneration;
import java.util.Optional;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.*;
import net.minecraftforge.network.simple.SimpleChannel;

final class MagikNet {
    private static final String VERSION="4";
    private static final SimpleChannel CHANNEL=NetworkRegistry.newSimpleChannel(XGeneration.id("magik_input"),()->VERSION,VERSION::equals,VERSION::equals);

    enum VfxKind {
        GREAT_SWEEP,
        GREAT_WAVE,
        LONG_CUT,
        DASH_TRAIL,
        PORTAL_STEP,
        DEMON_SUMMON,
        DEMON_SLAM,
        DEMON_GRIP,
        DARKCHYLDE_BURST,
        ECHO_RIFT,
        ECHO_CUT
    }

    static void register(){
        MagikEchoNet.register();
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
        CHANNEL.registerMessage(3,Vfx.class,(m,b)->{
            b.writeResourceLocation(m.dimension);b.writeEnum(m.kind);
            b.writeDouble(m.x1);b.writeDouble(m.y1);b.writeDouble(m.z1);
            b.writeDouble(m.x2);b.writeDouble(m.y2);b.writeDouble(m.z2);
            b.writeFloat(m.scale);b.writeBoolean(m.dark);b.writeVarInt(m.variant);
        },b->new Vfx(b.readResourceLocation(),b.readEnum(VfxKind.class),
            b.readDouble(),b.readDouble(),b.readDouble(),b.readDouble(),b.readDouble(),b.readDouble(),
            b.readFloat(),b.readBoolean(),b.readVarInt()),
            (m,ctx)->{
                var a=ctx.get();a.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->MagikVfx.onVfx(m)));
                a.setPacketHandled(true);
            },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(4,PortalSync.class,(m,b)->{
            b.writeResourceLocation(m.dimension);b.writeVarInt(m.ownerId);b.writeBoolean(m.active);
            b.writeDouble(m.ax);b.writeDouble(m.ay);b.writeDouble(m.az);
            b.writeDouble(m.bx);b.writeDouble(m.by);b.writeDouble(m.bz);
            b.writeFloat(m.axisX);b.writeFloat(m.axisZ);b.writeVarInt(m.duration);b.writeBoolean(m.dark);
        },b->new PortalSync(b.readResourceLocation(),b.readVarInt(),b.readBoolean(),
            b.readDouble(),b.readDouble(),b.readDouble(),b.readDouble(),b.readDouble(),b.readDouble(),
            b.readFloat(),b.readFloat(),b.readVarInt(),b.readBoolean()),
            (m,ctx)->{
                var a=ctx.get();a.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->MagikVfx.onPortal(m)));
                a.setPacketHandled(true);
            },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(5,BladeImpact.class,(m,b)->{
            b.writeResourceLocation(m.dimension); b.writeVarInt(m.ownerId);
            b.writeDouble(m.point.x); b.writeDouble(m.point.y); b.writeDouble(m.point.z);
            b.writeFloat((float)m.facing.x); b.writeFloat((float)m.facing.y); b.writeFloat((float)m.facing.z);
            b.writeBoolean(m.heavy); b.writeBoolean(m.dark); b.writeByte(m.variant);
        },b->new BladeImpact(b.readResourceLocation(),b.readVarInt(),
                new Vec3(b.readDouble(),b.readDouble(),b.readDouble()),new Vec3(b.readFloat(),b.readFloat(),b.readFloat()),
                b.readBoolean(),b.readBoolean(),b.readUnsignedByte()),(m,ctx)->{
            var a=ctx.get();
            a.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->MagikNetClient.impact(m)));
            a.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    static void impact(ServerPlayer p,Vec3 point,Vec3 facing,boolean heavy,boolean dark,int variant){
        if(p.connection==null)return;
        CHANNEL.send(PacketDistributor.NEAR.with(()->new PacketDistributor.TargetPoint(point.x,point.y,point.z,48,p.level().dimension())),
                new BladeImpact(p.level().dimension().location(),p.getId(),point,facing,heavy,dark,variant));
    }

    static void motion(ServerPlayer p,MagikMotion m,int length,int pace){
        if(p.connection!=null)CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),
            new Motion(p.level().dimension().location(),p.getId(),m,p.level().getGameTime(),length,pace));
    }
    static void vfx(ServerLevel lvl,VfxKind kind,Vec3 p1,Vec3 p2,float scale,boolean dark,int variant){
        if(kind==VfxKind.ECHO_RIFT||kind==VfxKind.ECHO_CUT){
            MagikEchoNet.send(lvl,p1,p2,kind==VfxKind.ECHO_CUT,dark,variant);
            return;
        }
        CHANNEL.send(PacketDistributor.NEAR.with(()->new PacketDistributor.TargetPoint(p1.x,p1.y,p1.z,72.0,lvl.dimension())),
            new Vfx(lvl.dimension().location(),kind,p1.x,p1.y,p1.z,p2.x,p2.y,p2.z,scale,dark,variant));
    }
    static void portal(ServerPlayer p,Vec3 a,Vec3 b,Vec3 axis,int duration,boolean dark){
        if(p.connection==null)return;
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),
            new PortalSync(p.level().dimension().location(),p.getId(),a!=null&&b!=null&&duration>0,
                a!=null?a.x:0,a!=null?a.y:0,a!=null?a.z:0,
                b!=null?b.x:0,b!=null?b.y:0,b!=null?b.z:0,
                axis!=null?(float)axis.x:0f,axis!=null?(float)axis.z:1f,duration,dark));
    }

    record BladeImpact(ResourceLocation dimension,int ownerId,Vec3 point,Vec3 facing,boolean heavy,boolean dark,int variant){}
    record Motion(ResourceLocation dimension,int id,MagikMotion motion,long at,int duration,int interval){}
    record Vfx(ResourceLocation dimension,VfxKind kind,double x1,double y1,double z1,double x2,double y2,double z2,float scale,boolean dark,int variant){}
    record PortalSync(ResourceLocation dimension,int ownerId,boolean active,double ax,double ay,double az,double bx,double by,double bz,float axisX,float axisZ,int duration,boolean dark){}
    static void input(int kind){CHANNEL.sendToServer(new Input(kind));}
    static void sync(ServerPlayer p,int a,int b,int c,int d,int e){
        if(p.connection!=null)CHANNEL.send(PacketDistributor.PLAYER.with(()->p),new Status(a,b,c,d,e));
    }
    private record Input(int kind){}
    record Status(int portal,int demon,int form,int active,int followup){}
}
