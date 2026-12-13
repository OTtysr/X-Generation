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

/** S2C visual, animation pose, and HUD state synchronization for Cyclops. */
public final class CyclopsFx {
    enum Kind {
        BEAM,           // Single/sustained ruby-quartz beam
        RICOCHET,       // Multi-segment bounced beam polyline
        LANCE,          // Ultra-thin high-intensity piercing beam
        WIDE_SWEEP,     // Wide fan wave
        VENT_RING,      // Thermal vent 3D spherical heat dome + Photon steam/embers
        VISOR_OFF,      // Full-power massive torrent beam
        RECOIL_PULSE    // Kinetic recoil burst + ground impact shock
    }

    /** Distinct custom player animations for all 7 Cyclops skill slots (+ sneak variants). */
    enum Pose {
        NONE,
        OPTIC_BLAST,      // Slot 0: iconic two-finger visor brace + gear-scaled recoil lean
        GEAR_UP,          // Slot 1: crisp temple dial flick upward
        GEAR_DOWN,        // Slot 1 (sneak): crisp temple dial flick downward
        KINETIC_RECOIL,   // Slot 2: X-Men '97 reverse aerial slide / tucked-leg recoil pose
        RICOCHET_AIM,     // Slot 3 (hold): visor sighting + left-arm geometry framing
        RICOCHET_FIRE,    // Slot 3 (release): crisp precision discharge recoil
        PIERCING_LANCE,   // Slot 3 (sneak): two-hand sniper visor cup brace
        WIDE_SWEEP,       // Slot 4: dramatic horizontal left-to-right visor sweep
        TACTICAL_LOCK,    // Slot 5 (tap): left-hand scanner tap + right-hand target point
        THERMAL_VENT,     // Slot 5 (sneak): cross-guard compression -> explosive outward vent fling
        VISOR_OFF_CHARGE, // Slot 6 (charge): both hands reach up to lift visor
        VISOR_OFF_TORRENT // Slot 6 (torrent): arms flung back, chest arched, full power unleashed
    }

    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
        XGeneration.id("cyclops_fx"), () -> "2", "2"::equals, "2"::equals);

    private CyclopsFx() {}

    static void register() {
        CHANNEL.registerMessage(0, StatusPacket.class, StatusPacket::write, StatusPacket::read,
            StatusPacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(1, BeamPacket.class, BeamPacket::write, BeamPacket::read,
            BeamPacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(2, PosePacket.class, PosePacket::write, PosePacket::read,
            PosePacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    static void sendStatus(ServerPlayer player, int gearOrdinal, float heat, int cdTicks,
                           boolean overheated, boolean firing, boolean aimingRicochet,
                           int lockedEntityId, int visorOpenTicks, float shake) {
        if (player.connection == null) return;
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
            new StatusPacket(player.getId(), gearOrdinal, heat, cdTicks, overheated, firing,
                aimingRicochet, lockedEntityId, visorOpenTicks, shake));
    }

    static void broadcastPose(ServerPlayer owner, Pose pose, int durationTicks, int gearOrdinal) {
        var level = owner.serverLevel();
        var pkt = new PosePacket(owner.getId(), pose, durationTicks, gearOrdinal);
        for (var p : level.players()) {
            if (p.connection != null && (p == owner || p.distanceToSqr(owner) <= 96 * 96)) {
                CHANNEL.send(PacketDistributor.PLAYER.with(() -> p), pkt);
            }
        }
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

    record PosePacket(int entityId, Pose pose, int durationTicks, int gearOrdinal) {
        void write(FriendlyByteBuf buf) {
            buf.writeVarInt(entityId);
            buf.writeEnum(pose);
            buf.writeVarInt(durationTicks);
            buf.writeByte(gearOrdinal);
        }

        static PosePacket read(FriendlyByteBuf buf) {
            return new PosePacket(buf.readVarInt(), buf.readEnum(Pose.class), buf.readVarInt(), buf.readByte());
        }

        void handle(Supplier<NetworkEvent.Context> ctxSupplier) {
            var ctx = ctxSupplier.get();
            ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> CyclopsAnimation.onPose(this)));
            ctx.setPacketHandled(true);
        }
    }
}
