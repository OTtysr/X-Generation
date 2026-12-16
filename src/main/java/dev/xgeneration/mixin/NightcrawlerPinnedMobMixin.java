package dev.xgeneration.mixin;
import dev.xgeneration.nightcrawler.NightcrawlerSting;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import net.minecraft.world.entity.Mob;
@Mixin(Mob.class)
abstract class NightcrawlerPinnedMobMixin {
    @Inject(method="serverAiStep",at=@At("HEAD"),cancellable=true)
    private void xgeneration$pauseTailPinnedAi(CallbackInfo ci){
        if((NightcrawlerSting.locked((Mob)(Object)this)||dev.xgeneration.magik.Magik.gripped((Mob)(Object)this)))ci.cancel();
    }
}