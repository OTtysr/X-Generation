package dev.xgeneration.deadpool;

/**
 * 死侍武器挂架的纯动画数学（不依赖客户端类，可离线自检）。
 *
 * <p>包含界面展开/收束弹簧、悬停弹簧、挂件收纳/取用轨迹、挂点脉冲、
 * 手臂伸出权重以及拖动旋转惯性衰减。所有时间以秒为单位，保证帧率无关。</p>
 */
public final class DeadpoolRackAnim {
    /** 收纳物品飞向挂点的时长。 */
    public static final float STOW_SECONDS = 0.26F;
    /** 取用物品从挂点飞向主手的时长。 */
    public static final float DRAW_SECONDS = 0.18F;
    /** 物品到位后的挂点回弹脉冲时长。 */
    public static final float SLOT_PULSE_SECONDS = 0.35F;
    /** 界面展开弹簧：干脆迅速，微欠阻尼带极轻柔回弹。 */
    public static final float OPEN_STIFFNESS = 380.0F;
    public static final float OPEN_DAMPING = 30.0F;
    /** 界面收束弹簧：临界阻尼，松手时柔和渐隐归位不僵硬。 */
    public static final float CLOSE_STIFFNESS = 175.0F;
    public static final float CLOSE_DAMPING = 26.5F;
    /** 悬停高亮弹簧。 */
    public static final float HOVER_STIFFNESS = 280.0F;
    public static final float HOVER_DAMPING = 28.0F;

    private DeadpoolRackAnim() {}

    /** 二阶弹簧单步状态。 */
    public record Spring(float position, float velocity) {}

    /** 拖动惯性单步状态。 */
    public record Inertia(float value, float velocity) {}

    /** 按真实帧间隔推进二阶弹簧；内部细分步长，帧率无关且中途折返连续。 */
    public static Spring stepSpring(float position, float velocity, float target, float dtSec,
                                    float stiffness, float damping) {
        float dt = clamp(dtSec, 0.0F, 0.05F);
        if (dt <= 0.0F) return new Spring(position, velocity);
        float pos = position;
        float vel = velocity;
        float remaining = dt;
        while (remaining > 0.0F) {
            float step = Math.min(remaining, 0.008F);
            float acc = stiffness * (target - pos) - damping * vel;
            vel += acc * step;
            pos += vel * step;
            remaining -= step;
        }
        if (Math.abs(target - pos) < 0.0004F && Math.abs(vel) < 0.0008F) {
            return new Spring(target, 0.0F);
        }
        return new Spring(pos, vel);
    }

    /** 界面展开/收束弹簧：展开微欠阻尼，收束临界阻尼。 */
    public static Spring stepOpen(float position, float velocity, boolean opening, float dtSec) {
        return opening
            ? stepSpring(position, velocity, 1.0F, dtSec, OPEN_STIFFNESS, OPEN_DAMPING)
            : stepSpring(position, velocity, 0.0F, dtSec, CLOSE_STIFFNESS, CLOSE_DAMPING);
    }

    /** 悬停权重弹簧：让挂件抬升与高亮在帧间柔和过渡。 */
    public static Spring stepHover(float position, float velocity, float target, float dtSec) {
        return stepSpring(position, velocity, target, dtSec, HOVER_STIFFNESS, HOVER_DAMPING);
    }

    /** 拖动释放后的旋转惯性：按指数摩擦衰减，速度足够小后停止。 */
    public static Inertia stepInertia(float value, float velocity, float min, float max,
                                      float friction, float dtSec) {
        float dt = clamp(dtSec, 0.0F, 0.05F);
        if (dt <= 0.0F) return new Inertia(value, velocity);
        float decayed = velocity * (float) Math.exp(-friction * dt);
        float next = value + (velocity + decayed) * 0.5F * dt;
        if (next < min) {
            next = min;
            decayed = 0.0F;
        } else if (next > max) {
            next = max;
            decayed = 0.0F;
        }
        if (Math.abs(decayed) < 0.015F) decayed = 0.0F;
        return new Inertia(next, decayed);
    }

    public static float smoothstep(float t) {
        float u = clamp(t, 0.0F, 1.0F);
        return u * u * (3.0F - 2.0F * u);
    }

    public static float easeOutCubic(float t) {
        float u = 1.0F - clamp(t, 0.0F, 1.0F);
        return 1.0F - u * u * u;
    }

    public static float easeInOutCubic(float t) {
        float u = clamp(t, 0.0F, 1.0F);
        if (u < 0.5F) return 4.0F * u * u * u;
        float f = -2.0F * u + 2.0F;
        return 1.0F - f * f * f * 0.5F;
    }

