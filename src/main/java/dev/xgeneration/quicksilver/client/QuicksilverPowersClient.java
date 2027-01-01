package dev.xgeneration.quicksilver.client;

import dev.xgeneration.XGeneration;
import dev.xgeneration.quicksilver.Quicksilver;
import dev.xgeneration.quicksilver.QuicksilverNet;
import dev.xgeneration.quicksilver.QuicksilverVortex;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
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
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Client controller for Quicksilver's wall-running (Gear 2+), Right-Click arm-spin cyclone,
 * Skill 2 circular orbit running, and Skill 3 Bullet Time caster-only cinematic view.
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class QuicksilverPowersClient {
    private static boolean armVortexing;
    private static boolean wallRunning;
    private static Direction wallFace;
    // States synced from the server for OTHER players (multiplayer animation + Photon wind VFX visibility)
    private static final Set<UUID> REMOTE_ARM_VORTEX = ConcurrentHashMap.newKeySet();
    private static final Map<UUID, Direction> REMOTE_WALL_RUN = new ConcurrentHashMap<>();

    private static Vec3 orbitCenter;
    private static double orbitAngle;

    // Caster-only Bullet Time visuals with smooth fade-in AND fade-out transition
    private static float targetCinematic;
    private static float cinematicAlpha;
    private static float btRadius;
    private static boolean btVisualActive;

    private QuicksilverPowersClient() {}

    public static void receiveBulletTime(float cinematic, float slowFactor, float radius, boolean caster) {
        if (caster) {
            btVisualActive = true;
            targetCinematic = Mth.clamp(cinematic, 0f, 1f);
            if (radius > 1.0f) btRadius = radius;
        } else {
            // Keep btVisualActive & btRadius alive while cinematicAlpha smoothly eases down to 0!
            targetCinematic = 0f;
        }
    }

    private static boolean isLocal(AbstractClientPlayer p) { return p != null && p == Minecraft.getInstance().player; }

    /** Server-relayed state for remote players: bit0 = arm vortex (right-click wind), bit1 = wall-running. */
    public static void receiveState(UUID uuid, byte flags, byte faceData) {
        Minecraft mc = Minecraft.getInstance();
        if (uuid == null || mc.player == null || uuid.equals(mc.player.getUUID())) return; // local player is client-authoritative
        if ((flags & 1) != 0) REMOTE_ARM_VORTEX.add(uuid);
        else REMOTE_ARM_VORTEX.remove(uuid);
        Direction face = ((flags & 2) != 0 && faceData >= 0 && faceData < 6) ? Direction.from3DDataValue(faceData) : null;
        if (face != null && face.getAxis() != Direction.Axis.Y) REMOTE_WALL_RUN.put(uuid, face);
        else REMOTE_WALL_RUN.remove(uuid);
    }

    public static boolean isArmVortexing(AbstractClientPlayer p) {
        if (p == null) return false;
        return isLocal(p) ? armVortexing : REMOTE_ARM_VORTEX.contains(p.getUUID());
    }

    public static boolean isWallRunning(AbstractClientPlayer p) { return wallRunFace(p) != null; }

    public static Direction wallRunFace(AbstractClientPlayer p) {
        if (p == null) return null;
        if (isLocal(p)) return wallRunning ? wallFace : null;
        return REMOTE_WALL_RUN.get(p.getUUID());
    }

    private static void setLocalWallRun(boolean running, Direction face) {
        if (wallRunning == running && wallFace == face) return;
        wallRunning = running;
        wallFace = face;
        QuicksilverNet.sendWallState(running, face);
    }
    public static boolean isBulletTimeActive() { return btVisualActive && cinematicAlpha > 0.01f && btRadius > 1.0f; }
    public static float bulletTimeAlpha() { return cinematicAlpha; }
    public static float bulletTimeRadius() { return btRadius; }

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
        REMOTE_ARM_VORTEX.removeIf(u -> mc.level.getPlayerByUUID(u) == null);
        REMOTE_WALL_RUN.keySet().removeIf(u -> mc.level.getPlayerByUUID(u) == null);

        // Smooth cinematic fade-in & fade-out (approx 0.6s ease when toggling Bullet Time ON or OFF)
        float rate = targetCinematic > cinematicAlpha ? 0.16f : 0.11f;
        cinematicAlpha = Mth.lerp(rate, cinematicAlpha, targetCinematic);
        if (targetCinematic == 0f && cinematicAlpha < 0.006f) {
            cinematicAlpha = 0f;
            btVisualActive = false;
        }

        boolean holdingUse = mc.screen == null && !mc.isPaused() && mc.options.keyUse.isDown();
        boolean wantVortex = holdingUse && Quicksilver.speedforceActive(p) && QuicksilverClient.hasEnergy()
                && p.getMainHandItem().isEmpty()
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

        // Skill 2: True high-speed circular orbit running on LocalPlayer (gated by energy)
        boolean orbitOn = p.isAlive() && !p.isSpectator() && !p.isPassenger() && !armVortexing
                && Quicksilver.orbitTornadoActive(p) && QuicksilverClient.hasEnergy()
                && mc.screen == null && !mc.isPaused();
        if (orbitOn) {
            int tier = QuicksilverClient.gear(p.getUUID(), Quicksilver.Gear.STRIDE).tier;
            double orbitR = QuicksilverVortex.orbitRadiusForGear(tier);
            if (orbitCenter == null || orbitCenter.distanceToSqr(p.position()) > Math.max(144.0, (orbitR * 2.5) * (orbitR * 2.5))) {
                Vec3 flat = p.getLookAngle().multiply(1.0, 0.0, 1.0);
                flat = flat.lengthSqr() < 1e-4 ? new Vec3(0, 0, 1) : flat.normalize();
                orbitCenter = p.position().add(flat.scale(orbitR));
                orbitAngle = Math.atan2(p.getZ() - orbitCenter.z, p.getX() - orbitCenter.x);
            }
            orbitAngle += (Math.PI * 2.0) / QuicksilverVortex.ORBIT_LOOP_TICKS;
            double nx = orbitCenter.x + Math.cos(orbitAngle) * orbitR;
            double nz = orbitCenter.z + Math.sin(orbitAngle) * orbitR;
            double dx = nx - p.getX(), dz = nz - p.getZ();
            p.setSprinting(true);
            p.fallDistance = 0f;
            if (mc.level.noCollision(p, p.getBoundingBox().move(dx, 0.1, dz))) {
                p.setPos(nx, p.getY(), nz);
            }
            double tx = -Math.sin(orbitAngle) * 2.4;
            double tz = Math.cos(orbitAngle) * 2.4;
            p.setDeltaMovement(tx, Math.min(0.0, p.getDeltaMovement().y), tz);
            setLocalWallRun(false, null);
            return;
        } else {
            orbitCenter = null;
        }

        // Gear 4+ Wall-running
        boolean canWall = p.isAlive() && !p.isSpectator() && !p.isPassenger() && !p.getAbilities().flying
                && !p.isShiftKeyDown() && !armVortexing && !QuicksilverStrikeClient.isCharging(p)
                && Quicksilver.speedforceActive(p)
                && QuicksilverClient.gear(p.getUUID(), Quicksilver.Gear.STRIDE).ordinal() >= Quicksilver.Gear.SUPERSONIC.ordinal()
                && mc.options.keyUp.isDown();

        Direction face = canWall ? Quicksilver.findWallRunFace(mc.level, p) : null;
        if (face != null) {
            Quicksilver.Gear g = QuicksilverClient.gear(p.getUUID(), Quicksilver.Gear.SUPERSONIC);
            double vy = Mth.lerp(0.45, Math.max(0.0, p.getDeltaMovement().y), g.wallRunSpeed());
            Vec3 look = p.getLookAngle().multiply(1.0, 0.0, 1.0);
            Vec3 normal = new Vec3(face.getStepX(), 0.0, face.getStepZ());
            Vec3 tangent = look.subtract(normal.scale(look.dot(normal)));
            p.setSprinting(true);
            p.setDeltaMovement(tangent.x * 0.52 + normal.x * 0.08, vy, tangent.z * 0.52 + normal.z * 0.08);
            p.fallDistance = 0f;
            setLocalWallRun(true, face);
        } else {
            if (wallRunning && wallFace != null && canWall) {
                p.setDeltaMovement(wallFace.getStepX() * 0.34, 0.42, wallFace.getStepZ() * 0.34);
            }
            setLocalWallRun(false, null);
        }
    }

    @SubscribeEvent
    public static void onFov(ViewportEvent.ComputeFov e) {
        if (btVisualActive && cinematicAlpha > 0.006f) {
            e.setFOV(e.getFOV() * (1.0 - 0.09 * cinematicAlpha));
        }
    }

    @SubscribeEvent
    public static void onOverlay(RenderGuiOverlayEvent.Post e) {
        if (e.getOverlay() != VanillaGuiOverlay.HOTBAR.type() || !btVisualActive || cinematicAlpha <= 0.006f) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui || mc.screen != null) return;
        GuiGraphics g = e.getGuiGraphics();
        int sw = e.getWindow().getGuiScaledWidth();
        int sh = e.getWindow().getGuiScaledHeight();

        int tintAlpha = Math.round(30 * cinematicAlpha);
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
        REMOTE_ARM_VORTEX.clear();
        REMOTE_WALL_RUN.clear();
        orbitCenter = null;
        targetCinematic = cinematicAlpha = 0f;
        btRadius = 0f;
        btVisualActive = false;
    }

    @SubscribeEvent public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) { reset(); }
    @SubscribeEvent public static void onRespawn(PlayerEvent.PlayerRespawnEvent e) { reset(); }
}
