package dev.xgeneration.weapon;

/**
 * 镀铬乌兹冲锋枪的纯数值与手感曲线（不依赖客户端/服务端类型，便于离线断言）。
 *
 * <p>定位是「快、轻、稳中带爬升」的 9mm 全自动冲锋枪：
 * 射速 600 RPM（2 刻一发）、32 发弹匣、单发伤害低但连射压制强；后坐力每发较小，
 * 但连射期间不自动回正，会沿固定折线逐步上爬，停火后只回收一部分。</p>
 *
 * <p>时间节拍（第一人称动画与此同步）：开火后坐 0.35 刻到峰值、约 8 刻衰减；
 * 换弹 42 刻，三段式「退弹匣（0–11 刻）→ 推新弹匣（11–29 刻）→ 拉机柄上膛（29–38 刻）→ 回位（38–42 刻）」。</p>
 */
public final class UziFeel {
    /** 弹匣容量（9mm，32 发）。 */
    public static final int MAGAZINE_SIZE = 32;
    /** 两发之间的最小间隔（刻）：2 刻 = 100 ms ≈ 600 RPM。 */
    public static final int FIRE_COOLDOWN_TICKS = 2;
    /** 换弹总时长（刻）。 */
    public static final int RELOAD_TICKS = 42;
    /** 换弹节拍：退弹匣结束、推新弹匣结束、拉机柄结束（刻）。 */
    public static final int RELOAD_MAG_OUT_END = 11;
    public static final int RELOAD_MAG_IN_END = 29;
    public static final int RELOAD_RACK_END = 38;

    /** 单发基础伤害（2 颗心）。 */
    public static final float BASE_DAMAGE = 4.0F;
    /** 爆头倍率（命中点高于目标眼部下方 0.12 格）。 */
    public static final float HEADSHOT_MULTIPLIER = 1.5F;
    /** 命中判定射程（格）。 */
    public static final double RANGE = 72.0;
    /** 伤害衰减：18 格内满伤，42 格及以外降到最低倍率，中间线性过渡。 */
    public static final double FALLOFF_START = 18.0;
    public static final double FALLOFF_END = 42.0;
    public static final float FALLOFF_MIN = 0.55F;

    /** 腰射、开镜与移动时的散布半角（度）。 */
    public static final float SPREAD_HIP_DEG = 2.3F;
    public static final float SPREAD_ADS_DEG = 1.0F;
    public static final float SPREAD_MOVE_DEG = 1.1F;
    public static final float SPREAD_ADS_MOVE_DEG = 0.45F;

    /** 单发视角上跳（度）：腰射与开镜（全自动连射时逐发累加）。 */
    public static final float KICK_PITCH_HIP = 0.85F;
    public static final float KICK_PITCH_ADS = 0.48F;
    /** 停火后自动回位比例与节拍（只收一小部分，保留压枪空间）。 */
    public static final float KICK_RECOVERY_RATIO = 0.30F;
    public static final int KICK_RECOVERY_START_TICKS = 5;
    public static final int KICK_RECOVERY_DURATION_TICKS = 6;

    /** 水平后坐折线：16 发一循环，左右交错并逐发加大，形成可学习的压枪轨迹。 */
    private static final float[] KICK_YAW_PATTERN = {
        0.35F, -0.20F, 0.55F, -0.35F, 0.80F, -0.50F, 0.60F, 0.25F,
        -0.45F, 0.70F, -0.60F, 0.40F, -0.30F, 0.90F, -0.75F, 0.50F
    };
    /** 开镜时水平后坐缩放。 */
    public static final float ADS_KICK_SCALE = 0.6F;

    /** 第一人称枪模后坐位移（格）与上跳角（度）幅度。 */
    public static final float VIEWMODEL_KICK_BACK = 0.030F;
    public static final float VIEWMODEL_KICK_PITCH = 3.4F;
    /** 换弹时弹匣骨骼沿竖直方向下拉的最大行程（模型像素）。 */
    public static final float MAG_DROP_PIXELS = 4.6F;

    private UziFeel() {
    }

