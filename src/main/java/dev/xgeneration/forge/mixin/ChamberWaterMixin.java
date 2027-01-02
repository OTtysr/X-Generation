package dev.xgeneration.forge.mixin;

import dev.xgeneration.feral.ImplantChamber;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.common.ForgeMod;
import net.minecraftforge.fluids.FluidType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Entity.class)
abstract class ChamberWaterMixin {
    @Inject(method="move",at=@At("HEAD"),cancellable=true)
    private void xgeneration$holdPatient(net.minecraft.world.entity.MoverType type,
            net.minecraft.world.phys.Vec3 delta, CallbackInfo ci) {
        if ((Object)this instanceof Player p && !p.isSpectator() && p.isAlive()
                && ImplantChamber.waterDepth(p.level(),p.getX(),p.getY(),p.getZ())>0) {
            p.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
            ci.cancel();
        }
    }

    @Shadow(remap=false) private FluidType forgeFluidTypeOnEyes;
    @Shadow(remap=false) protected abstract void setFluidTypeHeight(FluidType type,double height);

    @Inject(method="updateFluidHeightAndDoFluidPushing()V",at=@At("TAIL"),remap=false)
    private void xgeneration$chamberDepth(CallbackInfo ci) {
        if (!((Object)this instanceof Player p) || p.isSpectator()) return;
        double depth=ImplantChamber.waterDepth(p.level(),p.getX(),p.getY(),p.getZ());
        if (depth>0) setFluidTypeHeight(ForgeMod.WATER_TYPE.get(),depth);
    }

    @Inject(method="updateFluidOnEyes",at=@At("TAIL"))
    private void xgeneration$chamberBreathing(CallbackInfo ci) {
        if ((Object)this instanceof Player p && !p.isSpectator()
                && ImplantChamber.waterDepth(p.level(),p.getX(),p.getEyeY(),p.getZ())>0) {
            forgeFluidTypeOnEyes=ForgeMod.WATER_TYPE.get();
        }
    }
}
