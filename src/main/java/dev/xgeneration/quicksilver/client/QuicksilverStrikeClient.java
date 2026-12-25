package dev.xgeneration.quicksilver.client;

import dev.xgeneration.XGeneration;
import dev.xgeneration.quicksilver.Quicksilver;
import dev.xgeneration.quicksilver.QuicksilverNet;
import dev.xgeneration.quicksilver.QuicksilverStrike;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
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

/**
 * Target lock (strict LOS, 14-block range), crouch-start multi-dash charging,
 * and airborne free-dash controls for Quicksilver.
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class QuicksilverStrikeClient {
    private static final float RING_RADIUS = 96f;
    private static final double LOCK_RANGE = QuicksilverStrike.LOCK_RANGE;

    private static float projection00 = 1f, projection11 = 1f;
    private static LivingEntity lockedTarget;
    private static int lockedEntityId = -1;
    private static Vec3 localVel = Vec3.ZERO;
    private static int localTicksLeft;
    private static boolean localTargetDash;
    private static boolean airDashUsed;
    private static boolean rightWasDown;
    private static boolean localCharging;
    private static int localChargeTicks;
    private static int comboChargesLeft;
    private static int comboWindowLeft;
    private static int requestCooldown;
    private static long lastPunchTick = Long.MIN_VALUE;
    private static boolean lastPunchLeft;

    private QuicksilverStrikeClient() {}

    public static void receiveSync(byte kind, float vx, float vy, float vz, byte ticks) {
        if (kind == 0 || kind == 3) {
            localVel = new Vec3(vx, vy, vz);
            localTicksLeft = Math.max(1, ticks);
            localTargetDash = (kind == 3);
            localCharging = false;
            localChargeTicks = 0;
        } else if (kind == 1) {
            airDashUsed = ticks != 0;
        } else if (kind == 2) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.level != null) {
                lastPunchTick = mc.level.getGameTime();
                lastPunchLeft = !lastPunchLeft;
            }
            localTicksLeft = 0;
            localTargetDash = false;
        } else if (kind == 4) {
            localCharging = vx > 0.5f;
            localChargeTicks = Math.round(vy);
            comboChargesLeft = Math.round(vz);
            comboWindowLeft = Math.max(0, ticks);
        }
    }

    public static boolean isDashing(AbstractClientPlayer p) {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && p == mc.player && localTicksLeft > 0;
    }

    public static boolean isCharging(AbstractClientPlayer p) {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && p == mc.player && localCharging;
    }

    public static boolean isTargetDash(AbstractClientPlayer p) {
        return isDashing(p) && localTargetDash;
    }

    public static Vec3 dashVelocity(AbstractClientPlayer p) {
        return isDashing(p) ? localVel : Vec3.ZERO;
    }

    public static float punchAge(AbstractClientPlayer p, float partial) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || p != mc.player || mc.level == null || lastPunchTick == Long.MIN_VALUE) return -1f;
        long elapsed = mc.level.getGameTime() - lastPunchTick;
        if (elapsed < 0 || elapsed > 8) return -1f;
        return elapsed + partial;
    }

    public static boolean lastPunchLeft(AbstractClientPlayer p) {
        return lastPunchLeft;
    }

    public static boolean nextPunchLeft(AbstractClientPlayer p) {
        return !lastPunchLeft;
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
        if (comboWindowLeft > 0 && !localCharging) {
            comboWindowLeft--;
            if (comboWindowLeft == 0) comboChargesLeft = 0;
        }
        if (localCharging) {
            localChargeTicks = Math.min(QuicksilverStrike.CHARGE_MAX_TICKS, localChargeTicks + 1);
        }

        if (!Quicksilver.powered(p) || !p.isAlive() || p.isSpectator()
                || QuicksilverClient.gear(p.getUUID(), Quicksilver.Gear.NORMAL).ordinal() < Quicksilver.Gear.STRIDE.ordinal()) {
            if (localCharging) {
                QuicksilverNet.sendStrike((byte) 4, -1, Vec3.ZERO);
                localCharging = false;
                localChargeTicks = 0;
            }
            rightWasDown = mc.options.keyUse.isDown();
            return;
        }

        boolean held = mc.options.keyUse.isDown();
        boolean active = held && mc.screen == null && !p.isShiftKeyDown() && !mc.isPaused();
        LivingEntity target = findLockTarget(mc, 0f);
        Vec3 look = p.getLookAngle();

        if (!active) {
            // Released right-click while crouch-start charging -> launch 1st dash with earned combo charges!
            if (localCharging) {
                QuicksilverNet.sendStrike((byte) 3, target != null ? target.getId() : -1, look);
                localCharging = false;
                localChargeTicks = 0;
                requestCooldown = 3;
            }
            rightWasDown = held;
            return;
        }

        // Right-click pressed/held:
        if (comboChargesLeft > 0 && comboWindowLeft > 0 && !localCharging) {
            // Holding OR tapping right-click during the combo window chains remaining charges automatically.
            // Keep chaining smoothly on locked targets even in brief hops; block air free-dash if airDashUsed.
            boolean airBlocked = !p.onGround() && airDashUsed && target == null;
            if (!airBlocked && localTicksLeft <= 0 && requestCooldown <= 0) {
                QuicksilverNet.sendStrike((byte) 0, target != null ? target.getId() : -1, look);
                if (!p.onGround() && target == null) airDashUsed = true;
                requestCooldown = 4;
            }
        } else if (!rightWasDown) {
            // Fresh press with no active combo charges:
            if (!p.onGround() && target == null) {
                // Airborne free dash (unchanged: instant, 1 per landing).
                if (!airDashUsed) {
                    QuicksilverNet.sendStrike((byte) 1, -1, look);
                    airDashUsed = true;
                }
            } else if (p.onGround() || !airDashUsed) {
                // First ground dash or target-lock strike: start crouch-start charge windup!
                QuicksilverNet.sendStrike((byte) 2, -1, look);
                localCharging = true;
                localChargeTicks = 0;
            }
        }
        rightWasDown = true;
    }

    /** Freeze WASD and Jump while planted in crouch-start charge. */
    @SubscribeEvent
    public static void onMovementInput(net.minecraftforge.client.event.MovementInputUpdateEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (event.getEntity() != mc.player || !localCharging) return;
        var input = event.getInput();
        input.forwardImpulse = 0f;
        input.leftImpulse = 0f;
        input.up = false;
        input.down = false;
        input.left = false;
        input.right = false;
        input.jumping = false;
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
                mc.player.setDeltaMovement(mc.player.getDeltaMovement().scale(0.30));
            }
        } else if (localCharging) {
            Vec3 dm = mc.player.getDeltaMovement();
            mc.player.setDeltaMovement(0.0, Math.min(0.0, dm.y), 0.0);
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
        // Target lock brackets (strict LOS, 14-block range).
        LivingEntity target = findLockTarget(mc, event.getPartialTick());
        if (target != null) {
            float[] screen = project(mc, target.getBoundingBox().getCenter());
            if (screen != null) {
                int tx = Math.round(screen[0]), ty = Math.round(screen[1]);
                drawBracketBox(g, tx, ty, 11, 5, 0xF5F2FAFF);
            }
        }

        // Minimal 4-pip charge / combo dash indicator right beneath crosshair.
        int cx = event.getWindow().getGuiScaledWidth() / 2;
        int cy = event.getWindow().getGuiScaledHeight() / 2 + 13;
        if (localCharging) {
            int filled = localChargeTicks < QuicksilverStrike.CHARGE_MIN_TICKS ? 0
                    : localChargeTicks < 14 ? 1
                    : localChargeTicks < 22 ? 2
                    : localChargeTicks < QuicksilverStrike.CHARGE_MAX_TICKS ? 3 : 4;
            drawChargePips(g, cx, cy, filled, 0xFF7CE8FF, true);
        } else if (comboChargesLeft > 0 && comboWindowLeft > 0) {
            drawChargePips(g, cx, cy, comboChargesLeft, 0xFFE8FAFF, false);
        }
    }

    private static void drawChargePips(GuiGraphics g, int cx, int cy, int lit, int litColor, boolean charging) {
        int pipW = 7, pipH = 3, gap = 2;
        int totalW = 4 * pipW + 3 * gap;
        int x0 = cx - totalW / 2;
        for (int i = 0; i < 4; i++) {
            int x = x0 + i * (pipW + gap);
            g.fill(x - 1, cy - 1, x + pipW + 1, cy + pipH + 1, 0x99000000);
            int col = i < lit ? litColor : (charging ? 0x55446677 : 0x44223344);
            g.fill(x, cy, x + pipW, cy + pipH, col);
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

    private static LivingEntity findLockTarget(Minecraft mc, float partial) {
        var p = mc.player;
        if (p == null || mc.level == null) return null;
        Camera camera = mc.gameRenderer.getMainCamera();
        if (camera == null) return null;
        float guiW = mc.getWindow().getGuiScaledWidth();
        float guiH = mc.getWindow().getGuiScaledHeight();
        float cx = guiW * 0.5f, cy = guiH * 0.5f;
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
            // Close-range enemies (<= 4.5 blocks) lock even more generously so running/chaining never drops lock.
            if (rangeSq <= 20.25) limit = Math.max(limit, 145.0);
            if (d > limit) continue;
            if (e.getId() == lockedEntityId) d *= 0.92;
            if (d < bestDist) {
                bestDist = d;
                best = e;
            }
        }
        if (best == null && lockedTarget != null && lockedTarget.getId() == lockedEntityId) {
            if (lockedTarget.isAlive() && validLockCandidate(p, lockedTarget) && p.distanceTo(lockedTarget) <= LOCK_RANGE) {
                float[] screen = project(mc, lockedTarget.getBoundingBox().getCenter());
                if (screen != null && Math.hypot(screen[0] - cx, screen[1] - cy) <= RING_RADIUS * 1.20) {
                    return lockedTarget;
                }
            }
        }
        lockedTarget = best;
        lockedEntityId = best != null ? best.getId() : -1;
        return best;
    }

    /** Strict collider line-of-sight: never locks targets behind solid walls. */
    private static boolean canSeeClient(Player p, LivingEntity e) {
        if (!p.hasLineOfSight(e)) return false;
        Vec3 from = p.getEyePosition();
        Vec3[] points = {e.getEyePosition(), e.getBoundingBox().getCenter()};
        for (Vec3 to : points) {
            var hit = p.level().clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
            if (hit.getType() == HitResult.Type.MISS) return true;
        }
        return false;
    }

    private static boolean validLockCandidate(Player p, LivingEntity e) {
        if (e == p || !e.isAlive() || e.isRemoved() || e.isSpectator() || !e.isPickable() || e.isInvulnerable()) return false;
        if (e instanceof ArmorStand || e.isInvisible() || p.isAlliedTo(e)) return false;
        if (e instanceof TamableAnimal t && t.getOwnerUUID() != null && t.getOwnerUUID().equals(p.getUUID())) return false;
        if (e instanceof Player q && (q.isCreative() || !p.canHarmPlayer(q))) return false;
        if (e.isPassengerOfSameVehicle(p)) return false;
        return canSeeClient(p, e);
    }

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
        localTargetDash = false;
        airDashUsed = false;
        rightWasDown = false;
        localCharging = false;
        localChargeTicks = 0;
        comboChargesLeft = 0;
        comboWindowLeft = 0;
        requestCooldown = 0;
        lastPunchTick = Long.MIN_VALUE;
        lastPunchLeft = false;
    }
}
