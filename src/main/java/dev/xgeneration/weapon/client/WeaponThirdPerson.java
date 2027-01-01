package dev.xgeneration.weapon.client;

import dev.xgeneration.deadpool.client.DeadpoolRackClient;
import dev.xgeneration.weapon.DeadpoolKatana;
import dev.xgeneration.weapon.DeadpoolKatanaFeel;
import dev.xgeneration.weapon.DesertEagle;
import dev.xgeneration.weapon.DesertEagleFeel;
import dev.xgeneration.weapon.Gatling;
import dev.xgeneration.weapon.GatlingFeel;
import dev.xgeneration.weapon.Grenade;
import dev.xgeneration.weapon.GrenadeFeel;
import dev.xgeneration.weapon.Shotgun;
import dev.xgeneration.weapon.ShotgunFeel;
import dev.xgeneration.weapon.Uzi;
import dev.xgeneration.weapon.UziFeel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/**
 * 五把武器的第三人称持枪、瞄准、后坐、换弹与投掷动作（含双手支撑与袖筒同步）。
 *
 * <p>在 {@code PlayerModel.setupAnim} 末尾由 {@code WeaponThirdPersonMixin} 调用，
 * 不扩展原版 {@code HumanoidModel.ArmPose} 枚举，彻底规避 Forge 延迟加载导致的 switch 表越界崩溃。</p>
 */
public final class WeaponThirdPerson {
    private WeaponThirdPerson() {
    }

    public static void apply(PlayerModel<?> model, Player player) {
        if (player == null || !player.isAlive() || player.isSpectator() || player.isUsingItem()) return;
        // 死侍挂架收纳/拔出伸手动画进行期间主动让位。
        if (DeadpoolRackClient.hasActiveReach(player.getId())) return;
        ItemStack stack = player.getMainHandItem();
        boolean holdingKatana = DeadpoolKatana.canUseCombo(player) && DeadpoolKatana.isHoldingAny(player);
        if (stack.isEmpty() && !holdingKatana) return;

        HumanoidArm hand = player.getMainArm();
        boolean posed = false;
        if (stack.is(DesertEagle.ITEM.get())) {
            poseDesertEagle(model, player, hand);
            posed = true;
        } else if (stack.is(Uzi.ITEM.get())) {
            poseUzi(model, player, hand);
            posed = true;
        } else if (stack.is(Shotgun.ITEM.get())) {
            poseShotgun(model, player, hand);
            posed = true;
        } else if (stack.is(Gatling.ITEM.get())) {
            poseGatling(model, player, hand);
            posed = true;
        } else if (stack.is(Grenade.ITEM.get())) {
            poseGrenade(model, player, hand);
            posed = true;
        } else if (holdingKatana) {
            poseDeadpoolKatana(model, player);
            posed = true;
        }
        if (posed) {
            model.rightSleeve.copyFrom(model.rightArm);
            model.leftSleeve.copyFrom(model.leftArm);
        }
    }

    private static boolean isLocal(Player player) {
        var mc = Minecraft.getInstance();
        return mc.player != null && player == mc.player;
    }

    private static float clampPitch(PlayerModel<?> model) {
        return Mth.clamp(model.head.xRot, -1.05F, 1.05F);
    }

    private static float clampYaw(PlayerModel<?> model) {
        return Mth.clamp(model.head.yRot, -0.75F, 0.75F);
    }

