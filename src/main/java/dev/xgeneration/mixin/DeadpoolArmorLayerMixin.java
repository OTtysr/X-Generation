package dev.xgeneration.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.xgeneration.deadpool.client.DeadpoolDamageRenderer;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * 让死侍穿戴的盔甲与 MCU 战衣在断肢时同步缩短对应手臂/腿部，
 * 避免基础皮肤肢体已断、外层盔甲或战衣仍保持完整长度。
 */
@Mixin(HumanoidArmorLayer.class)
abstract class DeadpoolArmorLayerMixin {
    private static final Deque<float[]> xgeneration$savedScales = new ArrayDeque<>();
    /** 无缩放变化时压栈的哨兵：armorScalesFor 对非死侍或未断肢返回 null，ArrayDeque 不允许 null。 */
    private static final float[] xgeneration$NO_SCALE = new float[dev.xgeneration.deadpool.Deadpool.Limb.values().length];

    @Inject(method = "renderArmorPiece(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/entity/EquipmentSlot;ILnet/minecraft/client/model/HumanoidModel;)V",
        at = @At("HEAD"))
    private void xgeneration$deadpoolArmorBegin(PoseStack pose, MultiBufferSource buffers, LivingEntity entity,
                                                EquipmentSlot slot, int light, HumanoidModel<?> model,
                                                CallbackInfo ci) {
        float[] saved = DeadpoolDamageRenderer.armorScalesFor(entity, model);
        xgeneration$savedScales.push(saved == null ? xgeneration$NO_SCALE : saved);
    }

    @Inject(method = "renderArmorPiece(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/entity/EquipmentSlot;ILnet/minecraft/client/model/HumanoidModel;)V",
        at = @At("TAIL"))
    private void xgeneration$deadpoolArmorEnd(PoseStack pose, MultiBufferSource buffers, LivingEntity entity,
                                              EquipmentSlot slot, int light, HumanoidModel<?> model,
                                              CallbackInfo ci) {
        float[] saved = xgeneration$savedScales.isEmpty() ? null : xgeneration$savedScales.pop();
        DeadpoolDamageRenderer.restoreArmorScales(model, saved);
    }
}
