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
import dev.xgeneration.weapon.Uzi;
import dev.xgeneration.weapon.UziFeel;
import dev.xgeneration.weapon.UziNet;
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
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.util.BedrockModelUtil;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;

/**
 * 镀铬乌兹冲锋枪客户端：第一人称视图模型、物品/第三人称渲染、输入（按住左键全自动开火/右键开镜/R 换弹）、
 * 后坐力与镜头震动、弹道曳光与命中标记 HUD。
 *
 * <p>第一人称动作接入点见 {@link UziViewmodel#sample}，骨骼名来自
 * {@code geo/item/chrome_uzi.geo.json}：{@code root}（枪身）、{@code magazine}（弹匣，换弹时下拉退出）、{@code stock}。</p>
 */
public final class UziClient {
    private static final org.slf4j.Logger LOGGER = LogUtils.getLogger();
    private static final ResourceLocation GEO = XGeneration.id("geo/item/chrome_uzi.geo.json");
    private static final ResourceLocation TEX = XGeneration.id("textures/item/chrome_uzi.png");
    /** 模型包围盒中心（Palladium 烘焙后格坐标，y=(24-geoY)/16；实测 x -12..16, y -3..15, z -2..2）。 */
    private static final float CENTER_X = 0.125F;
    private static final float CENTER_Y = 1.125F;
    private static final float CENTER_Z = 0.0F;
    /** 第一人称与物品渲染的模型视觉倍率（ModelPart 已自动做像素→格换算，不能再次乘 0.0625）。 */
    private static final float VIEWMODEL_SCALE = 0.33F;
    private static final float ITEM_SCALE = 0.56F;
    private static final float FIXED_SCALE = 0.88F;

    public static final KeyMapping RELOAD_KEY = new KeyMapping(
        "key.xgeneration.uzi_reload", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_R,
        "key.categories.xgeneration.weapon");

    private static volatile ModelPart model;
    private static boolean attempted;
    private static volatile ModelPart magazineBone;
    private static volatile BlockEntityWithoutLevelRenderer renderer;

    /* ---- 客户端本地状态（服务端通过 StateMsg/FxMsg 校正） ---- */
    private static final WeaponMotion MOTION = new WeaponMotion();
    private static int clientTicks;
    private static boolean wasHolding;
    private static int lastSlot = -1;
    private static int localAmmo = UziFeel.MAGAZINE_SIZE;
    private static int localCooldown;
    private static boolean reloadActive;
    private static long reloadStartTick;
    private static long reloadStartNanos;
    private static int reloadSoundStage;
    private static long fireStartNanos;
    private static long shakeStartNanos;
    private static int patternIndex;
    private static long hitMarkerStartNanos;
    private static int hitMarkerFlags;
    private static int lastHitSoundTick = -100;
    private static final List<Tracer> TRACERS = new ArrayList<>();

    private record Tracer(Vec3 start, Vec3 end, long bornTick, int flags) {
    }

    private UziClient() {
    }

