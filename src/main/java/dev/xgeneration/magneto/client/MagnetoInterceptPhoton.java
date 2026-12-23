package dev.xgeneration.magneto.client;

import com.lowdragmc.lowdraglib.utils.GradientColor;
import com.lowdragmc.photon.client.fx.IEffect;
import com.lowdragmc.photon.client.gameobject.IFXObject;
import com.lowdragmc.photon.client.gameobject.emitter.IParticleEmitter;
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
import com.lowdragmc.photon.client.gameobject.emitter.data.shape.Dot;
import com.lowdragmc.photon.client.gameobject.emitter.particle.ParticleConfig;
import com.lowdragmc.photon.client.gameobject.emitter.particle.ParticleEmitter;
import com.lowdragmc.photon.client.gameobject.particle.TileParticle;
import com.mojang.blaze3d.platform.GlStateManager;
import java.lang.ref.WeakReference;
import dev.xgeneration.magneto.MagnetoPhotonFxSync;
import java.util.IdentityHashMap;
import net.minecraft.client.ParticleStatus;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

/** Client Photon effects around the tracked projectiles rather than an occluding shield billboard. */
public final class MagnetoInterceptPhoton {
    private static final ResourceLocation RING = ResourceLocation.fromNamespaceAndPath("photon","textures/particle/ring.png");
    private static final ResourceLocation TAIL = ResourceLocation.fromNamespaceAndPath("photon","textures/particle/kila_tail.png");
    private static final ResourceLocation STREAK = ResourceLocation.fromNamespaceAndPath("photon","textures/particle/laser.png");
    private static final Vec3 UP = new Vec3(0,1,0), RIGHT = new Vec3(1,0,0);
    private static final int HELD_BUDGET = 7;
    private static WeakReference<ClientLevel> sampledWorld=new WeakReference<>(null);
    private static long sampledTick = Long.MIN_VALUE;
    private static int heldSamples,captureBursts;
    private static final double TAU = Math.PI*2;

    private MagnetoInterceptPhoton() {}

    private static void budget(ClientLevel level){
        long now=level.getGameTime();
        if(sampledWorld.get()!=level||sampledTick!=now){
            if(sampledWorld.get()!=level)sampledWorld=new WeakReference<>(level);
            sampledTick=now;heldSamples=0;captureBursts=0;
        }
    }

    /** All confirmed pickups in this packet use one emitter. There is no duplicate projectile model,
     * inventory change or client hit. The original is already in its server-authoritative berth. */
    public static void retrieve(ClientLevel level,List<MagnetoPhotonFxSync.Cue> cues) {
        if(level!=Minecraft.getInstance().level||cues.isEmpty())return;
        MagnetoReturnRender.remember(level,cues);
        int lanes=Math.min(32,cues.size());
        int per=Minecraft.getInstance().options.particles().get()==ParticleStatus.ALL?2:1;
        var routes=new ReturnFlow(level,cues.subList(0,lanes),per);
        var pulse=emitters(TAIL,lanes*per,.077f,6,6,false,
            0x76e2d9ff,0xe3d8bfff,0xc59c8ce2,0x147f7ba2);
        pulse.setName("magneto_retrieval_flow");
        pulse.config.shape.setShape(routes);
        pulse.config.trails.setEnable(true);pulse.config.trails.setRatio(per==2?.32f:.55f);
        pulse.config.trails.setLifetime(new Constant(.25f));pulse.config.trails.setDieWithParticles(true);
        pulse.config.trails.config.setWidthOverTrail(new Constant(.031f));
        pulse.config.trails.config.setColorOverTrail(gradient(0xa3d0acff,0x786854a6,0x00594578));
        pulse.config.trails.config.renderer.setBloomEffect(false);
        material(pulse.config.trails.config.material,TAIL,false);
        pulse.emmit(routes,v(cues.get(0).a()),null,null);
    }

