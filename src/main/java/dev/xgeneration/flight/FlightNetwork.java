package dev.xgeneration.flight;

import dev.xgeneration.XGeneration;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/**
 * Lightweight multiplayer sync channel for aerodynamic flight states and wing animation signals.
 * Only transmits on state changes, flap/updraft/burst events, or meaningful orientation deltas.
 */
public final class FlightNetwork {
    // V2 appends POWERED and SPRINT states; older peers cannot faithfully render those poses.
    private static final String PROTOCOL = "2";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            XGeneration.id("aero_flight"),
            () -> PROTOCOL,
            PROTOCOL::equals,
            PROTOCOL::equals
    );
    private static boolean initialized;

    private FlightNetwork() {}

    public static synchronized void init() {
        if (initialized) return;
        initialized = true;
        int id = 0;
        CHANNEL.messageBuilder(ServerboundFlightSync.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(ServerboundFlightSync::encode)
                .decoder(ServerboundFlightSync::decode)
                .consumerMainThread(ServerboundFlightSync::handle)
                .add();
        CHANNEL.messageBuilder(ClientboundFlightSync.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(ClientboundFlightSync::encode)
                .decoder(ClientboundFlightSync::decode)
                .consumerMainThread(ClientboundFlightSync::handle)
                .add();
        CHANNEL.messageBuilder(FlightTestAccess.TestModePacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(FlightTestAccess.TestModePacket::encode)
                .decoder(FlightTestAccess.TestModePacket::decode)
                .consumerMainThread((msg, ctx) -> net.minecraftforge.fml.DistExecutor.unsafeRunWhenOn(
                        net.minecraftforge.api.distmarker.Dist.CLIENT,
                        () -> () -> FlightTestAccess.setClientMode(msg.playerId(), msg.mode())
                ))
                .add();
    }

    public static void broadcastTestMode(ServerPlayer target, int mode) {
        CHANNEL.send(
                PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> target),
                new FlightTestAccess.TestModePacket(target.getUUID(), mode)
        );
    }

    public static void sendTestModeTo(ServerPlayer viewer, UUID targetId, int mode) {
        CHANNEL.send(
                PacketDistributor.PLAYER.with(() -> viewer),
                new FlightTestAccess.TestModePacket(targetId, mode)
        );
    }

    public static void sendToServer(FlightSnapshot s, boolean flap, boolean updraft, boolean burst) {
        CHANNEL.sendToServer(new ServerboundFlightSync(
                s.state().ordinal(), s.speed(), s.verticalSpeed(),
                s.pitchDeg(), s.yawDeg(), s.bankDeg(),
                s.flapPhase(), s.spread(), s.sweepBack(), s.brakeBlend(), s.hoverBlend(), s.flapPulse(),
                flap, updraft, burst
        ));
    }

    static void broadcast(ServerPlayer sender, ServerboundFlightSync msg) {
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY.with(() -> sender), observed(sender, msg));
    }

    static void syncTo(ServerPlayer viewer, ServerPlayer target, ServerboundFlightSync msg) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> viewer), observed(target, msg));
    }

    private static ClientboundFlightSync observed(ServerPlayer subject, ServerboundFlightSync msg) {
        return new ClientboundFlightSync(subject.getUUID(), msg.stateOrdinal, msg.speed, msg.verticalSpeed,
                msg.pitchDeg, msg.yawDeg, msg.bankDeg, msg.flapPhase, msg.spread, msg.sweepBack,
                msg.brakeBlend, msg.hoverBlend, msg.flapPulse, msg.flap, msg.updraft, msg.burst);
    }

    public record ServerboundFlightSync(
            int stateOrdinal, float speed, float verticalSpeed,
            float pitchDeg, float yawDeg, float bankDeg,
            float flapPhase, float spread, float sweepBack, float brakeBlend, float hoverBlend, float flapPulse,
            boolean flap, boolean updraft, boolean burst
    ) {
        static void encode(ServerboundFlightSync m, FriendlyByteBuf buf) {
            buf.writeVarInt(m.stateOrdinal);
            buf.writeFloat(m.speed);
            buf.writeFloat(m.verticalSpeed);
            buf.writeFloat(m.pitchDeg);
            buf.writeFloat(m.yawDeg);
            buf.writeFloat(m.bankDeg);
            buf.writeFloat(m.flapPhase);
            buf.writeFloat(m.spread);
            buf.writeFloat(m.sweepBack);
            buf.writeFloat(m.brakeBlend);
            buf.writeFloat(m.hoverBlend);
            buf.writeFloat(m.flapPulse);
            int flags = (m.flap ? 1 : 0) | (m.updraft ? 2 : 0) | (m.burst ? 4 : 0);
            buf.writeByte(flags);
        }

        static ServerboundFlightSync decode(FriendlyByteBuf buf) {
            int st = buf.readVarInt();
            float sp = buf.readFloat();
            float vy = buf.readFloat();
            float pitch = buf.readFloat();
            float yaw = buf.readFloat();
            float bank = buf.readFloat();
            float phase = buf.readFloat();
            float spread = buf.readFloat();
            float sweep = buf.readFloat();
            float brake = buf.readFloat();
            float hover = buf.readFloat();
            float pulse = buf.readFloat();
            int flags = buf.readUnsignedByte();
            return new ServerboundFlightSync(
                    st, sp, vy, pitch, yaw, bank, phase, spread, sweep, brake, hover, pulse,
                    (flags & 1) != 0, (flags & 2) != 0, (flags & 4) != 0
            );
        }

        static void handle(ServerboundFlightSync msg, Supplier<NetworkEvent.Context> ctx) {
            ServerPlayer sender = ctx.get().getSender();
            if (sender != null) ServerFlightRelay.accept(sender, msg);
        }
    }

    public record ClientboundFlightSync(
            UUID playerId,
            int stateOrdinal, float speed, float verticalSpeed,
            float pitchDeg, float yawDeg, float bankDeg,
            float flapPhase, float spread, float sweepBack, float brakeBlend, float hoverBlend, float flapPulse,
            boolean flap, boolean updraft, boolean burst
    ) {
        static void encode(ClientboundFlightSync m, FriendlyByteBuf buf) {
            buf.writeUUID(m.playerId);
            buf.writeVarInt(m.stateOrdinal);
            buf.writeFloat(m.speed);
            buf.writeFloat(m.verticalSpeed);
            buf.writeFloat(m.pitchDeg);
            buf.writeFloat(m.yawDeg);
            buf.writeFloat(m.bankDeg);
            buf.writeFloat(m.flapPhase);
            buf.writeFloat(m.spread);
            buf.writeFloat(m.sweepBack);
            buf.writeFloat(m.brakeBlend);
            buf.writeFloat(m.hoverBlend);
            buf.writeFloat(m.flapPulse);
            int flags = (m.flap ? 1 : 0) | (m.updraft ? 2 : 0) | (m.burst ? 4 : 0);
            buf.writeByte(flags);
        }

        static ClientboundFlightSync decode(FriendlyByteBuf buf) {
            UUID id = buf.readUUID();
            int st = buf.readVarInt();
            float sp = buf.readFloat();
            float vy = buf.readFloat();
            float pitch = buf.readFloat();
            float yaw = buf.readFloat();
            float bank = buf.readFloat();
            float phase = buf.readFloat();
            float spread = buf.readFloat();
            float sweep = buf.readFloat();
            float brake = buf.readFloat();
            float hover = buf.readFloat();
            float pulse = buf.readFloat();
            int flags = buf.readUnsignedByte();
            return new ClientboundFlightSync(
                    id, st, sp, vy, pitch, yaw, bank, phase, spread, sweep, brake, hover, pulse,
                    (flags & 1) != 0, (flags & 2) != 0, (flags & 4) != 0
            );
        }

        static void handle(ClientboundFlightSync msg, Supplier<NetworkEvent.Context> ctx) {
            FlightSnapshot snap = new FlightSnapshot(
                    FlightState.fromOrdinal(msg.stateOrdinal),
                    msg.speed, msg.verticalSpeed,
                    msg.pitchDeg, msg.yawDeg, msg.bankDeg,
                    msg.flapPhase, msg.spread, msg.sweepBack, msg.brakeBlend, msg.hoverBlend, msg.flapPulse,
                    0f, 0, 0, 0, 0, 0
            );
            net.minecraftforge.fml.DistExecutor.unsafeRunWhenOn(
                    net.minecraftforge.api.distmarker.Dist.CLIENT,
                    () -> () -> dev.xgeneration.flight.client.FlightClientState.applyRemote(msg.playerId, snap)
            );
        }
    }
}
