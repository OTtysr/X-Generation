package dev.xgeneration.weapon;

import dev.xgeneration.weapon.client.ShotgunViewmodel;
import java.nio.file.Files;
import java.nio.file.Path;

/** 泵动霰弹枪离线校验：模型资源、骨骼、中英文语言项、弹丸/逐发装填数值、泵动节拍与视图模型位姿通道。 */
public final class ShotgunFeelCheck {
    private static final Path ASSETS = Path.of("src/main/resources/assets/xgeneration");

    private ShotgunFeelCheck() {
    }

    public static void main(String[] args) throws Exception {
        checkResources();
        checkNumbersAndCurves();
        checkViewmodelPose();
        System.out.println("ShotgunFeelCheck PASS");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError("FAIL: " + message);
    }

    private static void checkResources() throws Exception {
        check(Files.isRegularFile(ASSETS.resolve("geo/item/chrome_shotgun.geo.json")), "missing shotgun geo");
        check(Files.isRegularFile(ASSETS.resolve("textures/item/chrome_shotgun.png")), "missing shotgun texture");
        check(Files.isRegularFile(ASSETS.resolve("models/item/shotgun.json")), "missing shotgun item model");
        String geo = Files.readString(ASSETS.resolve("geo/item/chrome_shotgun.geo.json"));
        check(geo.contains("\"root\"") && geo.contains("\"pump\"") && geo.contains("\"stock\""),
            "shotgun geo must keep root/pump/stock bones for animation hooks");
        String zh = Files.readString(ASSETS.resolve("lang/zh_cn.json"));
        String en = Files.readString(ASSETS.resolve("lang/en_us.json"));
        for (String key : new String[]{"item.xgeneration.shotgun", "item.xgeneration.shotgun.desc",
            "item.xgeneration.shotgun.ammo", "key.xgeneration.shotgun_reload",
            "key.categories.xgeneration.weapon"}) {
            check(zh.contains("\"" + key + "\""), "zh_cn missing " + key);
            check(en.contains("\"" + key + "\""), "en_us missing " + key);
        }
        check(zh.contains("镀铬泵动霰弹枪"), "zh_cn missing shotgun display name");
        check(en.contains("Chrome Pump Shotgun"), "en_us missing shotgun display name");
    }

    private static void checkNumbersAndCurves() {
        check(ShotgunFeel.MAGAZINE_SIZE == 6, "magazine size");
        check(ShotgunFeel.FIRE_COOLDOWN_TICKS == 24, "fire cooldown ticks");
        check(ShotgunFeel.SHELL_LOAD_TICKS == 12, "shell load ticks");
        check(ShotgunFeel.PELLETS == 9, "pellet count");
        check(Math.abs(ShotgunFeel.maxVolleyDamage() - 25.2F) < 1e-4F, "max volley damage");
        check(ShotgunFeel.spreadDegrees(true, false) < ShotgunFeel.spreadDegrees(false, false),
            "shoulder-aim spread must be tighter than hip");
        check(ShotgunFeel.spreadDegrees(false, true) > ShotgunFeel.spreadDegrees(false, false),
            "moving spread must be wider");
        check(ShotgunFeel.kickPitch(true) < ShotgunFeel.kickPitch(false), "aimed kick must be smaller");
        check(ShotgunFeel.damage(true, 4.0) > ShotgunFeel.damage(false, 4.0), "pellet headshot multiplier");
        check(Math.abs(ShotgunFeel.damage(false, 2.0) - ShotgunFeel.BASE_DAMAGE) < 1e-6F,
            "point blank pellet damage");
        check(Math.abs(ShotgunFeel.falloff(ShotgunFeel.RANGE) - ShotgunFeel.FALLOFF_MIN) < 1e-6F,
            "max range falloff");
        float prevFalloff = 1.0F;
        for (double d = 0.0; d <= ShotgunFeel.RANGE; d += 2.0) {
            float f = ShotgunFeel.falloff(d);
            check(f <= prevFalloff + 1e-6F && f >= ShotgunFeel.FALLOFF_MIN - 1e-6F, "falloff monotonic at " + d);
            prevFalloff = f;
        }
        check(ShotgunFeel.kickYaw(0, false) != ShotgunFeel.kickYaw(1, false), "yaw pattern must alternate");
        check(Math.abs(ShotgunFeel.kickYaw(0, true) - ShotgunFeel.kickYaw(0, false) * ShotgunFeel.ADS_KICK_SCALE) < 1e-6F,
            "aimed yaw scaling");
        check(ShotgunFeel.kickYaw(0, false) == ShotgunFeel.kickYaw(4, false), "yaw pattern loops deterministically");

        check(ShotgunFeel.recoilKickCurve(-1) == 0.0F, "negative fire age");
        check(ShotgunFeel.recoilKickCurve(0) == 0.0F, "fire start at zero");
        check(Math.abs(ShotgunFeel.recoilKickCurve(0.5) - 1.0F) < 1e-5F, "recoil peak at half tick");
        check(ShotgunFeel.recoilKickCurve(8.0) < 0.06F, "recoil recovers within eight ticks");
        for (double age = 0.5; age < 12.0; age += 0.25) {
            check(ShotgunFeel.recoilKickCurve(age + 0.25) < ShotgunFeel.recoilKickCurve(age),
                "recoil must decay monotonically after peak at " + age);
        }
        check(ShotgunFeel.shakeCurve(0) == 1.0F && ShotgunFeel.shakeCurve(12.0) < 0.03F, "shake decay");

        check(ShotgunFeel.pumpCurve(0.0) == 0.0F && ShotgunFeel.pumpCurve(ShotgunFeel.PUMP_DELAY) == 0.0F,
            "pump waits after recoil");
        check(ShotgunFeel.pumpCurve(ShotgunFeel.PUMP_DELAY + 0.5) > 0.0F, "pump starts after delay");
        float pumpPeak = 0.0F;
        for (double t = ShotgunFeel.PUMP_BACK_END; t <= ShotgunFeel.PUMP_HOLD_END; t += 0.1) {
            pumpPeak = Math.max(pumpPeak, ShotgunFeel.pumpCurve(t));
            check(Math.abs(ShotgunFeel.pumpCurve(t) - 1.0F) < 1e-5F, "pump holds at full back travel");
        }
        check(Math.abs(pumpPeak - 1.0F) < 1e-5F, "pump peak");
        check(ShotgunFeel.pumpCurve(8.5) > ShotgunFeel.pumpCurve(9.8) && ShotgunFeel.pumpCurve(9.8) > 0.0F,
            "pump returns gradually");
        check(ShotgunFeel.pumpCurve(11.2) < -0.05F, "pump forward overshoot");
        check(ShotgunFeel.pumpCurve(ShotgunFeel.PUMP_SETTLE_END) == 0.0F, "pump settles to rest");

        check(Math.abs(ShotgunFeel.shellHoldCurve(0.0)) < 1e-6F && Math.abs(ShotgunFeel.shellHoldCurve(12.0)) < 1e-6F,
            "shell hold starts and ends at rest");
        check(ShotgunFeel.shellHoldCurve(6.0) > 0.99F, "shell hold peaks mid cycle");
        check(Math.abs(ShotgunFeel.shellInsertCurve(5.5) - 1.0F) < 1e-5F, "shell insert pulse peak");
        check(ShotgunFeel.shellInsertCurve(0.0) == 0.0F && ShotgunFeel.shellInsertCurve(12.0) == 0.0F,
            "shell insert pulse bounded");
        check(Math.abs(ShotgunFeel.reloadShellProgress(6.0) - 0.5F) < 1e-6F, "shell progress");
        check(ShotgunFeel.reloadShellProgress(-1.0) == 0.0F && ShotgunFeel.reloadShellProgress(20.0) == 1.0F,
            "shell progress clamp");
    }

