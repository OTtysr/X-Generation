package dev.xgeneration.cyclops;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.SuitRig;
import dev.xgeneration.HudEnergyAnchor;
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
import net.threetag.palladium.PalladiumConfig;
import net.threetag.palladium.client.screen.AbilityBarRenderer;
import org.joml.Matrix4f;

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
        CyclopsAnimation.clear();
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
        if (mc.level != null && CyclopsAnimation.activePoseOf(mc.player.getId()) == CyclopsFx.Pose.VISOR_OFF_CHARGE
            && (mc.player.tickCount & 1) == 0) {
            CyclopsPhotonFx.spawnVisorChargeVortex(mc.level,
                CyclopsPhotonFx.computeBeamOrigin(mc.level, mc.player.getId(), mc.player.getEyePosition(), 1.0f));
        }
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

        // Read the same anchor as the ability bar, so the visor display moves with it.
        if (Cyclops.worn(mc.player) && mc.screen == null && !mc.player.isSpectator()) {
            renderGearHeatHud(mc, g, sw, sh);
        }
    }

    private static void renderGearHeatHud(Minecraft mc, GuiGraphics g, int sw, int sh) {
        var pos = PalladiumConfig.Client.ABILITY_BAR_POSITION.get();
        if (pos == AbilityBarRenderer.Position.HIDDEN) return;
        boolean left = pos == AbilityBarRenderer.Position.BOTTOM_LEFT || pos == AbilityBarRenderer.Position.TOP_LEFT;
        boolean top = pos == AbilityBarRenderer.Position.TOP_LEFT || pos == AbilityBarRenderer.Position.TOP_RIGHT;
        int h = Math.min(110, sh - 43), w = 5;
        if (h < 48) return;
        int y = top ? 29 : sh - 27 - h;
        // Include the existing heat readout above/below the thermometer in its vertical footprint.
        int x = left ? 27 : HudEnergyAnchor.rightX(sw,sh,top?y-1:y-12,h+14,w+2,sw-34)+1;
        int bottom = y + h;

        // A narrow thermometer next to the ability icons, filling upward with visor heat.
        int frame = overheated ? 0xFFE53935 : 0xD5774855;
        g.fill(x - 1, y - 1, x + w + 1, bottom + 1, frame);
        g.fill(x, y, x + w, bottom, 0xE028202A);
        float ratio = Mth.clamp(heat / Cyclops.MAX_HEAT, 0.0f, 1.0f);
        int filled = Math.round(h * ratio);
        if (filled > 0) {
            int surface = bottom - filled;
            int tip, base;
            if (overheated) {
                boolean flash = ((mc.player.tickCount / 4) & 1) == 0;
                tip = flash ? 0xFFFFA0AA : 0xFFFF4D5D;
                base = 0xFF9C192B;
            } else if (ratio < 0.45f) {
                tip = 0xFF8FE5FF;
                base = 0xFF287DA5;
            } else if (ratio < 0.78f) {
                tip = 0xFFFFD384;
                base = 0xFFAB6118;
            } else {
                tip = 0xFFFF8491;
                base = 0xFFB7273D;
            }
            g.fillGradient(x, surface, x + w, bottom, tip, base);
            g.fill(x, surface, x + w, surface + 1, tip);
        }

        // Stack power settings beside the heat bar, highest at the top. The active step
        // retains the ruby highlight without confusing the gear selector with heat.
        int labelW = 28;
        int lx = left ? x + w + 4 : x - labelW - 4;
        boolean closed = Cyclops.eyesClosed(mc.player);
        Cyclops.Gear[] gears = Cyclops.Gear.values();
        for (int i = 0; i < gears.length; i++) {
            Cyclops.Gear step = gears[gears.length - 1 - i];
            int cy = y + i * (h - 13) / (gears.length - 1);
            boolean active = step == gear && !closed;
            g.fill(lx, cy, lx + labelW, cy + 12, active ? 0xE0B82841 : 0xB8232934);
            int notchX = left ? lx : lx + labelW - 1;
            g.fill(notchX, cy, notchX + 1, cy + 12, active ? 0xFFFF8994 : 0xD54B485A);
            String label = step.percent + "%";
            g.drawString(mc.font, label, lx + (labelW - mc.font.width(label)) / 2, cy + 2,
                active ? 0xFFFFFFFF : 0xFFBCC5D2, false);
        }

        String readout;
        int color;
        if (overheated && cdTicks > 0) {
            readout = String.format(java.util.Locale.ROOT, "%.1fs!", cdTicks / 20.0);
            color = 0xFFFF737F;
        } else if (cdTicks > 6) {
            readout = String.format(java.util.Locale.ROOT, "%.1fs", cdTicks / 20.0);
            color = 0xFFFFC76A;
        } else {
            readout = Math.round(heat) + "/" + Math.round(Cyclops.MAX_HEAT);
            color = ratio >= 0.8f ? 0xFFFF8793 : 0xFFE5ECF4;
        }
        int rx = left ? x - 1 : x + w + 1 - mc.font.width(readout);
        g.drawString(mc.font, readout, rx, top ? bottom + 4 : y - 12, color, true);
    }

    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class Layers {
        @SubscribeEvent
        public static void onClientSetup(FMLClientSetupEvent e) {
            CyclopsAnimation.register();
        }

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

    static float visorLift(AbstractClientPlayer player,float partialTick){
        CyclopsFx.Pose active=CyclopsAnimation.activePoseOf(player.getId());
        if(active==CyclopsFx.Pose.VISOR_OFF_CHARGE)return CyclopsAnimation.activeProgressOf(player.getId(),partialTick);
        return active==CyclopsFx.Pose.VISOR_OFF_TORRENT||(player==Minecraft.getInstance().player&&visorOpenTicks>0)?1f:0f;
    }

    /** Renders ONLY the fitted 3D Ruby Quartz Visor + glowing ruby slit on the player's own head. */
    private static final class VisorRenderLayer extends RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {
        private final ModelPart visor;

        VisorRenderLayer(RenderLayerParent<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> parent, ModelPart root) {
            super(parent);
            this.visor = root.hasChild("visor") ? root.getChild("visor") : root;
        }

        // Lens-local model pixels, centered on the second row of the two-pixel visor face.
        private static void rubyStrip(VertexConsumer light, Matrix4f matrix, float halfWidth,
                                      float halfHeight, float green, float alpha) {
            float x=halfWidth/16f, y0=(.545f-halfHeight)/16f, y1=(.545f+halfHeight)/16f, z=-1.158f/16f;
            light.vertex(matrix,-x,y1,z).color(1f,green,.009f,alpha).endVertex();
            light.vertex(matrix, x,y1,z).color(1f,green,.009f,alpha).endVertex();
            light.vertex(matrix, x,y0,z).color(1f,green,.009f,alpha).endVertex();
            light.vertex(matrix,-x,y0,z).color(1f,green,.009f,alpha).endVertex();
        }
        @Override
        public void render(PoseStack pose, MultiBufferSource buffers, int packedLight, AbstractClientPlayer player,
                           float limbSwing, float limbSwingAmount, float partialTick, float ageInTicks,
                           float netHeadYaw, float headPitch) {
            if(player.isInvisible()||!Cyclops.hasVisor(player))return;
            if(CyclopsSuits.integratedVisor(player.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.HEAD))){
                // The armor model draws the physical visor; only render its aligned red light here.
                if(!Cyclops.worn(player))return;
                float lift=visorLift(player,partialTick);
                var active=CyclopsAnimation.activePoseOf(player.getId());
                boolean bright=active==CyclopsFx.Pose.OPTIC_BLAST||active==CyclopsFx.Pose.PIERCING_LANCE
                    ||active==CyclopsFx.Pose.RICOCHET_FIRE||active==CyclopsFx.Pose.WIDE_SWEEP
                    ||(player==Minecraft.getInstance().player&&firing);
                pose.pushPose();
                try{
                    getParentModel().head.translateAndRotate(pose);
                    var head=player.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.HEAD);
                    boolean classic=head.getItem() instanceof CyclopsSuits.Piece piece&&piece.style==CyclopsSuits.Style.CLASSIC;
                    CyclopsSuitClient.integratedVisorTransform(pose,lift,classic);
                    if(classic)pose.translate(0,0,CyclopsSuitClient.CLASSIC_LENS_INSET/16f);
                    var m=pose.last().pose();
                    var light=buffers.getBuffer(RenderType.lightning());
                    // Leave dark ruby glass at both edges. Only a firing beam heats the inner line.
                    float intensity=1f-Mth.clamp(lift,0f,1f);
                    rubyStrip(light,m,2.98f,.17f,.022f,(bright?.72f:.36f)*intensity);
                    if(bright)rubyStrip(light,m,2.52f,.075f,.32f,.86f*intensity);
                }finally{pose.popPose();}
                return;
            }
            pose.pushPose();
            getParentModel().head.translateAndRotate(pose);

            // Fit cleanly over standard player eyes (y = -4..-3 px) and outside outer hat layer (+-4.5 px)
            pose.translate(0.0, 0.95 / 16.0, -0.35 / 16.0);
            pose.scale(1.09f, 1.04f, 1.09f);

            // Lift visor smoothly during Visor Off ultimate (synced for all players!)
            CyclopsFx.Pose activePose = CyclopsAnimation.activePoseOf(player.getId());
            float liftAmt = 0f;
            if (activePose == CyclopsFx.Pose.VISOR_OFF_CHARGE) {
                liftAmt = CyclopsAnimation.activeProgressOf(player.getId(), partialTick);
            } else if (activePose == CyclopsFx.Pose.VISOR_OFF_TORRENT
                || (player == Minecraft.getInstance().player && visorOpenTicks > 0)) {
                liftAmt = 1.0f;
            }
            if (liftAmt > 0.01f) {
                pose.translate(0.0, -0.10 * liftAmt, -0.025 * liftAmt);
                pose.mulPose(com.mojang.math.Axis.XP.rotationDegrees(-28.0f * liftAmt));
            }

            var consumer = buffers.getBuffer(RenderType.entityCutoutNoCull(VISOR_TEX));
            visor.render(pose, consumer, packedLight, OverlayTexture.NO_OVERLAY, 1f, 1f, 1f, 1f);

            // Subtle emissive ruby-quartz slit glow (blazes bright when Cyclops is firing!)
            boolean isFiring = activePose == CyclopsFx.Pose.OPTIC_BLAST
                || activePose == CyclopsFx.Pose.PIERCING_LANCE
                || activePose == CyclopsFx.Pose.RICOCHET_FIRE
                || activePose == CyclopsFx.Pose.WIDE_SWEEP
                || activePose == CyclopsFx.Pose.VISOR_OFF_TORRENT
                || (player == Minecraft.getInstance().player && firing);
            if (Cyclops.worn(player) || isFiring) {
                float pulse = 0.72f + 0.28f * Mth.sin(ageInTicks * (isFiring ? 0.85f : 0.16f));
                float alpha = isFiring ? 0.92f : 0.36f * pulse;
                float gCol = isFiring ? 0.34f : 0.10f;
                float bCol = isFiring ? 0.42f : 0.18f;
                Matrix4f m = pose.last().pose();
                VertexConsumer glow = buffers.getBuffer(RenderType.lightning());
                float x0 = -3.75f / 16f, x1 = 3.75f / 16f;
                float y0 = -5.18f / 16f, y1 = -4.32f / 16f;
                float z = -4.68f / 16f;
                glow.vertex(m, x0, y1, z).color(1.0f, gCol, bCol, alpha).endVertex();
                glow.vertex(m, x1, y1, z).color(1.0f, gCol, bCol, alpha).endVertex();
                glow.vertex(m, x1, y0, z).color(1.0f, gCol, bCol, alpha).endVertex();
                glow.vertex(m, x0, y0, z).color(1.0f, gCol, bCol, alpha).endVertex();
            }
            pose.popPose();
        }
    }
}
