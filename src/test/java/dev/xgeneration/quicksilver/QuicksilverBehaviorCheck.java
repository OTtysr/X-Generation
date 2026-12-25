package dev.xgeneration.quicksilver;

import com.google.gson.JsonParser;
import java.io.FileReader;
import java.nio.file.Path;
import net.minecraft.world.phys.Vec3;

/** Behavioral checks for Quicksilver gears, entity-only Left-Click 4-dash combo, crouch-start burst, and clips. */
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

        // Entity-only Left-Click 4-dash combo + recovery constants
        check(Math.abs(QuicksilverStrike.LOCK_RANGE - 14.0) < 1e-9, "LOCK_RANGE must be 14.0");
        check(QuicksilverStrike.MAX_COMBO_DASHES == 4, "MAX_COMBO_DASHES must be 4");
        check(QuicksilverStrike.RECOVERY_TICKS == 16, "RECOVERY_TICKS must be 16");
        check(QuicksilverStrike.MAX_CHARGE_TICKS == 30, "MAX_CHARGE_TICKS must be 30");

        // Crouch-start burst curves: scales with charge & gear, speed decays, turn resistance decays (turn rate increases)
        check(QuicksilverStrike.burstPeakSpeed(3, 1.0f) > QuicksilverStrike.burstPeakSpeed(3, 0.3f), "charge scales burst speed");
        check(QuicksilverStrike.burstPeakSpeed(6, 1.0f) > QuicksilverStrike.burstPeakSpeed(0, 1.0f), "gear scales burst speed");
        check(QuicksilverStrike.burstDuration(1.0f) == 36 && QuicksilverStrike.burstDuration(0.0f) == 16, "burst duration bounds");
        check(QuicksilverStrike.burstMaxTurnRad(1.0) < QuicksilverStrike.burstMaxTurnRad(0.0), "turn resistance must decay over burst");
        check(QuicksilverStrike.burstSpeedAt(2.0, 1.0) > QuicksilverStrike.burstSpeedAt(2.0, 0.0), "burst speed must decay");

        Vec3 steeredPeak = QuicksilverStrike.stepBurstDir(new Vec3(1, 0, 0), new Vec3(0, 0, 1), 1.0);
        Vec3 steeredEnd = QuicksilverStrike.stepBurstDir(new Vec3(1, 0, 0), new Vec3(0, 0, 1), 0.0);
        check(steeredPeak.z > 0 && steeredPeak.z < steeredEnd.z, "steering authority must grow as burst decays");

        // Verify all 9 active clips exist and have no stiff head-lock bone
        Path animPath = Path.of("src/main/resources/assets/xgeneration/player_animation/quicksilver.json");
        var anims = JsonParser.parseReader(new FileReader(animPath.toFile())).getAsJsonObject().getAsJsonObject("animations");
        for (String clip : new String[]{"quicksilver_run", "quicksilver_super_run", "quicksilver_backpedal",
                "quicksilver_target_dash", "quicksilver_punch_right", "quicksilver_punch_left",
                "quicksilver_leap", "quicksilver_skid", "quicksilver_charge"}) {
            check(anims.has(clip), "missing clip: " + clip);
            var obj = anims.getAsJsonObject(clip);
            check(obj.get("animation_length").getAsFloat() > 0f, "invalid length: " + clip);
            check(!obj.getAsJsonObject("bones").has("head"), "head bone must stay unlocked for mouse tracking: " + clip);
        }
        System.out.println("PASS QuicksilverBehaviorCheck (6 gears + Skill 1 Speedforce, entity-only 4-dash, crouch-start burst + decaying turn resistance, 9 unlocked-head clips)");
    }
}
