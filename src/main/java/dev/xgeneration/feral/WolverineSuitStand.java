package dev.xgeneration.feral;

import dev.xgeneration.XGeneration;
import java.util.List;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.entity.SuitStand;
import net.threetag.palladium.power.ability.Abilities;
import net.threetag.palladium.power.ability.AbilityUtil;

@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class WolverineSuitStand {
    private static final List<EquipmentSlot> ARMOR = List.of(
        EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET);

    private WolverineSuitStand() {}

    @SubscribeEvent
    public static void onInteract(PlayerInteractEvent.EntityInteractSpecific event) {
        if (!(event.getTarget() instanceof SuitStand stand) || stand.isMarker()) return;
        Player player = event.getEntity();
        if (player.isSpectator() || FeralDowned.isDown(player)) return;

        InteractionHand hand = event.getHand();
        ItemStack held = player.getItemInHand(hand);
        boolean server = !player.level().isClientSide;
        if (isOurSuit(held) && held.getItem() instanceof net.minecraft.world.item.ArmorItem piece) {
            EquipmentSlot slot = piece.getType().getSlot();
            if (!stand.canTakeItem(held)) {
                // Leave ordinary right click to the built-in occupied-slot swap. A
                // held suit item should never trigger Palladium's whole-outfit swap.
                if (player.isCrouching()) cancel(event, InteractionResult.FAIL);
                return;
            }
            if (server) stand.setItemSlot(slot, player.isCreative() ? held.copyWithCount(1) : held.split(1));
            cancel(event, InteractionResult.sidedSuccess(!server));
            return;
        }

        if (hand != InteractionHand.MAIN_HAND || !held.isEmpty()
            || !player.getOffhandItem().isEmpty() || !player.isCrouching()
            || AbilityUtil.isTypeEnabled(player, Abilities.LOCK_ARMOR.get())) return;

        boolean moved = false;
        for (EquipmentSlot slot : ARMOR) {
            ItemStack worn = player.getItemBySlot(slot);
            if (!isOurSuit(worn) || !stand.canTakeItem(worn)) continue;
            if (server) {
                stand.setItemSlot(slot, worn.copyWithCount(1));
                if (!player.isCreative()) player.setItemSlot(slot, ItemStack.EMPTY);
            }
            moved = true;
        }
        // On a populated stand an empty-hand crouch click still uses the native suit exchange.
        if (moved) cancel(event, InteractionResult.sidedSuccess(!server));
    }

    private static boolean isOurSuit(ItemStack stack){
        return stack.getItem() instanceof WolverineSuits.Piece
            || stack.getItem() instanceof dev.xgeneration.colossus.ColossusSuits.Piece
            || stack.getItem() instanceof dev.xgeneration.nightcrawler.NightcrawlerSuits.Piece
            || stack.getItem() instanceof dev.xgeneration.storm.StormSuits.Piece
            || stack.getItem() instanceof dev.xgeneration.cyclops.CyclopsSuits.Piece;
    }
    private static void cancel(PlayerInteractEvent.EntityInteractSpecific event, InteractionResult result) {
        event.setCancellationResult(result);
        event.setCanceled(true);
    }
}