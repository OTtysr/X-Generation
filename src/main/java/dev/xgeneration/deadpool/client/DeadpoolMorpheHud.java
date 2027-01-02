package dev.xgeneration.deadpool.client;

import dev.xgengine.core.EngineId;
import dev.xgengine.ui.EngineUiDocument;
import dev.xgengine.ui.morphe.MorpheHudDrawPlan;
import dev.xgeneration.XGeneration;
import dev.xgeneration.deadpool.Deadpool;
import dev.xgeneration.deadpool.engine.DeadpoolKit;
import dev.xgeneration.weapon.DeadpoolKatana;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Vanilla-style pixel tactical HUD driven by XG ModEngine 0.26.0 {@link EngineUiDocument}
 * and {@link MorpheHudDrawPlan} ({@link MorpheHudDrawPlan.Style#VANILLA}).
 * Displays combo stage pips (1-4), deflect guard lamp, and combat-roll readiness bar
 * strictly via fill/pip geometry with zero numeric readouts (per AGENTS.md).
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class DeadpoolMorpheHud {
    private static final int ROLL_COOLDOWN_MAX = 24;
    private static volatile EngineUiDocument.Resolved resolved;

    private DeadpoolMorpheHud() {}

    private static EngineUiDocument.Resolved resolvedDoc() {
        EngineUiDocument.Resolved r = resolved;
        if (r == null) {
            r = DeadpoolKit.get().hudDocument.resolve(java.util.Set.of(), java.util.Set.of());
            resolved = r;
        }
        return r;
    }

    /** Pure pixel draw-plan builder usable both at runtime and in offline Java 17 checks. */
    public static List<MorpheHudDrawPlan.Command> planHud(
        int guiWidth, int guiHeight, boolean visible, int comboStage, boolean deflectActive, float rollReadyRatio
    ) {
        return dev.xgeneration.deadpool.engine.DeadpoolEnginePure.planHud(
            guiWidth, guiHeight, visible, comboStage, deflectActive, rollReadyRatio);
    }

    @SubscribeEvent
    public static void onRenderOverlay(RenderGuiOverlayEvent.Post event) {
        if (event.getOverlay() != VanillaGuiOverlay.HOTBAR.type()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.options.hideGui || mc.screen != null) return;
        if (!Deadpool.powered(mc.player) || !mc.player.isAlive() || mc.player.isSpectator()) return;
        if (DeadpoolClient.isLocalDowned()) return;

        int combo = DeadpoolEngineClient.localComboStage();
        boolean deflect = DeadpoolEngineClient.localDeflectActive();
        int rollCd = DeadpoolEngineClient.localRollCooldown();
        boolean holdingKatana = DeadpoolKatana.isHoldingAny(mc.player);
        boolean visible = holdingKatana || combo > 0 || deflect || rollCd > 0;
        if (!visible) return;

        float rollReady = 1.0F - Math.max(0.0F, Math.min(1.0F, rollCd / (float) ROLL_COOLDOWN_MAX));
        int w = mc.getWindow().getGuiScaledWidth();
        int h = mc.getWindow().getGuiScaledHeight();
        List<MorpheHudDrawPlan.Command> plan = planHud(w, h, true, combo, deflect, rollReady);

        GuiGraphics g = event.getGuiGraphics();
        for (MorpheHudDrawPlan.Command cmd : plan) {
            if (cmd instanceof MorpheHudDrawPlan.Fill fill) {
                EngineUiDocument.Rect r = fill.rect();
                g.fill(r.x(), r.y(), r.right(), r.bottom(), fill.color().argb());
            }
        }
    }
}
