package dev.xgeneration.forge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.xgeneration.magneto.MagnetoSuits;
import dev.xgeneration.storm.client.StormSuitClient;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.CapeLayer;
import net.minecraft.world.entity.EquipmentSlot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** One physical cape at a time. Taking off the chestpiece immediately restores the player's own cape. */
@Mixin(CapeLayer.class)
abstract class StormSuitCapeMixin {
    @Inject(method="render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;ILnet/minecraft/client/player/AbstractClientPlayer;FFFFFF)V",
            at=@At("HEAD"),cancellable=true)
    private void xgeneration$wearStormCape(PoseStack pose,MultiBufferSource buffers,int light,AbstractClientPlayer wearer,
            float swing,float amount,float partial,float age,float yaw,float pitch,CallbackInfo ci){
        if (StormSuitClient.worn(wearer, EquipmentSlot.CHEST)
            || wearer.getItemBySlot(EquipmentSlot.CHEST).getItem() instanceof MagnetoSuits.Piece) ci.cancel();
    }
}
