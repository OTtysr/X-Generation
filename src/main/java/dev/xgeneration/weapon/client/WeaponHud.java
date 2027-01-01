package dev.xgeneration.weapon.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.xgeneration.HudEnergyAnchor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.util.Mth;
import net.threetag.palladium.PalladiumConfig;
import net.threetag.palladium.client.screen.AbilityBarRenderer;

/**
 * 四把枪械统一的 HUD 渲染器：动态准星、命中标记、准星下方换弹进度条，
 * 以及右侧统一位置/尺寸/边框的竖向弹药与热量指示条（复用 {@link HudEnergyAnchor#rightX}，不显示数字）。
 */
final class WeaponHud {
    private static final int BAR_H = 58;
    private static final int AMMO_W = 7;
    private static final int HEAT_W = 5;
    private static final int HEAT_GAP = 3;
    /** 右侧技能栏（24px）与预留能量条通道（约 16px + 间距）总留白，使子弹条位于能量条左侧而不贴技能栏。 */
    private static final int RIGHT_WITH_ENERGY_INSET = 46;
    /** 无右侧技能栏时仍为右侧能量条预留的留白。 */
    private static final int SOLO_ENERGY_INSET = 22;
    private static final int FRAME_BG = 0xAA0C0F14;
    private static final int FRAME_RIM = 0xCC2A313D;
    private static final int TRACK_BG = 0xD8151922;
    private static final int EMPTY_SEG = 0x36FFFFFF;

    private WeaponHud() {
    }

    /** 统一动态准星：散布越大间隙越大，带阴影与中心点。 */
    static void drawCrosshair(GuiGraphics g, int gap, int arm, int color) {
        int cx = g.guiWidth() / 2;
        int cy = g.guiHeight() / 2;
        int shadow = 0x70000000;
        rect(g, cx - 1, cy - gap - arm - 1, cx + 1, cy - gap + 1, shadow);
        rect(g, cx - 1, cy + gap - 1, cx + 1, cy + gap + arm + 1, shadow);
        rect(g, cx - gap - arm - 1, cy - 1, cx - gap + 1, cy + 1, shadow);
        rect(g, cx + gap - 1, cy - 1, cx + gap + arm + 1, cy + 1, shadow);
        rect(g, cx - 1, cy - gap - arm, cx, cy - gap, color);
        rect(g, cx, cy + gap, cx + 1, cy + gap + arm, color);
        rect(g, cx - gap - arm, cy - 1, cx - gap, cy, color);
        rect(g, cx + gap, cy, cx + gap + arm, cy + 1, color);
        rect(g, cx - 1, cy - 1, cx + 1, cy + 1, color);
    }

    /** 统一命中标记：白命中 / 金爆头 / 红击杀，12 刻内连续淡出并微扩。 */
    static void drawHitMarker(GuiGraphics g, double ageTicks, boolean kill, boolean headshot, int armLength) {
        if (ageTicks < 0.0 || ageTicks >= 12.0) return;
        int cx = g.guiWidth() / 2;
        int cy = g.guiHeight() / 2;
        int alpha = Mth.clamp((int) (255 * (1.0 - ageTicks / 14.0)), 0, 255);
        int rgb = kill ? 0xFF4545 : headshot ? 0xFFD24A : 0xFFFFFF;
        int color = (alpha << 24) | rgb;
        int inner = 3 + (int) Math.round(ageTicks * 0.25);
        PoseStack pose = g.pose();
        pose.pushPose();
        pose.translate(cx, cy, 0.0F);
        pose.mulPose(Axis.ZP.rotationDegrees(45.0F));
        rect(g, -inner - armLength, -1, -inner, 1, color);
        rect(g, inner, -1, inner + armLength, 1, color);
        rect(g, -1, -inner - armLength, 1, -inner, color);
        rect(g, -1, inner, 1, inner + armLength, color);
        pose.popPose();
    }

