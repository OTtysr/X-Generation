package dev.xgeneration.weapon.client;

import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.logging.LogUtils;
import com.mojang.math.Axis;
import dev.xgeneration.HudEnergyAnchor;
import dev.xgeneration.XGeneration;
import dev.xgeneration.client.ShaderCompat;
import dev.xgeneration.weapon.Gatling;
import dev.xgeneration.weapon.GatlingFeel;
import dev.xgeneration.weapon.GatlingNet;
import dev.xgeneration.weapon.WeaponMuzzle;
import java.io.Reader;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.CameraType;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.util.BedrockModelUtil;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;

/**
 * 镀铬加特林客户端：第一人称视图模型（六管旋转、后坐、瞄准、换弹）、物品/第三人称渲染、
 * 按住左键预热/瞄准/换弹输入、镜头微震与 FOV、曳光、命中标记和弹药/热量 HUD。
 */
public final class GatlingClient {
    private static final org.slf4j.Logger LOGGER = LogUtils.getLogger();
    private static final ResourceLocation GEO = XGeneration.id("geo/item/chrome_gatling.geo.json");
    private static final ResourceLocation TEX = XGeneration.id("textures/item/chrome_gatling.png");
    /**
     * 模型包围盒中心（Blockbench geo 实测 x -19..17, y 3..16, z -4.5..8）。
     * Palladium 烘焙后顶点已在格单位（geo 像素 / 16），且 y = (24 - geoY) / 16 上下镜像，
     * 所以中心按烘焙坐标系换算：x = geoX/32 中心、y = (24 - (minY+maxY)/2)/16、z = geoZ/32 中心。
     */
    private static final float CENTER_X = -0.0625F;
    private static final float CENTER_Y = 0.90625F;
    private static final float CENTER_Z = 0.109375F;
    /** 视觉效果倍率（模型原始长度 2.25 格，×0.44 ≈ 0.99 格）。 */
    private static final float VIEWMODEL_SCALE = 0.44F;
    private static final float ITEM_SCALE = 0.38F;
    private static final float FIXED_SCALE = 0.84F;

    public static final KeyMapping RELOAD_KEY = new KeyMapping(
        "key.xgeneration.gatling_reload", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_R,
        "key.categories.xgeneration.weapon");

    private static volatile ModelPart model;
    private static boolean attempted;
    private static volatile ModelPart rotorBone;
    private static volatile BlockEntityWithoutLevelRenderer renderer;

    /* ---- 客户端本地状态（服务端通过 StateMsg/FxMsg 校正） ---- */
    private static int clientTicks;
    private static boolean wasHolding;
    private static int lastSlot = -1;
    private static int localShotCounter;
    private static int localAmmo = GatlingFeel.MAGAZINE_SIZE;
    private static float localSpin;
    private static float localHeat;
    private static boolean localOverheated;
    private static long localOverheatStart;
    private static final WeaponMotion MOTION = new WeaponMotion();
    private static long lastLocalShotTick = -1000L;
    private static double shotAccumulator;
    private static boolean localTrigger;
    private static boolean lastSentTrigger;
    private static boolean lastSentAds;
    private static int lastSentFireTick = -100;
    private static boolean reloadActive;
    private static long reloadStartTick;
    private static long reloadStartNanos;
    private static int emptyTicks;
    private static float smoothSpin;
    private static float smoothHeat;
    private static float cinematicAlpha;
    private static float rotorAngle;
    private static long fireStartNanos;
    private static long shakeStartNanos;
    private static long hitMarkerStartNanos;
    private static int hitMarkerFlags;
    private static final List<Tracer> TRACERS = new ArrayList<>();

    private record Tracer(Vec3 start, Vec3 end, long bornTick, int flags) {
    }

    private GatlingClient() {
    }

    /** 由 {@link Gatling#init} 在模组构造期间显式调用，注册模组总线与游戏总线监听。 */
    public static void register(IEventBus modBus) {
        modBus.addListener(GatlingClient::registerKeys);
        modBus.addListener(GatlingClient::registerReload);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.register(GatlingClient.GatlingForgeEvents.class);
    }

    private static void registerKeys(RegisterKeyMappingsEvent event) {
        event.register(RELOAD_KEY);
    }

