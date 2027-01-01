package dev.xgeneration.weapon;

/**
 * 死侍武士刀的纯数值、双持手位路由与挥砍节拍曲线（不依赖客户端类，可离线单元测试）。
 */
public final class DeadpoolKatanaFeel {
    /** 单手独立挥砍冷却（刻，7 刻 = 0.35 秒）。 */
    public static final int HAND_COOLDOWN_TICKS = 7;
    /** 双持左右手交替挥砍的最小错峰间隔（刻，3 刻 = 0.15 秒，左右连斩丝滑衔接）。 */
    public static final int CROSS_HAND_STAGGER_TICKS = 3;
    /** 单次挥砍动画总时长（刻）。 */
    public static final double SWING_DURATION_TICKS = 8.5;
    /** 3D 刀光弧线持续时长（刻）。 */
    public static final double TRAIL_DURATION_TICKS = 3.4;
    /** 单手连招段数重置窗口（刻）。 */
    public static final int COMBO_RESET_TICKS = 22;
    /** 每只手的连招段数：0 斜劈、1 反手上挑、2 横斩终结。 */
    public static final int COMBO_STEPS = 3;

    /** 近战有效攻击距离（格）。 */
    public static final double REACH = 3.85;
    /** 挥砍扇形半角余弦（约 47° 半角，总扇形 94°）。 */
    public static final double CONE_COS = 0.68;
    /** 单次挥砍最多同时命中的目标数。 */
    public static final int MAX_TARGETS = 3;
    /** 基础伤害与第三段终结斩伤害。 */
    public static final float BASE_DAMAGE = 8.0F;
    public static final float FINISHER_DAMAGE = 10.0F;

    /** 输入路由结果常量。 */
    public static final int HAND_NONE = 0;
    public static final int HAND_LEFT = -1;
    public static final int HAND_RIGHT = 1;

    private DeadpoolKatanaFeel() {}

    /**
     * 决定本次鼠标点击应由哪一只物理手挥刀：
     * <ul>
     *   <li>双持两把武士刀：左键恒挥物理左手，右键恒挥物理右手；</li>
     *   <li>仅主手持刀：左键挥主手对应物理手，右键留空不抢占副手交互；</li>
     *   <li>仅副手持刀且主手空手：右键挥副手对应物理手。</li>
     * </ul>
     */
    public static int resolvePhysicalHand(boolean mainKatana, boolean offKatana, boolean mainHandEmpty,
                                          boolean mainArmRight, boolean isLeftClick) {
        if (mainKatana && offKatana) {
            return isLeftClick ? HAND_LEFT : HAND_RIGHT;
        }
        if (mainKatana) {
            return isLeftClick ? (mainArmRight ? HAND_RIGHT : HAND_LEFT) : HAND_NONE;
        }
        if (offKatana && mainHandEmpty && !isLeftClick) {
            return mainArmRight ? HAND_LEFT : HAND_RIGHT;
        }
        return HAND_NONE;
    }

    /** 规范化连招段数到 [0, COMBO_STEPS - 1]。 */
    public static int clampCombo(int step) {
        return Math.floorMod(step, COMBO_STEPS);
    }

    /** 计算该段挥砍伤害。 */
    public static float damage(int comboStep, boolean critical) {
        float base = clampCombo(comboStep) == 2 ? FINISHER_DAMAGE : BASE_DAMAGE;
        return critical ? base * 1.25F : base;
    }

    /**
     * 挥砍主进程（0 = 待机起始，快速蓄力至峰值 1 = 斩击末端，随后平滑回位至 0）。
     * 用于驱动挥刀角度、手臂摆幅与相机微倾。
     */
    public static float swingEnvelope(double ageTicks) {
        if (ageTicks < 0.0 || ageTicks >= SWING_DURATION_TICKS) return 0.0F;
        double peak = 2.6;
        if (ageTicks < peak) {
            float t = (float) (ageTicks / peak);
            return 1.0F - (1.0F - t) * (1.0F - t) * (1.0F - t);
        }
        float t = (float) ((ageTicks - peak) / (SWING_DURATION_TICKS - peak));
        float smooth = t * t * (3.0F - 2.0F * t);
        return 1.0F - smooth;
    }

    /**
     * 斩击挥过进度（-1..+1）：
     * 0..1.1 刻短促蓄力（0 -> -0.32），1.1..3.2 刻疾速劈过（-0.32 -> +1.0），
     * 3.2..8.5 刻顺滑收刀回正（+1.0 -> 0.0）。
     */
    public static float slashArcProgress(double ageTicks) {
        if (ageTicks < 0.0 || ageTicks >= SWING_DURATION_TICKS) return 0.0F;
        if (ageTicks < 1.1) {
            float t = (float) (ageTicks / 1.1);
            return -0.32F * (t * t);
        }
        if (ageTicks < 3.2) {
            float t = (float) ((ageTicks - 1.1) / 2.1);
            float ease = 1.0F - (1.0F - t) * (1.0F - t) * (1.0F - t);
            return -0.32F + 1.32F * ease;
        }
        float t = (float) ((ageTicks - 3.2) / (SWING_DURATION_TICKS - 3.2));
        float ease = t * t * (3.0F - 2.0F * t);
        return 1.0F - ease;
    }

    /** 挥砍瞬间的镜头轻度滚转曲线（0..1）。 */
    public static float cameraRollCurve(double ageTicks) {
        if (ageTicks < 0.0 || ageTicks >= 6.0) return 0.0F;
        if (ageTicks < 1.8) {
            float t = (float) (ageTicks / 1.8);
            return t * (2.0F - t);
        }
        float t = (float) ((ageTicks - 1.8) / 4.2);
        return (1.0F - t) * (1.0F - t);
    }
}
