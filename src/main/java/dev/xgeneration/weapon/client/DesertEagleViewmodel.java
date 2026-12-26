package dev.xgeneration.weapon.client;

import dev.xgeneration.weapon.DesertEagleFeel;

/**
 * 沙漠之鹰第一人称视图模型的程序化位姿采样器（纯数学，离线可断言）。
 *
 * <p>动画师接入点：所有第一人称枪模动作都经 {@link #sample} 输出到同一组通道，
 * 后续若换成 Blockbench 关键帧动画，只需替换本方法的返回值，无需改动渲染与网络代码。</p>
 *
 * <p>输出通道（视角空间，右手持枪；左手由调用方镜像 X 与 Y/Z 旋转）：</p>
 * <ul>
 *   <li>{@code tx, ty, tz}：枪模中心在视点空间的位置（格），+X 屏幕右、+Y 上、-Z 朝前；</li>
 *   <li>{@code rx, ry, rz}：枪模欧拉角（度），rx 为枪口上跳、ry 为左右偏转、rz 为侧倾；</li>
 *   <li>{@code slidePx}：套筒骨骼 {@code slide} 沿 +X 后退位移（模型像素，1 像素 = 1/16 格）。</li>
 * </ul>
 *
 * <p>节拍与 {@link DesertEagleFeel} 常量同步：开火后坐 0.5 刻到峰值、约 6 刻回位；
 * 换弹 34 刻，21–30 刻为两次拉套筒动作。</p>
 */
public final class DesertEagleViewmodel {
    /** 腰射与开镜的枪模基准位置：腰射右下角，开镜时滑套准星贴近屏幕中心。 */
    public static final float HIP_X = 0.32F;
    public static final float HIP_Y = -0.34F;
    public static final float HIP_Z = -0.58F;
    public static final float ADS_X = 0.0F;
    public static final float ADS_Y = -0.22F;
    public static final float ADS_Z = -0.50F;
    /** 腰射时的枪模朝向：枪口略向内收（ry 正为向左），枪身略内倾。 */
    public static final float HIP_YAW = 6.0F;
    public static final float HIP_ROLL = -5.0F;

    private DesertEagleViewmodel() {
    }

    /** 第一人称枪模完整位姿。 */
    public record Pose(float tx, float ty, float tz, float rx, float ry, float rz, float slidePx) {
    }

    /**
     * 采样当前帧的第一人称位姿。
     *
     * @param ads           开镜混合（0 = 腰射，1 = 完全开镜）
     * @param fireAge       距离开火经过的刻数（小于 0 表示未开火）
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

        float kick = DesertEagleFeel.recoilKickCurve(fireAge);
        float slidePx = DesertEagleFeel.SLIDE_BACK_PIXELS * DesertEagleFeel.slideCurve(fireAge);

        float tx = lerp(HIP_X, ADS_X, a);
        float ty = lerp(HIP_Y, ADS_Y, a);
        float tz = lerp(HIP_Z, ADS_Z, a);
        float rx = 0.0F;
        float ry = lerp(HIP_YAW, 0.0F, a);
        float rz = lerp(HIP_ROLL, 0.0F, a);

        // 待机呼吸：腰射时轻微起伏，开镜时收敛以保持准星稳定。
        float settle = 1.0F - 0.5F * a;
        tx += (float) Math.sin(timeSeconds * 0.17) * 0.0025F * settle;
        ty += (float) Math.sin(timeSeconds * 0.22) * 0.0035F * settle;

        // 行走摆动：八字形枪身起伏与轻微侧倾。
        float bob = w * (1.0F - 0.65F * a);
        tx += (float) Math.cos(walkPhase) * 0.010F * bob;
        ty += (float) Math.sin(walkPhase * 2.0) * 0.006F * bob;
        rx += (float) Math.cos(walkPhase * 2.0) * 0.6F * bob;
        rz += (float) Math.sin(walkPhase) * 1.4F * bob;

        // 转向滞后：枪身略微拖在视角后面。
        float swYaw = clamp(swayYaw, -5.0F, 5.0F) * (1.0F - 0.35F * a);
        float swPitch = clamp(swayPitch, -4.0F, 4.0F) * (1.0F - 0.35F * a);
        tx += swYaw * 0.0015F;
        ry += swYaw;
        rx += swPitch;

        // 开火后坐：枪模后移上跳并伴随侧倾，套筒沿导轨后退复进。
        float recoilScale = 1.0F - 0.30F * a;
        tz += kick * DesertEagleFeel.VIEWMODEL_KICK_BACK * recoilScale;
        ty += kick * 0.012F;
        rx += kick * DesertEagleFeel.VIEWMODEL_KICK_PITCH * recoilScale;
        rz += kick * 2.2F * (1.0F - 0.5F * a);

        // 换弹三段式：抬枪内倾 → 卸弹匣下沉 → 装弹匣上推 → 两次拉套筒 → 回位。
        if (reloadElapsed >= 0.0 && reloadElapsed < DesertEagleFeel.RELOAD_TICKS) {
            float p = DesertEagleFeel.reloadProgress(reloadElapsed);
            float enter = easeInOut(clamp01(p / 0.14F));
            float exit = easeInOut(clamp01((p - 0.86F) / 0.14F));
            float hold = enter * (1.0F - exit);
            tx -= 0.07F * hold;
            ty -= 0.10F * hold;
            tz -= 0.03F * hold;
            rz -= 26.0F * hold;
            rx += 9.0F * hold;
            ry += 8.0F * hold;

            float magOut = DesertEagleFeel.reloadMagOutCurve(reloadElapsed);
            ty -= 0.030F * magOut;
            rz -= 5.0F * magOut;

            float magIn = DesertEagleFeel.reloadMagInCurve(reloadElapsed);
            ty += 0.022F * magIn;
            rx -= 3.0F * magIn;

            float rack = DesertEagleFeel.reloadRackCurve(reloadElapsed);
            rz += 3.0F * rack;
            rx -= 2.5F * rack;
            slidePx += 1.7F * rack;
        }

        return new Pose(tx, ty, tz, rx, ry, rz, slidePx);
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
