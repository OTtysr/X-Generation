package dev.xgeneration.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.client.model.pipeline.VertexConsumerWrapper;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.lang.reflect.Method;

/** Optional Iris/Oculus bridge. Keep both mods out of the required dependency list. */
public final class ShaderCompat {
    private record Bridge(Object api, Method enabled, Method shadow) {}
    private static final Bridge BRIDGE = find();
    /** A real, opaque white texel: resource-pack beam art must not tint or cut out other powers. */
    public static final ResourceLocation COLOR_TEXTURE = ResourceLocation.fromNamespaceAndPath(XGeneration.ID, "textures/misc/feral_pixel.png");

    private ShaderCompat() {}

    private static Bridge find() {
        for (String name : new String[] {"net.irisshaders.iris.api.v0.IrisApi", "net.coderbot.iris.api.v0.IrisApi"}) {
            try {
                Class<?> type = Class.forName(name);
                return new Bridge(type.getMethod("getInstance").invoke(null), type.getMethod("isShaderPackInUse"),
                    type.getMethod("isRenderingShadowPass"));
            } catch (ReflectiveOperationException | LinkageError ignored) {
                // Older versions of Oculus/Iris used a different package.
            }
        }
        return null;
    }

    public static boolean shaderPackActive() {
        return BRIDGE != null && state(BRIDGE.enabled());
    }

    public static boolean shadowPass() {
        return BRIDGE != null && state(BRIDGE.shadow());
    }

    private static boolean state(Method getter) {
        try {
            return Boolean.TRUE.equals(getter.invoke(BRIDGE.api()));
        } catch (ReflectiveOperationException | LinkageError ignored) {
            return false;
        }
    }

    // Iris compresses hand depth. Use the sampled view distance with the world's
    // projection so hand effects keep their true size and position.
    public static Vector3f unprojectHand(Matrix4f projection, Matrix4f inverse, float x, float y, float distance) {
        Vector4f depth = projection.transform(new Vector4f(0, 0, -distance, 1));
        if (!Float.isFinite(depth.w) || Math.abs(depth.w) < 1e-5f) return null;
        Vector4f point = inverse.transform(new Vector4f(x, y, depth.z / depth.w, 1));
        if (!Float.isFinite(point.w) || Math.abs(point.w) < 1e-5f) return null;
        return new Vector3f(point.x / point.w, point.y / point.w, point.z / point.w);
    }

    private static final class LightMaterial extends RenderType {
        private LightMaterial() {
            super("ability_light_base", DefaultVertexFormat.PARTICLE, VertexFormat.Mode.QUADS,
                    256, false, false, () -> {}, () -> {});
        }

        static final RenderType TYPE = create("xgeneration_ability_light", DefaultVertexFormat.PARTICLE,
                VertexFormat.Mode.QUADS, 4096, false, true, CompositeState.builder()
                        .setShaderState(new ShaderStateShard(GameRenderer::getParticleShader))
                        .setTextureState(new TextureStateShard(COLOR_TEXTURE, false, false))
                        .setLightmapState(LIGHTMAP).setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                        .setCullState(NO_CULL).setWriteMaskState(COLOR_WRITE).createCompositeState(false));
    }

    public static RenderType lightning() {
        return lightType(RenderType.lightning());
    }

    public static RenderType lightType(RenderType original) {
        return original.mode() == VertexFormat.Mode.QUADS && original.format() == DefaultVertexFormat.POSITION_COLOR
                && shaderPackActive() ? LightMaterial.TYPE : original;
    }

    public static VertexConsumer lightBuffer(MultiBufferSource buffers) {
        return lightBuffer(buffers, lightning());
    }

    // Supply the particle attributes Iris needs for full-bright colored quads.
    public static VertexConsumer lightBuffer(MultiBufferSource buffers, RenderType type) {
        VertexConsumer target = buffers.getBuffer(type);
        return type == LightMaterial.TYPE ? particleColors(target) : target;
    }

    /** Adapts POSITION_COLOR writers to a full-bright PARTICLE buffer without native or reflection-only
     * vertex writers. Embeddium 0.3.x delegates matrix vertices to vertex(double, double, double). */
    public static VertexConsumer particleColors(VertexConsumer target) {
        return new ParticleColors(target, true);
    }

    /** As above, but the effect supplies each real texture coordinate between position and color. */
    public static VertexConsumer particleUvColors(VertexConsumer target) {
        return new ParticleColors(target, false);
    }

    private static final class ParticleColors extends VertexConsumerWrapper {
        private final boolean fixedUV;

        ParticleColors(VertexConsumer target, boolean fixedUV) {
            super(target);
            this.fixedUV = fixedUV;
        }

        @Override public VertexConsumer vertex(double x, double y, double z) {
            parent.vertex(x, y, z);
            // These coordinates also retain the white texel on the legacy 128x128 beam sheet.
            if (fixedUV) parent.uv(64.5f / 128, 48.5f / 128);
            return this;
        }

        @Override public void endVertex() {
            parent.uv2(LightTexture.FULL_BRIGHT).endVertex();
        }
    }
}
