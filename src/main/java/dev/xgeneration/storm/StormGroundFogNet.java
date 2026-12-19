package dev.xgeneration.storm;

import java.util.Optional;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/** Common-side transport; rendering is confined to the Dist.CLIENT receiver. */
public final class StormGroundFogNet {
    public static final double RADIUS=8.0, ELITE_RADIUS=10.0, HEIGHT=6.0;
    public static final int DURATION=240, ELITE_DURATION=320;
    static final int GATHER_TICKS=20;
    private static final double VIEW_RANGE=48;
    private static SimpleChannel channel;

    private StormGroundFogNet() {}

    static int duration(boolean elite) { return elite ? ELITE_DURATION : DURATION; }

    static double radius(boolean elite) { return elite ? ELITE_RADIUS : RADIUS; }

    public record Cue(ResourceLocation dimension,int owner,Vec3 center,Vec3 anchor,long castId,int ticksLeft,boolean elite,boolean hostile) {
        int duration() { return StormGroundFogNet.duration(elite); }

        double radius() { return StormGroundFogNet.radius(elite); }

        private static void encode(Cue msg,FriendlyByteBuf buf) {
            buf.writeResourceLocation(msg.dimension);
            buf.writeVarInt(msg.owner);
            writePoint(buf,msg.center);
            writePoint(buf,msg.anchor);
            buf.writeVarLong(msg.castId);
            buf.writeVarInt(msg.ticksLeft);
            buf.writeBoolean(msg.elite);
            buf.writeBoolean(msg.hostile);
        }

        private static Cue decode(FriendlyByteBuf buf) {
            return new Cue(buf.readResourceLocation(),buf.readVarInt(),
                    readPoint(buf),readPoint(buf),buf.readVarLong(),buf.readVarInt(),buf.readBoolean(),buf.readBoolean());
        }

        private boolean valid() {
            return owner>=0 && castId>=0 && ticksLeft>=0 && ticksLeft<=duration() && finite(center) && finite(anchor);
        }
    }

    private static void writePoint(FriendlyByteBuf buf,Vec3 point) {
        buf.writeDouble(point.x);
        buf.writeDouble(point.y);
        buf.writeDouble(point.z);
    }

    private static Vec3 readPoint(FriendlyByteBuf buf) {
        return new Vec3(buf.readDouble(),buf.readDouble(),buf.readDouble());
    }

    private static boolean finite(Vec3 point) {
        return Double.isFinite(point.x) && Double.isFinite(point.y) && Double.isFinite(point.z);
    }

    static void register(SimpleChannel shared) {
        channel=shared;
        shared.registerMessage(3,Cue.class,Cue::encode,Cue::decode,(msg,context)-> {
            var ctx=context.get();
            if (msg.valid()) ctx.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                    ()->()->StormGroundFogFx.accept(msg)));
            ctx.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    static void emit(ServerLevel level,int owner,Vec3 center,Vec3 anchor,long castId,int ticksLeft,boolean elite) {
        if (channel==null) return;
        Cue ordinary=new Cue(level.dimension().location(),owner,center,anchor,castId,ticksLeft,elite,false);
        if (!ordinary.valid()) return;
        Cue hostile=new Cue(ordinary.dimension(),owner,center,anchor,castId,ticksLeft,elite,true);
        // Resolve permissions on the server, even if the caster has left a viewer's tracking range.
        var caster=level.getEntity(owner) instanceof net.minecraft.server.level.ServerPlayer p ? p : null;
        for (var viewer : level.players()) {
            if (viewer.distanceToSqr(center) > VIEW_RANGE * VIEW_RANGE) continue;
            boolean hides=ticksLeft>0 && caster!=null && caster!=viewer && !viewer.isSpectator()
                && !caster.isAlliedTo(viewer) && !viewer.isAlliedTo(caster) && caster.canHarmPlayer(viewer);
            channel.send(PacketDistributor.PLAYER.with(()->viewer),hides ? hostile : ordinary);
        }
    }
}