    private static final class ReturnFlow extends Dot implements IEffect {
        final ClientLevel level;
        final List<MagnetoPhotonFxSync.Cue> lanes;
        final IdentityHashMap<TileParticle,Integer> indices=new IdentityHashMap<>();
        final int per;
        int next;
        ReturnFlow(ClientLevel level,List<MagnetoPhotonFxSync.Cue> lanes,int per){
            this.level=level;this.lanes=List.copyOf(lanes);this.per=per;
        }
        @Override public ClientLevel getLevel(){return level;}
        @Override public void nextPosVel(TileParticle p,IParticleEmitter e,Vector3f pos,Vector3f rotation,Vector3f scale){
            int n=next++%(lanes.size()*per);indices.put(p,n);
            p.setLocalPos(v(lanes.get(n/per).a()),true);p.setInternalVelocity(new Vector3f());
        }
        @Override public void updateFXObjectTick(IFXObject o){
            if(!(o instanceof ParticleEmitter e))return;
            for(var group:e.getParticles().values())for(var child:group){
                if(!(child instanceof TileParticle p)||p.isRemoved())continue;
                Integer i=indices.get(p);if(i==null)continue;
                var cue=lanes.get(i/per);
                double t=Mth.clamp((p.getAge()+1.-(i%per)*.42)/5.35,0,1);
                double ease=t*t*(3-2*t);
                // No aim prediction or curved chord through cover. Vanilla depth-tests the streak.
                Vec3 end=cue.b();
                var target=level.getEntity(cue.id());
                if(target instanceof Projectile&&target.getDeltaMovement().lengthSqr()<.055&&target.distanceToSqr(end)<1.1)
                    end=end.lerp(target.position().add(0,target.getBbHeight()*.38,0),t*t);
                Vec3 at=cue.a().lerp(end,ease);
                p.setInternalVelocity(v(at).sub(p.getLocalPos()));
            }
        }
    }

    public static void capture(Vec3 center, Vec3 axis) {
        ClientLevel level=world(center,axis);
        if (level==null) return;
        budget(level);
        if(captureBursts++>=4)return;
        Basis basis=new Basis(axis);
        // Two narrow world-facing discs cross diagonally around the actual stopping point.
        ring(level, center.add(basis.axis().scale(-.14)), basis.axis().add(basis.right().scale(.32)).normalize(),
            .73f, 7, Vec3.ZERO, false, -1, 0x11AAA0EF,0xBBE7D5FF,0x737A45BD,0x00643C9C);
        ring(level, center.add(basis.axis().scale(.10)), basis.axis().subtract(basis.right().scale(.37)).normalize(),
            .58f, 6, Vec3.ZERO, false, -1, 0x00BD91F6,0x98BE99FF,0x436F44AF,0x006C42AA);
        ParticleEmitter sparks=emitters(TAIL,9,.052f,5,8,false,
            0xFFF3DEF9,0xCCBA8EFA,0x61956BDD,0x007143AA);
        sparks.setName("magneto_intercept_capture_glints");
        sparks.config.shape.setShape(new CaptureGlints(basis));
        sparks.config.trails.setEnable(true);
        sparks.config.trails.setRatio(.48f);
        sparks.config.trails.setLifetime(new Constant(.20f));
        sparks.config.trails.setDieWithParticles(true);
        sparks.config.trails.config.setWidthOverTrail(new Constant(.024f));
        sparks.config.trails.config.setColorOverTrail(gradient(0xBBD5A7FF,0x006B3796));
        sparks.config.trails.config.lights.setEnable(true);
        sparks.config.trails.config.lights.setBlockLight(new Constant(15));
        sparks.config.trails.config.lights.setSkyLight(new Constant(15));
        sparks.config.trails.config.renderer.setBloomEffect(false);
        material(sparks.config.trails.config.material,TAIL,true);
        launch(level,sparks,center);
    }

