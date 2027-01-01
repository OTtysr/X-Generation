package dev.xgeneration.deadpool;

/**
 * 死侍背部六槽位武器架的纯几何与布局定义（不依赖客户端类，可离线自检）。
 *
 * <p>槽位 0、1 复用战衣原本交叉背负的两把武士刀（默认刀为空时显示），
 * 槽位 2、3 位于左右后腰，槽位 4、5 位于左右大腿外侧。
 * 坐标均使用玩家模型像素空间：原点在颈部/肩部，y 向下为正，z 向背后为正。</p>
 */
public final class DeadpoolRackLayout {
    /** 背部武器槽位总数。 */
    public static final int SLOT_COUNT = 6;
    /** 默认双刀槽位序号。 */
    public static final int KATANA_RIGHT = 0;
    public static final int KATANA_LEFT = 1;
    /** 槽位父骨骼类型：躯干、右腿、左腿。 */
    public static final int PARENT_BODY = 0;
    public static final int PARENT_RIGHT_LEG = 1;
    public static final int PARENT_LEFT_LEG = 2;

    /** 槽位翻译键后缀，顺序与槽位序号一致。 */
    private static final String[] KEYS = {
        "back_right", "back_left", "hip_right", "hip_left", "thigh_right", "thigh_left"
    };
    /** 各槽位在父骨骼上的挂点（模型像素，相对父骨骼轴心）。 */
    private static final float[][] ANCHORS = {
        {-1.9F, 4.6F, 2.9F},
        {1.9F, 4.6F, 2.55F},
        {-3.65F, 9.3F, 2.1F},
        {3.65F, 9.3F, 2.1F},
        {-2.55F, 2.6F, 0.05F},
        {2.55F, 2.6F, 0.05F},
    };
    private static final int[] PARENTS = {
        PARENT_BODY, PARENT_BODY, PARENT_BODY, PARENT_BODY, PARENT_RIGHT_LEG, PARENT_LEFT_LEG
    };
    /** 物品挂点朝向（欧拉角，度）：先 Z 倾角，再 Y 贴合身体侧面。 */
    private static final float[][] ITEM_ROTATION = {
        {0.0F, 0.0F, 40.0F},
        {0.0F, 0.0F, -40.0F},
        {0.0F, 0.0F, 22.0F},
        {0.0F, 0.0F, -22.0F},
        {0.0F, -90.0F, 0.0F},
        {0.0F, 90.0F, 0.0F},
    };
    /** 物品渲染缩放（1.0 约等于 16 模型像素）。 */
    private static final float[] ITEM_SCALE = {0.86F, 0.86F, 0.74F, 0.74F, 0.70F, 0.70F};
    /** 悬停命中线段沿物品长轴延伸的模型像素长度。 */
    private static final float[] HIT_LENGTH = {14.0F, 14.0F, 11.0F, 11.0F, 12.0F, 12.0F};

    private DeadpoolRackLayout() {}

    /** 槽位名称后缀（用于 {@code hud.xgeneration.deadpool.rack.slot.<key>}）。 */
    public static String slotKey(int slot) {
        return KEYS[check(slot)];
    }

    /** 槽位名称翻译键。 */
    public static String slotTranslationKey(int slot) {
        return "hud.xgeneration.deadpool.rack.slot." + slotKey(slot);
    }

    /** 槽位为空时默认不显示背后武士刀（所有槽位默认为空挂点）。 */
    public static boolean defaultKatana(int slot) {
        return false;
    }

    /** 槽位默认武士刀的骨骼名。 */
    public static String defaultKatanaBone(int slot) {
        return slot == KATANA_RIGHT ? "katana_right" : "katana_left";
    }

    /** 槽位挂点（模型像素，相对父骨骼轴心），返回副本。 */
    public static float[] anchorPx(int slot) {
        return ANCHORS[check(slot)].clone();
    }

    /** 槽位挂点所属父骨骼。 */
    public static int parentPart(int slot) {
        return PARENTS[check(slot)];
    }

    /** 槽位物品渲染欧拉角（x, y, z，度）。 */
    public static float[] itemRotation(int slot) {
        return ITEM_ROTATION[check(slot)].clone();
    }

    /** 槽位物品渲染缩放。 */
    public static float itemScale(int slot) {
        return ITEM_SCALE[check(slot)];
    }

