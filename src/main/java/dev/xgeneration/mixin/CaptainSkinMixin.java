package dev.xgeneration.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.captain.CaptainClient;
import net.minecraft.client.model.AgeableListModel;
import net.minecraft.client.model.PlayerModel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Optional full skin draw substitution for validated Captain R15 passes only. */
@Mixin(AgeableListModel.class)
abstract class CaptainSkinMixin {
    @Inject(method="renderToBuffer(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;IIFFFF)V",
            at=@At("HEAD"),cancellable=true)
    private void xgeneration$drawHinge(PoseStack stack,VertexConsumer sink,int light,int overlay,
                                        float r,float g,float b,float a,CallbackInfo ci) {
        if((Object)this instanceof PlayerModel<?> player
                && CaptainClient.renderR15(player,stack,sink,light,overlay,r,g,b,a)) ci.cancel();
    }
}
