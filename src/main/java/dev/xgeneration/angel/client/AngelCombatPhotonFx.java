package dev.xgeneration.angel.client;

import com.lowdragmc.lowdraglib.utils.GradientColor;
import com.lowdragmc.photon.client.fx.FX;
import com.lowdragmc.photon.client.gameobject.emitter.IParticleEmitter;
import com.lowdragmc.photon.client.gameobject.emitter.data.RendererSetting;
import com.lowdragmc.photon.client.gameobject.emitter.data.material.BlendMode;
import com.lowdragmc.photon.client.gameobject.emitter.data.material.TextureMaterial;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.Constant;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.color.Color;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.color.Gradient;
import com.lowdragmc.photon.client.gameobject.emitter.data.shape.Dot;
import com.lowdragmc.photon.client.gameobject.emitter.particle.ParticleConfig;
import com.lowdragmc.photon.client.gameobject.emitter.particle.ParticleEmitter;
import com.lowdragmc.photon.client.gameobject.particle.TileParticle;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.logging.LogUtils;
import dev.xgeneration.XGeneration;
import dev.xgeneration.angel.AngelCombat;
import java.util.ArrayDeque;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Vector3f;
import org.slf4j.Logger;

/** World-space Photon volumes. Authority is the accepted, sequenced combat cue, never local buttons. */
@Mod.EventBusSubscriber(modid=XGeneration.ID, value=Dist.CLIENT)
public final class AngelCombatPhotonFx {
    private static final Logger LOG=LogUtils.getLogger();
    private static final ResourceLocation WIND=XGeneration.id("textures/vfx/angel_wind_soft.png");
    private enum Kind {
        BUFFET("wing_slash_left"), SLASH_RIGHT("wing_slash_right"), HEAVY("wing_heavy_blow"),
        CHARGE("wing_charge"), WAKE("wing_wake"), IMPACT("wing_impact");
        final ResourceLocation resource;
        Kind(String file){resource=XGeneration.id("fx/angel/"+file+".fx");}
    }
    private static final Map<Kind,ParticleEmitter> CONFIGS=new EnumMap<>(Kind.class);
    private static final Map<IParticleEmitter,FlowFrame> FRAMES=new java.util.IdentityHashMap<>();
    private static final EnumSet<Kind> FAILED=EnumSet.noneOf(Kind.class);
    private static final Map<UUID,Stage> ACTORS=new HashMap<>();
    private static final Map<UUID,Boolean> STRIKE_SIDE=new HashMap<>();
    private static final ArrayDeque<Live> LIVE=new ArrayDeque<>();
    private static ClientLevel world;
    private static final int MAX_EMITTERS=64, HEAVY_WINDUP=7;
    private static final double RANGE_SQ=48*48;
    private record Live(UUID id,ParticleEmitter emitter){}
    private static final class Stage {
        final AbstractClientPlayer player;
        final AngelCombat.Cue cue;
        final long start;
        long last=Long.MIN_VALUE;
        boolean painted;
        Vec3 prev;
        boolean right;
        Stage(AbstractClientPlayer p,AngelCombat.Cue cue,long start){this.player=p;this.cue=cue;this.start=start;this.prev=p.position();}
    }
    private AngelCombatPhotonFx(){}

    /** Called once after the packet's level/entity/UUID/monotonic sequence have been checked. */
    public static void onCue(AbstractClientPlayer p,AngelCombat.Cue cue,long serial,long start){
        var mc=Minecraft.getInstance();
        syncWorld(mc.level);
        if(p==null || p.level()!=world)return;
        UUID id=p.getUUID(); ACTORS.remove(id);
        if(cue==AngelCombat.Cue.NONE || cue==AngelCombat.Cue.DIVE_RECOVER || !visible(p)){
            stopFor(id);return;
        }
        // Kill pre-release charge immediately. Impacts can overlap the last few ticks of the wake.
        if(cue!=AngelCombat.Cue.DIVE_IMPACT)stopFor(id);
        var stage=new Stage(p,cue,start);
        if(cue==AngelCombat.Cue.BUFFET_GROUND||cue==AngelCombat.Cue.BUFFET_AIR){
            var old=STRIKE_SIDE.get(p.getUUID());
            stage.right=old!=null&&!old;
            STRIKE_SIDE.put(p.getUUID(),stage.right);
        }
        ACTORS.put(id,stage);
    }

