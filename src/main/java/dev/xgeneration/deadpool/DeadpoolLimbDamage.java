package dev.xgeneration.deadpool;

import net.minecraft.util.Mth;

/**
 * 死侍肢体破坏表现的纯计算逻辑：把服务端同步的肢体血量换算成损伤阶段、伤口强度、残肢长度、骨骼外露与平滑恢复速度。
 *
 * <p>视觉损伤值取 {@code 1 - hp / max}，与服务端血量同源，但用独立的时间平滑量驱动外观，
 * 使受伤即时显现、再生时伤口与断端缓慢逐步填回，而不随每 3 秒 1 点的离散回血瞬间跳变。
 * 进入 {@link #SEVERED} 阶段后，四肢不再只是贴着伤口的完整肢体，而是真正从断口处缺失下半段并露出血肉断面与骨骼。
 */
public final class DeadpoolLimbDamage {
    /** 开始出现撕裂伤口的损伤阈值。 */
    public static final float TORN = 0.12F;
    /** 进入重度破损（露出血肉/断面）的损伤阈值。 */
    public static final float MANGLED = 0.42F;
    /** 四肢进入断肢/残端状态的损伤阈值（对应血量上限的 28%）。 */
    public static final float SEVERED = 0.72F;
    /** 断肢最短保留长度比例（相对完整手臂/腿）。 */
    public static final float MIN_STUMP = 0.32F;
    /** 受伤时视觉损伤上升速度（每秒）。 */
    public static final float DAMAGE_RATE = 2.4F;
    /** 常规被动再生时视觉损伤回落速度（每秒）。 */
    public static final float REGEN_RATE = 0.16F;
    /** 一技能定向快修时视觉损伤回落速度（每秒）。 */
    public static final float FAST_HEAL_RATE = 0.62F;

    private DeadpoolLimbDamage() {}

    /** 返回损伤等级：0 完好、1 撕裂、2 重度破损、3 断肢/严重毁损。 */
    public static int stageOf(float damage) {
        float d = Mth.clamp(damage, 0.0F, 1.0F);
        if (d >= SEVERED) return 3;
        if (d >= MANGLED) return 2;
        if (d >= TORN) return 1;
        return 0;
    }

    /** 返回伤口贴图层级（1~4），比损伤等级高一档，使断肢阶段使用最密集的破坏贴图。 */
    public static int tierOf(float damage) {
        return stageOf(damage) + 1;
    }

    /** 该肢体在当前视觉损伤下是否已经真实断离（仅四肢）。 */
    public static boolean isSevered(Deadpool.Limb limb, float damage) {
        return isExtremity(limb) && Mth.clamp(damage, 0.0F, 1.0F) >= SEVERED;
    }

    /** 肢体进入断离状态对应的服务端血量阈值。 */
    public static float severedHp(float maxHp) {
        return (1.0F - SEVERED) * maxHp;
    }

    /**
     * 单步推进视觉损伤值，向目标血量对应的损伤值平滑靠拢。
     *
     * @param current     当前视觉损伤值（0~1）
     * @param target      当前血量对应的目标损伤值（0~1）
     * @param dtSec       帧间隔（秒）
     * @param fastHealing 该肢体是否处于一技能定向快修
     * @return 推进后的视觉损伤值
     */
    public static float stepVisual(float current, float target, float dtSec, boolean fastHealing) {
        float cur = Mth.clamp(current, 0.0F, 1.0F);
        float dst = Mth.clamp(target, 0.0F, 1.0F);
        if (dtSec <= 0.0F || Math.abs(dst - cur) < 1.0e-4F) return dst;
        float rate = dst > cur ? DAMAGE_RATE : (fastHealing ? FAST_HEAL_RATE : REGEN_RATE);
        float step = rate * Math.min(dtSec, 0.1F);
        return dst > cur ? Math.min(dst, cur + step) : Math.max(dst, cur - step);
    }

    /** 四肢在断肢阶段的保留长度比例；头与躯干永不缩短。随恢复从残端比例平滑长回 1.0。 */
    public static float stumpFactor(Deadpool.Limb limb, float damage) {
        if (!isExtremity(limb) || damage <= SEVERED) return 1.0F;
        float t = Mth.clamp((damage - SEVERED) / (1.0F - SEVERED), 0.0F, 1.0F);
        return 1.0F - (1.0F - MIN_STUMP) * t;
    }

    /** 断端血肉截面是否可见，以及随恢复淡出的透明度（0~1）。 */
    public static float stumpAlpha(Deadpool.Limb limb, float damage) {
        if (!isExtremity(limb) || damage <= SEVERED) return 0.0F;
        return Mth.clamp((damage - SEVERED) / (1.0F - SEVERED), 0.0F, 1.0F);
    }

    /** 断口处白骨外露强度（0~1）：断离瞬间开始露出，随血肉再生逐渐收口并被包裹。 */
    public static float boneExposure(Deadpool.Limb limb, float damage) {
        if (!isExtremity(limb) || damage <= SEVERED) return 0.0F;
        float t = Mth.clamp((damage - SEVERED) / (1.0F - SEVERED), 0.0F, 1.0F);
        // 轻度过线时骨头仅微微露出，损伤越深白骨越明显；再生时按相反顺序收回。
        return Mth.sqrt(t);
    }

    /** 伤口叠加层的可见度（0~1），在阈值附近平滑淡入淡出。 */
    public static float woundAlpha(float damage) {
        float d = Mth.clamp(damage, 0.0F, 1.0F);
        if (d <= TORN * 0.5F) return 0.0F;
        return Mth.clamp((d - TORN * 0.5F) / (TORN * 0.5F), 0.0F, 1.0F);
    }

    /** 手臂与腿支持断肢缩短，头与躯干以血肉破损表现。 */
    public static boolean isExtremity(Deadpool.Limb limb) {
        return limb == Deadpool.Limb.LEFT_ARM || limb == Deadpool.Limb.RIGHT_ARM
            || limb == Deadpool.Limb.LEFT_LEG || limb == Deadpool.Limb.RIGHT_LEG;
    }

    /** 是否为手臂肢体。 */
    public static boolean isArm(Deadpool.Limb limb) {
        return limb == Deadpool.Limb.LEFT_ARM || limb == Deadpool.Limb.RIGHT_ARM;
    }

    /** 是否为腿部肢体。 */
    public static boolean isLeg(Deadpool.Limb limb) {
        return limb == Deadpool.Limb.LEFT_LEG || limb == Deadpool.Limb.RIGHT_LEG;
    }

    /** 模型局部坐标中肢体从肩/髋枢轴到末端的总长度（玩家模型像素）；头与躯干返回 0。 */
    public static float limbLength(Deadpool.Limb limb) {
        if (isArm(limb)) return 10.0F;
        if (isLeg(limb)) return 12.0F;
        return 0.0F;
    }

    /** 返回指定左右侧的手臂肢体。 */
    public static Deadpool.Limb armLimb(boolean right) {
        return right ? Deadpool.Limb.RIGHT_ARM : Deadpool.Limb.LEFT_ARM;
    }

    /** 返回指定左右侧的腿部肢体。 */
    public static Deadpool.Limb legLimb(boolean right) {
        return right ? Deadpool.Limb.RIGHT_LEG : Deadpool.Limb.LEFT_LEG;
    }
}
