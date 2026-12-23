package dev.xgeneration.shadowcat.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import dev.xgeneration.XGeneration;
import dev.xgeneration.client.ShaderCompat;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.model.BakedModelWrapper;
import net.minecraftforge.client.model.data.ModelData;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Native cave visibility omits touching block faces, including the buried face of bedrock.
 *  Restore just those local bedrock faces in the ordinary depth-writing terrain layer. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class ShadowcatBedrockView {
    static final int RADIUS = 6;
    private static final Direction[] SIDES = Direction.values();
    private static final RenderType SOLID = RenderType.solid();
    private static final MultiBufferSource.BufferSource BUFFER =
            MultiBufferSource.immediate(new BufferBuilder(1 << 15));
    private static final RandomSource RANDOM = RandomSource.create();
    private static ClientLevel scannedLevel;
    private static BlockPos scannedEye;
    private static long scannedTick = Long.MIN_VALUE;
    private static List<Seam> sealed = List.of();

    private ShadowcatBedrockView() {}

    @SubscribeEvent
    public static void draw(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_SOLID_BLOCKS || ShaderCompat.shadowPass()) return;
        var camera = event.getCamera();
        var mc = Minecraft.getInstance();
        var level = mc.level;
        if (level == null || !ShadowcatView.caveView(camera)) {
            scannedLevel = null;
            scannedEye = null;
            scannedTick = Long.MIN_VALUE;
            sealed = List.of();
            return;
        }

        Vec3 eye = camera.getPosition();
        BlockPos anchor = BlockPos.containing(eye);
        long tick = level.getGameTime();
        if (level != scannedLevel || !anchor.equals(scannedEye) || tick < scannedTick || tick - scannedTick >= 3) {
            sealed = findSeams(level, anchor);
            scannedLevel = level;
            scannedEye = anchor;
            scannedTick = tick;
        }
        if (sealed.isEmpty()) return;

        var dispatcher = mc.getBlockRenderer();
        var modelRenderer = dispatcher.getModelRenderer();
        var pose = event.getPoseStack();
        var masks = new BakedModel[1 << SIDES.length];
        try {
            for (var seam : sealed) {
                var pos = seam.pos;
                if (event.getFrustum() != null && !event.getFrustum().isVisible(new AABB(pos))) continue;
                if (level.getChunkForCollisions(pos.getX() >> 4, pos.getZ() >> 4) == null) continue;
                var state = level.getBlockState(pos);
                if (!state.is(Blocks.BEDROCK)) continue;  // cached position may already have changed
                int mask = 0;
                for (Direction side : SIDES) {
                    int bit = 1 << side.ordinal();
                    if ((seam.mask & bit) != 0 && facesEye(pos, side, eye) && sealedFace(level, state, pos, side)) {
                        mask |= bit;
                    }
                }
                if (mask == 0) continue;

                var model = dispatcher.getBlockModel(state);
                if (masks[mask] == null) masks[mask] = new SealedFaces(model, mask);
                var data = model.getModelData(level, pos, state, ModelData.EMPTY);
                long seed = state.getSeed(pos);
                RANDOM.setSeed(seed);
                var layers = model.getRenderTypes(state, RANDOM, data);
                pose.pushPose();
                try {
                    pose.translate(pos.getX() - eye.x, pos.getY() - eye.y, pos.getZ() - eye.z);
                    for (var layer : layers) {
                        modelRenderer.tesselateBlock(level, masks[mask], state, pos, pose,
                                BUFFER.getBuffer(SOLID), false, RANDOM, seed, 0, data, layer);
                    }
                } finally {
                    pose.popPose();
                }
            }
        } finally {
            BUFFER.endBatch(SOLID);
        }
    }

    private static List<Seam> findSeams(ClientLevel level, BlockPos center) {
        List<Seam> out = new ArrayList<>();
        var cursor = new BlockPos.MutableBlockPos();
        for (int dx = -RADIUS; dx <= RADIUS; dx++) {
            int x = center.getX() + dx;
            for (int dz = -RADIUS; dz <= RADIUS; dz++) {
                int xzSq = dx * dx + dz * dz;
                if (xzSq > RADIUS * RADIUS) continue;
                int z = center.getZ() + dz;
                var chunk = level.getChunkForCollisions(x >> 4, z >> 4);
                if (chunk == null) continue;
                for (int dy = -RADIUS; dy <= RADIUS; dy++) {
                    int y = center.getY() + dy;
                    if (xzSq + dy * dy > RADIUS * RADIUS || level.isOutsideBuildHeight(y)) continue;
                    cursor.set(x, y, z);
                    var state = chunk.getBlockState(cursor);
                    if (!state.is(Blocks.BEDROCK)) continue;
                    int mask = 0;
                    for (Direction side : SIDES) {
                        if (sealedFace(level, state, cursor, side)) mask |= 1 << side.ordinal();
                    }
                    if (mask != 0) out.add(new Seam(cursor.immutable(), mask));
                }
            }
        }
        return out;
    }

    private static boolean sealedFace(ClientLevel level, BlockState bedrock, BlockPos pos, Direction side) {
        BlockPos neighbor = pos.relative(side);
        // Exposed faces are already in the native chunk mesh; internal seams in a
        // solid bedrock mass do not need to be drawn at all.
        return !level.getBlockState(neighbor).is(Blocks.BEDROCK)
                && !Block.shouldRenderFace(bedrock, level, pos, side, neighbor);
    }

    private static boolean facesEye(BlockPos pos, Direction side, Vec3 eye) {
        double normalDot = (eye.x - pos.getX() - 0.5) * side.getStepX()
                + (eye.y - pos.getY() - 0.5) * side.getStepY()
                + (eye.z - pos.getZ() - 0.5) * side.getStepZ();
        return normalDot > 0.5;
    }

    private record Seam(BlockPos pos, int mask) {}

    private static final class SealedFaces extends BakedModelWrapper<BakedModel> {
        private final int mask;

        private SealedFaces(BakedModel model, int mask) {
            super(model);
            this.mask = mask;
        }

        private boolean kept(Direction side) {
            // Unculled/general quads already render natively.
            return side != null && (mask & (1 << side.ordinal())) != 0;
        }

        @Override
        public List<BakedQuad> getQuads(BlockState state, Direction side, RandomSource random) {
            return kept(side) ? super.getQuads(state, side, random) : List.of();
        }

        @Override
        public List<BakedQuad> getQuads(BlockState state, Direction side, RandomSource random, ModelData data,
                                       RenderType layer) {
            return kept(side) ? super.getQuads(state, side, random, data, layer) : List.of();
        }
    }
}