    private static void checkViewmodelPose() {
        ShotgunViewmodel.Pose idle = ShotgunViewmodel.sample(0.0F, -1.0, -1.0, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        ShotgunViewmodel.Pose aimed = ShotgunViewmodel.sample(1.0F, -1.0, -1.0, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        check(idle.tx() > 0.2F && idle.ty() < -0.3F, "hip pose sits bottom-right");
        check(Math.abs(aimed.tx()) < 0.01F && aimed.ty() > idle.ty() && aimed.tz() > idle.tz(),
            "shoulder aim centers and raises gun");
        check(idle.pumpPx() == 0.0F, "idle pump seated");

        ShotgunViewmodel.Pose fired = ShotgunViewmodel.sample(0.0F, 0.5, -1.0, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        check(fired.tz() > idle.tz() && fired.rx() > idle.rx(), "fire pose kicks back and pitches up");
        check(fired.pumpPx() == 0.0F, "pump waits during initial kick");
        ShotgunViewmodel.Pose pumped = ShotgunViewmodel.sample(0.0F, 6.8, -1.0, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        check(pumped.pumpPx() > ShotgunFeel.PUMP_BACK_PIXELS * 0.99F, "pump racks fully back");
        check(pumped.rx() > idle.rx(), "rack pulls muzzle up slightly");
        ShotgunViewmodel.Pose settled = ShotgunViewmodel.sample(0.0F, 12.5, -1.0, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        check(Math.abs(settled.tz() - idle.tz()) < 0.003F && settled.pumpPx() == 0.0F, "pump and recoil return to rest");

        ShotgunViewmodel.Pose loading = ShotgunViewmodel.sample(0.0F, -1.0, 5.5, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        check(loading.rz() < idle.rz() - 10.0F, "shell loading tilts gun inward");
        check(loading.rx() > idle.rx(), "shell loading lifts muzzle");
        ShotgunViewmodel.Pose cycleEnd = ShotgunViewmodel.sample(0.0F, -1.0, 12.0, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        check(Math.abs(cycleEnd.tx() - idle.tx()) < 0.005F && Math.abs(cycleEnd.rz() - idle.rz()) < 0.5F,
            "shell cycle returns to hip before next shell");

        ShotgunViewmodel.Pose swayed = ShotgunViewmodel.sample(0.0F, -1.0, -1.0, 0.0F, 0.0F, 5.0F, 4.0F, 0.0);
        check(swayed.ry() > idle.ry() && swayed.rx() > idle.rx(), "sway channels drive yaw/pitch");
        ShotgunViewmodel.Pose bobbed = ShotgunViewmodel.sample(0.0F, -1.0, -1.0, 1.0F, 1.0F, 0.0F, 0.0F, 0.0);
        check(Math.abs(bobbed.tx() - idle.tx()) > 0.002F || Math.abs(bobbed.ty() - idle.ty()) > 0.002F,
            "walk bob moves gun");
    }
}
