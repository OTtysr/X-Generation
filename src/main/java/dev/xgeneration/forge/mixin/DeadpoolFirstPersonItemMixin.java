package dev.xgeneration.forge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.xgeneration.deadpool.client.DeadpoolDamageRenderer;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 断臂后第一人称不再显示该手所持物品，画面只保留断端与白骨。 */
@Mixin(ItemInHandRenderer.class)
abstract class DeadpoolFirstPersonItemMixin {
    @Inject(method = "renderArmWithItem(Lnet/minecraft/client/player/AbstractClientPlayer;FFLnet/minecraft/world/InteractionHand;FLnet/minecraft/world/item/ItemStack;FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
        at = @At("HEAD"), cancellable = true)
    private void xgeneration$deadpoolHideFirstPersonItem(AbstractClientPlayer player, float partialTicks,
                                                         float pitch, InteractionHand hand, float swingProgress,
                                                         ItemStack stack, float equipProgress, PoseStack pose,
                                                         MultiBufferSource buffers, int light, CallbackInfo ci) {
        if (stack.isEmpty()) return;
        boolean rightArm = (hand == InteractionHand.MAIN_HAND) == (player.getMainArm() == HumanoidArm.RIGHT);
        if (DeadpoolDamageRenderer.isArmSevered(player, rightArm)) ci.cancel();
    }
}
