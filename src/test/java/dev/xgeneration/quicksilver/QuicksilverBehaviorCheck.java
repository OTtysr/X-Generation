package dev.xgeneration.quicksilver;

import com.google.gson.JsonParser;
import java.io.FileReader;
import java.lang.reflect.Method;
import java.nio.file.Path;

/**
 * Frozen behavioral baseline checks for Quicksilver (run before and after nanolize refactor).
 */
public final class QuicksilverBehaviorCheck {
    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAIL: " + msg);
    }

    private static Object invokeStatic(Class<?> cls, String name, Class<?>[] types, Object... args) throws Exception {
        Method m = cls.getDeclaredMethod(name, types);
        m.setAccessible(true);
        return m.invoke(null, args);
    }

    public static void main(String[] args) throws Exception {
        // 1. Gear contract: 7 gears, exact speed bonuses, wrap-around step, clamp byOrdinal
        var gears = Quicksilver.Gear.values();
        check(gears.length == 7, "expected 7 gears");
        double[] expectedSpeed = {0.0, 0.10, 0.30, 0.60, 0.90, 1.30, 1.90};
        for (int i = 0; i < gears.length; i++) {
            check(gears[i].tier == i, "tier mismatch at " + i);
            check(Math.abs(gears[i].speedBonus - expectedSpeed[i]) < 1e-9, "speedBonus mismatch at " + i);
            check(Quicksilver.Gear.byOrdinal(i) == gears[i], "byOrdinal mismatch at " + i);
        }
        check(Quicksilver.Gear.NORMAL.step(-1) == Quicksilver.Gear.BLITZ, "wrap backward");
        check(Quicksilver.Gear.BLITZ.step(1) == Quicksilver.Gear.NORMAL, "wrap forward");
        check(Quicksilver.Gear.byOrdinal(-5) == Quicksilver.Gear.NORMAL, "clamp low");
        check(Quicksilver.Gear.byOrdinal(99) == Quicksilver.Gear.BLITZ, "clamp high");

        // 2. Strike constants & charge/range math contract
        check(Math.abs(QuicksilverStrike.LOCK_RANGE - 14.0) < 1e-9, "LOCK_RANGE must be 14.0");
        check(QuicksilverStrike.CHARGE_MIN_TICKS == 6, "CHARGE_MIN_TICKS must be 6");
        check(QuicksilverStrike.CHARGE_MAX_TICKS == 30, "CHARGE_MAX_TICKS must be 30");

        int[][] chargeCases = {{0, 0}, {5, 0}, {6, 1}, {13, 1}, {14, 2}, {21, 2}, {22, 3}, {29, 3}, {30, 4}, {45, 4}};
        for (int[] c : chargeCases) {
            int got = (int) invokeStatic(QuicksilverStrike.class, "chargesForTicks", new Class<?>[]{int.class}, c[0]);
            check(got == c[1], "chargesForTicks(" + c[0] + ") expected " + c[1] + " got " + got);
        }
        for (int ord = 0; ord <= 6; ord++) {
            double spd = (double) invokeStatic(QuicksilverStrike.class, "freeDashSpeed", new Class<?>[]{int.class}, ord);
            int ticks = (int) invokeStatic(QuicksilverStrike.class, "freeDashTicks", new Class<?>[]{int.class}, ord);
            double dist = (double) invokeStatic(QuicksilverStrike.class, "maxFreeDashDist", new Class<?>[]{int.class}, ord);
            check(Math.abs(spd - (1.45 + 0.24 * ord)) < 1e-9, "freeDashSpeed(" + ord + ")");
            check(ticks == 4 + ord / 3, "freeDashTicks(" + ord + ")");
            check(Math.abs(dist - (6.5 + 1.1 * ord)) < 1e-9, "maxFreeDashDist(" + ord + ")");
        }

        // 3. Player animation JSON contract: all 10 clips present and valid
        Path animPath = Path.of("src/main/resources/assets/xgeneration/player_animation/quicksilver.json");
        var root = JsonParser.parseReader(new FileReader(animPath.toFile())).getAsJsonObject();
        var anims = root.getAsJsonObject("animations");
        String[] required = {
            "quicksilver_run", "quicksilver_super_run", "quicksilver_backpedal", "quicksilver_charge",
            "quicksilver_dash", "quicksilver_target_dash", "quicksilver_punch_right", "quicksilver_punch_left",
            "quicksilver_leap", "quicksilver_skid"
        };
        for (String clip : required) {
            check(anims.has(clip), "missing animation clip: " + clip);
            check(anims.getAsJsonObject(clip).get("animation_length").getAsFloat() > 0f, "invalid length: " + clip);
        }
        System.out.println("PASS QuicksilverBehaviorCheck (7 gears, 10 charge tiers, 7 dash curves, 10 animation clips)");
    }
}
