package dev.xgeneration.deadpool;

import dev.xgeneration.XGeneration;
import dev.xgeneration.deadpool.client.DeadpoolRackClient;
import java.util.Optional;
import java.util.function.Supplier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/**
 * 死侍武器挂架专用网络通道：同步六槽内容与收纳/取用动画事件，并接收客户端操作请求。
 * 与肢体网络通道分离，避免与并行开发中的肢体破坏/同步改动互相覆盖。
 */
public final class DeadpoolRackNet {
    private DeadpoolRackNet() {}

    private static final String VERSION = "1";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
        XGeneration.id("deadpool_rack"), () -> VERSION, VERSION::equals, VERSION::equals);

    private record SyncRack(int entityId, ItemStack[] slots) {}

    private record RackAction(int entityId, int slot, int kind, ItemStack movedIn, ItemStack movedOut) {}

    private record StoreMainHand() {}

    private record TakeSlot(int slot) {}

    /** 注册挂架双向消息（由 {@link Deadpool#init} 在模组构造期调用）。 */
    public static void register() {
        CHANNEL.registerMessage(0, SyncRack.class, (m, buf) -> {
            buf.writeVarInt(m.entityId);
            for (ItemStack stack : m.slots) buf.writeItem(stack == null ? ItemStack.EMPTY : stack);
        }, buf -> {
            int entityId = buf.readVarInt();
            ItemStack[] slots = new ItemStack[DeadpoolRackLayout.SLOT_COUNT];
            for (int i = 0; i < slots.length; i++) slots[i] = buf.readItem();
            return new SyncRack(entityId, slots);
        }, (m, ctx) -> {
            var c = ctx.get();
            c.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> DeadpoolRackClient.acceptSync(m.entityId, m.slots)));
            c.setPacketHandled(true);
        }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));

        CHANNEL.registerMessage(1, RackAction.class, (m, buf) -> {
            buf.writeVarInt(m.entityId);
            buf.writeVarInt(m.slot);
            buf.writeVarInt(m.kind);
            buf.writeItem(m.movedIn == null ? ItemStack.EMPTY : m.movedIn);
            buf.writeItem(m.movedOut == null ? ItemStack.EMPTY : m.movedOut);
        }, buf -> new RackAction(buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readItem(), buf.readItem()),
            (m, ctx) -> {
                var c = ctx.get();
                c.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                    () -> () -> DeadpoolRackClient.acceptAction(m.entityId, m.slot, m.kind, m.movedIn, m.movedOut)));
                c.setPacketHandled(true);
            }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));

        CHANNEL.registerMessage(2, StoreMainHand.class, (m, buf) -> {},
            buf -> new StoreMainHand(),
            (m, ctx) -> {
                var c = ctx.get();
                c.enqueueWork(() -> {
                    ServerPlayer sender = c.getSender();
                    if (sender != null) DeadpoolRack.storeMainHand(sender);
                });
                c.setPacketHandled(true);
            }, Optional.of(NetworkDirection.PLAY_TO_SERVER));

        CHANNEL.registerMessage(3, TakeSlot.class, (m, buf) -> buf.writeVarInt(m.slot),
            buf -> new TakeSlot(buf.readVarInt()),
            (m, ctx) -> {
                var c = ctx.get();
                c.enqueueWork(() -> {
                    ServerPlayer sender = c.getSender();
                    if (sender != null) DeadpoolRack.takeSlot(sender, m.slot);
                });
                c.setPacketHandled(true);
            }, Optional.of(NetworkDirection.PLAY_TO_SERVER));
    }

    /** 客户端请求短按收纳主手物品。 */
    public static void requestStore() {
        CHANNEL.sendToServer(new StoreMainHand());
    }

    /** 客户端请求从指定槽位取用物品。 */
    public static void requestTake(int slot) {
        if (slot < 0 || slot >= DeadpoolRackLayout.SLOT_COUNT) return;
        CHANNEL.sendToServer(new TakeSlot(slot));
    }

    /** 向实体追踪者与玩家本人同步完整六槽内容。 */
    static void syncTracking(ServerPlayer player) {
        if (player == null) return;
        ItemStack[] slots = DeadpoolRack.readSlots(player);
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> player),
            new SyncRack(player.getId(), slots));
    }

    /** 向指定观察者发送某个玩家当前的六槽内容（开始追踪 / 登录 / 维度切换）。 */
    static void syncTo(ServerPlayer owner, ServerPlayer receiver) {
        if (owner == null || receiver == null) return;
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> receiver),
            new SyncRack(owner.getId(), DeadpoolRack.readSlots(owner)));
    }

    /** 向追踪者与本人广播收纳/取用/交换动作，用于同步平滑动画。 */
    static void broadcastAction(ServerPlayer player, int slot, DeadpoolRack.ActionKind kind,
                                ItemStack movedIn, ItemStack movedOut) {
        if (player == null || kind == null) return;
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> player),
            new RackAction(player.getId(), slot, kind.ordinal(),
                movedIn == null ? ItemStack.EMPTY : movedIn.copy(),
                movedOut == null ? ItemStack.EMPTY : movedOut.copy()));
    }

    /** 兼容测试/调试：获取通道注册校验。 */
    public static Supplier<String> version() {
        return () -> VERSION;
    }
}