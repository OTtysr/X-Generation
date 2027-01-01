package dev.xgeneration.weapon.client;

import dev.xgeneration.weapon.GatlingFeel;

/**
 * 加特林第一人称视图模型的程序化位姿采样器（纯数学，离线可断言）。
 *
 * <p>输出通道与沙漠之鹰一致（视角空间，右手持枪，左手由调用方镜像 X 与 Y/Z 旋转）：
 * tx/ty/tz 为枪模中心位置（格），rx/ry/rz 为欧拉角（度）。六管旋转由调用方直接写入
 * {@code rotor.xRot}，转速来自服务端同步的 {@code spin}。</p>
 */
public final class GatlingViewmodel {
    /** 腰射与瞄准基准位置。 */
    public static final float HIP_X = 0.42F;
    public static final float HIP_Y = -0.33F;
    public static final float HIP_Z = -0.72F;
    public static final float ADS_X = 0.0F;
    public static final float ADS_Y = -0.20F;
    public static final float ADS_Z = -0.64F;
    public static final float HIP_YAW = 7.0F;
    public static final float HIP_ROLL = -6.0F;

    private GatlingViewmodel() {
    }

    /** 第一人称枪模完整位姿。 */
    public record Pose(float tx, float ty, float tz, float rx, float ry, float rz) {
    }

    /**
     * 采样当前帧位姿。
     *
     * @param ads           瞄准混合（0 腰射 → 1 瞄准）
     * @param fireAge       距最近一发射击的刻数（<0 表示最近未射击）
     * @param reloadElapsed 换弹已进行刻数（<0 表示未换弹）
     * @param walkPhase     行走相位
     * @param walkAmount    行走幅度 0..1
     * @param swayYaw       转向滞后水平角（度）
     * @param swayPitch     转向滞后俯仰角（度）
     * @param spin          当前转速 0..1
     * @param overheat      过热震动强度 0..1
     * @param timeSeconds   时间（秒）
     */
    public static Pose sample(float ads, double fireAge, double reloadElapsed,
                              float walkPhase, float walkAmount, float swayYaw, float swayPitch,
                              float spin, float overheat, double timeSeconds) {
        float a = clamp01(ads);
        float w = clamp01(walkAmount);
        float s = clamp01(spin);
        float oh = clamp01(overheat);

        float tx = lerp(HIP_X, ADS_X, a);
        float ty = lerp(HIP_Y, ADS_Y, a);
        float tz = lerp(HIP_Z, ADS_Z, a);
        float rx = 0.0F;
        float ry = lerp(HIP_YAW, 0.0F, a);
        float rz = lerp(HIP_ROLL, 0.0F, a);

        // 待机呼吸：腰射轻微起伏，瞄准收敛。
        float settle = 1.0F - 0.55F * a;
        tx += (float) Math.sin(timeSeconds * 0.19) * 0.0032F * settle;
        ty += (float) Math.sin(timeSeconds * 0.24) * 0.0042F * settle;

        // 行走摆动。
        float bob = w * (1.0F - 0.62F * a);
        tx += (float) Math.cos(walkPhase) * 0.012F * bob;
        ty += (float) Math.sin(walkPhase * 2.0) * 0.008F * bob;
        rx += (float) Math.cos(walkPhase * 2.0) * 0.7F * bob;
        rz += (float) Math.sin(walkPhase) * 1.7F * bob;

        // 转向滞后。
        float swYaw = clamp(swayYaw, -5.0F, 5.0F) * (1.0F - 0.35F * a);
        float swPitch = clamp(swayPitch, -4.0F, 4.0F) * (1.0F - 0.35F * a);
        tx += swYaw * 0.0018F;
        ry += swYaw;
        rx += swPitch;

        // 枪管高速旋转带来的持续微震，转速越高越明显。
        float spinShake = s * (1.0F - 0.45F * a);
        tx += (float) Math.sin(timeSeconds * 41.0) * 0.0022F * spinShake;
        ty += (float) Math.sin(timeSeconds * 53.0 + 1.3) * 0.0020F * spinShake;
        rz += (float) Math.sin(timeSeconds * 47.0 + 0.4) * 0.9F * spinShake;

        // 开火后坐：枪体后移上跳并带一点侧倾。
        float kick = GatlingFeel.recoilKickCurve(fireAge);
        float recoilScale = (1.0F - 0.30F * a) * (0.65F + 0.35F * s);
        tz += kick * GatlingFeel.VIEWMODEL_KICK_BACK * recoilScale;
        ty += kick * 0.010F * recoilScale;
        rx += kick * GatlingFeel.VIEWMODEL_KICK_PITCH * recoilScale;
        rz += kick * 1.6F * (1.0F - 0.5F * a);

        // 过热抖动：枪身高频颤抖并上抬。
        if (oh > 0.001F) {
            rx += (float) Math.sin(timeSeconds * 61.0) * 1.6F * oh;
            rz += (float) Math.sin(timeSeconds * 73.0 + 0.9) * 2.2F * oh;
            ty += (float) Math.sin(timeSeconds * 67.0) * 0.010F * oh;
            rx += 3.2F * oh;
        }

        // 换弹三段式：收枪降速 → 换弹箱下沉 → 压弹链上顶 → 回位。
        if (reloadElapsed >= 0.0 && reloadElapsed < GatlingFeel.RELOAD_TICKS) {
            float p = GatlingFeel.reloadProgress(reloadElapsed);
            float enter = easeInOut(clamp01(p / 0.16F));
            float exit = easeInOut(clamp01((p - 0.84F) / 0.16F));
            float hold = enter * (1.0F - exit);
            tx -= 0.09F * hold;
            ty -= 0.14F * hold;
            tz -= 0.05F * hold;
            rz -= 24.0F * hold;
            rx += 9.0F * hold;
            ry += 7.0F * hold;

            float box = GatlingFeel.reloadBoxCurve(reloadElapsed);
            ty -= 0.045F * box;
            rz -= 8.0F * box;

            float belt = GatlingFeel.reloadBeltCurve(reloadElapsed);
            ty += 0.028F * belt;
            rx -= 3.5F * belt;
            rz += 3.0F * belt;
        }

        return new Pose(tx, ty, tz, rx, ry, rz);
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
