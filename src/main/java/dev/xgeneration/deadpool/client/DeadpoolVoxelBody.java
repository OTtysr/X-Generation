package dev.xgeneration.deadpool.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import dev.xgeneration.deadpool.Deadpool;
import dev.xgeneration.deadpool.DeadpoolLimbDamage;
import java.io.InputStream;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

/**
 * 死侍真体素肢体损毁与再生渲染器。
 *
 * <p>受伤部位将玩家皮肤/死侍战衣切分为 1×1×1 像素粒度的真实 3D 体素外壳，内部嵌入
 * <b>像素级体素化的原版 Minecraft 骷髅</b>：
 * <ul>
 *   <li>直接读取原版 {@code minecraft:textures/entity/skeleton/skeleton.png}（64×32）的六面像素，
 *       将骷髅头、镂空肋骨胸廓、脊柱、骨盆与 2×12×2 四肢骨逐像素转成真实立体的 1×1×1 3D 体素块；</li>
 *   <li>原版骷髅头正面的黑色眼眶、鼻腔与嘴缝真实向内凹陷 1 格形成立体像素洞，胸廓透明肋间保持真实 3D 镂空；</li>
 *   <li>将原版骷髅偏灰的像素明暗重映射到游戏「骨块」的明亮象牙白色调（既保留原版骷髅的像素层次，又洁白醒目）；</li>
 *   <li>四肢断离时从末端按体素行截断（不压扁贴图），断口突出体素化骷髅断骨与骨髓断面；</li>
 *   <li>伤口下沿实时流淌血痕并悬挂下坠血珠，恢复期间在创缘生长粉红再生肉芽逐体素填回。</li>
 * </ul>
 */
public final class DeadpoolVoxelBody {
    /** 4x4 纯白贴图，用于带完整光照与法线的体素化骷髅、血肉创壁、再生肉芽与流血渲染。 */
    public static final ResourceLocation WHITE_TEXTURE =
        XGeneration.id("textures/entity/deadpool/voxel_white.png");
    private static final ResourceLocation SKELETON_TEXTURE =
        ResourceLocation.parse("minecraft:textures/entity/skeleton/skeleton.png");

    /** 骨头模型透明度（80% 不透明，使体内搏动脏器透过体素白骨若隐若现）。 */
    private static final float BONE_ALPHA = 0.80F;

    private static final byte EMPTY = 0;
    private static final byte SKIN = 1;
    private static final byte REGEN = 2;

    private static final int FACE_NORTH = 0; // -Z (正面)
    private static final int FACE_SOUTH = 1; // +Z (背面)
    private static final int FACE_WEST = 2;  // -X (角色右侧)
    private static final int FACE_EAST = 3;  // +X (角色左侧)
    private static final int FACE_UP = 4;    // -Y (顶面)
    private static final int FACE_DOWN = 5;  // +Y (底面)

    private static final int[] DX = {0, 0, -1, 1, 0, 0};
    private static final int[] DY = {0, 0, 0, 0, -1, 1};
    private static final int[] DZ = {-1, 1, 0, 0, 0, 0};

    /** 6 组面片 UV 矩形 [face][u, v, uw, vh]（64×64 像素坐标）。 */
    private record FaceRects(float[][] faces) {}

    /** 由原版 {@code skeleton.png} 像素直接体素化生成的单个骷髅部位 3D 网格（仅构建一次，零每帧分配）。 */
    private static final class SkeletonVoxelMesh {
        final int w, h, d;
        final float ox, oy, oz;
        final boolean[] solid;
        final float[] r, g, b;

        SkeletonVoxelMesh(int w, int h, int d, float ox, float oy, float oz) {
            this.w = w;
            this.h = h;
            this.d = d;
            this.ox = ox;
            this.oy = oy;
            this.oz = oz;
            int n = w * h * d;
            this.solid = new boolean[n];
            this.r = new float[n];
            this.g = new float[n];
            this.b = new float[n];
        }

        int idx(int x, int y, int z) {
            return (y * d + z) * w + x;
        }

        boolean isSolid(int x, int y, int z, int maxRows) {
            return x >= 0 && x < w && y >= 0 && y < Math.min(h, maxRows) && z >= 0 && z < d && solid[idx(x, y, z)];
        }

        void set(int x, int y, int z, float cr, float cg, float cb) {
            int i = idx(x, y, z);
            solid[i] = true;
            r[i] = cr;
            g[i] = cg;
            b[i] = cb;
        }
    }

    /** 按 Limb 顺序缓存已体素化的原版骷髅 6 个部位网格；资源重载时自动重建。 */
    private static volatile SkeletonVoxelMesh[] skeletonMeshes;

    /** 资源重载时清空已缓存的体素化骷髅网格，确保切换资源包后同步更新。 */
    public static void invalidateSkeleton() {
        skeletonMeshes = null;
    }

    private static SkeletonVoxelMesh[] getSkeletonMeshes() {
        SkeletonVoxelMesh[] cached = skeletonMeshes;
        if (cached != null) return cached;
        SkeletonVoxelMesh[] built = buildSkeletonMeshes();
        skeletonMeshes = built;
        return built;
    }

    private static SkeletonVoxelMesh[] buildSkeletonMeshes() {
        NativeImage img = loadSkeletonImage();
        try {
            SkeletonVoxelMesh head = voxelizePart(img, 0, 0, 8, 8, 8, -4.0F, -8.0F, -4.0F, true, false);
            SkeletonVoxelMesh torso = voxelizePart(img, 16, 16, 8, 12, 4, -4.0F, 0.0F, -2.0F, false, false);
            SkeletonVoxelMesh leftArm = voxelizePart(img, 40, 16, 2, 12, 2, -1.0F, -2.0F, -1.0F, false, true);
            SkeletonVoxelMesh rightArm = voxelizePart(img, 40, 16, 2, 12, 2, -1.0F, -2.0F, -1.0F, false, false);
            SkeletonVoxelMesh leftLeg = voxelizePart(img, 0, 16, 2, 12, 2, -1.0F, 0.0F, -1.0F, false, true);
            SkeletonVoxelMesh rightLeg = voxelizePart(img, 0, 16, 2, 12, 2, -1.0F, 0.0F, -1.0F, false, false);
            return new SkeletonVoxelMesh[]{head, torso, leftArm, rightArm, leftLeg, rightLeg};
        } finally {
            if (img != null) img.close();
        }
    }

    private static NativeImage loadSkeletonImage() {
        try {
            var opt = Minecraft.getInstance().getResourceManager().getResource(SKELETON_TEXTURE);
            if (opt.isPresent()) {
                try (InputStream in = opt.get().open()) {
                    return NativeImage.read(in);
                }
            }
        } catch (Exception ignored) {
            // 极端情况下退回内置原版骷髅兜底体素，不崩溃。
        }
        return null;
    }

