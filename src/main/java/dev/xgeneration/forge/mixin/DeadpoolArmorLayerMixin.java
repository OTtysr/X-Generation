package dev.xgeneration.forge.mixin;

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
    private static final Deque<DeadpoolDamageRenderer.ArmorState> xgeneration$savedStates = new ArrayDeque<>();
    /** 无状态变化时压栈的哨兵：ArrayDeque 不允许 null。 */
    private static final DeadpoolDamageRenderer.ArmorState xgeneration$NO_STATE = new DeadpoolDamageRenderer.ArmorState();

    @Inject(method = "renderArmorPiece(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/entity/EquipmentSlot;ILnet/minecraft/client/model/HumanoidModel;)V",
        at = @At("HEAD"))
    private void xgeneration$deadpoolArmorBegin(PoseStack pose, MultiBufferSource buffers, LivingEntity entity,
                                                EquipmentSlot slot, int light, HumanoidModel<?> model,
                                                CallbackInfo ci) {
        DeadpoolDamageRenderer.ArmorState saved = DeadpoolDamageRenderer.beginArmorPiece(entity, slot, model);
        xgeneration$savedStates.push(saved == null ? xgeneration$NO_STATE : saved);
    }

    @Inject(method = "renderArmorPiece(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/entity/EquipmentSlot;ILnet/minecraft/client/model/HumanoidModel;)V",
        at = @At("TAIL"))
    private void xgeneration$deadpoolArmorEnd(PoseStack pose, MultiBufferSource buffers, LivingEntity entity,
                                              EquipmentSlot slot, int light, HumanoidModel<?> model,
                                              CallbackInfo ci) {
        DeadpoolDamageRenderer.ArmorState saved = xgeneration$savedStates.isEmpty() ? null : xgeneration$savedStates.pop();
        if (saved != null && saved != xgeneration$NO_STATE) {
            DeadpoolDamageRenderer.endArmorPiece(model, saved);
        }
    }
}
