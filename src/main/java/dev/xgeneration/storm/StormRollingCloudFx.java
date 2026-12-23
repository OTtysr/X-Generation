package dev.xgeneration.storm;

import dev.xgeneration.client.ShaderCompat;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.xgeneration.XGeneration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;
import org.joml.Vector4f;

/** Authoritative, local Rolling Thundercloud cues; no damage, terrain change or global weather on this channel. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,bus=Mod.EventBusSubscriber.Bus.MOD)
public final class StormRollingCloudFx {
    static final int SNAPSHOT=0, WARNING=1, STRIKE=2, CLEAR=3;
    private static final int LIFE=StormRollingCloud.DURATION_TWO, WARN=StormRollingCloud.WARNING_TICKS;
    private static final double VIEW_RANGE=128;
    private static SimpleChannel channel;

    private StormRollingCloudFx() {}

    private record Cue(ResourceLocation dimension,int owner,long castId,int kind,Vec3 center,Vec3 point,int ticksLeft,
                       Vec3 origin,int branch,boolean upgraded,boolean sparking) {
        void write(FriendlyByteBuf out) {
            out.writeResourceLocation(dimension);
            out.writeVarInt(owner).writeVarLong(castId).writeByte(kind);
            writePoint(out,center);
            writePoint(out,point);
            out.writeVarInt(ticksLeft).writeByte(branch | (upgraded?4:0) | (sparking?8:0));
            if (kind==STRIKE) writePoint(out,origin);
        }

        static Cue read(FriendlyByteBuf in) {
            ResourceLocation dim=in.readResourceLocation();
            int owner=in.readVarInt(); long cast=in.readVarLong(); int kind=in.readUnsignedByte();
            Vec3 center=readPoint(in), point=readPoint(in); int ticks=in.readVarInt();
            int flags=in.readUnsignedByte();
            return new Cue(dim,owner,cast,kind,center,point,ticks,kind==STRIKE ? readPoint(in) : null,
                    (flags&~15)==0 ? flags&3 : -1,(flags&4)!=0,(flags&8)!=0);
        }

        boolean valid() {
            if (owner<0 || castId<0 || kind<SNAPSHOT || kind>CLEAR || ticksLeft<0 || ticksLeft>LIFE
                    || branch<0 || branch>2 || (!upgraded && branch!=0)
                    || ((kind==SNAPSHOT || kind==CLEAR) && branch!=0) || !finite(center) || !finite(point)) return false;
            if (kind==SNAPSHOT) return ticksLeft>0 && point.lengthSqr()<=1.30;
            if (kind==STRIKE) {
                if (!finite(origin)) return false;
                double bottom=StormCloudBank.bottomOffset(origin.x-center.x,origin.z-center.z);
                if (!Double.isFinite(bottom) || Math.abs(origin.y-center.y-bottom)>.02) return false;
            }
            double reach=StormRollingCloud.RADIUS+2; // The cloud keeps drifting after the warning locks.
            return StormRollingCloud.horizontalDistanceSqr(center,point)<=reach*reach;
        }
    }

    @SubscribeEvent
    public static void setup(FMLCommonSetupEvent ignored) {
        channel=NetworkRegistry.newSimpleChannel(XGeneration.id("storm_rolling_cloud_fx"),()->"4","4"::equals,"4"::equals);
        channel.registerMessage(0,Cue.class,Cue::write,Cue::read,(cue,context)->{
            var ctx=context.get();
            if (cue.valid()) ctx.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->Client.accept(cue)));
            ctx.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    static void emit(ServerLevel level,int owner,long castId,int cue,Vec3 center,Vec3 point,int ticksLeft) {
        emit(level,owner,castId,cue,center,point,ticksLeft,null);
    }

    static void emit(ServerLevel level,int owner,long castId,int cue,Vec3 center,Vec3 point,int ticksLeft,Vec3 origin) {
        emit(level,owner,castId,cue,center,point,ticksLeft,origin,0,false,false);
    }

    static void emit(ServerLevel level,int owner,long castId,int cue,Vec3 center,Vec3 point,int ticksLeft,
                     Vec3 origin,int branch,boolean upgraded,boolean sparking) {
        if (channel==null) return;
        Cue packet=new Cue(level.dimension().location(),owner,castId,cue,center,point,ticksLeft,origin,
                branch,upgraded,sparking);
        if (!packet.valid()) return;
        for (var viewer:level.players()) {
            if (inView(center,viewer.position())) channel.send(PacketDistributor.PLAYER.with(()->viewer),packet);
        }
    }

    private static boolean inView(Vec3 center,Vec3 viewer) {
        return StormRollingCloud.horizontalDistanceSqr(center,viewer)<=VIEW_RANGE*VIEW_RANGE;
    }

    private static boolean finite(Vec3 p) {
        return p!=null && Double.isFinite(p.x) && Double.isFinite(p.y) && Double.isFinite(p.z);
    }

    private static void writePoint(FriendlyByteBuf out,Vec3 p) { out.writeDouble(p.x).writeDouble(p.y).writeDouble(p.z); }
    private static Vec3 readPoint(FriendlyByteBuf in) { return new Vec3(in.readDouble(),in.readDouble(),in.readDouble()); }

    @Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
    public static final class Client {
        private static final int MAX_CLOUDS=16, MAX_DRAW=7, MAX_BOLTS=20, MAX_MARKS=3*MAX_CLOUDS,
                LEASE=14, FLASH_TICKS=12, FADE=40;
        private static final double TRUNK_TICKS=8;
        private static final double TAU=Math.PI*2, MARK_RADIUS=1.20;
        private static final int GOLD=0xffd182, PALE=0xfff3d2, LILAC=0xc9abff, INDIGO=0x635197;
        private static final int VIOLET=0x866bff, COBALT=0x5966f3, ICE_BLUE=0x9cd3ff, WHITE_BLUE=0xf3f7ff;
        private static final int AMBER=0xffaa32, HOT=0xffd765, SUN=0xfffce6;
        private static final Vec3 UP=new Vec3(0,1,0);
        private static final RenderType WEATHER=CloudMaterial.type();
        private static final MultiBufferSource.BufferSource BUFFER=MultiBufferSource.immediate(new BufferBuilder(32768));
        private static final Map<Key,Cloud> CLOUDS=new HashMap<>();
        private static final Map<Branch,Mark> MARKS=new HashMap<>();
        private static final Map<Key,Shock> SHOCKS=new HashMap<>();
        private static final ArrayDeque<Flash> BOLTS=new ArrayDeque<>();
        private static ClientLevel world;
        // Bounded frame counters used by the native QA probe (no logs and no effect on the draw path).
        private static int renderVertices, renderClouds, renderMarks, renderBolts;
        private static long renderTick;
        private static Vec3 renderCamera, renderProjection;

        private record Key(int owner,long castId) {}
        private record Branch(Key key,int id) {}
        private record Mark(Vec3 point,long expires,boolean upgraded,boolean sparking) {}
        private record Flash(Key key,Vec3 start,Vec3 point,long stamp,Vec3 floor,boolean upgraded,int branch,
                             boolean sparking) {}
        private record Shock(Vec3 point,long tick,float strength,boolean sent) {}

        private static final class Cloud {
            final long birth;
            final boolean upgraded;
            Vec3 from,current;
            long stamp,expires;

            Cloud(Vec3 at,long now,long cast,int remaining,boolean upgraded) {
                from=current=at;
                this.upgraded=upgraded;
                birth=Math.min(now,cast);
                stamp=now;
                expires=now+remaining;
            }

            Vec3 center(double time) {
                return from.lerp(current,Mth.clamp((time-stamp+.30)/3.75,0,1));
            }

            double opacity(double time) {
                long end=Math.min(expires,stamp+LEASE);
                return smooth((time-birth+1)/12)*smooth((end+FADE-time)/FADE);
            }

            void update(Vec3 at,long now,int remaining) {
                Vec3 p=center(now);
                from=p.distanceToSqr(at)<=3*3 ? p : at;
                current=at;
                stamp=now;
                long deadline=now+remaining;
                if (Math.abs(deadline-expires)>3) expires=deadline;
            }
        }

        private static void useLevel(ClientLevel level) {
            if (world==level) return;
            world=level;
            CLOUDS.clear();
            MARKS.clear();
            BOLTS.clear();
            SHOCKS.clear();
        }

        static float overcast(float partial) {
            var mc=Minecraft.getInstance();
            if (world==null || world!=mc.level || mc.player==null) return 0;
            double time=world.getGameTime()+partial, strength=0;
            for (Cloud cloud:CLOUDS.values()) {
                double distance=Math.sqrt(StormRollingCloud.horizontalDistanceSqr(cloud.current,mc.player.position()));
                strength=Math.max(strength,cloud.opacity(time)*smooth((96-distance)/32));
            }
            return (float)strength;
        }

        @SubscribeEvent
        public static void logout(ClientPlayerNetworkEvent.LoggingOut ignored) { useLevel(null); }

        static void accept(Cue cue) {
            var mc=Minecraft.getInstance();
            useLevel(mc.level);
            if (world==null || mc.player==null || !world.dimension().location().equals(cue.dimension)
                    || !cue.valid() || !inView(cue.center,mc.player.position())) return;
            long now=world.getGameTime();
            Key key=new Key(cue.owner,cue.castId);
            Branch branch=new Branch(key,cue.branch);
            boolean upgraded=cue.upgraded;
            switch(cue.kind) {
                case SNAPSHOT -> {
                    Cloud cloud=CLOUDS.get(key);
                    if (cloud!=null) cloud.update(cue.center,now,cue.ticksLeft);
                    else if (CLOUDS.size()<MAX_CLOUDS)
                        CLOUDS.put(key,new Cloud(cue.center,now,cue.castId,cue.ticksLeft,upgraded));
                }
                case WARNING -> {
                    Mark old=MARKS.get(branch);
                    long expiry=now+Mth.clamp(cue.ticksLeft,1,WARN);
                    if (old!=null && old.point.distanceToSqr(cue.point)<.0025 && Math.abs(old.expires-expiry)<=2) expiry=old.expires;
                    if (old!=null || MARKS.size()<MAX_MARKS)
                        MARKS.put(branch,new Mark(cue.point,expiry,upgraded,cue.sparking));
                }
                case STRIKE -> {
                    MARKS.remove(branch);
                    for (Flash flash:BOLTS) if (flash.key.equals(key) && flash.branch==cue.branch && now-flash.stamp<3
                            && flash.point.distanceToSqr(cue.point)<.01) return;
                    while (BOLTS.size()>=MAX_BOLTS) BOLTS.removeFirst();
                    Vec3 start=cue.origin;
                    var floor=world.clip(new ClipContext(cue.point.add(0,.09,0),cue.point.add(0,-1.05,0),
                            ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,mc.player));
                    Vec3 contact=floor.getType()==HitResult.Type.BLOCK && floor.getDirection()==Direction.UP
                            ? floor.getLocation().add(0,.043,0) : null;
                    BOLTS.addLast(new Flash(key,start,cue.point,now,contact,upgraded,cue.branch,cue.sparking));
                    StormRightFx.Client.illuminate(world,cue.point);
                    queueShock(mc,key,cue,now);
                }
                case CLEAR -> {
                    Cloud cloud=CLOUDS.get(key);
                    if (cloud!=null) cloud.expires=Math.min(cloud.expires,now);
                    MARKS.keySet().removeIf(mark->mark.key.equals(key));
                }
            }
        }

        private static void queueShock(Minecraft mc,Key key,Cue cue,long now) {
            double distance=cue.point.distanceToSqr(mc.player.getEyePosition());
            if (distance>=14*14) return;
            float strength=cue.sparking ? 1f : cue.upgraded ? .88f : .70f;
            Shock before=SHOCKS.get(key);
            if (before!=null && now-before.tick<4) {
                if (!before.sent && distance<before.point.distanceToSqr(mc.player.getEyePosition()))
                    SHOCKS.put(key,new Shock(cue.point,before.tick,Math.max(before.strength,strength),false));
                return;
            }
            if (before!=null || SHOCKS.size()<MAX_MARKS) SHOCKS.put(key,new Shock(cue.point,now,strength,false));
        }

        private static void playShocks(long now) {
            SHOCKS.values().removeIf(shock->now-shock.tick>=8);
            // Parallel strikes arrive together. Wait one tick, then feel only the nearest real impact.
            for (var entry:SHOCKS.entrySet()) {
                Shock shock=entry.getValue();
                if (!shock.sent && now>shock.tick) {
                    StormImpactFeedback.lightningImpact(shock.point,shock.strength);
                    entry.setValue(new Shock(shock.point,shock.tick,shock.strength,true));
                }
            }
        }

        @SubscribeEvent
        public static void renderRollingThundercloud(RenderLevelStageEvent event) {
            if (event.getStage()!=RenderLevelStageEvent.Stage.AFTER_WEATHER || ShaderCompat.shadowPass()) return;
            var mc=Minecraft.getInstance();
            useLevel(mc.level);
            if (world==null || mc.player==null) return;
            long tick=world.getGameTime();
            renderTick=tick;
            renderCamera=event.getCamera().getPosition();
            renderVertices=renderClouds=renderMarks=renderBolts=0;
            renderProjection=null;
            CLOUDS.values().removeIf(c->tick>=Math.min(c.expires,c.stamp+LEASE)+FADE);
            MARKS.values().removeIf(m->tick>=m.expires+1);
            BOLTS.removeIf(b->tick-b.stamp>=FLASH_TICKS);
            playShocks(tick);
            if (CLOUDS.isEmpty() && MARKS.isEmpty() && BOLTS.isEmpty()) return;
            Vec3 cam=event.getCamera().getPosition();
            double time=tick+event.getPartialTick();
            int[] count={0};
            var cloudType = ShaderCompat.shaderPackActive() ? StormParticleMaterials.CLOUD : WEATHER;
            Draw draw=new Draw(StormParticleMaterials.colored(BUFFER, cloudType),cam,count);
            try {
                var clouds=new ArrayList<>(CLOUDS.entrySet());
                clouds.sort(Comparator.comparingDouble(pair->pair.getValue().current.distanceToSqr(cam)));
                for (int i=0;i<Math.min(MAX_DRAW,clouds.size());i++) {
                    var entry=clouds.get(i);
                    Cloud cloud=entry.getValue();
                    Vec3 center=cloud.center(time);
                    if (!inView(center,cam)) continue;
                    double gain=cloud.opacity(time);
                    if (renderProjection==null) {
                        Vec3 rel=center.subtract(cam);
                        var projected=new Vector4f((float)rel.x,(float)rel.y,(float)rel.z,1)
                                .mul(event.getPoseStack().last().pose()).mul(event.getProjectionMatrix());
                        if (Math.abs(projected.w)>.00001)
                            renderProjection=new Vec3(projected.x/projected.w,projected.y/projected.w,projected.z/projected.w);
                    }
                    if (gain>=.002) renderClouds++;
                    var sheet=Draw.sheet(entry.getKey(),time-cloud.birth);
                    draw.cloud(center,world.getCloudColor(event.getPartialTick()),gain,sheet,cloud.upgraded);
                    if (sheet!=null && gain>.02) draw.sheetArc(center,sheet,gain,cloud.upgraded);
                }
                for (var entry:MARKS.entrySet()) {
                    Mark mark=entry.getValue();
                    if (inView(mark.point,cam)) {
                        renderMarks++;
                        draw.mark(mark.point,time,mark.expires-time,mark.upgraded,mark.sparking);
                    }
                }
                for (Flash flash:BOLTS) {
                    if (inView(flash.point,cam)) {
                        renderBolts++;
                        draw.strike(flash,time-flash.stamp,flash.point.distanceToSqr(cam)>28*28);
                    }
                }
            } finally {
                renderVertices=count[0];
                BUFFER.endBatch(cloudType);
            }
        }

        private static double smooth(double t) {
            t=Mth.clamp(t,0,1);
            return t*t*(3-2*t);
        }

        private static double noise(long seed,int i) {
            long s=seed+i*0x9E3779B97F4A7C15L;
            s=(s^(s>>>30))*0xBF58476D1CE4E5B9L;
            s=(s^(s>>>27))*0x94D049BB133111EBL;
            return ((s^(s>>>31))>>>11)*0x1.0p-53;
        }

        private record Draw(VertexConsumer out,Vec3 camera,int[] count) {
            // Twelve-block texels, flat tops and shaded exposed faces match the vanilla cloud layer.
            // Thicker cells lower the base. Gaps and thin shelves break up the outer edge.
            private static final int CELL=StormCloudBank.CELL;

            private static int depth(int x,int z) { return StormCloudBank.depth(x,z); }

            // Sheet lightning only illuminates a patch of this bank; it has no world light, weather or hit events.
            private record Sheet(long seed,double x,double z,double dx,double dz,double pulse) {
                int tint(int rgb,double cellX,double cellZ) {
                    double px=cellX-x,pz=cellZ-z;
                    double along=(px*dx+pz*dz)/26, across=(pz*dx-px*dz)/16;
                    double k=.59*pulse*smooth(1-along*along-across*across);
                    int r=rgb>>16&255,g=rgb>>8&255,b=rgb&255;
                    return ((int)(r+(214-r)*k)<<16)|((int)(g+(221-g)*k)<<8)|(int)(b+(255-b)*k);
                }
            }

            private static Sheet sheet(Key key,double age) {
                if (age<0) return null;
                long cycle=(long)(age/34), seed=key.castId*17027L+key.owner*34981L+cycle*0x9E3779B97F4A7C15L;
                double t=age-cycle*34-3-16*noise(seed,0);
                if (t<0 || t>=6) return null;
                double pulse=t<2.2 ? 1-smooth(t/2.2) : .70*(1-smooth(Math.abs(t-3.7)/2.3));
                if (pulse<.035) return null;
                double angle=TAU*noise(seed,1);
                int x=6,z=5;
                for (int j=0;j<6;j++) {
                    int cx=1+(int)(11*noise(seed,2*j+3)),cz=1+(int)(9*noise(seed,2*j+4));
                    if (depth(cx,cz)>0) { x=cx; z=cz; break; }
                }
                return new Sheet(seed,(x-6+(noise(seed,20)-.5)*.55)*CELL,
                        (z-5+(noise(seed,21)-.5)*.55)*CELL,Math.cos(angle),Math.sin(angle),pulse);
            }

            void cloud(Vec3 center,Vec3 tint,double gain,Sheet sheet,boolean upgraded) {
                int alpha=(int)((upgraded?235:218)*gain);
                if (upgraded) tint=tint.multiply(.81,.83,.98);
                if (alpha==0) return;
                double top=center.y+6.7;
                for(int z=0;z<StormCloudBank.ROWS;z++) for(int x=0;x<StormCloudBank.COLS;x++) {
                    int layers=depth(x,z);
                    if (layers==0) continue;
                    double x0=center.x+(x-6.5)*CELL, z0=center.z+(z-5.5)*CELL;
                    double bottom=top-2*layers;
                    Vec3 a=new Vec3(x0,bottom,z0), b=a.add(CELL,0,0);
                    Vec3 c=b.add(0,0,CELL), d=a.add(0,0,CELL);
                    int underside=shade(tint,upgraded?.68-.084*layers:.78-.075*layers);
                    int cap=shade(tint,upgraded?.81:.92);
                    if (sheet!=null) {
                        underside=sheet.tint(underside,(x-6)*CELL,(z-5)*CELL);
                        cap=sheet.tint(cap,(x-6)*CELL,(z-5)*CELL);
                    }
                    quad(a,b,c,d,underside,alpha);
                    double h=top-bottom;
                    quad(a.add(0,h,0),d.add(0,h,0),c.add(0,h,0),b.add(0,h,0),cap,alpha);
                    edge(a,b,layers-depth(x,z-1),tint,.77,alpha,upgraded);
                    edge(b,c,layers-depth(x+1,z),tint,.84,alpha,upgraded);
                    edge(c,d,layers-depth(x,z+1),tint,.77,alpha,upgraded);
                    edge(d,a,layers-depth(x-1,z),tint,.84,alpha,upgraded);
                }
            }

            // Trace the visible skin rather than drawing deep inside opaque geometry.
            // Skip empty cells so a flash can never bridge a hole or jump into open sky.
            private Vec3 skin(Vec3 center,double x,double z) {
                int d=depth((int)Math.floor(x/CELL+6.5),(int)Math.floor(z/CELL+5.5));
                if (d==0) return null;
                double top=6.7;
                return center.add(x,camera.y>=center.y+top ? top+.16 : top-2*d-.18,z);
            }

            private void sheetArc(Vec3 center,Sheet s,double gain,boolean upgraded) {
                double amplitude=gain*s.pulse;
                double thickness=Mth.clamp(center.distanceTo(camera)/100,.68,2.35)*(upgraded?1.18:1);
                double length=19+noise(s.seed,30)*16;
                Vec3 prev=null;
                for (int i=0;i<=10;i++) {
                    double u=i/10.0, forward=(u-.5)*length;
                    double jag=(noise(s.seed,i+40)-.5)*5.6*Math.sin(Math.PI*u);
                    double x=s.x+s.dx*forward-s.dz*jag,z=s.z+s.dz*forward+s.dx*jag;
                    Vec3 next=skin(center,x,z);
                    if (prev!=null && next!=null) {
                        double midX=(prev.x+next.x)*.5-center.x,midZ=(prev.z+next.z)*.5-center.z;
                        if (skin(center,midX,midZ)!=null) {
                            line(prev,next,.58*thickness,upgraded?VIOLET:LILAC,(int)(175*amplitude));
                            line(prev,next,.22*thickness,upgraded?WHITE_BLUE:0xf2eeff,(int)(255*amplitude));
                        }
                    }
                    if (next!=null && (i==3 || i==7)) {
                        double side=i==3 ? 1 : -1;
                        Vec3 fork=skin(center,x+2*s.dx-side*2.8*s.dz,z+2*s.dz+side*2.8*s.dx);
                        Vec3 tip=skin(center,x+4*s.dx-side*5.7*s.dz,z+4*s.dz+side*5.7*s.dx);
                        if (fork!=null) {
                            line(next,fork,.24*thickness,0xdbd1ff,(int)(222*amplitude));
                            if (tip!=null) line(fork,tip,.15*thickness,LILAC,(int)(172*amplitude));
                        }
                    }
                    prev=next;
                }
            }

            private static int shade(Vec3 tint,double brightness) {
                return ((int)(255*tint.x*brightness)<<16) | ((int)(255*tint.y*brightness)<<8)
                        | (int)(255*tint.z*brightness);
            }

            private void edge(Vec3 a,Vec3 b,int layers,Vec3 tint,double brightness,int alpha,boolean upgraded) {
                if (layers<=0) return;
                if (!upgraded) {
                    quad(a,b,b.add(0,2*layers,0),a.add(0,2*layers,0),shade(tint,brightness),alpha);
                    return;
                }
                // Denser bottom and a distinct high shelf in the same native blocky silhouette.
                for (int shelf=0;shelf<layers*2;shelf++) {
                    double shade=brightness*(.62+.26*(shelf+1)/(layers*2d)+(shelf%2==0?0:.035));
                    Vec3 aa=a.add(0,shelf,0),bb=b.add(0,shelf,0);
                    quad(aa,bb,bb.add(0,1,0),aa.add(0,1,0),shade(tint,shade),alpha);
                }
            }

            private void quad(Vec3 a,Vec3 b,Vec3 c,Vec3 d,int rgb,int alpha) {
                point(a,rgb,alpha);point(b,rgb,alpha);point(c,rgb,alpha);point(d,rgb,alpha);
            }

            void mark(Vec3 p,double time,double remaining,boolean upgraded,boolean sparking) {
                double grow=smooth((WARN+1-remaining)/2.6);
                if (grow<.01 || remaining<-.6) return;
                double throb=.90+.10*Math.sin(time*1.21);
                int alpha=(int)(255*grow*throb);
                Vec3 center=p.add(0,.041,0);
                for(int side=0;side<6;side++) {
                    double base=side*TAU/6+.15;
                    for(int j=0;j<4;j++) {
                        double a=base+j*.19,b=base+(j+1)*.19;
                        ground(center,a,b,MARK_RADIUS,.13,0x4c3059,alpha);
                        ground(center,a,b,MARK_RADIUS,sparking?.112:upgraded?.095:.08,
                                sparking?(side%2==0?AMBER:HOT):upgraded?(side%2==0?VIOLET:ICE_BLUE):(side%2==0?LILAC:GOLD),alpha);
                    }
                    double angle=base+.38;
                    Vec3 outer=radial(center,angle,MARK_RADIUS-.11), inner=radial(center,angle+.09,MARK_RADIUS-.27);
                    flat(outer,inner,.030,GOLD,alpha);
                    // Short upright sparks keep the ground ring readable from a low viewing angle.
                    Vec3 knee=radial(center,angle+.07,MARK_RADIUS+.02).add(0,.29,0);
                    Vec3 tip=radial(center,angle-.03,MARK_RADIUS+.04).add(0,.49*throb,0);
                    line(outer,knee,.086,GOLD,alpha);
                    line(knee,tip,.057,PALE,alpha);
                }
                double pulse=.44+.70*Mth.clamp(remaining/WARN,0,1);
                for (int i=0;i<16;i++) {
                    double a=i*TAU/16,b=(i+1)*TAU/16;
                    ground(center.add(0,.008,0),a,b,pulse,.021,PALE,alpha*3/5);
                }
                for(int i=0;i<4;i++)
                    flat(radial(center,i*TAU/4,.13),radial(center,(i+1)*TAU/4,.13),.029,PALE,alpha);
            }

            private Vec3 radial(Vec3 center,double a,double r) {
                return center.add(Math.cos(a)*r,0,Math.sin(a)*r);
            }

            private void ground(Vec3 center,double a,double b,double r,double w,int rgb,int alpha) {
                point(radial(center,a,r-w),rgb,alpha/2);point(radial(center,b,r-w),rgb,alpha/2);
                point(radial(center,b,r+w),rgb,alpha);point(radial(center,a,r+w),rgb,alpha);
            }

            private void flat(Vec3 from,Vec3 to,double width,int color,int alpha) {
                Vec3 edge=UP.cross(to.subtract(from)).normalize().scale(width);
                point(from.subtract(edge),color,alpha);point(to.subtract(edge),color,alpha);
                point(to.add(edge),color,alpha);point(from.add(edge),color,alpha);
            }

            void strike(Flash flash,double age,boolean low) {
                if (age<0 || age>=FLASH_TICKS) return;
                Vec3 start=flash.start,end=flash.point.add(0,.035,0);
                double span=start.distanceTo(end);
                Vec3 axis=end.subtract(start).normalize(),x=axis.cross(UP).normalize();
                if (x.lengthSqr()<.01) x=new Vec3(1,0,0);
                Vec3 z=axis.cross(x);
                long seed=flash.key.owner*31123L+flash.key.castId*313L+flash.stamp*23+flash.branch*94591L;
                boolean upgraded=flash.upgraded, sparking=flash.sparking;
                double gain=Math.max(StormRightFx.Client.returnStroke(age),Math.pow(Mth.clamp(1-age/TRUNK_TICKS,0,1),1.16));
                if (span>.03 && gain>.009) {
                    int steps=Mth.clamp((int)(span/(low?7:5)),12,46);
                    Vec3 prev=start;
                    int filaments=sparking?(low?5:7):upgraded?(low?4:6):(low?2:3);
                    Vec3[] near=new Vec3[filaments];
                    java.util.Arrays.fill(near,start);
                    double phase=TAU*noise(seed,120);
                    double initialSpread=Math.min(sparking?8.3:upgraded?6.6:4.2,
                            span*(sparking?.104:upgraded?.077:.052));
                    for (int i=1;i<=steps;i++) {
                        double u=(double)i/steps;
                        double envelope=Math.sin(Math.PI*u)*smooth((1-u)*14);
                        Vec3 next=i==steps ? end : start.lerp(end,u)
                                .add(x.scale(initialSpread*envelope*(noise(seed,i)-.5)*2))
                                .add(z.scale(initialSpread*envelope*(noise(seed+81,i)-.5)*2));
                        Vec3 middle=prev.lerp(next,.5);
                        double view=Mth.clamp(middle.distanceTo(camera)/28,.87,4.3);
                        double light=gain*nearFade(middle);
                        double width=view*(.76+.29*noise(seed+31,i))*(.74+.26*envelope)
                                *(sparking?2.63:upgraded?1.78:1);

                        // Tight filaments braid around the true trunk, all converging on the one impact.
                        for (int branch=0;branch<filaments;branch++) {
                            double angle=phase+branch*TAU/(upgraded?filaments:3)+u*TAU*(2.0+.14*branch)
                                    +.60*(noise(seed+313+branch,i)-.5);
                            double spread=width*envelope*(.74+.42*noise(seed+19+branch,i));
                            Vec3 strand=next.add(x.scale(Math.cos(angle)*spread)).add(z.scale(Math.sin(angle)*spread));
                            line(near[branch],strand,.15*width,
                                    sparking?(branch%2==0?AMBER:HOT):upgraded?(branch%2==0?COBALT:VIOLET)
                                            :(branch==0?0x926aff:LILAC),(int)(186*light));
                            line(near[branch],strand,.055*width,
                                    sparking?(branch%2==0?HOT:SUN):upgraded?(branch%2==0?ICE_BLUE:WHITE_BLUE)
                                            :(branch==0?0xe2d8ff:GOLD),(int)(206*light));
                            near[branch]=strand;
                        }
                        line(prev,next,.57*width,sparking?0x98502f:upgraded?COBALT:0x7450d9,(int)(137*light));
                        line(prev,next,.30*width,sparking?AMBER:upgraded?VIOLET:LILAC,(int)(214*light));
                        line(prev,next,.163*width,sparking?HOT:upgraded?ICE_BLUE:GOLD,(int)(246*light));
                        line(prev,next,.083*width,sparking?SUN:upgraded?WHITE_BLUE:0xfffae8,(int)(255*light));

                        if (i>1 && i<steps-2 && i%(upgraded?(low?5:3):(low?6:4))==2 && next.distanceTo(end)>5) {
                            fork(next,x,z,axis,width,gain,span,next.distanceTo(end),seed,i,!low,upgraded,sparking);
                        }
                        prev=next;
                    }
                }
                impact(flash,end,seed,age,low);
            }

            private double nearFade(Vec3 point) {
                return smooth((point.distanceTo(camera)-.31)/.79);
            }

            private void fork(Vec3 root,Vec3 x,Vec3 z,Vec3 axis,double width,double gain,double span,
                              double remaining,long seed,int i,boolean split,boolean upgraded,boolean sparking) {
                double angle=noise(seed+953,i)*TAU;
                double extent=Math.min(Math.min(sparking?19:upgraded?16:12,span*(sparking?.18:upgraded?.15:.11)),remaining*.32)
                        *(.62+.38*noise(seed+51,i));
                Vec3 sideways=x.scale(Math.cos(angle)).add(z.scale(Math.sin(angle)));
                Vec3 angular=axis.cross(sideways);
                Vec3 a=root.add(sideways.scale(extent*.34)).add(axis.scale(extent*.28));
                Vec3 b=root.add(sideways.scale(extent*.71)).add(axis.scale(extent*.58))
                        .add(angular.scale(extent*(noise(seed+713,i)-.5)*.65));
                Vec3 c=root.add(sideways.scale(extent)).add(axis.scale(extent*.94));
                double light=gain*nearFade(root);
                int arc=sparking?AMBER:upgraded?VIOLET:LILAC, core=sparking?HOT:upgraded?ICE_BLUE:PALE;
                line(root,a,.24*width,arc,(int)(201*light));
                line(root,a,.084*width,core,(int)(229*light));
                line(a,b,.17*width,arc,(int)(178*light));
                line(a,b,.058*width,sparking?SUN:upgraded?WHITE_BLUE:0xe7dbff,(int)(206*light));
                line(b,c,.084*width,arc,(int)(143*light));
                if (split && (upgraded || (i&4)==0)) {
                    Vec3 d=b.add(angular.scale(extent*(noise(seed+593,i)<.5 ? -.42 : .42)))
                            .add(axis.scale(extent*.24));
                    line(b,d,.061*width,core,(int)(159*light));
                }
            }

            private void impact(Flash flash,Vec3 end,long seed,double age,boolean low) {
                double remaining=1-age/FLASH_TICKS;
                double clear=nearFade(end);
                double pop=Math.pow(Math.max(0,1-age/4.7),1.50)*clear;
                double spread=smooth((age+1)/9.0);
                if (pop>.009) {
                    double size=flash.sparking?1.26:flash.upgraded?1.08:1;
                    mistFlash(end.add(0,.25,0),size*(.58+.37*spread),
                            flash.sparking?AMBER:flash.upgraded?VIOLET:0xad81ff,(int)(172*pop));
                    mistFlash(end.add(0,.31,0),size*(.34+.21*spread),
                            flash.sparking?HOT:flash.upgraded?ICE_BLUE:GOLD,(int)(232*pop));
                    mistFlash(end.add(0,.35,0),size*(.20+.13*spread),
                            flash.sparking?SUN:flash.upgraded?WHITE_BLUE:PALE,(int)(252*pop));
                }

                Vec3 base=flash.floor;
                if (base!=null) {
                    // Shock ring and ground arcs follow the telegraph area. They are just light, not a second hit.
                    double radius=.30+.83*spread;
                    double halo=remaining*remaining*nearFade(base);
                    for (int i=0;i<24;i++) {
                        if (i%6==5) continue;
                        double a=i*TAU/24+.06,b=(i+1)*TAU/24+.06;
                        ground(base,a,b,radius,.085,0x845eff,(int)(178*halo));
                        ground(base.add(0,.013,0),a,b,radius,.036,i%2==0?GOLD:LILAC,(int)(242*halo));
                    }
                }

                Vec3 sparks=base==null ? end : base;
                int sparksCount=low ? 12 : 21;
                for (int i=0;i<sparksCount;i++) {
                    double angle=(i+.68*noise(seed+347,i))*TAU/sparksCount;
                    double extent=(.27+.83*noise(seed+283,i));
                    double r=extent*spread;
                    double initial=(.55+.85*noise(seed+621,i))*(.21+age*.129);
                    double rise=Math.max(0,initial-age*age*.013);
                    Vec3 tip=radial(sparks,angle,r).add(0,.09+rise,0);
                    Vec3 tail=radial(sparks,angle+.12,r*.69).add(0,.052+rise*.61,0);
                    int alpha=(int)(222*remaining*remaining*nearFade(tip));
                    line(tail,tip,i%3==0?.075:.045,i%3==0?0x8a60ef:i%2==0?GOLD:PALE,alpha);
                    if (base!=null && i%3==0) {
                        Vec3 inner=radial(base,angle-.10,r*.27).add(0,.015,0);
                        Vec3 elbow=radial(base,angle+.17,r*.62).add(0,.022,0);
                        Vec3 outer=radial(base,angle-.02,r).add(0,.025,0);
                        line(inner,elbow,.064,LILAC,alpha);
                        line(elbow,outer,.049,0xe8dcff,alpha);
                    }
                }
            }

            private void mistFlash(Vec3 center,double radius,int rgb,int alpha) {
                Vec3 forward=camera.subtract(center).normalize();
                Vec3 right=forward.cross(UP).normalize();
                if (right.lengthSqr()<.01) right=new Vec3(1,0,0);
                Vec3 up=right.cross(forward).normalize();
                if (up.lengthSqr()<.01) up=UP;
                for (int i=0;i<8;i++) {
                    double a=i*TAU/8,b=(i+1)*TAU/8;
                    Vec3 p=center.add(right.scale(radius*Math.cos(a))).add(up.scale(radius*Math.sin(a)));
                    Vec3 q=center.add(right.scale(radius*Math.cos(b))).add(up.scale(radius*Math.sin(b)));
                    point(center,rgb,alpha); point(p,rgb,0); point(q,rgb,0); point(center,rgb,alpha);
                }
            }

            private void line(Vec3 a,Vec3 b,double width,int color,int alpha) {
                if (alpha<=0 || a.distanceToSqr(b)<.000002) return;
                Vec3 edge=b.subtract(a).cross(a.add(b).scale(.5).subtract(camera)).normalize().scale(width);
                point(a.subtract(edge),color,0);point(b.subtract(edge),color,0);
                point(b,color,alpha);point(a,color,alpha);
                point(a,color,alpha);point(b,color,alpha);
                point(b.add(edge),color,0);point(a.add(edge),color,0);
            }

            private void point(Vec3 p,int color,int alpha) {
                count[0]++;
                Vec3 v=p.subtract(camera);
                // AFTER_WEATHER draws over vanilla clouds with the camera rotation already applied.
                out.vertex(v.x,v.y,v.z)
                        .color(color>>16&255,color>>8&255,color&255,Mth.clamp(alpha,0,255)).endVertex();
            }
        }

        private static final class CloudMaterial extends RenderType {
            private CloudMaterial() {
                super("storm_rolling_cloud_base",DefaultVertexFormat.POSITION_COLOR,VertexFormat.Mode.QUADS,
                        256,false,false,()->{},()->{});
            }

            static RenderType type() {
                return create("xgeneration_storm_rolling_cloud",DefaultVertexFormat.POSITION_COLOR,
                        VertexFormat.Mode.QUADS,32768,false,true,CompositeState.builder()
                                .setShaderState(new ShaderStateShard(GameRenderer::getPositionColorShader))
                                .setTransparencyState(TRANSLUCENT_TRANSPARENCY).setCullState(NO_CULL)
                                .setDepthTestState(LEQUAL_DEPTH_TEST)
                                .createCompositeState(false));
            }
        }
    }
}
