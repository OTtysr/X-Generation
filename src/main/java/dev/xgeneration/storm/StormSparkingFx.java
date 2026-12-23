package dev.xgeneration.storm;

import dev.xgeneration.client.ShaderCompat;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import org.joml.Vector3f;

/** Client-only white aura for the accepted Sparking lease. No light, damage or weather writes. */
final class StormSparkingFx {
    private static final int DRAW_LIMIT=8, BURST_LIMIT=16;
    private static final double VIEW=38, TAU=2*Math.PI;
    private static final Vec3 UP=new Vec3(0,1,0), RIGHT=new Vec3(1,0,0);
    private static final int HAZE=0xb4c9df, FROST=0xe4f4ff, WHITE=0xffffff;
    private static final DustParticleOptions MOTE=new DustParticleOptions(new Vector3f(.93f,.97f,1f),.78f);
    private static final RenderType AIR=Material.make();
    private static final MultiBufferSource.BufferSource BUFFER=MultiBufferSource.immediate(new BufferBuilder(16384));
    private static final Map<Integer,Flare> FLARES=new HashMap<>();
    private static ClientLevel world;

    private record Flare(UUID id,long end,Vec3 origin) {}
    private record Actor(AbstractClientPlayer player,int left,double distance) {}

    private StormSparkingFx() {}

    private static void useLevel(ClientLevel next) {
        if (world!=next) { world=next;FLARES.clear(); }
    }

    private static boolean visible(Minecraft mc,AbstractClientPlayer p) {
        return p.isAlive() && !p.isRemoved() && !p.isSpectator() && !p.isInvisible() && !p.isInvisibleTo(mc.player);
    }

    private static ArrayList<Actor> subjects(Minecraft mc,Vec3 camera) {
        var subjects=new ArrayList<Actor>();
        for (AbstractClientPlayer p:world.players()) {
            int left=StormControls.sparkFxTicks(p);
            if (left<=0 || !visible(mc,p)) continue;
            double distance=p.distanceToSqr(camera);
            if (distance<=VIEW*VIEW) subjects.add(new Actor(p,left,distance));
        }
        subjects.sort(Comparator.comparingDouble(Actor::distance));
        return subjects;
    }

    private static Vec3 origin(Actor actor,long now) {
        var player=actor.player;
        Flare old=FLARES.get(player.getId());
        if (old!=null && old.id.equals(player.getUUID()) && Math.abs(old.end-(now+actor.left))<=5) return old.origin;
        // Age comes from the server's remaining ticks: a late observer may see the live tail,
        // but neither tracking nor a refresh restarts the ring from its first frame.
        Vec3 feet=player.position();
        if (FLARES.size()<BURST_LIMIT || old!=null)
            FLARES.put(player.getId(),new Flare(player.getUUID(),now+actor.left,feet));
        return feet;
    }

    static void tickFromWeather(Minecraft mc) {
        useLevel(mc.level);
        if (world==null || mc.player==null || mc.isPaused()) return;
        long now=world.getGameTime();
        FLARES.values().removeIf(flare->now>=flare.end-StormControls.SPARKING_TICKS+16);
        Vec3 camera=mc.gameRenderer.getMainCamera().getPosition();
        int particleBudget=18;
        int count=0;
        for (Actor actor:subjects(mc,camera)) {
            int elapsed=StormControls.SPARKING_TICKS-actor.left;
            var player=actor.player;
            long seed=player.getUUID().getLeastSignificantBits();
            if (++count>DRAW_LIMIT) break;
            Vec3 source=elapsed<14 ? origin(actor,now) : null;
            if (source!=null && elapsed<11 && (elapsed&1)==0 && actor.distance<23*23) {
                // Restrained depth-tested native accent, sharing the shape of the rendered flash.
                double radius=.64+2.40*smooth((elapsed+.5)/11.0);
                int limit=mc.options.particles().get()==ParticleStatus.ALL?6:3;
                for (int i=0;i<limit && particleBudget>0;i++,particleBudget--) {
                    double theta=TAU*(i/(double)limit+hash(seed,34)+elapsed*.026);
                    Vec3 dir=new Vec3(Math.cos(theta),0,Math.sin(theta));
                    mote(source.add(dir.scale(radius)).add(0,.31+hash(seed+elapsed,i)*.44,0),
                            dir.scale(.025).add(0,.034,0));
                }
            } else if (elapsed>=10 && actor.left>20 && particleBudget>0 && actor.distance<18*18
                    && (now+player.getId())%4==0) {
                double a=TAU*hash(seed+now,61);
                Vec3 pos=player.position().add(Math.cos(a)*.63,player.getBbHeight()*(.38+.49*hash(seed+now,64)),Math.sin(a)*.63);
                if (pos.distanceToSqr(camera)>.7) {
                    mote(pos,new Vec3(Math.cos(a)*.028,.056,Math.sin(a)*.028));
                    particleBudget--;
                }
            }
        }
    }