    private static void poseDesertEagle(PlayerModel<?> model, Player player, HumanoidArm hand) {
        boolean right = hand == HumanoidArm.RIGHT;
        float dir = right ? 1.0F : -1.0F;
        ModelPart main = right ? model.rightArm : model.leftArm;
        ModelPart off = right ? model.leftArm : model.rightArm;
        float pitch = clampPitch(model);
        float yaw = clampYaw(model);

        float ads = 0.0F;
        double fireAge = -1.0;
        double reloadElapsed = -1.0;
        if (isLocal(player)) {
            long now = System.nanoTime();
            ads = DesertEagleClient.thirdPersonAds();
            fireAge = DesertEagleClient.thirdPersonFireAge(now);
            reloadElapsed = DesertEagleClient.thirdPersonReloadElapsed(now);
        }

        float kick = DesertEagleFeel.recoilKickCurve(fireAge);
        float mainX = Mth.lerp(ads, -1.42F, -1.55F) + pitch - kick * 0.34F;
        float mainY = Mth.lerp(ads, -0.10F, -0.05F) * dir + yaw;
        float mainZ = kick * 0.08F * dir;
        float offX = Mth.lerp(ads, -1.36F, -1.52F) + pitch - kick * 0.28F;
        float offY = Mth.lerp(ads, 0.52F, 0.58F) * dir + yaw;
        float offZ = -0.06F * dir;

        if (reloadElapsed >= 0.0 && reloadElapsed < DesertEagleFeel.RELOAD_TICKS) {
            float p = DesertEagleFeel.reloadProgress(reloadElapsed);
            float hold = smoothstep(Mth.clamp(p / 0.14F, 0.0F, 1.0F))
                * (1.0F - smoothstep(Mth.clamp((p - 0.86F) / 0.14F, 0.0F, 1.0F)));
            float magOut = DesertEagleFeel.reloadMagOutCurve(reloadElapsed);
            float magIn = DesertEagleFeel.reloadMagInCurve(reloadElapsed);
            float rack = DesertEagleFeel.reloadRackCurve(reloadElapsed);
            mainX = Mth.lerp(hold, mainX, -1.16F + pitch * 0.45F - rack * 0.10F);
            mainY = Mth.lerp(hold, mainY, -0.34F * dir + yaw * 0.5F);
            mainZ = Mth.lerp(hold, mainZ, -0.32F * dir);
            offX = Mth.lerp(hold, offX, -0.78F + magOut * 0.35F - magIn * 0.40F - rack * 0.35F);
            offY = Mth.lerp(hold, offY, (0.48F + rack * 0.16F) * dir + yaw * 0.5F);
            offZ = Mth.lerp(hold, offZ, -0.16F * dir);
        }

        main.xRot = mainX;
        main.yRot = mainY;
        main.zRot = mainZ;
        off.xRot = offX;
        off.yRot = offY;
        off.zRot = offZ;
    }

    private static void poseUzi(PlayerModel<?> model, Player player, HumanoidArm hand) {
        boolean right = hand == HumanoidArm.RIGHT;
        float dir = right ? 1.0F : -1.0F;
        ModelPart main = right ? model.rightArm : model.leftArm;
        ModelPart off = right ? model.leftArm : model.rightArm;
        float pitch = clampPitch(model);
        float yaw = clampYaw(model);

        float ads = 0.0F;
        double fireAge = -1.0;
        double reloadElapsed = -1.0;
        if (isLocal(player)) {
            long now = System.nanoTime();
            ads = UziClient.thirdPersonAds();
            fireAge = UziClient.thirdPersonFireAge(now);
            reloadElapsed = UziClient.thirdPersonReloadElapsed(now);
        }

        float kick = UziFeel.recoilKickCurve(fireAge);
        float mainX = Mth.lerp(ads, -1.38F, -1.54F) + pitch - kick * 0.18F;
        float mainY = Mth.lerp(ads, -0.14F, -0.06F) * dir + yaw;
        float mainZ = kick * 0.05F * dir;
        float offX = Mth.lerp(ads, -1.34F, -1.52F) + pitch - kick * 0.16F;
        float offY = Mth.lerp(ads, 0.54F, 0.60F) * dir + yaw;
        float offZ = -0.08F * dir;

        if (reloadElapsed >= 0.0 && reloadElapsed < UziFeel.RELOAD_TICKS) {
            float p = UziFeel.reloadProgress(reloadElapsed);
            float hold = smoothstep(Mth.clamp(p / 0.12F, 0.0F, 1.0F))
                * (1.0F - smoothstep(Mth.clamp((p - 0.86F) / 0.14F, 0.0F, 1.0F)));
            float drop = UziFeel.reloadMagDropCurve(reloadElapsed);
            float rack = UziFeel.reloadRackCurve(reloadElapsed);
            mainX = Mth.lerp(hold, mainX, -1.14F + pitch * 0.45F - rack * 0.08F);
            mainY = Mth.lerp(hold, mainY, -0.38F * dir + yaw * 0.5F);
            mainZ = Mth.lerp(hold, mainZ, -0.28F * dir);
            offX = Mth.lerp(hold, offX, -0.82F + drop * 0.42F - rack * 0.36F);
            offY = Mth.lerp(hold, offY, (0.50F + rack * 0.14F) * dir + yaw * 0.5F);
            offZ = Mth.lerp(hold, offZ, -0.14F * dir);
        }

        main.xRot = mainX;
        main.yRot = mainY;
        main.zRot = mainZ;
        off.xRot = offX;
        off.yRot = offY;
        off.zRot = offZ;
    }

