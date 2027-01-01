package dev.xgeneration.weapon.client;

import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.logging.LogUtils;
import com.mojang.math.Axis;
import dev.xgeneration.XGeneration;
import dev.xgeneration.weapon.Grenade;
import dev.xgeneration.weapon.GrenadeEntity;
import dev.xgeneration.weapon.GrenadeFeel;
import java.io.Reader;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.util.BedrockModelUtil;

/**
 * 破片手雷客户端：第一人称手持/拔环/后摆/投出动画、物品栏与第三人称模型、投掷物实体渲染。
 */
public final class GrenadeClient {
    private static final org.slf4j.Logger LOGGER = LogUtils.getLogger();
    private static final ResourceLocation GEO = XGeneration.id("geo/item/chrome_grenade.geo.json");
    private static final ResourceLocation TEX = XGeneration.id("textures/item/chrome_grenade.png");
    /** 烘焙后模型中心（geo 实测 x -4.2..5.4, y 0..12.75, z -4..4，顶点已 /16 且 y=(24-geoY)/16）。 */
    private static final float CENTER_X = 0.0375F;
    private static final float CENTER_Y = 1.1015625F;
    private static final float CENTER_Z = 0.0F;
    private static final float VIEW_SCALE = 0.52F;
    private static final float ITEM_SCALE = 0.62F;
    private static final float FIXED_SCALE = 0.72F;
    private static final float ENTITY_SCALE = 0.62F;
    /** 保险柄弹开角度（弧度）与保险环后拉位移（模型像素）。 */
    private static final float LEVER_POP_RADIANS = -0.95F;
    private static final float RING_PULL_PIXELS = 3.6F;

    private static volatile ModelPart model;
    private static boolean attempted;
    private static volatile ModelPart leverBone;
    private static volatile ModelPart ringBone;
    private static volatile BlockEntityWithoutLevelRenderer renderer;

    private static final WeaponMotion MOTION = new WeaponMotion();
    private static boolean wasHolding;
    private static int lastSlot = -1;
    private static long throwStartNanos;

    private GrenadeClient() {
    }

    /** 由 {@link Grenade#init} 在模组构造期间显式调用，注册模组总线与游戏总线监听。 */
    public static void register(IEventBus modBus) {
        modBus.addListener(GrenadeClient::registerReload);
        modBus.addListener(GrenadeClient::registerRenderers);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.register(GrenadeClient.GrenadeForgeEvents.class);
    }

