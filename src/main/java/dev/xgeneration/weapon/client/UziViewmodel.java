package dev.xgeneration.weapon.client;

import dev.xgeneration.weapon.UziFeel;

/**
 * 乌兹冲锋枪第一人称视图模型的程序化位姿采样器（纯数学，离线可断言）。
 *
 * <p>输出通道（视角空间，右手持枪；左手由调用方镜像 X 与 Y/Z 旋转）：</p>
 * <ul>
 *   <li>{@code tx, ty, tz}：枪模中心在视点空间的位置（格），+X 屏幕右、+Y 上、-Z 朝前；</li>
 *   <li>{@code rx, ry, rz}：枪模欧拉角（度），rx 为枪口上跳、ry 为左右偏转、rz 为侧倾；</li>
 *   <li>{@code magDownPx}：弹匣骨骼 {@code magazine} 向下退出弹匣井的位移（模型像素）。</li>
 * </ul>
 *
 * <p>节拍与 {@link UziFeel} 常量同步：连射后坐 0.35 刻到峰值；换弹 42 刻，
 * 2–27 刻退/推弹匣，29–37 刻拉机柄。</p>
 */
public final class UziViewmodel {
    /** 腰射与开镜的枪模基准位置：腰射右下角，开镜时枪身准星贴近屏幕中心。 */
    public static final float HIP_X = 0.28F;
    public static final float HIP_Y = -0.36F;
    public static final float HIP_Z = -0.66F;
    public static final float ADS_X = 0.0F;
    public static final float ADS_Y = -0.29F;
    public static final float ADS_Z = -0.50F;
    /** 腰射时的枪模朝向：枪口略向内收，枪身略内倾。 */
    public static final float HIP_YAW = 6.0F;
    public static final float HIP_ROLL = -5.0F;

    private UziViewmodel() {
    }

    /** 第一人称枪模完整位姿。 */
    public record Pose(float tx, float ty, float tz, float rx, float ry, float rz, float magDownPx) {
    }

    /**
     * 采样当前帧的第一人称位姿。
     *
     * @param ads           开镜混合（0 = 腰射，1 = 完全开镜）
     * @param fireAge       距最近一次开火经过的刻数（小于 0 表示未开火）
     * @param reloadElapsed 换弹已进行刻数（小于 0 表示未换弹）
     * @param walkPhase     行走摆动相位（弧度）
     * @param walkAmount    行走摆动幅度（0..1）
     * @param swayYaw       转向滞后的水平角（度）
     * @param swayPitch     转向滞后的俯仰角（度）
     * @param timeSeconds   现实/游戏时间（秒），驱动待机呼吸
     */
    public static Pose sample(float ads, double fireAge, double reloadElapsed,
                              float walkPhase, float walkAmount, float swayYaw, float swayPitch,
                              double timeSeconds) {
        float a = clamp01(ads);
        float w = clamp01(walkAmount);

        float kick = UziFeel.recoilKickCurve(fireAge);
        float magDownPx = UziFeel.MAG_DROP_PIXELS * UziFeel.reloadMagDropCurve(reloadElapsed);

        float tx = lerp(HIP_X, ADS_X, a);
        float ty = lerp(HIP_Y, ADS_Y, a);
        float tz = lerp(HIP_Z, ADS_Z, a);
        float rx = 0.0F;
        float ry = lerp(HIP_YAW, 0.0F, a);
        float rz = lerp(HIP_ROLL, 0.0F, a);

        // 待机呼吸：腰射时轻微起伏，开镜时收敛以保持准星稳定。
        float settle = 1.0F - 0.5F * a;
        tx += (float) Math.sin(timeSeconds * 0.17) * 0.0028F * settle;
        ty += (float) Math.sin(timeSeconds * 0.22) * 0.0038F * settle;

        // 行走摆动：八字形枪身起伏与轻微侧倾。
        float bob = w * (1.0F - 0.65F * a);
        tx += (float) Math.cos(walkPhase) * 0.011F * bob;
        ty += (float) Math.sin(walkPhase * 2.0) * 0.0065F * bob;
        rx += (float) Math.cos(walkPhase * 2.0) * 0.6F * bob;
        rz += (float) Math.sin(walkPhase) * 1.4F * bob;

        // 转向滞后：枪身略微拖在视角后面。
        float swYaw = clamp(swayYaw, -5.0F, 5.0F) * (1.0F - 0.35F * a);
        float swPitch = clamp(swayPitch, -4.0F, 4.0F) * (1.0F - 0.35F * a);
        tx += swYaw * 0.0015F;
        ry += swYaw;
        rx += swPitch;

        // 开火后坐：枪模后移上跳并伴随侧倾（连射时逐发叠加视觉抖动）。
        float recoilScale = 1.0F - 0.30F * a;
        tz += kick * UziFeel.VIEWMODEL_KICK_BACK * recoilScale;
        ty += kick * 0.010F;
        rx += kick * UziFeel.VIEWMODEL_KICK_PITCH * recoilScale;
        rz += kick * 1.8F * (1.0F - 0.5F * a);

        // 换弹三段式：抬枪内倾 → 退弹匣 → 推新弹匣 → 拉机柄 → 回位。
        if (reloadElapsed >= 0.0 && reloadElapsed < UziFeel.RELOAD_TICKS) {
            float p = UziFeel.reloadProgress(reloadElapsed);
            float enter = easeInOut(clamp01(p / 0.12F));
            float exit = easeInOut(clamp01((p - 0.86F) / 0.14F));
            float hold = enter * (1.0F - exit);
            tx -= 0.08F * hold;
            ty -= 0.10F * hold;
            tz -= 0.02F * hold;
            rz -= 24.0F * hold;
            rx += 9.0F * hold;
            ry += 8.0F * hold;

            float drop = UziFeel.reloadMagDropCurve(reloadElapsed);
            ty -= 0.025F * drop;
            rz -= 4.0F * drop;

            float rack = UziFeel.reloadRackCurve(reloadElapsed);
            rz += 3.5F * rack;
            rx -= 3.0F * rack;
            tz += 0.018F * rack;
            ry += 1.5F * rack;
        }

        return new Pose(tx, ty, tz, rx, ry, rz, magDownPx);
    }

    private static float lerp(float from, float to, float t) {
        return from + (to - from) * t;
    }

    private static float clamp01(float value) {
        return Math.max(0.0F, Math.min(1.0F, value));
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    private static float easeInOut(float t) {
        float c = clamp01(t);
        return c * c * (3.0F - 2.0F * c);
    }
}
