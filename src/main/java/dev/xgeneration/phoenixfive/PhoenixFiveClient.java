package dev.xgeneration.phoenixfive;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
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
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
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
import org.joml.Matrix3f;
import org.joml.Matrix4f;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Dual-form client renderer & compact HUD for Phoenix Cyclops v2 (NO giant bird on back!):
 *  - Normal Form: preserves player's own skin + 54-quad Gold-Red V-Visor + 3D Flaming Chest/Shoulder Mantle
 *  - Dark Phoenix Form (100% Rage): transforms into DarkPhoenixCyclops.bbmodel (291 glowing cyan-white cosmic cubes + 38-quad Ruby V visor!)
 *  - Soaring 340-cube Cosmic Phoenix Force entity renderer (PhoenixForce.bbmodel)
 *  - Compact bottom-left HUD: Rage 0..100% bar, Dark Phoenix badge, Cosmic Fire combo (x/10), Charge cannon gauge, & Phoenix's Wrath banner
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class PhoenixFiveClient {
    private static final ModelLayerLocation FORCE_LAYER = new ModelLayerLocation(XGeneration.id("phoenix_force_bird"), "main");
    private static final ModelLayerLocation OVERLAY_LAYER = new ModelLayerLocation(XGeneration.id("phoenix_cyclops_overlay"), "main");
    private static final ModelLayerLocation DARK_LAYER = new ModelLayerLocation(XGeneration.id("dark_phoenix_cyclops"), "main");

    private static final ResourceLocation FORCE_TEX = XGeneration.id("textures/entity/phoenix_force.png");
    private static final ResourceLocation MANTLE_TEX = XGeneration.id("textures/armor/phoenix_cyclops.png");
    private static final ResourceLocation VISOR_SKIN_TEX = XGeneration.id("textures/armor/phoenix_cyclops_skin.png");
    private static final ResourceLocation DARK_TEX = XGeneration.id("textures/armor/dark_phoenix_cyclops.png");
    private static final ResourceLocation DARK_SKIN_TEX = XGeneration.id("textures/armor/dark_phoenix_skin.png");

    static final class ClientStatus {
        float rage;
        boolean darkPhoenix;
        int cosmicFireTicks;
        int comboCount;
        int wrathTicks;
        int cocoonTicks;
        int embraceTicks;
        int embraceTargetId = -1;
        float chargeRatio;
        float cdFire;
        float cdGentleness;
        float cdEmbrace;
        float cdWrath;
    }

    private record VisorQuad(float[][] verts) {}

    private static final Map<Integer, ClientStatus> STATUSES = new HashMap<>();
    private static List<VisorQuad> normalVisor;
    private static List<VisorQuad> darkVisor;
    private static float shake;

    private PhoenixFiveClient() {}

    static Map<Integer, ClientStatus> activeStatuses() {
        return STATUSES;
    }

    public static boolean isDarkPhoenix(net.minecraft.world.entity.Entity entity) {
        if (entity == null) return false;
        ClientStatus st = STATUSES.get(entity.getId());
        return st != null && st.darkPhoenix;
    }

    static void onStatus(PhoenixFiveFx.StatusPacket pkt) {
        ClientStatus st = STATUSES.computeIfAbsent(pkt.entityId(), k -> new ClientStatus());
        st.rage = pkt.rage();
        st.darkPhoenix = pkt.darkPhoenix();
        st.cosmicFireTicks = pkt.cosmicFireTicks();
        st.comboCount = pkt.comboCount();
        st.wrathTicks = pkt.wrathTicks();
        st.cocoonTicks = pkt.cocoonTicks();
        st.embraceTicks = pkt.embraceTicks();
        st.embraceTargetId = pkt.embraceTargetId();
        st.chargeRatio = pkt.chargeRatio();
        st.cdFire = pkt.cdFire();
        st.cdGentleness = pkt.cdGentleness();
        st.cdEmbrace = pkt.cdEmbrace();
        st.cdWrath = pkt.cdWrath();

        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && pkt.entityId() == mc.player.getId() && pkt.shake() > shake) {
            shake = pkt.shake();
        }
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut e) {
        STATUSES.clear();
        shake = 0f;
        PhoenixFiveAnimation.clear();
        PhoenixFiveVfx.clear();
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        if (shake > 0.005f) shake *= 0.82f;
        else shake = 0f;
        for (ClientStatus st : STATUSES.values()) {
            if (st.cosmicFireTicks > 0) st.cosmicFireTicks--;
            if (st.wrathTicks > 0) st.wrathTicks--;
            if (st.embraceTicks > 0) st.embraceTicks--;
        }
    }

    @SubscribeEvent
    public static void onCamera(ViewportEvent.ComputeCameraAngles e) {
        if (shake <= 0.01f) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        float t = mc.player.tickCount + (float) e.getPartialTick();
        e.setPitch(e.getPitch() + Mth.sin(t * 3.1f) * shake * 1.4f);
        e.setYaw(e.getYaw() + Mth.cos(t * 2.5f) * shake * 1.1f);
        e.setRoll(e.getRoll() + Mth.sin(t * 3.8f) * shake * 0.9f);
    }

    @SubscribeEvent
    public static void onOverlay(RenderGuiOverlayEvent.Post e) {
        if (e.getOverlay() != VanillaGuiOverlay.HOTBAR.type()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.options.hideGui || mc.screen != null || !PhoenixFive.worn(mc.player)) return;
        ClientStatus st = STATUSES.getOrDefault(mc.player.getId(), new ClientStatus());

        GuiGraphics g = e.getGuiGraphics();
        int sw = e.getWindow().getGuiScaledWidth();
        int sh = e.getWindow().getGuiScaledHeight();

        // 1. Dark Phoenix Form border pulse + Top Banner when Dark Phoenix or Phoenix's Wrath is active!
        if (st.darkPhoenix) {
            int edge = 0x3820D8FF;
            g.fill(0, 0, sw, 4, edge);
            g.fill(0, sh - 4, sw, sh, edge);
            g.fill(0, 4, 4, sh - 4, edge);
            g.fill(sw - 4, 4, sw, sh - 4, edge);
        }

        if (st.wrathTicks > 0) {
            Component banner = Component.translatable("hud.xgeneration.phoenix_five.wrath_banner",
                String.format(java.util.Locale.ROOT, "%.1f", st.wrathTicks / 20.0));
            int bw = mc.font.width(banner) + 18;
            int bx = (sw - bw) / 2, by = 10;
            drawBox(g, bx, by, bw, 18, 0xD2200808, 0xFFFF8C1E);
            g.drawString(mc.font, banner, bx + 9, by + 4, 0xFFFFEA98, false);
        } else if (st.embraceTicks > 0) {
            Component banner = Component.translatable("hud.xgeneration.phoenix_five.embrace_banner",
                String.format(java.util.Locale.ROOT, "%.1f", st.embraceTicks / 20.0));
            int bw = mc.font.width(banner) + 18;
            int bx = (sw - bw) / 2, by = 10;
            drawBox(g, bx, by, bw, 18, 0xD0160A18, 0xFFFFC842);
            g.drawString(mc.font, banner, bx + 9, by + 4, 0xFFFFF0B8, false);
        }

        // 2. Center-bottom Charged Laser Cannon gauge (shows exact 2.5s Normal mark & 5.0s +50% Max!)
        if (st.chargeRatio > 0.01f) {
            int cw = 120, ch = 16;
            int cx = (sw - cw) / 2, cy = sh - 62;
            int border = st.chargeRatio >= 0.99f ? 0xFFFF3C18 : (st.chargeRatio >= 0.5f ? 0xFFFFBE28 : 0xFF9C5430);
            drawBox(g, cx, cy, cw, ch, 0xCC180808, border);
            int bw = cw - 8;
            g.fill(cx + 4, cy + 9, cx + 4 + bw, cy + 13, 0xFF2E1212);
            int fill = Math.round(bw * Mth.clamp(st.chargeRatio, 0f, 1f));
            int barCol = st.darkPhoenix ? 0xFF34E2FF : (st.chargeRatio >= 0.99f ? 0xFFFF2C18 : (st.chargeRatio >= 0.5f ? 0xFFFFA820 : 0xFFFF6E24));
            if (fill > 0) g.fill(cx + 4, cy + 9, cx + 4 + fill, cy + 13, barCol);
            // 2.5s Normal Damage midpoint tick mark!
            g.fill(cx + 4 + bw / 2, cy + 8, cx + 5 + bw / 2, cy + 14, 0xFFFFFFFF);
            Component cLbl = Component.translatable("hud.xgeneration.phoenix_five.charge",
                String.format(java.util.Locale.ROOT, "%.1f", st.chargeRatio * 5.0f));
            g.drawString(mc.font, cLbl, cx + 5, cy + 1, 0xFFFFF2D8, false);
        }

        // 3. Compact bottom-left Rage / Dark Phoenix / Cosmic Fire Combo card (guaranteed never to touch hotbar!)
        Component title = st.darkPhoenix
            ? Component.translatable("hud.xgeneration.phoenix_five.dark_mode")
            : Component.translatable("hud.xgeneration.phoenix_five.normal_mode");
        Component rageLbl = Component.translatable("hud.xgeneration.phoenix_five.rage", Math.round(st.rage));
        Component rightTag = st.cosmicFireTicks > 0
            ? Component.translatable("hud.xgeneration.phoenix_five.combo", st.comboCount)
            : (st.cocoonTicks > 0 ? Component.translatable("hud.xgeneration.phoenix_five.cocoon") : Component.empty());

        int maxAllowedW = Math.max(122, (sw / 2) - 100);
        int w = Math.min(maxAllowedW, 146);
        int h = 34;
        int x = 6;
        int y = sh - h - 8;
        int border = st.darkPhoenix ? 0xFF34E2FF : 0xFFFFA828;

        drawBox(g, x, y, w, h, 0xCC120A10, border);
        g.drawString(mc.font, title, x + 6, y + 4, st.darkPhoenix ? 0xFF6CF2FF : 0xFFFFD86A, false);
        if (!rightTag.getString().isEmpty()) {
            g.drawString(mc.font, rightTag, x + w - mc.font.width(rightTag) - 6, y + 4,
                st.comboCount >= 9 ? 0xFFFF4624 : 0xFFFFB84A, false);
        }
        g.drawString(mc.font, rageLbl, x + 6, y + 15, 0xFFFFE6C8, false);

        int rx = x + 6, ry = y + 26, rw = w - 12;
        g.fill(rx, ry, rx + rw, ry + 4, 0xFF281216);
        int rFill = Math.round(rw * Mth.clamp(st.rage / 100.0f, 0f, 1f));
        if (rFill > 0) {
            int col = st.darkPhoenix ? 0xFF36E8FF : (st.rage >= 75f ? 0xFFFF2C14 : (st.rage >= 40f ? 0xFFFF7C18 : 0xFFFFBA28));
            g.fill(rx, ry, rx + rFill, ry + 4, col);
        }
    }

    private static void drawBox(GuiGraphics g, int x, int y, int w, int h, int bg, int border) {
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, bg);
        g.fill(x + 1, y, x + w - 1, y + 1, border);
        g.fill(x + 1, y + h - 1, x + w - 1, y + h, border);
        g.fill(x, y + 1, x + 1, y + h - 1, border);
        g.fill(x + w - 1, y + 1, x + w, y + h - 1, border);
    }

    private static List<VisorQuad> loadVisor(boolean dark) {
        if (dark && darkVisor != null) return darkVisor;
        if (!dark && normalVisor != null) return normalVisor;
        String res = dark ? "/assets/xgeneration/rig/dark_phoenix_visor_mesh.json"
                          : "/assets/xgeneration/rig/phoenix_visor_mesh.json";
        List<VisorQuad> out = new ArrayList<>();
        try (var stream = PhoenixFiveClient.class.getResourceAsStream(res)) {
            if (stream != null) {
                JsonObject obj = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
                JsonArray quads = obj.getAsJsonArray("quads");
                for (var qEl : quads) {
                    JsonArray q = qEl.getAsJsonArray();
                    float[][] verts = new float[4][5];
                    for (int i = 0; i < 4; i++) {
                        JsonArray p = q.get(i).getAsJsonArray();
                        for (int j = 0; j < 5; j++) verts[i][j] = p.get(j).getAsFloat();
                    }
                    out.add(new VisorQuad(verts));
                }
            }
        } catch (Throwable ignored) {}
        if (dark) darkVisor = out; else normalVisor = out;
        return out;
    }

    private static void animatePhoenixBird(ModelPart root, float age, boolean diving) {
        if (!root.hasChild("phoenix")) return;
        ModelPart phoenix = root.getChild("phoenix");
        float flap = Mth.sin(age * (diving ? 0.42f : 0.22f)) * (diving ? 0.44f : 0.32f);
        if (phoenix.hasChild("heart")) {
            ModelPart heart = phoenix.getChild("heart");
            if (heart.hasChild("right_wing")) heart.getChild("right_wing").zRot = 0.16f + flap;
            if (heart.hasChild("left_wing")) heart.getChild("left_wing").zRot = -0.16f - flap;
            if (heart.hasChild("train")) heart.getChild("train").xRot = Mth.sin(age * 0.16f) * 0.16f;
            if (heart.hasChild("neck")) heart.getChild("neck").xRot = diving ? 0.25f : Mth.sin(age * 0.12f) * 0.08f;
        }
        if (phoenix.hasChild("sparks")) {
            phoenix.getChild("sparks").yRot = (age * 0.04f) % Mth.TWO_PI;
        }
    }

    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class Registration {
        @SubscribeEvent
        public static void onClientSetup(FMLClientSetupEvent e) {
            PhoenixFiveAnimation.register();
        }

        @SubscribeEvent
        public static void registerLayers(EntityRenderersEvent.RegisterLayerDefinitions e) {
            e.registerLayerDefinition(FORCE_LAYER, () -> SuitRig.bake(XGeneration.ID, "phoenix_force"));
        }

        @SubscribeEvent
        public static void registerRenderers(EntityRenderersEvent.RegisterRenderers e) {
            e.registerEntityRenderer(PhoenixFive.PHOENIX_FORCE.get(), PhoenixForceRenderer::new);
        }

        @SubscribeEvent
        public static void addPlayerLayers(EntityRenderersEvent.AddLayers e) {
            for (String skin : e.getSkins()) {
                if (e.getSkin(skin) instanceof PlayerRenderer renderer) {
                    renderer.addLayer(new PhoenixVisorOnlyLayer(renderer));
                }
            }
        }
    }

    /** Soaring 340-cube Cosmic Phoenix Force entity renderer. */
    private static final class PhoenixForceRenderer extends EntityRenderer<PhoenixForceEntity> {
        private final ModelPart root;

        PhoenixForceRenderer(EntityRendererProvider.Context ctx) {
            super(ctx);
            this.root = ctx.bakeLayer(FORCE_LAYER);
            this.shadowRadius = 0.0f;
        }

        @Override
        public void render(PhoenixForceEntity entity, float yaw, float partialTick, PoseStack pose,
                           MultiBufferSource buffers, int packedLight) {
            animatePhoenixBird(root, entity.tickCount + partialTick, entity.isDiving());
            pose.pushPose();
            pose.translate(0.0, 1.8, 0.0);
            pose.mulPose(Axis.YP.rotationDegrees(180.0f - Mth.lerp(partialTick, entity.yRotO, entity.getYRot())));
            pose.mulPose(Axis.XP.rotationDegrees(Mth.lerp(partialTick, entity.xRotO, entity.getXRot())));
            pose.scale(-1.85f, -1.85f, 1.85f);
            pose.translate(0.0, -0.5, 0.0);
            VertexConsumer vc = buffers.getBuffer(RenderType.entityCutoutNoCull(FORCE_TEX));
            root.render(pose, vc, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, 1f, 0.96f, 0.88f, 1f);
            pose.popPose();
        }

        @Override
        public ResourceLocation getTextureLocation(PhoenixForceEntity entity) {
            return FORCE_TEX;
        }
    }

    /** Visor-only player layer: 100% preserves player's original skin — ONLY renders the smooth 3D V-Visor! */
    private static final class PhoenixVisorOnlyLayer extends RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {
        PhoenixVisorOnlyLayer(RenderLayerParent<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> parent) {
            super(parent);
        }

        @Override
        public void render(PoseStack pose, MultiBufferSource buffers, int packedLight, AbstractClientPlayer player,
                           float limbSwing, float limbSwingAmount, float partialTick, float ageInTicks,
                           float netHeadYaw, float headPitch) {
            if (player.isInvisible()) return;
            var headStack = player.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.HEAD);
            boolean wearingPhoenixHelm = headStack.is(PhoenixCyclopsSuits.PHOENIX_HELMET.get());
            boolean wearingClassicHelm = headStack.is(PhoenixCyclopsSuits.CYCLOPS_HELMET.get())
                || dev.xgeneration.cyclops.CyclopsSuits.integratedVisor(headStack);
            if (wearingClassicHelm) return; // Classic Cyclops helmet already includes its own 3D visor
            if (!wearingPhoenixHelm && !PhoenixFive.worn(player)) return;

            ClientStatus st = STATUSES.getOrDefault(player.getId(), new ClientStatus());

            pose.pushPose();
            getParentModel().head.translateAndRotate(pose);
            if (st.darkPhoenix) {
                // Dark Phoenix Form: Crimson-Gold Ruby V Visor (fits cleanly over both skin & DarkPhoenixCyclops helmet!)
                pose.translate(0.0, 0.0, wearingPhoenixHelm ? -0.022 : -0.010);
                float sc = wearingPhoenixHelm ? 1.055f : 1.04f;
                pose.scale(sc, sc, sc);
                renderVisorMesh(pose, buffers.getBuffer(RenderType.entityCutoutNoCull(DARK_SKIN_TEX)), LightTexture.FULL_BRIGHT, true);
            } else {
                // Normal Phoenix Cyclops: Gold-Red Continuous V Visor
                pose.translate(0.0, 0.0, wearingPhoenixHelm ? -0.020 : -0.008);
                float sc = wearingPhoenixHelm ? 1.05f : 1.035f;
                pose.scale(sc, sc, sc);
                renderVisorMesh(pose, buffers.getBuffer(RenderType.entityCutoutNoCull(VISOR_SKIN_TEX)), LightTexture.FULL_BRIGHT, false);
            }
            pose.popPose();
        }

        private static void renderVisorMesh(PoseStack pose, VertexConsumer vc, int light, boolean dark) {
            Matrix4f mat = pose.last().pose();
            Matrix3f norm = pose.last().normal();
            for (VisorQuad q : loadVisor(dark)) {
                for (int i = 0; i < 4; i++) {
                    float[] v = q.verts[i];
                    vc.vertex(mat, v[0], v[1], v[2])
                        .color(255, 255, 255, 255)
                        .uv(v[3], v[4])
                        .overlayCoords(OverlayTexture.NO_OVERLAY)
                        .uv2(light)
                        .normal(norm, 0f, 0f, -1f)
                        .endVertex();
                }
            }
        }
    }
}
