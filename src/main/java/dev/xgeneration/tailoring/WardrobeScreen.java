package dev.xgeneration.tailoring;

import com.mojang.math.Axis;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ItemStack;
import org.lwjgl.glfw.GLFW;

/** The cabinet is a clipped carousel, not an item grid; the menu owns all inventory transactions. */
public final class WardrobeScreen extends AbstractContainerScreen<TailoringMenu> {
    private static final int BRASS = 0xffb68b53, INK = 0xfff4dfb3, MUTED = 0xffc5ae8a;
    private static final int CENTER = 152, PITCH = 139, VIEW_TOP = 23, VIEW_BOTTOM = 109;
    private final List<TailoringCatalog.Entry> entries = TailoringCatalog.entries();
    private final Map<Integer, ArmorStand> mannequins = new HashMap<>();
    private int selected, target;
    private double position, velocity, swing, swingVelocity;
    private long lastFrame;
    private long lastSew, lastRustle;
    private int clothBeforeSew, pigmentBeforeSew;
    private boolean awaitingSew;
    private Button sew;
    private boolean drawerOpen;

    public WardrobeScreen(TailoringMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = 304;
        imageHeight = 149;
    }

    @Override
    protected void init() {
        super.init();
        menu.setDrawerOpen(drawerOpen);
        sew = addRenderableWidget(new TailorButton(leftPos + 176, topPos + 125, 62, 19, text("sew"), b -> sew()));
        addRenderableWidget(new TailorButton(leftPos + 242, topPos + 125, 53, 19,
                text(drawerOpen ? "inventory_close" : "inventory_open"), b -> toggleDrawer()));
    }

    private void toggleDrawer() {
        if (!menu.getCarried().isEmpty()) return;
        drawerOpen = !drawerOpen;
        imageHeight = drawerOpen ? 220 : 149;
        clearWidgets();
        init();
    }

    private static Component text(String key, Object... args) {
        return Component.translatable("gui.xgeneration.tailoring." + key, args);
    }

    int currentOutfit() { return selected; }
    double carouselPosition() { return position; }

