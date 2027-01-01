package dev.xgeneration.weapon;

import dev.xgeneration.weapon.client.DeadpoolKatanaViewmodel;

/**
 * 死侍武士刀离线自检：校验双持左键左手/右键右手路由（含左撇子）、单持回退、挥砍曲线与第一人称三段连招位姿。
 */
public final class DeadpoolKatanaChecks {
    private static int passed;

    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAILED: " + msg);
        passed++;
    }

    public static void main(String[] args) {
        // 1. 双持路由：无论玩家主手设置左/右，双持下左键恒为左手、右键恒为右手。
        check(DeadpoolKatanaFeel.resolvePhysicalHand(true, true, false, true, true) == DeadpoolKatanaFeel.HAND_LEFT,
            "dual right-arm LMB -> left hand");
        check(DeadpoolKatanaFeel.resolvePhysicalHand(true, true, false, true, false) == DeadpoolKatanaFeel.HAND_RIGHT,
            "dual right-arm RMB -> right hand");
        check(DeadpoolKatanaFeel.resolvePhysicalHand(true, true, false, false, true) == DeadpoolKatanaFeel.HAND_LEFT,
            "dual left-arm LMB -> left hand");
        check(DeadpoolKatanaFeel.resolvePhysicalHand(true, true, false, false, false) == DeadpoolKatanaFeel.HAND_RIGHT,
            "dual left-arm RMB -> right hand");

        // 2. 单持主手：左键攻击对应主手侧，右键保留给副手物品。
        check(DeadpoolKatanaFeel.resolvePhysicalHand(true, false, false, true, true) == DeadpoolKatanaFeel.HAND_RIGHT,
            "single main right-arm LMB -> right hand");
        check(DeadpoolKatanaFeel.resolvePhysicalHand(true, false, false, false, true) == DeadpoolKatanaFeel.HAND_LEFT,
            "single main left-arm LMB -> left hand");
        check(DeadpoolKatanaFeel.resolvePhysicalHand(true, false, false, true, false) == DeadpoolKatanaFeel.HAND_NONE,
            "single main RMB does not hijack offhand");

        // 3. 单持副手：仅主手为空时右键可用副手刀斩击，主手拿枪/方块时不抢占右键。
        check(DeadpoolKatanaFeel.resolvePhysicalHand(false, true, true, true, false) == DeadpoolKatanaFeel.HAND_LEFT,
            "single offhand with empty main RMB -> left hand");
        check(DeadpoolKatanaFeel.resolvePhysicalHand(false, true, false, true, false) == DeadpoolKatanaFeel.HAND_NONE,
            "single offhand with occupied main RMB -> none");

        // 4. 伤害与连段循环
        check(DeadpoolKatanaFeel.durability(0) == 256, "minimum durability");
        check(DeadpoolKatanaFeel.durability(99) == 1792, "maximum durability");
        for (int w = 2; w <= 7; w++)
            check(DeadpoolKatanaFeel.durability(w) > DeadpoolKatanaFeel.durability(w - 1), "heavier lasts longer");
        check(DeadpoolKatanaFeel.hitWear(0) == 1, "standard wear");
        check(DeadpoolKatanaFeel.hitWear(2.4f) == 4, "recoil wear");
        check(DeadpoolKatanaFeel.hitWear(12) == 9, "recoil wear cap");
        check(DeadpoolKatanaFeel.attackSpeed(4) == 1.6, "default speed unchanged");
        for (int fatigue : new int[]{1, DeadpoolKatanaFeel.FATIGUE_MAX_STEPS}) {
            check(DeadpoolKatanaFeel.handCooldownTicks(fatigue, 4) == DeadpoolKatanaFeel.handCooldownTicks(fatigue), "standard cooldown");
            for (int weight = 2; weight <= 7; weight++) {
                check(DeadpoolKatanaFeel.attackSpeed(weight) < DeadpoolKatanaFeel.attackSpeed(weight - 1), "heavier attacks slower");
                check(DeadpoolKatanaFeel.handCooldownTicks(fatigue, weight) > DeadpoolKatanaFeel.handCooldownTicks(fatigue, weight - 1), "heavier hand delay");
                check(DeadpoolKatanaFeel.crossHandStaggerTicks(fatigue, weight) >= DeadpoolKatanaFeel.crossHandStaggerTicks(fatigue, weight - 1), "alternating delay");
            }
        }
        check(DeadpoolKatanaFeel.damage(0, false, -1) == 7.0F, "copper slash");
        check(DeadpoolKatanaFeel.damage(0, false, 1) == 9.0F, "diamond slash");
        check(DeadpoolKatanaFeel.damage(2, true, 2) == 15.0F, "netherite finisher");
        check(DeadpoolKatanaFeel.damage(2, true, 100) == 15.0F, "cap forged bonus");
        check(DeadpoolKatanaFeel.damage(0, false) == 8.0F, "combo 0 base damage");
        check(DeadpoolKatanaFeel.damage(2, false) == 10.0F, "combo 2 finisher damage");
        check(DeadpoolKatanaFeel.damage(2, true) == 12.5F, "combo 2 crit damage");
        check(DeadpoolKatanaFeel.clampCombo(-1) == 2 && DeadpoolKatanaFeel.clampCombo(3) == 0, "combo wrap");

        // 5. 挥砍曲线与第一人称位姿连续无 NaN
        check(DeadpoolKatanaFeel.swingEnvelope(-1.0) == 0.0F, "envelope before start");
        check(DeadpoolKatanaFeel.swingEnvelope(2.6) > 0.98F, "envelope near peak");
        check(DeadpoolKatanaFeel.swingEnvelope(9.0) == 0.0F, "envelope after end");
        check(DeadpoolKatanaFeel.slashArcProgress(0.8) < 0.0F, "windup negative arc");
        check(DeadpoolKatanaFeel.slashArcProgress(3.1) > 0.95F, "strike peak positive arc");
        check(DeadpoolKatanaFeel.cameraRollCurve(1.8) > 0.98F, "camera roll peak");

        for (int step = 0; step < DeadpoolKatanaFeel.COMBO_STEPS; step++) {
            for (double t = -0.5; t <= 9.0; t += 0.5) {
                var p = DeadpoolKatanaViewmodel.sample(true, t, step, 1.2F, 0.7F, 2.0F, -1.5F, 3.4, 0.5F);
                check(Float.isFinite(p.tx()) && Float.isFinite(p.ty()) && Float.isFinite(p.tz())
                    && Float.isFinite(p.rx()) && Float.isFinite(p.ry()) && Float.isFinite(p.rz()),
                    "finite viewmodel pose step=" + step + " t=" + t);
            }
        }

        // 6. 死侍双刀攻击格挡子弹判定（正面大部分格挡、漏网保留、反例不触发）
        check(DeadpoolKatanaFeel.canDeflectAngle(0.0, 1.0, 0.0, 1.0), "deflect straight front");
        check(DeadpoolKatanaFeel.canDeflectAngle(0.0, 1.0, 0.7, 0.7), "deflect front diagonal");
        check(!DeadpoolKatanaFeel.canDeflectAngle(0.0, 1.0, 0.0, -1.0), "no deflect from behind");
        check(DeadpoolKatanaFeel.shouldDeflectBullet(true, true, false, true, true, 0.50F),
            "deadpool dual-wield attack deflects most bullets");
        check(!DeadpoolKatanaFeel.shouldDeflectBullet(true, true, false, true, true, 0.90F),
            "some bullets still slip through");
        check(!DeadpoolKatanaFeel.shouldDeflectBullet(false, true, false, true, true, 0.10F),
            "non-deadpool never deflects");
        check(!DeadpoolKatanaFeel.shouldDeflectBullet(true, false, false, true, true, 0.10F),
            "single katana does not dual-deflect");
        check(!DeadpoolKatanaFeel.shouldDeflectBullet(true, true, false, false, true, 0.10F),
            "idle outside attack window does not deflect");
        check(!DeadpoolKatanaFeel.shouldDeflectBullet(true, true, true, true, true, 0.10F),
            "downed deadpool does not deflect");

        // 7. 连续长按挥剑渐进 CD：起手快、持续连斩逐渐变慢到上限、停挥后恢复起手速度
        int f = 0;
        int prevHandCd = 0;
        for (int i = 0; i < DeadpoolKatanaFeel.FATIGUE_MAX_STEPS + 3; i++) {
            f = DeadpoolKatanaFeel.nextFatigue(f, 5L);
            int cd = DeadpoolKatanaFeel.handCooldownTicks(f);
            check(cd >= prevHandCd, "cooldown is monotonically non-decreasing while holding");
            prevHandCd = cd;
        }
        check(DeadpoolKatanaFeel.handCooldownTicks(1) == DeadpoolKatanaFeel.HAND_COOLDOWN_TICKS,
            "first swing uses fast hand cooldown");
        check(DeadpoolKatanaFeel.handCooldownTicks(f) == DeadpoolKatanaFeel.MAX_HAND_COOLDOWN_TICKS,
            "sustained holding caps at moderate slower cooldown");
        check(DeadpoolKatanaFeel.crossHandStaggerTicks(1) == DeadpoolKatanaFeel.CROSS_HAND_STAGGER_TICKS,
            "first dual swing uses fast stagger");
        check(DeadpoolKatanaFeel.crossHandStaggerTicks(f) == DeadpoolKatanaFeel.MAX_CROSS_HAND_STAGGER_TICKS,
            "sustained dual holding caps at moderate stagger");
        int recovered = DeadpoolKatanaFeel.nextFatigue(f, 80L);
        check(recovered == 1, "pausing resets fatigue back to fast opening swing");

        System.out.println("DeadpoolKatanaChecks PASS (" + passed + " checks)");
    }
}
