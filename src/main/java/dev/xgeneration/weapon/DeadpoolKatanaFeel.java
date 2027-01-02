package dev.xgeneration.weapon;

/**
 * 死侍武士刀的纯数值、双持手位路由与挥砍节拍曲线（不依赖客户端类，可离线单元测试）。
 */
public final class DeadpoolKatanaFeel {
    /** 单手独立挥砍起手冷却（刻，7 刻 = 0.35 秒）。 */
    public static final int HAND_COOLDOWN_TICKS = 7;
    /** 持续长按连斩后的单手最慢冷却（刻，14 刻 = 0.70 秒，略慢于原版剑 12.5 刻，处于正常偏下节奏）。 */
    public static final int MAX_HAND_COOLDOWN_TICKS = 14;
    /** 双持左右手交替挥砍的起手错峰间隔（刻，3 刻 = 0.15 秒，左右连斩丝滑衔接）。 */
    public static final int CROSS_HAND_STAGGER_TICKS = 3;
    /** 持续长按连斩后的双持交替最慢间隔（刻，7 刻 = 0.35 秒）。 */
    public static final int MAX_CROSS_HAND_STAGGER_TICKS = 7;
    /** 前两刀保持起手疾速，之后随连续挥砍逐步变慢，累计到上限后维持稳定。 */
    public static final int FATIGUE_FREE_SWINGS = 2;
    public static final int FATIGUE_MAX_STEPS = 12;
    /** 停挥超过该刻数后开始快速恢复起手攻速，每间隔 FATIGUE_DECAY_INTERVAL_TICKS 恢复 1 档。 */
    public static final int FATIGUE_DECAY_DELAY_TICKS = 14;
    public static final int FATIGUE_DECAY_INTERVAL_TICKS = 3;
    /** 单次挥砍动画总时长（刻）。 */
    public static final double SWING_DURATION_TICKS = 8.5;
    /** 3D 刀光弧线持续时长（刻）。 */
    public static final double TRAIL_DURATION_TICKS = 3.4;
    /** 单手连招段数重置窗口（刻）。 */
    public static final int COMBO_RESET_TICKS = 22;
    /** 每只手的连招段数：0 斜劈、1 反手上挑、2 横斩终结。 */
    public static final int COMBO_STEPS = 3;

    /** 近战有效攻击距离（格，贴近原版剑 3 格手感）。 */
    public static final double REACH = 3.05;
    /** 挥砍扇形半角余弦（约 38.7° 半角，总扇形约 77°）。 */
    public static final double CONE_COS = 0.78;
    /** 单次挥砍最多同时命中的目标数。 */
    public static final int MAX_TARGETS = 3;
    /** 基础伤害与第三段终结斩伤害。 */
    public static final float BASE_DAMAGE = 8.0F;
    public static final float FINISHER_DAMAGE = 10.0F;
    /** 死侍双刀挥砍后可格挡子弹的持续窗口（刻，10 刻 = 0.5 秒）。 */
    public static final int DEFLECT_WINDOW_TICKS = 10;
    /** 双刀攻击格挡子弹的概率（格挡大部分子弹，约 78%）。 */
    public static final float DEFLECT_CHANCE = 0.78F;
    /** 可格挡的正面水平扇区余弦阈值（约正面 150° 范围）。 */
    public static final double DEFLECT_FRONT_COS = 0.25;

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
        return damage(comboStep, critical, 0);
    }

    public static float damage(int comboStep, boolean critical, int bonus) {
        float base = (clampCombo(comboStep) == 2 ? FINISHER_DAMAGE : BASE_DAMAGE)
            + Math.max(-1, Math.min(2, bonus));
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

    /** 根据距上次挥砍经过的刻数先衰减旧疲劳，再累计本次挥砍的连续疲劳值（1..FATIGUE_MAX_STEPS）。 */
    public static int nextFatigue(int currentFatigue, long ticksSinceLastSwing) {
        int base = Math.max(0, Math.min(FATIGUE_MAX_STEPS, currentFatigue));
        if (ticksSinceLastSwing > FATIGUE_DECAY_DELAY_TICKS) {
            long decay = (ticksSinceLastSwing - FATIGUE_DECAY_DELAY_TICKS) / FATIGUE_DECAY_INTERVAL_TICKS + 1L;
            base = (int) Math.max(0L, base - decay);
        }
        return Math.min(FATIGUE_MAX_STEPS, base + 1);
    }

    public static int durability(int weight) {
        return 256 * Math.max(1, Math.min(7, weight));
    }

    public static int hitWear(float charge) {
        return 1 + (int) Math.ceil(Math.max(0f, Math.min(8f, charge)));
    }

    public static double attackSpeed(int weight) {
        return (20 - weight) / 10.0;
    }

    public static int handCooldownTicks(int fatigue, int weight) {
        return handCooldownTicks(fatigue) + weight - 4;
    }

    public static int crossHandStaggerTicks(int fatigue, int weight) {
        return crossHandStaggerTicks(fatigue) + Math.round((weight - 4) * .5f);
    }

    /** 根据当前连续挥砍疲劳值计算本次单手冷却（刻）：起手快，持续长按逐渐变慢到正常偏下值。 */
    public static int handCooldownTicks(int fatigue) {
        if (fatigue <= FATIGUE_FREE_SWINGS) return HAND_COOLDOWN_TICKS;
        int span = Math.max(1, FATIGUE_MAX_STEPS - FATIGUE_FREE_SWINGS);
        float t = Math.min(1.0F, (float) (fatigue - FATIGUE_FREE_SWINGS) / span);
        return Math.round(HAND_COOLDOWN_TICKS + (MAX_HAND_COOLDOWN_TICKS - HAND_COOLDOWN_TICKS) * t);
    }

    /** 根据当前连续挥砍疲劳值计算双持左右手交替错峰间隔（刻）。 */
    public static int crossHandStaggerTicks(int fatigue) {
        if (fatigue <= FATIGUE_FREE_SWINGS) return CROSS_HAND_STAGGER_TICKS;
        int span = Math.max(1, FATIGUE_MAX_STEPS - FATIGUE_FREE_SWINGS);
        float t = Math.min(1.0F, (float) (fatigue - FATIGUE_FREE_SWINGS) / span);
        return Math.round(CROSS_HAND_STAGGER_TICKS + (MAX_CROSS_HAND_STAGGER_TICKS - CROSS_HAND_STAGGER_TICKS) * t);
    }

    /** 判定子弹来向是否落在死侍正面格挡扇区内（水平方向）。 */
    public static boolean canDeflectAngle(double lookX, double lookZ, double toShooterX, double toShooterZ) {
        double lookLenSq = lookX * lookX + lookZ * lookZ;
        double toLenSq = toShooterX * toShooterX + toShooterZ * toShooterZ;
        if (lookLenSq < 1.0E-6 || toLenSq < 1.0E-6) return true;
        double dot = (lookX * toShooterX + lookZ * toShooterZ) / Math.sqrt(lookLenSq * toLenSq);
        return dot >= DEFLECT_FRONT_COS;
    }

    /** 死侍双持武士刀攻击窗口内的子弹格挡纯逻辑判定。 */
    public static boolean shouldDeflectBullet(boolean isDeadpool, boolean dualWielding, boolean downed,
                                              boolean inAttackWindow, boolean frontArc, float roll01) {
        return isDeadpool && dualWielding && !downed && inAttackWindow && frontArc && roll01 < DEFLECT_CHANCE;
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
