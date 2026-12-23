package dev.xgeneration.storm;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.xgeneration.client.ShaderCompat;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;

/** Shader-pack substitutes for Storm quads with non-default depth, cull or texture semantics. */
final class StormParticleMaterials extends RenderType {
    private StormParticleMaterials() {
        super("storm_particle_base", DefaultVertexFormat.PARTICLE, VertexFormat.Mode.QUADS,
                256, false, false, () -> {}, () -> {});
    }

    private static final ResourceLocation WHITE = ShaderCompat.COLOR_TEXTURE;
    static final RenderType CLOUD = make("rolling_cloud", WHITE, true, false, true, 32768);
    static final RenderType EYES = make("eye_glow", WHITE, false, true, false, 256);
    static final RenderType RAIN = make("precipitation", new ResourceLocation("minecraft", "textures/environment/rain.png"),
            false, false, true, 24576);

    // Like vanilla lightning in both graphics modes, but coplanar light patches must not
    // write depth. Let RenderType set/restore the mask instead of forcing GL state after a flush.
    static final RenderType CORONA = create("xgeneration_storm_corona", DefaultVertexFormat.POSITION_COLOR,
            VertexFormat.Mode.QUADS, 4096, false, true, CompositeState.builder()
                    .setShaderState(RENDERTYPE_LIGHTNING_SHADER).setTransparencyState(LIGHTNING_TRANSPARENCY)
                    .setOutputState(WEATHER_TARGET).setDepthTestState(LEQUAL_DEPTH_TEST).setWriteMaskState(COLOR_WRITE)
                    .createCompositeState(false));
    static final RenderType PACK_CORONA = create("xgeneration_storm_particle_corona", DefaultVertexFormat.PARTICLE,
            VertexFormat.Mode.QUADS, 4096, false, true, CompositeState.builder()
                    .setShaderState(new ShaderStateShard(GameRenderer::getParticleShader))
                    .setTextureState(new TextureStateShard(WHITE, false, false)).setLightmapState(LIGHTMAP)
                    .setTransparencyState(LIGHTNING_TRANSPARENCY).setCullState(NO_CULL)
                    .setDepthTestState(LEQUAL_DEPTH_TEST).setWriteMaskState(COLOR_WRITE).createCompositeState(false));

    private static RenderType make(String name, ResourceLocation texture, boolean writeDepth, boolean cull,
                                   boolean sort, int size) {
        return create("xgeneration_storm_particle_" + name, DefaultVertexFormat.PARTICLE, VertexFormat.Mode.QUADS,
                size, false, sort, CompositeState.builder()
                        .setShaderState(new ShaderStateShard(GameRenderer::getParticleShader))
                        .setTextureState(new TextureStateShard(texture, false, false))
                        .setLightmapState(LIGHTMAP).setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                        .setCullState(cull ? CULL : NO_CULL).setDepthTestState(LEQUAL_DEPTH_TEST)
                        .setWriteMaskState(writeDepth ? COLOR_DEPTH_WRITE : COLOR_WRITE)
                        .createCompositeState(false));
    }

    static VertexConsumer colored(MultiBufferSource buffers, RenderType type) {
        VertexConsumer vertices = buffers.getBuffer(type);
        return type == CLOUD || type == EYES || type == PACK_CORONA ? ShaderCompat.particleColors(vertices) : vertices;
    }

    static VertexConsumer texturedRain(MultiBufferSource buffers, RenderType type) {
        VertexConsumer vertices = buffers.getBuffer(type);
        return type == RAIN ? ShaderCompat.particleUvColors(vertices) : vertices;
    }
}
