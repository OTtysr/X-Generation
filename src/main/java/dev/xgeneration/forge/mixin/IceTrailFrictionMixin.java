
package dev.xgeneration.forge.mixin;

import dev.xgeneration.iceman.IceTerrain;
import dev.xgeneration.iceman.Iceman;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Thin entity trails do not change the friction of the real terrain beneath them. */
@Mixin(LivingEntity.class)
abstract class IceTrailFrictionMixin {
    @Redirect(method = "travel", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/block/state/BlockState;getFriction(Lnet/minecraft/world/level/LevelReader;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/entity/Entity;)F",
        remap = false))
    private float xgeneration$iceTrailFriction(BlockState state, LevelReader world, BlockPos pos, Entity actor) {
        if (actor instanceof Player player && player.onGround() && !player.isShiftKeyDown()
                && Iceman.iceForm(player) && IceTerrain.onTrail(player)) return .94f;
        return state.getFriction(world, pos, actor);
    }
}