    private static void registerReload(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) GrenadeClient::reloadModel);
    }

    private static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(Grenade.ENTITY.get(), GrenadeEntityRenderer::new);
    }

    public static final class GrenadeForgeEvents {
        private GrenadeForgeEvents() {
        }

        @SubscribeEvent
        public static void onClientTick(TickEvent.ClientTickEvent event) {
            if (event.phase != TickEvent.Phase.END) return;
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.level == null) {
                resetState();
                return;
            }
            boolean holding = mc.player.getMainHandItem().is(Grenade.ITEM.get());
            int curSlot = mc.player.getInventory().selected;
            if (holding && (!wasHolding || curSlot != lastSlot)) {
                MOTION.triggerEquip();
            }
            wasHolding = holding;
            lastSlot = curSlot;
            if (throwStartNanos != 0L
                && WeaponMotion.ticksSince(throwStartNanos, System.nanoTime()) > GrenadeFeel.THROW_ANIM_TICKS + 4.0) {
                throwStartNanos = 0L;
            }
        }

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public static void onRenderHand(RenderHandEvent event) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.getCameraEntity() != mc.player) return;
            if (mc.options.getCameraType() != CameraType.FIRST_PERSON) return;
            if (event.getHand() != InteractionHand.MAIN_HAND) return;
            ItemStack stack = mc.player.getItemBySlot(EquipmentSlot.MAINHAND);
            long now = System.nanoTime();
            double elapsed = WeaponMotion.ticksSince(throwStartNanos, now);
            boolean animating = elapsed >= 0.0 && elapsed < GrenadeFeel.THROW_ANIM_TICKS;
            boolean holding = stack.is(Grenade.ITEM.get());
            if (!holding && !(animating && stack.isEmpty())) return;
            event.setCanceled(true);
            ModelPart root = ensureModel();
            if (root == null) return;

            MOTION.stepFrame(mc.player, holding || animating, false, 20.0F, 20.0F);
            GrenadeViewmodel.Pose pose = GrenadeViewmodel.sample(
                animating ? elapsed : -1.0, MOTION.walkPhase(), MOTION.walkAmount(),
                MOTION.swayYaw(), MOTION.swayPitch(), WeaponMotion.timeSeconds(now));
            ModelPart lever = leverBone;
            ModelPart ring = ringBone;
            if (lever != null) lever.zRot = lever.getInitialPose().zRot + LEVER_POP_RADIANS * pose.leverPop();
            if (ring != null) ring.x = ring.getInitialPose().x + RING_PULL_PIXELS * pose.ringPull();
            if (!pose.visible()) return;

            float drop = MOTION.equipDrop();
            PoseStack poseStack = event.getPoseStack();
            poseStack.pushPose();
            poseStack.translate(pose.tx(), pose.ty() - 0.12F * drop, pose.tz());
            poseStack.mulPose(Axis.YP.rotationDegrees(pose.ry()));
            poseStack.mulPose(Axis.XP.rotationDegrees(pose.rx() - 14.0F * drop));
            poseStack.mulPose(Axis.ZP.rotationDegrees(pose.rz()));
            poseStack.scale(VIEW_SCALE, -VIEW_SCALE, VIEW_SCALE);
            poseStack.translate(-CENTER_X, -CENTER_Y, -CENTER_Z);
            root.render(poseStack, event.getMultiBufferSource().getBuffer(RenderType.entityCutoutNoCull(TEX)),
                event.getPackedLight(), OverlayTexture.NO_OVERLAY);
            poseStack.popPose();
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

    /** 客户端右键投掷瞬间触发表演（由物品 use 在客户端调用）。 */
    public static void onThrow() {
        Minecraft mc = Minecraft.getInstance();
        throwStartNanos = System.nanoTime();
        if (mc.player != null) {
            mc.player.getCooldowns().addCooldown(Grenade.ITEM.get(), GrenadeFeel.THROW_COOLDOWN_TICKS);
        }
    }

    private static void resetState() {
        MOTION.reset();
        wasHolding = false;
        lastSlot = -1;
        throwStartNanos = 0L;
    }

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
            leverBone = base.hasChild("lever") ? base.getChild("lever") : null;
            ringBone = base.hasChild("ring") ? base.getChild("ring") : null;
        } catch (Exception failure) {
            model = null;
            leverBone = null;
            ringBone = null;
            LOGGER.error("无法加载手雷模型 {}", GEO, failure);
        }
    }

    static double thirdPersonThrowElapsed(long now) {
        double elapsed = WeaponMotion.ticksSince(throwStartNanos, now);
        return elapsed >= 0.0 && elapsed < GrenadeFeel.THROW_ANIM_TICKS ? elapsed : -1.0;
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
                            ModelPart lever = leverBone;
                            ModelPart ring = ringBone;
                            boolean thirdPerson = context == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND
                                || context == ItemDisplayContext.THIRD_PERSON_LEFT_HAND;
                            float leverPop = 0.0F;
                            float ringPull = 0.0F;
                            if (thirdPerson) {
                                double elapsed = thirdPersonThrowElapsed(System.nanoTime());
                                if (elapsed >= 0.0) {
                                    GrenadeViewmodel.Pose gp = GrenadeViewmodel.sample(elapsed, 0.0F, 0.0F, 0.0F, 0.0F, 0.0);
                                    leverPop = gp.leverPop();
                                    ringPull = gp.ringPull();
                                }
                            }
                            if (lever != null) lever.zRot = lever.getInitialPose().zRot + LEVER_POP_RADIANS * leverPop;
                            if (ring != null) ring.x = ring.getInitialPose().x + RING_PULL_PIXELS * ringPull;
                            pose.pushPose();
                            if (thirdPerson) {
                                // Cancel the baked item corner offset and anchor the geo grip at the palm.
                                pose.translate(0.5, 0.5 - 1/16.0/0.85, 0.5);
                                pose.scale(0.52F, -0.52F, 0.52F);
                                pose.translate(-0/16.0, -19/16.0, 0.0);
                            } else {
                                float itemScale = context == ItemDisplayContext.FIXED ? FIXED_SCALE : ITEM_SCALE;
                                pose.translate(0.5, 0.5, 0.5);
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

    /** 投掷物实体渲染：已拔环弹开保险柄、绕轴翻滚，落地后随实体实体停在地面。 */
    static final class GrenadeEntityRenderer extends EntityRenderer<GrenadeEntity> {
        GrenadeEntityRenderer(EntityRendererProvider.Context context) {
            super(context);
        }

        @Override
        public void render(GrenadeEntity entity, float entityYaw, float partialTick, PoseStack pose,
                           MultiBufferSource buffers, int packedLight) {
            ModelPart root = ensureModel();
            if (root == null) {
                return;
            }
            ModelPart lever = leverBone;
            ModelPart ring = ringBone;
            if (lever != null) lever.zRot = lever.getInitialPose().zRot + LEVER_POP_RADIANS;
            if (ring != null) ring.x = ring.getInitialPose().x + RING_PULL_PIXELS;
            Vec3 vel = entity.getDeltaMovement();
            float speed = (float) Math.min(1.0, vel.length() / 0.6);
            float spin = (entity.tickCount + partialTick) * (10.0F + 28.0F * speed);
            pose.pushPose();
            pose.translate(0.0, 0.20, 0.0);
            pose.mulPose(Axis.YP.rotationDegrees(spin));
            pose.mulPose(Axis.XP.rotationDegrees(Math.min(25.0F, (float) vel.length() * 45.0F)));
            pose.scale(ENTITY_SCALE, -ENTITY_SCALE, ENTITY_SCALE);
            pose.translate(-CENTER_X, -CENTER_Y, -CENTER_Z);
            root.render(pose, buffers.getBuffer(RenderType.entityCutoutNoCull(TEX)), packedLight, OverlayTexture.NO_OVERLAY);
            pose.popPose();
            super.render(entity, entityYaw, partialTick, pose, buffers, packedLight);
        }

        @Override
        public ResourceLocation getTextureLocation(GrenadeEntity entity) {
            return TEX;
        }
    }
}
