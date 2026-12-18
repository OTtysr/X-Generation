package dev.xgeneration.mixin;

import dev.xgeneration.iceman.IceWallEntity;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySelector;
import net.minecraft.world.level.EntityGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;


@Mixin(Level.class)
abstract class IceShieldCollisionMixin implements EntityGetter {
    // The inherited vanilla shape collection, with only a circular shield
    // substituted. No interface-super bridge: Mixin misremaps that call owner.
    @Override
    public List<VoxelShape> getEntityCollisions(Entity mover,AABB bounds) {
        Level level=(Level)(Object)this;
        if (bounds.getSize()<1e-7) return List.of();
        Predicate<Entity> allowed=mover==null ? EntitySelector.CAN_BE_COLLIDED_WITH :
                EntitySelector.NO_SPECTATORS.and(mover::canCollideWith);
        AABB swept=bounds.inflate(1e-7);
        List<Entity> candidates=level.getEntities(mover,swept,allowed);
        if (candidates.isEmpty()) return List.of();
        var shapes=new ArrayList<VoxelShape>(candidates.size());
        for (Entity candidate:candidates) {
            if (candidate instanceof IceWallEntity wall && wall.roundShield()) {
                wall.appendShieldCollisions(swept,shapes);
            } else if (candidate instanceof IceWallEntity wall && wall.radial()) {
                wall.appendRadialCollisions(swept,shapes);
            } else {
                shapes.add(Shapes.create(candidate.getBoundingBox()));
            }
        }
        return List.copyOf(shapes);
    }
}
