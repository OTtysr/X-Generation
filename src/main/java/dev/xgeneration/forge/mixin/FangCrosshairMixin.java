package dev.xgeneration.forge.mixin;

import dev.xgeneration.feral.FangClawRecovery;
import dev.xgeneration.feral.FangCombat;
import net.minecraft.client.AttackIndicatorStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.gui.Gui;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.Slice;

@Mixin(Gui.class)
abstract class FangCrosshairMixin {
    // Mask only the attack-indicator option read. Never change the saved setting
    // or the player's real charge; vanilla draws the crosshair/hotbar bar itself.
    @Redirect(method={"renderCrosshair","renderHotbar"}, slice=@Slice(from=@At(value="INVOKE",
            target="Lnet/minecraft/client/Options;attackIndicator()Lnet/minecraft/client/OptionInstance;")),
            at=@At(value="INVOKE", target="Lnet/minecraft/client/OptionInstance;get()Ljava/lang/Object;", ordinal=0))
    private Object xgeneration$clawIndicator(OptionInstance<?> option) {
        var player = Minecraft.getInstance().player;
        if (player != null && FangClawRecovery.shouldHide(FangCombat.canSlash(player),
                FangClawRecovery.waitingForFifth(player), player.getAttackStrengthScale(0)))
            return AttackIndicatorStatus.OFF;
        return option.get();
    }
}
