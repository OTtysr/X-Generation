package dev.xgeneration.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.xgeneration.magik.MagikBladeTrail;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemInHandRenderer.class)
abstract class MagikBladeTrailMixin {
    // PlayerAnimator has already applied the arm, wrist and mirror transforms here.
    @Inject(method="renderItem", at=@At("HEAD"))
    private void xgeneration$bladePose(LivingEntity actor, ItemStack item, ItemDisplayContext display,
            boolean left, PoseStack pose, MultiBufferSource buffers, int light, CallbackInfo ci) {
        MagikBladeTrail.capture(actor,item,display,left,pose,buffers);
    }
}
