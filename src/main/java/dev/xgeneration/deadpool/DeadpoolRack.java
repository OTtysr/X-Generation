package dev.xgeneration.deadpool;

import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/**
 * 死侍六槽武器挂架的服务端权威数据与操作。
 *
 * <p>六个槽位数据保存在玩家持久化 NBT（{@code xgeneration.deadpool.rack}）中：
 * 槽位 0、1 为空时渲染默认双刀，槽位 2~5 为后腰与大腿外侧新增挂点。
 * 收纳、取用与交换全部在服务端一次性搬移真实 ItemStack，任何越权、空手、空槽或满槽请求
 * 都会被拒绝，不复制也不吞掉玩家物品。</p>
 */
public final class DeadpoolRack {
    /** 武器挂架在 Palladium 能力表中的键名（死侍二技能）。 */
    public static final String ABILITY = "weapon_rack";
    /** 持久化 NBT 键。 */
    public static final String DATA_KEY = "xgeneration.deadpool.rack";

    private DeadpoolRack() {}

    /** 服务端动作类型，与客户端动画种类共用序号。 */
    public enum ActionKind {
        STOW, DRAW, SWAP;

        public static ActionKind byId(int id) {
            ActionKind[] values = values();
            return id >= 0 && id < values.length ? values[id] : STOW;
        }
    }

    public static final int ACTION_KIND_COUNT = ActionKind.values().length;

    /** 纯槽位搬移判定结果。 */
    public enum Transfer {
        REJECT, STORE, TAKE, SWAP
    }

    /** 不同武器/道具的推荐挂点与挂架比例：手枪优先大腿外侧，手雷优先后腰，长枪与武士刀优先背部。 */
    public enum SlotPreference {
        BACK_WEAPON(new int[]{0, 1, 2, 3, 4, 5}, 1.0F),
        LONG_GUN(new int[]{0, 1, 2, 3, 4, 5}, 0.54F),
        GRENADE(new int[]{2, 3, 4, 5, 0, 1}, 0.45F),
        HANDGUN(new int[]{4, 5, 2, 3, 0, 1}, 0.46F);

        final int[] order;
        final float scaleFactor;

        SlotPreference(int[] order, float scaleFactor) {
            this.order = order;
            this.scaleFactor = scaleFactor;
        }

        public float scaleFactor() {
            return scaleFactor;
        }
    }

    /** 服务端是否允许该玩家操作挂架（须同时拥有死侍能力并穿戴完整死侍套装）。 */
    public static boolean canUse(ServerPlayer player) {
        return player != null && canUseState(player.isAlive(), player.isSpectator(),
            Deadpool.powered(player), DeadpoolSuits.wearingFullSuit(player));
    }

    /** 纯函数：存活、非旁观、拥有死侍能力且穿戴完整死侍套装时才允许操作挂架。 */
    public static boolean canUseState(boolean alive, boolean spectator, boolean powered, boolean wearingSuit) {
        return alive && !spectator && powered && wearingSuit;
    }

    /** 兼容三参重载：按已穿戴套装处理（测试与旧调用点）。 */
    public static boolean canUseState(boolean alive, boolean spectator, boolean powered) {
        return canUseState(alive, spectator, powered, true);
    }

    /** 槽位序号是否在 0~5 合法范围内（越界请求由服务端拒绝，不访问数组）。 */
    public static boolean isValidSlot(int slot) {
        return slot >= 0 && slot < DeadpoolRackLayout.SLOT_COUNT;
    }

    /** 纯函数：给定 6 位占用掩码，返回第一个空槽；全满返回 -1。 */
    public static int firstEmptySlot(int occupiedMask) {
        for (int slot = 0; slot < DeadpoolRackLayout.SLOT_COUNT; slot++) {
            if ((occupiedMask & (1 << slot)) == 0) return slot;
        }
        return -1;
    }

