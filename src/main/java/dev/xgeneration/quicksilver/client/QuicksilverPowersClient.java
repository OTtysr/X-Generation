package dev.xgeneration.quicksilver.client;

import dev.xgeneration.XGeneration;
import dev.xgeneration.quicksilver.Quicksilver;
import dev.xgeneration.quicksilver.QuicksilverNet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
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
 * Client controller for Quicksilver's wall-running (Gear 2+), Right-Click arm-spin cyclone (with local VFX),
 * and Skill 3 Bullet Time cinematic letterbox + FOV + silver dust particles.
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class QuicksilverPowersClient {
    private static boolean armVortexing;
    private static boolean wallRunning;
    private static Direction wallFace;

    private static float targetCinematic;
    private static float cinematicAlpha;

    private QuicksilverPowersClient() {}

    public static void receiveBulletTime(float cinematic, float slowFactor, float radius, boolean caster) {
        targetCinematic = Mth.clamp(cinematic, 0f, 1f);
    }

    private static boolean isLocal(AbstractClientPlayer p) { return p != null && p == Minecraft.getInstance().player; }
    public static boolean isArmVortexing(AbstractClientPlayer p) { return isLocal(p) && armVortexing; }
    public static boolean isWallRunning(AbstractClientPlayer p) { return isLocal(p) && wallRunning; }

    /** Only yield bare-handed Right-Click to vanilla when aiming at an actually interactive block (chests, doors, etc.). */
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
        if (cinematicAlpha < 0.005f && targetCinematic == 0f) cinematicAlpha = 0f;

        if (cinematicAlpha > 0.15f && p.tickCount % 2 == 0) {
            var rng = p.getRandom();
            for (int i = 0; i < 3; i++) {
                mc.level.addParticle(ParticleTypes.END_ROD,
                        p.getX() + (rng.nextDouble() - 0.5) * 16.0,
                        p.getY() + 0.5 + rng.nextDouble() * 5.0,
                        p.getZ() + (rng.nextDouble() - 0.5) * 16.0,
                        0.0, 0.004, 0.0);
            }
        }

        // Right-Click arm-spin cyclone toggle sync + immediate local swirl particles
        boolean holdingUse = mc.screen == null && !mc.isPaused() && mc.options.keyUse.isDown();
        boolean wantVortex = holdingUse && Quicksilver.speedforceActive(p) && p.getMainHandItem().isEmpty()
                && !QuicksilverStrikeClient.isCharging(p) && !QuicksilverStrikeClient.isDashing(p)
                && (armVortexing || !aimingAtInteractiveBlock(mc));
        if (wantVortex != armVortexing) {
            armVortexing = wantVortex;
            QuicksilverNet.sendArmVortex(armVortexing);
        }
        if (armVortexing) {
            Vec3 eye = p.getEyePosition().add(0.0, -0.22, 0.0);
            Vec3 look = p.getLookAngle().normalize();
            Vec3 right = look.cross(new Vec3(0, 1, 0));
            right = right.lengthSqr() < 1e-4 ? new Vec3(1, 0, 0) : right.normalize();
            Vec3 up = right.cross(look).normalize();
            double a = p.tickCount * 1.8;
            for (int i = 0; i < 4; i++) {
                double dist = 0.8 + i * 1.4;
                double r = 0.35 + i * 0.30;
                double ang = a + i * 1.3;
                Vec3 pt = eye.add(look.scale(dist)).add(right.scale(Math.cos(ang) * r)).add(up.scale(Math.sin(ang) * r));
                mc.level.addParticle(ParticleTypes.CLOUD, pt.x, pt.y, pt.z, look.x * 0.25, look.y * 0.25, look.z * 0.25);
            }
        }
    }

    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        var p = mc.player;
        if (p == null || e.player != p || mc.level == null) return;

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
            double tx = tangent.x * 0.28 + normal.x * 0.08;
            double tz = tangent.z * 0.28 + normal.z * 0.08;
            p.setSprinting(true);
            p.setDeltaMovement(tx, vy, tz);
            p.fallDistance = 0f;
            wallRunning = true;
            wallFace = face;
            if (p.tickCount % 2 == 0) {
                mc.level.addParticle(ParticleTypes.CLOUD,
                        p.getX() + normal.x * 0.35, p.getY() + 0.3, p.getZ() + normal.z * 0.35,
                        -normal.x * 0.06, -0.05, -normal.z * 0.06);
                mc.level.addParticle(ParticleTypes.ELECTRIC_SPARK,
                        p.getX() + normal.x * 0.35, p.getY() + 0.6, p.getZ() + normal.z * 0.35,
                        0.0, -0.04, 0.0);
            }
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
            e.setFOV(e.getFOV() * (1.0 - 0.08 * cinematicAlpha));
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

        int tintAlpha = Math.round(28 * cinematicAlpha);
        if (tintAlpha > 0) g.fill(0, 0, sw, sh, (tintAlpha << 24) | 0x9AD4FF);
        int barH = Math.round(sh * 0.11f * cinematicAlpha);
        if (barH > 0) {
            int barCol = (Math.round(235 * cinematicAlpha) << 24);
            g.fill(0, 0, sw, barH, barCol);
            g.fill(0, sh - barH, sw, sh, barCol);
        }
    }

    private static void reset() {
        armVortexing = false;
        wallRunning = false;
        wallFace = null;
        targetCinematic = cinematicAlpha = 0f;
    }

    @SubscribeEvent public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) { reset(); }
    @SubscribeEvent public static void onRespawn(PlayerEvent.PlayerRespawnEvent e) { reset(); }
}
