package dev.xgeneration.deadpool.client;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.math.Axis;
import dev.xgeneration.XGeneration;
import dev.xgeneration.deadpool.Deadpool;
import dev.xgeneration.deadpool.DeadpoolRackAnim;
import dev.xgeneration.deadpool.DeadpoolRackLayout;
import dev.xgeneration.deadpool.DeadpoolRackNet;
import dev.xgeneration.deadpool.DeadpoolSuits;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.lwjgl.glfw.GLFW;

/**
 * 死侍二技能长按打开的 3D 装备界面：玩家角色 + 六槽真实挂件。
 *
 * <p>交互：左键或右键拖动旋转（带释放惯性）、滚轮平滑缩放、悬停 3D 挂件或右侧列表行时
 * 同步高亮并显示名称提示、左键点击请求服务端把对应槽位物品取到主手（空槽/非法请求由服务端拒绝
 * 并反馈）；松开二技能、打开其他界面或窗口失焦时立即退出并恢复鼠标锁定。
 * 界面本身不修改任何背包或挂架数据，所有状态以服务端同步为准。</p>
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class DeadpoolRackUi {
    private static final int ACCENT = 0xB3161C;
    private static final int PANEL_HEADER = 42;
    private static final float ZOOM_MIN = 0.78F;
    private static final float ZOOM_MAX = 1.38F;
    private static final float PITCH_MIN = -35.0F;
    private static final float PITCH_MAX = 35.0F;
    private static final long TAKE_DEBOUNCE_NANOS = 80_000_000L;

    private static boolean open;
    private static float openPos;
    private static float openVel;
    private static boolean mouseReleasedByUi;
    private static float yaw = 180.0F;
    private static float yawVel;
    private static float pitch = -4.0F;
    private static float pitchVel;
    private static float zoom = 1.0F;
    private static float zoomVel;
    private static float zoomTarget = 1.0F;
    private static final float[] hoverPos = new float[DeadpoolRackLayout.SLOT_COUNT];
    private static final float[] hoverVel = new float[DeadpoolRackLayout.SLOT_COUNT];
    private static int hoveredSlot = -1;
    private static int hoveredPanelRow = -1;
    private static boolean leftDown;
    private static boolean dragging;
    private static boolean rotateDrag;
    private static double dragStartX;
    private static double dragStartY;
    private static double lastDragX;
    private static double lastDragY;
    private static int pressSlot = -1;
    private static long lastFrameNanos;
    private static long lastTakeNanos;
    private static TextureTarget charTarget;

    private DeadpoolRackUi() {}

    public static boolean isActive() {
        return open;
    }

    public static boolean isMouseReleased() {
        return mouseReleasedByUi;
    }

    /** 渲染层读取：当前界面悬停的挂件槽位（界面关闭时为 -1）。 */
    public static int hoveredSlot() {
        return open ? hoveredSlot : -1;
    }

    /** 渲染层读取：指定槽位的平滑悬停权重（0~1），用于抬升与呼吸缩放。 */
    public static float hoverAmount(int slot) {
        return slot >= 0 && slot < hoverPos.length ? Mth.clamp(hoverPos[slot], 0.0F, 1.3F) : 0.0F;
    }

    static void open(Minecraft mc) {
        if (open) return;
        open = true;
        leftDown = false;
        dragging = false;
        rotateDrag = false;
        pressSlot = -1;
        hoveredSlot = -1;
        hoveredPanelRow = -1;
        yaw = 180.0F;
        yawVel = 0.0F;
        pitch = -4.0F;
        pitchVel = 0.0F;
        zoomTarget = 1.0F;
        lastFrameNanos = 0L;
        if (mc.mouseHandler.isMouseGrabbed()) {
            mc.mouseHandler.releaseMouse();
            mouseReleasedByUi = true;
        } else {
            mouseReleasedByUi = false;
        }
        playClick(mc, 1.35F);
    }

    /** 松开二技能：立即退出交互并恢复鼠标锁定，视觉上的收束动画继续短暂播放。 */
    static void requestClose(Minecraft mc) {
        if (!open) return;
        open = false;
        leftDown = false;
        dragging = false;
        rotateDrag = false;
        pressSlot = -1;
        hoveredSlot = -1;
        hoveredPanelRow = -1;
        restoreMouse(mc, mc.screen == null && mc.isWindowActive());
        playClick(mc, 0.92F);
    }

    /** 强制立即关闭（打开其他界面、一技能冲突、失焦或退出世界），不残留鼠标状态。 */
    static void forceClose(Minecraft mc, boolean restoreGrab) {
        open = false;
        openPos = 0.0F;
        openVel = 0.0F;
        leftDown = false;
        dragging = false;
        rotateDrag = false;
        pressSlot = -1;
        hoveredSlot = -1;
        hoveredPanelRow = -1;
        for (int i = 0; i < hoverPos.length; i++) {
            hoverPos[i] = 0.0F;
            hoverVel[i] = 0.0F;
        }
        restoreMouse(mc, restoreGrab);
    }

    private static void restoreMouse(Minecraft mc, boolean restoreGrab) {
        if (!mouseReleasedByUi) return;
        mouseReleasedByUi = false;
        if (restoreGrab && mc.screen == null && mc.isWindowActive() && mc.player != null) {
            mc.mouseHandler.grabMouse();
        }
    }

    private static void resetAll() {
        open = false;
        openPos = 0.0F;
        openVel = 0.0F;
        mouseReleasedByUi = false;
        yaw = 180.0F;
        yawVel = 0.0F;
        pitch = -4.0F;
        pitchVel = 0.0F;
        zoom = 1.0F;
        zoomVel = 0.0F;
        zoomTarget = 1.0F;
        leftDown = false;
        dragging = false;
        rotateDrag = false;
        pressSlot = -1;
        hoveredSlot = -1;
        hoveredPanelRow = -1;
        lastFrameNanos = 0L;
        lastTakeNanos = 0L;
        for (int i = 0; i < hoverPos.length; i++) {
            hoverPos[i] = 0.0F;
            hoverVel[i] = 0.0F;
        }
        destroyCharTarget();
    }

    private static void destroyCharTarget() {
        if (charTarget != null) {
            charTarget.destroyBuffers();
            charTarget = null;
        }
    }

    /** 每客户端刻由 {@link DeadpoolRackClient} 调用；界面打开时的逐帧弹簧推进在 GUI 渲染中完成。 */
    static void tick(Minecraft mc) {
        if (open) return;
        // 关闭后残留的悬停弹簧在后台柔和归零，避免再次打开时出现跳变。
        for (int slot = 0; slot < hoverPos.length; slot++) {
            if (hoverPos[slot] != 0.0F || hoverVel[slot] != 0.0F) {
                var next = DeadpoolRackAnim.stepHover(hoverPos[slot], hoverVel[slot], 0.0F, 0.05F);
                hoverPos[slot] = next.position();
                hoverVel[slot] = next.velocity();
            }
        }
    }

    @SubscribeEvent
    public static void onScreenOpening(ScreenEvent.Opening event) {
        if (!open && !mouseReleasedByUi) return;
        // 玩家主动打开聊天/背包等界面时直接退出，不争夺新界面的鼠标。
        forceClose(Minecraft.getInstance(), false);
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        resetAll();
    }

    @SubscribeEvent
    public static void login(ClientPlayerNetworkEvent.LoggingIn event) {
        resetAll();
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onMouseButton(InputEvent.MouseButton.Pre event) {
        if (!open) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.screen != null || !Deadpool.powered(mc.player)
                || !DeadpoolSuits.wearingFullSuit(mc.player)) {
            forceClose(mc, false);
            return;
        }
        // 界面开启期间拦截所有鼠标按键，避免穿透触发攻击/使用物品/破坏方块。
        event.setCanceled(true);
        int button = event.getButton();
        int action = event.getAction();
        double[] mouse = mouseGui(mc);
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            if (action == GLFW.GLFW_PRESS) {
                // 右侧槽位列表按下即刻响应取用/交换，消除松手与帧边界延迟；3D 区域保留拖动旋转。
                if (hoveredPanelRow >= 0) {
                    leftDown = false;
                    dragging = false;
                    pressSlot = -1;
                    requestTake(mc, hoveredPanelRow);
                    return;
                }
                leftDown = true;
                dragging = false;
                dragStartX = lastDragX = mouse[0];
                dragStartY = lastDragY = mouse[1];
                pressSlot = hoveredSlot;
            } else if (action == GLFW.GLFW_RELEASE) {
                boolean hadLeftPress = leftDown;
                boolean wasDragging = dragging;
                leftDown = false;
                dragging = false;
                if (hadLeftPress && !wasDragging) {
                    int target = pressSlot >= 0 ? pressSlot : hoveredSlot;
                    if (target >= 0) requestTake(mc, target);
                }
                pressSlot = -1;
            }
        } else if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
            if (action == GLFW.GLFW_PRESS) {
                rotateDrag = true;
                lastDragX = mouse[0];
                lastDragY = mouse[1];
            } else if (action == GLFW.GLFW_RELEASE) {
                rotateDrag = false;
            }
        }
    }

    @SubscribeEvent
    public static void onMouseScroll(InputEvent.MouseScrollingEvent event) {
        if (!open) return;
        event.setCanceled(true);
        double delta = event.getScrollDelta();
        if (delta == 0.0D) return;
        if (net.minecraft.client.gui.screens.Screen.hasControlDown()) {
            zoomTarget = Mth.clamp(zoomTarget + (float) delta * 0.08F, ZOOM_MIN, ZOOM_MAX);
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.player.getInventory().swapPaint(delta);
        }
    }

    private static void requestTake(Minecraft mc, int slot) {
        if (!open || slot < 0 || slot >= DeadpoolRackLayout.SLOT_COUNT) return;
        if (mc.player == null || !Deadpool.powered(mc.player) || !DeadpoolSuits.wearingFullSuit(mc.player)) return;
        long now = System.nanoTime();
        if (now - lastTakeNanos < TAKE_DEBOUNCE_NANOS) return;
        lastTakeNanos = now;
        DeadpoolRackClient.predictTake(mc, slot);
        DeadpoolRackNet.requestTake(slot);
        playClick(mc, 1.05F);
    }

    private static void playClick(Minecraft mc, float pitch) {
        mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), pitch, 0.45F));
    }

    private static double[] mouseGui(Minecraft mc) {
        double guiW = mc.getWindow().getGuiScaledWidth();
        double guiH = mc.getWindow().getGuiScaledHeight();
        double screenW = Math.max(1, mc.getWindow().getScreenWidth());
        double screenH = Math.max(1, mc.getWindow().getScreenHeight());
        return new double[]{mc.mouseHandler.xpos() * guiW / screenW, mc.mouseHandler.ypos() * guiH / screenH};
    }

    /**
     * GUI 布局参数：左侧为 3D 角色预览，右侧为六槽列表，随展开进度平滑滑入并缩放入场。
     */
    record Layout(float cx, float cy, float scale, float panelX, float panelY, float panelW,
                  float panelH, float rowH) {}

    static Layout computeLayout(int guiW, int guiH, float openPos, float zoom) {
        float clamped = Mth.clamp(openPos, 0.0F, 1.0F);
        float ease = open ? DeadpoolRackAnim.easeOutCubic(clamped) : DeadpoolRackAnim.smoothstep(clamped);
        float baseScale = Math.min(guiW * 0.22F, guiH * 0.36F);
        float scale = Math.max(22.0F, baseScale * (open ? (0.78F + 0.22F * ease) : (0.92F + 0.08F * ease)) * zoom);
        float cx = guiW * (open ? Mth.lerp(ease, 0.50F, 0.42F) : Mth.lerp(ease, 0.44F, 0.42F));
        float cy = guiH * (0.515F + (open ? 0.03F : 0.015F) * (1.0F - ease));
        float panelW = Mth.clamp(guiW * 0.30F, 148.0F, 214.0F);
        float rowH = Mth.clamp((guiH - 124.0F) / 6.0F, 24.0F, 36.0F);
        float panelH = PANEL_HEADER + 6.0F * rowH + 8.0F;
        float slide = (1.0F - ease) * (open ? (panelW + 34.0F) : 22.0F);
        float panelX = guiW - panelW - 22.0F + slide;
        float panelY = (guiH - panelH) * 0.5F - 6.0F;
        return new Layout(cx, cy, scale, panelX, panelY, panelW, panelH, rowH);
    }

    private static int pickPanelRow(double mouseX, double mouseY, Layout layout) {
        if (mouseX < layout.panelX + 8 || mouseX > layout.panelX + layout.panelW - 8) return -1;
        for (int slot = 0; slot < DeadpoolRackLayout.SLOT_COUNT; slot++) {
            float rowY = layout.panelY + PANEL_HEADER + slot * layout.rowH;
            if (mouseY >= rowY && mouseY < rowY + layout.rowH - 3.0F) return slot;
        }
        return -1;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void render(RenderGuiOverlayEvent.Post event) {
        if (event.getOverlay() != VanillaGuiOverlay.HOTBAR.type()) return;
        Minecraft mc = Minecraft.getInstance();
        DeadpoolRackClient.pollInput(mc);
        if (!open && openPos <= 0.001F && Math.abs(openVel) < 0.01F) return;
        AbstractClientPlayer player = mc.player;
        if (player == null || mc.level == null || !player.isAlive() || player.isSpectator()
                || !Deadpool.powered(player) || !DeadpoolSuits.wearingFullSuit(player)) {
            forceClose(mc, false);
            return;
        }
        if (!(mc.getEntityRenderDispatcher().getRenderer(player) instanceof PlayerRenderer renderer)) return;

        int guiW = mc.getWindow().getGuiScaledWidth();
        int guiH = mc.getWindow().getGuiScaledHeight();
        long now = System.nanoTime();
        float dt = lastFrameNanos == 0L ? 0.016F
            : Mth.clamp((now - lastFrameNanos) / 1_000_000_000.0F, 0.0F, 0.05F);
        lastFrameNanos = now;

        var openSpring = DeadpoolRackAnim.stepOpen(openPos, openVel, open, dt);
        openPos = openSpring.position();
        openVel = openSpring.velocity();
        if (!open && openPos < 0.001F) {
            openPos = 0.0F;
            openVel = 0.0F;
            hoveredSlot = -1;
            hoveredPanelRow = -1;
            return;
        }
        var zoomSpring = DeadpoolRackAnim.stepSpring(zoom, zoomVel, zoomTarget, dt, 180.0F, 22.0F);
        zoom = zoomSpring.position();
        zoomVel = zoomSpring.velocity();

        Layout layout = computeLayout(guiW, guiH, openPos, zoom);
        double[] mouse = mouseGui(mc);

        // 1. 拖动旋转（松手后保留速度进入惯性衰减）或惯性滑动。
        if (open) {
            if (leftDown && !dragging
                    && Math.hypot(mouse[0] - dragStartX, mouse[1] - dragStartY) > 4.0D) {
                dragging = true;
                lastDragX = mouse[0];
                lastDragY = mouse[1];
                pressSlot = -1;
            }
            if (dragging || rotateDrag) {
                float dx = (float) (mouse[0] - lastDragX);
                float dy = (float) (mouse[1] - lastDragY);
                lastDragX = mouse[0];
                lastDragY = mouse[1];
                yaw += dx * 0.58F;
                pitch = Mth.clamp(pitch + dy * 0.34F, PITCH_MIN, PITCH_MAX);
                float safeDt = Math.max(dt, 0.008F);
                yawVel = Mth.lerp(0.55F, yawVel, Mth.clamp(dx * 0.58F / safeDt, -720.0F, 720.0F));
                pitchVel = Mth.lerp(0.55F, pitchVel, Mth.clamp(dy * 0.34F / safeDt, -360.0F, 360.0F));
            } else {
                var iy = DeadpoolRackAnim.stepInertia(yaw, yawVel, -1.0E7F, 1.0E7F, 4.2F, dt);
                yaw = iy.value();
                yawVel = iy.velocity();
                var ip = DeadpoolRackAnim.stepInertia(pitch, pitchVel, PITCH_MIN, PITCH_MAX, 4.8F, dt);
                pitch = ip.value();
                pitchVel = ip.velocity();
            }
        } else {
            var iy = DeadpoolRackAnim.stepInertia(yaw, yawVel, -1.0E7F, 1.0E7F, 5.5F, dt);
            yaw = iy.value();
            yawVel = iy.velocity();
            var ip = DeadpoolRackAnim.stepInertia(pitch, pitchVel, PITCH_MIN, PITCH_MAX, 6.0F, dt);
            pitch = ip.value();
            pitchVel = ip.velocity();
        }

        float ease = Mth.clamp(openPos, 0.0F, 1.0F);
        float renderYaw = yaw + (open ? (1.0F - DeadpoolRackAnim.easeOutCubic(ease)) * 22.0F : 0.0F);
        int localId = player.getId();
        int occupiedMask = DeadpoolRackClient.occupiedMask(localId);

        // 2. 悬停判定：3D 挂件命中优先于列表行，两者共用同一个槽位高亮；默认不把空槽当作武士刀拾取。
        if (open) {
            int picked = DeadpoolRackLayout.pickSlot(mouse[0], mouse[1], layout.cx, layout.cy, layout.scale,
                renderYaw, pitch, 0.0F, occupiedMask, false);
            int panelRow = openPos > 0.15F ? pickPanelRow(mouse[0], mouse[1], layout) : -1;
            hoveredPanelRow = panelRow;
            hoveredSlot = picked >= 0 ? picked : panelRow;
        } else {
            hoveredPanelRow = -1;
            hoveredSlot = -1;
        }
        for (int slot = 0; slot < hoverPos.length; slot++) {
            float target = open && hoveredSlot == slot ? 1.0F : 0.0F;
            var next = DeadpoolRackAnim.stepHover(hoverPos[slot], hoverVel[slot], target, dt);
            hoverPos[slot] = next.position();
            hoverVel[slot] = next.velocity();
        }

        // 3. 渲染：背景、角色（带透明渐显/渐隐）、面板、悬停光效与名称提示。
        GuiGraphics g = event.getGuiGraphics();
        float timeSec = (now % 60_000_000_000L) / 1_000_000_000.0F;
        float fade = DeadpoolRackAnim.smoothstep(ease);
        renderBackdrop(g, guiW, guiH, fade);
        renderGroundShadow(g, layout, fade, timeSec);
        renderCharacter(g, mc, player, renderer, layout, renderYaw, pitch, event.getPartialTick(), fade, guiW, guiH);
        if (fade > 0.01F) {
            renderSlotPanel(g, mc, layout, ease, fade, occupiedMask);
        }
        if (open && hoveredSlot >= 0) {
            renderHoverHighlight(g, mc, player, layout, renderYaw, pitch, fade, timeSec, occupiedMask, mouse[0], mouse[1]);
        }
    }

    private static void renderBackdrop(GuiGraphics g, int guiW, int guiH, float ease) {
        g.fillGradient(0, 0, guiW, guiH,
            withAlpha(0x05070B, 0.86F * ease), withAlpha(0x111522, 0.76F * ease));
        g.fillGradient(0, 0, guiW, Math.max(1, guiH / 3),
            withAlpha(0x000000, 0.45F * ease), withAlpha(0x000000, 0.0F));
        g.fillGradient(0, guiH - Math.max(1, guiH / 3), guiW, guiH,
            withAlpha(0x000000, 0.0F), withAlpha(0x000000, 0.55F * ease));
        g.fill(0, 0, guiW, 2, withAlpha(ACCENT, 0.78F * ease));
        g.fill(0, guiH - 2, guiW, guiH, withAlpha(ACCENT, 0.58F * ease));
    }

    private static void renderGroundShadow(GuiGraphics g, Layout layout, float ease, float timeSec) {
        float breathe = 0.85F + 0.15F * Mth.sin(timeSec * 1.8F);
        float baseY = layout.cy + layout.scale * 0.95F;
        float radius = layout.scale * 0.52F * breathe;
        for (int i = 0; i < 4; i++) {
            float t = i / 3.0F;
            float halfW = radius * (1.0F - t * 0.68F);
            float y = baseY + i * 1.5F;
            float alpha = (0.32F - t * 0.065F) * ease;
            g.fill(Math.round(layout.cx - halfW), Math.round(y), Math.round(layout.cx + halfW),
                Math.round(y + 3.0F), withAlpha(0x000000, alpha));
        }
    }

    private static void renderCharacter(GuiGraphics g, Minecraft mc, AbstractClientPlayer player,
                                        PlayerRenderer renderer, Layout layout, float renderYaw, float pitch,
                                        float partialTick, float alpha, int guiW, int guiH) {
        if (alpha <= 0.01F) return;
        g.flush();
        boolean useFadeTarget = alpha < 0.99F;
        TextureTarget target = useFadeTarget ? ensureCharTarget(mc) : null;
        if (target != null) {
            target.setClearColor(0.0F, 0.0F, 0.0F, 0.0F);
            target.clear(Minecraft.ON_OSX);
            target.bindWrite(true);
        }
        try {
            drawCharacterDirect(g, mc, player, renderer, layout, renderYaw, pitch, partialTick);
        } finally {
            if (target != null) {
                mc.getMainRenderTarget().bindWrite(true);
            }
        }
        if (target != null) {
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.setShader(GameRenderer::getPositionTexShader);
            RenderSystem.setShaderTexture(0, target.getColorTextureId());
            RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, alpha);
            Matrix4f mat = g.pose().last().pose();
            BufferBuilder buf = Tesselator.getInstance().getBuilder();
            buf.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
            buf.vertex(mat, 0.0F, guiH, 0.0F).uv(0.0F, 0.0F).endVertex();
            buf.vertex(mat, guiW, guiH, 0.0F).uv(1.0F, 0.0F).endVertex();
            buf.vertex(mat, guiW, 0.0F, 0.0F).uv(1.0F, 1.0F).endVertex();
            buf.vertex(mat, 0.0F, 0.0F, 0.0F).uv(0.0F, 1.0F).endVertex();
            BufferUploader.drawWithShader(buf.end());
            RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
            RenderSystem.depthMask(true);
        }
    }

    private static TextureTarget ensureCharTarget(Minecraft mc) {
        int w = Math.max(1, mc.getMainRenderTarget().width);
        int h = Math.max(1, mc.getMainRenderTarget().height);
        if (charTarget == null) {
            charTarget = new TextureTarget(w, h, true, Minecraft.ON_OSX);
        } else if (charTarget.width != w || charTarget.height != h) {
            charTarget.resize(w, h, Minecraft.ON_OSX);
        }
        return charTarget;
    }

    private static void drawCharacterDirect(GuiGraphics g, Minecraft mc, AbstractClientPlayer player,
                                            PlayerRenderer renderer, Layout layout, float renderYaw, float pitch,
                                            float partialTick) {
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        RenderSystem.enableDepthTest();
        Lighting.setupForEntityInInventory();
        PoseStack pose = g.pose();
        pose.pushPose();
        // 与 DeadpoolRackLayout.project 的变换链完全一致：外层 T(center) * S(scale) * Rz(180) * Rx(pitch) * Ry(yaw) * T(0,-0.9375,0)。
        pose.translate(layout.cx, layout.cy, 50.0F);
        pose.scale(layout.scale, layout.scale, -layout.scale);
        pose.mulPose(new Quaternionf().rotationZ((float) Math.PI));
        pose.mulPose(Axis.XP.rotationDegrees(pitch));
        pose.mulPose(Axis.YP.rotationDegrees(renderYaw));
        pose.translate(0.0F, -0.9375F, 0.0F);

        float savedYBody = player.yBodyRot;
        float savedYBodyO = player.yBodyRotO;
        float savedYHead = player.yHeadRot;
        float savedYHeadO = player.yHeadRotO;
        float savedXRot = player.getXRot();
        float savedXRotO = player.xRotO;
        player.yBodyRot = 0.0F;
        player.yBodyRotO = 0.0F;
        player.yHeadRot = 0.0F;
        player.yHeadRotO = 0.0F;
        player.setXRot(0.0F);
        player.xRotO = 0.0F;
        try {
            RenderSystem.runAsFancy(() -> renderer.render(player, 0.0F, partialTick, pose, buffers, 0xF000F0));
        } finally {
            player.yBodyRot = savedYBody;
            player.yBodyRotO = savedYBodyO;
            player.yHeadRot = savedYHead;
            player.yHeadRotO = savedYHeadO;
            player.setXRot(savedXRot);
            player.xRotO = savedXRotO;
        }
        buffers.endBatch();
        pose.popPose();
        g.flush();
        Lighting.setupFor3DItems();
        RenderSystem.disableDepthTest();
    }

    private static void renderSlotPanel(GuiGraphics g, Minecraft mc, Layout layout, float ease, float fade, int occupiedMask) {
        float panelAlpha = open ? Mth.clamp((ease - 0.12F) / 0.58F, 0.0F, 1.0F) : fade;
        if (panelAlpha <= 0.01F) return;
        int x0 = Math.round(layout.panelX);
        int y0 = Math.round(layout.panelY);
        int x1 = Math.round(layout.panelX + layout.panelW);
        int y1 = y0 + Math.round(layout.panelH);

        drawRoundedBox(g, x0, y0, x1, y1,
            withAlpha(0x10131B, 0.94F * panelAlpha), withAlpha(0x7A1A20, 0.85F * panelAlpha));
        g.fill(x0, y0 + 10, x0 + 3, y1 - 10, withAlpha(ACCENT, 0.95F * panelAlpha));
        g.fill(x0 + 8, y0 + PANEL_HEADER - 2, x1 - 8, y0 + PANEL_HEADER - 1,
            withAlpha(0xFFFFFF, 0.10F * panelAlpha));

        Component title = Component.translatable("hud.xgeneration.deadpool.rack.ui.title");
        g.drawString(mc.font, title, x0 + 14, y0 + 11, withAlpha(0xF8FAFC, panelAlpha), false);
        String count = Integer.bitCount(occupiedMask) + " / " + DeadpoolRackLayout.SLOT_COUNT;
        g.drawString(mc.font, count, x1 - 12 - mc.font.width(count), y0 + 11,
            withAlpha(0xF3C37A, panelAlpha), false);
        Component subtitle = Component.translatable("hud.xgeneration.deadpool.rack.ui.subtitle");
        g.drawString(mc.font, subtitle, x0 + 14, y0 + 24, withAlpha(0x8B93A7, panelAlpha), false);

        for (int slot = 0; slot < DeadpoolRackLayout.SLOT_COUNT; slot++) {
            // 展开时紧凑错峰滑入；松手收束时全部条目与面板同步平滑渐隐，不逐行突兀消失。
            float rowT = open ? Mth.clamp((ease - 0.05F - slot * 0.025F) / 0.42F, 0.0F, 1.0F) : 1.0F;
            if (rowT <= 0.01F) continue;
            float rowEase = DeadpoolRackAnim.easeOutCubic(rowT);
            int rowX = Math.round(layout.panelX + 8.0F + (1.0F - rowEase) * 18.0F);
            int rowW = Math.round(layout.panelW - 16.0F);
            int rowY = Math.round(layout.panelY + PANEL_HEADER + slot * layout.rowH);
            int rowH = Math.max(18, Math.round(layout.rowH - 3.0F));
            boolean hovered = slot == hoveredSlot || slot == hoveredPanelRow;
            float rowAlpha = Mth.clamp(rowEase * panelAlpha, 0.0F, 1.0F);

            int background = hovered
                ? withAlpha(0x2A1519, 0.96F * rowAlpha)
                : withAlpha(0x181C27, 0.88F * rowAlpha);
            drawRoundedBox(g, rowX, rowY, rowX + rowW, rowY + rowH, background, 0);
            if (hovered) {
                g.fill(rowX + 1, rowY + 3, rowX + 3, rowY + rowH - 3, withAlpha(ACCENT, 0.98F * rowAlpha));
                g.fill(rowX + 6, rowY, rowX + rowW - 2, rowY + 1, withAlpha(0xE0B15A, 0.55F * rowAlpha));
            }

            // 槽位序号徽标
            int badgeX = rowX + 8;
            int badgeY = rowY + Math.max(2, (rowH - 18) / 2);
            drawRoundedBox(g, badgeX, badgeY, badgeX + 18, badgeY + 18,
                withAlpha(hovered ? 0x7A1A20 : 0x222838, 0.95F * rowAlpha), 0);
            g.drawCenteredString(mc.font, String.valueOf(slot + 1), badgeX + 9, badgeY + 5,
                withAlpha(hovered ? 0xFFF2D0 : 0xC7CEDC, rowAlpha));

            ItemStack stack = DeadpoolRackClient.slotStack(mc.player == null ? -1 : mc.player.getId(), slot);
            boolean occupied = !stack.isEmpty();
            int iconX = rowX + 33;
            int iconY = rowY + Math.max(1, (rowH - 16) / 2);
            if (occupied) {
                g.renderItem(stack, iconX, iconY);
                g.renderItemDecorations(mc.font, stack, iconX, iconY);
            } else {
                drawEmptySlotGlyph(g, iconX, iconY, rowAlpha);
            }

            int textX = rowX + 58;
            int nameY;
            int itemY;
            if (rowH >= 30) {
                nameY = rowY + 6;
                itemY = rowY + 17;
            } else {
                nameY = rowY + 2;
                itemY = rowY + 11;
            }
            Component slotName = Component.translatable(DeadpoolRackLayout.slotTranslationKey(slot));
            Component itemName = occupied ? stack.getHoverName()
                : Component.translatable("hud.xgeneration.deadpool.rack.ui.slot_empty");
            g.drawString(mc.font, slotName, textX, nameY,
                withAlpha(hovered ? 0xF6C987 : 0x8B93A7, rowAlpha), false);
            g.drawString(mc.font, itemName, textX, itemY,
                withAlpha(occupied ? 0xF1F5F9 : 0x5B6478, rowAlpha), false);
        }

        // 面板底部操作提示（两行，适配窄屏）。
        int hintY = y1 + 6;
        if (hintY + 22 <= mc.getWindow().getGuiScaledHeight()) {
            g.drawString(mc.font, Component.translatable("hud.xgeneration.deadpool.rack.ui.hint_controls"),
                x0, hintY, withAlpha(0x9AA4B8, panelAlpha), false);
            g.drawString(mc.font, Component.translatable("hud.xgeneration.deadpool.rack.ui.hint_click"),
                x0, hintY + 11, withAlpha(0x9AA4B8, panelAlpha), false);
        }
    }

    private static void renderHoverHighlight(GuiGraphics g, Minecraft mc, AbstractClientPlayer player,
                                             Layout layout, float renderYaw, float pitch, float ease,
                                             float timeSec, int occupiedMask, double mouseX, double mouseY) {
        int slot = hoveredSlot;
        float facing = DeadpoolRackLayout.backFacing(renderYaw, pitch, 0.0F);
        PoseStack pose = g.pose();
        pose.pushPose();
        // 提升至 3D 角色（z≈50）与物品图标之上的最顶层，避免任何深度穿模遮挡。
        pose.translate(0.0F, 0.0F, 400.0F);
        if (DeadpoolRackLayout.backVisible(slot, facing)) {
            float[] anchor = DeadpoolRackLayout.modelAnchorPx(slot);
            float[] tip = DeadpoolRackLayout.modelHitTipPx(slot);
            float[] screenAnchor = DeadpoolRackLayout.project(anchor, layout.scale, layout.cx, layout.cy,
                renderYaw, pitch, 0.0F);
            float[] screenTip = DeadpoolRackLayout.project(tip, layout.scale, layout.cx, layout.cy,
                renderYaw, pitch, 0.0F);
            float pulse = 0.5F + 0.5F * Mth.sin(timeSec * 6.5F);
            // 沿挂件长轴绘制的柔和金色光带，随悬停脉冲呼吸。
            drawGlowSegment(g, screenAnchor[0], screenAnchor[1], screenTip[0], screenTip[1],
                withAlpha(0xFFD27A, (0.22F + 0.24F * pulse) * ease), 7.0F);
            drawGlowSegment(g, screenAnchor[0], screenAnchor[1], screenTip[0], screenTip[1],
                withAlpha(0xFFF4D2, (0.55F + 0.30F * pulse) * ease), 2.2F);
        }

        boolean occupied = (occupiedMask & (1 << slot)) != 0;
        boolean canStoreHere = !occupied && !player.getMainHandItem().isEmpty();
        ItemStack stack = DeadpoolRackClient.slotStack(player.getId(), slot);
        Component slotName = Component.translatable(DeadpoolRackLayout.slotTranslationKey(slot));
        Component display = occupied ? stack.getHoverName()
            : Component.translatable("hud.xgeneration.deadpool.rack.ui.slot_empty");
        Component line1 = Component.empty().append(display).append(Component.literal(" · ")).append(slotName);
        Component line2 = Component.translatable(occupied
            ? "hud.xgeneration.deadpool.rack.ui.draw"
            : (canStoreHere ? "hud.xgeneration.deadpool.rack.ui.store_here" : "hud.xgeneration.deadpool.rack.empty_slot"));
        int textW = Math.max(mc.font.width(line1), mc.font.width(line2));
        int tipW = textW + 16;
        int tipH = 30;
        int guiW = mc.getWindow().getGuiScaledWidth();
        int guiH = mc.getWindow().getGuiScaledHeight();
        int tipX = (int) Math.round(mouseX + 12.0D);
        int tipY = (int) Math.round(mouseY - 14.0D);
        if (tipX + tipW > guiW - 6) tipX = (int) Math.round(mouseX - tipW - 12.0D);
        tipX = Mth.clamp(tipX, 6, Math.max(6, guiW - tipW - 6));
        tipY = Mth.clamp(tipY, 6, Math.max(6, guiH - tipH - 6));
        drawRoundedBox(g, tipX, tipY, tipX + tipW, tipY + tipH,
            withAlpha(0x0A0D14, 0.94F * ease), withAlpha(0xE0B15A, 0.85F * ease));
        g.drawString(mc.font, line1, tipX + 8, tipY + 5, withAlpha(0xFFF2D0, ease), false);
        g.drawString(mc.font, line2, tipX + 8, tipY + 16,
            withAlpha((occupied || canStoreHere) ? 0xE5E7EB : 0x9CA3AF, ease), false);
        g.flush();
        pose.popPose();
    }

    private static void drawGlowSegment(GuiGraphics g, float ax, float ay, float bx, float by,
                                        int color, float width) {
        float dx = bx - ax;
        float dy = by - ay;
        float len = (float) Math.hypot(dx, dy);
        if (len < 0.5F) return;
        float angle = (float) Math.toDegrees(Math.atan2(dy, dx));
        PoseStack pose = g.pose();
        pose.pushPose();
        pose.translate(ax, ay, 0.0F);
        pose.mulPose(Axis.ZP.rotationDegrees(angle));
        float half = width * 0.5F;
        g.fill(Math.round(-half), Math.round(-half), Math.round(len + half), Math.round(half), color);
        g.fill(Math.round(-half - 1.0F), Math.round(-half + 1.0F), Math.round(-half + 1.0F),
            Math.round(half - 1.0F), color);
        g.fill(Math.round(len + half - 1.0F), Math.round(-half + 1.0F), Math.round(len + half + 1.0F),
            Math.round(half - 1.0F), color);
        pose.popPose();
    }

    private static void drawDefaultKatanaGlyph(GuiGraphics g, int centerX, int centerY, int slot, float alpha) {
        PoseStack pose = g.pose();
        pose.pushPose();
        pose.translate(centerX, centerY, 0.0F);
        pose.mulPose(Axis.ZP.rotationDegrees(slot == DeadpoolRackLayout.KATANA_RIGHT ? 35.0F : -35.0F));
        g.fill(-1, -8, 1, 3, withAlpha(0xD9DEE8, alpha));
        g.fill(-1, 3, 1, 4, withAlpha(0xE0B15A, alpha));
        g.fill(-1, 4, 1, 8, withAlpha(ACCENT, alpha));
        pose.popPose();
    }

    private static void drawEmptySlotGlyph(GuiGraphics g, int x, int y, float alpha) {
        int color = withAlpha(0x4B5563, alpha);
        g.fill(x, y, x + 16, y + 1, color);
        g.fill(x, y + 15, x + 16, y + 16, color);
        g.fill(x, y, x + 1, y + 16, color);
        g.fill(x + 15, y, x + 16, y + 16, color);
        g.fill(x + 7, y + 4, x + 9, y + 12, withAlpha(0x374151, alpha));
        g.fill(x + 4, y + 7, x + 12, y + 9, withAlpha(0x374151, alpha));
    }

    private static void drawRoundedBox(GuiGraphics g, int x0, int y0, int x1, int y1, int fill, int border) {
        if (x1 <= x0 || y1 <= y0) return;
        g.fill(x0 + 2, y0, x1 - 2, y1, fill);
        g.fill(x0, y0 + 2, x0 + 2, y1 - 2, fill);
        g.fill(x1 - 2, y0 + 2, x1, y1 - 2, fill);
        g.fill(x0 + 2, y0 + 1, x0 + 4, y0 + 2, fill);
        g.fill(x1 - 4, y0 + 1, x1 - 2, y0 + 2, fill);
        g.fill(x0 + 2, y1 - 2, x0 + 4, y1 - 1, fill);
        g.fill(x1 - 4, y1 - 2, x1 - 2, y1 - 1, fill);
        if ((border >>> 24) == 0) return;
        g.fill(x0 + 2, y0, x1 - 2, y0 + 1, border);
        g.fill(x0 + 2, y1 - 1, x1 - 2, y1, border);
        g.fill(x0, y0 + 2, x0 + 1, y1 - 2, border);
        g.fill(x1 - 1, y0 + 2, x1, y1 - 2, border);
        g.fill(x0 + 1, y0 + 1, x0 + 2, y0 + 2, border);
        g.fill(x1 - 2, y0 + 1, x1 - 1, y0 + 2, border);
        g.fill(x0 + 1, y1 - 2, x0 + 2, y1 - 1, border);
        g.fill(x1 - 2, y1 - 2, x1 - 1, y1 - 1, border);
    }

    private static int withAlpha(int rgb, float alpha) {
        int a = Math.round(Mth.clamp(alpha, 0.0F, 1.0F) * 255.0F);
        return (a << 24) | (rgb & 0xFFFFFF);
    }
}