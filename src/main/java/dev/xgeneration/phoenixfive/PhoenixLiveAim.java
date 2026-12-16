package dev.xgeneration.phoenixfive;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Visual prediction only. The server still controls when a beam exists and all combat results. */
final class PhoenixLiveAim {
    private PhoenixLiveAim() {}

    record Frame(Vec3 eye, Vec3 direction, Vec3 right, Vec3 leftEye, Vec3 rightEye,
                 Vec3 muzzle, Vec3 target, double distance) {}

    static Frame localFrame(ClientLevel level, LocalPlayer player, float partial, boolean wrath, boolean dark) {
        // Rotation is already updated from local mouse input. Never interpolate it across game ticks.
        Vec3 direction = player.getViewVector(1.0f).normalize();
        Vec3 eye = player.getEyePosition(partial);
        Vec3 start = eye.add(0, -0.04, 0);
        var status = PhoenixFiveClient.activeStatuses().get(player.getId());
        float rage = status == null ? 0 : Mth.clamp(status.rage, 0, 100);
        double multiplier = dark ? 1.5 : 1 + 0.35 * rage / 100;
        double reach = (wrath ? 60 : 30) * multiplier;
        Vec3 far = start.add(direction.scale(reach));
        HitResult block = level.clip(new ClipContext(start, far, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        double distance = block.getType() == HitResult.Type.BLOCK ? start.distanceTo(block.getLocation()) : reach;
        if (!wrath && distance > 1.e-4) {
            double hitRadius = .95 * multiplier;
            Vec3 limit = start.add(direction.scale(distance));
            double closest = distance;
            for (LivingEntity entity : level.getEntitiesOfClass(LivingEntity.class,
                    new AABB(start, limit).inflate(hitRadius + 1),
                    c -> c != player && c.isAlive() && !c.isSpectator() && !player.isAlliedTo(c))) {
                Vec3 center = entity.getBoundingBox().getCenter();
                Vec3 relative = center.subtract(start);
                double along = relative.dot(direction);
                if (along <= 0 || along >= closest) continue;
                Vec3 onRay = direction.scale(along);
                double radius = hitRadius + entity.getBbWidth() * .5;
                if (relative.distanceToSqr(onRay) > radius * radius) continue;
                if (level.clip(new ClipContext(start, center, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player))
                        .getType() != HitResult.Type.BLOCK) closest = along;
            }
            distance = closest;
        }
        Vec3 target = start.add(direction.scale(distance));
        // Use the same ray for muzzle placement and endpoint, while keeping the visor clear in first person.
        Vec3 worldUp = Math.abs(direction.y) > .96 ? new Vec3(0, 0, 1) : new Vec3(0, 1, 0);
        Vec3 right = direction.cross(worldUp).normalize();
        Vec3 cameraUp = right.cross(direction).normalize();
        boolean firstPerson = Minecraft.getInstance().options.getCameraType().isFirstPerson();
        Vec3 eyeCenter = firstPerson ? eye.add(direction.scale(.46)).subtract(cameraUp.scale(.11))
                : start.add(direction.scale(.28));
        Vec3 muzzle = firstPerson ? eye.add(direction.scale(.65)).subtract(cameraUp.scale(.16))
                : start.add(direction.scale(.42));
        double separation = firstPerson ? .165 : .145;
        return new Frame(start, direction, right, eyeCenter.subtract(right.scale(separation)),
                eyeCenter.add(right.scale(separation)), muzzle, target, distance);
    }

    static Vec3 smoothTarget(Vec3 previous, Vec3 latest, float elapsedTicks) {
        double fraction = Mth.clamp(elapsedTicks / 2.0, 0.0, 1.0);
        return previous.lerp(latest, fraction * fraction * (3 - 2 * fraction));
    }
}
