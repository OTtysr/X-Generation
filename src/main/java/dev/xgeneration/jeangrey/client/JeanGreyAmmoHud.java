package dev.xgeneration.jeangrey.client;

import dev.xgeneration.HudEnergyAnchor;
import dev.xgeneration.XGeneration;
import dev.xgeneration.jeangrey.JeanGrey;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.PalladiumConfig;
import net.threetag.palladium.client.screen.AbilityBarRenderer.Position;

/**
 * 琴·葛蕾念力储弹右侧竖向动态 HUD 条（复用 {@link HudEnergyAnchor#rightX}）。
 *
 * <p>仅在持有储存碎片时显现，通过青色灵能填充、16/32/48 四等分刻度与满载/拼接脉动反馈当前弹药储备，
 * 不显示数字或百分比。
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class JeanGreyAmmoHud {
    private static final int BAR_W = 5;
    private static float displayCount;
    private static long lastFrameNanos;

    private JeanGreyAmmoHud() {}

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut ignored) {
        displayCount = 0.0F;
        lastFrameNanos = 0L;
    }

    @SubscribeEvent
    public static void render(RenderGuiOverlayEvent.Post event) {
        if (event.getOverlay() != VanillaGuiOverlay.HOTBAR.type()) return;
        var mc = Minecraft.getInstance();
        var player = mc.player;
        if (player == null || mc.level == null || !player.isAlive() || player.isSpectator()
                || mc.options.hideGui || (mc.screen != null && !(mc.screen instanceof ChatScreen))) {
            return;
        }
        if (!JeanGrey.hasPower(player)) {
            displayCount = 0.0F;
            return;
        }
        int targetCount = JeanGreyClient.remainingShardCount(player);
        long now = System.nanoTime();
        float dt = lastFrameNanos == 0L ? 0.016F : Mth.clamp((now - lastFrameNanos) / 1_000_000_000.0F, 0.0F, 0.05F);
        lastFrameNanos = now;
        displayCount = Mth.lerp(1.0F - (float) Math.exp(-18.0F * dt), displayCount, targetCount);
        if (Math.abs(displayCount - targetCount) < 0.05F) displayCount = targetCount;
        if (targetCount <= 0 && displayCount <= 0.05F) return;

        var pos = PalladiumConfig.Client.ABILITY_BAR_POSITION.get();
        if (pos == Position.HIDDEN) return;
        if (pos == Position.BOTTOM_RIGHT && mc.screen instanceof ChatScreen) {
            pos = Position.TOP_RIGHT;
        }

        boolean top = pos == Position.TOP_LEFT || pos == Position.TOP_RIGHT;
        int sw = event.getWindow().getGuiScaledWidth();
        int sh = event.getWindow().getGuiScaledHeight();
        int h = Math.min(110, sh - 58);
        if (h < 10) return;
        int y = top ? 29 : sh - 27 - h;
        int left = HudEnergyAnchor.rightX(sw, sh, y - 1, h + 2, BAR_W + 2, sw - 34);
        int x = left + 1;

        float frac = Mth.clamp(displayCount / JeanGrey.MAX_STORED_SHARDS, 0.0F, 1.0F);
        boolean full = targetCount >= JeanGrey.MAX_STORED_SHARDS;
        boolean voxelMode = JeanGrey.isVoxelMode(player);
        boolean assembling = JeanGreyClient.isAssembling(player);
        float tAge = player.tickCount + mc.getFrameTime();
        float pulse = (assembling || full) ? (0.5F + 0.5F * Mth.sin(tAge * (assembling ? 0.95F : 0.35F))) : 0.0F;
        int baseFrame = voxelMode ? 0xDD32B6C4 : 0xCC16667C;
        int frameColor = assembling ? lerpColor(0xDD1CB8D8, 0xEEB8FFFF, pulse)
                : (full ? lerpColor(voxelMode ? 0xDDE8B948 : 0xDD1CA4C6, 0xEE80F6FF, pulse) : baseFrame);

        GuiGraphics g = event.getGuiGraphics();
        g.fill(left, y - 1, x + BAR_W + 1, y + h + 1, frameColor);
        g.fill(x, y, x + BAR_W, y + h, 0xEA081920);

        if (frac > 0.002F) {
            int filled = Math.max(1, Math.round(h * frac));
            int surface = y + h - filled;
            int topCol = assembling ? 0xFFD2FFFF : (voxelMode ? 0xFF8EF8FF : (full ? 0xFF9EFAFF : 0xFF42E6FF));
            int botCol = assembling ? 0xFF28B8E0 : (voxelMode ? 0xFF1590A8 : 0xFF0A6B88);
            g.fillGradient(x, surface, x + BAR_W, y + h, topCol, botCol);
            // 顶部灵能液面高光
            g.fill(x, surface, x + BAR_W, Math.min(y + h, surface + 1), voxelMode ? 0xFFFFF4C8 : 0xFFE6FFFF);
        }

        // 16 / 32 / 48 刻度线
        for (int k = 1; k <= 3; k++) {
            int ty = y + Math.round(h * (k / 4.0F));
            g.fill(x, ty, x + BAR_W, ty + 1, 0x66061218);
        }
    }

    private static int lerpColor(int a, int b, float t) {
        int aa = (a >>> 24) & 0xFF, ar = (a >>> 16) & 0xFF, ag = (a >>> 8) & 0xFF, ab = a & 0xFF;
        int ba = (b >>> 24) & 0xFF, br = (b >>> 16) & 0xFF, bg = (b >>> 8) & 0xFF, bb = b & 0xFF;
        return ((int) Mth.lerp(t, aa, ba) << 24)
                | ((int) Mth.lerp(t, ar, br) << 16)
                | ((int) Mth.lerp(t, ag, bg) << 8)
                | (int) Mth.lerp(t, ab, bb);
    }
}
