package dev.xgeneration.storm;

import dev.xgeneration.client.ShaderCompat;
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
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.*;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.ParticleStatus;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import org.joml.Matrix4f;
import dev.xgeneration.storm.StormFx.Kind;


@Mod.EventBusSubscriber(modid="xgeneration",value=Dist.CLIENT)
public final class StormPhoton {
    private static final ResourceLocation TEX_TAIL=ResourceLocation.tryParse("photon:textures/particle/kila_tail.png");
    private static final ResourceLocation SMOKE=ResourceLocation.tryParse("photon:textures/particle/smoke.png");
    private static final Vec3 UP=new Vec3(0,1,0);
    private static final Map<Integer,Rack> racks=new HashMap<>();
    private static final int MAX_ARCS=32, DRAW_ARCS=12, ARC_LEASE=10, IMPACT_TICKS=4;
    private static final long NO_FLASH=Long.MIN_VALUE;
    private static final RenderType ARC_LIGHT=ArcMaterial.type();
    private record Beam(int[] path,Vec3 end,Vec3 priorEnd,long pulse,long flash,boolean sparking) {
        Vec3 aim(double now) {
            return end==null ? null : priorEnd.lerp(end,Mth.clamp((now-pulse+.35)/2.15,0,1));
        }
    }
    private static final Map<Integer,Beam> beams=new HashMap<>();
    private static final Map<Integer,FanSample> fans=new HashMap<>();
    private static final Map<Integer,HotFan> hotFans=new HashMap<>();
    private static double fanRange(Entity caster) {
        return caster instanceof Player p && StormControls.visualLevelTwo(p)
                ? Storm.LIGHTNING_RANGE_TWO : Storm.LIGHTNING_RANGE;
    }
    private record FanMotion(double angle,double spread,double lift,double length) {}
    private record WallFace(Vec3 point,Vec3 normal,AABB patch) {}
    private record LineTrace(Vec3[] points,WallFace wall) {
        Vec3 tip() { return points[points.length-1]; }
        double reachSqr() { return points[0].distanceToSqr(tip()); }
    }
    private record Outlet(Vec3 bend,Vec3 end,int slot,LineTrace trace) {}
    private record FanSample(long tick,boolean low,Vec3 origin,Vec3 aim,Vec3 primary,
                             boolean entity,LineTrace primaryTrace,List<Outlet> outlets) {}
    private record HotFan(long tick,boolean low,boolean hit,boolean sparking,Vec3 origin,Vec3 aim,
                          List<LineTrace> trunks,List<LineTrace> branches) {}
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
            fans.clear();
            hotFans.clear();
            flight.clear();
            effects.clear();
        }
    }

    static void arc(StormFx.Arc msg) {
        reset(Minecraft.getInstance().level);
        if (world==null || msg.caster()<0 || !world.dimension().location().equals(msg.dimension())) return;
        Vec3 end=msg.path().length==0 && StormFx.finite(msg.end()) ? msg.end() : null;
        if (msg.path().length==0 && end==null) {
            beams.remove(msg.caster());
            fans.remove(msg.caster());
            hotFans.remove(msg.caster());
            StormLightningLoop.stop(msg.caster());
            return;
        }
        long now=world.getGameTime();
        Beam old=beams.get(msg.caster());
        if (old==null && beams.size()>=MAX_ARCS) return;
        Vec3 before=end;
        if (end!=null && old!=null && old.end!=null) {
            Vec3 displayed=old.aim(now);
            if (displayed.distanceToSqr(end)<9*9) before=displayed;
        }
        long flash=msg.strike() && msg.path().length>0 ? now
                : old!=null && Arrays.equals(old.path,msg.path()) ? old.flash : NO_FLASH;
        beams.put(msg.caster(),new Beam(msg.path(),end,before,now,flash,msg.sparking()));
        if (msg.sparking() && msg.strike()) StormImpactFeedback.sparkingHandImpact(msg.caster());
        StormLightningLoop.refresh(world,msg.caster());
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
        beams.entrySet().removeIf(e->now-e.getValue().pulse>ARC_LEASE || world.getEntity(e.getKey())==null);
        fans.keySet().removeIf(id->!beams.containsKey(id));
        hotFans.keySet().removeIf(id->!beams.containsKey(id));
        racks.entrySet().removeIf(e->now-e.getValue().pulse>11 || world.getEntity(e.getKey())==null);
        effects.removeIf(f->now-f.birth>=f.life);
        for (Fx f:effects) {
            if(f.msg.kind()==Kind.WIND && (now-f.birth)%2==0)
                burst(world,f.msg.a().add(f.msg.b().scale(now-f.birth)),.32f,3,0x8054ffe2,true);
        }
    }

    @SubscribeEvent public static void render(RenderLevelStageEvent event) {
        if (event.getStage()!=RenderLevelStageEvent.Stage.AFTER_PARTICLES || ShaderCompat.shadowPass() || world==null) return;
        var players=world.players();
        if (racks.isEmpty() && effects.isEmpty() && beams.isEmpty() && flight.isEmpty()
                && players.stream().noneMatch(StormControls::infused)) return;
        Vec3 camera=event.getCamera().getPosition();
        var buffers=Minecraft.getInstance().renderBuffers().bufferSource();
        var type=ShaderCompat.lightning();
        var draw=new Draw(ShaderCompat.lightBuffer(buffers, type),event.getPoseStack().last().pose(),camera);
        float pt=event.getPartialTick();
        long now=world.getGameTime();
        // One flight aura per player; infusion replaces the palette rather than stacking another aura.
        for (var actor:players) {
            if (!actor.isAlive() || actor.isInvisible() || StormControls.rechargeAction(actor)
                    || actor.distanceToSqr(camera)>64*64) continue;
            boolean infused=StormControls.infused(actor);
            if (!infused && (!flying(actor.getId()) || StormControls.visualLevelTwo(actor))) continue;
            boolean first=actor==event.getCamera().getEntity() && !event.getCamera().isDetached();
            draw.aura(actor.getPosition(pt),actor.getId(),now,pt,first,infused);
        }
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
        if (!beams.isEmpty()) renderArcs(event,camera,now,pt);
    }

    private static void renderArcs(RenderLevelStageEvent event,Vec3 camera,long now,float pt) {
        var mc=Minecraft.getInstance();
        var buffers=mc.renderBuffers().bufferSource();
        var arcType = ShaderCompat.lightType(ARC_LIGHT);
        var draw=new Draw(ShaderCompat.lightBuffer(buffers, arcType),event.getPoseStack().last().pose(),camera);
        var entries=new ArrayList<>(beams.entrySet());
        entries.sort(Comparator.comparingDouble(entry->{
            Entity caster=world.getEntity(entry.getKey());
            return caster==null ? Double.POSITIVE_INFINITY : caster.distanceToSqr(camera);
        }));
        boolean reduced=mc.options.particles().get()!=ParticleStatus.ALL;
        int rendered=0;
        double time=now+pt;
        for (var entry:entries) {
            int id=entry.getKey();
            // The local hand stops on the input frame; remote viewers still follow server cues.
            if (mc.player!=null && id==mc.player.getId() && !StormControls.localLightningVisualAllowed()) continue;
            Beam beam=entry.getValue();
            Entity caster=world.getEntity(id);
            if (caster==null || !caster.isAlive() || caster.isInvisible() || caster.distanceToSqr(camera)>56*56) continue;
            if (rendered++>=DRAW_ARCS) break;
            boolean first=caster==event.getCamera().getEntity() && !event.getCamera().isDetached();
            Vec3 eye=caster.getEyePosition(pt);
            Vec3 origin=lightningHandOrigin(caster,first,event,eye,pt);
            if (origin==null) continue;
            boolean low=reduced || rendered>4 || caster.distanceToSqr(camera)>24*24;
            // Accepted packet art cannot outlive the caster's finite synchronized Sparking state.
            boolean sparking=beam.sparking && caster instanceof Player active && StormControls.sparkFxTicks(active)>0;
            boolean hot=sparking || caster instanceof Player p && StormControls.visualLevelTwo(p);
            if (beam.path.length==0) {
                Vec3 tip=beam.aim(time);
                if (tip==null || eye.distanceToSqr(tip)>48*48) continue;
                if (hot) draw.hotFan(sampleHot(caster,eye,origin,tip,now,low,false,sparking),id*977L+37,time,.96,first);
                else {
                    FanSample fan=sampleFan(caster,eye,origin,tip,now,low,false);
                    draw.fan(fan,id*977L+37,time,.91,low,first,false);
                }
                continue;
            }
            double flash=beam.flash==NO_FLASH ? IMPACT_TICKS : time-beam.flash;
            Vec3 from=origin;
            int hop=0;
            for (int targetId:beam.path) {
                Entity target=world.getEntity(targetId);
                if (target==null || !target.isAlive()) break;
                boolean primary=hop==0;
                Vec3 middle=target.getPosition(pt).add(0,target.getBbHeight()*.55,0);
                if (from.distanceToSqr(middle)>48*48) break;
                Vec3 toward=middle.subtract(from).normalize();
                Vec3 surface=middle.subtract(toward.scale(Math.min(.49,target.getBbWidth()*.34)));
                long seed=id*977L+targetId*7919L+hop*353L;
                Vec3 flashPoint=surface;
                if (primary) {
                    flashPoint=capFanTip(caster,eye,surface);
                    if (hot) {
                        HotFan plume=sampleHot(caster,eye,from,flashPoint,now,low,true,sparking);
                        draw.hotFan(plume,seed,time,1,first);
                        if (!plume.trunks.isEmpty()) flashPoint=plume.trunks.get(0).tip();
                    } else {
                        FanSample fan=sampleFan(caster,eye,from,flashPoint,now,low,true);
                        draw.fan(fan,seed,time,1,low,first,true);
                    }
                } else draw.bolt(from,surface,seed,time,.57,true,false);
                if (flash>=0 && flash<IMPACT_TICKS) {
                    long strikeSeed=seed+beam.flash*65537L;
                    if (hot && primary) draw.hotHit(flashPoint,toward,strikeSeed,flash/IMPACT_TICKS,low);
                    else draw.hitFlash(flashPoint,toward,strikeSeed,flash/IMPACT_TICKS,primary?1:.57,low || !primary);
                }
                from=middle;
                hop++;
            }
        }
        buffers.endBatch(arcType);
    }

    private static Vec3 lightningHandOrigin(Entity caster,boolean first,RenderLevelStageEvent event,Vec3 eye,float pt) {
        Vec3 palm=StormLightningHandPose.anchor(caster,first,event);
        // Never emit from a guessed eye offset while waiting for an actual rendered palm.
        return StormFx.finite(palm) && palm.distanceToSqr(eye)<3*3 ? palm : null;
    }

    private static int fanOutlets(boolean low) { return low ? 4 : 6; }

    private static double fanLength(double axisLength,double fraction) {
        return axisLength*Mth.clamp(fraction,.35,.91);
    }

    private static FanMotion fanKnot(long seed,long step) {
        double theta=Math.PI*Draw.noise(seed,step,11);
        double spread=.13+.30*Math.sqrt(.5+.5*Draw.noise(seed,step,29));
        double lift=.105*Draw.noise(seed,step,47);
        double length=.63+.28*Draw.noise(seed,step,71);
        return new FanMotion(theta,spread,lift,length);
    }

    private static FanMotion fanMotion(int caster,int slot,double time) {
        long seed=caster*0x62AD3BF5L+(slot+1)*0x7159329BL;
        double period=4.0+3.2*(.5+.5*Draw.noise(seed,0,97));
        // Every outlet gets an independent clock and independently sampled knots, never a fixed sector.
        double clock=time/period+2.5*(.5+.5*Draw.noise(seed,0,133))+slot*.64;
        long step=(long)Math.floor(clock);
        double u=clock-step;
        double blend=u*u*(3-2*u);
        FanMotion a=fanKnot(seed,step), b=fanKnot(seed,step+1);
        double angleDelta=b.angle-a.angle;
        double shortTurn=Math.atan2(Math.sin(angleDelta),Math.cos(angleDelta));
        return new FanMotion(a.angle+shortTurn*blend,
                Mth.lerp(blend,a.spread,b.spread),Mth.lerp(blend,a.lift,b.lift),Mth.lerp(blend,a.length,b.length));
    }

    private static Vec3 fanDirection(Vec3 axis,Vec3 side,Vec3 up,FanMotion motion) {
        double lateral=Math.cos(motion.angle)*motion.spread;
        double vertical=Math.sin(motion.angle)*motion.spread*.71+motion.lift;
        return axis.add(side.scale(lateral)).add(up.scale(vertical)).normalize();
    }

    private static Vec3 capFanTip(Entity caster,Vec3 eye,Vec3 tip) {
        double range=fanRange(caster);
        return eye.distanceToSqr(tip)<=range*range
                ? tip : eye.add(tip.subtract(eye).normalize().scale(range));
    }

    private static FanSample sampleFan(Entity caster,Vec3 eye,Vec3 origin,Vec3 aim,long tick,boolean low,boolean entity) {
        FanSample cached=fans.get(caster.getId());
        if (cached!=null && cached.tick==tick && cached.low==low && cached.entity==entity
                && cached.origin.distanceToSqr(origin)<.24*.24 && cached.aim.distanceToSqr(aim)<.65*.65
                && withinEyeRange(caster,cached,eye)) return attachCurrentHand(caster,eye,origin,cached);
        Vec3 hand=safeHand(caster,eye,origin);
        Vec3 clamped=capFanTip(caster,eye,aim);
        long seed=caster.getId()*977L;
        LineTrace primary=traceBolt(caster,eye,hand,hand.lerp(clamped,.42),clamped,seed,tick,low,-1,!entity);
        double reach=Math.min(fanRange(caster),eye.distanceTo(aim));
        var outlets=new ArrayList<Outlet>(fanOutlets(low));
        if (reach>=.22 && hand.distanceToSqr(clamped)>=.01) {
            Vec3 axis=clamped.subtract(hand).normalize();
            Vec3 side=axis.cross(UP).normalize();
            if (side.lengthSqr()<.01) side=new Vec3(1,0,0);
            Vec3 up=side.cross(axis);
            for (int i=0;i<fanOutlets(low);i++) {
                FanMotion motion=fanMotion(caster.getId(),i,tick);
                double length=fanLength(reach,motion.length);
                Vec3 end=capFanTip(caster,eye,hand.add(fanDirection(axis,side,up,motion).scale(length)));
                Vec3 axial=axis.scale(end.subtract(hand).dot(axis));
                Vec3 lateral=end.subtract(hand).subtract(axial);
                Vec3 bend=hand.add(axial.scale(.36)).add(lateral.scale(.14));
                // Two arcs leave the hand. The others fork off the already clipped central channel.
                Vec3 root=hand;
                if(i>=2 && primary.points.length>=3){
                    int joint=Mth.clamp((int)((primary.points.length-1)*(.22+.13*(i-2))),1,primary.points.length-2);
                    root=primary.points[joint];
                    bend=root.lerp(end,.46).add(lateral.scale(.13));
                }
                LineTrace trace=traceBolt(caster,eye,root,bend,end,seed+7877L*(i+1),tick,low,i,false);
                if (trace.reachSqr()>.10*.10 || trace.wall!=null) outlets.add(new Outlet(bend,trace.tip(),i,trace));
            }
        }
        FanSample result=new FanSample(tick,low,origin,aim,primary.tip(),entity,primary,List.copyOf(outlets));
        fans.put(caster.getId(),result);
        return result;
    }

    private static Vec3 safeHand(Entity caster,Vec3 eye,Vec3 origin) {
        // A rendered forearm can protrude beyond a close collider; do not start rays inside that wall.
        BlockHitResult hit=clipBlock(caster,eye,origin,false);
        return hit==null ? origin : beforeHit(eye,hit.getLocation(),.055);
    }

    private static boolean withinEyeRange(Entity caster,FanSample sample,Vec3 eye) {
        double range=fanRange(caster);
        for (Vec3 p:sample.primaryTrace.points)
            if (eye.distanceToSqr(p)>range*range+.00001) return false;
        for (Outlet outlet:sample.outlets) for (Vec3 p:outlet.trace.points)
            if (eye.distanceToSqr(p)>range*range+.00001) return false;
        return true;
    }

    private static FanSample attachCurrentHand(Entity caster,Vec3 eye,Vec3 origin,FanSample cached) {
        if (cached.origin.distanceToSqr(origin)<.0000002) return cached;
        Vec3 hand=safeHand(caster,eye,origin);
        if (cached.primaryTrace.points[0].distanceToSqr(hand)<.0000002) return cached;
        // Only recast the first segment on sub-tick hand motion; the rest is the cached world-clipped path.
        LineTrace primary=rebaseTrace(caster,eye,hand,cached.primaryTrace);
        var outlets=new ArrayList<Outlet>(cached.outlets.size());
        for (Outlet outlet:cached.outlets) {
            LineTrace line=outlet.trace.points[0].equals(cached.primaryTrace.points[0])
                    ? rebaseTrace(caster,eye,hand,outlet.trace) : outlet.trace;
            if (line.reachSqr()>.10*.10 || line.wall!=null)
                outlets.add(new Outlet(outlet.bend,line.tip(),outlet.slot,line));
        }
        return new FanSample(cached.tick,cached.low,origin,cached.aim,primary.tip(),cached.entity,primary,List.copyOf(outlets));
    }

    private static LineTrace rebaseTrace(Entity caster,Vec3 eye,Vec3 hand,LineTrace old) {
        if (old.points.length<2) return new LineTrace(new Vec3[]{hand},old.wall);
        BlockHitResult hit=clipBlock(caster,hand,old.points[1],false);
        if (hit!=null) {
            Vec3 tip=capFanTip(caster,eye,beforeHit(hand,hit.getLocation(),.038));
            WallFace face=eye.distanceToSqr(hit.getLocation())<=(fanRange(caster)+.008)*(fanRange(caster)+.008)
                    ? surfaceFace(caster,hit) : null;
            return new LineTrace(tip.distanceToSqr(hand)>.00004?new Vec3[]{hand,tip}:new Vec3[]{hand},face);
        }
        Vec3[] points=old.points.clone();
        points[0]=hand;
        return new LineTrace(points,old.wall);
    }

    private static BlockHitResult clipBlock(Entity caster,Vec3 start,Vec3 end,boolean probeEnd) {
        Vec3 delta=end.subtract(start);
        if (delta.lengthSqr()<.00001) return null;
        // A server air cue may sit exactly on a block face; probe a tiny interval to recover its normal.
        Vec3 far=probeEnd ? end.add(delta.normalize().scale(.035)) : end;
        BlockHitResult hit=world.clip(new ClipContext(start,far,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,caster));
        return hit.getType()==HitResult.Type.BLOCK ? hit : null;
    }

    private static Vec3 beforeHit(Vec3 start,Vec3 impact,double margin) {
        Vec3 delta=impact.subtract(start);
        double length=delta.length();
        return length<=margin ? start : start.add(delta.scale((length-margin)/length));
    }

    private static LineTrace traceBolt(Entity caster,Vec3 eye,Vec3 from,Vec3 bend,Vec3 to,long seed,long tick,
                                       boolean low,int slot,boolean probeTerminal) {
        double firstLeg=from.distanceTo(bend), length=firstLeg+bend.distanceTo(to);
        var points=new ArrayList<Vec3>();
        points.add(from);
        if (length<.08) return new LineTrace(points.toArray(Vec3[]::new),null);
        int limit=low ? (slot<0?9:6) : (slot<0?19:12);
        int steps=Mth.clamp((int)Math.ceil(length*(low?1.5:2.6)),5,limit);
        double split=Mth.clamp(firstLeg/length,.04,.96);
        Vec3 axis=to.subtract(from).normalize(), side=axis.cross(UP).normalize();
        if (side.lengthSqr()<.01) side=new Vec3(1,0,0);
        Vec3 up=side.cross(axis);
        double period=2.05+.95*(.5+.5*Draw.noise(seed,0,37));
        double clock=tick/period+1.6*(.5+.5*Draw.noise(seed,0,17));
        long phase=(long)Math.floor(clock);
        double blend=clock-phase;
        double rough=Mth.clamp(length*.081,.052,slot<0?.24:.15);
        Vec3 previous=from;
        for (int i=1;i<=steps;i++) {
            double u=(double)i/steps;
            Vec3 spine=u<split?from.lerp(bend,u/split):bend.lerp(to,(u-split)/(1-split));
            double curl=Draw.laneEnvelope(u)*rough*Mth.clamp((1-u)/.23,0,1);
            double sx=Mth.lerp(blend,Draw.noise(seed,phase,i),Draw.noise(seed,phase+1,i));
            double sy=Mth.lerp(blend,Draw.noise(seed+251,phase,i),Draw.noise(seed+251,phase+1,i));
            Vec3 next=i==steps?to:capFanTip(caster,eye,spine.add(side.scale(curl*sx)).add(up.scale(curl*sy)));
            BlockHitResult hit=clipBlock(caster,previous,next,probeTerminal && i==steps);
            if (hit!=null) {
                Vec3 end=capFanTip(caster,eye,beforeHit(previous,hit.getLocation(),.038));
                if (end.distanceToSqr(previous)>.00004) points.add(end);
                WallFace wall=eye.distanceToSqr(hit.getLocation())<=(fanRange(caster)+.008)*(fanRange(caster)+.008)
                        ? surfaceFace(caster,hit) : null;
                return new LineTrace(points.toArray(Vec3[]::new),wall);
            }
            points.add(next);
            previous=next;
        }
        return new LineTrace(points.toArray(Vec3[]::new),null);
    }

    private static HotFan sampleHot(Entity caster,Vec3 eye,Vec3 origin,Vec3 aim,long tick,boolean low,
                                    boolean entity,boolean sparking) {
        HotFan cached=hotFans.get(caster.getId());
        Vec3 hand=safeHand(caster,eye,origin);
        if (cached!=null && cached.tick==tick && cached.low==low && cached.hit==entity && cached.sparking==sparking
                && cached.origin.distanceToSqr(origin)<.24*.24 && cached.aim.distanceToSqr(aim)<.65*.65
                && hotInRange(caster,eye,cached)) {
            if (cached.trunks.isEmpty() || cached.trunks.get(0).points[0].distanceToSqr(hand)<.0000002) return cached;
            var trunks=new ArrayList<LineTrace>(cached.trunks.size());
            for (LineTrace trunk:cached.trunks) trunks.add(rebaseHot(caster,eye,hand,trunk));
            return new HotFan(tick,low,entity,sparking,origin,aim,List.copyOf(trunks),cached.branches);
        }

        Vec3 end=capFanTip(caster,eye,aim),axis=end.subtract(hand).normalize();
        double length=hand.distanceTo(end);
        Vec3 side=axis.cross(UP).normalize();
        if (side.lengthSqr()<.01) side=new Vec3(1,0,0);
        Vec3 up=side.cross(axis);
        int lanes=sparking?(low?4:6):(low?3:4), count=low?8:16;
        var trunks=new ArrayList<LineTrace>(lanes);
        var branches=new ArrayList<LineTrace>(sparking?(low?8:27):(low?5:15));
        long seed=179389L*caster.getId()+97121;
        if (length>=.073) {
            for (int lane=0;lane<lanes;lane++) {
                long flavor=seed+73819L*lane;
                double theta=lane*Math.PI*2/lanes+tick*.92+Draw.noise(flavor,tick,11)*.38;
                double spread=Math.min(sparking?.76:.60,length*.20)*(lane==0?.14:1.0);
                double reach=lane==0?1 : .82+.18*(.50+.50*Draw.noise(flavor,tick,12));
                var design=new Vec3[count+1];
                design[0]=hand;
                for (int i=1;i<=count;i++) {
                    double u=i/(double)count;
                    double envelope=Draw.laneEnvelope(u);
                    double yaw=theta+.71*Math.sin(u*3.3+tick*.39+lane);
                    double wider=spread*(.11+.89*envelope)*Mth.clamp(u*8,0,1);
                    double rough=(.11+.11*envelope)*envelope;
                    double x=Math.cos(yaw)*wider+rough*Draw.noise(flavor,tick,i+13);
                    double y=Math.sin(yaw)*wider+rough*Draw.noise(flavor+379,tick,i+53);
                    Vec3 node=hand.lerp(end,u*reach).add(side.scale(x)).add(up.scale(y));
                    design[i]=i==count && lane==0 ? end : capFanTip(caster,eye,node);
                }
                trunks.add(hotClipPath(caster,eye,design,lane==0 && !entity));
            }

            int forks=sparking?(low?8:18):(low?5:12);
            for (int i=0;i<forks;i++) {
                LineTrace parent=trunks.get(i%trunks.size());
                if (parent.points.length<3) continue;
                long flavor=seed+58979L*(i+1);
                double along=.16+.71*(i+.44+.29*Draw.noise(flavor,tick,21))/forks;
                // Branches burst from a real clipped trunk, not from an unclipped full-length aim ray.
                int point=Mth.clamp((int)(along*(parent.points.length-1)),1,parent.points.length-2);
                Vec3 root=parent.points[point];
                double angle=i*2.399963+tick*.81+Draw.noise(flavor,tick,37)*1.32;
                Vec3 outward=side.scale(Math.cos(angle)).add(up.scale(Math.sin(angle)));
                Vec3 sideways=axis.cross(outward);
                double escape=Math.min(length*.31,.82+1.02*(.50+.50*Draw.noise(flavor,tick,41)));
                double push=.31+.90*(.50+.50*Draw.noise(flavor,tick,99));
                Vec3 bend=root.add(outward.scale(escape*.40)).add(axis.scale(push*.36))
                        .add(sideways.scale(.17*Draw.noise(flavor,tick,63)));
                Vec3 knuckle=root.add(outward.scale(escape*.76)).add(axis.scale(push*.69))
                        .add(sideways.scale(.19*Draw.noise(flavor,tick,71)));
                Vec3 tip=root.add(outward.scale(escape)).add(axis.scale(push))
                        .add(sideways.scale(.28*Draw.noise(flavor,tick,83)));
                LineTrace fork=hotClipPath(caster,eye,new Vec3[]{root,bend,knuckle,tip},false);
                if (fork.points.length>1) branches.add(fork);
                if (!low && i%(sparking?2:3)==1 && fork.points.length>=3) {
                    Vec3 knot=fork.points[2];
                    Vec3 knee=knot.add(sideways.scale(escape*.37)).add(axis.scale(.16));
                    Vec3 twig=knee.add(outward.scale(escape*.23)).add(sideways.scale(.20));
                    LineTrace split=hotClipPath(caster,eye,new Vec3[]{knot,knee,twig},false);
                    if (split.points.length>1) branches.add(split);
                }
            }
        }
        HotFan result=new HotFan(tick,low,entity,sparking,origin,aim,List.copyOf(trunks),List.copyOf(branches));
        hotFans.put(caster.getId(),result);
        return result;
    }

    private static boolean hotInRange(Entity caster,Vec3 eye,HotFan sample) {
        double range=fanRange(caster),max=range*range+.00001;
        for (LineTrace l:sample.trunks) for (Vec3 p:l.points) if (p.distanceToSqr(eye)>max) return false;
        for (LineTrace l:sample.branches) for (Vec3 p:l.points) if (p.distanceToSqr(eye)>max) return false;
        return true;
    }

    private static LineTrace rebaseHot(Entity caster,Vec3 eye,Vec3 hand,LineTrace old) {
        if (old.points.length<2) return new LineTrace(new Vec3[]{hand},old.wall);
        LineTrace start=hotClipPath(caster,eye,new Vec3[]{hand,old.points[1]},false);
        if (start.wall!=null || start.points.length<2 || start.tip().distanceToSqr(old.points[1])>.0000002) return start;
        Vec3[] points=old.points.clone();
        points[0]=hand;
        return new LineTrace(points,old.wall);
    }

    private static LineTrace hotClipPath(Entity caster,Vec3 eye,Vec3[] outline,boolean probeEnd) {
        var path=new ArrayList<Vec3>(outline.length);
        Vec3 start=outline[0];
        path.add(start);
        for (int i=1;i<outline.length;i++) {
            Vec3 next=capFanTip(caster,eye,outline[i]);
            Vec3 delta=next.subtract(start);
            if (delta.lengthSqr()<.000008) continue;
            if (!world.hasChunkAt(BlockPos.containing(start)) || !world.hasChunkAt(BlockPos.containing(next))) break;
            Vec3 probe=probeEnd && i==outline.length-1 ? next.add(delta.normalize().scale(.035)) : next;
            BlockHitResult hit=world.clip(new ClipContext(start,probe,ClipContext.Block.COLLIDER,ClipContext.Fluid.ANY,caster));
            if (hit.getType()==HitResult.Type.BLOCK) {
                Vec3 end=capFanTip(caster,eye,beforeHit(start,hit.getLocation(),.034));
                if (end.distanceToSqr(start)>.00004) path.add(end);
                double range=fanRange(caster)+.012;
                WallFace contact=eye.distanceToSqr(hit.getLocation())<=range*range ? hotFace(caster,hit) : null;
                return new LineTrace(path.toArray(Vec3[]::new),contact);
            }
            path.add(next);
            start=next;
        }
        return new LineTrace(path.toArray(Vec3[]::new),null);
    }

    private static WallFace hotFace(Entity caster,BlockHitResult hit) {
        WallFace solid=surfaceFace(caster,hit);
        if (solid!=null || hit.isInside()) return solid;
        BlockPos block=hit.getBlockPos();
        var fluid=world.getFluidState(block);
        if (!fluid.is(FluidTags.WATER)) return null;
        double height=fluid.getHeight(world,block);
        Vec3 p=hit.getLocation();
        Vec3 n=Vec3.atLowerCornerOf(hit.getDirection().getNormal());
        AABB fluidBox=new AABB(block.getX(),block.getY(),block.getZ(),block.getX()+1,block.getY()+height,block.getZ()+1);
        return fluidBox.inflate(.030).contains(p) ? new WallFace(p,n,fluidBox) : null;
    }

    private static WallFace surfaceFace(Entity caster,BlockHitResult hit) {
        if (hit.isInside()) return null;
        var block=hit.getBlockPos();
        Vec3 p=hit.getLocation();
        Direction face=hit.getDirection();
        Vec3 n=Vec3.atLowerCornerOf(face.getNormal());
        var shape=world.getBlockState(block).getCollisionShape(world,block,CollisionContext.of(caster));
        for (AABB local:shape.toAabbs()) {
            AABB box=local.move(block.getX(),block.getY(),block.getZ());
            double plane=switch(face) {
                case EAST -> box.maxX;
                case WEST -> box.minX;
                case UP -> box.maxY;
                case DOWN -> box.minY;
                case SOUTH -> box.maxZ;
                case NORTH -> box.minZ;
            };
            double coord=face.getAxis().choose(p.x,p.y,p.z);
            if (Math.abs(plane-coord)<.016 && box.inflate(.018).contains(p))
                return new WallFace(p,n,box);
        }
        return null;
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

        private void arcStripe(Vec3 a,Vec3 b,double width,int color,int opacity) {
            if (opacity<=0) return;
            Vec3 delta=b.subtract(a);
            if (delta.lengthSqr()<1e-7) return;
            Vec3 edge=delta.cross(a.add(b).scale(.5).subtract(camera)).normalize();
            if (edge.lengthSqr()<.01) edge=delta.cross(UP).normalize();
            if (edge.lengthSqr()<.01) edge=new Vec3(1,0,0);
            Vec3 side=edge.scale(width);
            point(a.add(side),color,0);
            point(a,color,opacity);
            point(b,color,opacity);
            point(b.add(side),color,0);
            point(a,color,opacity);
            point(a.subtract(side),color,0);
            point(b.subtract(side),color,0);
            point(b,color,opacity);
        }

        // A traveling bright core and a softer return stroke. Never flash the sky for a held attack.
        private double current(double time,double along){
            if(Minecraft.getInstance().options.hideLightningFlash().get())return .82;
            double phase=time%10;
            double out=Math.max(0,1-Math.abs(phase-3*along)/1.45);
            double back=Math.max(0,1-Math.abs(phase-4.5-2.5*(1-along))/1.2);
            return .62+.38*Math.max(out,.84*back);
        }

        void fan(FanSample fan,long seed,double time,double strength,boolean low,boolean first,boolean hit) {
            // One strand uses the aimed path. Each cosmetic outlet clips independently to a real surface.
            shortStrand(fan.primaryTrace,strength,first,-1,hit,time);
            for (Outlet outlet:fan.outlets) {
                double width=(outlet.slot&1)==0?.72:.83;
                shortStrand(outlet.trace,width*strength,first,outlet.slot,false,time);
            }
            var shown=new ArrayList<WallFace>(3);
            if (fan.primaryTrace.wall!=null) {
                WallFace wall=fan.primaryTrace.wall;
                wallCrawl(wall,seed,time,strength,low);
                shown.add(wall);
            }
            var sideHits=new ArrayList<>(fan.outlets);
            sideHits.removeIf(outlet->outlet.trace.wall==null);
            sideHits.sort(Comparator.comparingDouble((Outlet outlet)->outlet.trace.reachSqr()).reversed());
            int count=0;
            for (Outlet outlet:sideHits) {
                if (count>=(low?1:2)) break;
                WallFace wall=outlet.trace.wall;
                if (shown.stream().anyMatch(other->other.normal.dot(wall.normal)>.9
                        && other.point.distanceToSqr(wall.point)<.30*.30)) continue;
                wallCrawl(wall,seed+3203L*(1+outlet.slot),time,strength*.63,true);
                shown.add(wall);
                count++;
            }
        }

        void hotFan(HotFan fan,long seed,double time,double strength,boolean first) {
            double heartbeat=.92+.08*Math.sin(time*2.45+seed*.054);
            double widthGain=(fan.sparking?1.24:1.0)*(first?.69:1);
            for (int i=fan.branches.size()-1;i>=0;i--) {
                double charge=strength*heartbeat*(.51+.40*(.5+.5*Math.sin(i*3.17+time*3.1)));
                intenseStrand(fan.branches.get(i),charge,first,i,(i%3==0?.105:.138)*widthGain,true,false,
                        fan.sparking && i%3==1,time);
            }
            for (int i=fan.trunks.size()-1;i>=0;i--) {
                LineTrace trunk=fan.trunks.get(i);
                intenseStrand(trunk,strength*heartbeat*(i==0?1:.84),first,i,(i==0?.285:.214)*widthGain,false,
                        fan.hit || trunk.wall!=null,fan.sparking && i==fan.trunks.size()-1,time);
            }
            // Electrical contact stays on actual collision rectangles or the sampled fluid face.
            var marks=new ArrayList<WallFace>(3);
            int count=0;
            for (LineTrace trunk:fan.trunks) {
                WallFace f=trunk.wall;
                if (f==null || marks.stream().anyMatch(prev->prev.normal.dot(f.normal)>.95
                        && prev.point.distanceToSqr(f.point)<.29*.29)) continue;
                hotCrawl(f,seed+1237L*count,time,strength*(count==0?1:.62),fan.low || count>0);
                marks.add(f);
                if (++count>=(fan.low?2:3)) break;
            }
        }

        private void intenseStrand(LineTrace path,double strength,boolean first,int slot,double width,
                                   boolean fork,boolean fixedTip,boolean gold,double time) {
            Vec3[] points=path.points;
            if (points.length<2) return;
            Vec3 side=points[points.length-1].subtract(points[0]).cross(UP).normalize();
            if (side.lengthSqr()<.01) side=new Vec3(1,0,0);
            Vec3[] joins=arcJoins(points,side);
            int total=points.length-1;
            int halo=gold?0xc27619:(slot&1)==0?0x7252ec:0x4262d7;
            int middle=gold?0xeab533:0x5c95f9;
            int flare=gold?0xffd865:(slot&1)==0?0x7dc9ff:0x9cb5ff;
            int core=gold?0xfff1a2:0xf2fbff;
            for (int i=1;i<=total;i++) {
                double a=(i-1d)/total,b=i/(double)total;
                double t0=hotFade(a,fork,fixedTip)*strength*handAttenuation(points[i-1],first);
                double t1=hotFade(b,fork,fixedTip)*strength*handAttenuation(points[i],first);
                Vec3 x=points[i-1],y=points[i],j0=joins[i-1],j1=joins[i];
                double wave=(.80+.20*Math.sin(Math.PI*(i-.36)/total))*(.58+.58*current(time,a));
                surfaceStripe(x,y,j0,j1,width*1.31*wave,halo,(int)(144*t0),(int)(144*t1),path.wall);
                surfaceStripe(x,y,j0,j1,width*.83*wave,middle,(int)(197*t0),(int)(197*t1),path.wall);
                surfaceStripe(x,y,j0,j1,width*.50*wave,flare,(int)(236*t0),(int)(236*t1),path.wall);
                surfaceStripe(x,y,j0,j1,width*.224*wave,core,(int)(255*t0),(int)(255*t1),path.wall);
            }
        }

        private static double hotFade(double u,boolean branch,boolean contact) {
            return branch ? .48+.52*Math.pow(1-u,.48) : contact ? 1 : .64+.36*Math.pow(1-u,.47);
        }

        private void hotCrawl(WallFace face,long seed,double time,double strength,boolean reduced) {
            Vec3 n=face.normal, view=camera.subtract(face.point);
            if (view.dot(n)<.017 || view.lengthSqr()<.16) return;
            Vec3 across=UP.cross(n).normalize();
            if (across.lengthSqr()<.01) across=new Vec3(1,0,0);
            Vec3 along=n.cross(across),root=onSurface(face,Vec3.ZERO);
            int rays=reduced?6:11;
            long slot=(long)Math.floor(time/1.25);
            for (int i=0;i<rays;i++) {
                double angle=i*2.399963+Math.PI*.70*noise(seed,slot,i+30);
                double span=(reduced?.34:.54)*(.70+.30*noise(seed,slot,i+53));
                Vec3 axis=across.scale(Math.cos(angle)).add(along.scale(Math.sin(angle)));
                Vec3 bend=n.cross(axis);
                Vec3 knee=onSurface(face,axis.scale(span*.41).add(bend.scale(.13*noise(seed,slot,i+34))));
                Vec3 tip=onSurface(face,axis.scale(span).add(bend.scale(.10*noise(seed,slot,i+85))));
                arcStripe(root,knee,.070,0x6952ea,(int)(130*strength));
                arcStripe(root,knee,.039,0x70c8ff,(int)(212*strength));
                arcStripe(root,knee,.018,0xf0fbff,(int)(243*strength));
                arcStripe(knee,tip,.033,0x84b7ff,(int)(180*strength));
                if (!reduced && (i&1)==0) {
                    Vec3 fork=onSurface(face,axis.scale(span*.83).add(bend.scale(span*.39)));
                    arcStripe(knee,fork,.016,0xe7f7ff,(int)(169*strength));
                }
            }
        }

        private void hotHit(Vec3 p,Vec3 toward,long seed,double age,boolean low) {
            if (p.distanceToSqr(camera)<.75) return;
            Vec3 view=p.subtract(camera).normalize(), x=view.cross(UP).normalize();
            if (x.lengthSqr()<.01) x=new Vec3(1,0,0);
            Vec3 y=x.cross(view);
            double pop=(1-age)*(1-age), rise=.21+.55*age;
            for (int i=0;i<(low?7:13);i++) {
                double angle=i*2.399963+Math.PI*.32*noise(seed,0,i);
                Vec3 ray=x.scale(Math.cos(angle)).add(y.scale(Math.sin(angle)));
                Vec3 bend=p.add(ray.scale(rise*.44)).subtract(toward.scale(.12));
                Vec3 tip=p.add(ray.scale(rise*(.73+.26*noise(seed,1,i))))
                        .add(ray.cross(view).scale(.088)).subtract(toward.scale(.24));
                arcStripe(p,bend,.075,0x8c6bff,(int)(145*pop));
                arcStripe(p,bend,.035,0xf2fcff,(int)(252*pop));
                arcStripe(bend,tip,.025,0x9ad1ff,(int)(184*pop));
            }
        }

        private void shortStrand(LineTrace trace,double strength,boolean first,int slot,boolean hit,double time) {
            Vec3[] path=trace.points;
            if (path.length<2) return;
            Vec3 fallback=path[path.length-1].subtract(path[0]).cross(UP).normalize();
            if (fallback.lengthSqr()<.01) fallback=new Vec3(1,0,0);
            Vec3[] joins=arcJoins(path,fallback);
            int warm=slot<0?0x9bceff:(slot&1)==0?0x789aff:0xabaaff;
            int white=slot<0?0xffffff:0xe0f5ff;
            int steps=path.length-1;
            boolean contacted=trace.wall!=null;
            for (int i=1;i<=steps;i++) {
                double a=(double)(i-1)/steps, b=(double)i/steps;
                double alphaA=current(time,a)*strength*fanFade(a,slot,hit || contacted)*handAttenuation(path[i-1],first);
                double alphaB=current(time,b)*strength*fanFade(b,slot,hit || contacted)*handAttenuation(path[i],first);
                Vec3 p=path[i-1], q=path[i];
                if (slot<0) surfaceStripe(p,q,joins[i-1],joins[i],.098,0x6652ed,(int)(130*alphaA),(int)(130*alphaB),trace.wall);
                surfaceStripe(p,q,joins[i-1],joins[i],slot<0?.055:.035,warm,(int)(220*alphaA),(int)(220*alphaB),trace.wall);
                surfaceStripe(p,q,joins[i-1],joins[i],slot<0?.021:.013,white,(int)(255*alphaA),(int)(255*alphaB),trace.wall);
            }
        }

        private static double inside(double value,double low,double high) {
            double inset=Math.min(.028,(high-low)*.29);
            return Mth.clamp(value,low+inset,high-inset);
        }

        private static Vec3 onSurface(WallFace face,Vec3 offset) {
            Vec3 p=face.point.add(offset);
            AABB b=face.patch;
            Vec3 n=face.normal;
            // Keep the branches on this particular collision-shape rectangle (stairs and slabs included).
            return new Vec3(n.x!=0?face.point.x:inside(p.x,b.minX,b.maxX),
                    n.y!=0?face.point.y:inside(p.y,b.minY,b.maxY),
                    n.z!=0?face.point.z:inside(p.z,b.minZ,b.maxZ)).add(n.scale(.032));
        }

        private void wallCrawl(WallFace face,long seed,double time,double strength,boolean low) {
            Vec3 n=face.normal;
            Vec3 eye=camera.subtract(face.point);
            // Do not display a ghost contact from the back of the collision surface.
            if (eye.dot(n)<.016 || eye.lengthSqr()<.13) return;
            Vec3 across=UP.cross(n).normalize();
            if (across.lengthSqr()<.01) across=new Vec3(1,0,0);
            Vec3 along=n.cross(across);
            Vec3 source=onSurface(face,Vec3.ZERO);
            int rays=low?4:8;
            for (int i=0;i<rays;i++) {
                long raySeed=seed+106261L*(i+1);
                Drift drift=drift(raySeed,time,2.4,2.6);
                double alpha=strength*(.61+.35*driftNoise(raySeed,drift,31));
                double angle=driftAngle(raySeed,drift,17);
                double length=(low?.24:.39)*(.70+.30*driftNoise(raySeed,drift,67));
                Vec3 alongRay=across.scale(Math.cos(angle)).add(along.scale(Math.sin(angle)));
                Vec3 bend=n.cross(alongRay);
                Vec3 knot=onSurface(face,alongRay.scale(length*.44).add(bend.scale(length*.23*driftNoise(raySeed,drift,109))));
                Vec3 tip=onSurface(face,alongRay.scale(length).add(bend.scale(length*.17*driftNoise(raySeed,drift,137))));
                int dark=(i&1)==0?0x53baff:0xffb634;
                int bright=(i&1)==0?0xbfefff:0xfff2ad;
                arcStripe(source,knot,.022,dark,(int)(181*alpha));
                arcStripe(source,knot,.011,bright,(int)(227*alpha));
                arcStripe(knot,tip,.012,dark,(int)(159*alpha));
                if (!low && (i&1)==0) {
                    Vec3 spark=onSurface(face,alongRay.scale(length*.80).add(bend.scale(length*.43)));
                    arcStripe(knot,spark,.008,bright,(int)(150*alpha));
                }
            }
        }

        private static double fanFade(double u,int slot,boolean hit) {
            double source=slot<0 ? 1 : .23+.77*Mth.clamp(u/.19,0,1);
            double tip=hit ? 1 : Math.pow(Mth.clamp((1-u)/.31,0,1),.77);
            return source*tip;
        }

        private static int boltLanes(double strength,double length,boolean low) {
            return strength>=.88 ? (low?3:5) : length>1.35 ? 2 : 1;
        }

        private static double laneGap(double length) {
            return Math.min(.33,length*.098);
        }

        private static double laneEnvelope(double u) {
            return Math.pow(Math.max(0,Math.sin(Math.PI*u)),.63);
        }

        void bolt(Vec3 from,Vec3 to,long seed,double time,double strength,boolean low,boolean first) {
            double length=from.distanceTo(to);
            if (length<.08) return;
            Vec3 axis=to.subtract(from).scale(1/length);
            Vec3 side=axis.cross(UP).normalize();
            if (side.lengthSqr()<.01) side=new Vec3(1,0,0);
            Vec3 up=side.cross(axis);
            int lanes=boltLanes(strength,length,low);
            int steps=Mth.clamp((int)Math.ceil(length*(low?1.36:2.75)),8,low?22:34);
            long phase=(long)Math.floor(time/2.15);
            double gap=lanes==1 ? 0 : laneGap(length)*(lanes>=3 ? 1 : .72);
            double jag=Mth.clamp(length*.062,.055,.125);
            Vec3[][] paths=new Vec3[lanes][steps+1];
            for (int lane=0;lane<lanes;lane++) {
                boolean filament=lane>=3;
                long laneSeed=seed+(lane+1)*4751L;
                Drift drift=drift(laneSeed,time,3.1,2.8);
                double theta=driftAngle(laneSeed,drift,13);
                double wander=.75+.25*driftNoise(laneSeed,drift,89);
                double twist=driftNoise(laneSeed,drift,149);
                double beat=.88+.12*driftNoise(laneSeed,drift,191);
                double shade=filament?.66:lane==0?1:lane==1?.90:.94;
                double width=strength*(filament?.66:lane==0?1:lane==1?.87:.92);
                int warm=filament?0xffb956:lane==1?0xa49bff:0x89caff;
                int bright=filament?(lane==3?0xffe79a:0xfff4c5):lane==1?0xe2edff:0xf6fdff;
                Vec3[] path=paths[lane];
                path[0]=from;
                path[steps]=to;
                for (int i=1;i<steps;i++) {
                    double u=(double)i/steps, cone=laneEnvelope(u);
                    double skew=theta+(filament?1.31:.52)*twist*Math.sin(u*Math.PI)+.20*(u-.5);
                    double offset=gap*cone*(filament?.55:1)*wander;
                    double lateral=offset*Math.cos(skew)+cone*jag*driftNoise(laneSeed,drift,i);
                    double vertical=offset*Math.sin(skew)+cone*jag*driftNoise(laneSeed+127,drift,i);
                    path[i]=from.lerp(to,u).add(side.scale(lateral)).add(up.scale(vertical));
                }
                Vec3[] joins=arcJoins(path,side);
                for (int i=1;i<=steps;i++) {
                    Vec3 a=path[i-1], b=path[i];
                    double pulse=strength*shade*(.82+.18*beat)*current(time,i/(double)steps);
                    double alphaA=pulse*handAttenuation(a,first), alphaB=pulse*handAttenuation(b,first);
                    if (!filament)
                        joinedStripe(a,b,joins[i-1],joins[i],.110*width,0x7059ec,(int)(126*alphaA),(int)(126*alphaB));
                    joinedStripe(a,b,joins[i-1],joins[i],.055*width,warm,(int)(220*alphaA),(int)(220*alphaB));
                    joinedStripe(a,b,joins[i-1],joins[i],.021*width,bright,(int)(255*alphaA),(int)(255*alphaB));
                }
            }
            if (lanes>1) weave(paths,from,to,axis,side,up,seed,phase,strength,low,first);
        }

        private double handAttenuation(Vec3 p,boolean first) {
            return first?Mth.clamp((p.distanceTo(camera)-.25)/.75,.15,1):1;
        }

        private Vec3[] arcJoins(Vec3[] path,Vec3 fallback) {
            Vec3[] edges=new Vec3[path.length-1], joins=new Vec3[path.length];
            for (int i=0;i<edges.length;i++) {
                Vec3 a=path[i], b=path[i+1], tangent=b.subtract(a);
                Vec3 edge=tangent.cross(a.add(b).scale(.5).subtract(camera)).normalize();
                if (edge.lengthSqr()<.01) edge=i==0 ? fallback : edges[i-1];
                if (i>0 && edge.dot(edges[i-1])<0) edge=edge.scale(-1);
                edges[i]=edge;
            }
            joins[0]=edges[0];
            joins[path.length-1]=edges[edges.length-1];
            for (int i=1;i<path.length-1;i++) {
                Vec3 bisector=edges[i-1].add(edges[i]).normalize();
                if (bisector.lengthSqr()<.01) bisector=edges[i];
                joins[i]=bisector.scale(1/Math.max(.72,bisector.dot(edges[i])));
            }
            return joins;
        }

        private void joinedStripe(Vec3 a,Vec3 b,Vec3 ja,Vec3 jb,double width,int color,int alphaA,int alphaB) {
            surfaceStripe(a,b,ja,jb,width,color,alphaA,alphaB,null);
        }

        private static Vec3 aboveFace(Vec3 p,WallFace face) {
            if (face==null || p.distanceToSqr(face.point)>.58*.58) return p;
            double gap=p.subtract(face.point).dot(face.normal);
            return gap>=.009?p:p.add(face.normal.scale(.009-gap));
        }

        private void surfaceStripe(Vec3 a,Vec3 b,Vec3 ja,Vec3 jb,double width,int color,int alphaA,int alphaB,WallFace face) {
            Vec3 da=ja.scale(width), db=jb.scale(width);
            Vec3 ac=aboveFace(a,face), bc=aboveFace(b,face);
            // Adjacent segments share their strip edges. Clamp the last halo to the struck front plane.
            point(aboveFace(a.add(da),face),color,0);
            point(ac,color,alphaA);
            point(bc,color,alphaB);
            point(aboveFace(b.add(db),face),color,0);
            point(ac,color,alphaA);
            point(aboveFace(a.subtract(da),face),color,0);
            point(aboveFace(b.subtract(db),face),color,0);
            point(bc,color,alphaB);
        }

        private void weave(Vec3[][] paths,Vec3 from,Vec3 to,Vec3 axis,Vec3 side,Vec3 up,
                           long seed,long phase,double strength,boolean low,boolean first) {
            int steps=paths[0].length-1, count=paths.length;
            int hop=low?4:2;
            for (int i=2;i<steps-2;i+=hop) {
                int lane=Math.floorMod(i+(int)(phase&7),count);
                int other=Math.floorMod(lane+1+(count>3 && (i&2)==0?2:0),count);
                Vec3 a=paths[lane][i], b=paths[other][i+1];
                double alpha=strength*(.60+.35*noise(seed+1627,phase,i))
                        *Math.min(handAttenuation(a,first),handAttenuation(b,first));
                Vec3 elbow=a.lerp(b,.44).add(axis.scale(.085*noise(seed+332,phase,i)));
                arcStripe(a,elbow,.023,0xffc15f,(int)(135*alpha));
                arcStripe(a,elbow,.011,0xfff0b4,(int)(176*alpha));
                arcStripe(elbow,b,.014,0xffdf88,(int)(148*alpha));
                if (!low && (i&2)==0) {
                    double u=(double)(i+1)/steps;
                    double angle=Math.PI*noise(seed+733,phase,i);
                    Vec3 axisPoint=from.lerp(to,u);
                    Vec3 spark=axisPoint.add(side.scale(.39*laneEnvelope(u)*Math.cos(angle)))
                            .add(up.scale(.39*laneEnvelope(u)*Math.sin(angle)));
                    Vec3 root=paths[other][i];
                    arcStripe(root,root.lerp(spark,.45).add(axis.scale(.07)),.014,0xffe69c,(int)(163*alpha));
                    arcStripe(root.lerp(spark,.45).add(axis.scale(.07)),spark,.008,0xffcf66,(int)(121*alpha));
                }
            }
        }

        void hitFlash(Vec3 contact,Vec3 direction,long seed,double age,double strength,boolean low) {
            if (contact.distanceToSqr(camera)<.55) return;
            Vec3 axis=contact.subtract(camera).normalize();
            Vec3 right=axis.cross(UP).normalize();
            if (right.lengthSqr()<.01) right=new Vec3(1,0,0);
            Vec3 up=right.cross(axis);
            double fade=(1-age)*(1-age)*strength;
            double radius=.26+.36*age;
            int rays=low?5:11;
            for (int i=0;i<rays;i++) {
                double theta=Math.PI*noise(seed,0,i);
                Vec3 ray=right.scale(Math.cos(theta)).add(up.scale(Math.sin(theta)));
                Vec3 elbow=contact.add(ray.scale(radius*(.45+.12*noise(seed,3,i)))).subtract(direction.scale(.10));
                Vec3 tip=contact.add(ray.scale(radius*(.83+.21*noise(seed,1,i)))).subtract(direction.scale(.19));
                arcStripe(contact,elbow,.075,0x815fff,(int)(161*fade));
                arcStripe(contact,elbow,.022,0xfffbd8,(int)(241*fade));
                arcStripe(elbow,tip,.021,0x91d7ff,(int)(162*fade));
                if (!low && (i&1)==0) {
                    Vec3 crack=elbow.add(ray.cross(axis).scale(.08+.055*age)).subtract(direction.scale(.04));
                    arcStripe(elbow,crack,.012,0xfff1bd,(int)(144*fade));
                }
            }
        }

        private record Drift(long step,double blend) {}

        private static Drift drift(long seed,double time,double period,double variation) {
            double interval=period+variation*(.5+.5*noise(seed,0,197));
            double clock=time/interval+1.8*(.5+.5*noise(seed,0,229));
            long step=(long)Math.floor(clock);
            double t=clock-step;
            return new Drift(step,t*t*(3-2*t));
        }

        private static double driftNoise(long seed,Drift drift,int sample) {
            return Mth.lerp(drift.blend,noise(seed,drift.step,sample),noise(seed,drift.step+1,sample));
        }

        private static double driftAngle(long seed,Drift drift,int sample) {
            double a=Math.PI*noise(seed,drift.step,sample), b=Math.PI*noise(seed,drift.step+1,sample);
            double d=b-a;
            return a+Math.atan2(Math.sin(d),Math.cos(d))*drift.blend;
        }

        private static double noise(long seed,long frame,int sample) {
            long a=seed+frame*0x9E3779B97F4A7C15L+sample*0xD1B54A32D192ED03L;
            a=(a^(a>>>30))*0xBF58476D1CE4E5B9L;
            a=(a^(a>>>27))*0x94D049BB133111EBL;
            return ((a^(a>>>31))>>>11)*0x1.0p-52-1;
        }
    }

    private static final class ArcMaterial extends RenderType {
        private ArcMaterial() {
            super("storm_left_lightning_base",DefaultVertexFormat.POSITION_COLOR,VertexFormat.Mode.QUADS,
                    256,false,false,()->{},()->{});
        }

        static RenderType type() {
            return create("xgeneration_storm_left_lightning",DefaultVertexFormat.POSITION_COLOR,VertexFormat.Mode.QUADS,
                    4096,false,true,CompositeState.builder()
                            .setShaderState(new ShaderStateShard(GameRenderer::getPositionColorShader))
                            .setTransparencyState(TRANSLUCENT_TRANSPARENCY).setCullState(NO_CULL)
                            .setDepthTestState(LEQUAL_DEPTH_TEST).setWriteMaskState(COLOR_WRITE)
                            .createCompositeState(false));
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
