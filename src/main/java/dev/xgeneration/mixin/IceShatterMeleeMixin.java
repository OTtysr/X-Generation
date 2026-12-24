package dev.xgeneration.mixin;

import dev.xgeneration.iceman.IceShatter;
import dev.xgeneration.iceman.IceHumanFist;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Player.class)
abstract class IceShatterMeleeMixin {
    @Redirect(method="attack(Lnet/minecraft/world/entity/Entity;)V",at=@At(value="INVOKE",
        target="Lnet/minecraft/world/entity/Entity;hurt(Lnet/minecraft/world/damagesource/DamageSource;F)Z"))
    private boolean xgeneration$shatterPrimaryMelee(Entity target,DamageSource source,float amount) {
        return IceShatter.primaryMelee((Player)(Object)this,target,source,amount);
    }

    @Inject(method="attack(Lnet/minecraft/world/entity/Entity;)V",at=@At("RETURN"))
    private void xgeneration$iceFistAfterVanillaKnock(Entity target,CallbackInfo callback) {
        IceHumanFist.finish((Player)(Object)this,target);
    }
}