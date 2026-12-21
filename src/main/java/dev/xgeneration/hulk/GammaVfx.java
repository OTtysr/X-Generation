package dev.xgeneration.hulk;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.Optional;
import java.util.function.Supplier;

/**
 * 浩克全套技能的客户端特效广播总线（公共侧零客户端/Photon 依赖）。
 */
public final class GammaVfx {
    public static final int VFX_GAMMA_SLAM = 2;
    public static final int VFX_GAMMA_CHARGE_HIT = 3;
    public static final int VFX_GAMMA_ROAR = 4;
    public static final int VFX_GAMMA_PUNCH = 5;

    private static volatile ClientVfxHandler clientHandler;
    private static SimpleChannel channel;

    private GammaVfx() {
    }

    /**
     * 客户端特效播放回调，隔离公共代码对客户端和 Photon 类的直接引用。
     */
    @FunctionalInterface
    public interface ClientVfxHandler {
        void play(int type, double x, double y, double z, float scale);
    }

    /**
     * 在伽马公共网络通道上注册特效广播包（消息 ID {@code 7}）。
     */
    public static void register(SimpleChannel networkChannel) {
        channel = networkChannel;
        networkChannel.registerMessage(
            7,
            GammaVfxPacket.class,
            GammaVfxPacket::encode,
            GammaVfxPacket::decode,
            GammaVfx::handlePacket,
            Optional.of(NetworkDirection.PLAY_TO_CLIENT)
        );
    }

    /**
     * 注册客户端特效处理器（仅客户端初始化时调用）。
     */
    public static void setClientHandler(ClientVfxHandler handler) {
        clientHandler = handler;
    }

    /**
     * 向指定世界坐标周围 64 格内的全部玩家广播一次特效事件。
     */
    public static void broadcast(ServerLevel level, int type, double x, double y, double z, float scale) {
        if (channel == null) {
            return;
        }
        channel.send(
            PacketDistributor.NEAR.with(() -> new PacketDistributor.TargetPoint(x, y, z, 64.0, level.dimension())),
            new GammaVfxPacket(type, x, y, z, scale)
        );
    }

    private static void handlePacket(GammaVfxPacket packet, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ClientVfxHandler handler = clientHandler;
            if (handler != null) {
                handler.play(packet.type, packet.x, packet.y, packet.z, packet.scale);
            }
        });
        ctx.setPacketHandled(true);
    }

    private record GammaVfxPacket(int type, double x, double y, double z, float scale) {
        private static void encode(GammaVfxPacket packet, FriendlyByteBuf buf) {
            buf.writeByte(packet.type);
            buf.writeDouble(packet.x);
            buf.writeDouble(packet.y);
            buf.writeDouble(packet.z);
            buf.writeFloat(packet.scale);
        }

        private static GammaVfxPacket decode(FriendlyByteBuf buf) {
            return new GammaVfxPacket(
                buf.readByte(),
                buf.readDouble(),
                buf.readDouble(),
                buf.readDouble(),
                buf.readFloat()
            );
        }
    }
}
