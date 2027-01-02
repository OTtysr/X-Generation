package dev.xgeneration.forge.mixin;

import dev.xgeneration.feral.ImplantChamber;
import net.minecraft.client.Camera;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Camera.class)
abstract class ChamberCameraMixin {
    @Invoker("setPosition") protected abstract void xgeneration$setChamberCameraPosition(double x, double y, double z);
    @Invoker("setRotation") protected abstract void xgeneration$setChamberCameraRotation(float yRot, float xRot);


    @Inject(method="getFluidInCamera",at=@At("RETURN"),cancellable=true)
    private void xgeneration$chamberFog(CallbackInfoReturnable<FogType> result) {
        Camera camera=(Camera)(Object)this;
        var eye=camera.getPosition();
        if (camera.getEntity()!=null && result.getReturnValue()==FogType.NONE
                && ImplantChamber.waterDepth(camera.getEntity().level(),eye.x,eye.y,eye.z)>0) {
            result.setReturnValue(FogType.WATER);
        }
    }

    /**
     * 实验舱运行期间，第二人称与第三人称镜头跳过实验舱自身玻璃墙，直接从外部环绕/正前方观看实验过程。
     */
    @Inject(method="setup",at=@At("TAIL"))
    private void xgeneration$chamberExternalView(BlockGetter level, Entity entity, boolean detached,
                                                 boolean thirdPersonReverse, float partialTick, CallbackInfo ci) {
        if (!detached || !(entity instanceof Player player)) return;
        BlockPos base = ImplantChamber.activeChamberBase(player);
        if (base == null) return;
        Vec3 center = new Vec3(base.getX() + 0.5D, base.getY() + 1.50D, base.getZ() + 0.5D);
        Vector3f look = ((Camera)(Object)this).getLookVector();
        Vec3 backDir = new Vec3(-look.x(), -look.y(), -look.z());
        // 起点设在实验舱壳体外（0.95 格）跳过自身方块的视线裁剪，但仍尊重实验室外部真实墙体
        Vec3 rayStart = center.add(backDir.scale(0.95D));
        Vec3 desired = center.add(backDir.scale(3.40D));
        HitResult hit = player.level().clip(new ClipContext(rayStart, desired,
            ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, entity));
        Vec3 camPos = hit.getType() == HitResult.Type.MISS
            ? desired
            : hit.getLocation().subtract(backDir.scale(0.18D));
        // 若背后紧贴实心墙导致视角太近，自动切到实验舱玻璃门正前方外部观景位
        if (camPos.distanceToSqr(center) < 1.35D * 1.35D) {
            var state = player.level().getBlockState(base);
            Direction facing = state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)
                ? state.getValue(BlockStateProperties.HORIZONTAL_FACING) : Direction.NORTH;
            Vec3 frontDir = new Vec3(facing.getStepX(), 0.08D, facing.getStepZ()).normalize();
            Vec3 fStart = center.add(frontDir.scale(0.95D));
            Vec3 fEnd = center.add(frontDir.scale(3.10D));
            HitResult fHit = player.level().clip(new ClipContext(fStart, fEnd,
                ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, entity));
            camPos = fHit.getType() == HitResult.Type.MISS
                ? fEnd
                : fHit.getLocation().subtract(frontDir.scale(0.18D));
            this.xgeneration$setChamberCameraRotation(facing.getOpposite().toYRot(), 6.0F);
        }
        this.xgeneration$setChamberCameraPosition(camPos.x, camPos.y, camPos.z);
    }
}
