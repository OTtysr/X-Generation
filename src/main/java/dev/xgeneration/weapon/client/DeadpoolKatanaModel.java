package dev.xgeneration.weapon.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import dev.xgeneration.weapon.DeadpoolKatana;
import dev.xgeneration.weapon.KatanaForge;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

/**
 * 死侍武士刀精确 3D 几何渲染器，忠实还原 {@code deadpool_katana.bbmodel} 的三块刀柄/护手立方体
 * 以及 8 顶点、7 面带棱刃与切先倒角的武士刀身网格。
 *
 * <p>模型坐标系（单位：格，1 格 = 16 模型像素）：
 * {@code +Y} 沿刀身指向刀尖（全长 {@code 0..25.6 px}，握把中心约 {@code 3.4 px}，总长中心 {@code 12.8 px}）；
 * {@code +X} 为锋利刀刃朝向，{@code -X} 为刀背，{@code ±Z} 为刀面两侧。</p>
 */
final class DeadpoolKatanaModel {
    static final ResourceLocation TEX = XGeneration.id("textures/item/deadpool_katana.png");
    static final float GRIP_Y = 3.4F / 16.0F;
    static final float CENTER_Y = 12.8F / 16.0F;
    private static final float PX = 1.0F / 16.0F;
    private static final float UV = 1.0F / 32.0F;

    private record Quad(
        float x0, float y0, float z0, float u0, float v0,
        float x1, float y1, float z1, float u1, float v1,
        float x2, float y2, float z2, float u2, float v2,
        float x3, float y3, float z3, float u3, float v3,
        float nx, float ny, float nz
    ) {}

    private static final Quad[] HILT = buildHilt();
    private static final Quad[] BLADE = buildBlade();

    private DeadpoolKatanaModel() {}

    static void render(PoseStack pose, MultiBufferSource buffers, int light, int overlay, ItemStack stack, boolean gui) {
        boolean hilt = stack.is(DeadpoolKatana.HILT.get());
        boolean blade = stack.is(DeadpoolKatana.BLADE.get());
        if ((hilt && gui) || blade) {
            pose.translate(0, CENTER_Y, 0);
            float scale = hilt ? 3.1F : 1.25F;
            pose.scale(scale, scale, scale);
            pose.translate(0, hilt ? -3.3F * PX : -16F * PX, 0);
        }
        if (!blade) draw(pose, buffers, light, overlay, HILT, 0xffffff);
        if (!hilt) draw(pose, buffers, light, overlay, BLADE, tint(stack));
    }

    private static int tint(ItemStack stack) {
        var item = KatanaForge.material(stack);
        if (item == Items.AIR) return 0xffffff;
        if (item == Items.IRON_INGOT) return 0xd7e5f4;
        if (item == Items.DIAMOND) return 0x52f8ec;
        if (item == Items.NETHERITE_INGOT) return 0x796b83;
        if (item == Items.GOLD_INGOT) return 0xffca43;
        if (item == Items.COPPER_INGOT) return 0xff9465;
        if (item == Items.EMERALD) return 0x41ed87;
        return dev.xgeneration.feral.FeralClient.itemPigment(item);
    }

    private static void draw(PoseStack pose, MultiBufferSource buffers, int light, int overlay, Quad[] quads, int tint) {
        int r = tint >> 16 & 255, g = tint >> 8 & 255, b = tint & 255;
        VertexConsumer vc = buffers.getBuffer(RenderType.entityCutoutNoCull(TEX));
        PoseStack.Pose last = pose.last();
        Matrix4f m4 = last.pose();
        Matrix3f m3 = last.normal();
        for (Quad q : quads) {
            vc.vertex(m4, q.x0, q.y0, q.z0).color(r, g, b, 255).uv(q.u0, q.v0)
                .overlayCoords(overlay).uv2(light).normal(m3, q.nx, q.ny, q.nz).endVertex();
            vc.vertex(m4, q.x1, q.y1, q.z1).color(r, g, b, 255).uv(q.u1, q.v1)
                .overlayCoords(overlay).uv2(light).normal(m3, q.nx, q.ny, q.nz).endVertex();
            vc.vertex(m4, q.x2, q.y2, q.z2).color(r, g, b, 255).uv(q.u2, q.v2)
                .overlayCoords(overlay).uv2(light).normal(m3, q.nx, q.ny, q.nz).endVertex();
            vc.vertex(m4, q.x3, q.y3, q.z3).color(r, g, b, 255).uv(q.u3, q.v3)
                .overlayCoords(overlay).uv2(light).normal(m3, q.nx, q.ny, q.nz).endVertex();
        }
    }