    /**
     * 把 64×32 原版 {@code skeleton.png} 中指定盒体的 6 个外表面逐像素转成真实 1×1×1 3D 体素块，
     * 并将灰度像素明暗重映射到游戏「骨块」的明亮象牙白。
     */
    private static SkeletonVoxelMesh voxelizePart(NativeImage img, int u0, int v0, int w, int h, int d,
                                                  float ox, float oy, float oz, boolean isHead, boolean mirrorX) {
        SkeletonVoxelMesh m = new SkeletonVoxelMesh(w, h, d, ox, oy, oz);
        if (img == null) {
            fillFallbackSkeleton(m, isHead);
            return m;
        }
        int texW = img.getWidth();
        int texH = img.getHeight();
        float sx = texW / 64.0F;
        float sy = texH / 32.0F;

        // 对 6 个表面分别采样，将不透明像素写入对应 (x,y,z) 体素格。
        // 头部正面的黑色眼眶/嘴缝/鼻洞会真实向内挖空 1 格，并在 z=1 背后填上暗色眼窝底板。
        for (int f = 0; f < 6; f++) {
            switch (f) {
                case FACE_NORTH -> { // z = 0，区域 [u0 + d .. u0 + d + w, v0 + d .. v0 + d + h]
                    for (int y = 0; y < h; y++) {
                        for (int x = 0; x < w; x++) {
                            int ux = mirrorX ? (w - 1 - x) : x;
                            sampleAndPlace(m, img, (int) ((u0 + d + ux) * sx), (int) ((v0 + d + y) * sy),
                                x, y, 0, isHead && true);
                        }
                    }
                }
                case FACE_SOUTH -> { // z = d - 1，区域 [u0 + 2d + w .. u0 + 2d + 2w, v0 + d .. v0 + d + h]
                    for (int y = 0; y < h; y++) {
                        for (int x = 0; x < w; x++) {
                            int ux = mirrorX ? x : (w - 1 - x);
                            sampleAndPlace(m, img, (int) ((u0 + 2 * d + w + ux) * sx), (int) ((v0 + d + y) * sy),
                                x, y, d - 1, false);
                        }
                    }
                }
                case FACE_WEST -> { // x = 0，区域 [u0 .. u0 + d, v0 + d .. v0 + d + h]
                    int baseU = mirrorX ? (u0 + d + w) : u0;
                    for (int y = 0; y < h; y++) {
                        for (int z = 0; z < d; z++) {
                            int uz = mirrorX ? z : (d - 1 - z);
                            sampleAndPlace(m, img, (int) ((baseU + uz) * sx), (int) ((v0 + d + y) * sy),
                                0, y, z, false);
                        }
                    }
                }
                case FACE_EAST -> { // x = w - 1，区域 [u0 + d + w .. u0 + 2d + w, v0 + d .. v0 + d + h]
                    int baseU = mirrorX ? u0 : (u0 + d + w);
                    for (int y = 0; y < h; y++) {
                        for (int z = 0; z < d; z++) {
                            int uz = mirrorX ? (d - 1 - z) : z;
                            sampleAndPlace(m, img, (int) ((baseU + uz) * sx), (int) ((v0 + d + y) * sy),
                                w - 1, y, z, false);
                        }
                    }
                }
                case FACE_UP -> { // y = 0，区域 [u0 + d .. u0 + d + w, v0 .. v0 + d]
                    for (int z = 0; z < d; z++) {
                        for (int x = 0; x < w; x++) {
                            int ux = mirrorX ? (w - 1 - x) : x;
                            int vz = d - 1 - z;
                            sampleAndPlace(m, img, (int) ((u0 + d + ux) * sx), (int) ((v0 + vz) * sy),
                                x, 0, z, false);
                        }
                    }
                }
                case FACE_DOWN -> { // y = h - 1，区域 [u0 + d + w .. u0 + d + 2w, v0 .. v0 + d]
                    for (int z = 0; z < d; z++) {
                        for (int x = 0; x < w; x++) {
                            int ux = mirrorX ? (w - 1 - x) : x;
                            sampleAndPlace(m, img, (int) ((u0 + d + w + ux) * sx), (int) ((v0 + z) * sy),
                                x, h - 1, z, false);
                        }
                    }
                }
            }
        }

        // 头部正面眼眶/鼻洞/嘴缝凹陷后，在 z=1 背后补齐深色颅内底壁，斜看眼洞也不会透出空隙。
        if (isHead && d >= 2) {
            for (int y = 1; y < h - 1; y++) {
                for (int x = 1; x < w - 1; x++) {
                    if (!m.solid[m.idx(x, y, 0)] && !m.solid[m.idx(x, y, 1)]) {
                        m.set(x, y, 1, 0.14F, 0.12F, 0.13F);
                    }
                }
            }
        }
        return m;
    }

    private static void sampleAndPlace(SkeletonVoxelMesh m, NativeImage img, int px, int py,
                                       int x, int y, int z, boolean headFront) {
        if (px < 0 || py < 0 || px >= img.getWidth() || py >= img.getHeight()) return;
        int abgr = img.getPixelRGBA(px, py);
        int alpha = (abgr >>> 24) & 0xFF;
        if (alpha < 128) return;
        int red = abgr & 0xFF;
        int green = (abgr >>> 8) & 0xFF;
        int blue = (abgr >>> 16) & 0xFF;
        float lum = (0.299F * red + 0.587F * green + 0.114F * blue) / 255.0F;

        // 骷髅头正面的深色眼睛/嘴缝（lum < 0.36）与鼻孔（x=3..4, y=5）真实挖空 z=0 并在 z=1 凹入深色，
        // 完整还原我的世界原版骷髅五官并赋予真实 3D 体素立体凹陷感。
        if (headFront) {
            boolean nose = (x == 3 || x == 4) && y == 5 && lum < 0.58F;
            if (lum < 0.36F || nose) {
                if (z + 1 < m.d) {
                    float dShade = nose ? 0.34F : 0.14F;
                    m.set(x, y, z + 1, dShade, dShade * 0.94F, dShade * 0.90F);
                }
                return;
            }
        }

        // 将原版偏灰的骷髅骨色重映射到游戏「骨块」的洁白象牙色调，同时保留原版逐像素深浅层次。
        float t = Mth.clamp((lum - 0.44F) / 0.40F, 0.0F, 1.0F);
        float cr = Mth.lerp(t, 0.86F, 0.98F);
        float cg = Mth.lerp(t, 0.84F, 0.97F);
        float cb = Mth.lerp(t, 0.77F, 0.91F);
        int i = m.idx(x, y, z);
        if (!m.solid[i] || cr > m.r[i]) {
            m.set(x, y, z, cr, cg, cb);
        }
    }

    private static void fillFallbackSkeleton(SkeletonVoxelMesh m, boolean isHead) {
        for (int y = 0; y < m.h; y++) {
            for (int z = 0; z < m.d; z++) {
                for (int x = 0; x < m.w; x++) {
                    boolean shell = x == 0 || x == m.w - 1 || y == 0 || y == m.h - 1 || z == 0 || z == m.d - 1;
                    if (!shell) continue;
                    if (isHead && z == 0 && ((y == 4 && (x == 1 || x == 2 || x == 5 || x == 6)) || (y == 6 && x >= 1 && x <= 6))) {
                        if (z + 1 < m.d) m.set(x, y, z + 1, 0.14F, 0.13F, 0.13F);
                        continue;
                    }
                    m.set(x, y, z, 0.93F, 0.91F, 0.85F);
                }
            }
        }
    }

    /** 肢体体素网格定义（本地像素坐标原点 + 尺寸 + 预计算蚀刻阈值 + 内部骨腔掩码）。 */
    private static final class LimbGrid {
        final Deadpool.Limb limb;
        final boolean slim;
        final int w, h, d;
        final float ox, oy, oz;
        final float[] carve;
        final boolean[] hollow;
        final FaceRects skinUv;
        final FaceRects suitUv;
        final FaceRects armor64Uv;

        LimbGrid(Deadpool.Limb limb, boolean slim, int w, int h, int d,
                 float ox, float oy, float oz, FaceRects skinUv, FaceRects suitUv, FaceRects armor64Uv) {
            this.limb = limb;
            this.slim = slim;
            this.w = w;
            this.h = h;
            this.d = d;
            this.ox = ox;
            this.oy = oy;
            this.oz = oz;
            this.skinUv = skinUv;
            this.suitUv = suitUv;
            this.armor64Uv = armor64Uv;
            int n = w * h * d;
            this.carve = new float[n];
            this.hollow = new boolean[n];
            buildShellAndCarve();
        }

        int idx(int x, int y, int z) {
            return (y * d + z) * w + x;
        }

        boolean inBounds(int x, int y, int z) {
            return x >= 0 && x < w && y >= 0 && y < h && z >= 0 && z < d;
        }

        private void buildShellAndCarve() {
            for (int y = 0; y < h; y++) {
                for (int z = 0; z < d; z++) {
                    for (int x = 0; x < w; x++) {
                        int i = idx(x, y, z);
                        boolean interior = x > 0 && x < w - 1 && y > 0 && y < h - 1 && z > 0 && z < d - 1;
                        hollow[i] = interior;
                        carve[i] = interior ? 0.0F : computeCarve(x, y, z);
                    }
                }
            }
        }

