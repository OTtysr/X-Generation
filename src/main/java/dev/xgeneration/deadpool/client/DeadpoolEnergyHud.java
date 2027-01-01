package dev.xgeneration.deadpool.client;

import dev.xgeneration.HudEnergyAnchor;
import dev.xgeneration.XGeneration;
import dev.xgeneration.deadpool.Deadpool;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.PalladiumConfig;
import net.threetag.palladium.client.screen.AbilityBarRenderer.Position;

/**
 * 死侍自愈能量右侧竖向 HUD 条（复刻项目统一的右侧动态锚点 {@link HudEnergyAnchor#rightX}）。
 *
 * <p>位于右侧 Palladium 技能栏与武器子弹条之间预留的能量条通道内，仅通过红黑战衣配色、填充高度、
 * 25% 刻度线与快修消耗脉动表达进度，不显示数值或百分比。
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class DeadpoolEnergyHud {
    private static final int BAR_W = 5;
    private static float targetEnergy = Deadpool.MAX_ENERGY;
    private static float displayEnergy = Deadpool.MAX_ENERGY;
    private static boolean draining;
    private static int downedState = Deadpool.DOWNED_NONE;
    private static long lastFrameNanos;

    private DeadpoolEnergyHud() {}

    static void accept(int entityId, float energy, boolean activeFastHeal, int syncedDownedState) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.player.getId() != entityId) return;
        targetEnergy = Mth.clamp(energy, 0.0F, Deadpool.MAX_ENERGY);
        draining = activeFastHeal || syncedDownedState == Deadpool.DOWNED_HEALING;
        downedState = syncedDownedState;
    }

    static void clear() {
        targetEnergy = Deadpool.MAX_ENERGY;
        displayEnergy = Deadpool.MAX_ENERGY;
        draining = false;
        downedState = Deadpool.DOWNED_NONE;
        lastFrameNanos = 0L;
    }

    /** 供自动化测试读取当前客户端同步能量。 */
    public static float qaEnergy() {
        return targetEnergy;
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut ignored) {
        clear();
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        var player = Minecraft.getInstance().player;
        if (player == null || !Deadpool.usesLimbRecovery(player)) {
            clear();
        }
    }

    @SubscribeEvent
    public static void render(RenderGuiOverlayEvent.Post event) {
        if (event.getOverlay() != VanillaGuiOverlay.HOTBAR.type()) return;
        var mc = Minecraft.getInstance();
        var player = mc.player;
        if (player == null || mc.level == null || !player.isAlive() || player.isSpectator()
            || mc.options.hideGui || mc.screen != null && !(mc.screen instanceof ChatScreen)) {
            return;
        }
        if (!Deadpool.usesLimbRecovery(player)) return;
        var pos = PalladiumConfig.Client.ABILITY_BAR_POSITION.get();
        if (pos == Position.HIDDEN) return;
        if (pos == Position.BOTTOM_RIGHT && mc.screen instanceof ChatScreen) {
            pos = Position.TOP_RIGHT;
        }

        // 帧率无关平滑过渡，让消耗与回充在 60/144Hz 下都顺滑连贯。
        long now = System.nanoTime();
        float dt = lastFrameNanos == 0L ? 0.016F : Mth.clamp((now - lastFrameNanos) / 1_000_000_000.0F, 0.0F, 0.05F);
        lastFrameNanos = now;
        displayEnergy = Mth.lerp(1.0F - (float) Math.exp(-16.0F * dt), displayEnergy, targetEnergy);
        if (Math.abs(displayEnergy - targetEnergy) < 0.05F) displayEnergy = targetEnergy;

        boolean top = pos == Position.TOP_LEFT || pos == Position.TOP_RIGHT;
        int sw = event.getWindow().getGuiScaledWidth();
        int sh = event.getWindow().getGuiScaledHeight();
        int h = Math.min(110, sh - 58);
        if (h < 10) return;
        int y = top ? 29 : sh - 27 - h;
        // 与 FangEnergyHud 同通道（sw - 34），恰在右侧技能栏（sw - 24）与子弹条（sw - 46）之间。
        int left = HudEnergyAnchor.rightX(sw, sh, y - 1, h + 2, BAR_W + 2, sw - 34);
        int x = left + 1;

        float frac = Mth.clamp(displayEnergy / Deadpool.MAX_ENERGY, 0.0F, 1.0F);
        boolean recharging = downedState == Deadpool.DOWNED_RECHARGING;
        boolean low = displayEnergy < Deadpool.MIN_FAST_HEAL_ENERGY && !recharging;
        float tAge = player.tickCount + mc.getFrameTime();
        float pulse = (draining || recharging) ? (0.5F + 0.5F * Mth.sin(tAge * (recharging ? 0.35F : 0.65F))) : 0.0F;
        int frameColor = recharging ? lerpColor(0xDD9E5238, 0xEEFFBE78, pulse)
            : (draining ? lerpColor(0xDD8C222C, 0xEEFF5E6A, pulse)
            : (low ? 0xCC502026 : 0xDD7B2028));

        GuiGraphics g = event.getGuiGraphics();
        g.fill(left, y - 1, x + BAR_W + 1, y + h + 1, frameColor);
        g.fill(x, y, x + BAR_W, y + h, 0xEA1E0E12);

        if (frac > 0.002F) {
            int filled = Math.max(1, Math.round(h * frac));
            int surface = y + h - filled;
            int topCol = recharging ? lerpColor(0xFFFF7A52, 0xFFFFC97A, pulse)
                : (draining ? lerpColor(0xFFFF4D58, 0xFFFF8F98, pulse) : 0xFFFF4B56);
            int botCol = low ? 0xFF70141C : (recharging ? 0xFFB83524 : 0xFF9C1420);
            g.fillGradient(x, surface, x + BAR_W, y + h, topCol, botCol);
            g.fill(x, surface, x + BAR_W, surface + 1,
                recharging ? 0xFFFFE5B4 : (draining ? 0xFFFFC9CE : 0xFFFF9AA2));
        }

        // 4 等分细刻度线，清晰标示余量比例而不显示数字。
        for (int i = 1; i < 4; i++) {
            int ty = y + Math.round(h * i / 4.0F);
            g.fill(x, ty, x + BAR_W, ty + 1, 0x66000000);
        }
    }

    private static int lerpColor(int a, int b, float t) {
        int aa = (a >>> 24) & 0xFF, ar = (a >>> 16) & 0xFF, ag = (a >>> 8) & 0xFF, ab = a & 0xFF;
        int ba = (b >>> 24) & 0xFF, br = (b >>> 16) & 0xFF, bg = (b >>> 8) & 0xFF, bb = b & 0xFF;
        return (Math.round(Mth.lerp(t, aa, ba)) << 24)
            | (Math.round(Mth.lerp(t, ar, br)) << 16)
            | (Math.round(Mth.lerp(t, ag, bg)) << 8)
            | Math.round(Mth.lerp(t, ab, bb));
    }
}