    private static void poseShotgun(PlayerModel<?> model, Player player, HumanoidArm hand) {
        boolean right = hand == HumanoidArm.RIGHT;
        float dir = right ? 1.0F : -1.0F;
        ModelPart main = right ? model.rightArm : model.leftArm;
        ModelPart off = right ? model.leftArm : model.rightArm;
        float pitch = clampPitch(model);
        float yaw = clampYaw(model);

        float ads = 0.0F;
        double fireAge = -1.0;
        double reloadElapsed = -1.0;
        if (isLocal(player)) {
            long now = System.nanoTime();
            ads = ShotgunClient.thirdPersonAds();
            fireAge = ShotgunClient.thirdPersonFireAge(now);
            reloadElapsed = ShotgunClient.thirdPersonReloadElapsed(now);
        }

        float kick = ShotgunFeel.recoilKickCurve(fireAge);
        float pump = ShotgunFeel.pumpCurve(fireAge);
        float mainX = Mth.lerp(ads, -1.36F, -1.54F) + pitch - kick * 0.38F + pump * 0.06F;
        float mainY = Mth.lerp(ads, -0.16F, -0.08F) * dir + yaw;
        float mainZ = kick * 0.10F * dir;
        float offX = Mth.lerp(ads, -1.40F, -1.52F) + pitch - kick * 0.32F + pump * 0.30F;
        float offY = Mth.lerp(ads, 0.58F, 0.64F) * dir + yaw - pump * 0.14F * dir;
        float offZ = (-0.10F + pump * 0.12F) * dir;

        if (reloadElapsed >= 0.0 && reloadElapsed < ShotgunFeel.SHELL_LOAD_TICKS) {
            float hold = ShotgunFeel.shellHoldCurve(reloadElapsed);
            float insert = ShotgunFeel.shellInsertCurve(reloadElapsed);
            mainX = Mth.lerp(hold, mainX, -1.24F + pitch * 0.45F - insert * 0.07F);
            mainY = Mth.lerp(hold, mainY, -0.32F * dir + yaw * 0.5F);
            mainZ = Mth.lerp(hold, mainZ, -0.24F * dir);
            offX = Mth.lerp(hold, offX, -0.68F - insert * 0.44F);
            offY = Mth.lerp(hold, offY, (0.42F + insert * 0.20F) * dir + yaw * 0.5F);
            offZ = Mth.lerp(hold, offZ, -0.12F * dir);
        }

        main.xRot = mainX;
        main.yRot = mainY;
        main.zRot = mainZ;
        off.xRot = offX;
        off.yRot = offY;
        off.zRot = offZ;
    }

    private static void poseGatling(PlayerModel<?> model, Player player, HumanoidArm hand) {
        boolean right = hand == HumanoidArm.RIGHT;
        float dir = right ? 1.0F : -1.0F;
        ModelPart main = right ? model.rightArm : model.leftArm;
        ModelPart off = right ? model.leftArm : model.rightArm;
        float pitch = clampPitch(model);
        float yaw = clampYaw(model);

        float ads = 0.0F;
        double fireAge = -1.0;
        double reloadElapsed = -1.0;
        float spin = 0.0F;
        double nowSec = 0.0;
        if (isLocal(player)) {
            long now = System.nanoTime();
            ads = GatlingClient.thirdPersonAds();
            fireAge = GatlingClient.thirdPersonFireAge(now);
            reloadElapsed = GatlingClient.thirdPersonReloadElapsed(now);
            spin = GatlingClient.thirdPersonSpin();
            nowSec = WeaponMotion.timeSeconds(now);
        }

        float kick = GatlingFeel.recoilKickCurve(fireAge);
        float vib = spin * (float) Math.sin(nowSec * 52.0) * 0.025F;
        float mainX = Mth.lerp(ads, -1.34F, -1.48F) + pitch * 0.75F - kick * 0.14F + vib;
        float mainY = Mth.lerp(ads, -0.18F, -0.10F) * dir + yaw * 0.85F;
        float mainZ = (0.08F + kick * 0.04F) * dir;
        float offX = Mth.lerp(ads, -1.28F, -1.44F) + pitch * 0.75F - kick * 0.12F - vib;
        float offY = Mth.lerp(ads, 0.50F, 0.58F) * dir + yaw * 0.85F;
        float offZ = -0.10F * dir;

        if (reloadElapsed >= 0.0 && reloadElapsed < GatlingFeel.RELOAD_TICKS) {
            float p = GatlingFeel.reloadProgress(reloadElapsed);
            float hold = smoothstep(Mth.clamp(p / 0.16F, 0.0F, 1.0F))
                * (1.0F - smoothstep(Mth.clamp((p - 0.84F) / 0.16F, 0.0F, 1.0F)));
            float box = GatlingFeel.reloadBoxCurve(reloadElapsed);
            float belt = GatlingFeel.reloadBeltCurve(reloadElapsed);
            mainX = Mth.lerp(hold, mainX, -1.06F + pitch * 0.35F);
            mainY = Mth.lerp(hold, mainY, -0.32F * dir + yaw * 0.45F);
            mainZ = Mth.lerp(hold, mainZ, -0.22F * dir);
            offX = Mth.lerp(hold, offX, -0.64F + box * 0.38F - belt * 0.36F);
            offY = Mth.lerp(hold, offY, (0.44F + belt * 0.16F) * dir + yaw * 0.45F);
            offZ = Mth.lerp(hold, offZ, -0.14F * dir);
        }

        main.xRot = mainX;
        main.yRot = mainY;
        main.zRot = mainZ;
        off.xRot = offX;
        off.yRot = offY;
        off.zRot = offZ;
    }

