package dev.xgeneration.forge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.xgeneration.shadowcat.client.ShadowcatAppearance;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(PlayerRenderer.class)
abstract class ShadowcatPlayerRendererMixin {
    @ModifyVariable(method={
        "render(Lnet/minecraft/client/player/AbstractClientPlayer;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
        "m_7392_(Lnet/minecraft/client/player/AbstractClientPlayer;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V"
    },at=@At("HEAD"),argsOnly=true,ordinal=0,remap=false)
    private MultiBufferSource xgeneration$phaseBody(MultiBufferSource input, AbstractClientPlayer player,float yaw,float partial,
            PoseStack pose,MultiBufferSource original,int light) {
        return ShadowcatAppearance.material(player,pose,partial,input,false);
    }

    @ModifyVariable(method={"renderHand","m_117775_"},at=@At("HEAD"),argsOnly=true,ordinal=0,remap=false)
    private MultiBufferSource xgeneration$phaseHand(MultiBufferSource input,PoseStack pose,MultiBufferSource original,int light,
            AbstractClientPlayer player,ModelPart hand,ModelPart sleeve) {
        return ShadowcatAppearance.material(player,pose,Minecraft.getInstance().getFrameTime(),input,true);
    }
}
