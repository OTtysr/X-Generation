package dev.xgeneration.quicksilver;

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
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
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

/**
 * Client controller & overlays for Movie Quicksilver:
 *  - Fitted 3D optional goggles & headphones RenderLayer (slides smoothly from forehead down over eyes at high speed / Bullet Time!)
 *  - Cool-silver atmospheric Bullet Time ("Time in a Bottle") vignette + countdown bar
 *  - Sleek bottom-left frosted HUD showing 4 Speed Gears + 0-100 Momentum bar + active status tags
 *  - Subtle dynamic FOV boost when sprinting in Gear 2/3
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class QuicksilverClient {
    private static final ModelLayerLocation HEADGEAR_LAYER = new ModelLayerLocation(XGeneration.id("quicksilver_headgear"), "main");
    private static final ResourceLocation QUICKSILVER_TEX = XGeneration.id("textures/armor/quicksilver.png");

    static Quicksilver.Gear gear = Quicksilver.Gear.NORMAL;
    static float momentum;
    static int bulletTimeTicks;
    static int bulletTimeMax = 120;
    static int phaseTicks;
    static boolean carrying;
    static int delayedCount;
    static int cdBulletTime;
    static int cdMach;

    private static float bulletVeilAlpha;

    private QuicksilverClient() {}

    static void onStatus(QuicksilverFx.StatusPacket pkt) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || pkt.entityId() != mc.player.getId()) return;
        gear = Quicksilver.Gear.byOrdinal(pkt.gearOrdinal());
        momentum = pkt.momentum();
        bulletTimeTicks = pkt.bulletTimeTicks();
        bulletTimeMax = Math.max(1, pkt.bulletTimeMax());
        phaseTicks = pkt.phaseTicks();
        carrying = pkt.carrying();
        delayedCount = pkt.delayedCount();
        cdBulletTime = pkt.cdBulletTime();
        cdMach = pkt.cdMach();
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut e) {
        gear = Quicksilver.Gear.NORMAL;
        momentum = 0f;
        bulletTimeTicks = 0;
        phaseTicks = 0;
        carrying = false;
        delayedCount = 0;
        cdBulletTime = 0;
        cdMach = 0;
        bulletVeilAlpha = 0f;
        QuicksilverAnimation.clear();
        QuicksilverVfx.clear();
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || !Quicksilver.worn(mc.player)) {
            bulletVeilAlpha = Math.max(0f, bulletVeilAlpha - 0.12f);
            bulletTimeTicks = 0;
            phaseTicks = 0;
            return;
        }
        float target = bulletTimeTicks > 0 ? 1.0f : 0.0f;
        bulletVeilAlpha = Mth.lerp(0.18f, bulletVeilAlpha, target);
        if (bulletTimeTicks > 0) bulletTimeTicks--;
        if (phaseTicks > 0) phaseTicks--;
        if (cdBulletTime > 0) cdBulletTime--;
        if (cdMach > 0) cdMach--;
    }

    @SubscribeEvent
    public static void onClientPlayerTick(TickEvent.PlayerTickEvent e) {
        Minecraft mc = Minecraft.getInstance();
        if (e.player != mc.player || mc.player == null || !Quicksilver.worn(mc.player)) return;
        var p = mc.player;
        if (p.isShiftKeyDown() || p.isPassenger() || p.getAbilities().flying || gear.tier < 2) return;

        Vec3 v = p.getDeltaMovement();
        boolean movingHoriz = v.horizontalDistanceSqr() > 0.01 || p.zza > 0.05f || Math.abs(p.xxa) > 0.05f;
        if (gear.waterRun && movingHoriz && !mc.options.keyJump.isDown()) {
            BlockPos waterPos = QuicksilverAbility.findWaterSurface(p.level(), p);
            if (waterPos != null) {
                double surfaceY = waterPos.getY() + 0.96;
                if (p.getY() <= surfaceY + 0.30 && p.getY() >= waterPos.getY() - 0.15 && v.y <= 0.06) {
                    p.setPos(p.getX(), surfaceY, p.getZ());
                    p.setDeltaMovement(v.x, 0.0, v.z);
                    p.setOnGround(true);
                    p.fallDistance = 0f;
                }
            }
        }
        if (e.phase == TickEvent.Phase.END && gear.wallRun && p.horizontalCollision && p.zza > 0.05f) {
            p.setDeltaMovement(v.x, Math.max(v.y, 0.42), v.z);
            p.fallDistance = 0f;
        }
    }

    @SubscribeEvent
    public static void onFov(ViewportEvent.ComputeFov e) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || !Quicksilver.worn(mc.player)) return;
        if (bulletTimeTicks > 0) {
            e.setFOV(e.getFOV() + 5.0);
        } else if (gear.tier >= 2 && mc.player.getDeltaMovement().horizontalDistanceSqr() > 0.04) {
            e.setFOV(e.getFOV() + gear.tier * 2.4);
        }
    }

    @SubscribeEvent
    public static void onOverlay(RenderGuiOverlayEvent.Post e) {
        if (e.getOverlay() != VanillaGuiOverlay.HOTBAR.type()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.options.hideGui) return;
        if (!Quicksilver.worn(mc.player) && bulletVeilAlpha <= 0.01f) return;

        GuiGraphics g = e.getGuiGraphics();
        int sw = e.getWindow().getGuiScaledWidth();
        int sh = e.getWindow().getGuiScaledHeight();

        // 1. Bullet Time ("Time in a Bottle") cool-silver atmospheric edge vignette & top-center pill
        if (bulletVeilAlpha > 0.02f && mc.screen == null) {
            int edgeA = Math.round(76 * bulletVeilAlpha);
            int tintA = Math.round(24 * bulletVeilAlpha);
            int topCol = (edgeA << 24) | 0x8CC8FF;
            int midCol = (tintA << 24) | 0xB8E0FF;
            g.fillGradient(0, 0, sw, sh / 4, topCol, 0x008CC8FF);
            g.fillGradient(0, sh * 3 / 4, sw, sh, 0x008CC8FF, topCol);
            g.fill(0, 0, sw, sh, midCol);

            // Top-center Bullet Time countdown bar + delayed hit counter (auto-sized to never overlap timer)
            if (bulletTimeTicks > 0) {
                Component btTitle = delayedCount > 0
                    ? Component.translatable("hud.xgeneration.quicksilver.bt_hits", delayedCount)
                    : Component.translatable("hud.xgeneration.quicksilver.bt_active");
                String sec = String.format(java.util.Locale.ROOT, "%.1fs", bulletTimeTicks / 20.0);
                int bw = Math.max(158, mc.font.width(btTitle) + mc.font.width(sec) + 22);
                int bh = 22;
                int bx = (sw - bw) / 2, by = 10;
                g.fill(bx + 1, by + 1, bx + bw - 1, by + bh - 1, 0xC4101926);
                drawBoxBorder(g, bx, by, bw, bh, 0xFF7DD3FC);

                g.drawString(mc.font, btTitle, bx + 6, by + 4, 0xFFE0F2FE, false);
                g.drawString(mc.font, sec, bx + bw - mc.font.width(sec) - 6, by + 4, 0xFF7DD3FC, false);

                int barX = bx + 6, barY = by + 15, barW = bw - 12;
                g.fill(barX, barY, barX + barW, barY + 3, 0xFF1E293B);
                int fw = Math.round(barW * Mth.clamp(bulletTimeTicks / (float) bulletTimeMax, 0f, 1f));
                if (fw > 0) g.fill(barX, barY, barX + fw, barY + 3, 0xFF38BDF8);
            }
        }

        if (!Quicksilver.worn(mc.player) || mc.screen != null) return;

        // 2. Sleek Bottom-Left Frosted Speed Gear + Labeled 0..100 Momentum HUD
        int w = 160, h = 42;
        int x = 12;
        int y = sh - h - 14;

        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, 0xBE111722);
        int border = bulletTimeTicks > 0 ? 0xFF7DD3FC : (phaseTicks > 0 ? 0xFFA5F3FC : 0xAA8EA4BC);
        drawBoxBorder(g, x, y, w, h, border);

        // 4 Gear Chips
        Quicksilver.Gear[] gears = Quicksilver.Gear.values();
        int chipW = 35, chipH = 13, gap = 3;
        int cx = x + 5, cy = y + 5;
        for (int i = 0; i < gears.length; i++) {
            Quicksilver.Gear gr = gears[i];
            boolean sel = gr == gear;
            int bg = sel ? (i >= 2 ? 0xFF0284C7 : 0xFF2563EB) : 0xFF1E2736;
            int txt = sel ? 0xFFFFFFFF : 0xFF94A3B8;
            int gx = cx + i * (chipW + gap);
            g.fill(gx, cy, gx + chipW, cy + chipH, bg);
            if (sel) drawBoxBorder(g, gx, cy, chipW, chipH, 0xFF93C5FD);
            String label = gr.label().getString();
            int lw = mc.font.width(label);
            g.drawString(mc.font, label, gx + (chipW - lw) / 2, cy + 3, txt, false);
        }

        // Labeled Momentum bar (clearly tells player what the bar is!)
        String momLabel = Component.translatable("hud.xgeneration.quicksilver.momentum").getString();
        int labelW = mc.font.width(momLabel);
        int by = y + 24;
        g.drawString(mc.font, momLabel, x + 5, by + 1, 0xFFB8CCE0, false);

        int bx = x + 8 + labelW;
        int bw = Math.max(54, w - labelW - 56);
        int bh = 9;
        g.fill(bx, by, bx + bw, by + bh, 0xFF1A2230);
        float ratio = Mth.clamp(momentum / Quicksilver.MAX_MOMENTUM, 0f, 1f);
        int fillW = Math.round((bw - 2) * ratio);
        if (fillW > 0) {
            int barCol = ratio >= 0.75f ? 0xFF38BDF8 : (ratio >= 0.40f ? 0xFF60A5FA : 0xFF94A3B8);
            g.fill(bx + 1, by + 1, bx + 1 + fillW, by + bh - 1, barCol);
        }

        String rightTxt;
        int rightCol;
        if (phaseTicks > 0) {
            rightTxt = Component.translatable("hud.xgeneration.quicksilver.phase").getString();
            rightCol = 0xFF67E8F9;
        } else if (carrying) {
            rightTxt = Component.translatable("hud.xgeneration.quicksilver.carry").getString();
            rightCol = 0xFFFDE047;
        } else {
            rightTxt = Math.round(momentum) + "/100";
            rightCol = ratio >= 0.75f ? 0xFF7DD3FC : 0xFFE2E8F0;
        }
        g.drawString(mc.font, rightTxt, x + w - mc.font.width(rightTxt) - 5, by + 1, rightCol, false);
    }

    private static void drawBoxBorder(GuiGraphics g, int x, int y, int w, int h, int color) {
        g.fill(x + 1, y, x + w - 1, y + 1, color);
        g.fill(x + 1, y + h - 1, x + w - 1, y + h, color);
        g.fill(x, y + 1, x + 1, y + h - 1, color);
        g.fill(x + w - 1, y + 1, x + w, y + h - 1, color);
    }

    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class Layers {
        @SubscribeEvent
        public static void onClientSetup(FMLClientSetupEvent e) {
            QuicksilverAnimation.register();
        }

        @SubscribeEvent
        public static void registerLayers(EntityRenderersEvent.RegisterLayerDefinitions e) {
            e.registerLayerDefinition(HEADGEAR_LAYER, () -> SuitRig.bake(XGeneration.ID, "quicksilver_headgear"));
        }

        @SubscribeEvent
        public static void addPlayerLayers(EntityRenderersEvent.AddLayers e) {
            ModelPart root = e.getEntityModels().bakeLayer(HEADGEAR_LAYER);
            for (String skin : e.getSkins()) {
                if (e.getSkin(skin) instanceof PlayerRenderer renderer) {
                    renderer.addLayer(new HeadgearRenderLayer(renderer, root));
                }
            }
        }
    }

    /** Renders the optional 3D Quicksilver Goggles & Headphones on the player's own head (slides down at high speed!). */
    private static final class HeadgearRenderLayer extends RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {
        private final ModelPart gogglesUp;
        private final ModelPart gogglesDown;
        private final ModelPart headphones;

        HeadgearRenderLayer(RenderLayerParent<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> parent, ModelPart root) {
            super(parent);
            this.gogglesUp = root.hasChild("goggles_up") ? root.getChild("goggles_up") : root;
            this.gogglesDown = root.hasChild("goggles_down") ? root.getChild("goggles_down") : root;
            this.headphones = root.hasChild("headphones") ? root.getChild("headphones") : root;
        }

        @Override
        public void render(PoseStack pose, MultiBufferSource buffers, int packedLight, AbstractClientPlayer player,
                           float limbSwing, float limbSwingAmount, float partialTick, float ageInTicks,
                           float netHeadYaw, float headPitch) {
            if (player.isInvisible() || !Quicksilver.hasGoggles(player)) return;
            pose.pushPose();
            getParentModel().head.translateAndRotate(pose);
            // Fit snugly outside standard player hat layer without clipping
            pose.scale(1.03f, 1.03f, 1.03f);

            var vc = buffers.getBuffer(RenderType.entityCutoutNoCull(QUICKSILVER_TEX));
            headphones.render(pose, vc, packedLight, OverlayTexture.NO_OVERLAY, 1f, 1f, 1f, 1f);
            boolean lowered = QuicksilverAnimation.shouldLowerGoggles(player.getId());
            (lowered ? gogglesDown : gogglesUp).render(pose, vc, packedLight, OverlayTexture.NO_OVERLAY, 1f, 1f, 1f, 1f);
            pose.popPose();
        }
    }
}
