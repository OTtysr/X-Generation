package dev.xgeneration.cyclops;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.xgeneration.SuitRig;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Client visuals for Cyclops:
 *  - 3D Ruby Quartz Visor overlay attached to the player's own head (never replaces player skin/armor)
 *  - Eyes-Closed dark suppression veil when Cyclops gene is active without the visor
 *  - Pulsing ruby-quartz vignette during Visor Off ultimate / uncontrolled burst
 *  - Sleek Gear (25/50/75/100%) + 0-100 Heat & Cooldown HUD
 *  - Subtle camera micro-shake while firing
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class CyclopsClient {
    private static final ModelLayerLocation VISOR_LAYER = new ModelLayerLocation(XGeneration.id("cyclops_visor"), "main");
    private static final ResourceLocation VISOR_TEX = XGeneration.id("textures/armor/cyclops.png");

    static Cyclops.Gear gear = Cyclops.Gear.P50;
    static float heat;
    static int cdTicks;
    static boolean overheated;
    static boolean firing;
    static boolean aimingRicochet;
    static int lockedEntityId = -1;
    static int visorOpenTicks;
    private static float shake;
    private static float closedVeilAlpha;

    private CyclopsClient() {}

    static void onStatus(CyclopsFx.StatusPacket pkt) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || pkt.entityId() != mc.player.getId()) return;
        gear = Cyclops.Gear.byOrdinal(pkt.gearOrdinal());
        heat = pkt.heat();
        cdTicks = pkt.cdTicks();
        overheated = pkt.overheated();
        firing = pkt.firing();
        aimingRicochet = pkt.aimingRicochet();
        lockedEntityId = pkt.lockedEntityId();
        visorOpenTicks = pkt.visorOpenTicks();
        if (pkt.shake() > shake) shake = pkt.shake();
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut e) {
        gear = Cyclops.Gear.P50;
        heat = 0f;
        cdTicks = 0;
        overheated = false;
        firing = false;
        aimingRicochet = false;
        lockedEntityId = -1;
        visorOpenTicks = 0;
        shake = 0f;
        closedVeilAlpha = 0f;
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || !Cyclops.worn(mc.player)) {
            closedVeilAlpha = Math.max(0f, closedVeilAlpha - 0.12f);
            shake = 0f;
            aimingRicochet = false;
            lockedEntityId = -1;
            visorOpenTicks = 0;
            return;
        }
        boolean closed = Cyclops.eyesClosed(mc.player) && visorOpenTicks <= 0;
        float target = closed ? 1.0f : 0.0f;
        closedVeilAlpha = Mth.lerp(0.22f, closedVeilAlpha, target);
        if (shake > 0.005f) shake *= 0.78f;
        else shake = 0f;
        if (cdTicks > 0) cdTicks--;
        if (visorOpenTicks > 0) visorOpenTicks--;
    }

    @SubscribeEvent
    public static void onCamera(ViewportEvent.ComputeCameraAngles e) {
        if (shake <= 0.01f) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        float t = mc.player.tickCount + (float) e.getPartialTick();
        e.setPitch(e.getPitch() + Mth.sin(t * 2.9f) * shake * 1.4f);
        e.setYaw(e.getYaw() + Mth.cos(t * 2.3f) * shake * 1.1f);
        e.setRoll(e.getRoll() + Mth.sin(t * 3.7f) * shake * 0.9f);
    }

    @SubscribeEvent
    public static void onOverlay(RenderGuiOverlayEvent.Post e) {
        if (e.getOverlay() != VanillaGuiOverlay.HOTBAR.type()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.options.hideGui) return;
        if (!Cyclops.worn(mc.player) && closedVeilAlpha <= 0.01f) return;

        GuiGraphics g = e.getGuiGraphics();
        int sw = e.getWindow().getGuiScaledWidth();
        int sh = e.getWindow().getGuiScaledHeight();

        // 1. Eyes-Closed Suppression Veil (hidden when any container/inventory screen is open so player can equip visor!)
        if (closedVeilAlpha > 0.02f && mc.screen == null) {
            int outerA = Math.round(238 * closedVeilAlpha);
            int centerA = Math.round(212 * closedVeilAlpha);
            int outer = (outerA << 24) | 0x070406;
            int center = (centerA << 24) | 0x100508;
            int slitH = sh / 4;
            g.fillGradient(0, 0, sw, slitH, outer, center);
            g.fill(0, slitH, sw, sh - slitH, center);
            g.fillGradient(0, sh - slitH, sw, sh, center, outer);
            // Faint ruby-quartz eye-slit glow lines
            int redA = Math.round((46 + 16 * Mth.sin((mc.player.tickCount + e.getPartialTick()) * 0.14f)) * closedVeilAlpha);
            int slitGlow = (redA << 24) | 0xE61E32;
            g.fill(0, slitH - 1, sw, slitH + 1, slitGlow);
            g.fill(0, sh - slitH - 1, sw, sh - slitH + 1, slitGlow);

            Component msg = Component.translatable("hud.xgeneration.cyclops.eyes_closed");
            int mw = mc.font.width(msg);
            g.drawString(mc.font, msg, (sw - mw) / 2, sh / 2 + 22, 0xFFF7C6CC, true);
        }

        // 2. Pulsing Ruby-Quartz Vignette during Visor Off / Uncontrolled Burst
        if (visorOpenTicks > 0 && mc.screen == null) {
            float pulse = 0.65f + 0.35f * Mth.sin((mc.player.tickCount + e.getPartialTick()) * 0.7f);
            int edgeA = Math.round(135 * pulse);
            int edge = (edgeA << 24) | 0xDC1428;
            int bar = Math.max(18, sh / 9);
            g.fillGradient(0, 0, sw, bar, edge, 0x00DC1428);
            g.fillGradient(0, sh - bar, sw, sh, 0x00DC1428, edge);
            g.fill(0, 0, 8, sh, (Math.round(90 * pulse) << 24) | 0xDC1428);
            g.fill(sw - 8, 0, sw, sh, (Math.round(90 * pulse) << 24) | 0xDC1428);
        }

        // 3. Sleek Gear (25/50/75/100%) + 0-100 Heat & CD HUD (bottom-left)
        if (Cyclops.worn(mc.player) && mc.screen == null) {
            renderGearHeatHud(mc, g, 12, sh - 46, e.getPartialTick());
        }
    }

    private static void renderGearHeatHud(Minecraft mc, GuiGraphics g, int x, int y, float pt) {
        int w = 138, h = 36;
        // Translucent frosted panel + 100% opaque text/bars/chips
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, 0xB8141820);
        int border = overheated ? 0xFFE53935 : 0xAA8898AA;
        g.fill(x + 1, y, x + w - 1, y + 1, border);
        g.fill(x + 1, y + h - 1, x + w - 1, y + h, border);
        g.fill(x, y + 1, x + 1, y + h - 1, border);
        g.fill(x + w - 1, y + 1, x + w, y + h - 1, border);

        // Row 1: 4 Aperture Gear chips [25%] [50%] [75%] [100%]
        Cyclops.Gear[] gears = Cyclops.Gear.values();
        int chipW = 30, gap = 3, gx = x + 5, gy = y + 4;
        for (int i = 0; i < gears.length; i++) {
            boolean active = gears[i] == gear && !Cyclops.eyesClosed(mc.player);
            int bg = active ? 0xFFD92338 : 0xFF262D3A;
            int bd = active ? 0xFFFF6B7A : 0xFF3E4859;
            g.fill(gx, gy, gx + chipW, gy + 12, bg);
            g.fill(gx, gy, gx + chipW, gy + 1, bd);
            g.fill(gx, gy + 11, gx + chipW, gy + 12, bd);
            String label = gears[i].percent + "%";
            int tw = mc.font.width(label);
            g.drawString(mc.font, label, gx + (chipW - tw) / 2, gy + 2, active ? 0xFFFFFFFF : 0xFFB0BAC8, false);
            gx += chipW + gap;
        }

        // Row 2: 0-100 Heat progress bar + status readout
        int bx = x + 5, by = y + 20, bw = 82, bh = 10;
        g.fill(bx, by, bx + bw, by + bh, 0xFF1F2530);
        g.fill(bx, by, bx + bw, by + 1, 0xFF3B4657);
        g.fill(bx, by + bh - 1, bx + bw, by + bh, 0xFF3B4657);
        float ratio = Mth.clamp(heat / Cyclops.MAX_HEAT, 0.0f, 1.0f);
        int fillW = Math.round((bw - 2) * ratio);
        if (fillW > 0) {
            int barColor;
            if (overheated) {
                boolean flash = ((mc.player.tickCount / 4) & 1) == 0;
                barColor = flash ? 0xFFFF2A3C : 0xFFB71C1C;
            } else if (ratio < 0.45f) {
                barColor = 0xFF38BDF8;
            } else if (ratio < 0.78f) {
                barColor = 0xFFF59E0B;
            } else {
                barColor = 0xFFEF4444;
            }
            g.fill(bx + 1, by + 1, bx + 1 + fillW, by + bh - 1, barColor);
        }

        String rightTxt;
        int rightCol;
        if (overheated && cdTicks > 0) {
            rightTxt = String.format(java.util.Locale.ROOT, "%.1fs!", cdTicks / 20.0);
            rightCol = 0xFFFF5252;
        } else if (cdTicks > 6) {
            rightTxt = String.format(java.util.Locale.ROOT, "%.1fs", cdTicks / 20.0);
            rightCol = 0xFFFFC107;
        } else {
            rightTxt = Math.round(heat) + "/100";
            rightCol = ratio >= 0.8f ? 0xFFFF6B7A : 0xFFE5ECF4;
        }
        g.drawString(mc.font, rightTxt, bx + bw + 5, by + 1, rightCol, false);
    }

    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class Layers {
        @SubscribeEvent
        public static void registerLayers(EntityRenderersEvent.RegisterLayerDefinitions e) {
            e.registerLayerDefinition(VISOR_LAYER, () -> SuitRig.bake(XGeneration.ID, "cyclops_visor"));
        }

        @SubscribeEvent
        public static void addPlayerLayers(EntityRenderersEvent.AddLayers e) {
            ModelPart visorRoot = e.getEntityModels().bakeLayer(VISOR_LAYER);
            for (String skin : e.getSkins()) {
                if (e.getSkin(skin) instanceof PlayerRenderer renderer) {
                    renderer.addLayer(new VisorRenderLayer(renderer, visorRoot));
                }
            }
        }
    }

    /** Renders ONLY the 3D Ruby Quartz Visor on the player's own head when equipped in HEAD slot. */
    private static final class VisorRenderLayer extends RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {
        private final ModelPart visor;

        VisorRenderLayer(RenderLayerParent<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> parent, ModelPart root) {
            super(parent);
            this.visor = root.hasChild("visor") ? root.getChild("visor") : root;
        }

        @Override
        public void render(PoseStack pose, MultiBufferSource buffers, int packedLight, AbstractClientPlayer player,
                           float limbSwing, float limbSwingAmount, float partialTick, float ageInTicks,
                           float netHeadYaw, float headPitch) {
            if (player.isInvisible() || !Cyclops.hasVisor(player)) return;
            pose.pushPose();
            getParentModel().head.translateAndRotate(pose);
            // Slightly lift visor during Visor Off ultimate!
            if (player == Minecraft.getInstance().player && visorOpenTicks > 0) {
                pose.translate(0.0, -0.09, -0.02);
                pose.mulPose(com.mojang.math.Axis.XP.rotationDegrees(-24.0f));
            }
            var consumer = buffers.getBuffer(RenderType.entityCutoutNoCull(VISOR_TEX));
            visor.render(pose, consumer, packedLight, OverlayTexture.NO_OVERLAY, 1f, 1f, 1f, 1f);
            pose.popPose();
        }
    }
}