    public static void held(int id, Vec3 center, Vec3 axis) {
        ClientLevel level=world(center,axis);
        if (level==null || id<0) return;
        long now=level.getGameTime();
        budget(level);
        if (heldSamples>=HELD_BUDGET) return;
        heldSamples++;
        Basis basis=new Basis(axis);
        // Two collars, not a second bobbing projectile. Their local anchors ride the same
        // frame pose as the real arrow, even during a sharp turn or magnetic retrieval.
        double phase=id*.53;
        Vec3 tilt=basis.right().scale(Math.cos(phase)*.09).add(basis.up().scale(Math.sin(phase)*.09));
        ringAttached(level, center.add(basis.axis().scale(-.115)),basis.axis().add(tilt).normalize(),
            .49f,7,Vec3.ZERO,false,id,-.115,0x206C41BA,0x8FCDA6FF,0x508450C4,0x00663C9F);
        ringAttached(level, center.add(basis.axis().scale(.135)),basis.axis().subtract(tilt).normalize(),
            .39f,6,Vec3.ZERO,false,id,.135,0x00643B9B,0x568D59D1,0x477850B0,0x00593488);
    }

    public static void release(Vec3 origin, Vec3 axis, int count) {
        ClientLevel level=world(origin,axis);
        if (level==null || count<=0) return;
        var mc=Minecraft.getInstance();
        if (mc.player==null) return;
        Basis basis=new Basis(axis);
        int bundle=Mth.clamp(count,1,5)+Math.max(0,Math.min(32,count)-5)/6;
        Vec3 forward=basis.axis();
        double reach=2.64+.17*bundle;
        var hit=level.clip(new ClipContext(origin,origin.add(forward.scale(reach)),
            ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,mc.player));
        if (hit.getType()!=HitResult.Type.MISS) reach=Math.min(reach,Math.max(0,hit.getLocation().distanceTo(origin)-.11));
        if (reach<.23) return;
        // Moves rapidly out in the trajectory, opposite of the compact snap on capture.
        float size=.75f+bundle*.055f;
        Vec3 start=origin.add(forward.scale(Math.min(.84,reach*.38)));
        ring(level,start,forward,size,5,forward.scale(Math.min(.23,reach*.070)),true,-1,
            0xEAF3E7FF,0xB0CCA6FF,0x60814AC7,0x007342AA);
        if (reach>1.2) {
            ring(level,origin.add(forward.scale(Math.min(1.45,reach*.49))),forward,size*1.24f,5,
                forward.scale(Math.min(.31,reach*.085)),true,-1,0x55BA87FA,0x72A36DE9,0x3B6B3FA8,0x00623A9C);
            streak(level,start,origin.add(forward.scale(reach)),.036f+bundle*.003f,4,0xCCF5E3FF,0x8CAD72FF);
            if (bundle>=3) {
                // The center is a brief push impulse, not a new laser; wings communicate the real volley width.
                for(int side:new int[]{-1,1}) {
                    Vec3 near=start.add(basis.right().scale(side*.19));
                    Vec3 far=origin.add(forward.scale(reach*.8)).add(basis.right().scale(side*.26));
                    var wing=level.clip(new ClipContext(near,far,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,mc.player));
                    if (wing.getType()==HitResult.Type.MISS) streak(level,near,far,.031f,3,0xA2B989FF,0x72884ED6);
                }
            }
        }
    }

    private static ClientLevel world(Vec3 origin,Vec3 axis) {
        Minecraft mc=Minecraft.getInstance();
        if (mc.level==null || mc.isPaused() || !finite(origin) || !finite(axis) || axis.lengthSqr()<.1) return null;
        return mc.gameRenderer.getMainCamera().getPosition().distanceToSqr(origin)<=48*48 ? mc.level : null;
    }

