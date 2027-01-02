package dev.xgeneration.forge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.HumanoidArm;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(ItemInHandRenderer.class)
public interface VanillaHandInvoker {
    @Invoker("renderPlayerArm")
    void xgeneration$renderPlayerArm(PoseStack pose, MultiBufferSource buffers, int light,
            float equip, float swing, HumanoidArm hand);
}
