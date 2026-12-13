package dev.xgeneration.cyclops;

import dev.xgeneration.XGeneration;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/** S2C visual & HUD state synchronization for Cyclops beams, gear, heat, and visor pose. */
public final class CyclopsFx {
    enum Kind {
        BEAM,           // Single/sustained ruby-quartz beam
        RICOCHET,       // Multi-segment bounced beam polyline
        LANCE,          // Ultra-thin high-intensity piercing beam
        WIDE_SWEEP,     // Wide fan wave
        VENT_RING,      // Thermal vent radial shockwave ring
        VISOR_OFF,      // Full-power massive torrent beam
        RECOIL_PULSE    // Kinetic recoil burst + ground impact ring
    }

    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
        XGeneration.id("cyclops_fx"), () -> "1", "1"::equals, "1"::equals);

    private CyclopsFx() {}

    static void register() {
        CHANNEL.registerMessage(0, StatusPacket.class, StatusPacket::write, StatusPacket::read,
            StatusPacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(1, BeamPacket.class, BeamPacket::write, BeamPacket::read,
            BeamPacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    static void sendStatus(ServerPlayer player, int gearOrdinal, float heat, int cdTicks,
                           boolean overheated, boolean firing, boolean aimingRicochet,
                           int lockedEntityId, int visorOpenTicks, float shake) {
        if (player.connection == null) return;
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
            new StatusPacket(player.getId(), gearOrdinal, heat, cdTicks, overheated, firing,
                aimingRicochet, lockedEntityId, visorOpenTicks, shake));
    }

    static void broadcastBeam(ServerPlayer owner, Kind kind, List<Vec3> points, float radius, int durationTicks, int gearPercent) {
        if (points.isEmpty()) return;
        var level = owner.serverLevel();
        var pkt = new BeamPacket(kind, level.dimension().location(), owner.getId(), List.copyOf(points), radius, durationTicks, gearPercent);
        Vec3 anchor = points.get(0);
        for (var p : level.players()) {
            if (p.connection != null && (p == owner || p.distanceToSqr(anchor) <= 112 * 112)) {
                CHANNEL.send(PacketDistributor.PLAYER.with(() -> p), pkt);
            }
        }
    }

    public static void broadcastMobBeam(net.minecraft.world.entity.LivingEntity mob, Vec3 from, Vec3 to, float radius, int durationTicks) {
        if (!(mob.level() instanceof net.minecraft.server.level.ServerLevel level)) return;
        var pkt = new BeamPacket(Kind.BEAM, level.dimension().location(), mob.getId(), List.of(from, to), radius, durationTicks, 50);
        for (var p : level.players()) {
            if (p.connection != null && p.distanceToSqr(from) <= 96 * 96) {
                CHANNEL.send(PacketDistributor.PLAYER.with(() -> p), pkt);
            }
        }
    }

    record StatusPacket(int entityId, int gearOrdinal, float heat, int cdTicks,
                        boolean overheated, boolean firing, boolean aimingRicochet,
                        int lockedEntityId, int visorOpenTicks, float shake) {
        void write(FriendlyByteBuf buf) {
            buf.writeVarInt(entityId);
            buf.writeByte(gearOrdinal);
            buf.writeFloat(heat);
            buf.writeVarInt(cdTicks);
            buf.writeBoolean(overheated);
            buf.writeBoolean(firing);
            buf.writeBoolean(aimingRicochet);
            buf.writeVarInt(lockedEntityId);
            buf.writeVarInt(visorOpenTicks);
            buf.writeFloat(shake);
        }

        static StatusPacket read(FriendlyByteBuf buf) {
            return new StatusPacket(buf.readVarInt(), buf.readByte(), buf.readFloat(), buf.readVarInt(),
                buf.readBoolean(), buf.readBoolean(), buf.readBoolean(), buf.readVarInt(), buf.readVarInt(), buf.readFloat());
        }

        void handle(Supplier<NetworkEvent.Context> ctxSupplier) {
            var ctx = ctxSupplier.get();
            ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> CyclopsClient.onStatus(this)));
            ctx.setPacketHandled(true);
        }
    }

    record BeamPacket(Kind kind, ResourceLocation dim, int ownerId, List<Vec3> points,
                      float radius, int durationTicks, int gearPercent) {
        void write(FriendlyByteBuf buf) {
            buf.writeEnum(kind);
            buf.writeResourceLocation(dim);
            buf.writeVarInt(ownerId);
            buf.writeVarInt(points.size());
            for (Vec3 p : points) {
                buf.writeDouble(p.x);
                buf.writeDouble(p.y);
                buf.writeDouble(p.z);
            }
            buf.writeFloat(radius);
            buf.writeVarInt(durationTicks);
            buf.writeVarInt(gearPercent);
        }

        static BeamPacket read(FriendlyByteBuf buf) {
            Kind kind = buf.readEnum(Kind.class);
            ResourceLocation dim = buf.readResourceLocation();
            int ownerId = buf.readVarInt();
            int n = Math.min(buf.readVarInt(), 16);
            List<Vec3> pts = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                pts.add(new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble()));
            }
            return new BeamPacket(kind, dim, ownerId, pts, buf.readFloat(), buf.readVarInt(), buf.readVarInt());
        }

        void handle(Supplier<NetworkEvent.Context> ctxSupplier) {
            var ctx = ctxSupplier.get();
            ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> CyclopsBeamRenderer.receive(this)));
            ctx.setPacketHandled(true);
        }
    }
}
