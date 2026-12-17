package dev.xgeneration.phoenixfive;

import dev.xgeneration.XGeneration;
import net.minecraft.network.FriendlyByteBuf;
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

/**
 * Network channel syncing Phoenix Cyclops v2 Rage/Dark Phoenix status, exact Blockbench animations,
 * and volumetric laser/ricochet/wing/cocoon VFX to all tracking clients.
 */
public final class PhoenixFiveFx {
    private static final String PROTOCOL = "2";
    private static SimpleChannel channel;
    private static int nextId;

    public enum BeamType {
        CONTINUOUS_LASER,
        WRATH_CONTINUOUS_LASER,
        RICOCHET_ARC,
        CHARGED_CANNON,
        SUPPRESS_SWEEP,
        FIRE_FINISHER,
        COCOON_BURST,
        EMBRACE_LIFT,
        WRATH_ASCEND,
        DARK_TRANSFORM,
        SUMMON_PILLAR
    }

    private PhoenixFiveFx() {}

    public static void init() {
        if (channel != null) return;
        PhoenixCrossNet.register();
        channel = NetworkRegistry.newSimpleChannel(
            XGeneration.id("phoenix_five_fx"),
            () -> PROTOCOL, PROTOCOL::equals, PROTOCOL::equals
        );
        channel.registerMessage(nextId++, StatusPacket.class, StatusPacket::encode, StatusPacket::decode, StatusPacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        channel.registerMessage(nextId++, AnimPacket.class, AnimPacket::encode, AnimPacket::decode, AnimPacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        channel.registerMessage(nextId++, BeamPacket.class, BeamPacket::encode, BeamPacket::decode, BeamPacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    public static void broadcastStatus(ServerPlayer p, float rage, boolean darkPhoenix,
                                       int cosmicFireTicks, int comboCount, int wrathTicks,
                                       int cocoonTicks, int embraceTicks, int embraceTargetId,
                                       float chargeRatio, float cdFire, float cdGentleness,
                                       float cdEmbrace, float cdWrath, float shake) {
        if (channel == null) return;
        channel.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> p),
            new StatusPacket(p.getId(), rage, darkPhoenix, cosmicFireTicks, comboCount, wrathTicks,
                cocoonTicks, embraceTicks, embraceTargetId, chargeRatio,
                cdFire, cdGentleness, cdEmbrace, cdWrath, shake));
    }

    public static void broadcastAnim(ServerPlayer p, String animName, float speedMult, int durationTicks, boolean forceRestart) {
        if (channel == null) return;
        channel.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> p),
            new AnimPacket(p.getId(), animName == null ? "" : animName, speedMult, durationTicks, forceRestart));
    }

    public static void broadcastBeam(ServerLevel lvl, BeamType type, Vec3 from, Vec3 to, float scale, boolean darkPhoenix) {
        broadcastBeam(lvl, type, -1, from, to, scale, darkPhoenix);
    }

    public static void broadcastBeam(ServerLevel lvl, BeamType type, int ownerId, Vec3 from, Vec3 to, float scale, boolean darkPhoenix) {
        if (channel == null) return;
        channel.send(PacketDistributor.NEAR.with(() -> new PacketDistributor.TargetPoint(from.x, from.y, from.z, 112.0, lvl.dimension())),
            new BeamPacket(type, ownerId, from.x, from.y, from.z, to.x, to.y, to.z, scale, darkPhoenix));
    }

    public record StatusPacket(int entityId, float rage, boolean darkPhoenix,
                               int cosmicFireTicks, int comboCount, int wrathTicks,
                               int cocoonTicks, int embraceTicks, int embraceTargetId,
                               float chargeRatio, float cdFire, float cdGentleness,
                               float cdEmbrace, float cdWrath, float shake) {
        static void encode(StatusPacket m, FriendlyByteBuf b) {
            b.writeVarInt(m.entityId);
            b.writeFloat(m.rage);
            b.writeBoolean(m.darkPhoenix);
            b.writeVarInt(m.cosmicFireTicks);
            b.writeVarInt(m.comboCount);
            b.writeVarInt(m.wrathTicks);
            b.writeVarInt(m.cocoonTicks);
            b.writeVarInt(m.embraceTicks);
            b.writeInt(m.embraceTargetId);
            b.writeFloat(m.chargeRatio);
            b.writeFloat(m.cdFire);
            b.writeFloat(m.cdGentleness);
            b.writeFloat(m.cdEmbrace);
            b.writeFloat(m.cdWrath);
            b.writeFloat(m.shake);
        }

        static StatusPacket decode(FriendlyByteBuf b) {
            return new StatusPacket(
                b.readVarInt(), b.readFloat(), b.readBoolean(),
                b.readVarInt(), b.readVarInt(), b.readVarInt(),
                b.readVarInt(), b.readVarInt(), b.readInt(),
                b.readFloat(), b.readFloat(), b.readFloat(),
                b.readFloat(), b.readFloat(), b.readFloat()
            );
        }

        static void handle(StatusPacket m, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> PhoenixFiveClient.onStatus(m)));
            ctx.get().setPacketHandled(true);
        }
    }

    public record AnimPacket(int entityId, String animName, float speedMult, int durationTicks, boolean forceRestart) {
        static void encode(AnimPacket m, FriendlyByteBuf b) {
            b.writeVarInt(m.entityId);
            b.writeUtf(m.animName, 48);
            b.writeFloat(m.speedMult);
            b.writeInt(m.durationTicks);
            b.writeBoolean(m.forceRestart);
        }

        static AnimPacket decode(FriendlyByteBuf b) {
            return new AnimPacket(b.readVarInt(), b.readUtf(48), b.readFloat(), b.readInt(), b.readBoolean());
        }

        static void handle(AnimPacket m, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> PhoenixFiveAnimation.onAnim(m)));
            ctx.get().setPacketHandled(true);
        }
    }

    public record BeamPacket(BeamType type, int ownerId, double x1, double y1, double z1, double x2, double y2, double z2,
                             float scale, boolean darkPhoenix) {
        static void encode(BeamPacket m, FriendlyByteBuf b) {
            b.writeEnum(m.type);
            b.writeInt(m.ownerId);
            b.writeDouble(m.x1); b.writeDouble(m.y1); b.writeDouble(m.z1);
            b.writeDouble(m.x2); b.writeDouble(m.y2); b.writeDouble(m.z2);
            b.writeFloat(m.scale);
            b.writeBoolean(m.darkPhoenix);
        }

        static BeamPacket decode(FriendlyByteBuf b) {
            return new BeamPacket(
                b.readEnum(BeamType.class),
                b.readInt(),
                b.readDouble(), b.readDouble(), b.readDouble(),
                b.readDouble(), b.readDouble(), b.readDouble(),
                b.readFloat(), b.readBoolean()
            );
        }

        static void handle(BeamPacket m, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> PhoenixFiveVfx.onBeam(m)));
            ctx.get().setPacketHandled(true);
        }
    }
}
