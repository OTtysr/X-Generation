package dev.xgeneration.deadpool;

import dev.xgeneration.XGeneration;
import dev.xgeneration.deadpool.client.DeadpoolClient;
import java.util.Optional;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/**
 * 死侍网络通道：向本人及追踪该玩家的所有客户端同步六肢体生命值与快速恢复目标，
 * 并接收客户端提交的快速恢复部位请求。客户端按实体区分状态，支持多名死侍同时在线。
 */
public final class DeadpoolNet {
    private DeadpoolNet() {}

    private static final String VERSION = "5";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
        XGeneration.id("deadpool"), () -> VERSION, VERSION::equals, VERSION::equals);

    private record Sync(int entityId, float[] hp, int fastHealLimb, float energy, int downedState) {}

    private record SelectFastHeal(int limbOrdinal) {}

    /** 注册死侍相关的双向网络消息。 */
    public static void register() {
        CHANNEL.registerMessage(0, Sync.class, (m, buf) -> {
            buf.writeVarInt(m.entityId);
            for (float value : m.hp) buf.writeFloat(value);
            buf.writeVarInt(m.fastHealLimb);
            buf.writeFloat(m.energy);
            buf.writeVarInt(m.downedState);
        }, buf -> {
            int entityId = buf.readVarInt();
            float[] hp = new float[Deadpool.Limb.values().length];
            for (int i = 0; i < hp.length; i++) hp[i] = buf.readFloat();
            int fastHealLimb = buf.readVarInt();
            float energy = buf.readFloat();
            int downedState = buf.readVarInt();
            return new Sync(entityId, hp, fastHealLimb, energy, downedState);
        }, (m, ctx) -> {
            var c = ctx.get();
            c.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> DeadpoolClient.accept(m.entityId, m.hp, m.fastHealLimb, m.energy, m.downedState)));
            c.setPacketHandled(true);
        }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));

        CHANNEL.registerMessage(1, SelectFastHeal.class, (m, buf) -> buf.writeVarInt(m.limbOrdinal),
            buf -> new SelectFastHeal(buf.readVarInt()),
            (m, ctx) -> {
                var c = ctx.get();
                c.enqueueWork(() -> {
                    ServerPlayer sender = c.getSender();
                    Deadpool.Limb[] limbs = Deadpool.Limb.values();
                    if (sender == null || m.limbOrdinal < 0 || m.limbOrdinal >= limbs.length) return;
                    Deadpool.startFastHeal(sender, limbs[m.limbOrdinal]);
                });
                c.setPacketHandled(true);
            }, Optional.of(NetworkDirection.PLAY_TO_SERVER));
    }

    /** 客户端向服务端提交选中的快速恢复肢体。 */
    public static void requestFastHeal(Deadpool.Limb limb) {
        if (limb == null) return;
        CHANNEL.sendToServer(new SelectFastHeal(limb.ordinal()));
    }

    private static Sync snapshot(ServerPlayer player) {
        float[] hp = new float[Deadpool.Limb.values().length];
        for (Deadpool.Limb limb : Deadpool.Limb.values()) hp[limb.ordinal()] = Deadpool.current(player, limb);
        return new Sync(player.getId(), hp, Deadpool.fastHealLimbOrdinal(player),
            Deadpool.energy(player), Deadpool.downedState(player));
    }

    static void sync(ServerPlayer player) {
        Sync message = snapshot(player);
        // 同步给附近能看到该玩家的客户端以及本人，使第三人称/旁观者也能看到断肢与伤口。
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY.with(() -> player), message);
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), message);
    }

    /** 新玩家开始追踪另一名死侍时，单独补发该死侍的当前状态。 */
    static void syncTo(ServerPlayer receiver, ServerPlayer target) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> receiver), snapshot(target));
    }
}
