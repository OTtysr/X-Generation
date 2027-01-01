package dev.xgeneration.feral;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.HudEnergyAnchor;
import dev.xgeneration.XGeneration;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class FeralClient {
    static final int CLAWS_PER_HAND = 3;
    private static final RenderType CLAW_MESH = RenderType.entityCutoutNoCull(XGeneration.id("textures/misc/feral_pixel.png"));
    private static final java.util.Map<AbstractClientPlayer,BladeMotion> BLADES = new java.util.WeakHashMap<>();
    private static final class BladeMotion {
        float last, length;
        boolean target;
        BladeMotion(float age){last=age;}
    }

    static void syncQuietHealth(float health){
        var p=net.minecraft.client.Minecraft.getInstance().player;
        if(p!=null && p.isAlive())p.setHealth(health);
    }

    // Both render modes read the same continuous timeline. Reversing mid-animation is seamless.
    static float bladeExtension(AbstractClientPlayer p,float partial){
        boolean out=FeralAbility.clawsOut(p) && !dev.xgeneration.deadpool.client.DeadpoolDamageRenderer.isDowned(p);
        float age=p.tickCount+partial;
        var state=BLADES.get(p);
        if(state==null){
            if(!out)return 0;
            state=new BladeMotion(age-.24f);
            BLADES.put(p,state);
        }
        float dt=net.minecraft.util.Mth.clamp(age-state.last,0,8);
        state.last=Math.max(state.last,age);
        if(out!=state.target)dt=Math.min(dt,.65f);
        state.target=out;
        state.length=net.minecraft.util.Mth.clamp(state.length+(out?dt/4f:-dt/5f),0,1);
        if(!out && state.length<=0)BLADES.remove(p);
        return state.length*state.length*(3-2*state.length);
    }

    private static final java.util.Map<java.util.UUID,net.minecraft.resources.ResourceLocation> MATERIALS = new java.util.HashMap<>();
    private static final java.util.Map<net.minecraft.client.renderer.texture.TextureAtlasSprite,Integer> SPRITES = new java.util.WeakHashMap<>();
    private static final java.util.Set<java.util.UUID> HEATED = new java.util.HashSet<>();
    static void syncMaterial(java.util.UUID player, net.minecraft.resources.ResourceLocation material, boolean hot) {
        if (hot) HEATED.add(player); else HEATED.remove(player);
        if (material == null) MATERIALS.remove(player); else MATERIALS.put(player, material);
    }

    @SubscribeEvent
    public static void logout(net.minecraftforge.client.event.ClientPlayerNetworkEvent.LoggingOut e) { MATERIALS.clear(); HEATED.clear(); BLADES.clear(); FeralCombatClient.reset(); FeralDowned.clearClient(); }

    private static int bladeLight(AbstractClientPlayer player, int packedLight) {
        var material = MATERIALS.get(player.getUUID());
        if (material != null && HEATED.contains(player.getUUID())) {
            String id = material.getPath();
            if (id.contains("adamantium") || id.contains("admantium")) return LightTexture.FULL_BRIGHT;
        }
        return packedLight;
    }

    public static int pigment(AbstractClientPlayer player) {
        var id = MATERIALS.get(player.getUUID());
        if (id == null) return 0xe3d5b3;
        if (id.toString().equals("minecraft:gold_ingot")) return 0xefba39;
        if (id.toString().equals("minecraft:diamond")) return 0x52e3d1;
        // Explicit palette: the netherite item model need not expose a usable sprite.
        if (id.toString().equals("minecraft:netherite_ingot")) return 0x49434a;
        if (id.getPath().contains("adamantium") || id.getPath().contains("admantium"))
            return HEATED.contains(player.getUUID()) ? 0xff5d21 : 0xb4b4b4;
        var item = net.minecraftforge.registries.ForgeRegistries.ITEMS.getValue(id);
        if (item == null || item == net.minecraft.world.item.Items.AIR) return 0xb4b4b4;
        return itemPigment(item);
    }

    public static int itemPigment(net.minecraft.world.item.Item item) {
        var sprite = net.minecraft.client.Minecraft.getInstance().getItemRenderer().getItemModelShaper().getItemModel(item).getParticleIcon();
        return SPRITES.computeIfAbsent(sprite, FeralClient::sampleSprite);
    }

    private static int sampleSprite(net.minecraft.client.renderer.texture.TextureAtlasSprite sprite) {
        if (sprite.contents().name().getPath().equals("missingno")) return 0xb4b4b4;
        int r=0,g=0,b=0,n=0;
        int w=sprite.contents().width(),h=sprite.contents().height();
        for (int y=0;y<h;y+=Math.max(1,h/24)) for (int x=0;x<w;x+=Math.max(1,w/24)) {
            int abgr=sprite.getPixelRGBA(0,x,y);
            if ((abgr >>> 24) < 128) continue;
            r+=abgr&255;
            g+=(abgr>>>8)&255;
            b+=(abgr>>>16)&255;
            n++;
        }
        return n == 0 ? 0xb4b4b4 : (r/n << 16) | (g/n << 8) | b/n;
    }

    private static int tone(int color, float brightness, int shine) {
        int r=Math.min(255, (int)((color >> 16 & 255)*brightness)+shine);
        int g=Math.min(255, (int)((color >> 8 & 255)*brightness)+shine);
        int b=Math.min(255, (int)((color & 255)*brightness)+shine);
        return 0xff000000 | (r<<16) | (g<<8) | b;
    }

    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class Layers {
        @SubscribeEvent
        public static void addLayers(EntityRenderersEvent.AddLayers event) {
            for (String skin : event.getSkins()) {
                if (event.getSkin(skin) instanceof PlayerRenderer renderer) {
                    renderer.addLayer(new Talons(renderer));
                }
            }
        }
    }

    private static final class Talons extends RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {
        Talons(PlayerRenderer renderer) {
            super(renderer);
        }

        @Override
        public void render(PoseStack pose, MultiBufferSource buffers, int light, AbstractClientPlayer player,
                           float walk, float amount, float partial, float age, float yaw, float pitch) {
            if(player.isInvisible())return;
            float extension=bladeExtension(player,partial);
            if(extension<=.002f)return;
            for (HumanoidArm arm : HumanoidArm.values()) {
                if (arm != player.getMainArm() && !player.getOffhandItem().isEmpty()) continue;
                var model = getParentModel();
                var limb = arm == HumanoidArm.RIGHT ? model.rightArm : model.leftArm;
                // The wound renderer skips the skin mesh but keeps the arm transform.
                if (!limb.visible) continue;
                pose.pushPose();
                limb.translateAndRotate(pose);
                draw(pose, buffers, arm, "slim".equals(player.getModelName()), pigment(player),extension,!MATERIALS.containsKey(player.getUUID()),bladeLight(player,light));
                pose.popPose();
            }
        }
    }

    public static void firstPersonClaws(PoseStack pose, MultiBufferSource buffers, int light, AbstractClientPlayer player,
                                       ModelPart hand, boolean right) {
        HumanoidArm arm = right ? HumanoidArm.RIGHT : HumanoidArm.LEFT;
        if (player.isInvisible() || (arm != player.getMainArm() && !player.getOffhandItem().isEmpty())) return;
        float extension = bladeExtension(player, net.minecraft.client.Minecraft.getInstance().getFrameTime());
        if (extension <= .002f) return;
        pose.pushPose();
        hand.translateAndRotate(pose);
        draw(pose, buffers, arm, WolverineSuitClient.slim(player), pigment(player), extension,
             !MATERIALS.containsKey(player.getUUID()), bladeLight(player,light));
        pose.popPose();
    }

    // Model-pixel mounting coordinates shared by gloves and blades in both camera modes.
    static float wristSide(boolean slim) { return slim ? 2f : 3f; }
    static float wristEnd(boolean slim) { return slim ? 9.5f : 10f; }
    static float clawDepth(int index) { return (index - (CLAWS_PER_HAND - 1) * .5f) * 1.02f; }

    // Cross sections run from the glove port to the point, in arm-local pixels.
    private record Section(float length, float lift, float height, float width, float shade) {}
    private static final Section[] STEEL = {
        new Section(-1.12f, .08f, .10f, .10f, .39f),
        new Section(-.55f, .38f, .30f, .19f, .59f),
        new Section( .32f, .54f, .43f, .22f, .94f),
        new Section(2.10f, .59f, .44f, .21f, .73f),
        new Section(5.75f, .54f, .39f, .17f, .88f),
        new Section(7.20f, .40f, .32f, .13f, 1.09f),
        new Section(8.25f, .16f, .19f, .08f, .84f),
        new Section(9.10f,-.18f,   0f,   0f, 1.16f)
    };
    private static final Section[] BONE = {
        new Section(-1.12f, .07f, .09f, .09f, .48f),
        new Section(-.54f, .34f, .30f, .26f, .72f),
        new Section( .19f, .48f, .46f, .37f, .96f),
        new Section( .84f, .55f, .37f, .31f, .78f),
        new Section(1.40f, .60f, .41f, .33f, .91f),
        new Section(3.38f, .59f, .34f, .26f, .98f),
        new Section(5.36f, .33f, .27f, .19f, .92f),
        new Section(6.87f,-.10f, .17f, .12f, 1.04f),
        new Section(7.95f,-.79f,   0f,   0f, 1.11f)
    };

    // A narrow spine, two flats and two polished bevels. Bone has a rounder hexagonal section.
    private static final float[] STEEL_X = {1, 1, -.28f, -1, -.28f};
    private static final float[] STEEL_Z = {-.58f, .58f, 1, 0, -1};
    private static final float[] STEEL_SHADE = {1.14f, .79f, 1.21f, 1.12f, .65f};
    private static final float[] BONE_X = {1, .52f, -.53f, -1, -.48f, .56f};
    private static final float[] BONE_Z = {0, 1, .87f, 0, -.94f, -1};
    private static final float[] BONE_SHADE = {1, .93f, .78f, .72f, .87f, 1.03f};

    private record Point(float x, float y, float z) {}
    private record Facet(Point a, Point b, Point c, Point d, float nx, float ny, float nz,
                         float start, float end, int shine) {}
    private static final Facet[][] STEEL_CLAWS = buildClaws(false);
    private static final Facet[][] BONE_CLAWS = buildClaws(true);

    private static Facet[][] buildClaws(boolean bone) {
        Section[] profile = bone ? BONE : STEEL;
        float[] xs = bone ? BONE_X : STEEL_X;
        float[] zs = bone ? BONE_Z : STEEL_Z;
        float[] shades = bone ? BONE_SHADE : STEEL_SHADE;
        Facet[][] claws = new Facet[CLAWS_PER_HAND][(profile.length - 1) * xs.length];
        for (int digit = 0; digit < CLAWS_PER_HAND; digit++) {
            int lane = digit - 1;
            float length = digit == 1 ? 1 : digit == 0 ? .89f : .94f;
            Point[][] rings = new Point[profile.length][xs.length];
            for (int j = 0; j < profile.length; j++) {
                Section s = profile[j];
                float t = Math.max(0, s.length / profile[profile.length - 1].length);
                float bend = bone ? lane * .19f * t * t : 0;
                // Seat the root inside the fist and blend back to the original blade profile.
                float inset = .40f * Math.max(0f, 1f - t * 2f);
                float spread = lane * t * (bone ? .55f : .42f);
                for (int k = 0; k < xs.length; k++) {
                    rings[j][k] = new Point(s.lift - inset + bend + xs[k] * s.height,
                        s.length > 0 ? s.length * length : s.length, spread + zs[k] * s.width);
                }
            }
            for (int j = 0; j < profile.length - 1; j++) {
                for (int k = 0; k < xs.length; k++) {
                    int next = (k + 1) % xs.length;
                    Point a = rings[j][k], b = rings[j][next], c = rings[j + 1][next], d = rings[j + 1][k];
                    var normal = new org.joml.Vector3f(d.x - a.x, d.y - a.y, d.z - a.z)
                        .cross(b.x - a.x, b.y - a.y, b.z - a.z).normalize();
                    int shine = bone ? 0 : k == 2 || k == 3 ? 52 : k == 0 ? 27 : 0;
                    claws[digit][j * xs.length + k] = new Facet(a, d, c, b, normal.x, normal.y, normal.z,
                        profile[j].shade * shades[k], profile[j + 1].shade * shades[k], shine);
                }
            }
        }
        return claws;
    }

    private static void draw(PoseStack pose, MultiBufferSource buffers, HumanoidArm arm, boolean slim,
                             int color, float extension, boolean bone, int light) {
        pose.scale(1 / 16f, 1 / 16f, 1 / 16f);
        int side = arm == HumanoidArm.RIGHT ? -1 : 1;
        pose.translate(side * wristSide(slim), wristEnd(slim), 0);
        VertexConsumer mesh = buffers.getBuffer(CLAW_MESH);
        drawBlades(pose, mesh, side, color, extension, bone, light);
    }

    public static void drawForearmClaws(PoseStack pose, VertexConsumer mesh, AbstractClientPlayer player,
                                        boolean right, boolean slim, float center, int light) {
        float extension = (right == (player.getMainArm() == HumanoidArm.RIGHT) || player.getOffhandItem().isEmpty())
            ? bladeExtension(player, net.minecraft.client.Minecraft.getInstance().getFrameTime()) : 0f;
        float stored = 1f - extension;
        if (stored <= .002f) return;
        int side = right ? -1 : 1;
        boolean bone = !MATERIALS.containsKey(player.getUUID());
        pose.pushPose();
        pose.scale(1 / 16f, 1 / 16f, 1 / 16f);
        pose.translate(center + side * (slim ? .80f : 1.06f), 4f + 5.5f * extension, 0);
        // Retract into the forearm along the same three lanes as the wrist ports.
        pose.scale(.44f, stored * 5.5f / (bone ? 7.95f : 9.10f), .86f);
        drawBlades(pose, mesh, side, pigment(player), 1f, bone, light);
        pose.popPose();
    }

    private static void drawBlades(PoseStack pose, VertexConsumer mesh, int side, int color,
                                    float extension, boolean bone, int light) {
        Facet[][] claws = bone ? BONE_CLAWS : STEEL_CLAWS;
        for (int i = 0; i < claws.length; i++) {
            pose.pushPose();
            pose.translate(0, 0, clawDepth(i));
            pose.scale(extension, extension, extension);
            var transform = pose.last();
            for (Facet f : claws[i]) {
                int start = tone(color, f.start, f.shine);
                int end = tone(color, f.end, f.shine);
                vertex(mesh, transform, f.a, f, side, start, light);
                vertex(mesh, transform, f.b, f, side, end, light);
                vertex(mesh, transform, f.c, f, side, end, light);
                vertex(mesh, transform, f.d, f, side, start, light);
            }
            pose.popPose();
        }
    }

    private static void vertex(VertexConsumer mesh, PoseStack.Pose transform, Point p, Facet f,
                               int side, int argb, int light) {
        mesh.vertex(transform.pose(), side * p.x, p.y, p.z).color(argb).uv(.5f, .5f)
            .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light)
            .normal(transform.normal(), side * f.nx, f.ny, f.nz).endVertex();
    }
}
