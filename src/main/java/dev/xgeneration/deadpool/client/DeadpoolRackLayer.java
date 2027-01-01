package dev.xgeneration.deadpool.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.xgeneration.XGeneration;
import dev.xgeneration.deadpool.Deadpool;
import dev.xgeneration.deadpool.DeadpoolRack;
import dev.xgeneration.deadpool.DeadpoolSuits;
import dev.xgeneration.deadpool.DeadpoolRackAnim;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.client.renderer.RenderType;
import dev.xgeneration.deadpool.DeadpoolRackLayout;
import dev.xgeneration.deadpool.client.DeadpoolRackClient.ActionVisual;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * 死侍玩家模型上的六槽武器挂架渲染层。
 *
 * <p>同时服务于世界中的玩家实体（自己与旁观者一致）以及二技能 3D 装备界面：
 * 空槽 0/1 复用战衣原始默认双刀，其余槽位使用真实 {@link ItemStack} 物品模型挂载；
 * 收纳/取用/交换时物品沿弧线从主手与挂点之间飞行，并叠加旋转插值、缩放回弹、
 * 身体转动惯性摆动、悬停抬升呼吸与到位脉冲。模型与动画全部在玩家本地模型空间计算，
 * 因而自动跟随躯干/腿部骨骼动作以及第一/第三人称既有持枪姿势。</p>
 */
public final class DeadpoolRackLayer extends RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {
    private static final ModelPart BUCKLE = new ModelPart(java.util.List.of(
        bar(-1.08F, 9.20F, -2.72F, 2.16F, 0.30F, 0.46F),
        bar(-1.08F, 10.70F, -2.72F, 2.16F, 0.30F, 0.46F),
        bar(-1.08F, 9.50F, -2.72F, 0.30F, 1.20F, 0.46F),
        bar(0.78F, 9.50F, -2.72F, 0.30F, 1.20F, 0.46F),
        bar(-0.12F, 9.97F, -2.76F, 1.08F, 0.26F, 0.38F)
    ), java.util.Map.of());

    private static ModelPart.Cube bar(float x, float y, float z, float w, float h, float depth) {
        return new ModelPart.Cube(0, 0, x, y, z, w, h, depth, 0, 0, 0, false, 16, 16,
            java.util.EnumSet.allOf(net.minecraft.core.Direction.class));
    }

    public DeadpoolRackLayer(RenderLayerParent<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> parent) {
        super(parent);
    }

