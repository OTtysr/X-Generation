package dev.xgeneration.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.logging.LogUtils;
import dev.xgeneration.XGeneration;
import dev.xgeneration.magneto.MagnetoSuits;
import dev.xgeneration.magneto.client.MagnetoSuitClient;
import java.lang.reflect.Method;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.threetag.palladium.client.dynamictexture.DynamicModelLayerLocation;
import net.threetag.palladium.client.dynamictexture.DynamicTexture;
import net.threetag.palladium.client.model.CapedHumanoidModel;
import net.threetag.palladium.client.renderer.DynamicColor;
import net.threetag.palladium.client.renderer.renderlayer.IPackRenderLayer;
import net.threetag.palladium.client.renderer.renderlayer.ModelTypes;
import net.threetag.palladium.client.renderer.renderlayer.PackRenderLayer;
import net.threetag.palladium.client.renderer.renderlayer.PackRenderLayerManager;
import net.threetag.palladium.util.SkinTypedValue;
import net.threetag.palladium.util.context.DataContext;
import org.joml.Matrix3fc;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Optional client integration. No third-party classes occur in any linked method signature. */
@Mod.EventBusSubscriber(modid=XGeneration.ID, bus=Mod.EventBusSubscriber.Bus.MOD, value=Dist.CLIENT)
public final class PalladiumCapeCompat {
    private static final Map<MagnetoSuits.Style, CaptureLayer> LAYERS = new EnumMap<>(MagnetoSuits.Style.class);
    private static Api api;
    private static boolean nativeBridge, motionBridge;
    private PalladiumCapeCompat() {}

