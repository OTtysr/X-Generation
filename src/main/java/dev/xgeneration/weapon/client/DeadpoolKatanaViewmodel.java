package dev.xgeneration.weapon.client;

import dev.xgeneration.weapon.DeadpoolKatanaFeel;

/**
 * 死侍武士刀第一人称程序化位姿采样器（纯数学，支持左右手独立挥砍与三段连招）。
 *
 * <p>输出为右手视角空间位姿（+X 右、+Y 上、-Z 前）；左手渲染时由调用方对 {@code tx, ry, rz} 乘 {@code -1} 镜像。</p>
 */
public final class DeadpoolKatanaViewmodel {
    public static final float GUARD_X = 0.50F;
    public static final float GUARD_Y = -0.46F;
    public static final float GUARD_Z = -0.66F;
    public static final float GUARD_RX = -20.0F;
    public static final float GUARD_RY = 14.0F;
    public static final float GUARD_RZ = 18.0F;

    private DeadpoolKatanaViewmodel() {}

    public record Pose(float tx, float ty, float tz, float rx, float ry, float rz) {}

    public static Pose sample(boolean dualWield, double swingAge, int comboStep,
                              float walkPhase, float walkAmount, float swayYaw, float swayPitch,
                              double timeSeconds, float phaseOffset) {
        float w = clamp01(walkAmount);
        float tx = dualWield ? GUARD_X + 0.03F : GUARD_X;
        float ty = dualWield ? GUARD_Y - 0.02F : GUARD_Y;
        float tz = GUARD_Z;
        float rx = GUARD_RX;
        float ry = GUARD_RY;
        float rz = dualWield ? GUARD_RZ + 4.0F : GUARD_RZ;

        // 细腻呼吸起伏（左右手带相位差，避免双刀像镜像木偶同步上下）。
        tx += (float) Math.sin(timeSeconds * 1.45 + phaseOffset) * 0.004F;
        ty += (float) Math.sin(timeSeconds * 2.10 + phaseOffset) * 0.006F;
        rz += (float) Math.cos(timeSeconds * 1.45 + phaseOffset) * 0.9F;

        // 奔跑/行走摆动：八字形挥刀步态。
        tx += (float) Math.cos(walkPhase + phaseOffset * 0.5F) * 0.018F * w;
        ty += (float) Math.sin(walkPhase * 2.0 + phaseOffset) * 0.012F * w;
        rx += (float) Math.cos(walkPhase * 2.0) * 1.4F * w;
        rz += (float) Math.sin(walkPhase) * 2.4F * w;

        // 鼠标转向惯性滞后。
        float swYaw = clamp(swayYaw, -5.0F, 5.0F);
        float swPitch = clamp(swayPitch, -4.0F, 4.0F);
        tx += swYaw * 0.003F;
        ry += swYaw * 1.35F;
        rx += swPitch * 1.20F;
        rz -= swYaw * 0.75F;

        // 三段挥砍动画：0 = 上斜劈，1 = 反手上挑，2 = 横扫重斩。
        if (swingAge >= 0.0 && swingAge < DeadpoolKatanaFeel.SWING_DURATION_TICKS) {
            float arc = DeadpoolKatanaFeel.slashArcProgress(swingAge);
            float env = DeadpoolKatanaFeel.swingEnvelope(swingAge);
            int step = DeadpoolKatanaFeel.clampCombo(comboStep);
            if (step == 0) {
                // 斜向下劈：从右上方斜斩向左下方
                tx += -0.64F * arc;
                ty += 0.14F * env - 0.30F * Math.max(0.0F, arc);
                tz += -0.26F * env;
                rx += -86.0F * arc - 14.0F * env;
                ry += 56.0F * arc;
                rz += 50.0F * arc + 12.0F * env;
            } else if (step == 1) {
                // 反手斜上挑：低位内收后疾速反手挑向外上方
                tx += -0.46F * env + 0.52F * Math.max(0.0F, arc);
                ty += -0.22F * env + 0.42F * Math.max(0.0F, arc);
                tz += -0.24F * env;
                rx += -62.0F * env + 26.0F * arc;
                ry += 48.0F * env - 68.0F * Math.max(0.0F, arc);
                rz += -82.0F * env - 18.0F * arc;
            } else {
                // 第三段横斩终结：刀身横平大幅度掠过整个视野
                tx += -0.82F * arc;
                ty += 0.04F * env;
                tz += -0.34F * env;
                rx += -74.0F * env - 16.0F * arc;
                ry += 84.0F * arc;
                rz += 86.0F * env;
            }
        }

        return new Pose(tx, ty, tz, rx, ry, rz);
    }

    private static float clamp01(float v) {
        return Math.max(0.0F, Math.min(1.0F, v));
    }

    private static float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }
}