    private static void poseGrenade(PlayerModel<?> model, Player player, HumanoidArm hand) {
        boolean right = hand == HumanoidArm.RIGHT;
        float dir = right ? 1.0F : -1.0F;
        ModelPart main = right ? model.rightArm : model.leftArm;
        ModelPart off = right ? model.leftArm : model.rightArm;
        float pitch = clampPitch(model);
        float yaw = clampYaw(model);

        double elapsed = isLocal(player) ? GrenadeClient.thirdPersonThrowElapsed(System.nanoTime()) : -1.0;
        float mainX = -0.78F + pitch * 0.45F;
        float mainY = -0.12F * dir + yaw * 0.6F;
        float mainZ = 0.06F * dir;

        if (elapsed >= 0.0 && elapsed < GrenadeFeel.THROW_ANIM_TICKS) {
            if (elapsed < GrenadeFeel.THROW_PIN_END) {
                float p = smoothstep((float) (elapsed / GrenadeFeel.THROW_PIN_END));
                mainX = Mth.lerp(p, mainX, -1.24F + pitch * 0.4F);
                mainY = Mth.lerp(p, mainY, -0.34F * dir + yaw * 0.5F);
                mainZ = Mth.lerp(p, mainZ, -0.18F * dir);
                off.xRot = Mth.lerp(p, off.xRot, -1.28F + pitch * 0.4F);
                off.yRot = Mth.lerp(p, off.yRot, 0.56F * dir + yaw * 0.5F);
                off.zRot = Mth.lerp(p, off.zRot, -0.12F * dir);
            } else if (elapsed < GrenadeFeel.THROW_WINDUP_END) {
                float p = smoothstep((float) ((elapsed - GrenadeFeel.THROW_PIN_END)
                    / (GrenadeFeel.THROW_WINDUP_END - GrenadeFeel.THROW_PIN_END)));
                mainX = Mth.lerp(p, -1.24F, -2.65F) + pitch * 0.35F;
                mainY = Mth.lerp(p, -0.34F, 0.22F) * dir + yaw * 0.5F;
                mainZ = Mth.lerp(p, -0.18F, 0.30F) * dir;
                off.xRot = Mth.lerp(p, -1.28F, -1.08F + pitch * 0.4F);
                off.yRot = Mth.lerp(p, 0.56F, 0.14F) * dir + yaw * 0.5F;
            } else if (elapsed < GrenadeFeel.THROW_RELEASE_END) {
                float p = smoothstep((float) ((elapsed - GrenadeFeel.THROW_WINDUP_END)
                    / (GrenadeFeel.THROW_RELEASE_END - GrenadeFeel.THROW_WINDUP_END)));
                mainX = Mth.lerp(p, -2.65F, -0.45F) + pitch * 0.45F;
                mainY = Mth.lerp(p, 0.22F, -0.36F) * dir + yaw * 0.5F;
                mainZ = Mth.lerp(p, 0.30F, -0.18F) * dir;
                off.xRot = Mth.lerp(p, -1.08F, -0.42F);
                off.yRot = Mth.lerp(p, 0.14F * dir, 0.0F);
            } else {
                float p = smoothstep((float) ((elapsed - GrenadeFeel.THROW_RELEASE_END)
                    / (GrenadeFeel.THROW_ANIM_TICKS - GrenadeFeel.THROW_RELEASE_END)));
                mainX = Mth.lerp(p, -0.45F, mainX);
                mainY = Mth.lerp(p, -0.36F * dir, mainY);
                mainZ = Mth.lerp(p, -0.18F * dir, mainZ);
            }
        }

        main.xRot = mainX;
        main.yRot = mainY;
        main.zRot = mainZ;
    }

