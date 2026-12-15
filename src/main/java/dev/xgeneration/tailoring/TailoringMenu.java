package dev.xgeneration.tailoring;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

public final class TailoringMenu extends AbstractContainerMenu {
    private static final int PLAYER_START = 2;
    private static final int HOTBAR_START = 29;
    private static final int PLAYER_END = 38;
    private final SimpleContainer materials = new SimpleContainer(2);
    private final ContainerLevelAccess access;
    private final Inventory inventory;
    private boolean drawerOpen = true;

    public TailoringMenu(int id, Inventory inventory) { this(id, inventory, ContainerLevelAccess.NULL); }

    public TailoringMenu(int id, Inventory inventory, ContainerLevelAccess access) {
        super(TailoringTable.MENU.get(), id);
        this.inventory = inventory;
        this.access = access;
        addSlot(new Slot(materials, 0, 116, 128) {
            @Override public boolean mayPlace(ItemStack stack) { return stack.is(TailoringTable.CLOTH.get()); }
        });
        addSlot(new Slot(materials, 1, 136, 128) {
            @Override public boolean mayPlace(ItemStack stack) { return stack.is(TailoringTable.PIGMENT.get()); }
        });
        for (int row = 0; row < 3; row++)
            for (int col = 0; col < 9; col++)
                addSlot(playerSlot(9 + row * 9 + col, 71 + col * 18, 145 + row * 18));
        for (int col = 0; col < 9; col++)
            addSlot(playerSlot(col, 71 + col * 18, 203));
    }

    public void setDrawerOpen(boolean open) { drawerOpen = open; }

    private Slot playerSlot(int index, int x, int y) {
        return new Slot(inventory, index, x, y) {
            @Override public boolean isActive() { return drawerOpen; }
        };
    }

    @Override
    public boolean stillValid(Player player) {
        return stillValid(access, player, TailoringTable.BLOCK.get());
    }

    @Override
    public boolean clickMenuButton(Player player, int id) {
        if (!(player instanceof ServerPlayer) || player != inventory.player || player.containerMenu != this
            || player.isSpectator() || !player.isAlive() || !stillValid(player)) return false;
        List<TailoringCatalog.Entry> catalogue = TailoringCatalog.entries();
        if (id < 0 || id >= catalogue.size()) return false;
        var entry = catalogue.get(id);
        var cloth = materials.getItem(0);
        var pigment = materials.getItem(1);
        if (!cloth.is(TailoringTable.CLOTH.get()) || cloth.getCount() < entry.cloth()
            || !pigment.is(TailoringTable.PIGMENT.get()) || pigment.getCount() < entry.pigment()) {
            player.displayClientMessage(Component.translatable("gui.xgeneration.tailoring.insufficient_materials"), true);
            return false;
        }

        // Armor pieces cannot stack; reserve every destination before mutating either inventory.
        var pieces = entry.pieces();
        List<Integer> destinations = new ArrayList<>(pieces.size());
        for (int i = 0; i < 36 && destinations.size() < pieces.size(); i++)
            if (inventory.getItem(i).isEmpty()) destinations.add(i);
        if (destinations.size() != pieces.size()) {
            player.displayClientMessage(Component.translatable("gui.xgeneration.tailoring.inventory_full", pieces.size()), true);
            return false;
        }

        materials.removeItem(0, entry.cloth());
        materials.removeItem(1, entry.pigment());
        for (int i = 0; i < pieces.size(); i++) inventory.setItem(destinations.get(i), pieces.get(i));
        inventory.setChanged();
        broadcastChanges();
        return true;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        if (index < 0 || index >= PLAYER_END) return ItemStack.EMPTY;
        var slot = slots.get(index);
        if (!slot.hasItem()) return ItemStack.EMPTY;
        var stack = slot.getItem();
        var original = stack.copy();
        if (index < PLAYER_START) {
            if (!moveItemStackTo(stack, PLAYER_START, PLAYER_END, true)) return ItemStack.EMPTY;
        } else if (stack.is(TailoringTable.CLOTH.get())) {
            if (!moveItemStackTo(stack, 0, 1, false)) return ItemStack.EMPTY;
        } else if (stack.is(TailoringTable.PIGMENT.get())) {
            if (!moveItemStackTo(stack, 1, 2, false)) return ItemStack.EMPTY;
        } else if (index < HOTBAR_START) {
            if (!moveItemStackTo(stack, HOTBAR_START, PLAYER_END, false)) return ItemStack.EMPTY;
        } else if (!moveItemStackTo(stack, PLAYER_START, HOTBAR_START, false)) return ItemStack.EMPTY;
        if (stack.isEmpty()) slot.set(ItemStack.EMPTY); else slot.setChanged();
        slot.onTake(player, stack);
        return original;
    }

    @Override
    public void removed(Player player) {
        super.removed(player);
        if (player instanceof ServerPlayer) clearContainer(player, materials);
    }
}
