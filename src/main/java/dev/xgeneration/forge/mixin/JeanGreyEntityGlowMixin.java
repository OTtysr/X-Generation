package dev.xgeneration.forge.mixin;

import dev.xgeneration.jeangrey.client.JeanGreyClient;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 在客户端为正被琴·葛蕾念力控制或常驻准星锁定的可操控实体开启原版实体模型轮廓描边。
 */
@Mixin(Minecraft.class)
abstract class JeanGreyEntityGlowMixin {
    @Inject(method = "shouldEntityAppearGlowing(Lnet/minecraft/world/entity/Entity;)Z", at = @At("HEAD"), cancellable = true)
    private void xgeneration$jeanGreyHeldEntityGlow(Entity entity, CallbackInfoReturnable<Boolean> cir) {
        if (JeanGreyClient.shouldOutlineEntity(entity)) {
            cir.setReturnValue(true);
        }
    }
}
