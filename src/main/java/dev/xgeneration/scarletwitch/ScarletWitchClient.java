package dev.xgeneration.scarletwitch;

import dev.xgeneration.client.ShaderCompat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.xgeneration.SuitRig;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

import java.util.HashMap;
import java.util.Map;

/**
 * Client visuals for Scarlet Witch:
 *  - 3D Scarlet Witch Crown (Tiara) fitted cleanly onto player's own head (glows full-bright when casting or in Chaos Form)
 *  - 3D Orbiting Glowing Crimson Chaos Magic Orbs around BOTH hands (both 3rd-person AND 1st-person hand glow!)
 *  - Zero permanent 0-100 bar clutter: only sleek contextual status badges during active The Hex or Telekinesis hold
 *  - Crisp camera rumble & subtle crimson vignette during Chaos Ascension
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class ScarletWitchClient {
    private static final ModelLayerLocation OVERLAY_LAYER = new ModelLayerLocation(XGeneration.id("scarlet_witch_overlay"), "main");
    private static final ResourceLocation CHAOS_TEX = XGeneration.id("textures/armor/scarlet_witch_chaos.png");

    static final class ClientStatus {
        boolean flying;
        boolean chaosForm;
        boolean shieldActive;
        int castingTicks;
        int hexTicks;
        Vec3 hexCenter;
        int[] heldIds = new int[0];
    }

    private static final Map<Integer, ClientStatus> STATUSES = new HashMap<>();
    private static float shake;

    private ScarletWitchClient() {}

    static Map<Integer, ClientStatus> activeStatuses() {
        return STATUSES;
    }

    static boolean isFlying(int entityId) {
        ClientStatus st = STATUSES.get(entityId);
        return st != null && st.flying;
    }

    static boolean isChaosForm(int entityId) {
        ClientStatus st = STATUSES.get(entityId);
        return st != null && st.chaosForm;
    }

    static boolean isCasting(int entityId) {
        ClientStatus st = STATUSES.get(entityId);
        return st != null && (st.castingTicks > 0 || st.chaosForm || st.flying || st.shieldActive || st.heldIds.length > 0);
    }

    static void onStatus(ScarletWitchFx.StatusPacket pkt) {
        ClientStatus st = STATUSES.computeIfAbsent(pkt.entityId(), k -> new ClientStatus());
        st.flying = pkt.flying();
        st.chaosForm = pkt.chaosForm();
        st.shieldActive = pkt.shieldActive();
        st.castingTicks = pkt.castingTicks();
        st.hexTicks = pkt.hexTicks();
        st.hexCenter = pkt.hexTicks() > 0 ? new Vec3(pkt.hexX(), pkt.hexY(), pkt.hexZ()) : null;
        st.heldIds = pkt.heldIds();

        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && pkt.entityId() == mc.player.getId() && pkt.shake() > shake) {
            shake = pkt.shake();
        }
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut e) {
        STATUSES.clear();
        shake = 0f;
        ScarletWitchAnimation.clear();
        ScarletWitchVfx.clear();
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        if (shake > 0.005f) shake *= 0.82f;
        else shake = 0f;
        for (ClientStatus st : STATUSES.values()) {
            if (st.castingTicks > 0) st.castingTicks--;
            if (st.hexTicks > 0) st.hexTicks--;
        }
    }

    @SubscribeEvent
    public static void onCamera(ViewportEvent.ComputeCameraAngles e) {
        if (shake <= 0.01f) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        float t = mc.player.tickCount + (float) e.getPartialTick();
        e.setPitch(e.getPitch() + Mth.sin(t * 3.0f) * shake * 1.4f);
        e.setYaw(e.getYaw() + Mth.cos(t * 2.4f) * shake * 1.1f);
        e.setRoll(e.getRoll() + Mth.sin(t * 3.6f) * shake * 0.9f);
    }

    /** First-person glowing crimson chaos magic wisps orbiting player's hand while channeling or in Chaos Form! */
    @SubscribeEvent
    public static void onRenderHand(RenderHandEvent e) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || !ScarletWitch.worn(mc.player)) return;
        if (!isCasting(mc.player.getId())) return;
        boolean chaos = isChaosForm(mc.player.getId());
        if (e.getHand() == net.minecraft.world.InteractionHand.MAIN_HAND && mc.player.tickCount % 2 == 0) {
            // Subtle first-person chaos shimmer around hand via tiny glowing ring rendered in hand space
            PoseStack pose = e.getPoseStack();
            pose.pushPose();
            pose.translate(0.46, -0.34, -0.78);
            float t = mc.player.tickCount + e.getPartialTick();
            pose.mulPose(Axis.ZP.rotationDegrees(t * (chaos ? 8.5f : 5.0f)));
            var vc = ShaderCompat.lightBuffer(e.getMultiBufferSource());
            var mat = pose.last().pose();
            float r = chaos ? 0.14f : 0.10f;
            int segs = 16;
            for (int i = 0; i < segs; i++) {
                double a0 = (Math.PI * 2.0 * i) / segs;
                double a1 = (Math.PI * 2.0 * (i + 1)) / segs;
                float x0 = (float) (Math.cos(a0) * r), y0 = (float) (Math.sin(a0) * r);
                float x1 = (float) (Math.cos(a1) * r), y1 = (float) (Math.sin(a1) * r);
                float xi0 = x0 * 0.72f, yi0 = y0 * 0.72f, xi1 = x1 * 0.72f, yi1 = y1 * 0.72f;
                vc.vertex(mat, xi0, yi0, 0).color(1f, 0.18f, 0.36f, 0.72f).endVertex();
                vc.vertex(mat, x0, y0, 0).color(1f, 0.18f, 0.36f, 0.72f).endVertex();
                vc.vertex(mat, x1, y1, 0).color(1f, 0.18f, 0.36f, 0.72f).endVertex();
                vc.vertex(mat, xi1, yi1, 0).color(1f, 0.18f, 0.36f, 0.72f).endVertex();
            }
            pose.popPose();
        }
    }

    @SubscribeEvent
    public static void onOverlay(RenderGuiOverlayEvent.Post e) {
        if (e.getOverlay() != VanillaGuiOverlay.HOTBAR.type()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.options.hideGui || mc.screen != null || !ScarletWitch.worn(mc.player)) return;
        ClientStatus st = STATUSES.get(mc.player.getId());
        if (st == null) return;

        GuiGraphics g = e.getGuiGraphics();
        int sw = e.getWindow().getGuiScaledWidth();
        int sh = e.getWindow().getGuiScaledHeight();

        // 1. Subtle crimson screen edge vignette during The Hex · Chaos Ascension
        if (st.hexTicks > 0) {
            int edge = 0x36DC1038;
            g.fill(0, 0, sw, 6, edge);
            g.fill(0, sh - 6, sw, sh, edge);
            g.fill(0, 6, 6, sh - 6, edge);
            g.fill(sw - 6, 6, sw, sh - 6, edge);

            Component txt = Component.translatable("hud.xgeneration.scarlet_witch.hex",
                String.format(java.util.Locale.ROOT, "%.1f", st.hexTicks / 20.0));
            drawPill(g, mc, txt, sw / 2, 12, 0xFFFF3864, st.hexTicks / 360.0f);
        }

        // 2. Contextual pill while holding telekinetic enemies
        if (st.heldIds != null && st.heldIds.length > 0) {
            Component txt = Component.translatable("hud.xgeneration.scarlet_witch.held", st.heldIds.length);
            drawPill(g, mc, txt, sw / 2, st.hexTicks > 0 ? 36 : 14, 0xFFFF6888, -1f);
        }
    }

    private static void drawPill(GuiGraphics g, Minecraft mc, Component text, int cx, int y, int border, float progress) {
        int tw = mc.font.width(text);
        int w = tw + 18;
        int h = progress >= 0f ? 19 : 15;
        int x = cx - w / 2;
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, 0xC81B060E);
        g.fill(x + 1, y, x + w - 1, y + 1, border);
        g.fill(x + 1, y + h - 1, x + w - 1, y + h, border);
        g.fill(x, y + 1, x + 1, y + h - 1, border);
        g.fill(x + w - 1, y + 1, x + w, y + h - 1, border);
        g.drawString(mc.font, text, x + 9, y + 4, 0xFFFFE6EE, false);
        if (progress >= 0f) {
            int bx = x + 6, by = y + 14, bw = w - 12;
            g.fill(bx, by, bx + bw, by + 2, 0xFF3A0C1B);
            int fw = Math.round(bw * Mth.clamp(progress, 0f, 1f));
            if (fw > 0) g.fill(bx, by, bx + fw, by + 2, 0xFFFF2454);
        }
    }

    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class Layers {
        @SubscribeEvent
        public static void onClientSetup(FMLClientSetupEvent e) {
            ScarletWitchAnimation.register();
        }

        @SubscribeEvent
        public static void registerLayers(EntityRenderersEvent.RegisterLayerDefinitions e) {
            e.registerLayerDefinition(OVERLAY_LAYER, () -> SuitRig.bake(XGeneration.ID, "scarlet_witch_overlay"));
        }

        @SubscribeEvent
        public static void addPlayerLayers(EntityRenderersEvent.AddLayers e) {
            ModelPart root = e.getEntityModels().bakeLayer(OVERLAY_LAYER);
            for (String skin : e.getSkins()) {
                if (e.getSkin(skin) instanceof PlayerRenderer renderer) {
                    renderer.addLayer(new OverlayRenderLayer(renderer, root));
                }
            }
        }
    }

    /** Renders the 3D Scarlet Witch Crown on player's head + glowing orbiting 3D Chaos Magic orbs around both hands! */
    private static final class OverlayRenderLayer extends RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {
        private final ModelPart crown;
        private final ModelPart rightOrbs;
        private final ModelPart leftOrbs;

        OverlayRenderLayer(RenderLayerParent<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> parent, ModelPart root) {
            super(parent);
            this.crown = root.hasChild("crown") ? root.getChild("crown") : root;
            this.rightOrbs = root.hasChild("right_orbs") ? root.getChild("right_orbs") : root;
            this.leftOrbs = root.hasChild("left_orbs") ? root.getChild("left_orbs") : root;
        }

        @Override
        public void render(PoseStack pose, MultiBufferSource buffers, int packedLight, AbstractClientPlayer player,
                           float limbSwing, float limbSwingAmount, float partialTick, float ageInTicks,
                           float netHeadYaw, float headPitch) {
            if (player.isInvisible() || !ScarletWitch.worn(player)) return;
            var vc = buffers.getBuffer(RenderType.entityCutoutNoCull(CHAOS_TEX));
            boolean casting = isCasting(player.getId());
            boolean chaos = isChaosForm(player.getId());
            int crownLight = (casting || chaos) ? LightTexture.FULL_BRIGHT : packedLight;

            // 1. 3D Scarlet Witch Tiara/Crown fitted cleanly outside outer hair layer!
            pose.pushPose();
            getParentModel().head.translateAndRotate(pose);
            pose.translate(0.0, 0.0, -0.02);
            pose.scale(1.03f, 1.03f, 1.03f);
            crown.render(pose, vc, crownLight, OverlayTexture.NO_OVERLAY,
                1f, chaos ? 0.85f : 1f, chaos ? 0.90f : 1f, 1f);
            pose.popPose();

            // 2. Orbiting 3D Glowing Crimson Chaos Magic Orbs around BOTH hands when channeling, flying, or in Chaos Form!
            if (casting || chaos) {
                float orbScale = chaos ? 1.25f : 1.0f;
                float spin = (ageInTicks * (chaos ? 9.5f : 5.5f)) % 360f;

                // Right hand chaos orbs
                pose.pushPose();
                getParentModel().rightArm.translateAndRotate(pose);
                pose.translate(0.0, 0.625, 0.0);
                pose.mulPose(Axis.YP.rotationDegrees(spin));
                pose.scale(orbScale, orbScale, orbScale);
                pose.translate(0.0, -0.625, 0.0);
                rightOrbs.render(pose, vc, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, 1f, 0.9f, 0.92f, 1f);
                pose.popPose();

                // Left hand chaos orbs
                pose.pushPose();
                getParentModel().leftArm.translateAndRotate(pose);
                pose.translate(0.0, 0.625, 0.0);
                pose.mulPose(Axis.YP.rotationDegrees(-spin));
                pose.scale(orbScale, orbScale, orbScale);
                pose.translate(0.0, -0.625, 0.0);
                leftOrbs.render(pose, vc, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, 1f, 0.9f, 0.92f, 1f);
                pose.popPose();
            }
        }
    }
}
