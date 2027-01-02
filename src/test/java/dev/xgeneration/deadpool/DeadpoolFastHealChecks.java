package dev.xgeneration.deadpool;

import dev.xgeneration.deadpool.client.DeadpoolClient;

/**
 * 死侍一技能纸娃娃选区与定向快速恢复离线自检测试。
 */
public final class DeadpoolFastHealChecks {
    private DeadpoolFastHealChecks() {}

    /** 运行全部死侍选区命中、曲线缓动与快速恢复步进断言。 */
    public static void main(String[] args) {
        checkPaperDollHitBoxes();
        checkSpringAndBezierCurve();
        checkFastHealProgression();
        checkFastHealEnergyDrainAndRegen();
        checkFeralFasterRecovery();
        checkDownedReviveCycle();
        checkLimbDamageStages();
        checkVisualDamageRecovery();
        checkSeveranceAndBone();
        System.out.println("DeadpoolFastHealChecks PASS");
    }

    private static void checkLimbDamageStages() {
        assertEq("stage.intact", DeadpoolLimbDamage.stageOf(0.0F), 0);
        assertEq("stage.torn", DeadpoolLimbDamage.stageOf(0.18F), 1);
        assertEq("stage.mangled", DeadpoolLimbDamage.stageOf(0.55F), 2);
        assertEq("stage.severed", DeadpoolLimbDamage.stageOf(0.95F), 3);
        assertEq("tier.severed", DeadpoolLimbDamage.tierOf(1.0F), 4);

        assertEq("stump.full", DeadpoolLimbDamage.stumpFactor(Deadpool.Limb.LEFT_ARM, 0.5F), 1.0F);
        assertEq("stump.head", DeadpoolLimbDamage.stumpFactor(Deadpool.Limb.HEAD, 1.0F), 1.0F);
        assertEq("stump.torso", DeadpoolLimbDamage.stumpFactor(Deadpool.Limb.TORSO, 1.0F), 1.0F);
        if (Math.abs(DeadpoolLimbDamage.stumpFactor(Deadpool.Limb.RIGHT_LEG, 1.0F)
            - DeadpoolLimbDamage.MIN_STUMP) > 0.001F) {
            throw new AssertionError("severed leg did not shrink to the stump length");
        }
        assertEq("stump.atThreshold", DeadpoolLimbDamage.stumpFactor(Deadpool.Limb.LEFT_ARM, DeadpoolLimbDamage.SEVERED), 1.0F);
        if (DeadpoolLimbDamage.stumpFactor(Deadpool.Limb.LEFT_ARM, 0.85F) >= 1.0F
            || DeadpoolLimbDamage.stumpFactor(Deadpool.Limb.LEFT_ARM, 0.85F) <= DeadpoolLimbDamage.MIN_STUMP) {
            throw new AssertionError("regrowing stump factor out of range");
        }
        if (DeadpoolLimbDamage.stumpAlpha(Deadpool.Limb.LEFT_ARM, 0.5F) != 0.0F
            || DeadpoolLimbDamage.stumpAlpha(Deadpool.Limb.LEFT_ARM, 1.0F) <= 0.9F) {
            throw new AssertionError("stump cap alpha out of range");
        }
        if (DeadpoolLimbDamage.woundAlpha(0.0F) != 0.0F || DeadpoolLimbDamage.woundAlpha(1.0F) <= 0.99F) {
            throw new AssertionError("wound alpha out of range");
        }
    }

