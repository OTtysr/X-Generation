package dev.xgeneration.forge.mixin;

import dev.xgeneration.jeangrey.client.JeanGreyClient;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 在客户端将正被琴·葛蕾念力控制或常驻准星锁定的实体轮廓描边着色为青色，不修改实体队伍或持久化数据。
 */
@Mixin(Entity.class)
abstract class JeanGreyEntityColorMixin {
    @Inject(method = "getTeamColor()I", at = @At("HEAD"), cancellable = true)
    private void xgeneration$jeanGreyHeldEntityOutlineColor(CallbackInfoReturnable<Integer> cir) {
        Entity self = (Entity) (Object) this;
        if (self.level() != null && self.level().isClientSide()
                && JeanGreyClient.shouldOutlineEntity(self)) {
            cir.setReturnValue(0x00E8FF);
        }
    }
}
