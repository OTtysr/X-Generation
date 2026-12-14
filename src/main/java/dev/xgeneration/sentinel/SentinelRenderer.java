package dev.xgeneration.sentinel;

import com.google.gson.Gson;
import com.mojang.blaze3d.vertex.*;
import dev.xgeneration.SuitRig;
import dev.xgeneration.XGeneration;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.geom.*;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.entity.*;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

@Mod.EventBusSubscriber(modid=XGeneration.ID, value=Dist.CLIENT, bus=Mod.EventBusSubscriber.Bus.MOD)
public final class SentinelRenderer extends MobRenderer<HeavySentinel, SentinelRenderer.Rig> {
    private static final ResourceLocation SKIN = XGeneration.id("textures/entity/heavy_sentinel.png");
    private static final ResourceLocation GLOW = XGeneration.id("textures/entity/heavy_sentinel_glow.png");
    private static final ModelLayerLocation LAYER = new ModelLayerLocation(XGeneration.id(HeavySentinel.ID), "main");

    @SubscribeEvent public static void layers(EntityRenderersEvent.RegisterLayerDefinitions event) {
        event.registerLayerDefinition(LAYER, () -> SuitRig.bake(XGeneration.ID, HeavySentinel.ID));
    }
    @SubscribeEvent public static void renderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(HeavySentinel.TYPE.get(), SentinelRenderer::new);
    }
    private SentinelRenderer(EntityRendererProvider.Context context) {
        super(context, new Rig(context.bakeLayer(LAYER)), 1.65f);
        addLayer(new RenderLayer<HeavySentinel, Rig>(this) {
            @Override public void render(PoseStack pose, MultiBufferSource buffers, int light, HeavySentinel e,
                    float swing, float speed, float partial, float age, float yaw, float pitch) {
                if (e.isInvisible() || e.dormant()) return;
                float pulseSpeed = e.chargingBeam() ? 0.65f : (e.mutantAlert() ? 0.34f : 0.14f);
                float intensity = (.84f + .16f * Mth.sin(age * pulseSpeed))
                    * Mth.clamp((e.wakeAge() + partial) / 16, 0, 1)
                    * Mth.clamp(1 - e.deathTime / 14f, 0, 1);
                if (intensity > 0) {
                    // Tint glow crimson when hunting a mutant or blazing amber-red while charging chest beam
                    float r = e.chargingBeam() ? 1.0f : (e.mutantAlert() ? 1.0f : intensity);
                    float g = e.chargingBeam() ? 0.45f * intensity : (e.mutantAlert() ? 0.25f * intensity : intensity);
                    float b = e.chargingBeam() ? 0.22f * intensity : (e.mutantAlert() ? 0.38f * intensity : intensity);
                    getParentModel().renderToBuffer(pose, buffers.getBuffer(RenderType.eyes(GLOW)),
                        LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, r, g, b, 1);
                }
            }
        });
    }
    @Override public ResourceLocation getTextureLocation(HeavySentinel e) { return SKIN; }
    @Override protected float getFlipDegrees(HeavySentinel e) { return 0; }

    // Key times are in ticks. Values are local XYZ Euler degrees or vertical pixel displacement.
    private record Clip(float duration, Map<String, float[][]> tracks) {
        void apply(Map<String, ModelPart> bones, float time) {
            tracks.forEach((name, keys) -> {
                int i = 1;
                while (i < keys.length - 1 && time > keys[i][0]) i++;
                float[] a = keys[i-1], b = keys[i];
                float t = Mth.clamp((time-a[0]) / (b[0]-a[0]), 0, 1);
                if (name.equals("lift")) {
                    bones.get("root").y -= Mth.lerp(t,a[1],b[1]);
                    return;
                }
                ModelPart part = bones.get(name);
                part.xRot += Mth.lerp(t,a[1],b[1]) * Mth.DEG_TO_RAD;
                part.yRot += Mth.lerp(t,a[2],b[2]) * Mth.DEG_TO_RAD;
                part.zRot += Mth.lerp(t,a[3],b[3]) * Mth.DEG_TO_RAD;
            });
        }
    }

    static final class Rig extends EntityModel<HeavySentinel> {
        private final ModelPart root;
        private final Map<String, ModelPart> bones = new HashMap<>();
        private final Map<String, Clip> clips = new HashMap<>();
        Rig(ModelPart root) {
            this.root = root;
            try (var reader = new InputStreamReader(Objects.requireNonNull(SuitRig.class.getResourceAsStream(
                    "/assets/xgeneration/rig/heavy_sentinel_motion.json")), StandardCharsets.UTF_8)) {
                Gson gson = new Gson();
                var data = gson.fromJson(reader, com.google.gson.JsonObject.class);
                data.entrySet().forEach(entry -> clips.put(entry.getKey(), gson.fromJson(entry.getValue(), Clip.class)));
            } catch (IOException ex) { throw new UncheckedIOException(ex); }
            root.getAllParts().forEach(parent -> {
                for (Clip clip : clips.values()) for (String key : clip.tracks.keySet()) {
                    String name = key.equals("lift") ? "root" : key;
                    if (parent.hasChild(name)) bones.put(name, parent.getChild(name));
                }
            });
        }

        @Override public void setupAnim(HeavySentinel e, float swing, float speed, float age, float yaw, float pitch) {
            bones.values().forEach(ModelPart::resetPose);
            float partial = age - e.tickCount;
            if (!e.isAlive()) clips.get("death").apply(bones, e.deathTime + partial);
            else if (e.dormant() || e.wakeAge() < 32) clips.get("wake").apply(bones, e.dormant() ? 0 : e.wakeAge()+partial);
            else if (e.hurtTime > 0) clips.get("hurt").apply(bones, 10-e.hurtTime+partial);
            else if (e.strikeAge() < 18) clips.get("strike").apply(bones, e.strikeAge()+partial);
            else {
                boolean moving = speed > .05f;
                Clip clip = clips.get(moving ? "walk" : "idle");
                clip.apply(bones, (moving ? swing * 2.75f : age) % clip.duration);
                ModelPart head = bones.get("head");
                head.yRot += Mth.clamp(yaw, -45, 45) * Mth.DEG_TO_RAD;
                head.xRot += Mth.clamp(pitch, -20, 35) * Mth.DEG_TO_RAD;
            }
        }
        @Override public void renderToBuffer(PoseStack pose, VertexConsumer buffer, int light, int overlay,
                                             float red, float green, float blue, float alpha) {
            root.render(pose,buffer,light,overlay,red,green,blue,alpha);
        }
    }
}
