package dev.xgeneration.forge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.xgeneration.feral.WolverineHandRenderScope;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Brackets only PlayerModel#setupAnim inside renderHand so external cancellable injectors
 * (such as Entity Texture Features' etf$redirectNicely) can never leave the scope stuck active,
 * and clears any stale scope before rendering a full third-person player model.
 */
@Mixin(value = PlayerRenderer.class, priority = 2000)
abstract class HandRenderScopeMixin {
    @Inject(method = "render(Lnet/minecraft/client/player/AbstractClientPlayer;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
            at = @At("HEAD"))
    private void xgeneration$clearStaleHandScope(AbstractClientPlayer player, float yaw, float partial,
            PoseStack pose, MultiBufferSource buffers, int light, CallbackInfo ci) {
        WolverineHandRenderScope.reset();
    }

    @Inject(method = "renderHand",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/model/PlayerModel;setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V",
                    shift = At.Shift.BEFORE))
    private void xgeneration$beginHandSetup(PoseStack pose, MultiBufferSource buffers, int light,
            AbstractClientPlayer player, ModelPart hand, ModelPart sleeve, CallbackInfo ci) {
        WolverineHandRenderScope.begin();
    }

    @Inject(method = "renderHand",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/model/PlayerModel;setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V",
                    shift = At.Shift.AFTER))
    private void xgeneration$endHandSetup(PoseStack pose, MultiBufferSource buffers, int light,
            AbstractClientPlayer player, ModelPart hand, ModelPart sleeve, CallbackInfo ci) {
        WolverineHandRenderScope.end();
    }
}
