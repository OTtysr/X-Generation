package dev.xgeneration.forge.mixin;

import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Preserve the vanilla hit comparison when a status tick bypasses hit cooldown. */
@Mixin(LivingEntity.class)
public interface StormDamageAccessor {
    @Accessor("lastHurt")
    float xgeneration$getPreviousHit();

    @Accessor("lastHurt")
    void xgeneration$setPreviousHit(float amount);
}
