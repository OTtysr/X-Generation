package dev.xgeneration.deadpool.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.xgengine.ui.EngineUiDocument;
import dev.xgengine.ui.morphe.MorpheHudDrawPlan;
import dev.xgeneration.XGeneration;
import dev.xgeneration.deadpool.Deadpool;
import dev.xgeneration.deadpool.engine.DeadpoolKit;
import dev.xgeneration.weapon.DeadpoolKatana;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;

/**
 * 死侍持刀战术准星环 HUD：紧凑环绕准星中心的动态四段连斩弧环、格挡脉冲光环与翻滚冷却内环，
 * 仅以颜色、旋转与弧度展示状态，不显示任何数值（遵守 AGENTS.md）。
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class DeadpoolMorpheHud {
    private static final int ROLL_COOLDOWN_MAX = 24;
    private static volatile EngineUiDocument.Resolved resolved;

    private static long lastFrameNanos;
    private static float visAlpha;
    private static int lastCombo;
    private static float comboPop;
    private static float ringAngleDeg;
    private static float targetRingAngleDeg;
    private static float smoothRollReady = 1.0F;
    private static float rollReadyFlash;
    private static boolean wasRollCooling;
    private static float deflectPulse;

    private DeadpoolMorpheHud() {}

    private static EngineUiDocument.Resolved resolvedDoc() {
        EngineUiDocument.Resolved r = resolved;
        if (r == null) {
            r = DeadpoolKit.get().hudDocument.resolve(java.util.Set.of(), java.util.Set.of());
            resolved = r;
        }
        return r;
    }

    /** Pure pixel draw-plan builder kept for offline Java 17 checks. */
    public static List<MorpheHudDrawPlan.Command> planHud(
        int guiWidth, int guiHeight, boolean visible, int comboStage, boolean deflectActive, float rollReadyRatio
    ) {
        return dev.xgeneration.deadpool.engine.DeadpoolEnginePure.planHud(
            guiWidth, guiHeight, visible, comboStage, deflectActive, rollReadyRatio);
    }

    @SubscribeEvent
    public static void onRenderOverlay(RenderGuiOverlayEvent.Post event) {
        if (event.getOverlay() != VanillaGuiOverlay.CROSSHAIR.type()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.options.hideGui || mc.screen != null) {
            lastFrameNanos = 0L;
            return;
        }
        boolean aliveDeadpool = Deadpool.powered(mc.player) && mc.player.isAlive()
            && !mc.player.isSpectator() && !DeadpoolClient.isLocalDowned();

        long now = System.nanoTime();
        float dt = (lastFrameNanos == 0L) ? (1.0F / 60.0F)
            : Math.min(0.05F, Math.max(0.0005F, (now - lastFrameNanos) / 1_000_000_000.0F));
        lastFrameNanos = now;

        int combo = aliveDeadpool ? DeadpoolEngineClient.localComboStage() : 0;
        boolean deflect = aliveDeadpool && DeadpoolEngineClient.localDeflectActive();
        int rollCd = aliveDeadpool ? DeadpoolEngineClient.localRollCooldown() : 0;
        boolean holdingKatana = aliveDeadpool && DeadpoolKatana.isHoldingAny(mc.player);
        boolean wantVisible = aliveDeadpool && (holdingKatana || combo > 0 || deflect || rollCd > 0);

        // 平滑显隐与缩放过渡
        float fadeRate = wantVisible ? 11.0F : 9.0F;
        visAlpha += ((wantVisible ? 1.0F : 0.0F) - visAlpha) * Math.min(1.0F, dt * fadeRate);
        if (visAlpha < 0.015F) {
            visAlpha = 0.0F;
            lastCombo = 0;
            comboPop = 0.0F;
            deflectPulse = 0.0F;
            return;
        }

        // 连斩推进时的爆发弹跳与旋转加速
        if (combo > lastCombo) {
            comboPop = 1.0F;
            targetRingAngleDeg += (combo >= 4) ? 55.0F : 32.0F;
        } else if (combo == 0 && lastCombo > 0) {
            comboPop = Math.max(comboPop, 0.35F);
        }
        lastCombo = combo;
        comboPop = Math.max(0.0F, comboPop - dt * 5.2F);

        // 平时缓慢呼吸旋转，连斩与格挡时加快
        float idleSpin = deflect ? 135.0F : (combo >= 4 ? 70.0F : (combo > 0 ? 32.0F : 12.0F));
        targetRingAngleDeg += idleSpin * dt;
        ringAngleDeg += (targetRingAngleDeg - ringAngleDeg) * Math.min(1.0F, dt * 14.0F);

        // 翻滚冷却平滑插值 + 就绪瞬间闪光脉冲
        float rawRollReady = 1.0F - Math.max(0.0F, Math.min(1.0F, rollCd / (float) ROLL_COOLDOWN_MAX));
        smoothRollReady += (rawRollReady - smoothRollReady) * Math.min(1.0F, dt * 18.0F);
        if (rawRollReady < 0.99F) {
            wasRollCooling = true;
        } else if (wasRollCooling) {
            wasRollCooling = false;
            rollReadyFlash = 1.0F;
        }
        rollReadyFlash = Math.max(0.0F, rollReadyFlash - dt * 4.0F);

        // 格挡光环平滑展开
        deflectPulse += ((deflect ? 1.0F : 0.0F) - deflectPulse) * Math.min(1.0F, dt * 16.0F);

        float timeSec = (now % 100_000_000_000L) / 1_000_000_000.0F;
        float popEase = comboPop * comboPop;
        float stage4Breath = (combo >= 4) ? (0.42F * (float) Math.sin(timeSec * 14.0F)) : 0.0F;
        float appearScale = 0.84F + 0.16F * visAlpha;
        float radiusOffset = (popEase * 1.45F + stage4Breath) * appearScale;

        // 与原版 15x15 准星的整数像素中心严格对齐，避免偶数分辨率下偏移 0.5px
        int sw = mc.getWindow().getGuiScaledWidth();
        int sh = mc.getWindow().getGuiScaledHeight();
        float cx = ((sw - 15) / 2) + 7.5F;
        float cy = ((sh - 15) / 2) + 7.5F;

        GuiGraphics g = event.getGuiGraphics();
        Matrix4f mat = g.pose().last().pose();

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableDepthTest();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);

        // 1. 紧凑暗色底环轨道
        float baseIn = 7.8F * appearScale + radiusOffset * 0.5F;
        float baseOut = 10.1F * appearScale + radiusOffset;
        drawArc(mat, cx, cy, baseIn, baseOut, 0.0F, 360.0F, 36, withAlpha(0x46100C12, visAlpha));

        // 2. 四段动态旋转连斩弧环（紧凑贴合准星）
        float comboIn = 8.2F * appearScale + radiusOffset * 0.65F;
        float comboOut = 9.8F * appearScale + radiusOffset;
        for (int i = 0; i < 4; i++) {
            float startDeg = ringAngleDeg - 84.0F + i * 90.0F;
            float endDeg = startDeg + 76.0F;
            boolean active = combo >= (i + 1);
            boolean newest = active && (i + 1 == combo) && popEase > 0.05F;
            int color;
            if (active) {
                if (newest) {
                    color = lerpColor(combo >= 4 ? 0xF5FF6B2B : 0xECE6263A, 0xFFFFF2E0, popEase * 0.72F);
                } else {
                    color = (combo >= 4) ? 0xF5FF6B2B : 0xECE6263A;
                }
            } else {
                color = 0x5236242C;
            }
            float segOut = newest ? (comboOut + popEase * 0.65F) : comboOut;
            drawArc(mat, cx, cy, comboIn, segOut, startDeg, endDeg, 10, withAlpha(color, visAlpha));
        }

        // 3. 翻滚冷却细内环（平滑填充 + 就绪白金闪光）
        float rollIn = 6.3F * appearScale;
        float rollOut = 7.2F * appearScale;
        if (smoothRollReady < 0.995F) {
            drawArc(mat, cx, cy, rollIn, rollOut, -90.0F, -90.0F + 360.0F * smoothRollReady, 28,
                withAlpha(0xDCF2C45A, visAlpha));
        } else {
            int idleRollCol = rollReadyFlash > 0.02F
                ? lerpColor(0x3CFFFFFF, 0xF0FFF6CC, rollReadyFlash)
                : 0x3CFFFFFF;
            float flashPad = rollReadyFlash * 0.7F;
            drawArc(mat, cx, cy, rollIn, rollOut + flashPad, 0.0F, 360.0F, 28, withAlpha(idleRollCol, visAlpha));
        }

        // 4. 格挡弹反激活光环（双段旋转青白能量弧）
        if (deflectPulse > 0.02F) {
            float dIn = (10.4F + 0.35F * (float) Math.sin(timeSec * 18.0F)) * appearScale;
            float dOut = dIn + 1.15F * deflectPulse;
            float spin = -ringAngleDeg * 1.4F;
            int dCol = withAlpha(0xEB7CEEFF, visAlpha * deflectPulse);
            drawArc(mat, cx, cy, dIn, dOut, spin, spin + 150.0F, 18, dCol);
            drawArc(mat, cx, cy, dIn, dOut, spin + 180.0F, spin + 330.0F, 18, dCol);
        }

        RenderSystem.enableDepthTest();
        RenderSystem.disableBlend();
    }

    private static int withAlpha(int argb, float factor) {
        int a = Math.max(0, Math.min(255, Math.round(((argb >>> 24) & 0xFF) * factor)));
        return (a << 24) | (argb & 0x00FFFFFF);
    }

    private static int lerpColor(int c1, int c2, float t) {
        float k = Math.max(0.0F, Math.min(1.0F, t));
        int a = Math.round(((c1 >>> 24) & 0xFF) + (((c2 >>> 24) & 0xFF) - ((c1 >>> 24) & 0xFF)) * k);
        int r = Math.round(((c1 >>> 16) & 0xFF) + (((c2 >>> 16) & 0xFF) - ((c1 >>> 16) & 0xFF)) * k);
        int g = Math.round(((c1 >>> 8) & 0xFF) + (((c2 >>> 8) & 0xFF) - ((c1 >>> 8) & 0xFF)) * k);
        int b = Math.round((c1 & 0xFF) + ((c2 & 0xFF) - (c1 & 0xFF)) * k);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static void drawArc(
        Matrix4f mat, float cx, float cy, float innerR, float outerR,
        float startDeg, float endDeg, int steps, int argb
    ) {
        if (steps <= 0 || endDeg <= startDeg) return;
        float a = ((argb >>> 24) & 0xFF) / 255.0F;
        float r = ((argb >>> 16) & 0xFF) / 255.0F;
        float g = ((argb >>> 8) & 0xFF) / 255.0F;
        float b = (argb & 0xFF) / 255.0F;

        Tesselator tess = Tesselator.getInstance();
        BufferBuilder buf = tess.getBuilder();
        buf.begin(VertexFormat.Mode.TRIANGLE_STRIP, DefaultVertexFormat.POSITION_COLOR);
        for (int i = 0; i <= steps; i++) {
            double rad = Math.toRadians(startDeg + (endDeg - startDeg) * (i / (float) steps));
            float cos = (float) Math.cos(rad);
            float sin = (float) Math.sin(rad);
            buf.vertex(mat, cx + cos * outerR, cy + sin * outerR, 0.0F).color(r, g, b, a).endVertex();
            buf.vertex(mat, cx + cos * innerR, cy + sin * innerR, 0.0F).color(r, g, b, a).endVertex();
        }
        tess.end();
    }
}
