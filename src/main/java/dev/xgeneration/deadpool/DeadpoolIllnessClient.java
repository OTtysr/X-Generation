package dev.xgeneration.deadpool;

import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * 癌症中晚期客户端视觉与镜头不适感：
 * <ul>
 *   <li>随癌症阶段加重产生镜头眩晕微倾与呼吸沉重晃动；</li>
 *   <li>屏幕四周出现随心跳律动的暗沉压迫暗角；</li>
 *   <li>中晚期偶发“电影视角”（平滑滞后转向）阵发效果，结束或退出时自动恢复玩家原设置。</li>
 * </ul>
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class DeadpoolIllnessClient {
    private static int cinematicTicks;
    private static boolean managingCinematic;
    private static boolean savedSmoothCamera;

    private DeadpoolIllnessClient() {}

    /** 读取当前玩家癌症晚期强度（0.0 = 无/早期，1.0 = 100 阶段终末期）。 */
    private static float lateSeverity() {
        var mc = Minecraft.getInstance();
        var p = mc.player;
        if (p == null || !p.isAlive() || p.isSpectator() || !DeadpoolIllness.CANCER.isPresent()) return 0.0F;
        var inst = p.getEffect(DeadpoolIllness.CANCER.get());
        if (inst == null) return 0.0F;
        int stage = Math.min(100, inst.getAmplifier() + 1);
        if (stage < 20) return 0.0F;
        return Mth.clamp((stage - 20) / 80.0F, 0.0F, 1.0F);
    }

    private static void restoreCinematic(Minecraft mc) {
        if (managingCinematic) {
            mc.options.smoothCamera = savedSmoothCamera;
            managingCinematic = false;
        }
        cinematicTicks = 0;
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        var mc = Minecraft.getInstance();
        float late = lateSeverity();
        if (late <= 0.0F || mc.isPaused()) {
            if (late <= 0.0F) restoreCinematic(mc);
            return;
        }
        if (cinematicTicks > 0) {
            cinematicTicks--;
            if (cinematicTicks == 0) {
                restoreCinematic(mc);
            }
            return;
        }
        // 中晚期（约 35 阶段以上）偶发电影视角眩晕拖影（持续 5~10 秒）
        var p = mc.player;
        if (p != null && late >= 0.20F && p.tickCount % 40 == 0) {
            int chance = Math.max(12, Math.round(52.0F - 36.0F * late));
            if (p.getRandom().nextInt(chance) == 0) {
                savedSmoothCamera = mc.options.smoothCamera;
                mc.options.smoothCamera = true;
                managingCinematic = true;
                cinematicTicks = 100 + Math.round(100.0F * late);
            }
        }
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        restoreCinematic(Minecraft.getInstance());
    }

    @SubscribeEvent
    public static void onCameraAngles(ViewportEvent.ComputeCameraAngles event) {
        float late = lateSeverity();
        if (late <= 0.0F) return;
        var mc = Minecraft.getInstance();
        if (mc.player == null) return;
        double t = mc.player.tickCount + event.getPartialTick();
        // 越晚期，镜头翻滚倾斜与上下沉重起伏越明显
        float intensity = late * late;
        float boost = cinematicTicks > 0 ? 1.35F : 1.0F;
        float roll = (float) (Math.sin(t * 0.065D) * 4.2D + Math.sin(t * 0.17D) * 1.6D) * intensity * boost;
        float pitch = (float) (Math.sin(t * 0.085D) * 1.6D + Math.cos(t * 0.13D) * 0.8D) * intensity * boost;
        event.setRoll(event.getRoll() + roll);
        event.setPitch(event.getPitch() + pitch);
    }

    @SubscribeEvent
    public static void onRenderOverlay(RenderGuiOverlayEvent.Post event) {
        if (event.getOverlay() != VanillaGuiOverlay.VIGNETTE.type()) return;
        float late = lateSeverity();
        if (late <= 0.0F) return;
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.options.hideGui) return;
        GuiGraphics g = event.getGuiGraphics();
        int w = event.getWindow().getGuiScaledWidth();
        int h = event.getWindow().getGuiScaledHeight();
        double t = mc.player.tickCount + event.getPartialTick();
        float pulse = 0.78F + 0.22F * (float) Math.sin(t * 0.12D);
        float strength = late * pulse * (cinematicTicks > 0 ? 1.25F : 1.0F);
        int edgeAlpha = Mth.clamp(Math.round(145.0F * strength), 0, 175);
        if (edgeAlpha <= 4) return;
        int edgeColor = (edgeAlpha << 24) | 0x1E0810;
        int bandH = Math.max(12, Math.round(h * (0.14F + 0.12F * late)));
        int bandW = Math.max(12, Math.round(w * (0.10F + 0.09F * late)));
        // 上下暗沉渐变
        g.fillGradient(0, 0, w, bandH, edgeColor, 0x001E0810);
        g.fillGradient(0, h - bandH, w, h, 0x001E0810, edgeColor);
        // 左右多层渐隐压迫边
        int strips = 6;
        int step = Math.max(2, bandW / strips);
        for (int i = 0; i < strips; i++) {
            float frac = 1.0F - (i / (float) strips);
            int a = Math.round(edgeAlpha * 0.65F * frac * frac);
            if (a <= 2) continue;
            int col = (a << 24) | 0x1E0810;
            g.fill(i * step, 0, (i + 1) * step, h, col);
            g.fill(w - (i + 1) * step, 0, w - i * step, h, col);
        }
    }
}
