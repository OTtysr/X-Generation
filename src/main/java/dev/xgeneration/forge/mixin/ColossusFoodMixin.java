package dev.xgeneration.forge.mixin;

import dev.xgeneration.colossus.Colossus;
import dev.xgeneration.beast.Beast;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.level.GameRules;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(FoodData.class)
abstract class ColossusFoodMixin {
    @Unique private Player xgeneration$owner;
    @Unique private int xgeneration$regenClock;

    @Inject(method="tick(Lnet/minecraft/world/entity/player/Player;)V",at=@At("HEAD"),cancellable=true)
    private void xgeneration$steelNutrition(Player player,CallbackInfo ci){
        xgeneration$owner=player;
        if(player.level().isClientSide||!Colossus.steel(player)){
            xgeneration$regenClock=0;
            return;
        }
        // Do not change the real food or saturation counters, including if steel is activated hungry.
        // Eating and non-food healing keep their original behavior; only this metabolism tick is replaced.
        var food=(FoodData)(Object)this;
        if(player.isAlive()&&player.isHurt()&&food.getFoodLevel()>=18
                &&player.level().getGameRules().getBoolean(GameRules.RULE_NATURAL_REGENERATION)){
            if(++xgeneration$regenClock>=160){
                xgeneration$regenClock=0;
                player.heal(1f);
            }
        }else xgeneration$regenClock=0;
        ci.cancel();
    }

    @Inject(method="addExhaustion(F)V",at=@At("HEAD"),cancellable=true)
    private void xgeneration$steelExhaustion(float added,CallbackInfo ci){
        if(xgeneration$owner!=null&&!xgeneration$owner.level().isClientSide&&Colossus.steel(xgeneration$owner))ci.cancel();
    }
    @ModifyVariable(method="addExhaustion(F)V",at=@At("HEAD"),argsOnly=true,ordinal=0)
    private float xgeneration$beastExhaustion(float added){
        var player=xgeneration$owner;
        return player!=null&&!player.level().isClientSide&&player.isAlive()
            &&!player.isSpectator()&&Beast.appearance(player)?added*.90f:added;
    }
}
