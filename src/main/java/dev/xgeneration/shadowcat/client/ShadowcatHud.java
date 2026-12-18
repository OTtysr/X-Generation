package dev.xgeneration.shadowcat.client;

import dev.xgeneration.HudEnergyAnchor;
import dev.xgeneration.XGeneration;
import dev.xgeneration.shadowcat.Shadowcat;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.PalladiumConfig;
import net.threetag.palladium.client.screen.AbilityBarRenderer;

/** Phase energy beside the skill bar, not over the aiming reticle. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class ShadowcatHud {
    private static final int TROUGH_WIDTH = 6;

    private ShadowcatHud() {}

    @SubscribeEvent
    public static void render(RenderGuiOverlayEvent.Post event) {
        if (event.getOverlay() != VanillaGuiOverlay.HOTBAR.type()) return;
        var mc = Minecraft.getInstance();
        var player = mc.player;
        if (player == null || mc.level == null || !player.isAlive() || player.isSpectator()
                || mc.options.hideGui || mc.screen != null || !Shadowcat.powered(player)) return;

        final int max = Shadowcat.maxEnergy(player);
        final int energy = Mth.clamp(Shadowcat.energy(player), 0, max);
        if (energy == max && !Shadowcat.active(player)) return;

        var corner = PalladiumConfig.Client.ABILITY_BAR_POSITION.get();
        if (corner == AbilityBarRenderer.Position.HIDDEN) return;
        boolean onLeft = corner == AbilityBarRenderer.Position.BOTTOM_LEFT
                || corner == AbilityBarRenderer.Position.TOP_LEFT;
        boolean atTop = corner == AbilityBarRenderer.Position.TOP_LEFT
                || corner == AbilityBarRenderer.Position.TOP_RIGHT;

        int sw = event.getWindow().getGuiScaledWidth();
        int sh = event.getWindow().getGuiScaledHeight();
        int height = Math.min(77, sh - 52);
        if (height < 10) return;
        int y = atTop ? 30 : sh - 29 - height;
        int x = onLeft ? 27 : HudEnergyAnchor.rightX(sw, sh, y, height, TROUGH_WIDTH, sw - 33);
        int bottom = y + height;
        var gui = event.getGuiGraphics();

        boolean low = energy > 0 && energy < 15;
        int head = low ? 0xFFF5A6C1 : 0xFFF0E4FF;
        int base = low ? 0xFF8F437E : 0xFF7053BB;
        gui.fill(x - 1, y - 1, x + TROUGH_WIDTH + 1, bottom + 1, 0xDD756689);
        gui.fill(x, y, x + TROUGH_WIDTH, bottom, 0xE022192E);
        if (energy > 0) {
            int filled = Math.max(1, Math.round(height * (energy / (float) max)));
            int fillTop = bottom - filled;
            gui.fillGradient(x, fillTop, x + TROUGH_WIDTH, bottom, head, base);
            gui.fill(x, fillTop, x + TROUGH_WIDTH, fillTop + 1, head);
        }

        String value = energy + "/" + max;
        int labelX = onLeft ? x + TROUGH_WIDTH + 3 : x - 3 - mc.font.width(value);
        gui.drawString(mc.font, value, labelX, bottom - 9, energy < 15 ? 0xFFF0A7C7 : 0xFFE3D7FF, true);
    }
}
