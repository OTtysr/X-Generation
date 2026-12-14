package dev.xgeneration.blackbolt;

import dev.xgeneration.XGeneration;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.Optional;
import java.util.function.Supplier;

/** Network channel syncing Black Bolt flight/wings, skill poses, forehead tuning-fork glow, and quasi-sonic 3D VFX. */
public final class BlackBoltFx {
    public enum Pose {
        NONE,
        FLIGHT_GLIDE,
        WHISPER_CHARGE,
        WHISPER_RELEASE,
        KINGS_FIST,
        FORK_BEAM,
        ROAR_INHALE,
        ROAR_UNLEASH
    }

    public enum WaveKind {
        WHISPER_CONE,     // Propagating concentric quasi-sonic ripple rings along aim vector
        KINGS_FIST_SHOCK, // Concentrated silver-blue electron punch shockwave
        FORK_BEAM,        // Razor-sharp forehead electron particle beam
        ROAR_INHALE,      // Contracting suction rings pulling air toward mouth
        ROAR_TORRENT,     // Massive 32-block multi-ring quasi-sonic destruction corridor
        CHAT_WHISPER      // Subtle accidental "Vow of Silence" chat whisper ripple
    }

    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
        XGeneration.id("black_bolt_fx"), () -> "1", "1"::equals, "1"::equals);

    private BlackBoltFx() {}

    static void register() {
        CHANNEL.registerMessage(0, StatusPacket.class, StatusPacket::write, StatusPacket::read,
            StatusPacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(1, PosePacket.class, PosePacket::write, PosePacket::read,
            PosePacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(2, WavePacket.class, WavePacket::write, WavePacket::read,
            WavePacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    static void syncStatus(ServerPlayer source, boolean flying, float whisperCharge, int roarInhaleTicks, int forkGlowTicks, float shake) {
        var pkt = new StatusPacket(source.getId(), flying, whisperCharge, roarInhaleTicks, forkGlowTicks, shake);
        for (ServerPlayer viewer : source.serverLevel().players()) {
            if (viewer.connection != null && viewer.distanceToSqr(source) <= 96 * 96) {
                CHANNEL.send(PacketDistributor.PLAYER.with(() -> viewer), pkt);
            }
        }
    }

    static void broadcastPose(ServerPlayer source, Pose pose, int durationTicks) {
        var pkt = new PosePacket(source.getId(), pose, durationTicks);
        for (ServerPlayer viewer : source.serverLevel().players()) {
            if (viewer.connection != null && viewer.distanceToSqr(source) <= 96 * 96) {
                CHANNEL.send(PacketDistributor.PLAYER.with(() -> viewer), pkt);
            }
        }
    }

    public static void broadcastWave(ServerLevel level, WaveKind kind, int ownerId, Vec3 origin, Vec3 dir,
                                     float range, float radius, int durationTicks) {
        var pkt = new WavePacket(kind, level.dimension().location(), ownerId, origin, dir, range, radius, durationTicks);
        for (ServerPlayer viewer : level.players()) {
            if (viewer.connection != null && viewer.distanceToSqr(origin) <= 112 * 112) {
                CHANNEL.send(PacketDistributor.PLAYER.with(() -> viewer), pkt);
            }
        }
    }

    public record StatusPacket(int entityId, boolean flying, float whisperCharge, int roarInhaleTicks,
                               int forkGlowTicks, float shake) {
        void write(FriendlyByteBuf buf) {
            buf.writeVarInt(entityId);
            buf.writeBoolean(flying);
            buf.writeFloat(whisperCharge);
            buf.writeVarInt(roarInhaleTicks);
            buf.writeVarInt(forkGlowTicks);
            buf.writeFloat(shake);
        }

        static StatusPacket read(FriendlyByteBuf buf) {
            return new StatusPacket(buf.readVarInt(), buf.readBoolean(), buf.readFloat(),
                buf.readVarInt(), buf.readVarInt(), buf.readFloat());
        }

        void handle(Supplier<NetworkEvent.Context> ctxSupplier) {
            var ctx = ctxSupplier.get();
            ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> BlackBoltClient.onStatus(this)));
            ctx.setPacketHandled(true);
        }
    }

    public record PosePacket(int entityId, Pose pose, int durationTicks) {
        void write(FriendlyByteBuf buf) {
            buf.writeVarInt(entityId);
            buf.writeEnum(pose);
            buf.writeVarInt(durationTicks);
        }

        static PosePacket read(FriendlyByteBuf buf) {
            return new PosePacket(buf.readVarInt(), buf.readEnum(Pose.class), buf.readVarInt());
        }

        void handle(Supplier<NetworkEvent.Context> ctxSupplier) {
            var ctx = ctxSupplier.get();
            ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> BlackBoltAnimation.onPose(this)));
            ctx.setPacketHandled(true);
        }
    }

    public record WavePacket(WaveKind kind, ResourceLocation dim, int ownerId, Vec3 origin, Vec3 dir,
                             float range, float radius, int durationTicks) {
        void write(FriendlyByteBuf buf) {
            buf.writeEnum(kind);
            buf.writeResourceLocation(dim);
            buf.writeVarInt(ownerId);
            buf.writeDouble(origin.x); buf.writeDouble(origin.y); buf.writeDouble(origin.z);
            buf.writeDouble(dir.x); buf.writeDouble(dir.y); buf.writeDouble(dir.z);
            buf.writeFloat(range);
            buf.writeFloat(radius);
            buf.writeVarInt(durationTicks);
        }

        static WavePacket read(FriendlyByteBuf buf) {
            return new WavePacket(
                buf.readEnum(WaveKind.class),
                buf.readResourceLocation(),
                buf.readVarInt(),
                new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble()),
                new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble()),
                buf.readFloat(),
                buf.readFloat(),
                buf.readVarInt()
            );
        }

        void handle(Supplier<NetworkEvent.Context> ctxSupplier) {
            var ctx = ctxSupplier.get();
            ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> BlackBoltVfx.onWave(this)));
            ctx.setPacketHandled(true);
        }
    }
}
