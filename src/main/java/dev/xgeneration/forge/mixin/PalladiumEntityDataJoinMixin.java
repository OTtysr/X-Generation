package dev.xgeneration.forge.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.PacketUtils;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A late-applied HEAD injection precedes Palladium 4.5.10 in the merged method. */
@Mixin(value = ClientPacketListener.class, priority = 500)
abstract class PalladiumEntityDataJoinMixin {
    @Inject(method = "handleSetEntityData(Lnet/minecraft/network/protocol/game/ClientboundSetEntityDataPacket;)V",
            at = @At("HEAD"), cancellable = true)
    private void xgeneration$guardEntityDataOnJoin(ClientboundSetEntityDataPacket packet, CallbackInfo ci) {
        ClientPacketListener listener = (ClientPacketListener) (Object) this;
        // Match vanilla's queueing before Palladium reads ClientPacketListener.level.
        PacketUtils.ensureRunningOnSameThread(packet, listener, Minecraft.getInstance());
        if (listener.getLevel() == null) ci.cancel(); // There is no world on this listener.
    }
}
