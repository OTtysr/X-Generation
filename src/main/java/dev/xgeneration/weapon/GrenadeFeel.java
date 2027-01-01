package dev.xgeneration.weapon;

/**
 * 镀铬破片手雷的纯数值与物理/爆炸规则（离线可断言）。
 *
 * <p>投掷物为独立实体：抛物线 + 落地反弹/滚动 + 3 秒引信；爆炸伤害随距离衰减，
 * 自伤 ×0.35，隔墙遮挡再 ×0.40。数值依据见 {@code docs/weapons/grenade.md}。</p>
 */
public final class GrenadeFeel {
    /** 引信时长（刻，60 刻 = 3 秒）。 */
    public static final int FUSE_TICKS = 60;
    /** 投掷冷却（刻，0.9 秒）。 */
    public static final int THROW_COOLDOWN_TICKS = 18;
    /** 第一人称投掷动画总时长（刻）：0–4 拔环、4–7 后摆、7–11 投出、11–16 收手。 */
    public static final int THROW_ANIM_TICKS = 16;
    public static final int THROW_PIN_END = 4;
    public static final int THROW_WINDUP_END = 7;
    public static final int THROW_RELEASE_END = 11;

    /** 投掷初速度（格/刻）与上抛补偿。 */
    public static final double THROW_SPEED = 1.18;
    public static final double THROW_UP_BIAS = 0.14;
    /** 物理参数：重力、空气阻力、反弹系数、地面摩擦、滚动摩擦、停止阈值。 */
    public static final double GRAVITY = 0.035;
    public static final double AIR_DRAG = 0.995;
    public static final double BOUNCE_RESTITUTION = 0.42;
    public static final double GROUND_FRICTION = 0.72;
    public static final double ROLL_FRICTION = 0.86;
    public static final double FLOOR_BOUNCE_SOUND_MIN = 0.10;
    public static final double STOP_SPEED = 0.035;

    /** 爆炸半径（格）、中心/边缘伤害、自伤倍率、遮挡倍率、击退力度与上抛。 */
    public static final double BLAST_RADIUS = 4.5;
    public static final float MAX_DAMAGE = 16.0F;
    public static final float MIN_DAMAGE = 2.5F;
    public static final float SELF_DAMAGE_MULT = 0.35F;
    public static final float COVER_DAMAGE_MULT = 0.40F;
    public static final double KNOCKBACK = 1.15;
    public static final double UP_LIFT = 0.42;

    /** 物品堆叠上限。 */
    public static final int MAX_STACK = 16;

    private GrenadeFeel() {
    }

    /** 引信进度 0..1。 */
    public static float fuseProgress(int ageTicks) {
        if (ageTicks <= 0) return 0.0F;
        if (ageTicks >= FUSE_TICKS) return 1.0F;
        return ageTicks / (float) FUSE_TICKS;
    }

    /** 距离爆心的线性衰减系数 0..1。 */
    public static double falloff(double distance) {
        double f = 1.0 - distance / BLAST_RADIUS;
        return Math.max(0.0, Math.min(1.0, f));
    }

    /** 距离衰减后的基础伤害（未计自伤/遮挡）。 */
    public static float damageAt(double distance, boolean self, boolean covered) {
        double f = falloff(distance);
        if (f <= 0.0) return 0.0F;
        float base = (float) (MIN_DAMAGE + (MAX_DAMAGE - MIN_DAMAGE) * Math.pow(f, 1.15));
        if (self) base *= SELF_DAMAGE_MULT;
        if (covered) base *= COVER_DAMAGE_MULT;
        return base;
    }

    /** 距离衰减后的击退速度（格/刻）。 */
    public static double knockbackAt(double distance, boolean covered) {
        double f = falloff(distance);
        if (f <= 0.0) return 0.0;
        double k = KNOCKBACK * Math.pow(f, 0.9);
        return covered ? k * 0.5 : k;
    }

    /** 落地反弹后竖直速度（速度过小则归零贴地）。 */
    public static double bounceVertical(double vy) {
        if (vy >= 0) return vy;
        double reflected = -vy * BOUNCE_RESTITUTION;
        return Math.abs(reflected) < 0.06 ? 0.0 : reflected;
    }

    /** 贴地帧的水平摩擦：依速度大小在滚动摩擦与重摩擦之间过渡。 */
    public static double groundFriction(double speed) {
        return speed < 0.10 ? GROUND_FRICTION : ROLL_FRICTION;
    }

    /** 初速度向量长度（用于离线断言投掷手感范围）。 */
    public static double throwSpeed() {
        return Math.hypot(THROW_SPEED, THROW_UP_BIAS);
    }
}
