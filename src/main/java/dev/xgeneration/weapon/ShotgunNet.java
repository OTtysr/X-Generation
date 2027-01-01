package dev.xgeneration.weapon;

import dev.xgeneration.XGeneration;
import dev.xgeneration.weapon.client.ShotgunClient;
import java.util.Optional;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/**
 * 泵动霰弹枪双向网络通道：客户端提交开火/换弹请求，服务端回传弹药与逐发装填状态、
 * 每颗弹丸的弹道终点与命中/击杀/爆头标记。
 */
public final class ShotgunNet {
    private ShotgunNet() {
    }

    private static final String VERSION = "1";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
        XGeneration.id("shotgun"), () -> VERSION, VERSION::equals, VERSION::equals);

    /** 客户端请求开火；ads 表示当前是否处于抵肩瞄准状态。 */
    public record FireMsg(boolean ads) {
    }

    /** 客户端请求换弹（逐发装填）。 */
    public record ReloadMsg() {
    }

    /** 服务端同步弹药与当前装填周期：ammo 为当前弹仓余弹，reloadRemaining 为下一发剩余刻（0 表示未装填）。 */
    public record StateMsg(int ammo, int reloadRemaining) {
    }

    /** 服务端广播单颗弹丸的弹道结果：end 为弹着点；flags 位掩码同沙漠之鹰。 */
    public record FxMsg(double endX, double endY, double endZ, int flags) {
    }

    public static final int FLAG_HIT_ENTITY = 1;
    public static final int FLAG_KILL = 2;
    public static final int FLAG_HEADSHOT = 4;
    public static final int FLAG_HIT_BLOCK = 8;

    /** 注册霰弹枪双向网络消息。 */
    public static void register() {
        CHANNEL.registerMessage(0, FireMsg.class, (m, buf) -> buf.writeBoolean(m.ads),
            buf -> new FireMsg(buf.readBoolean()),
            (m, ctx) -> {
                var c = ctx.get();
                c.enqueueWork(() -> {
                    ServerPlayer sender = c.getSender();
                    if (sender != null) Shotgun.handleFire(sender, m.ads);
                });
                c.setPacketHandled(true);
            }, Optional.of(NetworkDirection.PLAY_TO_SERVER));

        CHANNEL.registerMessage(1, ReloadMsg.class, (m, buf) -> {
        }, buf -> new ReloadMsg(),
            (m, ctx) -> {
                var c = ctx.get();
                c.enqueueWork(() -> {
                    ServerPlayer sender = c.getSender();
                    if (sender != null) Shotgun.handleReload(sender);
                });
                c.setPacketHandled(true);
            }, Optional.of(NetworkDirection.PLAY_TO_SERVER));

        CHANNEL.registerMessage(2, StateMsg.class, (m, buf) -> {
            buf.writeVarInt(m.ammo);
            buf.writeVarInt(m.reloadRemaining);
        }, buf -> new StateMsg(buf.readVarInt(), buf.readVarInt()),
            (m, ctx) -> {
                var c = ctx.get();
                c.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                    () -> () -> ShotgunClient.acceptState(m.ammo, m.reloadRemaining)));
                c.setPacketHandled(true);
            }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));

        CHANNEL.registerMessage(3, FxMsg.class, (m, buf) -> {
            buf.writeDouble(m.endX);
            buf.writeDouble(m.endY);
            buf.writeDouble(m.endZ);
            buf.writeByte(m.flags);
        }, buf -> new FxMsg(buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readByte()),
            (m, ctx) -> {
                var c = ctx.get();
                c.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                    () -> () -> ShotgunClient.acceptFx(m.endX, m.endY, m.endZ, m.flags)));
                c.setPacketHandled(true);
            }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    /** 客户端提交开火请求。 */
    public static void sendFire(boolean ads) {
        CHANNEL.sendToServer(new FireMsg(ads));
    }

    /** 客户端提交换弹请求。 */
    public static void sendReload() {
        CHANNEL.sendToServer(new ReloadMsg());
    }

    static void sendState(ServerPlayer player, int ammo, int reloadRemaining) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new StateMsg(ammo, reloadRemaining));
    }

    static void sendFx(ServerPlayer target, double endX, double endY, double endZ, int flags) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> target), new FxMsg(endX, endY, endZ, flags));
    }
}
