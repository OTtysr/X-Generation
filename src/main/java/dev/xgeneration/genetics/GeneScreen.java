package dev.xgeneration.genetics;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.math.Axis;
import dev.xgeneration.XGeneration;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.threetag.palladium.util.context.DataContext;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

@Mod.EventBusSubscriber(modid = XGeneration.ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class GeneScreen extends AbstractContainerScreen<Genetics.GeneMenu> {
    // Frosted Acrylic Glass (translucent panels) + 100% opaque foreground controls/icons/text/models
    private static final int GLASS_OUTER_BORDER = 0x8A9AA8B8;
    private static final int GLASS_INNER_HIGHLIGHT = 0xCCFFFFFF;
    private static final int GLASS_TINT_TOP = 0x8AF4F7FB;
    private static final int GLASS_TINT_BOTTOM = 0x9EE6ECF4;
    private static final int GLASS_SHEEN_TOP = 0x26FFFFFF;
    private static final int GLASS_SHEEN_BOTTOM = 0x00FFFFFF;
    private static final int GLASS_DIVIDER = 0x60BDC8D4;

    private static final int CARD_BG = 0x76FFFFFF;
    private static final int CARD_HOVER = 0x96FFFFFF;
    private static final int CARD_SELECTED = 0xB0E6F3FC;
    private static final int CARD_BORDER = 0x90CBD5E0;
    private static final int PREVIEW_CARD_BG = 0x6AFFFFFF;
    private static final int PREVIEW_STAGE_BG = 0x50F8FAFD;

    // 100% opaque foreground colors
    private static final int ACCENT_BLUE = 0xFF0067C0;
    private static final int ACCENT_BLUE_HOVER = 0xFF005A9E;
    private static final int BTN_WHITE = 0xFFFFFFFF;
    private static final int BTN_WHITE_HOVER = 0xFFF2F5F8;
    private static final int BTN_WHITE_BORDER = 0xFFB8C4D0;
    private static final int BTN_DISABLED_BG = 0xFFDDE2E8;
    private static final int BTN_DISABLED_BORDER = 0xFFC5CDD6;
    private static final int BTN_DISABLED_TEXT = 0xFF7D8792;
    private static final int PILL_LOADED_BG = 0xFFE3F2FD;
    private static final int PILL_LOADED_BORDER = 0xFF90CAF9;
    private static final int SKILL_TILE_BG = 0xFFFFFFFF;
    private static final int SKILL_TILE_HOVER = 0xFFEBF4FC;
    private static final int SKILL_TILE_BORDER = 0xFFB8C4D0;
    private static final int TEXT_PRIMARY = 0xFF15191F;
    private static final int TEXT_MUTED = 0xFF4F5A66;
    private static final int COUNT_OK = 0xFF107C10;
    private static final int COUNT_MISSING = 0xFFC42B1C;
    private static final int CLOSE_HOVER = 0xFFC42B1C;

    private static final int LEFT_X = 12;
    private static final int LEFT_W = 192;
    private static final int SLOT_Y = 37;
    private static final int SLOT_W = 93;
    private static final int SLOT_H = 26;
    private static final int SLOT_GAP = 6;
    private static final int LIST_Y = 69;
    private static final int LIST_H = 121;
    private static final int CARD_H = 28;
    private static final int CARD_STEP = 31;
    private static final int BTN_Y = 204;
    private static final int BTN_H = 20;

    private static final int RIGHT_X = 212;
    private static final int RIGHT_W = 152;
    private static final int PREVIEW_Y = 37;
    private static final int PREVIEW_H = 187;
    private static final int PREVIEW_STAGE_H = 56;
    private static final int SKILL_SIZE = 16;
    private static final int SKILL_GAP = 2;
    private static final int SKILL_Y = PREVIEW_Y + PREVIEW_STAGE_H + 30;

    private static final float DEFAULT_YAW = 142.0f;
    private static final float DEFAULT_PITCH = -30.0f;

    private static TextureTarget blurStep1;
    private static TextureTarget blurStep2;
    private static ResourceLocation acrylicNoiseTex;

    private int selectedBay;
    private int previewIndex;
    private int formIndex;
    private float scrollOffset;
    private float previewYaw = DEFAULT_YAW;
    private float previewPitch = DEFAULT_PITCH;
    private boolean draggingPreview;
    private long lastStageClickMs;

    public GeneScreen(Genetics.GeneMenu menu, Inventory inv, Component title) {
        super(menu, inv, title);
        imageWidth = 376;
        imageHeight = 236;
        titleLabelX = 12;
        titleLabelY = 6;
    }

    @SubscribeEvent
    public static void setup(FMLClientSetupEvent e) {
        e.enqueueWork(() -> MenuScreens.register(Genetics.MENU.get(), GeneScreen::new));
    }

    private static ResourceLocation noiseTexture() {
        if (acrylicNoiseTex == null) {
            int size = 64;
            NativeImage img = new NativeImage(NativeImage.Format.RGBA, size, size, false);
            Random rng = new Random(0x5847454EL);
            for (int py = 0; py < size; py++) {
                for (int px = 0; px < size; px++) {
                    int lum = rng.nextBoolean() ? 255 : 212;
                    int alpha = 7 + rng.nextInt(12);
                    int abgr = (alpha << 24) | (lum << 16) | (lum << 8) | lum;
                    img.setPixelRGBA(px, py, abgr);
                }
            }
            acrylicNoiseTex = Minecraft.getInstance().getTextureManager().register("xgeneration_acrylic_noise", new DynamicTexture(img));
        }
        return acrylicNoiseTex;
    }

    private static TextureTarget ensureTarget(TextureTarget target, int w, int h) {
        if (target == null || target.width != w || target.height != h) {
            if (target != null) target.destroyBuffers();
            target = new TextureTarget(w, h, false, Minecraft.ON_OSX);
        }
        target.setFilterMode(GL11.GL_LINEAR);
        RenderSystem.bindTexture(target.getColorTextureId());
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        return target;
    }

    private static void renderFrostedBackdrop(GuiGraphics g, int x, int y, int w, int h) {
        var minecraft = Minecraft.getInstance();
        int screenWidth = g.guiWidth(), screenHeight = g.guiHeight();
        if (minecraft == null || screenWidth <= 0 || screenHeight <= 0) return;
        RenderTarget main = minecraft.getMainRenderTarget();
        int mw = main.width;
        int mh = main.height;
        if (mw <= 0 || mh <= 0) return;

        g.flush();

        int w1 = Math.max(2, mw / 5);
        int h1 = Math.max(2, mh / 5);
        int w2 = Math.max(2, mw / 14);
        int h2 = Math.max(2, mh / 14);
        blurStep1 = ensureTarget(blurStep1, w1, h1);
        blurStep2 = ensureTarget(blurStep2, w2, h2);

        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, main.frameBufferId);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, blurStep1.frameBufferId);
        GL30.glBlitFramebuffer(0, 0, mw, mh, 0, 0, w1, h1, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_LINEAR);

        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, blurStep1.frameBufferId);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, blurStep2.frameBufferId);
        GL30.glBlitFramebuffer(0, 0, w1, h1, 0, 0, w2, h2, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_LINEAR);

        main.bindWrite(false);
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, main.frameBufferId);

        g.fill(0, 0, screenWidth, screenHeight, 0x26000000);
        g.flush();

        int ix0 = x + 1, iy0 = y + 1, ix1 = x + w - 1, iy1 = y + h - 1;
        float u0 = (float) ix0 / (float) screenWidth;
        float u1 = (float) ix1 / (float) screenWidth;
        float v0 = 1.0f - (float) iy0 / (float) screenHeight;
        float v1 = 1.0f - (float) iy1 / (float) screenHeight;
        float du = 0.75f / (float) w2;
        float dv = 0.75f / (float) h2;

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableDepthTest();
        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.setShaderTexture(0, blurStep2.getColorTextureId());
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

        Matrix4f mat = g.pose().last().pose();
        blitBlurQuad(mat, ix0, iy0, ix1, iy1, u0, v0, u1, v1, 1.0f);
        blitBlurQuad(mat, ix0, iy0, ix1, iy1, u0 - du, v0 - dv, u1 - du, v1 - dv, 0.28f);
        blitBlurQuad(mat, ix0, iy0, ix1, iy1, u0 + du, v0 - dv, u1 + du, v1 - dv, 0.25f);
        blitBlurQuad(mat, ix0, iy0, ix1, iy1, u0 - du, v0 + dv, u1 - du, v1 + dv, 0.22f);
        blitBlurQuad(mat, ix0, iy0, ix1, iy1, u0 + du, v0 + dv, u1 + du, v1 + dv, 0.20f);

        RenderSystem.setShaderTexture(0, noiseTexture());
        float nu = (ix1 - ix0) / 64.0f;
        float nv = (iy1 - iy0) / 64.0f;
        blitBlurQuad(mat, ix0, iy0, ix1, iy1, 0.0f, 0.0f, nu, nv, 1.0f);

        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        RenderSystem.enableDepthTest();
    }

    private static void blitBlurQuad(Matrix4f mat, int x0, int y0, int x1, int y1,
                                     float u0, float v0, float u1, float v1, float alpha) {
        var buf = Tesselator.getInstance().getBuilder();
        buf.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        buf.vertex(mat, x0, y1, 0).uv(u0, v1).color(1f, 1f, 1f, alpha).endVertex();
        buf.vertex(mat, x1, y1, 0).uv(u1, v1).color(1f, 1f, 1f, alpha).endVertex();
        buf.vertex(mat, x1, y0, 0).uv(u1, v0).color(1f, 1f, 1f, alpha).endVertex();
        buf.vertex(mat, x0, y0, 0).uv(u0, v0).color(1f, 1f, 1f, alpha).endVertex();
        BufferUploader.drawWithShader(buf.end());
    }

    private ItemStack cell(int i) {
        return menu.getSlot(i).getItem();
    }

    private void send(int action, int bayIndex) {
        if (minecraft != null && minecraft.gameMode != null) {
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, 2 * action + bayIndex);
        }
    }

    private void clickSound() {
        if (minecraft != null) {
            minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f));
        }
    }

    private int maxScroll() {
        int contentH = Math.max(0, Genetics.PROFILES.size() * CARD_STEP - (CARD_STEP - CARD_H));
        return Math.max(0, contentH - LIST_H);
    }

    private boolean isRotated() {
        return Math.abs(previewYaw - DEFAULT_YAW) > 0.5f || Math.abs(previewPitch - DEFAULT_PITCH) > 0.5f;
    }

    private void resetPreviewAngle() {
        previewYaw = DEFAULT_YAW;
        previewPitch = DEFAULT_PITCH;
    }

    private void selectProfile(int index) {
        if (index < 0 || index >= Genetics.PROFILES.size()) return;
        if (previewIndex != index) {
            previewIndex = index;
            formIndex = 0;
            resetPreviewAngle();
        }
    }

    private List<GeneGuiCatalog.FormVariant> currentForms() {
        return GeneGuiCatalog.forms(Genetics.PROFILES.get(previewIndex));
    }

    private GeneGuiCatalog.FormVariant activeForm() {
        var forms = currentForms();
        return forms.get(Math.floorMod(formIndex, forms.size()));
    }

    @Override
    protected void init() {
        super.init();
        selectedBay = Genetics.LEFT_BAY;
        var stored = Genetics.Storage.sample(cell(Genetics.LEFT_BAY));
        int idx = stored != null ? Genetics.PROFILES.indexOf(stored) : -1;
        if (idx < 0 && minecraft != null && minecraft.player != null) {
            var active = Genetics.active(minecraft.player);
            if (active != null) idx = Genetics.PROFILES.indexOf(active);
        }
        previewIndex = idx >= 0 ? idx : Math.min(2, Genetics.PROFILES.size() - 1);
        formIndex = 0;
        scrollOffset = Mth.clamp(scrollOffset, 0, maxScroll());
        resetPreviewAngle();
    }

    private boolean isBlankStorage(int bayIndex) {
        var st = cell(bayIndex);
        return st.is(Genetics.STORAGE.get()) && Genetics.Storage.sample(st) == null;
    }

    private boolean needsReturnBay() {
        if (minecraft == null || minecraft.player == null) return false;
        var leftId = Genetics.Storage.sample(cell(Genetics.LEFT_BAY));
        var active = Genetics.active(minecraft.player);
        return leftId != null && active != null && !leftId.equals(active) && !isBlankStorage(Genetics.RIGHT_BAY);
    }

    private boolean canApply() {
        if (minecraft == null || minecraft.player == null) return false;
        var leftId = Genetics.Storage.sample(cell(Genetics.LEFT_BAY));
        var active = Genetics.active(minecraft.player);
        if (leftId == null || leftId.equals(active)) return false;
        return active == null || isBlankStorage(Genetics.RIGHT_BAY);
    }

    private boolean canExtract() {
        if (minecraft == null || minecraft.player == null) return false;
        return isBlankStorage(Genetics.RIGHT_BAY) && Genetics.active(minecraft.player) != null;
    }

    private GeneSurvey.Lineage lineageOf(int index) {
        return GeneSurvey.Lineage.of(Genetics.PROFILES.get(index));
    }

    private boolean canEncode(int i) {
        if (minecraft == null || minecraft.player == null) return false;
        var lineage = lineageOf(i);
        return lineage != null && Genetics.canCraft(minecraft.player, lineage, cell(Genetics.LEFT_BAY));
    }

    private static boolean hit(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private int formToggleWidth() {
        var forms = currentForms();
        if (forms.size() <= 1) return 0;
        var label = Component.translatable(activeForm().labelKey());
        return Math.max(30, font.width(label) + 12);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double delta) {
        if (maxScroll() > 0 && hit(mx, my, leftPos + LEFT_X, topPos + LIST_Y, LEFT_W, LIST_H)) {
            scrollOffset = Mth.clamp(scrollOffset - (float) delta * 18.0f, 0.0f, maxScroll());
            return true;
        }
        return super.mouseScrolled(mx, my, delta);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button == 0) {
            // Top-right Windows close button
            if (hit(mx, my, leftPos + imageWidth - 22, topPos + 1, 21, 18)) {
                clickSound();
                onClose();
                return true;
            }
            // Two storage bay slot cards
            for (int i = 0; i < 2; i++) {
                int sx = leftPos + LEFT_X + i * (SLOT_W + SLOT_GAP);
                int sy = topPos + SLOT_Y;
                if (hit(mx, my, sx, sy, SLOT_W, SLOT_H)) {
                    selectedBay = i;
                    if (hit(mx, my, leftPos + Genetics.GeneMenu.BAY_X + i * Genetics.GeneMenu.BAY_GAP,
                            topPos + Genetics.GeneMenu.BAY_Y, 16, 16)) {
                        return super.mouseClicked(mx, my, button);
                    }
                    var id = Genetics.Storage.sample(cell(i));
                    if (id != null) {
                        int idx = Genetics.PROFILES.indexOf(id);
                        if (idx >= 0) selectProfile(idx);
                    }
                    clickSound();
                    return true;
                }
            }
            // Scrollable X-Gene character cards
            int listW = maxScroll() > 0 ? LEFT_W - 5 : LEFT_W;
            if (hit(mx, my, leftPos + LEFT_X, topPos + LIST_Y, listW, LIST_H)) {
                for (int i = 0; i < Genetics.PROFILES.size(); i++) {
                    int cx = leftPos + LEFT_X;
                    int cy = topPos + LIST_Y + i * CARD_STEP - Math.round(scrollOffset);
                    if (hit(mx, my, cx, cy, listW, CARD_H)) {
                        int pillW = Math.max(30, font.width(Component.translatable("gui.xgeneration.storage.encode")) + 10);
                        boolean encodeBtn = canEncode(i) && hit(mx, my, cx + listW - pillW - 5, cy + 6, pillW, 16);
                        boolean alreadySelected = previewIndex == i;
                        selectProfile(i);
                        if (encodeBtn || (alreadySelected && canEncode(i))) {
                            send(i, Genetics.LEFT_BAY);
                        }
                        clickSound();
                        return true;
                    }
                }
            }
            // Bottom action buttons: Apply/Swap Gene (from Left Bay, returning current to Right Bay) / Store Active Gene (into Right Bay)
            if (hit(mx, my, leftPos + LEFT_X, topPos + BTN_Y, SLOT_W, BTN_H) && canApply()) {
                send(Genetics.ACTION_APPLY, Genetics.LEFT_BAY);
                clickSound();
                return true;
            }
            if (hit(mx, my, leftPos + LEFT_X + SLOT_W + SLOT_GAP, topPos + BTN_Y, SLOT_W, BTN_H) && canExtract()) {
                send(Genetics.ACTION_EXTRACT, Genetics.RIGHT_BAY);
                clickSound();
                return true;
            }
            // Right stage overlay buttons: reset angle & alternate form toggle
            int rx = leftPos + RIGHT_X;
            int ry = topPos + PREVIEW_Y;
            if (isRotated() && hit(mx, my, rx + 5, ry + 5, 16, 14)) {
                resetPreviewAngle();
                clickSound();
                return true;
            }
            int fw = formToggleWidth();
            if (fw > 0 && hit(mx, my, rx + RIGHT_W - fw - 5, ry + 5, fw, 14)) {
                formIndex = (formIndex + 1) % currentForms().size();
                clickSound();
                return true;
            }
            // Drag-to-rotate inside right character showcase stage (double-click resets to 45 deg)
            if (hit(mx, my, rx + 1, ry + 1, RIGHT_W - 2, PREVIEW_STAGE_H - 1)) {
                long now = System.currentTimeMillis();
                if (now - lastStageClickMs < 280L) {
                    resetPreviewAngle();
                    draggingPreview = false;
                    lastStageClickMs = 0L;
                    clickSound();
                } else {
                    draggingPreview = true;
                    lastStageClickMs = now;
                }
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (button == 0 && draggingPreview) {
            previewYaw = (previewYaw + (float) dx * 1.45f) % 360.0f;
            previewPitch = Mth.clamp(previewPitch - (float) dy * 0.65f, -48.0f, 15.0f);
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (button == 0 && draggingPreview) {
            draggingPreview = false;
            return true;
        }
        return super.mouseReleased(mx, my, button);
    }

    private int skillRowStartX(int count) {
        int totalW = count * SKILL_SIZE + Math.max(0, count - 1) * SKILL_GAP;
        return RIGHT_X + (RIGHT_W - totalW) / 2;
    }

    @Override
    protected void renderBg(GuiGraphics g, float partialTick, int mx, int my) {
        int x = leftPos;
        int y = topPos;

        drawGlassWindow(g, x, y, imageWidth, imageHeight, mx, my);

        // Left: two translucent frosted storage bay cards (Left = Target/Apply, Right = Return)
        boolean warnRight = needsReturnBay();
        for (int i = 0; i < 2; i++) {
            int sx = x + LEFT_X + i * (SLOT_W + SLOT_GAP);
            int sy = y + SLOT_Y;
            boolean sel = i == selectedBay;
            boolean hov = hit(mx, my, sx, sy, SLOT_W, SLOT_H);
            int bg = sel ? CARD_SELECTED : (hov ? CARD_HOVER : CARD_BG);
            int bd = (i == Genetics.RIGHT_BAY && warnRight) ? 0xFFD97706 : (sel ? ACCENT_BLUE : CARD_BORDER);
            drawRoundedPanel(g, sx, sy, SLOT_W, SLOT_H, bg, bd);

            var st = cell(i);
            g.fill(sx + 5, sy + 5, sx + 21, sy + 21, 0x406F8394);
            if (st.isEmpty()) {
                drawDashedBox(g, sx + 5, sy + 5, 16, 16, (i == Genetics.RIGHT_BAY && warnRight) ? 0xFFD97706 : 0xFFAEB9C5);
            }
        }

        // Left: scrollable translucent frosted X-Gene character cards (3D heads, item icons & pills are 100% opaque)
        var storedGene = Genetics.Storage.sample(cell(Genetics.LEFT_BAY));
        int maxScr = maxScroll();
        int listW = maxScr > 0 ? LEFT_W - 5 : LEFT_W;

        g.flush();
        g.enableScissor(x + LEFT_X, y + LIST_Y, x + LEFT_X + listW, y + LIST_Y + LIST_H);
        for (int i = 0; i < Genetics.PROFILES.size(); i++) {
            int cx = x + LEFT_X;
            int cy = y + LIST_Y + i * CARD_STEP - Math.round(scrollOffset);
            if (cy + CARD_H < y + LIST_Y || cy > y + LIST_Y + LIST_H) continue;

            boolean sel = i == previewIndex;
            boolean hov = hit(mx, my, x + LEFT_X, y + LIST_Y, listW, LIST_H) && hit(mx, my, cx, cy, listW, CARD_H);
            int bg = sel ? CARD_SELECTED : (hov ? CARD_HOVER : CARD_BG);
            int bd = sel ? ACCENT_BLUE : CARD_BORDER;
            drawRoundedPanel(g, cx, cy, listW, CARD_H, bg, bd);

            if (sel) {
                g.fill(cx + 2, cy + 6, cx + 4, cy + CARD_H - 6, ACCENT_BLUE);
            }

            // Opaque 45-degree isometric top-down 3D head-only icon
            renderIsometricHead(g, Genetics.PROFILES.get(i), cx + 19, cy + 14, 18.5f);

            // Opaque sample + primary + secondary material icons with live counts
            var lineage = lineageOf(i);
            if (lineage != null) {
                var status = GeneGuiCatalog.materials(minecraft != null ? minecraft.player : null, lineage);
                int ix = cx + 35;
                ix = renderMaterialBadge(g, GeneSurvey.sample(lineage), ix, cy + 15, status.sampleHave(), 1);
                ix = renderMaterialBadge(g, new ItemStack(lineage.primary), ix, cy + 15, status.primaryHave(), 2);
                renderMaterialBadge(g, new ItemStack(lineage.secondary), ix, cy + 15, status.secondaryHave(), 1);
            }

            // Opaque right-side encode / loaded pill buttons
            boolean craftable = canEncode(i);
            boolean isStored = Genetics.PROFILES.get(i).equals(storedGene);
            if (craftable) {
                int pillW = Math.max(30, font.width(Component.translatable("gui.xgeneration.storage.encode")) + 10);
                int bx = cx + listW - pillW - 5;
                int by = cy + 6;
                boolean bhov = hit(mx, my, x + LEFT_X, y + LIST_Y, listW, LIST_H) && hit(mx, my, bx, by, pillW, 16);
                int pillColor = bhov ? ACCENT_BLUE_HOVER : ACCENT_BLUE;
                drawRoundedPanel(g, bx, by, pillW, 16, pillColor, pillColor);
            } else if (isStored) {
                int pillW = Math.max(34, font.width(Component.translatable("gui.xgeneration.storage.encoded")) + 10);
                drawRoundedPanel(g, cx + listW - pillW - 5, cy + 7, pillW, 14, PILL_LOADED_BG, PILL_LOADED_BORDER);
            }
        }
        g.flush();
        g.disableScissor();

        // Minimal Windows 2px floating scrollbar pill (shown only when > 4 profiles exist)
        if (maxScr > 0) {
            int trackX = x + LEFT_X + LEFT_W - 2;
            int contentH = Genetics.PROFILES.size() * CARD_STEP - (CARD_STEP - CARD_H);
            int thumbH = Math.max(18, Math.round((float) LIST_H * LIST_H / contentH));
            int thumbY = y + LIST_Y + Math.round((LIST_H - thumbH) * (scrollOffset / maxScr));
            g.fill(trackX, y + LIST_Y, trackX + 2, y + LIST_Y + LIST_H, 0x26000000);
            g.fill(trackX, thumbY, trackX + 2, thumbY + thumbH, 0x995B6775);
        }

        // Left bottom buttons: 100% OPAQUE Apply Gene & Store Active Gene
        boolean applyOk = canApply();
        boolean applyHov = applyOk && hit(mx, my, x + LEFT_X, y + BTN_Y, SLOT_W, BTN_H);
        drawRoundedPanel(g, x + LEFT_X, y + BTN_Y, SLOT_W, BTN_H,
            applyOk ? (applyHov ? ACCENT_BLUE_HOVER : ACCENT_BLUE) : BTN_DISABLED_BG,
            applyOk ? (applyHov ? ACCENT_BLUE_HOVER : ACCENT_BLUE) : BTN_DISABLED_BORDER);

        boolean extractOk = canExtract();
        int ex = x + LEFT_X + SLOT_W + SLOT_GAP;
        boolean extractHov = extractOk && hit(mx, my, ex, y + BTN_Y, SLOT_W, BTN_H);
        drawRoundedPanel(g, ex, y + BTN_Y, SLOT_W, BTN_H,
            extractOk ? (extractHov ? BTN_WHITE_HOVER : BTN_WHITE) : BTN_DISABLED_BG,
            extractOk ? BTN_WHITE_BORDER : BTN_DISABLED_BORDER);

        // Right: translucent frosted glass showcase card + 100% OPAQUE 45-degree (or dragged) character model
        int rx = x + RIGHT_X;
        int ry = y + PREVIEW_Y;
        drawRoundedPanel(g, rx, ry, RIGHT_W, PREVIEW_H, PREVIEW_CARD_BG, CARD_BORDER);
        g.fill(rx + 1, ry + 1, rx + RIGHT_W - 1, ry + PREVIEW_STAGE_H, PREVIEW_STAGE_BG);
        g.fill(rx + 1, ry + PREVIEW_STAGE_H, rx + RIGHT_W - 1, ry + PREVIEW_STAGE_H + 1, GLASS_DIVIDER);

        // Subtle neutral floor shadow under character feet
        int scx = rx + RIGHT_W / 2;
        int scy = ry + PREVIEW_STAGE_H - 7;
        g.fill(scx - 18, scy - 2, scx + 18, scy + 3, 0x16000000);
        g.fill(scx - 12, scy - 4, scx + 12, scy + 5, 0x12000000);

        // 100% opaque full-body 3D character model
        renderIsometricCharacter(g, activeForm(), scx, ry + 29);

        // Minimal opaque reset-angle button (appears only when user rotated away from default 45 deg)
        if (isRotated()) {
            boolean rhov = hit(mx, my, rx + 5, ry + 5, 16, 14);
            drawRoundedPanel(g, rx + 5, ry + 5, 16, 14, rhov ? BTN_WHITE_HOVER : BTN_WHITE, rhov ? ACCENT_BLUE : BTN_WHITE_BORDER);
        }
        // Minimal opaque alternate-form toggle pill (only for multi-form profiles like Phoenix / Apocalypse)
        int fw = formToggleWidth();
        if (fw > 0) {
            int fx = rx + RIGHT_W - fw - 5;
            int fy = ry + 5;
            boolean fhov = hit(mx, my, fx, fy, fw, 14);
            drawRoundedPanel(g, fx, fy, fw, 14, fhov ? SKILL_TILE_HOVER : BTN_WHITE, fhov ? ACCENT_BLUE : BTN_WHITE_BORDER);
        }

        // Backing squares for the real backpack and hotbar slots.
        for (int i = 2; i < menu.slots.size(); i++) {
            var slot = menu.getSlot(i);
            int sx = x + slot.x, sy = y + slot.y;
            g.fill(sx, sy, sx + 16, sy + 16, 0x9699ADBC);
            g.fill(sx + 1, sy + 1, sx + 15, sy + 15, 0xDDEDF4FA);
        }

        // Right footer: 100% OPAQUE ability icon tiles dynamically read from Palladium PowerManager
        var abilities = GeneGuiCatalog.abilities(minecraft != null ? minecraft.level : null, Genetics.PROFILES.get(previewIndex));
        if (!abilities.isEmpty()) {
            int visible = Math.min(abilities.size(), 8);
            int startX = x + skillRowStartX(visible);
            int sy = y + SKILL_Y;
            DataContext ctx = minecraft != null && minecraft.player != null
                ? DataContext.forEntity(minecraft.player)
                : DataContext.create();
            for (int i = 0; i < visible; i++) {
                int tx = startX + i * (SKILL_SIZE + SKILL_GAP);
                boolean hov = hit(mx, my, tx, sy, SKILL_SIZE, SKILL_SIZE);
                drawRoundedPanel(g, tx, sy, SKILL_SIZE, SKILL_SIZE,
                    hov ? SKILL_TILE_HOVER : SKILL_TILE_BG,
                    hov ? ACCENT_BLUE : SKILL_TILE_BORDER);
                var icon = abilities.get(i).icon();
                if (icon != null && minecraft != null) {
                    RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
                    icon.draw(minecraft, g, ctx, tx + 2, sy + 2, 12, 12);
                }
            }
        }
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mx, int my) {
        // All text is 100% opaque (0xFF...)
        g.drawString(font, title, titleLabelX, titleLabelY, TEXT_PRIMARY, false);
        g.drawString(font, Component.translatable("gui.xgeneration.panel.select"), LEFT_X, 24, TEXT_PRIMARY, false);
        g.drawString(font, Component.translatable("gui.xgeneration.panel.preview"), RIGHT_X, 24, TEXT_PRIMARY, false);

        for (int i = 0; i < 2; i++) {
            int sx = LEFT_X + i * (SLOT_W + SLOT_GAP);
            var st = cell(i);
            var id = Genetics.Storage.sample(st);
            String titleKey = i == Genetics.LEFT_BAY ? "gui.xgeneration.storage.left_bay" : "gui.xgeneration.storage.right_bay";
            drawClipped(g, Component.translatable(titleKey), sx + 26, SLOT_Y + 4, SLOT_W - 30, TEXT_PRIMARY);
            Component status = id != null
                ? Genetics.name(id)
                : Component.translatable(st.isEmpty() ? "gui.xgeneration.storage.vacant" : "gui.xgeneration.storage.blank");
            drawClipped(g, status, sx + 26, SLOT_Y + 14, SLOT_W - 30,
                (i == Genetics.RIGHT_BAY && needsReturnBay()) ? COUNT_MISSING : TEXT_MUTED);
        }

        // Scrollable character card text labels (clipped inside list viewport)
        var storedGene = Genetics.Storage.sample(cell(Genetics.LEFT_BAY));
        int listW = maxScroll() > 0 ? LEFT_W - 5 : LEFT_W;

        g.flush();
        g.enableScissor(leftPos + LEFT_X, topPos + LIST_Y, leftPos + LEFT_X + listW, topPos + LIST_Y + LIST_H);
        for (int i = 0; i < Genetics.PROFILES.size(); i++) {
            int cy = LIST_Y + i * CARD_STEP - Math.round(scrollOffset);
            if (cy + CARD_H < LIST_Y || cy > LIST_Y + LIST_H) continue;

            var name = Genetics.name(Genetics.PROFILES.get(i));
            boolean craftable = canEncode(i);
            boolean isStored = Genetics.PROFILES.get(i).equals(storedGene);
            int rightReserve = 6;
            if (craftable) {
                var enc = Component.translatable("gui.xgeneration.storage.encode");
                int pillW = Math.max(30, font.width(enc) + 10);
                rightReserve = pillW + 9;
                g.drawString(font, enc, LEFT_X + listW - 5 - pillW + (pillW - font.width(enc)) / 2, cy + 10, 0xFFFFFFFF, false);
            } else if (isStored) {
                var loaded = Component.translatable("gui.xgeneration.storage.encoded");
                int pillW = Math.max(34, font.width(loaded) + 10);
                rightReserve = pillW + 9;
                g.drawString(font, loaded, LEFT_X + listW - 5 - pillW + (pillW - font.width(loaded)) / 2, cy + 10, ACCENT_BLUE, false);
            }
            drawClipped(g, name, LEFT_X + 35, cy + 4, listW - 35 - rightReserve, TEXT_PRIMARY);

            // Live sample & material count text beside the 3 mini item icons
            var lineage = lineageOf(i);
            if (lineage != null) {
                var status = GeneGuiCatalog.materials(minecraft != null ? minecraft.player : null, lineage);
                int tx = LEFT_X + 35;
                tx = drawMaterialCount(g, tx, cy + 16, status.sampleHave(), 1);
                tx = drawMaterialCount(g, tx, cy + 16, status.primaryHave(), 2);
                drawMaterialCount(g, tx, cy + 16, status.secondaryHave(), 1);
            }
        }
        g.flush();
        g.disableScissor();

        g.drawString(font, Component.translatable("container.inventory"), RIGHT_X + 4, 141, TEXT_PRIMARY, false);
        drawClipped(g, Component.translatable("gui.xgeneration.storage.place_hint"), LEFT_X, 193, LEFT_W, TEXT_MUTED);

        // Bottom button labels
        boolean swapMode = minecraft != null && minecraft.player != null && Genetics.active(minecraft.player) != null;
        var applyTxt = Component.translatable(swapMode ? "gui.xgeneration.storage.swap" : "gui.xgeneration.storage.apply");
        drawFitCentered(g, applyTxt, LEFT_X + SLOT_W / 2, BTN_Y + 6, SLOT_W - 6,
            canApply() ? 0xFFFFFFFF : BTN_DISABLED_TEXT);

        var extractTxt = Component.translatable("gui.xgeneration.storage.extract");
        drawFitCentered(g, extractTxt, LEFT_X + SLOT_W + SLOT_GAP + SLOT_W / 2, BTN_Y + 6, SLOT_W - 6,
            canExtract() ? TEXT_PRIMARY : BTN_DISABLED_TEXT);

        // Right stage overlay button labels
        if (isRotated()) {
            g.drawString(font, "↺", RIGHT_X + 10, PREVIEW_Y + 8, TEXT_PRIMARY, false);
        }
        int fw = formToggleWidth();
        if (fw > 0) {
            var formLabel = Component.translatable(activeForm().labelKey());
            int fx = RIGHT_X + RIGHT_W - fw - 5;
            g.drawString(font, formLabel, fx + (fw - font.width(formLabel)) / 2, PREVIEW_Y + 8, ACCENT_BLUE, false);
        }

        // Right footer: character name + clean status text (above ability icon row)
        var previewId = Genetics.PROFILES.get(previewIndex);
        var previewName = Genetics.name(previewId);
        drawFitCentered(g, previewName, RIGHT_X + RIGHT_W / 2, PREVIEW_Y + PREVIEW_STAGE_H + 5, RIGHT_W - 10, TEXT_PRIMARY);

        Component sub;
        if (minecraft != null && minecraft.player != null && previewId.equals(Genetics.active(minecraft.player))) {
            sub = Component.translatable("gui.xgeneration.status.active");
        } else if (previewId.equals(storedGene)) {
            sub = Component.translatable("gui.xgeneration.status.in_slot");
        } else if (canEncode(previewIndex)) {
            sub = Component.translatable("gui.xgeneration.status.ready");
        } else {
            sub = Component.translatable("gui.xgeneration.status.need_sample");
        }
        drawFitCentered(g, sub, RIGHT_X + RIGHT_W / 2, PREVIEW_Y + PREVIEW_STAGE_H + 17, RIGHT_W - 10, TEXT_MUTED);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partialTick) {
        super.render(g, mx, my, partialTick);
        if (draggingPreview) return;
        renderTooltip(g, mx, my);

        // 0. Helpful hint when hovering disabled Apply/Swap button that requires an empty return storage in Right Bay
        if (needsReturnBay() && hit(mx, my, leftPos + LEFT_X, topPos + BTN_Y, SLOT_W, BTN_H)) {
            g.renderTooltip(font, font.split(Component.translatable("message.xgeneration.genetics.need_return_bay")
                .withStyle(ChatFormatting.GOLD), 175), mx, my);
            return;
        }

        // 1. Tooltip for right-stage reset button
        int rx = leftPos + RIGHT_X;
        int ry = topPos + PREVIEW_Y;
        if (isRotated() && hit(mx, my, rx + 5, ry + 5, 16, 14)) {
            g.renderTooltip(font, Component.translatable("gui.xgeneration.preview.reset"), mx, my);
            return;
        }

        // 2. Tooltip for right-footer ability icon tiles (wrapped full description)
        var abilities = GeneGuiCatalog.abilities(minecraft != null ? minecraft.level : null, Genetics.PROFILES.get(previewIndex));
        if (!abilities.isEmpty()) {
            int visible = Math.min(abilities.size(), 8);
            int startX = leftPos + skillRowStartX(visible);
            int sy = topPos + SKILL_Y;
            for (int i = 0; i < visible; i++) {
                int tx = startX + i * (SKILL_SIZE + SKILL_GAP);
                if (hit(mx, my, tx, sy, SKILL_SIZE, SKILL_SIZE)) {
                    var ab = abilities.get(i);
                    List<FormattedCharSequence> lines = new ArrayList<>();
                    lines.add(ab.title().copy().withStyle(ChatFormatting.AQUA).getVisualOrderText());
                    if (!ab.description().getString().isEmpty()) {
                        lines.addAll(font.split(ab.description().copy().withStyle(ChatFormatting.GRAY), 175));
                    }
                    g.renderTooltip(font, lines, mx, my);
                    return;
                }
            }
        }

        // 3. Detailed sample + material tooltip for hovered character card
        int listW = maxScroll() > 0 ? LEFT_W - 5 : LEFT_W;
        if (hit(mx, my, leftPos + LEFT_X, topPos + LIST_Y, listW, LIST_H)) {
            for (int i = 0; i < Genetics.PROFILES.size(); i++) {
                int cx = leftPos + LEFT_X;
                int cy = topPos + LIST_Y + i * CARD_STEP - Math.round(scrollOffset);
                if (hit(mx, my, cx, cy, listW, CARD_H)) {
                    var gene = lineageOf(i);
                    if (gene != null) {
                        var status = GeneGuiCatalog.materials(minecraft != null ? minecraft.player : null, gene);
                        g.renderComponentTooltip(font, List.of(
                            Genetics.name(gene.power).copy().withStyle(ChatFormatting.WHITE),
                            Component.translatable("gui.xgeneration.tooltip.sample", status.sampleHave(), 1)
                                .withStyle(status.hasSample() ? ChatFormatting.GREEN : ChatFormatting.RED),
                            Component.translatable("gui.xgeneration.tooltip.material", gene.primary.getDescription(), status.primaryHave(), 2)
                                .withStyle(status.hasPrimary() ? ChatFormatting.GREEN : ChatFormatting.RED),
                            Component.translatable("gui.xgeneration.tooltip.material", gene.secondary.getDescription(), status.secondaryHave(), 1)
                                .withStyle(status.hasSecondary() ? ChatFormatting.GREEN : ChatFormatting.RED)
                        ), mx, my);
                    }
                    return;
                }
            }
        }
    }

    private int renderMaterialBadge(GuiGraphics g, ItemStack stack, int x, int y, int have, int need) {
        renderMiniItem(g, stack, x, y, 0.56f);
        String txt = formatCount(have, need);
        return x + 10 + Math.round(font.width(txt) * 0.78f) + 5;
    }

    private int drawMaterialCount(GuiGraphics g, int x, int y, int have, int need) {
        String txt = formatCount(have, need);
        int color = have >= need ? COUNT_OK : COUNT_MISSING;
        var pose = g.pose();
        pose.pushPose();
        pose.translate(x + 10, y + 1.0f, 0.0f);
        pose.scale(0.78f, 0.78f, 1.0f);
        g.drawString(font, txt, 0, 0, color, false);
        pose.popPose();
        return x + 10 + Math.round(font.width(txt) * 0.78f) + 5;
    }

    private static String formatCount(int have, int need) {
        return (have > 99 ? "99+" : Integer.toString(have)) + "/" + need;
    }

    private void renderIsometricHead(GuiGraphics g, ResourceLocation profile, int cx, int cy, float scale) {
        var variant = GeneGuiCatalog.headVariant(profile);
        var root = variant.model();
        var pose = g.pose();
        pose.pushPose();
        pose.translate(cx, cy, 160.0f);
        pose.scale(scale, scale, scale);
        pose.mulPose(Axis.XP.rotationDegrees(-32.0f));
        pose.mulPose(Axis.YP.rotationDegrees(142.0f));
        pose.translate(0.0f, 0.25f, 0.0f);

        RenderSystem.enableDepthTest();
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        Lighting.setupForEntityInInventory();
        var consumer = g.bufferSource().getBuffer(RenderType.entityCutoutNoCull(variant.skin()));
        if (root.hasChild("head")) {
            root.getChild("head").render(pose, consumer, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, 1f, 1f, 1f, 1f);
        }
        if (root.hasChild("hat")) {
            root.getChild("hat").render(pose, consumer, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, 1f, 1f, 1f, 1f);
        }
        g.flush();
        Lighting.setupFor3DItems();
        pose.popPose();
    }

    private void renderIsometricCharacter(GuiGraphics g, GeneGuiCatalog.FormVariant variant, int cx, int cy) {
        var root = variant.model();
        float scale = variant.previewScale() * .45f;
        var pose = g.pose();
        pose.pushPose();
        pose.translate(cx, cy, 180.0f);
        pose.scale(scale, scale, scale);
        pose.mulPose(Axis.XP.rotationDegrees(previewPitch));
        pose.mulPose(Axis.YP.rotationDegrees(previewYaw));
        pose.translate(0.0f, -variant.centerY(), 0.0f);

        RenderSystem.enableDepthTest();
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        Lighting.setupForEntityInInventory();
        var consumer = g.bufferSource().getBuffer(RenderType.entityCutoutNoCull(variant.skin()));
        root.render(pose, consumer, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, 1f, 1f, 1f, 1f);
        g.flush();
        Lighting.setupFor3DItems();
        pose.popPose();
    }

    private void renderMiniItem(GuiGraphics g, ItemStack stack, int x, int y, float scale) {
        var pose = g.pose();
        pose.pushPose();
        pose.translate(x, y, 0);
        pose.scale(scale, scale, 1.0f);
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        g.renderItem(stack, 0, 0);
        pose.popPose();
    }

    private void drawClipped(GuiGraphics g, Component text, int x, int y, int maxWidth, int color) {
        var trimmed = font.plainSubstrByWidth(text.getString(), Math.max(0, maxWidth));
        g.drawString(font, trimmed, x, y, color, false);
    }

    private void drawFitCentered(GuiGraphics g, Component text, int centerX, int y, int maxWidth, int color) {
        int w = font.width(text);
        if (w <= maxWidth) {
            g.drawString(font, text, centerX - w / 2, y, color, false);
            return;
        }
        float scale = (float) maxWidth / (float) w;
        var pose = g.pose();
        pose.pushPose();
        pose.translate(centerX, y + 4.0f, 0.0f);
        pose.scale(scale, scale, 1.0f);
        g.drawString(font, text, -w / 2, -4, color, false);
        pose.popPose();
    }

    public static void drawGlassWindow(GuiGraphics g,int x,int y,int w,int h,int mx,int my){
        // 1. Real-time frosted glass blur of the world behind the window
        renderFrostedBackdrop(g, x, y, w, h);

        // 2. Soft drop shadow + translucent acrylic glass tint & specular highlight frame
        g.fill(x + 2, y + h, x + w + 2, y + h + 3, 0x28000000);
        g.fill(x + w, y + 3, x + w + 2, y + h, 0x24000000);
        g.fillGradient(x + 1, y + 1, x + w - 1, y + h - 1, GLASS_TINT_TOP, GLASS_TINT_BOTTOM);
        g.fillGradient(x + 1, y + 1, x + w - 1, y + 54, GLASS_SHEEN_TOP, GLASS_SHEEN_BOTTOM);
        drawOutline(g, x + 1, y + 1, w - 2, h - 2, GLASS_INNER_HIGHLIGHT);
        drawRoundedBorder(g, x, y, w, h, GLASS_OUTER_BORDER);

        // Top title bar separator & opaque minimal window controls (-, [], x)
        g.fill(x + 2, y + 19, x + w - 2, y + 20, GLASS_DIVIDER);
        int closeX = x + w - 22;
        boolean closeHover = hit(mx, my, closeX, y + 1, 21, 18);
        if (closeHover) {
            g.fill(closeX, y + 1, x + w - 1, y + 19, CLOSE_HOVER);
        }
        g.fill(x + w - 57, y + 10, x + w - 49, y + 11, TEXT_MUTED);
        drawOutline(g, x + w - 39, y + 6, 8, 8, TEXT_MUTED);
        int xColor = closeHover ? 0xFFFFFFFF : TEXT_MUTED;
        for (int k = 0; k < 7; k++) {
            g.fill(closeX + 7 + k, y + 7 + k, closeX + 8 + k, y + 8 + k, xColor);
            g.fill(closeX + 13 - k, y + 7 + k, closeX + 14 - k, y + 8 + k, xColor);
        }
    }

    public static void drawRoundedPanel(GuiGraphics g, int x, int y, int w, int h, int fill, int border) {
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, fill);
        drawRoundedBorder(g, x, y, w, h, border);
    }

    private static void drawRoundedBorder(GuiGraphics g, int x, int y, int w, int h, int border) {
        g.fill(x + 1, y, x + w - 1, y + 1, border);
        g.fill(x + 1, y + h - 1, x + w - 1, y + h, border);
        g.fill(x, y + 1, x + 1, y + h - 1, border);
        g.fill(x + w - 1, y + 1, x + w, y + h - 1, border);
    }

    private static void drawOutline(GuiGraphics g, int x, int y, int w, int h, int color) {
        g.fill(x, y, x + w, y + 1, color);
        g.fill(x, y + h - 1, x + w, y + h, color);
        g.fill(x, y, x + 1, y + h, color);
        g.fill(x + w - 1, y, x + w, y + h, color);
    }

    private static void drawDashedBox(GuiGraphics g, int x, int y, int w, int h, int color) {
        for (int dx = 0; dx < w; dx += 4) {
            int len = Math.min(2, w - dx);
            g.fill(x + dx, y, x + dx + len, y + 1, color);
            g.fill(x + dx, y + h - 1, x + dx + len, y + h, color);
        }
        for (int dy = 0; dy < h; dy += 4) {
            int len = Math.min(2, h - dy);
            g.fill(x, y + dy, x + 1, y + dy + len, color);
            g.fill(x + w - 1, y + dy, x + w, y + dy + len, color);
        }
    }
}