    private static boolean visible(AbstractClientPlayer p){
        var mc=Minecraft.getInstance();
        var camera=mc.getCameraEntity();
        return p!=null && world!=null && p.level()==world && !p.isRemoved() && p.isAlive() &&
            mc.player!=null && camera!=null && !p.isInvisibleTo(mc.player) && camera.distanceToSqr(p)<=RANGE_SQ &&
            AngelCombat.authorized(p);
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event){
        if(event.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();syncWorld(mc.level); if(world==null||mc.isPaused())return;
        LIVE.removeIf(l->{if(l.emitter().isAlive())return false;FRAMES.remove(l.emitter());return true;});
        long now=world.getGameTime();
        for(Iterator<Stage> it=ACTORS.values().iterator();it.hasNext();){
            var s=it.next(); var p=s.player;
            if(!visible(p) || world.getEntity(p.getId())!=p){stopFor(p.getUUID());it.remove();continue;}
            long age=now-s.start;
            if(age<0 || s.last==now)continue;
            if(age>=s.cue.duration){it.remove();continue;}
            s.last=now;
            Vec3 pos=p.position(),delta=pos.subtract(s.prev);s.prev=pos;
            float q=Mth.clamp(AngelCombatClient.charge(p,0),0,1);
            boolean first=(p==mc.player && mc.options.getCameraType().isFirstPerson());
            Vec3 forward=unit(AngelCombatClient.direction(p),p.getLookAngle());
            switch(s.cue){
                case BUFFET_GROUND,BUFFET_AIR,HEAVY_SLASH -> {
                    // Left-click and ground right-click intentionally render without VFX;
                    // aerial dash charge renders via AngelCombatVfx's 3D gathering wind ring.
                }
                case DASH_CHARGE -> {
                    // Handled cleanly by AngelCombatVfx's 3D wind-gathering ring.
                }
                case DIVE_READY -> {
                    // Keep dash clean without stray point-particle shards.
                }
                case DIVE_IMPACT -> {
                    // Clean impact without extra particle clutter.
                }
                default -> {}
            }
        }
    }

    private static Vec3 chest(AbstractClientPlayer p){return p.position().add(0,p.getBbHeight()*.63,0);}
    private static Vec3 unit(Vec3 a,Vec3 fallback){
        if(a==null||!Double.isFinite(a.lengthSqr())||a.lengthSqr()<1e-7)a=fallback;
        return a==null||!Double.isFinite(a.lengthSqr())||a.lengthSqr()<1e-7?new Vec3(0,0,1):a.normalize();
    }

    /** Exactly the version-1 compressed FX hierarchy used by Photon 1.1.17 FXHelper, with a
     * private, resource-pack-reloadable cache. No touching Photon's global FXHelper cache. */
    private static ParticleEmitter config(Kind k){
        var existing=CONFIGS.get(k); if(existing!=null||FAILED.contains(k))return existing;
        try(var stream=Minecraft.getInstance().getResourceManager().open(k.resource)){
            var nbt=NbtIo.readCompressed(stream);
            if(nbt.getInt("_version")!=1)throw new IllegalArgumentException("unknown FX schema");
            FX fx=new FX();fx.deserializeNBT(nbt.getCompound("fx"));
            var objects=fx.getMainFX().objects();
            if(objects.size()!=1 || !(objects.get(0) instanceof ParticleEmitter template))
                throw new IllegalArgumentException("expected one native Photon particle emitter");
            var c=template.config;
            if(c.getMaxParticles()<8 || c.getMaxParticles()>80 || c.emission.getBursts().isEmpty())
                throw new IllegalArgumentException("invalid native count/burst");
            c.setSimulationSpace(ParticleConfig.Space.World);c.setParallelUpdate(false);c.setParallelRendering(false);
            c.setStartColor(new Color(0xFFFFFFFF));
            c.shape.setShape(new FlowShape());c.physics.setEnable(false);
            c.renderer.setLayer(RendererSetting.Layer.Translucent);c.renderer.setShade(false);c.renderer.setBloomEffect(false);
            c.renderer.setRenderMode(RendererSetting.Particle.Mode.Billboard);
            c.material.setMaterial(new TextureMaterial(WIND));c.material.setDepthMask(false);c.material.setCull(false);c.material.setDepthTest(true);
            var b=c.material.getBlendMode(); b.setEnableBlend(true);b.setBlendFunc(BlendMode.BlendFuc.ADD);
            b.setSrcColorFactor(GlStateManager.SourceFactor.SRC_ALPHA);b.setDstColorFactor(GlStateManager.DestFactor.ONE);
            b.setSrcAlphaFactor(GlStateManager.SourceFactor.ONE);b.setDstAlphaFactor(GlStateManager.DestFactor.ONE);
            c.lights.setEnable(true);c.lights.setBlockLight(new Constant(15));c.lights.setSkyLight(new Constant(15));
            int tint=switch(k){
                case BUFFET,SLASH_RIGHT -> 0xF0E6FAFF; case HEAVY -> 0xFFF2FCFF;
                case CHARGE -> 0xD8C8ECFF; case WAKE -> 0xDCE0F6FF; case IMPACT -> 0xF5EEFFFF;
            };
            c.colorOverLifetime.setEnable(true);
            c.colorOverLifetime.setColor(fade(tint));
            c.trails.setEnable(false);
            CONFIGS.put(k,template);return template;
        }catch(Exception bad){
            if(FAILED.add(k))LOG.warn("Angel Photon effect {} could not be loaded",k.resource,bad);
            return null;
        }
    }
    private static Gradient fade(int color){
        var g=new Gradient();GradientColor c=g.getGradientColor();
        c.getAP().clear();c.getRP().clear();c.getGP().clear();c.getBP().clear();
        float a=(color>>>24)/255f; c.addAlpha(0,a*.75f);c.addAlpha(.22f,a);c.addAlpha(1,0);
        float r=((color>>16)&255)/255f,gr=((color>>8)&255)/255f,b=(color&255)/255f;
        c.addRGB(0,r,gr,b);c.addRGB(1,r*.73f,gr*.82f,b*.92f);return g;
    }

    private static void emit(AbstractClientPlayer p,Kind k,Vec3 at,Vec3 f,float q,long phase,boolean first){
        var template=config(k);if(template==null)return;
        Vec3 ref=Math.abs(f.y)>.94?new Vec3(0,0,1):new Vec3(0,1,0);
        Vec3 right=unit(f.cross(ref),new Vec3(1,0,0)),up=unit(right.cross(f),new Vec3(0,1,0));
        var e=template.shallowCopy();
        while(LIVE.size()>=MAX_EMITTERS){var old=LIVE.removeFirst().emitter();old.remove(true);FRAMES.remove(old);}
        FRAMES.put(e,new FlowFrame(e.config.getMaxParticles(),k,f,right,up,q,phase,first?p.getEyePosition().subtract(at):null));
        var scene=world;
        e.emmit(()->scene,toFloat(at),null,null);
        LIVE.addLast(new Live(p.getUUID(),e));
    }
    private static Vector3f toFloat(Vec3 p){return new Vector3f((float)p.x,(float)p.y,(float)p.z);}

    /** Per-burst state belongs to the instance; native material, sprite, lifetime & emission config
     * can safely be shared by many simultaneously active players using Photon batches. */
    private static final class FlowFrame {
        final int count;
        final Kind kind;final Vec3 forward,right,up; final float q; final long phase; final Vec3 eye;
        int index;
        FlowFrame(int count,Kind kind,Vec3 f,Vec3 r,Vec3 u,float q,long phase,Vec3 eye){
            this.count=count;this.kind=kind;this.forward=f;this.right=r;this.up=u;this.q=q;this.phase=phase;this.eye=eye;
        }
    }
    private static final class FlowShape extends Dot {
        @Override public void nextPosVel(TileParticle particle,IParticleEmitter owner,Vector3f position,Vector3f rotation,Vector3f scale){
            var e=FRAMES.get(owner);if(e==null)return;
            int i=e.index++,n=e.count;
            double taper=Math.sin(Math.PI*((i%Math.max(1,n/2))/(double)Math.max(1,n/2-1)));
            double x,y,z,vx,vy,vz,q=e.q;
            switch(e.kind){
                case BUFFET,SLASH_RIGHT -> {
                    // Horizontal back-to-front single-wing crescent wind arc: 4 ribbon lanes sweeping across the front.
                    int lane=i%4,per=Math.max(1,n/4),j=i/4;
                    double t=(j%per)/(double)Math.max(1,per-1),side=e.kind==Kind.SLASH_RIGHT?1:-1;
                    double angle=(t-0.15)*2.05; // sweeps from outer side forward across center
                    double radius=1.15+lane*0.26;
                    x=side*(Math.cos(angle)*radius);
                    y=(lane-1.5)*0.11+0.12*Math.sin(t*Math.PI);
                    z=0.35+Math.sin(angle)*radius*1.15;
                    vx=-side*(0.10+0.08*t);vy=0.005*(lane-1.5);vz=0.22+0.14*t;
                }
                case HEAVY -> {
                    // Wide horizontal two-wing crescent shock-gust wall surging forward across the 5.2-block sweep.
                    int lane=i%5,per=Math.max(1,n/5),j=i/5;
                    double t=(j%per)/(double)Math.max(1,per-1),side=(lane&1)==0?-1:1;
                    double arc=t*2.15;
                    double radius=1.55+lane*0.28;
                    x=side*(Math.cos(arc)*radius*1.15);
                    y=(lane-2)*0.14+0.18*Math.sin(t*Math.PI);
                    z=0.55+Math.sin(arc)*radius*1.25;
                    vx=side*(0.04-0.14*t);vy=0.006*(lane-2);vz=0.32+0.18*t;
                }
                case CHARGE -> {
                    // Short tapered helical arcs turn around the shoulders, open in the middle.
                    double t=(i%Math.max(1,n/2))/(double)Math.max(1,n/2-1),strand=i/Math.max(1,n/2);
                    double a=e.phase*.62+t*1.66+strand*Math.PI;
                    double rad=.94+.23*q-.16*t; x=Math.cos(a)*rad; y=Math.sin(a)*rad*.74;
                    z=-.55-.53*(1-t)-.12*Math.sin(2*a);vx=-.016*x;vy=-.016*y;vz=.032;
                }
                case WAKE -> {
                    // Detached twin slipstreams (never a screen-centred speed-line overlay).
                    int half=Math.max(1,n/2),strand=i/half;
                    double t=(i%half)/(double)Math.max(1,half-1),side=(strand&1)==0?-1:1;
                    x=side*(.78+.36*t+.14*q); y=.20-.23*t+.09*Math.sin(t*Math.PI+e.phase*.46);
                    z=-.31-t*(1.04+.56*q);vx=side*.025;vy=-.014;vz=-.09;
                }
                case IMPACT -> {
                    // Two broken, tilted half-hoops expand radially in the actual contact plane.
                    int half=Math.max(1,n/2),strand=i/half;
                    double t=(i%half)/(double)Math.max(1,half-1),side=(strand&1)==0?-1:1;
                    double a=strand*Math.PI+.23+t*(Math.PI-.43), rad=.56+.14*q;
                    x=Math.cos(a)*rad; y=Math.sin(a)*rad;z=.12*taper+side*.07;
                    vx=Math.cos(a)*(.092+.055*q);vy=Math.sin(a)*(.092+.055*q);vz=-.025;
                }
                default -> {return;}
            }
            Vec3 off=e.right.scale(x).add(e.up.scale(y)).add(e.forward.scale(z));
            // In first person, clip particles that would start inside the camera instead of flashing a giant quad.
            if(e.eye!=null && off.distanceToSqr(e.eye)<.42){particle.setRemoved(true);return;}
            Vec3 vel=e.right.scale(vx).add(e.up.scale(vy)).add(e.forward.scale(vz));
            particle.setLocalPos(particle.getLocalPos().add(toFloat(off)).add(position),true);
            particle.setInternalVelocity(toFloat(vel));
        }
    }
    private static void stopFor(UUID id){LIVE.removeIf(x->{if(!x.id().equals(id))return false;x.emitter().remove(true);FRAMES.remove(x.emitter());return true;});}
    private static void clear(){for(var e:LIVE)e.emitter().remove(true);LIVE.clear();FRAMES.clear();ACTORS.clear();STRIKE_SIDE.clear();}
    private static void syncWorld(ClientLevel next){if(world!=next){clear();world=next;}}
    @SubscribeEvent public static void leave(EntityLeaveLevelEvent e){if(e.getLevel()==world && e.getEntity() instanceof AbstractClientPlayer p){ACTORS.remove(p.getUUID());stopFor(p.getUUID());}}
    @SubscribeEvent public static void unload(LevelEvent.Unload e){if(e.getLevel()==world)syncWorld(null);}
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e){syncWorld(null);}
    @Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
    public static final class Reload{
        @SubscribeEvent public static void register(RegisterClientReloadListenersEvent e){
            e.registerReloadListener((ResourceManagerReloadListener)manager->{clear();CONFIGS.clear();FAILED.clear();});
        }
    }
}
