package dev.xgeneration.forge.mixin;

import dev.xgeneration.shadowcat.Shadowcat;
import dev.xgeneration.shadowcat.ShadowcatMovement;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerGamePacketListenerImpl.class)
abstract class ShadowcatMovePacketMixin {
    @Inject(method="handleMovePlayer",at=@At(value="INVOKE",
        target="Lnet/minecraft/server/level/ServerPlayer;move(Lnet/minecraft/world/entity/MoverType;Lnet/minecraft/world/phys/Vec3;)V"),
        cancellable=true)
    private void xgeneration$validatePhaseY(ServerboundMovePlayerPacket move,CallbackInfo ci){
        var listener=(ServerGamePacketListenerImpl)(Object)this;
        var player=listener.player;
        if(!Shadowcat.active(player))return;
        double requested=move.getY(player.getY())-player.getY();
        double resolved=ShadowcatMovement.verticalForMotion(player,player.getBoundingBox(),requested);
        if(Double.isFinite(resolved)&&Math.abs(resolved-requested)>1e-5){
            // Vanilla tolerates a small difference when the player is already embedded.
            // Do not let that tolerance turn unauthorized motion into extra vertical phase.
            listener.teleport(player.getX(),player.getY(),player.getZ(),
                Mth.wrapDegrees(move.getYRot(player.getYRot())),Mth.wrapDegrees(move.getXRot(player.getXRot())));
            ci.cancel();
        }
    }

    @Inject(method = "isPlayerCollidingWithAnythingNew", at = @At("HEAD"), cancellable = true)
    private void xgeneration$acceptResolvedPhaseMove(LevelReader level, AABB before,
            double x, double y, double z, CallbackInfoReturnable<Boolean> cir) {
        ServerPlayer player = ((ServerGamePacketListenerImpl) (Object) this).player;
        if (Shadowcat.active(player) && ShadowcatMovement.acceptedPhaseIntersection(player, before, x, y, z)) {
            cir.setReturnValue(false);
        }
    }
}