    private static Quad[] buildHilt() {
        List<Quad> out = new ArrayList<>(18);
        // 1. 刀首（Pommel）：[-0.5, 0, -0.5] -> [0.5, 0.6, 0.5]
        addBox(out, -0.5F, 0.0F, -0.5F, 0.5F, 0.6F, 0.5F,
            12, 20, 14, 22,  // north
            14, 20, 16, 22,  // east
            16, 20, 18, 22,  // south
            18, 20, 20, 22,  // west
            20, 20, 22, 22,  // up
            22, 20, 24, 22); // down

        // 2. 缠柄（Wrapped grip）：[-0.4, 0.6, -0.4] -> [0.4, 6.2, 0.4]
        addBox(out, -0.4F, 0.6F, -0.4F, 0.4F, 6.2F, 0.4F,
            0, 20, 2, 26,    // north
            2, 20, 4, 26,    // east
            4, 20, 6, 26,    // south
            6, 20, 8, 26,    // west
            8, 20, 10, 22,   // up
            10, 20, 12, 22); // down

        // 3. 护手（Guard / Tsuba）：[-1.2, 6.2, -0.6] -> [1.2, 6.6, 0.6]
        addBox(out, -1.2F, 6.2F, -0.6F, 1.2F, 6.6F, 0.6F,
            24, 20, 27, 22,  // north
            27, 20, 30, 22,  // east
            24, 22, 27, 24,  // south
            27, 22, 30, 24,  // west
            30, 20, 32, 22,  // up
            30, 22, 32, 24); // down

        return out.toArray(new Quad[0]);
    }

    private static Quad[] buildBlade() {
        List<Quad> out = new ArrayList<>(7);
        // 4. 刀身网格（Blade mesh，origin = [0, 6.4, 0]）
        float oy = 6.4F;
        float[] vO4lo = {0.45F, 0.0F + oy, 0.0F};
        float[] vAced = {-0.45F, 0.0F + oy, 0.25F};
        float[] vSUQs = {-0.45F, 0.0F + oy, -0.25F};
        float[] vARGg = {0.45F, 16.63906F + oy, 0.0F};
        float[] v5I8F = {-0.45F, 18.6F + oy, 0.25F};
        float[] vLmS7 = {-0.45F, 18.6F + oy, -0.25F};
        float[] v6RjL = {0.45F, 17.95F + oy, 0.0F};
        float[] vOfF5 = {-0.45F, 19.2F + oy, 0.0F};

        // 刀背主面（KCvtfpt0）
        addQuad(out, vAced, 10, 19, v5I8F, 10, 0, vLmS7, 12, 0, vSUQs, 12, 19);
        // 刀根底面（velajFVU，翻转缠绕使法线朝 -Y 外部）
        addTri(out, vAced, 26, 2, vSUQs, 26, 0, vO4lo, 28, 2);
        // 刀身 +Z 侧面（TFutWVEa）
        addQuad(out, vO4lo, 4, 19, vARGg, 4, 0, v5I8F, 0, 0, vAced, 0, 19);
        // 刀身 -Z 侧面（g0WSHuuo）
        addQuad(out, vSUQs, 5, 19, vLmS7, 5, 0, vARGg, 9, 0, vO4lo, 9, 19);
        // 切先刀背斜面（MvE2oHih）
        addTri(out, vLmS7, 23, 2, v5I8F, 23, 0, vOfF5, 25, 1);
        // 切先 +Z 侧面（BRHO1up4）
        addQuad(out, vOfF5, 15, 0, v5I8F, 13, 3, vARGg, 17, 3, v6RjL, 17, 0);
        // 切先 -Z 侧面（omV7On96）
        addQuad(out, v6RjL, 22, 0, vARGg, 22, 3, vLmS7, 18, 3, vOfF5, 20, 0);

        return out.toArray(new Quad[0]);
    }

