package dev.xgeneration.hulk.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.xgeneration.hulk.HulkThrownEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/**
 * 渲染被浩克举起或投掷出去的树木、方块簇及结构残片。
 */
final class HulkThrownRenderer extends EntityRenderer<HulkThrownEntity> {
    private final BlockRenderDispatcher blockRenderer;

    HulkThrownRenderer(EntityRendererProvider.Context context) {
        super(context);
        this.blockRenderer = context.getBlockRenderDispatcher();
    }

    @Override
    public void render(
        HulkThrownEntity entity, float entityYaw, float partialTick,
        PoseStack pose, MultiBufferSource buffers, int packedLight
    ) {
        var blocks = entity.getBlocks();
        if (blocks.isEmpty()) {
            return;
        }
        pose.pushPose();
        try {
            // 计算方块簇水平中心与最低点，确保举起时底部稳稳托在浩克高举的双拳上而非压在头顶。
            int minX = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE;
            int minY = Integer.MAX_VALUE;
            int minZ = Integer.MAX_VALUE;
            int maxZ = Integer.MIN_VALUE;
            for (HulkThrownEntity.BlockEntry entry : blocks) {
                if (entry.dx() < minX) minX = entry.dx();
                if (entry.dx() > maxX) maxX = entry.dx();
                if (entry.dy() < minY) minY = entry.dy();
                if (entry.dz() < minZ) minZ = entry.dz();
                if (entry.dz() > maxZ) maxZ = entry.dz();
            }
            double centerX = (minX + maxX) * 0.5;
            double centerZ = (minZ + maxZ) * 0.5;

            if (!entity.isHeld()) {
                float spin = (entity.tickCount + partialTick) * 18.0F;
                pose.mulPose(Axis.XP.rotationDegrees(spin));
                pose.mulPose(Axis.YP.rotationDegrees(spin * 0.65F));
            } else {
                // 第三人称吸附至浩克动画帧中的真实双拳中点；第一人称（或未渲染身体时）使用平滑的头顶跟随位置，避免卡在旧坐标或挡住视野。
                Player owner = findHoldingOwner(entity);
                GammaBodyClient.HandAnchor anchor = owner != null
                    ? GammaBodyClient.getHandAnchor(owner)
                    : null;
                double ex = Mth.lerp(partialTick, entity.xo, entity.getX());
                double ey = Mth.lerp(partialTick, entity.yo, entity.getY());
                double ez = Mth.lerp(partialTick, entity.zo, entity.getZ());
                if (anchor != null) {
                    Vec3 target = anchor.worldPos();
                    pose.translate(target.x - ex, target.y - ey, target.z - ez);
                    pose.mulPose(Axis.YP.rotationDegrees(-anchor.yawDeg()));
                    pose.mulPose(Axis.XP.rotationDegrees(anchor.pitchDeg()));
                } else if (owner != null) {
                    double px = Mth.lerp(partialTick, owner.xo, owner.getX());
                    double py = Mth.lerp(partialTick, owner.yo, owner.getY());
                    double pz = Mth.lerp(partialTick, owner.zo, owner.getZ());
                    float yawDeg = Mth.rotLerp(partialTick, owner.yBodyRotO, owner.yBodyRot);
                    float yawRad = yawDeg * Mth.DEG_TO_RAD;
                    double fx = -Math.sin(yawRad);
                    double fz = Math.cos(yawRad);
                    // 浩克视高约 2.365 格，抬高至 3.05 格并略微前移，避免第一人称下底面遮挡准星。
                    pose.translate((px + fx * 0.25) - ex, (py + 3.05) - ey, (pz + fz * 0.25) - ez);
                    pose.mulPose(Axis.YP.rotationDegrees(-yawDeg));
                }
            }
            for (HulkThrownEntity.BlockEntry entry : blocks) {
                pose.pushPose();
                try {
                    pose.translate(
                        entry.dx() - centerX - 0.5,
                        entry.dy() - minY,
                        entry.dz() - centerZ - 0.5
                    );
                    blockRenderer.renderSingleBlock(entry.state(), pose, buffers, packedLight, OverlayTexture.NO_OVERLAY);
                } finally {
                    pose.popPose();
                }
            }
        } finally {
            pose.popPose();
        }
        super.render(entity, entityYaw, partialTick, pose, buffers, packedLight);
    }

    @Override
    public ResourceLocation getTextureLocation(HulkThrownEntity entity) {
        return TextureAtlas.LOCATION_BLOCKS;
    }

    private static Player findHoldingOwner(HulkThrownEntity entity) {
        var level = Minecraft.getInstance().level;
        if (level == null) {
            return null;
        }
        int ownerId = entity.getOwnerId();
        if (ownerId >= 0 && level.getEntity(ownerId) instanceof Player owner) {
            return owner;
        }
        return null;
    }
}
