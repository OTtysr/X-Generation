package dev.xgeneration.weapon;

/**
 * 镀铬加特林的纯数值、转速/过热/射速/散布/后坐曲线（不依赖客户端/服务端类型，便于离线断言）。
 *
 * <p>六管机枪的手感核心是「按住先预热、转速决定一切」：转速 0→1 约 0.7 秒，
 * 低于 {@link #FIRE_SPIN_THRESHOLD} 不打子弹；越过阈值后射速从 4 发/秒平滑升到 20 发/秒，
 * 散布、后坐与镜头震动都按当前转速插值，松开扳机后约 1 秒降回零。</p>
 *
 * <p>数值来源与公开资料对照见 {@code docs/weapons/gatling.md}。</p>
 */
public final class GatlingFeel {
    /** 弹链容量（发）。 */
    public static final int MAGAZINE_SIZE = 120;
    /** 换弹总时长（刻）。 */
    public static final int RELOAD_TICKS = 45;
    /** 换弹节拍（刻）：0–12 收枪降速、12–28 换弹箱、28–38 压弹链、38–45 回位。 */
    public static final int RELOAD_LOWER_END = 12;
    public static final int RELOAD_BOX_END = 28;
    public static final int RELOAD_BELT_END = 38;

    /** 转速上升/下降速度（每刻），1.0 为满转。 */
    public static final float SPIN_UP_PER_TICK = 1.0F / 14.0F;
    public static final float SPIN_DOWN_PER_TICK = 1.0F / 20.0F;
    /** 低于该转速不击发（只听到电机预热声）。 */
    public static final float FIRE_SPIN_THRESHOLD = 0.35F;
    /** 越过阈值后的射速区间（发/秒）：阈值处 4 发/秒 → 满转 20 发/秒（1 发/刻）。 */
    public static final float RATE_MIN = 4.0F;
    public static final float RATE_MAX = 20.0F;

    /** 单发基础伤害（小幅提升至 4.2）；爆头倍率 1.35。 */
    public static final float BASE_DAMAGE = 4.2F;
    public static final float HEADSHOT_MULTIPLIER = 1.35F;
    /** 命中判定射程（格）。 */
    public static final double RANGE = 80.0;

    /** 腰射散布半角（度）：随转速从低到高。 */
    public static final float SPREAD_LOW_DEG = 1.45F;
    public static final float SPREAD_HIGH_DEG = 3.6F;
    /** 瞄准（右键）散布倍率与移动附加散布。 */
    public static final float SPREAD_ADS_SCALE = 0.38F;
    public static final float SPREAD_MOVE_DEG = 0.9F;

    /** 单发视角上跳（度）与水平摆动，随转速增大。 */
    public static final float KICK_PITCH_LOW = 0.16F;
    public static final float KICK_PITCH_HIGH = 0.42F;
    public static final float KICK_YAW_LOW = 0.12F;
    public static final float KICK_YAW_HIGH = 0.36F;
    public static final float ADS_KICK_SCALE = 0.55F;
    /** 瞄准减速：移动速度降低 35%（服务端属性修正）。 */
    public static final float ADS_MOVE_SLOW = 0.35F;

    /** 过热系统：每发 +1.25 热，100 过热，停火 10 刻后每刻 -1.6；过热强制散热 60 刻。 */
    public static final float HEAT_PER_SHOT = 1.25F;
    public static final float HEAT_COOL_PER_TICK = 1.6F;
    public static final int HEAT_COOL_DELAY_TICKS = 10;
    public static final float OVERHEAT_THRESHOLD = 100.0F;
    public static final int OVERHEAT_VENT_TICKS = 60;
    /** 过热结束后保留的余热，避免立刻二次过热。 */
    public static final float OVERHEAT_RESIDUAL_HEAT = 24.0F;

    /** 枪管转速→视觉旋转角：满转每刻 88°（约 4.9 转/秒），随转速线性缩放。 */
    public static final float ROTOR_DEG_PER_TICK = 88.0F;