    /**
     * 槽位挂点转换到玩家模型全局像素空间（原点在肩/颈部，已叠加右/左腿父骨骼轴心偏移），
     * 供 3D 界面悬停高亮与鼠标拾取投影使用。
     */
    public static float[] modelAnchorPx(int slot) {
        int i = check(slot);
        float[] a = ANCHORS[i].clone();
        if (PARENTS[i] == PARENT_RIGHT_LEG) {
            a[0] -= 1.9F;
            a[1] += 12.0F;
        } else if (PARENTS[i] == PARENT_LEFT_LEG) {
            a[0] += 1.9F;
            a[1] += 12.0F;
        }
        return a;
    }

    /** 悬停高亮与拾取线段终点（玩家模型全局像素空间）：腿槽沿大腿向下延伸，背部/腰部沿物品长轴延伸。 */
    public static float[] modelHitTipPx(int slot) {
        int i = check(slot);
        float[] a = modelAnchorPx(i);
        if (PARENTS[i] == PARENT_RIGHT_LEG || PARENTS[i] == PARENT_LEFT_LEG) {
            return new float[]{a[0], a[1] + 6.0F, a[2]};
        }
        double rz = Math.toRadians(ITEM_ROTATION[i][2]);
        float len = HIT_LENGTH[i];
        return new float[]{
            a[0] + (float) (Math.sin(rz) * len),
            a[1] - (float) (Math.cos(rz) * len),
            a[2]
        };
    }

    /** 悬停命中线段终点：从挂点沿物品长轴方向延伸（模型像素，相对父骨骼轴心）。 */
    public static float[] hitTipPx(int slot) {
        int i = check(slot);
        double rz = Math.toRadians(ITEM_ROTATION[i][2]);
        float len = HIT_LENGTH[i];
        return new float[]{
            ANCHORS[i][0] + (float) (Math.sin(rz) * len),
            ANCHORS[i][1] - (float) (Math.cos(rz) * len),
            ANCHORS[i][2]
        };
    }

    /**
     * 按玩家实体渲染的真实变换链，把模型像素点投影为 GUI 坐标。
     *
     * <p>对应变换：外层 {@code T(center) * S(scale) * Rz(180) * Rx(pitch) * Ry(bodyYaw + dragYaw) * T(0,-0.9375,0)}，
     * 内层 {@code Ry(180 - bodyYaw) * S(-0.9375,-0.9375,0.9375) * T(0,-1.501,0)}，
     * 与 {@code LivingEntityRenderer.render} + 玩家模型 0.9375 缩放一致。</p>
     *
     * @return 屏幕上的 [x, y]（GUI 坐标）
     */
    public static float[] project(float[] pointPx, float scale, float centerX, float centerY,
                                  float dragYaw, float pitch, float bodyYaw) {
        double x = pointPx[0] / 16.0D;
        double y = pointPx[1] / 16.0D;
        double z = pointPx[2] / 16.0D;
        y -= 1.501D;
        x = -x * 0.9375D;
        y = -y * 0.9375D;
        z = z * 0.9375D;
        double angle = Math.toRadians(180.0D - bodyYaw);
        double rx = x * Math.cos(angle) + z * Math.sin(angle);
        double rz = -x * Math.sin(angle) + z * Math.cos(angle);
        x = rx;
        z = rz;
        y -= 0.9375D;
        angle = Math.toRadians(bodyYaw + dragYaw);
        rx = x * Math.cos(angle) + z * Math.sin(angle);
        rz = -x * Math.sin(angle) + z * Math.cos(angle);
        x = rx;
        z = rz;
        double p = Math.toRadians(pitch);
        double ry = y * Math.cos(p) - z * Math.sin(p);
        double pz = y * Math.sin(p) + z * Math.cos(p);
        y = ry;
        z = pz;
        x = -x;
        y = -y;
        return new float[]{(float) (x * scale + centerX), (float) (y * scale + centerY)};
    }

