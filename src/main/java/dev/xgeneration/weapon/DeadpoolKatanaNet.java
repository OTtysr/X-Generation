package dev.xgeneration.weapon;

import dev.xgeneration.XGeneration;
import dev.xgeneration.weapon.client.DeadpoolKatanaClient;
import java.util.Optional;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/**
 * 死侍武士刀网络通道：客户端提交左/右手挥砍请求，服务端向附近玩家广播动作与命中反馈。
 */
public final class DeadpoolKatanaNet {
    private static final String VERSION = "1";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
        XGeneration.id("deadpool_katana"), () -> VERSION, VERSION::equals, VERSION::equals);

    public record SlashReqMsg(boolean physicalRight, int comboStep) {}

    public record SwingBroadcastMsg(int entityId, boolean physicalRight, int comboStep, boolean hitEntity, boolean kill) {}

    private DeadpoolKatanaNet() {}

    public static void register() {
        CHANNEL.registerMessage(0, SlashReqMsg.class,
            (m, buf) -> {
                buf.writeBoolean(m.physicalRight);
                buf.writeByte(m.comboStep);
            },
            buf -> new SlashReqMsg(buf.readBoolean(), buf.readByte()),
            (m, ctx) -> {
                var c = ctx.get();
                c.enqueueWork(() -> {
                    ServerPlayer sender = c.getSender();
                    if (sender != null) DeadpoolKatana.handleSlash(sender, m.physicalRight, m.comboStep);
                });
                c.setPacketHandled(true);
            }, Optional.of(NetworkDirection.PLAY_TO_SERVER));

        CHANNEL.registerMessage(1, SwingBroadcastMsg.class,
            (m, buf) -> {
                buf.writeVarInt(m.entityId);
                buf.writeBoolean(m.physicalRight);
                buf.writeByte(m.comboStep);
                buf.writeBoolean(m.hitEntity);
                buf.writeBoolean(m.kill);
            },
            buf -> new SwingBroadcastMsg(buf.readVarInt(), buf.readBoolean(), buf.readByte(),
                buf.readBoolean(), buf.readBoolean()),
            (m, ctx) -> {
                var c = ctx.get();
                c.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                    () -> () -> DeadpoolKatanaClient.acceptSwing(m.entityId, m.physicalRight, m.comboStep,
                        m.hitEntity, m.kill)));
                c.setPacketHandled(true);
            }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    public static void sendSlash(boolean physicalRight, int comboStep) {
        CHANNEL.sendToServer(new SlashReqMsg(physicalRight, comboStep));
    }

    public static void sendBroadcast(ServerPlayer target, int entityId, boolean physicalRight, int comboStep,
                              boolean hitEntity, boolean kill) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> target),
            new SwingBroadcastMsg(entityId, physicalRight, comboStep, hitEntity, kill));
    }
}
