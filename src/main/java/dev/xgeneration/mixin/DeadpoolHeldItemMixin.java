package dev.xgeneration.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.xgeneration.deadpool.client.DeadpoolDamageRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 断臂后第三人称不再把武器/工具显示在已经缺失的手上。 */
@Mixin(ItemInHandLayer.class)
abstract class DeadpoolHeldItemMixin {
    @Inject(method = "renderArmWithItem(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;Lnet/minecraft/world/entity/HumanoidArm;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
        at = @At("HEAD"), cancellable = true)
    private void xgeneration$deadpoolHideHeldItem(LivingEntity entity, ItemStack stack,
                                                  ItemDisplayContext displayContext, HumanoidArm arm,
                                                  PoseStack pose, MultiBufferSource buffers, int light,
                                                  CallbackInfo ci) {
        if (stack.isEmpty()) return;
        if (DeadpoolDamageRenderer.isArmSevered(entity, arm == HumanoidArm.RIGHT)) ci.cancel();
        else if (entity instanceof net.minecraft.world.entity.player.Player player
                && stack.is(dev.xgeneration.captain.Captain.SHIELD.get())
                && dev.xgeneration.captain.CaptainClient.held(player, arm, pose, buffers, light)) ci.cancel();
    }
}
