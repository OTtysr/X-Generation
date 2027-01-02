package dev.xgeneration.forge.mixin;

import dev.xgeneration.magneto.MagneticGather;
import dev.xgeneration.magneto.MagnetoBankMotion;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerGamePacketListenerImpl.class)
abstract class MagnetoBankPacketMixin {
    @ModifyVariable(method="handleMovePlayer",at=@At("HEAD"),argsOnly=true)
    private ServerboundMovePlayerPacket xgeneration$bankMotion(ServerboundMovePlayerPacket packet) {
        ServerPlayer p=((ServerGamePacketListenerImpl)(Object)this).player;
        // First entry is normally network-thread; do not read the mutable cast map there.
        return p.serverLevel().getServer().isSameThread() ? MagnetoBankMotion.filter(p,packet) : packet;
    }

    @Inject(method="handlePlayerCommand",at=@At("HEAD"),cancellable=true)
    private void xgeneration$bankSprint(ServerboundPlayerCommandPacket packet,CallbackInfo ci) {
        if (packet.getAction()!=ServerboundPlayerCommandPacket.Action.START_SPRINTING) return;
        ServerPlayer p=((ServerGamePacketListenerImpl)(Object)this).player;
        if (p.serverLevel().getServer().isSameThread() && MagneticGather.bankingMovementLocked(p)) ci.cancel();
    }
}