    /** 统一换弹进度条：始终居中显示在准星正下方，只用填充表达进度。 */
    static void drawReloadBar(GuiGraphics g, float progress, int fillColor) {
        float p = Mth.clamp(progress, 0.0F, 1.0F);
        int cx = g.guiWidth() / 2;
        int cy = g.guiHeight() / 2;
        int barW = 42;
        int x = cx - barW / 2;
        int y = cy + 20;
        rect(g, x - 1, y - 1, x + barW + 1, y + 3, 0x99000000);
        rect(g, x, y, x + barW, y + 2, 0x33FFFFFF);
        rect(g, x, y, x + Math.round(barW * p), y + 2, fillColor);
    }

    /**
     * 右侧统一分段竖向弹匣条（用于沙鹰 7 发、霰弹枪 6 发）：
     * 与高容量竖条共享同一纵坐标、高度、宽度与边框风格，每格代表 1 发子弹。
     */
    static void drawSegmentedAmmoBar(GuiGraphics g, int ammo, int maxAmmo, int topColor, int bottomColor) {
        if (maxAmmo <= 0) return;
        int width = g.guiWidth();
        int height = g.guiHeight();
        int top = anchorTop(height);
        int outerW = AMMO_W + 2;
        int left = anchorLeft(width, height, top, outerW);
        drawSegments(g,left,top,ammo,maxAmmo,topColor,bottomColor);
    }

    static void drawDualAmmo(GuiGraphics g, int leftAmmo, int rightAmmo, int capacity) {
        int top = anchorTop(g.guiHeight());
        int width = 2*(AMMO_W+2) + HEAT_GAP;
        int x = anchorLeft(g.guiWidth(),g.guiHeight(),top,width);
        drawSegments(g,x,top,leftAmmo,capacity,0xFFE2F3FF,0xFF80B9E1);
        drawSegments(g,x+AMMO_W+2+HEAT_GAP,top,rightAmmo,capacity,0xFFFFE6A8,0xFFD49E3B);
    }

    private static void drawSegments(GuiGraphics g, int left, int top, int ammo, int maxAmmo, int topColor, int bottomColor) {
        int x = left + 1;
        drawFrame(g, left, top - 1, AMMO_W, BAR_H);
        int gap = 1;
        int usable = BAR_H - gap * (maxAmmo - 1);
        for (int i = 0; i < maxAmmo; i++) {
            int y0 = top + (usable * (maxAmmo - 1 - i)) / maxAmmo + (maxAmmo - 1 - i) * gap;
            int y1 = top + (usable * (maxAmmo - i)) / maxAmmo + (maxAmmo - 1 - i) * gap;
            if (y1 <= y0) y1 = y0 + 1;
            if (i < ammo) {
                g.fillGradient(x, y0, x + AMMO_W, y1, topColor, bottomColor);
                rect(g, x, y0, x + AMMO_W, y0 + 1, 0x55FFFFFF);
            } else {
                rect(g, x, y0, x + AMMO_W, y1, EMPTY_SEG);
            }
        }
    }

    /**
     * 右侧统一连续竖向弹匣条：
     * 与分段弹匣条同位同尺寸，用均匀刻度线划分容量区段。
     */
    static void drawContinuousAmmoBar(GuiGraphics g, int ammo, int maxAmmo, int divisions,
                                      int topColor, int bottomColor) {
        if (maxAmmo <= 0) return;
        int width = g.guiWidth();
        int height = g.guiHeight();
        int top = anchorTop(height);
        int outerW = AMMO_W + 2;
        int left = anchorLeft(width, height, top, outerW);
        drawContinuousBar(g, left + 1, top, AMMO_W, BAR_H,
            Mth.clamp(ammo / (float) maxAmmo, 0.0F, 1.0F), divisions, topColor, bottomColor, true);
    }

