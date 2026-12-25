package dev.xgeneration.iceman.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.xgeneration.client.ShaderCompat;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import dev.xgeneration.XGeneration;
import dev.xgeneration.iceman.IceStatus;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** A little faceted shell on the last four pixels of the actual right hand, not an arm pose. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class IceFistAppearance extends RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {
    private static final RenderType ICE = RenderType.entityCutoutNoCull(
        XGeneration.id("textures/entity/iceman/right_fist.png"));
    // Use the same environmental-light ice facets as the real terrain crystals.
    private static final RenderType CHARGE_ICE = RenderType.entityTranslucentCull(
        XGeneration.id("textures/fx/ice_crystal_facets.png"));
    // A separate, depth-tested full-bright material for the growing charge only.
    // The normal fist shell and all world ice keep their original lit textures.
    private static final RenderType CHARGE_GLOW = RenderType.entityTranslucentEmissive(ShaderCompat.COLOR_TEXTURE);
    private static final ModelPart WIDE = fist(4), SLIM = fist(3);

    private IceFistAppearance(PlayerRenderer parent) { super(parent); }

    @SubscribeEvent
    public static void layers(EntityRenderersEvent.AddLayers event) {
        for (String skin : event.getSkins()) {
            if (event.getSkin(skin) instanceof PlayerRenderer renderer)
                renderer.addLayer(new IceFistAppearance(renderer));
        }
    }

    private static ModelPart fist(int width) {
        var mesh = new MeshDefinition();
        var root = mesh.getRoot();
        // Alex's narrow right arm starts one pixel inward from Steve's.
        float minX = width == 3 ? -2f : -3f;
        root.addOrReplaceChild("crust", CubeListBuilder.create().texOffs(0, 0)
            .addBox(minX, 6.55f, -2f, width, 3.45f, 4f, new CubeDeformation(.32f)), PartPose.ZERO);
        root.addOrReplaceChild("outer_facet", CubeListBuilder.create().texOffs(18, 0)
            .addBox(-.49f, -.84f, -.56f, .98f, 1.68f, 1.12f),
            PartPose.offsetAndRotation(minX - .04f, 8.30f, -.58f, -.21f, .30f, -.35f));
        root.addOrReplaceChild("knuckle_facet", CubeListBuilder.create().texOffs(18, 0)
            .addBox(-.58f, -.65f, -.53f, 1.16f, 1.30f, 1.06f),
            PartPose.offsetAndRotation(minX + width * .54f, 8.72f, -2.16f, .32f, -.25f, -.18f));
        return LayerDefinition.create(mesh, 32, 16).bakeRoot();
    }

    @Override
    public void render(PoseStack pose, MultiBufferSource buffers, int light, AbstractClientPlayer player,
            float limb, float distance, float partial, float age, float yaw, float pitch) {
        int overlay=LivingEntityRenderer.getOverlayCoords(player,0);
        var model=getParentModel();
        draw(pose,buffers,light,overlay,player,model.rightArm);
        boolean right=player.getMainArm()==HumanoidArm.RIGHT;
        drawCharge(pose,buffers,light,overlay,player,right?model.rightArm:model.leftArm,right,partial,false);
    }

    /** Called after the actual first-person anatomical right arm draws, so swings follow vanilla. */
    public static void firstPerson(PoseStack pose, MultiBufferSource buffers, int light,
            AbstractClientPlayer player, ModelPart arm, boolean right) {
        if (right) draw(pose, buffers, light, OverlayTexture.NO_OVERLAY, player, arm);
        if(right==(player.getMainArm()==HumanoidArm.RIGHT))
            drawCharge(pose,buffers,light,OverlayTexture.NO_OVERLAY,player,arm,right,
                    Minecraft.getInstance().getFrameTime(),true);
    }

    /**
     * A charge can remain reserved temporarily while a player holds an item,
     * or is using an item, but the right-fist shell must not falsely imply that a
     * normal attack in those states can trigger it. Keep the server receipt;
     * reveal it again as soon as the actual empty-handed human stance returns.
     */
    static boolean visibleFist(Player p){
        return p!=null && p.isAlive() && !p.isRemoved() && !p.isSpectator()
                && !p.isSleeping() && !p.isUsingItem()
                && p.getMainHandItem().isEmpty() && p.getOffhandItem().isEmpty()
                && IceStatus.clientIcedFist(p);
    }

    private static void draw(PoseStack pose, MultiBufferSource buffers, int light, int overlay,
            AbstractClientPlayer player, ModelPart arm) {
        if (!arm.visible || player.isInvisible() || !visibleFist(player)) return;
        pose.pushPose();
        try {
            arm.translateAndRotate(pose);
            ("slim".equals(player.getModelName()) ? SLIM : WIDE)
                .render(pose, buffers.getBuffer(ICE), light, overlay);
        } finally {
            pose.popPose();
        }
    }

    /**
     * Crystal energy and spiral rime are rendered in the actual posed distal-hand frame.
     * This avoids camera-relative/world-point guesses, particularly on slim and left hands.
     * No invisible emitter persists after the charge or its real ground contact.
     */
    private static void drawCharge(PoseStack pose,MultiBufferSource buffers,int light,int overlay,
                                   AbstractClientPlayer player,ModelPart arm,boolean right,float partial,
                                   boolean firstPerson){
        if(!arm.visible || player.isInvisible() || player.isUsingItem() || ShaderCompat.shadowPass())return;
        float q=IceStompPose.chargeVisual(player,partial);
        if(q<.003f)return;
        float clock=player.tickCount+partial;
        float grow=smooth(q/.18f),visibility=grow*(.55f+.45f*q);
        boolean slim="slim".equals(player.getModelName());
        int side=right?1:-1;
        float radius=(.074f+.116f*q)*grow;
        pose.pushPose();
        try{
            arm.translateAndRotate(pose);
            pose.translate(-side*(slim?.5f:1f)/16f,.646f,-.012f);
            // Complete the textured crystal batch first, then the light accents.
            // Both passes share the real rendered palm and identical geometry.
            chargePass(pose,buffers,q,clock,grow,visibility,radius,side,firstPerson,light,overlay,false);
            chargePass(pose,buffers,q,clock,grow,visibility,radius,side,firstPerson,light,overlay,true);
        }finally{pose.popPose();}
    }

    private static void chargePass(PoseStack pose,MultiBufferSource buffers,float q,float clock,float grow,
                                   float visibility,float radius,int side,boolean firstPerson,int light,
                                   int overlay,boolean glowing){
        float radiance=visibility*(.19f+.81f*smooth(q/.94f));
        VertexConsumer out=buffers.getBuffer(glowing?CHARGE_GLOW:CHARGE_ICE);
        // A compact, slowly twisting crystal core hugs the knuckles;
        // its facets and converging motes become larger/dense with actual charge.
        pose.pushPose();
        pose.mulPose(Axis.YP.rotationDegrees(clock*7.5f*side));
        pose.mulPose(Axis.XP.rotationDegrees(14));
        if(glowing) glowCrystal(pose.last(),out,radius,radius*1.08f,8,radiance,clock,false);
        else crystal(pose.last(),out,radius,radius*1.08f,8,Math.round(222*visibility),light,overlay);
        pose.popPose();

        float density=5+12*q;
        for(int i=0;i<17;i++){
            float admission=Mth.clamp(density-i,0f,1f);
            if(admission<=0f)continue;
            float t=clock/(18f+i%4*2f)+i*.618034f;
            float age=t-Mth.floor(t);
            float fade=smooth(age/.16f)*(1f-smooth((age-.82f)/.18f));
            float angle=(i*2.39996f+age*4.6f+clock*.10f)*side;
            float orbit=radius+(.11f+.15f*q)*(1f-age)*(firstPerson?.8f:1f);
            float height=(.12f+.07f*q)*(1f-age)*(i%2==0?1f:-1f);
            float r=(.013f+.021f*q)*(.72f+.12f*(i%4))*grow;
            int a=Math.round(215*visibility*fade*admission);
            if(a<3)continue;
            // Only a few orbiting facets glitter at any moment. They ride
            // the actual crystals instead of adding an unrelated halo.
            float twinkle=smooth((Mth.sin(clock*.28f+i*2.39996f)+.10f)/1.10f);
            if(glowing && (i%3!=0 || twinkle<.03f))continue;
            pose.pushPose();
            pose.translate(Mth.cos(angle)*orbit,height,Mth.sin(angle)*orbit);
            pose.mulPose(Axis.YP.rotation(angle));
            pose.mulPose(Axis.ZP.rotationDegrees(32+15*(i%3)));
            float h=r*(1.7f+.25f*(i%3));
            if(glowing) glowCrystal(pose.last(),out,r,h,4,radiance*fade*admission*twinkle,clock+i*7f,true);
            else crystal(pose.last(),out,r,h,4,a,light,overlay);
            pose.popPose();
        }
    }

    /**
     * A soft, cool inner highlight and a few thin edge glints follow the actual
     * triangular faces. No enlarged sphere, screen-space billboard or extra
     * light source: the silhouette and Minecraft-like facets stay readable.
     */
    private static void glowCrystal(PoseStack.Pose pose,VertexConsumer out,float radius,float height,
                                    int sides,float strength,float clock,boolean mote){
        if(radius<.001f || height<.001f || strength<.012f)return;
        Vec3 top=new Vec3(0,-height,0),bottom=new Vec3(0,height,0);
        // Offset the accents just beyond their own face to avoid z-fighting.
        double bias=Math.max(.00016,radius*.009);
        for(int i=0;i<sides;i++){
            double t=2*Math.PI*i/sides,n=2*Math.PI*(i+1)/sides;
            Vec3 a=new Vec3(Math.cos(t)*radius,0,Math.sin(t)*radius);
            Vec3 b=new Vec3(Math.cos(n)*radius,0,Math.sin(n)*radius);
            glowFacet(pose,out,top,a,b,bias,strength,clock,2*i,mote);
            glowFacet(pose,out,bottom,b,a,bias,strength,clock,2*i+1,mote);
        }
    }

    private static void glowFacet(PoseStack.Pose pose,VertexConsumer out,Vec3 tip,Vec3 a,Vec3 b,
                                  double bias,float strength,float clock,int index,boolean mote){
        Vec3 normal=a.subtract(tip).cross(b.subtract(tip)).normalize();
        Vec3 lift=normal.scale(bias);
        tip=tip.add(lift); a=a.add(lift); b=b.add(lift);
        Vec3 center=tip.scale(.34).add(a.scale(.33)).add(b.scale(.33));
        float pulse=.76f+.24f*Mth.sin(clock*.20f+index*1.83f);
        if(!mote){
            // Feathered triangular light, concentrated inside each facet.
            // Its transparent corners leave the real ice texture visible.
            Vec3 u=center.lerp(tip,.84),v=center.lerp(a,.70),w=center.lerp(b,.70);
            int peak=Math.round(strength*pulse*(index%4==0?150f:98f));
            lightTriangle(pose,out,center,normal,peak,u,0,v,0);
            lightTriangle(pose,out,center,normal,peak,v,0,w,0);
            lightTriangle(pose,out,center,normal,peak,w,0,u,0);
        }
        if(index%3!=0)return;
        // Taper a small bright glint along a selected crystal ridge. Since the
        // width scales with the face it stays delicate even at maximum charge.
        Vec3 start=tip.lerp(a,.19),end=tip.lerp(a,.88);
        Vec3 middle=tip.lerp(a,.59),inside=middle.lerp(b,mote?.18:.075);
        int sharp=Math.round(strength*(.80f+.20f*pulse)*(mote?190f:202f));
        lightTriangle(pose,out,middle,normal,sharp,inside,Math.round(sharp*.48f),start,0);
        lightTriangle(pose,out,middle,normal,sharp,end,0,inside,Math.round(sharp*.48f));
    }

    private static void lightTriangle(PoseStack.Pose pose,VertexConsumer out,Vec3 core,Vec3 normal,int alpha,
                                      Vec3 a,int aa,Vec3 b,int ba){
        // The native emissive NEW_ENTITY quad format also accepts a repeated
        // terminal vertex for the last (degenerate) half-quad.
        lightPoint(pose,out,core,normal,221,248,255,alpha);
        lightPoint(pose,out,a,normal,110,204,255,aa);
        lightPoint(pose,out,b,normal,110,204,255,ba);
        lightPoint(pose,out,b,normal,110,204,255,ba);
    }

    private static void lightPoint(PoseStack.Pose pose,VertexConsumer out,Vec3 p,Vec3 n,int r,int g,int b,int a){
        out.vertex(pose.pose(),(float)p.x,(float)p.y,(float)p.z).color(r,g,b,a).uv(.5f,.5f)
                .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LightTexture.FULL_BRIGHT)
                .normal(pose.normal(),(float)n.x,(float)n.y,(float)n.z).endVertex();
    }

    /** Convex faceted grains use outward triangle normals and the existing ice texture. */
    private static void crystal(PoseStack.Pose pose,VertexConsumer out,float radius,float height,
                                int sides,int alpha,int light,int overlay){
        if(radius<.001f || height<.001f || alpha<1)return;
        Vec3 top=new Vec3(0,-height,0),bottom=new Vec3(0,height,0);
        for(int i=0;i<sides;i++){
            double t=2*Math.PI*i/sides,n=2*Math.PI*(i+1)/sides;
            Vec3 a=new Vec3(Math.cos(t)*radius,0,Math.sin(t)*radius);
            Vec3 b=new Vec3(Math.cos(n)*radius,0,Math.sin(n)*radius);
            triangle(pose,out,top,a,b,alpha,light,overlay,i);
            triangle(pose,out,bottom,b,a,alpha,light,overlay,i+1);
        }
    }

    private static void triangle(PoseStack.Pose pose,VertexConsumer out,Vec3 a,Vec3 b,Vec3 c,
                                 int alpha,int light,int overlay,int i){
        Vec3 n=b.subtract(a).cross(c.subtract(a)).normalize();
        float u=(i%3)*.23f;
        // NEW_ENTITY QUADS: a repeated last vertex supplies a degenerate second triangle.
        point(pose,out,a,n,u+.11f,.05f,alpha,light,overlay);
        point(pose,out,b,n,u,.82f,alpha,light,overlay);
        point(pose,out,c,n,u+.22f,.82f,alpha,light,overlay);
        point(pose,out,c,n,u+.22f,.82f,alpha,light,overlay);
    }

    private static void point(PoseStack.Pose pose,VertexConsumer out,Vec3 p,Vec3 n,float u,float v,
                              int a,int light,int overlay){
        out.vertex(pose.pose(),(float)p.x,(float)p.y,(float)p.z)
            .color(209,241,255,a).uv(u,v).overlayCoords(overlay).uv2(light)
            .normal(pose.normal(),(float)n.x,(float)n.y,(float)n.z).endVertex();
    }

    private static float smooth(float q){
        q=Mth.clamp(q,0f,1f);
        return q*q*(3f-2f*q);
    }
}