    private static void checkSeveranceAndBone() {
        assertEq("severed.notExtremity", DeadpoolLimbDamage.isSevered(Deadpool.Limb.TORSO, 1.0F), false);
        assertEq("severed.armAtThreshold", DeadpoolLimbDamage.isSevered(Deadpool.Limb.LEFT_ARM, DeadpoolLimbDamage.SEVERED), true);
        assertEq("severed.armBelow", DeadpoolLimbDamage.isSevered(Deadpool.Limb.LEFT_ARM, 0.60F), false);
        assertEq("severed.leg", DeadpoolLimbDamage.isSevered(Deadpool.Limb.RIGHT_LEG, 0.95F), true);
        if (Math.abs(DeadpoolLimbDamage.severedHp(20.0F) - 5.6F) > 0.001F) {
            throw new AssertionError("severed hp threshold mismatch");
        }
        assertEq("bone.intact", DeadpoolLimbDamage.boneExposure(Deadpool.Limb.LEFT_ARM, 0.5F), 0.0F);
        float low = DeadpoolLimbDamage.boneExposure(Deadpool.Limb.LEFT_ARM, 0.76F);
        float high = DeadpoolLimbDamage.boneExposure(Deadpool.Limb.LEFT_ARM, 1.0F);
        if (!(low > 0.0F && low < high && Math.abs(high - 1.0F) < 0.001F)) {
            throw new AssertionError("bone exposure curve incorrect: low=" + low + " high=" + high);
        }
        assertEq("length.arm", DeadpoolLimbDamage.limbLength(Deadpool.Limb.RIGHT_ARM), 10.0F);
        assertEq("length.leg", DeadpoolLimbDamage.limbLength(Deadpool.Limb.LEFT_LEG), 12.0F);
        assertEq("length.head", DeadpoolLimbDamage.limbLength(Deadpool.Limb.HEAD), 0.0F);
        // 再生过程中残肢随血量回升平滑变长、白骨逐渐收回：损伤越低（血量越高）残端越长。
        float nearSevered = DeadpoolLimbDamage.stumpFactor(Deadpool.Limb.LEFT_ARM, 0.74F);
        float halfway = DeadpoolLimbDamage.stumpFactor(Deadpool.Limb.LEFT_ARM, 0.86F);
        if (!(nearSevered > halfway && nearSevered < 1.0F && halfway > DeadpoolLimbDamage.MIN_STUMP)) {
            throw new AssertionError("limb did not regrow gradually: nearSevered=" + nearSevered + " halfway=" + halfway);
        }
    }

    private static void checkVisualDamageRecovery() {
        // 受伤时视觉损伤快速跟上血量目标。
        float hurt = DeadpoolLimbDamage.stepVisual(0.0F, 1.0F, 0.05F, false);
        if (hurt <= 0.0F || hurt >= 0.5F) throw new AssertionError("damage rise too slow or too fast: " + hurt);
        for (int i = 0; i < 20; i++) hurt = DeadpoolLimbDamage.stepVisual(hurt, 1.0F, 0.05F, false);
        assertEq("damage.reached", hurt, 1.0F);

        // 被动回血时逐步恢复，不会瞬间跳到目标。
        float passive = DeadpoolLimbDamage.stepVisual(1.0F, 0.0F, 0.05F, false);
        if (passive >= 1.0F || passive <= 0.95F) throw new AssertionError("passive recovery not gradual: " + passive);
        // 一技能快修恢复更快，但同样保留渐进过程。
        float fast = DeadpoolLimbDamage.stepVisual(1.0F, 0.0F, 0.05F, true);
        if (fast >= passive || fast <= 0.90F) throw new AssertionError("fast heal recovery incorrect: " + fast);
        for (int i = 0; i < 40; i++) fast = DeadpoolLimbDamage.stepVisual(fast, 0.0F, 0.05F, true);
        assertEq("fast.healed", fast, 0.0F);
    }

