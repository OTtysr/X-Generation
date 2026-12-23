package dev.xgeneration.magneto.client;

import com.lowdragmc.lowdraglib.utils.GradientColor;
import com.lowdragmc.photon.client.fx.IEffect;
import com.lowdragmc.photon.client.gameobject.IFXObject;
import com.lowdragmc.photon.client.gameobject.emitter.IParticleEmitter;
import com.lowdragmc.photon.client.gameobject.emitter.beam.BeamConfig;
import com.lowdragmc.photon.client.gameobject.emitter.beam.BeamEmitter;
import com.lowdragmc.photon.client.gameobject.emitter.data.EmissionSetting;
import com.lowdragmc.photon.client.gameobject.emitter.data.MaterialSetting;
import com.lowdragmc.photon.client.gameobject.emitter.data.RendererSetting;
import com.lowdragmc.photon.client.gameobject.emitter.data.material.BlendMode;
import com.lowdragmc.photon.client.gameobject.emitter.data.material.TextureMaterial;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.Constant;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.NumberFunction3;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.RandomConstant;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.color.Color;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.color.Gradient;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.curve.Curve;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.curve.ECBCurves;
import com.lowdragmc.photon.client.gameobject.emitter.data.shape.Dot;
import com.lowdragmc.photon.client.gameobject.emitter.particle.ParticleConfig;
import com.lowdragmc.photon.client.gameobject.emitter.particle.ParticleEmitter;
import com.lowdragmc.photon.client.gameobject.emitter.trail.TrailEmitter;
import com.lowdragmc.photon.client.gameobject.particle.TrailParticle;
import com.lowdragmc.photon.client.gameobject.particle.TileParticle;
import com.mojang.blaze3d.platform.GlStateManager;
import dev.xgeneration.XGeneration;
import dev.xgeneration.magneto.MagnetoImpactSurface;
import dev.xgeneration.magneto.MagnetoImpactAudio;
import net.minecraft.world.level.block.Block;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.DoubleFunction;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.level.ClipContext;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Vector3f;

