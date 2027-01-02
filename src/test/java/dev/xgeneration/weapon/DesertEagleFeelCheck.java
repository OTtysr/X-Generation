package dev.xgeneration.weapon;

import dev.xgeneration.weapon.client.DesertEagleViewmodel;
import java.nio.file.Files;
import java.nio.file.Path;

/** 沙漠之鹰离线校验：模型资源、骨骼、中英文语言项、手感曲线与视图模型位姿通道。 */
public final class DesertEagleFeelCheck {
    private static final Path ASSETS = Path.of("src/main/resources/assets/xgeneration");

    private DesertEagleFeelCheck() {
    }

    public static void main(String[] args) throws Exception {
        checkResources();
        checkNumbersAndCurves();
        checkViewmodelPose();
        System.out.println("DesertEagleFeelCheck PASS");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError("FAIL: " + message);
    }

    private static void checkResources() throws Exception {
        check(Files.isRegularFile(ASSETS.resolve("geo/item/chrome_desert_eagle.geo.json")), "missing eagle geo");
        check(Files.isRegularFile(ASSETS.resolve("textures/item/chrome_desert_eagle.png")), "missing eagle texture");
        check(Files.isRegularFile(ASSETS.resolve("models/item/desert_eagle.json")), "missing eagle item model");
        String geo = Files.readString(ASSETS.resolve("geo/item/chrome_desert_eagle.geo.json"));
        check(geo.contains("\"root\"") && geo.contains("\"grip\"") && geo.contains("\"slide\""),
            "eagle geo must keep root/grip/slide bones for animation hooks");
        String zh = Files.readString(ASSETS.resolve("lang/zh_cn.json"));
        String en = Files.readString(ASSETS.resolve("lang/en_us.json"));
        for (String key : new String[]{"item.xgeneration.desert_eagle", "item.xgeneration.desert_eagle.desc",
            "item.xgeneration.desert_eagle.ammo", "key.xgeneration.desert_eagle_reload",
            "key.categories.xgeneration.weapon"}) {
            check(zh.contains("\"" + key + "\""), "zh_cn missing " + key);
            check(en.contains("\"" + key + "\""), "en_us missing " + key);
        }
        check(zh.contains("镀铬沙漠之鹰"), "zh_cn missing desert eagle display name");
    }

    private static void checkNumbersAndCurves() {
        check(DesertEagleFeel.MAGAZINE_SIZE == 7, "magazine size");
        check(DesertEagleFeel.FIRE_COOLDOWN_TICKS > 0 && DesertEagleFeel.FIRE_COOLDOWN_TICKS < DesertEagleFeel.RELOAD_TICKS,
            "cooldown must be shorter than reload");
        check(DesertEagleFeel.fireCooldownTicks(true) < DesertEagleFeel.fireCooldownTicks(false),
            "dual fire cooldown must be faster than single");
        check(DesertEagleFeel.DUAL_ALT_INTERVAL_TICKS > 0
                && DesertEagleFeel.DUAL_ALT_INTERVAL_TICKS <= DesertEagleFeel.DUAL_FIRE_COOLDOWN_TICKS / 2,
            "dual alternating interval fits cleanly inside dual gun cooldown");
        check(DesertEagleFeel.spreadDegrees(true, false) < DesertEagleFeel.spreadDegrees(false, false),
            "ADS spread must be tighter than hip");
        check(DesertEagleFeel.spreadDegrees(false, true) > DesertEagleFeel.spreadDegrees(false, false),
            "moving spread must be wider");
        check(DesertEagleFeel.kickPitch(true) < DesertEagleFeel.kickPitch(false), "ADS kick must be smaller");
        check(DesertEagleFeel.damage(true) > DesertEagleFeel.damage(false), "headshot multiplier");
        check(Math.abs(DesertEagleFeel.damage(false) - DesertEagleFeel.BASE_DAMAGE) < 1e-6F, "base damage");

        check(DesertEagleFeel.kickYaw(0, false) != DesertEagleFeel.kickYaw(1, false), "yaw pattern must alternate");
        check(Math.abs(DesertEagleFeel.kickYaw(0, true) - DesertEagleFeel.kickYaw(0, false) * DesertEagleFeel.ADS_KICK_SCALE) < 1e-6F,
            "ADS yaw scaling");
        check(DesertEagleFeel.kickYaw(0, false) == DesertEagleFeel.kickYaw(7, false), "yaw pattern loops deterministically");

        check(DesertEagleFeel.recoilKickCurve(-1) == 0.0F, "negative fire age");
        check(DesertEagleFeel.recoilKickCurve(0) == 0.0F, "fire start at zero");
        check(Math.abs(DesertEagleFeel.recoilKickCurve(0.5) - 1.0F) < 1e-5F, "recoil peak at half tick");
        check(DesertEagleFeel.recoilKickCurve(1.0) > 0.5F, "recoil still high early");
        check(DesertEagleFeel.recoilKickCurve(6.0) < 0.15F, "recoil recovers within six ticks");
        for (double age = 0.5; age < 10.0; age += 0.5) {
            check(DesertEagleFeel.recoilKickCurve(age + 0.5) < DesertEagleFeel.recoilKickCurve(age),
                "recoil must decay monotonically after peak at " + age);
        }
        check(Math.abs(DesertEagleFeel.slideCurve(0.75) - 1.0F) < 1e-5F, "slide peak");
        check(DesertEagleFeel.slideCurve(5.0) < 0.2F, "slide returns within five ticks");
        check(DesertEagleFeel.shakeCurve(0) == 1.0F && DesertEagleFeel.shakeCurve(5.0) < 0.2F, "shake decay");

        check(DesertEagleFeel.reloadProgress(-1) == 0.0F && DesertEagleFeel.reloadProgress(DesertEagleFeel.RELOAD_TICKS) == 1.0F,
            "reload progress clamp");
        float magOutPeak = 0.0F;
        float magInPeak = 0.0F;
        float rackPeak = 0.0F;
        int rackHumps = 0;
        float prev = 0.0F;
        boolean rising = false;
        for (double tick = 0.0; tick <= DesertEagleFeel.RELOAD_TICKS; tick += 0.25) {
            magOutPeak = Math.max(magOutPeak, DesertEagleFeel.reloadMagOutCurve(tick));
            magInPeak = Math.max(magInPeak, DesertEagleFeel.reloadMagInCurve(tick));
            check(DesertEagleFeel.reloadMagOutCurve(tick) == 0.0F || tick < DesertEagleFeel.RELOAD_MAG_OUT_END,
                "mag out outside first beat at " + tick);
            float rack = DesertEagleFeel.reloadRackCurve(tick);
            rackPeak = Math.max(rackPeak, rack);
            if (tick >= DesertEagleFeel.RELOAD_MAG_IN_END && tick <= DesertEagleFeel.RELOAD_RACK_END + 1e-6) {
                if (rack > prev && !rising) { rising = true; rackHumps++; }
                if (rack < prev) rising = false;
            }
            prev = rack;
        }
        check(magOutPeak > 0.99F && magOutPeak <= 1.0F, "mag out pulse peak");
        check(magInPeak > 0.99F && magInPeak <= 1.0F, "mag in pulse peak");
        check(rackPeak > 0.99F && rackPeak <= 1.0F, "rack pulse peak");
        check(rackHumps >= 2, "expect two slide-rack pulls, got " + rackHumps);
        check(DesertEagleFeel.reloadMagOutCurve(DesertEagleFeel.RELOAD_TICKS) == 0.0F, "reload pose settles after reload");
    }