    private static void checkSpringAndBezierCurve() {
        // 1. 展开弹簧：60fps 推进约 0.5 秒应平稳落位到 1.0，且中段速度先快后慢。
        DeadpoolClient.SpringState state = new DeadpoolClient.SpringState(0.0F, 0.0F);
        float maxPos = 0.0F;
        for (int i = 0; i < 45; i++) {
            state = DeadpoolClient.stepSpring(state.position(), state.velocity(), 1.0F, 1.0F / 60.0F);
            if (state.position() > maxPos) maxPos = state.position();
        }
        if (Math.abs(state.position() - 1.0F) > 0.005F) {
            throw new AssertionError("spring open did not settle: " + state.position());
        }
        if (maxPos > 1.04F) {
            throw new AssertionError("spring open overshot too much: " + maxPos);
        }

        // 2. 收回弹簧：临界阻尼归位到 0.0，不反向过冲为负。
        float minPos = 1.0F;
        for (int i = 0; i < 45; i++) {
            state = DeadpoolClient.stepSpring(state.position(), state.velocity(), 0.0F, 1.0F / 60.0F);
            if (state.position() < minPos) minPos = state.position();
        }
        if (Math.abs(state.position()) > 0.005F) {
            throw new AssertionError("spring close did not settle: " + state.position());
        }
        if (minPos < -0.01F) {
            throw new AssertionError("spring close undershot: " + minPos);
        }

        // 3. 二次贝塞尔弧线：起点/终点精确对齐，中点显著偏离直线对角线形成柔和曲线。
        DeadpoolClient.DollLayout start = DeadpoolClient.computeLayout(640, 360, 0.0F);
        DeadpoolClient.DollLayout mid = DeadpoolClient.computeLayout(640, 360, 0.5F);
        DeadpoolClient.DollLayout end = DeadpoolClient.computeLayout(640, 360, 1.0F);
        assertEq("bezier.startX", start.centerX(), 25.0F);
        assertEq("bezier.startY", start.topY(), 8.0F);
        assertEq("bezier.endX", end.centerX(), 320.0F);
        float linearMidX = (start.centerX() + end.centerX()) * 0.5F;
        float linearMidY = (start.topY() + end.topY()) * 0.5F;
        if (Math.abs(mid.centerX() - linearMidX) < 10.0F || Math.abs(mid.topY() - linearMidY) < 6.0F) {
            throw new AssertionError("bezier midpoint is too linear: mid=" + mid);
        }
    }

    private static void checkPaperDollHitBoxes() {
        float cx = 320.0F;
        float topY = 100.0F;
        float scale = 80.0F;

        assertEq("head", DeadpoolClient.pickLimb(cx, topY + 0.25 * scale, cx, topY, scale), Deadpool.Limb.HEAD);
        assertEq("torso", DeadpoolClient.pickLimb(cx, topY + 0.85 * scale, cx, topY, scale), Deadpool.Limb.TORSO);
        // 正面朝向玩家时，画面左侧为角色右臂/右腿，画面右侧为角色左臂/左腿。
        assertEq("right_arm", DeadpoolClient.pickLimb(cx - 0.38 * scale, topY + 0.85 * scale, cx, topY, scale), Deadpool.Limb.RIGHT_ARM);
        assertEq("left_arm", DeadpoolClient.pickLimb(cx + 0.38 * scale, topY + 0.85 * scale, cx, topY, scale), Deadpool.Limb.LEFT_ARM);
        assertEq("right_leg", DeadpoolClient.pickLimb(cx - 0.14 * scale, topY + 1.65 * scale, cx, topY, scale), Deadpool.Limb.RIGHT_LEG);
        assertEq("left_leg", DeadpoolClient.pickLimb(cx + 0.14 * scale, topY + 1.65 * scale, cx, topY, scale), Deadpool.Limb.LEFT_LEG);

        assertEq("outside_top", DeadpoolClient.pickLimb(cx, topY - 0.20 * scale, cx, topY, scale), null);
        assertEq("outside_bottom", DeadpoolClient.pickLimb(cx, topY + 2.20 * scale, cx, topY, scale), null);
        assertEq("outside_left", DeadpoolClient.pickLimb(cx - 0.80 * scale, topY + 0.85 * scale, cx, topY, scale), null);
        assertEq("outside_right", DeadpoolClient.pickLimb(cx + 0.80 * scale, topY + 0.85 * scale, cx, topY, scale), null);
        assertEq("outside_head_side", DeadpoolClient.pickLimb(cx + 0.42 * scale, topY + 0.25 * scale, cx, topY, scale), null);
    }

