package dev.xgeneration.forge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.xgeneration.feral.WolverineSuitClient;
import dev.xgeneration.feral.FeralClient;
import dev.xgeneration.storm.StormLightningHandPose;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerRenderer.class)
abstract class WolverineHandMixin {
    @Inject(method = "renderHand", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/model/geom/ModelPart;render(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;II)V",
        ordinal = 0), cancellable = true)
    private void xgeneration$replaceBeastCoveredHand(PoseStack pose, MultiBufferSource buffers, int light,
            AbstractClientPlayer player, ModelPart hand, ModelPart sleeve, CallbackInfo ci) {
        var model=((PlayerRenderer)(Object)this).getModel();
        dev.xgeneration.sunspot.SolarFireClient.capturePalm(pose,player,hand,hand==model.rightArm);
        if (dev.xgeneration.cyclops.CyclopsSuits.isClassicChest(player.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST))) sleeve.visible = false;
        if(dev.xgeneration.beast.BeastArmorHand.render(pose,buffers,light,player,model,hand,hand==model.rightArm)) {
            ci.cancel();
            return;
        }
    }

    @Inject(method = "renderHand", at = @At("TAIL"))
    private void xgeneration$renderGlove(PoseStack pose, MultiBufferSource buffers, int light, AbstractClientPlayer player,
            ModelPart hand, ModelPart sleeve, CallbackInfo ci) {
        boolean right = hand == ((PlayerRenderer)(Object)this).getModel().rightArm;
        dev.xgeneration.feral.FangSuitClient.hand(pose,buffers,light,player,hand,right);
        dev.xgeneration.feral.FangArmorHand.render(pose,buffers,light,player,hand,right);
        dev.xgeneration.feral.FangClaws.hand(pose,buffers,light,player,hand,right);
        StormLightningHandPose.captureNativeHand(pose, player, hand, right);
        dev.xgeneration.magneto.client.MagnetoGatherPose.captureNativeHand(pose, player, hand, right);
        dev.xgeneration.colossus.ColossusMuscles.hand(pose,buffers,light,player,hand,right);
        dev.xgeneration.beast.BeastFur.hand(pose,buffers,light,player,hand,right);
        dev.xgeneration.beast.BeastSuitsClient.hand(pose,buffers,light,player,hand,right);
        WolverineSuitClient.gloveOnHand(pose, buffers, light, player, hand, right);
        dev.xgeneration.colossus.ColossusSuitClient.hand(pose,buffers,light,player,hand,right);
        dev.xgeneration.nightcrawler.NightcrawlerSuitClient.hand(pose,buffers,light,player,hand,right);
        dev.xgeneration.cyclops.CyclopsSuitClient.hand(pose,buffers,light,player,hand,right);
        dev.xgeneration.iceman.client.IcemanSuitClient.hand(pose, buffers, light, player, hand, right);
        dev.xgeneration.shadowcat.client.ShadowcatSuitClient.hand(pose, buffers, light, player, hand, right);
        dev.xgeneration.storm.client.StormSuitClient.hand(pose, buffers, light, player, hand, right);
        dev.xgeneration.magneto.client.MagnetoSuitClient.hand(pose, buffers, light, player, hand, right);
        dev.xgeneration.deadpool.client.DeadpoolSuitClient.hand(pose, buffers, light, player, hand, right);
        dev.xgeneration.iceman.client.IceFistAppearance.firstPerson(pose, buffers, light, player, hand, right);
        dev.xgeneration.clothing.BusinessSuitClient.sleeve(pose,buffers,light,player,hand,right);
        FeralClient.firstPersonClaws(pose, buffers, light, player, hand, right);
    }
}
