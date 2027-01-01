package dev.xgeneration.hulk.client;

import dev.xgeneration.hulk.Hulk;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.xgeneration.hulk.GammaCombat;
import dev.xgeneration.hulk.GammaPower;
import dev.xgeneration.hulk.GammaSlam;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.MovementInputUpdateEvent;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.client.event.RenderArmEvent;
import net.minecraftforge.client.event.RenderPlayerEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import net.threetag.palladium.util.BedrockModelUtil;

import java.io.Reader;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * 在客户端使用 Blockbench 导出的浩克身体模型（{@code hulk.geo.json}）与 8 套基岩版动画
 * （{@code hulk.animation.json}）渲染伽马变身形态，头部保留玩家自身的基础皮肤并施加橄榄绿滤镜。
 *
 * <p>零 Mixin 方案：在 {@link RenderPlayerEvent.Pre} 缩放整体并跳过原版双层/基础皮肤绘制，
 * 在渲染层首位插入 {@link GammaBodyLayer} 驱动骨骼动画、绘制浩克身体与绿滤镜玩家头部，
 * 并通过矩阵将动画后的各肢体位置与转角同步回 {@link PlayerModel}，使盔甲（原版、MK1）、饰品与手持物自动跟随。
 * 变身期间隐藏全部双层皮肤（外套、袖子、裤腿、帽子外层）。
 */
public final class GammaBodyClient {
    /**
     * 浩克身体基岩几何模型资源路径（已移除自带头部方块，仅保留空 head 枢轴）。
     */
    private static final ResourceLocation HULK_GEO = XGeneration.id("geo/entity/hulk.geo.json");

    /**
     * 浩克 8 套 Blockbench 动画资源路径。
     */
    private static final ResourceLocation HULK_ANIM = XGeneration.id("animations/hulk.animation.json");

    /**
     * 浩克身体贴图（1024×1024，去除了腿部与腰部内置紫裤，仅保留纯绿肌肉）。
     */
    private static final ResourceLocation BODY_TEXTURE = XGeneration.id("textures/entity/hulk_body.png");

    /**
     * 客户端按玩家记录上一 tick 的变身进度，用于 {@code partialTick} 连续插值。
     */
    private static final Map<Player, Integer> PREV_PROGRESS = new WeakHashMap<>();

    /**
     * 按玩家记录当前动画状态机与混合权重。
     */
    private static final Map<Player, AnimRuntime> ANIM_STATES = new WeakHashMap<>();

    /**
     * 按玩家记录最新渲染帧的双拳中点世界坐标与姿态角，供被举起的方块簇实时吸附到手上。
     */
    private static final Map<Player, HandAnchor> HAND_ANCHORS = new WeakHashMap<>();

    /**
     * 当前渲染线程的姿态还原栈，支持重入（如界面预览叠加世界玩家）。
     */
    private static final ThreadLocal<Deque<SavedPlayerState>> SAVED_STATES =
        ThreadLocal.withInitial(ArrayDeque::new);

    /**
     * 资源重载后缓存的浩克身体网格与动画集合。
     */
    private static volatile HulkAssets assets;

    /**
     * 预烘焙的绿滤镜玩家基础头部几何。
     */
    private static volatile ModelPart greenHead;

    /**
     * 本地玩家长按空格蓄力跳跃与长按右键蓄力拳的累计 tick 与状态。
     */
    private static int localChargeTicks;
    private static boolean localJumpHeld;
    private static boolean localCharging;
    private static boolean localPrevJumpDown;
    private static int localLeapCooldown;
    private static int localPunchChargeTicks;
    private static boolean localPunchHeld;
    private static boolean localPunchCharging;
    private static int localAttackCooldown;

    private GammaBodyClient() {
    }

    /**
     * 注册伽马客户端渲染监听器与资源重载钩子。
     *
     * @param modBus 客户端模组事件总线
     */
    public static void register(IEventBus modBus) {
        modBus.addListener(GammaBodyClient::addPlayerLayers);
        modBus.addListener(GammaBodyClient::registerReload);
        GammaPower.setClientHandler(GammaBodyClient::receiveSyncedProgress);
        GammaCombat.setClientHandler(GammaBodyClient::receiveSyncedAction);
        MinecraftForge.EVENT_BUS.addListener(EventPriority.LOWEST, GammaBodyClient::onRenderPlayerPre);
        MinecraftForge.EVENT_BUS.addListener(EventPriority.HIGHEST, GammaBodyClient::onRenderPlayerPost);
        MinecraftForge.EVENT_BUS.addListener(GammaBodyClient::onRenderArm);
        MinecraftForge.EVENT_BUS.addListener(GammaBodyClient::onClientPlayerTick);
        MinecraftForge.EVENT_BUS.addListener(GammaBodyClient::onClientTick);
        MinecraftForge.EVENT_BUS.addListener(GammaBodyClient::onAttackInput);
        MinecraftForge.EVENT_BUS.addListener(GammaBodyClient::onMovementInput);
        MinecraftForge.EVENT_BUS.addListener(GammaBodyClient::onClientLogout);
    }

    /** 供红坦克专属套装层复用当前帧的已动画浩克骨骼（与身体模型严格同 rig）。 */
    public static ModelPart currentHulkRoot() {
        return assets == null ? null : assets.root;
    }

    private static void receiveSyncedProgress(int entityId, int progress) {
        var level = Minecraft.getInstance().level;
        if (level != null && level.getEntity(entityId) instanceof Player player) {
            GammaPower.applyClientProgress(player, progress);
        }
    }

    private static void receiveSyncedAction(
        int entityId, int attackSeq, int comboStep,
        boolean charging, float charge,
        boolean punchCharging, float punchCharge, boolean chargedRelease,
        boolean holding, float throwCharge, int slamState, boolean chargeRush, boolean roaring
    ) {
        var level = Minecraft.getInstance().level;
        if (level != null && level.getEntity(entityId) instanceof Player player) {
            GammaCombat.applyClientAction(
                player, attackSeq, comboStep, charging, charge,
                punchCharging, punchCharge, chargedRelease, holding, throwCharge, slamState, chargeRush, roaring);
        }
    }

