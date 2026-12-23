package dev.xgeneration.mixin;

import dev.xgeneration.cyclops.CyclopsSuits;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.world.entity.EquipmentSlot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerRenderer.class)
abstract class CyclopsHoodMixin {
    @Inject(method="setModelProperties",at=@At("TAIL"))
    private void xgeneration$fitCyclopsHood(AbstractClientPlayer player,CallbackInfo ci){
        dev.xgeneration.magneto.client.MagnetoSuitClient.coverSkinLayers(player, ((PlayerRenderer)(Object)this).getModel());
        var worn=player.getItemBySlot(EquipmentSlot.HEAD);
        if(CyclopsSuits.integratedVisor(worn)&&worn.getItem() instanceof CyclopsSuits.Piece p
                &&p.style!=CyclopsSuits.Style.CLASSIC){
            // Vanilla resets this flag for every render. Closed fabric hoods sit
            // directly on the head, so the player's thicker cosmetic hat must not poke through.
            ((PlayerRenderer)(Object)this).getModel().hat.visible=false;
        }
    }
}