    /** 当前散布半角（度）。 */
    public static float spreadDegrees(boolean ads, boolean moving) {
        if (ads) return SPREAD_ADS_DEG + (moving ? SPREAD_ADS_MOVE_DEG : 0.0F);
        return SPREAD_HIP_DEG + (moving ? SPREAD_MOVE_DEG : 0.0F);
    }

    /** 单发视角上跳（度）。 */
    public static float kickPitch(boolean ads) {
        return ads ? KICK_PITCH_ADS : KICK_PITCH_HIP;
    }

    /** 单发视角水平偏移（度），按固定折线循环，开镜时按 {@link #ADS_KICK_SCALE} 缩小。 */
    public static float kickYaw(int shotIndex, boolean ads) {
        float pattern = KICK_YAW_PATTERN[Math.floorMod(shotIndex, KICK_YAW_PATTERN.length)];
        return pattern * (ads ? ADS_KICK_SCALE : 1.0F);
    }

    /** 距离衰减倍率（1.0 → FALLOFF_MIN）。 */
    public static float falloff(double distance) {
        if (distance <= FALLOFF_START) return 1.0F;
        if (distance >= FALLOFF_END) return FALLOFF_MIN;
        double t = (distance - FALLOFF_START) / (FALLOFF_END - FALLOFF_START);
        return (float) (1.0F - (1.0F - FALLOFF_MIN) * t);
    }

    /** 伤害计算：基础伤害 × 爆头倍率 × 距离衰减。 */
    public static float damage(boolean headshot, double distance) {
        return BASE_DAMAGE * (headshot ? HEADSHOT_MULTIPLIER : 1.0F) * falloff(distance);
    }

    /**
     * 枪模后坐曲线（0..1）：0.35 刻内冲到峰值，之后指数衰减（约 8 刻回落到 10% 以下）。
     * 连射时每 2 刻重新起势，衰减特意放慢以保持枪身持续抖动。
     */
    public static float recoilKickCurve(double ageTicks) {
        if (ageTicks < 0) return 0.0F;
        if (ageTicks <= 0.35) return (float) (ageTicks / 0.35);
        return (float) Math.exp(-(ageTicks - 0.35) * 0.55);
    }

    /** 镜头震动衰减（0..1）：开火瞬间为 1，约 7 刻后接近 0。 */
    public static float shakeCurve(double ageTicks) {
        if (ageTicks < 0) return 0.0F;
        return (float) Math.exp(-ageTicks * 0.6);
    }

    /** 换弹进度（0..1），超出范围夹紧。 */
    public static float reloadProgress(double elapsedTicks) {
        if (elapsedTicks <= 0) return 0.0F;
        if (elapsedTicks >= RELOAD_TICKS) return 1.0F;
        return (float) (elapsedTicks / RELOAD_TICKS);
    }

    /**
     * 换弹时弹匣骨骼下拉曲线（0..1）：
     * 2–8 刻退出弹匣到最大行程，8–12 刻保持，12–26 刻新弹匣推回井内，26 刻之后归零。
     */
    public static float reloadMagDropCurve(double elapsedTicks) {
        if (elapsedTicks <= 2.0 || elapsedTicks >= 27.0) return 0.0F;
        if (elapsedTicks < 8.0) {
            float t = (float) ((elapsedTicks - 2.0) / 6.0);
            return t * t * (3.0F - 2.0F * t);
        }
        if (elapsedTicks <= 12.0) return 1.0F;
        float t = (float) ((elapsedTicks - 12.0) / 15.0);
        float smooth = t * t * (3.0F - 2.0F * t);
        return 1.0F - smooth;
    }

    /** 换弹时拉机柄曲线（0..1）：单次回拉再复位，落在 29–37 刻。 */
    public static float reloadRackCurve(double elapsedTicks) {
        return pulse(elapsedTicks, 33.0, 4.0);
    }

    /** 以 center 为中心、半宽 halfWidth 的半正弦脉冲（峰值 1，范围外为 0）。 */
    private static float pulse(double x, double center, double halfWidth) {
        if (halfWidth <= 0) return 0.0F;
        double start = center - halfWidth;
        double end = center + halfWidth;
        if (x <= start || x >= end) return 0.0F;
        return (float) Math.sin(Math.PI * (x - start) / (end - start));
    }
}