    private static void checkViewmodelPose() {
        DesertEagleViewmodel.Pose idle = DesertEagleViewmodel.sample(0.0F, -1.0, -1.0, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        DesertEagleViewmodel.Pose ads = DesertEagleViewmodel.sample(1.0F, -1.0, -1.0, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        check(idle.tx() > 0.2F && idle.ty() < -0.25F, "hip pose sits bottom-right");
        check(Math.abs(ads.tx()) < 0.01F && ads.ty() > idle.ty() && ads.tz() > idle.tz(), "ADS centers and raises gun");
        check(idle.slidePx() == 0.0F, "idle slide at rest");
        DesertEagleViewmodel.Pose fired = DesertEagleViewmodel.sample(0.0F, 0.5, -1.0, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        check(fired.tz() > idle.tz() && fired.rx() > idle.rx() && fired.slidePx() > 0.8F,
            "fire pose kicks back, pitches up and racks slide");
        DesertEagleViewmodel.Pose settled = DesertEagleViewmodel.sample(0.0F, 8.0, -1.0, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        check(Math.abs(settled.tz() - idle.tz()) < 0.005F && settled.slidePx() < 0.1F, "fire pose recovers");
        DesertEagleViewmodel.Pose rack = DesertEagleViewmodel.sample(0.0F, -1.0, 26.0, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        check(rack.slidePx() > 1.2F && rack.rz() < idle.rz() - 15.0F, "reload tilts gun and racks slide");
        DesertEagleViewmodel.Pose done = DesertEagleViewmodel.sample(0.0F, -1.0, DesertEagleFeel.RELOAD_TICKS, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        check(Math.abs(done.tx() - idle.tx()) < 0.01F && Math.abs(done.rz() - idle.rz()) < 0.5F, "reload pose returns to hip");
        DesertEagleViewmodel.Pose swayed = DesertEagleViewmodel.sample(0.0F, -1.0, -1.0, 0.0F, 0.0F, 5.0F, 4.0F, 0.0);
        check(swayed.ry() > idle.ry() && swayed.rx() > idle.rx(), "sway channels drive yaw/pitch");
        DesertEagleViewmodel.Pose bobbed = DesertEagleViewmodel.sample(0.0F, -1.0, -1.0, 1.0F, 1.0F, 0.0F, 0.0F, 0.0);
        check(Math.abs(bobbed.tx() - idle.tx()) > 0.002F || Math.abs(bobbed.ty() - idle.ty()) > 0.002F, "walk bob moves gun");
    }
}
