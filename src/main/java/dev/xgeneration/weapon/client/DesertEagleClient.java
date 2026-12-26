package dev.xgeneration.weapon.client;

import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.logging.LogUtils;
import com.mojang.math.Axis;
import dev.xgeneration.XGeneration;
import dev.xgeneration.client.ShaderCompat;
import dev.xgeneration.weapon.DesertEagle;
import dev.xgeneration.weapon.DesertEagleFeel;
import dev.xgeneration.weapon.DesertEagleNet;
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
 * 镀铬沙漠之鹰客户端：第一人称视图模型、物品/第三人称渲染、输入（左键开火/右键开镜/R 换弹）、
 * 后坐力与镜头震动、弹道曳光与命中标记 HUD。
 *
 * <p>第一人称动作接入点见 {@link DesertEagleViewmodel#sample}，骨骼名来自
 * {@code geo/item/chrome_desert_eagle.geo.json}：{@code root}（枪身与握把）、{@code grip}、{@code slide}（套筒）。</p>
 */
public final class DesertEagleClient {
    private static final org.slf4j.Logger LOGGER = LogUtils.getLogger();
    private static final ResourceLocation GEO = XGeneration.id("geo/item/chrome_desert_eagle.geo.json");
    private static final ResourceLocation TEX = XGeneration.id("textures/item/chrome_desert_eagle.png");
    /** 模型包围盒中心（Palladium 已翻转 Y，模型像素坐标）：x 0.3、y -6.0、z 0。 */
    private static final float CENTER_X = 0.3F;
    private static final float CENTER_Y = -6.0F;
    private static final float CENTER_Z = 0.0F;
    /** 第一人称与物品渲染的模型缩放（模型像素 → 格：0.0625 × 视觉倍率）。 */
    private static final float VIEWMODEL_SCALE = 0.0625F * 0.62F;
    private static final float ITEM_SCALE = 0.0625F * 0.95F;

    public static final KeyMapping RELOAD_KEY = new KeyMapping(
        "key.xgeneration.desert_eagle_reload", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_R,
        "key.categories.xgeneration.weapon");

    private static volatile ModelPart model;
    private static volatile ModelPart slideBone;
    private static volatile BlockEntityWithoutLevelRenderer renderer;

    /* ---- 客户端本地状态（服务端通过 StateMsg/FxMsg 校正） ---- */
    private static int clientTicks;
    private static int localAmmo = DesertEagleFeel.MAGAZINE_SIZE;
    private static int localCooldown;
    private static boolean reloadActive;
    private static long reloadStartTick;
    private static long fireStartTick = -1000L;
    private static long shakeStartTick = -1000L;
    private static int patternIndex;
    private static float adsBlend;
    private static float walkPhase;
    private static float walkAmount;
    private static float swayYaw;
    private static float swayPitch;
    private static float prevYaw;
    private static float prevPitch;
    private static boolean hasPrevView;
    private static int hitMarkerTicks;
    private static int hitMarkerFlags;
    private static long recoverAtTick = -1L;
    private static float recoverRemaining;
    private static int recoverStepsLeft;
    private static final List<Tracer> TRACERS = new ArrayList<>();

    private record Tracer(Vec3 start, Vec3 end, long bornTick, int flags) {
    }

    private DesertEagleClient() {
    }

    /** 客户端模组总线注册（按键与资源重载监听）。 */
    @Mod.EventBusSubscriber(modid = XGeneration.ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
    public static final class ModEvents {
        private ModEvents() {
        }

        @SubscribeEvent
        public static void registerKeys(RegisterKeyMappingsEvent event) {
            event.register(RELOAD_KEY);
        }

        @SubscribeEvent
        public static void registerReload(RegisterClientReloadListenersEvent event) {
            event.registerReloadListener((ResourceManagerReloadListener) DesertEagleClient::reloadModel);
        }
    }

    /** 游戏总线事件（输入、渲染、HUD、状态重置）。 */
    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
    public static final class ForgeEvents {
        private ForgeEvents() {
        }

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public static void onInteraction(InputEvent.InteractionKeyMappingTriggered event) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.screen != null || !mc.isWindowActive()) return;
            if (!DesertEagle.isHolding(mc.player)) return;
            if (event.getHand() != InteractionHand.MAIN_HAND) return;
            if (event.isAttack() || event.isUseItem()) {
                event.setSwingHand(false);
                event.setCanceled(true);
                if (event.isAttack()) tryFire(mc);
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
            boolean holding = DesertEagle.isHolding(mc.player);
            while (RELOAD_KEY.consumeClick()) {
                if (holding && !reloadActive && localAmmo < DesertEagleFeel.MAGAZINE_SIZE) startLocalReload();
            }
            if (localCooldown > 0) localCooldown--;

            if (recoverStepsLeft > 0 && clientTicks >= recoverAtTick) {
                float step = recoverRemaining / recoverStepsLeft;
                recoverRemaining -= step;
                recoverStepsLeft--;
                mc.player.setXRot(Mth.clamp(mc.player.getXRot() + step, -90.0F, 90.0F));
            }

            boolean wantAds = holding && mc.screen == null && mc.isWindowActive()
                && mc.options.keyUse.isDown() && !reloadActive;
            adsBlend = approach(adsBlend, wantAds ? 1.0F : 0.0F, wantAds ? 0.22F : 0.28F);

            double horizontalSpeed = mc.player.getDeltaMovement().horizontalDistance();
            float targetWalk = mc.player.onGround() ? (float) Math.min(1.0, horizontalSpeed / 0.18) : 0.0F;
            walkAmount = approach(walkAmount, holding ? targetWalk : 0.0F, 0.2F);
            if (holding) walkPhase += (float) (0.35 + horizontalSpeed * 1.4);

            float yaw = mc.player.getYRot();
            float pitch = mc.player.getXRot();
            if (hasPrevView && holding) {
                float dYaw = Mth.wrapDegrees(yaw - prevYaw);
                float dPitch = pitch - prevPitch;
                swayYaw = approach(swayYaw, Mth.clamp(-dYaw * 0.35F, -4.0F, 4.0F), 0.35F);
                swayPitch = approach(swayPitch, Mth.clamp(-dPitch * 0.35F, -3.0F, 3.0F), 0.35F);
            } else {
                swayYaw = approach(swayYaw, 0.0F, 0.3F);
                swayPitch = approach(swayPitch, 0.0F, 0.3F);
            }
            prevYaw = yaw;
            prevPitch = pitch;
            hasPrevView = holding;

            TRACERS.removeIf(tracer -> clientTicks - tracer.bornTick >= 4);
            if (hitMarkerTicks > 0) hitMarkerTicks--;
            if (reloadActive && clientTicks - reloadStartTick > DesertEagleFeel.RELOAD_TICKS + 4) {
                reloadActive = false;
            }
        }

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public static void onRenderHand(RenderHandEvent event) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.getCameraEntity() != mc.player) return;
            if (mc.options.getCameraType() != CameraType.FIRST_PERSON) return;
            ItemStack stack = mc.player.getItemBySlot(
                event.getHand() == InteractionHand.MAIN_HAND ? EquipmentSlot.MAINHAND : EquipmentSlot.OFFHAND);
            if (!stack.is(DesertEagle.ITEM.get())) return;
            event.setCanceled(true);
            ModelPart root = model;
            if (root == null) return;

            float partial = event.getPartialTick();
            double now = clientTicks + partial;
            double fireAge = now - fireStartTick;
            if (fireAge < 0.0 || fireAge > 30.0) fireAge = -1.0;
            double reloadElapsed = reloadActive ? now - reloadStartTick : -1.0;
            if (reloadElapsed >= DesertEagleFeel.RELOAD_TICKS) reloadElapsed = -1.0;

            float timeSeconds = (mc.player.tickCount + partial) * 0.05F;
            DesertEagleViewmodel.Pose pose = DesertEagleViewmodel.sample(
                adsBlend, fireAge, reloadElapsed, walkPhase, walkAmount, swayYaw, swayPitch, timeSeconds);

            ModelPart slide = slideBone;
            if (slide != null) slide.x = pose.slidePx();

            float side = event.getHand() == InteractionHand.MAIN_HAND ? 1.0F : -1.0F;
            PoseStack poseStack = event.getPoseStack();
            poseStack.pushPose();
            poseStack.translate(pose.tx() * side, pose.ty(), pose.tz());
            poseStack.mulPose(Axis.YP.rotationDegrees(pose.ry() * side));
            poseStack.mulPose(Axis.XP.rotationDegrees(pose.rx()));
            poseStack.mulPose(Axis.ZP.rotationDegrees(pose.rz() * side));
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
            if (mc.options.getCameraType() != CameraType.FIRST_PERSON) return;
            if (!DesertEagle.isHolding(mc.player)) return;
            double age = clientTicks + event.getPartialTick() - shakeStartTick;
            if (age < 0.0 || age > 14.0) return;
            float amp = DesertEagleFeel.shakeCurve(age);
            float t = (float) age * 1.9F;
            event.setPitch(event.getPitch() + Mth.sin(t * 2.1F) * 0.55F * amp);
            event.setYaw(event.getYaw() + Mth.sin(t * 1.4F + 0.6F) * 0.32F * amp);
            event.setRoll(event.getRoll() + Mth.sin(t * 1.7F + 1.1F) * 0.85F * amp);
        }

        @SubscribeEvent
        public static void onFov(ViewportEvent.ComputeFov event) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.getCameraEntity() != mc.player) return;
            if (adsBlend <= 0.001F || !DesertEagle.isHolding(mc.player)) return;
            event.setFOV(event.getFOV() * (1.0 - 0.22 * adsBlend));
        }

        @SubscribeEvent
        public static void onRenderWorld(RenderLevelStageEvent event) {
            if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
            if (TRACERS.isEmpty() || ShaderCompat.shadowPass()) return;
            Minecraft mc = Minecraft.getInstance();
            if (mc.level == null) return;
            // RenderLevelStageEvent 的 partialTick 为当前刻内插值进度 [0,1)。
            double renderTick = clientTicks + event.getPartialTick();
            Vec3 camera = event.getCamera().getPosition();
            PoseStack poseStack = event.getPoseStack();
            MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
            VertexConsumer consumer = buffers.getBuffer(RenderType.lines());
            Matrix4f matrix = poseStack.last().pose();
            Matrix3f normal = poseStack.last().normal();
            for (Tracer tracer : TRACERS) {
                double age = renderTick - tracer.bornTick;
                float alpha = 1.0F - (float) (age / 4.0);
                if (alpha <= 0.0F) continue;
                Vec3 a = tracer.start.subtract(camera);
                Vec3 b = tracer.end.subtract(camera);
                Vec3 delta = b.subtract(a);
                double length = delta.length();
                if (length < 1e-3) continue;
                Vec3 dir = delta.scale(1.0 / length);
                Vec3 side = dir.cross(new Vec3(0.0, 1.0, 0.0));
                if (side.lengthSqr() < 1e-4) side = new Vec3(1.0, 0.0, 0.0);
                side = side.normalize().scale(0.006);
                for (int k = -1; k <= 1; k += 2) {
                    Vec3 offset = side.scale(k);
                    consumer.vertex(matrix, (float) (a.x + offset.x), (float) (a.y + offset.y), (float) (a.z + offset.z))
                        .color(1.0F, 0.96F, 0.78F, alpha * 0.95F).normal(normal, 0.0F, 1.0F, 0.0F).endVertex();
                    consumer.vertex(matrix, (float) (b.x + offset.x), (float) (b.y + offset.y), (float) (b.z + offset.z))
                        .color(1.0F, 0.82F, 0.42F, alpha * 0.35F).normal(normal, 0.0F, 1.0F, 0.0F).endVertex();
                }
            }
            buffers.endBatch(RenderType.lines());
        }

        @SubscribeEvent
        public static void onOverlayPre(RenderGuiOverlayEvent.Pre event) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.options.hideGui) return;
            if (event.getOverlay() == VanillaGuiOverlay.CROSSHAIR.type() && DesertEagle.isHolding(mc.player)) {
                event.setCanceled(true);
            }
        }

        @SubscribeEvent
        public static void onOverlayPost(RenderGuiOverlayEvent.Post event) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.options.hideGui) return;
            if (event.getOverlay() != VanillaGuiOverlay.HOTBAR.type()) return;
            if (!DesertEagle.isHolding(mc.player)) return;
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

    /* ---- 服务端回传 ---- */

    /** 接收服务端弹药与换弹状态（网络线程已切回主线程）。 */
    public static void acceptState(int ammo, int reloadRemaining) {
        localAmmo = Math.max(0, Math.min(DesertEagleFeel.MAGAZINE_SIZE, ammo));
        if (reloadRemaining > 0) {
            reloadActive = true;
            reloadStartTick = clientTicks - (DesertEagleFeel.RELOAD_TICKS - reloadRemaining);
        } else {
            reloadActive = false;
        }
    }

    /** 接收服务端弹道结果：曳光终点与命中/击杀/爆头标记。 */
    public static void acceptFx(double endX, double endY, double endZ, int flags) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        Vec3 look = mc.player.getViewVector(1.0F);
        Vec3 right = look.cross(new Vec3(0.0, 1.0, 0.0));
        if (right.lengthSqr() < 1e-4) right = new Vec3(1.0, 0.0, 0.0);
        right = right.normalize();
        Vec3 start = mc.player.getEyePosition(1.0F)
            .add(look.scale(0.86))
            .add(right.scale(0.28 * (1.0 - adsBlend)))
            .add(0.0, -0.10 * (1.0 - adsBlend), 0.0);
        TRACERS.add(new Tracer(start, new Vec3(endX, endY, endZ), clientTicks, flags));
        if (TRACERS.size() > 16) TRACERS.remove(0);
        if ((flags & DesertEagleNet.FLAG_HIT_ENTITY) != 0) {
            hitMarkerTicks = 12;
            hitMarkerFlags = flags;
            boolean kill = (flags & DesertEagleNet.FLAG_KILL) != 0;
            boolean headshot = (flags & DesertEagleNet.FLAG_HEADSHOT) != 0;
            if (kill) {
                mc.player.playNotifySound(SoundEvents.PLAYER_ATTACK_CRIT, SoundSource.PLAYERS, 0.7F, 1.25F);
            } else {
                mc.player.playNotifySound(SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.PLAYERS, 0.45F,
                    headshot ? 2.0F : 1.7F);
            }
        }
    }

    /* ---- 本地预测与反馈 ---- */

    private static void tryFire(Minecraft mc) {
        LocalPlayer player = mc.player;
        if (player == null || !DesertEagle.isHolding(player)) return;
        if (localCooldown > 0 || reloadActive) return;
        boolean ads = adsBlend > 0.5F;
        if (localAmmo > 0) {
            localAmmo--;
            localCooldown = DesertEagleFeel.FIRE_COOLDOWN_TICKS;
            long tick = clientTicks;
            fireStartTick = tick;
            shakeStartTick = tick;
            hitMarkerTicks = 0;
            float kickPitch = DesertEagleFeel.kickPitch(ads);
            float kickYaw = DesertEagleFeel.kickYaw(patternIndex++, ads);
            player.setXRot(Mth.clamp(player.getXRot() - kickPitch, -90.0F, 90.0F));
            player.setYRot(player.getYRot() + kickYaw);
            recoverAtTick = tick + DesertEagleFeel.KICK_RECOVERY_START_TICKS;
            recoverRemaining = kickPitch * DesertEagleFeel.KICK_RECOVERY_RATIO;
            recoverStepsLeft = DesertEagleFeel.KICK_RECOVERY_DURATION_TICKS;
            spawnLocalMuzzleFx(mc, player);
        } else if (!reloadActive) {
            // 空仓立即本地进入换弹表现，服务端同时收到开火请求并自动开始换弹。
            reloadActive = true;
            reloadStartTick = clientTicks;
        }
        DesertEagleNet.sendFire(ads);
    }

    private static void spawnLocalMuzzleFx(Minecraft mc, LocalPlayer player) {
        if (mc.level == null) return;
        Vec3 look = player.getViewVector(1.0F);
        Vec3 right = look.cross(new Vec3(0.0, 1.0, 0.0));
        if (right.lengthSqr() < 1e-4) right = new Vec3(1.0, 0.0, 0.0);
        right = right.normalize();
        Vec3 muzzle = player.getEyePosition(1.0F)
            .add(look.scale(0.86))
            .add(right.scale(0.28 * (1.0 - adsBlend)))
            .add(0.0, -0.10 * (1.0 - adsBlend), 0.0);
        var random = player.getRandom();
        for (int i = 0; i < 3; i++) {
            mc.level.addParticle(ParticleTypes.SMOKE,
                muzzle.x + (random.nextDouble() - 0.5) * 0.06,
                muzzle.y + (random.nextDouble() - 0.5) * 0.06,
                muzzle.z + (random.nextDouble() - 0.5) * 0.06,
                look.x * 0.06, look.y * 0.06 + 0.01, look.z * 0.06);
        }
        for (int i = 0; i < 2; i++) {
            mc.level.addParticle(ParticleTypes.FLAME,
                muzzle.x, muzzle.y, muzzle.z,
                look.x * 0.05 + (random.nextDouble() - 0.5) * 0.02,
                look.y * 0.05 + (random.nextDouble() - 0.5) * 0.02,
                look.z * 0.05 + (random.nextDouble() - 0.5) * 0.02);
        }
    }

    private static void startLocalReload() {
        reloadActive = true;
        reloadStartTick = clientTicks;
        DesertEagleNet.sendReload();
    }

    private static void resetState() {
        localAmmo = DesertEagleFeel.MAGAZINE_SIZE;
        localCooldown = 0;
        reloadActive = false;
        reloadStartTick = 0L;
        fireStartTick = -1000L;
        shakeStartTick = -1000L;
        patternIndex = 0;
        adsBlend = 0.0F;
        walkPhase = 0.0F;
        walkAmount = 0.0F;
        swayYaw = 0.0F;
        swayPitch = 0.0F;
        hasPrevView = false;
        hitMarkerTicks = 0;
        hitMarkerFlags = 0;
        recoverAtTick = -1L;
        recoverRemaining = 0.0F;
        recoverStepsLeft = 0;
        TRACERS.clear();
    }

    private static float approach(float current, float target, float step) {
        if (current < target) return Math.min(target, current + step);
        if (current > target) return Math.max(target, current - step);
        return target;
    }

    /* ---- 模型加载与物品渲染 ---- */

    private static void reloadModel(ResourceManager resources) {
        try (Reader reader = resources.openAsReader(GEO)) {
            LayerDefinition layer = BedrockModelUtil.parseAsLayerDefinition(JsonParser.parseReader(reader).getAsJsonObject());
            ModelPart root = layer.bakeRoot();
            model = root;
            slideBone = root.hasChild("slide") ? root.getChild("slide") : null;
        } catch (Exception failure) {
            model = null;
            slideBone = null;
            LOGGER.error("无法加载沙漠之鹰模型 {}", GEO, failure);
        }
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
                            ModelPart root = model;
                            if (root == null) return;
                            pose.pushPose();
                            pose.mulPose(Axis.YP.rotationDegrees(-90.0F));
                            pose.scale(ITEM_SCALE, -ITEM_SCALE, ITEM_SCALE);
                            pose.translate(-CENTER_X, -CENTER_Y, -CENTER_Z);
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

    private static void drawHud(net.minecraft.client.gui.GuiGraphics g, Minecraft mc) {
        int width = g.guiWidth();
        int height = g.guiHeight();
        int cx = width / 2;
        int cy = height / 2;
        float kick = DesertEagleFeel.recoilKickCurve(clientTicks - fireStartTick);
        boolean moving = mc.player != null && mc.player.getDeltaMovement().horizontalDistanceSqr() > 0.0025;
        float spread = DesertEagleFeel.spreadDegrees(adsBlend > 0.5F, moving);
        int gap = Math.round(2.0F + spread * 2.2F + kick * 4.0F);
        int arm = 5;
        int cross = 0xE6FFFFFF;
        int shadow = 0x70000000;
        // 动态准星：散布越大间隙越大，开镜收紧，开火瞬间扩张。
        rect(g, cx - 1, cy - gap - arm - 1, cx + 1, cy - gap + 1, shadow);
        rect(g, cx - 1, cy + gap - 1, cx + 1, cy + gap + arm + 1, shadow);
        rect(g, cx - gap - arm - 1, cy - 1, cx - gap + 1, cy + 1, shadow);
        rect(g, cx + gap - 1, cy - 1, cx + gap + arm + 1, cy + 1, shadow);
        rect(g, cx - 1, cy - gap - arm, cx, cy - gap, cross);
        rect(g, cx, cy + gap, cx + 1, cy + gap + arm, cross);
        rect(g, cx - gap - arm, cy - 1, cx - gap, cy, cross);
        rect(g, cx + gap, cy, cx + gap + arm, cy + 1, cross);
        rect(g, cx - 1, cy - 1, cx + 1, cy + 1, cross);

        // 命中标记：白色命中、金色爆头、红色击杀，12 刻内淡出并略微外扩。
        if (hitMarkerTicks > 0) {
            int age = 12 - hitMarkerTicks;
            int alpha = Mth.clamp((int) (255 * (1.0F - age / 14.0F)), 0, 255);
            int rgb = (hitMarkerFlags & DesertEagleNet.FLAG_KILL) != 0 ? 0xFF4545
                : (hitMarkerFlags & DesertEagleNet.FLAG_HEADSHOT) != 0 ? 0xFFD24A : 0xFFFFFF;
            int color = (alpha << 24) | rgb;
            int inner = 3 + Math.round(age * 0.25F);
            int length = 5;
            PoseStack pose = g.pose();
            pose.pushPose();
            pose.translate(cx, cy, 0.0F);
            pose.mulPose(Axis.ZP.rotationDegrees(45.0F));
            rect(g, -inner - length, -1, -inner, 1, color);
            rect(g, inner, -1, inner + length, 1, color);
            rect(g, -1, -inner - length, 1, -inner, color);
            rect(g, -1, inner, 1, inner + length, color);
            pose.popPose();
        }

        // 换弹进度条（只显示填充，不显示数字）。
        if (reloadActive) {
            float progress = Mth.clamp((clientTicks - reloadStartTick) / (float) DesertEagleFeel.RELOAD_TICKS, 0.0F, 1.0F);
            int barWidth = 40;
            int barX = cx - barWidth / 2;
            int barY = cy + 22;
            rect(g, barX - 1, barY - 1, barX + barWidth + 1, barY + 3, 0x80000000);
            rect(g, barX, barY, barX + Math.round(barWidth * progress), barY + 2, 0xFFD8E8FF);
        }

        // 弹匣余弹刻度：7 格竖条，亮色为已装填，暗色为空仓。
        int pipBaseX = cx + 100;
        int pipBaseY = height - 50;
        for (int i = 0; i < DesertEagleFeel.MAGAZINE_SIZE; i++) {
            int x = pipBaseX + i * 5;
            rect(g, x - 1, pipBaseY - 1, x + 4, pipBaseY + 11, 0x66000000);
            rect(g, x, pipBaseY, x + 3, pipBaseY + 10, i < localAmmo ? 0xFFFFE6A8 : 0x40FFFFFF);
        }
    }

    private static void rect(net.minecraft.client.gui.GuiGraphics g, int x1, int y1, int x2, int y2, int color) {
        if (x2 <= x1 || y2 <= y1) return;
        g.fill(x1, y1, x2, y2, color);
    }
}
