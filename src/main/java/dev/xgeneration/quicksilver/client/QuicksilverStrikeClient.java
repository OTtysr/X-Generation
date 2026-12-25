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
import net.minecraftforge.client.event.MovementInputUpdateEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.PalladiumConfig;
import net.threetag.palladium.client.screen.AbilityBarRenderer;
import org.joml.Matrix4f;

/**
 * Client controller for Quicksilver:
 * - Left-Click (entity-only): hold to chain up to 6 target dashes/strikes + 16t recovery.
 * - Sneak+Space (on ground): capped crouch-start charge -> explosive burst sprint in release direction
 *   with decaying speed and decaying turn resistance.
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
    private static boolean lastPunchLeft;
    private static long lastPunchTick = Long.MIN_VALUE;

    // Crouch-start charge & burst sprint state
    private static boolean charging;
    private static int chargeTicks, postLaunchJumpSuppress;
    private static Vec3 burstDir = Vec3.ZERO;
    private static double burstPeakSpeed;
    private static int burstTotalTicks, burstTicksLeft;

    private QuicksilverStrikeClient() {}

    public static void receiveSync(byte kind, float vx, float vy, float vz, byte ticks) {
        switch (kind) {
            case 3 -> {
                localVel = new Vec3(vx, vy, vz);
                localTicksLeft = Math.max(1, ticks);
            }
            case 2 -> {
                var lvl = Minecraft.getInstance().level;
                if (lvl != null) { lastPunchTick = lvl.getGameTime(); lastPunchLeft = !lastPunchLeft; }
                localTicksLeft = 0;
            }
            case 4 -> {
                recoveryTicksLeft = Math.max(0, ticks);
                comboRemaining = Math.round(vz);
            }
            case 5 -> {
                Vec3 v = new Vec3(vx, 0.0, vz);
                double spd = v.length();
                if (ticks > 0 && spd > 1e-4) {
                    burstDir = v.scale(1.0 / spd);
                    burstPeakSpeed = spd;
                    burstTotalTicks = burstTicksLeft = ticks;
                } else {
                    burstTicksLeft = 0;
                }
            }
            default -> {}
        }
    }

    private static boolean isLocal(AbstractClientPlayer p) { return p != null && p == Minecraft.getInstance().player; }
    public static boolean isDashing(AbstractClientPlayer p) { return isLocal(p) && localTicksLeft > 0; }
    public static boolean isTargetDash(AbstractClientPlayer p) { return isDashing(p); }
    public static boolean isCharging(AbstractClientPlayer p) { return isLocal(p) && charging; }
    public static float chargeRatio(AbstractClientPlayer p) {
        return isCharging(p) ? Mth.clamp((float) chargeTicks / QuicksilverStrike.MAX_CHARGE_TICKS, 0f, 1f) : 0f;
    }
    public static boolean isBursting(AbstractClientPlayer p) { return isLocal(p) && burstTicksLeft > 0; }
    public static float burstDecay(AbstractClientPlayer p) {
        return isBursting(p) && burstTotalTicks > 0 ? (float) burstTicksLeft / burstTotalTicks : 0f;
    }
    public static boolean lastPunchLeft(AbstractClientPlayer p) { return lastPunchLeft; }

    public static float punchAge(AbstractClientPlayer p, float partial) {
        var lvl = Minecraft.getInstance().level;
        if (!isLocal(p) || lvl == null || lastPunchTick == Long.MIN_VALUE) return -1f;
        long dt = lvl.getGameTime() - lastPunchTick;
        return (dt < 0 || dt > 8) ? -1f : dt + partial;
    }

    private static boolean canPower(Player p) {
        return p != null && p.isAlive() && !p.isSpectator() && !p.isPassenger() && Quicksilver.speedforceActive(p);
    }

    private static boolean canStrike(Player p) {
        return canPower(p) && p.getMainHandItem().isEmpty();
    }

    private static boolean canChargeStart(Player p) {
        return canPower(p) && p.onGround() && !p.isInWater() && !p.getAbilities().flying && !p.isSwimming();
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
        if (!e.isAttack() || mc.screen != null || !canStrike(mc.player) || mc.player.isShiftKeyDown() || charging) return;
        // Entity-only: if no locked target, leave Left-Click 100% vanilla (mining / swinging)
        if (findLockTarget(mc, 0f) == null) return;
        e.setCanceled(true);
        e.setSwingHand(false);
    }

    /** Suppress jump & horizontal walking when holding Sneak+Space to enter/hold crouch-start stance. */
    @SubscribeEvent
    public static void onMovementInput(MovementInputUpdateEvent e) {
        Minecraft mc = Minecraft.getInstance();
        var p = mc.player;
        if (p == null || e.getEntity() != p || mc.screen != null) return;
        var in = e.getInput();
        if (postLaunchJumpSuppress > 0) {
            in.jumping = false;
        }
        boolean wantCharge = canChargeStart(p) && in.shiftKeyDown && in.jumping && localTicksLeft == 0;
        if (wantCharge || (charging && mc.options.keyShift.isDown() && mc.options.keyJump.isDown())) {
            in.jumping = false;
            in.shiftKeyDown = false; // prevent vanilla crouch hip/leg offset from fighting quicksilver_charge
            in.forwardImpulse = 0f;
            in.leftImpulse = 0f;
            in.up = in.down = in.left = in.right = false;
        }
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        var p = mc.player;
        if (p == null || mc.level == null) { reset(); return; }
        if (reqCd > 0) reqCd--;
        if (postLaunchJumpSuppress > 0) postLaunchJumpSuppress--;
        if (recoveryTicksLeft > 0 && --recoveryTicksLeft == 0) {
            comboRemaining = QuicksilverStrike.MAX_COMBO_DASHES;
        }

        // Sneak + Space crouch-start state machine
        boolean holdingCombo = mc.screen == null && !mc.isPaused()
                && mc.options.keyShift.isDown() && mc.options.keyJump.isDown();
        if (holdingCombo && canChargeStart(p) && localTicksLeft == 0) {
            if (!charging) {
                charging = true;
                chargeTicks = 0;
                burstTicksLeft = 0;
                QuicksilverNet.sendStrike((byte) 1, -1, p.getLookAngle());
            }
            if (chargeTicks < QuicksilverStrike.MAX_CHARGE_TICKS) chargeTicks++;
        } else if (charging) {
            boolean launch = chargeTicks >= QuicksilverStrike.MIN_CHARGE_TICKS && canPower(p) && !p.isInWater() && !p.getAbilities().flying;
            QuicksilverNet.sendStrike((byte) (launch ? 2 : 3), -1, p.getLookAngle());
            charging = false;
            chargeTicks = 0;
            postLaunchJumpSuppress = 6; // prevent accidental skyward jump when releasing Shift before Space
        }

        // Left-Click entity-only 6-dash combo
        if (charging || !canStrike(p) || p.isShiftKeyDown() || mc.screen != null || mc.isPaused()) return;
        if (!mc.options.keyAttack.isDown()) return;
        if (recoveryTicksLeft > 0 || localTicksLeft > 0 || reqCd > 0) return;

        LivingEntity target = findLockTarget(mc, 0f);
        if (target == null) return;
        QuicksilverNet.sendStrike((byte) 0, target.getId(), p.getLookAngle());
        reqCd = 4;
    }

    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent e) {
        Minecraft mc = Minecraft.getInstance();
        var p = mc.player;
        if (p == null || e.player != p || mc.level == null || e.phase != TickEvent.Phase.START) return;

        if (charging) {
            Vec3 v = p.getDeltaMovement();
            p.setDeltaMovement(0.0, Math.min(0.0, v.y), 0.0);
            return;
        }
        if (localTicksLeft > 0) {
            p.stopUsingItem();
            p.setDeltaMovement(localVel);
            p.fallDistance = 0f;
            if (--localTicksLeft == 0) p.setDeltaMovement(p.getDeltaMovement().scale(0.30));
            return;
        }
        if (burstTicksLeft > 0) {
            if (!canPower(p) || p.horizontalCollision || p.isInWater() || p.isShiftKeyDown()) {
                burstTicksLeft = 0;
                return;
            }
            double decay = (double) burstTicksLeft / Math.max(1, burstTotalTicks);
            Vec3 want = p.getLookAngle().multiply(1.0, 0.0, 1.0);
            if (want.lengthSqr() > 1e-6) burstDir = QuicksilverStrike.stepBurstDir(burstDir, want.normalize(), decay);
            double spd = QuicksilverStrike.burstSpeedAt(burstPeakSpeed, decay);
            p.setSprinting(true);
            p.setDeltaMovement(burstDir.x * spd, Math.min(0.0, p.getDeltaMovement().y), burstDir.z * spd);
            p.fallDistance = 0f;
            burstTicksLeft--;
        }
    }

    @SubscribeEvent
    public static void onHud(RenderGuiOverlayEvent.Post e) {
        if (e.getOverlay() != VanillaGuiOverlay.HOTBAR.type()) return;
        Minecraft mc = Minecraft.getInstance();
        var p = mc.player;
        if (mc.level == null || mc.options.hideGui || mc.screen != null || !canPower(p)) return;
        GuiGraphics g = e.getGuiGraphics();

        if (!charging && canStrike(p)) {
            LivingEntity target = findLockTarget(mc, e.getPartialTick());
            if (target != null) {
                float[] s = project(mc, target.getBoundingBox().getCenter());
                if (s != null) drawBracketBox(g, Math.round(s[0]), Math.round(s[1]));
            }
        }

        boolean showCharge = charging;
        boolean showCombo = canStrike(p) && (recoveryTicksLeft > 0 || comboRemaining < QuicksilverStrike.MAX_COMBO_DASHES);
        if (!showCharge && !showCombo) return;

        int sw = e.getWindow().getGuiScaledWidth(), sh = e.getWindow().getGuiScaledHeight();
        var pos = PalladiumConfig.Client.ABILITY_BAR_POSITION.get();
        boolean vis = pos != null && pos != AbilityBarRenderer.Position.HIDDEN;
        boolean onLeft = vis && (pos == AbilityBarRenderer.Position.BOTTOM_LEFT || pos == AbilityBarRenderer.Position.TOP_LEFT);
        boolean onTop = vis && (pos == AbilityBarRenderer.Position.TOP_LEFT || pos == AbilityBarRenderer.Position.TOP_RIGHT);

        // Anchor flush against the inner side of Palladium's 52x28 power indicator box
        int max = QuicksilverStrike.MAX_COMBO_DASHES;
        int barW = max * 9 - 2; // 52px for 6 pips (matches charge bar width cleanly)
        int barH = 4;
        int x0 = onLeft ? 53 : Math.max(sw / 2 + 94, sw - 52 - barW - 1);
        int boxMidY = onTop ? 14 : sh - 14;
        int chargeY = (showCharge && showCombo) ? (boxMidY - 6) : (boxMidY - barH / 2);
        int comboY = (showCharge && showCombo) ? (boxMidY + 2) : (boxMidY - barH / 2);

        if (showCharge) {
            float ratio = Mth.clamp((float) chargeTicks / QuicksilverStrike.MAX_CHARGE_TICKS, 0f, 1f);
            int fill = Math.round(barW * ratio);
            boolean full = ratio >= 0.99f;
            g.fill(x0 - 1, chargeY - 1, x0 + barW + 1, chargeY + barH + 1, full ? 0xE5D8F6FF : 0xD5527696);
            g.fill(x0, chargeY, x0 + barW, chargeY + barH, 0xD316202B);
            if (fill > 0) {
                g.fillGradient(x0, chargeY, x0 + fill, chargeY + barH,
                        full ? 0xFFFFFFFF : 0xFF8CEEFF, full ? 0xFFB8F2FF : 0xFF1E6DA8);
                g.fill(x0 + fill - 1, chargeY, x0 + fill, chargeY + barH, 0xFFEEFAFF);
            }
        }

        if (showCombo) {
            int lit = recoveryTicksLeft > 0 ? 0 : comboRemaining;
            int frameCol = recoveryTicksLeft > 0 ? 0xD58A5248 : 0xD5527696;
            int dimCol = recoveryTicksLeft > 0 ? 0x997A3624 : 0xD316202B;
            for (int i = 0; i < max; i++) {
                int x = x0 + i * 9;
                g.fill(x - 1, comboY - 1, x + 8, comboY + barH + 1, frameCol);
                if (i < lit) {
                    g.fillGradient(x, comboY, x + 7, comboY + barH, 0xFFE8FAFF, 0xFF66D8FF);
                } else {
                    g.fill(x, comboY, x + 7, comboY + barH, dimCol);
                }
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
        lastPunchLeft = false;
        lastPunchTick = Long.MIN_VALUE;
        charging = false;
        chargeTicks = postLaunchJumpSuppress = 0;
        burstDir = Vec3.ZERO;
        burstPeakSpeed = 0.0;
        burstTotalTicks = burstTicksLeft = 0;
    }
}