        private float computeCarve(int x, int y, int z) {
            float j = (hash(limb.ordinal(), x, y, z) - 0.5F) * 0.12F;
            if (limb == Deadpool.Limb.HEAD) {
                // 创口 1：左前脸颊/眼眶（贴表面中心，首击即开始缺块露骷髅眼）
                float c1 = ellipse(x, y, z, 5.5F, 4.5F, 0.5F, 3.0F, 3.0F, 2.8F);
                // 创口 2：右额头/颞部
                float c2 = ellipse(x, y, z, 1.5F, 1.5F, 0.5F, 2.8F, 2.6F, 2.8F);
                // 创口 3：后脑（贴背面 z=7.5，第三人称背视角也能较早看到缺块与白骨）
                float c3 = ellipse(x, y, z, 5.0F, 3.0F, 7.5F, 3.0F, 2.9F, 2.6F);
                float dMin = Math.min(c1, Math.min(c2 + 0.16F, c3 + 0.12F));
                return Mth.clamp(0.11F + dMin * 0.48F + j, 0.11F, 1.25F);
            }
            if (limb == Deadpool.Limb.TORSO) {
                // 创口 1：前胸偏右大缺口（贴 z=0.5，首击即挖开露原版体素骷髅肋骨）
                float c1 = ellipse(x, y, z, 2.5F, 4.5F, 0.5F, 3.2F, 3.6F, 2.2F);
                // 创口 2：左腹侧缺块，露出下排肋骨与骨盆
                float c2 = ellipse(x, y, z, 6.5F, 7.5F, 0.5F, 2.7F, 3.0F, 2.2F);
                // 创口 3：上背创口（贴背面 z=3.5，第三人称背面首击不久即可直见白色脊柱与肋骨）
                float c3 = ellipse(x, y, z, 3.8F, 4.5F, 3.5F, 3.2F, 3.8F, 2.2F);
                float dMin = Math.min(c1, Math.min(c2 + 0.14F, c3 + 0.08F));
                return Mth.clamp(0.11F + dMin * 0.46F + j, 0.11F, 1.25F);
            }
            boolean rightSide = limb == Deadpool.Limb.RIGHT_ARM || limb == Deadpool.Limb.RIGHT_LEG;
            float outerX = rightSide ? 0.5F : (w - 0.5F);
            float c1 = ellipse(x, y, z, outerX, 7.5F, 0.5F, 2.4F, 3.1F, 2.3F);
            float c2 = ellipse(x, y, z, w - outerX, 3.8F, 3.5F, 2.3F, 2.8F, 2.3F);
            float dMin = Math.min(c1, c2 + 0.12F);
            return Mth.clamp(0.11F + dMin * 0.46F + j, 0.11F, 1.20F);
        }
    }

    private static final LimbGrid[] CLASSIC_GRIDS = buildGrids(false);
    private static final LimbGrid[] SLIM_GRIDS = buildGrids(true);

    /** 渲染线程复用的体素缓冲与再生芽进度缓冲（零每帧分配）。 */
    private static final int MAX_CELLS = 8 * 12 * 8;
    private static final byte[] CELL_BUF = new byte[MAX_CELLS];
    private static final float[] BUD_BUF = new float[MAX_CELLS];

    private DeadpoolVoxelBody() {}

    /** 该视觉损伤下是否应切换为真体素损毁渲染（完好肢体继续走原版单方块，零开销）。 */
    public static boolean isVoxelDamaged(float visualDamage) {
        return visualDamage >= DeadpoolLimbDamage.TORN * 0.85F;
    }

    /** 供战衣附件检测：在当前损伤值下该体素坐标是否已被挖空/截断。 */
    public static boolean isVoxelMissing(Deadpool.Limb limb, boolean slim, int ix, int iy, int iz, float damage) {
        if (!isVoxelDamaged(damage)) return false;
        LimbGrid g = gridFor(limb, slim);
        int x = Mth.clamp(ix, 0, g.w - 1);
        int y = Mth.clamp(iy, 0, g.h - 1);
        int z = Mth.clamp(iz, 0, g.d - 1);
        if (DeadpoolLimbDamage.isExtremity(limb) && damage >= DeadpoolLimbDamage.SEVERED) {
            float cut = severedCutRow(limb, x, z, damage);
            if (y >= cut) return true;
        }
        return damage >= g.carve[g.idx(x, y, z)];
    }

    /**
     * 在第三人称或第一人称世界空间绘制单个损毁体素肢体（外层原皮/战衣体素 + 体素化原版骨白骷髅 + 血肉/流血/再生肉芽）。
     */
    public static void renderWorldLimb(PoseStack pose, MultiBufferSource buffers, net.minecraft.client.player.AbstractClientPlayer player, ModelPart part,
                                       Deadpool.Limb limb, boolean slim, ResourceLocation skinOrSuit,
                                       boolean useSuitUv, boolean wearingBoots,
                                       float damage, boolean healing, boolean fastHealing,
                                       float timeSec, int light, int hurtOverlay) {
        renderWorldLimb(pose, buffers, player, part, limb, slim, skinOrSuit, useSuitUv, null,
            wearingBoots, damage, healing, fastHealing, timeSec, light, hurtOverlay);
    }

    /**
     * 在第三人称或第一人称世界空间绘制单个损毁体素肢体（外层原皮/战衣体素 + 可选 64×64 战衣战损外壳 + 体素化骨骸 + 血肉/流血/再生肉芽）。
     */
    public static void renderWorldLimb(PoseStack pose, MultiBufferSource buffers, net.minecraft.client.player.AbstractClientPlayer player, ModelPart part,
                                       Deadpool.Limb limb, boolean slim, ResourceLocation skinOrSuit,
                                       boolean useSuitUv, ResourceLocation armor64Overlay, boolean wearingBoots,
                                       float damage, boolean healing, boolean fastHealing,
                                       float timeSec, int light, int hurtOverlay) {
        if (!isVoxelDamaged(damage) || part == null) return;
        LimbGrid g = gridFor(limb, useSuitUv ? false : slim);
        fillCells(g, damage, healing, fastHealing);

        pose.pushPose();
        part.translateAndRotate(pose);

        // Pass 1：完好外表面体素（使用玩家真实皮肤或 MCU 战衣贴图的逐像素 UV）。
        pose.pushPose();
        if (useSuitUv) {
            applySuitFit(pose, limb);
        }
        VertexConsumer texOut = buffers.getBuffer(RenderType.entityCutoutNoCull(skinOrSuit));
        emitTexturedExterior(pose, texOut, g, useSuitUv ? g.suitUv : g.skinUv, light, hurtOverlay,
            1.0F, 1.0F, 1.0F, 1.0F);
        pose.popPose();

        // 可选外层 64×64 战衣（如金刚狼五套战衣）：同步按体素缺口挖空，透明区自然透出底层皮肤与血肉。
        if (armor64Overlay != null) {
            pose.pushPose();
            applySuitFit(pose, limb);
            VertexConsumer armorOut = buffers.getBuffer(RenderType.entityCutoutNoCull(armor64Overlay));
            emitTexturedExterior(pose, armorOut, g, g.armor64Uv, light, hurtOverlay,
                1.0F, 1.0F, 1.0F, 1.0F);
            pose.popPose();
        }

        // Pass 2：内脏（心脏/肺/肠/脑）+ 撕裂血肉创壁 + 再生粉红肉芽 + 涌流鲜血与下坠血珠（不透明先写深度）。
        VertexConsumer solidOut = buffers.getBuffer(RenderType.entityCutoutNoCull(WHITE_TEXTURE));
        emitInternalOrgans(pose, solidOut, g, timeSec, light, hurtOverlay);

        pose.pushPose();
        if (useSuitUv) {
            applySuitFit(pose, limb);
        }
        emitFleshAndBlood(pose, solidOut, g, damage, fastHealing, timeSec, light, hurtOverlay, true);
        pose.popPose();

        // Pass 3：半透明（80%）体素化原版骨白骷髅模型（在不透明皮肤与脏器之后混合绘制，确保深度遮挡准确且可微透内部脏器）。
        VertexConsumer boneOut = buffers.getBuffer(RenderType.entityTranslucent(WHITE_TEXTURE));
        emitVoxelizedSkeleton(pose, boneOut, g, damage, healing, light, hurtOverlay, 1.0F, 1.0F, 1.0F, BONE_ALPHA, false, player);

        pose.popPose();

        // Pass 3：若穿戴 MCU 战衣，在未被挖空/截断的锚点上保留眼罩、腰带、肩甲、腿包与靴子等 3D 立体配件。
        if (useSuitUv) {
            List<DeadpoolSuitClient.SuitAccessory> accessories =
                DeadpoolSuitClient.accessoriesFor(limb, wearingBoots);
            if (!accessories.isEmpty()) {
                VertexConsumer suitAcc = buffers.getBuffer(RenderType.entityCutoutNoCull(skinOrSuit));
                pose.pushPose();
                part.translateAndRotate(pose);
                for (DeadpoolSuitClient.SuitAccessory acc : accessories) {
                    if (!isVoxelMissing(limb, false, acc.ix(), acc.iy(), acc.iz(), damage)) {
                        acc.part().render(pose, suitAcc, light, hurtOverlay, 1.0F, 1.0F, 1.0F, 1.0F);
                    }
                }
                pose.popPose();
            }
        }
    }