    @Override
    public void render(PoseStack pose, MultiBufferSource buffers, int light, AbstractClientPlayer player,
                       float limbSwing, float limbSwingAmount, float partialTick, float ageInTicks,
                       float netHeadYaw, float headPitch) {
        if (!DeadpoolRackClient.rackVisible(player)) return;
        PlayerModel<AbstractClientPlayer> model = getParentModel();
        ItemStack chest = player.getItemBySlot(EquipmentSlot.CHEST);
        // The suit chestplate already includes these waist parts.
        if (!(chest.getItem() instanceof DeadpoolSuits.Piece) && DeadpoolRack.beltVisible(player)) {
            pose.pushPose();
            model.body.translateAndRotate(pose);
            // Clear the skin overlay or the outer layer of vanilla armor.
            if (chest.isEmpty()) pose.scale(1.04F, 1, 1.04F);
            else pose.scale(1.22F, 1, 1.34F);
            var atlas = DeadpoolSuitClient.texture(DeadpoolSuits.Style.MCU, player, EquipmentSlot.CHEST);
            var consumer = buffers.getBuffer(RenderType.armorCutoutNoCull(atlas));
            for (var accessory : DeadpoolSuitClient.accessoriesFor(Deadpool.Limb.TORSO, false)) {
                // Omit the suit emblem at the front center, keeping the full strap behind it.
                if (accessory.iz() == 0 && (accessory.ix() == 3 || accessory.ix() == 4)) continue;
                if (accessory.iy() == 9 || accessory.iy() == 10)
                    accessory.part().render(pose, consumer, light, OverlayTexture.NO_OVERLAY);
            }
            var metal = buffers.getBuffer(RenderType.armorCutoutNoCull(DeadpoolVoxelBody.WHITE_TEXTURE));
            BUCKLE.render(pose, metal, light, OverlayTexture.NO_OVERLAY, 0.76F, 0.80F, 0.84F, 1);
            pose.popPose();
        }
        int entityId = player.getId();
        long now = System.nanoTime();
        float timeSec = (now % 60_000_000_000L) / 1_000_000_000.0F;
        var mc = Minecraft.getInstance();
        int localId = mc.player == null ? -1 : mc.player.getId();
        boolean local = entityId == localId;
        int hovered = local ? DeadpoolRackUi.hoveredSlot() : -1;
        float swayYaw = DeadpoolRackClient.swayYaw(entityId, partialTick);
        float swayPitch = DeadpoolRackClient.swayPitch(entityId, partialTick);

        for (int slot = 0; slot < DeadpoolRackLayout.SLOT_COUNT; slot++) {
            ItemStack staticStack = DeadpoolRackClient.slotStack(entityId, slot);
            boolean hasItem = !staticStack.isEmpty();
            ActionVisual action = DeadpoolRackClient.action(entityId, slot, now);
            float elapsed = action == null ? -1.0F : action.elapsedSeconds(now);
            float hover = local ? DeadpoolRackUi.hoverAmount(slot) : 0.0F;
            float pulse = slotPulse(action, elapsed);

            boolean incoming = action != null && !action.movedIn.isEmpty()
                && elapsed < DeadpoolRackAnim.STOW_SECONDS;
            boolean outgoing = action != null && (action.kind == dev.xgeneration.deadpool.DeadpoolRack.ActionKind.DRAW
                || action.kind == dev.xgeneration.deadpool.DeadpoolRack.ActionKind.SWAP)
                && !action.movedOut.isEmpty() && elapsed < DeadpoolRackAnim.DRAW_SECONDS;

            if (!incoming && hasItem) {
                renderStatic(pose, buffers, light, player, model, slot, staticStack,
                    hover, pulse, timeSec, swayYaw, swayPitch);
            }
            if (incoming) {
                renderTravel(pose, buffers, light, player, model, slot, action.movedIn, elapsed, false, swayYaw, swayPitch);
            }
            if (outgoing) {
                renderTravel(pose, buffers, light, player, model, slot, action.movedOut, elapsed, true, swayYaw, swayPitch);
            }
        }
    }

    private static float slotPulse(ActionVisual action, float elapsed) {
        if (action == null || elapsed < 0.0F) return 0.0F;
        if (action.kind == dev.xgeneration.deadpool.DeadpoolRack.ActionKind.DRAW) {
            return DeadpoolRackAnim.slotPulse(elapsed);
        }
        return elapsed >= DeadpoolRackAnim.STOW_SECONDS
            ? DeadpoolRackAnim.slotPulse(elapsed - DeadpoolRackAnim.STOW_SECONDS) : 0.0F;
    }

    private static void enterParent(PoseStack pose, PlayerModel<AbstractClientPlayer> model, int slot) {
        switch (DeadpoolRackLayout.parentPart(slot)) {
            case DeadpoolRackLayout.PARENT_RIGHT_LEG -> model.rightLeg.translateAndRotate(pose);
            case DeadpoolRackLayout.PARENT_LEFT_LEG -> model.leftLeg.translateAndRotate(pose);
            default -> model.body.translateAndRotate(pose);
        }
    }

