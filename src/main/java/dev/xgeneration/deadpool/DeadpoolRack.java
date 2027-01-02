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
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.TridentItem;

/**
 * 死侍五槽武器挂架的服务端权威数据与操作。
 *
 * <p>五个槽位数据保存在死侍腰带或胸甲 NBT（{@code xgeneration.deadpool.rack}）中：
 * 两把背刀、腰侧两只枪袋和右小腿一只枪袋，共五个挂点。
 * 收纳、取用与交换全部在服务端一次性搬移真实 ItemStack，任何越权、空手、空槽或满槽请求
 * 都会被拒绝，不复制也不吞掉玩家物品。</p>
 */
public final class DeadpoolRack {
    /** 武器挂架在 Palladium 能力表中的键名（死侍二技能）。 */
    public static final String ABILITY = "weapon_rack";
    /** 佩戴死侍腰带时由 Palladium 技能栏提供的挂架能力 ID。 */
    public static final net.minecraft.resources.ResourceLocation BELT_POWER =
        net.minecraft.resources.ResourceLocation.tryBuild("xgeneration", "deadpool_belt");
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

    /** 五个实际挂点。枪袋从腰侧到小腿，手雷优先放小腿，长武器优先上背。 */
    public enum SlotPreference {
        BACK_WEAPON(0, 1, 2, 3, 4),
        LONG_GUN(0, 1, 2, 3, 4),
        GRENADE(4, 2, 3, 0, 1),
        HANDGUN(2, 3, 4, 0, 1);

        private final int[] order;
        SlotPreference(int... order) { this.order = order; }
    }

    /** 腰带独立可用，原套装挂架仍需死侍能力。 */
    public static boolean canUse(Player player) {
        if (player == null) return false;
        boolean suit = DeadpoolSuits.wearingFullSuit(player);
        return canUseState(player.isAlive(), player.isSpectator(), suit && Deadpool.powered(player), suit, hasBelt(player));
    }

    public static boolean beltVisible(Player player) {
        return DeadpoolSuits.HAS_CURIOS && !DeadpoolBelt.equipped(player, true).isEmpty();
    }

    public static boolean hasBelt(Player player) {
        return player != null && DeadpoolSuits.HAS_CURIOS && !DeadpoolBelt.equipped(player).isEmpty();
    }

    /** 纯函数：存活、非旁观、拥有死侍能力且穿戴完整死侍套装时才允许操作挂架。 */
    public static boolean canUseState(boolean alive, boolean spectator, boolean powered, boolean wearingSuit) {
        return canUseState(alive, spectator, powered, wearingSuit, false);
    }

    public static boolean canUseState(boolean alive, boolean spectator, boolean powered, boolean wearingSuit, boolean belt) {
        return alive && !spectator && (belt || (powered && wearingSuit));
    }

    /** 兼容三参重载：按已穿戴套装处理（测试与旧调用点）。 */
    public static boolean canUseState(boolean alive, boolean spectator, boolean powered) {
        return canUseState(alive, spectator, powered, true);
    }

    /** 槽位序号是否在 0~4 合法范围内（越界请求由服务端拒绝，不访问数组）。 */
    public static boolean isValidSlot(int slot) {
        return slot >= 0 && slot < DeadpoolRackLayout.SLOT_COUNT;
    }

    /** 纯函数：给定 5 位占用掩码，返回第一个空槽；全满返回 -1。 */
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