    private static void addBox(List<Quad> out,
                               float x0, float y0, float z0, float x1, float y1, float z1,
                               float nu0, float nv0, float nu1, float nv1,
                               float eu0, float ev0, float eu1, float ev1,
                               float su0, float sv0, float su1, float sv1,
                               float wu0, float wv0, float wu1, float wv1,
                               float uu0, float uv0, float uu1, float uv1,
                               float du0, float dv0, float du1, float dv1) {
        // north (-Z)
        out.add(quad(x1, y1, z0, nu0, nv0, x0, y1, z0, nu1, nv0, x0, y0, z0, nu1, nv1, x1, y0, z0, nu0, nv1, 0, 0, -1));
        // east (+X)
        out.add(quad(x1, y1, z1, eu0, ev0, x1, y1, z0, eu1, ev0, x1, y0, z0, eu1, ev1, x1, y0, z1, eu0, ev1, 1, 0, 0));
        // south (+Z)
        out.add(quad(x0, y1, z1, su0, sv0, x1, y1, z1, su1, sv0, x1, y0, z1, su1, sv1, x0, y0, z1, su0, sv1, 0, 0, 1));
        // west (-X)
        out.add(quad(x0, y1, z0, wu0, wv0, x0, y1, z1, wu1, wv0, x0, y0, z1, wu1, wv1, x0, y0, z0, wu0, wv1, -1, 0, 0));
        // up (+Y)
        out.add(quad(x0, y1, z0, uu0, uv0, x0, y1, z1, uu0, uv1, x1, y1, z1, uu1, uv1, x1, y1, z0, uu1, uv0, 0, 1, 0));
        // down (-Y)
        out.add(quad(x0, y0, z1, du0, dv0, x0, y0, z0, du0, dv1, x1, y0, z0, du1, dv1, x1, y0, z1, du1, dv0, 0, -1, 0));
    }

    private static void addQuad(List<Quad> out,
                                float[] p0, float u0, float v0,
                                float[] p1, float u1, float v1,
                                float[] p2, float u2, float v2,
                                float[] p3, float u3, float v3) {
        float[] n = normal(p0, p1, p2);
        out.add(quad(p0[0], p0[1], p0[2], u0, v0,
            p1[0], p1[1], p1[2], u1, v1,
            p2[0], p2[1], p2[2], u2, v2,
            p3[0], p3[1], p3[2], u3, v3,
            n[0], n[1], n[2]));
    }

    private static void addTri(List<Quad> out,
                               float[] p0, float u0, float v0,
                               float[] p1, float u1, float v1,
                               float[] p2, float u2, float v2) {
        float[] n = normal(p0, p1, p2);
        out.add(quad(p0[0], p0[1], p0[2], u0, v0,
            p1[0], p1[1], p1[2], u1, v1,
            p2[0], p2[1], p2[2], u2, v2,
            p2[0], p2[1], p2[2], u2, v2,
            n[0], n[1], n[2]));
    }

    private static Quad quad(float x0, float y0, float z0, float u0, float v0,
                             float x1, float y1, float z1, float u1, float v1,
                             float x2, float y2, float z2, float u2, float v2,
                             float x3, float y3, float z3, float u3, float v3,
                             float nx, float ny, float nz) {
        return new Quad(
            x0 * PX, y0 * PX, z0 * PX, u0 * UV, v0 * UV,
            x1 * PX, y1 * PX, z1 * PX, u1 * UV, v1 * UV,
            x2 * PX, y2 * PX, z2 * PX, u2 * UV, v2 * UV,
            x3 * PX, y3 * PX, z3 * PX, u3 * UV, v3 * UV,
            nx, ny, nz);
    }

    private static float[] normal(float[] a, float[] b, float[] c) {
        float ex = b[0] - a[0], ey = b[1] - a[1], ez = b[2] - a[2];
        float fx = c[0] - a[0], fy = c[1] - a[1], fz = c[2] - a[2];
        float nx = ey * fz - ez * fy;
        float ny = ez * fx - ex * fz;
        float nz = ex * fy - ey * fx;
        float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        return len > 1.0E-6F ? new float[]{nx / len, ny / len, nz / len} : new float[]{0.0F, 1.0F, 0.0F};
    }
}