    private static void mote(Vec3 p,Vec3 motion) {
        world.addParticle(MOTE,p.x,p.y,p.z,motion.x,motion.y,motion.z);
    }

    static void renderFromWeather(RenderLevelStageEvent event,Minecraft mc) {
        useLevel(mc.level);
        if (world==null || mc.player==null) return;
        Vec3 camera=event.getCamera().getPosition();
        var actors=subjects(mc,camera);
        if (actors.isEmpty()) return;
        var passMaterial = ShaderCompat.lightType(AIR);
        var draw=new Draw(ShaderCompat.lightBuffer(BUFFER, passMaterial),camera);
        float pt=Mth.clamp(event.getPartialTick(),0,1);
        long now=world.getGameTime();
        try {
            for (int i=0;i<Math.min(DRAW_LIMIT,actors.size());i++) {
                Actor a=actors.get(i);
                long seed=a.player.getUUID().getLeastSignificantBits();
                double age=StormControls.SPARKING_TICKS-a.left+pt;
                double gain=smooth((VIEW-Math.sqrt(a.distance))/8)*smooth((a.left-pt)/12);
                if (gain<.012) continue;
                Vec3 source=age<14 ? origin(a,now) : null;
                if (source!=null) draw.flare(source,a.player.getBbHeight(),seed,age,gain);
                boolean first=mc.options.getCameraType().isFirstPerson() && event.getCamera().getEntity()==a.player
                        && !event.getCamera().isDetached();
                if (!first) draw.body(a.player,pt,seed,gain,
                        a.distance>18*18 || mc.options.particles().get()!=ParticleStatus.ALL);
            }
        } finally { BUFFER.endBatch(passMaterial); }
    }

    private record Draw(VertexConsumer out,Vec3 camera) {
        void flare(Vec3 feet,double height,long seed,double age,double gain) {
            double p=smooth(age/12.5), alpha=gain*smooth(age/.92)*(1-smooth((age-2.4)/11.4));
            if (alpha<.018) return;
            double radius=.45+2.9*p, phase=hash(seed,90)*TAU;
            for (int ring=0;ring<2;ring++) {
                double r=radius*(ring==0?1:.86);
                double y=ring==0?.26+.24*p:height*.44+.18*p;
                for (int i=0;i<42;i++) {
                    if (ring==1 && (i+3)%9<2) continue;
                    double a=i*TAU/42,b=(i+1)*TAU/42;
                    Vec3 start=feet.add(r*Math.cos(a),y+.08*Math.sin(phase+a*3),r*Math.sin(a));
                    Vec3 end=feet.add(r*Math.cos(b),y+.08*Math.sin(phase+b*3),r*Math.sin(b));
                    double flicker=.70+.30*Math.cos(phase+a*4);
                    line(start,end,(ring==0?.144:.086)*(1-.31*p),alpha*flicker*(ring==0?1:.80));
                    if (ring==0 && i%7==1) {
                        Vec3 edge=feet.add((r+.12+.20*p)*Math.cos(b+.043),y+.24*(1-p),
                                (r+.12+.20*p)*Math.sin(b+.043));
                        line(end,edge,.049,alpha*.68);
                    }
                }
            }
        }