    private static void applyItemRotation(PoseStack pose, int slot, ItemStack stack) {
        float[] rot = DeadpoolRackLayout.itemRotation(slot);
        // 姿态矩阵先乘 Y 再乘 Z，使点先绕 Z 倾斜、再绕 Y 贴合身体侧面。
        if (rot[1] != 0.0F) pose.mulPose(Axis.YP.rotationDegrees(rot[1]));
        if (rot[2] != 0.0F) pose.mulPose(Axis.ZP.rotationDegrees(rot[2]));
        if (rot[0] != 0.0F) pose.mulPose(Axis.XP.rotationDegrees(rot[0]));
        // 大腿外侧枪套位挂载手枪/短冲时枪口朝下微向前、握把朝上微向后贴合腿侧。
        if ((slot == 4 || slot == 5)
                && dev.xgeneration.deadpool.DeadpoolRack.slotPreference(stack)
                    == dev.xgeneration.deadpool.DeadpoolRack.SlotPreference.HANDGUN) {
            if (slot == 5) pose.mulPose(Axis.YP.rotationDegrees(180.0F));
            pose.mulPose(Axis.ZP.rotationDegrees(105.0F));
            return;
        }
        // 原版及绝大多数 MOD 武器/工具（item/handheld 与 item/generated）在 FIXED 模式下默认斜置 45°，
        // 顺时针校正 -45° 使其与直立武士刀基准对齐，从而在背部/腰部/腿部对称挂载。
        if (needsDiagonalWeaponCorrection(stack)) {
            pose.mulPose(Axis.ZP.rotationDegrees(-45.0F));
        }
    }

    private static boolean needsDiagonalWeaponCorrection(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        var model = Minecraft.getInstance().getItemRenderer().getModel(stack, null, null, 0);
        if (model.isCustomRenderer()) return false;
        return !model.isGui3d() || stack.getItem() instanceof net.minecraft.world.item.TieredItem;
    }

    /** 按挂架物品偏好计算人体比例缩放（不硬编码具体武器白名单）。 */
    static float rackItemScale(ItemStack stack) {
        return dev.xgeneration.deadpool.DeadpoolRack.rackScaleFactor(stack);
    }

    private static void renderStatic(PoseStack pose, MultiBufferSource buffers, int light,
                                     AbstractClientPlayer player, PlayerModel<AbstractClientPlayer> model,
                                     int slot, ItemStack stack, float hover, float pulse, float timeSec,
                                     float swayYaw, float swayPitch) {
        float scale = DeadpoolRackLayout.itemScale(slot) * rackItemScale(stack)
            * DeadpoolRackAnim.hoverScale(hover, timeSec) * (1.0F + 0.075F * pulse);
        float lift = DeadpoolRackAnim.hoverLift(hover) + 0.018F * pulse;
        pose.pushPose();
        enterParent(pose, model, slot);
        float[] anchor = DeadpoolRackLayout.anchorPx(slot);
        pose.translate(anchor[0] / 16.0F, anchor[1] / 16.0F, anchor[2] / 16.0F);
        pose.mulPose(Axis.YP.rotationDegrees(swayYaw));
        pose.mulPose(Axis.XP.rotationDegrees(swayPitch));
        applyItemRotation(pose, slot, stack);
        pose.translate(0.0F, 0.0F, lift);
        pose.scale(scale, scale, scale);
        Minecraft.getInstance().getItemRenderer().renderStatic(stack, ItemDisplayContext.FIXED, light,
            OverlayTexture.NO_OVERLAY, pose, buffers, player.level(), player.getId() + slot * 31);
        pose.popPose();
    }

    private static void renderDefaultKatana(PoseStack pose, MultiBufferSource buffers, int light,
                                            AbstractClientPlayer player, PlayerModel<AbstractClientPlayer> model,
                                            int slot, float hover, float pulse, float swayYaw, float swayPitch) {
        pose.pushPose();
        model.body.translateAndRotate(pose);
        pose.mulPose(Axis.YP.rotationDegrees(swayYaw * 0.6F));
        pose.mulPose(Axis.XP.rotationDegrees(swayPitch * 0.6F));
        float lift = DeadpoolRackAnim.hoverLift(hover) + 0.018F * pulse;
        DeadpoolSuitClient.renderDefaultKatana(pose, buffers, light, player, slot, lift);
        pose.popPose();
    }

