package dev.xgeneration.forge.mixin;

import dev.xgeneration.shadowcat.Shadowcat;
import dev.xgeneration.shadowcat.ShadowcatMovement;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Entity.class)
abstract class ShadowcatHorizontalCollisionMixin {
    @Inject(method = "collide", at = @At("HEAD"), cancellable = true)
    private void xgeneration$phaseSideways(Vec3 motion, CallbackInfoReturnable<Vec3> cir) {
        if ((Object) this instanceof Player player && Shadowcat.active(player)) {
            Vec3 resolved = ShadowcatMovement.resolve(player, player.getBoundingBox(), motion);
            if (resolved != null) cir.setReturnValue(resolved);
        }
    }
}