    /** 纯函数：按物品偏好顺序返回第一个空槽；全满返回 -1。 */
    public static int preferredEmptySlot(int occupiedMask, SlotPreference preference) {
        int[] order = (preference == null ? SlotPreference.BACK_WEAPON : preference).order;
        for (int slot : order) {
            if ((occupiedMask & (1 << slot)) == 0) return slot;
        }
        return -1;
    }

    /** 根据物品类型选择推荐挂点与比例（手枪/冲锋枪优先大腿外侧，手雷优先后腰，长枪/长武器优先背部）。 */
    public static SlotPreference slotPreference(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return SlotPreference.BACK_WEAPON;
        if (stack.is(dev.xgeneration.weapon.DesertEagle.ITEM.get())
                || stack.is(dev.xgeneration.weapon.Uzi.ITEM.get())) {
            return SlotPreference.HANDGUN;
        }
        if (stack.is(dev.xgeneration.weapon.Grenade.ITEM.get())) {
            return SlotPreference.GRENADE;
        }
        if (stack.is(dev.xgeneration.weapon.Shotgun.ITEM.get())
                || stack.is(dev.xgeneration.weapon.Gatling.ITEM.get())) {
            return SlotPreference.LONG_GUN;
        }
        var id = net.minecraftforge.registries.ForgeRegistries.ITEMS.getKey(stack.getItem());
        if (id != null) {
            String path = id.getPath().toLowerCase(java.util.Locale.ROOT);
            if (path.contains("pistol") || path.contains("handgun") || path.contains("deagle")
                    || path.contains("revolver") || path.contains("uzi") || path.contains("smg")) {
                return SlotPreference.HANDGUN;
            }
            if (path.contains("grenade")) {
                return SlotPreference.GRENADE;
            }
            if (id.getNamespace().equals("tacz") || path.contains("rifle") || path.contains("shotgun")
                    || path.contains("gatling") || path.contains("sniper") || path.contains("gun")) {
                return SlotPreference.LONG_GUN;
            }
        }
        return SlotPreference.BACK_WEAPON;
    }

    /** 返回挂架上该物品相对槽位基准的缩放比例（防止展示框尺寸的枪械在角色身上显得过大）。 */
    public static float rackScaleFactor(ItemStack stack) {
        return slotPreference(stack).scaleFactor();
    }

    /** 结合物品类型与占用掩码，返回最佳空槽位。 */
    public static int preferredEmptySlot(int occupiedMask, ItemStack stack) {
        return preferredEmptySlot(occupiedMask, slotPreference(stack));
    }

    /** 纯函数：目标槽为空且主手也为空时拒绝；空槽+满手直接挂载到该槽；有物槽按空手/满手区分取用或交换。 */
    public static Transfer classifyTake(boolean slotEmpty, boolean handEmpty) {
        if (slotEmpty) return handEmpty ? Transfer.REJECT : Transfer.STORE;
        return handEmpty ? Transfer.TAKE : Transfer.SWAP;
    }

    /** 纯函数：取用分类同时校验槽位范围（-1、6 等越界槽位一律拒绝）。 */
    public static Transfer classifyTakeSlot(int slot, boolean slotEmpty, boolean handEmpty) {
        if (!isValidSlot(slot)) return Transfer.REJECT;
        return classifyTake(slotEmpty, handEmpty);
    }

    /** 纯函数：由槽位占用掩码与主手是否为空决定收纳动作是否可行。 */
    public static Transfer classifyStore(int occupiedMask, boolean handEmpty) {
        if (handEmpty) return Transfer.REJECT;
        return firstEmptySlot(occupiedMask) >= 0 ? Transfer.STORE : Transfer.REJECT;
    }

