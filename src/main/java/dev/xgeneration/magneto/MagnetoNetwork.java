package dev.xgeneration.magneto;

import dev.xgeneration.XGeneration;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.Optional;
import java.util.function.Supplier;

/** No targeting, timing, ability id or other gameplay data is trusted to this channel. */
final class MagnetoNetwork {
    private static final SimpleChannel INPUT = NetworkRegistry.newSimpleChannel(
            XGeneration.id("magneto_input"), () -> "1", "1"::equals, "1"::equals);

    private MagnetoNetwork() {}

    static void register() {
        INPUT.registerMessage(0, Keys.class, Keys::encode, Keys::decode, Keys::handle,
                Optional.of(NetworkDirection.PLAY_TO_SERVER));
    }

    static void keys(int mask) {
        INPUT.sendToServer(new Keys(mask));
    }

    private record Keys(int mask) {
        void encode(FriendlyByteBuf buf) { buf.writeByte(mask); }
        static Keys decode(FriendlyByteBuf buf) { return new Keys(buf.readUnsignedByte()); }
        void handle(Supplier<NetworkEvent.Context> supplier) {
            NetworkEvent.Context context = supplier.get();
            ServerPlayer p = context.getSender();
            if (p != null && mask < (1 << MagnetoAbility.SLOTS)) {
                context.enqueueWork(() -> MagnetoAbility.keys(p, mask));
            }
            context.setPacketHandled(true);
        }
    }
}
