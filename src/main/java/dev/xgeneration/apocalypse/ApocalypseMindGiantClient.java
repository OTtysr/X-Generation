package dev.xgeneration.apocalypse;

import net.minecraft.client.renderer.MultiBufferSource;

import com.mojang.blaze3d.vertex.BufferBuilder;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.HashMap;
import java.util.Map;

/** Client-only illusion. The proxy is never spawned or assigned to Minecraft's camera entity.
 * Vanilla starts each frame with its usual camera setup; no settings or player rotations are overwritten. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class ApocalypseMindGiantClient {
    private static final MultiBufferSource.BufferSource WORLD_BUFFERS = MultiBufferSource.immediate(new BufferBuilder(32768));
    private record Seen(ApocalypseMindGiant.Frame frame, long until) {}
    private static final Map<Integer, Seen> FRAMES = new HashMap<>();
    private static ArmorStand proxy;
    private ApocalypseMindGiantClient() {}

    static void receive(ApocalypseMindGiant.Frame f) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || !mc.level.dimension().location().equals(f.world())) return;
        if (f.stage() == ApocalypseMindGiant.OFF) {
            Seen seen = FRAMES.get(f.owner());
            if (seen != null && seen.frame.uuid().equals(f.uuid())) FRAMES.remove(f.owner());
            if (mc.player != null && f.owner() == mc.player.getId()) proxy = null;
        } else FRAMES.put(f.owner(), new Seen(f,mc.level.getGameTime()+45));
    }

    static boolean active(int entityId) {
        var seen = FRAMES.get(entityId);
        if (seen == null) return false;
        var level = Minecraft.getInstance().level;
        if (level == null || !level.dimension().location().equals(seen.frame.world()) || level.getGameTime() > seen.until)
            return false;
        var e = level.getEntity(entityId);
        return e != null && e.isAlive() && seen.frame.uuid().equals(e.getUUID());
    }

    private static boolean local(Minecraft mc) {
        return mc.player != null && mc.getCameraEntity() == mc.player && !mc.player.isSpectator()
                && !mc.player.isSleeping() && active(mc.player.getId()) && Apocalypse.worn(mc.player);
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) { FRAMES.clear(); proxy = null; return; }
        FRAMES.values().removeIf(seen -> !mc.level.dimension().location().equals(seen.frame.world())
                || mc.level.getGameTime() > seen.until);
        if (!local(mc)) proxy = null;
    }

    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e) {
        FRAMES.clear(); proxy = null;
    }

    @SubscribeEvent public static void camera(ViewportEvent.ComputeCameraAngles event) {
        var mc = Minecraft.getInstance();
        if (!local(mc) || mc.options.getCameraType() == net.minecraft.client.CameraType.THIRD_PERSON_FRONT) return;
        var p = mc.player;
        Vec3 view = ApocalypseMindGiant.view(p);
        if (proxy == null || proxy.level() != mc.level) proxy = new ArmorStand(mc.level, view.x, view.y, view.z);
        float pitch = ApocalypseMindGiant.pitch(p.getXRot()), yaw = p.getYRot();
        proxy.moveTo(view.x, view.y - proxy.getEyeHeight(), view.z, yaw, pitch);
        proxy.setYHeadRot(yaw);
        proxy.yHeadRotO = yaw;
        // ComputeCameraAngles is fired after vanilla setup by GameRenderer, not recursively by Camera.setup.
        event.getCamera().setup(mc.level, proxy, false, false, 1f);
        event.setYaw(yaw);
        event.setPitch(pitch);
        event.setRoll(0);
    }

    @SubscribeEvent public static void hand(RenderHandEvent e) {
        if (local(Minecraft.getInstance())) e.setCanceled(true);
    }

    @SubscribeEvent public static void world(RenderLevelStageEvent e) {
        if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES || FRAMES.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        PoseStack poses = e.getPoseStack();
        Vec3 eye = e.getCamera().getPosition();
        var buffers = WORLD_BUFFERS;
        double time = mc.level.getGameTime() + e.getPartialTick();
        for (var seen : FRAMES.values()) {
            var f = seen.frame;
            if (f.tiles().isEmpty() || !active(f.owner())) continue;
            Vec3 point = f.position(time);
            if (eye.distanceToSqr(point) > 96 * 96) continue;
            poses.pushPose();
            poses.translate(point.x - eye.x,point.y - eye.y,point.z - eye.z);
            poses.mulPose(Axis.ZP.rotation(f.angle(time)));
            int light = LevelRenderer.getLightColor(mc.level,BlockPos.containing(point));
            for (var tile : f.tiles()) {
                var block = Block.stateById(tile.state());
                poses.pushPose();
                poses.translate(tile.x() - .5, tile.y() - 1, tile.z() - .5);
                mc.getBlockRenderer().renderSingleBlock(block, poses, buffers, light, OverlayTexture.NO_OVERLAY);
                poses.popPose();
            }
            poses.popPose();
        }
        if (local(mc) && mc.options.getCameraType() != net.minecraft.client.CameraType.THIRD_PERSON_FRONT) {
            var f = FRAMES.get(mc.player.getId()).frame;
            boolean flip = f.stage() == ApocalypseMindGiant.LIFT && mc.player.isShiftKeyDown();
            BlockPos target = flip ? BlockPos.containing(f.origin()).below() : ApocalypseMindGiant.aim(mc.player);
            if (target != null && (f.stage() == ApocalypseMindGiant.AIM || f.stage() == ApocalypseMindGiant.LIFT)) {
                poses.pushPose();
                poses.translate(target.getX() - eye.x, target.getY()+1.03 - eye.y, target.getZ() - eye.z);
                LevelRenderer.renderLineBox(poses, buffers.getBuffer(RenderType.lines()), -3,0,-3,4,.1,4,
                        flip ? 1f : .3f, flip ? .54f : .84f, flip ? .12f : 1f, 1f);
                poses.popPose();
            }
        }
        buffers.endBatch();
    }
}
