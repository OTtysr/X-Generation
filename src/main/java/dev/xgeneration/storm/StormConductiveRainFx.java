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
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/** Server-authored compact rain cloud, rainfall and accepted electrical paths. */
final class StormConductiveRainFx {
    private static final int FIELD=0, ARC=1, WATER=2, FLOOR=3, MAX_PATH=7;
    private static final double VIEW=56;
    private static final double RADIUS=StormConductiveRain.RADIUS, HEIGHT=StormConductiveRain.HEIGHT;
    private static final double PATCH_DEPTH=StormConductiveGround.PATCH_DEPTH;
    private static SimpleChannel channel;

    private StormConductiveRainFx() {}

    static void register(SimpleChannel net) {
        if (channel!=null) return;
        channel=net;
        net.registerMessage(7,Cue.class,Cue::write,Cue::read,(cue,context)->{
            var ctx=context.get();
            if (cue.valid()) ctx.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->Client.accept(cue)));
            ctx.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    static void emit(ServerLevel level,int owner,long castId,Vec3 anchor,int remaining,Vec3 cloudCenter,boolean hail) {
        send(level,new Cue(level.dimension().location(),owner,castId,anchor,FIELD,remaining,cloudCenter,null,null,null,hail));
    }

    static void chain(ServerLevel level,int owner,long castId,Vec3 anchor,Vec3 from,Vec3 to) {
        send(level,new Cue(level.dimension().location(),owner,castId,anchor,ARC,0,null,from,to,null,false));
    }

    static void waterChain(ServerLevel level,int owner,long castId,Vec3 anchor,Vec3[] connectedPath) {
        if (connectedPath==null || connectedPath.length<1 || connectedPath.length>MAX_PATH) return;
        send(level,new Cue(level.dimension().location(),owner,castId,anchor,WATER,0,null,null,null,connectedPath.clone(),false));
    }

    static void floorChain(ServerLevel level,int owner,long castId,Vec3 anchor,Vec3[] path) {
        if (path==null || path.length<1 || path.length>MAX_PATH) return;
        send(level,new Cue(level.dimension().location(),owner,castId,anchor,FLOOR,0,null,null,null,path.clone(),false));
    }

    private static void send(ServerLevel level,Cue cue) {
        if (channel==null || !cue.valid()) return;
        Vec3 a=cue.anchor;
        channel.send(PacketDistributor.NEAR.with(()->new PacketDistributor.TargetPoint(
                a.x,a.y,a.z,VIEW,level.dimension())),cue);
    }

    private record Cue(ResourceLocation dimension,int owner,long id,Vec3 anchor,int kind,int remaining,
                       Vec3 cloud,Vec3 from,Vec3 to,Vec3[] path,boolean hail) {
        private void write(FriendlyByteBuf buf) {
            buf.writeResourceLocation(dimension);
            buf.writeVarInt(owner); buf.writeVarLong(id);
            writeVec(buf,anchor);
            buf.writeByte(kind);
            if (kind==FIELD) { buf.writeVarInt(remaining);writeVec(buf,cloud);buf.writeBoolean(hail); }
            else if (kind==ARC) { writeVec(buf,from); writeVec(buf,to); }
            else {
                buf.writeByte(path.length);
                for (Vec3 point:path) writeVec(buf,point);
            }
        }

        private static Cue read(FriendlyByteBuf buf) {
            var dimension=buf.readResourceLocation();
            int owner=buf.readVarInt(); long id=buf.readVarLong();
            Vec3 anchor=readVec(buf);
            int kind=buf.readUnsignedByte();
            if (kind==FIELD) return new Cue(dimension,owner,id,anchor,kind,buf.readVarInt(),readVec(buf),
                    null,null,null,buf.readBoolean());
            if (kind==ARC) return new Cue(dimension,owner,id,anchor,kind,0,null,readVec(buf),readVec(buf),null,false);
            if (kind==WATER || kind==FLOOR) {
                int n=buf.readUnsignedByte();
                if (n>MAX_PATH || n<1) return new Cue(dimension,owner,id,anchor,kind,0,null,null,null,null,false);
                var path=new Vec3[n];
                for (int i=0;i<n;i++) path[i]=readVec(buf);
                return new Cue(dimension,owner,id,anchor,kind,0,null,null,null,path,false);
            }
            return new Cue(dimension,owner,id,anchor,kind,0,null,null,null,null,false);
        }

        private boolean valid() {
            if (owner<0 || id<0 || !finite(anchor)) return false;
            if (kind==FIELD) {
                if (remaining<0 || remaining>StormConductiveRain.LIFE || !finite(cloud)) return false;
                double offset=cloud.y-anchor.y;
                return horizontal(cloud,anchor)<=RADIUS*RADIUS+.002
                        && offset>=StormConductiveRain.CLOUD_MIN_RISE-.002
                        && offset<=StormConductiveRain.CLOUD_MAX_RISE+.002;
            }
            if (kind==WATER || kind==FLOOR) {
                if (path==null || path.length<1 || path.length>MAX_PATH) return false;
                for (int i=0;i<path.length;i++) {
                    if (!finite(path[i]) || path[i].distanceToSqr(anchor)>32*32
                            || kind==FLOOR && !nearAnchor(anchor,path[i])
                            || i>0 && path[i].distanceToSqr(path[i-1])>3.2*3.2) return false;
                }
                return true;
            }
            return kind==ARC && nearAnchor(anchor,from) && nearAnchor(anchor,to)
                    && from.distanceToSqr(to)<=Math.pow(2*RADIUS+3,2);
        }
    }

    private static double horizontal(Vec3 a,Vec3 b) {
        double x=a.x-b.x,z=a.z-b.z;
        return x*x+z*z;
    }

    private static boolean nearAnchor(Vec3 a,Vec3 b) {
        if (!finite(b)) return false;
        double x=b.x-a.x,z=b.z-a.z;
        return x*x+z*z<=(RADIUS+1.75)*(RADIUS+1.75) && b.y>=a.y-1.25 && b.y<=a.y+HEIGHT+4;
    }

    private static boolean finite(Vec3 v) {
        return v!=null && Double.isFinite(v.x) && Double.isFinite(v.y) && Double.isFinite(v.z)
                && Math.abs(v.x)<=30_000_000 && Math.abs(v.z)<=30_000_000 && Math.abs(v.y)<=4096;
    }

    private static Vec3 readVec(FriendlyByteBuf in) { return new Vec3(in.readDouble(),in.readDouble(),in.readDouble()); }
    private static void writeVec(FriendlyByteBuf out,Vec3 v) { out.writeDouble(v.x).writeDouble(v.y).writeDouble(v.z); }

    @Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
    public static final class Client {
        private static final int MAX_FIELDS=24, MAX_DRAW=4, MAX_ARCS=24, FLASH=7, STREAMS=186;
        private static final int
                MAX_SURGES=20, WATER_FLASH=8, FLOOR_FLASH=9, WET_FADE=22, MAX_PATCHES=116;
        private static final int SNAPSHOT_LEASE=36; // 20-tick renewals plus a short jitter allowance.
        private static final int CLOUD_TILES=15, CLOUD_HALF=CLOUD_TILES/2;
        private static final double CLOUD_CELL=1.12;
        private static final double TAU=Math.PI*2, ANGLE=2.399963229728653;
        private static final Vec3 UP=new Vec3(0,1,0), RIGHT=new Vec3(1,0,0);
        private static final RenderType RAIN=RainMaterial.type();
        private static final MultiBufferSource.BufferSource BUFFER=MultiBufferSource.immediate(new BufferBuilder(24576));
        private static final Map<Integer,Field> FIELDS=new HashMap<>();
        private static final Map<Integer,Damp> WET=new HashMap<>();
        private static final ArrayDeque<Chain> BOLTS=new ArrayDeque<>();
        private static final ArrayDeque<Surge> SURGES=new ArrayDeque<>();
        private static final ArrayDeque<FloorArc> GROUND_ARCS=new ArrayDeque<>();
        private static ClientLevel world;

        private record Drop(Vec3 source,Vec3 landing,double seed,double edge,boolean impact) {}
        private record Canopy(double[] tops,long seed) {
            double top(int x,int z) {
                if (x < -CLOUD_HALF || x>CLOUD_HALF || z < -CLOUD_HALF || z>CLOUD_HALF) return 0;
                return tops[(z+CLOUD_HALF)*CLOUD_TILES+x+CLOUD_HALF];
            }
        }
        private record WetPatch(BlockPos block,BlockState state,double x0,double x1,double z0,double z1,
                                double y,double strength,long seed) {}
        private record Sample(Drop[] drops,WetPatch[] patches) {}
        private record Damp(WetPatch[] patches,long end,double gain) {}
        private record Field(int owner,long id,Vec3 anchor,long birth,long end,long lease,Drop[] drops,WetPatch[] patches,
                             Vec3 cloud,Canopy canopy,boolean hail) {}
        private record Chain(int owner,long id,long tick,Vec3 from,Vec3 to) {}
        private record Surge(int owner,long id,long tick,Vec3 entry,Vec3 target,Vec3[] surface,boolean[] bridges) {}
        private record FloorArc(int owner,long id,long tick,Vec3 entry,Vec3 target,Vec3[] steps,Vec3[] lips) {}

        private static void useLevel(ClientLevel level) {
            if (world==level) return;
            world=level;
            FIELDS.clear();
            WET.clear();
            BOLTS.clear();
            SURGES.clear();
            GROUND_ARCS.clear();
        }

        private static void accept(Cue cue) {
            var mc=Minecraft.getInstance();
            useLevel(mc.level);
            if (world==null || mc.player==null || !world.dimension().location().equals(cue.dimension)) return;
            Field old=FIELDS.get(cue.owner);
            if (cue.kind==FIELD && cue.remaining==0) {
                if (old!=null && old.id==cue.id) {
                    stashDamp(old,world.getGameTime());
                    FIELDS.remove(cue.owner);
                }
                return;
            }
            if (mc.player.distanceToSqr(cue.anchor)>(VIEW+4)*(VIEW+4)
                    || !world.hasChunkAt(BlockPos.containing(cue.anchor))) return;
            long now=world.getGameTime();
            if (cue.kind==WATER) {
                acceptWater(cue,now);
                return;
            }
            if (cue.kind==FLOOR) {
                acceptFloor(cue,now,mc.player);
                return;
            }
            if (cue.kind==ARC) {
                for (Chain bolt:BOLTS) {
                    if (bolt.owner==cue.owner && bolt.id==cue.id && now-bolt.tick<2
                            && bolt.from.distanceToSqr(cue.from)<.008 && bolt.to.distanceToSqr(cue.to)<.008) return;
                }
                while (BOLTS.size()>=MAX_ARCS) BOLTS.removeFirst();
                BOLTS.addLast(new Chain(cue.owner,cue.id,now,cue.from,cue.to));
                return;
            }
            if (old!=null && old.id>cue.id || old==null && FIELDS.size()>=MAX_FIELDS) return;
            long end=now+cue.remaining, lease=Math.min(end,now+SNAPSHOT_LEASE);
            if (old!=null && old.id==cue.id) {
                FIELDS.put(cue.owner,new Field(old.owner,old.id,old.anchor,old.birth,end,lease,old.drops,old.patches,
                        old.cloud,old.canopy,old.hail));
                return;
            }
            long birth=now-(StormConductiveRain.LIFE-cue.remaining);
            long seed=cue.id+cue.owner*313L;
            Canopy canopy=seedCanopy(seed);
            Sample sample=seedDrops(cue.anchor,cue.cloud,canopy,seed,mc.player,cue.hail);
            FIELDS.put(cue.owner,new Field(cue.owner,cue.id,cue.anchor,birth,end,lease,sample.drops,sample.patches,
                    cue.cloud,canopy,cue.hail));
            WET.remove(cue.owner);
        }

        static Vec3 slingSource(ClientLevel scene,int owner,Vec3 eye,double now) {
            if (scene==null || world!=scene || !finite(eye)) return null;
            Field active=FIELDS.get(owner);
            return active!=null && now>=active.birth && now<Math.min(active.end,active.lease)
                    && Math.abs(eye.y-active.anchor.y)<=StormConductiveRain.WIND_EYE_ELEVATION
                    && horizontal(eye,active.anchor)<=RADIUS*RADIUS ? active.anchor : null;
        }

        private static void stashDamp(Field field,long now) {
            if (field.patches.length==0 || now-field.birth<4 || now>field.lease
                    || !WET.containsKey(field.owner) && WET.size()>=MAX_FIELDS) return;
            WET.put(field.owner,new Damp(field.patches,now+WET_FADE,smooth((now-field.birth)/21)));
        }

        private static Canopy seedCanopy(long seed) {
            double[] tops=new double[CLOUD_TILES*CLOUD_TILES];
            double angle=TAU*noise(seed,475);
            for (int z=-CLOUD_HALF;z<=CLOUD_HALF;z++) for (int x=-CLOUD_HALF;x<=CLOUD_HALF;x++) {
                double d=Math.hypot(x*.98,z*1.04), a=Math.atan2(z,x);
                double border=6.93+.48*Math.sin(a*3+angle)+.34*Math.cos(a*5-angle*.69);
                if (d>border) continue;
                double shape=smooth(1-d/border);
                shape+=.28*Math.exp(-.115*((x+2)*(x+2)+(z-2)*(z-2)));
                shape+=.22*Math.exp(-.161*((x-3)*(x-3)+(z+1)*(z+1)));
                double variation=.16*(noise(seed,746+(z+7)/2*8+(x+7)/2)-.5);
                tops[(z+CLOUD_HALF)*CLOUD_TILES+x+CLOUD_HALF]=1.12+.56*Math.floor(1.2+5.2*shape+variation);
            }
            return new Canopy(tops,seed);
        }

        private static Sample seedDrops(Vec3 anchor,Vec3 cloud,Canopy canopy,long seed,Entity viewer,boolean hail) {
            // Sample a fixed set of loaded columns once, not a terrain ray for every drop on every frame.
            Drop[] drops=new Drop[STREAMS];
            var patches=new ArrayList<WetPatch>();
            var touched=new java.util.HashSet<BlockPos>();
            double turn=TAU*noise(seed,2);
            for (int i=0;i<drops.length;i++) {
                double r=(RADIUS-.16)*Math.sqrt((i+.32+.42*noise(seed,i+599))/STREAMS);
                double a=turn+i*ANGLE+.30*(noise(seed,4*i+71)-.5);
                double x=anchor.x+r*Math.cos(a),z=anchor.z+r*Math.sin(a);
                Vec3 top=new Vec3(x,anchor.y+HEIGHT,z),base=new Vec3(x,anchor.y-PATCH_DEPTH,z);
                if (!world.hasChunkAt(BlockPos.containing(top))) continue;
                var ground=world.clip(new ClipContext(top,base,ClipContext.Block.COLLIDER,ClipContext.Fluid.ANY,viewer));
                boolean contact=ground.getType()==HitResult.Type.BLOCK && ground.getDirection()==Direction.UP && !ground.isInside();
                double floor=contact ? Math.max(anchor.y-PATCH_DEPTH,ground.getLocation().y+.046) : anchor.y+.03;
                boolean wetColumn=(ground.getType()!=HitResult.Type.BLOCK || contact) && floor<top.y-.45;
                double dx=(x-anchor.x)*.79,dz=(z-anchor.z)*.79;
                int tx=Mth.floor(dx/CLOUD_CELL+.5),tz=Mth.floor(dz/CLOUD_CELL+.5);
                if (canopy.top(tx,tz)<=0) continue;
                Vec3 source=cloud.add(dx,-.028,dz);
                // Even when the mechanical probe starts in a roof, rain above it can
                // still visibly hit that roof; the pre-existing wet floor remains filtered.
                Vec3 original=wetColumn ? new Vec3(x,floor,z) : base;
                if (!columnsLoaded(source,original)) continue;
                var obstruction=world.clip(new ClipContext(source,original,ClipContext.Block.COLLIDER,
                        ClipContext.Fluid.ANY,viewer));
                if (obstruction.isInside()) continue;
                boolean clipped=obstruction.getType()==HitResult.Type.BLOCK;
                Vec3 landing=clipped ? obstruction.getLocation().lerp(source,.003) : original;
                if (source.y-landing.y<.28) continue;
                boolean hitSurface=clipped ? obstruction.getDirection()==Direction.UP : contact && wetColumn;
                drops[i]=new Drop(source,landing,noise(seed,i+141),1-.57*smooth((r-(RADIUS-1.6))/1.6),
                        hitSurface && landing.y>=anchor.y-PATCH_DEPTH && i%(hail?4:6)==0);
                // Preserve the historical wet footprint, but do not create puddles below higher roofing.
                boolean reachesWetFloor=!clipped || landing.distanceToSqr(original)<.06*.06;
                if (wetColumn && contact && reachesWetFloor && patches.size()<MAX_PATCHES && ground.getLocation().y>=anchor.y-PATCH_DEPTH
                        && !touched.contains(ground.getBlockPos())) {
                    WetPatch wet=patch(ground,viewer,r,seed+6079L*i);
                    if (wet!=null) {
                        touched.add(wet.block);
                        patches.add(wet);
                    }
                }
            }
            return new Sample(drops,patches.toArray(WetPatch[]::new));
        }

        private static boolean columnsLoaded(Vec3 from,Vec3 to) {
            BlockPos a=BlockPos.containing(from),b=BlockPos.containing(to);
            if (!world.getWorldBorder().isWithinBounds(a) || !world.getWorldBorder().isWithinBounds(b)) return false;
            for (int x=Math.min(a.getX(),b.getX())>>4;x<=Math.max(a.getX(),b.getX())>>4;x++)
                for (int z=Math.min(a.getZ(),b.getZ())>>4;z<=Math.max(a.getZ(),b.getZ())>>4;z++)
                    if (!world.getChunkSource().hasChunk(x,z)) return false;
            return true;
        }

        private static WetPatch patch(BlockHitResult floor,Entity viewer,double r,long seed) {
            BlockPos block=floor.getBlockPos().immutable();
            BlockState state=world.getBlockState(block);
            if (!state.getFluidState().isEmpty()) return null;
            Vec3 contact=floor.getLocation();
            double room=(RADIUS-r-.025)*.7071;
            if (room<.10) return null;
            for (var shape:state.getCollisionShape(world,block,
                    net.minecraft.world.phys.shapes.CollisionContext.of(viewer)).toAabbs()) {
                if (Math.abs(block.getY()+shape.maxY-contact.y)>.012
                        || contact.x<block.getX()+shape.minX-.005 || contact.x>block.getX()+shape.maxX+.005
                        || contact.z<block.getZ()+shape.minZ-.005 || contact.z>block.getZ()+shape.maxZ+.005) continue;
                double reach=Math.min(room,.44+.38*noise(seed,3));
                double x0=Math.max(contact.x-reach,block.getX()+shape.minX+.018);
                double x1=Math.min(contact.x+reach,block.getX()+shape.maxX-.018);
                double z0=Math.max(contact.z-reach,block.getZ()+shape.minZ+.018);
                double z1=Math.min(contact.z+reach,block.getZ()+shape.maxZ-.018);
                if (x1-x0<.15 || z1-z0<.15) continue;
                return new WetPatch(block,state,x0,x1,z0,z1,contact.y+.021,.72+.28*noise(seed,17),seed);
            }
            return null;
        }

        private static void acceptFloor(Cue cue,long now,Entity viewer) {
            Vec3 first=cue.path[0],last=cue.path[cue.path.length-1];
            for (FloorArc active:GROUND_ARCS) {
                if (active.owner==cue.owner && active.id==cue.id && now-active.tick<2
                        && active.entry.distanceToSqr(first)<.008 && active.target.distanceToSqr(last)<.008) return;
            }
            long seed=cue.id*48611L+cue.owner*137L+now*8039L;
            var trace=new ArrayList<Vec3>();
            trace.add(exposedFloor(cue.anchor,first,viewer));
            for (int i=1;i<cue.path.length;i++) {
                Vec3 from=cue.path[i-1],to=cue.path[i];
                int n=Mth.clamp((int)Math.ceil(from.distanceTo(to)*3.4),2,7);
                Vec3 side=to.subtract(from).cross(UP).normalize();
                for (int j=1;j<=n;j++) {
                    double t=j/(double)n;
                    Vec3 p=j==n ? to : from.lerp(to,t).add(side.scale(
                            (noise(seed,i*16+j)-.5)*.17*Math.sin(Math.PI*t)));
                    trace.add(exposedFloor(cue.anchor,p,viewer));
                }
            }
            if (trace.stream().noneMatch(java.util.Objects::nonNull)) return;
            Vec3[] steps=trace.toArray(Vec3[]::new), lips=new Vec3[steps.length];
            for (int i=1;i<steps.length;i++) {
                Vec3 a=steps[i-1],b=steps[i];
                if (a==null || b==null) continue;
                double height=Math.abs(a.y-b.y);
                if (height>.105 && height<=.551)
                    lips[i]=ledgeFoot(cue.anchor,a.y<b.y?a:b,a.y<b.y?b:a,viewer);
            }
            while (GROUND_ARCS.size()>=MAX_SURGES) GROUND_ARCS.removeFirst();
            GROUND_ARCS.addLast(new FloorArc(cue.owner,cue.id,now,first,last,steps,lips));
        }

        private static Vec3 ledgeFoot(Vec3 anchor,Vec3 low,Vec3 high,Entity viewer) {
            // Find where a slab/step actually changes height; put the riser just outside its side.
            double left=0,right=1;
            for (int i=0;i<5;i++) {
                double middle=(left+right)*.5;
                Vec3 p=exposedFloor(anchor,low.lerp(high,middle),viewer);
                if (p==null) return null;
                if (p.y>(low.y+high.y)*.5) right=middle;
                else left=middle;
            }
            double inset=.028/Math.max(.04,Math.hypot(high.x-low.x,high.z-low.z));
            Vec3 foot=low.lerp(high,Math.max(0,left-inset));
            return new Vec3(foot.x,low.y,foot.z);
        }

        private static Vec3 exposedFloor(Vec3 anchor,Vec3 sample,Entity viewer) {
            double x=sample.x-anchor.x,z=sample.z-anchor.z;
            if (x*x+z*z>RADIUS*RADIUS) return null;
            Vec3 top=new Vec3(sample.x,anchor.y+HEIGHT,sample.z);
            Vec3 bottom=new Vec3(sample.x,anchor.y-PATCH_DEPTH,sample.z);
            if (!world.hasChunkAt(BlockPos.containing(top))) return null;
            var hit=world.clip(new ClipContext(top,bottom,ClipContext.Block.COLLIDER,ClipContext.Fluid.ANY,viewer));
            if (hit.getType()!=HitResult.Type.BLOCK || hit.getDirection()!=Direction.UP || hit.isInside()
                    || !world.getFluidState(hit.getBlockPos()).isEmpty()
                    || hit.getLocation().y<anchor.y-PATCH_DEPTH || hit.getLocation().y+.046>=top.y-.45
                    || Math.abs(hit.getLocation().y+.045-sample.y)>.58) return null;
            return hit.getLocation().add(0,.065,0);
        }

        private static void acceptWater(Cue cue,long now) {
            Vec3 first=cue.path[0],last=cue.path[cue.path.length-1];
            for (Surge surge:SURGES) {
                if (surge.owner==cue.owner && surge.id==cue.id && now-surge.tick<2
                        && surge.entry.distanceToSqr(first)<.008 && surge.target.distanceToSqr(last)<.008) return;
            }
            var surface=new Vec3[cue.path.length];
            var bridges=new boolean[surface.length];
            boolean visible=false;
            for (int i=0;i<surface.length;i++) {
                surface[i]=waterSurface(cue.path[i]);
                visible|=surface[i]!=null;
                if (i>0 && surface[i-1]!=null && surface[i]!=null) bridges[i]=waterBridge(surface[i-1],surface[i]);
            }
            if (!visible) return;
            while (SURGES.size()>=MAX_SURGES) SURGES.removeFirst();
            SURGES.addLast(new Surge(cue.owner,cue.id,now,first,last,surface,bridges));
        }

        private static Vec3 waterSurface(Vec3 sample) {
            BlockPos cell=BlockPos.containing(sample);
            if (!world.hasChunkAt(cell)) return null;
            for (int i=0;i<=10;i++,cell=cell.above()) {
                var f=world.getFluidState(cell);
                if (!f.is(FluidTags.WATER)) return null;
                if (!world.getFluidState(cell.above()).is(FluidTags.WATER))
                    return new Vec3(sample.x,cell.getY()+f.getHeight(world,cell)+.025,sample.z);
            }
            return null;
        }

        private static boolean waterBridge(Vec3 a,Vec3 b) {
            if (Math.abs(a.y-b.y)>.48 || a.distanceToSqr(b)>2.7) return false;
            for (int i=1;i<5;i++) {
                BlockPos at=BlockPos.containing(a.lerp(b,i/5d).add(0,-.12,0));
                if (!world.hasChunkAt(at) || !world.getFluidState(at).is(FluidTags.WATER)) return false;
            }
            return true;
        }

        @SubscribeEvent
        public static void tick(TickEvent.ClientTickEvent event) {
            if (event.phase!=TickEvent.Phase.END) return;
            useLevel(Minecraft.getInstance().level);
            if (world==null) return;
            long t=world.getGameTime();
            FIELDS.values().removeIf(field->{
                if (!world.hasChunkAt(BlockPos.containing(field.anchor))) return true;
                if (t<field.lease) return false;
                if (t>=field.end) stashDamp(field,t);
                return true;
            });
            WET.values().removeIf(damp->t>=damp.end);
            BOLTS.removeIf(arc->t-arc.tick>=FLASH);
            SURGES.removeIf(surge->t-surge.tick>=WATER_FLASH);
            GROUND_ARCS.removeIf(arc->t-arc.tick>=FLOOR_FLASH);
        }

        @SubscribeEvent
        public static void logout(ClientPlayerNetworkEvent.LoggingOut ignored) { useLevel(null); }

        @SubscribeEvent
        public static void renderConductiveRain(RenderLevelStageEvent event) {
            if (event.getStage()!=RenderLevelStageEvent.Stage.AFTER_WEATHER || ShaderCompat.shadowPass()) return;
            var mc=Minecraft.getInstance();
            useLevel(mc.level);
            if (world==null || mc.player==null
                    || FIELDS.isEmpty() && WET.isEmpty() && BOLTS.isEmpty() && SURGES.isEmpty() && GROUND_ARCS.isEmpty()) return;
            double now=world.getGameTime()+event.getPartialTick();
            Vec3 camera=event.getCamera().getPosition();
            var zones=new ArrayList<>(FIELDS.values());
            zones.sort(Comparator.comparingDouble(field->field.anchor.distanceToSqr(camera)));
            var passMaterial = ShaderCompat.lightType(RAIN);
            Draw draw=new Draw(ShaderCompat.lightBuffer(BUFFER, passMaterial),camera);
            try {
                for (int i=0;i<Math.min(MAX_DRAW,zones.size());i++) {
                    Field f=zones.get(i);
                    if (now>=f.lease) continue;
                    double fade=smooth((f.end-now)/9)*smooth((now-f.birth+1)/7)*smooth((VIEW-f.anchor.distanceTo(camera))/11);
                    if (fade>.008) {
                        draw.canopy(f,fade);
                        double wet=smooth((now-f.birth)/21)*smooth((25-f.anchor.distanceTo(camera))/6);
                        if (wet>.009) draw.patches(f.patches,wet,now);
                        draw.field(f,now-f.birth,fade);
                    }
                }
                int extras=MAX_DRAW-Math.min(MAX_DRAW,zones.size());
                if (extras>0 && !WET.isEmpty()) {
                    var damp=new ArrayList<>(WET.values());
                    damp.sort(Comparator.comparingDouble(field->camera.distanceToSqr(patchCenter(field.patches[0]))));
                    for (int i=0;i<Math.min(extras,damp.size());i++) {
                        Damp wet=damp.get(i);
                        draw.patches(wet.patches,wet.gain*smooth((wet.end-now)/WET_FADE),now);
                    }
                }
                for (FloorArc arc:GROUND_ARCS) {
                    if (arc.entry.distanceToSqr(camera)<VIEW*VIEW) draw.floor(arc,now-arc.tick);
                }
                for (Surge surge:SURGES) {
                    if (surge.entry.distanceToSqr(camera)<VIEW*VIEW) draw.water(surge,now-surge.tick);
                }
                for (Chain bolt:BOLTS) {
                    if (bolt.from.distanceToSqr(camera)<VIEW*VIEW || bolt.to.distanceToSqr(camera)<VIEW*VIEW)
                        draw.arc(bolt,now-bolt.tick);
                }
            } finally { BUFFER.endBatch(passMaterial); }
        }

        private static double smooth(double t) { double u=Mth.clamp(t,0,1); return u*u*(3-2*u); }

        private static double noise(long seed,int i) {
            long s=seed+i*0x9E3779B97F4A7C15L;
            s=(s^(s>>>30))*0xBF58476D1CE4E5B9L;
            s=(s^(s>>>27))*0x94D049BB133111EBL;
            return ((s^(s>>>31))>>>11)*0x1.0p-53;
        }

        private static Vec3 patchCenter(WetPatch p) {
            return new Vec3((p.x0+p.x1)*.5,p.y,(p.z0+p.z1)*.5);
        }

        private record Draw(VertexConsumer out,Vec3 camera) {
            // (0) bare ground, (1) damp edge, (2) shallow water, (3) silvered water.
            // Rotated masks keep the water look blocky without repeating a circular puddle sprite.
            private static final String[][] PUDDLES={
                    {"01100","12311","13221","12210","01100"},
                    {"00110","01231","12321","12210","01100"},
                    {"01100","12210","13321","01221","00110"},
                    {"00010","01221","12331","11220","01100"}
            };

            private void patches(WetPatch[] patches,double gain,double time) {
                if (gain<.01) return;
                for (WetPatch patch:patches) {
                    if (camera.y<patch.y+.020 || !world.hasChunkAt(patch.block)
                            || world.getBlockState(patch.block)!=patch.state) continue;
                    Vec3 center=patchCenter(patch);
                    double distance=camera.distanceTo(center);
                    double fade=gain*patch.strength*smooth((21-distance)/6);
                    if (fade<.012) continue;
                    String[] mask=PUDDLES[(int)(noise(patch.seed,15)*PUDDLES.length)];
                    int turn=(int)(4*noise(patch.seed,16));
                    double fresnel=1-Mth.clamp((camera.y-patch.y)/Math.max(.2,distance),0,1);
                    fresnel=.33+.67*fresnel*fresnel;
                    double gleam=.75+.25*Math.sin(time*.116+noise(patch.seed,68)*TAU);
                    for (int z=0;z<5;z++) for (int x=0;x<5;x++) {
                        int u=turn==0 ? x : turn==1 ? 4-z : turn==2 ? 4-x : z;
                        int v=turn==0 ? z : turn==1 ? x : turn==2 ? 4-z : 4-x;
                        int depth=mask[v].charAt(u)-'0';
                        if (depth==0) continue;
                        double x0=Mth.lerp(x/5d,patch.x0,patch.x1),x1=Mth.lerp((x+1)/5d,patch.x0,patch.x1);
                        double z0=Mth.lerp(z/5d,patch.z0,patch.z1),z1=Mth.lerp((z+1)/5d,patch.z0,patch.z1);
                        double tone=noise(patch.seed,x+5*z+84);
                        if (depth==1) {
                            // Dark substrate is irregular and lower-alpha than the central shallow water.
                            wetTile(x0,x1,z0,z1,patch.y,0x293842,fade*(.19+.15*tone));
                        } else {
                            wetTile(x0,x1,z0,z1,patch.y,depth==3 ? 0x6f9aa9 : 0x4d788a,
                                    fade*(.43+.16*fresnel+.065*tone));
                            if (depth==3) {
                                double lift=patch.y+.004, low=z0+(z1-z0)*(.19+.16*tone);
                                wetTile(x0+.08*(x1-x0),x1-.05*(x1-x0),low,
                                        low+(z1-z0)*.24,lift,0xdcf2f4,
                                        fade*(.28+.39*fresnel)*gleam);
                            }
                        }
                    }
                }
            }

            private void wetTile(double x0,double x1,double z0,double z1,double y,int color,double alpha) {
                point(new Vec3(x0,y,z0),color,alpha*.81);
                point(new Vec3(x1,y,z0),color,alpha);
                point(new Vec3(x1,y,z1),color,alpha*.95);
                point(new Vec3(x0,y,z1),color,alpha*.79);
            }

            private void floor(FloorArc bolt,double age) {
                if (age<0 || age>=FLOOR_FLASH) return;
                double glow=Math.pow(1-age/FLOOR_FLASH,1.25);
                double front=Mth.clamp((age+.72)/2.7,0,1);
                long seed=bolt.id*85379L+bolt.tick*34333L+bolt.owner*149L;
                for (int i=0;i<bolt.steps.length;i++) {
                    Vec3 p=bolt.steps[i];
                    if (p==null || camera.y<p.y-.09) continue;
                    double t=i/(double)Math.max(1,bolt.steps.length-1);
                    if (t>front+.09) continue;
                    double alpha=glow*smooth((p.distanceTo(camera)-.26)/.84);
                    if (i>0) {
                        Vec3 prev=bolt.steps[i-1];
                        if (prev!=null && prev.distanceToSqr(p)<.82) {
                            double step=Math.abs(prev.y-p.y);
                            if (step<=.105) floorLine(prev,p,alpha);
                            else if (bolt.lips[i]!=null) {
                                Vec3 foot=bolt.lips[i],crown=foot.add(0,step+.010,0);
                                Vec3 low=prev.y<p.y?prev:p,high=prev.y<p.y?p:prev;
                                floorLine(low,foot,alpha);
                                floorLine(foot,crown,alpha);
                                floorLine(crown,high,alpha);
                            }
                        }
                    }
                    if (i==0 || i==bolt.steps.length-1 || i%4==2) {
                        for (int j=0;j<3;j++) {
                            double theta=TAU*noise(seed,i*7+j+2), rr=.048+.064*noise(seed,i+j+125);
                            Vec3 elbow=p.add(Math.cos(theta)*rr,.041,Math.sin(theta)*rr);
                            Vec3 tip=elbow.add(Math.cos(theta)*rr*.68,.089+.03*noise(seed,i+j+36),Math.sin(theta)*rr*.68);
                            streak(p,elbow,.039,0x6bafff,alpha*.83);
                            streak(elbow,tip,.023,0xeaFAff,alpha*.68);
                        }
                    }
                }
            }

            private void floorLine(Vec3 a,Vec3 b,double alpha) {
                streak(a,b,.114,0x366bd8,alpha*.74);
                streak(a,b,.071,0x64c6ff,alpha*.91);
                streak(a,b,.030,0xf0fdff,alpha);
            }

            private void water(Surge surge,double age) {
                if (age<0 || age>=WATER_FLASH) return;
                double glow=Math.pow(1-age/WATER_FLASH,1.30);
                long seed=surge.id*37679L+surge.tick*11411L+surge.owner*63L;
                for (int i=0;i<surge.surface.length;i++) {
                    Vec3 p=surge.surface[i];
                    if (p==null) continue;
                    double alpha=glow*smooth((p.distanceTo(camera)-.23)/.91);
                    if (i>0 && surge.bridges[i]) {
                        Vec3 a=surge.surface[i-1], side=p.subtract(a).cross(UP).normalize();
                        Vec3 b=a.lerp(p,.37).add(side.scale(.056+.064*noise(seed,i+11))).add(0,.039,0);
                        Vec3 c=a.lerp(p,.69).add(side.scale(-.08)).add(0,.025,0);
                        waterLine(a,b,alpha);waterLine(b,c,alpha);waterLine(c,p,alpha);
                    }
                    if (i==0 || i==surge.surface.length-1) {
                        ripple(p.add(0,.009,0),.13+.052*age,alpha*.83);
                        for (int j=0;j<5;j++) {
                            double a=TAU*noise(seed,i*43+j+28),r=.12+.058*age;
                            Vec3 b=p.add(Math.cos(a)*r,.046,Math.sin(a)*r);
                            Vec3 tip=b.add(Math.cos(a)*.08,.22+.08*noise(seed,35+j),Math.sin(a)*.08);
                            streak(b,tip,.036,j%2==0?0x63c2fc:0xe7fcff,alpha*.82);
                        }
                    }
                }
            }

            private void waterLine(Vec3 a,Vec3 b,double alpha) {
                streak(a,b,.10,0x468eec,alpha*.72);
                streak(a,b,.040,0xc7f5ff,alpha);
            }
            private void canopy(Field field,double opacity) {
                Canopy plan=field.canopy;
                Vec3 origin=field.cloud;
                double alpha=opacity*smooth((camera.distanceTo(origin)-.22)/.84);
                if (alpha<.015) return;
                for (int z=-CLOUD_HALF;z<=CLOUD_HALF;z++) for (int x=-CLOUD_HALF;x<=CLOUD_HALF;x++) {
                    double height=plan.top(x,z);
                    if (height<=0) continue;
                    double x0=origin.x+(x-.5)*CLOUD_CELL, x1=x0+CLOUD_CELL;
                    double z0=origin.z+(z-.5)*CLOUD_CELL, z1=z0+CLOUD_CELL;
                    double bottom=origin.y, top=origin.y+height;
                    double blotch=noise(plan.seed,680+(x+7)/2+((z+7)/2)*9);
                    double grain=noise(plan.seed,926+x+7+(z+7)*CLOUD_TILES);
                    if (camera.y<bottom) {
                        int color=tone(43,51,63,(blotch-.5)*13+(grain-.5)*5);
                        cloudQuad(x0,x1,z0,z1,bottom,color,alpha*.965);
                    }
                    if (camera.y>=top) {
                        int color=tone(104,116,130,(blotch-.5)*14+(grain-.5)*3+height*2.7);
                        cloudQuad(x0,x1,z0,z1,top,color,alpha*.96);
                    }
                    if (camera.x<x0) cloudSide(x0,z1,x0,z0,bottom,top,bottom+plan.top(x-1,z),alpha,blotch,6);
                    if (camera.x>x1) cloudSide(x1,z0,x1,z1,bottom,top,bottom+plan.top(x+1,z),alpha,blotch,-4);
                    if (camera.z<z0) cloudSide(x0,z0,x1,z0,bottom,top,bottom+plan.top(x,z-1),alpha,blotch,1);
                    if (camera.z>z1) cloudSide(x1,z1,x0,z1,bottom,top,bottom+plan.top(x,z+1),alpha,blotch,-8);
                }
            }

            private static int tone(int red,int green,int blue,double shade) {
                int n=(int)Math.round(shade);
                return (red+n)<<16 | (green+n)<<8 | (blue+n);
            }

            private void cloudQuad(double x0,double x1,double z0,double z1,double y,int color,double alpha) {
                point(new Vec3(x0,y,z0),color,alpha);point(new Vec3(x1,y,z0),color,alpha);
                point(new Vec3(x1,y,z1),color,alpha);point(new Vec3(x0,y,z1),color,alpha);
            }

            private void cloudSide(double x,double z,double x1,double z1,double base,double high,double neighbor,
                                   double alpha,double blotch,double direction) {
                if (high<=neighbor+.002) return;
                // Flat block stepped edge with horizontal tonal bands; never billboard puffs.
                for (double y=neighbor;y<high-.002;) {
                    double top=Math.min(high,base+.56*(Math.floor((y-base+.003)/.56)+1));
                    double shade=direction+(blotch-.5)*11+Math.min(4,y-base)*5;
                    int color=tone(59,68,83,shade);
                    point(new Vec3(x,y,z),color,alpha*.963);point(new Vec3(x1,y,z1),color,alpha*.963);
                    point(new Vec3(x1,top,z1),color,alpha*.963);point(new Vec3(x,top,z),color,alpha*.963);
                    y=top;
                }
            }

            private void field(Field field,double age,double opacity) {
                boolean far=field.anchor.distanceToSqr(camera)>25*25;
                for (int i=0;i<field.drops.length;i++) {
                    Drop c=field.drops[i];
                    if (c==null || far && (i&1)!=0) continue;
                    // Each canopy/roof clip is computed once. Its emission clock is independent of
                    // both the camera and the randomized fall speed of each individual birth.
                    double span=c.source.distanceTo(c.landing);
                    long seed=field.id*31337L+field.owner*9421L+i*91673L;
                    double period=streamSpacing(span,seed,field.hail);
                    double offset=streamOffset(period,seed);
                    long latest=(long)Math.floor((age-offset)/period);
                    // A prior stone can still be bouncing while the next falls. Spacing bounds the
                    // number in flight to two per sampled column, with at most one older impact.
                    for (int k=0;k<3 && latest>=k;k++) {
                        long batch=latest-k;
                        double local=age-emissionTime(period,offset,seed,batch);
                        if (local<0) continue;
                        long birth=seed+batch*178027L;
                        double travel=span/fallRate(birth,field.hail);
                        if (local>travel+6.1) continue;
                        if (field.hail) drawHail(c,local,travel,opacity,far,i,birth);
                        else drawDrop(c,local,travel,opacity,far,i,birth);
                    }
                }
            }

            private static double streamSpacing(double span,long seed,boolean hail) {
                return .63*span/(hail?.83:.64)+(hail?1.7:1.04)+1.62*noise(seed,89);
            }

            private static double streamOffset(double period,long seed) {
                return period*(.045+.82*noise(seed,44));
            }

            private static double emissionTime(double period,double offset,long seed,long batch) {
                return offset+period*(batch+.24*noise(seed+batch*178027L,337));
            }

            private static double fallRate(long birth,boolean hail) {
                return hail ? .83+.62*noise(birth,52) : .64+.69*noise(birth,52);
            }

            private void drawHail(Drop drop,double phase,double travel,double opacity,boolean far,int index,long birth) {
                if (travel<=.001) return;
                double seed=noise(birth,302),salt=index*ANGLE+6.0*noise(birth,57);
                double turn=seed*TAU+phase*(.35+.31*noise(birth,633));
                double size=.071+.102*seed;
                if (phase<travel) {
                    // Falling opacity ramps just below the source; a compact faceted stone, no rain streak.
                    double t=phase/travel;
                    Vec3 at=drop.source.lerp(drop.landing,t*t*.20+t*.80);
                    double gain=opacity*drop.edge*smooth(phase/1.3)*smooth((at.distanceTo(camera)-.25)/.72);
                    if (gain>.015) hailstone(at,size,turn,salt,gain);
                    return;
                }
                double age=phase-travel, life=4.3+1.6*seed;
                if (!drop.impact || far || age>=life) return;
                double t=age/life, bump=4*t*(1-t), direction=salt+seed*TAU;
                double horizontal=t*(.19+.16*seed);
                Vec3 base=drop.landing.add(0,.025,0);
                Vec3 at=base.add(Math.cos(direction)*horizontal,.070+bump*(.145+.115*seed),
                        Math.sin(direction)*horizontal);
                double gain=opacity*drop.edge*(1-t)*smooth((base.distanceTo(camera)-.22)/.76);
                if (gain>.016) hailstone(at,size*.63,turn*1.24,salt,gain*.86);
                for (int j=0;j<2;j++) {
                    double a=direction+1.75+j*2.1,r=t*(.11+.10*j);
                    Vec3 shard=base.add(Math.cos(a)*r,.04+bump*(.047+.054*j),Math.sin(a)*r);
                    if (gain>.05) hailstone(shard,size*(.26+.05*j),turn+j,salt+j,gain*.72);
                }
            }

            private void hailstone(Vec3 at,double size,double turn,double salt,double gain) {
                Vec3 across=new Vec3(Math.cos(turn),0,Math.sin(turn));
                Vec3 flat=new Vec3(-across.z,0,across.x);
                // Rotate four irregular facets around a tilted axis. Tiny rounded snow particles would look
                // like snowflake precipitation; these silhouettes stay angular and opaque on contact.
                double tilt=.67*Math.sin(turn*.81+salt);
                Vec3 rise=UP.scale(Math.cos(tilt)).add(across.scale(Math.sin(tilt)));
                Vec3 edge=across.scale(Math.cos(tilt)).subtract(UP.scale(Math.sin(tilt)));
                Vec3 east=at.add(edge.scale(size)), west=at.subtract(edge.scale(size*.85));
                Vec3 south=at.add(flat.scale(size*.77)), north=at.subtract(flat.scale(size*.93));
                Vec3 cap=at.add(rise.scale(size*.89)).add(flat.scale(size*.13));
                Vec3 foot=at.subtract(rise.scale(size*.75)).add(edge.scale(size*.18));
                iceFacet(cap,east,south,0xe8f8ff,gain);
                iceFacet(cap,south,west,0xc8e7f5,gain);
                iceFacet(cap,west,north,0x9dc7dd,gain*.95);
                iceFacet(cap,north,east,0xddeff9,gain*.99);
                iceFacet(foot,south,east,0x97bdd6,gain*.91);
                iceFacet(foot,west,south,0xb7dbe9,gain*.94);
                iceFacet(foot,north,west,0x789cb9,gain*.89);
                iceFacet(foot,east,north,0xa7cce6,gain*.96);
            }

            private void iceFacet(Vec3 a,Vec3 b,Vec3 c,int color,double gain) {
                if (b.subtract(a).cross(c.subtract(a)).dot(camera.subtract(a))>=0) return;
                // Existing color-only LEQUAL material; compact quads behind world roofs stay occluded.
                point(a,color,gain);point(b,color,gain);point(c,color,gain);point(c,color,gain);
            }

            private void drawDrop(Drop c,double phase,double travel,double opacity,boolean far,int index,long birth) {
                double len=(.41+.74*noise(birth,118))/fallRate(birth,false);
                if (phase<travel+len && travel>.001) {
                    double headFade=phase<travel ? 1 : smooth((travel+len-phase)/len);
                    Vec3 foot=c.source.lerp(c.landing,Math.min(1,phase/travel));
                    Vec3 trail=c.source.lerp(c.landing,Mth.clamp((phase-len)/travel,0,1));
                    double alpha=opacity*c.edge*headFade*smooth((foot.distanceTo(camera)-.22)/.69);
                    double width=(far?.052:.040)*(.78+.43*noise(birth,62));
                    streak(trail,foot,width,noise(birth,index+61)<.20?0xc4dcf2:0xa4c4de,alpha*.73);
                }
                double wet=phase-travel;
                if (c.impact && !far && wet>=0 && wet<3.65) {
                    double progress=wet/3.65;
                    ripple(c.landing.add(0,.008,0),.06+.23*progress,opacity*c.edge*(1-progress)*.59);
                }
            }

            private void ripple(Vec3 at,double radius,double gain) {
                double inner=Math.max(.016,radius-.022), outer=radius+.027;
                for(int i=0;i<7;i++) {
                    double a=i*TAU/7,b=(i+1)*TAU/7;
                    point(at.add(inner*Math.cos(a),0,inner*Math.sin(a)),0xaed6ed,0);
                    point(at.add(inner*Math.cos(b),0,inner*Math.sin(b)),0xaed6ed,0);
                    point(at.add(outer*Math.cos(b),0,outer*Math.sin(b)),0xb4dbf2,gain);
                    point(at.add(outer*Math.cos(a),0,outer*Math.sin(a)),0xb4dbf2,gain);
                }
            }

            private void arc(Chain bolt,double age) {
                if (age<0 || age>=FLASH) return;
                double energy=Math.pow(1-age/FLASH,1.45);
                Vec3 dir=bolt.to.subtract(bolt.from).normalize(), side=dir.cross(UP).normalize();
                if (side.lengthSqr()<.02) side=RIGHT;
                Vec3 across=side.cross(dir).normalize();
                long seed=bolt.tick*629881L+bolt.id*47+bolt.owner*4069L
                        +Double.doubleToLongBits(bolt.from.x*.71+bolt.from.z*.53+bolt.to.y*.27);
                int steps=9;
                double extent=Math.min(.85,bolt.from.distanceTo(bolt.to)*.22);
                Vec3 prev=bolt.from;
                for (int i=1;i<=steps;i++) {
                    double t=i/(double)steps;
                    Vec3 next=i==steps ? bolt.to : bolt.from.lerp(bolt.to,t).add(side.scale(
                            extent*Math.sin(Math.PI*t)*(2*noise(seed,i+5)-1))).add(across.scale(
                            extent*.70*Math.sin(Math.PI*t)*(2*noise(seed,i+61)-1)));
                    double alpha=energy*smooth((prev.lerp(next,.5).distanceTo(camera)-.30)/.81);
                    streak(prev,next,.142,0x5f83ef,alpha*.66);
                    streak(prev,next,.076,0x9fcaff,alpha*.92);
                    streak(prev,next,.036,0xf8fdff,alpha);
                    if (i==3 || i==6) {
                        double sign=i==3?-1:1;
                        Vec3 branch=next.add(side.scale(sign*extent*.60)).add(across.scale(extent*.29)).add(dir.scale(extent*.48));
                        Vec3 tip=branch.add(side.scale(sign*extent*.48)).add(dir.scale(extent*.40));
                        streak(next,branch,.058,0x93baff,alpha*.81);
                        streak(branch,tip,.029,0xeaf8ff,alpha*.64);
                    }
                    prev=next;
                }
                // A short, localized endpoint twitch indicates the accepted chained control
                // without pretending a third independent hit or adding a second sound.
                double snap=energy*smooth((bolt.to.distanceTo(camera)-.25)/.77);
                for (int i=0;i<4;i++) {
                    double a=noise(seed,121+i)*TAU+age*.40;
                    Vec3 radial=new Vec3(Math.cos(a),0,Math.sin(a));
                    double y=(noise(seed,241+i)-.5)*.39;
                    Vec3 e=bolt.to.add(radial.scale(.16)).add(0,y,0);
                    Vec3 knee=e.add(radial.scale(.16)).add(0,.075,0);
                    Vec3 tip=bolt.to.add(radial.scale(.29+.042*age)).add(0,y+.13,0);
                    streak(e,knee,.047,0x80b3ff,snap*.80);
                    streak(knee,tip,.026,0xddf3ff,snap*.64);
                }
            }

            private void streak(Vec3 a,Vec3 b,double width,int color,double alpha) {
                Vec3 d=b.subtract(a);
                if (alpha<.008 || d.lengthSqr()<.00001) return;
                Vec3 side=d.cross(a.lerp(b,.5).subtract(camera)).normalize();
                if(side.lengthSqr()<.02) side=d.cross(RIGHT).normalize();
                side=side.scale(width);
                point(a.subtract(side),color,0);
                point(b.subtract(side),color,alpha*.55);
                point(b.add(side),color,alpha);
                point(a.add(side),color,alpha*.25);
            }

            private void point(Vec3 p,int color,double alpha) {
                Vec3 v=p.subtract(camera);
                out.vertex(v.x,v.y,v.z)
                        .color(color>>16&255,color>>8&255,color&255,Mth.clamp((int)(alpha*255),0,255)).endVertex();
            }
        }

        private static final class RainMaterial extends RenderType {
            private RainMaterial() {
                super("storm_conductive_rain_base",DefaultVertexFormat.POSITION_COLOR,VertexFormat.Mode.QUADS,
                        256,false,false,()->{},()->{});
            }

            static RenderType type() {
                return create("xgeneration_storm_conductive_rain",DefaultVertexFormat.POSITION_COLOR,
                        VertexFormat.Mode.QUADS,24576,false,true,CompositeState.builder()
                                .setShaderState(new ShaderStateShard(GameRenderer::getPositionColorShader))
                                .setTransparencyState(TRANSLUCENT_TRANSPARENCY).setCullState(NO_CULL)
                                .setDepthTestState(LEQUAL_DEPTH_TEST).setWriteMaskState(COLOR_WRITE)
                                .createCompositeState(false));
            }
        }
    }
}
