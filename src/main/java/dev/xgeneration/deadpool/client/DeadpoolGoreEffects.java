package dev.xgeneration.deadpool.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.xgeneration.XGeneration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

/**
 * 死侍客户端重度体素碎肉与断肢残块特效管理器：
 * 受击与断肢瞬间飞出带重力、旋转与落地弹跳的 3D 体素碎肉块与带白骨切口的断肢残段，
 * 落地时溅起血粒并自动定时消散；纯客户端视觉层，不绘制地面平面血泊、不修改世界方块。
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class DeadpoolGoreEffects {
    private static final int MAX_GIBS = 40;
    private static final List<VoxelGib> GIBS = new ArrayList<>();

    private DeadpoolGoreEffects() {}

    private static final class VoxelGib {
        double x, y, z, px, py, pz;
        double vx, vy, vz;
        float rx, ry, rz, vrx, vry, vrz;
        final float sx, sy, sz; // 像素尺寸（1/16 格单位）
        final boolean severedLimb;
        final float r, g, b;
        int age;
        final int maxAge;
        boolean landed;

        VoxelGib(double x, double y, double z, double vx, double vy, double vz,
                 float sx, float sy, float sz, boolean severedLimb, float r, float g, float b, int maxAge) {
            this.x = this.px = x;
            this.y = this.py = y;
            this.z = this.pz = z;
            this.vx = vx;
            this.vy = vy;
            this.vz = vz;
            this.sx = sx;
            this.sy = sy;
            this.sz = sz;
            this.severedLimb = severedLimb;
            this.r = r;
            this.g = g;
            this.b = b;
            this.maxAge = maxAge;
            ThreadLocalRandom rng = ThreadLocalRandom.current();
            this.vrx = (rng.nextFloat() - 0.5F) * 28.0F;
            this.vry = (rng.nextFloat() - 0.5F) * 28.0F;
            this.vrz = (rng.nextFloat() - 0.5F) * 28.0F;
        }
    }

    /** 受击或挖空血肉时喷出多块带重力与弹跳的 3D 体素碎肉块。 */
    public static void spawnFleshGibs(double x, double y, double z, int count, float power) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        for (int i = 0; i < count; i++) {
            if (GIBS.size() >= MAX_GIBS) GIBS.remove(0);
            double ang = rng.nextDouble() * Math.PI * 2.0D;
            double spd = (0.08D + rng.nextDouble() * 0.16D) * power;
            double vy = (0.10D + rng.nextDouble() * 0.20D) * power;
            float size = 0.055F + rng.nextFloat() * 0.065F;
            boolean bright = rng.nextFloat() < 0.45F;
            float r = bright ? (0.68F + rng.nextFloat() * 0.18F) : (0.36F + rng.nextFloat() * 0.18F);
            float g = 0.025F + rng.nextFloat() * 0.045F;
            float b = 0.035F + rng.nextFloat() * 0.055F;
            GIBS.add(new VoxelGib(x, y, z, Math.cos(ang) * spd, vy, Math.sin(ang) * spd,
                size, size * (0.65F + rng.nextFloat() * 0.6F), size, false, r, g, b, 170 + rng.nextInt(70)));
        }
    }

    /** 四肢真实断离瞬间飞出一截带白骨端面与血肉的 3D 断肢残块，落地翻滚并溅出血泊。 */
    public static void spawnSeveredLimbChunk(double x, double y, double z) {
        if (GIBS.size() >= MAX_GIBS) GIBS.remove(0);
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        double ang = rng.nextDouble() * Math.PI * 2.0D;
        double spd = 0.15D + rng.nextDouble() * 0.12D;
        GIBS.add(new VoxelGib(x, y, z, Math.cos(ang) * spd, 0.22D + rng.nextDouble() * 0.12D, Math.sin(ang) * spd,
            0.22F, 0.36F, 0.22F, true, 0.54F, 0.05F, 0.07F, 240));
        spawnFleshGibs(x, y, z, 10, 1.35F);
    }

    public static void clear() {
        GIBS.clear();
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut ignored) {
        clear();
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Level level = Minecraft.getInstance().level;
        if (level == null) {
            clear();
            return;
        }
        Iterator<VoxelGib> git = GIBS.iterator();
        while (git.hasNext()) {
            VoxelGib g = git.next();
            g.px = g.x;
            g.py = g.y;
            g.pz = g.z;
            g.age++;
            if (g.age >= g.maxAge) {
                git.remove();
                continue;
            }
            if (!g.landed) {
                g.vy -= 0.038D;
                g.x += g.vx;
                g.y += g.vy;
                g.z += g.vz;
                g.rx += g.vrx;
                g.ry += g.vry;
                g.rz += g.vrz;
                double floor = findGroundY(level, g.x, g.y + 0.35D, g.z);
                if (!Double.isNaN(floor) && g.y <= floor + g.sy * 0.5D) {
                    g.y = floor + g.sy * 0.5D;
                    if (Math.abs(g.vy) > 0.09D) {
                        g.vy = -g.vy * 0.32D;
                        g.vx *= 0.52D;
                        g.vz *= 0.52D;
                        g.vrx *= 0.5F;
                        g.vry *= 0.5F;
                        g.vrz *= 0.5F;
                    } else {
                        g.vx = g.vy = g.vz = 0.0D;
                        g.vrx = g.vry = g.vrz = 0.0F;
                        g.landed = true;
                    }
                }
            }
        }
    }

    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        if (GIBS.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        Level level = mc.level;
        if (level == null) return;

        Vec3 cam = event.getCamera().getPosition();
        float partial = event.getPartialTick();
        PoseStack pose = event.getPoseStack();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();

        VertexConsumer gibOut = buffers.getBuffer(RenderType.entityCutoutNoCull(DeadpoolVoxelBody.WHITE_TEXTURE));
        for (VoxelGib g : GIBS) {
            double gx = Mth.lerp(partial, g.px, g.x);
            double gy = Mth.lerp(partial, g.py, g.y);
            double gz = Mth.lerp(partial, g.pz, g.z);
            int light = LevelRenderer.getLightColor(level, BlockPos.containing(gx, gy + 0.05D, gz));
            pose.pushPose();
            pose.translate(gx - cam.x, gy - cam.y, gz - cam.z);
            pose.mulPose(Axis.YP.rotationDegrees(g.ry + g.vry * partial));
            pose.mulPose(Axis.XP.rotationDegrees(g.rx + g.vrx * partial));
            pose.mulPose(Axis.ZP.rotationDegrees(g.rz + g.vrz * partial));
            Matrix4f mat = pose.last().pose();
            Matrix3f norm = pose.last().normal();
            if (g.severedLimb) {
                emitCube(mat, norm, gibOut, -g.sx * 0.5F, -g.sy * 0.5F, -g.sz * 0.5F,
                    g.sx * 0.5F, g.sy * 0.35F, g.sz * 0.5F, g.r, g.g, g.b, light);
                emitCube(mat, norm, gibOut, -g.sx * 0.52F, g.sy * 0.25F, -g.sz * 0.52F,
                    g.sx * 0.52F, g.sy * 0.42F, g.sz * 0.52F, 0.78F, 0.03F, 0.04F, light);
                emitCube(mat, norm, gibOut, -0.055F, g.sy * 0.35F, -0.055F,
                    0.055F, g.sy * 0.68F, 0.055F, 0.94F, 0.92F, 0.85F, light);
            } else {
                emitCube(mat, norm, gibOut, -g.sx * 0.5F, -g.sy * 0.5F, -g.sz * 0.5F,
                    g.sx * 0.5F, g.sy * 0.5F, g.sz * 0.5F, g.r, g.g, g.b, light);
            }
            pose.popPose();
        }
    }

    private static void emitCube(Matrix4f mat, Matrix3f norm, VertexConsumer out,
                                 float x0, float y0, float z0, float x1, float y1, float z1,
                                 float r, float g, float b, int light) {
        int ov = OverlayTexture.NO_OVERLAY;
        quad(mat, norm, out, x0, y0, z0, x1, y0, z0, x1, y1, z0, x0, y1, z0, 0, 0, -1, r * 0.90F, g * 0.90F, b * 0.90F, light, ov);
        quad(mat, norm, out, x1, y0, z1, x0, y0, z1, x0, y1, z1, x1, y1, z1, 0, 0, 1, r * 0.90F, g * 0.90F, b * 0.90F, light, ov);
        quad(mat, norm, out, x0, y0, z1, x0, y0, z0, x0, y1, z0, x0, y1, z1, -1, 0, 0, r * 0.78F, g * 0.78F, b * 0.78F, light, ov);
        quad(mat, norm, out, x1, y0, z0, x1, y0, z1, x1, y1, z1, x1, y1, z0, 1, 0, 0, r * 0.78F, g * 0.78F, b * 0.78F, light, ov);
        quad(mat, norm, out, x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0, 0, 1, 0, r, g, b, light, ov);
        quad(mat, norm, out, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, 0, -1, 0, r * 0.65F, g * 0.65F, b * 0.65F, light, ov);
    }

    private static void quad(Matrix4f mat, Matrix3f norm, VertexConsumer out,
                             float x0, float y0, float z0, float x1, float y1, float z1,
                             float x2, float y2, float z2, float x3, float y3, float z3,
                             float nx, float ny, float nz, float r, float g, float b, int light, int ov) {
        out.vertex(mat, x0, y0, z0).color(r, g, b, 1.0F).uv(0.25F, 0.25F).overlayCoords(ov).uv2(light).normal(norm, nx, ny, nz).endVertex();
        out.vertex(mat, x1, y1, z1).color(r, g, b, 1.0F).uv(0.75F, 0.25F).overlayCoords(ov).uv2(light).normal(norm, nx, ny, nz).endVertex();
        out.vertex(mat, x2, y2, z2).color(r, g, b, 1.0F).uv(0.75F, 0.75F).overlayCoords(ov).uv2(light).normal(norm, nx, ny, nz).endVertex();
        out.vertex(mat, x3, y3, z3).color(r, g, b, 1.0F).uv(0.25F, 0.75F).overlayCoords(ov).uv2(light).normal(norm, nx, ny, nz).endVertex();
    }

    private static double findGroundY(Level level, double x, double startY, double z) {
        int bx = Mth.floor(x);
        int bz = Mth.floor(z);
        int by = Mth.floor(startY);
        for (int dy = 0; dy < 5; dy++) {
            BlockPos pos = new BlockPos(bx, by - dy, bz);
            BlockState state = level.getBlockState(pos);
            if (!state.isAir() && state.isSolidRender(level, pos)) {
                return pos.getY() + 1.0D;
            }
        }
        return Double.NaN;
    }
}