    @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
        if (!ModList.get().isLoaded("palladiumcapes")) return;
        event.enqueueWork(() -> {
            try {
                api = new Api();
                nativeBridge = motionBridge = true;
                PackRenderLayerManager.registerProvider((entity, accept) -> {
                    if (!nativeBridge || !(entity instanceof AbstractClientPlayer player) || player.isInvisible()) return;
                    var stack = player.getItemBySlot(EquipmentSlot.CHEST);
                    if (!(stack.getItem() instanceof MagnetoSuits.Piece chest) || chest.getEquipmentSlot()!=EquipmentSlot.CHEST) return;
                    try {
                        CaptureLayer layer = LAYERS.computeIfAbsent(chest.style, PalladiumCapeCompat::bake);
                        if (layer != null) accept.accept(DataContext.forArmorInSlot(player,EquipmentSlot.CHEST),layer);
                    } catch (LinkageError | RuntimeException ex) {
                        nativeBridge=false;
                        LogUtils.getLogger().warn("Cannot provide optional Magneto cape; using authored cape",ex);
                    }
                });
            } catch (ReflectiveOperationException | LinkageError | RuntimeException ex) {
                nativeBridge = motionBridge = false;
                LogUtils.getLogger().warn("Palladium Capes API unavailable; keeping X-Generation capes",ex);
            }
        });
    }

    @SubscribeEvent public static void reload(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) resources -> LAYERS.clear());
    }

    private static CaptureLayer bake(MagnetoSuits.Style style) {
        ModelPart root = MagnetoSuitClient.capeOnlyRoot(style);
        if (root == null) return null;
        return new CaptureLayer(new CapedHumanoidModel<>(root), MagnetoSuitClient.texture(style,null,EquipmentSlot.CHEST));
    }

    /** Only hide the original mesh if this exact model and atlas were acquired for this player/frame. */
    public static boolean ownsMagnetoCape(AbstractClientPlayer player, MagnetoSuits.Style style) {
        if (!nativeBridge || player.isInvisible()) return false;
        CaptureLayer layer = LAYERS.get(style);
        if (layer == null) return false;
        try {
            for (Object target : (List<?>) api.targets.invoke(null, player)) {
                if (api.targetModel.invoke(target) != layer.capeModel || !layer.atlas.equals(api.texture.invoke(target))) continue;
                // The vanilla armor pass precedes attached render layers. Copy the animated parent now, too:
                // layer installation order need not place Palladium's pack pass before the physics draw.
                if (Minecraft.getInstance().getEntityRenderDispatcher().getRenderer(player) instanceof PlayerRenderer renderer) {
                    float t = Minecraft.getInstance().getFrameTime();
                    layer.pose(player, renderer.getModel(), t, 0f, 0f, player.tickCount+t, 0f, 0f);
                }
                return true;
            }
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ex) {
            nativeBridge = false;
            LogUtils.getLogger().warn("Cannot resolve active Palladium cape; using authored Magneto motion",ex);
        }
        return false;
    }

    // A real PackRenderLayer lets the addon's Pre/Post coordinator discover, mask and restore the cape.
    // It supplies pose and geometry only: no fallback draw, snapshot or first-person arm is emitted.
    private static final class CaptureLayer extends PackRenderLayer {
        private final CapedHumanoidModel<AbstractClientPlayer> capeModel;
        private final ResourceLocation atlas;
        CaptureLayer(CapedHumanoidModel<AbstractClientPlayer> model, ResourceLocation atlas) {
            super(new SkinTypedValue<>(new ModelTypes.Model(ignored -> model, (e, parent) -> parent instanceof HumanoidModel<?>)),
                // ModelCache requires an EntityModelSet key; the actual model above has already been
                // baked from the authored per-face geometry. Use a standard key, no extra resource.
                new SkinTypedValue<>(new DynamicModelLayerLocation() {
                    @Override public ModelLayerLocation getModelLayer(DataContext ctx) { return ModelLayers.ELYTRA; }
                }),
                new SkinTypedValue<>(new DynamicTexture() {
                    @Override public ResourceLocation getTexture(DataContext ctx) { return atlas; }
                }),
                (buffer, tex, foil) -> buffer.getBuffer(RenderType.entityCutoutNoCull(tex)),
                DynamicColor.WHITE, List.of(), false, new Vector3f());
            this.capeModel = model;
            this.atlas = atlas;
        }
        void pose(AbstractClientPlayer player, HumanoidModel<?> parent, float pt, float swing, float speed,
                  float age, float yaw, float pitch) {
            IPackRenderLayer.copyModelProperties(player, parent, capeModel);
            capeModel.extraAnimations(player,swing,speed,age,yaw,pitch,pt);
        }
        @Override public void render(DataContext ctx, PoseStack stack, MultiBufferSource buffers, EntityModel<Entity> parent,
                                     int light, float swing, float speed, float pt, float age, float yaw, float pitch) {
            if (ctx.getEntity() instanceof AbstractClientPlayer player && (Object)parent instanceof HumanoidModel<?> humanoid)
                pose(player, humanoid, pt, swing, speed, age, yaw, pitch);
        }
        @Override public void renderArm(DataContext ctx, HumanoidArm arm, PlayerRenderer renderer, PoseStack stack,
                                        MultiBufferSource buffers, int light) {}
        @Override public void createSnapshot(DataContext ctx, EntityModel<Entity> parent, Consumer<IPackRenderLayer.Snapshot> sink) {}
    }

    /** Simulation outputs from the installed addon, never reimplemented here. Angles are radians, clearance is blocks. */
    public record Motion(float[] pitch, float[] side, float wetness, float wallClearance, float leftFlare, float rightFlare) {}
    public static Motion sample(AbstractClientPlayer player, float partialTick) { return sample(player, partialTick, null); }
    public static Motion sample(AbstractClientPlayer player, float partialTick, PoseStack stack) {
        if (!motionBridge || player == null || player.isInvisible()) return null;
        try {
            // shouldUsePhysics checks BOTH the user's toggle and camera distance. The addon's lodStep
            // reduces tessellation of its own mesh; our fixed-size wing panels never submit that mesh.
            if (!(boolean) api.enabled.invoke(null,player)) return null;
            float gravity = stack == null ? 0f : (float)api.gravity.invoke(null,stack.last().pose(),RenderSystem.getInverseViewRotationMatrix());
            // There is no center back cape bone in Storm's shoulder/wrist garment. NaN requests
            // the solver's authored neutral rest-pitch fallback, rather than a stale Magneto bone pose.
            Object pose = api.sample.invoke(null,player,Mth.clamp(partialTick,0f,1f),Float.NaN,gravity);
            float[] pitch = (float[])api.pitch.invoke(pose), side = (float[])api.side.invoke(pose);
            if (pitch == null || side == null || pitch.length == 0 || pitch.length != side.length) return null;
            for (int i = 0; i < pitch.length; i++) if (!Float.isFinite(pitch[i]) || !Float.isFinite(side[i])) return null;
            float wet = (float)api.wet.invoke(pose), wall=(float)api.wall.invoke(pose),
                  left=(float)api.left.invoke(pose), right=(float)api.right.invoke(pose);
            if (!Float.isFinite(wet) || !Float.isFinite(wall) || !Float.isFinite(left) || !Float.isFinite(right)) return null;
            // The native solver allocates fresh interpolated samples per call; treated as read-only by XG.
            return new Motion(pitch,side,wet,wall,left,right);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ex) {
            motionBridge = false;
            LogUtils.getLogger().warn("Cannot sample Palladium cape physics; using authored Storm motion",ex);
            return null;
        }
    }

    private static final class Api {
        final Method targets, targetModel, texture, enabled, sample, gravity, pitch, side, wet, wall, left, right;
        Api() throws ReflectiveOperationException {
            String pkg="com.palladiumcapes.client.";
            ClassLoader loader=PalladiumCapeCompat.class.getClassLoader();
            Class<?> co=Class.forName(pkg+"CapeRenderCoordinator",false,loader),
                t=Class.forName(pkg+"CapeRenderCoordinator$CapeTarget",false,loader),
                env=Class.forName(pkg+"CapeEnvironment",false,loader),
                sim=Class.forName(pkg+"CapeSimulation",false,loader),
                frame=Class.forName(pkg+"CapeFlightFrame",false,loader),
                pose=Class.forName(pkg+"CapeSimulation$Pose",false,loader);
            targets=co.getMethod("getAll",AbstractClientPlayer.class); targetModel=t.getMethod("model"); texture=t.getMethod("texture");
            enabled=env.getMethod("shouldUsePhysics",AbstractClientPlayer.class);
            sample=sim.getMethod("sample",AbstractClientPlayer.class,float.class,float.class,float.class);
            gravity=frame.getMethod("gravityPitch",Matrix4f.class,Matrix3fc.class);
            pitch=pose.getMethod("pitch"); side=pose.getMethod("side"); wet=pose.getMethod("wetness");
            wall=pose.getMethod("wallClearance"); left=pose.getMethod("leftFlare"); right=pose.getMethod("rightFlare");
        }
    }
}