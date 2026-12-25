package dev.xgeneration.quicksilver;

import dev.xgeneration.XGeneration;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

public final class QuicksilverNet {
    private static final String VERSION = "2";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            XGeneration.id("quicksilver"), () -> VERSION, VERSION::equals, VERSION::equals);

    private record Cycle(int delta) {}
    private record Sync(int entityId, UUID uuid, byte gear) {}
    private record Strike(byte kind, int targetId, float dx, float dy, float dz) {}
    private record DashSync(byte kind, float vx, float vy, float vz, byte ticks) {}
    private record ArmVortex(boolean active) {}
    private record BulletTimeSync(float cinematic, float slowFactor, float radius, boolean caster) {}
    private record TornadoSync(int id, float x, float y, float z, int ticksLeft, float scale) {}
    private record EnergySync(int energy, boolean draining) {}
    private record WallSync(boolean running, byte face) {}
    private record StateSync(UUID uuid, byte flags, byte face) {}

    private QuicksilverNet() {}

    public static void register() {
        CHANNEL.registerMessage(0, Cycle.class, (m, b) -> b.writeByte(m.delta), b -> new Cycle(b.readByte()),
                (m, ctx) -> {
                    var c = ctx.get();
                    if (c.getSender() != null) c.enqueueWork(() -> Quicksilver.cycle(c.getSender(), m.delta));
                    c.setPacketHandled(true);
                }, Optional.of(NetworkDirection.PLAY_TO_SERVER));

        CHANNEL.registerMessage(1, Sync.class,
                (m, b) -> { b.writeVarInt(m.entityId); b.writeUUID(m.uuid); b.writeByte(m.gear); },
                b -> new Sync(b.readVarInt(), b.readUUID(), b.readByte()),
                (m, ctx) -> {
                    var c = ctx.get();
                    c.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                            () -> () -> ClientHooks.receive(m.uuid, m.gear)));
                    c.setPacketHandled(true);
                }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));

        CHANNEL.registerMessage(2, Strike.class,
                (m, b) -> { b.writeByte(m.kind); b.writeVarInt(m.targetId); b.writeFloat(m.dx); b.writeFloat(m.dy); b.writeFloat(m.dz); },
                b -> new Strike(b.readByte(), b.readVarInt(), b.readFloat(), b.readFloat(), b.readFloat()),
                (m, ctx) -> {
                    var c = ctx.get();
                    c.enqueueWork(() -> {
                        if (c.getSender() != null) QuicksilverStrike.request(c.getSender(), m.kind, m.targetId, new Vec3(m.dx, m.dy, m.dz));
                    });
                    c.setPacketHandled(true);
                }, Optional.of(NetworkDirection.PLAY_TO_SERVER));

        CHANNEL.registerMessage(3, DashSync.class,
                (m, b) -> { b.writeByte(m.kind); b.writeFloat(m.vx); b.writeFloat(m.vy); b.writeFloat(m.vz); b.writeByte(m.ticks); },
                b -> new DashSync(b.readByte(), b.readFloat(), b.readFloat(), b.readFloat(), b.readByte()),
                (m, ctx) -> {
                    var c = ctx.get();
                    c.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                            () -> () -> ClientHooks.dashSync(m.kind, m.vx, m.vy, m.vz, m.ticks)));
                    c.setPacketHandled(true);
                }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));

        CHANNEL.registerMessage(4, ArmVortex.class,
                (m, b) -> b.writeBoolean(m.active),
                b -> new ArmVortex(b.readBoolean()),
                (m, ctx) -> {
                    var c = ctx.get();
                    c.enqueueWork(() -> {
                        if (c.getSender() != null) QuicksilverVortex.setArmVortex(c.getSender(), m.active);
                    });
                    c.setPacketHandled(true);
                }, Optional.of(NetworkDirection.PLAY_TO_SERVER));

        CHANNEL.registerMessage(5, BulletTimeSync.class,
                (m, b) -> { b.writeFloat(m.cinematic); b.writeFloat(m.slowFactor); b.writeFloat(m.radius); b.writeBoolean(m.caster); },
                b -> new BulletTimeSync(b.readFloat(), b.readFloat(), b.readFloat(), b.readBoolean()),
                (m, ctx) -> {
                    var c = ctx.get();
                    c.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                            () -> () -> ClientHooks.bulletTime(m.cinematic, m.slowFactor, m.radius, m.caster)));
                    c.setPacketHandled(true);
                }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));

        CHANNEL.registerMessage(6, TornadoSync.class,
                (m, b) -> { b.writeVarInt(m.id); b.writeFloat(m.x); b.writeFloat(m.y); b.writeFloat(m.z); b.writeVarInt(m.ticksLeft); b.writeFloat(m.scale); },
                b -> new TornadoSync(b.readVarInt(), b.readFloat(), b.readFloat(), b.readFloat(), b.readVarInt(), b.readFloat()),
                (m, ctx) -> {
                    var c = ctx.get();
                    c.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                            () -> () -> ClientHooks.tornado(m.id, m.x, m.y, m.z, m.ticksLeft, m.scale)));
                    c.setPacketHandled(true);
                }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));

        CHANNEL.registerMessage(7, EnergySync.class,
                (m, b) -> { b.writeVarInt(m.energy); b.writeBoolean(m.draining); },
                b -> new EnergySync(b.readVarInt(), b.readBoolean()),
                (m, ctx) -> {
                    var c = ctx.get();
                    c.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                            () -> () -> ClientHooks.energy(m.energy, m.draining)));
                    c.setPacketHandled(true);
                }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));

        CHANNEL.registerMessage(8, WallSync.class,
                (m, b) -> { b.writeBoolean(m.running); b.writeByte(m.face); },
                b -> new WallSync(b.readBoolean(), b.readByte()),
                (m, ctx) -> {
                    var c = ctx.get();
                    c.enqueueWork(() -> {
                        if (c.getSender() != null) QuicksilverVortex.setWallRun(c.getSender(), m.running, m.face);
                    });
                    c.setPacketHandled(true);
                }, Optional.of(NetworkDirection.PLAY_TO_SERVER));

        CHANNEL.registerMessage(9, StateSync.class,
                (m, b) -> { b.writeUUID(m.uuid); b.writeByte(m.flags); b.writeByte(m.face); },
                b -> new StateSync(b.readUUID(), b.readByte(), b.readByte()),
                (m, ctx) -> {
                    var c = ctx.get();
                    c.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                            () -> () -> ClientHooks.playerState(m.uuid, m.flags, m.face)));
                    c.setPacketHandled(true);
                }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    public static void sendCycle(int delta) { CHANNEL.sendToServer(new Cycle(delta)); }
    public static void sendStrike(byte kind, int targetId, Vec3 dir) {
        CHANNEL.sendToServer(new Strike(kind, targetId, (float) dir.x, (float) dir.y, (float) dir.z));
    }
    public static void sendArmVortex(boolean active) { CHANNEL.sendToServer(new ArmVortex(active)); }
    public static void sendWallState(boolean running, net.minecraft.core.Direction face) {
        CHANNEL.sendToServer(new WallSync(running, (byte) (face == null ? -1 : face.get3DDataValue())));
    }

    /** Broadcasts a player's arm-vortex / wall-run state to everyone currently tracking them (multiplayer animation + VFX). */
    static void broadcastState(ServerPlayer p, boolean armVortex, net.minecraft.core.Direction wallFace) {
        if (p == null || p.connection == null) return;
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY.with(() -> p), statePacket(p, armVortex, wallFace));
    }

    static void sendStateTo(ServerPlayer watcher, ServerPlayer target, boolean armVortex, net.minecraft.core.Direction wallFace) {
        if (watcher == null || watcher.connection == null || target == null) return;
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> watcher), statePacket(target, armVortex, wallFace));
    }

    private static StateSync statePacket(ServerPlayer p, boolean armVortex, net.minecraft.core.Direction wallFace) {
        byte flags = (byte) ((armVortex ? 1 : 0) | (wallFace != null ? 2 : 0));
        byte face = (byte) (wallFace == null ? -1 : wallFace.get3DDataValue());
        return new StateSync(p.getUUID(), flags, face);
    }

    static void sendDashSync(ServerPlayer p, byte kind, Vec3 vel, int ticks) {
        if (p.connection == null) return;
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> p),
                new DashSync(kind, (float) vel.x, (float) vel.y, (float) vel.z, (byte) Math.min(127, ticks)));
    }

    static void sendBulletTime(ServerPlayer p, float cinematic, float slowFactor, float radius, boolean caster) {
        if (p.connection == null) return;
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> p),
                new BulletTimeSync(cinematic, slowFactor, radius, caster));
    }

    static void broadcastTornado(net.minecraft.server.level.ServerLevel lvl, int id, Vec3 center, int ticksLeft, float scale) {
        CHANNEL.send(PacketDistributor.NEAR.with(() -> new PacketDistributor.TargetPoint(
                center.x, center.y, center.z, 96.0, lvl.dimension())),
                new TornadoSync(id, (float) center.x, (float) center.y, (float) center.z, ticksLeft, scale));
    }

    static void sendEnergy(ServerPlayer p, int energy, boolean draining) {
        if (p.connection == null) return;
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> p), new EnergySync(energy, draining));
    }

    static void sync(ServerPlayer p, Quicksilver.Gear gear) {
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> p),
                new Sync(p.getId(), p.getUUID(), (byte) gear.ordinal()));
    }

    private static final class ClientHooks {
        private static void receive(UUID uuid, byte ordinal) {
            dev.xgeneration.quicksilver.client.QuicksilverClient.receive(uuid, ordinal);
        }
        private static void dashSync(byte kind, float vx, float vy, float vz, byte ticks) {
            dev.xgeneration.quicksilver.client.QuicksilverStrikeClient.receiveSync(kind, vx, vy, vz, ticks);
        }
        private static void bulletTime(float cinematic, float slowFactor, float radius, boolean caster) {
            dev.xgeneration.quicksilver.client.QuicksilverPowersClient.receiveBulletTime(cinematic, slowFactor, radius, caster);
        }
        private static void tornado(int id, float x, float y, float z, int ticksLeft, float scale) {
            dev.xgeneration.quicksilver.client.QuicksilverPhotonVfx.syncTornado(id, x, y, z, ticksLeft, scale);
        }
        private static void energy(int energy, boolean draining) {
            dev.xgeneration.quicksilver.client.QuicksilverClient.receiveEnergy(energy, draining);
        }
        private static void playerState(UUID uuid, byte flags, byte face) {
            dev.xgeneration.quicksilver.client.QuicksilverPowersClient.receiveState(uuid, flags, face);
        }
    }
}
