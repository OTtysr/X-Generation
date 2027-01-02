package dev.xgeneration.deadpool.engine;

import dev.xgengine.ability.AbilityController;
import dev.xgengine.core.EngineId;
import dev.xgeneration.XGeneration;
import dev.xgeneration.deadpool.client.DeadpoolEngineClient;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;
import java.util.function.Supplier;

/**
 * Authoritative XG ModEngine 0.26.0 network bridge for Deadpool.
 * Client sends ONLY ability intent (ability ordinal + PRESS/RELEASE/CANCEL);
 * server broadcasts authoritative active action/phase/tick/HUD/FX snapshots.
 */
public final class DeadpoolEngineNet {
    private static final String PROTOCOL = "1";
    private static SimpleChannel channel;
    private static boolean registered;

    private DeadpoolEngineNet() {}

    public static void register() {
        if (registered) return;
        registered = true;
        channel = NetworkRegistry.newSimpleChannel(
            XGeneration.id("deadpool_engine"),
            () -> PROTOCOL, PROTOCOL::equals, PROTOCOL::equals
        );
        int id = 0;
        channel.messageBuilder(InputPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
            .encoder(InputPacket::encode)
            .decoder(InputPacket::decode)
            .consumerMainThread(InputPacket::handle)
            .add();
        channel.messageBuilder(StatePacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
            .encoder(StatePacket::encode)
            .decoder(StatePacket::decode)
            .consumerMainThread(StatePacket::handle)
            .add();
        channel.messageBuilder(FxCuePacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
            .encoder(FxCuePacket::encode)
            .decoder(FxCuePacket::decode)
            .consumerMainThread(FxCuePacket::handle)
            .add();
    }

    public static void sendInput(EngineId ability, AbilityController.Input input) {
        sendInput(ability, input, 0);
    }

    public static void sendInput(EngineId ability, AbilityController.Input input, int dir8) {
        if (channel == null || ability == null || input == null) return;
        int idx = DeadpoolKit.abilityIndex(ability);
        if (idx < 0) return;
        channel.sendToServer(new InputPacket((byte) idx, (byte) input.ordinal(), (byte) (dir8 & 7)));
    }

    public static void broadcastState(ServerPlayer actor, StatePacket packet) {
        if (channel == null || actor == null) return;
        channel.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> actor), packet);
    }

    public static void syncStateTo(ServerPlayer viewer, StatePacket packet) {
        if (channel == null || viewer == null) return;
        channel.send(PacketDistributor.PLAYER.with(() -> viewer), packet);
    }

    public static void broadcastFx(ServerPlayer actor, FxCuePacket packet) {
        if (channel == null || actor == null) return;
        channel.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> actor), packet);
    }

    public record InputPacket(byte abilityIdx, byte inputOrdinal, byte dir8) {
        void encode(FriendlyByteBuf buf) {
            buf.writeByte(abilityIdx);
            buf.writeByte(inputOrdinal);
            buf.writeByte(dir8);
        }

        static InputPacket decode(FriendlyByteBuf buf) {
            return new InputPacket(buf.readByte(), buf.readByte(), buf.readByte());
        }

        void handle(Supplier<NetworkEvent.Context> ctx) {
            ServerPlayer sender = ctx.get().getSender();
            ctx.get().setPacketHandled(true);
            if (sender == null) return;
            EngineId ability = DeadpoolKit.abilityByIndex(abilityIdx);
            AbilityController.Input[] inputs = AbilityController.Input.values();
            if (ability == null || inputOrdinal < 0 || inputOrdinal >= inputs.length) return;
            DeadpoolEngine.handleClientIntent(sender, ability, inputs[inputOrdinal], dir8 & 7);
        }
    }

    public record StatePacket(
        int entityId,
        byte actionIdx,
        int actionTick,
        int actionDuration,
        byte comboStage,
        boolean deflectActive,
        int rollCooldownTicks,
        byte rollDir,
        boolean leftHanded,
        long serverTick
    ) {
        void encode(FriendlyByteBuf buf) {
            buf.writeVarInt(entityId);
            buf.writeByte(actionIdx);
            buf.writeVarInt(actionTick);
            buf.writeVarInt(actionDuration);
            buf.writeByte(comboStage);
            buf.writeBoolean(deflectActive);
            buf.writeVarInt(rollCooldownTicks);
            buf.writeByte(rollDir);
            buf.writeBoolean(leftHanded);
            buf.writeVarLong(serverTick);
        }

        static StatePacket decode(FriendlyByteBuf buf) {
            return new StatePacket(
                buf.readVarInt(),
                buf.readByte(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readByte(),
                buf.readBoolean(),
                buf.readVarInt(),
                buf.readByte(),
                buf.readBoolean(),
                buf.readVarLong()
            );
        }

        void handle(Supplier<NetworkEvent.Context> ctx) {
            ctx.get().setPacketHandled(true);
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> DeadpoolEngineClient.acceptState(this));
        }
    }

    public record FxCuePacket(int entityId, byte fxIdx, String socket, double x, double y, double z) {
        void encode(FriendlyByteBuf buf) {
            buf.writeVarInt(entityId);
            buf.writeByte(fxIdx);
            buf.writeUtf(socket == null ? "" : socket, 64);
            buf.writeDouble(x);
            buf.writeDouble(y);
            buf.writeDouble(z);
        }

        static FxCuePacket decode(FriendlyByteBuf buf) {
            return new FxCuePacket(
                buf.readVarInt(),
                buf.readByte(),
                buf.readUtf(64),
                buf.readDouble(),
                buf.readDouble(),
                buf.readDouble()
            );
        }

        void handle(Supplier<NetworkEvent.Context> ctx) {
            ctx.get().setPacketHandled(true);
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> DeadpoolEngineClient.acceptFx(this));
        }
    }
}
