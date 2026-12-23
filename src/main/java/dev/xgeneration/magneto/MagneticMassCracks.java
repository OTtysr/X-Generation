package dev.xgeneration.magneto;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.SheetedDecalTextureGenerator;
import dev.xgeneration.XGeneration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.PriorityQueue;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.resources.model.ModelBakery;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.model.data.ModelData;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Native bevel-aligned cracks on depleted metal and regenerating natural block models, independent of a pickaxe's damage overlay. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class MagneticMassCracks {
    private static final int RANGE=20, LIMIT=48;
    private static final double RANGE_SQ=RANGE*RANGE;
    private static final Comparator<Crack> NEAR=Comparator.comparingDouble(Crack::distance)
        .thenComparingLong(c -> c.pos().asLong());
    // Don't borrow Minecraft's own crumbling buffer or timed BreakProgress IDs.
    private static final MultiBufferSource.BufferSource OVERLAYS=MultiBufferSource.immediate(new BufferBuilder(1024));

    private record Crack(BlockPos pos,BlockState state,int stage,double distance) {}
    private MagneticMassCracks(){}

    public static int stageFor(float depletion) {
        if (!Float.isFinite(depletion) || depletion<=0) return -1;
        int count=ModelBakery.DESTROY_STAGE_COUNT;
        return Mth.clamp((int)(depletion*count),0,count-1);
    }

    /** Transient natural fractures avoid the two dense final "about to shatter" overlays. */
    public static int naturalStageFor(float depletion) {
        if (!Float.isFinite(depletion) || depletion<=0) return -1;
        int count=Math.max(1,ModelBakery.DESTROY_STAGE_COUNT-2);
        return Mth.clamp((int)(depletion*count),0,count-1);
    }

    @SubscribeEvent
    public static void draw(RenderLevelStageEvent event) {
        if (event.getStage()!=RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES || dev.xgeneration.client.ShaderCompat.shadowPass()) return;
        Minecraft mc=Minecraft.getInstance();
        var level=mc.level;
        if (level==null) return;
        Vec3 camera=event.getCamera().getPosition();
        var frustum=event.getFrustum();
        var chosen=new PriorityQueue<Crack>(LIMIT,NEAR.reversed());
        java.util.function.ObjIntConsumer<BlockPos> candidateCheck=(pos,stage) -> {
            double distance=Vec3.atCenterOf(pos).distanceToSqr(camera);
            if (stage<0 || distance>RANGE_SQ || (chosen.size()==LIMIT && distance>chosen.element().distance())
                || !level.hasChunkAt(pos)) return;
            if (frustum!=null && !frustum.isVisible(new AABB(pos).inflate(.02))) return;
            BlockState state=level.getBlockState(pos);
            if (state.isAir() || state.getRenderShape()!=RenderShape.MODEL) return;
            var candidate=new Crack(pos.immutable(),state,stage,distance);
            if (chosen.size()==LIMIT) {
                if (NEAR.compare(candidate,chosen.element())>=0) return;
                chosen.remove();
            }
            chosen.add(candidate);
        };
        BlockPos cameraBlock=BlockPos.containing(camera);
        MagneticMassSync.ClientMirror.forEachVisible(level,cameraBlock,RANGE,
            (pos,depletion)->candidateCheck.accept(pos,stageFor(depletion)));
        MagneticMassSync.ClientMirror.forEachNaturalVisible(level,cameraBlock,RANGE,
            (pos,depletion)->candidateCheck.accept(pos,naturalStageFor(depletion)));
        if (chosen.isEmpty()) return;
        // Contiguous destroy textures minimize flushes. Each type has vanilla view-offset depth
        // and multiply blend, so the actual block material is visible through the fissures.
        var cracks=new ArrayList<>(chosen);
        cracks.sort(Comparator.comparingInt(Crack::stage).thenComparing(NEAR));
        var pose=event.getPoseStack();
        var renderer=mc.getBlockRenderer();
        try {
            for (Crack crack : cracks) {
                var pos=crack.pos();
                var type=ModelBakery.DESTROY_TYPES.get(crack.stage());
                pose.pushPose();
                try {
                    pose.translate(pos.getX()-camera.x,pos.getY()-camera.y,pos.getZ()-camera.z);
                    var frame=pose.last();
                    var decal=new SheetedDecalTextureGenerator(OVERLAYS.getBuffer(type),frame.pose(),frame.normal(),1f);
                    ModelData model=level.getModelDataManager().getAt(pos);
                    renderer.renderBreakingTexture(crack.state(),pos,level,pose,decal,model==null?ModelData.EMPTY:model);
                } finally { pose.popPose(); }
            }
        } finally { OVERLAYS.endBatch(); }
    }
}