    /** 在纸娃娃 HUD 中绘制真体素损毁肢体的描边剪影（严格贴合缺块边缘与体素化原版骷髅断骨）。 */
    public static void renderDollSilhouette(PoseStack pose, VertexConsumer outlineOut, ModelPart part,
                                            Deadpool.Limb limb, boolean slim, float damage, boolean healing,
                                            boolean fastHealing, float r, float gCol, float b) {
        LimbGrid g = gridFor(limb, slim);
        fillCells(g, damage, healing, fastHealing);
        pose.pushPose();
        part.translateAndRotate(pose);
        emitSilhouette(pose, outlineOut, g, damage, healing, r, gCol, b);
        pose.popPose();
    }

    /** 在纸娃娃 HUD 中绘制真体素损毁肢体的外层皮肤。 */
    public static void renderDollSkin(PoseStack pose, VertexConsumer skinOut, ModelPart part,
                                      Deadpool.Limb limb, boolean slim, float damage, boolean healing,
                                      boolean fastHealing, float tintR, float tintG, float tintB) {
        LimbGrid g = gridFor(limb, slim);
        fillCells(g, damage, healing, fastHealing);
        pose.pushPose();
        part.translateAndRotate(pose);
        emitTexturedExterior(pose, skinOut, g, g.skinUv, 0xF000F0, OverlayTexture.NO_OVERLAY,
            tintR, tintG, tintB, 1.0F);
        pose.popPose();
    }

    /** 在纸娃娃 HUD 中绘制体素化原版骨白骷髅、内脏、血肉创壁与再生肉芽。 */
    public static void renderDollAnatomy(PoseStack pose, VertexConsumer solidOut, net.minecraft.client.player.AbstractClientPlayer player, ModelPart part,
                                         Deadpool.Limb limb, boolean slim, float damage, boolean healing,
                                         boolean fastHealing, float timeSec) {
        LimbGrid g = gridFor(limb, slim);
        fillCells(g, damage, healing, fastHealing);
        pose.pushPose();
        part.translateAndRotate(pose);
        emitInternalOrgans(pose, solidOut, g, timeSec, 0xF000F0, OverlayTexture.NO_OVERLAY);
        emitFleshAndBlood(pose, solidOut, g, damage, fastHealing, timeSec,
            0xF000F0, OverlayTexture.NO_OVERLAY, false);
        emitVoxelizedSkeleton(pose, solidOut, g, damage, healing, 0xF000F0, OverlayTexture.NO_OVERLAY,
            1.0F, 1.0F, 1.0F, BONE_ALPHA, false, player);
        pose.popPose();
    }

    /**
     * 渲染由原版 {@code skeleton.png} 逐像素体素化生成的 3D 骨块白骷髅模型：
     * 严格缩放嵌入对应肢体内部，保留原版骷髅头/肋骨/脊柱/盆骨/细骨四肢的每一个像素立体块。
     */
    private static void emitVoxelizedSkeleton(PoseStack pose, VertexConsumer out, LimbGrid g,
                                              float damage, boolean healing, int light, int overlay,
                                              float rMul, float gMul, float bMul, float alpha, boolean flatColor, net.minecraft.client.player.AbstractClientPlayer player) {
        boolean feral = player != null && dev.xgeneration.feral.FeralImplants.hasPower(player);
        if (feral) {
            int color = dev.xgeneration.feral.FeralClient.pigment(player);
            rMul = (color >> 16 & 255) / 255f;
            gMul = (color >> 8 & 255) / 255f;
            bMul = (color & 255) / 255f;
            alpha = 1f;
        }
        SkeletonVoxelMesh mesh = getSkeletonMeshes()[g.limb.ordinal()];
        boolean extremity = DeadpoolLimbDamage.isExtremity(g.limb);
        boolean severed = !feral && extremity && damage >= DeadpoolLimbDamage.SEVERED;
        int maxRows = mesh.h;
        if (severed) {
            float sev = Mth.clamp((damage - DeadpoolLimbDamage.SEVERED) / (1.0F - DeadpoolLimbDamage.SEVERED), 0.0F, 1.0F);
            float avgCut = Mth.lerp(sev, 10.6F, 4.3F);
            float boneExtend = (1.55F + 0.95F * sev) + (healing ? 0.65F : 0.0F);
            maxRows = Mth.clamp(Math.round(avgCut + boneExtend), 3, mesh.h);
        }

        pose.pushPose();
        switch (g.limb) {
            case HEAD -> {
                // 原版 8×8×8 体素化骷髅头以头中心 (0,-4,0) 缩至 0.78×，收在外皮内 0.88px。
                pose.translate(0.0F, -4.0F * (1.0F - 0.78F) / 16.0F, 0.0F);
                pose.scale(0.78F, 0.78F, 0.78F);
            }
            case TORSO -> {
                // 原版 8×12×4 体素化骷髅胸廓/肋骨/脊柱以胸中心 (0,6,0) 缩至 (0.84,0.90,0.72)。
                pose.translate(0.0F, 6.0F * (1.0F - 0.90F) / 16.0F, 0.0F);
                pose.scale(0.84F, 0.90F, 0.72F);
            }
            case RIGHT_ARM, LEFT_ARM -> {
                float cx = g.ox + g.w * 0.5F;
                if (feral) {
                    dev.xgeneration.feral.FeralClient.drawForearmClaws(pose, out, player,
                        g.limb == Deadpool.Limb.RIGHT_ARM, g.slim, cx, light);
                }
                float sxz = g.slim ? 0.72F : 0.86F;
                pose.translate(cx / 16.0F, 4.0F * (1.0F - 0.94F) / 16.0F, 0.0F);
                pose.scale(sxz, 0.94F, sxz);
            }
            case RIGHT_LEG, LEFT_LEG -> {
                pose.translate(0.0F, 6.0F * (1.0F - 0.94F) / 16.0F, 0.0F);
                pose.scale(0.86F, 0.94F, 0.86F);
            }
        }

        Matrix4f mat = pose.last().pose();
        Matrix3f norm = pose.last().normal();
        int rows = Math.min(mesh.h, maxRows);
        boolean crackSkull = g.limb == Deadpool.Limb.HEAD && damage >= 0.65F && !flatColor;
        for (int y = 0; y < rows; y++) {
            for (int z = 0; z < mesh.d; z++) {
                for (int x = 0; x < mesh.w; x++) {
                    int idx = mesh.idx(x, y, z);
                    if (!mesh.solid[idx]) continue;
                    // 头部重伤（>= 65%）时在左上颅顶裂开一道缺口，露出颅腔内搏动的暗粉红脑组织。
                    if (crackSkull && y <= 2 && x >= 5 && z >= 1 && z <= 4) continue;
                    float x0 = (mesh.ox + x) / 16.0F, x1 = (mesh.ox + x + 1) / 16.0F;
                    float y0 = (mesh.oy + y) / 16.0F, y1 = (mesh.oy + y + 1) / 16.0F;
                    float z0 = (mesh.oz + z) / 16.0F, z1 = (mesh.oz + z + 1) / 16.0F;
                    float br = flatColor ? rMul : mesh.r[idx] * rMul;
                    float bg = flatColor ? gMul : mesh.g[idx] * gMul;
                    float bb = flatColor ? bMul : mesh.b[idx] * bMul;
                    for (int f = 0; f < 6; f++) {
                        int nx = x + DX[f], ny = y + DY[f], nz = z + DZ[f];
                        boolean neighborCracked = crackSkull && ny <= 2 && nx >= 5 && nz >= 1 && nz <= 4;
                        if (!neighborCracked && mesh.isSolid(nx, ny, nz, rows)) continue;
                        float s = flatColor ? 1.0F : boneFaceShade(f);
                        emitSolidFace(mat, norm, out, f, x0, y0, z0, x1, y1, z1,
                            br * s, bg * s, bb * s, alpha, light, overlay);
                    }
                }
            }
        }

        // 断肢时在体素骷髅断骨最底端突出 1 块参差骨刺（仍是体素块风格）。
        if (severed && rows < mesh.h) {
            float sx0 = (mesh.ox + 1.0F) / 16.0F, sx1 = (mesh.ox + 1.85F) / 16.0F;
            float sy0 = (mesh.oy + rows) / 16.0F, sy1 = (mesh.oy + rows + 0.65F) / 16.0F;
            float sz0 = (mesh.oz + 0.15F) / 16.0F, sz1 = (mesh.oz + 1.0F) / 16.0F;
            float sr = flatColor ? rMul : 0.96F * rMul;
            float sg = flatColor ? gMul : 0.94F * gMul;
            float sb = flatColor ? bMul : 0.88F * bMul;
            emitBox(mat, norm, out, sx0, sy0, sz0, sx1, sy1, sz1, sr, sg, sb, alpha, light, overlay);
        }

        pose.popPose();
    }