    /** 第一人称后坐位移/上跳幅度（格/度）。 */
    public static final float VIEWMODEL_KICK_BACK = 0.030F;
    public static final float VIEWMODEL_KICK_PITCH = 4.6F;
    /** 瞄准时 FOV 缩放比例（收窄 22%）。 */
    public static final float ADS_FOV_SCALE = 0.78F;
    /** 电影视角黑边占屏高上限（单侧 8.5%，营造 2.39:1 宽银幕重火力压迫感）。 */
    public static final float CINEMATIC_BAR_RATIO = 0.085F;

    private static final float[] KICK_YAW_PATTERN = {0.85F, -0.55F, 1.0F, -0.75F, 0.5F, -0.9F, 0.65F, -0.4F};

    private GatlingFeel() {
    }

    /** 转速对应的射速（发/秒）；低于击发阈值返回 0。 */
    public static float roundsPerSecond(float spin) {
        float s = clamp01(spin);
        if (s < FIRE_SPIN_THRESHOLD) return 0.0F;
        float t = (s - FIRE_SPIN_THRESHOLD) / (1.0F - FIRE_SPIN_THRESHOLD);
        return RATE_MIN + (RATE_MAX - RATE_MIN) * t;
    }

    /** 每刻转速推进：按住且未过热时升速，否则降速。 */
    public static float advanceSpin(float spin, boolean trigger, boolean overheated) {
        if (trigger && !overheated) return clamp01(spin + SPIN_UP_PER_TICK);
        return clamp01(spin - SPIN_DOWN_PER_TICK);
    }

    /** 当前散布半角（度）：转速越高散布越大，瞄准/移动分别修正。 */
    public static float spreadDegrees(boolean ads, boolean moving, float spin) {
        float s = clamp01(spin);
        float base = SPREAD_LOW_DEG + (SPREAD_HIGH_DEG - SPREAD_LOW_DEG) * s;
        if (ads) base *= SPREAD_ADS_SCALE;
        return base + (moving ? SPREAD_MOVE_DEG : 0.0F);
    }

    /** 单发视角上跳（度）。 */
    public static float kickPitch(boolean ads, float spin) {
        float s = clamp01(spin);
        float base = KICK_PITCH_LOW + (KICK_PITCH_HIGH - KICK_PITCH_LOW) * s;
        return ads ? base * ADS_KICK_SCALE : base;
    }

    /** 单发水平偏移（度），固定折线循环，瞄准按倍率缩小。 */
    public static float kickYaw(int shotIndex, boolean ads, float spin) {
        float s = clamp01(spin);
        float base = KICK_YAW_LOW + (KICK_YAW_HIGH - KICK_YAW_LOW) * s;
        float pattern = KICK_YAW_PATTERN[Math.floorMod(shotIndex, KICK_YAW_PATTERN.length)];
        return pattern * base * (ads ? ADS_KICK_SCALE : 1.0F);
    }

    /** 伤害：爆头 1.35 倍。 */
    public static float damage(boolean headshot) {
        return BASE_DAMAGE * (headshot ? HEADSHOT_MULTIPLIER : 1.0F);
    }

    /** 每发累积热量，夹紧在 [0, 100]。 */
    public static float addShotHeat(float heat) {
        return Math.min(OVERHEAT_THRESHOLD, Math.max(0.0F, heat) + HEAT_PER_SHOT);
    }

    /** 自然散热：距上次开火超过延迟刻数后按每刻速率降温。 */
    public static float coolHeat(float heat, long ticksSinceShot) {
        if (ticksSinceShot <= HEAT_COOL_DELAY_TICKS) return Math.max(0.0F, Math.min(OVERHEAT_THRESHOLD, heat));
        return Math.max(0.0F, Math.min(OVERHEAT_THRESHOLD, heat) - HEAT_COOL_PER_TICK);
    }

    /**
     * 过热强制散热曲线：ventElapsed 0..OVERHEAT_VENT_TICKS 内从 100 线性降到余热，
     * 结束后自然回落到 0。用于 HUD 与散热蒸汽表现。
     */
    public static float ventHeat(float startHeat, float elapsedTicks) {
        float start = Math.max(OVERHEAT_RESIDUAL_HEAT, Math.min(OVERHEAT_THRESHOLD, startHeat));
        if (elapsedTicks <= 0) return start;
        if (elapsedTicks >= OVERHEAT_VENT_TICKS) return OVERHEAT_RESIDUAL_HEAT;
        float t = elapsedTicks / OVERHEAT_VENT_TICKS;
        return start + (OVERHEAT_RESIDUAL_HEAT - start) * t;
    }

