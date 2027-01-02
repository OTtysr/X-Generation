package dev.xgeneration.weapon;

import dev.xgeneration.weapon.client.GatlingViewmodel;
import dev.xgeneration.weapon.client.GrenadeViewmodel;
import java.nio.file.Files;
import java.nio.file.Path;

/** 加特林与破片手雷离线校验：资源/骨骼/语言项、转速射速过热曲线、手雷物理爆炸与第一人称位姿。 */
public final class GatlingGrenadeCheck {
    private static final Path ASSETS = Path.of("src/main/resources/assets/xgeneration");

    private GatlingGrenadeCheck() {
    }

    public static void main(String[] args) throws Exception {
        checkResources();
        checkGatlingNumbers();
        checkGatlingViewmodel();
        checkGrenadeNumbers();
        checkGrenadeViewmodel();
        System.out.println("GatlingGrenadeCheck PASS");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError("FAIL: " + message);
    }

    private static void checkResources() throws Exception {
        check(Files.isRegularFile(ASSETS.resolve("geo/item/chrome_gatling.geo.json")), "missing gatling geo");
        check(Files.isRegularFile(ASSETS.resolve("textures/item/chrome_gatling.png")), "missing gatling texture");
        check(Files.isRegularFile(ASSETS.resolve("models/item/gatling.json")), "missing gatling item model");
        check(Files.isRegularFile(ASSETS.resolve("geo/item/chrome_grenade.geo.json")), "missing grenade geo");
        check(Files.isRegularFile(ASSETS.resolve("textures/item/chrome_grenade.png")), "missing grenade texture");
        check(Files.isRegularFile(ASSETS.resolve("models/item/frag_grenade.json")), "missing grenade item model");
        String gatlingGeo = Files.readString(ASSETS.resolve("geo/item/chrome_gatling.geo.json"));
        check(gatlingGeo.contains("\"root\"") && gatlingGeo.contains("\"rotor\""), "gatling geo must keep root/rotor bones");
        String grenadeGeo = Files.readString(ASSETS.resolve("geo/item/chrome_grenade.geo.json"));
        check(grenadeGeo.contains("\"root\"") && grenadeGeo.contains("\"lever\"") && grenadeGeo.contains("\"ring\""),
            "grenade geo must keep root/lever/ring bones");
        String zh = Files.readString(ASSETS.resolve("lang/zh_cn.json"));
        String en = Files.readString(ASSETS.resolve("lang/en_us.json"));
        for (String key : new String[]{
            "item.xgeneration.gatling", "item.xgeneration.gatling.ammo", "item.xgeneration.gatling.desc",
            "item.xgeneration.gatling.overheated", "item.xgeneration.frag_grenade",
            "item.xgeneration.frag_grenade.desc", "entity.xgeneration.frag_grenade",
            "key.xgeneration.gatling_reload", "key.categories.xgeneration.weapon"}) {
            check(zh.contains("\"" + key + "\""), "zh_cn missing " + key);
            check(en.contains("\"" + key + "\""), "en_us missing " + key);
        }
        check(zh.contains("镀铬加特林") && zh.contains("镀铬破片手雷"), "zh_cn missing weapon names");
    }

