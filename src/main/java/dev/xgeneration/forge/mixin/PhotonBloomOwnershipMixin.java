package dev.xgeneration.forge.mixin;

import dev.xgeneration.client.PhotonBloomTextureOwnership;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Photon 1.1.17 rebuilds two FBOs which share a color texture. */
@Pseudo
@Mixin(targets = "com.lowdragmc.photon.client.postprocessing.BloomEffect", remap = false)
abstract class PhotonBloomOwnershipMixin {
    @Inject(method = "resetBloomTarget(II)V", at = @At("HEAD"), require = 0, remap = false)
    private static void xgeneration$releaseBorrowedColor(int width, int height, CallbackInfo ci) {
        PhotonBloomTextureOwnership.beforeReset();
    }
}
