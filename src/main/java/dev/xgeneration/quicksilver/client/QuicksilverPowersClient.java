package dev.xgeneration.quicksilver.client;

import dev.xgeneration.XGeneration;
import dev.xgeneration.quicksilver.Quicksilver;
import dev.xgeneration.quicksilver.QuicksilverNet;
import dev.xgeneration.quicksilver.QuicksilverVortex;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.AnvilBlock;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.CraftingTableBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Client controller for Quicksilver's wall-running (Gear 2+), Right-Click arm-spin cyclone,
 * Skill 2 true client-side circular orbit running, and Skill 3 Bullet Time client freeze + cinematic view.
 * All 3D VFX are rendered via Photon in QuicksilverPhotonVfx.
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class QuicksilverPowersClient {
    private static boolean armVortexing;
    private static boolean wallRunning;
    private static Direction wallFace;

    // Skill 2 client-side circular orbit state (keeps LocalPlayer truly running in circles!)
    private static Vec3 orbitCenter;
    private static double orbitAngle;

    // Skill 3 Bullet Time client state
    private static float targetCinematic;
    private static float cinematicAlpha;
    private static float btSlowFactor = 1.0f;
    private static float btRadius;
    private static boolean btCaster;
    private static final Map<UUID, Double> CLIENT_BT_ACCUM = new HashMap<>();

    private QuicksilverPowersClient() {}

    public static void receiveBulletTime(float cinematic, float slowFactor, float radius, boolean caster) {
        targetCinematic = Mth.clamp(cinematic, 0f, 1f);
        btSlowFactor = Mth.clamp(slowFactor, 0.01f, 1.0f);
        btRadius = Math.max(0f, radius);
        btCaster = caster;
        if (targetCinematic <= 0.01f) CLIENT_BT_ACCUM.clear();
    }

    private static boolean isLocal(AbstractClientPlayer p) { return p != null && p == Minecraft.getInstance().player; }
    public static boolean isArmVortexing(AbstractClientPlayer p) { return isLocal(p) && armVortexing; }
    public static boolean isWallRunning(AbstractClientPlayer p) { return isLocal(p) && wallRunning; }
    public static Direction wallRunFace(AbstractClientPlayer p) { return isWallRunning(p) ? wallFace : null; }
    public static boolean isBulletTimeActive() { return cinematicAlpha > 0.08f && btRadius > 1.0f; }
    public static float bulletTimeAlpha() { return cinematicAlpha; }
    public static float bulletTimeRadius() { return btRadius; }

    /** Client-side fractional tick freeze for non-player mobs inside Bullet Time (eliminates normal-speed client animation!). */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onClientLivingTick(LivingEvent.LivingTickEvent e) {
        if (!e.getEntity().level().isClientSide || cinematicAlpha <= 0.1f || btSlowFactor >= 0.95f) return;
        LivingEntity living = e.getEntity();
        if (living instanceof Player) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || living.position().distanceToSqr(mc.player.position()) > btRadius * btRadius) return;

        double acc = CLIENT_BT_ACCUM.getOrDefault(living.getUUID(), 0.0) + btSlowFactor;
        if (acc < 1.0) {
            CLIENT_BT_ACCUM.put(living.getUUID(), acc);
            living.xo = living.getX();
            living.yo = living.getY();
            living.zo = living.getZ();
            living.yRotO = living.getYRot();
            living.xRotO = living.getXRot();
            living.yHeadRotO = living.yHeadRot;
            living.yBodyRotO = living.yBodyRot;
            e.setCanceled(true);
        } else {
            CLIENT_BT_ACCUM.put(living.getUUID(), acc - 1.0);
        }
    }

    private static boolean aimingAtInteractiveBlock(Minecraft mc) {
        if (mc.level == null || !(mc.hitResult instanceof BlockHitResult bhr) || bhr.getType() != HitResult.Type.BLOCK) {
            return false;
        }
        BlockPos bp = bhr.getBlockPos();
        BlockState st = mc.level.getBlockState(bp);
        return st.hasBlockEntity() || st.getBlock() instanceof DoorBlock || st.getBlock() instanceof TrapDoorBlock
                || st.getBlock() instanceof FenceGateBlock || st.getBlock() instanceof ButtonBlock
                || st.getBlock() instanceof LeverBlock || st.getBlock() instanceof BedBlock
                || st.getBlock() instanceof CraftingTableBlock || st.getBlock() instanceof AnvilBlock;
    }

    @SubscribeEvent
    public static void onUseInput(InputEvent.InteractionKeyMappingTriggered e) {
        Minecraft mc = Minecraft.getInstance();
        var p = mc.player;
        if (!e.isUseItem() || p == null || mc.screen != null) return;
        if (!Quicksilver.speedforceActive(p) || !p.getMainHandItem().isEmpty() || QuicksilverStrikeClient.isCharging(p)) return;
        if (!armVortexing && aimingAtInteractiveBlock(mc)) return;
        e.setCanceled(true);
        e.setSwingHand(false);
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        var p = mc.player;
        if (p == null || mc.level == null) { reset(); return; }

        cinematicAlpha = Mth.lerp(0.18f, cinematicAlpha, targetCinematic);
        if (cinematicAlpha < 0.005f && targetCinematic == 0f) {
            cinematicAlpha = 0f;
            CLIENT_BT_ACCUM.clear();
        }

        boolean holdingUse = mc.screen == null && !mc.isPaused() && mc.options.keyUse.isDown();
        boolean wantVortex = holdingUse && Quicksilver.speedforceActive(p) && p.getMainHandItem().isEmpty()
                && !QuicksilverStrikeClient.isCharging(p) && !QuicksilverStrikeClient.isDashing(p)
                && (armVortexing || !aimingAtInteractiveBlock(mc));
        if (wantVortex != armVortexing) {
            armVortexing = wantVortex;
            QuicksilverNet.sendArmVortex(armVortexing);
        }
    }

    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        var p = mc.player;
        if (p == null || e.player != p || mc.level == null) return;

        // Skill 2: True high-speed circular orbit running on LocalPlayer (1 full circle every 0.2s = 4 ticks)
        boolean orbitOn = p.isAlive() && !p.isSpectator() && !p.isPassenger() && !armVortexing
                && Quicksilver.orbitTornadoActive(p) && mc.screen == null && !mc.isPaused();
        if (orbitOn) {
            if (orbitCenter == null || orbitCenter.distanceToSqr(p.position()) > 144.0) {
                Vec3 flat = p.getLookAngle().multiply(1.0, 0.0, 1.0);
                flat = flat.lengthSqr() < 1e-4 ? new Vec3(0, 0, 1) : flat.normalize();
                orbitCenter = p.position().add(flat.scale(QuicksilverVortex.ORBIT_RADIUS));
                orbitAngle = Math.atan2(p.getZ() - orbitCenter.z, p.getX() - orbitCenter.x);
            }
            orbitAngle += (Math.PI * 2.0) / QuicksilverVortex.ORBIT_LOOP_TICKS;
            double nx = orbitCenter.x + Math.cos(orbitAngle) * QuicksilverVortex.ORBIT_RADIUS;
            double nz = orbitCenter.z + Math.sin(orbitAngle) * QuicksilverVortex.ORBIT_RADIUS;
            double dx = nx - p.getX(), dz = nz - p.getZ();
            // Tangent velocity + collision-safe step along the circle
            p.setSprinting(true);
            p.fallDistance = 0f;
            if (mc.level.noCollision(p, p.getBoundingBox().move(dx, 0.1, dz))) {
                p.setPos(nx, p.getY(), nz);
            }
            // Tangent vector for speed-afterimage ribbons & smooth camera feel
            double tx = -Math.sin(orbitAngle) * 2.4;
            double tz = Math.cos(orbitAngle) * 2.4;
            p.setDeltaMovement(tx, Math.min(0.0, p.getDeltaMovement().y), tz);
            wallRunning = false;
            wallFace = null;
            return;
        } else {
            orbitCenter = null;
        }

        // Gear 2+ Wall-running (visuals handled by Photon in QuicksilverPhotonVfx)
        boolean canWall = p.isAlive() && !p.isSpectator() && !p.isPassenger() && !p.getAbilities().flying
                && !p.isShiftKeyDown() && !armVortexing && !QuicksilverStrikeClient.isCharging(p)
                && Quicksilver.speedforceActive(p)
                && QuicksilverClient.gear(p.getUUID(), Quicksilver.Gear.STRIDE).ordinal() >= Quicksilver.Gear.DASH.ordinal()
                && mc.options.keyUp.isDown();

        Direction face = canWall ? Quicksilver.findWallRunFace(mc.level, p) : null;
        if (face != null) {
            Quicksilver.Gear g = QuicksilverClient.gear(p.getUUID(), Quicksilver.Gear.DASH);
            double vy = g.wallRunSpeed();
            Vec3 look = p.getLookAngle().multiply(1.0, 0.0, 1.0);
            Vec3 normal = new Vec3(face.getStepX(), 0.0, face.getStepZ());
            Vec3 tangent = look.subtract(normal.scale(look.dot(normal)));
            p.setSprinting(true);
            p.setDeltaMovement(tangent.x * 0.28 + normal.x * 0.08, vy, tangent.z * 0.28 + normal.z * 0.08);
            p.fallDistance = 0f;
            wallRunning = true;
            wallFace = face;
        } else {
            if (wallRunning && wallFace != null && canWall) {
                p.setDeltaMovement(wallFace.getStepX() * 0.34, 0.42, wallFace.getStepZ() * 0.34);
            }
            wallRunning = false;
            wallFace = null;
        }
    }

    @SubscribeEvent
    public static void onFov(ViewportEvent.ComputeFov e) {
        if (cinematicAlpha > 0.01f) {
            e.setFOV(e.getFOV() * (1.0 - 0.09 * cinematicAlpha));
        }
    }

    @SubscribeEvent
    public static void onOverlay(RenderGuiOverlayEvent.Post e) {
        if (e.getOverlay() != VanillaGuiOverlay.HOTBAR.type() || cinematicAlpha <= 0.01f) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui || mc.screen != null) return;
        GuiGraphics g = e.getGuiGraphics();
        int sw = e.getWindow().getGuiScaledWidth();
        int sh = e.getWindow().getGuiScaledHeight();

        int tintAlpha = Math.round(32 * cinematicAlpha);
        if (tintAlpha > 0) g.fill(0, 0, sw, sh, (tintAlpha << 24) | 0x9AD4FF);
        int barH = Math.round(sh * 0.11f * cinematicAlpha);
        if (barH > 0) {
            int barCol = (Math.round(238 * cinematicAlpha) << 24);
            g.fill(0, 0, sw, barH, barCol);
            g.fill(0, sh - barH, sw, sh, barCol);
        }
    }

    private static void reset() {
        armVortexing = false;
        wallRunning = false;
        wallFace = null;
        orbitCenter = null;
        targetCinematic = cinematicAlpha = 0f;
        btSlowFactor = 1.0f;
        btRadius = 0f;
        btCaster = false;
        CLIENT_BT_ACCUM.clear();
    }

    @SubscribeEvent public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) { reset(); }
    @SubscribeEvent public static void onRespawn(PlayerEvent.PlayerRespawnEvent e) { reset(); }
}
