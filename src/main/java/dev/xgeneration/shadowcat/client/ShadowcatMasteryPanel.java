package dev.xgeneration.shadowcat.client;

import dev.xgeneration.XGeneration;
import dev.xgeneration.shadowcat.ShadowcatProgress;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.threetag.palladium.client.screen.power.ListPowerTab;
import net.threetag.palladium.client.screen.power.PowersScreen;
import net.threetag.palladium.event.PalladiumClientEvents;

@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class ShadowcatMasteryPanel {
    private static final ResourceLocation POWER = XGeneration.id("shadowcat");
    private static final String KEY = "gui.xgeneration.shadowcat.";
    private ShadowcatMasteryPanel() {}

    @SubscribeEvent
    public static void register(FMLClientSetupEvent event) {
        event.enqueueWork(() -> PalladiumClientEvents.RENDER_POWER_SCREEN.register(ShadowcatMasteryPanel::render));
    }

    private static void render(PowersScreen screen, GuiGraphics graphics, int mouseX, int mouseY,
                               float partialTick, ResourceLocation selectedPower) {
        if (!POWER.equals(selectedPower) || !(screen.selectedTab instanceof ListPowerTab) || screen.overlayScreen != null) return;
        var mc = Minecraft.getInstance();
        if (mc.player == null) return;
        int count = ShadowcatProgress.count(mc.player), max = ShadowcatProgress.REQUIRED;
        int level = count >= max ? 2 : 1;
        int x = (screen.width - PowersScreen.WINDOW_WIDTH) / 2 + PowersScreen.WINDOW_INSIDE_X + 7;
        int y = (screen.height - PowersScreen.WINDOW_HEIGHT) / 2 + PowersScreen.WINDOW_INSIDE_Y + PowersScreen.WINDOW_INSIDE_HEIGHT - 54;
        int w = PowersScreen.WINDOW_INSIDE_WIDTH - 14;
        graphics.fill(x, y, x+w, y+49, 0xff806c9f);
        graphics.fill(x+1, y+1, x+w-1, y+48, 0xf0262035);
        line(graphics, mc.font, Component.translatable(KEY+"mastery", level), x+8, y+6, w-16, 0xffffe19a);
        graphics.fill(x+8, y+17, x+w-8, y+18, 0xff655879);
        line(graphics, mc.font, Component.translatable(KEY+"sites", count, max), x+8, y+21, w-16, 0xffeee7ff);
        line(graphics, mc.font, Component.translatable(KEY+(level == 2 ? "unlocked" : "goal")), x+8, y+35, w-16, level == 2 ? 0xffccf2c7 : 0xffc8bdd8);
    }

    private static void line(GuiGraphics g, Font font, Component text, int x, int y, int width, int color) {
        float scale = Math.min(1f, (float)width / Math.max(1, font.width(text)));
        var pose = g.pose();
        pose.pushPose();
        pose.translate(x,y,0);
        pose.scale(scale,scale,1);
        g.drawString(font,text,0,0,color,false);
        pose.popPose();
    }
}
