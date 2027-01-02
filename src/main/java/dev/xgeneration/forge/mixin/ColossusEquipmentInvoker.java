package dev.xgeneration.forge.mixin;

import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(LivingEntity.class)
public interface ColossusEquipmentInvoker {
    @Invoker("detectEquipmentUpdates")
    void xgeneration$refreshEquipmentForSteelAttack();
}