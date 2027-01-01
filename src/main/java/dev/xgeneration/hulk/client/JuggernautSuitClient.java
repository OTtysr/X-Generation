package dev.xgeneration.hulk.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import dev.xgeneration.hulk.GammaPower;
import dev.xgeneration.hulk.Hulk;
import dev.xgeneration.hulk.JuggernautSuits;
import java.io.Reader;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.minecraftforge.eventbus.api.IEventBus;
import net.threetag.palladium.util.BedrockModelUtil;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * 两套红坦克专属 Blockbench 套装的客户端渲染。
 *
 * <p>未变身时：按常规玩家体型把各骨骼分支翻回 MC 朝向并重新缩放锚定到原版人形盔甲槽位，由 Forge
 * {@code HumanoidArmorLayer} 正常绘制。
 * 已变身时：直接在 {@link GammaBodyClient} 绘制浩克肌肉的同一矩阵栈与同一动画帧骨骼缩放下，
 * 通过完整骨骼树 {@code rig.root.render} 绘制对应槽位（并同步玩家头部水平/俯仰转角），
 * 使头盔、胸甲、双袖、护腿与靴子与红坦克身体严丝合缝且支持两套混搭。</p>
 */
public final class JuggernautSuitClient {
    private static final Map<JuggernautSuits.Style, SuitRig> RIGS =
        new EnumMap<>(JuggernautSuits.Style.class);
    private static final Map<JuggernautSuits.Style, Map<EquipmentSlot, HumanoidModel<?>>> ARMOR_MODELS =
        new EnumMap<>(JuggernautSuits.Style.class);
    private static final HumanoidModel<LivingEntity> EMPTY_MODEL = emptyModel();

    private JuggernautSuitClient() {
    }

    public static void register(IEventBus modBus) {
        modBus.addListener(JuggernautSuitClient::registerReload);
        modBus.addListener(JuggernautSuitClient::preloadOnLayers);
    }

    public static ResourceLocation texture(JuggernautSuits.Style style) {
        return XGeneration.id("textures/entity/juggernaut/" + style.key + ".png");
    }

    private static ResourceLocation geo(JuggernautSuits.Style style) {
        return XGeneration.id("geo/armor/juggernaut/" + style.key + ".geo.json");
    }

    public static IClientItemExtensions extension() {
        return new IClientItemExtensions() {
            @Override
            public HumanoidModel<?> getHumanoidArmorModel(LivingEntity wearer, ItemStack stack,
                                                           EquipmentSlot slot, HumanoidModel<?> original) {
                if (!(stack.getItem() instanceof JuggernautSuits.Piece piece)) return original;
                if (wearer instanceof Player player) {
                    // 已进入红坦克变身：由 GammaBodyClient 在同一骨骼帧内绘制，通用盔甲层不再重复绘制。
                    if (GammaPower.getProgress(player) > 0) return EMPTY_MODEL;
                    // 护腿模型已经包含完整腿部（含靴子），两者同时穿戴时靴子槽不再重复叠加。
                    if (slot == EquipmentSlot.FEET
                        && wearer.getItemBySlot(EquipmentSlot.LEGS).getItem() instanceof JuggernautSuits.Piece) {
                        return EMPTY_MODEL;
                    }
                }
                Map<EquipmentSlot, HumanoidModel<?>> models = ARMOR_MODELS.get(piece.style);
                return models == null ? original : models.getOrDefault(slot, EMPTY_MODEL);
            }
        };
    }

