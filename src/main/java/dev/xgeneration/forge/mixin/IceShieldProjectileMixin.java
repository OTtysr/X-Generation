package dev.xgeneration.forge.mixin;

import dev.xgeneration.iceman.IceWallEntity;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(ProjectileUtil.class)
abstract class IceShieldProjectileMixin {
    @Redirect(method={
        "getEntityHitResult(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;D)Lnet/minecraft/world/phys/EntityHitResult;",
        "getEntityHitResult(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;F)Lnet/minecraft/world/phys/EntityHitResult;"
    },at=@At(value="INVOKE",target="Lnet/minecraft/world/level/Level;getEntities(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;)Ljava/util/List;"),require=2)
    private static List<Entity> xgeneration$radialProjectileCandidates(Level level,Entity source,AABB bounds,
                                                                       Predicate<Entity> filter) {
        List<Entity> candidates=level.getEntities(source,bounds,filter);
        if(!IceWallEntity.hasRadialSpikes(level)) return candidates;
        AABB roots=bounds.inflate(6,0,6).expandTowards(0,-10,0);
        // Query only the ice type in its conservative root envelope. The original
        // native projectile/picking predicate and exact radial ray intersection
        // remain in force; no larger hitbox or additional ordinary entity is added.
        var extra=level.getEntitiesOfClass(IceWallEntity.class,roots,
                wall->wall!=source && wall.radial() && filter.test(wall));
        List<Entity> merged=null;
        for(IceWallEntity wall:extra) {
            if(candidates.contains(wall)) continue;
            if(merged==null) merged=new ArrayList<>(candidates);
            merged.add(wall);
        }
        return merged==null ? candidates : merged;
    }

    @Redirect(method={
        "getEntityHitResult(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;D)Lnet/minecraft/world/phys/EntityHitResult;",
        "getEntityHitResult(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;F)Lnet/minecraft/world/phys/EntityHitResult;"
    },at=@At(value="INVOKE",target="Lnet/minecraft/world/entity/Entity;getBoundingBox()Lnet/minecraft/world/phys/AABB;"),require=2)
    private static AABB xgeneration$roundProjectileShape(Entity entity) {
        if (entity instanceof IceWallEntity wall) {
            if (wall.roundShield()) return wall.shieldProjectileBox();
            if (wall.radial()) return wall.radialProjectileBox();
        }
        return entity.getBoundingBox();
    }
}
