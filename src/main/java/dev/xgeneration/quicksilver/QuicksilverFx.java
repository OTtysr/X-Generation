package dev.xgeneration.quicksilver;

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

/** Network channel syncing Quicksilver's speed gear, momentum, Bullet Time state, poses, and 3D afterimage/sonic VFX. */
public final class QuicksilverFx {
    public enum Pose {
        NONE,
        SPRINT_LEAN,
        RAPID_PUNCH,
        FLASH_THROUGH,
        VORTEX_SPIN,
        PHASE_VIBRATE,
        MACH_SLAM,
        BULLET_TIME_START
    }

    public enum FxKind {
        AFTERIMAGE,         // 3D translucent silver-cyan silhouette at a point/yaw
        BLITZ_STREAK,       // Silver lightning corridor from pos -> endPos
        VORTEX_CYCLONE,     // Swirling silver spiral wind rings around center
        MACH_CONES,         // Expanding Mach shockwave cone ring + sonic boom flash
        BULLET_FREEZE,      // Expanding cool-silver time-freeze dome pulse
        DELAYED_DETONATION, // Burst ring on enemies when Bullet Time delayed hits resolve
        DEFLECT_SPARK       // Silver-gold spark ring when hand-deflecting a frozen projectile
    }

    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
        XGeneration.id("quicksilver_fx"), () -> "1", "1"::equals, "1"::equals);

    private QuicksilverFx() {}

    static void register() {
        CHANNEL.registerMessage(0, StatusPacket.class, StatusPacket::write, StatusPacket::read,
            StatusPacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(1, PosePacket.class, PosePacket::write, PosePacket::read,
            PosePacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(2, EventFxPacket.class, EventFxPacket::write, EventFxPacket::read,
            EventFxPacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    static void sendStatus(ServerPlayer p, int gearOrdinal, float momentum, int bulletTimeTicks, int bulletTimeMax,
                           int phaseTicks, boolean carrying, int delayedCount, int cdBulletTime, int cdMach) {
        if (p.connection == null) return;
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> p), new StatusPacket(
            p.getId(), gearOrdinal, momentum, bulletTimeTicks, bulletTimeMax, phaseTicks, carrying, delayedCount, cdBulletTime, cdMach));
    }

    static void broadcastPose(ServerPlayer source, Pose pose, int durationTicks, int gearOrdinal, boolean bulletTime) {
        var pkt = new PosePacket(source.getId(), pose, durationTicks, gearOrdinal, bulletTime);
        for (ServerPlayer viewer : source.serverLevel().players()) {
            if (viewer.connection != null && viewer.distanceToSqr(source) <= 96 * 96) {
                CHANNEL.send(PacketDistributor.PLAYER.with(() -> viewer), pkt);
            }
        }
    }

    static void broadcastFx(ServerLevel level, FxKind kind, int ownerId, Vec3 pos, Vec3 endPos,
                            float yaw, float radius, int durationTicks) {
        var pkt = new EventFxPacket(kind, level.dimension().location(), ownerId, pos, endPos, yaw, radius, durationTicks);
        for (ServerPlayer viewer : level.players()) {
            if (viewer.connection != null && viewer.distanceToSqr(pos) <= 96 * 96) {
                CHANNEL.send(PacketDistributor.PLAYER.with(() -> viewer), pkt);
            }
        }
    }

    public record StatusPacket(int entityId, int gearOrdinal, float momentum, int bulletTimeTicks, int bulletTimeMax,
                               int phaseTicks, boolean carrying, int delayedCount, int cdBulletTime, int cdMach) {
        void write(FriendlyByteBuf buf) {
            buf.writeVarInt(entityId);
            buf.writeVarInt(gearOrdinal);
            buf.writeFloat(momentum);
            buf.writeVarInt(bulletTimeTicks);
            buf.writeVarInt(bulletTimeMax);
            buf.writeVarInt(phaseTicks);
            buf.writeBoolean(carrying);
            buf.writeVarInt(delayedCount);
            buf.writeVarInt(cdBulletTime);
            buf.writeVarInt(cdMach);
        }

        static StatusPacket read(FriendlyByteBuf buf) {
            return new StatusPacket(buf.readVarInt(), buf.readVarInt(), buf.readFloat(),
                buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readBoolean(),
                buf.readVarInt(), buf.readVarInt(), buf.readVarInt());
        }

        void handle(Supplier<NetworkEvent.Context> ctxSupplier) {
            var ctx = ctxSupplier.get();
            ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> QuicksilverClient.onStatus(this)));
            ctx.setPacketHandled(true);
        }
    }

    public record PosePacket(int entityId, Pose pose, int durationTicks, int gearOrdinal, boolean bulletTime) {
        void write(FriendlyByteBuf buf) {
            buf.writeVarInt(entityId);
            buf.writeEnum(pose);
            buf.writeVarInt(durationTicks);
            buf.writeVarInt(gearOrdinal);
            buf.writeBoolean(bulletTime);
        }

        static PosePacket read(FriendlyByteBuf buf) {
            return new PosePacket(buf.readVarInt(), buf.readEnum(Pose.class), buf.readVarInt(),
                buf.readVarInt(), buf.readBoolean());
        }

        void handle(Supplier<NetworkEvent.Context> ctxSupplier) {
            var ctx = ctxSupplier.get();
            ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> QuicksilverAnimation.onPose(this)));
            ctx.setPacketHandled(true);
        }
    }

    public record EventFxPacket(FxKind kind, ResourceLocation dim, int ownerId, Vec3 pos, Vec3 endPos,
                                float yaw, float radius, int durationTicks) {
        void write(FriendlyByteBuf buf) {
            buf.writeEnum(kind);
            buf.writeResourceLocation(dim);
            buf.writeVarInt(ownerId);
            buf.writeDouble(pos.x); buf.writeDouble(pos.y); buf.writeDouble(pos.z);
            buf.writeDouble(endPos.x); buf.writeDouble(endPos.y); buf.writeDouble(endPos.z);
            buf.writeFloat(yaw);
            buf.writeFloat(radius);
            buf.writeVarInt(durationTicks);
        }

        static EventFxPacket read(FriendlyByteBuf buf) {
            return new EventFxPacket(
                buf.readEnum(FxKind.class),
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
            ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> QuicksilverVfx.onFx(this)));
            ctx.setPacketHandled(true);
        }
    }
}
