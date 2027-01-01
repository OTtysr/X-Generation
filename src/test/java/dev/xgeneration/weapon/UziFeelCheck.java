package dev.xgeneration.weapon;

import dev.xgeneration.weapon.client.UziViewmodel;
import java.nio.file.Files;
import java.nio.file.Path;

/** 乌兹冲锋枪离线校验：模型资源、骨骼、中英文语言项、全自动数值、换弹节拍与视图模型位姿通道。 */
public final class UziFeelCheck {
    private static final Path ASSETS = Path.of("src/main/resources/assets/xgeneration");

    private UziFeelCheck() {
    }

    public static void main(String[] args) throws Exception {
        checkResources();
        checkNumbersAndCurves();
        checkViewmodelPose();
        System.out.println("UziFeelCheck PASS");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError("FAIL: " + message);
    }

    private static void checkResources() throws Exception {
        check(Files.isRegularFile(ASSETS.resolve("geo/item/chrome_uzi.geo.json")), "missing uzi geo");
        check(Files.isRegularFile(ASSETS.resolve("textures/item/chrome_uzi.png")), "missing uzi texture");
        check(Files.isRegularFile(ASSETS.resolve("models/item/uzi.json")), "missing uzi item model");
        String geo = Files.readString(ASSETS.resolve("geo/item/chrome_uzi.geo.json"));
        check(geo.contains("\"root\"") && geo.contains("\"magazine\"") && geo.contains("\"stock\""),
            "uzi geo must keep root/magazine/stock bones for animation hooks");
        String zh = Files.readString(ASSETS.resolve("lang/zh_cn.json"));
        String en = Files.readString(ASSETS.resolve("lang/en_us.json"));
        for (String key : new String[]{"item.xgeneration.uzi", "item.xgeneration.uzi.desc",
            "item.xgeneration.uzi.ammo", "key.xgeneration.uzi_reload",
            "key.categories.xgeneration.weapon"}) {
            check(zh.contains("\"" + key + "\""), "zh_cn missing " + key);
            check(en.contains("\"" + key + "\""), "en_us missing " + key);
        }
        check(zh.contains("镀铬乌兹冲锋枪"), "zh_cn missing uzi display name");
        check(en.contains("Chrome Uzi"), "en_us missing uzi display name");
    }

    private static void checkNumbersAndCurves() {
        check(UziFeel.MAGAZINE_SIZE == 32, "magazine size");
        check(UziFeel.FIRE_COOLDOWN_TICKS == 2, "fire cooldown ticks");
        check(1200 / UziFeel.FIRE_COOLDOWN_TICKS == 600, "600 RPM equivalence");
        check(UziFeel.FIRE_COOLDOWN_TICKS < UziFeel.RELOAD_TICKS, "cooldown must be shorter than reload");
        check(UziFeel.spreadDegrees(true, false) < UziFeel.spreadDegrees(false, false),
            "ADS spread must be tighter than hip");
        check(UziFeel.spreadDegrees(false, true) > UziFeel.spreadDegrees(false, false),
            "moving spread must be wider");
        check(UziFeel.kickPitch(true) < UziFeel.kickPitch(false), "ADS kick must be smaller");
        check(UziFeel.damage(true, 5.0) > UziFeel.damage(false, 5.0), "headshot multiplier");
        check(Math.abs(UziFeel.damage(false, 1.0) - UziFeel.BASE_DAMAGE) < 1e-6F, "base damage in falloff-free range");
        check(Math.abs(UziFeel.falloff(0.0) - 1.0F) < 1e-6F, "point blank full damage");
        check(Math.abs(UziFeel.falloff(UziFeel.RANGE) - UziFeel.FALLOFF_MIN) < 1e-6F, "max range falloff");
        float prevFalloff = 1.0F;
        for (double d = 0.0; d <= UziFeel.RANGE; d += 2.0) {
            float f = UziFeel.falloff(d);
            check(f <= prevFalloff + 1e-6F && f >= UziFeel.FALLOFF_MIN - 1e-6F, "falloff monotonic at " + d);
            prevFalloff = f;
        }

        check(UziFeel.kickYaw(0, false) != UziFeel.kickYaw(1, false), "yaw pattern must alternate");
        check(Math.abs(UziFeel.kickYaw(0, true) - UziFeel.kickYaw(0, false) * UziFeel.ADS_KICK_SCALE) < 1e-6F,
            "ADS yaw scaling");
        check(UziFeel.kickYaw(0, false) == UziFeel.kickYaw(16, false), "yaw pattern loops deterministically");

        check(UziFeel.recoilKickCurve(-1) == 0.0F, "negative fire age");
        check(UziFeel.recoilKickCurve(0) == 0.0F, "fire start at zero");
        check(Math.abs(UziFeel.recoilKickCurve(0.35) - 1.0F) < 1e-5F, "recoil peak at 0.35 tick");
        check(UziFeel.recoilKickCurve(2.0) > 0.3F, "recoil stays lively across 600 RPM interval");
        check(UziFeel.recoilKickCurve(8.0) < 0.1F, "recoil recovers within eight ticks");
        for (double age = 0.35; age < 10.0; age += 0.25) {
            check(UziFeel.recoilKickCurve(age + 0.25) < UziFeel.recoilKickCurve(age),
                "recoil must decay monotonically after peak at " + age);
        }
        check(UziFeel.shakeCurve(0) == 1.0F && UziFeel.shakeCurve(7.0) < 0.05F, "shake decay");

        check(UziFeel.reloadProgress(-1) == 0.0F && UziFeel.reloadProgress(UziFeel.RELOAD_TICKS) == 1.0F,
            "reload progress clamp");
        check(UziFeel.reloadMagDropCurve(0) == 0.0F && UziFeel.reloadMagDropCurve(UziFeel.RELOAD_TICKS) == 0.0F,
            "mag drop settles at ends");
        check(Math.abs(UziFeel.reloadMagDropCurve(10.0) - 1.0F) < 1e-6F, "mag fully dropped during beat");
        check(UziFeel.reloadMagDropCurve(3.0) > 0.0F && UziFeel.reloadMagDropCurve(3.0) < 1.0F, "mag drops gradually");
        check(UziFeel.reloadMagDropCurve(20.0) > 0.0F && UziFeel.reloadMagDropCurve(20.0) < 1.0F,
            "new mag pushed back gradually");
        for (double t = 0.0; t <= UziFeel.RELOAD_TICKS; t += 0.25) {
            if (t <= 2.0 || t >= 27.0) check(UziFeel.reloadMagDropCurve(t) == 0.0F, "mag drop outside window at " + t);
            check(UziFeel.reloadMagDropCurve(t) >= 0.0F && UziFeel.reloadMagDropCurve(t) <= 1.0F,
                "mag drop clamped at " + t);
            if (t <= 29.0 || t >= 37.5) check(UziFeel.reloadRackCurve(t) == 0.0F, "rack outside window at " + t);
        }
        check(Math.abs(UziFeel.reloadRackCurve(33.0) - 1.0F) < 1e-5F, "rack pulse peak");
        check(UziFeel.reloadRackCurve(29.0) < UziFeel.reloadRackCurve(32.0), "rack rises after mag-in beat");
        check(UziFeel.reloadRackCurve(36.0) < UziFeel.reloadRackCurve(33.0), "rack releases back");
    }