    private static void onClientLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        GammaPower.clearClientProgress();
        GammaCombat.clearClientStates();
        PREV_PROGRESS.clear();
        ANIM_STATES.clear();
        HAND_ANCHORS.clear();
        localChargeTicks = 0;
        localJumpHeld = false;
        localCharging = false;
        localPrevJumpDown = false;
        localLeapCooldown = 0;
        localPunchChargeTicks = 0;
        localPunchHeld = false;
        localPunchCharging = false;
        localAttackCooldown = 0;
    }

    private static void onAttackInput(InputEvent.InteractionKeyMappingTriggered event) {
        Minecraft mc = Minecraft.getInstance();
        Player player = mc.player;
        if (player == null || !GammaCombat.isFullyTransformed(player)) {
            return;
        }
        // 空手右键蓄力拳期间拦截原版空手右键交互（对着方块时保留方块右键交互如打开箱子/点爆伽马炸弹）。
        if (event.isUseItem() && player.getMainHandItem().isEmpty()
            && (mc.hitResult == null || mc.hitResult.getType() != HitResult.Type.BLOCK)) {
            event.setCanceled(true);
            event.setSwingHand(false);
            return;
        }
        if (!event.isAttack() || localPunchCharging) {
            return;
        }
        // 对着实体或空气时拦截原版瞬时点击攻击，统一走 ARPG 缓冲与命中帧重击逻辑；挖方块仍交由原版破坏流程。
        if (mc.hitResult == null || mc.hitResult.getType() != HitResult.Type.BLOCK) {
            event.setCanceled(true);
            event.setSwingHand(false);
            if (localAttackCooldown <= 0) {
                GammaCombat.sendClientAttack();
                localAttackCooldown = 3;
            }
        }
    }

    private static void onMovementInput(MovementInputUpdateEvent event) {
        Player player = event.getEntity();
        if (!GammaCombat.isFullyTransformed(player) || player.getAbilities().flying
            || player.isInWater() || player.isPassenger()) {
            return;
        }
        // 地面上由自定义浩克跳跃/蓄力跳接管空格键，避免原版小跳干扰；进入蓄力蹲姿后锁定移动。
        if (player.onGround() || localCharging) {
            event.getInput().jumping = false;
        }
        if (localCharging) {
            event.getInput().forwardImpulse = 0F;
            event.getInput().leftImpulse = 0F;
            event.getInput().up = false;
            event.getInput().down = false;
            event.getInput().left = false;
            event.getInput().right = false;
            event.getInput().shiftKeyDown = false;
        } else if (localPunchCharging) {
            // 蓄力拳允许慢速垫步调整方向。
            event.getInput().forwardImpulse *= 0.45F;
            event.getInput().leftImpulse *= 0.45F;
        }
    }

    private static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        if (localAttackCooldown > 0) {
            localAttackCooldown--;
        }
        if (localLeapCooldown > 0) {
            localLeapCooldown--;
        }
        Minecraft mc = Minecraft.getInstance();
        Player player = mc.player;
        if (player == null || mc.level == null) {
            return;
        }
        boolean transformed = GammaCombat.isFullyTransformed(player);
        // 支持现代 ARPG 按住左键自动衔接三段连击（非挖方块、非蓄力拳状态）。
        if (transformed && mc.screen == null && !localPunchCharging && mc.options.keyAttack.isDown()
            && (mc.hitResult == null || mc.hitResult.getType() != HitResult.Type.BLOCK)
            && localAttackCooldown <= 0) {
            GammaCombat.sendClientAttack();
            localAttackCooldown = 4;
        }

        // 右键蓄力拳（主手为空且未在蓄力跳）。
        boolean canPunch = transformed && mc.screen == null && player.getMainHandItem().isEmpty()
            && !localCharging && !player.isPassenger();
        boolean useDown = canPunch && mc.options.keyUse.isDown()
            && (localPunchHeld || mc.hitResult == null || mc.hitResult.getType() != HitResult.Type.BLOCK);
        if (useDown) {
            localPunchHeld = true;
            localPunchChargeTicks = Math.min(GammaCombat.MAX_PUNCH_CHARGE_TICKS, localPunchChargeTicks + 1);
            if (localPunchChargeTicks >= 2) {
                float punchCharge = Mth.clamp(
                    (localPunchChargeTicks - 2) / (float) (GammaCombat.MAX_PUNCH_CHARGE_TICKS - 2), 0F, 1.0F);
                boolean started = !localPunchCharging;
                localPunchCharging = true;
                GammaCombat.setLocalPunchCharging(player, true, punchCharge);
                player.displayClientMessage(GammaCombat.punchChargeText(punchCharge), true);
                if (started || localPunchChargeTicks % 3 == 0 || localPunchChargeTicks == GammaCombat.MAX_PUNCH_CHARGE_TICKS) {
                    GammaCombat.sendClientPunchCharge(true, punchCharge);
                }
            }
        } else if (localPunchHeld) {
            float punchCharge = localPunchCharging
                ? Mth.clamp((localPunchChargeTicks - 2) / (float) (GammaCombat.MAX_PUNCH_CHARGE_TICKS - 2), 0F, 1.0F)
                : 0F;
            if (canPunch && localPunchCharging) {
                GammaCombat.sendClientPunchRelease(punchCharge);
            } else if (localPunchCharging) {
                GammaCombat.sendClientPunchCharge(false, 0F);
            }
            GammaCombat.setLocalPunchCharging(player, false, 0F);
            localPunchHeld = false;
            localPunchCharging = false;
            localPunchChargeTicks = 0;
        } else if (localPunchCharging) {
            GammaCombat.setLocalPunchCharging(player, false, 0F);
            GammaCombat.sendClientPunchCharge(false, 0F);
            localPunchCharging = false;
            localPunchChargeTicks = 0;
        }

        boolean canCharge = transformed && mc.screen == null && !player.getAbilities().flying
            && !player.isInWater() && !player.isPassenger();
        boolean jumpDown = canCharge && mc.options.keyJump.isDown();
        boolean shiftDown = mc.options.keyShift.isDown() || player.isCrouching();
        boolean jumpPressed = jumpDown && !localPrevJumpDown;
        localPrevJumpDown = jumpDown;

        // 蹲下 + 空格进入蓄力超级跳；开始蓄力后只要按住空格就持续蓄力（松开 Shift 不会提前打断），松开空格发射。
        if (localJumpHeld) {
            if (jumpDown && player.onGround()) {
                localChargeTicks = Math.min(GammaCombat.MAX_CHARGE_TICKS, localChargeTicks + 1);
                float charge = Mth.clamp(
                    (localChargeTicks - 1) / (float) (GammaCombat.MAX_CHARGE_TICKS - 1), 0F, 1.0F);
                boolean started = !localCharging;
                localCharging = true;
                GammaCombat.setLocalCharging(player, true, charge);
                player.displayClientMessage(GammaCombat.chargeText(charge), true);
                if (started || localChargeTicks % 3 == 0 || localChargeTicks == GammaCombat.MAX_CHARGE_TICKS) {
                    GammaCombat.sendClientCharge(true, charge);
                }
            } else {
                float charge = localCharging
                    ? Mth.clamp((localChargeTicks - 1) / (float) (GammaCombat.MAX_CHARGE_TICKS - 1), 0F, 1.0F)
                    : 0F;
                if (canCharge && player.onGround()) {
                    GammaCombat.sendClientLeap(charge);
                    localLeapCooldown = 5;
                } else if (localCharging) {
                    GammaCombat.sendClientCharge(false, 0F);
                }
                GammaCombat.setLocalCharging(player, false, 0F);
                localJumpHeld = false;
                localCharging = false;
                localChargeTicks = 0;
            }
        } else if (canCharge && player.onGround() && localLeapCooldown <= 0 && jumpDown && shiftDown) {
            localJumpHeld = true;
            localChargeTicks = 1;
            localCharging = true;
            GammaCombat.setLocalCharging(player, true, 0F);
            player.displayClientMessage(GammaCombat.chargeText(0F), true);
            GammaCombat.sendClientCharge(true, 0F);
        } else if (canCharge && player.onGround() && localLeapCooldown <= 0 && jumpPressed) {
            // 未蹲下时单击空格立即执行浩克强化跳跃，不进入蓄力也不锁定移动。
            GammaCombat.sendClientLeap(0F);
            localLeapCooldown = 5;
        } else if (localCharging) {
            GammaCombat.setLocalCharging(player, false, 0F);
            GammaCombat.sendClientCharge(false, 0F);
            localCharging = false;
            localChargeTicks = 0;
        }
    }

    private static void registerReload(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) resources -> {
            ANIM_STATES.clear();
            GammaArmorHand.invalidate();
            loadAssets(resources);
        });
    }

    private static void loadAssets(ResourceManager resources) {
        try (Reader reader = resources.openAsReader(HULK_GEO)) {
            ModelPart baked = BedrockModelUtil
                .parseAsLayerDefinition(JsonParser.parseReader(reader).getAsJsonObject())
                .bakeRoot();
            ModelPart root = baked.getChild("root");
            ModelPart body = root.getChild("body");
            ModelPart head = body.getChild("head");
            ModelPart rightArm = body.getChild("right_arm");
            ModelPart leftArm = body.getChild("left_arm");
            ModelPart rightLeg = root.getChild("right_leg");
            ModelPart leftLeg = root.getChild("left_leg");
            PartPose[] rest = {
                root.storePose(),
                body.storePose(),
                head.storePose(),
                rightArm.storePose(),
                leftArm.storePose(),
                rightLeg.storePose(),
                leftLeg.storePose()
            };
            HulkAnimationSet animSet = HulkAnimationSet.load(resources, HULK_ANIM);
            assets = new HulkAssets(root, body, head, rightArm, leftArm, rightLeg, leftLeg, rest, animSet);
        } catch (Exception failure) {
            assets = null;
            Hulk.LOGGER.error("无法加载红坦克 Blockbench 模型 {}", HULK_GEO, failure);
        }
    }

    private static void onClientPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !event.player.level().isClientSide) {
            return;
        }
        PREV_PROGRESS.put(event.player, GammaPower.getProgress(event.player));
    }

    private static float getSmoothFactor(Player player, float partialTick) {
        int current = GammaPower.getProgress(player);
        int previous = PREV_PROGRESS.getOrDefault(player, current);
        return GammaPower.smoothFactor(Mth.lerp(partialTick, previous, current));
    }

    /** The fitted pose belongs only to this wearer in the current third-person pass. */
    public static float armorFactor(Player wearer) {
        SavedPlayerState state = SAVED_STATES.get().peek();
        return assets != null && state != null && state.wearer == wearer && state.armorReady
            ? state.factor : 0F;
    }

    private static void addPlayerLayers(EntityRenderersEvent.AddLayers event) {
        greenHead = buildGreenHead();
        loadAssets(Minecraft.getInstance().getResourceManager());
        GammaArmorHand.invalidate();
        for (String skin : event.getSkins()) {
            PlayerRenderer renderer = event.getSkin(skin);
            if (renderer == null) {
                continue;
            }
            GammaBodyLayer layer = new GammaBodyLayer(renderer);
            try {
                // 使用 SRG 字段名 f_115291_ 读取 LivingEntityRenderer.layers，确保在盔甲与饰品层前同步骨骼。
                List<RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>>> layers =
                    ObfuscationReflectionHelper.getPrivateValue(LivingEntityRenderer.class, renderer, "f_115291_");
                if (layers != null) {
                    layers.add(0, layer);
                    continue;
                }
            } catch (RuntimeException failure) {
                Hulk.LOGGER.error("无法将红坦克体型层插入玩家渲染层首位，退回追加模式", failure);
            }
            renderer.addLayer(layer);
        }
    }

    private static ModelPart buildGreenHead() {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition root = mesh.getRoot();
        root.addOrReplaceChild("green_head",
            CubeListBuilder.create().texOffs(0, 0).addBox(-4.0F, -8.0F, -4.0F, 8.0F, 8.0F, 8.0F),
            PartPose.ZERO);
        return LayerDefinition.create(mesh, 64, 64).bakeRoot().getChild("green_head");
    }

    private static void onRenderPlayerPre(RenderPlayerEvent.Pre event) {
        Player player = event.getEntity();
        if (player.isInvisible() || assets == null) {
            return;
        }
        float factor = getSmoothFactor(player, event.getPartialTick());
        if (factor <= 0.001F) {
            HAND_ANCHORS.remove(player);
            return;
        }
        PlayerModel<AbstractClientPlayer> model = event.getRenderer().getModel();
        SAVED_STATES.get().push(SavedPlayerState.capture(player, model, factor, event.getPoseStack()));

        // 模型总高 35px（2.1875 格），放大 1.20× 后为 2.625 格（1.458× 原版），精准匹配 1.46× 碰撞箱。
        float overall = Mth.lerp(factor, 1.0F, 1.20F);
        PoseStack pose = event.getPoseStack();
        pose.pushPose();
        pose.scale(overall, overall, overall);

        setAllSkipDraw(model, true);
    }

    private static void onRenderPlayerPost(RenderPlayerEvent.Post event) {
        Deque<SavedPlayerState> stack = SAVED_STATES.get();
        if (stack.isEmpty()) {
            return;
        }
        SavedPlayerState top = stack.peek();
        if (top.wearer != event.getEntity() || top.poseStack != event.getPoseStack()) {
            return;
        }
        stack.pop();
        top.restore(event.getRenderer().getModel());
        event.getPoseStack().popPose();
    }

    private static void onRenderArm(RenderArmEvent event) {
        AbstractClientPlayer player = event.getPlayer();
        float factor = getSmoothFactor(player, Minecraft.getInstance().getFrameTime());
        HulkAssets current = assets;
        if (factor <= 0.001F || current == null) {
            return;
        }
        boolean right = event.getArm() == HumanoidArm.RIGHT;
        PoseStack pose = event.getPoseStack();
        event.setCanceled(true);
        pose.pushPose();
        try {
            // 将基岩版手臂（+Z 朝前）转回第一人称 MC 手臂坐标系并居中显示。
            float scale = Mth.lerp(factor, 1.0F, 1.05F);
            pose.scale(scale, scale, scale);
            pose.mulPose(Axis.YP.rotationDegrees(180.0F));
            ModelPart arm = right ? current.rightArm : current.leftArm;
            PartPose old = arm.storePose();
            try {
                arm.setPos(0F, 2.0F, 0F);
                arm.setRotation(0F, 0F, 0F);
                arm.render(pose, event.getMultiBufferSource().getBuffer(RenderType.entityCutoutNoCull(BODY_TEXTURE)),
                    event.getPackedLight(), OverlayTexture.NO_OVERLAY);
                JuggernautSuitClient.renderFirstPersonArm(
                    pose, event.getMultiBufferSource(), event.getPackedLight(), player, right);
            } finally {
                arm.loadPose(old);
            }
            // Bedrock is +Z-forward; the actual item sleeve uses vanilla arm coordinates.
            pose.mulPose(Axis.YP.rotationDegrees(180F));
            GammaArmorHand.render(pose, event.getMultiBufferSource(), event.getPackedLight(), player, right, factor);
        } finally {
            pose.popPose();
        }
    }

    private static void setAllSkipDraw(PlayerModel<?> model, boolean skip) {
        model.head.skipDraw = skip;
        model.hat.skipDraw = skip;
        model.body.skipDraw = skip;
        model.jacket.skipDraw = skip;
        model.rightArm.skipDraw = skip;
        model.rightSleeve.skipDraw = skip;
        model.leftArm.skipDraw = skip;
        model.leftSleeve.skipDraw = skip;
        model.rightLeg.skipDraw = skip;
        model.rightPants.skipDraw = skip;
        model.leftLeg.skipDraw = skip;
        model.leftPants.skipDraw = skip;
    }

    private static void applyPoseToPart(ModelPart part, PartPose rest, float[] pos, float[] rot) {
        part.setPos(rest.x + pos[0], rest.y + pos[1], rest.z + pos[2]);
        part.setRotation(rest.xRot + rot[0], rest.yRot + rot[1], rest.zRot + rot[2]);
    }

    private static void mulPartPixels(Matrix4f mat, ModelPart part) {
        mat.translate(part.x, part.y, part.z).rotateZYX(part.zRot, part.yRot, part.xRot);
    }

    private static void syncAnchor(
        ModelPart target, Matrix4f worldMc, float factor,
        float scaleX, float scaleY, float scaleZ,
        Vector3f tmpPos, Vector3f tmpRot
    ) {
        worldMc.getTranslation(tmpPos);
        worldMc.getEulerAnglesZYX(tmpRot);
        target.x = Mth.lerp(factor, target.x, tmpPos.x);
        target.y = Mth.lerp(factor, target.y, tmpPos.y);
        target.z = Mth.lerp(factor, target.z, tmpPos.z);
        target.xRot = Mth.lerp(factor, target.xRot, tmpRot.x);
        target.yRot = Mth.lerp(factor, target.yRot, tmpRot.y);
        target.zRot = Mth.lerp(factor, target.zRot, tmpRot.z);
        target.xScale = Mth.lerp(factor, 1.0F, scaleX);
        target.yScale = Mth.lerp(factor, 1.0F, scaleY);
        target.zScale = Mth.lerp(factor, 1.0F, scaleZ);
    }

    private static float smoothStep(float edge0, float edge1, float value) {
        float x = Mth.clamp((value - edge0) / (edge1 - edge0), 0F, 1.0F);
        return x * x * (3.0F - 2.0F * x);
    }

    private static void renderMorphedVanillaPart(
        ModelPart part, PoseStack pose, VertexConsumer consumer, int light,
        float innerShrink, float alpha
    ) {
        if (!part.visible || alpha <= 0.01F) {
            return;
        }
        float oldSx = part.xScale;
        float oldSy = part.yScale;
        float oldSz = part.zScale;
        boolean oldSkip = part.skipDraw;
        try {
            part.xScale = oldSx * innerShrink;
            part.yScale = oldSy;
            part.zScale = oldSz * innerShrink;
            part.skipDraw = false;
            part.render(pose, consumer, light, OverlayTexture.NO_OVERLAY, 1.0F, 1.0F, 1.0F, alpha);
        } finally {
            part.skipDraw = oldSkip;
            part.xScale = oldSx;
            part.yScale = oldSy;
            part.zScale = oldSz;
        }
    }

    /**
     * 返回指定玩家最新一帧的实际双拳中点世界坐标与朝向。
     * 第一人称或锚点已过期（未渲染第三人称模型）时返回 {@code null}，避免方块卡在旧位置。
     */
    static HandAnchor getHandAnchor(Player player) {
        Minecraft mc = Minecraft.getInstance();
        if (player == mc.player && mc.options.getCameraType().isFirstPerson()) {
            return null;
        }
        HandAnchor anchor = HAND_ANCHORS.get(player);
        if (anchor == null || (System.nanoTime() - anchor.updatedNanos()) > 100000000L) {
            return null;
        }
        return anchor;
    }

    /**
     * 双拳实时吸附锚点（世界坐标、身体偏航角、俯仰角与更新时间戳）。
     */
    record HandAnchor(Vec3 worldPos, float yawDeg, float pitchDeg, long updatedNanos) {
    }

    /**
     * 持有已烘焙浩克骨骼网格、初始 rest 姿态与动画集的不可变资源包。
     */
    private record HulkAssets(
        ModelPart root,
        ModelPart body,
        ModelPart head,
        ModelPart rightArm,
        ModelPart leftArm,
        ModelPart rightLeg,
        ModelPart leftLeg,
        PartPose[] rest,
        HulkAnimationSet animations
    ) {
    }

    /**
     * 位于玩家渲染层链首位的伽马 Blockbench 身体与玩家绿滤镜头部绘制层。
     */
    private static final class GammaBodyLayer
        extends RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {

        private GammaBodyLayer(RenderLayerParent<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> parent) {
            super(parent);
        }

        @Override
        public void render(
            PoseStack pose, MultiBufferSource buffers, int packedLight,
            AbstractClientPlayer player, float limbSwing, float limbSwingAmount,
            float partialTick, float ageInTicks, float netHeadYaw, float headPitch
        ) {
            Deque<SavedPlayerState> stack = SAVED_STATES.get();
            HulkAssets current = assets;
            ModelPart headMesh = greenHead;
            if (stack.isEmpty() || current == null || headMesh == null || player.isInvisible()) {
                return;
            }
            SavedPlayerState state = stack.peek();
            if (state.wearer != player || state.poseStack != pose) return;
            float t = state.factor;
            PlayerModel<AbstractClientPlayer> model = getParentModel();

            // 在 Palladium preSetup(resetPoses) 与原版 setupAnim 之后捕获原始变换。
            state.capturePostAnim(model);

            // 更新并采样 Blockbench 八套动画（待机/行走/奔跑/蓄力蹲/跳跃/游泳/攻击/挖掘）。
            AnimRuntime runtime = ANIM_STATES.computeIfAbsent(player, ignored -> new AnimRuntime());
            runtime.updateAndSample(current.animations, player, limbSwingAmount, model.attackTime);

            // 将采样结果叠加至浩克骨骼 rest 姿态（按变形进度 t 由原版体型连续膨胀至完整浩克体型）。
            applyPoseToPart(current.root, current.rest[HulkAnimationSet.BONE_ROOT],
                runtime.finalPose.pos[HulkAnimationSet.BONE_ROOT], runtime.finalPose.rot[HulkAnimationSet.BONE_ROOT]);
            applyPoseToPart(current.body, current.rest[HulkAnimationSet.BONE_BODY],
                runtime.finalPose.pos[HulkAnimationSet.BONE_BODY], runtime.finalPose.rot[HulkAnimationSet.BONE_BODY]);
            applyPoseToPart(current.head, current.rest[HulkAnimationSet.BONE_HEAD],
                runtime.finalPose.pos[HulkAnimationSet.BONE_HEAD], runtime.finalPose.rot[HulkAnimationSet.BONE_HEAD]);
            applyPoseToPart(current.rightArm, current.rest[HulkAnimationSet.BONE_RIGHT_ARM],
                runtime.finalPose.pos[HulkAnimationSet.BONE_RIGHT_ARM], runtime.finalPose.rot[HulkAnimationSet.BONE_RIGHT_ARM]);
            applyPoseToPart(current.leftArm, current.rest[HulkAnimationSet.BONE_LEFT_ARM],
                runtime.finalPose.pos[HulkAnimationSet.BONE_LEFT_ARM], runtime.finalPose.rot[HulkAnimationSet.BONE_LEFT_ARM]);
            applyPoseToPart(current.rightLeg, current.rest[HulkAnimationSet.BONE_RIGHT_LEG],
                runtime.finalPose.pos[HulkAnimationSet.BONE_RIGHT_LEG], runtime.finalPose.rot[HulkAnimationSet.BONE_RIGHT_LEG]);
            applyPoseToPart(current.leftLeg, current.rest[HulkAnimationSet.BONE_LEFT_LEG],
                runtime.finalPose.pos[HulkAnimationSet.BONE_LEFT_LEG], runtime.finalPose.rot[HulkAnimationSet.BONE_LEFT_LEG]);

            // 连续变形曲线：0→0.55 原版皮肤染绿并同步膨胀；0.18→0.88 浩克肌肉体由瘦到壮半透明浮现；0.88+ 完全切换为实体浩克。
            float bodySx = Mth.lerp(t, 0.65F, 1.0F);
            float bodySy = Mth.lerp(t, 0.92F, 1.0F);
            float bodySz = Mth.lerp(t, 0.62F, 1.0F);
            float armSx = Mth.lerp(t, 0.76F, 1.0F);
            float armSy = Mth.lerp(t, 0.84F, 1.0F);
            float armSz = Mth.lerp(t, 0.70F, 1.0F);
            float legSx = Mth.lerp(t, 0.78F, 1.0F);
            float legSy = Mth.lerp(t, 0.86F, 1.0F);
            float legSz = Mth.lerp(t, 0.70F, 1.0F);

            // 浩克双臂是 body 子骨骼，需除回 body 缩放防止二次压扁；双腿独立挂在 root 下，按 t 逐渐拉开髋距。
            current.root.xScale = 1.0F;
            current.root.yScale = 1.0F;
            current.root.zScale = 1.0F;
            current.body.xScale = bodySx;
            current.body.yScale = bodySy;
            current.body.zScale = bodySz;
            current.rightArm.xScale = armSx / bodySx;
            current.rightArm.yScale = armSy / bodySy;
            current.rightArm.zScale = armSz / bodySz;
            current.leftArm.xScale = armSx / bodySx;
            current.leftArm.yScale = armSy / bodySy;
            current.leftArm.zScale = armSz / bodySz;
            current.head.xScale = 1.0F / bodySx;
            current.head.yScale = 1.0F / bodySy;
            current.head.zScale = 1.0F / bodySz;
            current.rightLeg.xScale = legSx;
            current.rightLeg.yScale = legSy;
            current.rightLeg.zScale = legSz;
            current.leftLeg.xScale = legSx;
            current.leftLeg.yScale = legSy;
            current.leftLeg.zScale = legSz;
            current.rightLeg.x = Mth.lerp(t, 1.9F, current.rightLeg.x);
            current.leftLeg.x = Mth.lerp(t, -1.9F, current.leftLeg.x);
            // 补偿浩克腿高（14px）与原版腿高（12px）的差值，保证变形与解除变形全程脚底贴地、髋肩头严丝合缝。
            current.root.y += (1.0F - legSy) * 14.0F;

            // 1. 先按变形进度把动画后的浩克骨骼矩阵转换回 MC 坐标系写入 PlayerModel（盔甲/饰品/手持物与过渡期原版皮肤共用）。
            Matrix4f rootM = new Matrix4f().rotationY(Mth.PI);
            mulPartPixels(rootM, current.root);
            Matrix4f bodyM = new Matrix4f(rootM);
            mulPartPixels(bodyM, current.body);
            // 子骨骼 head/arms 的局部偏移受 body 缩放影响，按 bodyS 同步才能让过渡期原版身体与盔甲精确贴合。
            Matrix4f headM = new Matrix4f(bodyM)
                .translate(current.head.x * bodySx, current.head.y * bodySy, current.head.z * bodySz)
                .rotateZYX(current.head.zRot, current.head.yRot, current.head.xRot);
            Matrix4f rightArmM = new Matrix4f(bodyM)
                .translate(current.rightArm.x * bodySx, current.rightArm.y * bodySy, current.rightArm.z * bodySz)
                .rotateZYX(current.rightArm.zRot, current.rightArm.yRot, current.rightArm.xRot);
            Matrix4f leftArmM = new Matrix4f(bodyM)
                .translate(current.leftArm.x * bodySx, current.leftArm.y * bodySy, current.leftArm.z * bodySz)
                .rotateZYX(current.leftArm.zRot, current.leftArm.yRot, current.leftArm.xRot);
            Matrix4f rightLegM = new Matrix4f(rootM);
            mulPartPixels(rightLegM, current.rightLeg);
            Matrix4f leftLegM = new Matrix4f(rootM);
            mulPartPixels(leftLegM, current.leftLeg);

            // 躯干枢轴位于髋部（y=14），而原版 body 枢轴位于肩顶（y=27），需沿局部 Y 轴上移 -13px。
            Matrix4f bodyAnchor = new Matrix4f(bodyM).translate(0F, -13.0F * bodySy, 0F).rotateY(Mth.PI);
            Matrix4f headAnchor = new Matrix4f(headM).rotateY(Mth.PI)
                .rotateY(netHeadYaw * Mth.DEG_TO_RAD)
                .rotateX(headPitch * Mth.DEG_TO_RAD);
            Matrix4f rightArmAnchor = new Matrix4f(rightArmM).rotateY(Mth.PI);
            Matrix4f leftArmAnchor = new Matrix4f(leftArmM).rotateY(Mth.PI);
            Matrix4f rightLegAnchor = new Matrix4f(rightLegM).rotateY(Mth.PI);
            Matrix4f leftLegAnchor = new Matrix4f(leftLegM).rotateY(Mth.PI);

            Vector3f tmpPos = new Vector3f();
            Vector3f tmpRot = new Vector3f();
            syncAnchor(model.head, headAnchor, t, 1.0F, 1.0F, 1.0F, tmpPos, tmpRot);
            syncAnchor(model.body, bodyAnchor, t, 1.34F, 1.12F, 1.48F, tmpPos, tmpRot);
            syncAnchor(model.rightArm, rightArmAnchor, t, 1.28F, 1.24F, 1.28F, tmpPos, tmpRot);
            syncAnchor(model.leftArm, leftArmAnchor, t, 1.28F, 1.24F, 1.28F, tmpPos, tmpRot);
            syncAnchor(model.rightLeg, rightLegAnchor, t, 1.28F, 1.17F, 1.30F, tmpPos, tmpRot);
            syncAnchor(model.leftLeg, leftLegAnchor, t, 1.28F, 1.17F, 1.30F, tmpPos, tmpRot);

            // 计算动画后双拳中点在世界坐标系下的真实位置（手臂枢轴到拳底 14.275px，取掌心 13.6px；矩阵不含缩放），供被举方块实时吸附。
            float fistOffsetPx = 13.6F * armSy;
            Vector3f rightFist = rightArmAnchor.transformPosition(new Vector3f(0F, fistOffsetPx, 0F));
            Vector3f leftFist = leftArmAnchor.transformPosition(new Vector3f(0F, fistOffsetPx, 0F));
            float midX = (rightFist.x + leftFist.x) * 0.5F;
            float midY = (rightFist.y + leftFist.y) * 0.5F;
            float midZ = (rightFist.z + leftFist.z) * 0.5F;
            float overall = Mth.lerp(t, 1.0F, 1.20F);
            float yawDeg = Mth.rotLerp(partialTick, player.yBodyRotO, player.yBodyRot);
            float yawRad = yawDeg * Mth.DEG_TO_RAD;
            double localUp = (24.0 - midY) / 16.0 * overall;
            double localLeft = midX / 16.0 * overall;
            double localFwd = -midZ / 16.0 * overall;
            double sinYaw = Math.sin(yawRad);
            double cosYaw = Math.cos(yawRad);
            Vec3 playerPos = player.getPosition(partialTick);
            Vec3 handWorld = new Vec3(
                playerPos.x + cosYaw * localLeft - sinYaw * localFwd,
                playerPos.y + localUp,
                playerPos.z + sinYaw * localLeft + cosYaw * localFwd
            );
            // 正 xRot 为躯干前倾，在渲染器 YP(-yawDeg) 后正 XP 旋转恰好使方块顶面向前倾倒。
            // 第一人称下仅在打开物品栏等 GUI 时会渲染玩家模型，此时跳过写入避免覆盖世界锚点。
            Minecraft mcLocal = Minecraft.getInstance();
            if (!(player == mcLocal.player && mcLocal.options.getCameraType().isFirstPerson())) {
                float bodyPitchDeg = model.body.xRot * Mth.RAD_TO_DEG;
                HAND_ANCHORS.put(player, new HandAnchor(handWorld, yawDeg, bodyPitchDeg, System.nanoTime()));
            }

            model.hat.copyFrom(model.head);
            model.jacket.copyFrom(model.body);
            model.rightSleeve.copyFrom(model.rightArm);
            model.leftSleeve.copyFrom(model.leftArm);
            model.rightPants.copyFrom(model.rightLeg);
            model.leftPants.copyFrom(model.leftLeg);
            state.armorReady = true;

            // 2. 始终不透明渲染玩家原皮基础头部；直接跟随已按 t 插值的 model.head，确保变身/变回全程头身零错位，并与头盔完全重合。
            ResourceLocation playerSkin = player.getSkinTextureLocation();
            float hulkAlpha = smoothStep(0.18F, 0.88F, t);
            float playerAlpha = 1.0F - smoothStep(0.28F, 0.84F, t);
            float outerAlpha = 1.0F - smoothStep(0.05F, 0.50F, t);

            headMesh.copyFrom(model.head);
            headMesh.xScale = 1.0F;
            headMesh.yScale = 1.0F;
            headMesh.zScale = 1.0F;
            headMesh.skipDraw = false;
            headMesh.render(pose, buffers.getBuffer(RenderType.entityCutoutNoCull(playerSkin)),
                packedLight, OverlayTexture.NO_OVERLAY);

            // 3. 过渡期（t < 0.84）继续绘制正在膨胀的原版身体与四肢，并略微内缩防止与浮现中的肌肉共面闪烁。
            if (playerAlpha > 0.01F) {
                float innerShrink = Mth.lerp(hulkAlpha, 1.0F, 0.93F);
                RenderType playerType = playerAlpha >= 0.99F
                    ? RenderType.entityCutoutNoCull(playerSkin)
                    : RenderType.entityTranslucent(playerSkin);
                VertexConsumer playerConsumer = buffers.getBuffer(playerType);
                renderMorphedVanillaPart(model.body, pose, playerConsumer, packedLight, innerShrink, playerAlpha);
                renderMorphedVanillaPart(model.rightArm, pose, playerConsumer, packedLight, innerShrink, playerAlpha);
                renderMorphedVanillaPart(model.leftArm, pose, playerConsumer, packedLight, innerShrink, playerAlpha);
                renderMorphedVanillaPart(model.rightLeg, pose, playerConsumer, packedLight, innerShrink, playerAlpha);
                renderMorphedVanillaPart(model.leftLeg, pose, playerConsumer, packedLight, innerShrink, playerAlpha);

                // 原版双层皮肤仅在变形初期短暂淡出，完整变身后完全隐藏（不保留双层皮肤）。
                if (outerAlpha > 0.02F) {
                    VertexConsumer outerConsumer = buffers.getBuffer(RenderType.entityTranslucent(playerSkin));
                    renderMorphedVanillaPart(model.hat, pose, outerConsumer, packedLight, 1.0F, outerAlpha);
                    renderMorphedVanillaPart(model.jacket, pose, outerConsumer, packedLight, innerShrink, outerAlpha);
                    renderMorphedVanillaPart(model.rightSleeve, pose, outerConsumer, packedLight, innerShrink, outerAlpha);
                    renderMorphedVanillaPart(model.leftSleeve, pose, outerConsumer, packedLight, innerShrink, outerAlpha);
                    renderMorphedVanillaPart(model.rightPants, pose, outerConsumer, packedLight, innerShrink, outerAlpha);
                    renderMorphedVanillaPart(model.leftPants, pose, outerConsumer, packedLight, innerShrink, outerAlpha);
                }
            }

            // 4. 浩克肌肉身体从玩家体内由瘦到壮平滑淡入；红坦克专属套装全程沿同一骨骼随体型无缝同步膨胀，不闪烁消失。
            pose.pushPose();
            try {
                pose.mulPose(Axis.YP.rotationDegrees(180.0F));
                if (hulkAlpha > 0.01F) {
                    RenderType bodyType = hulkAlpha >= 0.99F
                        ? RenderType.entityCutoutNoCull(BODY_TEXTURE)
                        : RenderType.entityTranslucent(BODY_TEXTURE);
                    current.root.render(pose, buffers.getBuffer(bodyType),
                        packedLight, OverlayTexture.NO_OVERLAY, 1.0F, 1.0F, 1.0F, hulkAlpha);
                }
                JuggernautSuitClient.renderTransformedSuit(
                    pose, buffers, packedLight, player, current.root, 1.0F, netHeadYaw, headPitch);
            } finally {
                pose.popPose();
            }

            // 还原浩克骨骼缩放，避免污染第一人称手臂或下一帧初始状态。
            current.body.xScale = 1.0F;
            current.body.yScale = 1.0F;
            current.body.zScale = 1.0F;
            current.rightArm.xScale = 1.0F;
            current.rightArm.yScale = 1.0F;
            current.rightArm.zScale = 1.0F;
            current.leftArm.xScale = 1.0F;
            current.leftArm.yScale = 1.0F;
            current.leftArm.zScale = 1.0F;
            current.head.xScale = 1.0F;
            current.head.yScale = 1.0F;
            current.head.zScale = 1.0F;
            current.rightLeg.xScale = 1.0F;
            current.rightLeg.yScale = 1.0F;
            current.rightLeg.zScale = 1.0F;
            current.leftLeg.xScale = 1.0F;
            current.leftLeg.yScale = 1.0F;
            current.leftLeg.zScale = 1.0F;
        }
    }

    /**
     * 单个玩家的 8 套 Blockbench 动画播放与平滑过渡控制器。
     */
    private static final class AnimRuntime {
        private static final String CLIP_IDLE = "animation.hulk.idle";
        private static final String CLIP_WALK = "animation.hulk.walk";
        private static final String CLIP_RUN = "animation.hulk.run";
        private static final String CLIP_SWIM = "animation.hulk.swim";
        private static final String CLIP_JUMP = "animation.hulk.jump";
        private static final String CLIP_CHARGE = "animation.hulk.jump_charge";
        private static final String CLIP_ATTACK = "animation.hulk.attack";
        private static final String CLIP_DIG = "animation.hulk.dig";

        private final HulkAnimationSet.Pose basePose = new HulkAnimationSet.Pose();
        private final HulkAnimationSet.Pose transitionFromPose = new HulkAnimationSet.Pose();
        private final HulkAnimationSet.Pose actionPose = new HulkAnimationSet.Pose();
        private final HulkAnimationSet.Pose finalPose = new HulkAnimationSet.Pose();

        private String currentBase = CLIP_IDLE;
        private float baseTime;
        private float crossFade = 1.0F;
        private float crossFadeSpeed = 7.0F;
        private boolean hasFinalPose;

        private int lastAttackSeq;
        private int activeComboStep;
        private float actionTime;
        private float actionWeight;
        private float punchTremorTime;
        private float crouchWeight;
        private float holdWeight;
        private float smoothThrowCharge;
        private float slamWeight;
        private float slamRootY;
        private float slamBodyX;
        private float slamArmX = 2.6F;
        private float slamArmZ = 0.16F;
        private float slamLegX;
        private float rushWeight;
        private float rushTime;
        private float roarWeight;
        private float roarTime;
        private String activeAction = "";
        private long lastNanos;

        private static float damp(float current, float target, float speed, float dt) {
            return Mth.lerp(1.0F - (float) Math.exp(-speed * dt), current, target);
        }

        private void updateAndSample(HulkAnimationSet set, AbstractClientPlayer player, float limbSwingAmount, float attackAnim) {
            if (set == null) {
                finalPose.clear();
                return;
            }
            long now = System.nanoTime();
            float dt = lastNanos == 0L ? 0.016F : (now - lastNanos) / 1000000000.0F;
            if (dt < 0.001F) {
                return;
            }
            lastNanos = now;
            dt = Math.min(0.1F, dt);

            GammaCombat.ClientActionState synced = GammaCombat.getClientState(player);
            boolean chargingLeap = synced != null && synced.charging;
            boolean flying = player.getAbilities().flying && !player.onGround();
            boolean swimming = player.isVisuallySwimming();
            boolean onGround = player.onGround();
            boolean crouching = player.isCrouching() && !chargingLeap && !flying && !swimming;
            boolean moving = limbSwingAmount > 0.045F;

            // 主状态选择：jump_charge 仅用于蹲下+空格蓄力跳；普通蹲下改为稳健 Walk/Idle 平滑叠加轻前倾。
            String target;
            if (swimming) {
                target = CLIP_SWIM;
            } else if (flying) {
                target = CLIP_IDLE;
            } else if (chargingLeap) {
                target = CLIP_CHARGE;
            } else if (!onGround && !player.isPassenger()) {
                target = CLIP_JUMP;
            } else if (player.isSprinting() && moving && !crouching) {
                target = CLIP_RUN;
            } else if (moving) {
                target = CLIP_WALK;
            } else {
                target = CLIP_IDLE;
            }

            if (!target.equals(currentBase)) {
                // 直接以当前真实混合帧作为过渡起点，避免快速切换状态时回弹跳帧。
                if (hasFinalPose) {
                    transitionFromPose.copyFrom(finalPose);
                } else {
                    set.sample(currentBase, baseTime, transitionFromPose);
                    if (CLIP_SWIM.equals(currentBase)) {
                        transitionFromPose.rot[HulkAnimationSet.BONE_ROOT][0] = 0F;
                    }
                }
                currentBase = target;
                baseTime = 0F;
                crossFade = 0F;
                crossFadeSpeed = CLIP_JUMP.equals(target) ? 9.5F
                    : CLIP_CHARGE.equals(target) ? 8.5F
                    : 6.2F;
            }
            baseTime += dt;
            crossFade = Math.min(1.0F, crossFade + dt * crossFadeSpeed);

            set.sample(currentBase, baseTime, basePose);
            // 原版 PlayerRenderer.setupRotations 已在游泳时把玩家整身放平 -90°；清零动画 root X 倾角防止叠成倒立。
            if (CLIP_SWIM.equals(currentBase)) {
                basePose.rot[HulkAnimationSet.BONE_ROOT][0] = 0F;
            }
            if (crossFade < 1.0F && hasFinalPose) {
                float w = crossFade * crossFade * (3.0F - 2.0F * crossFade);
                finalPose.copyFrom(transitionFromPose);
                finalPose.blendWith(basePose, w);
            } else {
                finalPose.copyFrom(basePose);
            }

            // 普通潜行平滑过渡（消除按下/松开 Shift 时的瞬间跳变）。
            crouchWeight = damp(crouchWeight, crouching ? 1.0F : 0F, 12.0F, dt);
            if (crouchWeight > 0.001F) {
                float cw = crouchWeight * crouchWeight * (3.0F - 2.0F * crouchWeight);
                finalPose.rot[HulkAnimationSet.BONE_BODY][0] -= 0.22F * cw;
                finalPose.rot[HulkAnimationSet.BONE_HEAD][0] += 0.16F * cw;
                finalPose.pos[HulkAnimationSet.BONE_ROOT][1] += 0.85F * cw;
            }

            // 挖掘（dig 循环）、右键蓄力拳（停驻在 attack 蓄势帧 0.15s 并用连续时间微颤）与 ARPG 三段连击。
            Minecraft mc = Minecraft.getInstance();
            boolean isMining = player == mc.player && mc.gameMode != null && mc.gameMode.isDestroying();
            boolean punchCharging = synced != null && synced.punchCharging;
            boolean newServerAttack = synced != null && synced.attackSeq != lastAttackSeq;
            if (isMining) {
                if (!CLIP_DIG.equals(activeAction)) {
                    activeAction = CLIP_DIG;
                    actionTime = 0F;
                }
                actionTime += dt;
                actionWeight = damp(actionWeight, 1.0F, 11.0F, dt);
            } else if (punchCharging) {
                activeAction = CLIP_ATTACK;
                activeComboStep = 0;
                punchTremorTime += dt;
                // 连续时间微颤替代整数 tickCount，避免 20Hz 阶梯抖动。
                actionTime = 0.15F + Mth.sin(punchTremorTime * 36.0F) * 0.011F * synced.punchCharge;
                actionWeight = damp(actionWeight, 1.0F, 14.0F, dt);
            } else if (newServerAttack) {
                lastAttackSeq = synced.attackSeq;
                activeComboStep = synced.comboStep;
                activeAction = CLIP_ATTACK;
                punchTremorTime = 0F;
                // 蓄力拳释放时直接从 0.15s 蓄势帧高速轰出，普通连击从 0.0s 起手。
                actionTime = synced.chargedRelease ? 0.15F : 0F;
                actionWeight = Math.max(actionWeight, synced.chargedRelease ? 0.90F : 0.35F);
            } else if (CLIP_ATTACK.equals(activeAction)) {
                HulkAnimationSet.Clip clip = set.getClip(CLIP_ATTACK);
                float clipLen = clip == null ? 0.85F : clip.length();
                actionTime += dt;
                if (actionTime >= clipLen) {
                    actionWeight = damp(actionWeight, 0F, 9.0F, dt);
                    if (actionWeight <= 0.01F) {
                        actionWeight = 0F;
                        activeAction = "";
                    }
                } else {
                    actionWeight = damp(actionWeight, 1.0F, 18.0F, dt);
                }
            } else {
                actionWeight = damp(actionWeight, 0F, 9.0F, dt);
                if (actionWeight <= 0.01F) {
                    actionWeight = 0F;
                    activeAction = "";
                }
            }

            boolean sampled = false;
            if (actionWeight > 0.001F && !activeAction.isEmpty()) {
                sampled = (CLIP_ATTACK.equals(activeAction) && activeComboStep == 1)
                    ? set.sampleMirrored(activeAction, actionTime, actionPose)
                    : set.sample(activeAction, actionTime, actionPose);
            }
            if (sampled) {
                float w = actionWeight * actionWeight * (3.0F - 2.0F * actionWeight);
                finalPose.blendBoneFrom(actionPose, HulkAnimationSet.BONE_BODY, w);
                finalPose.blendBoneFrom(actionPose, HulkAnimationSet.BONE_HEAD, w);
                finalPose.blendBoneFrom(actionPose, HulkAnimationSet.BONE_RIGHT_ARM, w);
                finalPose.blendBoneFrom(actionPose, HulkAnimationSet.BONE_LEFT_ARM, w);
                if (!moving && onGround && !flying && !swimming && !chargingLeap) {
                    finalPose.blendBoneFrom(actionPose, HulkAnimationSet.BONE_ROOT, w);
                    finalPose.blendBoneFrom(actionPose, HulkAnimationSet.BONE_RIGHT_LEG, w);
                    finalPose.blendBoneFrom(actionPose, HulkAnimationSet.BONE_LEFT_LEG, w);
                }
            }

            // 举起树木/方块/生物时平滑高举双臂，蓄力投掷倾角同步阻尼插值。
            int slamState = synced != null ? synced.slamState : GammaSlam.PHASE_NONE;
            boolean slamming = slamState != GammaSlam.PHASE_NONE;
            boolean rushing = synced != null && synced.chargeRush && !slamming;
            boolean roaring = synced != null && synced.roaring && !slamming && !rushing;
            boolean holding = synced != null && synced.holding && !slamming && !rushing && !roaring;
            float targetThrowCharge = synced != null ? synced.throwCharge : 0F;
            smoothThrowCharge = damp(smoothThrowCharge, targetThrowCharge, 10.0F, dt);
            holdWeight = damp(holdWeight, holding ? 1.0F : 0F, 11.0F, dt);
            if (holdWeight > 0.001F) {
                float hw = holdWeight * holdWeight * (3.0F - 2.0F * holdWeight);
                float armRaiseX = 2.82F + smoothThrowCharge * 0.44F;
                finalPose.rot[HulkAnimationSet.BONE_RIGHT_ARM][0] =
                    Mth.lerp(hw, finalPose.rot[HulkAnimationSet.BONE_RIGHT_ARM][0], armRaiseX);
                finalPose.rot[HulkAnimationSet.BONE_LEFT_ARM][0] =
                    Mth.lerp(hw, finalPose.rot[HulkAnimationSet.BONE_LEFT_ARM][0], armRaiseX);
                finalPose.rot[HulkAnimationSet.BONE_RIGHT_ARM][2] =
                    Mth.lerp(hw, finalPose.rot[HulkAnimationSet.BONE_RIGHT_ARM][2], 0.14F);
                finalPose.rot[HulkAnimationSet.BONE_LEFT_ARM][2] =
                    Mth.lerp(hw, finalPose.rot[HulkAnimationSet.BONE_LEFT_ARM][2], -0.14F);
                finalPose.rot[HulkAnimationSet.BONE_BODY][0] += hw * (0.18F * smoothThrowCharge);
            }

            // 砸地动作连续阻尼插值（阶段切换时不再瞬间跳帧），双腿协同弯曲防止脚掌陷地。
            if (slamming) {
                float targetRootY;
                float targetBodyX;
                float targetArmX;
                float targetArmZ = 0.16F;
                float targetLegX;
                float poseSpeed;
                if (slamState == GammaSlam.PHASE_WINDUP) {
                    targetRootY = 0.4F;
                    targetBodyX = 0.25F;
                    targetArmX = 3.00F;
                    targetLegX = 0.25F;
                    poseSpeed = 14.0F;
                } else if (slamState == GammaSlam.PHASE_DIVING) {
                    targetRootY = 0.5F;
                    targetBodyX = -0.78F;
                    targetArmX = 2.20F;
                    targetLegX = -0.35F;
                    poseSpeed = 16.0F;
                } else {
                    targetRootY = 1.7F;
                    targetBodyX = -0.92F;
                    targetArmX = 1.35F;
                    targetLegX = 0.52F;
                    poseSpeed = 24.0F;
                }
                if (slamWeight <= 0.01F) {
                    // 刚进入砸地时以当前实际骨骼姿态为起点，避免首帧突跳。
                    slamRootY = finalPose.pos[HulkAnimationSet.BONE_ROOT][1];
                    slamBodyX = finalPose.rot[HulkAnimationSet.BONE_BODY][0];
                    slamArmX = (finalPose.rot[HulkAnimationSet.BONE_RIGHT_ARM][0]
                        + finalPose.rot[HulkAnimationSet.BONE_LEFT_ARM][0]) * 0.5F;
                    slamArmZ = 0.16F;
                    slamLegX = (finalPose.rot[HulkAnimationSet.BONE_RIGHT_LEG][0]
                        + finalPose.rot[HulkAnimationSet.BONE_LEFT_LEG][0]) * 0.5F;
                }
                slamRootY = damp(slamRootY, targetRootY, poseSpeed, dt);
                slamBodyX = damp(slamBodyX, targetBodyX, poseSpeed, dt);
                slamArmX = damp(slamArmX, targetArmX, poseSpeed, dt);
                slamArmZ = damp(slamArmZ, targetArmZ, poseSpeed, dt);
                slamLegX = damp(slamLegX, targetLegX, poseSpeed, dt);
                slamWeight = damp(slamWeight, 1.0F, 18.0F, dt);
            } else {
                slamWeight = damp(slamWeight, 0F, 8.5F, dt);
                if (slamWeight <= 0.01F) {
                    slamWeight = 0F;
                }
            }
            if (slamWeight > 0.001F) {
                float sw = slamWeight * slamWeight * (3.0F - 2.0F * slamWeight);
                finalPose.pos[HulkAnimationSet.BONE_ROOT][1] =
                    Mth.lerp(sw, finalPose.pos[HulkAnimationSet.BONE_ROOT][1], slamRootY);
                finalPose.rot[HulkAnimationSet.BONE_BODY][0] =
                    Mth.lerp(sw, finalPose.rot[HulkAnimationSet.BONE_BODY][0], slamBodyX);
                finalPose.rot[HulkAnimationSet.BONE_RIGHT_ARM][0] =
                    Mth.lerp(sw, finalPose.rot[HulkAnimationSet.BONE_RIGHT_ARM][0], slamArmX);
                finalPose.rot[HulkAnimationSet.BONE_LEFT_ARM][0] =
                    Mth.lerp(sw, finalPose.rot[HulkAnimationSet.BONE_LEFT_ARM][0], slamArmX);
                finalPose.rot[HulkAnimationSet.BONE_RIGHT_ARM][2] =
                    Mth.lerp(sw, finalPose.rot[HulkAnimationSet.BONE_RIGHT_ARM][2], slamArmZ);
                finalPose.rot[HulkAnimationSet.BONE_LEFT_ARM][2] =
                    Mth.lerp(sw, finalPose.rot[HulkAnimationSet.BONE_LEFT_ARM][2], -slamArmZ);
                finalPose.rot[HulkAnimationSet.BONE_RIGHT_LEG][0] =
                    Mth.lerp(sw, finalPose.rot[HulkAnimationSet.BONE_RIGHT_LEG][0], slamLegX);
                finalPose.rot[HulkAnimationSet.BONE_LEFT_LEG][0] =
                    Mth.lerp(sw, finalPose.rot[HulkAnimationSet.BONE_LEFT_LEG][0], slamLegX);
            }

            // 浩克冲撞重装肩撞姿势：压低重心带踩地起伏、右肩前顶如破城锤、右臂横护胸前、左臂后甩蓄势、双腿大步猛蹬。
            if (rushing) {
                rushTime += dt;
            }
            rushWeight = damp(rushWeight, rushing ? 1.0F : 0F, rushing ? 18.0F : 7.5F, dt);
            if (rushWeight <= 0.01F && !rushing) {
                rushWeight = 0F;
                rushTime = 0F;
            }
            if (rushWeight > 0.001F) {
                float rw = rushWeight * rushWeight * (3.0F - 2.0F * rushWeight);
                float stridePhase = rushTime * 20.0F;
                float legStride = Mth.sin(stridePhase) * 0.92F;
                float stompBounce = Math.abs(Mth.sin(stridePhase)) * 0.65F;
                float bodyRoll = Mth.sin(stridePhase) * 0.06F;
                finalPose.pos[HulkAnimationSet.BONE_ROOT][1] =
                    Mth.lerp(rw, finalPose.pos[HulkAnimationSet.BONE_ROOT][1], 1.25F + stompBounce);
                finalPose.rot[HulkAnimationSet.BONE_BODY][0] =
                    Mth.lerp(rw, finalPose.rot[HulkAnimationSet.BONE_BODY][0], -0.56F);
                finalPose.rot[HulkAnimationSet.BONE_BODY][1] =
                    Mth.lerp(rw, finalPose.rot[HulkAnimationSet.BONE_BODY][1], -0.58F + bodyRoll);
                finalPose.rot[HulkAnimationSet.BONE_BODY][2] =
                    Mth.lerp(rw, finalPose.rot[HulkAnimationSet.BONE_BODY][2], -0.10F);
                finalPose.rot[HulkAnimationSet.BONE_HEAD][0] =
                    Mth.lerp(rw, finalPose.rot[HulkAnimationSet.BONE_HEAD][0], 0.34F);
                finalPose.rot[HulkAnimationSet.BONE_HEAD][1] =
                    Mth.lerp(rw, finalPose.rot[HulkAnimationSet.BONE_HEAD][1], 0.52F);
                finalPose.rot[HulkAnimationSet.BONE_RIGHT_ARM][0] =
                    Mth.lerp(rw, finalPose.rot[HulkAnimationSet.BONE_RIGHT_ARM][0], 0.88F);
                finalPose.rot[HulkAnimationSet.BONE_RIGHT_ARM][1] =
                    Mth.lerp(rw, finalPose.rot[HulkAnimationSet.BONE_RIGHT_ARM][1], -0.35F);
                finalPose.rot[HulkAnimationSet.BONE_RIGHT_ARM][2] =
                    Mth.lerp(rw, finalPose.rot[HulkAnimationSet.BONE_RIGHT_ARM][2], 0.55F);
                finalPose.rot[HulkAnimationSet.BONE_LEFT_ARM][0] =
                    Mth.lerp(rw, finalPose.rot[HulkAnimationSet.BONE_LEFT_ARM][0], -0.75F - legStride * 0.20F);
                finalPose.rot[HulkAnimationSet.BONE_LEFT_ARM][2] =
                    Mth.lerp(rw, finalPose.rot[HulkAnimationSet.BONE_LEFT_ARM][2], 0.45F);
                finalPose.rot[HulkAnimationSet.BONE_RIGHT_LEG][0] =
                    Mth.lerp(rw, finalPose.rot[HulkAnimationSet.BONE_RIGHT_LEG][0], legStride);
                finalPose.rot[HulkAnimationSet.BONE_LEFT_LEG][0] =
                    Mth.lerp(rw, finalPose.rot[HulkAnimationSet.BONE_LEFT_LEG][0], -legStride);
                finalPose.rot[HulkAnimationSet.BONE_RIGHT_LEG][2] =
                    Mth.lerp(rw, finalPose.rot[HulkAnimationSet.BONE_RIGHT_LEG][2], -0.10F);
                finalPose.rot[HulkAnimationSet.BONE_LEFT_LEG][2] =
                    Mth.lerp(rw, finalPose.rot[HulkAnimationSet.BONE_LEFT_LEG][2], 0.10F);
            }

            // 伽马怒吼姿势：挺胸后仰、双臂大张向外、仰头嘶吼并带连续高频震颤。
            if (roaring) {
                roarTime += dt;
            }
            roarWeight = damp(roarWeight, roaring ? 1.0F : 0F, roaring ? 14.0F : 7.5F, dt);
            if (roarWeight <= 0.01F && !roaring) {
                roarWeight = 0F;
                roarTime = 0F;
            }
            if (roarWeight > 0.001F) {
                float ow = roarWeight * roarWeight * (3.0F - 2.0F * roarWeight);
                float tremor = Mth.sin(roarTime * 42.0F) * 0.045F;
                finalPose.pos[HulkAnimationSet.BONE_ROOT][1] =
                    Mth.lerp(ow, finalPose.pos[HulkAnimationSet.BONE_ROOT][1], 0.45F);
                finalPose.rot[HulkAnimationSet.BONE_BODY][0] =
                    Mth.lerp(ow, finalPose.rot[HulkAnimationSet.BONE_BODY][0], 0.28F + tremor);
                finalPose.rot[HulkAnimationSet.BONE_HEAD][0] =
                    Mth.lerp(ow, finalPose.rot[HulkAnimationSet.BONE_HEAD][0], 0.38F + tremor * 1.3F);
                finalPose.rot[HulkAnimationSet.BONE_RIGHT_ARM][0] =
                    Mth.lerp(ow, finalPose.rot[HulkAnimationSet.BONE_RIGHT_ARM][0], -0.22F);
                finalPose.rot[HulkAnimationSet.BONE_LEFT_ARM][0] =
                    Mth.lerp(ow, finalPose.rot[HulkAnimationSet.BONE_LEFT_ARM][0], -0.22F);
                finalPose.rot[HulkAnimationSet.BONE_RIGHT_ARM][2] =
                    Mth.lerp(ow, finalPose.rot[HulkAnimationSet.BONE_RIGHT_ARM][2], -0.95F);
                finalPose.rot[HulkAnimationSet.BONE_LEFT_ARM][2] =
                    Mth.lerp(ow, finalPose.rot[HulkAnimationSet.BONE_LEFT_ARM][2], 0.95F);
                finalPose.rot[HulkAnimationSet.BONE_RIGHT_LEG][2] =
                    Mth.lerp(ow, finalPose.rot[HulkAnimationSet.BONE_RIGHT_LEG][2], -0.18F);
                finalPose.rot[HulkAnimationSet.BONE_LEFT_LEG][2] =
                    Mth.lerp(ow, finalPose.rot[HulkAnimationSet.BONE_LEFT_LEG][2], 0.18F);
            }
            hasFinalPose = true;
        }
    }

    /**
     * 保存单个玩家模型在伽马变形前的缩放、可见跳过标记和 {@code setupAnim} 后的位置/转角。
     */
    private static final class SavedPlayerState {
        private final Player wearer;
        private final float factor;
        private final PoseStack poseStack;
        private boolean armorReady;
        private final PartSnapshot[] snapshots = new PartSnapshot[12];
        private boolean capturedPostAnim;

        private SavedPlayerState(Player wearer, float factor, PoseStack poseStack) {
            this.wearer = wearer;
            this.factor = factor;
            this.poseStack = poseStack;
        }

        private static SavedPlayerState capture(Player wearer, PlayerModel<?> model, float factor, PoseStack poseStack) {
            SavedPlayerState state = new SavedPlayerState(wearer, factor, poseStack);
            ModelPart[] parts = collectParts(model);
            for (int i = 0; i < parts.length; i++) {
                ModelPart p = parts[i];
                state.snapshots[i] = new PartSnapshot(
                    p.skipDraw, p.xScale, p.yScale, p.zScale, p.x, p.y, p.z, p.xRot, p.yRot, p.zRot);
            }
            return state;
        }

        private void capturePostAnim(PlayerModel<?> model) {
            ModelPart[] parts = collectParts(model);
            for (int i = 0; i < parts.length; i++) {
                ModelPart p = parts[i];
                PartSnapshot old = snapshots[i];
                snapshots[i] = new PartSnapshot(
                    old.skipDraw, old.xScale, old.yScale, old.zScale, p.x, p.y, p.z, p.xRot, p.yRot, p.zRot);
            }
            capturedPostAnim = true;
        }

        private void restore(PlayerModel<?> model) {
            ModelPart[] parts = collectParts(model);
            for (int i = 0; i < parts.length; i++) {
                ModelPart p = parts[i];
                PartSnapshot s = snapshots[i];
                p.skipDraw = s.skipDraw;
                p.xScale = s.xScale;
                p.yScale = s.yScale;
                p.zScale = s.zScale;
                if (capturedPostAnim) {
                    p.x = s.x;
                    p.y = s.y;
                    p.z = s.z;
                    p.xRot = s.xRot;
                    p.yRot = s.yRot;
                    p.zRot = s.zRot;
                }
            }
        }

        private static ModelPart[] collectParts(PlayerModel<?> m) {
            return new ModelPart[] {
                m.head, m.hat, m.body, m.jacket,
                m.rightArm, m.rightSleeve, m.leftArm, m.leftSleeve,
                m.rightLeg, m.rightPants, m.leftLeg, m.leftPants
            };
        }
    }

    /**
     * 单个 {@link ModelPart} 的可恢复状态快照。
     */
    private record PartSnapshot(
        boolean skipDraw, float xScale, float yScale, float zScale,
        float x, float y, float z, float xRot, float yRot, float zRot
    ) {
    }
}
