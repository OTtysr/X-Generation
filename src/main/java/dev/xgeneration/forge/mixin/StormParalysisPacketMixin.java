package dev.xgeneration.forge.mixin;

import dev.xgeneration.storm.StormParalysis;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickType;
import net.threetag.palladium.entity.DualWieldingPlayerHandler;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Reject throws before their stacks are removed; ItemTossEvent is too late. */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class StormParalysisPacketMixin {
    @Inject(method = "handlePlayerAction", at = @At("HEAD"), cancellable = true)
    private void xgeneration$denyParalysisDrop(ServerboundPlayerActionPacket packet, CallbackInfo info) {
        if (packet.getAction() == ServerboundPlayerActionPacket.Action.DROP_ITEM
                || packet.getAction() == ServerboundPlayerActionPacket.Action.DROP_ALL_ITEMS) {
            xgeneration$denyParalysisThrow(info);
        }
    }

    @Inject(method = "handleContainerClick", at = @At("HEAD"), cancellable = true)
    private void xgeneration$denyParalysisContainerThrow(ServerboundContainerClickPacket packet, CallbackInfo info) {
        if (packet.getClickType() == ClickType.THROW
                || (packet.getClickType() == ClickType.PICKUP && packet.getSlotNum() == -999)) {
            xgeneration$denyParalysisThrow(info);
        }
    }

    @Inject(method = "handleSetCreativeModeSlot", at = @At("HEAD"), cancellable = true)
    private void xgeneration$denyParalysisCreativeThrow(ServerboundSetCreativeModeSlotPacket packet, CallbackInfo info) {
        if (packet.getSlotNum() < 0) xgeneration$denyParalysisThrow(info);
    }

    @Unique
    private void xgeneration$denyParalysisThrow(CallbackInfo info) {
        ServerPlayer player = ((ServerGamePacketListenerImpl) (Object) this).player;
        // Let vanilla schedule the packet when called by the network thread.
        if (player.serverLevel().getServer().isSameThread() && StormParalysis.active(player)) {
            player.containerMenu.sendAllDataToRemote();
            info.cancel();
        }
    }
}

/** Palladium calculates off-hand hits directly, bypassing Forge AttackEntityEvent. */
@Mixin(value = DualWieldingPlayerHandler.class, remap = false)
abstract class StormParalysisOffhandMixin {
    @Shadow @Final private Player player;

    @Inject(method = "attackWithOffHand", at = @At("HEAD"), cancellable = true, remap = false)
    private void xgeneration$denyParalysisOffhandAttack(Entity target, CallbackInfo info) {
        if (StormParalysis.active(player)) info.cancel();
    }
}
