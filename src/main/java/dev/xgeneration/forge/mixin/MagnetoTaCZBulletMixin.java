package dev.xgeneration.forge.mixin;

import dev.xgeneration.magneto.MagneticIntercept;
import dev.xgeneration.magneto.MagnetoTaCZ;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** TaCZ 1.20.1 optional method names verified against the pinned Forge release and official mappings. */
@Pseudo
@Mixin(targets=MagnetoTaCZ.CLASS_NAME, remap=false)
abstract class MagnetoTaCZBulletMixin {
    @Inject(method={"tick()V","m_8119_()V"},at=@At("HEAD"),cancellable=true,require=0,remap=false)
    private void xgeneration$magneticPause(CallbackInfo ci) {
        if (MagnetoTaCZ.pauseTick((Projectile)(Object)this)) ci.cancel();
    }

    @Inject(method="onHitEntity(Lcom/tacz/guns/util/TacHitResult;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;)V",
        at=@At("HEAD"),cancellable=true,require=0,remap=false)
    private void xgeneration$protectAllies(@Coerce Object hit,Vec3 from,Vec3 to,CallbackInfo ci) {
        if (hit instanceof EntityHitResult result
                && MagneticIntercept.protectedKineticHit((Projectile)(Object)this,result.getEntity())) ci.cancel();
    }
}