        void body(AbstractClientPlayer player,float pt,long seed,double gain,boolean far) {
            Vec3 feet=player.getPosition(pt);
            double h=Mth.clamp(player.getBbHeight(),.55,2.5), r=player.getBbWidth()*.69+.21;
            double t=player.tickCount+pt;
            for (int w=0;w<(far?3:5);w++) {
                double phase=t*.19+w*.77+hash(seed,w+17);
                long pulse=(long)Math.floor(phase);
                long key=seed+w*52837L+pulse*541421L;
                double fract=phase-pulse;
                double crest=.55+.45*Math.sin(Math.PI*fract);
                double azimuth=t*.18+w*2.399963+hash(seed,61)*TAU+(hash(key,4)-.5)*.68;
                int steps=far?5:7;
                Vec3 last=null;
                for (int i=0;i<=steps;i++) {
                    double f=i/(double)steps;
                    double wiggle=(hash(key,i+12)-.50)*Math.sin(Math.PI*f);
                    double angle=azimuth+(f-.5)*(w%2==0?2.38:1.84)+.63*wiggle;
                    double vertical=Mth.clamp(.19+.155*w+(f-.5)*(w%2==0?.28:-.25)+.26*wiggle,.065,1.05);
                    double radial=r*(.90+.21*Math.sin(Math.PI*f))+.13*wiggle;
                    Vec3 at=feet.add(Math.cos(angle)*radial,vertical*h,Math.sin(angle)*radial);
                    double alpha=gain*crest*(.53+.45*Math.sin(Math.PI*(i-.20)/steps));
                    if (last!=null) line(last,at,.060+.028*crest,alpha);
                    if (i==steps/2 || !far && w%2==0 && i==steps-2) {
                        double direction=w%2==0?1:-1;
                        Vec3 knee=feet.add(Math.cos(angle+direction*.19)*(radial+.09),
                                Mth.clamp(vertical+direction*.09,.07,1.05)*h,Math.sin(angle+direction*.19)*(radial+.09));
                        Vec3 tip=feet.add(Math.cos(angle+direction*.37)*(radial+.13),
                                Mth.clamp(vertical+direction*.15,.07,1.11)*h,Math.sin(angle+direction*.37)*(radial+.13));
                        line(at,knee,.048,alpha*.79);line(knee,tip,.029,alpha*.48);
                    }
                    last=at;
                }
            }
        }

        private void line(Vec3 a,Vec3 b,double width,double alpha) {
            Vec3 axis=b.subtract(a);
            double l=axis.lengthSqr();
            if (l<.00001) return;
            double t=Mth.clamp(camera.subtract(a).dot(axis)/l,0,1);
            alpha*=smooth((camera.distanceTo(a.add(axis.scale(t)))-.40)/1.06);
            if (alpha<.014) return;
            Vec3 side=axis.cross(a.lerp(b,.5).subtract(camera)).normalize();
            if (side.lengthSqr()<.01) side=axis.cross(UP).normalize();
            if (side.lengthSqr()<.01) side=RIGHT;
            Vec3 edge=side.scale(width);
            ribbon(a,b,edge,HAZE,alpha*.35);
            ribbon(a,b,edge.scale(.61),FROST,alpha*.70);
            ribbon(a,b,edge.scale(.30),WHITE,alpha);
        }

        private void ribbon(Vec3 a,Vec3 b,Vec3 edge,int rgb,double alpha) {
            vertex(a.subtract(edge),rgb,0);vertex(b.subtract(edge),rgb,0);vertex(b,rgb,alpha);vertex(a,rgb,alpha);
            vertex(a,rgb,alpha);vertex(b,rgb,alpha);vertex(b.add(edge),rgb,0);vertex(a.add(edge),rgb,0);
        }

        private void vertex(Vec3 point,int rgb,double alpha) {
            Vec3 p=point.subtract(camera);
            out.vertex(p.x,p.y,p.z).color(rgb>>16&255,rgb>>8&255,rgb&255,(int)(255*Mth.clamp(alpha,0,1))).endVertex();
        }
    }

    private static double smooth(double x) { double t=Mth.clamp(x,0,1);return t*t*(3-2*t); }
    private static double hash(long seed,int index) {
        long s=seed+index*0x9e3779b97f4a7c15L;
        s=(s^(s>>>30))*0xbf58476d1ce4e5b9L;
        s=(s^(s>>>27))*0x94d049bb133111ebL;
        return ((s^(s>>>31))>>>11)*0x1.0p-53;
    }

    private static final class Material extends RenderType {
        private Material() {
            super("storm_sparking_base",DefaultVertexFormat.POSITION_COLOR,VertexFormat.Mode.QUADS,
                    256,false,false,()->{},()->{});
        }
        static RenderType make() {
            return create("xgeneration_storm_sparking",DefaultVertexFormat.POSITION_COLOR,VertexFormat.Mode.QUADS,
                    16384,false,true,CompositeState.builder()
                            .setShaderState(new ShaderStateShard(GameRenderer::getPositionColorShader))
                            .setTransparencyState(TRANSLUCENT_TRANSPARENCY).setCullState(NO_CULL)
                            .setDepthTestState(LEQUAL_DEPTH_TEST).setWriteMaskState(COLOR_WRITE).createCompositeState(false));
        }
    }
}