    /**
     * 右侧统一双竖条（用于加特林 120 发弹链 + 枪管热量）：
     * 左条与其余三把枪械弹匣条同位同高同宽，右条紧贴并列显示热量与过热警示。
     */
    static void drawAmmoAndHeatBars(GuiGraphics g, int ammo, int maxAmmo, int ammoDivisions,
                                    float heatFrac, int heatDivisions, int heatColor, boolean overheated) {
        if (maxAmmo <= 0) return;
        int width = g.guiWidth();
        int height = g.guiHeight();
        int top = anchorTop(height);
        int totalOuterW = (AMMO_W + 2) + HEAT_GAP + (HEAT_W + 2);
        int left = anchorLeft(width, height, top, totalOuterW);
        int ammoX = left + 1;
        int heatX = left + (AMMO_W + 2) + HEAT_GAP + 1;

        drawContinuousBar(g, ammoX, top, AMMO_W, BAR_H,
            Mth.clamp(ammo / (float) maxAmmo, 0.0F, 1.0F), ammoDivisions, 0xFFFFE6A8, 0xFFD49E3B, true);
        drawContinuousBar(g, heatX, top, HEAT_W, BAR_H,
            Mth.clamp(heatFrac, 0.0F, 1.0F), heatDivisions, heatColor, heatColor, !overheated);
    }

    private static int anchorTop(int screenHeight) {
        var mc = Minecraft.getInstance();
        var corner = PalladiumConfig.Client.ABILITY_BAR_POSITION.get();
        if (corner == AbilityBarRenderer.Position.BOTTOM_RIGHT && mc.screen instanceof ChatScreen) {
            corner = AbilityBarRenderer.Position.TOP_RIGHT;
        }
        boolean topCorner = corner == AbilityBarRenderer.Position.TOP_LEFT
            || corner == AbilityBarRenderer.Position.TOP_RIGHT;
        return topCorner ? 30 : Math.max(24, screenHeight - 139);
    }

    private static int anchorLeft(int width, int height, int top, int outerW) {
        int legacyX = Math.max(4, width - RIGHT_WITH_ENERGY_INSET - outerW);
        int anchored = HudEnergyAnchor.rightX(width, height, top - 1, BAR_H + 2, outerW, legacyX);
        // 即使右侧技能栏隐藏或移到左侧，也保留能量条通道宽度，不紧贴屏幕边缘。
        int soloMax = Math.max(4, width - SOLO_ENERGY_INSET - outerW);
        return Math.min(anchored, soloMax);
    }

    private static void drawFrame(GuiGraphics g, int left, int top, int innerW, int innerH) {
        int right = left + innerW + 2;
        int bottom = top + innerH + 2;
        rect(g, left, top, right, bottom, FRAME_BG);
        rect(g, left, top, right, top + 1, FRAME_RIM);
        rect(g, left, bottom - 1, right, bottom, FRAME_RIM);
        rect(g, left, top, left + 1, bottom, FRAME_RIM);
        rect(g, right - 1, top, right, bottom, FRAME_RIM);
        rect(g, left + 1, top + 1, right - 1, bottom - 1, TRACK_BG);
    }

    private static void drawContinuousBar(GuiGraphics g, int x, int top, int w, int h, float frac,
                                          int divisions, int topColor, int bottomColor, boolean capHighlight) {
        drawFrame(g, x - 1, top - 1, w, h);
        int fill = Math.round(h * frac);
        if (fill > 0) {
            int y0 = top + h - fill;
            g.fillGradient(x, y0, x + w, top + h, topColor, bottomColor);
            if (capHighlight) rect(g, x, y0, x + w, y0 + 1, 0x66FFFFFF);
        }
        for (int i = 1; i < divisions; i++) {
            int ty = top + Math.round(h * i / (float) divisions);
            rect(g, x, ty, x + w, ty + 1, 0x77000000);
        }
    }

    private static void rect(GuiGraphics g, int x1, int y1, int x2, int y2, int color) {
        if (x2 <= x1 || y2 <= y1) return;
        g.fill(x1, y1, x2, y2, color);
    }
}
