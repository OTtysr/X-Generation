package dev.xgeneration.quicksilver;

import com.google.gson.JsonParser;
import java.io.FileReader;
import java.nio.file.Path;
import net.minecraft.world.phys.Vec3;

/** Behavioral checks for Quicksilver gears, entity-only Left-Click 6-dash combo, crouch-start burst, and clips. */
public final class QuicksilverBehaviorCheck {
    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAIL: " + msg);
    }

    public static void main(String[] args) throws Exception {
        var gears = Quicksilver.Gear.values();
        check(gears.length == 6, "expected 6 gears (Gear 1 removed, toggled by Skill 1 Speedforce)");
        double[] expectedSpeed = {0.10, 0.30, 0.60, 0.90, 1.30, 1.90};
        for (int i = 0; i < gears.length; i++) {
            check(gears[i].tier == i + 1, "tier mismatch at " + i);
            check(Math.abs(gears[i].speedBonus - expectedSpeed[i]) < 1e-9, "speedBonus mismatch at " + i);
            check(Quicksilver.Gear.byOrdinal(i) == gears[i], "byOrdinal mismatch at " + i);
        }
        check(Quicksilver.Gear.STRIDE.step(-1) == Quicksilver.Gear.BLITZ, "wrap backward");
        check(Quicksilver.Gear.BLITZ.step(1) == Quicksilver.Gear.STRIDE, "wrap forward");

        // Entity-only Left-Click 6-dash combo + recovery + ±0.5s strike invulnerability
        check(Math.abs(QuicksilverStrike.LOCK_RANGE - 14.0) < 1e-9, "LOCK_RANGE must be 14.0");
        check(QuicksilverStrike.MAX_COMBO_DASHES == 6, "MAX_COMBO_DASHES must be 6");
        check(QuicksilverStrike.RECOVERY_TICKS == 16, "RECOVERY_TICKS must be 16");
        check(QuicksilverStrike.STRIKE_IMMUNE_TICKS == 10, "STRIKE_IMMUNE_TICKS must be 10 (0.5s)");
        check(QuicksilverStrike.MAX_CHARGE_TICKS == 30, "MAX_CHARGE_TICKS must be 30");

        // Verify ±0.5s predictive strike guard: pre-0.5s hit forgiven on impact, post-0.5s immune, miss replays after 0.5s
        var guard = new QuicksilverStrike.StrikeGuard();
        guard.defer(null, 4.0f, 100L);
        check(guard.pollExpired(108L).isEmpty(), "deferred hit must not settle before 0.5s");
        guard.onImpact(108L);
        check(guard.pollExpired(110L).isEmpty(), "impact within 0.5s must forgive deferred pre-impact hit");
        check(guard.isImmune(108L) && guard.isImmune(118L), "must stay immune for 0.5s (10t) after impact");
        check(!guard.isImmune(119L), "post-impact immunity must expire after 10t");
        guard.defer(null, 6.0f, 200L);
        check(guard.pollExpired(209L).isEmpty(), "miss hit must wait full 10t");
        var due = guard.pollExpired(210L);
        check(due.size() == 1 && due.get(0).amount() == 6.0f, "missed pre-impact hit must settle after 0.5s");

        // Crouch-start burst curves: scales with charge & gear, speed decays, turn resistance decays (turn rate increases)
        check(QuicksilverStrike.burstPeakSpeed(3, 1.0f) > QuicksilverStrike.burstPeakSpeed(3, 0.3f), "charge scales burst speed");
        check(QuicksilverStrike.burstPeakSpeed(6, 1.0f) > QuicksilverStrike.burstPeakSpeed(1, 1.0f), "gear scales burst speed");
        check(QuicksilverStrike.burstPeakSpeed(6, 1.0f) > 7.0, "full-charge Gear 6 burst must be genuinely explosive");
        check(QuicksilverStrike.burstDuration(1.0f) == 44 && QuicksilverStrike.burstDuration(0.0f) == 20, "burst duration bounds");
        check(QuicksilverStrike.burstMaxTurnRad(1.0) < QuicksilverStrike.burstMaxTurnRad(0.0), "turn resistance must decay over burst");
        check(QuicksilverStrike.burstSpeedAt(2.0, 1.0) > QuicksilverStrike.burstSpeedAt(2.0, 0.0), "burst speed must decay");

        Vec3 steeredPeak = QuicksilverStrike.stepBurstDir(new Vec3(1, 0, 0), new Vec3(0, 0, 1), 1.0);
        Vec3 steeredEnd = QuicksilverStrike.stepBurstDir(new Vec3(1, 0, 0), new Vec3(0, 0, 1), 0.0);
        check(steeredPeak.z > 0 && steeredPeak.z < steeredEnd.z, "steering authority must grow as burst decays");

        // Wall-run speed scales from Gear 2..6
        check(Quicksilver.Gear.BLITZ.wallRunSpeed() > Quicksilver.Gear.DASH.wallRunSpeed(), "wall-run scales with gear");

        // Orbit tornado timing, Flash twin hand funnels & gear-scaled tornado sizing
        check(QuicksilverVortex.ORBIT_LOOP_TICKS == 4, "ORBIT_LOOP_TICKS must be 4 (0.2s)");
        check(QuicksilverVortex.TORNADO_TICKS_PER_LOOP == 10, "TORNADO_TICKS_PER_LOOP must be 10 (0.5s)");
        check(QuicksilverVortex.ARM_VORTEX_RANGE >= 14.0, "Flash twin right-click funnels must be long (>=14 blocks)");
        check(Quicksilver.ENERGY_MAX == 1000 && Quicksilver.DRAIN_ARM_VORTEX > 0
                && Quicksilver.DRAIN_ORBIT_TORNADO > 0 && Quicksilver.REGEN_PER_TICK > 0, "Speedforce energy pool constants");
        for (int tier = 1; tier < 6; tier++) {
            check(QuicksilverVortex.tornadoScaleForGear(tier + 1) > QuicksilverVortex.tornadoScaleForGear(tier),
                    "higher gear must produce larger tornado");
        }
        check(QuicksilverVortex.tornadoScaleForGear(6) >= 2.0f, "Gear 6 tornado must be massive (>=2x)");
        check(QuicksilverVortex.TORNADO_TICK_DAMAGE > 0f && QuicksilverVortex.TORNADO_DAMAGE_INTERVAL > 0, "tornado deals continuous damage");

        // Bullet Time: 28-block radius, gear-scaled slowdown, occluded/off-screen slows much less than visible
        check(Math.abs(QuicksilverBulletTime.RADIUS - 28.0) < 1e-9, "Bullet Time radius must be 28.0");
        for (int tier = 1; tier < 6; tier++) {
            double cur = QuicksilverBulletTime.visibleTimeScale(tier);
            double next = QuicksilverBulletTime.visibleTimeScale(tier + 1);
            check(next < cur, "higher gear must slow visible targets more");
            check(QuicksilverBulletTime.occludedTimeScale(tier) > cur, "occluded/off-screen targets must slow less than visible");
        }
        check(Math.abs(QuicksilverBulletTime.visibleTimeScale(6) - 0.035) < 1e-6, "Gear 6 Bullet Time must be 0.035");
        check(QuicksilverBulletTime.occludedTimeScale(6) > QuicksilverBulletTime.visibleTimeScale(6), "occluded tier 6 slows less");

        // Verify all 10 active clips exist and have no stiff head-lock bone
        Path animPath = Path.of("src/main/resources/assets/xgeneration/player_animation/quicksilver.json");
        var anims = JsonParser.parseReader(new FileReader(animPath.toFile())).getAsJsonObject().getAsJsonObject("animations");
        for (String clip : new String[]{"quicksilver_run", "quicksilver_super_run", "quicksilver_backpedal",
                "quicksilver_target_dash", "quicksilver_punch_right", "quicksilver_punch_left",
                "quicksilver_leap", "quicksilver_skid", "quicksilver_charge", "quicksilver_wall_run", "quicksilver_arm_vortex"}) {
            check(anims.has(clip), "missing clip: " + clip);
            var obj = anims.getAsJsonObject(clip);
            check(obj.get("animation_length").getAsFloat() > 0f, "invalid length: " + clip);
            check(!obj.getAsJsonObject("bones").has("head"), "head bone must stay unlocked for mouse tracking: " + clip);
        }
        var wrBones = anims.getAsJsonObject("quicksilver_wall_run").getAsJsonObject("bones");
        check(wrBones.has("rightLeg") && wrBones.has("leftLeg") && wrBones.has("rightArm") && wrBones.has("leftArm"),
                "wall-run clip must drive both legs and both arms");
        // Arm vortex must ONLY animate arms so standing & crouching never misalign torso/legs
        var avBones = anims.getAsJsonObject("quicksilver_arm_vortex").getAsJsonObject("bones");
        check(!avBones.has("body") && !avBones.has("torso") && !avBones.has("rightLeg") && !avBones.has("leftLeg"),
                "quicksilver_arm_vortex must be arms-only to prevent crouch misalignment");
        // Verify all 5 custom Quicksilver OGG sound assets, wind mist texture, and 3 skill icons exist
        for (String sfx : new String[]{"burst_launch", "arm_vortex", "tornado_loop", "bullet_time_on", "bullet_time_off"}) {
            check(Path.of("src/main/resources/assets/xgeneration/sounds/quicksilver/" + sfx + ".ogg").toFile().length() > 1000,
                    "missing custom ogg: " + sfx);
        }
        check(Path.of("src/main/resources/assets/xgeneration/textures/vfx/quicksilver_wind_mist.png").toFile().length() > 500,
                "missing realistic wind mist texture");
        check(Path.of("src/main/resources/assets/xgeneration/textures/vfx/quicksilver_cloud_puff.png").toFile().length() > 1000,
                "missing Weather2-style volumetric cloud puff texture");
        for (String icon : new String[]{"speedforce", "orbit_tornado", "bullet_time"}) {
            check(Path.of("src/main/resources/assets/xgeneration/textures/gui/quicksilver/" + icon + ".png").toFile().length() > 100,
                    "missing skill icon: " + icon);
        }
        System.out.println("PASS QuicksilverBehaviorCheck (6 gears, custom OGGs, 3 icons, realistic mist tornadoes, smooth Bullet Time, 11 unlocked-head clips incl. wall-run)");
    }
}
