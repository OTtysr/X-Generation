package dev.xgeneration.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexBuffer;
import dev.xgeneration.storm.StormOvercastClient;
import dev.xgeneration.storm.StormRechargeCloud;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.DimensionSpecialEffects;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.util.Mth;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Preserve both native cloud passes while gathering banks and tinting overcast fog. */
@Mixin(LevelRenderer.class)
abstract class StormNativeCloudFogMixin {
    @Redirect(
            method = "renderClouds(Lcom/mojang/blaze3d/vertex/PoseStack;Lorg/joml/Matrix4f;FDDD)V",
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/VertexBuffer;drawWithShader(Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;Lnet/minecraft/client/renderer/ShaderInstance;)V"),
            // A renderer that replaces the entire native draw can bypass the cosmetic hook.
            require = 0)
    private void xgeneration$drawStormTintedClouds(VertexBuffer buffer, Matrix4f model, Matrix4f projection,
            ShaderInstance shader, PoseStack cloudPose, Matrix4f cloudProjection, float partialTicks,
            double cameraX, double cameraY, double cameraZ) {
        var level = Minecraft.getInstance().level;
        float strength = StormOvercastClient.strength(partialTicks);
        if (level == null || !level.dimensionType().hasSkyLight()
                || level.effects().skyType() != DimensionSpecialEffects.SkyType.NORMAL
                || !Float.isFinite(strength) || strength <= 0f) {
            StormRechargeCloud.draw(buffer,model,projection,shader,partialTicks);
            return;
        }

        // The native shader fades distant cloud vertices to FogColor without changing
        // cloud opacity. Both cloud passes share this one bytecode call in renderClouds.
        // Save primitives: RenderSystem exposes the backing array, which setShaderFogColor mutates.
        float[] fog = RenderSystem.getShaderFogColor();
        float red = fog[0], green = fog[1], blue = fog[2], alpha = fog[3];
        float gray = Mth.clamp((red * .2126f + green * .7152f + blue * .0722f) * .35f, 0f, 1f);
        float mix = Mth.clamp(strength, 0f, 1f) * .94f;
        RenderSystem.setShaderFogColor(
                Mth.lerp(mix, red, gray * .98f),
                Mth.lerp(mix, green, gray),
                Mth.lerp(mix, blue, gray * 1.024f), alpha);
        try {
            StormRechargeCloud.draw(buffer,model,projection,shader,partialTicks);
        } finally {
            RenderSystem.setShaderFogColor(red, green, blue, alpha);
        }
    }
}