    /**
     * 在红坦克变身渲染的同一 {@code YP(180)} 姿态栈下，沿完整骨骼层级绘制已装备的红坦克套装部件。
     * 由 {@link GammaBodyClient} 在绘制完 {@code hulkRoot} 后、重置过渡缩放前立即调用。
     */
    static void renderTransformedSuit(PoseStack pose, MultiBufferSource buffers, int packedLight,
                                      AbstractClientPlayer player, ModelPart hulkRoot,
                                      float alpha, float netHeadYaw, float headPitch) {
        if (player.isInvisible() || alpha <= 0.01F || hulkRoot == null) return;
        for (JuggernautSuits.Style style : JuggernautSuits.Style.values()) {
            boolean helmet = styleAt(player, EquipmentSlot.HEAD) == style;
            boolean chest = styleAt(player, EquipmentSlot.CHEST) == style;
            boolean legs = styleAt(player, EquipmentSlot.LEGS) == style;
            boolean boots = styleAt(player, EquipmentSlot.FEET) == style;
            if (!helmet && !chest && !legs && !boots) continue;
            SuitRig rig = RIGS.get(style);
            if (rig == null) continue;

            rig.copyPosesFrom(hulkRoot);
            // 同步玩家视线头部转角（位于 YP(180) 后的基岩 +Z 朝前坐标系：yaw 同号，pitch 反号）。
            rig.head.yRot += netHeadYaw * Mth.DEG_TO_RAD;
            rig.head.xRot -= headPitch * Mth.DEG_TO_RAD;

            rig.helmet.visible = helmet;
            rig.tunicBody.visible = chest;
            rig.tunicRightArm.visible = chest;
            rig.tunicLeftArm.visible = chest;
            rig.pantsBody.visible = legs;
            rig.pantsRightLeg.visible = legs || boots;
            rig.pantsLeftLeg.visible = legs || boots;

            RenderType renderType = alpha >= 0.99F
                ? RenderType.entityCutoutNoCull(texture(style))
                : RenderType.entityTranslucent(texture(style));
            VertexConsumer consumer = buffers.getBuffer(renderType);
            rig.root.render(pose, consumer, packedLight, OverlayTexture.NO_OVERLAY, 1.0F, 1.0F, 1.0F, alpha);
        }
    }

    /** 变身状态下第一人称空手绘制红坦克胸甲袖筒（与浩克第一人称手臂共用同一坐标系与枢轴）。 */
    static void renderFirstPersonArm(PoseStack pose, MultiBufferSource buffers, int packedLight,
                                     AbstractClientPlayer player, boolean right) {
        if (player.isInvisible()) return;
        JuggernautSuits.Style style = styleAt(player, EquipmentSlot.CHEST);
        if (style == null) return;
        SuitRig rig = RIGS.get(style);
        if (rig == null) return;
        ModelPart arm = right ? rig.rightArm : rig.leftArm;
        ModelPart sleeve = right ? rig.tunicRightArm : rig.tunicLeftArm;
        PartPose old = arm.storePose();
        boolean oldVis = sleeve.visible;
        try {
            arm.setPos(0.0F, 2.0F, 0.0F);
            arm.setRotation(0.0F, 0.0F, 0.0F);
            arm.xScale = 1.0F;
            arm.yScale = 1.0F;
            arm.zScale = 1.0F;
            sleeve.visible = true;
            arm.render(pose, buffers.getBuffer(RenderType.entityCutoutNoCull(texture(style))),
                packedLight, OverlayTexture.NO_OVERLAY);
        } finally {
            arm.loadPose(old);
            sleeve.visible = oldVis;
        }
    }

    private static JuggernautSuits.Style styleAt(Player player, EquipmentSlot slot) {
        ItemStack stack = player.getItemBySlot(slot);
        return stack.getItem() instanceof JuggernautSuits.Piece piece ? piece.style : null;
    }

