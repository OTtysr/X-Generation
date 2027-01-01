package dev.xgeneration.weapon;

/**
 * 镀铬泵动霰弹枪的纯数值与手感曲线（不依赖客户端/服务端类型，便于离线断言）。
 *
 * <p>定位是「一枪定音、慢而重」的近战统治者：6 发管式弹仓、每发 9 颗弹丸、
 * 1.2 秒一发并伴随泵动上膛动作；右键抵肩瞄准收紧弹丸散布；换弹为逐发装填，
 * 每 12 刻塞入一发，装满或开火会打断，已装入的弹药保留。</p>
 *
 * <p>时间节拍：开火后坐 0.5 刻到峰值、约 8 刻衰减；泵动 4 刻开始后拉、6.4 刻到位、
 * 7.2 刻停顿、10.4 刻复位、12 刻收尾；单发装填 12 刻，塞壳脉冲峰值在 5.5 刻。</p>
 */
public final class ShotgunFeel {
    /** 管式弹仓容量（6 发）。 */
    public static final int MAGAZINE_SIZE = 6;
    /** 两发之间的最小间隔（刻）：24 刻 = 1.2 秒（含泵动上膛）。 */
    public static final int FIRE_COOLDOWN_TICKS = 24;
    /** 逐发装填：每装一发所需刻数（12 刻 = 0.6 秒）。 */
    public static final int SHELL_LOAD_TICKS = 12;

    /** 一次齐射的弹丸数。 */
    public static final int PELLETS = 9;
    /** 单颗弹丸基础伤害（满命中 9 颗 ≈ 25 点）。 */
    public static final float BASE_DAMAGE = 2.8F;
    /** 爆头倍率（单颗弹丸）。 */
    public static final float HEADSHOT_MULTIPLIER = 1.15F;
    /** 单颗弹丸最大射程（格）。 */
    public static final double RANGE = 48.0;
    /** 弹丸伤害衰减：10 格内满伤，28 格及以外降到最低倍率。 */
    public static final double FALLOFF_START = 10.0;
    public static final double FALLOFF_END = 28.0;
    public static final float FALLOFF_MIN = 0.45F;

    /** 弹丸圆锥散布半角（度）：腰射、抵肩瞄准与移动。 */
    public static final float SPREAD_HIP_DEG = 6.5F;
    public static final float SPREAD_ADS_DEG = 4.0F;
    public static final float SPREAD_MOVE_DEG = 1.5F;
    public static final float SPREAD_ADS_MOVE_DEG = 0.8F;

    /** 单发视角上跳（度）：腰射与抵肩。 */
    public static final float KICK_PITCH_HIP = 6.2F;
    public static final float KICK_PITCH_ADS = 4.4F;
    /** 停火后自动回位比例与节拍。 */
    public static final float KICK_RECOVERY_RATIO = 0.35F;
    public static final int KICK_RECOVERY_START_TICKS = 8;
    public static final int KICK_RECOVERY_DURATION_TICKS = 5;

    /** 水平后坐折线：4 发一循环，左右交替。 */
    private static final float[] KICK_YAW_PATTERN = {-1.6F, 1.3F, -0.7F, 1.8F};
    /** 抵肩时水平后坐缩放。 */
    public static final float ADS_KICK_SCALE = 0.6F;

    /** 第一人称枪模后坐位移（格）与上跳角（度）幅度。 */
    public static final float VIEWMODEL_KICK_BACK = 0.095F;
    public static final float VIEWMODEL_KICK_PITCH = 12.5F;
    /** 泵动护木后拉最大行程（模型像素，沿 +X 向后）。 */
    public static final float PUMP_BACK_PIXELS = 3.4F;

    /** 泵动节拍（刻，相对开火）。 */
    public static final double PUMP_DELAY = 4.0;
    public static final double PUMP_BACK_END = 6.4;
    public static final double PUMP_HOLD_END = 7.2;
    public static final double PUMP_RETURN_END = 10.4;
    public static final double PUMP_SETTLE_END = 12.0;

    private ShotgunFeel() {
    }

