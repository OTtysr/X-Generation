package dev.xgeneration.client;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;

/** Private world batch for procedurally colored VFX. Never drains the renderer's shared buffers. */
public final class AbilityColorPass {
    private final MultiBufferSource.BufferSource buffers;
    private final RenderType plain, particle;
    private RenderType active;
    private VertexConsumer output;

    public AbilityColorPass(String id, VertexFormat.Mode topology, int bytes, boolean additive, boolean cull) {
        buffers = MultiBufferSource.immediate(new BufferBuilder(bytes));
        plain = Layers.make(id, topology, bytes, additive, cull, false);
        particle = Layers.make(id + "_particle", topology, bytes, additive, cull, true);
    }

    public VertexConsumer vertices() {
        if (active == null) {
            boolean packed = ShaderCompat.shaderPackActive();
            active = packed ? particle : plain;
            VertexConsumer out = buffers.getBuffer(active);
            output = packed ? ShaderCompat.particleColors(out) : out;
        }
        return output;
    }

    public void flush() {
        if (active != null) {
            try { buffers.endBatch(active); }
            finally { active = null; output = null; }
        }
    }

    private static final class Layers extends RenderType {
        private Layers() {
            super("ability_color_base", DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS,
                    256, false, false, () -> {}, () -> {});
        }

        private static final TransparencyStateShard GLOW = new TransparencyStateShard("ability_glow",
                () -> {
                    RenderSystem.enableBlend();
                    RenderSystem.blendFuncSeparate(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE,
                            GlStateManager.SourceFactor.ZERO, GlStateManager.DestFactor.ONE);
                }, () -> { RenderSystem.disableBlend(); RenderSystem.defaultBlendFunc(); });

        private static RenderType make(String id, VertexFormat.Mode topology, int bytes,
                                       boolean additive, boolean cull, boolean packed) {
            var state = CompositeState.builder()
                    .setShaderState(packed ? new ShaderStateShard(GameRenderer::getParticleShader)
                            : new ShaderStateShard(GameRenderer::getPositionColorShader))
                    .setTransparencyState(additive ? GLOW : TRANSLUCENT_TRANSPARENCY)
                    .setCullState(cull ? CULL : NO_CULL).setWriteMaskState(COLOR_WRITE);
            if (packed) state.setTextureState(new TextureStateShard(ShaderCompat.COLOR_TEXTURE, false, false))
                    .setLightmapState(LIGHTMAP);
            return create("xgeneration_" + id, packed ? DefaultVertexFormat.PARTICLE : DefaultVertexFormat.POSITION_COLOR,
                    topology, bytes, false, !additive && topology == VertexFormat.Mode.QUADS,
                    state.createCompositeState(false));
        }
    }
}
