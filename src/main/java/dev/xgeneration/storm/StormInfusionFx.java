package dev.xgeneration.storm;

import java.util.Optional;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/** Server-observed cosmetic events only. Does not send inputs back or participate in damage. */
final class StormInfusionFx {
    enum Kind { AURA_ON, MELEE, CHAIN, DASH_START, DASH_STEP, DASH_HIT, SKY_CHARGE, SKY_STRIKE, THUNDER_LANCE, RECHARGE_HIT, AVATAR_START, AVATAR_PULSE, AVATAR_END }
    record Cue(ResourceLocation dimension,Kind kind,int entity,Vec3 a,Vec3 b,float strength) {}
    private static final double RANGE=92;
    private static SimpleChannel channel;

    private StormInfusionFx() {}

    static void register(SimpleChannel net) {
        channel=net;
        net.registerMessage(4,Cue.class,(m,buf)->{
            buf.writeResourceLocation(m.dimension);
            buf.writeEnum(m.kind).writeVarInt(m.entity);
            write(buf,m.a);write(buf,m.b);
            buf.writeFloat(m.strength);
        },buf->new Cue(buf.readResourceLocation(),buf.readEnum(Kind.class),buf.readVarInt(),
                read(buf),read(buf),buf.readFloat()),(cue,context)->{
            var ctx=context.get();
            ctx.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->StormInfusionVisuals.accept(cue)));
            ctx.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    static void emit(ServerLevel level,Kind kind,int entity,Vec3 a,Vec3 b,float strength) {
        if(channel==null || !finite(a) || !finite(b) || !Float.isFinite(strength))return;
        channel.send(PacketDistributor.NEAR.with(()->new PacketDistributor.TargetPoint(a.x,a.y,a.z,
                RANGE,level.dimension())),new Cue(level.dimension().location(),kind,entity,a,b,Mth.clamp(strength,0,1)));
    }

    static boolean finite(Vec3 value) {
        return value!=null && Double.isFinite(value.x) && Double.isFinite(value.y) && Double.isFinite(value.z);
    }

    // Test observation only, read on the client thread.
    static Cue lastClientCue(Kind kind) { return StormInfusionVisuals.lastCue(kind); }

    private static void write(FriendlyByteBuf buf,Vec3 v) { buf.writeDouble(v.x).writeDouble(v.y).writeDouble(v.z); }
    private static Vec3 read(FriendlyByteBuf buf) { return new Vec3(buf.readDouble(),buf.readDouble(),buf.readDouble()); }
}
