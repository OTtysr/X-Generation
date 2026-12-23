package dev.xgeneration.storm;

import dev.xgeneration.client.ShaderCompat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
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

/** Visual copies of three authoritative traveling wind cores. No world or entity changes. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,bus=Mod.EventBusSubscriber.Bus.MOD)
public final class StormVortexFanFx {
    private static final int FIELD=0, GATHER=1, IMPACT=2;
    private static final double VIEW=70;
    private static SimpleChannel channel;

    private StormVortexFanFx() {}

    @SubscribeEvent
    public static void setup(FMLCommonSetupEvent ignored) {
        if (channel!=null) return;
        channel=NetworkRegistry.newSimpleChannel(XGeneration.id("storm_vortex_fan_fx"),()->"2","2"::equals,"2"::equals);
        channel.registerMessage(0,Cue.class,Cue::encode,Cue::decode,(cue,context)->{
            var ctx=context.get();
            if (cue.valid()) ctx.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->Client.accept(cue)));
            ctx.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    static void fan(ServerLevel level,int owner,long id,int remaining,double charge,Vec3[] centers) {
        if (!Double.isFinite(charge) || charge<0 || charge>StormReverseVortexSize.MAX_CHARGE
                || centers==null || centers.length!=StormVortexFan.COUNT) return;
        send(level,new Cue(level.dimension().location(),owner,id,level.getGameTime(),FIELD,remaining,
                (int)Math.round(charge),centers.clone(),null,null));
    }

    static void gather(ServerLevel level,int owner,long id,Vec3 center,Vec3 heading,int progress) {
        if (!finite(center) || !finite(heading) && progress>0) return;
        Vec3 axis=progress==0 ? Vec3.ZERO : heading.multiply(1,0,1).normalize();
        send(level,new Cue(level.dimension().location(),owner,id,level.getGameTime(),GATHER,progress,
                0,null,center,axis));
    }

    static void impact(ServerLevel level,int owner,long id,Vec3 at,int tier) {
        send(level,new Cue(level.dimension().location(),owner,id,level.getGameTime(),IMPACT,tier,0,null,at,null));
    }

    private static void send(ServerLevel level,Cue cue) {
        if (channel==null || !cue.valid()) return;
        for (var viewer:level.players()) {
            boolean close=cue.left==0; // Terminal packet also reaches a viewer who left the moving scope.
            if (cue.kind==IMPACT) close=viewer.distanceToSqr(cue.center)<=16*16;
            else if (cue.kind==GATHER) close|=viewer.distanceToSqr(cue.center)<=VIEW*VIEW;
            else if (!close) for (Vec3 center:cue.centers)
                if (center!=null && viewer.distanceToSqr(center)<=VIEW*VIEW) { close=true;break; }
            if (close) channel.send(PacketDistributor.PLAYER.with(()->viewer),cue);
        }
    }

    private record Cue(ResourceLocation dimension,int owner,long id,long sent,int kind,int left,int charge,
                       Vec3[] centers,Vec3 center,Vec3 heading) {
        void encode(FriendlyByteBuf out) {
            out.writeResourceLocation(dimension);out.writeVarInt(owner);out.writeVarLong(id);out.writeVarLong(sent);
            out.writeByte(kind);out.writeVarInt(left);
            if (kind==FIELD) {
                out.writeVarInt(charge);
                int mask=0;
                for (int i=0;i<centers.length;i++) if (centers[i]!=null) mask|=1<<i;
                out.writeByte(mask);
                for (Vec3 pos:centers) if (pos!=null) point(out,pos);
            } else if (kind==GATHER) {
                point(out,center);
                out.writeFloat((float)heading.x).writeFloat((float)heading.z);
            } else if (kind==IMPACT) point(out,center);
        }

        static Cue decode(FriendlyByteBuf in) {
            var dim=in.readResourceLocation();
            int owner=in.readVarInt();
            long id=in.readVarLong(), sent=in.readVarLong();
            int kind=in.readUnsignedByte(),left=in.readVarInt();
            if (kind==FIELD) {
                int charge=in.readVarInt(),mask=in.readUnsignedByte();
                if ((mask>>StormVortexFan.COUNT)!=0)
                    return new Cue(dim,owner,id,sent,kind,left,charge,null,null,null);
                var centers=new Vec3[StormVortexFan.COUNT];
                for (int i=0;i<centers.length;i++) if ((mask&(1<<i))!=0) centers[i]=point(in);
                return new Cue(dim,owner,id,sent,kind,left,charge,centers,null,null);
            }
            if (kind==GATHER) return new Cue(dim,owner,id,sent,kind,left,0,null,
                    point(in),new Vec3(in.readFloat(),0,in.readFloat()));
            return new Cue(dim,owner,id,sent,kind,left,0,null,kind==IMPACT?point(in):null,null);
        }

        boolean valid() {
            if (owner<0 || id<0 || sent<0 || left<0) return false;
            if (kind==IMPACT) return left>=1 && left<=3 && finite(center);
            if (kind==GATHER) return left<=100 && finite(center) && finite(heading)
                    && (left==0 || heading.lengthSqr()>.98 && heading.lengthSqr()<1.02);
            if (kind!=FIELD || left>StormVortexFan.LIFE || charge<0 || charge>StormReverseVortexSize.MAX_CHARGE
                    || centers==null || centers.length!=StormVortexFan.COUNT) return false;
            Vec3 first=null;
            for (Vec3 p:centers) if (p!=null) {
                if (!finite(p) || first!=null && p.distanceToSqr(first)>80*80) return false;
                if (first==null) first=p;
            }
            return (first!=null)==(left>0);
        }
    }

    private static boolean finite(Vec3 pos) {
        return pos!=null && Double.isFinite(pos.x) && Double.isFinite(pos.y) && Double.isFinite(pos.z)
                && Math.abs(pos.x)<30_000_000 && Math.abs(pos.z)<30_000_000 && Math.abs(pos.y)<4096;
    }

    private static void point(FriendlyByteBuf out,Vec3 pos) { out.writeDouble(pos.x).writeDouble(pos.y).writeDouble(pos.z); }
    private static Vec3 point(FriendlyByteBuf in) { return new Vec3(in.readDouble(),in.readDouble(),in.readDouble()); }

    @Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
    public static final class Client {
        private static final int MAX_CASTS=12, DRAW_TRUNKS=6, DRAW_GATHERS=2;
        private static final int TRACK_LEASE=13, STOP_FADE=8, TRACK_SPAN=4;
        private static final int GUIDE_LEASE=15, GUIDE_FADE=7, GUIDE_STEPS=7;
        private static final Vec3 UP=new Vec3(0,1,0);
        private static final Map<Integer,Fan> FANS=new HashMap<>();
        private static final Map<Integer,Guide> GUIDES=new HashMap<>();
        private static ClientLevel world;
        // Last real batch submissions (not the standalone geometry helper).
        private static int paintedTrunks;
        private static long paintTick=Long.MIN_VALUE;

        private static final class Trunk {
            Vec3 from,to;
            long motionAt,stopped=Long.MIN_VALUE;

            Trunk(Vec3 point,long now) { from=to=point;motionAt=now; }

            Vec3 position(double now) { return from.lerp(to,Mth.clamp((now-motionAt)/TRACK_SPAN,0,1)); }

            void advance(Vec3 point,long now) {
                // Interpolate between accepted samples, never extrapolate into a roof or beyond a stop.
                Vec3 displayed=position(now);
                from=displayed.distanceToSqr(point)>6*6 ? point:displayed;
                to=point;motionAt=now;
            }

            void stop(long now) {
                if (stopped!=Long.MIN_VALUE) return;
                from=to=position(now);motionAt=now;stopped=now;
            }

            double fade(double now) { return stopped==Long.MIN_VALUE ? 1 : smooth((stopped+STOP_FADE-now)/STOP_FADE); }
        }

        private static final class Fan {
            final int owner,charge;
            final long id,birth;
            final Trunk[] trunks=new Trunk[StormVortexFan.COUNT];
            long seen, end, lease;
            boolean closed;

            Fan(Cue cue,long now) {
                owner=cue.owner;id=cue.id;charge=cue.charge;
                birth=now-(StormVortexFan.LIFE-cue.left);
                end=now+cue.left;
                seen=Long.MIN_VALUE;
            }

            void accept(Cue cue,long now) {
                if (closed || cue.sent<seen || cue.sent==seen && cue.left>0) return;
                seen=cue.sent;
                if (cue.left==0) { stop(now);return; }
                end=Math.min(end,now+cue.left);
                lease=Math.min(end,now+TRACK_LEASE);
                for (int i=0;i<trunks.length;i++) {
                    Vec3 point=cue.centers[i];
                    Trunk t=trunks[i];
                    if (point==null) { if (t!=null) t.stop(now); }
                    else if (t==null) trunks[i]=new Trunk(point,now);
                    else if (t.stopped==Long.MIN_VALUE) t.advance(point,now);
                }
            }

            void stop(long now) {
                if (closed) return;
                closed=true;
                for (Trunk trunk:trunks) if (trunk!=null) trunk.stop(now);
            }

            boolean faded(long now) {
                if (!closed) return false;
                for (Trunk trunk:trunks) if (trunk!=null && now<trunk.stopped+STOP_FADE) return false;
                return true;
            }
        }

        private record Guide(int owner,long id,long sent,long mark,int progress,Vec3 center,Vec3[][] paths) {}
        private record Visible(Fan fan,Trunk trunk,int lane,Vec3 at,double distance) {}

        private static void useLevel(ClientLevel next) {
            if (world==next) return;
            world=next;FANS.clear();GUIDES.clear();paintedTrunks=0;paintTick=Long.MIN_VALUE;
        }

        private static void accept(Cue cue) {
            var mc=Minecraft.getInstance();
            useLevel(mc.level);
            if (world==null || mc.player==null || !world.dimension().location().equals(cue.dimension)) return;
            long now=world.getGameTime();
            if (cue.kind==IMPACT) {
                if (cue.valid()) StormImpactFeedback.lightningImpact(cue.center,
                        cue.left==3 ? .92f : cue.left==2 ? .76f : .57f);
                return;
            }
            if (cue.kind==GATHER) {
                Guide old=GUIDES.get(cue.owner);
                if (cue.left==0) {
                    if (old!=null && old.id==cue.id) GUIDES.remove(cue.owner);
                } else if ((old==null || old.id<cue.id || old.id==cue.id && old.sent<cue.sent)
                        && (old!=null || GUIDES.size()<MAX_CASTS)
                        && mc.player.distanceToSqr(cue.center)<(VIEW+4)*(VIEW+4)
                        && world.hasChunkAt(BlockPos.containing(cue.center))) {
                    Vec3[][] paths=traceGuides(cue,mc.player);
                    GUIDES.put(cue.owner,new Guide(cue.owner,cue.id,cue.sent,now,cue.left,cue.center,paths));
                }
                return;
            }
            Fan fan=FANS.get(cue.owner);
            if (cue.left==0) {
                if (fan!=null && fan.id==cue.id) fan.accept(cue,now);
                return;
            }
            if (fan!=null && fan.id>cue.id || fan==null && FANS.size()>=MAX_CASTS) return;
            boolean nearby=false;
            for (Vec3 point:cue.centers)
                if (point!=null && mc.player.distanceToSqr(point)<(VIEW+4)*(VIEW+4)) { nearby=true;break; }
            if (!nearby) return;
            if (fan==null || cue.id>fan.id) {
                fan=new Fan(cue,now);FANS.put(cue.owner,fan);
            }
            fan.accept(cue,now);
            Guide guide=GUIDES.get(cue.owner);
            if (guide!=null && guide.id<=cue.id) GUIDES.remove(cue.owner);
        }

        private static Vec3[][] traceGuides(Cue cue,net.minecraft.world.entity.Entity viewer) {
            Vec3[][] paths=new Vec3[StormVortexFan.COUNT][GUIDE_STEPS];
            for (int slot=0;slot<paths.length;slot++) {
                Vec3 axis=cue.heading.yRot((float)((slot-1)*StormVortexFan.FAN_ANGLE));
                Vec3[] lane=paths[slot];
                double y=cue.center.y;
                for (int step=0;step<lane.length;step++) {
                    Vec3 p=cue.center.add(axis.scale(.84+step*.78));
                    Vec3 top=new Vec3(p.x,y+1.18,p.z),bottom=new Vec3(p.x,y-1.20,p.z);
                    if (!world.hasChunkAt(BlockPos.containing(top))) break;
                    var hit=world.clip(new ClipContext(top,bottom,ClipContext.Block.COLLIDER,ClipContext.Fluid.ANY,viewer));
                    if (hit.getType()!=HitResult.Type.BLOCK || hit.getDirection()!=Direction.UP || hit.isInside()
                            || !world.getFluidState(hit.getBlockPos()).isEmpty()
                            || Math.abs(hit.getLocation().y-y)>.91) break;
                    y=hit.getLocation().y;
                    Vec3 at=hit.getLocation().add(0,.14,0);
                    if (step>0) {
                        Vec3 previous=lane[step-1];
                        Vec3 above=new Vec3(previous.x,Math.max(previous.y,at.y)+.12,previous.z);
                        Vec3 beside=new Vec3(at.x,above.y,at.z);
                        if (world.clip(new ClipContext(above,beside,ClipContext.Block.COLLIDER,ClipContext.Fluid.ANY,viewer))
                                .getType()!=HitResult.Type.MISS) break;
                    }
                    lane[step]=at;
                }
            }
            return paths;
        }

        static void tickFromWeather(Minecraft mc) {
            useLevel(mc.level);
            if (world==null) return;
            long now=world.getGameTime();
            FANS.values().removeIf(fan->{
                if (!fan.closed && now>=Math.min(fan.lease,fan.end)) fan.stop(now);
                return fan.faded(now);
            });
            GUIDES.values().removeIf(guide->now>=guide.mark+GUIDE_LEASE+GUIDE_FADE);
            if (mc.player!=null && !mc.isPaused() && !FANS.isEmpty()) dust(mc,now);
        }

        private static void dust(Minecraft mc,long now) {
            boolean fallback=paintTick==Long.MIN_VALUE || now-paintTick>5;
            ParticleStatus detail=mc.options.particles().get();
            int budget=fallback ? (detail==ParticleStatus.ALL?24:detail==ParticleStatus.DECREASED?16:8)
                    : (detail==ParticleStatus.MINIMAL?3:6);
            int each=fallback ? (detail==ParticleStatus.ALL?6:detail==ParticleStatus.DECREASED?4:3) : 2;
            int beat=fallback?2:4;
            Vec3 eye=mc.gameRenderer.getMainCamera().getPosition();
            for (Fan fan:FANS.values()) for (int i=0;i<fan.trunks.length;i++) {
                if (budget<=0) return;
                Trunk trunk=fan.trunks[i];
                if (trunk==null || trunk.stopped!=Long.MIN_VALUE || now-fan.birth<3
                        || Math.floorMod(now+i+fan.owner,beat)!=0) continue;
                Vec3 at=trunk.position(now);
                if (eye.distanceToSqr(at)>45*45 || !world.hasChunkAt(BlockPos.containing(at))) continue;
                double height=StormVortexFan.height(fan.charge), radius=StormVortexFan.radius(fan.charge);
                Vec3 travel=trunk.to.subtract(trunk.from).scale(.09);
                if (travel.lengthSqr()>.15) travel=Vec3.ZERO;
                for (int j=0;j<each && budget>0;j++,budget--) {
                    double u=fallback ? (j+.32+.30*Math.sin(i+now*.19+j*2.2))/each
                            : .12+.76*((j*.47+now*.073+i*.29)%1);
                    double turn=now*.30+fan.id*.43+i*2.4+u*8.8;
                    double r=radius*(.24+.50*Math.pow(u,1.4));
                    Vec3 pos=at.add(Math.cos(turn)*r,.14+height*u,Math.sin(turn)*r);
                    if (!world.hasChunkAt(BlockPos.containing(pos))
                            || !world.getBlockState(BlockPos.containing(pos)).getCollisionShape(world,BlockPos.containing(pos)).isEmpty())
                        continue;
                    double drift=.07+.04*u;
                    var puff=mc.particleEngine.createParticle(ParticleTypes.CLOUD,pos.x,pos.y,pos.z,
                            travel.x-Math.sin(turn)*drift,.035+.05*u,travel.z+Math.cos(turn)*drift);
                    if (puff!=null) {
                        float tone=(float)(.53+.16*u+.07*Math.sin(turn));
                        puff.setColor(tone+.02f,tone+.01f,tone);
                        puff.scale(fallback?1.70f:1.04f);
                        puff.setLifetime(fallback?10+(j%3):7+(j%3));
                    }
                }
            }
        }

        @SubscribeEvent
        public static void logout(ClientPlayerNetworkEvent.LoggingOut event) { useLevel(null); }

        static void renderFromWeather(RenderLevelStageEvent event,Minecraft mc) {
            useLevel(mc.level);
            paintedTrunks=0;
            if (world==null || mc.player==null || FANS.isEmpty() && GUIDES.isEmpty()) return;
            long tick=world.getGameTime();
            double now=tick+event.getPartialTick();
            Vec3 camera=event.getCamera().getPosition();
            // At the known weather pass the game has already applied the camera modelview.
            var material=ShaderCompat.lightType(StormReverseVortexFx.Client.movingFunnelMaterial());
            var buffers=mc.renderBuffers().bufferSource();
            var out=ShaderCompat.lightBuffer(buffers, material);
            try {
                var visible=new ArrayList<Visible>();
                for (Fan fan:FANS.values()) for (int lane=0;lane<fan.trunks.length;lane++) {
                    Trunk trunk=fan.trunks[lane];
                    if (trunk==null || trunk.fade(now)<.01) continue;
                    Vec3 p=trunk.position(now);
                    double dist=p.distanceToSqr(camera);
                    if (dist<VIEW*VIEW && world.hasChunkAt(BlockPos.containing(p)))
                        visible.add(new Visible(fan,trunk,lane,p,dist));
                }
                visible.sort(Comparator.comparingDouble(Visible::distance));
                for (int i=0;i<Math.min(DRAW_TRUNKS,visible.size());i++) {
                    Visible v=visible.get(i);
                    double age=Math.max(0,now-v.fan.birth);
                    double opacity=smooth((VIEW-Math.sqrt(v.distance))/14)*smooth((age+1)/4.8)*v.trunk.fade(now);
                    if (opacity>.009) {
                        StormReverseVortexFx.Client.drawMovingFunnel(out,camera,v.at,v.fan.owner,
                                v.fan.id,v.lane,v.fan.charge,age,opacity,Math.max(0,v.fan.end-now),
                                StormReverseVortexFx.Client.sparkingStrength(world,v.fan.owner,event.getPartialTick()));
                        paintedTrunks++;
                    }
                }
                var guides=new ArrayList<>(GUIDES.values());
                guides.sort(Comparator.comparingDouble(g->g.center.distanceToSqr(camera)));
                for (int i=0;i<Math.min(DRAW_GATHERS,guides.size());i++) {
                    Guide guide=guides.get(i);
                    double gain=smooth((guide.progress+3)/26d)
                            *smooth((guide.mark+GUIDE_LEASE+GUIDE_FADE-now)/GUIDE_FADE)
                            *smooth((32-guide.center.distanceTo(camera))/9);
                    if (gain>.014) drawGuide(out,camera,guide,now,gain);
                }
            } finally { buffers.endBatch(material); }
            if (paintedTrunks>0) paintTick=tick;
        }

        private static void drawGuide(VertexConsumer out,Vec3 camera,Guide guide,double now,double gain) {
            for (int k=0;k<guide.paths.length;k++) {
                Vec3[] lane=guide.paths[k];
                for (int i=1;i<lane.length && lane[i]!=null;i++) {
                    double scroll=(i*.214-now*.195+k*.11);
                    scroll-=Math.floor(scroll);
                    double intensity=gain*(.22+.68*Math.pow(Math.sin(Math.PI*scroll),2))
                            *smooth((lane.length+.2-i)/2.3);
                    Vec3 a=lane[i-1], b=lane[i];
                    Vec3 side=b.subtract(a).cross(UP).normalize();
                    Vec3 p=a.lerp(b,.10),q=a.lerp(b,.55).add(0,.041,0),r=a.lerp(b,.91);
                    band(out,camera,p,q,side,.16,0,intensity*.50,0x598b86);
                    band(out,camera,q,r,side,.16,intensity*.50,0,0x598b86);
                    band(out,camera,p,q,side,.050,0,intensity*.78,0xd6ede4);
                    band(out,camera,q,r,side,.050,intensity*.78,0,0xd6ede4);
                }
            }
        }

        private static void band(VertexConsumer out,Vec3 camera,Vec3 a,Vec3 b,Vec3 side,double width,
                                 double alphaA,double alphaB,int rgb) {
            Vec3 e=side.scale(width);
            vertex(out,a.subtract(e).subtract(camera),rgb,0);
            vertex(out,b.subtract(e).subtract(camera),rgb,0);
            vertex(out,b.subtract(camera),rgb,alphaB);
            vertex(out,a.subtract(camera),rgb,alphaA);
            vertex(out,a.subtract(camera),rgb,alphaA);
            vertex(out,b.subtract(camera),rgb,alphaB);
            vertex(out,b.add(e).subtract(camera),rgb,0);
            vertex(out,a.add(e).subtract(camera),rgb,0);
        }

        private static void vertex(VertexConsumer out,Vec3 v,int rgb,double alpha) {
            out.vertex(v.x,v.y,v.z).color(rgb>>16&255,rgb>>8&255,rgb&255,
                    (int)(255*Mth.clamp(alpha,0,1))).endVertex();
        }
    }

    private static double smooth(double value) {
        double t=Mth.clamp(value,0,1);
        return t*t*(3-2*t);
    }
}