    /**
     * 在洁白体素骷髅内部嵌入真实体素内脏（保持白骨表面干净锐利，仅填充骷髅腔体内部）：
     * <ul>
     *   <li>躯干肋骨内：实时搏动的鲜红体素心脏、左右暗紫红肺叶、深褐红肝脏与盘绕鲜红肠段；</li>
     *   <li>头部颅骨内：被炸开颅顶或后脑时露出的湿润暗粉红体素脑叶。</li>
     * </ul>
     */
    private static void emitInternalOrgans(PoseStack pose, VertexConsumer out, LimbGrid g,
                                           float timeSec, int light, int overlay) {
        if (g.limb != Deadpool.Limb.TORSO && g.limb != Deadpool.Limb.HEAD) return;
        Matrix4f mat = pose.last().pose();
        Matrix3f norm = pose.last().normal();

        if (g.limb == Deadpool.Limb.HEAD) {
            // 藏在体素化骷髅颅腔内部（严格收在 0.78× 骷髅壳内，绝不穿出完好骷髅面庞，只在颅顶/侧后破开时隐约可见）。
            float pulse = 0.04F * Mth.sin(timeSec * 5.0F);
            emitBox(mat, norm, out, -2.05F / 16.0F, -6.15F / 16.0F, -1.65F / 16.0F,
                -0.15F / 16.0F, -4.35F / 16.0F, 2.05F / 16.0F,
                0.76F + pulse, 0.25F, 0.32F, 1.0F, light, overlay);
            emitBox(mat, norm, out, 0.15F / 16.0F, -6.15F / 16.0F, -1.65F / 16.0F,
                2.05F / 16.0F, -4.35F / 16.0F, 2.05F / 16.0F,
                0.70F + pulse, 0.22F, 0.29F, 1.0F, light, overlay);
            return;
        }

        // 躯干胸腹腔脏器（严格收在体素化肋骨与脊柱内侧，透过镂空肋骨缝与空腹腰部清晰可见！）
        float beat = Math.max(0.0F, Mth.sin(timeSec * 7.5F));
        float heartGrow = beat * beat * 0.16F;
        // 1. 胸腔偏左实时跳动的鲜红心脏
        emitBox(mat, norm, out,
            (-0.15F - heartGrow) / 16.0F, (2.35F - heartGrow) / 16.0F, (-0.78F - heartGrow * 0.5F) / 16.0F,
            (1.45F + heartGrow) / 16.0F, (4.35F + heartGrow) / 16.0F, (0.58F + heartGrow * 0.5F) / 16.0F,
            0.84F + beat * 0.12F, 0.05F, 0.08F, 1.0F, light, overlay);
        // 2. 左右暗红肺叶（贴在肋骨内侧，留出正中跳动心脏）
        emitBox(mat, norm, out, -2.55F / 16.0F, 1.85F / 16.0F, -0.68F / 16.0F,
            -0.45F / 16.0F, 5.20F / 16.0F, 0.55F / 16.0F,
            0.46F, 0.07F, 0.11F, 1.0F, light, overlay);
        emitBox(mat, norm, out, 1.05F / 16.0F, 1.95F / 16.0F, -0.64F / 16.0F,
            2.55F / 16.0F, 5.00F / 16.0F, 0.55F / 16.0F,
            0.44F, 0.07F, 0.11F, 1.0F, light, overlay);
        // 3. 右上腹深暗红肝脏与胃囊
        emitBox(mat, norm, out, -2.45F / 16.0F, 5.35F / 16.0F, -0.74F / 16.0F,
            0.35F / 16.0F, 7.10F / 16.0F, 0.58F / 16.0F,
            0.38F, 0.03F, 0.05F, 1.0F, light, overlay);
        emitBox(mat, norm, out, 0.25F / 16.0F, 5.55F / 16.0F, -0.68F / 16.0F,
            2.35F / 16.0F, 7.15F / 16.0F, 0.52F / 16.0F,
            0.60F, 0.11F, 0.15F, 1.0F, light, overlay);
        // 4. 下腹盘绕肠段（直接填满原版骷髅腰部镂空处，破腹后血淋淋盘肠外露！）
        float squish = 0.08F * Mth.sin(timeSec * 3.8F);
        emitBox(mat, norm, out, -2.25F / 16.0F, 7.20F / 16.0F, (-0.75F - squish) / 16.0F,
            2.25F / 16.0F, 8.20F / 16.0F, 0.52F / 16.0F,
            0.66F, 0.16F, 0.20F, 1.0F, light, overlay);
        emitBox(mat, norm, out, -2.10F / 16.0F, 8.25F / 16.0F, (-0.78F + squish) / 16.0F,
            2.10F / 16.0F, 9.25F / 16.0F, 0.55F / 16.0F,
            0.55F, 0.09F, 0.13F, 1.0F, light, overlay);
        emitBox(mat, norm, out, -1.85F / 16.0F, 9.25F / 16.0F, -0.68F / 16.0F,
            1.85F / 16.0F, 10.20F / 16.0F, 0.48F / 16.0F,
            0.64F, 0.14F, 0.18F, 1.0F, light, overlay);
    }

    private static float boneFaceShade(int face) {
        return switch (face) {
            case FACE_UP -> 1.0F;
            case FACE_NORTH, FACE_SOUTH -> 0.95F;
            case FACE_WEST, FACE_EAST -> 0.88F;
            case FACE_DOWN -> 0.78F;
            default -> 1.0F;
        };
    }

    private static void applySuitFit(PoseStack pose, Deadpool.Limb limb) {
        switch (limb) {
            case HEAD -> {
                pose.translate(0.0F, -4.0F * (1.0F - 1.02F) / 16.0F, 0.0F);
                pose.scale(1.035F, 1.02F, 1.035F);
            }
            case TORSO -> {
                pose.translate(0.0F, 6.0F * (1.0F - 1.015F) / 16.0F, 0.0F);
                pose.scale(1.027F, 1.015F, 1.04F);
            }
            case RIGHT_ARM -> {
                pose.translate(-1.0F * (1.0F - 1.043F) / 16.0F, 4.0F * (1.0F - 1.015F) / 16.0F, 0.0F);
                pose.scale(1.043F, 1.015F, 1.043F);
            }
            case LEFT_ARM -> {
                pose.translate(1.0F * (1.0F - 1.043F) / 16.0F, 4.0F * (1.0F - 1.015F) / 16.0F, 0.0F);
                pose.scale(1.043F, 1.015F, 1.043F);
            }
            case RIGHT_LEG, LEFT_LEG -> {
                pose.translate(0.0F, 6.0F * (1.0F - 1.015F) / 16.0F, 0.0F);
                pose.scale(1.045F, 1.015F, 1.045F);
            }
        }
    }

    private static float severedCutRow(Deadpool.Limb limb, int x, int z, float damage) {
        float sev = Mth.clamp((damage - DeadpoolLimbDamage.SEVERED) / (1.0F - DeadpoolLimbDamage.SEVERED), 0.0F, 1.0F);
        float baseRow = Mth.lerp(sev, 10.6F, 4.3F);
        float jag = (hash(limb.ordinal() + 17, x, 3, z) - 0.5F) * 1.3F;
        return Math.max(3.2F, baseRow + jag);
    }

    private static void fillCells(LimbGrid g, float damage, boolean healing, boolean fastHealing) {
        boolean extremity = DeadpoolLimbDamage.isExtremity(g.limb);
        boolean severed = extremity && damage >= DeadpoolLimbDamage.SEVERED;
        float budBand = healing ? (fastHealing ? 0.16F : 0.11F) : 0.0F;

        for (int y = 0; y < g.h; y++) {
            for (int z = 0; z < g.d; z++) {
                for (int x = 0; x < g.w; x++) {
                    int i = g.idx(x, y, z);
                    if (g.hollow[i]) {
                        CELL_BUF[i] = EMPTY;
                        continue;
                    }
                    if (severed) {
                        float cut = severedCutRow(g.limb, x, z, damage);
                        if (y >= cut) {
                            if (healing && y < cut + (fastHealing ? 1.25F : 0.85F)) {
                                float grow = 1.0F - (y - cut) / (fastHealing ? 1.25F : 0.85F);
                                CELL_BUF[i] = REGEN;
                                BUD_BUF[i] = Mth.clamp(0.32F + 0.68F * grow, 0.30F, 0.96F);
                            } else {
                                CELL_BUF[i] = EMPTY;
                            }
                            continue;
                        }
                    }
                    float thresh = g.carve[i];
                    if (damage >= thresh) {
                        CELL_BUF[i] = EMPTY;
                    } else if (budBand > 0.0F && damage >= thresh - budBand) {
                        float grow = 1.0F - (damage - (thresh - budBand)) / budBand;
                        if (grow < 0.86F) {
                            CELL_BUF[i] = REGEN;
                            BUD_BUF[i] = Mth.clamp(0.35F + 0.65F * (grow / 0.86F), 0.35F, 0.98F);
                        } else {
                            CELL_BUF[i] = SKIN;
                        }
                    } else {
                        CELL_BUF[i] = SKIN;
                    }
                }
            }
        }
    }

