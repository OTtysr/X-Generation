package dev.xgeneration.mistersinister.client;

import dev.xgeneration.XGeneration;
import dev.xgeneration.mistersinister.MisterSinister;
import java.util.Arrays;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** 左上角肢体状态面板。 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class MisterSinisterClient {
    private static final int PANEL_WIDTH = 118;
    private static final int ROW_HEIGHT = 11;
    private static final float[] HP = new float[MisterSinister.Limb.values().length];

    static {
        Arrays.fill(HP, MisterSinister.MAX_LIMB_HP);
    }

    private MisterSinisterClient() {}

    public static void accept(float[] hp) {
        for (int i = 0; i < HP.length && i < hp.length; i++) HP[i] = hp[i];
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        Arrays.fill(HP, MisterSinister.MAX_LIMB_HP);
    }

    @SubscribeEvent
    public static void render(RenderGuiOverlayEvent.Post event) {
        if (event.getOverlay() != VanillaGuiOverlay.HOTBAR.type()) return;
        var mc = Minecraft.getInstance();
        var player = mc.player;
        if (player == null || mc.level == null || !player.isAlive() || player.isSpectator()
                || mc.options.hideGui || mc.screen != null) return;
        if (!MisterSinister.powered(player)) return;
        var g = event.getGuiGraphics();
        var font = mc.font;
        MisterSinister.Limb[] limbs = MisterSinister.Limb.values();
        int x = 6, y = 6, pad = 3;
        int height = pad * 2 + limbs.length * ROW_HEIGHT;
        g.fill(x, y, x + PANEL_WIDTH, y + height, 0xC0101418);
        g.fill(x, y, x + PANEL_WIDTH, y + 1, 0xFF3A5A4C);
        for (int i = 0; i < limbs.length; i++) {
            MisterSinister.Limb limb = limbs[i];
            float hp = Math.max(0f, Math.min(limb.max(), HP[i]));
            float ratio = hp / limb.max();
            int color = ratio > 0.5f ? 0xFF7CE38B : ratio > 0.25f ? 0xFFF2D06B : 0xFFFF6B6B;
            int rowY = y + pad + i * ROW_HEIGHT;
            g.drawString(font, Component.translatable(limb.translationKey()), x + 4, rowY + 2, 0xFFE6E6E6, true);
            int barX = x + 38, barY = rowY + 3, barW = 46, barH = 5;
            g.fill(barX - 1, barY - 1, barX + barW + 1, barY + barH + 1, 0xFF0A0C0E);
            g.fill(barX, barY, barX + barW, barY + barH, 0xFF2A2F33);
            int filled = Math.round(barW * ratio);
            if (filled > 0) g.fill(barX, barY, barX + filled, barY + barH, color);
            String value = Math.round(hp) + "/" + Math.round(limb.max());
            g.drawString(font, value, x + PANEL_WIDTH - 4 - font.width(value), rowY + 2, color, true);
        }
    }
}