package dev.xgeneration.forge.mixin;

import dev.xgeneration.shadowcat.client.ShadowcatView;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(LevelRenderer.class)
abstract class ShadowcatCaveViewMixin {
    @Unique private boolean xgeneration$wasCaveViewing;

    @ModifyArg(method="renderLevel",at=@At(value="INVOKE",target=
        "Lnet/minecraft/client/renderer/LevelRenderer;setupRender(Lnet/minecraft/client/Camera;Lnet/minecraft/client/renderer/culling/Frustum;ZZ)V"),
        index=3)
    private boolean xgeneration$useNativeBuriedVisibility(boolean spectatorCull){
        // The ordinary GameRenderer renders this LevelRenderer using its main camera.
        Camera camera=Minecraft.getInstance().gameRenderer.getMainCamera();
        boolean cave=ShadowcatView.caveView(camera);
        if(cave!=xgeneration$wasCaveViewing){
            xgeneration$wasCaveViewing=cave;
            // The vanilla flag alone does not invalidate Embeddium's section graph.
            // Both backends observe this public hook; never rebuild every frame.
            ((LevelRenderer)(Object)this).needsUpdate();
        }
        // The fourth argument only selects the renderer's in-solid culling rule.
        // This neither changes the player spectator flag nor mutates the camera.
        return spectatorCull||cave;
    }
}
