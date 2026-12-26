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
    private static int recovery = -1;
    private static boolean recovering;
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
        boolean out=FeralAbility.clawsOut(p);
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

    public static boolean hasRecoveryMeter(){ return recovery>=0; }

    static void syncRecovery(int energy,boolean active) {
        recovery=energy;
        recovering=active;
    }

    @SubscribeEvent
    public static void recoveryBar(net.minecraftforge.client.event.RenderGuiOverlayEvent.Post event) {
        if (event.getOverlay()!=net.minecraftforge.client.gui.overlay.VanillaGuiOverlay.HOTBAR.type() || recovery<0) return;
        var mc=net.minecraft.client.Minecraft.getInstance();
        if(mc.player==null || mc.player.isSpectator() || mc.options.hideGui || mc.screen!=null
                || net.threetag.palladium.power.PowerUtil.hasPower(mc.player,FangCombat.POWER)) return;
        var g=event.getGuiGraphics();
        var pos=net.threetag.palladium.PalladiumConfig.Client.ABILITY_BAR_POSITION.get();
        if(pos==net.threetag.palladium.client.screen.AbilityBarRenderer.Position.HIDDEN)return;
        int width=event.getWindow().getGuiScaledWidth(), height=event.getWindow().getGuiScaledHeight();
        boolean left=pos==net.threetag.palladium.client.screen.AbilityBarRenderer.Position.BOTTOM_LEFT
            || pos==net.threetag.palladium.client.screen.AbilityBarRenderer.Position.TOP_LEFT;
        boolean top=pos==net.threetag.palladium.client.screen.AbilityBarRenderer.Position.TOP_LEFT
            || pos==net.threetag.palladium.client.screen.AbilityBarRenderer.Position.TOP_RIGHT;
        int y=top?29:height-137, h=110, w=5;
        int x=left?27:HudEnergyAnchor.rightX(width,height,y-1,h+2,w+2,width-34)+1;
        g.fill(x-1,y-1,x+w+1,y+h+1,0xd5786247);
        g.fill(x,y,x+w,y+h,0xd32d251d);
        if(recovery>0){
            int filled=(h*recovery+FeralRecovery.CAP-1)/FeralRecovery.CAP;
            int surface=y+h-filled;
            g.fillGradient(x,surface,x+w,y+h,recovering?0xffffe092:0xffffbd53,0xffac6421);
            g.fill(x,surface,x+w,surface+1,0xffffe9ab);
        }
    }
    private static final java.util.Map<java.util.UUID,net.minecraft.resources.ResourceLocation> MATERIALS = new java.util.HashMap<>();
    private static final java.util.Map<net.minecraft.client.renderer.texture.TextureAtlasSprite,Integer> SPRITES = new java.util.WeakHashMap<>();
    private static final java.util.Set<java.util.UUID> HEATED = new java.util.HashSet<>();
    static void syncMaterial(java.util.UUID player, net.minecraft.resources.ResourceLocation material, boolean hot) {
        if (hot) HEATED.add(player); else HEATED.remove(player);
        if (material == null) MATERIALS.remove(player); else MATERIALS.put(player, material);
    }

    @SubscribeEvent
    public static void logout(net.minecraftforge.client.event.ClientPlayerNetworkEvent.LoggingOut e) { MATERIALS.clear(); HEATED.clear(); BLADES.clear(); FeralCombatClient.reset(); FeralDowned.clearClient(); FeralBurn.clearClient(); FeralImpact.clearClient(); syncRecovery(-1,false); }

    private static int bladeLight(AbstractClientPlayer player, int packedLight) {
        var material = MATERIALS.get(player.getUUID());
        if (material != null && HEATED.contains(player.getUUID())) {
            String id = material.getPath();
            if (id.contains("adamantium") || id.contains("admantium")) return LightTexture.FULL_BRIGHT;
        }
        return packedLight;
    }

    static int pigment(AbstractClientPlayer player) {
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
                    renderer.addLayer(new FeralWounds(renderer));
                    renderer.addLayer(new FeralBurnLayer(renderer));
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
                if (!limb.visible || limb.skipDraw) continue;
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

    // Arm-local coordinates, in model pixels. Each claw has a bright and a shaded face.
    private static void draw(PoseStack pose, MultiBufferSource buffers, HumanoidArm arm, boolean slim, int color, float extension, boolean bone, int light) {
        pose.scale(1 / 16f, 1 / 16f, 1 / 16f);
        int side = arm == HumanoidArm.RIGHT ? -1 : 1;
        // The outside wall is at x=-3/3 on classic arms and -2/2 on slim arms.
        // Mirror the mounting side per arm; space the blades along the wrist depth.
        pose.translate(side * wristSide(slim), wristEnd(slim), 0);
        PoseStack.Pose transform = pose.last();
        VertexConsumer mesh = buffers.getBuffer(CLAW_MESH);
        for (int i = 0; i < CLAWS_PER_HAND; i++) {
            float centered = i - (CLAWS_PER_HAND - 1) * .5f;
            float depth = clawDepth(i);
            float tip = (8.7f - Math.abs(centered) * 1.25f)*extension;
            if(bone){
                bone(mesh,transform,side,i,depth,extension,color,light);
                continue;
            }
            for (int face = -1; face <= 1; face += 2) {
                float edge = depth + face * .29f;
                int shade = face == side ? tone(color,.58f,0) : tone(color,1f,0);
                float nx = side * .20f, nz = face * .98f;
                vertex(mesh,transform,side * .12f,-1.4f*extension,edge,tone(color,.47f,0),light,nx,nz);
                vertex(mesh,transform,side * .74f,tip * .65f,edge * 1.08f,shade,light,nx,nz);
                vertex(mesh,transform,side * .52f,tip,depth * 1.16f,tone(color,1f,54),light,nx,nz);
                vertex(mesh,transform,side * .42f,-.6f*extension,depth,tone(color,1f,18),light,nx,nz);
            }
        }
    }

    // Four chunky bone facets: wide knuckle roots, uneven knuckles, then a swept point.
    // Each digit has a distinct bend and spacing, independent of the metal blade geometry.
    private static final float[][] BONE_LENGTHS={
        {-1.45f,.28f,2.42f,4.60f,6.50f},
        {-1.45f,.45f,3.00f,5.41f,7.83f},
        {-1.45f,.53f,2.72f,5.13f,7.27f}
    };
    private static final float[] BONE_WIDTH={.40f,.43f,.34f,.23f,0};
    private static final float[] BONE_LIFT={.16f,.46f,.31f,-.19f,-1.02f};
    private static final float[] BONE_THICK={.19f,.30f,.23f,.15f,0};
    private static final float[] BONE_TONE={.62f,.86f,.80f,1.03f,1.14f};
    private static final float[] FACET={.76f,1f,.88f,.64f};

    private static void bone(VertexConsumer mesh,PoseStack.Pose transform,int side,int digit,float depth,float extension,int color,int light){
        for(int ring=0;ring<4;ring++)for(int face=0;face<4;face++){
            bonePoint(mesh,transform,side,digit,depth,extension,color,light,ring,face,face);
            bonePoint(mesh,transform,side,digit,depth,extension,color,light,ring,(face+1)%4,face);
            bonePoint(mesh,transform,side,digit,depth,extension,color,light,ring+1,(face+1)%4,face);
            bonePoint(mesh,transform,side,digit,depth,extension,color,light,ring+1,face,face);
        }
    }

    static float boneInset(int digit,int ring){
        return BONE_LIFT[ring]+(digit-1)*ring*.025f;
    }

    private static void bonePoint(VertexConsumer mesh,PoseStack.Pose transform,int side,int i,float depth,
            float extension,int color,int light,int ring,int vertex,int face){
        float rt=ring*.25f;
        float bulge=vertex==1?1:vertex==3?-1:0;
        float edge=vertex==0?-1:vertex==2?1:0;
        // Positive starts outside the arm. Negative at the point bends back toward the hand, not away.
        float x=(boneInset(i,ring)+bulge*BONE_THICK[ring])*extension;
        float z=depth*(1-rt*.12f)+edge*BONE_WIDTH[ring]*(.65f+.35f*extension)+(i==1?.19f:0)*rt*rt;
        float nx = side * (face < 2 ? .7071f : -.7071f);
        float nz = (face == 0 || face == 3) ? -.7071f : .7071f;
        vertex(mesh,transform,side*x,BONE_LENGTHS[i][ring]*extension,z,
            tone(color,BONE_TONE[ring]*FACET[face],0),light,nx,nz);
    }

    private static void vertex(VertexConsumer mesh,PoseStack.Pose transform,float x,float y,float z,
            int argb,int light,float nx,float nz) {
        mesh.vertex(transform.pose(),x,y,z).color(argb).uv(.5f,.5f)
            .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light)
            .normal(transform.normal(),nx,0,nz).endVertex();
    }
}