    private static void checkFastHealProgression() {
        // 满血部位立刻结束快速恢复。
        Deadpool.FastHealStep full = Deadpool.stepFastHeal(20.0F, 20.0F, 120);
        assertEq("full.hp", full.hp(), 20.0F);
        assertEq("full.active", full.active(), false);
        assertEq("full.remaining", full.remainingTicks(), 0);

        // 从 0 HP 开始，每 4 刻恢复 1 HP，80 刻后满血并自动停止。
        float hp = 0.0F;
        int ticks = 120;
        int elapsed = 0;
        boolean active = true;
        while (active && elapsed < 200) {
            Deadpool.FastHealStep step = Deadpool.stepFastHeal(hp, 20.0F, ticks);
            hp = step.hp();
            ticks = step.remainingTicks();
            active = step.active();
            elapsed++;
        }
        assertEq("zero_to_full.hp", hp, 20.0F);
        assertEq("zero_to_full.elapsed", elapsed, 80);
        assertEq("zero_to_full.active", active, false);
        assertEq("zero_to_full.remaining", ticks, 0);
    }

    private static void checkFastHealEnergyDrainAndRegen() {
        // 满能量快修：一边回复生命一边持续扣减能量，80 刻满血结束且消耗 60 点能量。
        float hp = 0.0F;
        float energy = Deadpool.MAX_ENERGY;
        int ticks = 120;
        boolean active = true;
        int steps = 0;
        while (active && steps < 200) {
            Deadpool.EnergyHealStep step = Deadpool.stepFastHealWithEnergy(hp, 20.0F, ticks, energy);
            hp = step.hp();
            energy = step.energy();
            ticks = step.remainingTicks();
            active = step.active();
            steps++;
        }
        assertEq("energyHeal.hp", hp, 20.0F);
        assertEq("energyHeal.steps", steps, 80);
        if (Math.abs(energy - (Deadpool.MAX_ENERGY - 80 * Deadpool.FAST_HEAL_ENERGY_DRAIN)) > 0.05F) {
            throw new AssertionError("energy drain mismatch: " + energy);
        }

        // 低能量中途耗尽：立刻停止快修，能量归零不穿负。
        float lowHp = 0.0F;
        float lowEnergy = 6.0F;
        int lowTicks = 120;
        boolean lowActive = true;
        int lowSteps = 0;
        while (lowActive && lowSteps < 40) {
            Deadpool.EnergyHealStep step = Deadpool.stepFastHealWithEnergy(lowHp, 20.0F, lowTicks, lowEnergy);
            lowHp = step.hp();
            lowEnergy = step.energy();
            lowTicks = step.remainingTicks();
            lowActive = step.active();
            lowSteps++;
        }
        assertEq("energyExhaust.active", lowActive, false);
        assertEq("energyExhaust.remaining", lowTicks, 0);
        if (lowEnergy < 0.0F || lowEnergy > 0.01F) {
            throw new AssertionError("exhausted energy out of bounds: " + lowEnergy);
        }
        if (lowHp >= 20.0F || lowHp <= 0.0F) {
            throw new AssertionError("expected partial heal before exhaustion: " + lowHp);
        }

        // 非快修状态下能量平稳回满且不超过上限。
        float e = 0.0F;
        for (int i = 0; i < 450; i++) e = Deadpool.stepPassiveEnergyRegen(e);
        assertEq("energyRegen.full", e, Deadpool.MAX_ENERGY);
    }

