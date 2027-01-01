package dev.xgeneration.jeangrey.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.xgeneration.XGeneration;
import dev.xgeneration.client.ShaderCompat;
import dev.xgeneration.jeangrey.JeanGrey;
import dev.xgeneration.jeangrey.JeanGreyNet;
import dev.xgeneration.jeangrey.JeanGreyTelekinesisMath;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.RenderTypeHelper;
import net.minecraftforge.client.event.RenderHighlightEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.model.data.ModelData;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * 琴·葛蕾念力渲染器：负责青色发光方块描边、漂浮碎片及其青色发光描边、
 * 高速飞行方块弹幕及其青色描边与一次性念力粒子特效。
 *
 * <p>全部发光描边均复用 {@link ShaderCompat}，跳过阴影通道并向相机方向做微小偏移，
 * 保证在原版及 Oculus/Iris 光影下清晰发光且无 Z-fighting。
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class JeanGreyTelekinesisRenderer {
    /** 复用的方块碎片与弹幕模型批处理缓冲区，避免每帧重复分配直存缓冲（预留 320 微体素/64 块拼接体容量）。 */
    private static final MultiBufferSource.BufferSource SHARD_BUFFERS =
            MultiBufferSource.immediate(new BufferBuilder(131072));

    private JeanGreyTelekinesisRenderer() {}

    /**
     * 当目标方块正在绘制琴·葛蕾青色发光描边时，隐藏原版黑色线框避免视觉遮挡。
     */
    @SubscribeEvent
    public static void onBlockHighlight(RenderHighlightEvent.Block event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && JeanGreyClient.isTerrainDragging(mc.player)) {
            event.setCanceled(true);
            return;
        }
        BlockPos highlighted = JeanGreyClient.findHighlightedBlock(mc);
        if (highlighted != null && highlighted.equals(event.getTarget().getBlockPos())) {
            event.setCanceled(true);
        }
    }

    /**
     * 在世界渲染阶段分别绘制真实方块碎片/弹幕（实体后）与全部青色发光描边/光环（粒子后）。
     */
    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (ShaderCompat.shadowPass()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.player == null) {
            return;
        }
        RenderLevelStageEvent.Stage stage = event.getStage();
        if (stage == RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
            renderAllShardsAndProjectiles(mc, level, event);
        } else if (stage == RenderLevelStageEvent.Stage.AFTER_PARTICLES) {
            renderGlowEffects(mc, level, event);
        }
    }

    /**
     * 根据服务端发来的特效包在客户端生成分裂、消散或命中撞击粒子。
     *
     * @param level 客户端世界
     * @param fx 特效数据
     */
    static void spawnBurst(ClientLevel level, JeanGreyNet.BurstFx fx) {
        BlockState state = fx.blockStateId() != 0 ? Block.BLOCK_STATE_REGISTRY.byId(fx.blockStateId()) : null;
        RandomSource random = level.random;
        DustParticleOptions cyanDust = new DustParticleOptions(new Vector3f(0.12F, 0.92F, 1.0F), fx.kind() == 2 ? 1.05F : 0.85F);
        int count = fx.kind() == 2 ? 22 : (fx.kind() == 0 ? 18 : 10);
        double spread = fx.kind() == 2 ? 1.1 : 0.8;
        for (int i = 0; i < count; i++) {
            double rx = (random.nextDouble() - 0.5) * spread;
            double ry = (random.nextDouble() - 0.5) * spread;
            double rz = (random.nextDouble() - 0.5) * spread;
            level.addParticle(cyanDust, fx.x() + rx * 0.45, fx.y() + ry * 0.45, fx.z() + rz * 0.45, rx * 0.12, ry * 0.12 + 0.04, rz * 0.12);
            if (state != null && !state.isAir() && i % 2 == 0) {
                BlockParticleOption chip = new BlockParticleOption(ParticleTypes.BLOCK, state);
                level.addParticle(chip, fx.x() + rx * 0.35, fx.y() + ry * 0.35, fx.z() + rz * 0.35, rx * 0.22, ry * 0.22 + 0.07, rz * 0.22);
            }
        }
    }

    private static void renderAllShardsAndProjectiles(Minecraft mc, ClientLevel level, RenderLevelStageEvent event) {
        var states = JeanGreyClient.activeStates();
        var projectiles = JeanGreyClient.activeProjectiles();
        var terrainSlides = JeanGreyClient.activeTerrainSlides();
        float partialTick = Mth.clamp(event.getPartialTick(), 0.0F, 1.0F);
        JeanGreyClient.TerrainDragVisual dragVisual = JeanGreyClient.terrainDragVisual(partialTick);
        if (states.isEmpty() && projectiles.isEmpty() && terrainSlides.isEmpty() && dragVisual == null) {
            return;
        }
        ResourceLocation curDim = level.dimension().location();
        Vec3 camPos = event.getCamera().getPosition();
        PoseStack poseStack = event.getPoseStack();
        double worldTime = level.getGameTime() + partialTick;
        BlockRenderDispatcher dispatcher = mc.getBlockRenderer();
        RandomSource random = RandomSource.create(0L);
        boolean firstPersonLocal = mc.options.getCameraType().isFirstPerson() && !mc.options.hideGui;
        boolean drewAny = false;

        for (JeanGreyClient.SyncedState synced : states) {
            if (!synced.hasShards() || !curDim.equals(synced.dimension())) {
                continue;
            }
            Entity resolved = level.getEntity(synced.entityId());
            if (!(resolved instanceof Player owner) || !owner.getUUID().equals(synced.playerId()) || owner.isSpectator()) {
                continue;
            }
            if (owner != mc.player && camPos.distanceToSqr(owner.position()) > 64.0 * 64.0) {
                continue;
            }

            BlockState[] shardStates = synced.shardStates();
            int total = shardStates.length;
            boolean useFirstPerson = owner == mc.player && firstPersonLocal;
            Vec3 handAnchor = JeanGreyPose.rightHandHoverPos(owner, partialTick, useFirstPerson);
            Vec3 blockCenter = Vec3.atCenterOf(synced.originPos());
            double elapsed = Math.max(0.0, worldTime - synced.splitGameTime());
            double flightTicks = JeanGreyTelekinesisMath.flightDurationTicks(blockCenter.distanceTo(handAnchor));
            int batchStart = Math.max(0, total - synced.latestBatchCount());
            float orbitShardScale = useFirstPerson ? 0.105F : 0.22F;
            double orbitScale = useFirstPerson ? 0.58 : 1.0;

            boolean voxelMode = JeanGrey.isVoxelMode(owner);
            boolean assembling = synced.isAssembling();
            JeanGreyClient.VoxelSwarmVisual swarm = JeanGreyClient.voxelSwarm(synced.playerId());
            float swarmMorph = (swarm != null && swarm.trailLen > 0) ? swarm.interpolatedMorph(partialTick) : 0.0F;
            float shieldMorph = swarm != null ? swarm.interpolatedShieldMorph(partialTick) : 0.0F;
            float activeBlend = Math.max(swarmMorph, shieldMorph);

            // 分支 A：形态二（非拼接态）一律以「微体素块」形式存在——
            // 待机时半透明环绕玩家周身；按住左键化作不透明体素拖尾洪流；按住右键化作正面不透明曲面体素护盾。
            if (!assembling && (voxelMode || activeBlend > 0.005F)) {
                int voxelCount = JeanGreyTelekinesisMath.voxelSwarmCount(total);
                float m = activeBlend * activeBlend * (3.0F - 2.0F * activeBlend);
                boolean solidOpaque = m >= 0.92F;
                int voxelAlpha = solidOpaque ? 255 : Math.round(Mth.lerp(m, 108.0F, 255.0F));
                VertexConsumer voxelVc = SHARD_BUFFERS.getBuffer(solidOpaque
                        ? RenderType.entityCutoutNoCull(InventoryMenu.BLOCK_ATLAS)
                        : RenderType.entityTranslucent(InventoryMenu.BLOCK_ATLAS));
                java.util.Map<BlockState, VoxelSpriteSample> spriteCache = new java.util.HashMap<>();
                Vec3 bodyCenter = playerBodyCenter(owner, partialTick);
                Vec3 lightAnchor = (swarm != null && swarm.trailLen > 0 && swarmMorph > 0.2F)
                        ? swarm.sampleTrail(0.0F, partialTick)
                        : bodyCenter;
                BlockPos lightPos = BlockPos.containing(lightAnchor);
                int packedLight = level.hasChunkAt(lightPos)
                        ? LevelRenderer.getLightColor(level, lightPos)
                        : 0x00F000F0;
                double bodyFlightTicks = JeanGreyTelekinesisMath.flightDurationTicks(blockCenter.distanceTo(bodyCenter));
                for (int k = 0; k < voxelCount; k++) {
                    int shardIdx = Math.min(total - 1, (k * total) / Math.max(1, voxelCount));
                    BlockState bs = shardStates[shardIdx];
                    if (bs == null || bs.isAir() || bs.getRenderShape() != RenderShape.MODEL) {
                        continue;
                    }
                    VoxelSpriteSample sample = spriteCache.computeIfAbsent(bs,
                            state -> sampleVoxelSprite(mc, dispatcher, level, synced.originPos(), state, random));
                    if (sample == null) {
                        continue;
                    }
                    SwarmVoxelPose vp = computeForm2VoxelPose(
                            owner, k, voxelCount, shardIdx, total, swarm, swarmMorph, shieldMorph,
                            bodyCenter, blockCenter, elapsed, bodyFlightTicks, worldTime, partialTick);
                    emitFastTexturedVoxelCube(poseStack, voxelVc, camPos, vp.pos, vp.scale, vp.rot, sample, k, packedLight, voxelAlpha);
                    drewAny = true;
                }
                continue;
            }

            float assembleSnap = 0.0F;
            Vec3 assembleFocal = handAnchor;
            float[] assembleRot = new float[] {0.0F, 0.0F, 0.0F};
            float assembledPieceScale = JeanGreyTelekinesisMath.assembledPieceScale(total);
            Quaternionf assembleQuat = null;
            if (assembling) {
                float p = Mth.clamp((float) ((worldTime - synced.assembleGameTime()) / JeanGrey.ASSEMBLE_TICKS), 0.0F, 1.0F);
                assembleSnap = p * p * (3.0F - 2.0F * p);
                assembleFocal = assembleFocalPoint(owner, partialTick, total);
                float spin = (float) ((worldTime * 18.0) % 360.0);
                assembleRot = new float[] {spin * 0.65F, spin, spin * 0.4F};
                assembleQuat = rotationQuat(assembleRot);
            }

            // 第一人称常规悬停最多显示 16 块（优先保留最新飞来批次），保持中心准星视野通透；
            // 拼接聚合阶段或第三人称则绘制全部储存碎片（最多 64 块）以完整呈现磁吸拼合效果。
            int renderLimit = (useFirstPerson && !assembling) ? Math.min(total, 16) : total;
            for (int r = 0; r < renderLimit; r++) {
                int idx = (useFirstPerson && !assembling && total > renderLimit)
                        ? (total - renderLimit + r)
                        : r;
                BlockState bs = shardStates[idx];
                if (bs == null || bs.isAir() || bs.getRenderShape() != RenderShape.MODEL) {
                    continue;
                }
                int orbitSlot = (useFirstPerson && !assembling) ? r : idx;
                boolean inLatestBatch = idx >= batchStart && elapsed < flightTicks;
                Vec3 shardPos = computeStoredShardPos(
                        orbitSlot, idx - batchStart, inLatestBatch, blockCenter, handAnchor, elapsed, flightTicks, worldTime, orbitScale);
                float[] rot = JeanGreyTelekinesisMath.shardRotationDegrees(orbitSlot, worldTime);
                float scale = orbitShardScale;

                if (assembling && assembleQuat != null) {
                    // 形态二拼接发射时，从环绕玩家周身的体素轨道（或当前体素拖尾）直接磁吸飞向掌前拼接成型。
                    if (swarmMorph > 0.05F && swarm != null && swarm.trailLen > 0) {
                        float u = total <= 1 ? 0.0F : (float) idx / (total - 1);
                        shardPos = shardPos.lerp(swarm.sampleTrail(u, partialTick), swarmMorph);
                    } else if (voxelMode) {
                        Vec3 bodyCenter = playerBodyCenter(owner, partialTick);
                        shardPos = bodyCenter.add(JeanGreyTelekinesisMath.bodyOrbitVoxelOffset(idx * 3, total * 3, worldTime));
                    }
                    Vec3 localOff = JeanGreyTelekinesisMath.assembledShardOffset(idx, total, assembledPieceScale);
                    Vector3f rotOff = assembleQuat.transform(new Vector3f((float) localOff.x, (float) localOff.y, (float) localOff.z));
                    Vec3 targetPos = assembleFocal.add(rotOff.x, rotOff.y, rotOff.z);
                    shardPos = shardPos.lerp(targetPos, assembleSnap);
                    scale = Mth.lerp(assembleSnap, orbitShardScale, useFirstPerson ? assembledPieceScale * 0.78F : assembledPieceScale);
                    rot = new float[] {
                        Mth.lerp(assembleSnap, rot[0], assembleRot[0]),
                        Mth.lerp(assembleSnap, rot[1], assembleRot[1]),
                        Mth.lerp(assembleSnap, rot[2], assembleRot[2])
                    };
                }
                long modelSeed = bs.getSeed(synced.originPos().offset(idx, 0, 0));
                if (drawBlockPiece(level, dispatcher, random, poseStack, camPos, shardPos, bs, modelSeed, scale, rot)) {
                    drewAny = true;
                }
            }
        }

        for (JeanGreyClient.ClientProjectile proj : projectiles) {
            if (!curDim.equals(proj.dimension) || proj.blockStates.length == 0) {
                continue;
            }
            Vec3 drawPos = proj.prevPos.lerp(proj.pos, partialTick);
            if (camPos.distanceToSqr(drawPos) > 96.0 * 96.0) {
                continue;
            }
            float[] rot = projectileRotation(proj, worldTime);
            int count = proj.blockStates.length;
            if (count == 1) {
                BlockState bs = proj.blockStates[0];
                if (bs.getRenderShape() != RenderShape.MODEL) {
                    continue;
                }
                long modelSeed = bs.getSeed(BlockPos.containing(drawPos));
                if (drawBlockPiece(level, dispatcher, random, poseStack, camPos, drawPos, bs, modelSeed, 0.28F, rot)) {
                    drewAny = true;
                }
            } else {
                // 拼接组合弹幕：按 3D 紧拼晶格在同一刚体旋转系中绘制全部 2..64 块原材质碎片。
                float pieceScale = JeanGreyTelekinesisMath.assembledPieceScale(count);
                Quaternionf quat = rotationQuat(rot);
                BlockPos baseSeedPos = BlockPos.containing(drawPos);
                for (int i = 0; i < count; i++) {
                    BlockState bs = proj.blockStates[i];
                    if (bs == null || bs.isAir() || bs.getRenderShape() != RenderShape.MODEL) {
                        continue;
                    }
                    Vec3 localOff = JeanGreyTelekinesisMath.assembledShardOffset(i, count, pieceScale);
                    Vector3f rotOff = quat.transform(new Vector3f((float) localOff.x, (float) localOff.y, (float) localOff.z));
                    Vec3 piecePos = drawPos.add(rotOff.x, rotOff.y, rotOff.z);
                    long modelSeed = bs.getSeed(baseSeedPos.offset(i, 0, 0));
                    if (drawBlockPiece(level, dispatcher, random, poseStack, camPos, piecePos, bs, modelSeed, pieceScale, rot)) {
                        drewAny = true;
                    }
                }
            }
        }

        // 实时逐帧绘制正在平滑拉出的 3x3 地形方块，使方块随鼠标如丝般冒出地表/崖壁。
        if (dragVisual != null) {
            if (renderSmoothTerrainEmergence(level, dispatcher, random, poseStack, camPos, dragVisual)) {
                drewAny = true;
            }
        }

        // 绘制正在向内收缩/回推的平滑滑移地形块，消除方块瞬间消失的生硬感。
        for (JeanGreyClient.ClientTerrainSlide slide : terrainSlides) {
            if (!curDim.equals(slide.dimension) || slide.blockState.getRenderShape() != RenderShape.MODEL) {
                continue;
            }
            float age = (float) (worldTime - slide.startGameTime) - slide.delayTicks;
            final float duration = 6.0F;
            if (age > duration) {
                continue;
            }
            float progress = age <= 0.0F ? 0.0F : JeanGreyTelekinesisMath.terrainEaseOutCubic(age / duration);
            Vec3 fromCenter = Vec3.atCenterOf(slide.fromPos);
            Vec3 slidePos = fromCenter.add(
                    slide.moveDir.getStepX() * progress * 0.94,
                    slide.moveDir.getStepY() * progress * 0.94,
                    slide.moveDir.getStepZ() * progress * 0.94);
            float scale = 0.994F - progress * 0.035F;
            long seed = slide.blockState.getSeed(slide.fromPos);
            if (drawAlignedBlockPiece(level, dispatcher, random, poseStack, camPos, slidePos, slide.blockState, seed, scale, scale, scale)) {
                drewAny = true;
            }
        }

        if (drewAny) {
            SHARD_BUFFERS.endBatch();
        }
    }

    private static boolean renderSmoothTerrainEmergence(
            ClientLevel level,
            BlockRenderDispatcher dispatcher,
            RandomSource random,
            PoseStack poseStack,
            Vec3 camPos,
            JeanGreyClient.TerrainDragVisual visual) {
        Direction posDir = switch (visual.axis()) {
            case X -> Direction.EAST;
            case Y -> Direction.UP;
            case Z -> Direction.SOUTH;
        };
        Direction uDir = switch (visual.axis()) {
            case X -> Direction.UP;
            case Y -> Direction.EAST;
            case Z -> Direction.EAST;
        };
        Direction vDir = switch (visual.axis()) {
            case X -> Direction.SOUTH;
            case Y -> Direction.SOUTH;
            case Z -> Direction.UP;
        };
        float sx = visual.axis() == Direction.Axis.X ? 1.001F : 1.003F;
        float sy = visual.axis() == Direction.Axis.Y ? 1.001F : 1.003F;
        float sz = visual.axis() == Direction.Axis.Z ? 1.001F : 1.003F;
        boolean drew = false;
        for (int du = -1; du <= 1; du++) {
            for (int dv = -1; dv <= 1; dv++) {
                double colCont = JeanGreyTelekinesisMath.terrainColumnContinuousOffset(du, dv, visual.continuousOffset());
                int colCommitted = JeanGreyTelekinesisMath.terrainColumnTargetShift(du, dv, visual.committedStep());
                double frac = colCont - colCommitted;
                if (Math.abs(frac) <= 0.015) {
                    continue;
                }
                Direction emergeDir = frac > 0.0 ? posDir : posDir.getOpposite();
                BlockPos curPos = visual.anchor().relative(uDir, du).relative(vDir, dv).relative(posDir, colCommitted);
                BlockPos destPos = curPos.relative(emergeDir);
                if (!level.hasChunkAt(curPos) || !level.hasChunkAt(destPos) || !level.getBlockState(destPos).isAir()) {
                    continue;
                }
                BlockState state = level.getBlockState(curPos);
                if (state.getRenderShape() != RenderShape.MODEL || !JeanGrey.isTelekineticBlock(level, curPos, state)) {
                    continue;
                }
                double dist = Math.min(0.98, Math.abs(frac));
                Vec3 drawPos = Vec3.atCenterOf(curPos).add(
                        emergeDir.getStepX() * dist,
                        emergeDir.getStepY() * dist,
                        emergeDir.getStepZ() * dist);
                long seed = state.getSeed(curPos);
                if (drawAlignedBlockPiece(level, dispatcher, random, poseStack, camPos, drawPos, state, seed, sx, sy, sz)) {
                    drew = true;
                }
            }
        }
        return drew;
    }

    private static boolean drawAlignedBlockPiece(
            ClientLevel level,
            BlockRenderDispatcher dispatcher,
            RandomSource random,
            PoseStack poseStack,
            Vec3 camPos,
            Vec3 worldPos,
            BlockState blockState,
            long modelSeed,
            float scaleX,
            float scaleY,
            float scaleZ) {
        BlockPos lightSample = BlockPos.containing(worldPos);
        if (!level.hasChunkAt(lightSample)) {
            return false;
        }
        BakedModel model = dispatcher.getBlockModel(blockState);
        boolean drew = false;
        poseStack.pushPose();
        try {
            poseStack.translate(worldPos.x - camPos.x, worldPos.y - camPos.y, worldPos.z - camPos.z);
            poseStack.scale(scaleX, scaleY, scaleZ);
            poseStack.translate(-0.5, -0.5, -0.5);

            random.setSeed(modelSeed);
            for (RenderType layer : model.getRenderTypes(blockState, random, ModelData.EMPTY)) {
                random.setSeed(modelSeed);
                poseStack.pushPose();
                try {
                    dispatcher.getModelRenderer().tesselateBlock(
                            level,
                            model,
                            blockState,
                            lightSample,
                            poseStack,
                            SHARD_BUFFERS.getBuffer(RenderTypeHelper.getMovingBlockRenderType(layer)),
                            false,
                            random,
                            modelSeed,
                            OverlayTexture.NO_OVERLAY,
                            ModelData.EMPTY,
                            layer);
                    drew = true;
                } finally {
                    poseStack.popPose();
                }
            }
        } finally {
            poseStack.popPose();
        }
        return drew;
    }

    private static boolean drawBlockPiece(
            ClientLevel level,
            BlockRenderDispatcher dispatcher,
            RandomSource random,
            PoseStack poseStack,
            Vec3 camPos,
            Vec3 worldPos,
            BlockState blockState,
            long modelSeed,
            float scale,
            float[] rotDeg) {
        BlockPos lightSample = BlockPos.containing(worldPos);
        if (!level.hasChunkAt(lightSample)) {
            return false;
        }
        BakedModel model = dispatcher.getBlockModel(blockState);
        boolean drew = false;
        poseStack.pushPose();
        try {
            poseStack.translate(worldPos.x - camPos.x, worldPos.y - camPos.y, worldPos.z - camPos.z);
            poseStack.mulPose(Axis.YP.rotationDegrees(rotDeg[1]));
            poseStack.mulPose(Axis.XP.rotationDegrees(rotDeg[0]));
            poseStack.mulPose(Axis.ZP.rotationDegrees(rotDeg[2]));
            poseStack.scale(scale, scale, scale);
            poseStack.translate(-0.5, -0.5, -0.5);

            random.setSeed(modelSeed);
            for (RenderType layer : model.getRenderTypes(blockState, random, ModelData.EMPTY)) {
                random.setSeed(modelSeed);
                poseStack.pushPose();
                try {
                    dispatcher.getModelRenderer().tesselateBlock(
                            level,
                            model,
                            blockState,
                            lightSample,
                            poseStack,
                            SHARD_BUFFERS.getBuffer(RenderTypeHelper.getMovingBlockRenderType(layer)),
                            false,
                            random,
                            modelSeed,
                            OverlayTexture.NO_OVERLAY,
                            ModelData.EMPTY,
                            layer);
                    drew = true;
                } finally {
                    poseStack.popPose();
                }
            }
        } finally {
            poseStack.popPose();
        }
        return drew;
    }

    private static void renderGlowEffects(Minecraft mc, ClientLevel level, RenderLevelStageEvent event) {
        BlockPos highlightedBlock = JeanGreyClient.findHighlightedBlock(mc);
        var states = JeanGreyClient.activeStates();
        var projectiles = JeanGreyClient.activeProjectiles();
        var terrainSlides = JeanGreyClient.activeTerrainSlides();
        var mindScrambles = JeanGreyClient.activeMindScrambles();
        var gravityWells = JeanGreyClient.activeGravityWells();
        float partialTick = Mth.clamp(event.getPartialTick(), 0.0F, 1.0F);
        JeanGreyClient.TerrainDragVisual dragVisual = JeanGreyClient.terrainDragVisual(partialTick);
        ResourceLocation curDim = level.dimension().location();

        boolean hasActiveWork = highlightedBlock != null
                || dragVisual != null
                || !terrainSlides.isEmpty()
                || !mindScrambles.isEmpty()
                || !gravityWells.isEmpty();
        if (!hasActiveWork) {
            for (JeanGreyClient.SyncedState s : states) {
                if (curDim.equals(s.dimension()) && s.hasShards()) {
                    hasActiveWork = true;
                    break;
                }
            }
        }
        if (!hasActiveWork && !projectiles.isEmpty()) {
            for (JeanGreyClient.ClientProjectile proj : projectiles) {
                if (curDim.equals(proj.dimension)) {
                    hasActiveWork = true;
                    break;
                }
            }
        }
        if (!hasActiveWork) {
            return;
        }

        Vec3 camPos = event.getCamera().getPosition();
        PoseStack poseStack = event.getPoseStack();
        double worldTime = level.getGameTime() + partialTick;
        float time = (float) worldTime;
        float pulse = 0.88F + 0.12F * Mth.sin(time * 0.25F);
        boolean firstPersonLocal = mc.options.getCameraType().isFirstPerson() && !mc.options.hideGui;
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        VertexConsumer buffer = ShaderCompat.lightBuffer(buffers);

        poseStack.pushPose();
        try {
            poseStack.translate(-camPos.x, -camPos.y, -camPos.z);
            Matrix4f pose = poseStack.last().pose();

            // 1. 准星瞄准中的世界方块青色发光描边。
            if (highlightedBlock != null && level.hasChunkAt(highlightedBlock)) {
                drawCyanBlockOutline(level, highlightedBlock, camPos, pose, buffer, pulse);
            }

            // 1b. 正在平滑拖动提拉/收缩地形时，让中心方块的青色发光描边逐帧丝滑跟随。
            if (dragVisual != null) {
                Direction posDir = switch (dragVisual.axis()) {
                    case X -> Direction.EAST;
                    case Y -> Direction.UP;
                    case Z -> Direction.SOUTH;
                };
                Vec3 smoothCenter = Vec3.atCenterOf(dragVisual.anchor()).add(
                        posDir.getStepX() * dragVisual.continuousOffset(),
                        posDir.getStepY() * dragVisual.continuousOffset(),
                        posDir.getStepZ() * dragVisual.continuousOffset());
                drawGlowingCubeOutline(pose, buffer, camPos, smoothCenter, 1.006F, new float[] {0.0F, 0.0F, 0.0F}, 0.032F, 0.012F, pulse);
            }

            // 1c. 正在向内收缩的地形块在滑入地面过程中保留柔和淡出的青色边缘光。
            for (JeanGreyClient.ClientTerrainSlide slide : terrainSlides) {
                if (!curDim.equals(slide.dimension)) {
                    continue;
                }
                float age = (float) (worldTime - slide.startGameTime) - slide.delayTicks;
                final float duration = 6.0F;
                if (age < 0.0F || age > duration) {
                    continue;
                }
                float progress = JeanGreyTelekinesisMath.terrainEaseOutCubic(age / duration);
                float fade = (1.0F - progress) * pulse;
                if (fade > 0.05F) {
                    Vec3 slidePos = Vec3.atCenterOf(slide.fromPos).add(
                            slide.moveDir.getStepX() * progress * 0.94,
                            slide.moveDir.getStepY() * progress * 0.94,
                            slide.moveDir.getStepZ() * progress * 0.94);
                    drawGlowingCubeOutline(pose, buffer, camPos, slidePos, 0.996F - progress * 0.035F,
                            new float[] {0.0F, 0.0F, 0.0F}, 0.022F, 0.009F, fade);
                }
            }

            // 2. 漂浮在右手上的方块碎片青色发光描边（多块储存时精简外环描边防过密，拼接阶段绘制聚合整体灵能轮廓）。
            for (JeanGreyClient.SyncedState s : states) {
                if (!curDim.equals(s.dimension()) || !s.hasShards()) {
                    continue;
                }
                Entity resolved = level.getEntity(s.entityId());
                if (resolved instanceof Player owner && owner.getUUID().equals(s.playerId()) && !owner.isSpectator()
                        && (owner == mc.player || camPos.distanceToSqr(owner.position()) <= 64.0 * 64.0)) {
                    int total = s.remainingShards();
                    boolean useFirstPerson = owner == mc.player && firstPersonLocal;
                    if (s.isAssembling()) {
                        float p = Mth.clamp((float) ((worldTime - s.assembleGameTime()) / JeanGrey.ASSEMBLE_TICKS), 0.0F, 1.0F);
                        float snap = p * p * (3.0F - 2.0F * p);
                        Vec3 focal = assembleFocalPoint(owner, partialTick, total);
                        float pieceScale = JeanGreyTelekinesisMath.assembledPieceScale(total) * (useFirstPerson ? 0.78F : 1.0F);
                        Vec3 halfExt = JeanGreyTelekinesisMath.assembledHalfExtents(total, pieceScale)
                                .scale(Mth.lerp(snap, 1.45F, 1.04F));
                        float spin = (float) ((worldTime * 18.0) % 360.0);
                        float[] aRot = new float[] {spin * 0.65F, spin, spin * 0.4F};
                        drawGlowingBoxOutline(pose, buffer, camPos, focal, halfExt, aRot,
                                0.022F * (0.6F + 0.6F * snap), 0.009F * (0.6F + 0.6F * snap), pulse);
                        continue;
                    }
                    boolean voxelMode = JeanGrey.isVoxelMode(owner);
                    JeanGreyClient.VoxelSwarmVisual swarm = JeanGreyClient.voxelSwarm(s.playerId());
                    float swarmMorph = (swarm != null && swarm.trailLen > 0) ? swarm.interpolatedMorph(partialTick) : 0.0F;
                    float shieldMorph = swarm != null ? swarm.interpolatedShieldMorph(partialTick) : 0.0F;
                    float activeBlend = Math.max(swarmMorph, shieldMorph);
                    if (voxelMode || activeBlend > 0.005F) {
                        // 形态二全员微体素青色发光描边：待机环绕周身时柔和半透明，左键洪流或右键护盾使用时转为满亮不透明质感。
                        float m = activeBlend * activeBlend * (3.0F - 2.0F * activeBlend);
                        float glowOpacity = Mth.lerp(m, 0.40F, 1.0F);
                        Vec3 bodyCenter = playerBodyCenter(owner, partialTick);
                        Vec3 blockCenter = Vec3.atCenterOf(s.originPos());
                        double elapsed = Math.max(0.0, worldTime - s.splitGameTime());
                        double bodyFlightTicks = JeanGreyTelekinesisMath.flightDurationTicks(blockCenter.distanceTo(bodyCenter));
                        BlockState[] shardStates = s.shardStates();
                        int voxelCount = JeanGreyTelekinesisMath.voxelSwarmCount(total);
                        for (int k = 0; k < voxelCount; k++) {
                            int shardIdx = Math.min(total - 1, (k * total) / Math.max(1, voxelCount));
                            BlockState bs = shardStates[shardIdx];
                            if (bs == null || bs.isAir() || bs.getRenderShape() != RenderShape.MODEL) {
                                continue;
                            }
                            SwarmVoxelPose vp = computeForm2VoxelPose(
                                    owner, k, voxelCount, shardIdx, total, swarm, swarmMorph, shieldMorph,
                                    bodyCenter, blockCenter, elapsed, bodyFlightTicks, worldTime, partialTick);
                            float edgeW = Math.max(0.0036F, vp.scale * 0.056F);
                            drawCrispVoxelGlowOutline(pose, buffer, camPos, vp.pos, vp.scale, vp.rot, edgeW, pulse * glowOpacity);
                        }
                        continue;
                    }
                    Vec3 handAnchor = JeanGreyPose.rightHandHoverPos(owner, partialTick, useFirstPerson);
                    Vec3 blockCenter = Vec3.atCenterOf(s.originPos());
                    double elapsed = Math.max(0.0, worldTime - s.splitGameTime());
                    double flightTicks = JeanGreyTelekinesisMath.flightDurationTicks(blockCenter.distanceTo(handAnchor));
                    int batchStart = Math.max(0, total - s.latestBatchCount());
                    float shardScale = useFirstPerson ? 0.105F : 0.22F;
                    double orbitScale = useFirstPerson ? 0.58 : 1.0;
                    float outerWidth = useFirstPerson ? 0.0062F : 0.012F;
                    float coreWidth = useFirstPerson ? 0.0026F : 0.0050F;
                    int glowLimit = useFirstPerson ? Math.min(total, 16) : total;
                    for (int r = 0; r < glowLimit; r++) {
                        int idx = (useFirstPerson && total > glowLimit) ? (total - glowLimit + r) : r;
                        int orbitSlot = useFirstPerson ? r : idx;
                        boolean inLatestBatch = idx >= batchStart && elapsed < flightTicks;
                        Vec3 shardPos = computeStoredShardPos(
                                orbitSlot, idx - batchStart, inLatestBatch, blockCenter, handAnchor, elapsed, flightTicks, worldTime, orbitScale);
                        float[] rot = JeanGreyTelekinesisMath.shardRotationDegrees(orbitSlot, worldTime);
                        drawGlowingCubeOutline(pose, buffer, camPos, shardPos, shardScale, rot, outerWidth, coreWidth, pulse);
                    }
                }
            }

            // 3. 高速飞行的方块弹幕青色发光描边（单块描小方块，拼接体描整体复合灵能外框）。
            for (JeanGreyClient.ClientProjectile proj : projectiles) {
                if (!curDim.equals(proj.dimension) || proj.blockStates.length == 0) {
                    continue;
                }
                Vec3 drawPos = proj.prevPos.lerp(proj.pos, partialTick);
                if (camPos.distanceToSqr(drawPos) > 96.0 * 96.0) {
                    continue;
                }
                float[] rot = projectileRotation(proj, worldTime);
                int count = proj.blockStates.length;
                if (count == 1) {
                    drawGlowingCubeOutline(pose, buffer, camPos, drawPos, 0.28F, rot, 0.016F, 0.0068F, pulse);
                } else {
                    float pieceScale = JeanGreyTelekinesisMath.assembledPieceScale(count);
                    Vec3 halfExt = JeanGreyTelekinesisMath.assembledHalfExtents(count, pieceScale).scale(1.03);
                    float boost = 1.0F + Math.min(0.85F, (float) Math.cbrt(count) * 0.22F);
                    drawGlowingBoxOutline(pose, buffer, camPos, drawPos, halfExt, rot, 0.018F * boost, 0.0075F * boost, pulse);
                }
            }

            // 4. 二技能「心灵错乱」：目标头顶克制的双层交叉细灵能环（防心灵头盔拦截时为短促金银折返环）。
            for (JeanGreyClient.ClientMindScramble scramble : mindScrambles) {
                if (!curDim.equals(scramble.dimension)) {
                    continue;
                }
                Entity target = level.getEntity(scramble.targetEntityId);
                if (target == null || !target.isAlive() || target.isSpectator()) {
                    continue;
                }
                if (target == mc.player && firstPersonLocal) {
                    continue;
                }
                double rem = scramble.expireGameTime - worldTime;
                if (rem <= 0.0) {
                    continue;
                }
                double age = Math.max(0.0, scramble.totalTicks - rem);
                float fade = Math.min(
                        Mth.clamp((float) (age / 4.0), 0.0F, 1.0F),
                        Mth.clamp((float) (rem / 8.0), 0.0F, 1.0F));
                Vec3 pos = target.getPosition(partialTick).add(0.0, target.getBbHeight() + 0.28, 0.0);
                if (camPos.distanceToSqr(pos) > 56.0 * 56.0) {
                    continue;
                }
                if (scramble.blockedByHelmet) {
                    // 头盔弹反：一枚由头盔外扩的淡金色折返细环
                    float expand = 0.34F + (float) (age / Math.max(1.0, scramble.totalTicks)) * 0.42F;
                    drawHorizontalRing(pose, buffer, camPos, pos.add(0.0, -0.35, 0.0), expand, 24,
                            0.022F, 245, 212, 128, Math.round(215.0F * fade), 0.0, 0.0);
                } else {
                    float r = Math.max(0.32F, target.getBbWidth() * 0.56F);
                    double spin = worldTime * 0.13;
                    drawHorizontalRing(pose, buffer, camPos, pos, r, 24,
                            0.016F, 168, 92, 255, Math.round(185.0F * fade * pulse), Math.toRadians(18.0), spin);
                    drawHorizontalRing(pose, buffer, camPos, pos, r * 0.78F, 20,
                            0.011F, 95, 232, 255, Math.round(210.0F * fade * pulse), Math.toRadians(-22.0), -spin * 1.35);
                }
            }

            // 5. 三技能「念力重压场」：克制的地面青色同心压力环与稀疏下坠重力细丝（无网游式大光柱）。
            for (JeanGreyClient.ClientGravityWell well : gravityWells) {
                if (!curDim.equals(well.dimension)) {
                    continue;
                }
                if (camPos.distanceToSqr(well.center) > 72.0 * 72.0) {
                    continue;
                }
                double age = worldTime - well.startGameTime;
                float fade = JeanGreyTelekinesisMath.gravityWellFadeAlpha(age, well.totalTicks);
                if (fade <= 0.01F) {
                    continue;
                }
                Vec3 groundCenter = well.center.add(0.0, 0.06, 0.0);
                float r = (float) well.radius;
                // 外圈清晰边界细环 + 内缩压力涟漪环
                drawHorizontalRing(pose, buffer, camPos, groundCenter, r, 48,
                        0.036F, 18, 224, 255, Math.round(165.0F * fade * pulse), 0.0, 0.0);
                drawHorizontalRing(pose, buffer, camPos, groundCenter, r, 48,
                        0.014F, 210, 252, 255, Math.round(230.0F * fade * pulse), 0.0, 0.0);
                for (int wave = 0; wave < 2; wave++) {
                    float phase = (float) (((worldTime * 0.032) + wave * 0.5) % 1.0);
                    float waveR = r * (1.0F - phase * 0.88F);
                    float waveFade = Mth.sin(phase * Mth.PI) * fade;
                    drawHorizontalRing(pose, buffer, camPos, groundCenter.add(0.0, 0.02, 0.0), waveR, 40,
                            0.022F, 48, 218, 255, Math.round(135.0F * waveFade), 0.0, 0.0);
                }
                // 稀疏细微的竖直下坠重力丝（提示空中压制高度，克制不糊屏）
                int streakCount = 14;
                for (int i = 0; i < streakCount; i++) {
                    double angle = i * 2.3999632 + well.wellId * 0.7;
                    double radial = r * (0.22 + 0.74 * (((i * 37) % 100) / 100.0));
                    double cycle = ((worldTime * 0.075) + i * 0.27) % 1.0;
                    double yTop = well.center.y + 6.4 * (1.0 - cycle);
                    double len = 0.65 + (i % 3) * 0.22;
                    double yBot = Math.max(well.center.y + 0.05, yTop - len);
                    float streakFade = Mth.sin((float) (cycle * Math.PI)) * fade;
                    if (streakFade <= 0.04F || yTop <= yBot + 0.05) {
                        continue;
                    }
                    double sx = well.center.x + Math.cos(angle) * radial;
                    double sz = well.center.z + Math.sin(angle) * radial;
                    emitGlowBeam(pose, buffer, camPos,
                            new Vec3(sx, yTop, sz), new Vec3(sx, yBot, sz),
                            0.015F, 85, 232, 255, Math.round(128.0F * streakFade), 0.008);
                }
            }
        } finally {
            poseStack.popPose();
        }
        buffers.endBatch(ShaderCompat.lightning());
    }

    /**
     * 绘制可微倾并绕轴缓慢旋转的自发光细环（用于心灵错乱头顶灵能环与念力重压场地面压力涟漪）。
     */
    private static void drawHorizontalRing(
            Matrix4f pose,
            VertexConsumer buffer,
            Vec3 camPos,
            Vec3 center,
            float radius,
            int segments,
            float halfWidth,
            int r,
            int g,
            int b,
            int alpha,
            double tiltRad,
            double spinRad) {
        if (alpha <= 2 || radius <= 0.02F || segments < 6) {
            return;
        }
        double cosT = Math.cos(tiltRad);
        double sinT = Math.sin(tiltRad);
        double cosS = Math.cos(spinRad);
        double sinS = Math.sin(spinRad);
        Vec3 prev = null;
        for (int i = 0; i <= segments; i++) {
            double theta = (i * Math.PI * 2.0) / segments;
            double lx = Math.cos(theta) * radius;
            double lz = Math.sin(theta) * radius;
            double ty = lz * sinT;
            double tz = lz * cosT;
            double wx = lx * cosS - tz * sinS;
            double wz = lx * sinS + tz * cosS;
            Vec3 cur = new Vec3(center.x + wx, center.y + ty, center.z + wz);
            if (prev != null) {
                emitGlowBeam(pose, buffer, camPos, prev, cur, halfWidth, r, g, b, alpha, 0.01);
            }
            prev = cur;
        }
    }

    private record SwarmVoxelPose(Vec3 pos, float scale, float[] rot) {}

    private record VoxelSpriteSample(TextureAtlasSprite sprite, float r, float g, float b) {}

    /** 提取方块真实贴图精灵与生物群系染色，供每帧数百个微体素块零开销合批绘制。 */
    private static VoxelSpriteSample sampleVoxelSprite(
            Minecraft mc,
            BlockRenderDispatcher dispatcher,
            ClientLevel level,
            BlockPos tintPos,
            BlockState state,
            RandomSource random) {
        BakedModel model = dispatcher.getBlockModel(state);
        TextureAtlasSprite sprite = null;
        int tintIndex = -1;
        Direction[] probeDirs = {Direction.UP, Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST, null};
        for (Direction dir : probeDirs) {
            random.setSeed(42L);
            var quads = model.getQuads(state, dir, random, ModelData.EMPTY, null);
            if (!quads.isEmpty()) {
                BakedQuad q = quads.get(0);
                sprite = q.getSprite();
                tintIndex = q.getTintIndex();
                break;
            }
        }
        if (sprite == null) {
            sprite = model.getParticleIcon(ModelData.EMPTY);
        }
        if (sprite == null) {
            return null;
        }
        int rgb = tintIndex >= 0 ? mc.getBlockColors().getColor(state, level, tintPos, tintIndex) : 0xFFFFFF;
        if (rgb < 0) rgb = 0xFFFFFF;
        float r = ((rgb >> 16) & 0xFF) / 255.0F;
        float g = ((rgb >> 8) & 0xFF) / 255.0F;
        float b = (rgb & 0xFF) / 255.0F;
        return new VoxelSpriteSample(sprite, r, g, b);
    }

    /**
     * 直接向方块图集批处理缓冲写入单个 6 面微体素块（从原方块 16×16 贴图中按序号裁切 4×4 像素子块，
     * 既有真实方块像素质感，又能单批绘制 320 个微体素保持高帧率）。
     */
    private static void emitFastTexturedVoxelCube(
            PoseStack poseStack,
            VertexConsumer vc,
            Vec3 camPos,
            Vec3 worldPos,
            float scale,
            float[] rotDeg,
            VoxelSpriteSample sample,
            int voxelIndex,
            int light,
            int alpha) {
        TextureAtlasSprite sprite = sample.sprite;
        // 将 16×16 方块贴图切成 4×4 网格，按体素序号取对应像素小块，每颗体素都带原方块肌理。
        int gx = voxelIndex & 3;
        int gy = (voxelIndex >> 2) & 3;
        float u0 = sprite.getU(gx * 4.0);
        float u1 = sprite.getU((gx + 1) * 4.0);
        float v0 = sprite.getV(gy * 4.0);
        float v1 = sprite.getV((gy + 1) * 4.0);

        float shadeJitter = 0.88F + ((voxelIndex * 37) & 15) * (0.20F / 15.0F);
        float br = Math.min(1.0F, sample.r * shadeJitter);
        float bg = Math.min(1.0F, sample.g * shadeJitter);
        float bb = Math.min(1.0F, sample.b * shadeJitter);

        poseStack.pushPose();
        poseStack.translate(worldPos.x - camPos.x, worldPos.y - camPos.y, worldPos.z - camPos.z);
        poseStack.mulPose(Axis.YP.rotationDegrees(rotDeg[1]));
        poseStack.mulPose(Axis.XP.rotationDegrees(rotDeg[0]));
        poseStack.mulPose(Axis.ZP.rotationDegrees(rotDeg[2]));
        PoseStack.Pose last = poseStack.last();
        Matrix4f m4 = last.pose();
        org.joml.Matrix3f m3 = last.normal();
        float h = scale * 0.5F;

        // 6 面方向着色（顶最亮、侧面适中、底最暗），立体体素感清晰。
        emitVoxelFace(vc, m4, m3, -h, h, -h, -h, h, h, h, h, h, h, h, -h, u0, v0, u1, v1, br, bg, bb, alpha, 0, 1, 0, light);
        emitVoxelFace(vc, m4, m3, -h, -h, h, -h, -h, -h, h, -h, -h, h, -h, h, u0, v0, u1, v1, br * 0.58F, bg * 0.58F, bb * 0.58F, alpha, 0, -1, 0, light);
        emitVoxelFace(vc, m4, m3, h, h, -h, -h, h, -h, -h, -h, -h, h, -h, -h, u0, v0, u1, v1, br * 0.82F, bg * 0.82F, bb * 0.82F, alpha, 0, 0, -1, light);
        emitVoxelFace(vc, m4, m3, -h, h, h, h, h, h, h, -h, h, -h, -h, h, u0, v0, u1, v1, br * 0.82F, bg * 0.82F, bb * 0.82F, alpha, 0, 0, 1, light);
        emitVoxelFace(vc, m4, m3, h, h, h, h, h, -h, h, -h, -h, h, -h, h, u0, v0, u1, v1, br * 0.72F, bg * 0.72F, bb * 0.72F, alpha, 1, 0, 0, light);
        emitVoxelFace(vc, m4, m3, -h, h, -h, -h, h, h, -h, -h, h, -h, -h, -h, u0, v0, u1, v1, br * 0.72F, bg * 0.72F, bb * 0.72F, alpha, -1, 0, 0, light);
        poseStack.popPose();
    }

    private static void emitVoxelFace(
            VertexConsumer vc,
            Matrix4f m4,
            org.joml.Matrix3f m3,
            float x0, float y0, float z0,
            float x1, float y1, float z1,
            float x2, float y2, float z2,
            float x3, float y3, float z3,
            float u0, float v0, float u1, float v1,
            float r, float g, float b,
            int alpha,
            float nx, float ny, float nz,
            int light) {
        int ir = Math.round(r * 255.0F);
        int ig = Math.round(g * 255.0F);
        int ib = Math.round(b * 255.0F);
        vc.vertex(m4, x0, y0, z0).color(ir, ig, ib, alpha).uv(u0, v0).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(m3, nx, ny, nz).endVertex();
        vc.vertex(m4, x1, y1, z1).color(ir, ig, ib, alpha).uv(u1, v0).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(m3, nx, ny, nz).endVertex();
        vc.vertex(m4, x2, y2, z2).color(ir, ig, ib, alpha).uv(u1, v1).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(m3, nx, ny, nz).endVertex();
        vc.vertex(m4, x3, y3, z3).color(ir, ig, ib, alpha).uv(u0, v1).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(m3, nx, ny, nz).endVertex();
    }

    /** 为微体素块绘制锐利单层高亮度青白发光 12 棱描边，320 块全覆盖同时保持清晰利落不糊。 */
    private static void drawCrispVoxelGlowOutline(
            Matrix4f pose,
            VertexConsumer buffer,
            Vec3 camPos,
            Vec3 center,
            float scale,
            float[] rotDeg,
            float halfWidth,
            float pulse) {
        Quaternionf quat = rotationQuat(rotDeg);
        float half = scale * 0.512F;
        Vec3[] corners = new Vec3[8];
        for (int i = 0; i < 8; i++) {
            float lx = (i & 1) == 0 ? -half : half;
            float ly = (i & 2) == 0 ? -half : half;
            float lz = (i & 4) == 0 ? -half : half;
            Vector3f rotated = quat.transform(new Vector3f(lx, ly, lz));
            corners[i] = new Vec3(center.x + rotated.x, center.y + rotated.y, center.z + rotated.z);
        }
        int alpha = (int) (225.0F * pulse);
        double lift = Math.min(0.005, scale * 0.03);
        int[][] edges = {
            {0, 1}, {2, 3}, {4, 5}, {6, 7},
            {0, 2}, {1, 3}, {4, 6}, {5, 7},
            {0, 4}, {1, 5}, {2, 6}, {3, 7}
        };
        for (int[] edge : edges) {
            emitGlowBeam(pose, buffer, camPos, corners[edge[0]], corners[edge[1]], halfWidth, 70, 244, 255, alpha, lift);
        }
    }

    private static Vec3 playerBodyCenter(Player owner, float partialTick) {
        double x = Mth.lerp(partialTick, owner.xo, owner.getX());
        double y = Mth.lerp(partialTick, owner.yo, owner.getY()) + owner.getBbHeight() * 0.56;
        double z = Mth.lerp(partialTick, owner.zo, owner.getZ());
        return new Vec3(x, y, z);
    }

    /**
     * 统一计算形态二第 {@code k} 个微体素块的世界位置、尺寸与旋转角：
     * <ul>
     *   <li>待机时：从震碎地形处飞来并环绕玩家周身三层星环平稳公转；</li>
     *   <li>左键体素流时：从周身星环平滑汇出，组成紧跟准星的纯体素拖尾洪流；</li>
     *   <li>右键体素护盾时：在玩家正前方展开为贴合视角的曲面体素盾墙。</li>
     * </ul>
     * 实体方块与青色发光描边两阶段严格复用同一位姿，确保 100% 贴合。
     */
    private static SwarmVoxelPose computeForm2VoxelPose(
            Player owner,
            int k,
            int voxelCount,
            int shardIdx,
            int totalShards,
            JeanGreyClient.VoxelSwarmVisual swarm,
            float swarmMorph,
            float shieldMorph,
            Vec3 bodyCenter,
            Vec3 originBlockCenter,
            double elapsed,
            double flightTicks,
            double worldTime,
            float partialTick) {
        Vec3 orbitPos = bodyCenter.add(JeanGreyTelekinesisMath.bodyOrbitVoxelOffset(k, voxelCount, worldTime));
        // 刚由地形超拉震碎时，所有微体素从震碎地形处弧线飞回环绕玩家周身。
        if (elapsed < flightTicks && originBlockCenter.lengthSqr() > 1.0E-4) {
            double p = Mth.clamp(elapsed / Math.max(1.0, flightTicks), 0.0, 1.0);
            double smooth = p * p * (3.0 - 2.0 * p);
            Vec3 originSpread = JeanGreyTelekinesisMath.shardOriginOffset(k & 3).scale(1.8 + (k % 5) * 0.25);
            Vec3 start = originBlockCenter.add(originSpread);
            double arc = Math.sin(p * Math.PI) * (0.45 + (k % 4) * 0.12);
            orbitPos = start.lerp(orbitPos, smooth).add(0.0, arc, 0.0);
        }

        float idleScale = 0.074F + ((k * 13) % 7) * 0.0045F;
        float idleSpin = (float) ((worldTime * (2.4 + (k % 5) * 0.55) + k * 41.0) % 360.0);
        float[] idleRot = new float[] {idleSpin, (idleSpin * 1.18F) % 360.0F, (idleSpin * 0.64F) % 360.0F};

        Vec3 pos = orbitPos;
        float scale = idleScale;
        float[] rot = idleRot;

        // 1. 左键体素洪流插值
        if (swarmMorph > 0.005F && swarm != null && swarm.trailLen > 0) {
            float m = swarmMorph * swarmMorph * (3.0F - 2.0F * swarmMorph);
            float rawU = voxelCount <= 1 ? 0.0F : (float) k / (voxelCount - 1);
            float u = rawU * (0.76F + 0.24F * rawU);
            Vec3 trailCenter = swarm.sampleTrail(u, partialTick);
            Vec3 tangent = swarm.sampleTangent(u, partialTick);
            Vec3 refUp = Math.abs(tangent.y) > 0.92 ? new Vec3(1.0, 0.0, 0.0) : new Vec3(0.0, 1.0, 0.0);
            Vec3 perpA = tangent.cross(refUp).normalize();
            Vec3 perpB = tangent.cross(perpA).normalize();

            double bodyRadius = 0.14 + 0.045 * Math.cbrt(Math.max(1, totalShards));
            float env = Mth.sin(Mth.clamp(rawU * 0.85F + 0.15F, 0.0F, 1.0F) * Mth.PI);
            double radialFill = 0.35 + 0.65 * Math.sqrt(((k * 17) % 100) / 100.0);
            double radius = (0.04 + bodyRadius * env) * radialFill;
            double angle = worldTime * 0.38 - rawU * 11.5 + k * 2.3999632;
            Vec3 swirlPos = trailCenter
                    .add(perpA.scale(Math.cos(angle) * radius))
                    .add(perpB.scale(Math.sin(angle) * radius));

            pos = pos.lerp(swirlPos, m);
            float activeScale = Mth.lerp(rawU, 0.098F, 0.054F);
            scale = Mth.lerp(m, scale, activeScale);
            float activeSpin = (float) ((worldTime * (8.2 + (k % 5) * 2.1) + k * 53.0) % 360.0);
            rot = new float[] {
                Mth.lerp(m, rot[0], activeSpin),
                Mth.lerp(m, rot[1], (activeSpin * 1.27F) % 360.0F),
                Mth.lerp(m, rot[2], (activeSpin * 0.81F) % 360.0F)
            };
        }

        // 2. 右键正面曲面体素护盾插值（优先级高于体素流，支持攻防瞬间无缝切换）
        if (shieldMorph > 0.005F) {
            float sm = shieldMorph * shieldMorph * (3.0F - 2.0F * shieldMorph);
            Vec3 eye = owner.getEyePosition(partialTick);
            Vec3 look = owner.getViewVector(partialTick);
            Vec3 forward = look.lengthSqr() < 1.0E-6 ? new Vec3(0.0, 0.0, 1.0) : look.normalize();
            Vec3 worldUp = Math.abs(forward.y) > 0.94 ? new Vec3(1.0, 0.0, 0.0) : new Vec3(0.0, 1.0, 0.0);
            Vec3 right = forward.cross(worldUp).normalize();
            Vec3 up = right.cross(forward).normalize();

            Vec3 shieldCenter = eye.add(forward.scale(1.52)).add(up.scale(-0.14));
            Vec3 local = JeanGreyTelekinesisMath.voxelShieldLocalOffset(k, voxelCount, worldTime);
            Vec3 shieldPos = shieldCenter
                    .add(right.scale(local.x))
                    .add(up.scale(local.y))
                    .add(forward.scale(local.z));

            float shieldYaw = -owner.getViewYRot(partialTick);
            float shieldPitch = owner.getViewXRot(partialTick);
            float shieldBrickScale = 0.092F;
            pos = pos.lerp(shieldPos, sm);
            scale = Mth.lerp(sm, scale, shieldBrickScale);
            rot = new float[] {
                Mth.lerp(sm, rot[0], shieldPitch),
                Mth.lerp(sm, rot[1], shieldYaw),
                Mth.lerp(sm, rot[2], 0.0F)
            };
        }

        return new SwarmVoxelPose(pos, scale, rot);
    }

    private static float[] projectileRotation(JeanGreyClient.ClientProjectile proj, double worldTime) {
        double speed = proj.isAssembled() ? Math.max(9.0, 18.0 - Math.cbrt(proj.blockStates.length) * 2.1) : 22.0;
        float spin = (float) ((worldTime * speed + proj.shardSlot * 90.0) % 360.0);
        return new float[] {spin, (spin * 1.3F) % 360.0F, (spin * 0.7F) % 360.0F};
    }

    private static Quaternionf rotationQuat(float[] rotDeg) {
        return new Quaternionf()
                .rotateY(rotDeg[1] * Mth.DEG_TO_RAD)
                .rotateX(rotDeg[0] * Mth.DEG_TO_RAD)
                .rotateZ(rotDeg[2] * Mth.DEG_TO_RAD);
    }

    private static Vec3 assembleFocalPoint(Player owner, float partialTick, int totalCount) {
        Vec3 eye = owner.getEyePosition(partialTick);
        Vec3 look = owner.getViewVector(partialTick);
        Vec3 dir = look.lengthSqr() < 1.0E-6 ? new Vec3(0.0, 0.0, 1.0) : look.normalize();
        Vec3 right = Vec3.directionFromRotation(0.0F, owner.getViewYRot(partialTick) + 90.0F);
        Vec3 up = right.cross(dir).normalize();
        double forwardOff = 1.15 + Math.cbrt(Math.max(1, totalCount)) * 0.14;
        return eye.add(right.scale(0.24)).add(up.scale(-0.08)).add(dir.scale(forwardOff));
    }

    private static Vec3 computeStoredShardPos(
            int orbitSlot,
            int batchLocalSlot,
            boolean inLatestBatch,
            Vec3 blockCenter,
            Vec3 handAnchor,
            double elapsed,
            double flightTicks,
            double worldTime,
            double orbitScale) {
        Vec3 hoverGoal = handAnchor.add(JeanGreyTelekinesisMath.storedShardHoverOffset(orbitSlot, worldTime, orbitScale));
        if (!inLatestBatch || elapsed >= flightTicks) {
            return hoverGoal;
        }
        int originSlot = Math.floorMod(batchLocalSlot, JeanGrey.SPLIT_SHARD_COUNT);
        Vec3 originOffset = JeanGreyTelekinesisMath.shardOriginOffset(originSlot);
        Vec3 startPos = blockCenter.add(originOffset);
        double progress = Mth.clamp(elapsed / Math.max(1.0, flightTicks), 0.0, 1.0);
        double smooth = progress * progress * (3.0 - 2.0 * progress);
        double burstEnvelope = Math.sin(progress * Math.PI) * (1.0 - progress * 0.45);
        Vec3 burstPush = originOffset.scale(1.35 * burstEnvelope);
        double arcLift = Math.sin(progress * Math.PI) * (0.32 + 0.08 * originSlot);
        return startPos.lerp(hoverGoal, smooth).add(burstPush).add(0.0, arcLift, 0.0);
    }

    private static void drawGlowingBoxOutline(
            Matrix4f pose,
            VertexConsumer buffer,
            Vec3 camPos,
            Vec3 center,
            Vec3 halfExtents,
            float[] rotDeg,
            float outerHalfWidth,
            float coreHalfWidth,
            float pulse) {
        Quaternionf quat = rotationQuat(rotDeg);
        float hx = (float) halfExtents.x;
        float hy = (float) halfExtents.y;
        float hz = (float) halfExtents.z;
        Vec3[] corners = new Vec3[8];
        for (int i = 0; i < 8; i++) {
            float lx = (i & 1) == 0 ? -hx : hx;
            float ly = (i & 2) == 0 ? -hy : hy;
            float lz = (i & 4) == 0 ? -hz : hz;
            Vector3f rotated = quat.transform(new Vector3f(lx, ly, lz));
            corners[i] = new Vec3(center.x + rotated.x, center.y + rotated.y, center.z + rotated.z);
        }
        int outerAlpha = (int) (175.0F * pulse);
        int coreAlpha = (int) (248.0F * pulse);
        double lift = Math.min(0.014, Math.max(hx, Math.max(hy, hz)) * 0.025);
        int[][] edges = {
            {0, 1}, {2, 3}, {4, 5}, {6, 7},
            {0, 2}, {1, 3}, {4, 6}, {5, 7},
            {0, 4}, {1, 5}, {2, 6}, {3, 7}
        };
        for (int[] edge : edges) {
            Vec3 a = corners[edge[0]];
            Vec3 b = corners[edge[1]];
            emitGlowBeam(pose, buffer, camPos, a, b, outerHalfWidth, 0, 232, 255, outerAlpha, lift);
            emitGlowBeam(pose, buffer, camPos, a, b, coreHalfWidth, 210, 255, 255, coreAlpha, lift);
        }
    }

    /**
     * 沿目标方块真实体素轮廓的每一条棱绘制双层朝向相机的青色发光边带。
     */
    private static void drawCyanBlockOutline(
            ClientLevel level,
            BlockPos pos,
            Vec3 camPos,
            Matrix4f pose,
            VertexConsumer buffer,
            float pulse) {
        BlockState state = level.getBlockState(pos);
        VoxelShape shape = state.getShape(level, pos);
        if (shape.isEmpty()) {
            shape = Shapes.block();
        }
        int outerAlpha = (int) (165.0F * pulse);
        int coreAlpha = (int) (245.0F * pulse);

        shape.forAllEdges((x1, y1, z1, x2, y2, z2) -> {
            Vec3 a = new Vec3(pos.getX() + x1, pos.getY() + y1, pos.getZ() + z1);
            Vec3 b = new Vec3(pos.getX() + x2, pos.getY() + y2, pos.getZ() + z2);
            emitGlowBeam(pose, buffer, camPos, a, b, 0.032F, 0, 232, 255, outerAlpha, 0.008);
            emitGlowBeam(pose, buffer, camPos, a, b, 0.012F, 210, 255, 255, coreAlpha, 0.008);
        });
    }

    /**
     * 为任意旋转与缩放的小方块（漂浮碎片或飞行弹幕）绘制 12 条棱的同款青色发光描边。
     */
    private static void drawGlowingCubeOutline(
            Matrix4f pose,
            VertexConsumer buffer,
            Vec3 camPos,
            Vec3 center,
            float scale,
            float[] rotDeg,
            float outerHalfWidth,
            float coreHalfWidth,
            float pulse) {
        // 按与 PoseStack 相同的 Y -> X -> Z 顺序构造旋转四元数，确保描边棱精确贴合碎片模型。
        Quaternionf quat = new Quaternionf()
                .rotateY(rotDeg[1] * Mth.DEG_TO_RAD)
                .rotateX(rotDeg[0] * Mth.DEG_TO_RAD)
                .rotateZ(rotDeg[2] * Mth.DEG_TO_RAD);
        float half = scale * 0.506F;
        Vec3[] corners = new Vec3[8];
        for (int i = 0; i < 8; i++) {
            float lx = (i & 1) == 0 ? -half : half;
            float ly = (i & 2) == 0 ? -half : half;
            float lz = (i & 4) == 0 ? -half : half;
            Vector3f rotated = quat.transform(new Vector3f(lx, ly, lz));
            corners[i] = new Vec3(center.x + rotated.x, center.y + rotated.y, center.z + rotated.z);
        }

        int outerAlpha = (int) (160.0F * pulse);
        int coreAlpha = (int) (240.0F * pulse);
        double lift = Math.min(0.006, scale * 0.025);
        int[][] edges = {
            {0, 1}, {2, 3}, {4, 5}, {6, 7},
            {0, 2}, {1, 3}, {4, 6}, {5, 7},
            {0, 4}, {1, 5}, {2, 6}, {3, 7}
        };
        for (int[] edge : edges) {
            Vec3 a = corners[edge[0]];
            Vec3 b = corners[edge[1]];
            emitGlowBeam(pose, buffer, camPos, a, b, outerHalfWidth, 0, 232, 255, outerAlpha, lift);
            emitGlowBeam(pose, buffer, camPos, a, b, coreHalfWidth, 210, 255, 255, coreAlpha, lift);
        }
    }

    /**
     * 沿两点连线生成面向相机的双面自发光广告牌四边形（向相机微抬防 Z-fighting，避免背面剔除）。
     */
    private static void emitGlowBeam(
            Matrix4f pose,
            VertexConsumer buffer,
            Vec3 camPos,
            Vec3 worldA,
            Vec3 worldB,
            float halfWidth,
            int r,
            int g,
            int b,
            int a,
            double liftDistance) {
        Vec3 edge = worldB.subtract(worldA);
        if (edge.lengthSqr() < 1.0E-8) {
            return;
        }
        Vec3 mid = worldA.add(worldB).scale(0.5);
        Vec3 toCam = camPos.subtract(mid);
        if (toCam.lengthSqr() < 1.0E-8) {
            return;
        }
        Vec3 camDir = toCam.normalize();
        Vec3 side = edge.cross(camDir);
        if (side.lengthSqr() < 1.0E-8) {
            return;
        }
        Vec3 offset = side.normalize().scale(halfWidth);
        Vec3 lift = camDir.scale(liftDistance);
        Vec3 pA = worldA.add(lift);
        Vec3 pB = worldB.add(lift);

        Vec3 v0 = pA.add(offset);
        Vec3 v1 = pA.subtract(offset);
        Vec3 v2 = pB.subtract(offset);
        Vec3 v3 = pB.add(offset);

        buffer.vertex(pose, (float) v0.x, (float) v0.y, (float) v0.z).color(r, g, b, a).endVertex();
        buffer.vertex(pose, (float) v3.x, (float) v3.y, (float) v3.z).color(r, g, b, a).endVertex();
        buffer.vertex(pose, (float) v2.x, (float) v2.y, (float) v2.z).color(r, g, b, a).endVertex();
        buffer.vertex(pose, (float) v1.x, (float) v1.y, (float) v1.z).color(r, g, b, a).endVertex();

        buffer.vertex(pose, (float) v0.x, (float) v0.y, (float) v0.z).color(r, g, b, a).endVertex();
        buffer.vertex(pose, (float) v1.x, (float) v1.y, (float) v1.z).color(r, g, b, a).endVertex();
        buffer.vertex(pose, (float) v2.x, (float) v2.y, (float) v2.z).color(r, g, b, a).endVertex();
        buffer.vertex(pose, (float) v3.x, (float) v3.y, (float) v3.z).color(r, g, b, a).endVertex();
    }
}
