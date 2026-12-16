package dev.xgeneration.mixin;
import dev.xgeneration.nightcrawler.NightcrawlerSting;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
@Mixin(ServerGamePacketListenerImpl.class)
abstract class NightcrawlerPinnedPacketMixin {
    @Inject(method="handleMovePlayer",at=@At("HEAD"),cancellable=true)
    private void xgeneration$ignoreTailPinnedMovement(ServerboundMovePlayerPacket packet,CallbackInfo ci){
        // Off-thread entry must still use vanilla's packet handoff before reading the server pin map.
        ServerPlayer player=((ServerGamePacketListenerImpl)(Object)this).player;
        if(player.serverLevel().getServer().isSameThread()&&(NightcrawlerSting.locked(player)||dev.xgeneration.magik.Magik.gripped(player)))ci.cancel();
    }
}