    /** 根据物品类型选择推荐挂点（手枪优先腰侧，手雷优先小腿，长枪/长武器优先背部）。 */
    public static SlotPreference slotPreference(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return SlotPreference.BACK_WEAPON;
        if (stack.is(RackItems.KATANAS)) return SlotPreference.BACK_WEAPON;
        if (stack.is(RackItems.PISTOLS)) {
            return SlotPreference.HANDGUN;
        }
        if (stack.is(dev.xgeneration.weapon.Grenade.ITEM.get())) {
            return SlotPreference.GRENADE;
        }
        if (stack.is(RackItems.LONG_GUNS) || stack.is(RackItems.HEAVY_GUNS)) {
            return SlotPreference.LONG_GUN;
        }
        var id = net.minecraftforge.registries.ForgeRegistries.ITEMS.getKey(stack.getItem());
        if (id != null) {
            String path = id.getPath().toLowerCase(java.util.Locale.ROOT);
            if (path.contains("pistol") || path.contains("handgun") || path.contains("deagle")
                    || path.contains("revolver") || path.contains("smg")) {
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

    public static int preferredEmptySlot(int occupiedMask, ItemStack stack) {
        return preferredEmptySlot(occupiedMask, slotPreference(stack));
    }

    /** 纯函数：目标槽为空且主手也为空时拒绝；空槽+满手直接挂载到该槽；有物槽按空手/满手区分取用或交换。 */
    public static Transfer classifyTake(boolean slotEmpty, boolean handEmpty) {
        if (slotEmpty) return handEmpty ? Transfer.REJECT : Transfer.STORE;
        return handEmpty ? Transfer.TAKE : Transfer.SWAP;
    }

    /** 纯函数：取用分类同时校验槽位范围（-1、5 等越界槽位一律拒绝）。 */
    public static Transfer classifyTakeSlot(int slot, boolean slotEmpty, boolean handEmpty) {
        if (!isValidSlot(slot)) return Transfer.REJECT;
        return classifyTake(slotEmpty, handEmpty);
    }

    /** 纯函数：由槽位占用掩码与主手是否为空决定收纳动作是否可行。 */
    public static Transfer classifyStore(int occupiedMask, boolean handEmpty) {
        if (handEmpty) return Transfer.REJECT;
        return firstEmptySlot(occupiedMask) >= 0 ? Transfer.STORE : Transfer.REJECT;
    }

    private static ItemStack carrier(Player player) {
        if (player == null) return ItemStack.EMPTY;
        if (DeadpoolSuits.HAS_CURIOS) {
            ItemStack belt = DeadpoolBelt.equipped(player);
            if (!belt.isEmpty()) return belt;
        }
        ItemStack chest = player.getItemBySlot(EquipmentSlot.CHEST);
        return chest.getItem() instanceof DeadpoolSuits.Piece piece && piece.getType() == ArmorItem.Type.CHESTPLATE
            ? chest : ItemStack.EMPTY;
    }

    public static boolean canStore(ItemStack stack) {
        var item = stack.getItem();
        return !stack.isEmpty() && !(item instanceof ArmorItem)
            && (item instanceof SwordItem || item instanceof AxeItem || item instanceof TridentItem
                || item instanceof BowItem || item instanceof CrossbowItem
                || stack.is(net.minecraft.tags.ItemTags.create(dev.xgeneration.XGeneration.id("deadpool_rack_weapons"))));
    }

    private static boolean rejectNonWeapon(ServerPlayer player, ItemStack hand) {
        if (hand.isEmpty() || canStore(hand)) return false;
        feedback(player, "hud.xgeneration.deadpool.rack.weapons_only");
        DeadpoolRackNet.syncTracking(player);
        return true;
    }

    private static final String RESERVE = DATA_KEY + ".legacy_item";
    private static final String LAST_SLOT_KEY = DATA_KEY + ".last_slot";

    /** 纯函数：空手短按挂架键时，优先取回上次收纳的槽位；若该槽已空则回退到首个有物品的槽位，全空返回 -1。 */
    public static int pickRecallSlot(int occupiedMask, int lastStoredSlot) {
        if (isValidSlot(lastStoredSlot) && (occupiedMask & (1 << lastStoredSlot)) != 0) {
            return lastStoredSlot;
        }
        for (int slot = 0; slot < DeadpoolRackLayout.SLOT_COUNT; slot++) {
            if ((occupiedMask & (1 << slot)) != 0) return slot;
        }
        return -1;
    }

    /** 纯函数：主手已有武器且副手为空时，若取出的是可与主手组成双持的武器，则自动取到副手（另一只手）。 */
    public static boolean shouldEquipOffhand(boolean handEmpty, boolean offhandEmpty, boolean matchingDualWeapon) {
        return !handEmpty && offhandEmpty && matchingDualWeapon;
    }

    /** 判断主手武器与待取出武器是否属于同一类可双持武器（双持沙漠之鹰或双持死侍武士刀）。 */
    public static boolean canDualWieldPair(ItemStack held, ItemStack drawn) {
        if (held == null || drawn == null || held.isEmpty() || drawn.isEmpty()) return false;
        if (held.is(dev.xgeneration.weapon.DesertEagle.ITEM.get())
                && drawn.is(dev.xgeneration.weapon.DesertEagle.ITEM.get())) {
            return true;
        }
        return dev.xgeneration.weapon.DeadpoolKatana.isKatana(held)
                && dev.xgeneration.weapon.DeadpoolKatana.isKatana(drawn);
    }

    private static int readLastStoredSlot(Player player) {
        CompoundTag tag = carrier(player).getTag();
        if (tag == null || !tag.contains(LAST_SLOT_KEY, Tag.TAG_INT)) return -1;
        return tag.getInt(LAST_SLOT_KEY);
    }

    private static void writeLastStoredSlot(Player player, int slot) {
        ItemStack equipment = carrier(player);
        if (equipment.isEmpty()) return;
        if (isValidSlot(slot)) {
            equipment.getOrCreateTag().putInt(LAST_SLOT_KEY, slot);
        } else {
            equipment.removeTagKey(LAST_SLOT_KEY);
        }
    }

    // Keep both shoulders and thighs. Old belt contents move to the calf and
    // any free mount. A full rack releases the last stack on the first draw.
    static ListTag normalizeSlots(CompoundTag data) {
        ListTag list = data.getList(DATA_KEY, Tag.TAG_COMPOUND);
        if (list.size() == 6) {
            ListTag current = new ListTag();
            for (int index : new int[]{0, 1, 4, 5, 2}) current.add(list.getCompound(index));
            if (!list.getCompound(3).isEmpty()) data.put(RESERVE, list.getCompound(3));
            data.put(DATA_KEY, current);
            list = current;
        }
        if (data.contains(RESERVE, Tag.TAG_COMPOUND)) {
            for (int i = list.size() - 1; i >= 0; i--) {
                if (!list.getCompound(i).isEmpty()) continue;
                list.set(i, data.getCompound(RESERVE));
                data.remove(RESERVE);
                break;
            }
        }
        return list;
    }

    public static ItemStack[] readSlots(Player player) {
        return decode(carrier(player).getTag());
    }

    private static ItemStack[] decode(CompoundTag data) {
        ItemStack[] slots = new ItemStack[DeadpoolRackLayout.SLOT_COUNT];
        if (data == null) {
            java.util.Arrays.fill(slots, ItemStack.EMPTY);
            return slots;
        }
        ListTag list = normalizeSlots(data);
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

    /** 将五个槽位写回死侍腰带或胸甲 NBT；空槽写空 CompoundTag 保持固定长度。 */
    private static void writeSlots(Player player, ItemStack[] slots) {
        ItemStack equipment = carrier(player);
        if (equipment.isEmpty()) return;
        ListTag list = new ListTag();
        for (int slot = 0; slot < DeadpoolRackLayout.SLOT_COUNT; slot++) {
            ItemStack stack = slot < slots.length && slots[slot] != null ? slots[slot] : ItemStack.EMPTY;
            list.add(stack.isEmpty() ? new CompoundTag() : stack.save(new CompoundTag()));
        }
        if (occupiedMask(slots) == 0) equipment.removeTagKey(DATA_KEY);
        else {
            CompoundTag tag = equipment.getOrCreateTag();
            tag.put(DATA_KEY, list);
            normalizeSlots(tag);
        }
        player.getInventory().setChanged();
    }

    // 旧存档无法确定原胸甲，首次登录把物品退回玩家。
    static void migrateLegacy(ServerPlayer player) {
        CompoundTag data = player.getPersistentData();
        if (!data.contains(DATA_KEY, Tag.TAG_LIST)) return;
        // 旧玩家数据和已装备的独立腰带可能同时有物品，逐组返还，不写入腰带。
        ListTag old = data.getList(DATA_KEY, Tag.TAG_COMPOUND);
        data.remove(DATA_KEY);
        if (data.contains(RESERVE, Tag.TAG_COMPOUND)) {
            old.add(data.getCompound(RESERVE));
            data.remove(RESERVE);
        }
        for (int i = 0; i < old.size(); i++) {
            ItemStack stack = ItemStack.of(old.getCompound(i));
            if (!stack.isEmpty()) player.getInventory().placeItemBackInInventory(stack);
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
     * 二技能短按：站立时按武器偏好将主手整组物品收纳到空槽；
     * 潜行（蹲下）时在双手枪与双刀之间快速拔出/切换（主手与副手各持一把）。
     *
     * @return 实际收纳或双持切换成功返回 {@code true}
     */
    public static boolean storeMainHand(ServerPlayer player) {
        if (!canUse(player)) {
            if (player != null) feedback(player, "hud.xgeneration.deadpool.rack.denied");
            return false;
        }
        if (player.isShiftKeyDown()) {
            return quickDualSwap(player);
        }
        ItemStack[] slots = readSlots(player);
        int mask = occupiedMask(slots);
        ItemStack hand = player.getMainHandItem();
        if (rejectNonWeapon(player, hand)) return false;
        if (hand.isEmpty()) {
            int recallSlot = pickRecallSlot(mask, readLastStoredSlot(player));
            if (recallSlot >= 0) {
                return takeSlot(player, recallSlot);
            }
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
        writeLastStoredSlot(player, slot);
        player.getInventory().setChanged();
        player.containerMenu.broadcastChanges();

        player.level().playSound(null, player.getX(), player.getY(), player.getZ(),
            SoundEvents.BUNDLE_INSERT, SoundSource.PLAYERS, 0.72F, 1.18F + 0.05F * slot);
        DeadpoolRackNet.broadcastAction(player, slot, ActionKind.STOW, moved, ItemStack.EMPTY);
        DeadpoolRackNet.syncTracking(player);
        dev.xgeneration.deadpool.engine.DeadpoolEngine.triggerRackAction(
            player, DeadpoolRackLayout.parentPart(slot) != DeadpoolRackLayout.PARENT_BODY);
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
        if (rejectNonWeapon(player, hand)) return false;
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
            writeLastStoredSlot(player, slot);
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
        ItemStack offhand = player.getOffhandItem();
        if (shouldEquipOffhand(hand.isEmpty(), offhand.isEmpty(), canDualWieldPair(hand, drawn))) {
            // 主手已持有一把同类型可双持武器且副手为空：直接取到另一只手凑成双持，保留主手原武器。
            player.setItemInHand(InteractionHand.OFF_HAND, drawn);
            slots[slot] = ItemStack.EMPTY;
            writeSlots(player, slots);
            player.getInventory().setChanged();
            player.containerMenu.broadcastChanges();

            player.level().playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.BUNDLE_REMOVE_ONE, SoundSource.PLAYERS, 0.8F, 1.25F + 0.04F * slot);
            DeadpoolRackNet.broadcastAction(player, slot, ActionKind.DRAW, ItemStack.EMPTY, drawn);
            DeadpoolRackNet.syncTracking(player);
            dev.xgeneration.deadpool.engine.DeadpoolEngine.triggerRackAction(
                player, DeadpoolRackLayout.parentPart(slot) != DeadpoolRackLayout.PARENT_BODY);
            feedback(player, "hud.xgeneration.deadpool.rack.taken",
                drawn.getHoverName(), Component.translatable(DeadpoolRackLayout.slotTranslationKey(slot)));
            return true;
        }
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
        dev.xgeneration.deadpool.engine.DeadpoolEngine.triggerRackAction(
            player, DeadpoolRackLayout.parentPart(slot) != DeadpoolRackLayout.PARENT_BODY);
        if (previousHand.isEmpty()) {
            feedback(player, "hud.xgeneration.deadpool.rack.taken",
                drawn.getHoverName(), Component.translatable(DeadpoolRackLayout.slotTranslationKey(slot)));
        } else {
            feedback(player, "hud.xgeneration.deadpool.rack.swapped",
                drawn.getHoverName(), previousHand.getHoverName());
        }
        return true;
    }

    private static boolean isDualPistol(ItemStack stack) {
        return !stack.isEmpty() && slotPreference(stack) == SlotPreference.HANDGUN;
    }

    private static boolean isDualKatana(ItemStack stack) {
        if (stack.isEmpty()) return false;
        return stack.is(RackItems.KATANAS) || dev.xgeneration.weapon.DeadpoolKatana.isKatana(stack);
    }

    private static boolean isDualBlade(ItemStack stack) {
        return isDualKatana(stack) || (!stack.isEmpty() && stack.getItem() instanceof SwordItem);
    }

    private static int[] findDualSlots(ItemStack[] slots, boolean wantPistols) {
        int first = -1, second = -1;
        if (wantPistols) {
            for (int i = 0; i < slots.length; i++) {
                if (isDualPistol(slots[i])) {
                    if (first < 0) first = i;
                    else { second = i; break; }
                }
            }
        } else {
            // 优先寻找死侍武士刀，不足两把时再补普通剑类
            for (int i = 0; i < slots.length; i++) {
                if (isDualKatana(slots[i])) {
                    if (first < 0) first = i;
                    else { second = i; break; }
                }
            }
            if (second < 0) {
                for (int i = 0; i < slots.length; i++) {
                    if (i != first && isDualBlade(slots[i])) {
                        if (first < 0) first = i;
                        else { second = i; break; }
                    }
                }
            }
        }
        return new int[]{first, second};
    }

    /**
     * 蹲下短按挂架键：快速在「双手枪」与「双刀」之间切换（主手与副手各持一把）。
     * 原有手持武器原子放回挂架空槽（放不下或非挂架武器时安全退回背包），不复制也不丢物品。
     */
    public static boolean quickDualSwap(ServerPlayer player) {
        ItemStack[] slots = readSlots(player);
        ItemStack prevMain = player.getMainHandItem();
        ItemStack prevOff = player.getOffhandItem();
        boolean holdingPistols = isDualPistol(prevMain) || isDualPistol(prevOff);
        boolean holdingBlades = isDualBlade(prevMain) || isDualBlade(prevOff);

        // 手持刀剑 -> 切双手枪；空手 / 持手枪 / 其他 -> 优先拔双刀
        boolean wantPistols = holdingBlades && !holdingPistols;
        int[] found = findDualSlots(slots, wantPistols);
        if (found[0] < 0 && !holdingPistols && !holdingBlades) {
            // 空手或持杂物时挂架里没有刀剑，则回退尝试拔双手枪
            wantPistols = true;
            found = findDualSlots(slots, true);
        }
        if (found[0] < 0) {
            feedback(player, wantPistols
                ? "hud.xgeneration.deadpool.rack.no_pistols"
                : "hud.xgeneration.deadpool.rack.no_katanas");
            DeadpoolRackNet.syncTracking(player);
            return false;
        }

        int slotA = found[0];
        int slotB = found[1];
        ItemStack drawMain = slots[slotA].copy();
        slots[slotA] = ItemStack.EMPTY;
        ItemStack drawOff = ItemStack.EMPTY;
        if (slotB >= 0) {
            drawOff = slots[slotB].copy();
            slots[slotB] = ItemStack.EMPTY;
        }

        // 先清空双手并提取原物品副本，确保任何后续操作都不会产生重复引用
        ItemStack oldMainCopy = prevMain.isEmpty() ? ItemStack.EMPTY : prevMain.copy();
        ItemStack oldOffCopy = prevOff.isEmpty() ? ItemStack.EMPTY : prevOff.copy();
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        player.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);

        // 若只拔出一把且原副手有不可收纳物品，可保留在副手；否则优先把原主/副手收纳回挂架
        boolean keepOldOffInOffhand = drawOff.isEmpty() && !oldOffCopy.isEmpty() && !canStore(oldOffCopy);
        int stowedMainSlot = -1, stowedOffSlot = -1;
        ItemStack returnMain = ItemStack.EMPTY, returnOff = ItemStack.EMPTY;

        if (!oldMainCopy.isEmpty()) {
            if (canStore(oldMainCopy)) {
                int dst = preferredEmptySlot(occupiedMask(slots), oldMainCopy);
                if (dst >= 0) {
                    slots[dst] = oldMainCopy;
                    stowedMainSlot = dst;
                } else {
                    returnMain = oldMainCopy;
                }
            } else {
                returnMain = oldMainCopy;
            }
        }
        if (!oldOffCopy.isEmpty() && !keepOldOffInOffhand) {
            if (canStore(oldOffCopy)) {
                int dst = preferredEmptySlot(occupiedMask(slots), oldOffCopy);
                if (dst >= 0) {
                    slots[dst] = oldOffCopy;
                    stowedOffSlot = dst;
                } else {
                    returnOff = oldOffCopy;
                }
            } else {
                returnOff = oldOffCopy;
            }
        }

        // 装备新拔出的双持武器到主手与副手
        player.setItemInHand(InteractionHand.MAIN_HAND, drawMain);
        player.setItemInHand(InteractionHand.OFF_HAND, keepOldOffInOffhand ? oldOffCopy : drawOff);
        if (!returnMain.isEmpty()) player.getInventory().placeItemBackInInventory(returnMain);
        if (!returnOff.isEmpty()) player.getInventory().placeItemBackInInventory(returnOff);

        writeSlots(player, slots);
        writeLastStoredSlot(player, stowedMainSlot >= 0 ? stowedMainSlot : stowedOffSlot);
        player.getInventory().setChanged();
        player.containerMenu.broadcastChanges();

        // 播放双持快拔音效与动画
        player.level().playSound(null, player.getX(), player.getY(), player.getZ(),
            SoundEvents.BUNDLE_REMOVE_ONE, SoundSource.PLAYERS, 0.85F, wantPistols ? 1.32F : 1.12F);
        player.level().playSound(null, player.getX(), player.getY(), player.getZ(),
            wantPistols ? SoundEvents.DISPENSER_DISPENSE : SoundEvents.ARMOR_EQUIP_IRON,
            SoundSource.PLAYERS, 0.72F, wantPistols ? 1.45F : 1.28F);

        DeadpoolRackNet.broadcastAction(player, slotA, ActionKind.DRAW,
            stowedMainSlot == slotA ? slots[slotA] : ItemStack.EMPTY, drawMain);
        if (slotB >= 0) {
            DeadpoolRackNet.broadcastAction(player, slotB, ActionKind.DRAW,
                stowedOffSlot == slotB ? slots[slotB] : ItemStack.EMPTY, drawOff);
        }
        DeadpoolRackNet.syncTracking(player);
        dev.xgeneration.deadpool.engine.DeadpoolEngine.triggerRackAction(player, wantPistols);

        feedback(player, wantPistols
            ? "hud.xgeneration.deadpool.rack.dual_pistols"
            : "hud.xgeneration.deadpool.rack.dual_katanas");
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