    private void turn(int direction) {
        if (entries.size() < 2) return;
        selected = Math.floorMod(selected + direction, entries.size());
        target += direction;
        // Avoid a long backlog when the scroll wheel sends multiple steps in a frame.
        position = Mth.clamp(position, target - 2.0, target + 2.0);
        swingVelocity = Mth.clamp(swingVelocity - direction * 2.1, -5.5, 5.5);
        long now = System.nanoTime();
        if (now - lastRustle > 110_000_000L && minecraft != null) {
            lastRustle = now;
            minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.WOOL_STEP, 1.05f, .23f));
        }
    }

    private void animate() {
        long now = System.nanoTime();
        double dt = lastFrame == 0L ? 0 : Math.min(.06, (now - lastFrame) / 1.e9);
        lastFrame = now;
        while (dt > 0) {
            double step = Math.min(dt, 1.0 / 180);
            velocity += ((target - position) * 157 - velocity * 17) * step;
            position += velocity * step;
            swingVelocity += (-swing * 107 - swingVelocity * 9) * step;
            swing += swingVelocity * step;
            dt -= step;
        }
        if (Math.abs(target - position) < .0002 && Math.abs(velocity) < .003) {
            // Rebase after settling so indefinitely scrolling never lets indexes grow unbounded.
            target = selected;
            position = selected;
            velocity = 0;
        }
    }

    private boolean canSew() {
        if (entries.isEmpty()) return false;
        TailoringCatalog.Entry e = entries.get(selected);
        return menu.getSlot(0).getItem().getCount() >= e.cloth()
                && menu.getSlot(1).getItem().getCount() >= e.pigment();
    }

    private void sew() {
        if (canSew() && minecraft != null && minecraft.gameMode != null) {
            long now = System.nanoTime();
            if (now - lastSew < 250_000_000L) return;
            lastSew = now;
            clothBeforeSew = menu.getSlot(0).getItem().getCount();
            pigmentBeforeSew = menu.getSlot(1).getItem().getCount();
            awaitingSew = true;
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, selected);
        }
    }

    @Override
    public boolean mouseScrolled(double x, double y, double delta) {
        if (delta != 0 && isHovering(0, 0, imageWidth, 145, x, y) && entries.size() > 1) {
            int steps = Mth.clamp((int) Math.abs(delta), 1, 3);
            for (int i = 0; i < steps; i++) turn(delta < 0 ? 1 : -1);
            return true;
        }
        return super.mouseScrolled(x, y, delta);
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (button == 0 && menu.getCarried().isEmpty() && entries.size() > 1) {
            if (isHovering(12, VIEW_TOP, 50, VIEW_BOTTOM - VIEW_TOP, x, y)) {
                turn(-1);
                return true;
            }
            if (isHovering(242, VIEW_TOP, 50, VIEW_BOTTOM - VIEW_TOP, x, y)) {
                turn(1);
                return true;
            }
        }
        return super.mouseClicked(x, y, button);
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (entries.size() > 1 && (key == GLFW.GLFW_KEY_LEFT || key == GLFW.GLFW_KEY_RIGHT)) {
            turn(key == GLFW.GLFW_KEY_LEFT ? -1 : 1);
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partial) {
        renderBackground(g);
        animate();
        if (awaitingSew) {
            if (menu.getSlot(0).getItem().getCount() < clothBeforeSew
                    && menu.getSlot(1).getItem().getCount() < pigmentBeforeSew) {
                awaitingSew = false;
                if (minecraft != null)
                    minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.WOOL_PLACE, 1.28f, .36f));
            } else if (System.nanoTime() - lastSew > 2_000_000_000L) {
                awaitingSew = false;
            }
        }
        sew.active = canSew();
        super.render(g, mouseX, mouseY, partial);
        renderTooltip(g, mouseX, mouseY);
        if (menu.getCarried().isEmpty() && !entries.isEmpty()) {
            var entry = entries.get(selected);
            if (!menu.getSlot(0).hasItem() && isHovering(116, 128, 16, 16, mouseX, mouseY))
                g.renderTooltip(font, text("cloth", entry.cloth()), mouseX, mouseY);
            if (!menu.getSlot(1).hasItem() && isHovering(136, 128, 16, 16, mouseX, mouseY))
                g.renderTooltip(font, text("pigment", entry.pigment()), mouseX, mouseY);
        }
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
        g.drawString(font, title, 16, 8, INK, false);
        Component hint = text("scroll");
        g.drawString(font, hint, 287 - font.width(hint), 8, MUTED, false);
        if (entries.isEmpty()) {
            g.drawCenteredString(font, text("empty"), CENTER, 59, MUTED);
        } else {
            var entry = entries.get(selected);
            g.drawCenteredString(font, Component.translatable(entry.key()), CENTER, 112, INK);
            g.drawString(font, (selected + 1) + " / " + entries.size(), 251, 112, MUTED, false);
            Component cloth = text("cloth", entry.cloth());
            g.drawString(font, cloth, Math.max(15, 109 - font.width(cloth)), 132, MUTED, false);
            String pigmentCount = Integer.toString(entry.pigment());
            g.drawString(font, pigmentCount, 155, 132, MUTED, false);
        }
    }

    @Override
    protected void renderBg(GuiGraphics g, float partial, int mouseX, int mouseY) {
        int x = leftPos, y = topPos;
        int bottom = y + imageHeight;
        g.fill(x-2, y-1, x+306, bottom+2, 0xb9000000);
        g.fill(x, y, x+304, bottom, 0xff190e0d);
        g.fillGradient(x+2, y+2, x+302, bottom-2, 0xff6b4534, 0xff38221b);
        g.fill(x+5, y+5, x+299, bottom-4, 0xff251613);
        g.fillGradient(x+8, y+7, x+296, y+21, 0xff4a3027, 0xff2e1b17);
        g.fill(x+9, y+21, x+295, y+22, BRASS);
        g.fillGradient(x+11, y+VIEW_TOP, x+293, y+VIEW_BOTTOM, 0xff1c100f, 0xff33201a);
        g.enableScissor(x+13, y+VIEW_TOP, x+291, y+VIEW_BOTTOM);
        for (int i = 0; i < 12; i++) {
            int bx = x+13+i*24;
            g.fillGradient(bx, y+24, bx+22, y+108, (i%2==0 ? 0xff301d18 : 0xff2a1815), 0xff1b1110);
            g.fill(bx+2, y+41+(i*13)%26, bx+3, y+100, 0x0effcc8a);
            g.fill(bx+15, y+25, bx+16, y+87+(i*7)%21, 0x11000000);
        }
        for (int i = 0; i < 8; i++)
            g.fillGradient(x+50+i*9, y+24, x+254-i*9, y+90-i*4, 0x06ffd592, 0x00ffd592);
        g.fillGradient(x+13, y+27, x+291, y+31, 0xffd5ae77, 0xff593c29);
        g.fillGradient(x+13, y+103, x+291, y+109, 0xff543427, 0xff211411);
        if (!entries.isEmpty()) {
            int closest = (int) Math.round(position);
            int radius = entries.size() == 1 ? 0 : 2;
            for (int i = closest-radius; i <= closest+radius; i++)
                if (i != closest) outfit(g, i);
            outfit(g, closest);
        }
        g.disableScissor();

        for (int i = 0; i < 11; i++) {
            int alpha = (11-i)*14;
            g.fill(x+13+i, y+VIEW_TOP, x+14+i, y+VIEW_BOTTOM, (alpha << 24) | 0x130a0a);
            g.fill(x+290-i, y+VIEW_TOP, x+291-i, y+VIEW_BOTTOM, (alpha << 24) | 0x130a0a);
        }
        g.fill(x+5, y+23, x+13, y+109, 0xff503125);
        g.fill(x+291, y+23, x+299, y+109, 0xff503125);
        g.fill(x+11, y+23, x+12, y+109, 0xff816043);
        g.fill(x+292, y+23, x+293, y+109, 0xff2b1a16);
        if (entries.size() > 1) {
            arrow(g, x+20, y+64, false, isHovering(12, VIEW_TOP, 50, VIEW_BOTTOM-VIEW_TOP, mouseX, mouseY));
            arrow(g, x+284, y+64, true, isHovering(242, VIEW_TOP, 50, VIEW_BOTTOM-VIEW_TOP, mouseX, mouseY));
        }

        g.fillGradient(x+8, y+109, x+296, y+124, 0xff604031, 0xff332019);
        g.fill(x+8, y+109, x+296, y+110, BRASS);
        g.fillGradient(x+8, y+124, x+296, bottom-3, 0xff33231c, 0xff1e1714);
        if (drawerOpen) {
            g.fill(x+67, y+144, x+236, y+215, 0xff221815);
            g.fill(x+65, y+145, x+66, y+212, 0xff694e39);
            g.fill(x+237, y+145, x+238, y+212, 0xff694e39);
        }
        for (var slot : menu.slots) if (slot.isActive()) socket(g, x+slot.x, y+slot.y);
        if (!menu.getSlot(0).hasItem()) {
            g.fill(x+119, y+132, x+129, y+139, 0xff74615a);
            g.fill(x+121, y+130, x+131, y+136, 0xff9d8872);
            g.fill(x+122, y+134, x+128, y+135, 0xffc9ad83);
        }
        if (!menu.getSlot(1).hasItem()) {
            g.fill(x+142, y+130, x+146, y+133, 0xffa78a56);
            g.fill(x+140, y+133, x+148, y+140, 0xff806478);
            g.fill(x+141, y+134, x+143, y+138, 0xffa7888c);
        }
    }

    private void outfit(GuiGraphics g, int logicalIndex) {
        int index = Math.floorMod(logicalIndex, entries.size());
        float offset = (float) (logicalIndex - position);
        if (Math.abs(offset) > 1.4f) return;
        float x = leftPos + CENTER + offset * PITCH;
        float emphasis = 1 - Math.min(1, Math.abs(offset));
        float roll = (float) Mth.clamp(swing * (24 - 8 * Math.abs(offset)), -12, 12);
        int scale = Math.round(33 + 5 * emphasis);
        int pivotY = topPos+31;
        var pose = g.pose();
        pose.pushPose();
        try {
            pose.translate(x, pivotY, 0);
            pose.mulPose(Axis.ZP.rotationDegrees(roll));
            // The moving items hang from the fixed brass rail.
            g.fill(-1, -3, 1, 7, 0xffdebd89);
            g.fill(-4, -3, 0, -1, 0xffdebd89);
            for (int i = 0; i < 8; i++) {
                int row = 7+i;
                g.fill(-i*2, row, -i*2+3, row+1, 0xffa97652);
                g.fill(i*2-2, row, i*2+1, row+1, 0xffc29262);
            }
            g.fill(-15, 15, 16, 17, 0xff8b5d41);
            List<ItemStack> pieces = entries.get(index).pieces();
            ArmorStand stand = mannequins.computeIfAbsent(index, key -> mannequin(pieces));
            int baseY = 72;
            if (stand != null) {
                float yaw = Mth.clamp(offset * 17 + (float)velocity * 1.9f, -30f, 30f);
                InventoryScreen.renderEntityInInventoryFollowsMouse(g, 0, baseY, scale, yaw, 2f, stand);
            }
            int extra = 0;
            for (ItemStack item : pieces) {
                if (stand == null) {
                    g.renderItem(item, -8 + (extra % 2 == 0 ? -11 : 11), 23+22*(extra/2));
                    extra++;
                } else if (!(item.getItem() instanceof ArmorItem)) {
                    g.renderItem(item, 20, 34+17*extra++);
                }
            }
        } finally {
            pose.popPose();
        }
    }

    private ArmorStand mannequin(List<ItemStack> pieces) {
        if (minecraft == null || minecraft.level == null) return null;
        ArmorStand stand = EntityType.ARMOR_STAND.create(minecraft.level);
        if (stand == null) return null;
        // Forge's standard armor layer renders every piece, including custom model/texture hooks.
        // This dummy is never spawned and never borrows the player's equipment.
        stand.setInvisible(true);
        for (ItemStack item : pieces)
            if (item.getItem() instanceof ArmorItem armor) stand.setItemSlot(armor.getEquipmentSlot(), item.copy());
        return stand;
    }

    private static void socket(GuiGraphics g, int x, int y) {
        g.fill(x-1, y-1, x+17, y+17, 0xff17100e);
        g.fill(x-1, y+16, x+17, y+17, 0xff76563d);
        g.fillGradient(x, y, x+16, y+16, 0xff372923, 0xff4a382c);
    }

    private static void arrow(GuiGraphics g, int x, int y, boolean right, boolean hot) {
        g.fill(x-5, y-7, x+6, y+8, hot ? 0xff5c3c29 : 0xff2f201a);
        int color = hot ? INK : BRASS;
        for (int i = -3; i <= 3; i++) {
            int px = x + (right ? 1-Math.abs(i) : Math.abs(i)-1);
            g.fill(px-1, y+i, px+1, y+i+1, color);
        }
    }

    private final class TailorButton extends Button {
        private TailorButton(int x, int y, int width, int height, Component label, OnPress action) {
            super(x, y, width, height, label, action, DEFAULT_NARRATION);
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partial) {
            int x = getX(), y = getY(), w = getWidth(), h = getHeight();
            boolean hot = active && (isHovered || isFocused());
            g.fill(x, y, x+w, y+h, active ? BRASS : 0xff655342);
            g.fillGradient(x+1, y+1, x+w-1, y+h-1, hot ? 0xff8f633c : 0xff523a2b, 0xff322119);
            g.drawCenteredString(font, getMessage(), x+w/2, y+(h-8)/2, active ? INK : 0xffac9981);
        }
    }
}