    private static void registerReload(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) GatlingClient::reloadModel);
    }

    /** 游戏总线事件。 */
    public static final class GatlingForgeEvents {
        private GatlingForgeEvents() {
        }

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public static void onMouseButton(InputEvent.MouseButton.Pre event) {
            if (event.getAction() != GLFW.GLFW_PRESS && event.getAction() != GLFW.GLFW_RELEASE) return;
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.screen != null || !mc.isWindowActive()) return;
            if (!Gatling.isHolding(mc.player)) return;
            boolean down = event.getAction() == GLFW.GLFW_PRESS;
            var attackKey = mc.options.keyAttack.getKey();
            var useKey = mc.options.keyUse.getKey();
            boolean changed = false;
            boolean trigger = localTrigger;
            boolean ads = lastSentAds;
            if (attackKey.getType() == InputConstants.Type.MOUSE && event.getButton() == attackKey.getValue()) {
                trigger = down;
                localTrigger = down;
                changed = true;
            }
            if (useKey.getType() == InputConstants.Type.MOUSE && event.getButton() == useKey.getValue()) {
                ads = down && !reloadActive;
                changed = true;
            }
            if (changed && (trigger != lastSentTrigger || ads != lastSentAds)) {
                GatlingNet.sendFireState(trigger, ads);
                lastSentTrigger = trigger;
                lastSentAds = ads;
                lastSentFireTick = clientTicks;
            }
        }

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public static void onInteraction(InputEvent.InteractionKeyMappingTriggered event) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.screen != null || !mc.isWindowActive()) return;
            if (!Gatling.isHolding(mc.player)) return;
            if (event.isUseItem()) {
                event.setSwingHand(false);
                event.setCanceled(true);
                return;
            }
            if (event.isAttack() && event.getHand() == InteractionHand.MAIN_HAND) {
                event.setSwingHand(false);
                event.setCanceled(true);
            }
        }

        @SubscribeEvent
        public static void onClientTick(TickEvent.ClientTickEvent event) {
            if (event.phase != TickEvent.Phase.END) return;
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.level == null) {
                resetState();
                return;
            }
            clientTicks++;
            boolean holding = Gatling.isHolding(mc.player);
            int curSlot = mc.player.getInventory().selected;
            if (holding && (!wasHolding || curSlot != lastSlot)) {
                ItemStack held = mc.player.getMainHandItem();
                localAmmo = Gatling.ammo(held);
                reloadActive = Gatling.isReloading(held, mc.level.getGameTime());
                MOTION.triggerEquip();
            }
            wasHolding = holding;
            lastSlot = curSlot;
            while (RELOAD_KEY.consumeClick()) {
                if (holding && !reloadActive && localAmmo < GatlingFeel.MAGAZINE_SIZE) startLocalReload();
            }
            boolean activeWindow = mc.screen == null && mc.isWindowActive();
            boolean wantTrigger = holding && activeWindow && mc.options.keyAttack.isDown();
            boolean wantAds = holding && activeWindow && mc.options.keyUse.isDown() && !reloadActive;
            localTrigger = wantTrigger;

            // 上报扳机/瞄准状态；按住期间每 8 刻保活，避免丢包后服务端卡住。
            if (wantTrigger != lastSentTrigger || wantAds != lastSentAds
                || (wantTrigger && clientTicks - lastSentFireTick >= 8)) {
                GatlingNet.sendFireState(wantTrigger, wantAds);
                lastSentTrigger = wantTrigger;
                lastSentAds = wantAds;
                lastSentFireTick = clientTicks;
            }

            if (reloadActive && clientTicks - reloadStartTick > GatlingFeel.RELOAD_TICKS + 2) {
                reloadActive = false;
            }

            if (holding) {
                simulateLocal(mc);
            } else {
                localSpin = Math.max(0.0F, localSpin - GatlingFeel.SPIN_DOWN_PER_TICK);
                if (localOverheated) {
                    long elapsed = clientTicks - localOverheatStart;
                    if (elapsed >= GatlingFeel.OVERHEAT_VENT_TICKS) {
                        localOverheated = false;
                        localHeat = GatlingFeel.OVERHEAT_RESIDUAL_HEAT;
                    } else {
                        localHeat = GatlingFeel.ventHeat(GatlingFeel.OVERHEAT_THRESHOLD, elapsed);
                    }
                } else if (localHeat > 0.0F) {
                    localHeat = Math.max(0.0F, localHeat - GatlingFeel.HEAT_COOL_PER_TICK);
                }
                emptyTicks = 0;
                shotAccumulator = 0.0;
            }

            TRACERS.removeIf(tracer -> clientTicks - tracer.bornTick >= 3);
        }

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public static void onRenderHand(RenderHandEvent event) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.getCameraEntity() != mc.player) return;
            if (mc.options.getCameraType() != CameraType.FIRST_PERSON) return;
            ItemStack stack = mc.player.getItemBySlot(
                event.getHand() == InteractionHand.MAIN_HAND ? EquipmentSlot.MAINHAND : EquipmentSlot.OFFHAND);
            if (!stack.is(Gatling.ITEM.get())) return;
            event.setCanceled(true);
            ModelPart root = ensureModel();
            if (root == null) return;

            stepMotion(mc);
            long now = System.nanoTime();
            double fireAge = WeaponMotion.ticksSince(fireStartNanos, now);
            if (fireAge < 0.0 || fireAge > 12.0) fireAge = -1.0;
            double reloadElapsed = reloadActive ? WeaponMotion.ticksSince(reloadStartNanos, now) : -1.0;
            if (reloadElapsed >= GatlingFeel.RELOAD_TICKS) reloadElapsed = -1.0;
            double timeSeconds = WeaponMotion.timeSeconds(now);
            float overheatShake = localOverheated ? 1.0F : (smoothHeat > 82.0F ? (smoothHeat - 82.0F) / 18.0F * 0.45F : 0.0F);

            GatlingViewmodel.Pose pose = GatlingViewmodel.sample(
                MOTION.adsBlend(), fireAge, reloadElapsed, MOTION.walkPhase(), MOTION.walkAmount(),
                MOTION.swayYaw(), MOTION.swayPitch(), smoothSpin, overheatShake, timeSeconds);

            ModelPart rotor = rotorBone;
            if (rotor != null) {
                rotor.xRot = rotor.getInitialPose().xRot + (float) (rotorAngle * Math.PI / 180.0);
            }

            float drop = MOTION.equipDrop();
            float side = event.getHand() == InteractionHand.MAIN_HAND ? 1.0F : -1.0F;
            PoseStack poseStack = event.getPoseStack();
            poseStack.pushPose();
            poseStack.translate(pose.tx() * side, pose.ty() - 0.16F * drop, pose.tz());
            poseStack.mulPose(Axis.YP.rotationDegrees(pose.ry() * side));
            poseStack.mulPose(Axis.XP.rotationDegrees(pose.rx() - 14.0F * drop));
            poseStack.mulPose(Axis.ZP.rotationDegrees((pose.rz() - 8.0F * drop) * side));
            poseStack.mulPose(Axis.YP.rotationDegrees(-90.0F));
            poseStack.scale(VIEWMODEL_SCALE, -VIEWMODEL_SCALE, VIEWMODEL_SCALE);
            poseStack.translate(-CENTER_X, -CENTER_Y, -CENTER_Z);
            root.render(poseStack, event.getMultiBufferSource().getBuffer(RenderType.entityCutoutNoCull(TEX)),
                event.getPackedLight(), OverlayTexture.NO_OVERLAY);
            poseStack.popPose();
        }

        @SubscribeEvent
        public static void onCameraAngles(ViewportEvent.ComputeCameraAngles event) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.getCameraEntity() != mc.player) return;
            if (!Gatling.isHolding(mc.player)) return;
            stepMotion(mc);
            boolean firstPerson = mc.options.getCameraType() == CameraType.FIRST_PERSON;
            float viewScale = firstPerson ? 1.0F : 0.72F;
            long now = System.nanoTime();
            double age = WeaponMotion.ticksSince(shakeStartNanos, now);
            if (age >= 0.0 && age <= 10.0) {
                float amp = GatlingFeel.shakeCurve(age) * (0.42F + 0.72F * smoothSpin) * viewScale;
                float t = (float) age * 2.2F;
                event.setPitch(event.getPitch() + Mth.sin(t * 2.1F) * 0.48F * amp);
                event.setYaw(event.getYaw() + Mth.sin(t * 1.4F + 0.6F) * 0.28F * amp);
                event.setRoll(event.getRoll() + Mth.sin(t * 1.7F + 1.1F) * 0.72F * amp);
            }
            // 电影镜头沉重机枪倾角 + 高转速机械微震（一/三人称均生效，仅视觉层不改真实准星朝向）。
            if (cinematicAlpha > 0.005F) {
                float sec = (float) WeaponMotion.timeSeconds(now);
                float heavyRoll = (0.42F * cinematicAlpha + Mth.sin(sec * 2.6F) * 0.32F * cinematicAlpha) * viewScale;
                event.setRoll(event.getRoll() + heavyRoll);
            }
            float hum = Math.max(0.0F, smoothSpin - 0.25F) * 0.14F * viewScale;
            if (hum > 0.001F) {
                float t = (float) (WeaponMotion.timeSeconds(now) * 26.0);
                event.setRoll(event.getRoll() + Mth.sin(t * 3.1F) * hum);
                event.setPitch(event.getPitch() + Mth.sin(t * 2.3F + 0.8F) * hum * 0.65F);
            }
        }

        @SubscribeEvent
        public static void onFov(ViewportEvent.ComputeFov event) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.getCameraEntity() != mc.player) return;
            stepMotion(mc);
            float ads = Gatling.isHolding(mc.player) ? MOTION.adsBlend() : 0.0F;
            if (ads <= 0.001F && cinematicAlpha <= 0.005F) return;
            event.setFOV(event.getFOV() * GatlingFeel.cinematicFovMultiplier(cinematicAlpha, ads));
        }

        @SubscribeEvent
        public static void onRenderWorld(RenderLevelStageEvent event) {
            if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
            if (TRACERS.isEmpty() || ShaderCompat.shadowPass()) return;
            Minecraft mc = Minecraft.getInstance();
            if (mc.level == null) return;
            double renderTick = clientTicks + event.getPartialTick();
            Vec3 camera = event.getCamera().getPosition();
            PoseStack poseStack = event.getPoseStack();
            MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
            VertexConsumer consumer = buffers.getBuffer(RenderType.lines());
            Matrix4f matrix = poseStack.last().pose();
            Matrix3f normal = poseStack.last().normal();
            for (Tracer tracer : TRACERS) {
                double age = renderTick - tracer.bornTick;
                float alpha = 1.0F - (float) (age / 3.0);
                if (alpha <= 0.0F) continue;
                Vec3 a = tracer.start.subtract(camera);
                Vec3 b = tracer.end.subtract(camera);
                Vec3 delta = b.subtract(a);
                double length = delta.length();
                if (length < 1e-3) continue;
                Vec3 dir = delta.scale(1.0 / length);
                Vec3 side = dir.cross(new Vec3(0.0, 1.0, 0.0));
                if (side.lengthSqr() < 1e-4) side = new Vec3(1.0, 0.0, 0.0);
                side = side.normalize().scale(0.005);
                for (int k = -1; k <= 1; k += 2) {
                    Vec3 offset = side.scale(k);
                    consumer.vertex(matrix, (float) (a.x + offset.x), (float) (a.y + offset.y), (float) (a.z + offset.z))
                        .color(1.0F, 0.82F, 0.48F, alpha * 0.85F).normal(normal, 0.0F, 1.0F, 0.0F).endVertex();
                    consumer.vertex(matrix, (float) (b.x + offset.x), (float) (b.y + offset.y), (float) (b.z + offset.z))
                        .color(1.0F, 0.62F, 0.24F, alpha * 0.30F).normal(normal, 0.0F, 1.0F, 0.0F).endVertex();
                }
            }
            buffers.endBatch(RenderType.lines());
        }

        @SubscribeEvent
        public static void onOverlayPre(RenderGuiOverlayEvent.Pre event) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.options.hideGui) return;
            if (event.getOverlay() == VanillaGuiOverlay.CROSSHAIR.type() && Gatling.isHolding(mc.player)) {
                event.setCanceled(true);
            }
        }

        @SubscribeEvent
        public static void onOverlayPost(RenderGuiOverlayEvent.Post event) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.options.hideGui) return;
            if (event.getOverlay() != VanillaGuiOverlay.HOTBAR.type()) return;
            stepMotion(mc);
            if (cinematicAlpha > 0.006F && mc.screen == null) {
                drawCinematicBars(event.getGuiGraphics(), mc);
            }
            if (!Gatling.isHolding(mc.player)) return;
            drawHud(event.getGuiGraphics(), mc);
        }

        @SubscribeEvent
        public static void onLogout(net.minecraftforge.client.event.ClientPlayerNetworkEvent.LoggingOut event) {
            resetState();
        }

        @SubscribeEvent
        public static void onUnload(LevelEvent.Unload event) {
            resetState();
        }
    }

    /* ---- 本地模拟与预测 ---- */

    private static void simulateLocal(Minecraft mc) {
        if (localOverheated) {
            long elapsed = clientTicks - localOverheatStart;
            if (elapsed >= GatlingFeel.OVERHEAT_VENT_TICKS) {
                localOverheated = false;
                localHeat = GatlingFeel.OVERHEAT_RESIDUAL_HEAT;
            } else {
                localHeat = GatlingFeel.ventHeat(GatlingFeel.OVERHEAT_THRESHOLD, elapsed);
            }
        } else {
            localHeat = GatlingFeel.coolHeat(localHeat, clientTicks - lastLocalShotTick);
        }

        boolean canSpin = localTrigger && !localOverheated && !reloadActive;
        localSpin = GatlingFeel.advanceSpin(localSpin, canSpin, localOverheated);

        if (localTrigger && !localOverheated && !reloadActive) {
            if (localAmmo <= 0) {
                emptyTicks++;
                if (emptyTicks > 5) startLocalReload();
                shotAccumulator = 0.0;
            } else {
                emptyTicks = 0;
                float rate = GatlingFeel.roundsPerSecond(localSpin);
                if (rate > 0.0F) {
                    shotAccumulator += rate / 20.0F;
                    int guard = 0;
                    while (shotAccumulator >= 1.0F && localAmmo > 0 && !localOverheated && guard++ < 2) {
                        shotAccumulator -= 1.0F;
                        localAmmo--;
                        localShot(mc);
                        localHeat = GatlingFeel.addShotHeat(localHeat);
                        lastLocalShotTick = clientTicks;
                        if (GatlingFeel.isOverheated(localHeat)) {
                            localOverheated = true;
                            localOverheatStart = clientTicks;
                            localHeat = GatlingFeel.OVERHEAT_THRESHOLD;
                            shotAccumulator = 0.0;
                            break;
                        }
                    }
                    if (shotAccumulator > 1.0) shotAccumulator = 0.0;
                    if (localAmmo <= 0) startLocalReload();
                }
            }
        } else {
            shotAccumulator = 0.0;
            emptyTicks = 0;
        }
    }

    private static void stepMotion(Minecraft mc) {
        boolean holding = mc.player != null && Gatling.isHolding(mc.player);
        boolean wantAds = holding && mc.screen == null && mc.isWindowActive()
            && mc.options.keyUse.isDown() && !reloadActive;
        float dt = MOTION.stepFrame(mc.player, holding, wantAds, 18.0F, 22.0F);
        if (dt > 0.0F) {
            smoothSpin = WeaponMotion.damp(smoothSpin, localSpin, 18.0F, dt);
            smoothHeat = WeaponMotion.damp(smoothHeat, localHeat, 18.0F, dt);
            float targetCinema = GatlingFeel.cinematicTarget(holding, smoothSpin, wantAds);
            cinematicAlpha = WeaponMotion.damp(cinematicAlpha, targetCinema, targetCinema > cinematicAlpha ? 7.5F : 5.5F, dt);
            if (cinematicAlpha < 0.002F && targetCinema == 0.0F) cinematicAlpha = 0.0F;
            rotorAngle = (rotorAngle + smoothSpin * GatlingFeel.ROTOR_DEG_PER_TICK * 20.0F * dt) % 360.0F;
        }
    }

    private static void localShot(Minecraft mc) {
        long now = System.nanoTime();
        fireStartNanos = now;
        shakeStartNanos = now;
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) return;
        Vec3 look = player.getViewVector(1.0F);
        boolean firstPerson = mc.options.getCameraType() == CameraType.FIRST_PERSON;
        Vec3 muzzle = WeaponMuzzle.viewMuzzle(player, firstPerson, MOTION.adsBlend(),
            1.26, 0.36, 0.30, 1.18, 0.19, 1.45, 0.38, 0.14);
        var random = player.getRandom();
        int phase = localShotCounter++;
        // 高射速下错开粒子节拍，避免镜头前烟雾堆积遮挡准星。
        if ((phase & 1) == 0) {
            mc.level.addParticle(ParticleTypes.SMOKE,
                muzzle.x + (random.nextDouble() - 0.5) * 0.04,
                muzzle.y + (random.nextDouble() - 0.5) * 0.04,
                muzzle.z + (random.nextDouble() - 0.5) * 0.04,
                look.x * 0.12, look.y * 0.12 + 0.02, look.z * 0.12);
        }
        if (phase % 3 == 0) {
            mc.level.addParticle(ParticleTypes.FLAME,
                muzzle.x, muzzle.y, muzzle.z,
                look.x * 0.16 + (random.nextDouble() - 0.5) * 0.02,
                look.y * 0.16 + (random.nextDouble() - 0.5) * 0.02,
                look.z * 0.16 + (random.nextDouble() - 0.5) * 0.02);
        }
    }

    private static void startLocalReload() {
        if (reloadActive) return;
        reloadActive = true;
        reloadStartTick = clientTicks;
        reloadStartNanos = System.nanoTime();
        shotAccumulator = 0.0;
        emptyTicks = 0;
        GatlingNet.sendReload();
    }

    /* ---- 服务端回传 ---- */

    /** 接收服务端状态（网络线程已切回主线程）。 */
    public static void acceptState(int ammo, int reloadRemaining, float heat, boolean overheated, float spin) {
        localAmmo = Math.max(0, Math.min(GatlingFeel.MAGAZINE_SIZE, ammo));
        localSpin = Math.max(0.0F, Math.min(1.0F, spin));
        if (overheated) {
            if (!localOverheated) localOverheatStart = clientTicks;
            localOverheated = true;
            localHeat = Math.max(localHeat, Math.min(GatlingFeel.OVERHEAT_THRESHOLD, heat));
        } else {
            if (localOverheated) {
                localOverheated = false;
                localHeat = Math.min(GatlingFeel.OVERHEAT_RESIDUAL_HEAT, heat);
            } else {
                localHeat = Math.max(0.0F, Math.min(GatlingFeel.OVERHEAT_THRESHOLD, heat));
            }
        }
        if (reloadRemaining > 0) {
            long expectedStart = System.nanoTime() - (long) (GatlingFeel.RELOAD_TICKS - reloadRemaining) * 50_000_000L;
            if (!reloadActive || Math.abs(expectedStart - reloadStartNanos) > 160_000_000L) {
                reloadStartNanos = expectedStart;
            }
            reloadActive = true;
            reloadStartTick = clientTicks - (GatlingFeel.RELOAD_TICKS - reloadRemaining);
        } else if (reloadActive && (ammo >= GatlingFeel.MAGAZINE_SIZE || clientTicks - reloadStartTick > 8)) {
            reloadActive = false;
        }
    }

    /** 接收服务端单发弹道结果：曳光终点与命中/击杀/爆头标记。 */
    public static void acceptFx(double endX, double endY, double endZ, int flags) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        boolean firstPerson = mc.options.getCameraType() == CameraType.FIRST_PERSON;
        Vec3 start = WeaponMuzzle.viewMuzzle(mc.player, firstPerson, MOTION.adsBlend(),
            1.26, 0.36, 0.30, 1.18, 0.19, 1.45, 0.38, 0.14);
        TRACERS.add(new Tracer(start, new Vec3(endX, endY, endZ), clientTicks, flags));
        if (TRACERS.size() > 48) TRACERS.remove(0);
        if ((flags & GatlingNet.FLAG_HIT_ENTITY) != 0) {
            hitMarkerStartNanos = System.nanoTime();
            hitMarkerFlags = flags;
            boolean kill = (flags & GatlingNet.FLAG_KILL) != 0;
            boolean headshot = (flags & GatlingNet.FLAG_HEADSHOT) != 0;
            if (kill) {
                if (clientTicks % 2 == 0) {
                    mc.player.playNotifySound(SoundEvents.PLAYER_ATTACK_CRIT, SoundSource.PLAYERS, 0.6F, 1.25F);
                }
            } else if (clientTicks % 4 == 0) {
                mc.player.playNotifySound(SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.PLAYERS, 0.30F,
                    headshot ? 2.0F : 1.65F);
            }
        }
    }

    private static void resetState() {
        MOTION.reset();
        wasHolding = false;
        lastSlot = -1;
        localShotCounter = 0;
        localAmmo = GatlingFeel.MAGAZINE_SIZE;
        localSpin = 0.0F;
        smoothSpin = 0.0F;
        localHeat = 0.0F;
        smoothHeat = 0.0F;
        cinematicAlpha = 0.0F;
        localOverheated = false;
        localOverheatStart = 0L;
        lastLocalShotTick = -1000L;
        shotAccumulator = 0.0;
        localTrigger = false;
        lastSentTrigger = false;
        lastSentAds = false;
        lastSentFireTick = -100;
        reloadActive = false;
        reloadStartTick = 0L;
        reloadStartNanos = 0L;
        emptyTicks = 0;
        rotorAngle = 0.0F;
        fireStartNanos = 0L;
        shakeStartNanos = 0L;
        hitMarkerStartNanos = 0L;
        hitMarkerFlags = 0;
        TRACERS.clear();
    }

    /* ---- 模型加载与物品渲染 ---- */

    private static ModelPart ensureModel() {
        if (model == null && !attempted) {
            attempted = true;
            reloadModel(Minecraft.getInstance().getResourceManager());
        }
        return model;
    }

    private static void reloadModel(ResourceManager resources) {
        attempted = false;
        try (Reader reader = resources.openAsReader(GEO)) {
            LayerDefinition layer = BedrockModelUtil.parseAsLayerDefinition(JsonParser.parseReader(reader).getAsJsonObject());
            ModelPart root = layer.bakeRoot();
            model = root;
            ModelPart base = root.hasChild("root") ? root.getChild("root") : root;
            rotorBone = base.hasChild("rotor") ? base.getChild("rotor") : null;
        } catch (Exception failure) {
            model = null;
            rotorBone = null;
            LOGGER.error("无法加载加特林模型 {}", GEO, failure);
        }
    }

    static float thirdPersonAds() {
        stepMotion(Minecraft.getInstance());
        return MOTION.adsBlend();
    }

    static float thirdPersonSpin() {
        return smoothSpin;
    }

    static double thirdPersonFireAge(long now) {
        double age = WeaponMotion.ticksSince(fireStartNanos, now);
        return age >= 0.0 && age <= 12.0 ? age : -1.0;
    }

    static double thirdPersonReloadElapsed(long now) {
        if (!reloadActive) return -1.0;
        double elapsed = WeaponMotion.ticksSince(reloadStartNanos, now);
        return elapsed >= 0.0 && elapsed < GatlingFeel.RELOAD_TICKS ? elapsed : -1.0;
    }

    public static IClientItemExtensions extension() {
        return new IClientItemExtensions() {
            @Override
            public BlockEntityWithoutLevelRenderer getCustomRenderer() {
                if (renderer == null) {
                    Minecraft mc = Minecraft.getInstance();
                    renderer = new BlockEntityWithoutLevelRenderer(mc.getBlockEntityRenderDispatcher(), mc.getEntityModels()) {
                        @Override
                        public void renderByItem(ItemStack stack, ItemDisplayContext context, PoseStack pose,
                                                 MultiBufferSource buffers, int light, int overlay) {
                            ModelPart root = ensureModel();
                            if (root == null) return;
                            ModelPart rotor = rotorBone;
                            boolean thirdPerson = context == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND
                                || context == ItemDisplayContext.THIRD_PERSON_LEFT_HAND;
                            if (rotor != null) {
                                rotor.xRot = rotor.getInitialPose().xRot
                                    + (thirdPerson ? (float) (rotorAngle * Math.PI / 180.0) : 0.0F);
                            }
                            pose.pushPose();
                            if (thirdPerson) {
                                // Cancel the baked item corner offset and anchor the geo grip at the palm.
                                pose.translate(0.5, 0.5 - 4/16.0/0.72, 0.5);
                                pose.scale(0.76F, -0.76F, 0.76F);
                                pose.translate(-11/16.0, -17/16.0, 0.0);
                            } else {
                                float itemScale = context == ItemDisplayContext.FIXED ? FIXED_SCALE : ITEM_SCALE;
                                pose.translate(0.5, 0.5, 0.5);
                                pose.mulPose(Axis.YP.rotationDegrees(-90.0F));
                                pose.scale(itemScale, -itemScale, itemScale);
                                pose.translate(-CENTER_X, -CENTER_Y, -CENTER_Z);
                            }
                            root.render(pose, buffers.getBuffer(RenderType.entityCutoutNoCull(TEX)), light, overlay);
                            pose.popPose();
                        }
                    };
                }
                return renderer;
            }
        };
    }

    /* ---- HUD ---- */

    /** 2.39:1 电影宽银幕黑边与克制暖琥珀色重火力边缘压暗（停火/切枪平滑淡出）。 */
    private static void drawCinematicBars(net.minecraft.client.gui.GuiGraphics g, Minecraft mc) {
        int sw = mc.getWindow().getGuiScaledWidth();
        int sh = mc.getWindow().getGuiScaledHeight();
        int barH = GatlingFeel.cinematicBarHeight(sh, cinematicAlpha);
        if (barH > 0) {
            int barCol = (Math.round(235.0F * cinematicAlpha) << 24);
            g.fill(0, 0, sw, barH, barCol);
            g.fill(0, sh - barH, sw, sh, barCol);
        }
        // 高转速开火时叠加极轻的暖金属暗角，强化电影镜头层次感而不遮挡视野。
        float fireGlow = cinematicAlpha * Mth.clamp((smoothSpin - 0.30F) / 0.70F, 0.0F, 1.0F);
        int edgeAlpha = Math.round(42.0F * fireGlow);
        if (edgeAlpha > 2) {
            int band = Math.max(18, sh / 8);
            int topCol = (edgeAlpha << 24) | 0x261206;
            int clearCol = 0x00261206;
            g.fillGradient(0, barH, sw, barH + band, topCol, clearCol);
            g.fillGradient(0, sh - barH - band, sw, sh - barH, clearCol, topCol);
        }
    }

    private static void drawHud(net.minecraft.client.gui.GuiGraphics g, Minecraft mc) {
        long now = System.nanoTime();
        float kick = GatlingFeel.recoilKickCurve(WeaponMotion.ticksSince(fireStartNanos, now));
        boolean moving = mc.player != null && mc.player.getDeltaMovement().horizontalDistanceSqr() > 0.0025;
        float spread = Mth.lerp(MOTION.adsBlend(),
            GatlingFeel.spreadDegrees(false, moving, smoothSpin), GatlingFeel.spreadDegrees(true, moving, smoothSpin));
        int gap = Math.round(2.0F + spread * 2.0F + kick * 3.0F + smoothSpin * 2.0F);
        WeaponHud.drawCrosshair(g, gap, 6, localOverheated ? 0xE6FF6B5A : 0xE6FFFFFF);
        WeaponHud.drawHitMarker(g, WeaponMotion.ticksSince(hitMarkerStartNanos, now),
            (hitMarkerFlags & GatlingNet.FLAG_KILL) != 0,
            (hitMarkerFlags & GatlingNet.FLAG_HEADSHOT) != 0, 5);
        if (reloadActive) {
            float progress = (float) (WeaponMotion.ticksSince(reloadStartNanos, now) / GatlingFeel.RELOAD_TICKS);
            WeaponHud.drawReloadBar(g, progress, 0xFFD8E8FF);
        }
        float heatFrac = Mth.clamp(smoothHeat / GatlingFeel.OVERHEAT_THRESHOLD, 0.0F, 1.0F);
        int heatColor = GatlingFeel.heatColor(heatFrac);
        if (localOverheated) heatColor = (clientTicks % 6 < 3) ? 0xFFFF3B2E : 0xFF7A1A12;
        WeaponHud.drawAmmoAndHeatBars(g, localAmmo, GatlingFeel.MAGAZINE_SIZE, 6, heatFrac, 4, heatColor, localOverheated);
    }
}
