package dev.xgeneration.quicksilver.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.xgeneration.XGeneration;
import dev.xgeneration.quicksilver.Quicksilver;
import dev.xgeneration.quicksilver.QuicksilverNet;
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

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Quicksilver gear switching (Ctrl + mouse wheel) and HUD readout. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class QuicksilverClient {
    private static final Map<UUID, Quicksilver.Gear> GEARS = new ConcurrentHashMap<>();
    private static final ResourceLocation GEAR_LOGOS = XGeneration.id("textures/gui/quicksilver_gears.png");
    private static final int LOGO_SIZE = 16;
    private static final int SHEET_WIDTH = 32;
    private static final int SHEET_HEIGHT = 16;
    // Palladium's full ability bar frame: 24px wide, 112px tall (5 slots at 22px pitch).
    private static final int BAR_WIDTH = 24;
    private static final int BAR_HEIGHT = 112;
    private static final int BAR_BOTTOM_INSET = 139;
    private static final int BAR_GAP = 4;
    private static boolean jumpWasOnGround = true;

    private QuicksilverClient() {}

    public static void receive(UUID uuid, byte ordinal) {
        if (uuid != null) GEARS.put(uuid, Quicksilver.Gear.byOrdinal(ordinal));
    }

    public static Quicksilver.Gear gear(UUID uuid, Quicksilver.Gear fallback) {
        return uuid == null ? fallback : GEARS.getOrDefault(uuid, fallback);
    }

    @SubscribeEvent
    public static void onScroll(InputEvent.MouseScrollingEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.screen != null || !Quicksilver.powered(mc.player)) return;
        long window = mc.getWindow().getWindow();
        if (!InputConstants.isKeyDown(window, GLFW.GLFW_KEY_LEFT_CONTROL)
                && !InputConstants.isKeyDown(window, GLFW.GLFW_KEY_RIGHT_CONTROL)) return;
        double delta = event.getScrollDelta();
        if (delta == 0.0) return;
        event.setCanceled(true);
        QuicksilverNet.sendCycle(delta > 0 ? 1 : -1);
    }

    @SubscribeEvent
    public static void onOverlay(RenderGuiOverlayEvent.Post event) {
        if (event.getOverlay() != VanillaGuiOverlay.HOTBAR.type()) return;
        Minecraft mc = Minecraft.getInstance();
        var player = mc.player;
        if (player == null || mc.level == null || !player.isAlive() || player.isSpectator()
                || mc.options.hideGui || mc.screen != null || !Quicksilver.powered(player)) return;

        // Vertical speed meter beside the ability bar: same 112px height, fill bottom-up.
        Quicksilver.Gear gear = gear(player.getUUID(), Quicksilver.Gear.NORMAL);
        int gears = Quicksilver.Gear.values().length;
        int lit = gear.ordinal() + 1;
        int sw = event.getWindow().getGuiScaledWidth();
        int sh = event.getWindow().getGuiScaledHeight();
        var pos = PalladiumConfig.Client.ABILITY_BAR_POSITION.get();
        boolean visible = pos != null && pos != AbilityBarRenderer.Position.HIDDEN;
        boolean onLeft = visible && positionFlag(pos, "left");
        boolean atTop = visible && positionFlag(pos, "top");
        int barX = onLeft ? 0 : sw - BAR_WIDTH;
        int barY = atTop ? 0 : sh - BAR_BOTTOM_INSET;
        int x = barX - BAR_GAP - LOGO_SIZE;
        if (x < 0) x = barX + BAR_WIDTH + BAR_GAP;
        int top = Math.max(0, Math.min(sh - BAR_HEIGHT, barY));
        int step = BAR_HEIGHT / gears; // 112 / 7 = 16px: exactly the bar height.
        for (int row = 0; row < gears; row++) {
            // Row 0 is the bottom (gear 1); the last row is the top gear.
            int tier = gears - 1 - row;
            boolean on = tier < lit;
            int y = top + row * step;
            event.getGuiGraphics().blit(GEAR_LOGOS, x, y, LOGO_SIZE, LOGO_SIZE,
                    on ? 0 : LOGO_SIZE, 0, LOGO_SIZE, LOGO_SIZE, SHEET_WIDTH, SHEET_HEIGHT);
        }
    }

    /** Position.left / Position.top are private fields in Palladium's enum; read them reflectively. */
    private static boolean positionFlag(Object pos, String fieldName) {
        try {
            var field = pos.getClass().getDeclaredField(fieldName);
            field.setAccessible(true);
            return field.getBoolean(pos);
        } catch (Exception e) {
            return false;
        }
    }

    /** Local water-skimming: gear 3+ stays on the water surface, running flat without sinking. */
    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        Minecraft mc = Minecraft.getInstance();
        var p = mc.player;
        if (p == null || event.player != p || mc.level == null || !p.isAlive() || p.isSpectator()
                || p.isPassenger() || p.getAbilities().flying || p.isShiftKeyDown()
                || mc.options.keyJump.isDown() || !Quicksilver.powered(p)) return;
        Quicksilver.Gear gear = gear(p.getUUID(), Quicksilver.Gear.NORMAL);
        if (gear.ordinal() < Quicksilver.Gear.DASH.ordinal()) return;
        BlockPos waterPos = Quicksilver.findWaterSurface(p.level(), p);
        if (waterPos == null) return;
        double surfaceY = waterPos.getY() + 0.96;
        Vec3 v = p.getDeltaMovement();
        if (p.getY() <= surfaceY + 0.35 && p.getY() >= waterPos.getY() - 0.20 && v.y <= 0.10) {
            p.setPos(p.getX(), surfaceY, p.getZ());
            p.setDeltaMovement(v.x, 0.0, v.z);
            p.setOnGround(true);
            p.fallDistance = 0f;
        }
    }

    /** Speed-scaled jumps: more horizontal distance, only a small height increase. */
    @SubscribeEvent
    public static void onJumpBoost(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        var p = mc.player;
        if (p == null || event.player != p || mc.level == null) return;
        boolean onGround = p.onGround();
        Vec3 v = p.getDeltaMovement();
        boolean justJumped = jumpWasOnGround && !onGround && v.y > 0.15
                && !p.isInWater() && !p.onClimbable() && !p.getAbilities().flying
                && !p.isFallFlying() && !p.isPassenger() && !p.isSpectator()
                && p.isAlive() && Quicksilver.powered(p);
        jumpWasOnGround = onGround;
        if (!justJumped) return;
        double speed = Math.sqrt(v.x * v.x + v.z * v.z);
        double speed01 = Mth.clamp((speed - 0.10) / 5.00, 0.0, 1.0);
        if (speed01 <= 0.005) return;
        double horizontalBoost = 0.45 + 1.35 * speed01;
        double verticalBoost = 0.08 + 0.16 * speed01;
        p.setDeltaMovement(v.x * (1.0 + horizontalBoost), v.y + verticalBoost, v.z * (1.0 + horizontalBoost));
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        GEARS.clear();
        jumpWasOnGround = true;
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        GEARS.clear();
        jumpWasOnGround = true;
    }
}