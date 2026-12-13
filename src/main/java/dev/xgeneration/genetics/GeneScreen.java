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
import dev.xgeneration.SuitRig;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;

import java.util.List;
import java.util.Random;

@Mod.EventBusSubscriber(modid = XGeneration.ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class GeneScreen extends AbstractContainerScreen<Genetics.GeneMenu> {
    // Frosted Acrylic Glass (translucent panels) + 100% opaque foreground controls/icons/text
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

    // 100% opaque colors for buttons, badges, and text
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
    private static final int TEXT_PRIMARY = 0xFF15191F;
    private static final int TEXT_MUTED = 0xFF4F5A66;
    private static final int CLOSE_HOVER = 0xFFC42B1C;

    private static final int LEFT_X = 12;
    private static final int LEFT_W = 192;
    private static final int SLOT_Y = 38;
    private static final int SLOT_W = 93;
    private static final int SLOT_H = 26;
    private static final int SLOT_GAP = 6;
    private static final int CARD_Y0 = 70;
    private static final int CARD_H = 28;
    private static final int CARD_STEP = 31;
    private static final int BTN_Y = 197;
    private static final int BTN_H = 20;
    private static final int RIGHT_X = 212;
    private static final int RIGHT_W = 152;
    private static final int PREVIEW_Y = 38;
    private static final int PREVIEW_H = 179;
    private static final int PREVIEW_STAGE_H = 148;

    private static final ResourceLocation[] SKINS = {
        XGeneration.id("textures/armor/apocalypse.png"),
        XGeneration.id("textures/armor/magneto.png"),
        XGeneration.id("textures/armor/phoenix.png"),
        XGeneration.id("textures/entity/xavier_film.png")
    };
    private static ModelPart[] MODELS;
    private static TextureTarget blurStep1;
    private static TextureTarget blurStep2;
    private static ResourceLocation acrylicNoiseTex;

    private int selectedBay;
    private int previewIndex;

    public GeneScreen(Genetics.GeneMenu menu, Inventory inv, Component title) {
        super(menu, inv, title);
        imageWidth = 376;
        imageHeight = 228;
        titleLabelX = 12;
        titleLabelY = 6;
    }

    @SubscribeEvent
    public static void setup(FMLClientSetupEvent e) {
        e.enqueueWork(() -> MenuScreens.register(Genetics.MENU.get(), GeneScreen::new));
    }

    private static ModelPart modelFor(int index) {
        if (MODELS == null) {
            MODELS = new ModelPart[4];
            MODELS[0] = SuitRig.bake(XGeneration.ID, "apocalypse").bakeRoot();
            MODELS[1] = SuitRig.bake(XGeneration.ID, "magneto").bakeRoot();
            MODELS[2] = SuitRig.bake(XGeneration.ID, "phoenix").bakeRoot();
            MODELS[3] = LayerDefinition.create(PlayerModel.createMesh(CubeDeformation.NONE, false), 64, 64).bakeRoot();
        }
        return MODELS[index];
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
                    // NativeImage ABGR layout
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

    private void renderFrostedBackdrop(GuiGraphics g, int x, int y, int w, int h) {
        if (minecraft == null || this.width <= 0 || this.height <= 0) return;
        RenderTarget main = minecraft.getMainRenderTarget();
        int mw = main.width;
        int mh = main.height;
        if (mw <= 0 || mh <= 0) return;

        g.flush();

        // Two-stage hardware bilinear downsample creates a creamy frosted-glass blur of the world behind the GUI.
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

        // Draw subtle soft dim outside/behind the window, then paint the real blurred backdrop strictly inside the window.
        g.fill(0, 0, this.width, this.height, 0x26000000);
        g.flush();

        int ix0 = x + 1, iy0 = y + 1, ix1 = x + w - 1, iy1 = y + h - 1;
        float u0 = (float) ix0 / (float) this.width;
        float u1 = (float) ix1 / (float) this.width;
        float v0 = 1.0f - (float) iy0 / (float) this.height;
        float v1 = 1.0f - (float) iy1 / (float) this.height;
        float du = 0.75f / (float) w2;
        float dv = 0.75f / (float) h2;

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableDepthTest();
        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.setShaderTexture(0, blurStep2.getColorTextureId());
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

        Matrix4f mat = g.pose().last().pose();
        // 5-tap jittered blend removes any residual downsample artifacts for smooth frosted glass.
        blitBlurQuad(mat, ix0, iy0, ix1, iy1, u0, v0, u1, v1, 1.0f);
        blitBlurQuad(mat, ix0, iy0, ix1, iy1, u0 - du, v0 - dv, u1 - du, v1 - dv, 0.28f);
        blitBlurQuad(mat, ix0, iy0, ix1, iy1, u0 + du, v0 - dv, u1 + du, v1 - dv, 0.25f);
        blitBlurQuad(mat, ix0, iy0, ix1, iy1, u0 - du, v0 + dv, u1 - du, v1 + dv, 0.22f);
        blitBlurQuad(mat, ix0, iy0, ix1, iy1, u0 + du, v0 + dv, u1 + du, v1 + dv, 0.20f);

        // Subtle tiled acrylic frosted micro-grain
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
        if (minecraft == null || minecraft.player == null) return ItemStack.EMPTY;
        var bay = menu.bay(minecraft.player);
        return bay == null ? ItemStack.EMPTY : bay.get(i);
    }

    private void send(int action) {
        if (minecraft != null && minecraft.gameMode != null) {
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, 2 * action + selectedBay);
        }
    }

    private void clickSound() {
        if (minecraft != null) {
            minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f));
        }
    }

    @Override
    protected void init() {
        super.init();
        if (cell(selectedBay).isEmpty() && !cell(1 - selectedBay).isEmpty()) {
            selectedBay = 1 - selectedBay;
        }
        var stored = Genetics.Storage.sample(cell(selectedBay));
        int idx = stored != null ? Genetics.PROFILES.indexOf(stored) : -1;
        if (idx < 0 && minecraft != null && minecraft.player != null) {
            var active = Genetics.active(minecraft.player);
            if (active != null) idx = Genetics.PROFILES.indexOf(active);
        }
        previewIndex = idx >= 0 ? idx : 2;
    }

    private boolean canApply() {
        if (minecraft == null || minecraft.player == null) return false;
        var id = Genetics.Storage.sample(cell(selectedBay));
        return id != null && !id.equals(Genetics.active(minecraft.player));
    }

    private boolean canExtract() {
        if (minecraft == null || minecraft.player == null) return false;
        var st = cell(selectedBay);
        return st.is(Genetics.STORAGE.get()) && Genetics.Storage.sample(st) == null && Genetics.active(minecraft.player) != null;
    }

    private boolean canEncode(int i) {
        if (minecraft == null || minecraft.player == null) return false;
        return Genetics.canCraft(minecraft.player, GeneSurvey.Lineage.values()[i], cell(selectedBay));
    }

    private static boolean hit(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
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
                    var id = Genetics.Storage.sample(cell(i));
                    if (id != null) {
                        int idx = Genetics.PROFILES.indexOf(id);
                        if (idx >= 0) previewIndex = idx;
                    }
                    clickSound();
                    return true;
                }
            }
            // Four X-Gene character cards
            for (int i = 0; i < Genetics.PROFILES.size(); i++) {
                int cx = leftPos + LEFT_X;
                int cy = topPos + CARD_Y0 + i * CARD_STEP;
                if (hit(mx, my, cx, cy, LEFT_W, CARD_H)) {
                    int pillW = Math.max(32, font.width(Component.translatable("gui.xgeneration.storage.encode")) + 10);
                    boolean encodeBtn = canEncode(i) && hit(mx, my, cx + LEFT_W - pillW - 6, cy + 6, pillW, 16);
                    boolean alreadySelected = previewIndex == i;
                    previewIndex = i;
                    if (encodeBtn || (alreadySelected && canEncode(i))) {
                        send(i);
                    }
                    clickSound();
                    return true;
                }
            }
            // Bottom action buttons: Apply Gene / Store Active Gene
            if (hit(mx, my, leftPos + LEFT_X, topPos + BTN_Y, SLOT_W, BTN_H) && canApply()) {
                send(4);
                clickSound();
                return true;
            }
            if (hit(mx, my, leftPos + LEFT_X + SLOT_W + SLOT_GAP, topPos + BTN_Y, SLOT_W, BTN_H) && canExtract()) {
                send(5);
                clickSound();
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    protected void renderBg(GuiGraphics g, float partialTick, int mx, int my) {
        int x = leftPos;
        int y = topPos;

        // 1. Real-time frosted glass blur of the world behind the window
        renderFrostedBackdrop(g, x, y, imageWidth, imageHeight);

        // 2. Soft drop shadow + translucent acrylic glass tint & specular highlight frame
        g.fill(x + 2, y + imageHeight, x + imageWidth + 2, y + imageHeight + 3, 0x28000000);
        g.fill(x + imageWidth, y + 3, x + imageWidth + 2, y + imageHeight, 0x24000000);
        g.fillGradient(x + 1, y + 1, x + imageWidth - 1, y + imageHeight - 1, GLASS_TINT_TOP, GLASS_TINT_BOTTOM);
        g.fillGradient(x + 1, y + 1, x + imageWidth - 1, y + 54, GLASS_SHEEN_TOP, GLASS_SHEEN_BOTTOM);
        // Inner specular glass highlight + outer glass border
        drawOutline(g, x + 1, y + 1, imageWidth - 2, imageHeight - 2, GLASS_INNER_HIGHLIGHT);
        drawRoundedBorder(g, x, y, imageWidth, imageHeight, GLASS_OUTER_BORDER);

        // Top title bar separator & opaque minimal window controls (-, [], x)
        g.fill(x + 2, y + 19, x + imageWidth - 2, y + 20, GLASS_DIVIDER);
        int closeX = x + imageWidth - 22;
        boolean closeHover = hit(mx, my, closeX, y + 1, 21, 18);
        if (closeHover) {
            g.fill(closeX, y + 1, x + imageWidth - 1, y + 19, CLOSE_HOVER);
        }
        g.fill(x + imageWidth - 57, y + 10, x + imageWidth - 49, y + 11, TEXT_MUTED);
        drawOutline(g, x + imageWidth - 39, y + 6, 8, 8, TEXT_MUTED);
        int xColor = closeHover ? 0xFFFFFFFF : TEXT_MUTED;
        for (int k = 0; k < 7; k++) {
            g.fill(closeX + 7 + k, y + 7 + k, closeX + 8 + k, y + 8 + k, xColor);
            g.fill(closeX + 13 - k, y + 7 + k, closeX + 14 - k, y + 8 + k, xColor);
        }

        // Left: two translucent frosted storage bay cards (icons remain 100% opaque)
        for (int i = 0; i < 2; i++) {
            int sx = x + LEFT_X + i * (SLOT_W + SLOT_GAP);
            int sy = y + SLOT_Y;
            boolean sel = i == selectedBay;
            boolean hov = hit(mx, my, sx, sy, SLOT_W, SLOT_H);
            int bg = sel ? CARD_SELECTED : (hov ? CARD_HOVER : CARD_BG);
            int bd = sel ? ACCENT_BLUE : CARD_BORDER;
            drawRoundedPanel(g, sx, sy, SLOT_W, SLOT_H, bg, bd);

            var st = cell(i);
            if (!st.isEmpty()) {
                RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
                g.renderItem(st, sx + 5, sy + 5);
            } else {
                drawDashedBox(g, sx + 6, sy + 5, 16, 16, 0xFFAEB9C5);
            }
        }

        // Left: four translucent frosted X-Gene character cards (3D heads, item icons & action pills are 100% opaque)
        var selectedStack = cell(selectedBay);
        var storedGene = Genetics.Storage.sample(selectedStack);
        for (int i = 0; i < Genetics.PROFILES.size(); i++) {
            int cx = x + LEFT_X;
            int cy = y + CARD_Y0 + i * CARD_STEP;
            boolean sel = i == previewIndex;
            boolean hov = hit(mx, my, cx, cy, LEFT_W, CARD_H);
            int bg = sel ? CARD_SELECTED : (hov ? CARD_HOVER : CARD_BG);
            int bd = sel ? ACCENT_BLUE : CARD_BORDER;
            drawRoundedPanel(g, cx, cy, LEFT_W, CARD_H, bg, bd);

            if (sel) {
                g.fill(cx + 2, cy + 6, cx + 4, cy + CARD_H - 6, ACCENT_BLUE);
            }

            // Opaque 45-degree isometric top-down 3D head-only icon
            renderIsometricHead(g, i, cx + 19, cy + 14, 18.5f);

            // Opaque vanilla material icons below character name
            var lineage = GeneSurvey.Lineage.values()[i];
            renderMiniItem(g, new ItemStack(lineage.primary), cx + 36, cy + 15, 0.56f);
            renderMiniItem(g, new ItemStack(lineage.secondary), cx + 54, cy + 15, 0.56f);

            // Opaque right-side encode / loaded pill buttons
            boolean craftable = canEncode(i);
            boolean isStored = Genetics.PROFILES.get(i).equals(storedGene);
            if (craftable) {
                int pillW = Math.max(32, font.width(Component.translatable("gui.xgeneration.storage.encode")) + 10);
                int bx = cx + LEFT_W - pillW - 6;
                int by = cy + 6;
                boolean bhov = hit(mx, my, bx, by, pillW, 16);
                int pillColor = bhov ? ACCENT_BLUE_HOVER : ACCENT_BLUE;
                drawRoundedPanel(g, bx, by, pillW, 16, pillColor, pillColor);
            } else if (isStored) {
                int pillW = Math.max(34, font.width(Component.translatable("gui.xgeneration.storage.encoded")) + 10);
                drawRoundedPanel(g, cx + LEFT_W - pillW - 6, cy + 7, pillW, 14, PILL_LOADED_BG, PILL_LOADED_BORDER);
            }
        }

        // Left bottom buttons: 100% OPAQUE Apply Gene (Windows Blue) & Store Active Gene (White)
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

        // Right: translucent frosted glass showcase card + 100% OPAQUE 45-degree character model
        int rx = x + RIGHT_X;
        int ry = y + PREVIEW_Y;
        drawRoundedPanel(g, rx, ry, RIGHT_W, PREVIEW_H, PREVIEW_CARD_BG, CARD_BORDER);
        g.fill(rx + 1, ry + 1, rx + RIGHT_W - 1, ry + PREVIEW_STAGE_H, PREVIEW_STAGE_BG);
        g.fill(rx + 1, ry + PREVIEW_STAGE_H, rx + RIGHT_W - 1, ry + PREVIEW_STAGE_H + 1, GLASS_DIVIDER);

        // Subtle neutral floor shadow under character feet
        int scx = rx + RIGHT_W / 2;
        int scy = ry + PREVIEW_STAGE_H - 22;
        g.fill(scx - 18, scy - 2, scx + 18, scy + 3, 0x16000000);
        g.fill(scx - 12, scy - 4, scx + 12, scy + 5, 0x12000000);

        // 100% opaque 45-degree top-down isometric full-body character model
        renderIsometricCharacter(g, previewIndex, scx, ry + 84, 52f);
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mx, int my) {
        // All text is 100% opaque (0xFF...)
        g.drawString(font, title, titleLabelX, titleLabelY, TEXT_PRIMARY, false);
        g.drawString(font, Component.translatable("gui.xgeneration.panel.select"), LEFT_X, 25, TEXT_PRIMARY, false);
        g.drawString(font, Component.translatable("gui.xgeneration.panel.preview"), RIGHT_X, 25, TEXT_PRIMARY, false);

        for (int i = 0; i < 2; i++) {
            int sx = LEFT_X + i * (SLOT_W + SLOT_GAP);
            var st = cell(i);
            var id = Genetics.Storage.sample(st);
            g.drawString(font, Component.translatable("gui.xgeneration.storage.slot", i + 1), sx + 26, SLOT_Y + 4, TEXT_PRIMARY, false);
            Component status = id != null
                ? Genetics.name(id)
                : Component.translatable(st.isEmpty() ? "gui.xgeneration.storage.vacant" : "gui.xgeneration.storage.blank");
            drawClipped(g, status, sx + 26, SLOT_Y + 14, SLOT_W - 30, TEXT_MUTED);
        }

        var selectedStack = cell(selectedBay);
        var storedGene = Genetics.Storage.sample(selectedStack);
        for (int i = 0; i < Genetics.PROFILES.size(); i++) {
            int cy = CARD_Y0 + i * CARD_STEP;
            var name = Genetics.name(Genetics.PROFILES.get(i));
            boolean craftable = canEncode(i);
            boolean isStored = Genetics.PROFILES.get(i).equals(storedGene);
            int rightReserve = 8;
            if (craftable) {
                var enc = Component.translatable("gui.xgeneration.storage.encode");
                int pillW = Math.max(32, font.width(enc) + 10);
                rightReserve = pillW + 10;
                g.drawString(font, enc, LEFT_X + LEFT_W - 6 - pillW + (pillW - font.width(enc)) / 2, cy + 10, 0xFFFFFFFF, false);
            } else if (isStored) {
                var loaded = Component.translatable("gui.xgeneration.storage.encoded");
                int pillW = Math.max(34, font.width(loaded) + 10);
                rightReserve = pillW + 10;
                g.drawString(font, loaded, LEFT_X + LEFT_W - 6 - pillW + (pillW - font.width(loaded)) / 2, cy + 10, ACCENT_BLUE, false);
            }
            drawClipped(g, name, LEFT_X + 36, cy + 4, LEFT_W - 36 - rightReserve, TEXT_PRIMARY);

            g.drawString(font, "2", LEFT_X + 46, cy + 16, TEXT_MUTED, false);
            g.drawString(font, "1", LEFT_X + 64, cy + 16, TEXT_MUTED, false);
        }

        var applyTxt = Component.translatable("gui.xgeneration.storage.apply");
        drawFitCentered(g, applyTxt, LEFT_X + SLOT_W / 2, BTN_Y + 6, SLOT_W - 6,
            canApply() ? 0xFFFFFFFF : BTN_DISABLED_TEXT);

        var extractTxt = Component.translatable("gui.xgeneration.storage.extract");
        drawFitCentered(g, extractTxt, LEFT_X + SLOT_W + SLOT_GAP + SLOT_W / 2, BTN_Y + 6, SLOT_W - 6,
            canExtract() ? TEXT_PRIMARY : BTN_DISABLED_TEXT);

        var previewId = Genetics.PROFILES.get(previewIndex);
        var previewName = Genetics.name(previewId);
        int nameW = font.width(previewName);
        g.drawString(font, previewName, RIGHT_X + (RIGHT_W - nameW) / 2, PREVIEW_Y + PREVIEW_STAGE_H + 6, TEXT_PRIMARY, false);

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
        int subW = font.width(sub);
        g.drawString(font, sub, RIGHT_X + (RIGHT_W - subW) / 2, PREVIEW_Y + PREVIEW_STAGE_H + 18, TEXT_MUTED, false);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partialTick) {
        // Skip heavy dark vanilla renderBackground(g); renderFrostedBackdrop handles subtle dim + real blurred glass.
        super.render(g, mx, my, partialTick);
        for (int i = 0; i < Genetics.PROFILES.size(); i++) {
            int cx = leftPos + LEFT_X;
            int cy = topPos + CARD_Y0 + i * CARD_STEP;
            if (hit(mx, my, cx, cy, LEFT_W, CARD_H)) {
                var gene = GeneSurvey.Lineage.values()[i];
                g.renderComponentTooltip(font, List.of(
                    Genetics.name(gene.power),
                    Component.translatable("gui.xgeneration.ingredients", gene.primary.getDescription(), gene.secondary.getDescription())
                ), mx, my);
                break;
            }
        }
    }

    private void renderIsometricHead(GuiGraphics g, int index, int cx, int cy, float scale) {
        var root = modelFor(index);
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
        var consumer = g.bufferSource().getBuffer(RenderType.entityCutoutNoCull(SKINS[index]));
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

    private void renderIsometricCharacter(GuiGraphics g, int index, int cx, int cy, float scale) {
        var root = modelFor(index);
        var pose = g.pose();
        pose.pushPose();
        pose.translate(cx, cy, 180.0f);
        pose.scale(scale, scale, scale);
        pose.mulPose(Axis.XP.rotationDegrees(-30.0f));
        pose.mulPose(Axis.YP.rotationDegrees(142.0f));
        pose.translate(0.0f, -0.5f, 0.0f);

        RenderSystem.enableDepthTest();
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        Lighting.setupForEntityInInventory();
        var consumer = g.bufferSource().getBuffer(RenderType.entityCutoutNoCull(SKINS[index]));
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
        var trimmed = font.plainSubstrByWidth(text.getString(), maxWidth);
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

    private static void drawRoundedPanel(GuiGraphics g, int x, int y, int w, int h, int fill, int border) {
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
