package dev.xgeneration.quicksilver.client;

import dev.xgeneration.XGeneration;
import dev.xgeneration.quicksilver.Quicksilver;
import dev.xgeneration.quicksilver.QuicksilverNet;
import dev.xgeneration.quicksilver.QuicksilverStrike;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;

/** Invisible-radius target lock and right-click strike / free dash controls for Quicksilver. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class QuicksilverStrikeClient {
    private static final float RING_RADIUS = 62f;
    private static final double LOCK_RANGE = QuicksilverStrike.LOCK_RANGE;

    private static float projection00 = 1f, projection11 = 1f;
    private static LivingEntity lockedTarget;
    private static int lockedEntityId = -1;
    private static Vec3 localVel = Vec3.ZERO;
    private static int localTicksLeft;
    private static boolean airDashUsed;
    private static boolean rightWasDown;
    private static int requestCooldown;

    private QuicksilverStrikeClient() {}

    public static void receiveSync(byte kind, float vx, float vy, float vz, byte ticks) {
        if (kind == 0) {
            localVel = new Vec3(vx, vy, vz);
            localTicksLeft = Math.max(1, ticks);
        } else if (kind == 1) {
            airDashUsed = ticks != 0;
        }
    }

    @SubscribeEvent
    public static void onLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        Matrix4f proj = event.getProjectionMatrix();
        if (proj != null) {
            projection00 = proj.m00();
            projection11 = proj.m11();
        }
    }

    @SubscribeEvent
    public static void onUseInput(InputEvent.InteractionKeyMappingTriggered event) {
        if (!event.isUseItem()) return;
        Minecraft mc = Minecraft.getInstance();
        var p = mc.player;
        if (p == null || mc.screen != null || !Quicksilver.powered(p)
                || QuicksilverClient.gear(p.getUUID(), Quicksilver.Gear.NORMAL).ordinal() < Quicksilver.Gear.STRIDE.ordinal()) return;
        // Shift + right-click stays available for normal block interaction (chests, doors, placing).
        if (p.isShiftKeyDown()) return;
        event.setCanceled(true);
        event.setSwingHand(false);
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        var p = mc.player;
        if (p == null || mc.level == null) {
            reset();
            return;
        }
        if (requestCooldown > 0) requestCooldown--;
        if (!Quicksilver.powered(p) || !p.isAlive() || p.isSpectator()
                || QuicksilverClient.gear(p.getUUID(), Quicksilver.Gear.NORMAL).ordinal() < Quicksilver.Gear.STRIDE.ordinal()) {
            rightWasDown = mc.options.keyUse.isDown();
            return;
        }
        boolean held = mc.options.keyUse.isDown();
        boolean active = held && mc.screen == null && !p.isShiftKeyDown() && !mc.isPaused();
        if (!active) {
            rightWasDown = held;
            return;
        }

        LivingEntity target = findLockTarget(mc, 0f);
        Vec3 look = p.getLookAngle();
        if (target != null) {
            if (requestCooldown <= 0) {
                QuicksilverNet.sendStrike((byte) 0, target.getId(), look);
                requestCooldown = 3;
            }
        } else if (!rightWasDown) {
            if (p.onGround() || !airDashUsed) {
                QuicksilverNet.sendStrike((byte) 1, -1, look);
                airDashUsed = true;
            }
        }
        rightWasDown = true;
    }

    /** Keep client velocity aligned with server-driven dash motion during the short dash window. */
    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (event.player != mc.player || mc.level == null || event.phase != TickEvent.Phase.START) return;
        if (localTicksLeft > 0) {
            mc.player.stopUsingItem();
            mc.player.setDeltaMovement(localVel);
            mc.player.fallDistance = 0f;
            localTicksLeft--;
            if (localTicksLeft == 0) {
                mc.player.setDeltaMovement(mc.player.getDeltaMovement().scale(0.35));
            }
        }
    }

    @SubscribeEvent
    public static void onHud(RenderGuiOverlayEvent.Post event) {
        if (event.getOverlay() != VanillaGuiOverlay.HOTBAR.type()) return;
        Minecraft mc = Minecraft.getInstance();
        var p = mc.player;
        if (p == null || mc.level == null || !p.isAlive() || p.isSpectator()
                || mc.options.hideGui || mc.screen != null || !Quicksilver.powered(p)
                || QuicksilverClient.gear(p.getUUID(), Quicksilver.Gear.NORMAL).ordinal() < Quicksilver.Gear.STRIDE.ordinal()) return;

        GuiGraphics g = event.getGuiGraphics();
        // Invisible lock radius (RING_RADIUS) — no on-screen circle. Only show a small marker on the locked enemy.
        LivingEntity target = findLockTarget(mc, event.getPartialTick());
        if (target != null) {
            float[] screen = project(mc, target.getBoundingBox().getCenter());
            if (screen != null) {
                int tx = Math.round(screen[0]), ty = Math.round(screen[1]);
                drawBracketBox(g, tx, ty, 11, 5, 0xF5F2FAFF);
            }
        }
    }

    private static void drawBracketBox(GuiGraphics g, int cx, int cy, int half, int arm, int color) {
        for (int sx : new int[]{-1, 1}) {
            for (int sy : new int[]{-1, 1}) {
                int cornerX = cx + sx * half, cornerY = cy + sy * half;
                g.fill(sx > 0 ? cornerX - arm : cornerX, cornerY - 1,
                        sx > 0 ? cornerX + 1 : cornerX + arm, cornerY + 1, color);
                g.fill(cornerX - 1, sy > 0 ? cornerY - arm : cornerY,
                        cornerX + 1, sy > 0 ? cornerY + 1 : cornerY + arm, color);
            }
        }
    }

    /** Lock the living enemy inside the center ring whose screen position is closest to crosshair. */
    private static LivingEntity findLockTarget(Minecraft mc, float partial) {
        var p = mc.player;
        if (p == null || mc.level == null) return null;
        Camera camera = mc.gameRenderer.getMainCamera();
        if (camera == null) return null;
        float guiW = mc.getWindow().getGuiScaledWidth();
        float guiH = mc.getWindow().getGuiScaledHeight();
        float cx = guiW * 0.5f, cy = guiH * 0.5f;
        Vec3 camPos = camera.getPosition();
        Vec3 eye = p.getEyePosition(partial);
        var box = p.getBoundingBox().inflate(LOCK_RANGE);

        LivingEntity best = null;
        double bestDist = Double.MAX_VALUE;
        for (LivingEntity e : mc.level.getEntitiesOfClass(LivingEntity.class, box,
                e -> validLockCandidate(p, e))) {
            Vec3 center = e.getBoundingBox().getCenter();
            double rangeSq = eye.distanceToSqr(center);
            if (rangeSq > LOCK_RANGE * LOCK_RANGE) continue;
            float[] screen = project(mc, center);
            if (screen == null) continue;
            double d = Math.hypot(screen[0] - cx, screen[1] - cy);
            double limit = e.getId() == lockedEntityId ? RING_RADIUS * 1.25 : RING_RADIUS;
            if (d > limit) continue;
            if (e.getId() == lockedEntityId) d *= 0.92; // small stickiness to avoid flickering between overlapping mobs
            if (d < bestDist) {
                bestDist = d;
                best = e;
            }
        }
        if (best == null && lockedTarget != null && lockedTarget.getId() == lockedEntityId) {
            // Keep previous target briefly while still within the relaxed radius.
            if (lockedTarget.isAlive() && p.distanceTo(lockedTarget) <= LOCK_RANGE) {
                float[] screen = project(mc, lockedTarget.getBoundingBox().getCenter());
                if (screen != null && Math.hypot(screen[0] - cx, screen[1] - cy) <= RING_RADIUS * 1.25) {
                    return lockedTarget;
                }
            }
        }
        lockedTarget = best;
        lockedEntityId = best != null ? best.getId() : -1;
        return best;
    }

    private static boolean canSeeClient(Player p, LivingEntity e) {
        Vec3 from = p.getEyePosition();
        Vec3[] points = {
                e.getEyePosition(),
                e.getBoundingBox().getCenter(),
                new Vec3(e.getX(), e.getY() + 0.35, e.getZ())
        };
        for (Vec3 to : points) {
            var hit = p.level().clip(new net.minecraft.world.level.ClipContext(from, to,
                    net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE, p));
            if (hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS || hit.getLocation().distanceToSqr(to) < 0.25) return true;
        }
        return false;
    }
    private static boolean validLockCandidate(Player p, LivingEntity e) {
        if (e == p || !e.isAlive() || e.isRemoved() || e.isSpectator() || !e.isPickable() || e.isInvulnerable()) return false;
        if (!canSeeClient(p, e)) return false;
        if (e instanceof ArmorStand || e.isInvisible() || p.isAlliedTo(e)) return false;
        if (e instanceof TamableAnimal t && t.getOwnerUUID() != null && t.getOwnerUUID().equals(p.getUUID())) return false;
        if (e instanceof Player q && (q.isCreative() || !p.canHarmPlayer(q))) return false;
        if (e.isVehicle() || e.isPassenger()) {
            // Still allow mobs on horses to be targeted; skip entities stacked on the local player.
            if (e.isPassengerOfSameVehicle(p)) return false;
        }
        return true;
    }

    /** Project a world-space point into GUI pixel coordinates using captured projection matrix. */
    private static float[] project(Minecraft mc, Vec3 world) {
        Camera camera = mc.gameRenderer.getMainCamera();
        if (camera == null) return null;
        Vec3 rel = world.subtract(camera.getPosition());
        org.joml.Vector3f look = camera.getLookVector();
        org.joml.Vector3f up = camera.getUpVector();
        org.joml.Vector3f left = camera.getLeftVector();
        double zCam = rel.x * look.x() + rel.y * look.y() + rel.z * look.z();
        if (zCam <= 0.25) return null;
        double xCam = -rel.x * left.x() - rel.y * left.y() - rel.z * left.z();
        double yCam = rel.x * up.x() + rel.y * up.y() + rel.z * up.z();
        float guiW = mc.getWindow().getGuiScaledWidth();
        float guiH = mc.getWindow().getGuiScaledHeight();
        float ndcX = (float) (projection00 * xCam / zCam);
        float ndcY = (float) (projection11 * yCam / zCam);
        return new float[] {(ndcX * 0.5f + 0.5f) * guiW, (0.5f - ndcY * 0.5f) * guiH};
    }

    private static void reset() {
        lockedTarget = null;
        lockedEntityId = -1;
        localVel = Vec3.ZERO;
        localTicksLeft = 0;
        airDashUsed = false;
        rightWasDown = false;
        requestCooldown = 0;
    }
}