    private static void checkGatlingNumbers() {
        check(GatlingFeel.MAGAZINE_SIZE == 120, "gatling belt size");
        check(GatlingFeel.RELOAD_TICKS > 0 && GatlingFeel.RELOAD_TICKS < 100, "gatling reload duration");
        check(GatlingFeel.FIRE_SPIN_THRESHOLD > 0.0F && GatlingFeel.FIRE_SPIN_THRESHOLD < 1.0F, "spin threshold range");
        check(GatlingFeel.roundsPerSecond(0.0F) == 0.0F, "no shots at zero spin");
        check(GatlingFeel.roundsPerSecond(GatlingFeel.FIRE_SPIN_THRESHOLD - 0.01F) == 0.0F, "no shots below threshold");
        check(Math.abs(GatlingFeel.roundsPerSecond(GatlingFeel.FIRE_SPIN_THRESHOLD) - GatlingFeel.RATE_MIN) < 1e-4F,
            "threshold rate");
        check(Math.abs(GatlingFeel.roundsPerSecond(1.0F) - GatlingFeel.RATE_MAX) < 1e-4F, "full spin rate");
        float prevRate = -1.0F;
        for (float spin = 0.0F; spin <= 1.0001F; spin += 0.05F) {
            float rate = GatlingFeel.roundsPerSecond(spin);
            check(rate >= prevRate, "rate must be monotonic with spin at " + spin);
            prevRate = rate;
        }
        float spin = 0.0F;
        for (int i = 0; i < 14; i++) spin = GatlingFeel.advanceSpin(spin, true, false);
        check(Math.abs(spin - 1.0F) < 1e-4F, "spin reaches full in 14 ticks");
        float cooled = spin;
        for (int i = 0; i < 20; i++) cooled = GatlingFeel.advanceSpin(cooled, false, false);
        check(cooled == 0.0F, "spin decays to zero in 20 ticks");
        check(GatlingFeel.advanceSpin(0.5F, true, true) < 0.5F, "overheated cannot spin up");

        check(GatlingFeel.spreadDegrees(false, false, 1.0F) > GatlingFeel.spreadDegrees(false, false, 0.0F),
            "spread grows with spin");
        check(GatlingFeel.spreadDegrees(true, false, 0.7F) < GatlingFeel.spreadDegrees(false, false, 0.7F),
            "ADS spread tighter");
        check(GatlingFeel.spreadDegrees(false, true, 0.5F) > GatlingFeel.spreadDegrees(false, false, 0.5F),
            "moving spread wider");
        check(GatlingFeel.kickPitch(false, 1.0F) > GatlingFeel.kickPitch(false, 0.4F), "kick grows with spin");
        check(GatlingFeel.kickPitch(true, 1.0F) < GatlingFeel.kickPitch(false, 1.0F), "ADS kick smaller");
        check(GatlingFeel.kickYaw(0, false, 1.0F) != GatlingFeel.kickYaw(1, false, 1.0F), "yaw pattern alternates");
        check(GatlingFeel.kickYaw(0, false, 1.0F) == GatlingFeel.kickYaw(8, false, 1.0F), "yaw pattern loops");
        check(GatlingFeel.damage(true) > GatlingFeel.damage(false), "gatling headshot multiplier");
        check(GatlingFeel.BASE_DAMAGE > 3.5F && GatlingFeel.BASE_DAMAGE <= 5.0F, "gatling damage slightly buffed");
        check(GatlingFeel.cinematicTarget(false, 1.0F, true) == 0.0F, "no cinematic when not holding gatling");
        check(GatlingFeel.cinematicTarget(true, 1.0F, false) == 1.0F, "full spin reaches full cinematic");
        check(GatlingFeel.cinematicTarget(true, 0.0F, true) > 0.4F, "ADS bracing triggers partial cinematic");
        check(GatlingFeel.cinematicFovMultiplier(1.0F, 0.0F) < 1.0F, "cinematic narrows FOV gently");
        check(GatlingFeel.cinematicBarHeight(1080, 0.0F) == 0 && GatlingFeel.cinematicBarHeight(1080, 1.0F) > 60,
            "cinematic bars scale cleanly with alpha");

        float heat = 0.0F;
        int shots = 0;
        while (!GatlingFeel.isOverheated(heat) && shots < 500) {
            heat = GatlingFeel.addShotHeat(heat);
            shots++;
        }
        check(GatlingFeel.isOverheated(heat), "continuous fire reaches overheat");
        check(shots >= 50 && shots <= 100, "overheat should land in a fair shot window, got " + shots);
        check(GatlingFeel.coolHeat(90.0F, 5L) == 90.0F, "heat cooling delayed right after firing");
        check(GatlingFeel.coolHeat(90.0F, GatlingFeel.HEAT_COOL_DELAY_TICKS + 1L) < 90.0F,
            "heat cools after delay");
        check(Math.abs(GatlingFeel.ventHeat(100.0F, 0.0F) - 100.0F) < 1e-4F, "vent starts at 100");
        check(Math.abs(GatlingFeel.ventHeat(100.0F, GatlingFeel.OVERHEAT_VENT_TICKS) - GatlingFeel.OVERHEAT_RESIDUAL_HEAT) < 1e-4F,
            "vent ends at residual heat");
        check(GatlingFeel.heatColor(0.0F) != GatlingFeel.heatColor(1.0F), "heat colors differ");
        check(GatlingFeel.recoilKickCurve(0.35) > 0.99F && GatlingFeel.recoilKickCurve(4.0) < 0.2F, "recoil curve");
        check(GatlingFeel.shakeCurve(0.0F) == 1.0F && GatlingFeel.shakeCurve(5.0F) < 0.2F, "shake decay");
        float lowerPeak = 0.0F;
        float boxPeak = 0.0F;
        float beltPeak = 0.0F;
        for (double t = 0.0; t <= GatlingFeel.RELOAD_TICKS; t += 0.25) {
            lowerPeak = Math.max(lowerPeak, GatlingFeel.reloadLowerCurve(t));
            boxPeak = Math.max(boxPeak, GatlingFeel.reloadBoxCurve(t));
            beltPeak = Math.max(beltPeak, GatlingFeel.reloadBeltCurve(t));
        }
        check(lowerPeak > 0.99F && boxPeak > 0.99F && beltPeak > 0.99F, "reload phase pulses peak");
        check(GatlingFeel.reloadProgress(GatlingFeel.RELOAD_TICKS) == 1.0F, "reload progress clamps");
    }

