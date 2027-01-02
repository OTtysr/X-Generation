package dev.xgeneration.weapon.client;

import dev.xgeneration.weapon.GrenadeFeel;

/**
 * 破片手雷第一人称位姿采样器（纯数学，离线可断言）：
 * 待机握持 → 拔保险环（ring 后拉、lever 弹开）→ 后摆蓄力 → 前挥投出 → 收手（手雷离手不可见）。
 */
public final class GrenadeViewmodel {
    public static final float IDLE_X = 0.36F;
    public static final float IDLE_Y = -0.30F;
    public static final float IDLE_Z = -0.48F;
    public static final float IDLE_RY = -8.0F;

    private GrenadeViewmodel() {
    }

    /** 第一人称手雷位姿；visible 为 false 时手雷已离手（只剩收手阶段）。 */
    public record Pose(float tx, float ty, float tz, float rx, float ry, float rz,
                       float leverPop, float ringPull, boolean visible) {
    }

    /**
     * @param throwElapsed 距投掷开始的刻数（<0 或 >= 动画总长表示未在播放投掷）
     * @param walkPhase    行走相位
     * @param walkAmount   行走幅度 0..1
     * @param swayYaw      转向滞后水平角（度）
     * @param swayPitch    转向滞后俯仰角（度）
     * @param timeSeconds  时间（秒）
     */
    public static Pose sample(double throwElapsed, float walkPhase, float walkAmount,
                              float swayYaw, float swayPitch, double timeSeconds) {
        float w = clamp01(walkAmount);
        float tx = IDLE_X;
        float ty = IDLE_Y;
        float tz = IDLE_Z;
        float rx = 0.0F;
        float ry = IDLE_RY;
        float rz = 0.0F;

        // 待机呼吸与行走摆动。
        tx += (float) Math.sin(timeSeconds * 0.19) * 0.004F;
        ty += (float) Math.sin(timeSeconds * 0.25) * 0.005F;
        tx += (float) Math.cos(walkPhase) * 0.012F * w;
        ty += (float) Math.sin(walkPhase * 2.0) * 0.010F * w;
        rz += (float) Math.sin(walkPhase) * 2.0F * w;
        float swYaw = clamp(swayYaw, -5.0F, 5.0F);
        float swPitch = clamp(swayPitch, -4.0F, 4.0F);
        tx += swYaw * 0.002F;
        ry += swYaw;
        rx += swPitch;

        float leverPop = 0.0F;
        float ringPull = 0.0F;
        boolean visible = true;

        if (throwElapsed >= 0.0 && throwElapsed < GrenadeFeel.THROW_ANIM_TICKS) {
            // 阶段关键锚点统一提取，保证 1→2→3→4 四段首尾连续无坐标跳变。
            float pinX = tx - 0.05F;
            float pinY = ty + 0.06F;
            float pinZ = tz - 0.03F;
            float pinRz = rz - 10.0F;

            float windX = tx + 0.12F;
            float windY = ty + 0.10F;
            float windZ = tz + 0.10F;
            float windRx = rx - 18.0F;
            float windRy = ry + 18.0F;
            float windRz = rz + 16.0F;

            if (throwElapsed < GrenadeFeel.THROW_PIN_END) {
                // 阶段 1：拔保险环——手雷微微抬向镜头，拉环后拉、保险柄弹开。
                float p = smooth((float) (throwElapsed / GrenadeFeel.THROW_PIN_END));
                tx = lerp(tx, pinX, p);
                ty = lerp(ty, pinY, p);
                tz = lerp(tz, pinZ, p);
                rz = lerp(rz, pinRz, p);
                ringPull = smooth(clamp01((float) ((throwElapsed - 0.4) / 3.2)));
                leverPop = smooth(clamp01((float) ((throwElapsed - 1.0) / 2.8)));
            } else if (throwElapsed < GrenadeFeel.THROW_WINDUP_END) {
                // 阶段 2：后摆蓄力——从拔环终点平滑拉向右后上方。
                float p = smooth((float) ((throwElapsed - GrenadeFeel.THROW_PIN_END)
                    / (GrenadeFeel.THROW_WINDUP_END - GrenadeFeel.THROW_PIN_END)));
                ringPull = 1.0F;
                leverPop = 1.0F;
                tx = lerp(pinX, windX, p);
                ty = lerp(pinY, windY, p);
                tz = lerp(pinZ, windZ, p);
                rx = lerp(rx, windRx, p);
                ry = lerp(ry, windRy, p);
                rz = lerp(pinRz, windRz, p);
            } else if (throwElapsed < GrenadeFeel.THROW_RELEASE_END) {
                // 阶段 3：前挥投出——从后摆顶点利落甩臂前抛（ease-out 爆发感）。
                float raw = clamp01((float) ((throwElapsed - GrenadeFeel.THROW_WINDUP_END)
                    / (GrenadeFeel.THROW_RELEASE_END - GrenadeFeel.THROW_WINDUP_END)));
                float p = 1.0F - (1.0F - raw) * (1.0F - raw);
                ringPull = 1.0F;
                leverPop = 1.0F;
                tx = lerp(windX, 0.16F, p);
                ty = lerp(windY, -0.02F, p);
                tz = lerp(windZ, -0.90F, p);
                rx = lerp(windRx, 55.0F, p);
                ry = lerp(windRy, -16.0F, p);
                rz = lerp(windRz, -22.0F, p);
                visible = raw < 0.72F;
            } else {
                // 阶段 4：收手跟随——手雷已离手，等待冷却后自然回位。
                float p = smooth((float) ((throwElapsed - GrenadeFeel.THROW_RELEASE_END)
                    / (GrenadeFeel.THROW_ANIM_TICKS - GrenadeFeel.THROW_RELEASE_END)));
                leverPop = 1.0F;
                float e = 1.0F - p;
                tx = lerp(IDLE_X, 0.42F, e);
                ty = lerp(IDLE_Y, -0.44F, e);
                tz = lerp(IDLE_Z, -0.40F, e);
                rx = lerp(-6.0F, 0.0F, p);
                rz = lerp(-14.0F, 0.0F, p);
                visible = false;
            }
        }
        return new Pose(tx, ty, tz, rx, ry, rz, leverPop, ringPull, visible);
    }

    private static float smooth(float t) {
        float c = clamp01(t);
        return c * c * (3.0F - 2.0F * c);
    }

    private static float clamp01(float value) {
        return Math.max(0.0F, Math.min(1.0F, value));
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    private static float lerp(float from, float to, float t) {
        return from + (to - from) * t;
    }
}
