package dev.xgeneration.forge.mixin;

import dev.xgeneration.colossus.Colossus;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(Player.class)
abstract class ColossusPeacefulMixin {
    // Peaceful also heals and refills food from Player.aiStep, separately from FoodData.tick.
    @Redirect(method="aiStep()V",at=@At(value="INVOKE",target="Lnet/minecraft/world/entity/player/Player;heal(F)V"))
    private void xgeneration$steelPeacefulHealing(Player player,float amount){
        if(!Colossus.steel(player))player.heal(amount);
    }
    @Redirect(method="aiStep()V",at=@At(value="INVOKE",target="Lnet/minecraft/world/food/FoodData;setFoodLevel(I)V"))
    private void xgeneration$steelPeacefulFood(FoodData food,int next){
        if(!Colossus.steel((Player)(Object)this))food.setFoodLevel(next);
    }
}
