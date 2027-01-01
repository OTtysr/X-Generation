package dev.xgeneration.quicksilver.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.xgeneration.XGeneration;
import dev.xgeneration.quicksilver.Quicksilver;
import dev.xgeneration.quicksilver.QuicksilverNet;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.PalladiumConfig;
import net.threetag.palladium.client.screen.AbilityBarRenderer;
import org.lwjgl.glfw.GLFW;

/** Quicksilver Ctrl+wheel gear switching, speed meter HUD, water-skimming, and speed-scaled jumps. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class QuicksilverClient {
    private static final Map<UUID, Quicksilver.Gear> GEARS = new ConcurrentHashMap<>();
    private static final ResourceLocation GEAR_LOGOS = XGeneration.id("textures/gui/quicksilver_gears.png");
    private static final int LOGO = 16, SHEET_W = 32, BAR_W = 24, BAR_H = 112, BAR_BOTTOM = 139, BAR_GAP = 4;
    private static boolean jumpWasOnGround = true;
    private static double waterPrevX, waterPrevZ;
    private static boolean waterHasPrev;
    private static int clientEnergy = Quicksilver.ENERGY_MAX;
    private static boolean clientDraining;
    private static boolean clientExhausted;

    private QuicksilverClient() {}

    public static void receive(UUID uuid, byte ordinal) {
        if (uuid != null) GEARS.put(uuid, Quicksilver.Gear.byOrdinal(ordinal));
    }

    public static void receiveEnergy(int energy, boolean draining) {
        clientEnergy = Mth.clamp(energy, 0, Quicksilver.ENERGY_MAX);
        clientDraining = draining;
        if (clientEnergy == 0) clientExhausted = true;
        else if (clientEnergy >= Quicksilver.ENERGY_RESUME_MIN) clientExhausted = false;
    }

    public static boolean hasEnergy() { return !clientExhausted && clientEnergy > 0; }

    public static Quicksilver.Gear gear(UUID uuid, Quicksilver.Gear fallback) {
        return uuid == null ? fallback : GEARS.getOrDefault(uuid, fallback);
    }

    @SubscribeEvent
    public static void onScroll(InputEvent.MouseScrollingEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.screen != null || !Quicksilver.speedforceActive(mc.player)) return;
        long win = mc.getWindow().getWindow();
        if (!InputConstants.isKeyDown(win, GLFW.GLFW_KEY_LEFT_CONTROL)
                && !InputConstants.isKeyDown(win, GLFW.GLFW_KEY_RIGHT_CONTROL)) return;
        double delta = event.getScrollDelta();
        if (delta == 0.0) return;
        event.setCanceled(true);
        QuicksilverNet.sendCycle(delta > 0 ? 1 : -1);
    }

    @SubscribeEvent
    public static void onOverlay(RenderGuiOverlayEvent.Post event) {
        if (event.getOverlay() != VanillaGuiOverlay.HOTBAR.type()) return;
        Minecraft mc = Minecraft.getInstance();
        var p = mc.player;
        if (p == null || mc.level == null || !p.isAlive() || p.isSpectator()
                || mc.options.hideGui || mc.screen != null || !Quicksilver.powered(p)) return;

        int gears = Quicksilver.Gear.values().length;
        int lit = Quicksilver.speedforceActive(p) ? gear(p.getUUID(), Quicksilver.Gear.STRIDE).ordinal() + 1 : 0;
        int sw = event.getWindow().getGuiScaledWidth(), sh = event.getWindow().getGuiScaledHeight();
        var pos = PalladiumConfig.Client.ABILITY_BAR_POSITION.get();
        boolean vis = pos != null && pos != AbilityBarRenderer.Position.HIDDEN;
        boolean onLeft = vis && positionFlag(pos, "left");
        int barX = onLeft ? 0 : sw - BAR_W;
        int barY = (vis && positionFlag(pos, "top")) ? 0 : sh - BAR_BOTTOM;
        int top = Mth.clamp(barY, 2, Math.max(2, sh - BAR_H - 2));

        // 1. Wolverine-style vertical Speedforce Energy Bar tight beside the ability bar
        var g = event.getGuiGraphics();
        int ew = 5, eh = 108;
        int ey = top;
        int ex = onLeft ? (barX + BAR_W + BAR_GAP) : (barX - BAR_GAP - ew);
        g.fill(ex - 1, ey - 1, ex + ew + 1, ey + eh + 1, clientExhausted ? 0xd58a5248 : 0xd5527696);
        g.fill(ex, ey, ex + ew, ey + eh, 0xd316202b);
        if (clientEnergy > 0) {
            int filled = (eh * clientEnergy + Quicksilver.ENERGY_MAX - 1) / Quicksilver.ENERGY_MAX;
            int surface = ey + eh - filled;
            int topCol = clientExhausted ? 0xffff9b73 : (clientDraining ? 0xffb8f2ff : 0xff66d8ff);
            int botCol = clientExhausted ? 0xff9e3b24 : 0xff1e6da8;
            g.fillGradient(ex, surface, ex + ew, ey + eh, topCol, botCol);
            g.fill(ex, surface, ex + ew, surface + 1, clientExhausted ? 0xffffd8c4 : 0xffeefaff);
        }

        // 2. 6 lightning gear logos cleanly outside the energy bar
        int gx = onLeft ? (ex + ew + 5) : (ex - 5 - LOGO);
        if (gx < 2) gx = ex + ew + 5;
        int step = BAR_H / gears;
        for (int row = 0; row < gears; row++) {
            boolean on = (gears - 1 - row) < lit;
            g.blit(GEAR_LOGOS, gx, top + row * step, LOGO, LOGO,
                    on ? 0 : LOGO, 0, LOGO, LOGO, SHEET_W, LOGO);
        }
    }

    private static boolean positionFlag(Object pos, String field) {
        try {
            var f = pos.getClass().getDeclaredField(field);
            f.setAccessible(true);
            return f.getBoolean(pos);
        } catch (Exception e) {
            return false;
        }
    }

    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        Minecraft mc = Minecraft.getInstance();
        var p = mc.player;
        if (p == null || event.player != p || mc.level == null) return;
        if (event.phase != TickEvent.Phase.END) return;

        double moved = waterHasPrev ? Math.hypot(p.getX() - waterPrevX, p.getZ() - waterPrevZ) : 0.0;
        waterPrevX = p.getX();
        waterPrevZ = p.getZ();
        waterHasPrev = true;

        // Water-skimming on gear 4+ (SUPERSONIC+) ONLY while actually running — standing still on water must sink into it.
        boolean waterRunning = p.isSprinting() || moved > 0.10;
        if (waterRunning && p.isAlive() && !p.isSpectator() && !p.isPassenger() && !p.getAbilities().flying
                && !p.isShiftKeyDown() && !mc.options.keyJump.isDown() && Quicksilver.speedforceActive(p)
                && gear(p.getUUID(), Quicksilver.Gear.STRIDE).ordinal() >= Quicksilver.Gear.SUPERSONIC.ordinal()) {
            BlockPos water = Quicksilver.findWaterSurface(p.level(), p);
            if (water != null) {
                double surfaceY = Quicksilver.waterSkimY(p.level(), p, water);
                Vec3 v = p.getDeltaMovement();
                if (!Double.isNaN(surfaceY) && p.getY() <= surfaceY + 0.35
                        && p.getY() >= water.getY() - 0.20 && v.y <= 0.10) {
                    p.setPos(p.getX(), surfaceY, p.getZ());
                    p.setDeltaMovement(v.x, 0.0, v.z);
                    p.setOnGround(true);
                    p.fallDistance = 0f;
                }
            }
        }

        // Speed-scaled horizontal jump boost at tick END
        boolean onGround = p.onGround();
        Vec3 v = p.getDeltaMovement();
        boolean jumped = jumpWasOnGround && !onGround && v.y > 0.15 && !p.isInWater() && !p.onClimbable()
                && !p.getAbilities().flying && !p.isFallFlying() && !p.isPassenger() && !p.isSpectator()
                && p.isAlive() && Quicksilver.speedforceActive(p);
        jumpWasOnGround = onGround;
        if (!jumped) return;
        double speed01 = Mth.clamp((Math.hypot(v.x, v.z) - 0.10) / 5.00, 0.0, 1.0);
        if (speed01 > 0.005) {
            double h = 1.45 + 1.35 * speed01;
            p.setDeltaMovement(v.x * h, v.y + 0.08 + 0.16 * speed01, v.z * h);
        }
    }

    private static void reset() {
        GEARS.clear();
        jumpWasOnGround = true;
        waterHasPrev = false;
        clientEnergy = Quicksilver.ENERGY_MAX;
        clientDraining = clientExhausted = false;
    }
    @SubscribeEvent public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) { reset(); }
    @SubscribeEvent public static void onRespawn(PlayerEvent.PlayerRespawnEvent e) { reset(); }
}