    /** 结束段带轻微过冲回弹的缓动；overshoot 越大回弹越明显。 */
    public static float easeOutBack(float t, float overshoot) {
        float u = clamp(t, 0.0F, 1.0F);
        float c3 = overshoot + 1.0F;
        float f = u - 1.0F;
        return 1.0F + c3 * f * f * f + overshoot * f * f;
    }

    /**
     * 收纳轨迹：主手位置 → 挂点。中段向身体外侧、上方与背后绕出一段柔和弧线，
     * 避免物品直线穿过躯干；起点与终点精确对齐。
     */
    public static float[] stowPosition(float[] start, float[] end, float t) {
        float u = clamp(t, 0.0F, 1.0F);
        float p = easeInOutCubic(u);
        float arc = (float) Math.sin(Math.PI * p);
        float side = end[0] >= 0.0F ? 1.0F : -1.0F;
        float[] pos = lerp(start, end, p);
        pos[0] += side * 0.10F * arc;
        pos[1] -= 0.13F * arc;
        pos[2] += 0.20F * arc;
        return pos;
    }

    /**
     * 取用轨迹：挂点 → 主手位置。先干脆拔出，再带小弧线滑入手中；起点与终点精确对齐。
     */
    public static float[] drawPosition(float[] start, float[] end, float t) {
        float u = clamp(t, 0.0F, 1.0F);
        float p = easeOutCubic(u);
        float arc = (float) Math.sin(Math.PI * p);
        float side = start[0] >= 0.0F ? 1.0F : -1.0F;
        float[] pos = lerp(start, end, p);
        pos[0] += side * 0.08F * arc;
        pos[1] -= 0.09F * arc;
        pos[2] += 0.14F * arc;
        return pos;
    }

    /** 收纳/取用过程中的缩放：收纳由小到大带回弹，取用由大到小收束。 */
    public static float travelScale(float t, boolean draw) {
        float u = clamp(t, 0.0F, 1.0F);
        if (draw) return 1.0F - 0.30F * smoothstep(easeOutCubic(u));
        return 0.55F + 0.45F * easeOutBack(u, 1.35F);
    }

    /** 收纳/取用过程中的附加自旋角（度），与四元数插值叠加。 */
    public static float travelSpin(float t, boolean draw) {
        float remain = 1.0F - easeOutCubic(t);
        return draw ? 70.0F * remain : -85.0F * remain;
    }

    /** 收纳/取用期间主手手臂伸向挂点的权重曲线（0 → 1 → 0）。 */
    public static float armReachWeight(float t) {
        float u = clamp(t, 0.0F, 1.0F);
        float rise = smoothstep(u / 0.24F);
        float fall = 1.0F - smoothstep((u - 0.58F) / 0.42F);
        return rise * fall;
    }

    /** 悬停时挂件向外的抬升量（模型方块）。 */
    public static float hoverLift(float hover) {
        return 0.045F * smoothstep(hover);
    }

    /** 悬停时挂件的柔和呼吸缩放。 */
    public static float hoverScale(float hover, float timeSec) {
        float w = smoothstep(hover);
        return 1.0F + 0.085F * w + 0.012F * (float) Math.sin(timeSec * 5.2F) * w;
    }

    /** 物品到位后的挂点回弹脉冲（0~1），在 {@link #SLOT_PULSE_SECONDS} 内衰减到 0。 */
    public static float slotPulse(float elapsedSec) {
        if (elapsedSec <= 0.0F || elapsedSec >= SLOT_PULSE_SECONDS) return 0.0F;
        float p = elapsedSec / SLOT_PULSE_SECONDS;
        float wave = 0.5F - 0.5F * (float) Math.cos(p * Math.PI * 3.0F);
        float decay = (1.0F - p) * (1.0F - p);
        return clamp(wave * decay, 0.0F, 1.0F);
    }

    /** 角度归一化到 [-180, 180)。 */
    public static float wrapDegrees(float degrees) {
        float wrapped = degrees % 360.0F;
        if (wrapped >= 180.0F) wrapped -= 360.0F;
        if (wrapped < -180.0F) wrapped += 360.0F;
        return wrapped;
    }

    private static float[] lerp(float[] a, float[] b, float t) {
        return new float[]{
            a[0] + (b[0] - a[0]) * t,
            a[1] + (b[1] - a[1]) * t,
            a[2] + (b[2] - a[2]) * t
        };
    }

    private static float clamp(float value, float min, float max) {
        return value < min ? min : Math.min(value, max);
    }
}