    /** 读取玩家六个槽位的独立副本，长度恒为 {@link DeadpoolRackLayout#SLOT_COUNT}。 */
    public static ItemStack[] readSlots(Player player) {
        ItemStack[] slots = new ItemStack[DeadpoolRackLayout.SLOT_COUNT];
        if (player == null) {
            java.util.Arrays.fill(slots, ItemStack.EMPTY);
            return slots;
        }
        CompoundTag data = player.getPersistentData();
        ListTag list = data.getList(DATA_KEY, Tag.TAG_COMPOUND);
        for (int slot = 0; slot < slots.length; slot++) {
            ItemStack stack = ItemStack.EMPTY;
            if (slot < list.size()) {
                ItemStack parsed = ItemStack.of(list.getCompound(slot));
                if (!parsed.isEmpty()) {
                    // 防御损坏/篡改存档把超堆叠数量写入持久化数据。
                    int max = Math.max(1, parsed.getMaxStackSize());
                    if (parsed.getCount() > max) parsed.setCount(max);
                    stack = parsed;
                }
            }
            slots[slot] = stack;
        }
        return slots;
    }

    /** 将六个槽位写回玩家持久化 NBT；空槽写空 CompoundTag 保持固定长度。 */
    public static void writeSlots(Player player, ItemStack[] slots) {
        if (player == null || slots == null) return;
        ListTag list = new ListTag();
        for (int slot = 0; slot < DeadpoolRackLayout.SLOT_COUNT; slot++) {
            ItemStack stack = slot < slots.length && slots[slot] != null ? slots[slot] : ItemStack.EMPTY;
            list.add(stack.isEmpty() ? new CompoundTag() : stack.save(new CompoundTag()));
        }
        player.getPersistentData().put(DATA_KEY, list);
    }

    /** 将旧玩家实体（死亡/末地返回）的挂架数据完整复制到新实体，避免丢物或复制。 */
    public static void copyOnClone(Player original, Player replacement) {
        if (original == null || replacement == null) return;
        CompoundTag oldData = original.getPersistentData();
        if (!oldData.contains(DATA_KEY)) return;
        CompoundTag newData = replacement.getPersistentData();
        if (!newData.contains(DATA_KEY)) {
            newData.put(DATA_KEY, oldData.get(DATA_KEY).copy());
        }
    }

    /** 计算槽位占用掩码。 */
    public static int occupiedMask(ItemStack[] slots) {
        int mask = 0;
        for (int slot = 0; slot < DeadpoolRackLayout.SLOT_COUNT && slot < slots.length; slot++) {
            if (slots[slot] != null && !slots[slot].isEmpty()) mask |= 1 << slot;
        }
        return mask;
    }

    /**
     * 二技能短按：把主手整组物品收纳到第一个空槽。
     *
     * @return 实际收纳成功返回 {@code true}
     */
    public static boolean storeMainHand(ServerPlayer player) {
        if (!canUse(player)) {
            if (player != null) feedback(player, "hud.xgeneration.deadpool.rack.denied");
            return false;
        }
        ItemStack[] slots = readSlots(player);
        int mask = occupiedMask(slots);
        ItemStack hand = player.getMainHandItem();
        if (hand.isEmpty()) {
            feedback(player, "hud.xgeneration.deadpool.rack.empty_hand");
            DeadpoolRackNet.syncTracking(player);
            return false;
        }
        int slot = preferredEmptySlot(mask, hand);
        if (slot < 0) {
            feedback(player, "hud.xgeneration.deadpool.rack.full");
            DeadpoolRackNet.syncTracking(player);
            return false;
        }
        // 原子搬移：先复制出要挂上的精确堆叠，再清空主手，最后写入槽位并持久化。
        ItemStack moved = hand.copy();
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        slots[slot] = moved;
        writeSlots(player, slots);
        player.getInventory().setChanged();
        player.containerMenu.broadcastChanges();

        player.level().playSound(null, player.getX(), player.getY(), player.getZ(),
            SoundEvents.BUNDLE_INSERT, SoundSource.PLAYERS, 0.72F, 1.18F + 0.05F * slot);
        DeadpoolRackNet.broadcastAction(player, slot, ActionKind.STOW, moved, ItemStack.EMPTY);
        DeadpoolRackNet.syncTracking(player);
        feedback(player, "hud.xgeneration.deadpool.rack.stored",
            moved.getHoverName(), Component.translatable(DeadpoolRackLayout.slotTranslationKey(slot)));
        return true;
    }

