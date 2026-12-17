package dev.xgeneration.phoenixfive;

import dev.xgeneration.XGeneration;
import io.netty.handler.codec.DecoderException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/** Cosmetic server snapshots on an optional channel; does not change PhoenixFiveFx. */
final class PhoenixCrossNet {
    static final int MAX_POINTS = 24;
    private static final double MAX_COORD = 32_000_000.0;
    private static final String PROTOCOL = "1";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            XGeneration.id("phoenix_cross_fx"), () -> PROTOCOL,
            PhoenixCrossNet::compatible, PhoenixCrossNet::compatible);
    // Forge fires these tracking events with the actual entity pairing. Keeping
    // the viewers individually lets us omit ones without the optional channel.
    private static final Map<ServerPlayer, Set<ServerPlayer>> TRACKERS = new IdentityHashMap<>();
    private static boolean registered;

    private PhoenixCrossNet() {}

    private static boolean compatible(String remote) {
        return PROTOCOL.equals(remote) || NetworkRegistry.ABSENT.version().equals(remote);
    }

    static synchronized void register() {
        if (registered) return;
        CHANNEL.registerMessage(0, Snapshot.class, Snapshot::encode, Snapshot::decode,
                PhoenixCrossNet::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        MinecraftForge.EVENT_BUS.addListener(PhoenixCrossNet::startTracking);
        MinecraftForge.EVENT_BUS.addListener(PhoenixCrossNet::stopTracking);
        MinecraftForge.EVENT_BUS.addListener(PhoenixCrossNet::logout);
        MinecraftForge.EVENT_BUS.addListener(PhoenixCrossNet::serverStopped);
        registered = true;
    }

    static void send(ServerPlayer owner, List<Vec3> first, List<Vec3> second,
                     Vec3 intersection, boolean erupt) {
        if (!registered || owner == null || !valid(first) || !valid(second)
                || (intersection != null && !finite(intersection))) return;
        var packet = new Snapshot(owner.serverLevel().dimension().location(), owner.getId(),
                List.copyOf(first), List.copyOf(second), intersection, erupt);
        sendTo(owner, packet);
        Set<ServerPlayer> watchers = TRACKERS.get(owner);
        if (watchers == null) return;
        for (ServerPlayer viewer : watchers) {
            if (viewer != owner && viewer.serverLevel() == owner.serverLevel()) {
                sendTo(viewer, packet);
            }
        }
    }

    private static void sendTo(ServerPlayer viewer, Snapshot packet) {
        if (viewer.connection != null && CHANNEL.isRemotePresent(viewer.connection.connection)) {
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> viewer), packet);
        }
    }

    private static void startTracking(PlayerEvent.StartTracking e) {
        if (e.getEntity() instanceof ServerPlayer viewer
                && e.getTarget() instanceof ServerPlayer owner && viewer != owner) {
            TRACKERS.computeIfAbsent(owner, ignored -> new HashSet<>()).add(viewer);
        }
    }

    private static void stopTracking(PlayerEvent.StopTracking e) {
        if (e.getEntity() instanceof ServerPlayer viewer && e.getTarget() instanceof ServerPlayer owner) {
            Set<ServerPlayer> watchers = TRACKERS.get(owner);
            if (watchers != null) {
                watchers.remove(viewer);
                if (watchers.isEmpty()) TRACKERS.remove(owner);
            }
        }
    }

    private static void logout(PlayerEvent.PlayerLoggedOutEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer player)) return;
        TRACKERS.remove(player);
        TRACKERS.values().removeIf(watchers -> {
            watchers.remove(player);
            return watchers.isEmpty();
        });
    }

    private static void serverStopped(ServerStoppedEvent e) {
        TRACKERS.clear();
    }

    private static void handle(Snapshot packet, java.util.function.Supplier<NetworkEvent.Context> supplier) {
        var context = supplier.get();
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientDispatch.receive(packet)));
        context.setPacketHandled(true);
    }

    private static final class ClientDispatch {
        private static void receive(Snapshot packet) {
            var level = Minecraft.getInstance().level;
            if (level == null || !level.dimension().location().equals(packet.dimension())) return;
            PhoenixCrossClient.receive(packet.ownerId(), packet.first(), packet.second(),
                    packet.intersection(), packet.erupt());
        }
    }

    private static boolean valid(List<Vec3> points) {
        if (points == null || points.size() > MAX_POINTS) return false;
        for (Vec3 point : points) if (!finite(point)) return false;
        return true;
    }

    private static boolean finite(Vec3 p) {
        return p != null && finite(p.x) && finite(p.y) && finite(p.z);
    }

    private static boolean finite(double value) {
        return Double.isFinite(value) && Math.abs(value) <= MAX_COORD;
    }

    private static void writePoint(FriendlyByteBuf b, Vec3 p) {
        b.writeDouble(p.x);
        b.writeDouble(p.y);
        b.writeDouble(p.z);
    }

    private static Vec3 readPoint(FriendlyByteBuf b) {
        Vec3 p = new Vec3(b.readDouble(), b.readDouble(), b.readDouble());
        if (!finite(p)) throw new DecoderException("Invalid Phoenix cross coordinate");
        return p;
    }

    private static void writePoints(FriendlyByteBuf b, List<Vec3> points) {
        b.writeByte(points.size());
        for (Vec3 p : points) writePoint(b, p);
    }

    private static List<Vec3> readPoints(FriendlyByteBuf b) {
        int count = b.readUnsignedByte();
        if (count > MAX_POINTS) throw new DecoderException("Too many Phoenix cross points: " + count);
        var points = new ArrayList<Vec3>(count);
        for (int i = 0; i < count; ++i) points.add(readPoint(b));
        return List.copyOf(points);
    }

    private record Snapshot(ResourceLocation dimension, int ownerId, List<Vec3> first,
                            List<Vec3> second, Vec3 intersection, boolean erupt) {
        private static void encode(Snapshot packet, FriendlyByteBuf b) {
            b.writeResourceLocation(packet.dimension);
            b.writeVarInt(packet.ownerId);
            writePoints(b, packet.first);
            writePoints(b, packet.second);
            b.writeBoolean(packet.intersection != null);
            if (packet.intersection != null) writePoint(b, packet.intersection);
            b.writeBoolean(packet.erupt);
        }

        private static Snapshot decode(FriendlyByteBuf b) {
            ResourceLocation dimension = b.readResourceLocation();
            int ownerId = b.readVarInt();
            if (ownerId < 0) throw new DecoderException("Invalid Phoenix cross owner ID");
            List<Vec3> first = readPoints(b);
            List<Vec3> second = readPoints(b);
            Vec3 intersection = b.readBoolean() ? readPoint(b) : null;
            return new Snapshot(dimension, ownerId, first, second, intersection, b.readBoolean());
        }
    }
}
