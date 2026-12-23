package dev.xgeneration.storm;

import dev.xgeneration.client.ShaderCompat;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.xgeneration.XGeneration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.event.RenderLivingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Character-bound skin arcs for the already-applied Storm paralysis effect. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class StormParalysisFx {
    private static final int MAX_VISIBLE=16;
    private static final double TAU=Math.PI*2, VIEW=29, VIEW_SQR=VIEW*VIEW;
    private static final Vec3 UP=new Vec3(0,1,0);
    private static final RenderType ELECTRIC=Material.createType();
    private static final MultiBufferSource.BufferSource BUFFER=MultiBufferSource.immediate(new BufferBuilder(8192));
    private static final Map<Integer,LivingEntity> VISIBLE=new HashMap<>();
    private static ClientLevel world;

    private StormParalysisFx() {}

    private static void useLevel(ClientLevel level) {
        if (world==level) return;
        world=level;
        VISIBLE.clear();
    }

    private static boolean shown(Minecraft mc,LivingEntity entity) {
        return mc.player!=null && entity.level()==world && entity.isAlive() && !entity.isRemoved()
                && !entity.isSpectator() && !entity.isInvisibleTo(mc.player)
                && !(entity==mc.getCameraEntity() && mc.options.getCameraType().isFirstPerson())
                && StormParalysis.visualTicks(entity)>0;
    }

    @SubscribeEvent
    public static void visible(RenderLivingEvent.Post<?,?> event) {
        Minecraft mc=Minecraft.getInstance();
        useLevel(mc.level);
        LivingEntity entity=event.getEntity();
        if (world==null || !shown(mc,entity)) return;
        Vec3 camera=mc.gameRenderer.getMainCamera().getPosition();
        double distance=entity.distanceToSqr(camera);
        if (distance>VIEW_SQR) return;
        if (VISIBLE.size()>=MAX_VISIBLE && !VISIBLE.containsKey(entity.getId())) {
            LivingEntity farthest=null;
            for (LivingEntity candidate:VISIBLE.values()) {
                double candidateDistance=candidate.distanceToSqr(camera);
                if (candidateDistance>distance) { farthest=candidate; distance=candidateDistance; }
            }
            if (farthest==null) return;
            VISIBLE.remove(farthest.getId());
        }
        VISIBLE.put(entity.getId(),entity);
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut ignored) { useLevel(null); }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage()!=RenderLevelStageEvent.Stage.AFTER_WEATHER || ShaderCompat.shadowPass()) return;
        Minecraft mc=Minecraft.getInstance();
        useLevel(mc.level);
        if (world==null || VISIBLE.isEmpty()) return;
        Vec3 camera=event.getCamera().getPosition();
        var subjects=new ArrayList<>(VISIBLE.values());
        VISIBLE.clear();
        subjects.sort(Comparator.comparingDouble(e->e.distanceToSqr(camera)));
        var passMaterial = ShaderCompat.lightType(ELECTRIC);
        var draw=new Draw(ShaderCompat.lightBuffer(BUFFER, passMaterial),camera);
        try {
            for (LivingEntity target:subjects) {
                if (!shown(mc,target)) continue;
                double d=target.distanceToSqr(camera);
                boolean reduced=d>16*16 || mc.options.particles().get()!=ParticleStatus.ALL;
                draw.subject(target,event.getPartialTick(),reduced);
            }
        } finally { BUFFER.endBatch(passMaterial); }
    }

    private static double smooth(double v) {
        double t=Mth.clamp(v,0,1);
        return t*t*(3-2*t);
    }

    private static double hash(long seed,int slot) {
        long v=seed+slot*0x9E3779B97F4A7C15L;
        v=(v^(v>>>30))*0xBF58476D1CE4E5B9L;
        v=(v^(v>>>27))*0x94D049BB133111EBL;
        return ((v^(v>>>31))>>>11)*0x1.0p-53;
    }

    private record Body(Vec3 feet,double height,double radius,double yaw) {
        Vec3 at(double theta,double y,double r) {
            double a=theta+yaw;
            return feet.add(Math.cos(a)*r,height*y,Math.sin(a)*r);
        }
    }

    private record Draw(VertexConsumer out,Vec3 camera) {
        private void subject(LivingEntity entity,float partial,boolean reduced) {
            Vec3 feet=entity.getPosition(partial);
            double remaining=StormParalysis.visualTicks(entity)-partial;
            double time=entity.tickCount+partial;
            double opacity=smooth(remaining/1.75)*smooth((VIEW-camera.distanceTo(feet))/5.8);
            if (opacity<.008) return;
            double radius=Mth.clamp(entity.getBbWidth()*.65+.118,.23,2.5);
            double height=Mth.clamp(entity.getBbHeight(),.33,5.5);
            double yaw=Math.toRadians(-Mth.rotLerp(partial,entity.yBodyRotO,entity.yBodyRot));
            long id=entity.getUUID().getLeastSignificantBits();
            Body body=new Body(feet,height,radius,yaw);

            // Offset opposite-side torso wisps so there's readable motion from any viewing angle.
            coil(body,time,id,0,.58,.320,2.55,opacity,reduced);
            coil(body,time,id,1,.58,-.27,2.32,.93*opacity,reduced);
            coil(body,time,id,2,.28,.28,2.10,.87*opacity,reduced);
            if (!reduced) coil(body,time,id,3,.83,-.15,2.13,.84*opacity,false);
        }

        private void coil(Body body,double time,long id,int layer,double y,double climb,double sweep,
                          double opacity,boolean reduced) {
            double clock=time+(layer&1)*1.12+layer*.39;
            long beat=(long)(clock/2.85);
            double phase=clock-beat*2.85;
            long seed=id+layer*125689L+beat*667133L;
            double azimuth=TAU*hash(id,11)+time*.23+layer*TAU/4+(hash(seed,3)-.5)*.39;
            int steps=reduced ? 6 : 8;
            Vec3 last=null;
            double size=Mth.clamp((body.radius+.21)*.158,.065,.19);
            for (int i=0;i<=steps;i++) {
                double t=i/(double)steps;
                double zig=(hash(seed,i+11)-.5)*Math.sin(Math.PI*t);
                double angle=azimuth+(t-.5)*sweep+.58*zig;
                double vertical=Mth.clamp(y+(t-.5)*climb+zig*.19,.09,.98);
                double outside=body.radius*(.90+.14*Math.sin(Math.PI*t))+.063*(hash(seed,33+i)-.3);
                Vec3 point=body.at(angle,vertical,outside);
                double a=opacity*(.69+.31*Math.sin(Math.PI*(phase+.40)/3.65));
                if (last!=null) {
                    double factor=.56+.44*Math.sin(Math.PI*(i-.50)/steps);
                    line(last,point,size*(.72+.28*factor),a*factor);
                }
                if (i==steps/2 || !reduced && layer%2==0 && i==steps-2) {
                    double side=i==steps/2 ? 1 : -1;
                    Vec3 knee=body.at(angle+side*.20,Mth.clamp(vertical+side*.075,.06,.99),outside+.095);
                    Vec3 tip=body.at(angle+side*.37,Mth.clamp(vertical+side*.125,.06,1.02),outside+.095);
                    line(point,knee,size*.55,a*.72);
                    line(knee,tip,size*.37,a*.52);
                }
                last=point;
            }
        }

        private void line(Vec3 a,Vec3 b,double width,double alpha) {
            Vec3 d=b.subtract(a);
            double len=d.lengthSqr();
            if (len<.000005) return;
            double course=Mth.clamp(camera.subtract(a).dot(d)/len,0,1);
            alpha*=smooth((camera.distanceTo(a.add(d.scale(course)))-.27)/.79);
            if (alpha<.012) return;
            Vec3 across=d.cross(a.lerp(b,.5).subtract(camera)).normalize();
            if (across.lengthSqr()<.02) across=d.cross(UP).normalize();
            Vec3 edge=across.scale(width);
            strand(a,b,edge,0x3c76df,.62*alpha);
            strand(a,b,edge.scale(.66),0x91d6ff,.88*alpha);
            strand(a,b,edge.scale(.29),0xf5fdff,alpha);
        }

        private void strand(Vec3 a,Vec3 b,Vec3 edge,int color,double alpha) {
            vertex(a.subtract(edge),color,0);vertex(b.subtract(edge),color,0);
            vertex(b,color,alpha);vertex(a,color,alpha);
            vertex(a,color,alpha);vertex(b,color,alpha);
            vertex(b.add(edge),color,0);vertex(a.add(edge),color,0);
        }

        private void vertex(Vec3 p,int color,double alpha) {
            Vec3 pos=p.subtract(camera);
            out.vertex(pos.x,pos.y,pos.z)
                    .color(color>>16&255,color>>8&255,color&255,Mth.clamp((int)(alpha*255),0,255)).endVertex();
        }
    }

    private static final class Material extends RenderType {
        private Material() {
            super("xgeneration_storm_paralysis_base",DefaultVertexFormat.POSITION_COLOR,VertexFormat.Mode.QUADS,
                    256,false,false,()->{},()->{});
        }

        static RenderType createType() {
            return create("xgeneration_storm_paralysis_electric",DefaultVertexFormat.POSITION_COLOR,
                    VertexFormat.Mode.QUADS,8192,false,true,CompositeState.builder()
                            .setShaderState(new ShaderStateShard(GameRenderer::getPositionColorShader))
                            .setTransparencyState(TRANSLUCENT_TRANSPARENCY).setCullState(NO_CULL)
                            .setDepthTestState(LEQUAL_DEPTH_TEST).setWriteMaskState(COLOR_WRITE)
                            .createCompositeState(false));
        }
    }
}
