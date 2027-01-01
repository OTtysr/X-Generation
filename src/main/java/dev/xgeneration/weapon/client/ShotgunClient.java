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
import dev.xgeneration.weapon.Shotgun;
import dev.xgeneration.weapon.ShotgunFeel;
import dev.xgeneration.weapon.ShotgunNet;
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
 * 镀铬泵动霰弹枪客户端：第一人称视图模型、物品/第三人称渲染、输入（左键开火/右键抵肩瞄准/R 逐发装填）、
 * 泵动上膛动作与音效、后坐力与镜头震动、9 条弹丸曳光与命中标记 HUD。
 *
 * <p>第一人称动作接入点见 {@link ShotgunViewmodel#sample}，骨骼名来自
 * {@code geo/item/chrome_shotgun.geo.json}：{@code root}（枪身）、{@code pump}（护木，开火后沿 +X 后拉再推回）、{@code stock}。</p>
 */
public final class ShotgunClient {
    private static final org.slf4j.Logger LOGGER = LogUtils.getLogger();
    private static final ResourceLocation GEO = XGeneration.id("geo/item/chrome_shotgun.geo.json");
    private static final ResourceLocation TEX = XGeneration.id("textures/item/chrome_shotgun.png");
    /** 模型包围盒中心（Palladium 烘焙后格坐标，y=(24-geoY)/16；实测 x -21..21, y 2..10.7, z -1.75..1.75）。 */
    private static final float CENTER_X = 0.0F;
    private static final float CENTER_Y = 1.103125F;
    private static final float CENTER_Z = 0.0F;
    /** 第一人称与物品渲染的模型视觉倍率（ModelPart 已自动做像素→格换算，不能再次乘 0.0625）。 */
    private static final float VIEWMODEL_SCALE = 0.38F;
    private static final float ITEM_SCALE = 0.42F;
    private static final float FIXED_SCALE = 0.86F;

    public static final KeyMapping RELOAD_KEY = new KeyMapping(
        "key.xgeneration.shotgun_reload", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_R,
        "key.categories.xgeneration.weapon");

    private static volatile ModelPart model;
    private static boolean attempted;
    private static volatile ModelPart pumpBone;
    private static volatile BlockEntityWithoutLevelRenderer renderer;

    /* ---- 客户端本地状态（服务端通过 StateMsg/FxMsg 校正） ---- */
    private static final WeaponMotion MOTION = new WeaponMotion();
    private static final long FIRE_BUFFER_NANOS = 180_000_000L;
    private static int clientTicks;
    private static boolean wasHolding;
    private static int lastSlot = -1;
    private static int localAmmo = ShotgunFeel.MAGAZINE_SIZE;
    private static int localCooldown;
    private static boolean reloadActive;
    private static int reloadRemainingTicks;
    private static long shellStartNanos;
    private static long fireStartNanos;
    private static long shakeStartNanos;
    private static long fireBufferUntilNanos;
    private static long lastMousePressNanos;
    private static int patternIndex;
    private static int pumpSoundStage;
    private static long hitMarkerStartNanos;
    private static int hitMarkerFlags;
    private static int lastHitSoundTick = -100;
    private static int lastKillSoundTick = -100;
    private static final List<Tracer> TRACERS = new ArrayList<>();

    private record Tracer(Vec3 start, Vec3 end, long bornTick, int flags) {
    }

    private ShotgunClient() {
    }

    /** 客户端模组总线注册（按键与资源重载监听）。 */
    @Mod.EventBusSubscriber(modid = XGeneration.ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
    public static final class ShotgunModEvents {
        private ShotgunModEvents() {
        }

        @SubscribeEvent
        public static void registerKeys(RegisterKeyMappingsEvent event) {
            event.register(RELOAD_KEY);
        }

        @SubscribeEvent
        public static void registerReload(RegisterClientReloadListenersEvent event) {
            event.registerReloadListener((ResourceManagerReloadListener) ShotgunClient::reloadModel);
        }
    }

    /** 游戏总线事件（输入、渲染、HUD、状态重置）。 */
    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
    public static final class ShotgunForgeEvents {
        private ShotgunForgeEvents() {
        }

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public static void onMouseButton(InputEvent.MouseButton.Pre event) {
            if (event.getAction() != GLFW.GLFW_PRESS) return;
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.screen != null || !mc.isWindowActive()) return;
            if (!Shotgun.isHolding(mc.player)) return;
            var attackKey = mc.options.keyAttack.getKey();
            if (attackKey.getType() == InputConstants.Type.MOUSE && event.getButton() == attackKey.getValue()) {
                lastMousePressNanos = System.nanoTime();
                requestFire(mc);
            }
        }

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public static void onInteraction(InputEvent.InteractionKeyMappingTriggered event) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.screen != null || !mc.isWindowActive()) return;
            if (!Shotgun.isHolding(mc.player)) return;
            if (event.isUseItem()) {
                event.setSwingHand(false);
                event.setCanceled(true);
                return;
            }
            if (event.isAttack() && event.getHand() == InteractionHand.MAIN_HAND) {
                event.setSwingHand(false);
                event.setCanceled(true);
                if (System.nanoTime() - lastMousePressNanos > 70_000_000L) {
                    requestFire(mc);
                }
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
            boolean holding = Shotgun.isHolding(mc.player);
            int curSlot = mc.player.getInventory().selected;
            if (holding && (!wasHolding || curSlot != lastSlot)) {
                ItemStack held = mc.player.getMainHandItem();
                localAmmo = Shotgun.ammo(held);
                reloadActive = Shotgun.isReloading(held, mc.level.getGameTime());
                if (!reloadActive) reloadRemainingTicks = 0;
                fireBufferUntilNanos = 0L;
                MOTION.triggerEquip();
            }
            wasHolding = holding;
            lastSlot = curSlot;
            while (RELOAD_KEY.consumeClick()) {
                if (holding && !reloadActive && localAmmo < ShotgunFeel.MAGAZINE_SIZE) startLocalReload();
            }
            if (localCooldown > 0) localCooldown--;
            if (reloadActive && reloadRemainingTicks > 0) reloadRemainingTicks--;

            if (holding && localCooldown == 0 && fireBufferUntilNanos > 0L) {
                long now = System.nanoTime();
                if (now <= fireBufferUntilNanos && mc.screen == null && mc.isWindowActive()) {
                    fireBufferUntilNanos = 0L;
                    tryFire(mc);
                } else {
                    fireBufferUntilNanos = 0L;
                }
            }

            // 泵动上膛两声金属音：后拉到位的「嚓」与推回到位的「咔」。
            double fireAge = WeaponMotion.ticksSince(fireStartNanos, System.nanoTime());
            if (fireAge >= 0.0 && fireAge < 30.0) {
                if (fireAge >= ShotgunFeel.PUMP_DELAY && pumpSoundStage < 1) {
                    pumpSoundStage = 1;
                    mc.player.playNotifySound(SoundEvents.IRON_TRAPDOOR_OPEN, SoundSource.PLAYERS, 0.55F, 1.12F);
                }
                if (fireAge >= ShotgunFeel.PUMP_RETURN_END - 1.0 && pumpSoundStage == 1) {
                    pumpSoundStage = 2;
                    mc.player.playNotifySound(SoundEvents.IRON_TRAPDOOR_CLOSE, SoundSource.PLAYERS, 0.50F, 1.05F);
                }
            }

            TRACERS.removeIf(tracer -> clientTicks - tracer.bornTick >= 4);
            if (reloadActive && reloadRemainingTicks <= 0 && (!holding || !Shotgun.isReloading(mc.player.getMainHandItem(), mc.level.getGameTime()))) {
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
            if (!stack.is(Shotgun.ITEM.get())) return;
            event.setCanceled(true);
            ModelPart root = ensureModel();
            if (root == null) return;

            stepMotion(mc);
            long now = System.nanoTime();
            double fireAge = WeaponMotion.ticksSince(fireStartNanos, now);
            if (fireAge < 0.0 || fireAge > 30.0) fireAge = -1.0;
            double reloadElapsed = reloadActive
                ? Mth.clamp(WeaponMotion.ticksSince(shellStartNanos, now), 0.0, ShotgunFeel.SHELL_LOAD_TICKS - 0.001)
                : -1.0;

            double timeSeconds = WeaponMotion.timeSeconds(now);
            ShotgunViewmodel.Pose pose = ShotgunViewmodel.sample(
                MOTION.adsBlend(), fireAge, reloadElapsed, MOTION.walkPhase(), MOTION.walkAmount(),
                MOTION.swayYaw(), MOTION.swayPitch(), timeSeconds);

            ModelPart pump = pumpBone;
            if (pump != null) pump.x = pump.getInitialPose().x + pose.pumpPx();

            float drop = MOTION.equipDrop();
            float side = event.getHand() == InteractionHand.MAIN_HAND ? 1.0F : -1.0F;
            PoseStack poseStack = event.getPoseStack();
            poseStack.pushPose();
            poseStack.translate(pose.tx() * side, pose.ty() - 0.14F * drop, pose.tz());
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
            if (!Shotgun.isHolding(mc.player)) return;
            MOTION.stepCameraRecoil(mc.player);
            if (mc.options.getCameraType() != CameraType.FIRST_PERSON) return;
            double age = WeaponMotion.ticksSince(shakeStartNanos, System.nanoTime());
            if (age < 0.0 || age > 16.0) return;
            float amp = ShotgunFeel.shakeCurve(age);
            float t = (float) age * 1.5F;
            event.setPitch(event.getPitch() + Mth.sin(t * 2.1F) * 0.75F * amp);
            event.setYaw(event.getYaw() + Mth.sin(t * 1.4F + 0.6F) * 0.45F * amp);
            event.setRoll(event.getRoll() + Mth.sin(t * 1.7F + 1.1F) * 1.15F * amp);
        }

        @SubscribeEvent
        public static void onFov(ViewportEvent.ComputeFov event) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.getCameraEntity() != mc.player) return;
            if (!Shotgun.isHolding(mc.player)) return;
            stepMotion(mc);
            float ads = MOTION.adsBlend();
            if (ads <= 0.001F) return;
            event.setFOV(event.getFOV() * (1.0 - 0.14 * ads));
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
                side = side.normalize().scale(0.006);
                float tint = (tracer.flags & ShotgunNet.FLAG_KILL) != 0 ? 0.85F : 1.0F;
                for (int k = -1; k <= 1; k += 2) {
                    Vec3 offset = side.scale(k);
                    consumer.vertex(matrix, (float) (a.x + offset.x), (float) (a.y + offset.y), (float) (a.z + offset.z))
                        .color(1.0F, 0.92F * tint, 0.72F * tint, alpha * 0.85F).normal(normal, 0.0F, 1.0F, 0.0F).endVertex();
                    consumer.vertex(matrix, (float) (b.x + offset.x), (float) (b.y + offset.y), (float) (b.z + offset.z))
                        .color(1.0F, 0.78F, 0.40F, alpha * 0.25F).normal(normal, 0.0F, 1.0F, 0.0F).endVertex();
                }
            }
            buffers.endBatch(RenderType.lines());
        }

        @SubscribeEvent
        public static void onOverlayPre(RenderGuiOverlayEvent.Pre event) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.options.hideGui) return;
            if (event.getOverlay() == VanillaGuiOverlay.CROSSHAIR.type() && Shotgun.isHolding(mc.player)) {
                event.setCanceled(true);
            }
        }

        @SubscribeEvent
        public static void onOverlayPost(RenderGuiOverlayEvent.Post event) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.options.hideGui) return;
            if (event.getOverlay() != VanillaGuiOverlay.HOTBAR.type()) return;
            if (!Shotgun.isHolding(mc.player)) return;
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

    /** 接收服务端弹药与逐发装填状态（网络线程已切回主线程）。 */
    public static void acceptState(int ammo, int reloadRemaining) {
        int clamped = Math.max(0, Math.min(ShotgunFeel.MAGAZINE_SIZE, ammo));
        boolean ammoChanged = clamped != localAmmo;
        localAmmo = clamped;
        if (reloadRemaining > 0) {
            long expectedStart = System.nanoTime() - (long) (ShotgunFeel.SHELL_LOAD_TICKS - reloadRemaining) * 50_000_000L;
            if (!reloadActive || ammoChanged || reloadRemaining > reloadRemainingTicks + 1
                || Math.abs(expectedStart - shellStartNanos) > 160_000_000L) {
                shellStartNanos = expectedStart;
            }
            reloadActive = true;
            reloadRemainingTicks = reloadRemaining;
        } else {
            reloadActive = false;
            reloadRemainingTicks = 0;
        }
    }

    /** 接收服务端单颗弹丸的弹道结果：曳光终点与命中/击杀/爆头标记（同一发多颗弹丸按位或合并）。 */
    public static void acceptFx(double endX, double endY, double endZ, int flags) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        boolean firstPerson = mc.options.getCameraType() == CameraType.FIRST_PERSON;
        Vec3 start = WeaponMuzzle.viewMuzzle(mc.player, firstPerson, MOTION.adsBlend(),
            1.10, 0.26, 0.28, 0.98, 0.14, 1.24, 0.34, 0.04);
        TRACERS.add(new Tracer(start, new Vec3(endX, endY, endZ), clientTicks, flags));
        if (TRACERS.size() > 45) TRACERS.remove(0);
        if ((flags & ShotgunNet.FLAG_HIT_ENTITY) != 0) {
            hitMarkerStartNanos = System.nanoTime();
            hitMarkerFlags |= flags;
            boolean kill = (flags & ShotgunNet.FLAG_KILL) != 0;
            boolean headshot = (flags & ShotgunNet.FLAG_HEADSHOT) != 0;
            if (kill) {
                if (clientTicks - lastKillSoundTick > 3) {
                    lastKillSoundTick = clientTicks;
                    mc.player.playNotifySound(SoundEvents.PLAYER_ATTACK_CRIT, SoundSource.PLAYERS, 0.75F, 1.2F);
                }
            } else if (clientTicks - lastHitSoundTick >= 4) {
                lastHitSoundTick = clientTicks;
                mc.player.playNotifySound(SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.PLAYERS, 0.45F,
                    headshot ? 2.0F : 1.6F);
            }
        }
    }

    /* ---- 本地预测与反馈 ---- */

    private static void stepMotion(Minecraft mc) {
        boolean holding = mc.player != null && Shotgun.isHolding(mc.player);
        boolean wantAds = holding && mc.screen == null && mc.isWindowActive()
            && mc.options.keyUse.isDown() && !reloadActive;
        MOTION.stepFrame(mc.player, holding, wantAds, 20.0F, 24.0F);
    }

    private static void requestFire(Minecraft mc) {
        if (localCooldown > 0) {
            fireBufferUntilNanos = System.nanoTime() + FIRE_BUFFER_NANOS;
            return;
        }
        fireBufferUntilNanos = 0L;
        tryFire(mc);
    }

    private static void tryFire(Minecraft mc) {
        LocalPlayer player = mc.player;
        if (player == null || !Shotgun.isHolding(player)) return;
        if (localCooldown > 0) return;
        boolean ads = MOTION.adsBlend() > 0.5F;
        if (reloadActive && localAmmo <= 0) return;
        if (localAmmo > 0) {
            reloadActive = false;
            reloadRemainingTicks = 0;
            localAmmo--;
            localCooldown = ShotgunFeel.FIRE_COOLDOWN_TICKS;
            long now = System.nanoTime();
            fireStartNanos = now;
            shakeStartNanos = now;
            pumpSoundStage = 0;
            hitMarkerStartNanos = 0L;
            hitMarkerFlags = 0;
            float kickPitch = ShotgunFeel.kickPitch(ads);
            float kickYaw = ShotgunFeel.kickYaw(patternIndex++, ads);
            MOTION.addRecoil(player, kickPitch, kickYaw,
                ShotgunFeel.KICK_RECOVERY_START_TICKS,
                ShotgunFeel.KICK_RECOVERY_RATIO,
                ShotgunFeel.KICK_RECOVERY_DURATION_TICKS);
            spawnLocalMuzzleFx(mc, player);
        } else if (!reloadActive) {
            // 空仓立即本地进入逐发装填表现，服务端同时收到开火请求并自动开始装填。
            reloadActive = true;
            reloadRemainingTicks = ShotgunFeel.SHELL_LOAD_TICKS;
            shellStartNanos = System.nanoTime();
            localCooldown = ShotgunFeel.FIRE_COOLDOWN_TICKS;
        }
        ShotgunNet.sendFire(ads);
    }

    private static void spawnLocalMuzzleFx(Minecraft mc, LocalPlayer player) {
        if (mc.level == null) return;
        Vec3 look = player.getViewVector(1.0F);
        boolean firstPerson = mc.options.getCameraType() == CameraType.FIRST_PERSON;
        Vec3 muzzle = WeaponMuzzle.viewMuzzle(player, firstPerson, MOTION.adsBlend(),
            1.10, 0.26, 0.28, 0.98, 0.14, 1.24, 0.34, 0.04);
        var random = player.getRandom();
        for (int i = 0; i < 8; i++) {
            mc.level.addParticle(ParticleTypes.SMOKE,
                muzzle.x + (random.nextDouble() - 0.5) * 0.10,
                muzzle.y + (random.nextDouble() - 0.5) * 0.10,
                muzzle.z + (random.nextDouble() - 0.5) * 0.10,
                look.x * 0.11 + (random.nextDouble() - 0.5) * 0.02,
                look.y * 0.08 + (random.nextDouble() - 0.5) * 0.02,
                look.z * 0.11 + (random.nextDouble() - 0.5) * 0.02);
        }
        for (int i = 0; i < 3; i++) {
            mc.level.addParticle(ParticleTypes.FLAME,
                muzzle.x + (random.nextDouble() - 0.5) * 0.05,
                muzzle.y + (random.nextDouble() - 0.5) * 0.05,
                muzzle.z + (random.nextDouble() - 0.5) * 0.05,
                look.x * 0.07, look.y * 0.07, look.z * 0.07);
        }
    }

    private static void startLocalReload() {
        reloadActive = true;
        reloadRemainingTicks = ShotgunFeel.SHELL_LOAD_TICKS;
        shellStartNanos = System.nanoTime();
        fireBufferUntilNanos = 0L;
        ShotgunNet.sendReload();
    }

    private static void resetState() {
        MOTION.reset();
        wasHolding = false;
        lastSlot = -1;
        localAmmo = ShotgunFeel.MAGAZINE_SIZE;
        localCooldown = 0;
        reloadActive = false;
        reloadRemainingTicks = 0;
        shellStartNanos = 0L;
        fireStartNanos = 0L;
        shakeStartNanos = 0L;
        fireBufferUntilNanos = 0L;
        lastMousePressNanos = 0L;
        patternIndex = 0;
        pumpSoundStage = 0;
        hitMarkerStartNanos = 0L;
        hitMarkerFlags = 0;
        lastHitSoundTick = -100;
        lastKillSoundTick = -100;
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
            pumpBone = base.hasChild("pump") ? base.getChild("pump") : null;
        } catch (Exception failure) {
            model = null;
            pumpBone = null;
            LOGGER.error("无法加载霰弹枪模型 {}", GEO, failure);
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
        return Mth.clamp(WeaponMotion.ticksSince(shellStartNanos, now), 0.0, ShotgunFeel.SHELL_LOAD_TICKS - 0.001);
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
                            ModelPart pump = pumpBone;
                            boolean thirdPerson = context == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND
                                || context == ItemDisplayContext.THIRD_PERSON_LEFT_HAND;
                            if (pump != null) {
                                float offset = thirdPerson
                                    ? ShotgunFeel.PUMP_BACK_PIXELS * ShotgunFeel.pumpCurve(thirdPersonFireAge(System.nanoTime()))
                                    : 0.0F;
                                pump.x = pump.getInitialPose().x + offset;
                            }
                            pose.pushPose();
                            if (thirdPerson) {
                                // Cancel the baked item corner offset and anchor the geo grip at the palm.
                                pose.translate(0.5, 0.5 - 2.8/16.0/0.8, 0.5);
                                pose.scale(0.78F, -0.78F, 0.78F);
                                pose.translate(-5/16.0, -18/16.0, 0.0);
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
        float kick = ShotgunFeel.recoilKickCurve(WeaponMotion.ticksSince(fireStartNanos, now));
        boolean moving = mc.player != null && mc.player.getDeltaMovement().horizontalDistanceSqr() > 0.0025;
        float spread = Mth.lerp(MOTION.adsBlend(),
            ShotgunFeel.spreadDegrees(false, moving), ShotgunFeel.spreadDegrees(true, moving));
        int gap = Math.min(15, Math.round(2.0F + spread * 1.45F + kick * 4.0F));
        WeaponHud.drawCrosshair(g, gap, 5, 0xE6FFFFFF);
        WeaponHud.drawHitMarker(g, WeaponMotion.ticksSince(hitMarkerStartNanos, now),
            (hitMarkerFlags & ShotgunNet.FLAG_KILL) != 0,
            (hitMarkerFlags & ShotgunNet.FLAG_HEADSHOT) != 0, 6);
        if (reloadActive) {
            float progress = (float) (WeaponMotion.ticksSince(shellStartNanos, now) / ShotgunFeel.SHELL_LOAD_TICKS);
            WeaponHud.drawReloadBar(g, progress, 0xFFFFB070);
        }
        WeaponHud.drawSegmentedAmmoBar(g, localAmmo, ShotgunFeel.MAGAZINE_SIZE, 0xFFFFA55C, 0xFFD9582B);
    }
}