    private static void ring(ClientLevel level,Vec3 center,Vec3 normal,float width,int life,Vec3 advance,
                             boolean glow,int anchor,int... colors) {
        ringAttached(level,center,normal,width,life,advance,glow,anchor,0,colors);
    }
    private static void ringAttached(ClientLevel level,Vec3 center,Vec3 normal,float width,int life,
                             Vec3 advance,boolean glow,int anchor,double axial,int... colors){
        ParticleEmitter emitter=emitters(RING,1,width,life,life,true,colors);
        emitter.setName(anchor>=0?"magneto_intercept_held_band":glow?"magneto_intercept_release_ring":"magneto_intercept_capture_band");
        ParticleConfig cfg=emitter.config;
        // Photon Vertical starts from the XY plane; rotateXYZ(+X,Y,0) points its normal along the projectile.
        float yaw=(float)Math.toDegrees(Math.asin(Mth.clamp(normal.x,-1,1)));
        float pitch=(float)Math.toDegrees(Math.atan2(-normal.y,normal.z));
        cfg.setStartRotation(new NumberFunction3(pitch,yaw,0));
        cfg.renderer.setBloomEffect(glow);
        if (glow) cfg.renderer.setBloomColor(0x997646C4);
        cfg.shape.setShape(new Travel(advance));
        if (anchor<0) { launch(level,emitter,center); return; }
        cfg.setSimulationSpace(ParticleConfig.Space.Local);
        var entity=level.getEntity(anchor);
        if (!(entity instanceof Projectile item)) { launch(level,emitter,center);return; }
        Vec3 offset=normal.scale(axial).add(0,item.getBbHeight()*.38,0);
        IEffect effect=new IEffect() {
            private boolean wasBound;
            @Override public Level getLevel(){ return level; }
            @Override public void updateFXObjectFrame(IFXObject object,float pt){
                var current=level.getEntity(anchor);
                if(current!=item){emitter.remove(true);return;}
                var bound=MagnetoHeldClient.pose(item,pt);
                if(bound!=null){
                    wasBound=true;
                    Vec3 at=MagnetoReturnRender.display(item,pt,MagnetoHeldClient.vanillaPosition(item,pt),bound.position());
                    Vec3 forward=Vec3.directionFromRotation(-bound.pitch(),-bound.yaw());
                    object.updatePos(v(at.add(forward.scale(axial)).add(0,item.getBbHeight()*.38,0)));
                }else if(wasBound||item.getDeltaMovement().lengthSqr()>=.055){
                    emitter.remove(true);
                }else if(item.position().distanceToSqr(center)<4){
                    object.updatePos(v(MagnetoHeldClient.vanillaPosition(item,pt).add(offset)));
                }
            }
        };
        emitter.emmit(effect,v(center),null,null);
    }

    private static void streak(ClientLevel level,Vec3 from,Vec3 to,float width,int duration,int hot,int shell) {
        Vec3 delta=to.subtract(from);
        if (delta.lengthSqr()<.06) return;
        BeamEmitter emitter=new BeamEmitter();
        emitter.setName("magneto_intercept_release_streak");
        var cfg=emitter.getConfig();
        cfg.setDuration(duration);cfg.setLooping(false);
        cfg.getEnd().set(v(delta));
        cfg.setEmitRate(new Constant(3.3f));
        cfg.setWidth(new Constant(width));
        cfg.setColor(gradient(hot,shell,shell&0xffffff));
        cfg.renderer.setLayer(RendererSetting.Layer.Translucent);
        cfg.renderer.setBloomEffect(false);
        cfg.lights.setEnable(true);
        cfg.lights.setBlockLight(new Constant(15));
        cfg.lights.setSkyLight(new Constant(15));
        material(cfg.material,STREAK,true);
        emitter.emmit(() -> level,v(from),null,null);
    }

    private static ParticleEmitter emitters(ResourceLocation texture,int count,float size,int min,int max,
                                            boolean oriented,int... colors) {
        ParticleEmitter emitter=new ParticleEmitter();
        ParticleConfig cfg=emitter.config;
        cfg.setDuration(2);cfg.setLooping(false);cfg.setMaxParticles(count);
        cfg.setSimulationSpace(ParticleConfig.Space.World);
        cfg.setParallelUpdate(false);cfg.setParallelRendering(false);
        cfg.setStartLifetime(min==max?new Constant(min):new RandomConstant(min,max,false));
        cfg.setStartSpeed(new Constant(0));
        cfg.setStartSize(new NumberFunction3(size,size,size));
        cfg.setStartColor(new Color(0xFFFFFFFF));
        cfg.physics.setEnable(false);cfg.trails.setEnable(false);
        cfg.emission.setEmissionRate(new Constant(0));
        var burst=new EmissionSetting.Burst();
        burst.time=0;burst.setCount(new Constant(count));burst.cycles=1;burst.probability=1;
        cfg.emission.setBursts(List.of(burst));
        cfg.renderer.setRenderMode(oriented?RendererSetting.Particle.Mode.Vertical:RendererSetting.Particle.Mode.Billboard);
        cfg.renderer.setShade(false);cfg.renderer.setLayer(RendererSetting.Layer.Translucent);
        cfg.renderer.setBloomEffect(false);
        cfg.lights.setEnable(true);cfg.lights.setBlockLight(new Constant(15));cfg.lights.setSkyLight(new Constant(15));
        cfg.colorOverLifetime.setEnable(true);cfg.colorOverLifetime.setColor(gradient(colors));
        material(cfg.material,texture,!oriented);
        return emitter;
    }