    /** 是否触发过热。 */
    public static boolean isOverheated(float heat) {
        return heat >= OVERHEAT_THRESHOLD - 1e-4F;
    }

    /** 热条颜色（0..1 热比例 → ARGB）：冷=青蓝，温=琥珀，过热=红。 */
    public static int heatColor(float heatFraction) {
        float t = Math.max(0.0F, Math.min(1.0F, heatFraction));
        if (t < 0.55F) {
            float k = t / 0.55F;
            return 0xFF000000 | ((int) (120 + 135 * k) << 16) | ((int) (225 - 35 * k) << 8) | (int) (255 - 120 * k);
        }
        float k = (t - 0.55F) / 0.45F;
        return 0xFF000000 | (255 << 16) | ((int) (190 - 140 * k) << 8) | (int) (135 - 110 * k);
    }

    /** 换弹进度（0..1）。 */
    public static float reloadProgress(double elapsedTicks) {
        if (elapsedTicks <= 0) return 0.0F;
        if (elapsedTicks >= RELOAD_TICKS) return 1.0F;
        return (float) (elapsedTicks / RELOAD_TICKS);
    }

    /** 换弹各段脉冲（中心刻、半宽刻）：收枪、弹箱、压链。 */
    public static float reloadLowerCurve(double elapsedTicks) {
        return pulse(elapsedTicks, 6.0, 6.0);
    }

    public static float reloadBoxCurve(double elapsedTicks) {
        return pulse(elapsedTicks, 20.0, 8.0);
    }

    public static float reloadBeltCurve(double elapsedTicks) {
        return pulse(elapsedTicks, 33.0, 5.0);
    }

    /** 枪模后坐回弹（0..1）：0.35 刻到峰值，约 4 刻回位。 */
    public static float recoilKickCurve(double ageTicks) {
        if (ageTicks < 0) return 0.0F;
        if (ageTicks <= 0.35) return (float) (ageTicks / 0.35);
        return (float) Math.exp(-(ageTicks - 0.35) * 1.15);
    }

    /** 镜头震动衰减（0..1）。 */
    public static float shakeCurve(double ageTicks) {
        if (ageTicks < 0) return 0.0F;
        return (float) Math.exp(-ageTicks * 0.85);
    }

    /** 电影视角目标权重（0..1）：预热/连射或抵肩架枪时平滑推入宽银幕电影感，停火后自然退出。 */
    public static float cinematicTarget(boolean holding, float spin, boolean ads) {
        if (!holding) return 0.0F;
        float s = clamp01(spin);
        float spinWeight = s <= 0.12F ? 0.0F : clamp01((s - 0.12F) / 0.58F);
        float adsWeight = ads ? 0.55F : 0.0F;
        return Math.max(spinWeight, adsWeight);
    }

    /** 电影视角与开镜共同作用下的 FOV 缩放倍率（宽银幕轻度推近，不产生过度隧道视野）。 */
    public static float cinematicFovMultiplier(float cinematic, float ads) {
        float c = clamp01(cinematic);
        float a = clamp01(ads);
        float adsScale = 1.0F - (1.0F - ADS_FOV_SCALE) * a;
        float cinemaScale = 1.0F - 0.085F * c * (1.0F - 0.45F * a);
        return adsScale * cinemaScale;
    }

    /** 电影视角上下黑边像素高度（单侧）。 */
    public static int cinematicBarHeight(int screenHeight, float cinematic) {
        if (screenHeight <= 0) return 0;
        return Math.round(screenHeight * CINEMATIC_BAR_RATIO * clamp01(cinematic));
    }

    private static float pulse(double x, double center, double halfWidth) {
        if (halfWidth <= 0) return 0.0F;
        double start = center - halfWidth;
        double end = center + halfWidth;
        if (x <= start || x >= end) return 0.0F;
        return (float) Math.sin(Math.PI * (x - start) / (end - start));
    }

    private static float clamp01(float value) {
        return Math.max(0.0F, Math.min(1.0F, value));
    }
}