    private static boolean isSolidSkin(LimbGrid g, int x, int y, int z) {
        return g.inBounds(x, y, z) && CELL_BUF[g.idx(x, y, z)] == SKIN;
    }

    private static boolean isExteriorFace(LimbGrid g, int x, int y, int z, int face) {
        return switch (face) {
            case FACE_NORTH -> z == 0;
            case FACE_SOUTH -> z == g.d - 1;
            case FACE_WEST -> x == 0;
            case FACE_EAST -> x == g.w - 1;
            case FACE_UP -> y == 0;
            case FACE_DOWN -> y == g.h - 1;
            default -> false;
        };
    }

    private static void emitTexturedExterior(PoseStack pose, VertexConsumer out, LimbGrid g, FaceRects rects,
                                             int light, int overlay, float r, float gCol, float b, float a) {
        Matrix4f mat = pose.last().pose();
        Matrix3f norm = pose.last().normal();
        for (int y = 0; y < g.h; y++) {
            for (int z = 0; z < g.d; z++) {
                for (int x = 0; x < g.w; x++) {
                    if (CELL_BUF[g.idx(x, y, z)] != SKIN) continue;
                    boolean rim = hasSurfaceEmptyNeighbor(g, x, y, z);
                    // 创口周边表皮被鲜血浸透发暗发红，增强血肉撕裂对比。
                    float cr = rim ? r * 0.88F : r;
                    float cg = rim ? gCol * 0.34F : gCol;
                    float cb = rim ? b * 0.34F : b;
                    float x0 = (g.ox + x) / 16.0F, x1 = (g.ox + x + 1) / 16.0F;
                    float y0 = (g.oy + y) / 16.0F, y1 = (g.oy + y + 1) / 16.0F;
                    float z0 = (g.oz + z) / 16.0F, z1 = (g.oz + z + 1) / 16.0F;
                    for (int f = 0; f < 6; f++) {
                        if (!isExteriorFace(g, x, y, z, f)) continue;
                        emitTexturedFace(mat, norm, out, g, rects.faces[f], f, x, y, z,
                            x0, y0, z0, x1, y1, z1, cr, cg, cb, a, light, overlay);
                    }
                }
            }
        }
    }

    private static void emitFleshAndBlood(PoseStack pose, VertexConsumer out, LimbGrid g,
                                          float damage, boolean fastHealing, float timeSec,
                                          int light, int overlay, boolean withBloodFx) {
        Matrix4f mat = pose.last().pose();
        Matrix3f norm = pose.last().normal();

        for (int y = 0; y < g.h; y++) {
            for (int z = 0; z < g.d; z++) {
                for (int x = 0; x < g.w; x++) {
                    int idx = g.idx(x, y, z);
                    byte cell = CELL_BUF[idx];
                    if (cell == EMPTY) continue;
                    float x0 = (g.ox + x) / 16.0F, x1 = (g.ox + x + 1) / 16.0F;
                    float y0 = (g.oy + y) / 16.0F, y1 = (g.oy + y + 1) / 16.0F;
                    float z0 = (g.oz + z) / 16.0F, z1 = (g.oz + z + 1) / 16.0F;
                    float v = hash(g.limb.ordinal() + 3, x, y, z);

                    if (cell == REGEN) {
                        float s = BUD_BUF[idx];
                        float pad = (1.0F - s) * 0.5F / 16.0F;
                        float pulse = (fastHealing ? 0.08F : 0.035F) * Mth.sin(timeSec * (fastHealing ? 10.0F : 3.5F) + x + y);
                        float cr = Mth.clamp(0.86F + pulse + v * 0.08F, 0.0F, 1.0F);
                        float cg = Mth.clamp(0.26F + s * 0.18F + pulse, 0.0F, 1.0F);
                        float cb = Mth.clamp(0.30F + s * 0.16F + pulse, 0.0F, 1.0F);
                        emitBox(mat, norm, out, x0 + pad, y0 + pad, z0 + pad,
                            x1 - pad, y1 - pad, z1 - pad, cr, cg, cb, 1.0F, light, overlay);
                        continue;
                    }

                    for (int f = 0; f < 6; f++) {
                        if (isExteriorFace(g, x, y, z, f)) continue;
                        int nx = x + DX[f], ny = y + DY[f], nz = z + DZ[f];
                        if (isSolidSkin(g, nx, ny, nz)) continue;
                        float shade = faceShade(f);
                        boolean freshCut = g.inBounds(nx, ny, nz) && !g.hollow[g.idx(nx, ny, nz)];
                        float baseR = freshCut ? 0.84F : 0.44F;
                        float cr = (baseR + v * 0.14F) * shade;
                        float cg = (0.025F + v * 0.04F) * shade;
                        float cb = (0.035F + v * 0.04F) * shade;
                        emitSolidFace(mat, norm, out, f, x0, y0, z0, x1, y1, z1, cr, cg, cb, 1.0F, light, overlay);
                    }
                }
            }
        }

        if (withBloodFx) {
            emitBloodStreamsAndDrips(mat, norm, out, g, damage, timeSec, light, overlay);
        }
    }

    private static void emitBloodStreamsAndDrips(Matrix4f mat, Matrix3f norm, VertexConsumer out,
                                                 LimbGrid g, float damage, float timeSec,
                                                 int light, int overlay) {
        final float eps = 0.055F / 16.0F;
        int maxStreams = 42;
        int dripsEmitted = 0;

        for (int z = 0; z < g.d; z++) {
            for (int x = 0; x < g.w; x++) {
                for (int y = 0; y < g.h; y++) {
                    int idx = g.idx(x, y, z);
                    if (g.hollow[idx] || CELL_BUF[idx] != EMPTY) continue;

                    int by = y + 1;
                    if (by < g.h && CELL_BUF[g.idx(x, by, z)] == SKIN && maxStreams > 0) {
                        float hVal = hash(g.limb.ordinal() + 41, x, y, z);
                        if (hVal > 0.16F) {
                            float flowCycle = (timeSec * (0.55F + hVal * 0.45F) + hVal * 3.1F) % 1.0F;
                            float streamLenPx = (1.8F + 4.4F * damage) * (0.60F + 0.40F * flowCycle);
                            int maxBelow = Math.min(g.h, by + (int) Math.ceil(streamLenPx));
                            float actualBot = by;
                            for (int sy = by; sy < maxBelow; sy++) {
                                if (CELL_BUF[g.idx(x, sy, z)] != SKIN) break;
                                actualBot = Math.min(sy + 1.0F, by + streamLenPx);
                            }
                            if (actualBot > by + 0.12F) {
                                float y0 = (g.oy + by) / 16.0F;
                                float y1 = (g.oy + actualBot) / 16.0F;
                                float inset = 0.08F;
                                float cr = hVal > 0.55F ? 0.80F : 0.54F;
                                if (z == 0) {
                                    emitSolidFace(mat, norm, out, FACE_NORTH,
                                        (g.ox + x + inset) / 16.0F, y0, (g.oz - 0.06F) / 16.0F,
                                        (g.ox + x + 1.0F - inset) / 16.0F, y1, (g.oz - 0.06F) / 16.0F,
                                        cr, 0.018F, 0.025F, 1.0F, light, overlay);
                                    maxStreams--;
                                } else if (z == g.d - 1) {
                                    emitSolidFace(mat, norm, out, FACE_SOUTH,
                                        (g.ox + x + inset) / 16.0F, y0, (g.oz + g.d + 0.06F) / 16.0F,
                                        (g.ox + x + 1.0F - inset) / 16.0F, y1, (g.oz + g.d + 0.06F) / 16.0F,
                                        cr * 0.94F, 0.018F, 0.025F, 1.0F, light, overlay);
                                    maxStreams--;
                                } else if (x == 0) {
                                    emitSolidFace(mat, norm, out, FACE_WEST,
                                        (g.ox - 0.06F) / 16.0F, y0, (g.oz + z + inset) / 16.0F,
                                        (g.ox - 0.06F) / 16.0F, y1, (g.oz + z + 1.0F - inset) / 16.0F,
                                        cr * 0.96F, 0.018F, 0.025F, 1.0F, light, overlay);
                                    maxStreams--;
                                } else if (x == g.w - 1) {
                                    emitSolidFace(mat, norm, out, FACE_EAST,
                                        (g.ox + g.w + 0.06F) / 16.0F, y0, (g.oz + z + inset) / 16.0F,
                                        (g.ox + g.w + 0.06F) / 16.0F, y1, (g.oz + z + 1.0F - inset) / 16.0F,
                                        cr * 0.96F, 0.018F, 0.025F, 1.0F, light, overlay);
                                    maxStreams--;
                                }
                            }
                        }
                    }

                    int uy = y - 1;
                    if (dripsEmitted < 12 && uy >= 0 && CELL_BUF[g.idx(x, uy, z)] == SKIN) {
                        float dh = hash(g.limb.ordinal() + 73, x, y, z);
                        if (dh > 0.48F) {
                            float phase = (timeSec * (1.35F + dh * 0.65F) + dh * 7.0F) % 1.0F;
                            float dropOffset = phase < 0.40F ? 0.0F : ((phase - 0.40F) / 0.60F);
                            dropOffset = dropOffset * dropOffset * 2.8F;
                            float radius = phase < 0.40F ? Mth.lerp(phase / 0.40F, 0.20F, 0.34F) : 0.28F;
                            float len = phase < 0.40F ? 0.45F + 0.55F * (phase / 0.40F) : 0.95F;
                            float px = g.ox + x + 0.5F;
                            float py = g.oy + y + dropOffset;
                            float pz = g.oz + z + 0.5F;
                            emitBox(mat, norm, out,
                                (px - radius) / 16.0F - eps, py / 16.0F, (pz - radius) / 16.0F - eps,
                                (px + radius) / 16.0F + eps, (py + len) / 16.0F, (pz + radius) / 16.0F + eps,
                                0.84F, 0.018F, 0.026F, 1.0F, light, overlay);
                            dripsEmitted++;
                        }
                    }
                }
            }
        }
    }

