package dev.xgeneration.mixin;
import dev.xgeneration.nightcrawler.NightcrawlerSting;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;
@Mixin(Entity.class)
abstract class NightcrawlerPinnedMoveMixin {
    @Inject(method="move",at=@At("HEAD"),cancellable=true)
    private void xgeneration$pauseTailPinnedMovement(MoverType type,Vec3 delta,CallbackInfo ci){
        if((Object)this instanceof LivingEntity living
                && (dev.xgeneration.storm.StormChargeLock.freezeMovement(living)
                || (!living.level().isClientSide && (dev.xgeneration.storm.StormAvatar.pinned(living)
                       || NightcrawlerSting.locked(living)
                       || dev.xgeneration.magik.Magik.gripped(living))))) ci.cancel();
    }
}