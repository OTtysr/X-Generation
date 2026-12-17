package dev.xgeneration.storm;

import com.lowdragmc.lowdraglib.utils.GradientColor;
import com.lowdragmc.photon.client.fx.IEffect;
import com.lowdragmc.photon.client.gameobject.emitter.data.EmissionSetting;
import com.lowdragmc.photon.client.gameobject.emitter.data.MaterialSetting;
import com.lowdragmc.photon.client.gameobject.emitter.data.RendererSetting;
import com.lowdragmc.photon.client.gameobject.emitter.data.material.BlendMode;
import com.lowdragmc.photon.client.gameobject.emitter.data.material.TextureMaterial;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.Constant;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.NumberFunction;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.NumberFunction3;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.RandomConstant;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.color.Color;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.color.Gradient;
import com.lowdragmc.photon.client.gameobject.emitter.data.shape.Sphere;
import com.lowdragmc.photon.client.gameobject.emitter.particle.ParticleConfig;
import com.lowdragmc.photon.client.gameobject.emitter.particle.ParticleEmitter;
import com.mojang.blaze3d.platform.GlStateManager;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.*;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import com.mojang.blaze3d.vertex.VertexConsumer;
import org.joml.Matrix4f;
import dev.xgeneration.storm.StormFx.Kind;


@Mod.EventBusSubscriber(modid="xgeneration",value=Dist.CLIENT)
public final class StormPhoton {
    private static final ResourceLocation TEX_TAIL=ResourceLocation.tryParse("photon:textures/particle/kila_tail.png");
    private static final ResourceLocation SMOKE=ResourceLocation.tryParse("photon:textures/particle/smoke.png");
    private static final Vec3 UP=new Vec3(0,1,0);
    private static final Map<Integer,Rack> racks=new HashMap<>();
    private record Beam(int[] path,long pulse) {}
    private static final Map<Integer,Beam> beams=new HashMap<>();
    private static final List<Fx> effects=new ArrayList<>();
    private static ClientLevel world;
    private record Rack(long start,long pulse) {}
    private record Fx(StormFx msg,long birth,int life) {}

    private static void reset(ClientLevel level) {
        if (level!=world) {
            world=level;
            racks.clear();
            beams.clear();
            effects.clear();
        }
    }

    static void arc(StormFx.Arc msg) {
        reset(Minecraft.getInstance().level);
        if (world==null || !world.dimension().location().equals(msg.dimension())) return;
        if (msg.path().length==0) beams.remove(msg.caster());
        else beams.put(msg.caster(),new Beam(msg.path(),world.getGameTime()));
    }

    static boolean channeling(int caster) { return beams.containsKey(caster); }