    /** 当前弹丸散布半角（度）。 */
    public static float spreadDegrees(boolean ads, boolean moving) {
        if (ads) return SPREAD_ADS_DEG + (moving ? SPREAD_ADS_MOVE_DEG : 0.0F);
        return SPREAD_HIP_DEG + (moving ? SPREAD_MOVE_DEG : 0.0F);
    }

    /** 单发视角上跳（度）。 */
    public static float kickPitch(boolean ads) {
        return ads ? KICK_PITCH_ADS : KICK_PITCH_HIP;
    }

    /** 单发视角水平偏移（度），按固定折线循环，抵肩时按 {@link #ADS_KICK_SCALE} 缩小。 */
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

    /** 单颗弹丸伤害：基础伤害 × 爆头倍率 × 距离衰减。 */
    public static float damage(boolean headshot, double distance) {
        return BASE_DAMAGE * (headshot ? HEADSHOT_MULTIPLIER : 1.0F) * falloff(distance);
    }

    /** 全部弹丸满命中的面板总伤害（说明与文档用）。 */
    public static float maxVolleyDamage() {
        return BASE_DAMAGE * PELLETS;
    }

    /** 枪模后坐曲线（0..1）：0.5 刻到峰值，之后指数衰减（约 8 刻回落到 5%）。 */
    public static float recoilKickCurve(double ageTicks) {
        if (ageTicks < 0) return 0.0F;
        if (ageTicks <= 0.5) return (float) (ageTicks / 0.5);
        return (float) Math.exp(-(ageTicks - 0.5) * 0.42);
    }

    /** 镜头震动衰减（0..1）：开火瞬间为 1，约 12 刻后接近 0。 */
    public static float shakeCurve(double ageTicks) {
        if (ageTicks < 0) return 0.0F;
        return (float) Math.exp(-ageTicks * 0.32);
    }

    /**
     * 泵动护木行程曲线（0..1 倍率）：
     * 4–6.4 刻加速后拉到顶，6.4–7.2 刻停顿，7.2–10.4 刻推回，
     * 10.4–12 刻带极小的向前过冲再收敛（负值 -0.08）。
     */
    public static float pumpCurve(double ageTicks) {
        if (ageTicks <= PUMP_DELAY || ageTicks >= PUMP_SETTLE_END) return 0.0F;
        if (ageTicks < PUMP_BACK_END) {
            float t = (float) ((ageTicks - PUMP_DELAY) / (PUMP_BACK_END - PUMP_DELAY));
            return 1.0F - (1.0F - t) * (1.0F - t) * (1.0F - t);
        }
        if (ageTicks <= PUMP_HOLD_END) return 1.0F;
        if (ageTicks < PUMP_RETURN_END) {
            float t = (float) ((ageTicks - PUMP_HOLD_END) / (PUMP_RETURN_END - PUMP_HOLD_END));
            float smooth = t * t * (3.0F - 2.0F * t);
            return 1.0F - smooth;
        }
        float t = (float) ((ageTicks - PUMP_RETURN_END) / (PUMP_SETTLE_END - PUMP_RETURN_END));
        return -0.08F * (float) Math.sin(Math.PI * t);
    }

    /** 逐发装填进度（0..1，单发周期内），超出范围夹紧。 */
    public static float reloadShellProgress(double elapsedTicks) {
        if (elapsedTicks <= 0) return 0.0F;
        if (elapsedTicks >= SHELL_LOAD_TICKS) return 1.0F;
        return (float) (elapsedTicks / SHELL_LOAD_TICKS);
    }

    /** 逐发装填时枪身倾斜保持曲线（0..1）：一个装填周期内先压低再回正。 */
    public static float shellHoldCurve(double elapsedTicks) {
        float t = (float) Math.max(0.0, Math.min(1.0, elapsedTicks / SHELL_LOAD_TICKS));
        return (float) Math.sin(Math.PI * t);
    }

    /** 塞壳上推曲线（0..1）：半正弦脉冲，峰值 1 落在 5.5 刻（1–10 刻区间）。 */
    public static float shellInsertCurve(double elapsedTicks) {
        return pulse(elapsedTicks, 5.5, 4.5);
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
