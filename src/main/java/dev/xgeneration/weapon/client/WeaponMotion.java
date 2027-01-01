package dev.xgeneration.weapon.client;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;

/**
 * 武器第一人称通用逐帧平滑器：用真实渲染帧间隔（{@link System#nanoTime()}）驱动
 * 开镜混合、鼠标转向惯性、行走摆动、切枪抬起与相机后坐力回正，彻底消除 20Hz 刻步进卡顿。
 */
final class WeaponMotion {
    private long lastFrameNanos;
    private long lastCameraNanos;
    private float adsBlend;
    private float equipBlend = 1.0F;
    private float walkPhase;
    private float walkAmount;
    private float swayYaw;
    private float swayPitch;
    private float prevYaw;
    private float prevPitch;
    private boolean hasPrevView;

    // 相机后坐力逐帧平滑通道（将瞬间冲击拆成极快顺滑上抬 + 连续帧回正）
    private float pendingKickPitch;
    private float pendingKickYaw;
    private float recoverRemaining;
    private float recoverDurationSec;
    private long recoverStartNanos;

    void reset() {
        lastFrameNanos = 0L;
        lastCameraNanos = 0L;
        adsBlend = 0.0F;
        equipBlend = 1.0F;
        walkPhase = 0.0F;
        walkAmount = 0.0F;
        swayYaw = 0.0F;
        swayPitch = 0.0F;
        hasPrevView = false;
        pendingKickPitch = 0.0F;
        pendingKickYaw = 0.0F;
        recoverRemaining = 0.0F;
        recoverDurationSec = 0.0F;
        recoverStartNanos = 0L;
    }

    /** 切出武器时触发一次干脆的抬枪过渡。 */
    void triggerEquip() {
        equipBlend = 0.0F;
    }

    /** 推进单帧第一人称运动状态；同一渲染帧内重复调用（如 ComputeFov + RenderHand）自动去重。 */
    float stepFrame(LocalPlayer player, boolean holding, boolean wantAds, float adsInRate, float adsOutRate) {
        long now = System.nanoTime();
        if (lastFrameNanos == 0L) {
            lastFrameNanos = now;
            if (player != null) {
                prevYaw = player.getYRot();
                prevPitch = player.getXRot();
                hasPrevView = holding;
            }
            return 0.0F;
        }
        long diff = now - lastFrameNanos;
        if (diff < 500_000L) return 0.0F;
        lastFrameNanos = now;
        float dt = Mth.clamp(diff / 1_000_000_000.0F, 0.0F, 0.05F);

        float targetAds = holding && wantAds ? 1.0F : 0.0F;
        adsBlend = damp(adsBlend, targetAds, wantAds ? adsInRate : adsOutRate, dt);
        if (Math.abs(adsBlend - targetAds) < 0.0005F) adsBlend = targetAds;

        equipBlend = damp(equipBlend, holding ? 1.0F : 0.0F, 18.0F, dt);
        if (equipBlend > 0.999F) equipBlend = 1.0F;

        if (player != null && holding) {
            double speed = player.getDeltaMovement().horizontalDistance();
            float targetWalk = player.onGround() ? (float) Math.min(1.0, speed / 0.18) : 0.0F;
            walkAmount = damp(walkAmount, targetWalk, 14.0F, dt);
            walkPhase += dt * (float) (7.0 + speed * 28.0);

            float yaw = player.getYRot();
            float pitch = player.getXRot();
            if (hasPrevView) {
                float safeDt = Math.max(dt, 0.004F);
                float dYaw = Mth.wrapDegrees(yaw - prevYaw);
                float dPitch = pitch - prevPitch;
                float targetSwayYaw = Mth.clamp(-(dYaw / safeDt) * 0.011F, -4.5F, 4.5F);
                float targetSwayPitch = Mth.clamp(-(dPitch / safeDt) * 0.010F, -3.5F, 3.5F);
                swayYaw = damp(swayYaw, targetSwayYaw, 16.0F, dt);
                swayPitch = damp(swayPitch, targetSwayPitch, 16.0F, dt);
            }
            prevYaw = yaw;
            prevPitch = pitch;
            hasPrevView = true;
        } else {
            walkAmount = damp(walkAmount, 0.0F, 14.0F, dt);
            swayYaw = damp(swayYaw, 0.0F, 16.0F, dt);
            swayPitch = damp(swayPitch, 0.0F, 16.0F, dt);
            hasPrevView = false;
        }
        return dt;
    }

