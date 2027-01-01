package dev.xgeneration.weapon;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/**
 * 枪械枪口与抛壳口世界坐标计算（服务端与客户端共用）：
 * 使用完整正交视角基 {@code (look, right, up)} 与主手方向，确保火焰、烟雾与弹道曳光
 * 在第一人称、第三人称和联机视角中都严格从枪管口发出，而不会从角色头部冒出。
 */
public final class WeaponMuzzle {
    private WeaponMuzzle() {
    }

    /** 第三人称与服务端通用的真实枪口坐标（从肩部高度沿主手一侧与枪管前伸）。 */
    public static Vec3 worldMuzzle(LivingEntity shooter, double forward, double rightOffset, double downOffset) {
        Vec3 look = shooter.getViewVector(1.0F).normalize();
        Vec3 right = rightAxis(look);
        Vec3 up = right.cross(look).normalize();
        double side = shooter.getMainArm() == HumanoidArm.RIGHT ? 1.0 : -1.0;
        Vec3 shoulder = shooter.getEyePosition(1.0F).add(0.0, -0.22, 0.0);
        return shoulder
            .add(right.scale(rightOffset * side))
            .add(up.scale(-downOffset))
            .add(look.scale(forward));
    }

    /** 第一人称视图模型枪口坐标：腰射位于右下枪管口，开镜时平滑收束到准星正下方枪口（不遮眼）。 */
    public static Vec3 firstPersonMuzzle(LivingEntity shooter, float ads,
                                         double hipForward, double hipRight, double hipDown,
                                         double adsForward, double adsDown) {
        Vec3 look = shooter.getViewVector(1.0F).normalize();
        Vec3 right = rightAxis(look);
        Vec3 up = right.cross(look).normalize();
        double side = shooter.getMainArm() == HumanoidArm.RIGHT ? 1.0 : -1.0;
        float a = Mth.clamp(ads, 0.0F, 1.0F);
        double forward = Mth.lerp(a, hipForward, adsForward);
        double rightOff = Mth.lerp(a, hipRight, 0.0) * side;
        double downOff = Mth.lerp(a, hipDown, adsDown);
        return shooter.getEyePosition(1.0F)
            .add(look.scale(forward))
            .add(right.scale(rightOff))
            .add(up.scale(-downOff));
    }

    /** 按当前视角自动选择第一人称或第三人称枪口坐标。 */
    public static Vec3 viewMuzzle(LivingEntity shooter, boolean firstPerson, float ads,
                                  double hipForward, double hipRight, double hipDown,
                                  double adsForward, double adsDown,
                                  double worldForward, double worldRight, double worldDown) {
        return firstPerson
            ? firstPersonMuzzle(shooter, ads, hipForward, hipRight, hipDown, adsForward, adsDown)
            : worldMuzzle(shooter, worldForward, worldRight, worldDown);
    }

    private static Vec3 rightAxis(Vec3 look) {
        Vec3 right = look.cross(new Vec3(0.0, 1.0, 0.0));
        if (right.lengthSqr() < 1e-4) right = new Vec3(1.0, 0.0, 0.0);
        return right.normalize();
    }
}
