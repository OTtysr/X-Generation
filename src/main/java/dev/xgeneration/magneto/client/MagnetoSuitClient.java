package dev.xgeneration.magneto.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.logging.LogUtils;
import dev.xgeneration.XGeneration;
import dev.xgeneration.client.PalladiumCapeCompat;
import dev.xgeneration.magneto.MagnetoSuits;
import dev.xgeneration.magneto.MagnetoFlightKinematics;
import java.io.Reader;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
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

/** The same per-face Blockbench geometry and 64px atlas used by the editable outfit projects.
 * ModelPart wrappers keep Forge's normal armor pose, glint, light, slot masking and skin intact. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class MagnetoSuitClient {
    private record Fit(MagnetoSuits.Style style, EquipmentSlot slot, boolean slim) {}
    private static final Map<MagnetoSuits.Style, LayerDefinition> LAYERS = new EnumMap<>(MagnetoSuits.Style.class);
    private static final Map<Fit, SuitModel> ARMOR = new HashMap<>(), HANDS = new HashMap<>();

    private MagnetoSuitClient() {}

    private static boolean slim(Entity wearer) {
        return wearer instanceof AbstractClientPlayer player && "slim".equals(player.getModelName());
    }

    public static ResourceLocation texture(MagnetoSuits.Style style, Entity wearer, EquipmentSlot slot) {
        return XGeneration.id("textures/entity/magneto/suits/authored/" + style.key + ".png");
    }

    @SubscribeEvent public static void registerReload(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) MagnetoSuitClient::reload);
    }

    private static void reload(ResourceManager manager) {
        LAYERS.clear();
        ARMOR.clear();
        HANDS.clear();
        MagnetoCapeMotion.clear();
        for (var style : MagnetoSuits.Style.values()) {
            var file = XGeneration.id("geo/armor/magneto/" + style.key + ".geo.json");
            try (Reader reader = manager.openAsReader(file)) {
                JsonObject geo = JsonParser.parseReader(reader).getAsJsonObject();
                adaptCoordinates(geo);
                LayerDefinition layer = BedrockModelUtil.parseAsLayerDefinition(geo);
                // Fail at reload, not on the world render thread, for bad/missing pack bone names.
                var test = layer.bakeRoot();
                test.getChild("head");
                test.getChild("body").getChild("cape");
                test.getChild("right_arm"); test.getChild("left_arm");
                test.getChild("right_leg").getChild("right_boot");
                test.getChild("left_leg").getChild("left_boot");
                if (manager.getResource(texture(style,null,null)).isEmpty())
                    throw new IllegalArgumentException("Missing suit atlas");
                LAYERS.put(style,layer);
            } catch (RuntimeException | java.io.IOException ex) {
                LogUtils.getLogger().error("Cannot load Magneto suit {}",file,ex);
            }
        }
    }

    private static void set(JsonArray a, int i, float x) {
        a.set(i, new com.google.gson.JsonPrimitive(x));
    }

    private static void reverse(JsonObject o, String key, int index) {
        if (o.has(key)) {
            JsonArray a = o.getAsJsonArray(key);
            set(a,index,-a.get(index).getAsFloat());
        }
    }

    private static void adaptCoordinates(JsonObject geo) {
        var bones = geo.getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject().getAsJsonArray("bones");
        for (JsonElement e : bones) {
            JsonObject b = e.getAsJsonObject();
            // Blockbench's Gecko export mirrors X (authored anatomical right arm pivot +5).
            // Palladium's builder already converts Y, not X. Restore the native right-arm frame -5.
            reverse(b,"pivot",0);
            reverse(b,"rotation",1); reverse(b,"rotation",2);
            if (!b.has("cubes")) continue;
            for (JsonElement entry : b.getAsJsonArray("cubes")) {
                JsonObject c = entry.getAsJsonObject();
                var orig = c.getAsJsonArray("origin");
                set(orig,0,-orig.get(0).getAsFloat()-c.getAsJsonArray("size").get(0).getAsFloat());
                reverse(c,"pivot",0);
                reverse(c,"rotation",1); reverse(c,"rotation",2);
            }
        }
    }

    public static IClientItemExtensions extension() {
        return new IClientItemExtensions() {
            @Override public HumanoidModel<?> getHumanoidArmorModel(LivingEntity wearer, ItemStack stack,
                                                                      EquipmentSlot slot, HumanoidModel<?> original) {
                // Forge calls Item.initializeClient inside super(), before Piece fields are set.
                // Resolve the style only after the equipped stack and its item are constructed.
                if (!(stack.getItem() instanceof MagnetoSuits.Piece piece)) return original;
                var style = piece.style;
                if (!LAYERS.containsKey(style)) return original;
                var model = ARMOR.computeIfAbsent(new Fit(style, slot, slim(wearer)), MagnetoSuitClient::bake);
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
                        shoe.y = 6f * (1f-shoe.yScale);
                    }
                }
                // This model is cached per armor fit, not per wearer. Re-evaluate ownership
                // on every request so one player's optional cape never hides another's.
                model.externalCape = slot == EquipmentSlot.CHEST && wearer instanceof AbstractClientPlayer player
                    && PalladiumCapeCompat.ownsMagnetoCape(player, style);
                if (!model.externalCape) model.animateCape(wearer, Minecraft.getInstance().getFrameTime());
                return model;
            }
        };
    }

    // Keep only the subtree belonging to this equipped item. ModelPart.copyFrom() will later
    // replace the humanoid anchor pose/scales: fit is therefore applied on its immutable child.
    private static ModelPart anchor(ModelPart artwork,float sx,float sy,float sz,float cx,float cy) {
        artwork.setPos(cx*(1-sx),cy*(1-sy),0);
        artwork.xScale=sx; artwork.yScale=sy; artwork.zScale=sz;
        return new ModelPart(List.of(),Map.of("artwork",artwork));
    }

    private static ModelPart empty() { return new ModelPart(List.of(),Map.of()); }

    /** Independent cape-only model for the optional Palladium cloth renderer. */
    public static ModelPart capeOnlyRoot(MagnetoSuits.Style style) {
        LayerDefinition layer = LAYERS.get(style);
        if (layer == null) return null;
        ModelPart cape = layer.bakeRoot().getChild("body").getChild("cape");
        // Fold the native chest artwork fit into the direct cape attachment. The empty body
        // remains a vanilla pose anchor, while the atlas geometry and authored pitch are kept.
        cape.setPos(cape.x * 1.027f, cape.y * 1.015f + 6f * (1f - 1.015f), cape.z * 1.04f);
        cape.xScale *= 1.027f;
        cape.yScale *= 1.015f;
        cape.zScale *= 1.04f;
        cape.setInitialPose(cape.storePose());
        Map<String,ModelPart> parts = new HashMap<>();
        for (String key : List.of("head","hat","right_arm","left_arm","right_leg","left_leg"))
            parts.put(key, empty());
        parts.put("body", new ModelPart(List.of(), Map.of("cape", cape)));
        return new ModelPart(List.of(), parts);
    }

    private static SuitModel bake(Fit fit) {
        var geo = LAYERS.get(fit.style()).bakeRoot();
        Map<String,ModelPart> parts = new HashMap<>();
        for (String key : List.of("head","hat","body","right_arm","left_arm","right_leg","left_leg"))
            parts.put(key,empty());
        ModelPart cape = null;
        if (fit.slot()==EquipmentSlot.HEAD) {
            parts.put("head",anchor(geo.getChild("head"),1.035f,1.02f,1.035f,0,-4));
        } else if (fit.slot()==EquipmentSlot.CHEST) {
            ModelPart body = geo.getChild("body");
            parts.put("body",anchor(body,1.027f,1.015f,1.04f,0,6));
            cape = body.getChild("cape");
            for (boolean right : new boolean[]{true,false}) {
                String key = right?"right_arm":"left_arm";
                float width = fit.slim()?.75f:1f;
                float sx = width*1.043f;
                ModelPart arm = geo.getChild(key);
                // Wide arm extends one pixel into the shoulder and three out.
                // In slim fitting, keep its inside face at the same shoulder seam.
                parts.put(key,anchor(arm,sx,1.015f,1.043f,right?-1:1,4));
                if (fit.slim()) arm.x += right?.5f:-.5f;
            }
        } else {
            for (boolean right : new boolean[]{true,false}) {
                String key = right?"right_leg":"left_leg", shoe=right?"right_boot":"left_boot";
                ModelPart leg = geo.getChild(key);
                if (fit.slot()==EquipmentSlot.FEET) {
                    // Keep the boot's authored pivot (relative to its leg). No pant polygons.
                    leg = new ModelPart(List.of(),Map.of(shoe,leg.getChild(shoe)));
                    parts.put(key,anchor(leg,1.075f,1.026f,1.08f,0,6));
                } else {
                    leg.getChild(shoe).visible=false;
                    parts.put(key,anchor(leg,1.045f,1.015f,1.045f,0,6));
                }
            }
        }
        return new SuitModel(new ModelPart(List.of(),parts),cape);
    }

    private static final class SuitModel extends HumanoidModel<LivingEntity> {
        final ModelPart cape;
        private MagnetoCapeMesh capeMesh;
        private boolean captureAttempted;
        private MagnetoCapeMotion.State capeMotion;
        private float proneWeight;
        private boolean magneticBoost;
        private boolean externalCape;

        SuitModel(ModelPart root,ModelPart cape) {
            super(root); this.cape=cape;
        }

        void animateCape(LivingEntity wearer, float partial) {
            if (cape==null) return;
            // Armor and first-person models have separate caches. Capture only as a chest
            // accessory is actually requested, never for an isolated first-person sleeve.
            if (!captureAttempted) {
                captureAttempted=true;
                try {
                    capeMesh=MagnetoCapeMesh.capture(cape);
                } catch (RuntimeException ex) {
                    // A replacement resource pack may offer a non-standard cape. Keep its
                    // original ModelPart drawable instead of deleting it from the outfit.
                    LogUtils.getLogger().error("Cannot capture Magneto cape mesh",ex);
                }
            }
            if (capeMesh!=null) {
                capeMotion=MagnetoCapeMotion.sample(wearer,partial);
                // The Palladium parent rotation starts and ends on an interpolated timer.
                // Do not snap the cloth only because the magnetic phase packet changed.
                proneWeight=MagnetoCapeFlightState.proneWeight(wearer,partial);
                magneticBoost=wearer instanceof AbstractClientPlayer player
                    && MagnetoFlightControls.mode(player)==MagnetoFlightKinematics.BOOST;
            }
        }

        @Override public void renderToBuffer(PoseStack pose, VertexConsumer vertices, int light, int overlay,
                                             float r, float g, float b, float a) {
            if (cape != null && externalCape) {
                // A compatible layer has claimed this cape. Keep the armor/glint draw,
                // but suppress both the static cape bone and the native animated cloth.
                boolean wasVisible = cape.visible;
                cape.visible = false;
                try {
                    super.renderToBuffer(pose,vertices,light,overlay,r,g,b,a);
                } finally {
                    cape.visible = wasVisible;
                }
                return;
            }
            if (cape==null || capeMesh==null || capeMotion==null || !body.visible || !cape.visible) {
                super.renderToBuffer(pose,vertices,light,overlay,r,g,b,a);
                return;
            }
            ModelPart artwork=body.getChild("artwork");
            if (!artwork.visible) {
                super.renderToBuffer(pose,vertices,light,overlay,r,g,b,a);
                return;
            }
            // The original upright/per-face geometry remains the source of texture and UVs.
            // Suppress just its ordinary static draw while retaining every armor/glint pass.
            boolean wasVisible=cape.visible;
            cape.visible=false;
            try {
                super.renderToBuffer(pose,vertices,light,overlay,r,g,b,a);
            } finally {
                cape.visible=wasVisible;
            }
            pose.pushPose();
            try {
                // Same native body group as AgeableListModel. Do not apply the suit fit or
                // flight pose twice: the cloth follows the exact animated humanoid anchor.
                if (young) {
                    pose.scale(.5f,.5f,.5f);
                    pose.translate(0,24f/16f,0);
                }
                body.translateAndRotate(pose);
                artwork.translateAndRotate(pose);
                cape.translateAndRotate(pose);
                float alignment=proneWeight;
                if (magneticBoost || alignment>0f) {
                    // Ordinary crouch/walking rotations are below 30 degrees. This is a
                    // final pose fallback if a render layer copies a larger local tilt into
                    // the actual body after the client armor extension sampled the wearer.
                    float tilt=Math.abs(Mth.wrapDegrees(body.xRot*(180f/Mth.PI)));
                    alignment=Math.max(alignment,Mth.clamp((tilt-30f)/40f,0f,1f));
                }
                // In a prone body local +Z points roughly skyward; trail must lie along
                // local +Y (towards the feet), not turn into an upright sail above the back.
                var alignedMotion=MagnetoCapeMotion.alignToFlight(capeMotion,alignment);
                capeMesh.render(pose,vertices,light,overlay,r,g,b,a,alignedMotion);
            } finally {
                pose.popPose();
            }
        }
    }

    public static void coverSkinLayers(AbstractClientPlayer wearer, PlayerModel<?> model) {
        if (wearer.getItemBySlot(EquipmentSlot.CHEST).getItem() instanceof MagnetoSuits.Piece) {
            model.jacket.visible=false; model.leftSleeve.visible=false; model.rightSleeve.visible=false;
        }
        if (wearer.getItemBySlot(EquipmentSlot.LEGS).getItem() instanceof MagnetoSuits.Piece) {
            model.leftPants.visible=false; model.rightPants.visible=false;
        }
    }

    public static void hand(PoseStack pose, MultiBufferSource buffers, int light, AbstractClientPlayer player,
                            ModelPart original, boolean right) {
        if (!original.visible || player.isInvisible()
            || !(player.getItemBySlot(EquipmentSlot.CHEST).getItem() instanceof MagnetoSuits.Piece piece)
            || !LAYERS.containsKey(piece.style)) return;
        var fit = new Fit(piece.style, EquipmentSlot.CHEST, slim(player));
        var model = HANDS.computeIfAbsent(fit,MagnetoSuitClient::bake);
        var sleeve = right ? model.rightArm : model.leftArm;
        sleeve.copyFrom(original);
        sleeve.visible = true;
        sleeve.render(pose,buffers.getBuffer(RenderType.entityCutoutNoCull(texture(piece.style,player,EquipmentSlot.CHEST))),
            light,OverlayTexture.NO_OVERLAY);
    }
}