    private static void launch(ClientLevel level,ParticleEmitter emitter,Vec3 pos) {
        emitter.emmit(() -> level,v(pos),null,null);
    }

    private static void material(MaterialSetting material,ResourceLocation texture,boolean additive) {
        material.setMaterial(new TextureMaterial(texture));
        material.setCull(false);material.setDepthTest(true);material.setDepthMask(false);
        BlendMode blend=material.getBlendMode();
        blend.setEnableBlend(true);
        blend.setSrcColorFactor(GlStateManager.SourceFactor.SRC_ALPHA);
        blend.setDstColorFactor(additive?GlStateManager.DestFactor.ONE:GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        blend.setSrcAlphaFactor(GlStateManager.SourceFactor.ONE);
        blend.setDstAlphaFactor(GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        blend.setBlendFunc(BlendMode.BlendFuc.ADD);
    }

    private static Gradient gradient(int... colors) {
        Gradient g=new Gradient();
        GradientColor c=g.getGradientColor();
        c.getAP().clear();c.getRP().clear();c.getGP().clear();c.getBP().clear();
        for(int i=0;i<colors.length;i++){
            float t=i/(float)Math.max(1,colors.length-1);int a=colors[i];
            c.addAlpha(t,(a>>>24)/255f);
            c.addRGB(t,(a>>16&255)/255f,(a>>8&255)/255f,(a&255)/255f);
        }
        return g;
    }

    private static final class Travel extends Dot {
        private final Vec3 velocity;
        private Travel(Vec3 velocity){this.velocity=velocity;}
        @Override public void nextPosVel(TileParticle p,IParticleEmitter e,Vector3f pos,Vector3f rotation,Vector3f scale){
            p.setLocalPos(pos,true);
            p.setInternalVelocity(v(velocity));
        }
    }

    private static final class CaptureGlints extends Dot {
        private final Basis basis;
        private int next;
        private CaptureGlints(Basis basis){this.basis=basis;}
        @Override public void nextPosVel(TileParticle p,IParticleEmitter e,Vector3f pos,Vector3f rotation,Vector3f scale){
            int n=next++;
            var random=p.getRandomSource();
            double azimuth=n*2.399+(random.nextFloat()-.5)*.38;
            Vec3 radial=basis.right().scale(Math.cos(azimuth)).add(basis.up().scale(Math.sin(azimuth)));
            Vec3 shift=radial.scale(.17+random.nextFloat()*.11).add(basis.axis().scale(.042*(n%3-1)));
            Vec3 blow=radial.scale(.026+random.nextFloat()*.072).add(basis.axis().scale((random.nextFloat()-.5)*.082));
            p.setLocalPos(v(shift).add(pos),true);
            p.setInternalVelocity(v(blow));
        }
    }

    private record Basis(Vec3 axis,Vec3 right,Vec3 up) {
        private Basis(Vec3 direction) {this(direction.normalize(),side(direction),direction.normalize().cross(side(direction)));}
        private static Vec3 side(Vec3 d){Vec3 a=d.normalize();return a.cross(Math.abs(a.y)>.91?RIGHT:UP).normalize();}
    }

    private static boolean finite(Vec3 pos) {
        return pos!=null && Double.isFinite(pos.x) && Double.isFinite(pos.y) && Double.isFinite(pos.z);
    }
    private static Vector3f v(Vec3 pos){return new Vector3f((float)pos.x,(float)pos.y,(float)pos.z);}
}
