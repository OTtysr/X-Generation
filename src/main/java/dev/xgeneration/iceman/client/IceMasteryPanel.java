package dev.xgeneration.iceman.client;

import dev.xgeneration.XGeneration;
import dev.xgeneration.iceman.IceStatus;
import dev.xgeneration.iceman.Iceman;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.threetag.palladium.client.screen.power.ListPowerTab;
import net.threetag.palladium.client.screen.power.PowersScreen;
import net.threetag.palladium.event.PalladiumClientEvents;

/** Progress below Iceman's two native list entries, only while his Powers tab is selected. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class IceMasteryPanel {
    private static final String KEY = "gui.xgeneration.iceman.";
    private static final int INSET = 7, HEIGHT = 89;
    private static final int PANEL = 0xF0182939, FRAME = 0xFF527592, LINE = 0xFF324D63;
    private static final int TITLE = 0xFFDDF3FF, NOTE = 0xFFC7DFEC, LOCKED = 0xFF9DB3C3;
    private static final int ACTIVE = 0xFF90D9F2, COMPLETE = 0xFF9DE6D1;

    private IceMasteryPanel() {}

    @SubscribeEvent
    public static void register(FMLClientSetupEvent event) {
        event.enqueueWork(() -> PalladiumClientEvents.RENDER_POWER_SCREEN.register(IceMasteryPanel::render));
    }

    private static void render(PowersScreen screen, GuiGraphics graphics, int mouseX, int mouseY,
                               float partial, ResourceLocation selectedPower) {
        if (!Iceman.ID.equals(selectedPower) || !(screen.selectedTab instanceof ListPowerTab)
                || screen.overlayScreen != null) return;
        var minecraft = Minecraft.getInstance();
        var player = minecraft.player;
        if (player == null || !Iceman.powered(player)) return;
        int level = Iceman.level(player);
        int windowX = (screen.width - PowersScreen.WINDOW_WIDTH) / 2;
        int windowY = (screen.height - PowersScreen.WINDOW_HEIGHT) / 2;
        int width = PowersScreen.WINDOW_INSIDE_WIDTH - 2 * INSET;
        int x = windowX + PowersScreen.WINDOW_INSIDE_X + INSET;
        int y = windowY + PowersScreen.WINDOW_INSIDE_Y + PowersScreen.WINDOW_INSIDE_HEIGHT - HEIGHT - 5;
        graphics.fill(x, y, x + width, y + HEIGHT, FRAME);
        graphics.fill(x + 1, y + 1, x + width - 1, y + HEIGHT - 1, PANEL);
        graphics.fill(x + 7, y + 20, x + width - 7, y + 21, LINE);

        Font font = minecraft.font;
        text(graphics, font, Component.translatable(KEY + "progress", level), x + 9, y + 7, width - 18, TITLE);
        text(graphics, font, Component.literal("Lv. 2"), x + 9, y + 24, width - 18, level >= 2 ? COMPLETE : ACTIVE);
        row(graphics, font, "trail", IceStatus.clientTrailSteps(), Iceman.TRAIL_MASTERY, x, y + 35, width, true);
        row(graphics, font, "blocked", IceStatus.clientProjectileBlocked() ? 1 : 0, 1, x, y + 45, width, true);
        var next = Component.literal("Lv. 3");
        if (level >= 3) next.append("  ·  ").append(Component.translatable(KEY + "complete"));
        text(graphics, font, next, x + 9, y + 57, width - 18, level >= 3 ? COMPLETE : level == 2 ? ACTIVE : LOCKED);
        row(graphics, font, "projectiles", IceStatus.clientMasteryProjectiles(), Iceman.ELITE_PROJECTILE_MASTERY,
                x, y + 68, width, level >= 2);
        row(graphics, font, "frozen_targets", IceStatus.clientMasteryFrozenTargets(), Iceman.ELITE_SHELL_MASTERY,
                x, y + 78, width, level >= 2);
    }

    private static void row(GuiGraphics graphics, Font font, String key, int value, int total,
                            int x, int y, int width, boolean active) {
        int count = Mth.clamp(value, 0, total);
        int accent = count >= total ? COMPLETE : active ? ACTIVE : LOCKED;
        graphics.fill(x + 10, y + 2, x + 15, y + 7, FRAME);
        graphics.fill(x + 11, y + 3, x + 14, y + 6, PANEL);
        if (count > 0) {
            int fill = Math.max(1, Math.round(count * 3f / total));
            graphics.fill(x + 11, y + 6 - fill, x + 14, y + 6, accent);
        }
        text(graphics, font, Component.translatable(KEY + key, count, total), x + 20, y,
                width - 29, count >= total ? COMPLETE : active ? NOTE : LOCKED);
    }

    private static void text(GuiGraphics graphics, Font font, Component value,
                             int x, int y, int width, int color) {
        int measured = font.width(value);
        if (measured <= width) {
            graphics.drawString(font, value, x, y, color, false);
            return;
        }
        // Keep localized lines within the panel without truncating the final count.
        float scale = (float) width / measured;
        var pose = graphics.pose();
        pose.pushPose();
        pose.translate(x, y, 0);
        pose.scale(scale, scale, 1);
        graphics.drawString(font, value, 0, 0, color, false);
        pose.popPose();
    }
}
