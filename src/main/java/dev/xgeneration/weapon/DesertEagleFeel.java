package dev.xgeneration.weapon;

/**
 * 镀铬沙漠之鹰的纯数值与手感曲线（不依赖客户端/服务端类型，便于离线断言）。
 *
 * <p>手感参数按「表现层 = 服务端玩法 + 客户端反馈同帧对齐」拆开：
 * 射速/伤害/散布由服务端权威计算；后坐力、镜头震动、套筒后坐与换弹节奏由
 * {@link dev.xgeneration.weapon.client.DesertEagleViewmodel} 读取本类曲线生成。</p>
 *
 * <p>动画师接手第一人称动作时只需保持本类公开的时间节拍（见 docs/weapons/desert-eagle-fps-feel.md）：
 * 开火 0.45 秒一发，后坐峰值 0.5 刻、约 6 刻回位；换弹 34 刻，三段式节拍
 * 「卸弹匣（0–9 刻）→ 装弹匣（9–21 刻）→ 拉套筒上膛（21–30 刻）→ 回位（30–34 刻）」。</p>
 */
public final class DesertEagleFeel {
    /** 弹匣容量（.50 AE，7 发）。 */
    public static final int MAGAZINE_SIZE = 7;
    /** 单持两发之间的最小间隔（刻）。 */
    public static final int FIRE_COOLDOWN_TICKS = 9;
    /** 双持模式下单把枪的最小射击间隔（刻），配合左右交替实现连贯快射。 */
    public static final int DUAL_FIRE_COOLDOWN_TICKS = 6;
    /** 双持模式按住左右键时的左右交替节奏间隔（刻，约 6.7 发/秒）。 */
    public static final int DUAL_ALT_INTERVAL_TICKS = 3;
    /** 换弹总时长（刻）。 */
    public static final int RELOAD_TICKS = 34;
    /** 换弹三段节拍：卸弹匣结束、装弹匣结束、拉套筒结束（刻）。 */
    public static final int RELOAD_MAG_OUT_END = 9;
    public static final int RELOAD_MAG_IN_END = 21;
    public static final int RELOAD_RACK_END = 30;

    /** 基础伤害（7 颗心，略高于铁剑单次攻击）。 */
    public static final float BASE_DAMAGE = 13.0F;
    /** 爆头倍率（命中点高于目标眼部下方 0.12 格）。 */
    public static final float HEADSHOT_MULTIPLIER = 1.5F;
    /** 命中判定射程（格）。 */
    public static final double RANGE = 96.0;

    /** 腰射、开镜与移动时的散布半角（度）。 */
    public static final float SPREAD_HIP_DEG = 2.0F;
    public static final float SPREAD_ADS_DEG = 0.35F;
    public static final float SPREAD_MOVE_DEG = 1.2F;
    public static final float SPREAD_ADS_MOVE_DEG = 0.35F;

    /** 视角上跳（度）：腰射与开镜。 */
    public static final float KICK_PITCH_HIP = 3.3F;
    public static final float KICK_PITCH_ADS = 2.1F;
    /** 停火后自动回位比例（只回一小部分，保留玩家自己压枪的空间）。 */
    public static final float KICK_RECOVERY_RATIO = 0.22F;
    public static final int KICK_RECOVERY_START_TICKS = 4;
    public static final int KICK_RECOVERY_DURATION_TICKS = 4;

    /** 水平后坐折线：固定方向规律摆动，避免纯随机造成压枪体验崩坏。 */
    private static final float[] KICK_YAW_PATTERN = {0.9F, -0.55F, 1.05F, -0.8F, 0.5F, -0.95F, 0.65F};
    /** 开镜时水平后坐缩放。 */
    public static final float ADS_KICK_SCALE = 0.5F;

    /** 第一人称枪模后坐位移（格）与上跳角（度）幅度。 */
    public static final float VIEWMODEL_KICK_BACK = 0.085F;
    public static final float VIEWMODEL_KICK_PITCH = 9.5F;
    /** 套筒后坐最大行程（模型像素，slide 骨骼沿 +X 后退）。 */
    public static final float SLIDE_BACK_PIXELS = 1.35F;

    private DesertEagleFeel() {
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

    /** 伤害计算：爆头 1.5 倍。 */
    public static float damage(boolean headshot) {
        return BASE_DAMAGE * (headshot ? HEADSHOT_MULTIPLIER : 1.0F);
    }

    /** 根据是否双持返回单把枪的射击冷却（刻）。 */
    public static int fireCooldownTicks(boolean dual) {
        return dual ? DUAL_FIRE_COOLDOWN_TICKS : FIRE_COOLDOWN_TICKS;
    }

    /**
     * 枪模后坐曲线（0..1）：0.5 刻内冲到峰值，之后指数回位（约 6 刻回落到 5%）。
     * 以「距离开火经过的刻数」为输入，帧率无关。
     */
    public static float recoilKickCurve(double ageTicks) {
        if (ageTicks < 0) return 0.0F;
        if (ageTicks <= 0.5) return (float) (ageTicks / 0.5);
        return (float) Math.exp(-(ageTicks - 0.5) * 0.55);
    }

    /** 套筒后坐行程曲线（0..1 倍率）：0.75 刻内到顶点，约 5 刻复进。 */
    public static float slideCurve(double ageTicks) {
        if (ageTicks < 0) return 0.0F;
        if (ageTicks <= 0.75) return (float) (ageTicks / 0.75);
        return (float) Math.exp(-(ageTicks - 0.75) * 0.75);
    }

    /** 镜头震动衰减（0..1）：开火瞬间为 1，约 5 刻后接近 0。 */
    public static float shakeCurve(double ageTicks) {
        if (ageTicks < 0) return 0.0F;
        return (float) Math.exp(-ageTicks * 0.45);
    }

    /** 换弹进度（0..1），超出范围夹紧。 */
    public static float reloadProgress(double elapsedTicks) {
        if (elapsedTicks <= 0) return 0.0F;
        if (elapsedTicks >= RELOAD_TICKS) return 1.0F;
        return (float) (elapsedTicks / RELOAD_TICKS);
    }

    /** 换弹时的套筒拉栓曲线（0..1，两次回拉动作落在 21–30 刻）。 */
    public static float reloadRackCurve(double elapsedTicks) {
        float first = pulse(elapsedTicks, 21.0, 4.0);
        float second = pulse(elapsedTicks, 26.0, 4.0);
        return Math.min(1.0F, first * 0.85F + second);
    }

    /** 换弹时「卸弹匣」下沉曲线（0..1，落在 0–9 刻）。 */
    public static float reloadMagOutCurve(double elapsedTicks) {
        return pulse(elapsedTicks, 4.5, 4.5);
    }

    /** 换弹时「装弹匣」上推断续曲线（0..1，落在 9–21 刻）。 */
    public static float reloadMagInCurve(double elapsedTicks) {
        return pulse(elapsedTicks, 15.0, 5.0);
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
