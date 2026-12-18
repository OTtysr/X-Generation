package dev.xgeneration.storm;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.EnumMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** One depth-tested, normal-alpha fullbright batch for every Thunder Infusion scene. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class StormInfusionVisuals {
    private static final int MAX_SCENES=72, DEFAULT_LIMIT=1600, GATHER_LIMIT=3400, MAX_CUES_PER_TICK=24;
    private static final RenderType TYPE=RenderType.entityTranslucentEmissive(
            XGeneration.id("textures/vfx/energy_beam.png"),false);
    private static final MultiBufferSource.BufferSource BUFFER=MultiBufferSource.immediate(new BufferBuilder(65536));
    private static final float U=64.5f/128f,V=48.5f/128f;
    private static final Vec3 UP=new Vec3(0,1,0), EAST=new Vec3(1,0,0);
    private static final EnumMap<StormInfusionFx.Kind,StormInfusionFx.Cue> LATEST=
            new EnumMap<>(StormInfusionFx.Kind.class);
    private static final ArrayDeque<Scene> SCENES=new ArrayDeque<>();
    private static ClientLevel level;
    private static long cueTick=Long.MIN_VALUE;
    private static int cuesThisTick,lastSegments;
    private record Scene(long started,int life,Frame frame) {}
    @FunctionalInterface interface Frame { void draw(Painter painter,float progress); }

    private StormInfusionVisuals() {}

    private static void useLevel(ClientLevel current) {
        if(level==current)return;
        level=current;
        SCENES.clear();
        LATEST.clear();
        cueTick=Long.MIN_VALUE;
        lastSegments=0;
    }

    static StormInfusionFx.Cue lastCue(StormInfusionFx.Kind kind) {
        useLevel(Minecraft.getInstance().level);
        return LATEST.get(kind);
    }

    static int lastSegments() { return lastSegments; }

    static boolean isShadowPass() { return SHADOW.rendering(); }

    static void accept(StormInfusionFx.Cue cue) {
        Minecraft mc=Minecraft.getInstance();
        useLevel(mc.level);
        if(level==null || mc.player==null || !level.dimension().location().equals(cue.dimension())
                || !StormInfusionFx.finite(cue.a()) || !StormInfusionFx.finite(cue.b())
                || !Float.isFinite(cue.strength()) || mc.player.distanceToSqr(cue.a())>96*96) return;
        long now=level.getGameTime();
        if(now!=cueTick){cueTick=now;cuesThisTick=0;}
        if(cuesThisTick++>=MAX_CUES_PER_TICK)return;
        LATEST.put(cue.kind(),cue);
        switch(cue.kind()) {
            case AURA_ON -> StormInfusionAuraFx.accept(cue);
            case MELEE, CHAIN, THUNDER_LANCE -> StormInfusionMeleeFx.accept(cue);
            case DASH_START, DASH_STEP, DASH_HIT -> StormInfusionDashFx.accept(cue);
            case SKY_CHARGE, SKY_STRIKE -> StormInfusionSkyFx.accept(cue);
            case RECHARGE_HIT -> StormRechargeFx.accept(cue);
            case AVATAR_START, AVATAR_PULSE, AVATAR_END -> StormAvatarFx.accept(cue);
        }
    }

    static void add(int lifetime,Frame frame) {
        if(level==null || frame==null || lifetime<1)return;
        if(SCENES.size()>=MAX_SCENES)SCENES.removeFirst();
        SCENES.addLast(new Scene(level.getGameTime(),Math.min(64,lifetime),frame));
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        var stage=event.getStage();
        if(stage!=RenderLevelStageEvent.Stage.AFTER_PARTICLES && stage!=RenderLevelStageEvent.Stage.AFTER_WEATHER)return;
        // Vanilla renders clouds after particles. Near-camera translucent lightning would
        // otherwise write depth before the clouds and punch holes in their undersides.
        boolean gathering=StormRechargeCloud.cover(event.getPartialTick())>0;
        if(gathering!=(stage==RenderLevelStageEvent.Stage.AFTER_WEATHER))return;
        useLevel(Minecraft.getInstance().level);
        lastSegments=0;
        if(level==null || SHADOW.rendering())return;
        long now=level.getGameTime();
        SCENES.removeIf(scene->now<scene.started || now-scene.started>=scene.life);
        if(!gathering && SCENES.isEmpty())return;
        // At AFTER_WEATHER LevelRenderer has already multiplied the camera pose into
        // RenderSystem's model-view stack. Submit camera-relative vertices exactly once.
        var pose=gathering ? new PoseStack().last() : event.getPoseStack().last();
        var painter=new Painter(BUFFER.getBuffer(TYPE),pose,event.getCamera().getPosition(),
                gathering ? GATHER_LIMIT : DEFAULT_LIMIT);
        // Prefer new motion geometry if dozens of nearby players reach the render budget.
        try {
            for(var it=SCENES.descendingIterator();it.hasNext() && painter.count<painter.limit;){
                Scene scene=it.next();
                float t=Mth.clamp((now-scene.started+event.getPartialTick())/scene.life,0,1);
                scene.frame.draw(painter,t);
            }
            if(gathering)StormRechargeCloud.illuminate(painter,event.getPartialTick());
            lastSegments=painter.count;
        } finally {
            BUFFER.endBatch(TYPE);
            if(painter.corona!=null)painter.corona.flush();
        }
    }

    static final class Painter {
        private final VertexConsumer consumer;
        private final PoseStack.Pose pose;
        private final Vec3 camera;
        private final int limit;
        private int count;
        private StormCorona corona;

        void light(Vec3 center,double radius,double squash,int color,double alpha) {
            if(corona==null)corona=new StormCorona();
            corona.light(pose.pose(),center.subtract(camera),radius,squash,color,alpha,false);
        }

        void cloudLight(Vec3 center,double radius,int color,double alpha) {
            if(corona==null)corona=new StormCorona();
            corona.light(pose.pose(),center.subtract(camera),radius,1,color,alpha,true);
        }

        private Painter(VertexConsumer consumer,PoseStack.Pose pose,Vec3 camera,int limit) {
            this.limit=limit;
            this.consumer=consumer;this.pose=pose;this.camera=camera;
        }

        Vec3 camera() { return camera; }

        void segment(Vec3 a,Vec3 b,double halfWidth,int rgb,float alpha) {
            if(count>=limit || alpha<.004 || halfWidth<=0 || !Double.isFinite(halfWidth))return;
            Vec3 delta=b.subtract(a);
            if(!StormInfusionFx.finite(delta) || delta.lengthSqr()<1e-8 || delta.lengthSqr()>48*48)return;
            Vec3 dir=delta.normalize();
            Vec3 x=dir.cross(Math.abs(dir.y)>.90 ? EAST : UP).normalize();
            double w=Math.min(halfWidth,.85);
            Vec3 y=dir.cross(x).scale(w*.80);
            x=x.scale(w);
            quad(a.subtract(x),b.subtract(x),b.add(x),a.add(x),rgb,alpha,alpha);
            quad(a.subtract(y),b.subtract(y),b.add(y),a.add(y),rgb,alpha*.70f,alpha*.70f);
        }

        /** Soft light envelope around a world-space stroke, not a postprocess or screen flare. */
        void glow(Vec3 a,Vec3 b,double radius,int rgb,float opacity) {
            if(count+2>=limit || !StormInfusionFx.finite(a) || !StormInfusionFx.finite(b)
                    || radius<.01 || !Double.isFinite(radius) || opacity<.008f)return;
            Vec3 axis=b.subtract(a);
            Vec3 middle=a.lerp(b,.5);
            Vec3 side=axis.cross(camera.subtract(middle));
            if(side.lengthSqr()<1e-7) side=axis.cross(Math.abs(axis.y)>Math.abs(axis.x) ? EAST : UP);
            if(side.lengthSqr()<1e-7 || middle.distanceToSqr(camera)>72*72)return;
            side=side.normalize().scale(Math.min(radius,1.65));
            float falloff=Mth.clamp((float)((middle.distanceTo(camera)-.9)/2.4),0,1);
            int inner=Math.round(Mth.clamp(opacity*falloff,0,.56f)*255);
            if(inner<3)return;
            count+=2;
            vertex(a.subtract(side),rgb,0);vertex(b.subtract(side),rgb,0);
            vertex(b,rgb,inner);vertex(a,rgb,inner);
            vertex(a,rgb,inner);vertex(b,rgb,inner);
            vertex(b.add(side),rgb,0);vertex(a.add(side),rgb,0);
        }

        void quad(Vec3 a,Vec3 b,Vec3 c,Vec3 d,int rgb,float alphaA,float alphaB) {
            if(count>=limit || !StormInfusionFx.finite(a) || !StormInfusionFx.finite(b)
                    || !StormInfusionFx.finite(c) || !StormInfusionFx.finite(d))return;
            Vec3 center=a.add(b).add(c).add(d).scale(.25);
            double distance=camera.distanceTo(center);
            if(distance>120)return;
            // Fade the peak close to the camera rather than using a screen-filling flash.
            float fade=Mth.clamp((float)((distance-.30)/1.35),0,1);
            int l=Math.round(Mth.clamp(alphaA*fade,0,.93f)*255);
            int r=Math.round(Mth.clamp(alphaB*fade,0,.93f)*255);
            if(Math.max(l,r)<2)return;
            count++;
            vertex(a,rgb,l);vertex(b,rgb,r);vertex(c,rgb,r);vertex(d,rgb,l);
        }

        private void vertex(Vec3 point,int rgb,int alpha) {
            Vec3 rel=point.subtract(camera);
            consumer.vertex(pose.pose(),(float)rel.x,(float)rel.y,(float)rel.z)
                    .color(rgb>>16&255,rgb>>8&255,rgb&255,alpha).uv(U,V)
                    .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LightTexture.FULL_BRIGHT)
                    .normal(pose.normal(),0,1,0).endVertex();
        }
    }

    private record Shadow(Object api,Method method) {
        boolean rendering() {
            if(api==null)return false;
            try{return Boolean.TRUE.equals(method.invoke(api));}
            catch(ReflectiveOperationException | LinkageError ignored){return false;}
        }
        static Shadow find() {
            for(String name:new String[]{"net.irisshaders.iris.api.v0.IrisApi","net.coderbot.iris.api.v0.IrisApi"}){
                try {
                    Class<?> type=Class.forName(name);
                    return new Shadow(type.getMethod("getInstance").invoke(null),type.getMethod("isRenderingShadowPass"));
                } catch(ReflectiveOperationException | LinkageError ignored) {}
            }
            return new Shadow(null,null);
        }
    }
    private static final Shadow SHADOW=Shadow.find();
}
