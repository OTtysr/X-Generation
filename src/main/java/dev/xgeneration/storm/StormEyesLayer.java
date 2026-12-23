package dev.xgeneration.storm;

import dev.xgeneration.client.ShaderCompat;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.kosmx.playerAnim.api.firstPerson.FirstPersonMode;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;

/** Full-bright pixels and a tiny weather spark on the actual Steve/Alex head plane. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
public final class StormEyesLayer extends RenderLayer<AbstractClientPlayer,PlayerModel<AbstractClientPlayer>> {
    private static final double VIEW_SQR=36*36;
    // Vanilla 64x64 face: UV (9..10,12) and (13..14,12), model pixels -3..-1/+1..+3.
    // Just forward of the skin and still behind the opaque second layer's front at -4.5.
    private static final float PIXEL=1f/16f, FRONT=-4.027f*PIXEL;
    private static final RenderType GLOW=EyeMaterial.eyes();

    private StormEyesLayer(PlayerRenderer renderer) { super(renderer); }

    @SubscribeEvent
    public static void layers(EntityRenderersEvent.AddLayers event) {
        for (String skin:event.getSkins())
            if (event.getSkin(skin) instanceof PlayerRenderer renderer) renderer.addLayer(new StormEyesLayer(renderer));
    }

    static int visibleEyeFlags(AbstractClientPlayer actor) {
        var mc=Minecraft.getInstance();
        if (actor==null || mc.level==null || mc.level!=actor.level() || mc.player==null || !actor.isAlive()
                || actor.isInvisible() || actor.isInvisibleTo(mc.player) || actor.isSpectator()
                || !actor.getItemBySlot(EquipmentSlot.HEAD).isEmpty()
                || FirstPersonMode.isFirstPersonPass()
                || (mc.getCameraEntity()==actor && mc.options.getCameraType().isFirstPerson())
                || actor.distanceToSqr(mc.gameRenderer.getMainCamera().getPosition())>VIEW_SQR) return 0;
        int eyes=StormControls.eyeGlowState(actor)&(StormControls.EYE_POWERED|StormControls.EYE_WEATHER_ARCS);
        if (StormControls.sparkFxTicks(actor)>0) eyes|=StormControls.EYE_POWERED|StormControls.EYE_WEATHER_ARCS;
        return eyes;
    }

    @Override
    public void render(PoseStack pose,MultiBufferSource buffers,int light,AbstractClientPlayer actor,
                       float swing,float amount,float partial,float age,float yaw,float pitch) {
        if (ShaderCompat.shadowPass()) return;
        int flags=visibleEyeFlags(actor);
        var head=getParentModel().head;
        if ((flags&StormControls.EYE_POWERED)==0 || !head.visible) return;

        pose.pushPose();
        try {
            // This includes native locomotion and PlayerAnimator's rendered head rotations.
            head.translateAndRotate(pose);
            Matrix4f matrix=pose.last().pose();
            var eyeType = ShaderCompat.shaderPackActive() ? StormParticleMaterials.EYES : GLOW;
            VertexConsumer out=StormParticleMaterials.colored(buffers, eyeType);
            double clock=actor.tickCount+Mth.clamp(partial,0f,1f);
            float live=smooth((StormControls.sparkFxTicks(actor)-partial)/12f);
            eye(out,matrix,-3,-1,live);
            eye(out,matrix,1,3,live);
            if ((flags&StormControls.EYE_WEATHER_ARCS)!=0) {
                weatherSpark(out,matrix,actor.getId(),clock,-1,live);
                weatherSpark(out,matrix,actor.getId(),clock,1,live);
            }
        } finally {
            pose.popPose();
        }
    }

    private static void eye(VertexConsumer out,Matrix4f matrix,float x0,float x1,float live) {
        // A cool, clean edge, neutral white body and a narrow bright reflection. All remain strictly
        // within the original two eye pixels so even dark or high-contrast skins don't gain a mask.
        box(out,matrix,x0+.014f,x1-.014f,-3.988f,-3.012f,0xc4dff5,237);
        box(out,matrix,x0+.093f,x1-.093f,-3.91f,-3.11f,0xeef7ff,230);
        box(out,matrix,x0+.16f,x1-.16f,-3.90f,-3.28f,0xffffff,225+(int)(30*live));
        float edge=x0<0 ? x0+.20f : x1-.56f;
        box(out,matrix,edge,edge+.36f,-3.93f,-3.75f,0xffffff,248);
    }

    private static void weatherSpark(VertexConsumer out,Matrix4f matrix,int owner,double clock,int side,float live) {
        // Stagger by actor, not eye: both corners share the exact same pulse and root height.
        int gate=20;
        double seededClock=clock+Math.floorMod(owner*13L,gate);
        long cycle=(long)Math.floor(seededClock/gate);
        long pulseSeed=cycle*595217L+owner*18169L;
        double life=7.2+1.8*noise(pulseSeed,2);
        float t=(float)((seededClock-cycle*gate)/life);
        if (t<0f || t>=1f) return;

        // The front grows from the outer eye pixel along a short, always rising path.
        float reach=4f*smooth(t/.52f);
        float pulse=smooth(t/.12f)*(1f-smooth((t-.55f)/.45f));
        // Avoid a subpixel first segment appearing for only one side at the length cutoff.
        if (reach<=.025f || pulse<=.004f) return;
        long seed=pulseSeed+side*471931L;
        float rootY=-3.51f+(float)(noise(pulseSeed,8)-.5)*.13f;
        float y1=rootY-(.26f+(float)noise(seed,9)*.14f);
        float y2=y1-(.29f+(float)noise(seed,10)*.13f);
        float y3=y2-(.41f+(float)noise(seed,11)*.15f);
        float y4=y3-(.42f+(float)noise(seed,12)*.17f)-.19f*live;
        float x1=3.37f+(float)noise(seed,5)*.11f;
        float x2=3.19f+(float)noise(seed,6)*.13f;
        float x3=3.63f+(float)noise(seed,7)*.13f;
        float x4=3.79f+(float)noise(seed,13)*.10f;
        int alpha=(int)(255f*Math.min(1,pulse*(.984f+.30f*live)));
        float width=1f+.33f*live;

        sparkStep(out,matrix,side,reach,2.97f,rootY,x1,y1,.17f*width,.15f*width,alpha,alpha);
        sparkStep(out,matrix,side,reach-1f,x1,y1,x2,y2,.15f*width,.13f*width,alpha,alpha*9/10);
        sparkStep(out,matrix,side,reach-2f,x2,y2,x3,y3,.13f*width,.10f*width,alpha*9/10,alpha*3/4);
        sparkStep(out,matrix,side,reach-3f,x3,y3,x4,y4,.10f*width,.027f*width,alpha*3/4,0);
        if (noise(seed,4)>.54f-.17f*live)
            sparkStep(out,matrix,side,(reach-1.2f)*.76f,x1,y1,x1+.28f,y1-.34f,
                    .068f*width,.018f*width,alpha/2,0);
    }

    private static float smooth(float t) {
        t=Mth.clamp(t,0f,1f);
        return t*t*(3f-2f*t);
    }

    private static void sparkStep(VertexConsumer out,Matrix4f m,int side,float front,
                                  float ax,float ay,float bx,float by,float wa,float wb,int aa,int ab) {
        if (front<=0f) return;
        float u=Math.min(front,1f);
        float dimTip=Math.min(1f,front*1.4f);
        spark(out,m,side*ax,ay,side*Mth.lerp(u,ax,bx),Mth.lerp(u,ay,by),
                wa,Mth.lerp(u,wa,wb)*dimTip,aa,(int)(Mth.lerp(u,aa,ab)*dimTip));
    }

    private static void spark(VertexConsumer out,Matrix4f m,float ax,float ay,float bx,float by,
                              float start,float end,int aa,int ab) {
        float dx=bx-ax,dy=by-ay,len=Mth.sqrt(dx*dx+dy*dy);
        if (len<.01f) return;
        float nx=-dy/len,ny=dx/len;
        strip(out,m,ax,ay,bx,by,nx,ny,start,end,aa*3/5,ab*3/5,0xe7a215);
        strip(out,m,ax,ay,bx,by,nx,ny,start*.55f,end*.55f,aa,ab,0xffdf52);
    }

    private static void strip(VertexConsumer out,Matrix4f m,float ax,float ay,float bx,float by,float nx,float ny,
                              float start,float end,int aa,int ab,int rgb) {
        vertex(out,m,ax-nx*start,ay-ny*start,rgb,aa);
        vertex(out,m,ax+nx*start,ay+ny*start,rgb,aa);
        vertex(out,m,bx+nx*end,by+ny*end,rgb,ab);
        vertex(out,m,bx-nx*end,by-ny*end,rgb,ab);
    }

    private static void box(VertexConsumer out,Matrix4f m,float x0,float x1,float y0,float y1,int rgb,int alpha) {
        vertex(out,m,x0,y0,rgb,alpha);vertex(out,m,x0,y1,rgb,alpha);
        vertex(out,m,x1,y1,rgb,alpha);vertex(out,m,x1,y0,rgb,alpha);
    }

    private static void vertex(VertexConsumer out,Matrix4f m,float x,float y,int rgb,int alpha) {
        out.vertex(m,x*PIXEL,y*PIXEL,FRONT).color(rgb>>16&255,rgb>>8&255,rgb&255,alpha).endVertex();
    }

    private static double noise(long seed,int i) {
        long s=seed+i*0x9E3779B97F4A7C15L;
        s=(s^(s>>>30))*0xBF58476D1CE4E5B9L;
        s=(s^(s>>>27))*0x94D049BB133111EBL;
        return ((s^(s>>>31))>>>11)*0x1.0p-53;
    }

    private static final class EyeMaterial extends RenderType {
        private EyeMaterial() {
            super("storm_eye_base",DefaultVertexFormat.POSITION_COLOR,VertexFormat.Mode.QUADS,
                    256,false,false,()->{},()->{});
        }

        static RenderType eyes() {
            return create("xgeneration_storm_eye_glow",DefaultVertexFormat.POSITION_COLOR,VertexFormat.Mode.QUADS,
                    256,false,false,CompositeState.builder()
                            .setShaderState(new ShaderStateShard(GameRenderer::getPositionColorShader))
                            .setTransparencyState(TRANSLUCENT_TRANSPARENCY).setCullState(CULL)
                            .setDepthTestState(LEQUAL_DEPTH_TEST).setWriteMaskState(COLOR_WRITE)
                            .createCompositeState(false));
        }
    }
}
