package dev.xgeneration.quicksilver.client;

import dev.xgeneration.XGeneration;
import dev.xgeneration.quicksilver.Quicksilver;
import dev.xgeneration.quicksilver.QuicksilverNet;
import dev.xgeneration.quicksilver.QuicksilverStrike;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.AbstractClientPlayer;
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
 * Client Left-Click 4-dash combo controller for Quicksilver (no charge windup):
 * Hold Left-Click to chain up to 4 dashes/strikes, followed by a recovery cooldown.
 * Right-Click and block mining remain 100% vanilla.
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class QuicksilverStrikeClient {
    private static final float RING_RADIUS = 96f;
    private static final double LOCK_RANGE = QuicksilverStrike.LOCK_RANGE;

    private static float proj00 = 1f, proj11 = 1f;
    private static LivingEntity lockedTarget;
    private static int lockedId = -1, localTicksLeft, recoveryTicksLeft, reqCd;
    private static int comboRemaining = QuicksilverStrike.MAX_COMBO_DASHES;
    private static Vec3 localVel = Vec3.ZERO;
    private static boolean localTargetDash, airDashUsed, lastPunchLeft;
    private static long lastPunchTick = Long.MIN_VALUE;

    private QuicksilverStrikeClient() {}

    public static void receiveSync(byte kind, float vx, float vy, float vz, byte ticks) {
        switch (kind) {
            case 0, 3 -> {
                localVel = new Vec3(vx, vy, vz);
                localTicksLeft = Math.max(1, ticks);
                localTargetDash = (kind == 3);
            }
            case 1 -> airDashUsed = ticks != 0;
            case 2 -> {
                var lvl = Minecraft.getInstance().level;
                if (lvl != null) { lastPunchTick = lvl.getGameTime(); lastPunchLeft = !lastPunchLeft; }
                localTicksLeft = 0;
                localTargetDash = false;
            }
            case 4 -> {
                recoveryTicksLeft = Math.max(0, ticks);
                comboRemaining = Math.round(vz);
            }
            default -> {}
        }
    }

    private static boolean isLocal(AbstractClientPlayer p) { return p != null && p == Minecraft.getInstance().player; }
    public static boolean isDashing(AbstractClientPlayer p) { return isLocal(p) && localTicksLeft > 0; }
    public static boolean isRecovering(AbstractClientPlayer p) { return isLocal(p) && recoveryTicksLeft > 0; }
    public static boolean isTargetDash(AbstractClientPlayer p) { return isDashing(p) && localTargetDash; }
    public static Vec3 dashVelocity(AbstractClientPlayer p) { return isDashing(p) ? localVel : Vec3.ZERO; }
    public static boolean lastPunchLeft(AbstractClientPlayer p) { return lastPunchLeft; }

    public static float punchAge(AbstractClientPlayer p, float partial) {
        var lvl = Minecraft.getInstance().level;
        if (!isLocal(p) || lvl == null || lastPunchTick == Long.MIN_VALUE) return -1f;
        long dt = lvl.getGameTime() - lastPunchTick;
        return (dt < 0 || dt > 8) ? -1f : dt + partial;
    }

    private static boolean canControl(Player p) {
        return p != null && p.isAlive() && !p.isSpectator() && p.getMainHandItem().isEmpty() && Quicksilver.powered(p)
                && QuicksilverClient.gear(p.getUUID(), Quicksilver.Gear.NORMAL).ordinal() >= Quicksilver.Gear.STRIDE.ordinal();
    }

    private static boolean miningBlock(Minecraft mc, LivingEntity target) {
        return target == null && mc.hitResult != null && mc.hitResult.getType() == HitResult.Type.BLOCK;
    }

    @SubscribeEvent
    public static void onLevelStage(RenderLevelStageEvent e) {
        if (e.getStage() == RenderLevelStageEvent.Stage.AFTER_ENTITIES && e.getProjectionMatrix() != null) {
            Matrix4f m = e.getProjectionMatrix();
            proj00 = m.m00();
            proj11 = m.m11();
        }
    }

    @SubscribeEvent
    public static void onAttackInput(InputEvent.InteractionKeyMappingTriggered e) {
        Minecraft mc = Minecraft.getInstance();
        if (!e.isAttack() || mc.screen != null || !canControl(mc.player) || mc.player.isShiftKeyDown()) return;
        LivingEntity target = findLockTarget(mc, 0f);
        if (miningBlock(mc, target)) return;
        e.setCanceled(true);
        e.setSwingHand(false);
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        var p = mc.player;
        if (p == null || mc.level == null) { reset(); return; }
        if (reqCd > 0) reqCd--;
        if (recoveryTicksLeft > 0 && --recoveryTicksLeft == 0) {
            comboRemaining = QuicksilverStrike.MAX_COMBO_DASHES;
        }
        if (!canControl(p) || p.isShiftKeyDown() || mc.screen != null || mc.isPaused()) return;
        if (!mc.options.keyAttack.isDown()) return;

        LivingEntity target = findLockTarget(mc, 0f);
        if (miningBlock(mc, target)) return;
        if (recoveryTicksLeft > 0 || localTicksLeft > 0 || reqCd > 0) return;
        if (!p.onGround() && airDashUsed && target == null) return;

        QuicksilverNet.sendStrike((byte) 0, target != null ? target.getId() : -1, p.getLookAngle());
        if (!p.onGround() && target == null) airDashUsed = true;
        reqCd = 4;
    }

    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent e) {
        Minecraft mc = Minecraft.getInstance();
        if (e.player != mc.player || mc.level == null || e.phase != TickEvent.Phase.START) return;
        if (localTicksLeft > 0) {
            mc.player.stopUsingItem();
            mc.player.setDeltaMovement(localVel);
            mc.player.fallDistance = 0f;
            if (--localTicksLeft == 0) mc.player.setDeltaMovement(mc.player.getDeltaMovement().scale(0.30));
        }
    }

    @SubscribeEvent
    public static void onHud(RenderGuiOverlayEvent.Post e) {
        if (e.getOverlay() != VanillaGuiOverlay.HOTBAR.type()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.options.hideGui || mc.screen != null || !canControl(mc.player)) return;
        GuiGraphics g = e.getGuiGraphics();

        LivingEntity target = findLockTarget(mc, e.getPartialTick());
        if (target != null) {
            float[] s = project(mc, target.getBoundingBox().getCenter());
            if (s != null) drawBracketBox(g, Math.round(s[0]), Math.round(s[1]));
        }
        // Show 4-dash pips whenever dashes were spent or during post-4-dash recovery cooldown.
        if (recoveryTicksLeft > 0 || comboRemaining < QuicksilverStrike.MAX_COMBO_DASHES) {
            int cx = e.getWindow().getGuiScaledWidth() / 2, cy = e.getWindow().getGuiScaledHeight() / 2 + 13;
            int lit = recoveryTicksLeft > 0 ? 0 : comboRemaining;
            int dimCol = recoveryTicksLeft > 0 ? 0x88AA5533 : 0x44223344;
            int x0 = cx - 17;
            for (int i = 0; i < 4; i++) {
                int x = x0 + i * 9;
                g.fill(x - 1, cy - 1, x + 8, cy + 4, 0x99000000);
                g.fill(x, cy, x + 7, cy + 3, i < lit ? 0xFFE8FAFF : dimCol);
            }
        }
    }

    private static void drawBracketBox(GuiGraphics g, int cx, int cy) {
        for (int sx : new int[]{-1, 1}) {
            for (int sy : new int[]{-1, 1}) {
                int x = cx + sx * 11, y = cy + sy * 11;
                g.fill(sx > 0 ? x - 5 : x, y - 1, sx > 0 ? x + 1 : x + 5, y + 1, 0xF5F2FAFF);
                g.fill(x - 1, sy > 0 ? y - 5 : y, x + 1, sy > 0 ? y + 1 : y + 5, 0xF5F2FAFF);
            }
        }
    }

    private static LivingEntity findLockTarget(Minecraft mc, float partial) {
        var p = mc.player;
        if (p == null || mc.level == null || mc.gameRenderer.getMainCamera() == null) return null;
        float cx = mc.getWindow().getGuiScaledWidth() * 0.5f, cy = mc.getWindow().getGuiScaledHeight() * 0.5f;
        Vec3 eye = p.getEyePosition(partial);
        LivingEntity best = null;
        double bestDist = Double.MAX_VALUE;
        for (LivingEntity e : mc.level.getEntitiesOfClass(LivingEntity.class,
                p.getBoundingBox().inflate(LOCK_RANGE), c -> validLockCandidate(p, c))) {
            Vec3 center = e.getBoundingBox().getCenter();
            double rangeSq = eye.distanceToSqr(center);
            if (rangeSq > LOCK_RANGE * LOCK_RANGE) continue;
            float[] s = project(mc, center);
            if (s == null) continue;
            double d = Math.hypot(s[0] - cx, s[1] - cy);
            double limit = e.getId() == lockedId ? RING_RADIUS * 1.25 : RING_RADIUS;
            if (rangeSq <= 20.25) limit = Math.max(limit, 145.0);
            if (d > limit) continue;
            if (e.getId() == lockedId) d *= 0.92;
            if (d < bestDist) { bestDist = d; best = e; }
        }
        if (best == null && lockedTarget != null && lockedTarget.getId() == lockedId
                && validLockCandidate(p, lockedTarget) && p.distanceTo(lockedTarget) <= LOCK_RANGE) {
            float[] s = project(mc, lockedTarget.getBoundingBox().getCenter());
            if (s != null && Math.hypot(s[0] - cx, s[1] - cy) <= RING_RADIUS * 1.25) return lockedTarget;
        }
        lockedTarget = best;
        lockedId = best != null ? best.getId() : -1;
        return best;
    }

    private static boolean validLockCandidate(Player p, LivingEntity e) {
        if (e == p || !e.isAlive() || e.isRemoved() || e.isSpectator() || !e.isPickable() || e.isInvulnerable()
                || e instanceof ArmorStand || e.isInvisible() || p.isAlliedTo(e) || e.isPassengerOfSameVehicle(p)) return false;
        if (e instanceof TamableAnimal t && p.getUUID().equals(t.getOwnerUUID())) return false;
        if (e instanceof Player q && (q.isCreative() || !p.canHarmPlayer(q))) return false;
        if (!p.hasLineOfSight(e)) return false;
        Vec3 from = p.getEyePosition();
        for (Vec3 to : new Vec3[]{e.getEyePosition(), e.getBoundingBox().getCenter()}) {
            if (p.level().clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p)).getType() == HitResult.Type.MISS) return true;
        }
        return false;
    }

    private static float[] project(Minecraft mc, Vec3 world) {
        Camera cam = mc.gameRenderer.getMainCamera();
        if (cam == null) return null;
        Vec3 r = world.subtract(cam.getPosition());
        var l = cam.getLookVector();
        var u = cam.getUpVector();
        var lf = cam.getLeftVector();
        double z = r.x * l.x() + r.y * l.y() + r.z * l.z();
        if (z <= 0.25) return null;
        double x = -r.x * lf.x() - r.y * lf.y() - r.z * lf.z();
        double y = r.x * u.x() + r.y * u.y() + r.z * u.z();
        return new float[]{
            (float) (proj00 * x / z * 0.5 + 0.5) * mc.getWindow().getGuiScaledWidth(),
            (float) (0.5 - proj11 * y / z * 0.5) * mc.getWindow().getGuiScaledHeight()
        };
    }

    private static void reset() {
        lockedTarget = null;
        lockedId = -1;
        localVel = Vec3.ZERO;
        localTicksLeft = recoveryTicksLeft = reqCd = 0;
        comboRemaining = QuicksilverStrike.MAX_COMBO_DASHES;
        localTargetDash = airDashUsed = lastPunchLeft = false;
        lastPunchTick = Long.MIN_VALUE;
    }
}
