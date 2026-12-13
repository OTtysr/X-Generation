package dev.xgeneration.genetics;

import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.math.Axis;
import dev.xgeneration.SuitRig;
import dev.xgeneration.XGeneration;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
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

import java.util.List;

@Mod.EventBusSubscriber(modid = XGeneration.ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class GeneScreen extends AbstractContainerScreen<Genetics.GeneMenu> {
    // Minimalist Windows 11 light-mode palette
    private static final int WIN_BORDER = 0xFFD0D0D0;
    private static final int WIN_BG = 0xFFF3F3F3;
    private static final int CARD_BG = 0xFFFFFFFF;
    private static final int CARD_HOVER = 0xFFF7F9FC;
    private static final int CARD_SELECTED = 0xFFEBF4FC;
    private static final int CARD_BORDER = 0xFFE0E0E0;
    private static final int ACCENT_BLUE = 0xFF0067C0;
    private static final int ACCENT_BLUE_HOVER = 0xFF005A9E;
    private static final int BTN_DISABLED_BG = 0xFFE5E5E5;
    private static final int BTN_DISABLED_TEXT = 0xFF9E9E9E;
    private static final int TEXT_PRIMARY = 0xFF1A1A1A;
    private static final int TEXT_MUTED = 0xFF666666;
    private static final int PREVIEW_BG = 0xFFFAFAFA;
    private static final int DIVIDER = 0xFFE8E8E8;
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

        // Soft drop shadow behind Windows window
        g.fill(x + 2, y + 3, x + imageWidth + 2, y + imageHeight + 3, 0x33000000);
        // Outer crisp Windows 11 window frame
        drawRoundedPanel(g, x, y, imageWidth, imageHeight, WIN_BG, WIN_BORDER);

        // Top title bar separator & minimal window controls (-, [], x)
        g.fill(x + 1, y + 19, x + imageWidth - 1, y + 20, DIVIDER);
        int closeX = x + imageWidth - 22;
        boolean closeHover = hit(mx, my, closeX, y + 1, 21, 18);
        if (closeHover) {
            g.fill(closeX, y + 1, x + imageWidth - 1, y + 19, CLOSE_HOVER);
        }
        // Minimize dash
        g.fill(x + imageWidth - 57, y + 10, x + imageWidth - 49, y + 11, TEXT_MUTED);
        // Maximize square
        drawOutline(g, x + imageWidth - 39, y + 6, 8, 8, TEXT_MUTED);
        // Close X
        int xColor = closeHover ? 0xFFFFFFFF : TEXT_MUTED;
        for (int k = 0; k < 7; k++) {
            g.fill(closeX + 7 + k, y + 7 + k, closeX + 8 + k, y + 8 + k, xColor);
            g.fill(closeX + 13 - k, y + 7 + k, closeX + 14 - k, y + 8 + k, xColor);
        }

        // Left: two storage bay slots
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
                g.renderItem(st, sx + 5, sy + 5);
            } else {
                drawDashedBox(g, sx + 6, sy + 5, 16, 16, 0xFFC8C8C8);
            }
        }

        // Left: four X-Gene character cards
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

            // 45-degree isometric top-down 3D head-only icon
            renderIsometricHead(g, i, cx + 19, cy + 14, 18.5f);

            // Vanilla material icons below character name
            var lineage = GeneSurvey.Lineage.values()[i];
            renderMiniItem(g, new ItemStack(lineage.primary), cx + 36, cy + 15, 0.56f);
            renderMiniItem(g, new ItemStack(lineage.secondary), cx + 54, cy + 15, 0.56f);

            // Compact right-side status / encode pill
            boolean craftable = canEncode(i);
            boolean isStored = Genetics.PROFILES.get(i).equals(storedGene);
            if (craftable) {
                int pillW = Math.max(32, font.width(Component.translatable("gui.xgeneration.storage.encode")) + 10);
                int bx = cx + LEFT_W - pillW - 6;
                int by = cy + 6;
                boolean bhov = hit(mx, my, bx, by, pillW, 16);
                drawRoundedPanel(g, bx, by, pillW, 16, bhov ? ACCENT_BLUE_HOVER : ACCENT_BLUE, bhov ? ACCENT_BLUE_HOVER : ACCENT_BLUE);
            } else if (isStored) {
                int pillW = Math.max(34, font.width(Component.translatable("gui.xgeneration.storage.encoded")) + 10);
                drawRoundedPanel(g, cx + LEFT_W - pillW - 6, cy + 7, pillW, 14, 0xFFE3F2FD, 0xFF90CAF9);
            }
        }

        // Left bottom buttons: Apply Gene (Windows Blue) & Store Active Gene (White)
        boolean applyOk = canApply();
        boolean applyHov = applyOk && hit(mx, my, x + LEFT_X, y + BTN_Y, SLOT_W, BTN_H);
        drawRoundedPanel(g, x + LEFT_X, y + BTN_Y, SLOT_W, BTN_H,
            applyOk ? (applyHov ? ACCENT_BLUE_HOVER : ACCENT_BLUE) : BTN_DISABLED_BG,
            applyOk ? (applyHov ? ACCENT_BLUE_HOVER : ACCENT_BLUE) : CARD_BORDER);

        boolean extractOk = canExtract();
        int ex = x + LEFT_X + SLOT_W + SLOT_GAP;
        boolean extractHov = extractOk && hit(mx, my, ex, y + BTN_Y, SLOT_W, BTN_H);
        drawRoundedPanel(g, ex, y + BTN_Y, SLOT_W, BTN_H,
            extractOk ? (extractHov ? CARD_HOVER : CARD_BG) : BTN_DISABLED_BG,
            CARD_BORDER);

        // Right: minimalist character display card (plain clean stage, no sci-fi clutter)
        int rx = x + RIGHT_X;
        int ry = y + PREVIEW_Y;
        drawRoundedPanel(g, rx, ry, RIGHT_W, PREVIEW_H, CARD_BG, CARD_BORDER);
        g.fill(rx + 1, ry + 1, rx + RIGHT_W - 1, ry + PREVIEW_STAGE_H, PREVIEW_BG);
        g.fill(rx + 1, ry + PREVIEW_STAGE_H, rx + RIGHT_W - 1, ry + PREVIEW_STAGE_H + 1, DIVIDER);

        // Subtle neutral floor shadow under character feet
        int scx = rx + RIGHT_W / 2;
        int scy = ry + PREVIEW_STAGE_H - 22;
        g.fill(scx - 18, scy - 2, scx + 18, scy + 3, 0x12000000);
        g.fill(scx - 12, scy - 4, scx + 12, scy + 5, 0x10000000);

        // 45-degree top-down isometric full-body character model
        renderIsometricCharacter(g, previewIndex, scx, ry + 84, 52f);
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mx, int my) {
        // Window title
        g.drawString(font, title, titleLabelX, titleLabelY, TEXT_PRIMARY, false);

        // Section headers
        g.drawString(font, Component.translatable("gui.xgeneration.panel.select"), LEFT_X, 25, TEXT_PRIMARY, false);
        g.drawString(font, Component.translatable("gui.xgeneration.panel.preview"), RIGHT_X, 25, TEXT_PRIMARY, false);

        // Storage bay slot labels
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

        // Character card names & compact badges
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

            // Tiny material counts beside icons
            g.drawString(font, "2", LEFT_X + 46, cy + 16, TEXT_MUTED, false);
            g.drawString(font, "1", LEFT_X + 64, cy + 16, TEXT_MUTED, false);
        }

        // Bottom button labels
        var applyTxt = Component.translatable("gui.xgeneration.storage.apply");
        int applyW = Math.min(font.width(applyTxt), SLOT_W - 6);
        drawClipped(g, applyTxt, LEFT_X + (SLOT_W - applyW) / 2, BTN_Y + 6, SLOT_W - 6,
            canApply() ? 0xFFFFFFFF : BTN_DISABLED_TEXT);

        var extractTxt = Component.translatable("gui.xgeneration.storage.extract");
        int extractW = Math.min(font.width(extractTxt), SLOT_W - 6);
        drawClipped(g, extractTxt, LEFT_X + SLOT_W + SLOT_GAP + (SLOT_W - extractW) / 2, BTN_Y + 6, SLOT_W - 6,
            canExtract() ? TEXT_PRIMARY : BTN_DISABLED_TEXT);

        // Right footer: character name + clean status text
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
        renderBackground(g);
        super.render(g, mx, my, partialTick);
        // Helpful tooltip when hovering a character card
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
        // 45-degree top-down isometric view
        pose.mulPose(Axis.XP.rotationDegrees(-32.0f));
        pose.mulPose(Axis.YP.rotationDegrees(142.0f));
        // Center the 8x8x8 head cube (which spans y = -0.5..0.0 in model units)
        pose.translate(0.0f, 0.25f, 0.0f);

        RenderSystem.enableDepthTest();
        Lighting.setupForEntityInInventory();
        var consumer = g.bufferSource().getBuffer(RenderType.entityTranslucent(SKINS[index]));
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
        // 45-degree top-down isometric full-body view
        pose.mulPose(Axis.XP.rotationDegrees(-30.0f));
        pose.mulPose(Axis.YP.rotationDegrees(142.0f));
        // Center humanoid vertically (head top = -0.5, feet = +1.5 -> midpoint = +0.5)
        pose.translate(0.0f, -0.5f, 0.0f);

        RenderSystem.enableDepthTest();
        Lighting.setupForEntityInInventory();
        var consumer = g.bufferSource().getBuffer(RenderType.entityTranslucent(SKINS[index]));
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
        g.renderItem(stack, 0, 0);
        pose.popPose();
    }

    private void drawClipped(GuiGraphics g, Component text, int x, int y, int maxWidth, int color) {
        var trimmed = font.plainSubstrByWidth(text.getString(), maxWidth);
        g.drawString(font, trimmed, x, y, color, false);
    }

    private static void drawRoundedPanel(GuiGraphics g, int x, int y, int w, int h, int fill, int border) {
        // Soft 1px rounded corners
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, fill);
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
