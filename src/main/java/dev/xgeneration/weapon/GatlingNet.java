package dev.xgeneration.weapon;

import dev.xgeneration.XGeneration;
import dev.xgeneration.weapon.client.GatlingClient;
import java.util.Optional;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/**
 * 加特林双向网络通道：客户端持续上报扳机/瞄准状态与换弹请求，
 * 服务端回传弹链/换弹/热量/转速状态以及每发弹道终点与命中标记。
 */
public final class GatlingNet {
    private GatlingNet() {
    }

    private static final String VERSION = "1";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
        XGeneration.id("gatling"), () -> VERSION, VERSION::equals, VERSION::equals);

    /** 客户端扳机与瞄准状态：holdingFire 为按住左键，ads 为按住右键瞄准。 */
    public record FireStateMsg(boolean holdingFire, boolean ads) {
    }

    /** 客户端请求换弹。 */
    public record ReloadMsg() {
    }

    /** 服务端同步：ammo 弹链余弹，reloadRemaining 换弹剩余刻，heat 0..100，overheated 是否过热锁死，spin 0..1。 */
    public record StateMsg(int ammo, int reloadRemaining, float heat, boolean overheated, float spin) {
    }

    /** 服务端广播单发弹道结果（flags 位掩码同沙漠之鹰）。 */
    public record FxMsg(double endX, double endY, double endZ, int flags) {
    }

    public static final int FLAG_HIT_ENTITY = 1;
    public static final int FLAG_KILL = 2;
    public static final int FLAG_HEADSHOT = 4;
    public static final int FLAG_HIT_BLOCK = 8;

    public static void register() {
        CHANNEL.registerMessage(0, FireStateMsg.class, (m, buf) -> {
            buf.writeBoolean(m.holdingFire);
            buf.writeBoolean(m.ads);
        }, buf -> new FireStateMsg(buf.readBoolean(), buf.readBoolean()),
            (m, ctx) -> {
                var c = ctx.get();
                c.enqueueWork(() -> {
                    ServerPlayer sender = c.getSender();
                    if (sender != null) Gatling.handleFireState(sender, m.holdingFire, m.ads);
                });
                c.setPacketHandled(true);
            }, Optional.of(NetworkDirection.PLAY_TO_SERVER));

        CHANNEL.registerMessage(1, ReloadMsg.class, (m, buf) -> {
        }, buf -> new ReloadMsg(),
            (m, ctx) -> {
                var c = ctx.get();
                c.enqueueWork(() -> {
                    ServerPlayer sender = c.getSender();
                    if (sender != null) Gatling.handleReload(sender);
                });
                c.setPacketHandled(true);
            }, Optional.of(NetworkDirection.PLAY_TO_SERVER));

        CHANNEL.registerMessage(2, StateMsg.class, (m, buf) -> {
            buf.writeVarInt(m.ammo);
            buf.writeVarInt(m.reloadRemaining);
            buf.writeFloat(m.heat);
            buf.writeBoolean(m.overheated);
            buf.writeFloat(m.spin);
        }, buf -> new StateMsg(buf.readVarInt(), buf.readVarInt(), buf.readFloat(), buf.readBoolean(), buf.readFloat()),
            (m, ctx) -> {
                var c = ctx.get();
                c.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                    () -> () -> GatlingClient.acceptState(m.ammo, m.reloadRemaining, m.heat, m.overheated, m.spin)));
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
                    () -> () -> GatlingClient.acceptFx(m.endX, m.endY, m.endZ, m.flags)));
                c.setPacketHandled(true);
            }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    /** 客户端上报扳机/瞄准状态（变化时与按住期间的周期保活）。 */
    public static void sendFireState(boolean holdingFire, boolean ads) {
        CHANNEL.sendToServer(new FireStateMsg(holdingFire, ads));
    }

    /** 客户端请求换弹。 */
    public static void sendReload() {
        CHANNEL.sendToServer(new ReloadMsg());
    }

    static void sendState(ServerPlayer player, int ammo, int reloadRemaining, float heat, boolean overheated, float spin) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
            new StateMsg(ammo, reloadRemaining, heat, overheated, spin));
    }

    static void sendFx(ServerPlayer target, double endX, double endY, double endZ, int flags) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> target), new FxMsg(endX, endY, endZ, flags));
    }
}
