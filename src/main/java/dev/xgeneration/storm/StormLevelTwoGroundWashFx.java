package dev.xgeneration.storm;

import dev.xgeneration.client.ShaderCompat;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.xgeneration.XGeneration;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Descending Lv2 flight pushes wind visibly down into real dry support and out along that surface. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class StormLevelTwoGroundWashFx {
    private static final double VIEW=29, HEIGHT=3.45, TAU=Math.PI*2;
    private static final int MAX_ACTORS=8, MAX_WAVES=14, MAX_RAYS=260, MAX_DUST=29;
    private static final int LANDING_GRACE_TICKS=5;
    private static final int OUTLINE=0x766e63, SILVER=0xeae5dc, SAND=0xc5b7a0;
    private static final Vec3 UP=new Vec3(0,1,0);
    private static final RenderType AIR=WashMaterial.type();
    private static final MultiBufferSource.BufferSource BUFFER=MultiBufferSource.immediate(new BufferBuilder(16384));
    private static final Map<AbstractClientPlayer,Wake> WAKES=new HashMap<>();
    private static final ArrayDeque<Wave> WAVES=new ArrayDeque<>();
    private static ClientLevel world;
    private static int rayBudget, dustBudget;

    private record Face(Vec3 point,BlockPos block,BlockState state) {}
    private record Wave(Vec3 center,Face[][] rays,long birth,int life,double force,long seed,boolean touchdown) {}

    private static final class Wake {
        Vec3 feet,motion=Vec3.ZERO;
        Face floor;
        long seen,probe,next,lastDive=Long.MIN_VALUE;
        double force;
        boolean diving,nativeDive;
        Wake(Vec3 feet) { this.feet=feet; }
    }

    private StormLevelTwoGroundWashFx() {}

    private static void level(ClientLevel next) {
        if (world==next) return;
        world=next;
        WAKES.clear();WAVES.clear();
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut ignored) { level(null); }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase!=TickEvent.Phase.END) return;
        var mc=Minecraft.getInstance();
        level(mc.level);
        if (world==null || mc.player==null || mc.isPaused()) return;
        long now=world.getGameTime();
        Vec3 eye=mc.gameRenderer.getMainCamera().getPosition();
        ParticleStatus detail=mc.options.particles().get();
        rayBudget=MAX_RAYS;
        dustBudget=MAX_DUST;
        WAVES.removeIf(w->now-w.birth>=w.life);
        observe(mc.player,eye,now,detail);
        for (var p:world.players()) if (p!=mc.player) observe(p,eye,now,detail);
        WAKES.values().removeIf(w->w.seen!=now);
    }

    private static void observe(AbstractClientPlayer actor,Vec3 eye,long now,ParticleStatus detail) {
        if (!actor.isAlive() || actor.isRemoved() || actor.isInvisible() || actor.isSpectator()
                || actor.isPassenger() || actor.isInWaterOrBubble() || actor.isInLava()
                || actor.distanceToSqr(eye)>VIEW*VIEW || !StormControls.visualLevelTwo(actor)) return;
        int phase=StormControls.flightFxState(actor);
        boolean nativeBoost=(phase==1 || phase==3) && StormControls.flightBoostVisual(actor);
        Wake wake=WAKES.get(actor);
        boolean recentDive=wake!=null && wake.lastDive!=Long.MIN_VALUE
                && now-wake.lastDive<=LANDING_GRACE_TICKS && wake.force>.20
                && wake.feet.distanceToSqr(actor.position())<(wake.nativeDive ? StormLevelOneFlightFx.NATIVE_STEP_SQR : 2.25);
        if (actor.onGround()) {
            if (recentDive) {
                Face hit=support(actor,actor.position().add(0,.15,0),.68);
                if (hit!=null) wave(actor,wake.motion,hit,now,detail,Math.min(1,wake.force*.72+.27),true);
            }
            WAKES.remove(actor);
            return;
        }
        if (phase==0) {
            // The synchronized flight flag can end before the local ground-contact tick.
            if (recentDive) {
                wake.diving=false;
                wake.seen=now;
            } else {
                WAKES.remove(actor);
            }
            return;
        }
        if (phase!=1 && phase!=2 && phase!=3) return;
        Vec3 feet=actor.position();
        if (wake==null) {
            if (WAKES.size()>=MAX_ACTORS) return;
            wake=new Wake(feet);
            WAKES.put(actor,wake);
        }
        wake.seen=now;
        Vec3 shift=feet.subtract(wake.feet);
        wake.feet=feet;
        if (shift.lengthSqr()>(nativeBoost ? StormLevelOneFlightFx.NATIVE_STEP_SQR : 2.56)) {
            wake.motion=Vec3.ZERO;wake.floor=null;wake.diving=false;wake.nativeDive=false;
            wake.force=0;wake.lastDive=Long.MIN_VALUE;
            return;
        }
        wake.motion=wake.motion.lerp(shift,.54);
        double falling=-wake.motion.y;
        // A strict real-motion threshold keeps this off while hovering, rising or spawning.
        if (falling<.031 || shift.y>.018) {
            wake.diving=false;wake.floor=null;wake.force*=.56;
            return;
        }
        if (wake.floor==null || now>=wake.probe || horizontal(feet,wake.floor.point)>.43*.43) {
            wake.floor=support(actor,feet.add(0,.085,0),HEIGHT+.085);
            wake.probe=now+2;
        }
        if (wake.floor==null) {
            wake.diving=false;wake.force*=.59;
            return;
        }
        double clearance=feet.y-wake.floor.point.y;
        if (clearance<.035 || clearance>HEIGHT) {
            wake.diving=false;
            return;
        }
        double near=smooth(1-clearance/HEIGHT);
        wake.force=Mth.lerp(.52,wake.force,Mth.clamp(.21+.62*near+falling*.70,0,1));
        wake.lastDive=now;
        wake.nativeDive=nativeBoost;
        wake.diving=true;
        if (now>=wake.next && clearance<HEIGHT-.22) {
            wake.next=now+(detail==ParticleStatus.MINIMAL?8:clearance<1.3?5:7);
            wave(actor,wake.motion,wake.floor,now,detail,wake.force,false);
        }
    }

    private static Face support(AbstractClientPlayer actor,Vec3 from,double depth) {
        if (rayBudget--<=0 || !world.hasChunkAt(BlockPos.containing(from))) return null;
        var hit=world.clip(new ClipContext(from,from.add(0,-depth,0),
                ClipContext.Block.COLLIDER,ClipContext.Fluid.ANY,actor));
        if (hit.getType()!=HitResult.Type.BLOCK || hit.isInside() || hit.getDirection()!=Direction.UP
                || !world.getFluidState(hit.getBlockPos()).isEmpty()) return null;
        BlockPos block=hit.getBlockPos().immutable();
        BlockState state=world.getBlockState(block);
        return !state.isAir() ? new Face(hit.getLocation(),block,state):null;
    }

    private static void wave(AbstractClientPlayer actor,Vec3 motion,Face floor,long now,ParticleStatus detail,
                             double force,boolean landing) {
        int count=detail==ParticleStatus.MINIMAL?7:detail==ParticleStatus.DECREASED?10:14;
        int sections=detail==ParticleStatus.MINIMAL?4:6;
        var paths=new Face[count][sections+1];
        long seed=actor.getId()*287171L+now*72931L;
        double drift=Mth.clamp(motion.horizontalDistance()*1.6,0,.55);
        Vec3 travel=new Vec3(motion.x,0,motion.z).normalize();
        double turn=hash(seed,0)*TAU, reach=(landing?2.0:1.28)+2.67*force;
        int open=0;
        for (int i=0;i<count;i++) {
            var path=paths[i];
            Vec3 center=floor.point;
            double angle=turn+(i+.16*hash(seed,i+23))*TAU/count;
            Vec3 ray=new Vec3(Math.cos(angle),0,Math.sin(angle));
            double radius=reach*(.88+.18*hash(seed,i+62)+drift*.31*ray.dot(travel));
            path[0]=floor;
            for (int j=1;j<=sections;j++) {
                Face previous=path[j-1];
                Vec3 column=center.add(ray.scale(radius*j/sections));
                Face current=support(actor,new Vec3(column.x,previous.point.y+.59,column.z),1.16);
                if (current==null || Math.abs(current.point.y-previous.point.y)>.50 || rayBudget--<=0) break;
                double y=Math.max(previous.point.y,current.point.y)+.077;
                Vec3 start=new Vec3(previous.point.x,y,previous.point.z);
                Vec3 end=new Vec3(current.point.x,y,current.point.z);
                if (world.clip(new ClipContext(start,end,ClipContext.Block.COLLIDER,ClipContext.Fluid.ANY,actor)).getType()
                        !=HitResult.Type.MISS) break;
                path[j]=current;
                if (j==1) open++;
            }
        }
        if (open==0) return;
        while (WAVES.size()>=MAX_WAVES) WAVES.removeFirst();
        WAVES.addLast(new Wave(floor.point,paths,now,landing?18:14,force,seed,landing));
        scatter(paths,force,detail,seed,landing);
    }

    private static void scatter(Face[][] paths,double force,ParticleStatus detail,long seed,boolean landing) {
        int count=detail==ParticleStatus.MINIMAL?3:landing?11:8;
        for (int n=0;n<count && dustBudget>0;n++) {
            Face[] run=paths[Math.floorMod(n*5+(int)seed,paths.length)];
            int i=1+(int)(hash(seed,n+81)*Math.min(3,run.length-1));
            Face face=run[i];
            if (face==null || face.state.is(Blocks.ICE) || face.state.is(Blocks.PACKED_ICE)
                    || face.state.is(Blocks.BLUE_ICE) || face.state.is(Blocks.FROSTED_ICE)
                    || face.state.is(Blocks.SNOW) || face.state.is(Blocks.SNOW_BLOCK) || face.state.is(Blocks.GLASS)) continue;
            Vec3 p=face.point,ray=p.subtract(run[0].point).multiply(1,0,1).normalize();
            Vec3 v=ray.scale((.12+.15*hash(seed,n+103))*force);
            world.addParticle(new BlockParticleOption(ParticleTypes.BLOCK,face.state),p.x,p.y+.06,p.z,
                    v.x,.038+.056*force,v.z);
            dustBudget--;
        }
    }

    @SubscribeEvent
    public static void renderGroundWash(RenderLevelStageEvent event) {
        if (event.getStage()!=RenderLevelStageEvent.Stage.AFTER_WEATHER || ShaderCompat.shadowPass()) return;
        var mc=Minecraft.getInstance();
        level(mc.level);
        if (world==null || WAKES.isEmpty() && WAVES.isEmpty()) return;
        Vec3 eye=event.getCamera().getPosition();
        double now=world.getGameTime()+event.getPartialTick();
        var passMaterial = ShaderCompat.lightType(AIR);
        Draw draw=new Draw(ShaderCompat.lightBuffer(BUFFER, passMaterial),eye);
        try {
            for (var entry:WAKES.entrySet()) {
                Wake wake=entry.getValue();
                if (!wake.diving || wake.floor==null || wake.floor.point.distanceToSqr(eye)>VIEW*VIEW) continue;
                if (!unchanged(wake.floor)) continue;
                draw.down(entry.getKey().getPosition(event.getPartialTick()),wake.floor.point,now,wake.force,entry.getKey().getId());
            }
            for (Wave wave:WAVES) {
                if (wave.center.distanceToSqr(eye)<VIEW*VIEW)
                    draw.wave(wave,now-wave.birth);
            }
        } finally { BUFFER.endBatch(passMaterial); }
    }

    private static boolean unchanged(Face f) {
        return world.hasChunkAt(f.block) && world.getBlockState(f.block)==f.state && world.getFluidState(f.block).isEmpty();
    }

    private static double horizontal(Vec3 a,Vec3 b) {
        double x=a.x-b.x,z=a.z-b.z;
        return x*x+z*z;
    }

    private static double smooth(double value) {
        double t=Mth.clamp(value,0,1);
        return t*t*(3-2*t);
    }

    private static double hash(long seed,int key) {
        long x=seed+key*0x9E3779B97F4A7C15L;
        x=(x^(x>>>30))*0xBF58476D1CE4E5B9L;
        x=(x^(x>>>27))*0x94D049BB133111EBL;
        return ((x^(x>>>31))>>>11)*0x1.0p-53;
    }

    private record Draw(VertexConsumer out,Vec3 eye) {
        void down(Vec3 feet,Vec3 floor,double time,double force,int seed) {
            double h=feet.y-floor.y;
            if (h<=.08 || h>HEIGHT+.12) return;
            double proximity=smooth((feet.distanceTo(eye)-.35)/1.3);
            for (int i=0;i<5;i++) {
                double clock=time*(.154+i*.018)+i*.43+seed*.038,head=clock-Math.floor(clock);
                double tail=Math.max(0,head-(.36+.18*force));
                if (head-tail<.04) continue;
                double angle=i*TAU/5+time*.093+seed*.35;
                Vec3 previous=null;
                for (int j=0;j<=5;j++) {
                    double u=j/5d,t=Mth.lerp(u,tail,head);
                    double radius=(.4-.19*t+.13*t*t)*(.75+.31*force);
                    double bend=angle+.62*t+.14*Math.sin(t*7+i);
                    double y=Math.max(floor.y+.09,feet.y*(1-t)+floor.y*t-.055);
                    Vec3 q=new Vec3(Mth.lerp(t,feet.x,floor.x)+Math.cos(bend)*radius,y,
                            Mth.lerp(t,feet.z,floor.z)+Math.sin(bend)*radius);
                    double value=.81*Math.sin(Math.PI*(j-.45)/5)*proximity*force
                            *smooth(head/.19)*smooth((1-head)/.17);
                    if (previous!=null) {
                        streak(previous,q,.148,OUTLINE,value*.46);
                        streak(previous,q,.056,SILVER,value*.76);
                    }
                    previous=q;
                }
            }
        }

        void wave(Wave w,double age) {
            if (age<0 || age>=w.life) return;
            double t=age/w.life;
            double front=.09+.84*(1-(1-t)*(1-t));
            double opacity=w.force*smooth((age+.8)/2.5)*Math.pow(1-t,1.16);
            if (opacity<.008) return;
            int n=w.rays.length;
            for (int i=0;i<n;i++) {
                Face[] run=w.rays[i], next=w.rays[(i+1)%n];
                double skew=(hash(w.seed,i+20)-.5)*.030;
                Vec3 a=along(run,front+skew), b=along(next,front+skew);
                if (a==null) continue;
                double lift=.039+.078*Math.sin(Math.PI*t);
                if (b!=null && Math.abs(a.y-b.y)<.31 && (i+w.seed)%4!=0) {
                    Vec3 ai=along(run,front+skew-.065), bi=along(next,front+skew-.065);
                    Vec3 ao=along(run,front+skew+.042), bo=along(next,front+skew+.042);
                    if (ai!=null && bi!=null && ao!=null && bo!=null) {
                        band(ai,bi,a,b,lift,OUTLINE,opacity*.54);
                        band(ao,bo,a,b,lift+.008,SILVER,opacity*.81);
                    }
                }
                Vec3 trail=along(run,front+skew-.13);
                if (trail!=null) {
                    double value=opacity*(.74+.25*hash(w.seed,i+60));
                    streak(trail.add(0,lift*.76,0),a.add(0,lift+.081,0),.145,SAND,value*.74);
                    streak(trail.add(0,lift,0),a.add(0,lift+.091,0),.061,SILVER,value*.65);
                }
                if ((i&1)==0 || w.touchdown) {
                    Vec3 p=a.add(0,lift+.082+Math.sin(Math.PI*t)*.26,0);
                    puff(p,.32+.34*t,opacity*(.40+.19*hash(w.seed,i+118)));
                }
            }
        }

        private static Vec3 along(Face[] run,double fraction) {
            double step=Mth.clamp(fraction,0,.9998)*(run.length-1);
            int n=(int)step;
            Face a=run[n],b=run[n+1];
            if (a==null || b==null || !unchanged(a) || !unchanged(b)) return null;
            return a.point.lerp(b.point,step-n);
        }

        private void band(Vec3 a,Vec3 b,Vec3 centerA,Vec3 centerB,double lift,int color,double alpha) {
            point(a.add(0,lift,0),color,0);
            point(b.add(0,lift,0),color,0);
            point(centerB.add(0,lift,0),color,alpha*.92);
            point(centerA.add(0,lift,0),color,alpha);
        }

        private void puff(Vec3 p,double radius,double alpha) {
            double distance=p.distanceTo(eye);
            alpha*=smooth((distance-radius*.3-.20)/.95);
            Vec3 side=eye.subtract(p).cross(UP).normalize();
            if (side.lengthSqr()<.01) side=new Vec3(1,0,0);
            for (int i=0;i<6;i++) {
                double a=i*TAU/6,b=(i+1)*TAU/6;
                Vec3 x=p.add(side.scale(Math.cos(a)*radius)).add(0,Math.sin(a)*radius*.43,0);
                Vec3 y=p.add(side.scale(Math.cos(b)*radius)).add(0,Math.sin(b)*radius*.43,0);
                point(p,SAND,alpha);point(x,SAND,0);point(y,SAND,0);point(p,SAND,alpha);
            }
        }

        private void streak(Vec3 a,Vec3 b,double width,int rgb,double alpha) {
            Vec3 axis=b.subtract(a);
            if (alpha<.013 || axis.lengthSqr()<.00001) return;
            Vec3 edge=axis.cross(a.lerp(b,.5).subtract(eye)).normalize().scale(width);
            point(a.subtract(edge.scale(.46)),rgb,0);point(b.subtract(edge),rgb,0);
            point(b,rgb,alpha);point(a,rgb,alpha*.55);
            point(a,rgb,alpha*.55);point(b,rgb,alpha);
            point(b.add(edge),rgb,0);point(a.add(edge.scale(.46)),rgb,0);
        }

        private void point(Vec3 p,int rgb,double alpha) {
            Vec3 q=p.subtract(eye);
            out.vertex(q.x,q.y,q.z).color(rgb>>16&255,rgb>>8&255,rgb&255,
                    Mth.clamp((int)(255*alpha),0,255)).endVertex();
        }
    }

    private static final class WashMaterial extends RenderType {
        private WashMaterial() {
            super("xgeneration_storm_lv2_wash_base",DefaultVertexFormat.POSITION_COLOR,VertexFormat.Mode.QUADS,
                    256,false,false,()->{},()->{});
        }

        static RenderType type() {
            return create("xgeneration_storm_lv2_ground_wash",DefaultVertexFormat.POSITION_COLOR,VertexFormat.Mode.QUADS,
                    16384,false,true,CompositeState.builder()
                            .setShaderState(new ShaderStateShard(GameRenderer::getPositionColorShader))
                            .setTransparencyState(TRANSLUCENT_TRANSPARENCY).setCullState(NO_CULL)
                            .setDepthTestState(LEQUAL_DEPTH_TEST).setWriteMaskState(COLOR_WRITE)
                            .createCompositeState(false));
        }
    }
}