    private static void checkFeralFasterRecovery() {
        // 金刚狼与剑齿虎被动肢体自愈间隔（20 刻）显著短于死侍（60 刻），且死侍默认间隔保持不变。
        assertEq("feral.regenInterval", Deadpool.limbRegenInterval(true), Deadpool.FERAL_REGEN_INTERVAL);
        assertEq("feral.regenInterval.value", Deadpool.FERAL_REGEN_INTERVAL, 20);
        assertEq("deadpool.regenInterval", Deadpool.limbRegenInterval(false), Deadpool.REGEN_INTERVAL);
        if (Deadpool.FERAL_REGEN_INTERVAL >= Deadpool.REGEN_INTERVAL) {
            throw new AssertionError("feral regen interval should be faster than default");
        }
        if (Deadpool.FERAL_HEAL_PER_TICK < 0.50F) {
            throw new AssertionError("feral active heal per tick should be boosted: " + Deadpool.FERAL_HEAL_PER_TICK);
        }

        // 金刚狼能量被动回复快于死侍，且同样封顶 MAX_ENERGY。
        float feralStep = Deadpool.stepPassiveEnergyRegen(0.0F, true);
        float baseStep = Deadpool.stepPassiveEnergyRegen(0.0F, false);
        if (feralStep <= baseStep) {
            throw new AssertionError("feral energy regen should exceed baseline: feral=" + feralStep + " base=" + baseStep);
        }
        float e = 0.0F;
        int ticks = 0;
        while (e < Deadpool.MAX_ENERGY && ticks < 400) {
            e = Deadpool.stepPassiveEnergyRegen(e, true);
            ticks++;
        }
        assertEq("feral.energyFull", e, Deadpool.MAX_ENERGY);
        if (ticks >= 400) {
            throw new AssertionError("feral energy regen did not finish faster than baseline: ticks=" + ticks);
        }

        // 死侍基因因子缩放：15% 对应原版死侍基准，20% 显著更快，0% 慢于基准。
        assertEq("deadpool.serum.regen15", Deadpool.deadpoolRegenIntervalFor(15), Deadpool.REGEN_INTERVAL);
        if (!(Deadpool.deadpoolRegenIntervalFor(20) < Deadpool.REGEN_INTERVAL
                && Deadpool.deadpoolRegenIntervalFor(0) > Deadpool.REGEN_INTERVAL)) {
            throw new AssertionError("deadpool serum regen scaling out of order");
        }
        if (!(Deadpool.deadpoolEnergyRegenFor(20) > Deadpool.ENERGY_REGEN_PER_TICK
                && Deadpool.deadpoolEnergyRegenFor(0) < Deadpool.ENERGY_REGEN_PER_TICK)) {
            throw new AssertionError("deadpool serum energy scaling out of order");
        }
        float lowChance = Deadpool.surgerySuccessChance(5);
        float highChance = Deadpool.surgerySuccessChance(20);
        if (!(lowChance > 0.15F && lowChance < highChance && highChance < 0.55F)) {
            throw new AssertionError("deadpool surgery chance out of range: low=" + lowChance + " high=" + highChance);
        }
        float highHarmChance = Deadpool.surgerySuccessChance(15, 3000);
        float lowHarmChance = Deadpool.surgerySuccessChance(15, 500);
        if (!(highHarmChance > lowHarmChance && highHarmChance <= 0.80F)) {
            throw new AssertionError("damaging potion should boost survival chance: high=" + highHarmChance + " low=" + lowHarmChance);
        }
        float dryDmg = Deadpool.surgeryDamageScale(0, 2000);
        float bufferedDmg = Deadpool.surgeryDamageScale(2000, 2000);
        if (!(bufferedDmg < dryDmg && bufferedDmg > 0.0F)) {
            throw new AssertionError("plain water should mitigate surgery damage: dry=" + dryDmg + " buffered=" + bufferedDmg);
        }
        int[] diluted = Deadpool.mixSerumFactors(new int[]{8, 6, 6, 6}, new int[]{18, 0, 0, 0});
        if (!(diluted[0] >= 14 && diluted[0] <= 20 && diluted[1] <= diluted[2] && diluted[2] < 6 && diluted[3] < 6)) {
            throw new AssertionError("dominant factor should heavily dilute weaker factors (sensory most): " + java.util.Arrays.toString(diluted));
        }
        int[] cappedSensory = Deadpool.mixSerumFactors(new int[]{0, 2, 0, 0}, new int[]{0, 20, 0, 0});
        int[] cappedMuscle = Deadpool.mixSerumFactors(new int[]{0, 0, 6, 0}, new int[]{0, 0, 20, 0});
        int[] cappedNeural = Deadpool.mixSerumFactors(new int[]{0, 0, 0, 5}, new int[]{0, 0, 0, 20});
        if (cappedSensory[1] > 2 || cappedMuscle[2] > 8 || cappedNeural[3] > 7) {
            throw new AssertionError("factor caps exceeded: sensory=" + cappedSensory[1] + " muscle=" + cappedMuscle[2] + " neural=" + cappedNeural[3]);
        }
        int[] saturated = Deadpool.mixSerumFactors(new int[]{18, 6, 6, 6}, new int[]{25, 0, 0, 0});
        int sum = saturated[0] + saturated[1] + saturated[2] + saturated[3];
        if (!(sum <= Deadpool.CHAMBER_MAX_TOTAL_FACTORS
                && sum <= 20
                && saturated[0] <= 20
                && saturated[1] <= 1)) {
            throw new AssertionError("chamber absorption should stay <= 20% and dilute sensory: " + java.util.Arrays.toString(saturated));
        }
    }