    private static void checkGatlingViewmodel() {
        GatlingViewmodel.Pose idle = GatlingViewmodel.sample(0.0F, -1.0, -1.0, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        GatlingViewmodel.Pose ads = GatlingViewmodel.sample(1.0F, -1.0, -1.0, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        check(idle.tx() > 0.3F && idle.ty() < -0.25F, "gatling hip sits bottom-right");
        check(Math.abs(ads.tx()) < 0.01F && ads.ty() > idle.ty() && ads.tz() > idle.tz(), "gatling ADS centers and raises");
        GatlingViewmodel.Pose fired = GatlingViewmodel.sample(0.0F, 0.35, -1.0, 0.0F, 0.0F, 0.0F, 0.0F, 1.0F, 0.0F, 0.0);
        check(fired.tz() > idle.tz() && fired.rx() > idle.rx(), "gatling fire kicks back and up");
        GatlingViewmodel.Pose settled = GatlingViewmodel.sample(0.0F, 6.0, -1.0, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        check(Math.abs(settled.tz() - idle.tz()) < 0.01F, "gatling fire recovers");
        GatlingViewmodel.Pose reload = GatlingViewmodel.sample(0.0F, -1.0, 20.0, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        check(reload.rz() < idle.rz() - 15.0F && reload.ty() < idle.ty() - 0.05F, "gatling reload tilts and lowers");
        GatlingViewmodel.Pose done = GatlingViewmodel.sample(0.0F, -1.0, GatlingFeel.RELOAD_TICKS, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        check(Math.abs(done.rz() - idle.rz()) < 0.5F, "gatling reload returns to hip");
        GatlingViewmodel.Pose overheat = GatlingViewmodel.sample(0.0F, -1.0, -1.0, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F, 1.0F, 0.123);
        check(overheat.rx() > idle.rx() + 1.0F, "overheat lifts and shakes gun");
        GatlingViewmodel.Pose swayed = GatlingViewmodel.sample(0.0F, -1.0, -1.0, 0.0F, 0.0F, 5.0F, 4.0F, 0.0F, 0.0F, 0.0);
        check(swayed.ry() > idle.ry() && swayed.rx() > idle.rx(), "gatling sway channels");
    }

    private static void checkGrenadeNumbers() {
        check(GrenadeFeel.FUSE_TICKS == 60, "grenade fuse 3 seconds");
        check(GrenadeFeel.THROW_COOLDOWN_TICKS > 0 && GrenadeFeel.THROW_COOLDOWN_TICKS < GrenadeFeel.FUSE_TICKS,
            "throw cooldown shorter than fuse");
        check(GrenadeFeel.MAX_STACK >= 8, "grenade stack size");
        check(GrenadeFeel.fuseProgress(0) == 0.0F && GrenadeFeel.fuseProgress(60) == 1.0F, "fuse progress clamps");
        float center = GrenadeFeel.damageAt(0.0, false, false);
        float half = GrenadeFeel.damageAt(GrenadeFeel.BLAST_RADIUS * 0.5, false, false);
        float edge = GrenadeFeel.damageAt(GrenadeFeel.BLAST_RADIUS * 0.98, false, false);
        check(Math.abs(center - GrenadeFeel.MAX_DAMAGE) < 1e-3F, "center damage equals max");
        check(half < center && half > edge && edge > 0.0F, "damage falls off with distance");
        check(GrenadeFeel.damageAt(GrenadeFeel.BLAST_RADIUS + 0.1, false, false) == 0.0F, "outside radius no damage");
        check(Math.abs(GrenadeFeel.damageAt(0.0, true, false) - center * GrenadeFeel.SELF_DAMAGE_MULT) < 1e-3F,
            "self damage multiplier");
        check(GrenadeFeel.damageAt(1.0, false, true) < GrenadeFeel.damageAt(1.0, false, false), "cover reduces damage");
        check(GrenadeFeel.knockbackAt(0.0, false) > GrenadeFeel.knockbackAt(2.0, false), "knockback falls off");
        check(GrenadeFeel.knockbackAt(1.0, true) < GrenadeFeel.knockbackAt(1.0, false), "cover reduces knockback");
        double bounced = GrenadeFeel.bounceVertical(-0.4);
        check(bounced > 0.0 && bounced < 0.4, "vertical bounce loses energy");
        check(GrenadeFeel.bounceVertical(-0.02) == 0.0, "slow impact settles on floor");
        check(GrenadeFeel.groundFriction(0.05) < GrenadeFeel.groundFriction(0.5), "rolling resists less than resting");
        check(GrenadeFeel.throwSpeed() > 1.0 && GrenadeFeel.throwSpeed() < 1.6, "throw speed range");
    }

    private static void checkGrenadeViewmodel() {
        GrenadeViewmodel.Pose idle = GrenadeViewmodel.sample(-1.0, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        check(idle.visible() && idle.tx() > 0.3F && idle.ty() < -0.2F, "grenade idles bottom-right");
        check(idle.leverPop() == 0.0F && idle.ringPull() == 0.0F, "idle pin intact");
        GrenadeViewmodel.Pose pin = GrenadeViewmodel.sample(3.2, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        check(pin.leverPop() > 0.5F && pin.ringPull() > 0.5F && pin.visible(), "pin pull animates ring and lever");
        GrenadeViewmodel.Pose windup = GrenadeViewmodel.sample(6.5, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        check(windup.tz() > idle.tz() && windup.tx() > idle.tx() && windup.visible(), "windup draws hand back");
        GrenadeViewmodel.Pose release = GrenadeViewmodel.sample(10.0, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        check(release.tz() < windup.tz() - 0.4F && release.rx() > 20.0F, "release throws forward with spin");
        GrenadeViewmodel.Pose follow = GrenadeViewmodel.sample(14.0, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        check(!follow.visible(), "grenade leaves hand during follow-through");
        GrenadeViewmodel.Pose after = GrenadeViewmodel.sample(GrenadeFeel.THROW_ANIM_TICKS + 1.0, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        check(after.visible() && Math.abs(after.tx() - idle.tx()) < 0.02F, "pose returns to idle after animation");
        GrenadeViewmodel.Pose swayed = GrenadeViewmodel.sample(-1.0, 0.0F, 0.0F, 5.0F, 4.0F, 0.0);
        check(swayed.ry() > idle.ry() && swayed.rx() > idle.rx(), "grenade sway channels");
        // 阶段交界连续性检查（消除拔环→后摆、后摆→出手时的瞬移跳变）
        GrenadeViewmodel.Pose b1 = GrenadeViewmodel.sample(GrenadeFeel.THROW_PIN_END - 0.001, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        GrenadeViewmodel.Pose a1 = GrenadeViewmodel.sample(GrenadeFeel.THROW_PIN_END + 0.001, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        check(Math.abs(b1.tx() - a1.tx()) < 0.01F && Math.abs(b1.ty() - a1.ty()) < 0.01F
            && Math.abs(b1.tz() - a1.tz()) < 0.01F, "pin->windup transition must be continuous");
        GrenadeViewmodel.Pose b2 = GrenadeViewmodel.sample(GrenadeFeel.THROW_WINDUP_END - 0.001, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        GrenadeViewmodel.Pose a2 = GrenadeViewmodel.sample(GrenadeFeel.THROW_WINDUP_END + 0.001, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
        check(Math.abs(b2.tx() - a2.tx()) < 0.01F && Math.abs(b2.ty() - a2.ty()) < 0.01F
            && Math.abs(b2.tz() - a2.tz()) < 0.01F, "windup->release transition must be continuous");
    }
}
