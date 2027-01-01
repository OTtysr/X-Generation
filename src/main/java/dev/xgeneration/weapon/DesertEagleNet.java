package dev.xgeneration.weapon;

import dev.xgeneration.XGeneration;
import dev.xgeneration.weapon.client.DesertEagleClient;
import java.util.Optional;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/**
 * 沙漠之鹰双向网络通道：客户端提交开火/换弹请求，服务端回传弹药与换弹状态、命中标记和弹道终点。
 */
public final class DesertEagleNet {
    private DesertEagleNet() {
    }

    private static final String VERSION = "2";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
        XGeneration.id("desert_eagle"), () -> VERSION, VERSION::equals, VERSION::equals);

    /** 客户端请求开火；ads 表示当前是否处于右键瞄准状态。 */
    public record FireMsg(boolean ads, boolean off) {
    }

    /** 客户端请求换弹。 */
    public record ReloadMsg() {
    }

    /** 服务端同步弹药与换弹进度：ammo 为当前弹匣余弹，reloadRemaining 为换弹剩余刻（0 表示未换弹）。 */
    public record StateMsg(boolean off, int slot, int ammo, int reloadRemaining) {
    }

    /**
     * 服务端广播单发弹道结果：end 为弹着点；flags 位掩码：
     * bit0 命中实体，bit1 击杀，bit2 爆头，bit3 命中方块。
     */
    public record FxMsg(int shooter, boolean off, double endX, double endY, double endZ, int flags) {
    }

    public static final int FLAG_HIT_ENTITY = 1;
    public static final int FLAG_KILL = 2;
    public static final int FLAG_HEADSHOT = 4;
    public static final int FLAG_HIT_BLOCK = 8;

    /** 注册沙漠之鹰双向网络消息。 */
    public static void register() {
        CHANNEL.registerMessage(0, FireMsg.class, (m, buf) -> buf.writeBoolean(m.ads).writeBoolean(m.off),
            buf -> new FireMsg(buf.readBoolean(), buf.readBoolean()),
            (m, ctx) -> {
                var c = ctx.get();
                c.enqueueWork(() -> {
                    ServerPlayer sender = c.getSender();
                    if (sender != null) DesertEagle.handleFire(sender, m.ads, m.off);
                });
                c.setPacketHandled(true);
            }, Optional.of(NetworkDirection.PLAY_TO_SERVER));

        CHANNEL.registerMessage(1, ReloadMsg.class, (m, buf) -> {
        }, buf -> new ReloadMsg(),
            (m, ctx) -> {
                var c = ctx.get();
                c.enqueueWork(() -> {
                    ServerPlayer sender = c.getSender();
                    if (sender != null) DesertEagle.handleReload(sender);
                });
                c.setPacketHandled(true);
            }, Optional.of(NetworkDirection.PLAY_TO_SERVER));

        CHANNEL.registerMessage(2, StateMsg.class, (m, buf) -> {
            buf.writeBoolean(m.off);
            buf.writeVarInt(m.slot);
            buf.writeVarInt(m.ammo);
            buf.writeVarInt(m.reloadRemaining);
        }, buf -> new StateMsg(buf.readBoolean(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt()),
            (m, ctx) -> {
                var c = ctx.get();
                c.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                    () -> () -> DesertEagleClient.acceptState(m.off, m.slot, m.ammo, m.reloadRemaining)));
                c.setPacketHandled(true);
            }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));

        CHANNEL.registerMessage(3, FxMsg.class, (m, buf) -> {
            buf.writeVarInt(m.shooter).writeBoolean(m.off);
            buf.writeDouble(m.endX);
            buf.writeDouble(m.endY);
            buf.writeDouble(m.endZ);
            buf.writeByte(m.flags);
        }, buf -> new FxMsg(buf.readVarInt(), buf.readBoolean(), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readByte()),
            (m, ctx) -> {
                var c = ctx.get();
                c.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                    () -> () -> DesertEagleClient.acceptFx(m.shooter, m.off, m.endX, m.endY, m.endZ, m.flags)));
                c.setPacketHandled(true);
            }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    /** 客户端提交开火请求。 */
    public static void sendFire(boolean ads, boolean off) {
        CHANNEL.sendToServer(new FireMsg(ads, off));
    }

    /** 客户端提交换弹请求。 */
    public static void sendReload() {
        CHANNEL.sendToServer(new ReloadMsg());
    }

    static void sendState(ServerPlayer player, net.minecraft.world.item.ItemStack stack, int ammo, int reloadRemaining) {
        boolean off = stack == player.getOffhandItem();
        if (!off && stack != player.getMainHandItem()) return;
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new StateMsg(off, player.getInventory().selected, ammo, reloadRemaining));
    }

    static void sendFx(ServerPlayer target, int shooter, boolean off, double endX, double endY, double endZ, int flags) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> target), new FxMsg(shooter, off, endX, endY, endZ, flags));
    }
}
