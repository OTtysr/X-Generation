package dev.xgeneration.forge.mixin;

import net.minecraft.world.entity.projectile.ThrownTrident;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ThrownTrident.class)
public interface MagnetoLodgedTridentAccessor {
    @Accessor("dealtDamage") void xgeneration$setDealtDamage(boolean dealt);
}
