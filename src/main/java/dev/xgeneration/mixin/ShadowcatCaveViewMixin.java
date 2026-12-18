package dev.xgeneration.mixin;

import dev.xgeneration.shadowcat.client.ShadowcatView;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(LevelRenderer.class)
abstract class ShadowcatCaveViewMixin {
    @Shadow(aliases="f_194300_") private boolean needsFullRenderChunkUpdate;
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
            // Only rewalk vanilla visibility on an edge. A phase transition inside
            // the same section would otherwise reuse the previous occlusion graph.
            needsFullRenderChunkUpdate=true;
        }
        // The fourth argument only selects the renderer's in-solid culling rule.
        // This neither changes the player spectator flag nor mutates the camera.
        return spectatorCull||cave;
    }
}
