package dev.xgeneration.forge.mixin;

import dev.xgeneration.magneto.MagneticBlockMass;
import java.util.List;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootParams;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockBehaviour.BlockStateBase.class)
abstract class MagneticMassLootMixin {
    @Inject(method="getDrops(Lnet/minecraft/world/level/storage/loot/LootParams$Builder;)Ljava/util/List;",
        at=@At("RETURN"),cancellable=true)
    private void xgeneration$replaceDrainedLoot(LootParams.Builder params, CallbackInfoReturnable<List<ItemStack>> ci) {
        if (!((Object)this instanceof BlockState state)) return;
        List<ItemStack> replaced=MagneticBlockMass.replacementDrops(state,params);
        if (replaced!=null) ci.setReturnValue(replaced);
    }
}
