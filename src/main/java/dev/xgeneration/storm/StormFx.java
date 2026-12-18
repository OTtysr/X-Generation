package dev.xgeneration.storm;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.*;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.*;
import net.minecraftforge.network.simple.SimpleChannel;
import java.util.Optional;

record StormFx(ResourceLocation dimension,Kind kind,int id,Vec3 a,Vec3 b) {
    enum Kind { CHARGE,WIND,IMPACT,FROST,SHATTER,BLOOD,FLIGHT,LAND,RIME }
    private static SimpleChannel channel;

    record Arc(ResourceLocation dimension,int caster,int[] path) {}

    static void flight(ServerPlayer p,boolean flying) {
        channel.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),
                new StormFx(p.level().dimension().location(),flying?Kind.FLIGHT:Kind.LAND,p.getId(),Vec3.ZERO,Vec3.ZERO));
    }

    static void arc(ServerPlayer p,int[] path) {
        channel.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),
                new Arc(p.level().dimension().location(),p.getId(),path));
    }

    static void register(SimpleChannel net) {
        channel=net;
        net.registerMessage(2,Arc.class,(m,out)->{
            out.writeResourceLocation(m.dimension);
            out.writeVarInt(m.caster);
            out.writeVarIntArray(m.path);
        },in->new Arc(in.readResourceLocation(),in.readVarInt(),in.readVarIntArray(6)),
        (msg,ctx)->{
            var c=ctx.get();
            c.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->StormPhoton.arc(msg)));
            c.setPacketHandled(true);
        }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        net.registerMessage(1,StormFx.class,(m,out)->{
            out.writeResourceLocation(m.dimension);
            out.writeEnum(m.kind);
            out.writeInt(m.id);
            write(out,m.a);
            write(out,m.b);
        },in->new StormFx(in.readResourceLocation(),in.readEnum(Kind.class),in.readInt(),read(in),read(in)),
        (msg,ctx)->{
            var c=ctx.get();
            c.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->StormPhoton.accept(msg)));
            c.setPacketHandled(true);
        }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    private static Vec3 read(FriendlyByteBuf in) {
        return new Vec3(in.readDouble(),in.readDouble(),in.readDouble());
    }

    private static void write(FriendlyByteBuf out,Vec3 v) {
        out.writeDouble(v.x).writeDouble(v.y).writeDouble(v.z);
    }

    static void charge(ServerPlayer p,int age) {
        fx(p.serverLevel(),Kind.CHARGE,p.getId(),p.position(),new Vec3(age,0,0));
    }

    static void burst(ServerLevel level,Kind kind,Entity target) {
        Vec3 center=target.getBoundingBox().getCenter();
        fx(level,kind,target.getId(),center,center);
    }

    static void fx(ServerLevel level,Kind kind,int id,Vec3 a,Vec3 b) {
        channel.send(PacketDistributor.NEAR.with(()->new PacketDistributor.TargetPoint(
                a.x,a.y,a.z,80,level.dimension())),new StormFx(level.dimension().location(),kind,id,a,b));
    }
}
