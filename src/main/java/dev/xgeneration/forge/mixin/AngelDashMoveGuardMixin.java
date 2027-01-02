package dev.xgeneration.forge.mixin;

import dev.xgeneration.angel.AngelDashMotion;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.util.Mth;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Only the brief server-owned Angel attack has exclusive translation; camera/look stays fully local. */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class AngelDashMoveGuardMixin {
    @Inject(method="handleMovePlayer",at=@At("HEAD"),cancellable=true)
    private void xgeneration$authoritativeAngelDash(ServerboundMovePlayerPacket packet,CallbackInfo ci){
        ServerPlayer p=((ServerGamePacketListenerImpl)(Object)this).player;
        // Network-thread pass is left to vanilla PacketUtils, which schedules this handler on the server thread.
        if(p.server==null||!p.server.isSameThread()||!AngelDashMotion.guardsPosition(p))return;
        float yaw=packet.getYRot(p.getYRot()),pitch=packet.getXRot(p.getXRot());
        if(Float.isFinite(yaw)&&Float.isFinite(pitch)){p.setYRot(Mth.wrapDegrees(yaw));p.setXRot(Mth.clamp(pitch,-90,90));}
        ci.cancel();
    }
}
