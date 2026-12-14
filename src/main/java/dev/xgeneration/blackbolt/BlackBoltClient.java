package dev.xgeneration.blackbolt;

import com.mojang.blaze3d.vertex.PoseStack;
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
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

import java.util.HashMap;
import java.util.Map;

/**
 * Client visuals for Black Bolt:
 *  - 3D Forehead Tuning Fork & Spread Gliding Wings attached cleanly onto the player's own skin/armor
 *  - Zero persistent 0-100 HUD clutter: only displays a sleek thin charge bar when actively charging Whisper or Roar
 *  - Crisp camera micro-rumble during quasi-sonic blasts & Destructive Roar
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class BlackBoltClient {
    private static final ModelLayerLocation OVERLAY_LAYER = new ModelLayerLocation(XGeneration.id("black_bolt_overlay"), "main");
    private static final ResourceLocation BLACK_BOLT_TEX = XGeneration.id("textures/armor/black_bolt.png");

    private static final Map<Integer, Boolean> FLYING = new HashMap<>();
    private static final Map<Integer, Integer> FORK_GLOW = new HashMap<>();

    private static float localWhisperCharge;
    private static int localRoarInhale;
    private static float shake;

    private BlackBoltClient() {}

    static boolean isFlying(int entityId) {
        return Boolean.TRUE.equals(FLYING.get(entityId));
    }

    static boolean isForkGlowing(int entityId) {
        return FORK_GLOW.getOrDefault(entityId, 0) > 0;
    }

    static void onStatus(BlackBoltFx.StatusPacket pkt) {
        FLYING.put(pkt.entityId(), pkt.flying());
        FORK_GLOW.put(pkt.entityId(), pkt.forkGlowTicks());
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && pkt.entityId() == mc.player.getId()) {
            localWhisperCharge = pkt.whisperCharge();
            localRoarInhale = pkt.roarInhaleTicks();
            if (pkt.shake() > shake) shake = pkt.shake();
        }
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut e) {
        FLYING.clear();
        FORK_GLOW.clear();
        localWhisperCharge = 0f;
        localRoarInhale = 0;
        shake = 0f;
        BlackBoltAnimation.clear();
        BlackBoltVfx.clear();
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        if (shake > 0.005f) shake *= 0.80f;
        else shake = 0f;
        if (localRoarInhale > 0) localRoarInhale--;
        FORK_GLOW.replaceAll((k, v) -> Math.max(0, v - 1));
    }

    @SubscribeEvent
    public static void onCamera(ViewportEvent.ComputeCameraAngles e) {
        if (shake <= 0.01f) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        float t = mc.player.tickCount + (float) e.getPartialTick();
        e.setPitch(e.getPitch() + Mth.sin(t * 3.1f) * shake * 1.5f);
        e.setYaw(e.getYaw() + Mth.cos(t * 2.5f) * shake * 1.2f);
        e.setRoll(e.getRoll() + Mth.sin(t * 3.9f) * shake * 1.0f);
    }

    @SubscribeEvent
    public static void onOverlay(RenderGuiOverlayEvent.Post e) {
        if (e.getOverlay() != VanillaGuiOverlay.HOTBAR.type()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.options.hideGui || mc.screen != null || !BlackBolt.worn(mc.player)) return;
        if (localWhisperCharge <= 0.02f && localRoarInhale <= 0) return;

        // Contextual thin charge indicator only while actively holding Whisper or inhaling Roar
        GuiGraphics g = e.getGuiGraphics();
        int sw = e.getWindow().getGuiScaledWidth();
        int sh = e.getWindow().getGuiScaledHeight();
        boolean isRoar = localRoarInhale > 0;
        float ratio = isRoar ? Mth.clamp(1.0f - localRoarInhale / 16.0f, 0f, 1f) : Mth.clamp(localWhisperCharge, 0f, 1f);
        Component label = Component.translatable(isRoar ? "hud.xgeneration.black_bolt.roar" : "hud.xgeneration.black_bolt.whisper");

        int w = Math.max(96, mc.font.width(label) + 18);
        int h = 18;
        int x = (sw - w) / 2;
        int y = sh / 2 + 18;
        int border = isRoar ? 0xFFA5B4FC : 0xFF7DD3FC;

        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, 0xBD101522);
        g.fill(x + 1, y, x + w - 1, y + 1, border);
        g.fill(x + 1, y + h - 1, x + w - 1, y + h, border);
        g.fill(x, y + 1, x + 1, y + h - 1, border);
        g.fill(x + w - 1, y + 1, x + w, y + h - 1, border);

        int lw = mc.font.width(label);
        g.drawString(mc.font, label, x + (w - lw) / 2, y + 3, 0xFFE8F1FF, false);

        int bx = x + 6, by = y + 13, bw = w - 12;
        g.fill(bx, by, bx + bw, by + 2, 0xFF1E293B);
        int fw = Math.round(bw * ratio);
        if (fw > 0) g.fill(bx, by, bx + fw, by + 2, isRoar ? 0xFFC084FC : 0xFF38BDF8);
    }

    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class Layers {
        @SubscribeEvent
        public static void onClientSetup(FMLClientSetupEvent e) {
            BlackBoltAnimation.register();
        }

        @SubscribeEvent
        public static void registerLayers(EntityRenderersEvent.RegisterLayerDefinitions e) {
            e.registerLayerDefinition(OVERLAY_LAYER, () -> SuitRig.bake(XGeneration.ID, "black_bolt_overlay"));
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

    /** Renders the 3D silver forehead tuning fork (glows when casting!) & spread 3D gliding wings when flying. */
    private static final class OverlayRenderLayer extends RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {
        private final ModelPart tuningFork;
        private final ModelPart wingsSpread;

        OverlayRenderLayer(RenderLayerParent<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> parent, ModelPart root) {
            super(parent);
            this.tuningFork = root.hasChild("tuning_fork") ? root.getChild("tuning_fork") : root;
            this.wingsSpread = root.hasChild("wings_spread") ? root.getChild("wings_spread") : root;
        }

        @Override
        public void render(PoseStack pose, MultiBufferSource buffers, int packedLight, AbstractClientPlayer player,
                           float limbSwing, float limbSwingAmount, float partialTick, float ageInTicks,
                           float netHeadYaw, float headPitch) {
            if (player.isInvisible() || !BlackBolt.worn(player)) return;
            var vc = buffers.getBuffer(RenderType.entityCutoutNoCull(BLACK_BOLT_TEX));

            // 1. Forehead Silver Tuning Fork (fits outside player outer hat layer; glows bright when channeling!)
            pose.pushPose();
            getParentModel().head.translateAndRotate(pose);
            pose.translate(0.0, 0.0, -0.02);
            pose.scale(1.03f, 1.03f, 1.03f);
            boolean glowing = isForkGlowing(player.getId());
            int forkLight = glowing ? LightTexture.FULL_BRIGHT : packedLight;
            tuningFork.render(pose, vc, forkLight, OverlayTexture.NO_OVERLAY,
                glowing ? 0.85f : 1f, glowing ? 0.95f : 1f, 1f, 1f);
            pose.popPose();

            // 2. Spread 3D Black Bolt Wing Membranes while gliding/flying!
            if (isFlying(player.getId())) {
                pose.pushPose();
                getParentModel().body.translateAndRotate(pose);
                wingsSpread.render(pose, vc, packedLight, OverlayTexture.NO_OVERLAY, 1f, 1f, 1f, 1f);
                pose.popPose();
            }
        }
    }
}
