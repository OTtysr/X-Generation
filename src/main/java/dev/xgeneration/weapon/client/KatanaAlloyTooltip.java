package dev.xgeneration.weapon.client;

import dev.xgeneration.XGeneration;
import dev.xgeneration.weapon.DeadpoolKatana;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientTooltipComponentFactoriesEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = XGeneration.ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public record KatanaAlloyTooltip(ItemStack icon, Component text) implements ClientTooltipComponent {
    @SubscribeEvent
    public static void register(RegisterClientTooltipComponentFactoriesEvent event) {
        event.register(DeadpoolKatana.AlloyTooltip.class, data -> new KatanaAlloyTooltip(
            new ItemStack(data.material()), Component.translatable("tooltip.xgeneration.katana.alloy", data.material().getDescription())));
    }

    @Override public int getWidth(Font font) { return 19 + font.width(text); }
    @Override public int getHeight() { return 17; }

    @Override
    public void renderImage(Font font, int x, int y, GuiGraphics graphics) {
        graphics.renderItem(icon, x, y);
        graphics.drawString(font, text, x + 19, y + 4, 0xffffff);
    }
}
