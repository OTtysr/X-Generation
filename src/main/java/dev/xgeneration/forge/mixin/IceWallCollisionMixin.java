package dev.xgeneration.forge.mixin;

import dev.xgeneration.iceman.IceWallEntity;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Entity.class)
abstract class IceWallCollisionMixin {
    // Both the server's collision resolver and LocalPlayer's prediction take this path.
    @Inject(method = "canCollideWith", at = @At("HEAD"), cancellable = true)
    private void xgeneration$climbThroughOwnIce(Entity other, CallbackInfoReturnable<Boolean> cir) {
        if (other instanceof IceWallEntity wall && wall.isOwner((Entity) (Object) this)) {
            cir.setReturnValue(false);
        }
    }
}