    private static void emitSilhouette(PoseStack pose, VertexConsumer out, LimbGrid g,
                                       float damage, boolean healing, float r, float gCol, float b) {
        emitVoxelizedSkeleton(pose, out, g, damage, healing, 0xF000F0, OverlayTexture.NO_OVERLAY, r, gCol, b, 1.0F, true, null);
        Matrix4f mat = pose.last().pose();
        Matrix3f norm = pose.last().normal();
        for (int y = 0; y < g.h; y++) {
            for (int z = 0; z < g.d; z++) {
                for (int x = 0; x < g.w; x++) {
                    if (CELL_BUF[g.idx(x, y, z)] == EMPTY) continue;
                    float x0 = (g.ox + x) / 16.0F, x1 = (g.ox + x + 1) / 16.0F;
                    float y0 = (g.oy + y) / 16.0F, y1 = (g.oy + y + 1) / 16.0F;
                    float z0 = (g.oz + z) / 16.0F, z1 = (g.oz + z + 1) / 16.0F;
                    for (int f = 0; f < 6; f++) {
                        if (isSolidSkin(g, x + DX[f], y + DY[f], z + DZ[f])) continue;
                        emitSolidFace(mat, norm, out, f, x0, y0, z0, x1, y1, z1, r, gCol, b, 1.0F,
                            0xF000F0, OverlayTexture.NO_OVERLAY);
                    }
                }
            }
        }
    }

    private static boolean hasSurfaceEmptyNeighbor(LimbGrid g, int x, int y, int z) {
        for (int f = 0; f < 6; f++) {
            int nx = x + DX[f], ny = y + DY[f], nz = z + DZ[f];
            if (g.inBounds(nx, ny, nz) && !g.hollow[g.idx(nx, ny, nz)] && CELL_BUF[g.idx(nx, ny, nz)] == EMPTY) {
                return true;
            }
        }
        return false;
    }

    private static float faceShade(int face) {
        return switch (face) {
            case FACE_UP -> 1.0F;
            case FACE_NORTH, FACE_SOUTH -> 0.90F;
            case FACE_WEST, FACE_EAST -> 0.80F;
            case FACE_DOWN -> 0.66F;
            default -> 1.0F;
        };
    }

    private static void emitBox(Matrix4f mat, Matrix3f norm, VertexConsumer out,
                                float x0, float y0, float z0, float x1, float y1, float z1,
                                float r, float g, float b, float a, int light, int overlay) {
        for (int f = 0; f < 6; f++) {
            float s = faceShade(f);
            emitSolidFace(mat, norm, out, f, x0, y0, z0, x1, y1, z1, r * s, g * s, b * s, a, light, overlay);
        }
    }

    private static void emitTexturedFace(Matrix4f mat, Matrix3f norm, VertexConsumer out, LimbGrid g,
                                         float[] rect, int face, int ix, int iy, int iz,
                                         float x0, float y0, float z0, float x1, float y1, float z1,
                                         float r, float gCol, float b, float a, int light, int overlay) {
        float uBase = rect[0], vBase = rect[1], uSpan = rect[2], vSpan = rect[3];
        float u0, u1, v0, v1;
        switch (face) {
            case FACE_NORTH -> {
                u0 = (uBase + uSpan * ix / g.w) / 64.0F;
                u1 = (uBase + uSpan * (ix + 1) / g.w) / 64.0F;
                v0 = (vBase + vSpan * iy / g.h) / 64.0F;
                v1 = (vBase + vSpan * (iy + 1) / g.h) / 64.0F;
                quad(mat, norm, out,
                    x0, y0, z0, u0, v0,
                    x1, y0, z0, u1, v0,
                    x1, y1, z0, u1, v1,
                    x0, y1, z0, u0, v1,
                    0, 0, -1, r, gCol, b, a, light, overlay);
            }
            case FACE_SOUTH -> {
                u0 = (uBase + uSpan * (g.w - ix - 1) / g.w) / 64.0F;
                u1 = (uBase + uSpan * (g.w - ix) / g.w) / 64.0F;
                v0 = (vBase + vSpan * iy / g.h) / 64.0F;
                v1 = (vBase + vSpan * (iy + 1) / g.h) / 64.0F;
                quad(mat, norm, out,
                    x1, y0, z1, u0, v0,
                    x0, y0, z1, u1, v0,
                    x0, y1, z1, u1, v1,
                    x1, y1, z1, u0, v1,
                    0, 0, 1, r, gCol, b, a, light, overlay);
            }
            case FACE_WEST -> {
                u0 = (uBase + uSpan * (g.d - iz - 1) / g.d) / 64.0F;
                u1 = (uBase + uSpan * (g.d - iz) / g.d) / 64.0F;
                v0 = (vBase + vSpan * iy / g.h) / 64.0F;
                v1 = (vBase + vSpan * (iy + 1) / g.h) / 64.0F;
                quad(mat, norm, out,
                    x0, y0, z1, u0, v0,
                    x0, y0, z0, u1, v0,
                    x0, y1, z0, u1, v1,
                    x0, y1, z1, u0, v1,
                    -1, 0, 0, r, gCol, b, a, light, overlay);
            }
            case FACE_EAST -> {
                u0 = (uBase + uSpan * iz / g.d) / 64.0F;
                u1 = (uBase + uSpan * (iz + 1) / g.d) / 64.0F;
                v0 = (vBase + vSpan * iy / g.h) / 64.0F;
                v1 = (vBase + vSpan * (iy + 1) / g.h) / 64.0F;
                quad(mat, norm, out,
                    x1, y0, z0, u0, v0,
                    x1, y0, z1, u1, v0,
                    x1, y1, z1, u1, v1,
                    x1, y1, z0, u0, v1,
                    1, 0, 0, r, gCol, b, a, light, overlay);
            }
            case FACE_UP -> {
                u0 = (uBase + uSpan * ix / g.w) / 64.0F;
                u1 = (uBase + uSpan * (ix + 1) / g.w) / 64.0F;
                v0 = (vBase + vSpan * (g.d - iz - 1) / g.d) / 64.0F;
                v1 = (vBase + vSpan * (g.d - iz) / g.d) / 64.0F;
                quad(mat, norm, out,
                    x0, y0, z1, u0, v0,
                    x1, y0, z1, u1, v0,
                    x1, y0, z0, u1, v1,
                    x0, y0, z0, u0, v1,
                    0, -1, 0, r, gCol, b, a, light, overlay);
            }
            case FACE_DOWN -> {
                u0 = (uBase + uSpan * ix / g.w) / 64.0F;
                u1 = (uBase + uSpan * (ix + 1) / g.w) / 64.0F;
                v0 = (vBase + vSpan * iz / g.d) / 64.0F;
                v1 = (vBase + vSpan * (iz + 1) / g.d) / 64.0F;
                quad(mat, norm, out,
                    x0, y1, z0, u0, v0,
                    x1, y1, z0, u1, v0,
                    x1, y1, z1, u1, v1,
                    x0, y1, z1, u0, v1,
                    0, 1, 0, r, gCol, b, a, light, overlay);
            }
        }
    }