    static void accept(StormFx msg) {
        reset(Minecraft.getInstance().level);
        if (world==null || !world.dimension().location().equals(msg.dimension())) return;
        long now=world.getGameTime();
        Vec3 a=msg.a(), b=msg.b();
        switch (msg.kind()) {
            case CHARGE -> {
                int age=(int)b.x;
                if (age<0) racks.remove(msg.id());
                else {
                    Rack old=racks.get(msg.id());
                    racks.put(msg.id(),new Rack(old==null?now-age:old.start,now));
                    var owner=world.getEntity(msg.id());
                    if (owner!=null && age<52 && (age==0 || Storm.blades(age)!=Storm.blades(age-4))) {
                        Vec3 point=Storm.rack(owner.getEyePosition(),owner.getYRot(),Storm.blades(age)-1);
                        burst(world,point,.55f,9,0xb84affdc,true);
                    }
                }
                return;
            }
            case WIND -> burst(world,a,.42f,6,0xae49ffda,true);
            case IMPACT -> {
                effects.removeIf(f->f.msg.kind()==Kind.WIND && f.msg.id()==msg.id());
                burst(world,b,.85f,10,0xc367ffe6,true);
                return;
            }
            case FOG -> burst(world,b,1.35f,24,0x968aabcb,false);
            case FROST -> burst(world,b,1.15f,18,0xcc43c9ff,true);
            case SHATTER -> { burst(world,b,1.5f,32,0xdd71dbff,true); return; }
            case BLOOD -> { burst(world,b,.58f,8,0xdfff163e,true); return; }
        }
        int life=switch(msg.kind()) { case WIND -> 22; case FROST -> 12; default -> 18; };
        effects.add(new Fx(msg,now,life));
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase!=TickEvent.Phase.END) return;
        reset(Minecraft.getInstance().level);
        if (world==null || Minecraft.getInstance().isPaused()) return;
        long now=world.getGameTime();
        beams.entrySet().removeIf(e->now-e.getValue().pulse>10 || world.getEntity(e.getKey())==null);
        if(now%4==0) for(Beam beam:beams.values()) {
            for(int id:beam.path) {
                var target=world.getEntity(id);
                if(target==null || !target.isAlive()) break;
                burst(world,target.getBoundingBox().getCenter(),.7f,4,0xd699baff,true);
            }
        }
        racks.entrySet().removeIf(e->now-e.getValue().pulse>11 || world.getEntity(e.getKey())==null);
        effects.removeIf(f->now-f.birth>=f.life);
        for (Fx f:effects) {
            if(f.msg.kind()==Kind.WIND && (now-f.birth)%2==0)
                burst(world,f.msg.a().add(f.msg.b().scale(now-f.birth)),.32f,3,0x8054ffe2,true);
        }
    }

    @SubscribeEvent public static void render(RenderLevelStageEvent event) {
        if (event.getStage()!=RenderLevelStageEvent.Stage.AFTER_PARTICLES || world==null
                || (racks.isEmpty() && effects.isEmpty() && beams.isEmpty())) return;
        Vec3 camera=event.getCamera().getPosition();
        var buffers=Minecraft.getInstance().renderBuffers().bufferSource();
        var type=RenderType.lightning();
        var draw=new Draw(buffers.getBuffer(type),event.getPoseStack().last().pose(),camera);
        float pt=event.getPartialTick();
        long now=world.getGameTime();
        // Each caster owns one live path. Damage pulses never fade out the beam.
        beams.forEach((id,beam)->{
            var caster=world.getEntity(id);
            if (caster==null || !caster.isAlive()) return;
            Vec3 from=caster.getEyePosition(pt).add(0,-.28,0);
            for (int targetId:beam.path) {
                var target=world.getEntity(targetId);
                if (target==null || !target.isAlive()) break;
                Vec3 to=target.getPosition(pt).add(0,target.getBbHeight()*.5,0);
                draw.bolt(from,to,now/2+id*91L+targetId*157L,1);
                from=to;
            }
        });
        racks.forEach((id,rack)->{
            var actor=world.getEntity(id);
            if (!(actor instanceof net.minecraft.world.entity.player.Player player)) return;
            float yaw=player.getViewYRot(pt);
            Vec3 eye=player.getEyePosition(pt);
            Vec3 goal=Storm.windGoal(player,eye,player.getViewVector(pt));
            float age=now-rack.start+pt;
            for(int i=0;i<5;i++) {
                float progress=Mth.clamp((age-i*12.5f+5)/6,0,1);
                if(progress<=0) continue;
                Vec3 pos=Storm.rack(eye,yaw,i);
                draw.blade(pos,goal.subtract(pos).normalize(),progress);
            }
        });
        for(Fx f:effects) {
            float t=now-f.birth+pt, fade=Math.max(0,1-t/f.life);
            Vec3 start=f.msg.a(),end=f.msg.b();
            if (f.msg.kind()==Kind.WIND) {
                Vec3 center=start.add(end.scale(t));
                Vec3 dir=end.normalize();
                Vec3 axis=draw.blade(center,dir,1);
                for(int k=-1;k<=1;k++) {
                    Vec3 tail=center.add(axis.scale(.32*k));
                    for(int j=0;j<7;j++) {
                        double len=Math.min(t,1.1)/7;
                        draw.line(tail.subtract(end.scale(j*len)),tail.subtract(end.scale((j+1)*len)),
                                .026*(7-j)/7,0x43ffdd,16*(7-j));
                    }
                }
            } else {
                boolean ice=f.msg.kind()==Kind.FROST;
                int rgb=ice?0x55dcff:0xb4d2ef;
                Vec3 d=end.subtract(start).normalize();
                Vec3 side=d.cross(UP).normalize(), up=side.cross(d);
                for(int n=0;n<3;n++) {
                    Vec3 last=start;
                    for(int i=1;i<=25;i++) {
                        double u=i/25.,angle=u*11+n*2.094+t*.32;
                        double r=Math.sin(u*Math.PI)*(ice?.17:.36);
                        Vec3 p=start.lerp(end,u).add(side.scale(Math.cos(angle)*r)).add(up.scale(Math.sin(angle)*r));
                        draw.line(last,p,ice?.022:.07,rgb,(int)((ice?165:50)*fade));
                        last=p;
                    }
                }
                if(ice) for(int n=0;n<9;n++){
                    double a=n*2.0944+n*.21;
                    Vec3 p=end.add(Math.cos(a)*.58,-.92,Math.sin(a)*.58);
                    Vec3 apex=p.add(.16*Math.cos(a),Math.min(1,t/4)*(1.15+.4*Math.sin(n)),.16*Math.sin(a));
                    draw.line(p,apex,.13,rgb,(int)(160*fade));
                    draw.line(p,apex,.032,0xffffff,(int)(240*fade));
                }
            }
        }
        buffers.endBatch(type);
    }

    private record Draw(VertexConsumer out,Matrix4f pose,Vec3 camera) {
        void point(Vec3 p,int color,int alpha) {
            Vec3 v=p.subtract(camera);
            out.vertex(pose,(float)v.x,(float)v.y,(float)v.z)
                    .color(color>>16&255,color>>8&255,color&255,alpha).endVertex();
        }

        void line(Vec3 a,Vec3 b,double width,int color,int opacity) {
            Vec3 s=b.subtract(a).cross(a.subtract(camera)).normalize().scale(width);
            point(a.add(s),color,opacity);
            point(a.subtract(s),color,opacity);
            point(b.subtract(s),color,opacity);
            point(b.add(s),color,opacity);
        }

        Vec3 blade(Vec3 center,Vec3 normal,float scale) {
            Vec3 tangent=normal.cross(UP).normalize();
            if(tangent.lengthSqr()<.01) tangent=new Vec3(1,0,0);
            Vec3 ridge=tangent.cross(normal).scale(.055*scale);
            // Tapered crescent with a bright edge, translucent belly and two slipstreams.
            for(int layer=0;layer<5;layer++) {
                double width=switch(layer){case 0->.29;case 1->.16;case 2->.042;default->.018;};
                int alpha=switch(layer){case 0->42;case 1->155;case 2->255;default->125;};
                int rgb=layer==2?0xeaffff:layer==1?0x31ffbc:0x37fada;
                Vec3 last=null,inside=null;
                for(int k=0;k<=24;k++){
                    double u=k/12.-1, taper=1-u*u;
                    double depth=.18-.42*u*u-(layer>=3?(layer-2)*.24:0);
                    Vec3 edge=center.add(tangent.scale(u*.53*scale)).add(normal.scale(depth*scale));
                    Vec3 inner=edge.subtract(normal.scale(width*taper*scale)).add(ridge.scale(taper*width/.29));
                    if(last!=null) {
                        // Lightning culls back faces. Give the crescent and both wakes
                        // a reverse winding too, without changing global render state.
                        point(last,rgb,alpha);point(inside,rgb,alpha);point(inner,rgb,alpha);point(edge,rgb,alpha);
                        point(edge,rgb,alpha);point(inner,rgb,alpha);point(inside,rgb,alpha);point(last,rgb,alpha);
                        // Preserve a thin teal profile when looking along the blade plane.
                        if(layer==1 || layer>=3) {
                            double mid=(k-.5)/12.-1;
                            double radius=(1-mid*mid)*scale*(layer==1?.036:.008);
                            line(last.lerp(inside,.65),edge.lerp(inner,.65),radius,rgb,layer==1?92:70);
                        }
                        if(layer==2) line(last,edge,.017*scale,rgb,190);
                    }
                    last=edge;
                    inside=inner;
                }
            }
            return tangent;
        }

        void bolt(Vec3 from,Vec3 to,long seed,float fade) {
            Random random=new Random(seed);
            int steps=Math.max(4,(int)(from.distanceTo(to)*2));
            if(from.distanceToSqr(camera)<1) from=from.lerp(to,.09).add(.22,-.05,0);
            Vec3 last=from;
            for(int i=1;i<=steps;i++){
                Vec3 next=from.lerp(to,(double)i/steps);
                if(i<steps) next=next.add(random.nextGaussian()*.14,random.nextGaussian()*.16,random.nextGaussian()*.14);
                line(last,next,.078,0x684bff,(int)(78*fade));
                line(last,next,.045,0x629aff,(int)(190*fade));
                line(last,next,.016,0xffffff,(int)(255*fade));
                if(i>2 && i%4==1) {
                    Vec3 fork=next.add(random.nextGaussian()*.43,.33,random.nextGaussian()*.43);
                    line(next,fork,.016,0xb2ceff,(int)(180*fade));
                    line(fork,fork.add(.15,.22,-.13),.01,0x658fff,(int)(140*fade));
                }
                last=next;
            }
        }
    }
    private static void burst(ClientLevel level, Vec3 pos, float scale, int count, int mainArgb, boolean trails) {
        ParticleEmitter emitter = new ParticleEmitter();
        ParticleConfig c = emitter.config;
        c.setDuration(8);
        c.setLooping(false);
        c.setMaxParticles(Math.max(16, count * 2));
        c.setStartLifetime(new RandomConstant(8, 16, false));
        c.setStartSpeed(new RandomConstant(0.16f * scale, 0.48f * scale, true));
        float sz = Mth.clamp(0.15f * scale, 0.09f, 0.30f);
        c.setStartSize(new NumberFunction3(trails?sz:1.5f,trails?sz:1.5f,trails?sz:1.5f));
        c.setStartColor(new Color(mainArgb));
        c.emission.setEmissionRate(new Constant(0));
        EmissionSetting.Burst b = new EmissionSetting.Burst();
        b.time = 0;
        b.setCount(new Constant(count));
        b.cycles = 1;
        b.probability = 1.0f;
        c.emission.setBursts(List.of(b));

        Sphere sp = new Sphere();
        sp.setRadius(Math.max(0.12f, 0.28f * scale));
        c.shape.setShape(sp);

        int fadeEnd = mainArgb & 0x00FFFFFF;
        c.colorOverLifetime.setEnable(true);
        c.colorOverLifetime.setColor(gradient(0xeefaffff, mainArgb, fadeEnd));
        c.lights.setEnable(true);
        if (trails) {
            c.trails.setEnable(true);
            c.trails.setRatio(0.45f);
            c.trails.setLifetime(new Constant(0.24f));
            c.trails.setDieWithParticles(true);
            c.trails.config.setWidthOverTrail(new Constant(sz * 0.48f));
            c.trails.config.setColorOverTrail(gradient(mainArgb, fadeEnd));
            c.trails.config.lights.setEnable(true);
            c.trails.config.renderer.setBloomEffect(false);
            c.trails.config.material.setMaterial(new TextureMaterial(TEX_TAIL));
            setAdditive(c.trails.config.material);
        }
        c.renderer.setBloomEffect(false);
        c.renderer.setLayer(RendererSetting.Layer.Translucent);
        c.material.setMaterial(new TextureMaterial(trails?TEX_TAIL:SMOKE));
        setAdditive(c.material);
        if(!trails) c.material.getBlendMode().setDstColorFactor(GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        IEffect eff = () -> level;
        emitter.emmit(eff, new Vector3f((float) pos.x, (float) pos.y, (float) pos.z), null, null);
    }

    private static void setAdditive(MaterialSetting m) {
        m.setCull(false);
        m.setDepthTest(true);
        m.setDepthMask(false);
        BlendMode bm = m.getBlendMode();
        bm.setEnableBlend(true);
        bm.setSrcColorFactor(GlStateManager.SourceFactor.SRC_ALPHA);
        bm.setDstColorFactor(GlStateManager.DestFactor.ONE);
        bm.setSrcAlphaFactor(GlStateManager.SourceFactor.ONE);
        bm.setDstAlphaFactor(GlStateManager.DestFactor.ONE);
        bm.setBlendFunc(BlendMode.BlendFuc.ADD);
    }

    private static NumberFunction gradient(int... argb) {
        Gradient g = new Gradient();
        GradientColor gc = g.getGradientColor();
        gc.getAP().clear();
        gc.getRP().clear();
        gc.getGP().clear();
        gc.getBP().clear();
        int n = Math.max(1, argb.length);
        for (int i = 0; i < n; i++) {
            float t = n == 1 ? 0.0f : (float) i / (n - 1);
            int c = argb[i];
            float a = ((c >>> 24) & 0xFF) / 255.0f;
            float r = ((c >>> 16) & 0xFF) / 255.0f;
            float gr = ((c >>> 8) & 0xFF) / 255.0f;
            float b = (c & 0xFF) / 255.0f;
            gc.addAlpha(t, a);
            gc.addRGB(t, r, gr, b);
        }
        return g;
    }
}