    private static void poseDeadpoolKatana(PlayerModel<?> model, Player player) {
        boolean mainIsRight = player.getMainArm() == HumanoidArm.RIGHT;
        boolean hasRight = DeadpoolKatana.isKatana(mainIsRight ? player.getMainHandItem() : player.getOffhandItem());
        boolean hasLeft = DeadpoolKatana.isKatana(mainIsRight ? player.getOffhandItem() : player.getMainHandItem());
        boolean dual = hasRight && hasLeft;
        float pitch = clampPitch(model);
        float yaw = clampYaw(model);
        long now = System.nanoTime();
        int entityId = player.getId();

        float bodyTwist = 0.0F;
        if (hasRight) {
            double age = DeadpoolKatanaClient.thirdPersonSwingAge(entityId, true, now);
            int combo = DeadpoolKatanaClient.thirdPersonSwingCombo(entityId, true);
            bodyTwist += poseKatanaArm(model.rightArm, true, dual, pitch, yaw, age, combo);
        }
        if (hasLeft) {
            double age = DeadpoolKatanaClient.thirdPersonSwingAge(entityId, false, now);
            int combo = DeadpoolKatanaClient.thirdPersonSwingCombo(entityId, false);
            bodyTwist += poseKatanaArm(model.leftArm, false, dual, pitch, yaw, age, combo);
        }
        if (Math.abs(bodyTwist) > 0.001F) {
            model.body.yRot += bodyTwist;
            model.jacket.copyFrom(model.body);
        }
    }

    private static float poseKatanaArm(ModelPart arm, boolean right, boolean dual,
                                       float pitch, float yaw, double age, int combo) {
        float dir = right ? 1.0F : -1.0F;
        // 双持战斗架势：双臂微抬略向外展，随时准备左右连斩；单持则略收前架。
        float baseX = (dual ? -0.78F : -0.86F) + pitch * 0.45F;
        float baseY = (dual ? -0.18F : -0.10F) * dir + yaw * 0.55F;
        float baseZ = (dual ? 0.24F : 0.14F) * dir;

        if (age < 0.0 || age >= DeadpoolKatanaFeel.SWING_DURATION_TICKS) {
            arm.xRot = baseX;
            arm.yRot = baseY;
            arm.zRot = baseZ;
            return 0.0F;
        }

        float arc = DeadpoolKatanaFeel.slashArcProgress(age);
        float env = DeadpoolKatanaFeel.swingEnvelope(age);
        int step = DeadpoolKatanaFeel.clampCombo(combo);
        float ax = baseX;
        float ay = baseY;
        float az = baseZ;
        float twist;

        if (step == 0) {
            // 斜劈：高抬蓄力 -> 疾速向内下方劈落
            ax = Mth.lerp(env, baseX, -1.25F + pitch * 0.5F) + arc * 1.15F;
            ay = baseY + (-0.42F + 1.08F * Math.max(0.0F, arc)) * dir;
            az = baseZ + (0.45F - 0.85F * Math.max(0.0F, arc)) * dir;
            twist = -0.26F * arc * dir;
        } else if (step == 1) {
            // 反手斜上挑：内低位反撩向外上方
            ax = baseX + (0.45F * env - 1.55F * Math.max(0.0F, arc));
            ay = baseY + (0.68F * env - 0.96F * Math.max(0.0F, arc)) * dir;
            az = baseZ + (-0.38F * env + 0.72F * Math.max(0.0F, arc)) * dir;
            twist = 0.24F * arc * dir;
        } else {
            // 第三段横斩：大幅度水平横扫
            ax = Mth.lerp(env, baseX, -1.48F + pitch * 0.45F);
            ay = baseY + (-0.72F + 1.72F * Math.max(0.0F, arc)) * dir;
            az = baseZ + (0.35F * env - 0.55F * Math.max(0.0F, arc)) * dir;
            twist = -0.34F * arc * dir;
        }

        arm.xRot = ax;
        arm.yRot = ay;
        arm.zRot = az;
        return twist;
    }

    private static float smoothstep(float t) {
        float c = Mth.clamp(t, 0.0F, 1.0F);
        return c * c * (3.0F - 2.0F * c);
    }
}