    private static void registerReload(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) JuggernautSuitClient::reload);
    }

    private static void preloadOnLayers(EntityRenderersEvent.AddLayers event) {
        reload(Minecraft.getInstance().getResourceManager());
    }

    private static void reload(ResourceManager resources) {
        RIGS.clear();
        ARMOR_MODELS.clear();
        for (JuggernautSuits.Style style : JuggernautSuits.Style.values()) {
            try (Reader reader = resources.openAsReader(geo(style))) {
                JsonObject geoJson = JsonParser.parseReader(reader).getAsJsonObject();
                ModelPart baked = BedrockModelUtil.parseAsLayerDefinition(geoJson).bakeRoot();
                RIGS.put(style, SuitRig.from(baked));
                Map<EquipmentSlot, HumanoidModel<?>> models = new EnumMap<>(EquipmentSlot.class);
                for (EquipmentSlot slot : List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST,
                                                  EquipmentSlot.LEGS, EquipmentSlot.FEET)) {
                    models.put(slot, buildFittedModel(geoJson, slot));
                }
                ARMOR_MODELS.put(style, models);
            } catch (Exception failure) {
                Hulk.LOGGER.error("无法加载红坦克套装模型 {}", geo(style), failure);
            }
        }
    }

    private static ModelPart empty() {
        return new ModelPart(List.of(), Map.of());
    }

    private static HumanoidModel<LivingEntity> emptyModel() {
        Map<String, ModelPart> parts = Map.ofEntries(
            Map.entry("head", empty()), Map.entry("hat", empty()),
            Map.entry("body", empty()), Map.entry("jacket", empty()),
            Map.entry("right_arm", empty()), Map.entry("right_sleeve", empty()),
            Map.entry("left_arm", empty()), Map.entry("left_sleeve", empty()),
            Map.entry("right_leg", empty()), Map.entry("right_pants", empty()),
            Map.entry("left_leg", empty()), Map.entry("left_pants", empty())
        );
        return new HumanoidModel<>(new ModelPart(List.of(), parts));
    }

    private static HumanoidModel<AbstractClientPlayer> buildFittedModel(JsonObject geoJson, EquipmentSlot slot) {
        ModelPart baked = BedrockModelUtil.parseAsLayerDefinition(geoJson).bakeRoot();
        ModelPart root = baked.getChild("root");
        ModelPart body = root.getChild("body");
        ModelPart head = body.getChild("head");
        ModelPart rightArm = body.getChild("right_arm");
        ModelPart leftArm = body.getChild("left_arm");
        ModelPart rightLeg = root.getChild("right_leg");
        ModelPart leftLeg = root.getChild("left_leg");

        Map<String, ModelPart> parts = new HashMap<>();
        parts.put("head", empty());
        parts.put("hat", empty());
        parts.put("body", empty());
        parts.put("right_arm", empty());
        parts.put("left_arm", empty());
        parts.put("right_leg", empty());
        parts.put("left_leg", empty());

        // 基岩源模型正面为 +Z，原版人形盔甲正面为 -Z；经 wrapFlipped 绕 Y 旋转 180° 后落入正确朝向与左右侧。
        switch (slot) {
            case HEAD -> parts.put("head", wrapFlipped(fit(head.getChild("helmet_head"),
                -5.6F, -9.8F, -5.6F, 5.6F, 1.0F, 5.6F)));
            case CHEST -> {
                parts.put("body", wrapFlipped(fit(body.getChild("tunic_body"),
                    -4.7F, -0.4F, -2.7F, 4.7F, 12.3F, 2.7F)));
                parts.put("right_arm", wrapFlipped(fit(rightArm.getChild("tunic_right_arm"),
                    -1.3F, -2.5F, -2.5F, 3.3F, 10.5F, 2.5F)));
                parts.put("left_arm", wrapFlipped(fit(leftArm.getChild("tunic_left_arm"),
                    -3.3F, -2.5F, -2.5F, 1.3F, 10.5F, 2.5F)));
            }
            case LEGS -> {
                parts.put("body", wrapFlipped(fit(body.getChild("pants_body"),
                    -4.6F, 7.8F, -2.6F, 4.6F, 12.5F, 2.6F)));
                parts.put("right_leg", wrapFlipped(fit(rightLeg.getChild("pants_right_leg"),
                    -2.2F, -0.3F, -2.2F, 2.2F, 12.4F, 2.2F)));
                parts.put("left_leg", wrapFlipped(fit(leftLeg.getChild("pants_left_leg"),
                    -2.2F, -0.3F, -2.2F, 2.2F, 12.4F, 2.2F)));
            }
            case FEET -> {
                parts.put("right_leg", wrapFlipped(fit(rightLeg.getChild("pants_right_leg"),
                    -2.2F, -0.3F, -2.2F, 2.2F, 12.4F, 2.2F)));
                parts.put("left_leg", wrapFlipped(fit(leftLeg.getChild("pants_left_leg"),
                    -2.2F, -0.3F, -2.2F, 2.2F, 12.4F, 2.2F)));
            }
            default -> {
            }
        }
        return new HumanoidModel<>(new ModelPart(List.of(), parts));
    }

    private static ModelPart wrapFlipped(ModelPart artwork) {
        ModelPart flipped = new ModelPart(List.of(), Map.of("mesh", artwork));
        flipped.yRot = Mth.PI;
        return new ModelPart(List.of(), Map.of("artwork", flipped));
    }

    private record Bounds(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {}

    /** 在部件自身局部空间（像素单位）测量其包含旋转子骨在内的实际包围盒。 */
    private static Bounds measure(ModelPart part) {
        part.x = 0; part.y = 0; part.z = 0;
        part.xRot = 0; part.yRot = 0; part.zRot = 0;
        part.xScale = 1; part.yScale = 1; part.zScale = 1;
        float[] mm = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE,
                      -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
        part.visit(new PoseStack(), (pose, path, index, cube) -> {
            Matrix4f matrix = pose.pose();
            for (int i = 0; i < 8; i++) {
                float px = ((i & 1) == 0 ? cube.minX : cube.maxX) / 16.0F;
                float py = ((i & 2) == 0 ? cube.minY : cube.maxY) / 16.0F;
                float pz = ((i & 4) == 0 ? cube.minZ : cube.maxZ) / 16.0F;
                Vector3f p = matrix.transformPosition(new Vector3f(px, py, pz));
                float x = p.x * 16.0F, y = p.y * 16.0F, z = p.z * 16.0F;
                mm[0] = Math.min(mm[0], x); mm[1] = Math.min(mm[1], y); mm[2] = Math.min(mm[2], z);
                mm[3] = Math.max(mm[3], x); mm[4] = Math.max(mm[4], y); mm[5] = Math.max(mm[5], z);
            }
        });
        return new Bounds(mm[0], mm[1], mm[2], mm[3], mm[4], mm[5]);
    }

    /** 把骨骼分支的几何包围盒按比例映射到目标原版槽位包围盒。 */
    private static ModelPart fit(ModelPart leaf, float tminX, float tminY, float tminZ,
                                 float tmaxX, float tmaxY, float tmaxZ) {
        Bounds b = measure(leaf);
        float sx = (tmaxX - tminX) / Math.max(b.maxX - b.minX, 1e-3F);
        float sy = (tmaxY - tminY) / Math.max(b.maxY - b.minY, 1e-3F);
        float sz = (tmaxZ - tminZ) / Math.max(b.maxZ - b.minZ, 1e-3F);
        leaf.xScale = sx; leaf.yScale = sy; leaf.zScale = sz;
        leaf.x = tminX - b.minX * sx;
        leaf.y = tminY - b.minY * sy;
        leaf.z = tminZ - b.minZ * sz;
        return leaf;
    }

    private static void copyPose(ModelPart dst, ModelPart src) {
        dst.x = src.x; dst.y = src.y; dst.z = src.z;
        dst.xRot = src.xRot; dst.yRot = src.yRot; dst.zRot = src.zRot;
        dst.xScale = src.xScale; dst.yScale = src.yScale; dst.zScale = src.zScale;
        dst.visible = src.visible; dst.skipDraw = src.skipDraw;
    }

    private static final class SuitRig {
        final ModelPart root, body, head, rightArm, leftArm, rightLeg, leftLeg;
        final ModelPart helmet, tunicBody, tunicRightArm, tunicLeftArm, pantsBody, pantsRightLeg, pantsLeftLeg;

        private SuitRig(ModelPart baked) {
            root = baked.getChild("root");
            body = root.getChild("body");
            head = body.getChild("head");
            rightArm = body.getChild("right_arm");
            leftArm = body.getChild("left_arm");
            rightLeg = root.getChild("right_leg");
            leftLeg = root.getChild("left_leg");
            helmet = head.getChild("helmet_head");
            tunicBody = body.getChild("tunic_body");
            pantsBody = body.getChild("pants_body");
            tunicRightArm = rightArm.getChild("tunic_right_arm");
            tunicLeftArm = leftArm.getChild("tunic_left_arm");
            pantsRightLeg = rightLeg.getChild("pants_right_leg");
            pantsLeftLeg = leftLeg.getChild("pants_left_leg");
        }

        static SuitRig from(ModelPart baked) {
            return new SuitRig(baked);
        }

        void copyPosesFrom(ModelPart hulkRoot) {
            ModelPart hulkBody = hulkRoot.getChild("body");
            copyPose(root, hulkRoot);
            copyPose(body, hulkBody);
            copyPose(head, hulkBody.getChild("head"));
            copyPose(rightArm, hulkBody.getChild("right_arm"));
            copyPose(leftArm, hulkBody.getChild("left_arm"));
            copyPose(rightLeg, hulkRoot.getChild("right_leg"));
            copyPose(leftLeg, hulkRoot.getChild("left_leg"));
        }
    }
}
