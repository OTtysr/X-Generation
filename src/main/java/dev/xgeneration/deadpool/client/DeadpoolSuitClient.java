package dev.xgeneration.deadpool.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.logging.LogUtils;
import dev.xgeneration.XGeneration;
import dev.xgeneration.deadpool.Deadpool;
import dev.xgeneration.deadpool.DeadpoolRackLayout;
import dev.xgeneration.deadpool.DeadpoolSuits;
import java.io.Reader;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.util.Mth;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.util.BedrockModelUtil;

/** Per-face Blockbench geometry and 64px atlas for the Deadpool MCU tactical suit.
 * ModelPart wrappers keep Forge's normal armor pose, glint, light, slot masking and skin intact. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class DeadpoolSuitClient {
    private record Fit(DeadpoolSuits.Style style, EquipmentSlot slot, boolean slim) {}
    private static final Map<DeadpoolSuits.Style, LayerDefinition> LAYERS = new EnumMap<>(DeadpoolSuits.Style.class);
    private static final Map<Fit, SuitModel> ARMOR = new HashMap<>(), HANDS = new HashMap<>();
    /** 单个战衣 3D 立体配件（如眼罩、腰带扣、肩甲、腿包、靴扣）及其在肢体体素网格中的锚点坐标。 */
    public record SuitAccessory(ModelPart part, int ix, int iy, int iz) {}

    /** 挂架默认双刀复用的战衣身体几何缓存（独立于盔甲 SuitModel，避免共享可见性状态）。 */
    private static final Map<DeadpoolSuits.Style, ModelPart> RACK_BODIES = new EnumMap<>(DeadpoolSuits.Style.class);
    private static final Map<Deadpool.Limb, List<SuitAccessory>> SUIT_ACCESSORIES = new EnumMap<>(Deadpool.Limb.class);
    private static final Map<Deadpool.Limb, List<SuitAccessory>> BOOT_ACCESSORIES = new EnumMap<>(Deadpool.Limb.class);

    private DeadpoolSuitClient() {}

    private static boolean slim(Entity wearer) {
        return wearer instanceof AbstractClientPlayer player && "slim".equals(player.getModelName());
    }

    public static ResourceLocation texture(DeadpoolSuits.Style style, Entity wearer, EquipmentSlot slot) {
        return XGeneration.id("textures/entity/deadpool/suits/" + style.key + ".png");
    }

    @SubscribeEvent public static void registerReload(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) DeadpoolSuitClient::reload);
    }

    private static void reload(ResourceManager manager) {
        LAYERS.clear();
        ARMOR.clear();
        HANDS.clear();
        RACK_BODIES.clear();
        SUIT_ACCESSORIES.clear();
        BOOT_ACCESSORIES.clear();
        DeadpoolVoxelBody.invalidateSkeleton();
        for (var style : DeadpoolSuits.Style.values()) {
            var file = XGeneration.id("geo/armor/deadpool/" + style.key + ".geo.json");
            try (Reader reader = manager.openAsReader(file)) {
                JsonObject geo = JsonParser.parseReader(reader).getAsJsonObject();
                adaptCoordinates(geo);
                LayerDefinition layer = BedrockModelUtil.parseAsLayerDefinition(geo);
                // Fail at reload, not on the world render thread, for bad/missing pack bone names.
                var test = layer.bakeRoot();
                test.getChild("head");
                var body = test.getChild("body");
                body.getChild("katana_right");
                body.getChild("katana_left");
                test.getChild("right_arm"); test.getChild("left_arm");
                test.getChild("right_leg").getChild("right_boot");
                test.getChild("left_leg").getChild("left_boot");
                if (manager.getResource(texture(style, null, null)).isEmpty())
                    throw new IllegalArgumentException("Missing suit atlas");
                LAYERS.put(style, layer);
                if (style == DeadpoolSuits.Style.MCU) {
                    buildAccessories(geo);
                }
            } catch (RuntimeException | java.io.IOException ex) {
                LogUtils.getLogger().error("Cannot load Deadpool suit {}", file, ex);
            }
        }
    }

    /** 供真体素损毁肢体查询 MCU 战衣对应部位的 3D 立体配件（按体素完整度逐个保留或随缺块消失）。 */
    public static List<SuitAccessory> accessoriesFor(Deadpool.Limb limb, boolean includeBoots) {
        List<SuitAccessory> base = SUIT_ACCESSORIES.getOrDefault(limb, List.of());
        if (!includeBoots) return base;
        List<SuitAccessory> boots = BOOT_ACCESSORIES.getOrDefault(limb, List.of());
        if (boots.isEmpty()) return base;
        List<SuitAccessory> combined = new ArrayList<>(base.size() + boots.size());
        combined.addAll(base);
        combined.addAll(boots);
        return combined;
    }

    private static void buildAccessories(JsonObject adaptedGeo) {
        JsonObject geom = adaptedGeo.getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject();
        JsonObject desc = geom.getAsJsonObject("description");
        for (JsonElement e : geom.getAsJsonArray("bones")) {
            JsonObject bone = e.getAsJsonObject();
            String name = bone.get("name").getAsString();
            if (!bone.has("cubes")) continue;
            boolean boot = "right_boot".equals(name) || "left_boot".equals(name);
            Deadpool.Limb limb = switch (name) {
                case "head" -> Deadpool.Limb.HEAD;
                case "body" -> Deadpool.Limb.TORSO;
                case "right_arm" -> Deadpool.Limb.RIGHT_ARM;
                case "left_arm" -> Deadpool.Limb.LEFT_ARM;
                case "right_leg", "right_boot" -> Deadpool.Limb.RIGHT_LEG;
                case "left_leg", "left_boot" -> Deadpool.Limb.LEFT_LEG;
                default -> null;
            };
            if (limb == null) continue;
            JsonArray cubes = bone.getAsJsonArray("cubes");
            int start = boot ? 0 : 1; // 跳过 cubes[0]（基础整块肢体），只拆分立体配件
            if (cubes.size() <= start) continue;
            List<SuitAccessory> list = (boot ? BOOT_ACCESSORIES : SUIT_ACCESSORIES)
                .computeIfAbsent(limb, k -> new ArrayList<>());
            JsonArray pivot = bone.getAsJsonArray("pivot");
            float px = pivot.get(0).getAsFloat(), py = pivot.get(1).getAsFloat(), pz = pivot.get(2).getAsFloat();
            for (int i = start; i < cubes.size(); i++) {
                JsonObject cube = cubes.get(i).getAsJsonObject();
                JsonObject singleBone = new JsonObject();
                singleBone.addProperty("name", "piece");
                singleBone.add("pivot", pivot.deepCopy());
                if (bone.has("rotation")) singleBone.add("rotation", bone.get("rotation").deepCopy());
                JsonArray singleCubes = new JsonArray();
                singleCubes.add(cube.deepCopy());
                singleBone.add("cubes", singleCubes);

                JsonObject singleGeom = new JsonObject();
                singleGeom.add("description", desc.deepCopy());
                JsonArray bonesArr = new JsonArray();
                bonesArr.add(singleBone);
                singleGeom.add("bones", bonesArr);
                JsonObject rootObj = new JsonObject();
                rootObj.addProperty("format_version", "1.12.0");
                JsonArray geomArr = new JsonArray();
                geomArr.add(singleGeom);
                rootObj.add("minecraft:geometry", geomArr);

                ModelPart baked = BedrockModelUtil.parseAsLayerDefinition(rootObj).bakeRoot().getChild("piece");
                // 还原与 SuitModel.bake 相同的局部偏移和缩放，使附件零错位贴合损毁后的战衣体素。
                ModelPart wrapped = wrapAccessory(baked, limb, boot);
                int[] anchorVoxel = cubeAnchorVoxel(limb, px, py, pz, cube);
                list.add(new SuitAccessory(wrapped, anchorVoxel[0], anchorVoxel[1], anchorVoxel[2]));
            }
        }
    }

    private static ModelPart wrapAccessory(ModelPart piece, Deadpool.Limb limb, boolean boot) {
        if (boot) return anchor(piece, 1.075f, 1.026f, 1.08f, 0, 6);
        return switch (limb) {
            case HEAD -> anchor(piece, 1.035f, 1.02f, 1.035f, 0, -4);
            case TORSO -> anchor(piece, 1.027f, 1.015f, 1.04f, 0, 6);
            case RIGHT_ARM -> {
                ModelPart w = anchor(piece, 1.043f, 1.015f, 1.043f, 0, 4);
                piece.x = -1.0f;
                yield w;
            }
            case LEFT_ARM -> {
                ModelPart w = anchor(piece, 1.043f, 1.015f, 1.043f, 0, 4);
                piece.x = 1.0f;
                yield w;
            }
            case RIGHT_LEG, LEFT_LEG -> anchor(piece, 1.045f, 1.015f, 1.045f, 0, 6);
        };
    }

    private static int[] cubeAnchorVoxel(Deadpool.Limb limb, float px, float py, float pz, JsonObject cube) {
        JsonArray orig = cube.getAsJsonArray("origin");
        JsonArray size = cube.getAsJsonArray("size");
        // 基岩坐标转肢体局部像素坐标：localX = cx - px (+臂偏移), localY = py - cy, localZ = cz - pz。
        float cx = orig.get(0).getAsFloat() + size.get(0).getAsFloat() * 0.5f;
        float cy = orig.get(1).getAsFloat() + size.get(1).getAsFloat() * 0.5f;
        float cz = orig.get(2).getAsFloat() + size.get(2).getAsFloat() * 0.5f;
        float lx = cx - px + (limb == Deadpool.Limb.RIGHT_ARM ? -1.0f : (limb == Deadpool.Limb.LEFT_ARM ? 1.0f : 0.0f));
        float ly = py - cy;
        float lz = cz - pz;
        return switch (limb) {
            case HEAD -> new int[]{Mth.clamp((int) Math.floor(lx + 4f), 0, 7),
                Mth.clamp((int) Math.floor(ly + 8f), 0, 7), Mth.clamp((int) Math.floor(lz + 4f), 0, 7)};
            case TORSO -> new int[]{Mth.clamp((int) Math.floor(lx + 4f), 0, 7),
                Mth.clamp((int) Math.floor(ly), 0, 11), Mth.clamp((int) Math.floor(lz + 2f), 0, 3)};
            case RIGHT_ARM -> new int[]{Mth.clamp((int) Math.floor(lx + 3f), 0, 3),
                Mth.clamp((int) Math.floor(ly + 2f), 0, 11), Mth.clamp((int) Math.floor(lz + 2f), 0, 3)};
            case LEFT_ARM -> new int[]{Mth.clamp((int) Math.floor(lx + 1f), 0, 3),
                Mth.clamp((int) Math.floor(ly + 2f), 0, 11), Mth.clamp((int) Math.floor(lz + 2f), 0, 3)};
            case RIGHT_LEG, LEFT_LEG -> new int[]{Mth.clamp((int) Math.floor(lx + 2f), 0, 3),
                Mth.clamp((int) Math.floor(ly), 0, 11), Mth.clamp((int) Math.floor(lz + 2f), 0, 3)};
        };
    }

    private static void set(JsonArray a, int i, float x) {
        a.set(i, new com.google.gson.JsonPrimitive(x));
    }

    private static void reverse(JsonObject o, String key, int index) {
        if (o.has(key)) {
            JsonArray a = o.getAsJsonArray(key);
            set(a, index, -a.get(index).getAsFloat());
        }
    }

    private static void adaptCoordinates(JsonObject geo) {
        var bones = geo.getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject().getAsJsonArray("bones");
        for (JsonElement e : bones) {
            JsonObject b = e.getAsJsonObject();
            // The source is authored facing +Z; mirror X/Z around the native player frame.
            // Palladium's builder already converts Y, not X. Restore the native right-arm frame -X.
            reverse(b, "pivot", 0);
            reverse(b, "rotation", 1); reverse(b, "rotation", 2);
            if (!b.has("cubes")) continue;
            for (JsonElement entry : b.getAsJsonArray("cubes")) {
                JsonObject c = entry.getAsJsonObject();
                var orig = c.getAsJsonArray("origin");
                set(orig, 0, -orig.get(0).getAsFloat() - c.getAsJsonArray("size").get(0).getAsFloat());
                reverse(c, "pivot", 0);
                reverse(c, "rotation", 1); reverse(c, "rotation", 2);
            }
        }
    }

    public static IClientItemExtensions extension() {
        return new IClientItemExtensions() {
            @Override public HumanoidModel<?> getHumanoidArmorModel(LivingEntity wearer, ItemStack stack,
                                                                      EquipmentSlot slot, HumanoidModel<?> original) {
                // Forge calls Item.initializeClient inside super(), before Piece fields are set.
                // Resolve the style only after the equipped stack and its item are constructed.
                if (!(stack.getItem() instanceof DeadpoolSuits.Piece piece)) return original;
                var style = piece.style;
                if (!LAYERS.containsKey(style)) return original;
                var model = ARMOR.computeIfAbsent(new Fit(style, slot, slim(wearer)), DeadpoolSuitClient::bake);
                model.wearer = wearer;
                if (slot == EquipmentSlot.FEET) {
                    // A standalone boot must cover the player's optional 0.25px pants layer.
                    // Keep the exact authored full-suit silhouette when trousers are equipped.
                    boolean barePants = wearer instanceof AbstractClientPlayer
                        && wearer.getItemBySlot(EquipmentSlot.LEGS).isEmpty();
                    for (ModelPart leg : List.of(model.leftLeg, model.rightLeg)) {
                        ModelPart shoe = leg.getChild("artwork");
                        shoe.xScale = barePants ? 1.185f : 1.075f;
                        shoe.yScale = barePants ? 1.05f : 1.026f;
                        shoe.zScale = barePants ? 1.145f : 1.08f;
                        shoe.y = 6f * (1f - shoe.yScale);
                    }
                }
                return model;
            }
        };
    }

    // Keep only the subtree belonging to this equipped item. ModelPart.copyFrom() will later
    // replace the humanoid anchor pose/scales: fit is therefore applied on its immutable child.
    private static ModelPart anchor(ModelPart artwork, float sx, float sy, float sz, float cx, float cy) {
        artwork.setPos(cx * (1 - sx), cy * (1 - sy), 0);
        artwork.xScale = sx; artwork.yScale = sy; artwork.zScale = sz;
        return new ModelPart(List.of(), Map.of("artwork", artwork));
    }

    private static ModelPart empty() { return new ModelPart(List.of(), Map.of()); }

    private static SuitModel bake(Fit fit) {
        var geo = LAYERS.get(fit.style()).bakeRoot();
        Map<String, ModelPart> parts = new HashMap<>();
        for (String key : List.of("head", "hat", "body", "right_arm", "left_arm", "right_leg", "left_leg"))
            parts.put(key, empty());
        if (fit.slot() == EquipmentSlot.HEAD) {
            parts.put("head", anchor(geo.getChild("head"), 1.035f, 1.02f, 1.035f, 0, -4));
        } else if (fit.slot() == EquipmentSlot.CHEST) {
            ModelPart body = geo.getChild("body");
            // 战衣本体默认隐藏背后双刀，不再在套装上显示武士刀。
            if (body.hasChild("katana_right")) body.getChild("katana_right").visible = false;
            if (body.hasChild("katana_left")) body.getChild("katana_left").visible = false;
            parts.put("body", anchor(body, 1.027f, 1.015f, 1.04f, 0, 6));
            for (boolean right : new boolean[]{true, false}) {
                String key = right ? "right_arm" : "left_arm";
                // Deadpool MCU suit is authored as full-coverage 4px wide arms (classic).
                // Since coverSkinLayers hides the underlying player arms, always preserve the authored 4px width
                // even when the wearer uses a slim (3px Alex) skin.
                float sx = 1.043f;
                ModelPart arm = geo.getChild(key);
                ModelPart wrapper = anchor(arm, sx, 1.015f, 1.043f, 0, 4);
                arm.x = right ? -1.0f : 1.0f;
                parts.put(key, wrapper);
            }
        } else {
            for (boolean right : new boolean[]{true, false}) {
                String key = right ? "right_leg" : "left_leg", shoe = right ? "right_boot" : "left_boot";
                ModelPart leg = geo.getChild(key);
                if (fit.slot() == EquipmentSlot.FEET) {
                    // Keep the boot's authored pivot (relative to its leg). No pant polygons.
                    leg = new ModelPart(List.of(), Map.of(shoe, leg.getChild(shoe)));
                    parts.put(key, anchor(leg, 1.075f, 1.026f, 1.08f, 0, 6));
                } else {
                    leg.getChild(shoe).visible = false;
                    parts.put(key, anchor(leg, 1.045f, 1.015f, 1.045f, 0, 6));
                }
            }
        }
        return new SuitModel(new ModelPart(List.of(), parts));
    }

    /**
     * Armor wrappers must mirror the wearer's real PlayerModel pose at draw time: playerAnimator (and
     * vanilla) pose the base skeleton after the armor layer has captured it, so a stale copy leaves the
     * sleeves vertical while the bare arm swings out of them (skin poking through the suit).
     */
    private static final class SuitModel extends HumanoidModel<AbstractClientPlayer> {
        LivingEntity wearer;

        SuitModel(ModelPart root) {
            super(root);
        }

        @Override
        public void renderToBuffer(PoseStack pose, VertexConsumer buffer, int light, int overlay,
                                   float r, float g, float b, float alpha) {
            boolean hv = head.visible, bv = body.visible, rav = rightArm.visible,
                lav = leftArm.visible, rlv = rightLeg.visible, llv = leftLeg.visible;
            if (wearer instanceof AbstractClientPlayer player) {
                var renderer = Minecraft.getInstance().getEntityRenderDispatcher().getRenderer(player);
                if (renderer instanceof PlayerRenderer pr) {
                    var base = pr.getModel();
                    // Preserve armor slot visibility while mirroring live animated poses (coverSkinLayers hides base skin).
                    syncPose(this.head, base.head);
                    syncPose(this.body, base.body);
                    syncPose(this.rightArm, base.rightArm);
                    syncPose(this.leftArm, base.leftArm);
                    syncPose(this.rightLeg, base.rightLeg);
                    syncPose(this.leftLeg, base.leftLeg);
                }
                // 死侍已进入体素损毁的部位由 DeadpoolVoxelBody 按真体素挖空与露骨绘制，避免整块战衣盖住缺口。
                if (Deadpool.powered(player)) {
                    if (DeadpoolDamageRenderer.isLimbVoxelDamaged(player, Deadpool.Limb.HEAD)) head.visible = false;
                    if (DeadpoolDamageRenderer.isLimbVoxelDamaged(player, Deadpool.Limb.TORSO)) body.visible = false;
                    if (DeadpoolDamageRenderer.isLimbVoxelDamaged(player, Deadpool.Limb.RIGHT_ARM)) rightArm.visible = false;
                    if (DeadpoolDamageRenderer.isLimbVoxelDamaged(player, Deadpool.Limb.LEFT_ARM)) leftArm.visible = false;
                    if (DeadpoolDamageRenderer.isLimbVoxelDamaged(player, Deadpool.Limb.RIGHT_LEG)) rightLeg.visible = false;
                    if (DeadpoolDamageRenderer.isLimbVoxelDamaged(player, Deadpool.Limb.LEFT_LEG)) leftLeg.visible = false;
                }
            }
            try {
                super.renderToBuffer(pose, buffer, light, overlay, r, g, b, alpha);
            } finally {
                head.visible = hv; body.visible = bv;
                rightArm.visible = rav; leftArm.visible = lav;
                rightLeg.visible = rlv; leftLeg.visible = llv;
            }
        }

        private static void syncPose(ModelPart dst, ModelPart src) {
            dst.x = src.x;
            dst.y = src.y;
            dst.z = src.z;
            dst.xRot = src.xRot;
            dst.yRot = src.yRot;
            dst.zRot = src.zRot;
        }
    }

    /**
     * 渲染槽位 0/1 空槽时的默认武士刀：直接复用死侍 MCU 战衣原双刀骨骼与贴图，
     * 并套用战衣躯干的同一缩放锚点，使其外观与原版双刀完全一致。
     *
     * @param pose            已进入玩家模型空间的姿态栈（调用方先进入躯干骨骼）
     * @param hoverLiftBlocks 悬停时沿背后方向的额外抬升（模型方块）
     */
    public static void renderDefaultKatana(PoseStack pose, MultiBufferSource buffers, int light,
                                           AbstractClientPlayer player, int slot, float hoverLiftBlocks) {
        if (!DeadpoolRackLayout.defaultKatana(slot)) return;
        LayerDefinition layer = LAYERS.get(DeadpoolSuits.Style.MCU);
        if (layer == null) return;
        ModelPart body = RACK_BODIES.computeIfAbsent(DeadpoolSuits.Style.MCU, style -> {
            ModelPart root = layer.bakeRoot();
            return root.getChild("body");
        });
        String bone = DeadpoolRackLayout.defaultKatanaBone(slot);
        if (!body.hasChild(bone)) return;
        ModelPart katana = body.getChild(bone);
        boolean wasVisible = katana.visible;
        katana.visible = true;
        pose.pushPose();
        // 与战衣胸甲 bake 中的 anchor(body, 1.027, 1.015, 1.04, 0, 6) 保持一致。
        pose.translate(0.0F, 6.0F * (1.0F - 1.015F), 0.0F);
        pose.scale(1.027F, 1.015F, 1.04F);
        pose.translate(0.0F, 0.0F, hoverLiftBlocks);
        katana.render(pose, buffers.getBuffer(RenderType.entityCutoutNoCull(
                texture(DeadpoolSuits.Style.MCU, player, EquipmentSlot.CHEST))),
            light, OverlayTexture.NO_OVERLAY, 1.0F, 1.0F, 1.0F, 1.0F);
        pose.popPose();
        katana.visible = wasVisible;
    }

    public static void coverSkinLayers(AbstractClientPlayer wearer, PlayerModel<?> model) {
        if (wearer.getItemBySlot(EquipmentSlot.HEAD).getItem() instanceof DeadpoolSuits.Piece) {
            model.head.visible = false;
            model.hat.visible = false;
        }
        if (wearer.getItemBySlot(EquipmentSlot.CHEST).getItem() instanceof DeadpoolSuits.Piece) {
            model.body.visible = false;
            model.jacket.visible = false;
            model.leftArm.visible = false;
            model.rightArm.visible = false;
            model.leftSleeve.visible = false;
            model.rightSleeve.visible = false;
        }
        if (wearer.getItemBySlot(EquipmentSlot.LEGS).getItem() instanceof DeadpoolSuits.Piece) {
            model.leftLeg.visible = false;
            model.rightLeg.visible = false;
            model.leftPants.visible = false;
            model.rightPants.visible = false;
        }
    }

    public static void hand(PoseStack pose, MultiBufferSource buffers, int light, AbstractClientPlayer player,
                            ModelPart original, boolean right) {
        if (player.isInvisible()
            || !(player.getItemBySlot(EquipmentSlot.CHEST).getItem() instanceof DeadpoolSuits.Piece piece)
            || !LAYERS.containsKey(piece.style)) return;
        // 死侍该手臂已体素损毁时交由 DeadpoolDamageRenderer.endHand 用真体素战衣袖筒+白骨渲染。
        if (Deadpool.powered(player)
            && DeadpoolDamageRenderer.isLimbVoxelDamaged(player, dev.xgeneration.deadpool.DeadpoolLimbDamage.armLimb(right))) {
            return;
        }
        var fit = new Fit(piece.style, EquipmentSlot.CHEST, slim(player));
        var model = HANDS.computeIfAbsent(fit, DeadpoolSuitClient::bake);
        var sleeve = right ? model.rightArm : model.leftArm;
        sleeve.copyFrom(original);
        sleeve.visible = true;
        sleeve.render(pose, buffers.getBuffer(RenderType.entityCutoutNoCull(texture(piece.style, player, EquipmentSlot.CHEST))),
            light, OverlayTexture.NO_OVERLAY);
    }
}
