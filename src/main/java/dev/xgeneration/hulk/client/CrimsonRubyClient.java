package dev.xgeneration.hulk.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import dev.xgeneration.hulk.Hulk;
import java.io.Reader;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * 邪神红宝石的 Blockbench 切面卡片模型渲染：直接烘焙 {@code crimson_ruby_four_cube.geo.json}
 * 的每张面片（含顶点旋转与每面 UV），避免通用基岩转换器把旋转卡片拆散成整块贴图。
 */
public final class CrimsonRubyClient {
    private static final ResourceLocation GEO = XGeneration.id("geo/item/crimson_ruby_four_cube.geo.json");
    private static final ResourceLocation TEX = XGeneration.id("textures/item/crimson_ruby_four_cube.png");

    private record Quad(float[] pos, float[] uv, float[] normal) {}

    private static volatile List<Quad> mesh;
    private static volatile BlockEntityWithoutLevelRenderer renderer;

    private CrimsonRubyClient() {
    }

    public static void register(net.minecraftforge.eventbus.api.IEventBus modBus) {
        modBus.addListener(CrimsonRubyClient::registerReload);
    }

    private static void registerReload(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) CrimsonRubyClient::reload);
    }

    private static void reload(ResourceManager resources) {
        try (Reader reader = resources.openAsReader(GEO)) {
            mesh = bakeMesh(JsonParser.parseReader(reader).getAsJsonObject());
        } catch (Exception failure) {
            mesh = null;
            Hulk.LOGGER.error("无法加载邪神红宝石模型 {}", GEO, failure);
        }
    }

    private static List<Quad> bakeMesh(JsonObject geo) {
        JsonObject geometry = geo.getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject();
        JsonObject desc = geometry.getAsJsonObject("description");
        float texW = desc.get("texture_width").getAsFloat();
        float texH = desc.get("texture_height").getAsFloat();

        List<JsonObject> cubes = new ArrayList<>();
        double sumX = 0, sumY = 0, sumZ = 0;
        for (JsonElement be : geometry.getAsJsonArray("bones")) {
            JsonObject bone = be.getAsJsonObject();
            if (!bone.has("cubes")) continue;
            for (JsonElement ce : bone.getAsJsonArray("cubes")) {
                JsonObject cube = ce.getAsJsonObject();
                cubes.add(cube);
                JsonArray o = cube.getAsJsonArray("origin");
                JsonArray s = cube.getAsJsonArray("size");
                sumX += o.get(0).getAsDouble() + s.get(0).getAsDouble() * 0.5;
                sumY += o.get(1).getAsDouble() + s.get(1).getAsDouble() * 0.5;
                sumZ += o.get(2).getAsDouble() + s.get(2).getAsDouble() * 0.5;
            }
        }
        if (cubes.isEmpty()) return List.of();
        float cx = (float) (sumX / cubes.size());
        float cy = (float) (sumY / cubes.size());
        float cz = (float) (sumZ / cubes.size());

        List<Quad> quads = new ArrayList<>(cubes.size());
        for (JsonObject cube : cubes) {
            JsonArray o = cube.getAsJsonArray("origin");
            JsonArray s = cube.getAsJsonArray("size");
            float x0 = o.get(0).getAsFloat(), y0 = o.get(1).getAsFloat(), z0 = o.get(2).getAsFloat();
            float sx = s.get(0).getAsFloat(), sy = s.get(1).getAsFloat(), sz = s.get(2).getAsFloat();
            float x1 = x0 + sx, y1 = y0 + sy, z1 = z0 + sz;

            JsonObject uvFace = cube.getAsJsonObject("uv").getAsJsonObject("south");
            JsonArray uv = uvFace.getAsJsonArray("uv");
            JsonArray uvSize = uvFace.getAsJsonArray("uv_size");
            float u0 = uv.get(0).getAsFloat() / texW, v0 = uv.get(1).getAsFloat() / texH;
            float u1 = (uv.get(0).getAsFloat() + uvSize.get(0).getAsFloat()) / texW;
            float v1 = (uv.get(1).getAsFloat() + uvSize.get(1).getAsFloat()) / texH;

            float[] piv = new float[]{0, 0, 0};
            if (cube.has("pivot")) {
                JsonArray pa = cube.getAsJsonArray("pivot");
                piv[0] = pa.get(0).getAsFloat(); piv[1] = pa.get(1).getAsFloat(); piv[2] = pa.get(2).getAsFloat();
            }
            float rx = 0, ry = 0, rz = 0;
            if (cube.has("rotation")) {
                JsonArray ra = cube.getAsJsonArray("rotation");
                rx = ra.get(0).getAsFloat(); ry = ra.get(1).getAsFloat(); rz = ra.get(2).getAsFloat();
            }
            // Blockbench 基岩旋转约定：-X、+Y、-Z，并按 X→Y→Z 施加；等价矩阵 Rz(-rz) * Ry(ry) * Rx(-rx)。
            Matrix4f rot = new Matrix4f()
                .rotateZ((float) Math.toRadians(-rz))
                .rotateY((float) Math.toRadians(ry))
                .rotateX((float) Math.toRadians(-rx));
            Vector3f normal = rot.transformDirection(new Vector3f(0, 0, 1)).normalize();

            // south(+Z) 面四角与对应 UV：纹理左上 (u0,v0) 对应 (x1,y1)，顺时针贴合外表面。
            float[][] corners = {
                {x1, y1, z1, u0, v0},
                {x1, y0, z1, u0, v1},
                {x0, y0, z1, u1, v1},
                {x0, y1, z1, u1, v0}
            };
            float[] worldPos = new float[12];
            float[] worldUv = new float[8];
            for (int i = 0; i < 4; i++) {
                float[] c = corners[i];
                Vector3f p = new Vector3f(c[0] - piv[0], c[1] - piv[1], c[2] - piv[2]);
                rot.transformPosition(p);
                p.add(piv[0], piv[1], piv[2]);
                // 归一到以方块中心(0.5,0.5,0.5)为原点的 1/16 方块空间，与标准物品模型一致。
                worldPos[i * 3] = (p.x - cx) / 16.0F + 0.5F;
                worldPos[i * 3 + 1] = (p.y - cy) / 16.0F + 0.5F;
                worldPos[i * 3 + 2] = (p.z - cz) / 16.0F + 0.5F;
                worldUv[i * 2] = c[3];
                worldUv[i * 2 + 1] = c[4];
            }
            quads.add(new Quad(worldPos, worldUv, new float[]{normal.x, normal.y, normal.z}));
        }
        return quads;
    }

    private static void applyDisplayTransform(PoseStack pose, ItemDisplayContext context) {
        switch (context) {
            case GUI -> {
                pose.mulPose(com.mojang.math.Axis.YP.rotationDegrees(-35.0F));
                pose.mulPose(com.mojang.math.Axis.XP.rotationDegrees(-18.0F));
                pose.scale(1.05F, 1.05F, 1.05F);
            }
            case FIRST_PERSON_RIGHT_HAND -> {
                pose.translate(0.0F, 0.10F, 0.0F);
                pose.mulPose(com.mojang.math.Axis.YP.rotationDegrees(-90.0F));
                pose.mulPose(com.mojang.math.Axis.ZP.rotationDegrees(25.0F));
                pose.scale(0.60F, 0.60F, 0.60F);
            }
            case FIRST_PERSON_LEFT_HAND -> {
                pose.translate(0.0F, 0.10F, 0.0F);
                pose.mulPose(com.mojang.math.Axis.YP.rotationDegrees(90.0F));
                pose.mulPose(com.mojang.math.Axis.ZP.rotationDegrees(-25.0F));
                pose.scale(0.60F, 0.60F, 0.60F);
            }
            case THIRD_PERSON_RIGHT_HAND, THIRD_PERSON_LEFT_HAND -> {
                pose.translate(0.0F, 0.19F, 0.06F);
                pose.mulPose(com.mojang.math.Axis.YP.rotationDegrees(
                    context == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND ? -60.0F : 60.0F));
                pose.scale(0.50F, 0.50F, 0.50F);
            }
            case GROUND -> {
                pose.translate(0.0F, 0.125F, 0.0F);
                pose.scale(0.50F, 0.50F, 0.50F);
            }
            case FIXED -> {
                pose.mulPose(com.mojang.math.Axis.YP.rotationDegrees(180.0F));
                pose.mulPose(com.mojang.math.Axis.XP.rotationDegrees(-15.0F));
                pose.scale(0.55F, 0.55F, 0.55F);
            }
            default -> pose.scale(0.50F, 0.50F, 0.50F);
        }
    }

    public static IClientItemExtensions extension() {
        return new IClientItemExtensions() {
            @Override
            public BlockEntityWithoutLevelRenderer getCustomRenderer() {
                if (renderer == null) {
                    Minecraft mc = Minecraft.getInstance();
                    renderer = new BlockEntityWithoutLevelRenderer(mc.getBlockEntityRenderDispatcher(), mc.getEntityModels()) {
                        @Override
                        public void renderByItem(ItemStack stack, ItemDisplayContext context, PoseStack pose,
                                                 MultiBufferSource buffers, int light, int overlay) {
                            List<Quad> current = mesh;
                            if (current == null || current.isEmpty()) return;
                            pose.pushPose();
                            try {
                                applyDisplayTransform(pose, context);
                                VertexConsumer consumer = buffers.getBuffer(RenderType.entityCutoutNoCull(TEX));
                                Matrix4f poseMatrix = pose.last().pose();
                                Matrix3f normalMatrix = pose.last().normal();
                                Vector3f tmp = new Vector3f();
                                for (Quad q : current) {
                                    tmp.set(q.normal[0], q.normal[1], q.normal[2]).mul(normalMatrix).normalize();
                                    for (int i = 0; i < 4; i++) {
                                        consumer.vertex(poseMatrix, q.pos[i * 3], q.pos[i * 3 + 1], q.pos[i * 3 + 2])
                                            .color(1.0F, 1.0F, 1.0F, 1.0F)
                                            .uv(q.uv[i * 2], q.uv[i * 2 + 1])
                                            .overlayCoords(overlay)
                                            .uv2(light)
                                            .normal(tmp.x, tmp.y, tmp.z)
                                            .endVertex();
                                    }
                                }
                            } finally {
                                pose.popPose();
                            }
                        }
                    };
                }
                return renderer;
            }
        };
    }
}
