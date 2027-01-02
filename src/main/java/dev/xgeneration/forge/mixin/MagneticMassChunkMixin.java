package dev.xgeneration.forge.mixin;

import dev.xgeneration.magneto.MagneticBlockMass;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LevelChunk.class)
abstract class MagneticMassChunkMixin {
    @Inject(method="setBlockState(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Z)Lnet/minecraft/world/level/block/state/BlockState;",
        at=@At("RETURN"))
    private void xgeneration$forgetOldMass(BlockPos pos,BlockState chosen,boolean moving,CallbackInfoReturnable<BlockState> ci) {
        var chunk=(LevelChunk)(Object)this;
        BlockState old=ci.getReturnValue();
        if (old!=null && old.getBlock()!=chosen.getBlock() && chunk.getLevel() instanceof ServerLevel level)
            MagneticBlockMass.blockChanged(level,pos,old,chunk.getBlockState(pos));
    }
}