    private static void checkViewmodelPose() {
        UziViewmodel.Pose idle = UziViewmodel.sample(0.0F, -1.0, -1.0, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        UziViewmodel.Pose ads = UziViewmodel.sample(1.0F, -1.0, -1.0, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        check(idle.tx() > 0.2F && idle.ty() < -0.3F, "hip pose sits bottom-right");
        check(Math.abs(ads.tx()) < 0.01F && ads.ty() > idle.ty() && ads.tz() > idle.tz(), "ADS centers and raises gun");
        check(idle.magDownPx() == 0.0F, "idle magazine seated");

        UziViewmodel.Pose fired = UziViewmodel.sample(0.0F, 0.35, -1.0, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        check(fired.tz() > idle.tz() && fired.rx() > idle.rx(), "fire pose kicks back and pitches up");
        UziViewmodel.Pose settled = UziViewmodel.sample(0.0F, 9.0, -1.0, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        check(Math.abs(settled.tz() - idle.tz()) < 0.003F && Math.abs(settled.rx() - idle.rx()) < 0.2F,
            "fire pose recovers");
        UziViewmodel.Pose firingAgain = UziViewmodel.sample(0.0F, 2.0, -1.0, 0.0F, 1.0F, 0.0F, 0.0F, 0.0);
        check(firingAgain.tz() > idle.tz() + 0.005F, "sustained auto fire keeps recoil active");

        UziViewmodel.Pose dropping = UziViewmodel.sample(0.0F, -1.0, 10.0, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        check(dropping.magDownPx() > UziFeel.MAG_DROP_PIXELS * 0.99F, "reload lowers magazine bone");
        check(dropping.rz() < idle.rz() - 15.0F, "reload tilts gun inward");
        UziViewmodel.Pose racking = UziViewmodel.sample(0.0F, -1.0, 33.0, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        UziViewmodel.Pose beforeRack = UziViewmodel.sample(0.0F, -1.0, 29.5, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        check(racking.rx() < beforeRack.rx() - 1.5F && racking.tz() > beforeRack.tz() + 0.01F,
            "reload rack pulls gun back");
        check(racking.magDownPx() == 0.0F, "magazine seated again before racking");
        UziViewmodel.Pose done = UziViewmodel.sample(0.0F, -1.0, UziFeel.RELOAD_TICKS, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        check(Math.abs(done.tx() - idle.tx()) < 0.01F && Math.abs(done.rz() - idle.rz()) < 0.5F,
            "reload pose returns to hip");

        UziViewmodel.Pose swayed = UziViewmodel.sample(0.0F, -1.0, -1.0, 0.0F, 0.0F, 5.0F, 4.0F, 0.0);
        check(swayed.ry() > idle.ry() && swayed.rx() > idle.rx(), "sway channels drive yaw/pitch");
        UziViewmodel.Pose bobbed = UziViewmodel.sample(0.0F, -1.0, -1.0, 1.0F, 1.0F, 0.0F, 0.0F, 0.0);
        check(Math.abs(bobbed.tx() - idle.tx()) > 0.002F || Math.abs(bobbed.ty() - idle.ty()) > 0.002F,
            "walk bob moves gun");
    }
}