    private static void emitSolidFace(Matrix4f mat, Matrix3f norm, VertexConsumer out, int face,
                                      float x0, float y0, float z0, float x1, float y1, float z1,
                                      float r, float g, float b, float a, int light, int overlay) {
        switch (face) {
            case FACE_NORTH -> quad(mat, norm, out, x0, y0, z0, 0.25F, 0.25F, x1, y0, z0, 0.75F, 0.25F,
                x1, y1, z0, 0.75F, 0.75F, x0, y1, z0, 0.25F, 0.75F, 0, 0, -1, r, g, b, a, light, overlay);
            case FACE_SOUTH -> quad(mat, norm, out, x1, y0, z1, 0.25F, 0.25F, x0, y0, z1, 0.75F, 0.25F,
                x0, y1, z1, 0.75F, 0.75F, x1, y1, z1, 0.25F, 0.75F, 0, 0, 1, r, g, b, a, light, overlay);
            case FACE_WEST -> quad(mat, norm, out, x0, y0, z1, 0.25F, 0.25F, x0, y0, z0, 0.75F, 0.25F,
                x0, y1, z0, 0.75F, 0.75F, x0, y1, z1, 0.25F, 0.75F, -1, 0, 0, r, g, b, a, light, overlay);
            case FACE_EAST -> quad(mat, norm, out, x1, y0, z0, 0.25F, 0.25F, x1, y0, z1, 0.75F, 0.25F,
                x1, y1, z1, 0.75F, 0.75F, x1, y1, z0, 0.25F, 0.75F, 1, 0, 0, r, g, b, a, light, overlay);
            case FACE_UP -> quad(mat, norm, out, x0, y0, z1, 0.25F, 0.25F, x1, y0, z1, 0.75F, 0.25F,
                x1, y0, z0, 0.75F, 0.75F, x0, y0, z0, 0.25F, 0.75F, 0, -1, 0, r, g, b, a, light, overlay);
            case FACE_DOWN -> quad(mat, norm, out, x0, y1, z0, 0.25F, 0.25F, x1, y1, z0, 0.75F, 0.25F,
                x1, y1, z1, 0.75F, 0.75F, x0, y1, z1, 0.25F, 0.75F, 0, 1, 0, r, g, b, a, light, overlay);
        }
    }

    private static void quad(Matrix4f mat, Matrix3f norm, VertexConsumer out,
                             float x0, float y0, float z0, float u0, float v0,
                             float x1, float y1, float z1, float u1, float v1,
                             float x2, float y2, float z2, float u2, float v2,
                             float x3, float y3, float z3, float u3, float v3,
                             float nx, float ny, float nz,
                             float r, float g, float b, float a, int light, int overlay) {
        out.vertex(mat, x0, y0, z0).color(r, g, b, a).uv(u0, v0).overlayCoords(overlay).uv2(light).normal(norm, nx, ny, nz).endVertex();
        out.vertex(mat, x1, y1, z1).color(r, g, b, a).uv(u1, v1).overlayCoords(overlay).uv2(light).normal(norm, nx, ny, nz).endVertex();
        out.vertex(mat, x2, y2, z2).color(r, g, b, a).uv(u2, v2).overlayCoords(overlay).uv2(light).normal(norm, nx, ny, nz).endVertex();
        out.vertex(mat, x3, y3, z3).color(r, g, b, a).uv(u3, v3).overlayCoords(overlay).uv2(light).normal(norm, nx, ny, nz).endVertex();
    }

    private static LimbGrid gridFor(Deadpool.Limb limb, boolean slim) {
        return (slim ? SLIM_GRIDS : CLASSIC_GRIDS)[limb.ordinal()];
    }

    private static LimbGrid[] buildGrids(boolean slim) {
        int armW = slim ? 3 : 4;
        float rArmOx = slim ? -2.0F : -3.0F;
        FaceRects headBox = boxUv(0, 0, 8, 8, 8);
        FaceRects torsoBox = boxUv(16, 16, 8, 12, 4);
        FaceRects armorArmBox = boxUv(slim ? 32 : 40, slim ? 48 : 16, armW, 12, 4);
        FaceRects armorLegBox = boxUv(0, 16, 4, 12, 4);
        return new LimbGrid[]{
            new LimbGrid(Deadpool.Limb.HEAD, false, 8, 8, 8, -4.0F, -8.0F, -4.0F,
                headBox,
                suitUv(new float[]{16, 0, 8, 8}, new float[]{0, 12, 8, 8},
                    new float[]{8, 12, 8, 8}, new float[]{8, 12, 8, 8},
                    new float[]{16, 8, 8, 8}, new float[]{16, 16, 8, 8}),
                headBox),
            new LimbGrid(Deadpool.Limb.TORSO, false, 8, 12, 4, -4.0F, 0.0F, -2.0F,
                torsoBox,
                suitUv(new float[]{8, 0, 8, 12}, new float[]{0, 0, 8, 12},
                    new float[]{0, 20, 4, 12}, new float[]{0, 20, 4, 12},
                    new float[]{32, 5, 8, 4}, new float[]{32, 9, 8, 4}),
                torsoBox),
            new LimbGrid(Deadpool.Limb.LEFT_ARM, slim, armW, 12, 4, -1.0F, -2.0F, -2.0F,
                boxUv(32, 48, armW, 12, 4),
                suitUv(new float[]{28, 0, 4, 12}, new float[]{20, 24, 4, 12},
                    new float[]{24, 24, 4, 12}, new float[]{24, 24, 4, 12},
                    new float[]{32, 17, 4, 4}, new float[]{32, 17, 4, 4}),
                armorArmBox),
            new LimbGrid(Deadpool.Limb.RIGHT_ARM, slim, armW, 12, 4, rArmOx, -2.0F, -2.0F,
                boxUv(40, 16, armW, 12, 4),
                suitUv(new float[]{12, 20, 4, 12}, new float[]{4, 20, 4, 12},
                    new float[]{8, 20, 4, 12}, new float[]{8, 20, 4, 12},
                    new float[]{32, 17, 4, 4}, new float[]{32, 17, 4, 4}),
                armorArmBox),
            new LimbGrid(Deadpool.Limb.LEFT_LEG, false, 4, 12, 4, -2.0F, 0.0F, -2.0F,
                boxUv(16, 48, 4, 12, 4),
                suitUv(new float[]{0, 32, 4, 12}, new float[]{28, 12, 4, 12},
                    new float[]{28, 24, 4, 12}, new float[]{28, 24, 4, 12},
                    new float[]{32, 33, 4, 4}, new float[]{32, 17, 4, 4}),
                armorLegBox),
            new LimbGrid(Deadpool.Limb.RIGHT_LEG, false, 4, 12, 4, -2.0F, 0.0F, -2.0F,
                armorLegBox,
                suitUv(new float[]{16, 24, 4, 12}, new float[]{24, 0, 4, 12},
                    new float[]{24, 12, 4, 12}, new float[]{24, 12, 4, 12},
                    new float[]{32, 33, 4, 4}, new float[]{32, 17, 4, 4}),
                armorLegBox)
        };
    }

    private static FaceRects boxUv(int u, int v, int w, int h, int d) {
        return new FaceRects(new float[][]{
            {u + d, v + d, w, h},
            {u + d + w + d, v + d, w, h},
            {u, v + d, d, h},
            {u + d + w, v + d, d, h},
            {u + d, v, w, d},
            {u + d + w, v, w, d}
        });
    }

    private static FaceRects suitUv(float[] north, float[] south, float[] west, float[] east, float[] up, float[] down) {
        return new FaceRects(new float[][]{north, south, west, east, up, down});
    }

    private static float ellipse(int x, int y, int z, float cx, float cy, float cz, float rx, float ry, float rz) {
        float dx = (x + 0.5F - cx) / rx;
        float dy = (y + 0.5F - cy) / ry;
        float dz = (z + 0.5F - cz) / rz;
        return Mth.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static float hash(int salt, int x, int y, int z) {
        int h = salt * 374761393 + x * 668265263 + y * 2147483647 + z * 1274126177;
        h = (h ^ (h >>> 13)) * 1274126177;
        return ((h ^ (h >>> 16)) & 0x7FFF) / 32767.0F;
    }
}
