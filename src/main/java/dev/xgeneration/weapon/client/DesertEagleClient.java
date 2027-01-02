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
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import dev.xgeneration.deadpool.client.DeadpoolDamageRenderer;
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
    /** 模型包围盒中心（Palladium 烘焙后格坐标，y=(24-geoY)/16；实测 x -7.9..8.5, y -0.6..12.6, z -1.8..1.8）。 */
    private static final float CENTER_X = 0.01875F;
    private static final float CENTER_Y = 1.125F;
    private static final float CENTER_Z = 0.0F;
    /** 第一人称与物品渲染的模型视觉倍率（ModelPart 已自动做像素→格换算，不能再次乘 0.0625）。 */
    private static final float VIEWMODEL_SCALE = 0.42F;
    private static final float ITEM_SCALE = 0.80F;
    private static final float FIXED_SCALE = 0.92F;

    public static final KeyMapping RELOAD_KEY = new KeyMapping(
        "key.xgeneration.desert_eagle_reload", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_R,
        "key.categories.xgeneration.weapon");

    private static volatile ModelPart model;
    private static boolean attempted;
    private static volatile ModelPart slideBone;
    private static volatile BlockEntityWithoutLevelRenderer renderer;

    /* ---- 客户端本地状态（服务端通过 StateMsg/FxMsg 校正） ---- */
    private static final WeaponMotion MOTION = new WeaponMotion();
    private static final long FIRE_BUFFER_NANOS = 180_000_000L;
    private static int clientTicks;
    private static boolean wasHolding;
    private static int lastSlot = -1;
    private static long shakeStartNanos;
    private static boolean wasDual;
    private static boolean dualAltNextRight;
    private static int dualAltCooldown;
    private static final Pistol MAIN = new Pistol(false), OFF = new Pistol(true);
    private static final java.util.Map<Player,long[]> remoteShots = new java.util.WeakHashMap<>();

    private static final class Pistol {
        final boolean off;
        int ammo, cooldown, pattern, observedAmmo;
        long observedReload;
        long reloadStart, fired, buffered;
        boolean pressed;
        Pistol(boolean off) { this.off = off; }

        void equip(ItemStack stack, long now) {
            fired = buffered = reloadStart = 0;
            pressed = false;
            pattern = 0;
            ammo = observedAmmo = DesertEagle.ammo(stack);
            observedReload = stack.hasTag() ? stack.getTag().getLong(DesertEagle.RELOAD_END_KEY) : 0;
            if (DesertEagle.isReloading(stack,now)) sync(ammo, (int)(stack.getTag().getLong(DesertEagle.RELOAD_END_KEY)-now));
        }

        void sync(int count, int remaining) {
            ammo = Mth.clamp(count, 0, DesertEagleFeel.MAGAZINE_SIZE);
            reloadStart = remaining <= 0 ? 0 : System.nanoTime() - (DesertEagleFeel.RELOAD_TICKS-remaining)*50_000_000L;
            if (remaining > 0) buffered = 0;
        }

        void tick(Minecraft mc, boolean held, boolean down) {
            if (!down) pressed = false;
            if (cooldown > 0) cooldown--;
            if (!held || mc.screen != null || !mc.isWindowActive()) buffered = 0;
            if (held) {
                var stack = mc.player.getItemInHand(off ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND);
                long end = stack.hasTag() ? stack.getTag().getLong(DesertEagle.RELOAD_END_KEY) : 0;
                int count = DesertEagle.ammo(stack);
                if (count != observedAmmo || end != observedReload) {
                    observedAmmo = count;
                    observedReload = end;
                    sync(count,(int)Math.max(0,end-mc.level.getGameTime()));
                }
            }
            if (reloadStart != 0 && WeaponMotion.ticksSince(reloadStart,System.nanoTime()) > DesertEagleFeel.RELOAD_TICKS + 4) {
                equip(mc.player.getItemInHand(off ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND),mc.level.getGameTime());
            }
            if (cooldown == 0 && buffered != 0) {
                if (System.nanoTime() <= buffered) tryFire(mc,this);
                buffered = 0;
            }
        }
    }

    private static long hitMarkerStartNanos;
    private static int hitMarkerFlags;
    private static final List<Tracer> TRACERS = new ArrayList<>();

    private record Tracer(Vec3 start, Vec3 end, long bornTick, int flags) {
    }

    private DesertEagleClient() {
    }

    /** 客户端模组总线注册（按键与资源重载监听）。 */
    @Mod.EventBusSubscriber(modid = XGeneration.ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
    public static final class DesertEagleModEvents {
        private DesertEagleModEvents() {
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
    public static final class DesertEagleForgeEvents {
        private DesertEagleForgeEvents() {
        }

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public static void onMouseButton(InputEvent.MouseButton.Pre event) {
            if (event.getAction() != GLFW.GLFW_PRESS) return;
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.screen != null || !mc.isWindowActive()) return;
            if (!DesertEagle.isHolding(mc.player)) return;
            boolean dual = DesertEagle.dual(mc.player);
            var key = mc.options.keyAttack.getKey();
            var use = mc.options.keyUse.getKey();
            if (key.getType() == InputConstants.Type.MOUSE && event.getButton() == key.getValue()) {
                requestFire(mc, attackGun(mc.player), true);
            } else if (dual && use.getType() == InputConstants.Type.MOUSE && event.getButton() == use.getValue()) {
                requestFire(mc, rightGun(mc.player), true);
            }
        }

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public static void onInteraction(InputEvent.InteractionKeyMappingTriggered event) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.screen != null || !mc.isWindowActive()) return;
            if (!DesertEagle.isHolding(mc.player)) return;
            if (!event.isUseItem() && !event.isAttack()) return;
            event.setSwingHand(false);
            event.setCanceled(true);
            if (event.getHand() != InteractionHand.MAIN_HAND) return;
            if (event.isAttack()) requestFire(mc,attackGun(mc.player),false);
            else if (DesertEagle.dual(mc.player)) requestFire(mc,rightGun(mc.player),false);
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
            boolean dual = DesertEagle.dual(mc.player);
            refreshHands(mc);
            while (RELOAD_KEY.consumeClick()) {
                if (holding && mc.screen == null && (needsReload(MAIN) || dual && needsReload(OFF))) {
                    MAIN.buffered = OFF.buffered = 0;
                    DesertEagleNet.sendReload();
                }
            }
            boolean attack = mc.options.keyAttack.isDown(), use = mc.options.keyUse.isDown();
            boolean leftMain = attackGun(mc.player) == MAIN;
            MAIN.tick(mc,holding,leftMain ? attack : use);
            OFF.tick(mc,dual,leftMain ? use : attack);
            if (dualAltCooldown > 0) dualAltCooldown--;
            if (holding && dual && mc.screen == null && mc.isWindowActive() && attack && use) {
                // 双枪按住左右键：以固定交替节拍快速连续左右射击，不抢同帧声道。
                MAIN.buffered = OFF.buffered = 0;
                if (dualAltCooldown <= 0) {
                    Pistol primary = dualAltNextRight ? rightGun(mc.player) : attackGun(mc.player);
                    Pistol secondary = dualAltNextRight ? attackGun(mc.player) : rightGun(mc.player);
                    if (canFireReady(mc, primary)) {
                        tryFire(mc, primary);
                        dualAltNextRight = !dualAltNextRight;
                        dualAltCooldown = DesertEagleFeel.DUAL_ALT_INTERVAL_TICKS;
                    } else if (canFireReady(mc, secondary)) {
                        tryFire(mc, secondary);
                        dualAltNextRight = (secondary != rightGun(mc.player));
                        dualAltCooldown = DesertEagleFeel.DUAL_ALT_INTERVAL_TICKS;
                    } else if (MAIN.ammo <= 0 && OFF.ammo <= 0
                            && MAIN.reloadStart == 0 && OFF.reloadStart == 0
                            && MAIN.cooldown == 0 && OFF.cooldown == 0) {
                        DesertEagleNet.sendReload();
                        dualAltCooldown = DesertEagleFeel.DUAL_FIRE_COOLDOWN_TICKS;
                    }
                }
            } else if (!attack || !use) {
                if (!attack && !use) dualAltCooldown = 0;
            }
            TRACERS.removeIf(tracer -> clientTicks - tracer.bornTick >= 4);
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
            boolean off = event.getHand() == InteractionHand.OFF_HAND;
            boolean right = (mc.player.getMainArm() == HumanoidArm.RIGHT) != off;
            if (DeadpoolDamageRenderer.isArmSevered(mc.player,right)) return;
            Pistol gun = off ? OFF : MAIN;
            ModelPart root = ensureModel();
            if (root == null) return;

            stepMotion(mc);
            long now = System.nanoTime();
            double fireAge = WeaponMotion.ticksSince(gun.fired, now);
            if (fireAge < 0.0 || fireAge > 30.0) fireAge = -1.0;
            double reloadElapsed = reloadAge(gun, now);
            if (reloadElapsed >= DesertEagleFeel.RELOAD_TICKS) reloadElapsed = -1.0;

            double timeSeconds = WeaponMotion.timeSeconds(now);
            DesertEagleViewmodel.Pose pose = DesertEagleViewmodel.sample(
                MOTION.adsBlend(), fireAge, reloadElapsed, MOTION.walkPhase(), MOTION.walkAmount(),
                MOTION.swayYaw(), MOTION.swayPitch(), timeSeconds);

            ModelPart slide = slideBone;
            if (slide != null) slide.x = slide.getInitialPose().x + pose.slidePx();

            float drop = MOTION.equipDrop();
            float adsLift = 0.045F * MOTION.adsBlend();
            float side = right ? 1.0F : -1.0F;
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
            if (!DesertEagle.isHolding(mc.player)) return;
            MOTION.stepCameraRecoil(mc.player);
            if (mc.options.getCameraType() != CameraType.FIRST_PERSON) return;
            double age = WeaponMotion.ticksSince(shakeStartNanos, System.nanoTime());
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
            if (!DesertEagle.isHolding(mc.player)) return;
            stepMotion(mc);
            float ads = MOTION.adsBlend();
            if (ads <= 0.001F) return;
            event.setFOV(event.getFOV() * (1.0 - 0.22 * ads));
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
    public static void acceptState(boolean off, int slot, int ammo, int reloadRemaining) {
        var player = Minecraft.getInstance().player;
        if (!DesertEagle.isHolding(player) || (!off && slot != player.getInventory().selected)
                || (off && !DesertEagle.dual(player))) return;
        (off ? OFF : MAIN).sync(ammo,reloadRemaining);
    }

    public static void acceptFx(int shooter, boolean off, double endX, double endY, double endZ, int flags) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || !(mc.level.getEntity(shooter) instanceof Player source)) return;
        boolean own = source == mc.player;
        if (!own) remoteShots.computeIfAbsent(source, k -> new long[2])[off ? 1 : 0] = System.nanoTime();
        boolean firstPerson = own && mc.options.getCameraType() == CameraType.FIRST_PERSON;
        Vec3 start = WeaponMuzzle.viewMuzzle(source, firstPerson, own ? MOTION.adsBlend() : 0,
            0.84, off ? -0.29 : 0.29, 0.24, 0.80, 0.13, 0.96, off ? -0.34 : 0.34, 0.02);
        TRACERS.add(new Tracer(start, new Vec3(endX, endY, endZ), clientTicks, flags));
        if (TRACERS.size() > 16) TRACERS.remove(0);
        if (own && (flags & DesertEagleNet.FLAG_HIT_ENTITY) != 0) {
            hitMarkerStartNanos = System.nanoTime();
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

    private static void stepMotion(Minecraft mc) {
        boolean holding = mc.player != null && DesertEagle.isHolding(mc.player);
        boolean wantAds = holding && mc.screen == null && mc.isWindowActive()
            && !DesertEagle.dual(mc.player) && mc.options.keyUse.isDown() && MAIN.reloadStart == 0;
        MOTION.stepFrame(mc.player, holding, wantAds, 24.0F, 28.0F);
    }

    private static Pistol rightGun(Player player) {
        return player.getMainArm() == HumanoidArm.RIGHT ? MAIN : OFF;
    }

    private static Pistol attackGun(Player player) {
        return DesertEagle.dual(player) && rightGun(player) == MAIN ? OFF : MAIN;
    }

    private static void refreshHands(Minecraft mc) {
        boolean holding = DesertEagle.isHolding(mc.player), dual = DesertEagle.dual(mc.player);
        int slot = mc.player.getInventory().selected;
        if (holding && (!wasHolding || lastSlot != slot || dual != wasDual)) {
            MAIN.equip(mc.player.getMainHandItem(),mc.level.getGameTime());
            OFF.equip(mc.player.getOffhandItem(),mc.level.getGameTime());
            MOTION.triggerEquip();
        }
        wasHolding = holding;
        lastSlot = slot;
        wasDual = dual;
    }

    private static boolean needsReload(Pistol gun) {
        return gun.reloadStart == 0 && gun.ammo < DesertEagleFeel.MAGAZINE_SIZE;
    }

    private static boolean canFireReady(Minecraft mc, Pistol gun) {
        LocalPlayer player = mc.player;
        return player != null
            && DesertEagle.isHolding(player)
            && player.isAlive()
            && !player.isSpectator()
            && (!gun.off || DesertEagle.dual(player))
            && gun.cooldown == 0
            && gun.reloadStart == 0
            && gun.ammo > 0
            && !DeadpoolDamageRenderer.isArmSevered(player, gun == rightGun(player));
    }

    private static void requestFire(Minecraft mc, Pistol gun, boolean mousePress) {
        refreshHands(mc);
        if (gun.pressed && !mousePress) return;
        gun.pressed = true;
        if (gun.reloadStart != 0) return;
        // 双枪同时按住左右键时，若另一只手刚射完，交由交替节拍器顺延 3 刻发射，避免两把枪同刻撞声。
        if (DesertEagle.dual(mc.player) && mc.options.keyAttack.isDown() && mc.options.keyUse.isDown()
                && dualAltCooldown > 0) {
            return;
        }
        if (gun.cooldown > 0) {
            gun.buffered = System.nanoTime() + FIRE_BUFFER_NANOS;
            return;
        }
        gun.buffered = 0;
        if (tryFire(mc, gun) && DesertEagle.dual(mc.player)) {
            dualAltNextRight = (gun != rightGun(mc.player));
            dualAltCooldown = DesertEagleFeel.DUAL_ALT_INTERVAL_TICKS;
        }
    }

    private static boolean tryFire(Minecraft mc, Pistol gun) {
        LocalPlayer player = mc.player;
        if (!DesertEagle.isHolding(player) || player.isSpectator() || !player.isAlive()
                || (gun.off && !DesertEagle.dual(player)) || gun.cooldown > 0 || gun.reloadStart != 0
                || DeadpoolDamageRenderer.isArmSevered(player, gun == rightGun(player))) return false;
        boolean dual = DesertEagle.dual(player);
        boolean ads = !dual && MOTION.adsBlend() > 0.5F;
        if (gun.ammo > 0) {
            gun.ammo--;
            gun.cooldown = DesertEagleFeel.fireCooldownTicks(dual);
            long now = System.nanoTime();
            gun.fired = now;
            shakeStartNanos = now;
            hitMarkerStartNanos = 0L;
            float kickPitch = DesertEagleFeel.kickPitch(ads);
            float kickYaw = DesertEagleFeel.kickYaw(gun.pattern++, ads) * (gun == rightGun(player) ? 1 : -1);
            MOTION.addRecoil(player, kickPitch, kickYaw,
                DesertEagleFeel.KICK_RECOVERY_START_TICKS,
                DesertEagleFeel.KICK_RECOVERY_RATIO,
                DesertEagleFeel.KICK_RECOVERY_DURATION_TICKS);
            spawnLocalMuzzleFx(mc, player, gun.off);
            playLocalShotSound(mc, player.getRandom(), dual);
            DesertEagleNet.sendFire(ads, gun.off);
            return true;
        }
        DesertEagleNet.sendFire(ads, gun.off);
        return false;
    }

    /** 射手本机零延迟分层枪声（Attenuation.NONE 防距离裁切/网络丢包静默，微调音高防连射同相抵消）。 */
    private static void playLocalShotSound(Minecraft mc, RandomSource random, boolean dual) {
        var sounds = mc.getSoundManager();
        float jitter = (random.nextFloat() - 0.5F) * 0.12F;
        float volScale = dual ? 0.88F : 1.0F;
        playUiPlayerSound(sounds, SoundEvents.FIREWORK_ROCKET_BLAST, 0.58F * volScale, 0.80F + jitter * 0.7F, random);
        playUiPlayerSound(sounds, SoundEvents.IRON_TRAPDOOR_CLOSE, 0.68F * volScale, 1.54F + jitter, random);
        playUiPlayerSound(sounds, SoundEvents.GENERIC_EXPLODE, 0.30F * volScale, 1.88F + jitter, random);
    }

    private static void playUiPlayerSound(
            net.minecraft.client.sounds.SoundManager manager,
            SoundEvent event,
            float volume,
            float pitch,
            RandomSource random) {
        manager.play(new SimpleSoundInstance(
            event.getLocation(),
            SoundSource.PLAYERS,
            volume,
            pitch,
            random,
            false,
            0,
            SoundInstance.Attenuation.NONE,
            0.0,
            0.0,
            0.0,
            true));
    }

    private static void spawnLocalMuzzleFx(Minecraft mc, LocalPlayer player, boolean off) {
        if (mc.level == null) return;
        Vec3 look = player.getViewVector(1.0F);
        boolean firstPerson = mc.options.getCameraType() == CameraType.FIRST_PERSON;
        Vec3 muzzle = WeaponMuzzle.viewMuzzle(player, firstPerson, MOTION.adsBlend(),
            0.84, off ? -0.29 : 0.29, 0.24, 0.80, 0.13, 0.96, off ? -0.34 : 0.34, 0.02);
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

    private static void resetState() {
        MOTION.reset();
        wasHolding = wasDual = false;
        dualAltNextRight = false;
        dualAltCooldown = 0;
        lastSlot = -1;
        MAIN.equip(ItemStack.EMPTY,0);
        OFF.equip(ItemStack.EMPTY,0);
        MAIN.cooldown = OFF.cooldown = 0;
        remoteShots.clear();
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
            slideBone = base.hasChild("slide") ? base.getChild("slide") : null;
        } catch (Exception failure) {
            model = null;
            slideBone = null;
            LOGGER.error("无法加载沙漠之鹰模型 {}", GEO, failure);
        }
    }

    static float thirdPersonAds() {
        stepMotion(Minecraft.getInstance());
        return MOTION.adsBlend();
    }

    static double fireAge(Player player, boolean off, long now) {
        var remote = remoteShots.get(player);
        long start = player == Minecraft.getInstance().player ? (off ? OFF : MAIN).fired
            : remote == null ? 0 : remote[off ? 1 : 0];
        double age = WeaponMotion.ticksSince(start, now);
        return age >= 0 && age <= 30 ? age : -1;
    }

    private static double reloadAge(Pistol gun, long now) {
        if (gun.reloadStart == 0) return -1;
        double elapsed = WeaponMotion.ticksSince(gun.reloadStart, now);
        return elapsed >= 0 && elapsed < DesertEagleFeel.RELOAD_TICKS ? elapsed : -1;
    }

    static double thirdPersonReloadElapsed(boolean off, long now) {
        return reloadAge(off ? OFF : MAIN,now);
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
                            ModelPart slide = slideBone;
                            boolean thirdPerson = context == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND
                                || context == ItemDisplayContext.THIRD_PERSON_LEFT_HAND;
                            if (slide != null) {
                                float slideOffset = 0.0F;
                                if (thirdPerson) {
                                    long now = System.nanoTime();
                                    var local = Minecraft.getInstance().player;
                                    boolean off = local != null && stack == local.getOffhandItem();
                                    if (local != null && (off || stack == local.getMainHandItem()))
                                        slideOffset = DesertEagleFeel.SLIDE_BACK_PIXELS * DesertEagleFeel.slideCurve(fireAge(local,off,now));
                                    double rel = local != null && (off || stack == local.getMainHandItem()) ? thirdPersonReloadElapsed(off,now) : -1;
                                    if (rel >= 0.0) slideOffset += 1.7F * DesertEagleFeel.reloadRackCurve(rel);
                                }
                                slide.x = slide.getInitialPose().x + slideOffset;
                            }
                            pose.pushPose();
                            if (thirdPerson) {
                                // Cancel the baked item corner offset and anchor the geo grip at the palm.
                                pose.translate(0.5, 0.5 - 2.6/16.0/0.9, 0.5);
                                pose.scale(0.42F, -0.42F, 0.42F);
                                pose.translate(-5/16.0, -20/16.0, 0.0);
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
        float kick = DesertEagleFeel.recoilKickCurve(WeaponMotion.ticksSince(shakeStartNanos, now));
        boolean moving = mc.player != null && mc.player.getDeltaMovement().horizontalDistanceSqr() > 0.0025;
        float spread = Mth.lerp(MOTION.adsBlend(),
            DesertEagleFeel.spreadDegrees(false, moving), DesertEagleFeel.spreadDegrees(true, moving));
        int gap = Math.round(2.0F + spread * 2.2F + kick * 4.0F);
        WeaponHud.drawCrosshair(g, gap, 5, 0xE6FFFFFF);
        WeaponHud.drawHitMarker(g, WeaponMotion.ticksSince(hitMarkerStartNanos, now),
            (hitMarkerFlags & DesertEagleNet.FLAG_KILL) != 0,
            (hitMarkerFlags & DesertEagleNet.FLAG_HEADSHOT) != 0, 5);
        boolean dual = DesertEagle.dual(mc.player);
        double reload = Math.max(reloadAge(MAIN,now), dual ? reloadAge(OFF,now) : -1);
        if (reload >= 0) WeaponHud.drawReloadBar(g,(float)reload/DesertEagleFeel.RELOAD_TICKS,0xFFD8E8FF);
        if (dual) WeaponHud.drawDualAmmo(g,attackGun(mc.player).ammo,rightGun(mc.player).ammo,DesertEagleFeel.MAGAZINE_SIZE);
        else WeaponHud.drawSegmentedAmmoBar(g,MAIN.ammo,DesertEagleFeel.MAGAZINE_SIZE,0xFFFFE6A8,0xFFD49E3B);
    }
}