    /**
     * 根据 GUI 鼠标坐标与当前 3D 装备界面视角，选出最近的可悬停挂点。
     *
     * @param mouseX         鼠标 GUI 横坐标
     * @param mouseY         鼠标 GUI 纵坐标
     * @param centerX        角色渲染中心横坐标
     * @param centerY        角色渲染中心纵坐标（躯干中线）
     * @param scale          GUI 每模型方块对应像素
     * @param dragYaw        拖动后的水平观察角（度，180 为背视图）
     * @param pitch          俯仰角（度）
     * @param bodyYaw        角色身体朝向（度，界面中固定为 0）
     * @param heldMask       位掩码：第 i 位为 1 表示该槽位存有真实物品
     * @param includeDefaults 是否把空槽默认武士刀也视为可悬停挂件
     * @return 命中的槽位序号；未命中返回 {@code -1}
     */
    public static int pickSlot(double mouseX, double mouseY, float centerX, float centerY,
                               float scale, float dragYaw, float pitch, float bodyYaw,
                               int heldMask, boolean includeDefaults) {
        if (scale <= 0.0F) return -1;
        float facing = backFacing(dragYaw, pitch, bodyYaw);
        double threshold = Math.max(6.5D, scale * 0.075D);
        int best = -1;
        double bestScore = Double.MAX_VALUE;
        int bestDefault = -1;
        double bestDefaultScore = Double.MAX_VALUE;
        for (int slot = 0; slot < SLOT_COUNT; slot++) {
            boolean occupied = (heldMask & (1 << slot)) != 0;
            if (!occupied && !(includeDefaults && defaultKatana(slot))) continue;
            if (!backVisible(slot, facing)) continue;
            float[] a = project(modelAnchorPx(slot), scale, centerX, centerY, dragYaw, pitch, bodyYaw);
            float[] b = project(modelHitTipPx(slot), scale, centerX, centerY, dragYaw, pitch, bodyYaw);
            double distance = distanceToSegment(mouseX, mouseY, a[0], a[1], b[0], b[1]);
            if (distance > threshold) continue;
            double score = distance + 0.02D * Math.hypot(mouseX - a[0], mouseY - a[1]);
            if (occupied) {
                if (score < bestScore) {
                    bestScore = score;
                    best = slot;
                }
            } else if (score < bestDefaultScore) {
                bestDefaultScore = score;
                bestDefault = slot;
            }
        }
        // 真实收纳的物品优先于空槽默认武士刀，避免后腰等挂点与默认刀在屏幕上重叠时无法选中。
        return best >= 0 ? best : bestDefault;
    }

    /**
     * 计算背部槽位在屏幕空间是否被躯干遮挡（从正面观看时背在后方的 4 个槽位不可悬停）。
     *
     * @param depth 病视角下模型背面法线的可见分量：大于 0 表示背面朝向镜头
     */
    public static boolean backVisible(int slot, float backFacing) {
        return slot > 3 || backFacing >= -0.25F;
    }

    /**
     * 把模型背面法线经过各层旋转后投影到视角空间，返回其 z 分量（越大越朝向镜头）。
     */
    public static float backFacing(float dragYaw, float pitch, float bodyYaw) {
        double x = 0.0D;
        double y = 0.0D;
        double z = 1.0D;
        double angle = Math.toRadians(180.0D - bodyYaw);
        double rx = x * Math.cos(angle) + z * Math.sin(angle);
        double rz = -x * Math.sin(angle) + z * Math.cos(angle);
        x = rx;
        z = rz;
        angle = Math.toRadians(bodyYaw + dragYaw);
        rx = x * Math.cos(angle) + z * Math.sin(angle);
        rz = -x * Math.sin(angle) + z * Math.cos(angle);
        x = rx;
        z = rz;
        double p = Math.toRadians(pitch);
        double ry = y * Math.cos(p) - z * Math.sin(p);
        double pz = y * Math.sin(p) + z * Math.cos(p);
        return (float) pz;
    }

    /**
     * 点到线段距离（2D），用于 GUI 悬停判定。
     */
    public static double distanceToSegment(double px, double py,
                                           double ax, double ay, double bx, double by) {
        double dx = bx - ax;
        double dy = by - ay;
        double len2 = dx * dx + dy * dy;
        double t = len2 <= 1.0E-6D ? 0.0D : ((px - ax) * dx + (py - ay) * dy) / len2;
        t = Math.max(0.0D, Math.min(1.0D, t));
        double cx = ax + dx * t;
        double cy = ay + dy * t;
        return Math.hypot(px - cx, py - cy);
    }

    private static int check(int slot) {
        if (slot < 0 || slot >= SLOT_COUNT) throw new IllegalArgumentException("slot=" + slot);
        return slot;
    }
}
