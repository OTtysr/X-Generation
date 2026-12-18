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
    private static final Map<Integer,Long> flight=new HashMap<>();
    static boolean flying(int id) { return flight.containsKey(id); }
    private static final List<Fx> effects=new ArrayList<>();
    private static ClientLevel world;
    private record Rack(long start,long pulse) {}
    private record Fx(StormFx msg,long birth,int life) {}

    private static void reset(ClientLevel level) {
        if (level!=world) {
            world=level;
            racks.clear();
            beams.clear();
            flight.clear();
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
            case FLIGHT -> { flight.put(msg.id(),now); return; }
            case LAND -> { flight.remove(msg.id()); return; }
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
            case FROST -> {
                effects.removeIf(f->f.msg.kind()==Kind.FROST && f.msg.id()==msg.id());
                if(b.x<0) return;
            }
            case RIME -> effects.removeIf(f->f.msg.kind()==Kind.RIME && f.msg.id()==msg.id());
            case SHATTER -> { burst(world,b,1.5f,32,0xdd71dbff,true); return; }
            case BLOOD -> { burst(world,b,.58f,8,0xdfff163e,true); return; }
        }
        int life=switch(msg.kind()) { case WIND -> 22; case FROST -> 10; case RIME -> 13; default -> 18; };
        effects.add(new Fx(msg,now,life));
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase!=TickEvent.Phase.END) return;
        reset(Minecraft.getInstance().level);
        if (world==null || Minecraft.getInstance().isPaused()) return;
        long now=world.getGameTime();
        flight.entrySet().removeIf(e->now-e.getValue()>24 || world.getEntity(e.getKey())==null);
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
        if (event.getStage()!=RenderLevelStageEvent.Stage.AFTER_PARTICLES || world==null) return;
        var players=world.players();
        if (racks.isEmpty() && effects.isEmpty() && beams.isEmpty() && flight.isEmpty()
                && players.stream().noneMatch(StormControls::infused)) return;
        Vec3 camera=event.getCamera().getPosition();
        var buffers=Minecraft.getInstance().renderBuffers().bufferSource();
        var type=RenderType.lightning();
        var draw=new Draw(buffers.getBuffer(type),event.getPoseStack().last().pose(),camera);
        float pt=event.getPartialTick();
        long now=world.getGameTime();
        // One flight aura per player; infusion replaces the palette rather than stacking another aura.
        for (var actor:players) {
            if (!actor.isAlive() || actor.isInvisible() || StormControls.rechargeAction(actor)
                    || actor.distanceToSqr(camera)>64*64) continue;
            boolean infused=StormControls.infused(actor);
            if (!infused && !flying(actor.getId())) continue;
            boolean first=actor==event.getCamera().getEntity() && !event.getCamera().isDetached();
            draw.aura(actor.getPosition(pt),actor.getId(),now,pt,first,infused);
        }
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
                draw.drill(pos,goal.subtract(pos).normalize(),progress,now,pt,0);
            }
        });
        for(Fx f:effects) {
            float t=now-f.birth+pt;
            Vec3 start=f.msg.a(),end=f.msg.b();
            if (f.msg.kind()==Kind.WIND) {
                Vec3 center=start.add(end.scale(t));
                Vec3 dir=end.normalize();
                draw.drill(center,dir,1,now,pt,Math.min(t,1)*.52);
            } else if(f.msg.kind()==Kind.FROST) {
                var actor=world.getEntity(f.msg.id());
                var victim=world.getEntity((int)end.x);
                if(!(actor instanceof net.minecraft.world.entity.player.Player caster) || victim==null || !victim.isAlive()) continue;
                Vec3 right=Vec3.directionFromRotation(0,caster.getViewYRot(pt)).cross(UP);
                double sign=caster.getMainArm()==net.minecraft.world.entity.HumanoidArm.RIGHT?1:-1;
                Vec3 hand=caster.getEyePosition(pt).add(0,-.30,0).add(right.scale(.34*sign));
                Vec3 goal=victim.getPosition(pt).add(0,victim.getBbHeight()*.54,0);
                draw.wave(hand,goal,now%2400+pt,(end.y+t+1)*Storm.FROST_SPEED);
            } else if(f.msg.kind()==Kind.RIME) {
                var target=world.getEntity(f.msg.id());
                if(!(target instanceof net.minecraft.world.entity.LivingEntity living) || !target.isAlive()
                        || target.isInvisible() || target.distanceToSqr(camera)>48*48
                        || (target==event.getCamera().getEntity() && !event.getCamera().isDetached())) continue;
                double yaw=Math.toRadians(Mth.rotLerp(pt,living.yBodyRotO,living.yBodyRot));
                double w=target.getBbWidth(), h=target.getBbHeight();
                Vec3 feet=target.getPosition(pt);
                int tier=Mth.clamp((int)end.x,1,4);
                for(int n=0;n<tier*9;n++) {
                    double y=.08+.83*((n*13+19)%37)/37.;
                    double angle=n*2.4+yaw;
                    double size=Math.min(.13,w*.16)*(.65+.35*Math.cos(n*5));
                    Vec3 patch=feet.add(Math.cos(angle)*w*.51,y*h,Math.sin(angle)*w*.51);
                    draw.flake(patch,size,n*1.3,Math.min(210,115+tier*22));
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

        void wave(Vec3 hand,Vec3 goal,double time,double reach) {
            Vec3 axis=goal.subtract(hand).normalize();
            Vec3 side=axis.cross(UP).normalize();
            if(side.lengthSqr()<.01) side=new Vec3(1,0,0);
            Vec3 up=side.cross(axis);
            double length=Math.min(reach,hand.distanceTo(goal));
            int steps=Math.max(8,(int)Math.ceil(length*6));
            // The wave envelope travels towards the target, independently of packet cadence.
            for(int n=0;n<9;n++) {
                Vec3 prev=hand;
                for(int i=1;i<=steps;i++) {
                    double d=length*i/steps, u=d/length;
                    double phase=d*2.5-time*Math.PI/5;
                    double swell=.70+.30*Math.sin(phase);
                    double width=(.06+.29*Math.min(1,d/3))*swell;
                    double a=n*2.4+.65*Math.cos(phase+n)+time*Math.PI/24;
                    Vec3 next=hand.add(axis.scale(d))
                            .add(side.scale(width*Math.cos(a)*(.5+n*.085)))
                            .add(up.scale(width*(.68*Math.sin(a)+.42*Math.sin(phase))));
                    double fade=Math.min(1,d*2)*(1-.55*u*u);
                    line(prev,next,.058*swell,0x62bfff,(int)(32*fade));
                    line(prev,next,.012*swell,0xb4edff,(int)(105*fade));
                    prev=next;
                }
            }
            int count=100;
            for(int i=0;i<count;i++) {
                double d=(i*.34+time*.25)%34;
                if(d>length || d<.4) continue;
                double angle=i*2.4+time*Math.PI/16;
                Vec3 p=hand.add(axis.scale(d)).add(side.scale(.23*Math.cos(angle))).add(up.scale(.18*Math.sin(angle)));
                flake(p,.045+.024*(i%3),angle,145);
            }
        }

        void flake(Vec3 pos,double size,double spin,int alpha) {
            Vec3 view=pos.subtract(camera);
            if(view.lengthSqr()<.20) return;
            Vec3 normal=view.normalize();
            Vec3 side=normal.cross(UP).normalize();
            if(side.lengthSqr()<.01) side=new Vec3(1,0,0);
            Vec3 up=side.cross(normal);
            for(int i=0;i<6;i++) {
                double a=spin+i*Math.PI/3;
                Vec3 arm=side.scale(Math.cos(a)*size).add(up.scale(Math.sin(a)*size));
                Vec3 tip=pos.add(arm);
                line(pos,tip,size*.115,0x51baff,alpha/3);
                line(pos,tip,size*.047,0xe5fbff,alpha);
                Vec3 branch=pos.add(arm.scale(.53));
                Vec3 fork=arm.cross(normal).scale(.23);
                Vec3 end=pos.add(arm.scale(.76));
                line(branch,end.add(fork),size*.037,0xacf1ff,alpha);
                line(branch,end.subtract(fork),size*.037,0xacf1ff,alpha);
            }
        }

        void ribbon(Vec3 a,Vec3 b,Vec3 left,Vec3 right,double width,int rgb,int alpha) {
            Vec3 s=left.scale(width), e=right.scale(width);
            point(a.add(s),rgb,alpha);
            point(a.subtract(s),rgb,alpha);
            point(b.subtract(e),rgb,alpha);
            point(b.add(e),rgb,alpha);
        }

        void drill(Vec3 center,Vec3 axis,float scale,long tick,float pt,double wake) {
            Vec3 side=axis.cross(UP).normalize();
            if(side.lengthSqr()<.01) side=new Vec3(1,0,0);
            Vec3 up=side.cross(axis);
            // World time keeps the vortex rotating through release. Positive u runs aft.
            double phase=(tick%12+pt)*Math.PI/6;
            Vec3 tip=center.add(axis.scale(.68*scale));
            for(int strand=0;strand<3;strand++) {
                boolean outer=strand==2;
                Vec3 prev=tip;
                Vec3 offset=Vec3.ZERO;
                for(int k=1;k<=64;k++) {
                    double u=k/64.;
                    double angle=phase+strand*2.094395+u*(outer?10:16);
                    double radius=scale*u*(outer?.40:.305);
                    double depth=scale*1.32*u+wake*u*u*u;
                    Vec3 next=tip.subtract(axis.scale(depth))
                            .add(side.scale(radius*Math.cos(angle)))
                            .add(up.scale(radius*Math.sin(angle)));
                    double fade=Math.min(1,(1-u)*5);
                    double width=scale*(.012+.022*Math.sin(u*Math.PI))*fade;
                    Vec3 edge=next.subtract(prev).cross(next.subtract(camera)).normalize().scale(width);
                    ribbon(prev,next,offset,edge,outer?1:2.4,0x28ebbe,(int)(fade*(outer?55:48)));
                    ribbon(prev,next,offset,edge,outer?.25:1,0x74ffdf,(int)(fade*(outer?125:175)));
                    if(!outer) ribbon(prev,next,offset,edge,.37,0xf0ffff,(int)(fade*235));
                    offset=edge;
                    prev=next;
                }
            }
        }

        void aura(Vec3 base,int id,long tick,float pt,boolean first,boolean infused) {
            int halo=infused?0x65bcff:0xc7d8ff;
            int core=infused?0xb9eaff:0xffffff;
            // Stagger the flashes so the whole field never blinks at once.
            for(int k=0;k<4;k++) {
                long clock=tick+k*3L+id;
                double age=(clock%9+pt)/9;
                double fade=Math.sin(age*Math.PI);
                Random rng=new Random(id*739L+k*137L+clock/9*997L);
                double angle=k*2.4+(tick%360+pt)*Math.PI/36+rng.nextDouble()*.55;
                double h=first?.1+rng.nextDouble()*.3:.28+rng.nextDouble()*.99;
                Vec3 prev=null;
                for(int i=0;i<=6;i++) {
                    double t=i/6., a=angle+t*.49;
                    double r=(h<.65?.27:.47)+rng.nextDouble()*.17;
                    Vec3 point=base.add(Math.cos(a)*r,h+t*.37+rng.nextDouble()*.1,Math.sin(a)*r);
                    if(prev!=null) {
                        double f=fade*Math.sin((i-.5)*Math.PI/6);
                        line(prev,point,.017,halo,(int)(70*f));
                        line(prev,point,.006,core,(int)(255*f));
                        if (i==3) {
                            Vec3 fork=point.add(.09*Math.cos(a),.02,.09*Math.sin(a));
                            line(point,fork,.004,core,(int)(210*f));
                            line(fork,fork.add(-.04,.11,.04),.003,core,(int)(160*f));
                        }
                    }
                    prev=point;
                }
            }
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
