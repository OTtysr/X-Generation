package dev.xgeneration.forge.mixin;

import net.minecraft.world.entity.projectile.AbstractArrow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Unlodge the existing entity without serializing/restoring unrelated mod attachments. */
@Mixin(AbstractArrow.class)
public interface MagnetoLodgedArrowAccessor {
    @Accessor("inGround") boolean xgeneration$isInGround();
    @Accessor("inGround") void xgeneration$setInGround(boolean value);
    @Accessor("inGroundTime") void xgeneration$setInGroundTime(int ticks);
}