    /** 注入一发开火后的相机后坐力：首帧立即可感，余量 30ms 内丝滑推满，随后连续帧回正。 */
    void addRecoil(LocalPlayer player, float kickPitch, float kickYaw,
                   int recoveryDelayTicks, float recoveryRatio, int recoveryDurationTicks) {
        if (player != null) {
            float immediatePitch = kickPitch * 0.42F;
            float immediateYaw = kickYaw * 0.42F;
            player.setXRot(Mth.clamp(player.getXRot() - immediatePitch, -90.0F, 90.0F));
            player.setYRot(player.getYRot() + immediateYaw);
            pendingKickPitch += kickPitch - immediatePitch;
            pendingKickYaw += kickYaw - immediateYaw;
        }
        long now = System.nanoTime();
        recoverStartNanos = now + recoveryDelayTicks * 50_000_000L;
        recoverRemaining = kickPitch * recoveryRatio;
        recoverDurationSec = Math.max(0.05F, recoveryDurationTicks * 0.05F);
        if (lastCameraNanos == 0L) lastCameraNanos = now;
    }

    /** 在相机角度回调中逐帧消费后坐上抬与回正，彻底替代 20Hz 卡顿回拉。 */
    void stepCameraRecoil(LocalPlayer player) {
        if (player == null) return;
        long now = System.nanoTime();
        if (lastCameraNanos == 0L) {
            lastCameraNanos = now;
            return;
        }
        long diff = now - lastCameraNanos;
        if (diff < 500_000L) return;
        lastCameraNanos = now;
        float dt = Mth.clamp(diff / 1_000_000_000.0F, 0.0F, 0.05F);

        if (Math.abs(pendingKickPitch) > 0.002F || Math.abs(pendingKickYaw) > 0.002F) {
            float alpha = expAlpha(48.0F, dt);
            float dp = pendingKickPitch * alpha;
            float dy = pendingKickYaw * alpha;
            pendingKickPitch -= dp;
            pendingKickYaw -= dy;
            player.setXRot(Mth.clamp(player.getXRot() - dp, -90.0F, 90.0F));
            player.setYRot(player.getYRot() + dy);
            if (Math.abs(pendingKickPitch) <= 0.002F) pendingKickPitch = 0.0F;
            if (Math.abs(pendingKickYaw) <= 0.002F) pendingKickYaw = 0.0F;
        }

        if (recoverRemaining > 0.001F && now >= recoverStartNanos) {
            float rate = 3.2F / Math.max(0.05F, recoverDurationSec);
            float step = Math.min(recoverRemaining, recoverRemaining * expAlpha(rate, dt));
            recoverRemaining -= step;
            player.setXRot(Mth.clamp(player.getXRot() + step, -90.0F, 90.0F));
            if (recoverRemaining <= 0.001F) recoverRemaining = 0.0F;
        }
    }

    float adsBlend() {
        return adsBlend;
    }

    /** 切枪落位进度（0 = 刚切出在下方，1 = 已抬平就位）。 */
    float equipDrop() {
        float rem = 1.0F - equipBlend;
        return rem * rem;
    }

    float walkPhase() {
        return walkPhase;
    }

    float walkAmount() {
        return walkAmount;
    }

    float swayYaw() {
        return swayYaw;
    }

    float swayPitch() {
        return swayPitch;
    }

    static float damp(float current, float target, float rate, float dt) {
        return current + (target - current) * expAlpha(rate, dt);
    }

    static float expAlpha(float rate, float dt) {
        return 1.0F - (float) Math.exp(-rate * dt);
    }

    /** 将高分辨率纳秒时间差转换为连续刻数（1 刻 = 50ms），避免 20Hz 动画抖动。 */
    static double ticksSince(long startNanos, long nowNanos) {
        if (startNanos == 0L || nowNanos < startNanos) return -1.0;
        return (nowNanos - startNanos) / 50_000_000.0;
    }

    /** 连续高分辨率时间（秒，带环绕防浮点精度衰减），驱动待机呼吸与高频微震。 */
    static double timeSeconds(long nowNanos) {
        return (nowNanos % 3_600_000_000_000L) / 1_000_000_000.0;
    }
}
