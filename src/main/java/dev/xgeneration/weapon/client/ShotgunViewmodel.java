package dev.xgeneration.weapon.client;

import dev.xgeneration.weapon.ShotgunFeel;

/**
 * 泵动霰弹枪第一人称视图模型的程序化位姿采样器（纯数学，离线可断言）。
 *
 * <p>输出通道（视角空间，右手持枪；左手由调用方镜像 X 与 Y/Z 旋转）：</p>
 * <ul>
 *   <li>{@code tx, ty, tz}：枪模中心在视点空间的位置（格），+X 屏幕右、+Y 上、-Z 朝前；</li>
 *   <li>{@code rx, ry, rz}：枪模欧拉角（度），rx 为枪口上跳、ry 为左右偏转、rz 为侧倾；</li>
 *   <li>{@code pumpPx}：护木骨骼 {@code pump} 沿 +X 向后拉动的位移（模型像素）。</li>
 * </ul>
 *
 * <p>节拍与 {@link ShotgunFeel} 常量同步：开火后坐 0.5 刻到峰值，随后 4–12 刻泵动上膛；
 * 逐发装填每个 12 刻周期抬枪内倾并塞入一发。</p>
 */
public final class ShotgunViewmodel {
    /** 腰射与抵肩瞄准的枪模基准位置。 */
    public static final float HIP_X = 0.26F;
    public static final float HIP_Y = -0.40F;
    public static final float HIP_Z = -0.84F;
    public static final float ADS_X = 0.0F;
    public static final float ADS_Y = -0.115F;
    public static final float ADS_Z = -0.62F;
    /** 腰射时的枪模朝向：枪口略向内收，枪身略内倾。 */
    public static final float HIP_YAW = 5.0F;
    public static final float HIP_ROLL = -4.0F;

    private ShotgunViewmodel() {
    }

    /** 第一人称枪模完整位姿。 */
    public record Pose(float tx, float ty, float tz, float rx, float ry, float rz, float pumpPx) {
    }

    /**
     * 采样当前帧的第一人称位姿。
     *
     * @param ads           抵肩瞄准混合（0 = 腰射，1 = 完全抵肩）
     * @param fireAge       距离开火经过的刻数（小于 0 表示未开火），同时驱动后坐与泵动
     * @param reloadElapsed 当前这一发装填周期已进行的刻数（小于 0 表示未在装填）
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

        float kick = ShotgunFeel.recoilKickCurve(fireAge);
        float pumpPx = ShotgunFeel.PUMP_BACK_PIXELS * ShotgunFeel.pumpCurve(fireAge);

        float tx = lerp(HIP_X, ADS_X, a);
        float ty = lerp(HIP_Y, ADS_Y, a);
        float tz = lerp(HIP_Z, ADS_Z, a);
        float rx = 0.0F;
        float ry = lerp(HIP_YAW, 0.0F, a);
        float rz = lerp(HIP_ROLL, 0.0F, a);

        // 待机呼吸：长枪更沉，摆动幅度略小于手枪。
        float settle = 1.0F - 0.5F * a;
        tx += (float) Math.sin(timeSeconds * 0.17) * 0.0024F * settle;
        ty += (float) Math.sin(timeSeconds * 0.22) * 0.0034F * settle;

        // 行走摆动：长枪的枪口随步伐轻微起伏。
        float bob = w * (1.0F - 0.65F * a);
        tx += (float) Math.cos(walkPhase) * 0.012F * bob;
        ty += (float) Math.sin(walkPhase * 2.0) * 0.007F * bob;
        rx += (float) Math.cos(walkPhase * 2.0) * 0.7F * bob;
        rz += (float) Math.sin(walkPhase) * 1.3F * bob;

        // 转向滞后：枪身略微拖在视角后面。
        float swYaw = clamp(swayYaw, -5.0F, 5.0F) * (1.0F - 0.35F * a);
        float swPitch = clamp(swayPitch, -4.0F, 4.0F) * (1.0F - 0.35F * a);
        tx += swYaw * 0.0015F;
        ry += swYaw;
        rx += swPitch;

        // 开火后坐：沉重的一记后座，整枪后退上跳。
        float recoilScale = 1.0F - 0.30F * a;
        tz += kick * ShotgunFeel.VIEWMODEL_KICK_BACK * recoilScale;
        ty += kick * 0.016F;
        rx += kick * ShotgunFeel.VIEWMODEL_KICK_PITCH * recoilScale;
        rz += kick * 3.2F * (1.0F - 0.5F * a);
        // 泵动护木回拉时整枪被向后带一下（反作用力）。
        tz += pumpPx * 0.006F;
        rx += pumpPx * 0.35F;
        rz -= pumpPx * 0.45F;

        // 逐发装填：每个 12 刻周期抬枪内倾、塞壳上推、回正。
        if (reloadElapsed >= 0.0 && reloadElapsed < ShotgunFeel.SHELL_LOAD_TICKS) {
            float hold = ShotgunFeel.shellHoldCurve(reloadElapsed);
            float insert = ShotgunFeel.shellInsertCurve(reloadElapsed);
            tx -= 0.06F * hold;
            ty -= 0.075F * hold;
            tz -= 0.02F * hold;
            rz -= 16.0F * hold;
            rx += 6.0F * hold;
            ry += 6.0F * hold;
            ty += 0.018F * insert;
            rx -= 2.5F * insert;
        }

        return new Pose(tx, ty, tz, rx, ry, rz, pumpPx);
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
}
