package dev.xgeneration.deadpool.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.xgeneration.XGeneration;
import dev.xgeneration.deadpool.RackItems;
import dev.xgeneration.deadpool.Deadpool;
import dev.xgeneration.deadpool.DeadpoolRack;
import dev.xgeneration.deadpool.DeadpoolSuits;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.*;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import dev.xgeneration.deadpool.DeadpoolRackAnim;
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
 * 死侍玩家模型上的五槽武器挂架渲染层。
 *
 * 世界与装备预览使用同一挂点。只显示真实库存，挂载和取放共用物品朝向。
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

            if (DeadpoolRackLayout.thigh(slot) && (!hasItem || DeadpoolRack.slotPreference(staticStack) == DeadpoolRack.SlotPreference.HANDGUN)) {
                renderHolster(pose, buffers, light, model, slot);
            } else if (slot == DeadpoolRackLayout.RIGHT_CALF) {
                renderCalfPocket(pose, buffers, light, model, slot);
            }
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

    private static void applyItemRotation(PoseStack pose, int slot) {
        float[] rot = DeadpoolRackLayout.itemRotation(slot);
        if (rot[0] != 0.0F) pose.mulPose(Axis.XP.rotationDegrees(rot[0]));
        if (rot[1] != 0.0F) pose.mulPose(Axis.YP.rotationDegrees(rot[1]));
        if (rot[2] != 0.0F) pose.mulPose(Axis.ZP.rotationDegrees(rot[2]));
    }

    // Local item axes vary. A katana runs along +Y, a firearm along X,
    // and vanilla tool sprites run diagonally across their item frame.
    private static float mount(PoseStack pose, PlayerModel<AbstractClientPlayer> model, int slot,
                               ItemStack stack, float swayYaw, float swayPitch) {
        enterParent(pose, model, slot);
        float[] a = DeadpoolRackLayout.anchorPx(slot);
        var preference = DeadpoolRack.slotPreference(stack);
        boolean pistol = preference == DeadpoolRack.SlotPreference.HANDGUN;
        boolean heavy = stack.is(RackItems.HEAVY_GUNS);
        boolean longGun = preference == DeadpoolRack.SlotPreference.LONG_GUN;
        float scale = DeadpoolRackLayout.itemScale(slot);
        if (slot == DeadpoolRackLayout.RIGHT_CALF) {
            // Small tools sit vertically with the grip just above the pocket.
            pose.translate(a[0]/16, (a[1]-.53F)/16, a[2]/16);
            applyItemRotation(pose, slot);
            if (pistol || longGun) {
                pose.mulPose(Axis.ZP.rotationDegrees(90));
                return scale * (longGun ? .30F : .54F);
            }
            if (stack.getItem() instanceof net.minecraft.world.item.TieredItem) {
                pose.mulPose(Axis.ZP.rotationDegrees(-45));
                return scale * .62F;
            }
            return scale * (stack.is(RackItems.KATANAS) ? .48F : .34F);
        }
        if (preference == DeadpoolRack.SlotPreference.GRENADE) scale *= .45F;
        if (longGun) scale *= slot < 2 ? (heavy ? .74F : .96F) : .53F;
        if (pistol && slot < 2) scale *= .72F;
        if (slot < 2 && longGun) a[2] += heavy ? 2.8F : 1.25F;
        if (DeadpoolRackLayout.thigh(slot) && pistol) {
            holsterFrame(pose, slot, a);
            scale *= HOLSTER_SCALE;
        } else {
            pose.translate(a[0]/16, a[1]/16, a[2]/16);
            if (slot >= 2 || !stack.is(RackItems.KATANAS)) {
                pose.mulPose(Axis.YP.rotationDegrees(swayYaw * .22F));
                pose.mulPose(Axis.XP.rotationDegrees(swayPitch * .22F));
            }
            applyItemRotation(pose, slot);
        }
        if (pistol || longGun) {
            pose.mulPose(Axis.ZP.rotationDegrees(90));
            if ((slot & 1) != 0 && !(DeadpoolRackLayout.thigh(slot) && pistol)) pose.mulPose(Axis.XP.rotationDegrees(180));
        } else if (stack.getItem() instanceof net.minecraft.world.item.TieredItem) {
            pose.mulPose(Axis.ZP.rotationDegrees(-45));
        }
        return scale;
    }

    private static final RenderType LEATHER = RenderType.entityCutoutNoCull(
        ResourceLocation.fromNamespaceAndPath("minecraft", "textures/block/white_concrete.png"));
    private static final ModelPart SHEATH = fittings(false), BANDS = fittings(true);

    private static final ModelPart LEG_STRAP = part(CubeListBuilder.create()
        .texOffs(0,0).addBox(-2.37F,DeadpoolRackLayout.THIGH_Y-.17F,-2.38F,4.74F,.71F,4.76F));
    private static final ModelPart STRAP_BUCKLE = part(CubeListBuilder.create()
        .texOffs(0,0).addBox(-.40F,DeadpoolRackLayout.THIGH_Y-.22F,-2.47F,.80F,.81F,.15F));
    private static final float HOLSTER_SCALE = DeadpoolRackLayout.HOLSTER_SCALE;

    private static void holsterFrame(PoseStack pose, int slot, float[] anchor) {
        pose.translate(anchor[0]/16, anchor[1]/16, anchor[2]/16);
        applyItemRotation(pose, slot);
        if ((slot & 1) != 0) pose.mulPose(Axis.YP.rotationDegrees(180));
    }

    // In the mounted pistol's frame the front sight reaches x=-3.52, the
    // muzzle y=4.38 and the slide z=+/-0.97. Leave clearance inside the shell.
    private static final ModelPart HOLSTER = holster();
    private static ModelPart holster() {
        var boxes = CubeListBuilder.create();
        for (float z : new float[]{-1.30F, 1.04F}) {
            boxes.texOffs(0,0).addBox(-3.98F,-2.15F,z,2.70F,.70F,.26F)
                .texOffs(0,0).addBox(-3.98F,-1.45F,z,4.15F,.75F,.26F)
                .texOffs(0,0).addBox(-3.98F,-.70F,z,5.58F,1.85F,.26F)
                .texOffs(0,0).addBox(-3.98F,1.15F,z,4.52F,3.40F,.26F);
        }
        return part(boxes
            .texOffs(0,0).addBox(-3.98F,-2.15F,-1.04F,.26F,6.70F,2.08F)
            .texOffs(0,0).addBox(1.34F,-.70F,-1.04F,.26F,1.85F,2.08F)
            .texOffs(0,0).addBox(.28F,1.15F,-1.04F,.26F,3.40F,2.08F)
            .texOffs(0,0).addBox(.54F,.92F,-1.04F,.80F,.23F,2.08F));
    }
    private static final ModelPart HOLSTER_TRIM = part(CubeListBuilder.create()
        .texOffs(0,0).addBox(-4.07F,4.55F,-1.38F,4.70F,.46F,2.76F)
        .texOffs(0,0).addBox(-4.06F,-.53F,-1.39F,5.74F,.74F,2.78F)
        .texOffs(0,0).addBox(-3.32F,1.56F,-1.35F,.36F,2.63F,2.70F));
    private static final ModelPart CLASP = part(CubeListBuilder.create()
        .texOffs(0,0).addBox(-.72F,-.64F,-1.47F,.91F,.95F,2.94F));

    private static ModelPart fittings(boolean bands) {
        var boxes = CubeListBuilder.create();
        if (bands) {
            for (float y : new float[]{-6.0F, -2.85F, 2.1F, 11.55F})
                boxes.texOffs(0,0).addBox(-.87F,y,-.57F,1.74F,.74F,1.14F);
        } else {
            boxes.texOffs(0,0).addBox(-.72F,-6.0F,-.46F,1.44F,18.45F,.92F);
        }
        return part(boxes);
    }

    private static ModelPart part(CubeListBuilder boxes) {
        MeshDefinition mesh = new MeshDefinition();
        mesh.getRoot().addOrReplaceChild("case",boxes,PartPose.ZERO);
        return LayerDefinition.create(mesh,16,32).bakeRoot().getChild("case");
    }

    private static void renderHolster(PoseStack pose, MultiBufferSource buffers, int light,
                                      PlayerModel<AbstractClientPlayer> model, int slot) {
        pose.pushPose();
        try {
            enterParent(pose, model, slot);
            var sink = buffers.getBuffer(LEATHER);
            int overlay = OverlayTexture.NO_OVERLAY;
            LEG_STRAP.render(pose, sink, light, overlay, .09F, .08F, .095F, 1);
            STRAP_BUCKLE.render(pose, sink, light, overlay, .65F, .47F, .24F, 1);
            holsterFrame(pose, slot, DeadpoolRackLayout.anchorPx(slot));
            pose.scale(HOLSTER_SCALE, HOLSTER_SCALE, HOLSTER_SCALE);
            HOLSTER.render(pose, sink, light, overlay, .105F, .095F, .115F, 1);
            HOLSTER_TRIM.render(pose, sink, light, overlay, .18F, .16F, .17F, 1);
            CLASP.render(pose, sink, light, overlay, .62F, .48F, .27F, 1);
        } finally { pose.popPose(); }
    }

    private static final ModelPart CALF_POCKET = part(CubeListBuilder.create()
        .texOffs(0,0).addBox(-.96F,-1.36F,-.60F,1.92F,3.52F,1.20F)
        .texOffs(0,0).addBox(-1.03F,-1.46F,-.65F,2.06F,.44F,1.31F)
        .texOffs(0,0).addBox(-.83F,-.86F,.59F,1.66F,2.61F,.13F));
    private static final ModelPart CALF_FASTENERS = part(CubeListBuilder.create()
        .texOffs(0,0).addBox(-1.03F,-.70F,.12F,.19F,.38F,.51F)
        .texOffs(0,0).addBox(-1.03F,1.16F,.12F,.19F,.38F,.51F));

    private static void renderCalfPocket(PoseStack pose, MultiBufferSource buffers, int light,
                                         PlayerModel<AbstractClientPlayer> model, int slot) {
        pose.pushPose();
        try {
            enterParent(pose, model, slot);
            float[] a = DeadpoolRackLayout.anchorPx(slot);
            pose.translate(a[0]/16, a[1]/16, a[2]/16);
            applyItemRotation(pose, slot);
            var sink = buffers.getBuffer(LEATHER);
            CALF_POCKET.render(pose, sink, light, OverlayTexture.NO_OVERLAY, .085F, .08F, .10F, 1);
            CALF_FASTENERS.render(pose, sink, light, OverlayTexture.NO_OVERLAY, .58F, .40F, .23F, 1);
        } finally { pose.popPose(); }
    }

    private static void renderStatic(PoseStack pose, MultiBufferSource buffers, int light,
                                     AbstractClientPlayer player, PlayerModel<AbstractClientPlayer> model,
                                     int slot, ItemStack stack, float hover, float pulse, float timeSec,
                                     float swayYaw, float swayPitch) {
        pose.pushPose();
        try {
            boolean holstered = DeadpoolRackLayout.thigh(slot) && DeadpoolRack.slotPreference(stack) == DeadpoolRack.SlotPreference.HANDGUN;
            float scale = mount(pose,model,slot,stack,swayYaw,swayPitch);
            if (holstered) {
                pose.translate(-DeadpoolRackAnim.hoverLift(hover)-.018F*pulse,0,0);
            } else {
                scale *= DeadpoolRackAnim.hoverScale(hover,timeSec) * (1 + .075F*pulse);
                pose.translate(0,0,DeadpoolRackAnim.hoverLift(hover) + .018F*pulse);
            }
            pose.scale(scale,scale,scale);
            if (slot < 2 && stack.is(RackItems.KATANAS)) {
                var sink = buffers.getBuffer(LEATHER);
                SHEATH.render(pose,sink,light,OverlayTexture.NO_OVERLAY,.115F,.10F,.12F,1);
                BANDS.render(pose,sink,light,OverlayTexture.NO_OVERLAY,.44F,.22F,.17F,1);
            }
            Minecraft.getInstance().getItemRenderer().renderStatic(stack,ItemDisplayContext.FIXED,light,
                OverlayTexture.NO_OVERLAY,pose,buffers,player.level(),player.getId()+slot*31);
        } finally { pose.popPose(); }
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
        float mountedScale = mount(mount,model,slot,stack,swayYaw,swayPitch);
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
        float scale = mountedScale * DeadpoolRackAnim.travelScale(t, draw);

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