    /**
     * 二技能界面左键：把指定槽位物品取到主手；若主手已有物品则与槽位内容原子交换。
     * 任何非法槽位、空槽或未授权请求都会被服务端拒绝并重新同步。
     *
     * @return 实际取用/交换成功返回 {@code true}
     */
    public static boolean takeSlot(ServerPlayer player, int slot) {
        if (!canUse(player)) {
            if (player != null) feedback(player, "hud.xgeneration.deadpool.rack.denied");
            return false;
        }
        if (!isValidSlot(slot)) {
            DeadpoolRackNet.syncTracking(player);
            return false;
        }
        ItemStack[] slots = readSlots(player);
        ItemStack stored = slots[slot];
        boolean slotEmpty = stored.isEmpty();
        ItemStack hand = player.getMainHandItem();
        Transfer transfer = classifyTakeSlot(slot, slotEmpty, hand.isEmpty());
        if (transfer == Transfer.REJECT) {
            feedback(player, "hud.xgeneration.deadpool.rack.empty_slot");
            DeadpoolRackNet.syncTracking(player);
            return false;
        }
        if (transfer == Transfer.STORE) {
            ItemStack moved = hand.copy();
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            slots[slot] = moved;
            writeSlots(player, slots);
            player.getInventory().setChanged();
            player.containerMenu.broadcastChanges();

            player.level().playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.BUNDLE_INSERT, SoundSource.PLAYERS, 0.72F, 1.18F + 0.05F * slot);
            DeadpoolRackNet.broadcastAction(player, slot, ActionKind.STOW, moved, ItemStack.EMPTY);
            DeadpoolRackNet.syncTracking(player);
            feedback(player, "hud.xgeneration.deadpool.rack.stored",
                moved.getHoverName(), Component.translatable(DeadpoolRackLayout.slotTranslationKey(slot)));
            return true;
        }
        ItemStack drawn = stored.copy();
        ItemStack previousHand = hand.isEmpty() ? ItemStack.EMPTY : hand.copy();
        // 原子交换：主手与槽位各自只保留一份真实堆叠引用副本，不产生额外物品。
        player.setItemInHand(InteractionHand.MAIN_HAND, drawn);
        slots[slot] = previousHand.isEmpty() ? ItemStack.EMPTY : previousHand;
        writeSlots(player, slots);
        player.getInventory().setChanged();
        player.containerMenu.broadcastChanges();

        ActionKind kind = previousHand.isEmpty() ? ActionKind.DRAW : ActionKind.SWAP;
        player.level().playSound(null, player.getX(), player.getY(), player.getZ(),
            SoundEvents.BUNDLE_REMOVE_ONE, SoundSource.PLAYERS, 0.8F, 1.25F + 0.04F * slot);
        if (!previousHand.isEmpty()) {
            player.level().playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.BUNDLE_INSERT, SoundSource.PLAYERS, 0.55F, 1.35F);
        }
        DeadpoolRackNet.broadcastAction(player, slot, kind, previousHand.isEmpty() ? ItemStack.EMPTY : previousHand, drawn);
        DeadpoolRackNet.syncTracking(player);
        if (previousHand.isEmpty()) {
            feedback(player, "hud.xgeneration.deadpool.rack.taken",
                drawn.getHoverName(), Component.translatable(DeadpoolRackLayout.slotTranslationKey(slot)));
        } else {
            feedback(player, "hud.xgeneration.deadpool.rack.swapped",
                drawn.getHoverName(), previousHand.getHoverName());
        }
        return true;
    }

    /** 向操作者发送动作栏反馈。 */
    public static void feedback(ServerPlayer player, String key, Object... args) {
        if (player == null) return;
        player.displayClientMessage(Component.translatable(key, args), true);
    }

    /** 供网络层/客户端读取的槽位列表副本（保留给测试与调试）。 */
    public static List<ItemStack> snapshotAsList(Player player) {
        return List.of(readSlots(player));
    }
}