    /**
     * 飞行中的收纳/取用物品：在主手位置与挂点位置之间沿弧线移动，
     * 四元数从主手朝向平滑转到挂点朝向并叠加残余自旋与缩放回弹。
     */
    private static void renderTravel(PoseStack pose, MultiBufferSource buffers, int light,
                                     AbstractClientPlayer player, PlayerModel<AbstractClientPlayer> model,
                                     int slot, ItemStack stack, float elapsed, boolean draw,
                                     float swayYaw, float swayPitch) {
        float duration = draw ? DeadpoolRackAnim.DRAW_SECONDS : DeadpoolRackAnim.STOW_SECONDS;
        float t = Mth.clamp(elapsed / duration, 0.0F, 1.0F);

        PoseStack hand = new PoseStack();
        ModelPart arm = player.getMainArm() == HumanoidArm.RIGHT ? model.rightArm : model.leftArm;
        arm.translateAndRotate(hand);
        hand.translate(0.0F, 9.0F / 16.0F, 0.0F);
        Matrix4f handMatrix = hand.last().pose();
        Vector3f handPos = handMatrix.getTranslation(new Vector3f());
        Quaternionf handRot = handMatrix.getNormalizedRotation(new Quaternionf());

        PoseStack mount = new PoseStack();
        enterParent(mount, model, slot);
        float[] anchor = DeadpoolRackLayout.anchorPx(slot);
        mount.translate(anchor[0] / 16.0F, anchor[1] / 16.0F, anchor[2] / 16.0F);
        mount.mulPose(Axis.YP.rotationDegrees(swayYaw));
        mount.mulPose(Axis.XP.rotationDegrees(swayPitch));
        applyItemRotation(mount, slot, stack);
        Matrix4f mountMatrix = mount.last().pose();
        Vector3f mountPos = mountMatrix.getTranslation(new Vector3f());
        Quaternionf mountRot = mountMatrix.getNormalizedRotation(new Quaternionf());

        float[] handVec = {handPos.x, handPos.y, handPos.z};
        float[] mountVec = {mountPos.x, mountPos.y, mountPos.z};
        float[] pos = draw
            ? DeadpoolRackAnim.drawPosition(mountVec, handVec, t)
            : DeadpoolRackAnim.stowPosition(handVec, mountVec, t);

        float rotationT = draw ? DeadpoolRackAnim.easeOutCubic(t) : DeadpoolRackAnim.easeInOutCubic(t);
        Quaternionf rot = new Quaternionf(draw ? mountRot : handRot)
            .slerp(draw ? handRot : mountRot, rotationT);
        rot.rotateY((float) Math.toRadians(DeadpoolRackAnim.travelSpin(t, draw)));
        float scale = DeadpoolRackLayout.itemScale(slot) * rackItemScale(stack) * DeadpoolRackAnim.travelScale(t, draw);

        pose.pushPose();
        pose.translate(pos[0], pos[1], pos[2]);
        pose.mulPose(rot);
        pose.scale(scale, scale, scale);
        Minecraft.getInstance().getItemRenderer().renderStatic(stack, ItemDisplayContext.FIXED, light,
            OverlayTexture.NO_OVERLAY, pose, buffers, player.level(), player.getId() + slot * 31 + 7);
        pose.popPose();
    }

    /** 模组总线：给所有玩家皮肤渲染器挂上武器挂架层。 */
    @Mod.EventBusSubscriber(modid = XGeneration.ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
    public static final class Register {
        private Register() {}

        @SubscribeEvent
        public static void onAddLayers(EntityRenderersEvent.AddLayers event) {
            for (String skin : event.getSkins()) {
                PlayerRenderer renderer = event.getSkin(skin);
                if (renderer != null) renderer.addLayer(new DeadpoolRackLayer(renderer));
            }
        }
    }
}