    private static void checkDownedReviveCycle() {
        // 1. 满能量（100）倒地：单轮急速耗能直接从 1 HP 回满至 20 HP 并立刻起身。
        float hp = 1.0F;
        float energy = Deadpool.MAX_ENERGY;
        int state = Deadpool.DOWNED_HEALING;
        boolean revived = false;
        int ticks = 0;
        while (!revived && ticks < 200) {
            Deadpool.DownedStep s = Deadpool.stepDownedRevive(hp, 20.0F, energy, state);
            hp = s.health();
            energy = s.energy();
            state = s.nextState();
            revived = s.revived();
            ticks++;
        }
        assertEq("downedFull.revived", revived, true);
        assertEq("downedFull.hp", hp, 20.0F);
        assertEq("downedFull.state", state, Deadpool.DOWNED_NONE);
        if (ticks != 50) throw new AssertionError("expected 50 ticks for 100 energy full heal, got " + ticks);

        // 2. 半能量（40）倒地：先耗尽 40 能量回一部分血 -> 进入等待回满能量 -> 能量满 100 后再次急速回满血条并起身。
        hp = 1.0F;
        energy = 40.0F;
        state = Deadpool.DOWNED_HEALING;
        revived = false;
        boolean enteredRecharge = false;
        boolean reachedFullEnergyBeforeSecondHeal = false;
        ticks = 0;
        while (!revived && ticks < 400) {
            int prevState = state;
            Deadpool.DownedStep s = Deadpool.stepDownedRevive(hp, 20.0F, energy, state);
            hp = s.health();
            energy = s.energy();
            state = s.nextState();
            revived = s.revived();
            if (state == Deadpool.DOWNED_RECHARGING) enteredRecharge = true;
            if (prevState == Deadpool.DOWNED_RECHARGING && state == Deadpool.DOWNED_HEALING) {
                reachedFullEnergyBeforeSecondHeal = Math.abs(energy - Deadpool.MAX_ENERGY) < 0.01F;
            }
            ticks++;
        }
        assertEq("downedPartial.enteredRecharge", enteredRecharge, true);
        assertEq("downedPartial.rechargedToFull", reachedFullEnergyBeforeSecondHeal, true);
        assertEq("downedPartial.revived", revived, true);
        assertEq("downedPartial.hp", hp, 20.0F);
        assertEq("downedPartial.state", state, Deadpool.DOWNED_NONE);
    }

    private static void assertEq(String label, Object actual, Object expected) {
        if (!String.valueOf(actual).equals(String.valueOf(expected))) {
            throw new AssertionError(label + ": expected=" + expected + ", actual=" + actual);
        }
    }
}