/** Photon-only metal transport: short 3D flight paths and a narrow, traced release. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class MagnetoGatherPhoton {
    private static final ResourceLocation CHIP=XGeneration.id("textures/vfx/magneto_mass_chip.png");
    private static final ResourceLocation BEAM=XGeneration.id("textures/vfx/energy_beam.png");
    private static final ResourceLocation TAIL=ResourceLocation.tryParse("photon:textures/particle/kila_tail.png");
    private static final ResourceLocation RIBBON=XGeneration.id("textures/vfx/magneto_mass_ribbon.png");
    private static final ResourceLocation ARRIVAL=XGeneration.id("textures/vfx/magneto_mass_arrival.png");
    private static final ResourceLocation GRAIN=XGeneration.id("textures/vfx/echo_spark.png");
    private static final ResourceLocation DUST=XGeneration.id("textures/vfx/storm_avatar_dust.png");
    private static final ResourceLocation RIPPLE=XGeneration.id("textures/vfx/shock_ring.png");
    private static final Map<RibbonKey,RibbonRun> RIBBONS=new HashMap<>();
    private static ClientLevel ribbonWorld, flightWorld;
    private static final Map<Integer,FlightTrail> FLIGHT_TRAILS=new HashMap<>();
    private static final Vec3 UP=new Vec3(0,1,0), X=new Vec3(1,0,0);
    private static WeakReference<ClientLevel> budgetLevel=new WeakReference<>(null);
    private static long budgetTick;
    private static int particlesLeft,emittersLeft;
    private static WeakReference<ClientLevel> sandLevel=new WeakReference<>(null);
    private static long sandTick;
    private static int sandPulses;

    private MagnetoGatherPhoton(){}

    public static void pull(ClientLevel level,Vec3 source,Vec3 hand,int rgb,float fraction,boolean item) {
        pull(level,source,hand,rgb,fraction,item,-1);
    }

    public static void pull(ClientLevel level,Vec3 source,Vec3 hand,int rgb,float fraction,boolean item,int casterId) {
        pull(level,source,hand,rgb,fraction,item,casterId,true);
    }

    public static void pull(ClientLevel level,Vec3 source,Vec3 hand,int rgb,float fraction,boolean item,int casterId,boolean toOrb) {
        pull(level,source,hand,rgb,fraction,item,casterId,toOrb,null);
    }

    static void pull(ClientLevel level,Vec3 source,Vec3 hand,int rgb,float fraction,boolean item,int casterId,boolean toOrb,HumanoidArm rail) {
        if (!visible(level,source,hand,32) || !Float.isFinite(fraction)) return;
        Vec3 original=source;
        Vec3 receive=livePoint(level,casterId,hand,1,toOrb,rail);
        Vec3 delta=receive.subtract(source);
        double distance=delta.length();
        if(distance<.055) return;
        Vec3 axis=delta.scale(1/distance);
        if(!item && source.distanceToSqr(Vec3.atCenterOf(BlockPos.containing(source)))<1e-7) {
            double major=Math.max(Math.abs(axis.x),Math.max(Math.abs(axis.y),Math.abs(axis.z)));
            source=source.add(axis.scale(Math.min(.5/major+.054,distance*.69)));
        }
        float fill=Mth.clamp(fraction,0,1);
        int tint=(rgb&0xffffff)==0?0x9da5b0:rgb&0xffffff;
        leases(level);
        RibbonKey key=new RibbonKey(casterId,item?0:BlockPos.containing(original).asLong(),item);
        RibbonRun run=RIBBONS.get(key);
        long now=level.getGameTime();
        if(fill<=0) {
            if(run!=null) run.stop(now);
            if(item) itemArrival(level,receive,tint,1,casterId,toOrb);
            return;
        }
        if(run==null) {
            if(RIBBONS.size()>=16 || RIBBONS.keySet().stream().filter(k -> k.caster==casterId).count()>=5) return;
            run=new RibbonRun(level,key,now,source,hand,tint,fill,toOrb,rail);
            RIBBONS.put(key,run);
            run.open();
        } else run.refresh(now,source,hand,tint,fill,toOrb,rail);
    }

    /** Natural traces break into a few light grains, not the strong continuous metal ribbon. */
    public static void pullNatural(ClientLevel level,Vec3 source,Vec3 hand,int rgb,float fraction,int casterId) {
        pullNatural(level,source,hand,rgb,fraction,casterId,true);
    }
    public static void pullNatural(ClientLevel level,Vec3 source,Vec3 hand,int rgb,float fraction,int casterId,boolean toOrb) {
        pullNatural(level,source,hand,rgb,fraction,casterId,toOrb,null);
    }
    static void pullNatural(ClientLevel level,Vec3 source,Vec3 hand,int rgb,float fraction,int casterId,boolean toOrb,HumanoidArm rail) {
        if(!visible(level,source,hand,32)||!Float.isFinite(fraction)) return;
        Vec3 palm=livePoint(level,casterId,hand,1,toOrb,rail);
        Vec3 delta=palm.subtract(source);
        double distance=delta.length();
        if(distance<.16) return;
        Vec3 axis=delta.scale(1/distance);
        double major=Math.max(Math.abs(axis.x),Math.max(Math.abs(axis.y),Math.abs(axis.z)));
        Vec3 from=source.add(axis.scale(Math.min(.5/major+.058,distance*.74)));
        if(!grainClear(level,casterId,from,palm)) return;
        long tick=level.getGameTime();
        if(sandLevel.get()!=level||sandTick!=tick) {
            if(sandLevel.get()!=level) sandLevel=new WeakReference<>(level);
            sandTick=tick;
            sandPulses=0;
        }
        if(sandPulses>=2) return;
        sandPulses++;
        float fill=Mth.clamp(fraction,0,1);
        ParticleStatus detail=Minecraft.getInstance().options.particles().get();
        int count=(detail==ParticleStatus.MINIMAL?2:3)+Math.round(fill*(detail==ParticleStatus.ALL?2:1));
        int life=Mth.clamp(6+(int)Math.ceil(from.distanceTo(palm)*1.45),8,13);
        float size=.040f+.018f*fill;
        int tint=(rgb&0xffffff)==0?0x9c9689:rgb&0xffffff;
        ParticleEmitter emitter=configured(new ParticleEmitter(),"magneto_gather_natural_sand",GRAIN,count,
            life,life+1,size,tint,false);
        var c=emitter.config;
        // Blended soft points carry the source hue and disappear into the orb; no arrival burst.
        c.colorOverLifetime.setColor(gradient(0x26000000|tint,
            0xb9000000|mix(tint,0xf9f4e9,.34f),
            0x8a000000|mix(tint,0xf9f4e9,.18f),tint));
        Curve dustSize=new Curve(.36f,1f,.36f,1f,1f,"progress","size");
        dustSize.setCurves(new ECBCurves(0,.24f,.29f,1,.59f,.68f,1,0));
        c.sizeOverLifetime.setEnable(true);
        c.sizeOverLifetime.setSize(new NumberFunction3(dustSize,dustSize,dustSize));
        var path=new NaturalSand(level,casterId,from,hand,axis,toOrb,rail);
        c.shape.setShape(path);
        emitter.emmit(path,vector(from),null,null);
    }

    /** Paid stored metal, not a second source/copy: a couple of quick, fine moving glints. */
    public static void bankFeed(ClientLevel level,Vec3 from,Vec3 to,int casterId,int paid) {
        if(paid<=0||!visible(level,from,to,28)||!(level.getEntity(casterId) instanceof Player caster)
            ||!caster.isAlive()||caster.distanceToSqr(from)>9)return;
        Vec3 chest=livePoint(level,casterId,from,1,false);
        Vec3 orb=livePoint(level,casterId,to,1,true);
        if(orb.distanceToSqr(chest)<.012||orb.distanceToSqr(chest)>6.25)return;
        int count=Math.min(3,reserve(level,2+Math.min(1,paid/3)));
        if(count<1)return;
        int tint=0xada8c4;
        ParticleEmitter emitter=configured(new ParticleEmitter(),"magneto_reserve_to_orb",GRAIN,count,5,7,.044f,tint,false);
        emitter.config.colorOverLifetime.setColor(gradient(0x008c8b9c,0xcad0c9e7,0xb0dbe4e9,0x00dbe4e9));
        var path=new BankTransfer(caster);
        emitter.config.shape.setShape(path);
        emitter.emmit(path,vector(chest),null,null);
    }

    private static final class BankTransfer extends Dot implements IEffect {
        private static final Object TWIST=new Object();
        private final Player actor;
        BankTransfer(Player actor){this.actor=actor;}
        @Override public ClientLevel getLevel(){return (ClientLevel)actor.level();}
        @Override public void nextPosVel(TileParticle p,IParticleEmitter emitter,Vector3f pos,Vector3f rot,Vector3f scale) {
            p.setLocalPos(new Vector3f(pos),true);p.setInternalVelocity(new Vector3f());
        }
        @Override public void updateFXObjectTick(IFXObject object) {
            if(!(object instanceof ParticleEmitter emitter))return;
            if(actor.isRemoved()||!actor.isAlive()||Minecraft.getInstance().level!=actor.level()){
                emitter.remove(true);return;
            }
            var a=MagnetoGatherOrbClient.collectionPoint(actor,1,false);
            var b=MagnetoGatherOrbClient.collectionPoint(actor,1,true);
            var cross=side(b.subtract(a).normalize());
            for(var group:emitter.getParticles().values())for(var child:group) {
                if(!(child instanceof TileParticle p)||p.isRemoved())continue;
                double t=Mth.clamp((p.getAge()+1.0)/Math.max(1,p.getLifetime()),0,1);
                double bend=Math.sin(t*Math.PI);
                Vec3 point=a.lerp(b,t*t*(3-2*t)).add(0,bend*.085,0).add(cross.scale(bend*.06*(p.getMemRandom(TWIST)*2-1)));
                p.setInternalVelocity(vector(point).sub(p.getLocalPos()));
            }
        }
    }

    private static boolean grainClear(ClientLevel level,int caster,Vec3 a,Vec3 b) {
        return level.clip(new ClipContext(a,b,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,
            level.getEntity(caster))).getType()==HitResult.Type.MISS;
    }

    /** Stock particles gain a soft, narrow curl and converge on the current render palm. */
    private static final class NaturalSand extends Dot implements IEffect {
        private static final Object TWIST=new Object();
        private final ClientLevel level;
        private final int caster;
        private final Vec3 source,serverPalm,axis,side,lift;
        private final boolean toOrb;
        private long checked=Long.MIN_VALUE;
        private boolean blocked;

        private final HumanoidArm rail;
        NaturalSand(ClientLevel level,int caster,Vec3 source,Vec3 serverPalm,Vec3 axis,boolean toOrb,HumanoidArm rail) {
            this.rail=rail;
            this.toOrb=toOrb;
            this.level=level;this.caster=caster;this.source=source;this.serverPalm=serverPalm;this.axis=axis;
            side=side(axis);lift=axis.cross(side);
        }
        @Override public ClientLevel getLevel(){return level;}

        @Override public void nextPosVel(TileParticle p,IParticleEmitter emitter,Vector3f position,
                                         Vector3f rotation,Vector3f scale) {
            double theta=p.getMemRandom(TWIST)*Math.PI*2;
            Vec3 offset=side.scale(.032*Math.cos(theta)).add(lift.scale(.025*Math.sin(theta)));
            p.setLocalPos(vector(offset).add(position),true);
            p.setInternalVelocity(vector(axis.scale(.027)));
        }

        // Emitter.tick runs this callback before advancing its stock TileParticles.
        @Override public void updateFXObjectTick(IFXObject object) {
            if(!(object instanceof ParticleEmitter emitter)) return;
            Vec3 palm=livePoint(level,caster,serverPalm,1,toOrb,rail);
            long now=level.getGameTime();
            if(checked==Long.MIN_VALUE||now-checked>=3) {
                blocked=!grainClear(level,caster,source,palm);
                checked=now;
            }
            for(var group:emitter.getParticles().values()) for(var child:group) {
                if(!(child instanceof TileParticle p)||p.isRemoved()) continue;
                if(blocked) {
                    p.setInternalVelocity(new Vector3f());
                    if(p.getLifetime()-p.getAge()>3) p.setAge(p.getLifetime()-3);
                    continue;
                }
                double t=Mth.clamp((p.getAge()+1)/(double)Math.max(1,p.getLifetime()),0,1);
                double u=t*(.66+.34*t);
                double phase=(p.getMemRandom(TWIST)*2.0+t*.62)*Math.PI;
                double curl=(.065+.078*Math.sin(Math.PI*t))*(1-t);
                Vec3 next=source.lerp(palm,u).add(side.scale(Math.cos(phase)*curl))
                    .add(lift.scale(Math.sin(phase)*curl)).add(0,.17*Math.sin(Math.PI*t),0);
                // This is world simulation, so TileParticle's position and velocity use the same world basis.
                p.setInternalVelocity(vector(next).sub(p.getLocalPos()));
            }
        }
    }

    /** Confirmed item arrival only. Small pulse on the visible near face of the orb, never a HUD flash. */
    public static void itemArrival(ClientLevel level,Vec3 palm,int rgb,float strength) {
        itemArrival(level,palm,rgb,strength,-1);
    }

    public static void itemArrival(ClientLevel level,Vec3 palm,int rgb,float strength,int casterId) {
        itemArrival(level,palm,rgb,strength,casterId,true);
    }
    public static void itemArrival(ClientLevel level,Vec3 palm,int rgb,float strength,int casterId,boolean toOrb) {
        if(!visible(level,palm,palm,35)||!Float.isFinite(strength)||strength<=0)return;
        leases(level);
        RibbonRun item=RIBBONS.get(new RibbonKey(casterId,0,true));
        if(item!=null)item.stop(level.getGameTime());
        if(reserve(level,1)==0)return;
        float force=Mth.clamp(strength,0,1);
        float radius=casterId<0||!toOrb?0:MagnetoGatherOrbClient.renderedRadius(casterId);
        int tint=(rgb&0xffffff)==0?0x9da5b0:rgb&0xffffff;
        Vec3 viewer=Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        Vec3 front=viewer.subtract(palm).normalize();
        Vec3 surface=palm.add(front.scale(Mth.clamp(radius*.76f,.048f,.30f)));
        ParticleEmitter seal=configured(new ParticleEmitter(),"magneto_gather_arrive",ARRIVAL,1,5,5,
            .135f+.32f*radius+.09f*force,tint,false);
        var c=seal.config;
        c.colorOverLifetime.setColor(gradient(0xdc000000|mix(tint,0xf4faff,.25f),
            0x9b000000|mix(tint,0xf4faff,.14f),tint));
        Curve swell=new Curve(.57f,1.38f,.57f,1.38f,1f,"progress","scale");
        swell.setCurves(new ECBCurves(0,0,.23f,.71f,.54f,.91f,1,1));
        c.sizeOverLifetime.setEnable(true);
        c.sizeOverLifetime.setSize(new NumberFunction3(swell,swell,swell));
        launch(level,seal,surface);
    }
    public static void ballTrail(ClientLevel level,int entity,Vec3 center,int mass,boolean terminalCorrection) {
        ballTrail(level,entity,center,mass,terminalCorrection,null);
    }

    /** Breadcrumbs are exclusively the positions sampled by the actual traveling orb renderer. */
    public static void ballTrail(ClientLevel level,int entity,Vec3 center,int mass,boolean terminalCorrection,
                                 DoubleFunction<Vec3> frameCenter) {
        if(entity<0||mass<=0||!visible(level,center,center,35))return;
        flightLeases(level);
        FlightTrail route=FLIGHT_TRAILS.get(entity);
        if(route==null) {
            if(terminalCorrection||FLIGHT_TRAILS.size()>=18)return;
            route=new FlightTrail(level,entity,center,mass,frameCenter);
            FLIGHT_TRAILS.put(entity,route);
            route.open();
            return;
        }
        if(route.stopped!=Long.MIN_VALUE)return;
        route.frameCenter=frameCenter;
        route.add(center,terminalCorrection);
    }

    public static void stopBallTrail(ClientLevel level,int entity) {
        if(level!=flightWorld)return;
        FlightTrail route=FLIGHT_TRAILS.get(entity);
        if(route!=null)route.stop();
    }

    private static void flightLeases(ClientLevel level) {
        if(level==flightWorld)return;
        for(FlightTrail route:FLIGHT_TRAILS.values())route.dispose();
        FLIGHT_TRAILS.clear();
        flightWorld=level;
    }

    private static void flightTick(ClientLevel level) {
        flightLeases(level);
        if(level==null||FLIGHT_TRAILS.isEmpty())return;
        var routes=FLIGHT_TRAILS.values().iterator();
        long now=level.getGameTime();
        while(routes.hasNext()) {
            FlightTrail route=routes.next();
            if(route.stopped==Long.MIN_VALUE&&now-route.heard>=3)route.stop();
            if(route.stopped!=Long.MIN_VALUE&&now-route.stopped>=5) {
                route.dispose();
                routes.remove();
            }
        }
    }

    private static final class FlightTrail {
        final ClientLevel level;
        final float force;
        final int seed;
        final List<Vec3> centers=new ArrayList<>(8);
        long heard, lastMotes=Long.MIN_VALUE, stopped=Long.MIN_VALUE;
        DoubleFunction<Vec3> frameCenter;
        FlightRibbon emitter;

        FlightTrail(ClientLevel level,int id,Vec3 center,int mass,DoubleFunction<Vec3> frameCenter) {
            this.level=level;
            this.frameCenter=frameCenter;
            force=Mth.clamp(mass/300f,0,1)+.32f*Mth.clamp((mass-300)/300f,0,1);
            seed=id*449;
            heard=level.getGameTime();
            centers.add(center);
        }

        void open() {
            emitter=new FlightRibbon(this);
            emitter.start(centers.get(0));
        }

        void add(Vec3 point,boolean terminal) {
            long now=level.getGameTime();
            Vec3 prior=centers.get(centers.size()-1);
            Vec3 motion=point.subtract(prior);
            double distance2=motion.lengthSqr();
            if(terminal&&centers.size()>1) {
                Vec3 heading=prior.subtract(centers.get(centers.size()-2));
                if(heading.dot(motion)<-.04||distance2>4.0)return; // no backwards or long correction line
            }
            if(distance2>10.9)centers.clear(); // skip gaps; no beam bridging unsampled positions
            heard=now;
            if(distance2<.0002)return;
            centers.add(point);
            if(centers.size()>7)centers.remove(0);
            if(!terminal&&centers.size()>1&&distance2<10.9&&now%2==0&&now!=lastMotes) {
                lastMotes=now;
                int granted=reserve(level,force>.60f?2:1);
                if(granted<=0)return;
                int grains=Math.min(granted,force>.60f?2:1);
                ParticleEmitter dust=configured(new ParticleEmitter(),"magneto_gather_ball_motes",GRAIN,grains,4,7,
                    .038f+.035f*force,0xa687ba,false);
                dust.config.colorOverLifetime.setColor(gradient(0x65ccb1ce,0xa982568b,0x00503969));
                dust.config.shape.setShape(new Scatter(motion.normalize().reverse(),.075f+.058f*force,.070f,.017f));
                launch(level,dust,prior.lerp(point,.25));
            }
        }

        void stop(){ if(stopped==Long.MIN_VALUE) stopped=level.getGameTime(); frameCenter=null; }
        void dispose(){if(emitter!=null)emitter.remove(true);}

        Vec3 head(float partial) {
            int last=centers.size()-1;
            Vec3 newest=centers.get(last);
            if(stopped!=Long.MIN_VALUE)return newest;
            if(frameCenter!=null) {
                Vec3 rendered=frameCenter.apply(partial);
                if(finite(rendered)&&rendered.distanceToSqr(newest)<3.3*3.3)return rendered;
            }
            return last==0?newest:centers.get(last-1).lerp(newest,Mth.clamp(partial,0,1));
        }
    }

    /** Photon ribbon sampled at equal distance along the real short trail; never connected to the aim point. */
    private static final class FlightRibbon extends TrailEmitter {
        private final FlightTrail route;
        private Vec3 previousRight;
        private Vector3f head;

        @Override public String name(){return "magneto_ball_trail_runtime";}

        FlightRibbon(FlightTrail route) {
            this.route=route;
            setName("magneto_gather_ball_trail");
            config.setDuration(20);
            config.setLooping(true); // explicitly removed with trajectory lease / 5 tick fade
            config.setTime(5);
            config.setParallelRendering(false);
            config.setMinVertexDistance(.014f);
            config.renderer.setLayer(RendererSetting.Layer.Translucent);
            config.renderer.setBloomEffect(false);
            config.lights.setEnable(true);
            config.lights.setBlockLight(new Constant(12));
            config.lights.setSkyLight(new Constant(14));
            mat(config.material,RIBBON,false);
            head=vector(route.centers.get(0));
            trailParticle.setHeadPositionSupplier(partial -> head);
            trailParticle.setOnUpdate(() -> rebuild(1));
        }

        void start(Vec3 origin) {
            IEffect fx=new IEffect() {
                @Override public ClientLevel getLevel(){return route.level;}
                @Override public void updateFXObjectFrame(IFXObject object,float partial){rebuild(partial);}
            };
            emmit(fx,vector(origin),null,null);
        }

        private void rebuild(float partial) {
            var tails=trailParticle.getTails();
            tails.clear();
            int last=route.centers.size()-1;
            if(last<=0)return;
            Vec3 at=route.head(partial);
            head=vector(at);
            float force=route.force;
            double time=route.level.getGameTime()+partial;
            float fade=route.stopped==Long.MIN_VALUE?1:
                (float)Mth.clamp(1-(time-route.stopped)/5,0,1);
            if(fade<=0)return;
            // The frame head can lie behind the newest fixed-step breadcrumb. Never trace
            // forward from the mesh only to double back (visible as a kink at 60+ fps).
            Vec3 heading=route.centers.get(last).subtract(route.centers.get(last-1)).normalize();
            double cap=(1.35+1.85*force)*(.58+.42*fade);
            double traversed=0;
            Vec3 recent=at;
            var spine=new ArrayList<Vec3>(8);
            spine.add(at);
            for(int i=last;i>=0&&traversed<cap;i--) {
                Vec3 older=route.centers.get(i);
                if(spine.size()==1&&at.subtract(older).dot(heading)<=.002)continue;
                double section=recent.distanceTo(older);
                if(section<.027)continue;
                boolean full=traversed+section<cap;
                spine.add(full?older:recent.lerp(older,(cap-traversed)/section));
                traversed=Math.min(cap,traversed+section);
                recent=older;
            }
            if(traversed<.055||spine.size()<2)return;
            int points=Mth.clamp(9+(int)Math.ceil(traversed*4.5),11,23);
            float thickness=(.037f+.094f*force)*fade;
            double radius=.08+.35*force;
            // A single basis on the short ballistic segment avoids the seam when a
            // near-vertical cast crosses the up-vector cutoff between adjacent samples.
            Vec3 axis=spine.get(spine.size()-1).subtract(at).normalize();
            Vec3 right=previousRight==null?side(axis):previousRight.subtract(axis.scale(previousRight.dot(axis)));
            if(right.lengthSqr()<.0001)right=side(axis);else right=right.normalize();
            previousRight=right;
            Vec3 up=axis.cross(right);
            int segment=1;
            double priorDistance=0;
            Vec3 a=spine.get(0),b=spine.get(1);
            double length=a.distanceTo(b);
            // Fill from oldest point to head so Photon keeps the right taper ordering.
            var baked=new TrailParticle.Tail[points];
            for(int i=0;i<points;i++) {
                float fraction=i/(float)(points-1);
                double offset=fraction*traversed;
                while(segment<spine.size()-1&&offset>priorDistance+length) {
                    priorDistance+=length;
                    a=b;b=spine.get(++segment);
                    length=a.distanceTo(b);
                }
                Vec3 center=a.lerp(b,Mth.clamp((offset-priorDistance)/Math.max(.0001,length),0,1));
                double phase=route.seed*.013+time*.22-offset*3.1;
                // Attach directly to the moving shell; the curl opens behind it.
                double coil=radius*Math.min(1,offset/.32)*(.54+.26*Math.sin(Math.PI*fraction))*Math.pow(1-fraction,1.16);
                if(route.stopped!=Long.MIN_VALUE)coil*=fade;
                Vec3 wrapped=center.add(right.scale(Math.cos(phase)*coil)).add(up.scale(Math.sin(phase)*coil));
                var tail=new TrailParticle.Tail(vector(wrapped),3);
                float glint=.32f+.58f*(.5f+.5f*(float)Math.cos(phase));
                int tint=mix(0x704271,0xce96d3,glint*(1-.44f*fraction));
                float alpha=fade*(.65f+.25f*force)*(float)Math.pow(1-fraction,.86);
                tail.color.set((tint>>16&255)/255f,(tint>>8&255)/255f,(tint&255)/255f,alpha);
                tail.width=thickness*(.34f+.66f*(1-fraction))*(1-fraction*.88f);
                baked[points-i-1]=tail;
            }
            for(var tail:baked)tails.add(tail);
            head=baked[points-1].position;
        }
    }

    /** The traveling orb ruptures only after the server confirms physical contact. */
    public static void ballImpact(ClientLevel level,Vec3 exactPos,Vec3 incoming,int mass,boolean contact,boolean paidHit) {
        ballImpact(level,exactPos,incoming,mass,contact,paidHit,null);
    }

    public static void ballImpact(ClientLevel level,Vec3 exactPos,Vec3 incoming,int mass,boolean contact,
                                  boolean paidHit,MagnetoImpactSurface surface) {
        if(!contact||mass<=0||!visible(level,exactPos,exactPos,35)) return;
        float force=Mth.clamp(mass/300f,0,1);
        boolean heavy=force>=.70f;
        float iris=heavy?(force-.70f)/.30f+.32f*Mth.clamp((mass-300)/300f,0,1):0;
        Vec3 back=finite(incoming)&&incoming.lengthSqr()>.001?incoming.normalize().reverse():UP;
        // Offsetting a few centimeters along the clear approach keeps the breakup out of the block.
        Vec3 shell=exactPos.add(back.scale(.027));
        boolean block=surface!=null&&surface.block();
        if(block) {
            back=Vec3.atLowerCornerOf(surface.face().getNormal());
            shell=exactPos.add(back.scale(.045));
            surfaceDebris(level,shell,back,force,surface);
        }
        int chips=reserve(level,(block?2:4)+Math.round(force*(block?3:6))+(paidHit?1:0));
        if(chips>0) {
            ParticleEmitter chipsAtContact=impactFragments("magneto_gather_ball_chip",chips,false,
                force,back,0x8494a5);
            launch(level,chipsAtContact,shell);
        }
        if(!block&&reserve(level,1)>0) {
            ParticleEmitter glint=configured(new ParticleEmitter(),"magneto_gather_ball_spark",GRAIN,1,
                3,3,.055f+.022f*force,0xc1ccd5,false);
            glint.config.colorOverLifetime.setColor(gradient(0x90d5dde8,0x70a6b6c8,0x008494a5));
            glint.config.shape.setShape(new Scatter(back,.09f,.08f,.012f));
            launch(level,glint,shell);
        }
        if(!heavy)return;
        // One terse, compressed silver contact flash before the plate iris opens.
        if(reserve(level,1)>0) {
            float diameter=.41f+.17f*iris;
            ParticleEmitter crush=configured(new ParticleEmitter(),"magneto_gather_ball_crush",GRAIN,1,3,3,
                diameter,0xc7d1d9,false);
            crush.config.setStartSize(new NumberFunction3(diameter,.48f*diameter,diameter));
            crush.config.colorOverLifetime.setColor(gradient(0xd9e6eaf4,0x98c5acd8,0x00503c61));
            launch(level,crush,shell);
        }
        int plates=reserve(level,11+Math.round(iris*5));
        if(plates>0) {
            ParticleEmitter thrownPlates=impactFragments("magneto_gather_ball_plate",plates,true,
                force,back,0x4f5e70);
            launch(level,thrownPlates,shell);
        }
        if(reserve(level,1)>0) {
            ParticleEmitter ripple=configured(new ParticleEmitter(),"magneto_gather_ball_shock",RIPPLE,1,6,6,
                .52f+.36f*iris,0x9e9dab,false);
            var config=ripple.config;
            config.colorOverLifetime.setColor(gradient(0x585c4d71,0x818a6d99,0x35707788,0x00606777));
            Curve expand=new Curve(.59f,2.26f,.59f,2.26f,1f,"progress","radius");
            expand.setCurves(new ECBCurves(0,0,.24f,.61f,.60f,.89f,1,1));
            config.sizeOverLifetime.setEnable(true);
            config.sizeOverLifetime.setSize(new NumberFunction3(expand,expand,expand));
            launch(level,ripple,shell);
        }
    }

    /** A single bounded burst, styled from the confirmed block rather than the projectile.
     * Each grain starts on the exposed side of the struck face, even on walls and ceilings.
     * The surface firmness controls its return speed independently from the ball's mass. */
    private static void surfaceDebris(ClientLevel level,Vec3 point,Vec3 normal,float mass,MagnetoImpactSurface surface) {
        var state=surface.state();
        var material=MagnetoImpactAudio.classify(state,state.getSoundType(level,surface.pos(),null));
        float firm=Mth.clamp(surface.firmness(),0,1);
        int tint=MagnetoPhotonFxClient.blockTint(Minecraft.getInstance(),level,Block.getId(state),surface.pos());
        boolean dust=material==MagnetoImpactAudio.Material.SOFT;
        boolean wood=material==MagnetoImpactAudio.Material.WOOD;
        boolean sparks=material==MagnetoImpactAudio.Material.METAL;
        boolean glass=material==MagnetoImpactAudio.Material.GLASS;
        int count=reserve(level,3+Math.round(3*mass+3*firm)+(dust?2:0));
        if(count<=0)return;
        int pigment=sparks?mix(0xffb25c,tint,.12f):glass?mix(0xb8e2ed,tint,.25f):tint;
        int lit=mix(pigment,sparks?0xfff4bd:0xf4eee6,sparks?.81f:glass?.56f:.19f);
        int dim=mix(pigment,sparks?0xe76326:0x282522,sparks?.86f:.34f);
        float scale=dust?.14f+.13f*mass:sparks?.053f+.045f*firm:wood?.072f+.051f*mass:.066f+.068f*mass;
        ParticleEmitter e=configured(new ParticleEmitter(),"magneto_ball_surface_"+material.name().toLowerCase(java.util.Locale.ROOT),
            dust?DUST:sparks?GRAIN:CHIP,count,sparks?3:dust?9:6,sparks?7:dust?15:12,scale,pigment,false);
        var c=e.config;
        c.colorOverLifetime.setColor(gradient((dust?0x72000000:0xef000000)|lit,
            (dust?0x85000000:0xf3000000)|pigment,(dust?0x3d000000:0x99000000)|dim,dim));
        c.lights.setEnable(sparks);
        if(sparks) {
            c.lights.setBlockLight(new Constant(15));
            c.lights.setSkyLight(new Constant(15));
            mat(c.material,GRAIN,true);
        }
        if(wood||sparks||glass)c.setStartSize(new NumberFunction3(scale*(wood?1.95f:1.65f),scale*(sparks?.44f:.59f),scale));
        c.shape.setShape(new SurfaceSpray(normal,firm,mass,dust,sparks));
        c.physics.setEnable(true);
        c.physics.setHasCollision(!dust);
        c.physics.setFriction(new Constant(dust?.84f:sparks?.93f:.90f));
        c.physics.setGravity(new Constant(dust?.035f:sparks?.16f:.41f));
        c.physics.setBounceChance(new Constant(!dust&&firm>.35f?.28f:0));
        c.physics.setBounceRate(new Constant(.14f+.18f*firm));
        if(!sparks&&!dust){
            c.rotationOverLifetime.setEnable(true);
            c.rotationOverLifetime.setRoll(new RandomConstant(-18,18,false));
        }
        launch(level,e,point);
    }

    private static final class SurfaceSpray extends Dot {
        private final Vec3 normal,side,lift;
        private final float firm,mass;
        private final boolean dust,sparks;
        private int index;

        SurfaceSpray(Vec3 normal,float firm,float mass,boolean dust,boolean sparks) {
            this.normal=normal;side=side(normal);lift=normal.cross(side);
            this.firm=firm;this.mass=mass;this.dust=dust;this.sparks=sparks;
        }

        @Override public void nextPosVel(TileParticle p,IParticleEmitter emitter,Vector3f position,
                                         Vector3f rotation,Vector3f scale) {
            var r=p.getRandomSource();
            double angle=(index++ + r.nextDouble()*.35)*2.399963229728653;
            Vec3 radial=side.scale(Math.cos(angle)).add(lift.scale(Math.sin(angle)));
            double spread=(dust?.10:.07)+.11*mass+(sparks?.23:.14)*firm;
            Vec3 velocity=radial.scale(spread*(.48+.52*r.nextDouble())).add(normal.scale(
                (.025+.075*mass+(dust?.035:.19)*firm)*(.55+.60*r.nextDouble())));
            Vec3 offset=radial.scale((.02+.075*mass)*r.nextDouble()).add(normal.scale(.018));
            p.setLocalPos(vector(offset).add(position),true);
            p.setInternalVelocity(vector(velocity));
            p.setRotation(new Vector3f(0,0,(float)angle));
        }
    }

    /** Cosmetic flakes shed by a confirmed loss of shield mass, never on a mere toggle. */
    /** A small pressure cut, not a second explosion; block sparks stay on the approach side. */
    public static void spikeContact(ClientLevel level,Vec3 point,Vec3 direction,int share,boolean wall) {
        if(share<1||!visible(level,point,point,38))return;
        int count=reserve(level,wall?4:3);
        if(count<1)return;
        var back=wall?direction.reverse():direction;
        var contact=point.add(direction.scale(wall?-.055:.025));
        var e=configured(new ParticleEmitter(),wall?"magneto_spike_impact":"magneto_spike_pierce",wall?GRAIN:CHIP,
            count,3,6,wall?.061f:.050f,wall?0xc3c9d3:0x8694ab,false);
        e.config.colorOverLifetime.setColor(gradient(0x00d0d7e4,0xece5eef5,0x7498a6b9,0x00545b68));
        e.config.shape.setShape(new Scatter(back,.13f,.065f,0));
        launch(level,e,contact);
    }
    public static void shieldFlake(ClientLevel level,Vec3 center,Vec3 normal,float loss) {
        if(loss<=0||!visible(level,center,center,35))return;
        float fraction=Mth.clamp(loss,0,1);
        int count=reserve(level,2+Math.round(9*(float)Math.sqrt(fraction)));
        if(count<=0)return;
        var flakes=impactFragments("magneto_guard_broken_cladding",count,true,.21f+.57f*fraction,
            normal,0x65727c);
        launch(level,flakes,center.add(normal.scale(.025)));
    }

    private static ParticleEmitter impactFragments(String name,int count,boolean plates,float strength,Vec3 back,int tint) {
        float size=plates?.14f+.075f*strength:.065f+.049f*strength;
        ParticleEmitter emitter=configured(new ParticleEmitter(),name,CHIP,count,plates?8:5,plates?13:9,
            size,tint,false);
        var config=emitter.config;
        config.shape.setShape(new BallFragments(back,strength,plates));
        config.colorOverLifetime.setColor(plates?gradient(0xf267778a,0xff526178,0xbd394452,0x00263040):
            gradient(0xd2a7b6c4,0xff8d9eaf,0xab526175,0x00303949));
        config.lights.setBlockLight(new Constant(plates?7:9));
        config.lights.setSkyLight(new Constant(plates?9:12));
        config.physics.setEnable(true);
        config.physics.setHasCollision(true);
        config.physics.setRemovedWhenCollided(false);
        config.physics.setFriction(new Constant(plates?.90f:.86f));
        config.physics.setGravity(new Constant(plates?.49f:.32f));
        config.physics.setBounceChance(new Constant(.10f));
        config.physics.setBounceRate(new Constant(.18f));
        config.rotationOverLifetime.setEnable(true);
        config.rotationOverLifetime.setRoll(new RandomConstant(plates?-16:-24,plates?16:24,false));
        return emitter;
    }

    /** Layered shards form a radial iris that initially opens away from the contact surface. */
    private static final class BallFragments extends Dot {
        private final Vec3 back,side,lift;
        private final float force;
        private final boolean plates;
        private int index;

        BallFragments(Vec3 back,float force,boolean plates) {
            this.back=back;this.force=force;this.plates=plates;
            side=side(back);lift=back.cross(side);
        }

        @Override public void nextPosVel(TileParticle p,IParticleEmitter emitter,Vector3f position,
                                         Vector3f rotation,Vector3f scale) {
            var random=p.getRandomSource();
            double theta=index++*2.399963229728653+random.nextDouble()*.47;
            Vec3 radial=side.scale(Math.cos(theta)).add(lift.scale(Math.sin(theta)));
            double kick=(plates?.13:.077)+force*(plates?.15:.105);
            double drift=kick*(.52+.48*random.nextDouble());
            Vec3 offset=radial.scale((plates?.095:.032)*random.nextDouble())
                .add(back.scale(plates?.086:.024));
            Vec3 velocity=radial.scale(drift)
                .add(back.scale(kick*(.29+.39*random.nextDouble())));
            p.setLocalPos(vector(offset).add(position),true);
            p.setInternalVelocity(vector(velocity));
            p.setRotation(new Vector3f(0,0,(float)theta));
        }
    }

    public static void burst(ClientLevel level,Vec3 hand,Vec3 end,float strength,boolean hit) {
        if(!visible(level,hand,end,35)||!Float.isFinite(strength)||strength<=0)return;
        Vec3 delta=end.subtract(hand);
        if(delta.lengthSqr()<.009)return;
        Vec3 axis=delta.normalize();
        float power=Mth.clamp(strength,0,1);
        float aperture=.052f+.073f*power;

        // The bright silver spine and muted magnetic sheath terminate at the server trace.
        if(reserve(level,2)>0) shaft(level,hand,end,aperture,4,0xeadfe6ed,0x949495aa,0x009495aa,"magneto_gather_burst_spine");
        if(reserve(level,2)>0) shaft(level,hand,end,aperture*2.10f,6,0x88624f91,0x427455a7,0x007455a7,"magneto_gather_burst_field");
        int chips=reserve(level,8+Math.round(power*12));
        if(chips>0) {
            ParticleEmitter spray=configured(new ParticleEmitter(),"magneto_gather_burst_chips",CHIP,chips,
                6,12,.100f+.082f*power,0xb5bfce,false);
            spray.config.shape.setShape(new Scatter(axis,.42f+.27f*power,.17f+.15f*power,.38f));
            launch(level,spray,hand);
        }
        if(hit) {
            int impact=reserve(level,4+Math.round(power*7));
            if(impact>0) {
                ParticleEmitter chipsAtImpact=configured(new ParticleEmitter(),"magneto_gather_burst_impact",CHIP,
                    impact,6,11,.08f+.05f*power,0x929aa8,false);
                chipsAtImpact.config.shape.setShape(new Scatter(axis.reverse(),.19f,.31f,.11f));
                launch(level,chipsAtImpact,end.subtract(axis.scale(.07)));
            }
        }
    }

    private static ParticleEmitter configured(ParticleEmitter emitter,String name,ResourceLocation texture,int count,
                                              int lifeMin,int lifeMax,float size,int tint,boolean travel) {
        emitter.setName(name);
        ParticleConfig c=emitter.config;
        c.setDuration(2);
        c.setLooping(false);
        c.setMaxParticles(count);
        c.setSimulationSpace(ParticleConfig.Space.World);
        c.setParallelUpdate(false);
        c.setParallelRendering(false);
        c.setStartLifetime(lifeMin==lifeMax?new Constant(lifeMin):new RandomConstant(lifeMin,lifeMax,false));
        c.setStartSpeed(new Constant(0));
        c.setStartSize(new NumberFunction3(size,size,size));
        c.setStartColor(new Color(0xffffffff));
        c.shape.setShape(new Dot());
        c.physics.setEnable(false);
        c.emission.setEmissionRate(new Constant(0));
        EmissionSetting.Burst b=new EmissionSetting.Burst();
        b.time=0;
        b.setCount(new Constant(count));
        b.cycles=1;
        b.probability=1;
        c.emission.setBursts(List.of(b));

        int highlight=mix(tint,0xe8edf9,.30f);
        c.colorOverLifetime.setEnable(true);
        c.colorOverLifetime.setColor(gradient(0x8a000000|tint,0xf9000000|highlight,0xd8000000|tint,tint));
        c.lights.setEnable(true);
        c.lights.setBlockLight(new Constant(11));
        c.lights.setSkyLight(new Constant(13));
        c.renderer.setShade(false);
        c.renderer.setRenderMode(RendererSetting.Particle.Mode.Billboard);
        c.renderer.setLayer(RendererSetting.Layer.Translucent);
        c.renderer.setBloomEffect(false);
        mat(c.material,texture,false);
        if(travel && count>=8 && TAIL!=null) {
            c.trails.setEnable(true);
            c.trails.setRatio(.34f);
            c.trails.setLifetime(new Constant(.19f));
            c.trails.setDieWithParticles(true);
            c.trails.config.setWidthOverTrail(new Constant(size*.43f));
            c.trails.config.setColorOverTrail(gradient(0xa0000000|highlight,0x59000000|tint,tint));
            c.trails.config.lights.setEnable(true);
            c.trails.config.lights.setBlockLight(new Constant(11));
            c.trails.config.lights.setSkyLight(new Constant(13));
            c.trails.config.renderer.setBloomEffect(false);
            mat(c.trails.config.material,TAIL,false);
        }
        return emitter;
    }

    private static void shaft(ClientLevel level,Vec3 from,Vec3 to,float width,int life,
                              int bright,int fade,int end,String name) {
        BeamEmitter beam=new BeamEmitter();
        beam.setName(name);
        BeamConfig c=beam.getConfig();
        c.setDuration(life);
        c.setLooping(false);
        c.getEnd().set(vector(to.subtract(from)));
        c.setWidth(new Constant(width));
        c.setEmitRate(new Constant(.28f));
        c.setColor(gradient(bright,fade,end));
        c.lights.setEnable(true);
        c.lights.setBlockLight(new Constant(13));
        c.lights.setSkyLight(new Constant(15));
        c.renderer.setBloomEffect(false);
        c.renderer.setLayer(RendererSetting.Layer.Translucent);
        mat(c.material,BEAM,false);
        IEffect fx=() -> level;
        beam.emmit(fx,vector(from),null,null);
    }

    // These two open field lines exist only on paid material receipts, never on key-down alone.
    private static final Map<Integer,HoverField> AIR_BANK=new HashMap<>();

    private static boolean hoveringBank(Player p) {
        if(!p.isAlive()||p.isRemoved()||p.onGround()||p.level()!=Minecraft.getInstance().level ||
           MagnetoFlightControls.mode(p)!=dev.xgeneration.magneto.MagnetoFlightKinematics.HOVER)return false;
        var form=MagnetoGatherOrbClient.form(p);
        return form==dev.xgeneration.magneto.MagnetoGatherOrbSync.Form.GATHERING ||
               form==dev.xgeneration.magneto.MagnetoGatherOrbSync.Form.BANK_WITH_ORB;
    }

    /** Returns the hand assigned to this real payment; unpaid packets cannot steer either hand. */
    static HumanoidArm paidBank(ClientLevel level,int caster,Vec3 source,Vec3 serverEnd,int rgb,int paid,boolean toOrb){
        if(toOrb||paid<=0||!finite(source)||!finite(serverEnd)||source.distanceToSqr(serverEnd)<.10*.10||
                !(level.getEntity(caster) instanceof Player actor))return null;
        // The payment itself is authoritative. The pose snapshot can arrive a tick later;
        // the steering tracker buffers that receipt, while the visible field still requires HOVER+BANK.
        MagnetoBankSourceAim.paid(actor,source,paid);
        if(!hoveringBank(actor))return null;
        HumanoidArm hand=MagnetoBankSourceAim.sourceHand(actor,source);
        var mc=Minecraft.getInstance();
        if(mc.getCameraEntity()==null||mc.getCameraEntity().distanceToSqr(actor)>32*32)return hand;
        leases(level);
        var field=AIR_BANK.get(caster);
        if(field!=null && field.actor!=actor){field.close();AIR_BANK.remove(caster);field=null;}
        if(field==null){
            if(AIR_BANK.size()>=6)return hand;
            field=new HoverField(actor);
            AIR_BANK.put(caster,field);
        }
        field.paid(hand,source,rgb,level.getGameTime());
        return hand;
    }

    /** Same endpoint used by the active field line and source ribbon, not a scripted pose coordinate. */
    public static Vec3 activeAirPalm(Player actor,HumanoidArm hand,float partial){
        if(actor==null||hand==null||!hoveringBank(actor))return null;
        var f=AIR_BANK.get(actor.getId());
        if(f==null||f.actor!=actor)return null;
        var sample=f.sides[hand==HumanoidArm.RIGHT?1:0];
        return sample==null || actor.level().getGameTime()-sample.lastPaid>=15?null:
                MagnetoGatherPose.airBankPalm(actor,hand==HumanoidArm.RIGHT,partial);
    }

    private static final class HoverField {
        final Player actor;final HoverSide[] sides=new HoverSide[2];long lastPaid;
        HoverField(Player actor){this.actor=actor;}
        void paid(HumanoidArm hand,Vec3 source,int tint,long now){
            lastPaid=now;
            int index=hand==HumanoidArm.RIGHT?1:0;
            var lane=sides[index];
            if(lane==null){
                lane=new HoverSide(this,hand,source,tint,now);sides[index]=lane;
                lane.start();
            }else{
                if(now-lane.lastPaid>=15)lane.born=now;
                // The main source trails remain independent; latch this cosmetic accent for a few ticks
                // rather than whipping it between two valid donors on the same side in one packet batch.
                if(now-lane.selected>=5||source.distanceToSqr(lane.source)<.04){
                    if(source.distanceToSqr(lane.source)>=.04)lane.selected=now;
                    lane.source=source;lane.tint=mix(lane.tint,tint,.28f);
                }
                lane.lastPaid=now;
            }
        }
        void close(){for(var side:sides)if(side!=null)side.remove(true);}
    }

    /** A restrained induction arc on the last arm's length of the paid source's approach.
     * No generic ring if only one side receives material, nor a fake stream on the inactive side. */
    private static final class HoverSide extends TrailEmitter {
        final HoverField field;final HumanoidArm hand;Vec3 source;int tint;long lastPaid,born,selected;Vector3f end;
        @Override public String name(){return "magneto_levitating_bank_line";}
        HoverSide(HoverField field,HumanoidArm hand,Vec3 source,int tint,long tick){
            this.field=field;this.hand=hand;this.source=source;this.tint=tint;lastPaid=born=selected=tick;
            setName("magneto_levitating_bank_line");
            config.setDuration(20);config.setLooping(true);config.setTime(4);
            config.setParallelRendering(false);config.setMinVertexDistance(.012f);
            config.renderer.setLayer(RendererSetting.Layer.Translucent);
            config.renderer.setBloomEffect(false);config.lights.setEnable(true);
            config.lights.setBlockLight(new Constant(10));config.lights.setSkyLight(new Constant(12));
            mat(config.material,RIBBON,false);
            end=vector(field.actor.position());
            trailParticle.setHeadPositionSupplier(delta->end);
            trailParticle.setOnUpdate(()->draw(1));
        }
        void start(){
            var p=field.actor;
            emmit(new IEffect(){
                public ClientLevel getLevel(){return (ClientLevel)p.level();}
                public void updateFXObjectFrame(IFXObject fx,float delta){draw(delta);}
            },vector(p.position()),null,null);
        }
        void draw(float partial){
            var out=trailParticle.getTails();out.clear();
            var actor=field.actor;var mc=Minecraft.getInstance();
            if(mc.options.particles().get()==ParticleStatus.MINIMAL)return;
            var palm=activeAirPalm(actor,hand,partial);
            if(palm==null)return;
            double now=actor.level().getGameTime()+partial;
            float blend=(float)(Mth.clamp((now-born)/4,0,1)*Mth.clamp((lastPaid+15-now)/8,0,1));
            float pose=MagnetoGatherPose.airborneBank(actor,partial);
            if(blend*pose<.012f)return;
            boolean first=actor==mc.getCameraEntity() && mc.options.getCameraType().isFirstPerson();
            double yaw=Math.toRadians(Mth.rotLerp(partial,actor.yBodyRotO,actor.yBodyRot));
            var outward=new Vec3(-Math.cos(yaw),0,-Math.sin(yaw)).scale(hand==HumanoidArm.RIGHT?1:-1);
            var away=source.subtract(palm);
            double d=away.length();if(d<.13)return;
            // Begin on the actual incoming approach, not a fixed high socket or the other player's body.
            Vec3 start=palm.add(away.scale(Math.min(first?.74:1.15,d*.67)/d));
            int chrome=mix(0xb7a3c2,tint,.50f),segments=11;
            for(int i=0;i<=segments;i++){
                float t=i/(float)segments;
                double bend=Math.sin(t*Math.PI);
                Vec3 point=start.lerp(palm,t).add(outward.scale(.18*bend)).add(0,.060*bend,0);
                var sample=new TrailParticle.Tail(vector(point),3);
                float w=(float)(t*1.23-(now-born)*.047+(hand==HumanoidArm.RIGHT?.08:-.08));
                float flash=Math.max(0,1-4*Math.abs(w-(float)Math.floor(w)-.55f));
                float clear=first?aimClear(actor,point,partial):1;
                sample.color.set((chrome>>16&255)/255f,(chrome>>8&255)/255f,(chrome&255)/255f,
                    (float)(blend*pose*(first?.34f:.67f)*bend*(.42f+.54f*flash)*clear));
                sample.width=(.016f+.025f*flash)*(.4f+.6f*(float)bend);
                out.add(sample);if(i==segments)end=sample.position;
            }
        }
    }

    /** Only the close-in, local first-person path fades near the lens / in the narrow crosshair cone. */
    private static float aimClear(Player actor,Vec3 point,float partial){
        var mc=Minecraft.getInstance();
        if(actor!=mc.getCameraEntity()||!mc.options.getCameraType().isFirstPerson())return 1;
        var rel=point.subtract(mc.gameRenderer.getMainCamera().getPosition());double d=rel.length();
        if(d>2.4)return 1;
        double forward=actor.getViewVector(partial).dot(rel);
        if(forward<=.035)return 0;
        double lateral=Math.sqrt(Math.max(0,rel.lengthSqr()-forward*forward));
        float angle=(float)Mth.clamp((lateral/Math.max(forward,.06)-.09)/.18,0,1);
        return (float)(Mth.clamp((d-.12)/.23,0,1)*Mth.lerp(Mth.clamp((d-1.55)/.85,0,1),angle,1));
    }

    private record RibbonKey(int caster,long cell,boolean item) {}

    private static void leases(ClientLevel level) {
        if (level == ribbonWorld) return;
        for (RibbonRun active:RIBBONS.values()) active.dispose();
        RIBBONS.clear();
        for(var field:AIR_BANK.values())field.close();
        AIR_BANK.clear();
        ribbonWorld=level;
    }

    @SubscribeEvent
    public static void ribbonTick(TickEvent.ClientTickEvent event) {
        if(event.phase!=TickEvent.Phase.END)return;
        ClientLevel level=Minecraft.getInstance().level;
        leases(level);
        flightTick(level);
        if(level!=null)AIR_BANK.values().removeIf(field->{
            if(hoveringBank(field.actor)&&level.getGameTime()-field.lastPaid<15)return false;
            field.close();return true;
        });
        if(level==null||RIBBONS.isEmpty())return;
        long tick=level.getGameTime();
        var it=RIBBONS.values().iterator();
        while(it.hasNext()) {
            RibbonRun run=it.next();
            if(tick>=run.until+4) {
                run.dispose();
                it.remove();
            } else run.tick();
        }
    }

    /** One leased world-space strip per source, no new particles every packet and no stale cloud after release. */
    private static final class RibbonRun {
        private final ClientLevel level;
        private final RibbonKey key;
        private final double seed;
        private Vec3 from,anchor;
        private float current,target,previous,curl=1;
        private int tint;
        private long until,checked=Long.MIN_VALUE;
        private boolean blocked,toOrb;
        private RibbonEmitter body,edge;

        private HumanoidArm rail;
        RibbonRun(ClientLevel level,RibbonKey key,long now,Vec3 from,Vec3 anchor,int tint,float amount,boolean toOrb,HumanoidArm rail) {
            this.rail=rail;
            this.toOrb=toOrb;
            this.level=level;this.key=key;
            long mix=key.cell*0x9e3779b97f4a7c15L+key.caster*0xbb67ae8584caa73bL;
            seed=((mix>>>39)&65535L)*(Math.PI/32768);
            this.from=from;this.anchor=anchor;this.tint=tint;
            current=target=previous=amount;
            until=now+10;
        }

        void open() {
            body=new RibbonEmitter(this,false);
            body.start();
            if(Minecraft.getInstance().options.particles().get()!=ParticleStatus.MINIMAL) {
                edge=new RibbonEmitter(this,true);
                edge.start();
            }
            testPath();
        }

        void refresh(long now,Vec3 from,Vec3 anchor,int tint,float amount,boolean toOrb,HumanoidArm rail) {
            this.rail=rail;
            this.toOrb=toOrb;
            this.from=from;this.anchor=anchor;this.tint=tint;
            target=amount;
            until=now+10;
            testPath();
        }

        void stop(long now){until=Math.min(until,now);}
        void dispose(){
            if(body!=null)body.remove(true);
            if(edge!=null)edge.remove(true);
        }

        void tick(){
            previous=current;
            current=Mth.lerp(.46f,current,target);
            long now=level.getGameTime();
            if(checked==Long.MIN_VALUE||now-checked>=4) testPath();
        }

        Vec3 end(float partial) {
            return livePoint(level,key.caster,anchor,partial,toOrb,rail);
        }

        private void testPath() {
            checked=level.getGameTime();
            Vec3 palm=end(1);
            if(!clear(from,palm)) {blocked=true;return;}
            blocked=false;
            if(clearPath(palm,1))curl=1;
            else if(clearPath(palm,.43))curl=.43f;
            else curl=0;
        }

        private boolean clearPath(Vec3 palm,double scale) {
            Vec3 prev=from;
            for(int i=1;i<=4;i++) {
                Vec3 next=point(palm,i*.25,level.getGameTime(),scale,0);
                if(!clear(prev,next))return false;
                prev=next;
            }
            return true;
        }

        private boolean clear(Vec3 a,Vec3 b) {
            return level.clip(new ClipContext(a,b,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,
                level.getEntity(key.caster))).getType()==HitResult.Type.MISS;
        }

        Vec3 point(Vec3 palm,double t,double time,double fold,int strand) {
            Vec3 path=palm.subtract(from);
            double length=path.length();
            if(length<.04||t<=0||t>=1)return from.lerp(palm,t);
            Vec3 forward=path.scale(1/length),side=side(forward),up=forward.cross(side);
            // A restrained S fold with one broad, stable twist, and no random point changes between packets.
            double angle=seed+t*2.20+.11*Math.sin(time*.22-t*3.4)+(strand==0?0:.93);
            double width=(strand==0?.24:.34)+Math.min(length,8)*(strand==0?.044:.054);
            double radius=width*fold*Math.sin(t*Math.PI)*(1-.49*t);
            double swing=Math.sin(t*Math.PI*2)*.085*fold;
            double lift=t<.42?.115*Math.sin(Math.PI*t/.42)*fold:0;
            return from.add(path.scale(t)).add(side.scale(Math.cos(angle)*radius+swing)).add(up.scale(Math.sin(angle)*radius)).add(0,lift,0);
        }
    }

    /** A Photon trail native to its own engine; vertex samples move smoothly, with no square motes. */
    private static final class RibbonEmitter extends TrailEmitter {
        private final RibbonRun run;
        private final boolean edge;
        private Vector3f head;

        // Photon calls name() in FXObject's constructor. Do not enter its editor-only
        // exact-class registration lookup for this runtime-only, scripted trail subclass.
        @Override public String name(){return "magneto_gather_runtime_trail";}
        RibbonEmitter(RibbonRun run,boolean edge) {
            this.run=run;this.edge=edge;
            setName(edge?"magneto_gather_pull_edge":"magneto_gather_pull_ribbon");
            config.setDuration(20);
            config.setLooping(true); // explicitly retired by the short source lease, including zero-reserve and disconnect
            config.setTime(4);
            config.setParallelRendering(false);
            config.setMinVertexDistance(.018f);
            config.renderer.setLayer(RendererSetting.Layer.Translucent);
            config.renderer.setBloomEffect(false);
            config.lights.setEnable(true);
            config.lights.setBlockLight(new Constant(11));
            config.lights.setSkyLight(new Constant(13));
            mat(config.material,RIBBON,false);
            head=vector(run.end(1));
            trailParticle.setHeadPositionSupplier(partial -> head);
            trailParticle.setOnUpdate(() -> rebuild(1));
        }

        void start() {
            IEffect effect=new IEffect() {
                @Override public ClientLevel getLevel(){return run.level;}
                @Override public void updateFXObjectFrame(IFXObject object,float partial){rebuild(partial);}
            };
            emmit(effect,vector(run.from),null,null);
            rebuild(1);
        }

        private void rebuild(float partial) {
            TrailParticle.TailArray samples=trailParticle.getTails();
            samples.clear();
            double now=run.level.getGameTime()+partial;
            float fade=(float)Mth.clamp((run.until+4-now)/4,0,1);
            if(run.blocked||fade<=0)return;
            float fill=Mth.lerp(partial,run.previous,run.current);
            float thread=edge?Mth.clamp((fill-.12f)/.88f,0,1):1;
            if(thread<=.015f)return;
            Vec3 palm=run.end(partial);
            var self=Minecraft.getInstance().player;
            boolean fadeAim=run.rail!=null && self!=null && self.getId()==run.key.caster;
            double distance=run.from.distanceTo(palm);
            if(distance<.04||distance>33)return;
            float aperture=(.045f+.145f*fill)*(edge?.46f:1)*fade;
            float opacity=(.65f+.35f*fill)*fade*(edge?.79f*thread:1);
            int points=Mth.clamp(12+(int)Math.ceil(distance*1.6),13,25);
            for(int i=0;i<points;i++) {
                float t=i/(float)(points-1);
                Vec3 here=run.point(palm,t,now,run.curl,edge?1:0);
                var tail=new TrailParticle.Tail(vector(here),3);
                float rim=(float)Math.sin(Math.PI*t);
                // The leading highlight travels monotonically toward the hand; source chroma stays intact.
                float roll=(float)(t*2.12-now*.115+(edge?.35:0));
                float speed=roll-(float)Math.floor(roll);
                float glint=Math.max(0,1-Math.abs(speed-.67f)*4.8f);
                float shine=edge?.13f+.12f*glint:.055f+.13f*glint;
                int lit=mix(run.tint,0xe3eaf3,shine);
                float dark=edge?.84f+.16f*rim:.78f+.19f*rim;
                float shade=opacity*(.45f+.55f*rim)*(.89f+.11f*glint);
                if(fadeAim)shade*=aimClear(self,here,partial);
                tail.color.set((lit>>16&255)*dark/255,(lit>>8&255)*dark/255,(lit&255)*dark/255,shade);
                tail.width=aperture*(.56f+.71f*rim)*(1-.76f*t)*(.91f+.17f*glint);
                samples.add(tail);
                if(i==points-1)head=tail.position;
            }
        }
    }
    private static final class Scatter extends Dot {
        private final Vec3 axis,right,up;
        private final float power,spread,front;
        Scatter(Vec3 axis,float power,float spread,float front) {
            this.axis=axis;right=side(axis);up=axis.cross(right);
            this.power=power;this.spread=spread;this.front=front;
        }
        @Override public void nextPosVel(TileParticle particle,IParticleEmitter emitter,Vector3f position,
                                         Vector3f rotation,Vector3f scale) {
            var rand=particle.getRandomSource();
            double theta=rand.nextDouble()*Math.PI*2;
            double radius=rand.nextDouble();
            Vec3 turn=right.scale(Math.cos(theta)).add(up.scale(Math.sin(theta)));
            Vec3 offset=axis.scale(front*rand.nextDouble()).add(turn.scale(radius*.11));
            Vec3 impulse=axis.scale(power*(.45+.55*rand.nextDouble())).add(turn.scale(spread*radius));
            particle.setLocalPos(vector(offset).add(position),true);
            particle.setInternalVelocity(vector(impulse));
            particle.setRotation(new Vector3f(0,0,(float)theta));
        }
    }

    private static Vec3 livePoint(ClientLevel level,int casterId,Vec3 fallback,float partial,boolean toOrb) {
        return livePoint(level,casterId,fallback,partial,toOrb,null);
    }
    private static Vec3 livePoint(ClientLevel level,int casterId,Vec3 fallback,float partial,boolean toOrb,HumanoidArm rail) {
        if(casterId>=0&&level.getEntity(casterId) instanceof Player actor&&actor.isAlive()) {
            if(!toOrb && rail!=null && hoveringBank(actor)){
                var end=MagnetoGatherPose.airBankPalm(actor,rail==HumanoidArm.RIGHT,partial);
                if(finite(end)&&end.distanceToSqr(fallback)<2.65*2.65)return end;
            }
            Vec3 picked=MagnetoGatherOrbClient.collectionPoint(actor,partial,toOrb);
            if(picked.distanceToSqr(fallback)<2.65*2.65)return picked;
        }
        return fallback;
    }

    private static boolean visible(ClientLevel level,Vec3 from,Vec3 to,double range) {
        if(level==null||level!=Minecraft.getInstance().level||!finite(from)||!finite(to)||from.distanceToSqr(to)>range*range)return false;
        var camera=Minecraft.getInstance().getCameraEntity();
        return camera==null||Math.min(camera.distanceToSqr(from),camera.distanceToSqr(to))<52*52;
    }

    private static int reserve(ClientLevel level,int desired) {
        long tick=level.getGameTime();
        if(level!=budgetLevel.get()||tick!=budgetTick) {
            if(level!=budgetLevel.get()) budgetLevel=new WeakReference<>(level);
            budgetTick=tick;
            particlesLeft=96;
            emittersLeft=8;
        }
        if(emittersLeft<=0)return 0;
        ParticleStatus detail=Minecraft.getInstance().options.particles().get();
        if(detail==ParticleStatus.MINIMAL)desired=Math.max(2,desired/2);
        else if(detail==ParticleStatus.DECREASED)desired=Math.max(2,(desired*3)/4);
        int granted=Math.min(desired,particlesLeft);
        if(granted>0){particlesLeft-=granted;emittersLeft--;}
        return granted;
    }

    private static void launch(ClientLevel level,ParticleEmitter emitter,Vec3 source) {
        IEffect fx=() -> level;
        emitter.emmit(fx,vector(source),null,null);
    }

    private static void mat(MaterialSetting m,ResourceLocation texture,boolean additive) {
        m.setMaterial(new TextureMaterial(texture));
        m.setCull(false);
        m.setDepthTest(true);
        m.setDepthMask(false);
        BlendMode blend=m.getBlendMode();
        blend.setEnableBlend(true);
        blend.setSrcColorFactor(GlStateManager.SourceFactor.SRC_ALPHA);
        blend.setDstColorFactor(additive?GlStateManager.DestFactor.ONE:GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        blend.setSrcAlphaFactor(GlStateManager.SourceFactor.ONE);
        blend.setDstAlphaFactor(GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        blend.setBlendFunc(BlendMode.BlendFuc.ADD);
    }

    private static Gradient gradient(int... stops) {
        Gradient g=new Gradient();
        GradientColor c=g.getGradientColor();
        c.getAP().clear();c.getRP().clear();c.getGP().clear();c.getBP().clear();
        for(int i=0;i<stops.length;i++) {
            int a=stops[i];float t=i/(float)Math.max(1,stops.length-1);
            c.addAlpha(t,(a>>>24)/255f);
            c.addRGB(t,(a>>16&255)/255f,(a>>8&255)/255f,(a&255)/255f);
        }
        return g;
    }

    private static int mix(int a,int b,float t) {
        return Math.round(Mth.lerp(t,a>>16&255,b>>16&255))<<16
            |Math.round(Mth.lerp(t,a>>8&255,b>>8&255))<<8|Math.round(Mth.lerp(t,a&255,b&255));
    }

    private static Vec3 side(Vec3 axis){return axis.cross(Math.abs(axis.y)>.91?X:UP).normalize();}
    private static Vector3f vector(Vec3 v){return new Vector3f((float)v.x,(float)v.y,(float)v.z);}
    private static boolean finite(Vec3 p){return p!=null&&Double.isFinite(p.x)&&Double.isFinite(p.y)&&Double.isFinite(p.z);}
}
