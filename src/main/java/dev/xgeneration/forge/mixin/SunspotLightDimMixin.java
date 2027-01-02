package dev.xgeneration.forge.mixin;

import dev.xgeneration.sunspot.SunspotDimming;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LightChunkGetter;
import net.minecraft.world.level.lighting.BlockLightEngine;
import net.minecraft.world.level.lighting.BlockLightSectionStorage;
import net.minecraft.world.level.lighting.LightEngine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@SuppressWarnings("rawtypes")
@Mixin(BlockLightEngine.class)
abstract class SunspotLightDimMixin extends LightEngine {
    private static final Logger XG_LOG = LoggerFactory.getLogger("XGeneration/SunspotDim");
    private static final AtomicBoolean XG_LOGGED_ONCE = new AtomicBoolean();

    private SunspotLightDimMixin(LightChunkGetter getter, BlockLightSectionStorage storage) {
        super(getter, storage);
    }

    @Inject(method = "getEmission(JLnet/minecraft/world/level/block/state/BlockState;)I",
            at = @At("RETURN"), cancellable = true, require = 0)
    private void xgeneration$sunspotLinearDim(long packedPos, BlockState state, CallbackInfoReturnable<Integer> cir) {
        int base = cir.getReturnValueI();
        if (base <= 0) return;
        BlockGetter getter = this.chunkSource.getLevel();
        if (getter instanceof Level level) {
            int dimmed = SunspotDimming.apply(level, packedPos, base);
            if (dimmed != base) {
                if (XG_LOGGED_ONCE.compareAndSet(false, true)) {
                    XG_LOG.info("SunspotLightDimMixin active: dimmed {} from {} -> {}", state.getBlock(), base, dimmed);
                }
                cir.setReturnValue(dimmed);
            }
        }
    }
}
