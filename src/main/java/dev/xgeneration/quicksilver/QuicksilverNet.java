package dev.xgeneration.quicksilver;

import dev.xgeneration.XGeneration;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.Optional;

public final class QuicksilverNet {
    private QuicksilverNet() {}

    private static final String VERSION = "1";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            XGeneration.id("quicksilver"), () -> VERSION, VERSION::equals, VERSION::equals);

    private record Cycle(int delta) {}
    private record Sync(int entityId, java.util.UUID uuid, byte gear) {}
    private record Strike(byte kind, int targetId, float dx, float dy, float dz) {}
    private record DashSync(byte kind, float vx, float vy, float vz, byte ticks) {}

    public static void register() {
        CHANNEL.registerMessage(0, Cycle.class, (m, buf) -> buf.writeByte(m.delta),
                buf -> new Cycle(buf.readByte()), (m, ctx) -> {
                    var c = ctx.get();
                    var sender = c.getSender();
                    if (sender != null) c.enqueueWork(() -> Quicksilver.cycle(sender, m.delta));
                    c.setPacketHandled(true);
                }, Optional.of(NetworkDirection.PLAY_TO_SERVER));

        CHANNEL.registerMessage(1, Sync.class, (m, buf) -> {
            buf.writeVarInt(m.entityId);
            buf.writeUUID(m.uuid);
            buf.writeByte(m.gear);
        }, buf -> new Sync(buf.readVarInt(), buf.readUUID(), buf.readByte()), (m, ctx) -> {
            var c = ctx.get();
            c.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                    () -> () -> ClientHooks.receive(m.uuid, m.gear)));
            c.setPacketHandled(true);
        }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));

        CHANNEL.registerMessage(2, Strike.class, (m, buf) -> {
            buf.writeByte(m.kind);
            buf.writeVarInt(m.targetId);
            buf.writeFloat(m.dx);
            buf.writeFloat(m.dy);
            buf.writeFloat(m.dz);
        }, buf -> new Strike(buf.readByte(), buf.readVarInt(), buf.readFloat(), buf.readFloat(), buf.readFloat()), (m, ctx) -> {
            var c = ctx.get();
            c.enqueueWork(() -> {
                ServerPlayer sender = c.getSender();
                if (sender != null) QuicksilverStrike.request(sender, m.kind, m.targetId,
                        new net.minecraft.world.phys.Vec3(m.dx, m.dy, m.dz));
            });
            c.setPacketHandled(true);
        }, Optional.of(NetworkDirection.PLAY_TO_SERVER));

        CHANNEL.registerMessage(3, DashSync.class, (m, buf) -> {
            buf.writeByte(m.kind);
            buf.writeFloat(m.vx);
            buf.writeFloat(m.vy);
            buf.writeFloat(m.vz);
            buf.writeByte(m.ticks);
        }, buf -> new DashSync(buf.readByte(), buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readByte()), (m, ctx) -> {
            var c = ctx.get();
            c.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                    () -> () -> ClientHooks.dashSync(m.kind, m.vx, m.vy, m.vz, m.ticks)));
            c.setPacketHandled(true);
        }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    public static void sendStrike(byte kind, int targetId, net.minecraft.world.phys.Vec3 dir) {
        CHANNEL.sendToServer(new Strike(kind, targetId, (float) dir.x, (float) dir.y, (float) dir.z));
    }

    static void sendDashSync(ServerPlayer player, byte kind, net.minecraft.world.phys.Vec3 vel, int ticks) {
        if (player.connection == null) return;
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                new DashSync(kind, (float) vel.x, (float) vel.y, (float) vel.z, (byte) Math.min(127, ticks)));
    }

    public static void sendCycle(int delta) {
        CHANNEL.sendToServer(new Cycle(delta));
    }

    static void sync(ServerPlayer player, Quicksilver.Gear gear) {
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> player),
                new Sync(player.getId(), player.getUUID(), (byte) gear.ordinal()));
    }

    /** Client-only lookup, isolated so this class can load on a dedicated server. */
    private static final class ClientHooks {
        private static void receive(java.util.UUID uuid, byte ordinal) {
            dev.xgeneration.quicksilver.client.QuicksilverClient.receive(uuid, ordinal);
        }

        private static void dashSync(byte kind, float vx, float vy, float vz, byte ticks) {
            dev.xgeneration.quicksilver.client.QuicksilverStrikeClient.receiveSync(kind, vx, vy, vz, ticks);
        }
    }
}