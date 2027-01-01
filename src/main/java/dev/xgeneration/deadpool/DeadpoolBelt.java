package dev.xgeneration.deadpool;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.threetag.palladium.power.SuperpowerUtil;
import top.theillusivec4.curios.api.CuriosApi;
import top.theillusivec4.curios.api.event.CurioChangeEvent;

// Only loaded when Curios is present.
final class DeadpoolBelt {
    private DeadpoolBelt() {}

    static void register() {
        MinecraftForge.EVENT_BUS.addListener(DeadpoolBelt::changed);
        MinecraftForge.EVENT_BUS.addListener(DeadpoolBelt::onPlayerTick);
        MinecraftForge.EVENT_BUS.addListener(DeadpoolBelt::onPlayerLoggedIn);
    }

    private static void changed(CurioChangeEvent event) {
        if ("belt".equals(event.getIdentifier()) && event.getEntity() instanceof ServerPlayer player
                && (event.getFrom().is(DeadpoolSuits.BELT.get()) || event.getTo().is(DeadpoolSuits.BELT.get()))) {
            syncPower(player);
            DeadpoolRackNet.syncTracking(player);
        }
    }

    private static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase == TickEvent.Phase.END && event.player instanceof ServerPlayer player) {
            syncPower(player);
        }
    }

    private static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            syncPower(player);
        }
    }

    /** 佩戴腰带时在 Palladium 技能栏提供挂架技能按钮；死侍穿齐战衣时复用自带二技能避免重复显示。 */
    static void syncPower(ServerPlayer player) {
        boolean needBeltPower = !equipped(player).isEmpty()
            && !(Deadpool.powered(player) && DeadpoolSuits.wearingFullSuit(player));
        boolean has = SuperpowerUtil.hasSuperpower(player, DeadpoolRack.BELT_POWER);
        if (needBeltPower && !has) {
            SuperpowerUtil.addSuperpower(player, DeadpoolRack.BELT_POWER);
        } else if (!needBeltPower && has) {
            SuperpowerUtil.removeSuperpower(player, DeadpoolRack.BELT_POWER);
        }
    }

    static ItemStack equipped(Player player) {
        return equipped(player, false);
    }

    static ItemStack equipped(Player player, boolean visibleOnly) {
        var belt = CuriosApi.getCuriosInventory(player).resolve().flatMap(inv -> inv.getStacksHandler("belt"));
        if (belt.isEmpty()) return ItemStack.EMPTY;
        var stacks = belt.get().getStacks();
        for (int i = 0; i < stacks.getSlots(); i++) {
            ItemStack stack = stacks.getStackInSlot(i);
            if (stack.is(DeadpoolSuits.BELT.get())) {
                return visibleOnly && !belt.get().getRenders().get(i) ? ItemStack.EMPTY : stack;
            }
        }
        return ItemStack.EMPTY;
    }
}