    /** 客户端模组总线注册（按键与资源重载监听）。 */
    @Mod.EventBusSubscriber(modid = XGeneration.ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
    public static final class UziModEvents {
        private UziModEvents() {
        }

        @SubscribeEvent
        public static void registerKeys(RegisterKeyMappingsEvent event) {
            event.register(RELOAD_KEY);
        }

        @SubscribeEvent
        public static void registerReload(RegisterClientReloadListenersEvent event) {
            event.registerReloadListener((ResourceManagerReloadListener) UziClient::reloadModel);
        }
    }

    /** 游戏总线事件（输入、渲染、HUD、状态重置）。 */
    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
    public static final class UziForgeEvents {
        private UziForgeEvents() {
        }

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public static void onMouseButton(InputEvent.MouseButton.Pre event) {
            if (event.getAction() != GLFW.GLFW_PRESS) return;
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.screen != null || !mc.isWindowActive()) return;
            if (!Uzi.isHolding(mc.player)) return;
            var attackKey = mc.options.keyAttack.getKey();
            if (attackKey.getType() == InputConstants.Type.MOUSE && event.getButton() == attackKey.getValue()) {
                tryFire(mc);
            }
        }

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public static void onInteraction(InputEvent.InteractionKeyMappingTriggered event) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.screen != null || !mc.isWindowActive()) return;
            if (!Uzi.isHolding(mc.player)) return;
            if (event.isUseItem()) {
                event.setSwingHand(false);
                event.setCanceled(true);
                return;
            }
            if (event.isAttack() && event.getHand() == InteractionHand.MAIN_HAND) {
                event.setSwingHand(false);
                event.setCanceled(true);
                tryFire(mc);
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
            boolean holding = Uzi.isHolding(mc.player);
            int curSlot = mc.player.getInventory().selected;
            if (holding && (!wasHolding || curSlot != lastSlot)) {
                ItemStack held = mc.player.getMainHandItem();
                localAmmo = Uzi.ammo(held);
                reloadActive = Uzi.isReloading(held, mc.level.getGameTime());
                MOTION.triggerEquip();
            }
            wasHolding = holding;
            lastSlot = curSlot;
            while (RELOAD_KEY.consumeClick()) {
                if (holding && !reloadActive && localAmmo < UziFeel.MAGAZINE_SIZE) startLocalReload();
            }
            if (localCooldown > 0) localCooldown--;

            if (reloadActive && !mc.player.isUsingItem()) {
                int elapsed = (int) (clientTicks - reloadStartTick);
                if (elapsed >= 8 && reloadSoundStage < 1) {
                    reloadSoundStage = 1;
                    mc.player.playNotifySound(SoundEvents.LEVER_CLICK, SoundSource.PLAYERS, 0.45F, 0.80F);
                }
                if (elapsed >= 26 && reloadSoundStage < 2) {
                    reloadSoundStage = 2;
                    mc.player.playNotifySound(SoundEvents.IRON_TRAPDOOR_CLOSE, SoundSource.PLAYERS, 0.38F, 1.45F);
                }
                if (elapsed >= 33 && reloadSoundStage < 3) {
                    reloadSoundStage = 3;
                    mc.player.playNotifySound(SoundEvents.IRON_TRAPDOOR_OPEN, SoundSource.PLAYERS, 0.42F, 1.00F);
                }
            }

            // 全自动：按住攻击键时按本地冷却节拍持续提交开火请求。
            if (holding && mc.screen == null && mc.isWindowActive() && mc.options.keyAttack.isDown()) {
                tryFire(mc);
            }

            TRACERS.removeIf(tracer -> clientTicks - tracer.bornTick >= 4);
            if (reloadActive && clientTicks - reloadStartTick > UziFeel.RELOAD_TICKS + 4) {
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
            if (!stack.is(Uzi.ITEM.get())) return;
            event.setCanceled(true);
            ModelPart root = ensureModel();
            if (root == null) return;

            stepMotion(mc);
            long now = System.nanoTime();
            double fireAge = WeaponMotion.ticksSince(fireStartNanos, now);
            if (fireAge < 0.0 || fireAge > 30.0) fireAge = -1.0;
            double reloadElapsed = reloadActive ? WeaponMotion.ticksSince(reloadStartNanos, now) : -1.0;
            if (reloadElapsed >= UziFeel.RELOAD_TICKS) reloadElapsed = -1.0;

            double timeSeconds = WeaponMotion.timeSeconds(now);
            UziViewmodel.Pose pose = UziViewmodel.sample(
                MOTION.adsBlend(), fireAge, reloadElapsed, MOTION.walkPhase(), MOTION.walkAmount(),
                MOTION.swayYaw(), MOTION.swayPitch(), timeSeconds);

            ModelPart magazine = magazineBone;
            if (magazine != null) magazine.y = magazine.getInitialPose().y + pose.magDownPx();

            float drop = MOTION.equipDrop();
            float adsLift = 0.085F * MOTION.adsBlend();
            float side = event.getHand() == InteractionHand.MAIN_HAND ? 1.0F : -1.0F;
            PoseStack poseStack = event.getPoseStack();
            poseStack.pushPose();
            poseStack.translate(pose.tx() * side, pose.ty() + adsLift - 0.14F * drop, pose.tz());
            poseStack.mulPose(Axis.YP.rotationDegrees(pose.ry() * side));
            poseStack.mulPose(Axis.XP.rotationDegrees(pose.rx() - 16.0F * drop));
            poseStack.mulPose(Axis.ZP.rotationDegrees((pose.rz() - 10.0F * drop) * side));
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
            if (!Uzi.isHolding(mc.player)) return;
            MOTION.stepCameraRecoil(mc.player);
            if (mc.options.getCameraType() != CameraType.FIRST_PERSON) return;
            double age = WeaponMotion.ticksSince(shakeStartNanos, System.nanoTime());
            if (age < 0.0 || age > 14.0) return;
            float amp = UziFeel.shakeCurve(age);
            float t = (float) age * 1.9F;
            event.setPitch(event.getPitch() + Mth.sin(t * 2.1F) * 0.32F * amp);
            event.setYaw(event.getYaw() + Mth.sin(t * 1.4F + 0.6F) * 0.18F * amp);
            event.setRoll(event.getRoll() + Mth.sin(t * 1.7F + 1.1F) * 0.50F * amp);
        }

        @SubscribeEvent
        public static void onFov(ViewportEvent.ComputeFov event) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.getCameraEntity() != mc.player) return;
            if (!Uzi.isHolding(mc.player)) return;
            stepMotion(mc);
            float ads = MOTION.adsBlend();
            if (ads <= 0.001F) return;
            event.setFOV(event.getFOV() * (1.0 - 0.12 * ads));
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
                side = side.normalize().scale(0.005);
                for (int k = -1; k <= 1; k += 2) {
                    Vec3 offset = side.scale(k);
                    consumer.vertex(matrix, (float) (a.x + offset.x), (float) (a.y + offset.y), (float) (a.z + offset.z))
                        .color(1.0F, 0.96F, 0.78F, alpha * 0.90F).normal(normal, 0.0F, 1.0F, 0.0F).endVertex();
                    consumer.vertex(matrix, (float) (b.x + offset.x), (float) (b.y + offset.y), (float) (b.z + offset.z))
                        .color(1.0F, 0.82F, 0.42F, alpha * 0.30F).normal(normal, 0.0F, 1.0F, 0.0F).endVertex();
                }
            }
            buffers.endBatch(RenderType.lines());
        }

        @SubscribeEvent
        public static void onOverlayPre(RenderGuiOverlayEvent.Pre event) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.options.hideGui) return;
            if (event.getOverlay() == VanillaGuiOverlay.CROSSHAIR.type() && Uzi.isHolding(mc.player)) {
                event.setCanceled(true);
            }
        }

        @SubscribeEvent
        public static void onOverlayPost(RenderGuiOverlayEvent.Post event) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.options.hideGui) return;
            if (event.getOverlay() != VanillaGuiOverlay.HOTBAR.type()) return;
            if (!Uzi.isHolding(mc.player)) return;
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
        localAmmo = Math.max(0, Math.min(UziFeel.MAGAZINE_SIZE, ammo));
        if (reloadRemaining > 0) {
            long expectedStart = System.nanoTime() - (long) (UziFeel.RELOAD_TICKS - reloadRemaining) * 50_000_000L;
            if (!reloadActive || Math.abs(expectedStart - reloadStartNanos) > 160_000_000L) {
                reloadStartNanos = expectedStart;
                reloadSoundStage = 0;
            }
            reloadActive = true;
            reloadStartTick = clientTicks - (UziFeel.RELOAD_TICKS - reloadRemaining);
        } else {
            reloadActive = false;
        }
    }

    /** 接收服务端弹道结果：曳光终点与命中/击杀/爆头标记。 */
    public static void acceptFx(double endX, double endY, double endZ, int flags) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        boolean firstPerson = mc.options.getCameraType() == CameraType.FIRST_PERSON;
        Vec3 start = WeaponMuzzle.viewMuzzle(mc.player, firstPerson, MOTION.adsBlend(),
            0.88, 0.27, 0.26, 0.82, 0.14, 1.00, 0.34, 0.04);
        TRACERS.add(new Tracer(start, new Vec3(endX, endY, endZ), clientTicks, flags));
        if (TRACERS.size() > 24) TRACERS.remove(0);
        if ((flags & UziNet.FLAG_HIT_ENTITY) != 0) {
            hitMarkerStartNanos = System.nanoTime();
            hitMarkerFlags = flags;
            boolean kill = (flags & UziNet.FLAG_KILL) != 0;
            boolean headshot = (flags & UziNet.FLAG_HEADSHOT) != 0;
            if (kill) {
                mc.player.playNotifySound(SoundEvents.PLAYER_ATTACK_CRIT, SoundSource.PLAYERS, 0.7F, 1.25F);
            } else if (clientTicks - lastHitSoundTick >= 2) {
                lastHitSoundTick = clientTicks;
                mc.player.playNotifySound(SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.PLAYERS, 0.42F,
                    headshot ? 2.0F : 1.7F);
            }
        }
    }

    /* ---- 本地预测与反馈 ---- */

    private static void stepMotion(Minecraft mc) {
        boolean holding = mc.player != null && Uzi.isHolding(mc.player);
        boolean wantAds = holding && mc.screen == null && mc.isWindowActive()
            && mc.options.keyUse.isDown() && !reloadActive;
        MOTION.stepFrame(mc.player, holding, wantAds, 26.0F, 30.0F);
    }

    private static void tryFire(Minecraft mc) {
        LocalPlayer player = mc.player;
        if (player == null || !Uzi.isHolding(player)) return;
        if (localCooldown > 0 || reloadActive) return;
        boolean ads = MOTION.adsBlend() > 0.5F;
        if (localAmmo > 0) {
            localAmmo--;
            localCooldown = UziFeel.FIRE_COOLDOWN_TICKS;
            long now = System.nanoTime();
            fireStartNanos = now;
            shakeStartNanos = now;
            hitMarkerStartNanos = 0L;
            hitMarkerFlags = 0;
            float kickPitch = UziFeel.kickPitch(ads);
            float kickYaw = UziFeel.kickYaw(patternIndex++, ads);
            MOTION.addRecoil(player, kickPitch, kickYaw,
                UziFeel.KICK_RECOVERY_START_TICKS,
                UziFeel.KICK_RECOVERY_RATIO,
                UziFeel.KICK_RECOVERY_DURATION_TICKS);
            spawnLocalMuzzleFx(mc, player);
        } else if (!reloadActive) {
            // 空仓立即本地进入换弹表现，服务端同时收到开火请求并自动开始换弹。
            reloadActive = true;
            reloadStartTick = clientTicks;
            reloadStartNanos = System.nanoTime();
            reloadSoundStage = 0;
            localCooldown = UziFeel.FIRE_COOLDOWN_TICKS;
        }
        UziNet.sendFire(ads);
    }

    private static void spawnLocalMuzzleFx(Minecraft mc, LocalPlayer player) {
        if (mc.level == null) return;
        Vec3 look = player.getViewVector(1.0F);
        boolean firstPerson = mc.options.getCameraType() == CameraType.FIRST_PERSON;
        Vec3 muzzle = WeaponMuzzle.viewMuzzle(player, firstPerson, MOTION.adsBlend(),
            0.88, 0.27, 0.26, 0.82, 0.14, 1.00, 0.34, 0.04);
        var random = player.getRandom();
        for (int i = 0; i < 2; i++) {
            mc.level.addParticle(ParticleTypes.SMOKE,
                muzzle.x + (random.nextDouble() - 0.5) * 0.05,
                muzzle.y + (random.nextDouble() - 0.5) * 0.05,
                muzzle.z + (random.nextDouble() - 0.5) * 0.05,
                look.x * 0.05, look.y * 0.05 + 0.01, look.z * 0.05);
        }
        mc.level.addParticle(ParticleTypes.FLAME,
            muzzle.x, muzzle.y, muzzle.z,
            look.x * 0.04 + (random.nextDouble() - 0.5) * 0.02,
            look.y * 0.04 + (random.nextDouble() - 0.5) * 0.02,
            look.z * 0.04 + (random.nextDouble() - 0.5) * 0.02);
    }

    private static void startLocalReload() {
        reloadActive = true;
        reloadStartTick = clientTicks;
        reloadStartNanos = System.nanoTime();
        reloadSoundStage = 0;
        UziNet.sendReload();
    }

    private static void resetState() {
        MOTION.reset();
        wasHolding = false;
        lastSlot = -1;
        localAmmo = UziFeel.MAGAZINE_SIZE;
        localCooldown = 0;
        reloadActive = false;
        reloadStartTick = 0L;
        reloadStartNanos = 0L;
        reloadSoundStage = 0;
        fireStartNanos = 0L;
        shakeStartNanos = 0L;
        patternIndex = 0;
        hitMarkerStartNanos = 0L;
        hitMarkerFlags = 0;
        lastHitSoundTick = -100;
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
            magazineBone = base.hasChild("magazine") ? base.getChild("magazine") : null;
        } catch (Exception failure) {
            model = null;
            magazineBone = null;
            LOGGER.error("无法加载乌兹冲锋枪模型 {}", GEO, failure);
        }
    }

    static float thirdPersonAds() {
        stepMotion(Minecraft.getInstance());
        return MOTION.adsBlend();
    }

    static double thirdPersonFireAge(long now) {
        double age = WeaponMotion.ticksSince(fireStartNanos, now);
        return age >= 0.0 && age <= 30.0 ? age : -1.0;
    }

    static double thirdPersonReloadElapsed(long now) {
        if (!reloadActive) return -1.0;
        double elapsed = WeaponMotion.ticksSince(reloadStartNanos, now);
        return elapsed >= 0.0 && elapsed < UziFeel.RELOAD_TICKS ? elapsed : -1.0;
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
                            ModelPart magazine = magazineBone;
                            boolean thirdPerson = context == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND
                                || context == ItemDisplayContext.THIRD_PERSON_LEFT_HAND;
                            if (magazine != null) {
                                float drop = thirdPerson
                                    ? UziFeel.MAG_DROP_PIXELS * UziFeel.reloadMagDropCurve(thirdPersonReloadElapsed(System.nanoTime()))
                                    : 0.0F;
                                magazine.y = magazine.getInitialPose().y + drop;
                            }
                            pose.pushPose();
                            if (thirdPerson) {
                                // Cancel the baked item corner offset and anchor the geo grip at the palm.
                                pose.translate(0.5, 0.5 - 3/16.0/0.75, 0.5);
                                pose.scale(0.85F, -0.85F, 0.85F);
                                pose.translate(-2.25/16.0, -19/16.0, 0.0);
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

    private static void drawHud(net.minecraft.client.gui.GuiGraphics g, Minecraft mc) {
        long now = System.nanoTime();
        float kick = UziFeel.recoilKickCurve(WeaponMotion.ticksSince(fireStartNanos, now));
        boolean moving = mc.player != null && mc.player.getDeltaMovement().horizontalDistanceSqr() > 0.0025;
        float spread = Mth.lerp(MOTION.adsBlend(),
            UziFeel.spreadDegrees(false, moving), UziFeel.spreadDegrees(true, moving));
        int gap = Math.min(11, Math.round(1.8F + spread * 1.5F + kick * 2.6F));
        WeaponHud.drawCrosshair(g, gap, 4, 0xE6FFFFFF);
        WeaponHud.drawHitMarker(g, WeaponMotion.ticksSince(hitMarkerStartNanos, now),
            (hitMarkerFlags & UziNet.FLAG_KILL) != 0,
            (hitMarkerFlags & UziNet.FLAG_HEADSHOT) != 0, 5);
        if (reloadActive) {
            float progress = (float) (WeaponMotion.ticksSince(reloadStartNanos, now) / UziFeel.RELOAD_TICKS);
            WeaponHud.drawReloadBar(g, progress, 0xFFD8E8FF);
        }
        WeaponHud.drawContinuousAmmoBar(g, localAmmo, UziFeel.MAGAZINE_SIZE, 8, 0xFFFFE28A, 0xFFD49E3B);
    }
}
