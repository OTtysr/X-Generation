package dev.xgeneration.scarletwitch;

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

/** Network channel syncing Scarlet Witch Chaos Form, Hex Dome, telekinesis rings, MCU animations & 3D VFX. */
public final class ScarletWitchFx {
    public enum Pose {
        NONE,
        BOLT_LEFT,
        BOLT_RIGHT,
        SPIRAL_BEAM,
        GRAB_HOLD,
        CRUSH_SLAM,
        WARD_HOLD,
        WARD_PULSE,
        RIFT_GATHER,
        RIFT_TEAR,
        HEX_ASCEND,
        HEX_FINALE
    }

    public enum VfxKind {
        CHAOS_BOLT,        // Arcing crimson hex orb & star burst
        SPIRAL_BEAM,       // Piercing double-helix scarlet beam
        TELEKINESIS_SLAM,  // Impact wave when slamming grabbed targets
        REALITY_CRUSH,     // Imploding crimson reality crush rings
        WARD_PULSE,        // 10-block expanding runic counter ring
        REALITY_RIFT,      // 3D black-crimson jagged space tear
        REALITY_EXECUTE,   // Shattering crimson reality shards on execute
        HEX_ASCEND_PILLAR, // Skyward scarlet beam + triple ascending rune rings
        HEX_FINALE         // Cataclysmic "No More..." Hex detonation wave
    }

    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
        XGeneration.id("scarlet_witch_fx"), () -> "1", "1"::equals, "1"::equals);

    private ScarletWitchFx() {}

    static void register() {
        CHANNEL.registerMessage(0, StatusPacket.class, StatusPacket::write, StatusPacket::read,
            StatusPacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(1, PosePacket.class, PosePacket::write, PosePacket::read,
            PosePacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(2, VfxPacket.class, VfxPacket::write, VfxPacket::read,
            VfxPacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    static void syncStatus(ServerPlayer src, boolean flying, boolean chaosForm, boolean shieldActive,
                           int castingTicks, int hexTicks, Vec3 hexCenter, int[] heldIds, float shake) {
        var pkt = new StatusPacket(
            src.getId(), flying, chaosForm, shieldActive, castingTicks, hexTicks,
            hexCenter != null ? hexCenter.x : 0.0,
            hexCenter != null ? hexCenter.y : 0.0,
            hexCenter != null ? hexCenter.z : 0.0,
            heldIds, shake
        );
        for (ServerPlayer viewer : src.serverLevel().players()) {
            if (viewer.connection != null && viewer.distanceToSqr(src) <= 128 * 128) {
                CHANNEL.send(PacketDistributor.PLAYER.with(() -> viewer), pkt);
            }
        }
    }

    static void broadcastPose(ServerPlayer src, Pose pose, int durationTicks) {
        var pkt = new PosePacket(src.getId(), pose, durationTicks);
        for (ServerPlayer viewer : src.serverLevel().players()) {
            if (viewer.connection != null && viewer.distanceToSqr(src) <= 112 * 112) {
                CHANNEL.send(PacketDistributor.PLAYER.with(() -> viewer), pkt);
            }
        }
    }

    public static void broadcastVfx(ServerLevel level, VfxKind kind, int ownerId, Vec3 origin, Vec3 target,
                                    float radius, int durationTicks) {
        var pkt = new VfxPacket(kind, level.dimension().location(), ownerId, origin, target, radius, durationTicks);
        for (ServerPlayer viewer : level.players()) {
            if (viewer.connection != null && viewer.distanceToSqr(origin) <= 128 * 128) {
                CHANNEL.send(PacketDistributor.PLAYER.with(() -> viewer), pkt);
            }
        }
    }

    public record StatusPacket(int entityId, boolean flying, boolean chaosForm, boolean shieldActive,
                               int castingTicks, int hexTicks, double hexX, double hexY, double hexZ,
                               int[] heldIds, float shake) {
        void write(FriendlyByteBuf buf) {
            buf.writeVarInt(entityId);
            buf.writeBoolean(flying);
            buf.writeBoolean(chaosForm);
            buf.writeBoolean(shieldActive);
            buf.writeVarInt(castingTicks);
            buf.writeVarInt(hexTicks);
            buf.writeDouble(hexX); buf.writeDouble(hexY); buf.writeDouble(hexZ);
            buf.writeVarInt(heldIds.length);
            for (int id : heldIds) buf.writeVarInt(id);
            buf.writeFloat(shake);
        }

        static StatusPacket read(FriendlyByteBuf buf) {
            int eid = buf.readVarInt();
            boolean fly = buf.readBoolean();
            boolean chaos = buf.readBoolean();
            boolean shield = buf.readBoolean();
            int cast = buf.readVarInt();
            int hex = buf.readVarInt();
            double hx = buf.readDouble(), hy = buf.readDouble(), hz = buf.readDouble();
            int n = Math.min(8, Math.max(0, buf.readVarInt()));
            int[] held = new int[n];
            for (int i = 0; i < n; i++) held[i] = buf.readVarInt();
            float sh = buf.readFloat();
            return new StatusPacket(eid, fly, chaos, shield, cast, hex, hx, hy, hz, held, sh);
        }

        void handle(Supplier<NetworkEvent.Context> ctxSupplier) {
            var ctx = ctxSupplier.get();
            ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ScarletWitchClient.onStatus(this)));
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
            ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ScarletWitchAnimation.onPose(this)));
            ctx.setPacketHandled(true);
        }
    }

    public record VfxPacket(VfxKind kind, ResourceLocation dim, int ownerId, Vec3 origin, Vec3 target,
                            float radius, int durationTicks) {
        void write(FriendlyByteBuf buf) {
            buf.writeEnum(kind);
            buf.writeResourceLocation(dim);
            buf.writeVarInt(ownerId);
            buf.writeDouble(origin.x); buf.writeDouble(origin.y); buf.writeDouble(origin.z);
            buf.writeDouble(target.x); buf.writeDouble(target.y); buf.writeDouble(target.z);
            buf.writeFloat(radius);
            buf.writeVarInt(durationTicks);
        }

        static VfxPacket read(FriendlyByteBuf buf) {
            return new VfxPacket(
                buf.readEnum(VfxKind.class),
                buf.readResourceLocation(),
                buf.readVarInt(),
                new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble()),
                new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble()),
                buf.readFloat(),
                buf.readVarInt()
            );
        }

        void handle(Supplier<NetworkEvent.Context> ctxSupplier) {
            var ctx = ctxSupplier.get();
            ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ScarletWitchVfx.onVfx(this)));
            ctx.setPacketHandled(true);
        }
    }
}
