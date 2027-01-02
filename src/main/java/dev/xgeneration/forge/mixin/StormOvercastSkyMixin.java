package dev.xgeneration.forge.mixin;

import dev.xgeneration.storm.StormOvercastClient;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.DimensionSpecialEffects;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** A client-only tint over the vanilla sky/cloud colors; never changes weather or visibility. */
@Mixin(ClientLevel.class)
abstract class StormOvercastSkyMixin {
    @Inject(
            method = "getSkyColor(Lnet/minecraft/world/phys/Vec3;F)Lnet/minecraft/world/phys/Vec3;",
            at = @At("RETURN"), cancellable = true)
    private void xgeneration$overcastSky(Vec3 pos, float partialTicks, CallbackInfoReturnable<Vec3> cir) {
        xgeneration$blendOvercast(partialTicks,.64,.37,cir);
    }

    @Inject(
            method = "getCloudColor(F)Lnet/minecraft/world/phys/Vec3;",
            at = @At("RETURN"), cancellable = true)
    private void xgeneration$overcastClouds(float partialTicks, CallbackInfoReturnable<Vec3> cir) {
        xgeneration$blendOvercast(partialTicks,.32,.225,cir);
    }

    @Unique
    private void xgeneration$blendOvercast(float partialTicks,double shade,double localShade,CallbackInfoReturnable<Vec3> cir) {
        ClientLevel level = (ClientLevel)(Object)this;
        if (!level.dimensionType().hasSkyLight()
                || level.effects().skyType() != DimensionSpecialEffects.SkyType.NORMAL) return;
        float strength = StormOvercastClient.strength(partialTicks);
        if (!Float.isFinite(strength) || strength <= 0) return;
        Vec3 original = cir.getReturnValue();
        if (original == null) return;

        // Desaturate and dim relative to the already-adjusted vanilla color. No fixed minimum
        // that might turn a night, thunderstorm, or naturally dark sky brighter.
        double luminance = original.x * .2126 + original.y * .7152 + original.z * .0722;
        float storm=StormOvercastClient.localStorm(partialTicks);
        double gray = Mth.clamp(luminance * Mth.lerp(storm,shade,localShade),0,1);
        Vec3 slate = new Vec3(gray * .98, gray, gray * 1.024);
        cir.setReturnValue(original.lerp(slate, Mth.clamp(strength, 0, 1) * .92));
    }
}
