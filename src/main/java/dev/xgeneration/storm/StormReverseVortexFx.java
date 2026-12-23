package dev.xgeneration.storm;

import dev.xgeneration.client.ShaderCompat;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.xgeneration.XGeneration;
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
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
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

/** A stationary, server-authored wind cue. The renderer never moves entities or changes the world. */
public final class StormReverseVortexFx {
    static final int GATHER_LEASE=36, GATHER_TICKS=18;
    static final double RADIUS=StormReverseVortexSize.MODEL_RADIUS;
    private static final int STOP=0, GATHER=1, ACTIVE=2;
    private static final double VIEW=70;
    private static SimpleChannel channel;

    private StormReverseVortexFx() {}

    private record Cue(ResourceLocation dimension,int owner,Vec3 anchor,long start,int phase,int left,int charge,
                       int electricTicksLeft,boolean upgraded) {
        private void write(FriendlyByteBuf buf) {
            buf.writeResourceLocation(dimension);
            buf.writeVarInt(owner);
            buf.writeDouble(anchor.x).writeDouble(anchor.y).writeDouble(anchor.z);
            buf.writeVarLong(start);
            buf.writeVarInt(phase);
            buf.writeVarInt(left);
            buf.writeVarInt(charge);
            buf.writeVarInt(electricTicksLeft);
            buf.writeBoolean(upgraded);
        }

        private static Cue read(FriendlyByteBuf buf) {
            return new Cue(buf.readResourceLocation(),buf.readVarInt(),
                    new Vec3(buf.readDouble(),buf.readDouble(),buf.readDouble()),
                    buf.readVarLong(),buf.readVarInt(),buf.readVarInt(),buf.readVarInt(),buf.readVarInt(),buf.readBoolean());
        }

        private boolean valid() {
            if (charge<0 || charge>StormReverseVortexSize.MAX_CHARGE || electricTicksLeft<0
                    || electricTicksLeft>StormReverseVortexSize.ELECTRIC_TICKS || electricTicksLeft>left
                    || electricTicksLeft>0 && phase!=ACTIVE) return false;
            boolean phaseValid=(phase==STOP && left==0) || (phase==GATHER && left==GATHER_LEASE)
                    || (phase==ACTIVE && left>0 && left<=StormReverseVortexSize.duration(charge,upgraded));
            return phaseValid && owner>=0 && start>=0 && Double.isFinite(anchor.x) && Double.isFinite(anchor.y)
                    && Double.isFinite(anchor.z) && Math.abs(anchor.x)<30_000_000 && Math.abs(anchor.z)<30_000_000
                    && Math.abs(anchor.y)<4096;
        }
    }

    static void register(SimpleChannel shared) {
        if (channel!=null) return;
        channel=shared;
        shared.registerMessage(6,Cue.class,Cue::write,Cue::read,(cue,context)->{
            var ctx=context.get();
            if (cue.valid()) ctx.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->Client.accept(cue)));
            ctx.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    static void emit(ServerLevel level,int owner,Vec3 anchor,long start) {
        emit(level,owner,anchor,start,false);
    }

    static void emit(ServerLevel level,int owner,Vec3 anchor,long start,boolean upgraded) {
        long age=level.getGameTime()-start;
        if (age>=0)
            send(level,new Cue(level.dimension().location(),owner,anchor,start,GATHER,GATHER_LEASE,
                    StormReverseVortexSize.ticks(age),0,upgraded));
    }

    static void launch(ServerLevel level,int owner,Vec3 anchor,long start,int charge) {
        launch(level,owner,anchor,start,charge,false);
    }

    static void launch(ServerLevel level,int owner,Vec3 anchor,long start,int charge,boolean upgraded) {
        updateActive(level,owner,anchor,start,StormReverseVortexSize.duration(charge,upgraded),charge,0,upgraded);
    }

    static void updateActive(ServerLevel level,int owner,Vec3 anchor,long start,int remaining,int charge,int electricTicksLeft) {
        updateActive(level,owner,anchor,start,remaining,charge,electricTicksLeft,false);
    }

    static void updateActive(ServerLevel level,int owner,Vec3 anchor,long start,int remaining,int charge,
                             int electricTicksLeft,boolean upgraded) {
        send(level,new Cue(level.dimension().location(),owner,anchor,start,ACTIVE,remaining,charge,electricTicksLeft,upgraded));
    }

    static void stop(ServerLevel level,int owner,Vec3 anchor,long start) {
        send(level,new Cue(level.dimension().location(),owner,anchor,start,STOP,0,0,0,false));
    }

    private static void send(ServerLevel level,Cue cue) {
        if (channel==null || !cue.valid()) return;
        Vec3 at=cue.anchor;
        for(var viewer:level.players()) {
            if (viewer.distanceToSqr(at)<=VIEW*VIEW)
                channel.send(PacketDistributor.PLAYER.with(()->viewer),cue);
        }
    }

    @Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
    public static final class Client {
        private static final int MAX_ZONES=24, DRAW_ZONES=5;
        private static final double TAU=Math.PI*2;
        private static final int MINT=0xbaf5d9, WIND=0xe5fff4, SHADE=0x218d80;
        private static final RenderType RIBBONS=WindMaterial.type();
        private static final MultiBufferSource.BufferSource BUFFER=MultiBufferSource.immediate(new BufferBuilder(32768));
        private static final Map<Integer,Zone> ZONES=new HashMap<>();
        private static ClientLevel world;
        private static boolean forcedCinematic;

        private record Zone(Vec3 anchor,long id,int phase,long birth,long end,double spin,double gatheredAge,
                            int charge,boolean upgraded,long electricSince,long electricUntil) {
            boolean electrified() { return world!=null && electrified(world.getGameTime()); }
            boolean electrified(double now) { return electricSince>=0 && now>=electricSince && now<electricUntil; }
            Zone electricWindow(long since,long until) {
                return new Zone(anchor,id,phase,birth,end,spin,gatheredAge,charge,upgraded,since,until);
            }
        }

        private static void useLevel(ClientLevel level) {
            if (world==level) return;
            world=level;
            ZONES.clear();
            StormVortexRainSlingFx.clear();
            cinematic(Minecraft.getInstance(),false);
        }

        /** Local sky tint from nearby, server-confirmed electrical vortices only. */
        public static float overcast(float partialTicks) {
            var mc=Minecraft.getInstance();
            if (world==null || world!=mc.level || mc.player==null || ZONES.isEmpty()
                    || !Float.isFinite(partialTicks)) return 0;
            float pt=Mth.clamp(partialTicks,0f,1f);
            var view=mc.getCameraEntity();
            Vec3 eye=(view!=null && view.level()==world ? view : mc.player).getEyePosition(pt);
            double now=world.getGameTime()+pt, strongest=0;
            for (Zone zone:ZONES.values()) {
                if (zone.phase!=ACTIVE || now<zone.birth || now>=zone.end || !zone.electrified(now)) continue;
                double distanceSquared=zone.anchor.distanceToSqr(eye);
                if (distanceSquared>=46*46) continue;
                double proximity=smooth((46-Math.sqrt(distanceSquared))/27);
                double easeIn=smooth((now-zone.electricSince)/7);
                double easeOut=smooth((Math.min(zone.end,zone.electricUntil)-now)/8);
                strongest=Math.max(strongest,.63*proximity*easeIn*easeOut);
            }
            return (float)strongest;
        }

        private static void accept(Cue cue) {
            var mc=Minecraft.getInstance();
            useLevel(mc.level);
            if (world==null || mc.player==null || !world.dimension().location().equals(cue.dimension)) return;
            Zone previous=ZONES.get(cue.owner);
            if (cue.phase==STOP) {
                if (previous!=null && previous.id==cue.start) ZONES.remove(cue.owner);
                return;
            }
            if ((previous!=null && (previous.id>cue.start || previous.id==cue.start && previous.phase>cue.phase))
                    || mc.player.distanceToSqr(cue.anchor)>(VIEW+4)*(VIEW+4)
                    || !world.hasChunkAt(BlockPos.containing(cue.anchor))
                    || (previous==null && ZONES.size()>=MAX_ZONES)) return;
            long now=world.getGameTime();
            double angle=StormReverseVortexSize.seedAngle(cue.owner,cue.start);
            boolean same=previous!=null && previous.id==cue.start && previous.phase==cue.phase && previous.upgraded==cue.upgraded;
            if (same && cue.phase==GATHER) {
                ZONES.put(cue.owner,new Zone(previous.anchor,previous.id,previous.phase,previous.birth,now+cue.left,
                        previous.spin,previous.gatheredAge,cue.charge,cue.upgraded,-1,-1));
                return;
            }
            if (same) {
                if (now>=previous.end) return;
                if (cue.electricTicksLeft==0) {
                    if (previous.electrified(now))
                        ZONES.put(cue.owner,previous.electricWindow(previous.electricSince,now));
                    return;
                }
                // Map this sample onto the established cast clock so a refresh can't extend the
                // electrical layer by packet latency. Keep the onset while the intervals overlap.
                long sample=Math.min(now,previous.end-cue.left);
                long until=Math.min(previous.end,sample+cue.electricTicksLeft);
                if (until>now) {
                    long since=previous.electrified(sample) ? previous.electricSince : sample;
                    if (since!=previous.electricSince || until!=previous.electricUntil)
                        ZONES.put(cue.owner,previous.electricWindow(since,until));
                }
                return;
            }
            int duration=StormReverseVortexSize.duration(cue.charge,cue.upgraded);
            long birth=now-(cue.phase==ACTIVE ? duration-cue.left : cue.charge);
            double gathered=previous!=null && previous.id==cue.start && previous.phase==GATHER
                    ? Math.max(GATHER_TICKS,now-previous.birth) : Math.max(GATHER_TICKS,cue.charge);
            long since=cue.electricTicksLeft>0 ? now : -1;
            long until=cue.electricTicksLeft>0 ? now+cue.electricTicksLeft : -1;
            ZONES.put(cue.owner,new Zone(cue.anchor,cue.start,cue.phase,birth,now+cue.left,angle,gathered,cue.charge,cue.upgraded,
                    since,until));
            if (cue.phase==ACTIVE && cue.left==duration) StormImpactFeedback.windKick(cue.owner,.21f,false);
        }

        // Reuse Minecraft's mouse smoothing only for this local, server-confirmed gather.
        // An existing player preference for Smooth Camera is never turned off.
        private static void cinematic(Minecraft mc,boolean active) {
            if (active && !forcedCinematic && !mc.options.smoothCamera) {
                mc.options.smoothCamera=true;
                forcedCinematic=true;
            } else if (!active && forcedCinematic) {
                mc.options.smoothCamera=false;
                forcedCinematic=false;
            }
        }

        @SubscribeEvent
        public static void tick(TickEvent.ClientTickEvent event) {
            if (event.phase!=TickEvent.Phase.END) return;
            Minecraft mc=Minecraft.getInstance();
            useLevel(mc.level);
            if (world==null) { cinematic(mc,false); return; }
            long now=world.getGameTime();
            ZONES.values().removeIf(zone->now>=zone.end || !world.hasChunkAt(BlockPos.containing(zone.anchor)));
            if (mc.player!=null && !mc.isPaused() && StormVortexRainSlingFx.tick(now)) {
                Vec3 eye=mc.gameRenderer.getMainCamera().getPosition();
                var detail=mc.options.particles().get();
                int traceBudget=3;
                for (var entry:ZONES.entrySet()) {
                    Zone zone=entry.getValue();
                    if (zone.phase!=ACTIVE || zone.anchor.distanceToSqr(eye)>StormVortexRainSlingFx.VIEW_SQR) continue;
                    if (StormVortexRainSlingFx.tickZone(world,mc.player,entry.getKey(),zone.id,zone.anchor,zone.spin,
                            zone.birth,zone.end,zone.charge,zone.upgraded,now,detail) && --traceBudget==0) break;
                }
            }
            Zone own=mc.player==null ? null : ZONES.get(mc.player.getId());
            cinematic(mc,own!=null && own.phase==GATHER && mc.screen==null && mc.isWindowActive()
                    && mc.getCameraEntity()==mc.player && StormControls.gatheringVortexInput()
                    && mc.options.screenEffectScale().get()>0);
        }

        @SubscribeEvent
        public static void logout(ClientPlayerNetworkEvent.LoggingOut event) { useLevel(null); }

        @SubscribeEvent
        public static void renderReverseVortex(RenderLevelStageEvent event) {
            if (event.getStage()!=RenderLevelStageEvent.Stage.AFTER_WEATHER || ShaderCompat.shadowPass()) return;
            var mc=Minecraft.getInstance();
            useLevel(mc.level);
            if (world==null || mc.player==null || ZONES.isEmpty() && StormVortexRainSlingFx.empty()) return;
            double now=world.getGameTime()+event.getPartialTick();
            Vec3 camera=event.getCamera().getPosition();
            var zones=new ArrayList<>(ZONES.entrySet());
            zones.sort(Comparator.comparingDouble(entry->entry.getValue().anchor.distanceToSqr(camera)));
            var passMaterial = ShaderCompat.lightType(RIBBONS);
            VertexConsumer out=ShaderCompat.lightBuffer(BUFFER, passMaterial);
            try {
                for (int i=0;i<Math.min(DRAW_ZONES,zones.size());i++) {
                    var entry=zones.get(i);
                    Zone zone=entry.getValue();
                    double age=now-zone.birth;
                    if (age<0 || now>=zone.end) continue;
                    double view=smooth((VIEW-zone.anchor.distanceTo(camera))/10);
                    if (view<.003) continue;
                    double fade=(zone.phase==GATHER ? 1 : smooth((zone.end-now)/16))*view;
                    double sizeAt=zone.phase==GATHER ? age : zone.charge;
                    double sx=StormReverseVortexSize.radius(sizeAt,zone.upgraded)/StormReverseVortexSize.MODEL_RADIUS;
                    double sy=StormReverseVortexSize.height(sizeAt,zone.upgraded)/StormReverseVortexSize.MODEL_HEIGHT;
                    Vec3 offset=camera.subtract(zone.anchor);
                    Vec3 modelCamera=zone.anchor.add(offset.x/sx,offset.y/sy,offset.z/sx);
                    Draw draw=new Draw(out,modelCamera,sx,sy);
                    if (zone.phase==GATHER) {
                        draw.gather(zone,age,fade*smooth((age+1)/6));
                        if (mc.player!=null && zone==ZONES.get(mc.player.getId()))
                            draw.aimRing(zone.anchor,age,fade*smooth((age+1)/4));
                    } else {
                        double inset=1-smooth(age/10);
                        if (inset>.01) draw.gather(zone,zone.gatheredAge+age,fade*inset);
                        double rise=.10+.90*smooth(age/13);
                        draw.funnel(zone,age,rise,fade,false,sparkingStrength(world,entry.getKey(),event.getPartialTick()));
                    }
                }
                StormVortexRainSlingFx.draw(out,camera,now);
            } finally {
                BUFFER.endBatch(passMaterial);
            }
        }

        static RenderType movingFunnelMaterial() { return RIBBONS; }

        static double sparkingStrength(ClientLevel scene,int owner,float partial) {
            if (scene==null || !(scene.getEntity(owner) instanceof net.minecraft.world.entity.player.Player player)
                    || !player.isAlive() || player.isRemoved()) return 0;
            int left=StormControls.sparkFxTicks(player);
            return left>0 ? smooth((StormControls.SPARKING_TICKS-left+partial+.25)/5.0)
                    *smooth((left-partial)/8.0) : 0;
        }

        static void drawMovingFunnel(VertexConsumer out,Vec3 camera,Vec3 anchor,int owner,long id,int lane,
                                     int charge,double age,double fade,double remaining) {
            drawMovingFunnel(out,camera,anchor,owner,id,lane,charge,age,fade,remaining,0);
        }

        static void drawMovingFunnel(VertexConsumer out,Vec3 camera,Vec3 anchor,int owner,long id,int lane,
                                     int charge,double age,double fade,double remaining,double sparking) {
            double sx=StormVortexFan.radius(charge)/4.7,sy=StormVortexFan.height(charge)/StormReverseVortexSize.MODEL_HEIGHT;
            Vec3 delta=camera.subtract(anchor);
            Vec3 modelCamera=anchor.add(delta.x/sx,delta.y/sy,delta.z/sx);
            long seed=id*23+lane*4709L+owner*1739L;
            double spin=StormReverseVortexSize.seedAngle(owner+lane*57,id);
            Zone visual=new Zone(anchor,seed,ACTIVE,0,(long)Math.ceil(age+remaining),spin,0,charge,true,-1,-1);
            double rise=.61+.39*smooth((age+1)/6.6);
            new Draw(out,modelCamera,sx,sy).funnel(visual,age,rise,fade,true,sparking);
        }

        private static double smooth(double x) {
            double t=Mth.clamp(x,0,1);
            return t*t*(3-2*t);
        }

        private record Draw(VertexConsumer out,Vec3 camera,double sx,double sy) {
            private static Vec3 polar(Vec3 at,double angle,double radius,double height) {
                return at.add(Math.cos(angle)*radius,height,Math.sin(angle)*radius);
            }

            private void aimRing(Vec3 at,double age,double opacity) {
                double ready=smooth((age-GATHER_TICKS+4)/4);
                int slices=96;
                for (int i=0;i<slices;i++) {
                    double a=i*TAU/slices, b=(i+1)*TAU/slices;
                    double wa=windDash(a,age), wb=windDash(b,age);
                    // Exact radius as a soft, fixed reference; highlights slide around it like wind.
                    ringStrip(at,a,b,RADIUS,.156,.047,0x414a49,
                            opacity*(.39+.13*wa),opacity*(.39+.13*wb));
                    double paint=opacity*(.73+.18*ready);
                    ringStrip(at,a,b,RADIUS,.092,.053,0xdce9e4,
                            paint*(.67+.33*wa),paint*(.67+.33*wb));
                    // Airy paired notches mark the scale at fixed bearings rather than becoming a HUD crosshair.
                    int notch=i%8;
                    if (notch==0 || notch==1) {
                        double bend=notch==0?.24:.31;
                        ringStrip(at,a,b,RADIUS-bend,.135,.058,0xd7e6e1,paint*.82,paint*.68);
                    }
                }

                int centerSlices=32;
                for (int i=0;i<centerSlices;i++) {
                    double a=i*TAU/centerSlices, b=(i+1)*TAU/centerSlices;
                    double ca=centerDash(a,age), cb=centerDash(b,age);
                    ringStrip(at,a,b,.43,.085,.052,0x47534f,opacity*(.20+.22*ca),opacity*(.20+.22*cb));
                    ringStrip(at,a,b,.43,.044,.058,0xe4eee9,opacity*(.38+.48*ca),opacity*(.38+.48*cb));
                }
            }

            private static double windDash(double angle,double age) {
                double t=(angle-age*.025)*10+.57*Math.sin(3*angle+age*.083);
                double head=.5+.5*Math.cos(t);
                double ripple=.76+.24*Math.cos(angle*3-age*.12);
                return head*head*head*ripple;
            }

            private static double centerDash(double angle,double age) {
                double spread=.5+.5*Math.cos((angle-age*.027)*4);
                return spread*spread;
            }

            // The exact-radius centerline carries the tint. Both radial edges fade to zero.
            private void ringStrip(Vec3 at,double a,double b,double radius,double half,double lift,
                                   int color,double alphaA,double alphaB) {
                Vec3 x=polar(at,a,radius,lift), y=polar(at,b,radius,lift);
                alphaA*=near(x);
                alphaB*=near(y);
                vertex(polar(at,a,radius-half,lift),color,0);
                vertex(polar(at,b,radius-half,lift),color,0);
                vertex(y,color,alphaB);
                vertex(x,color,alphaA);
                vertex(x,color,alphaA);
                vertex(y,color,alphaB);
                vertex(polar(at,b,radius+half,lift),color,0);
                vertex(polar(at,a,radius+half,lift),color,0);
            }

            // Soft, layered fog intakes. Each wisp travels from the edge to the fixed anchor;
            // the charge never paints an opaque screen fog, hard outline, or active funnel.
            private void gather(Zone zone,double age,double gain) {
                boolean far=zone.anchor.distanceToSqr(camera)>28*28;
                int strands=far?11:16, steps=far?8:12;
                double ready=.74+.26*smooth(age/GATHER_TICKS);
                float light=Mth.clamp(world.getMaxLocalRawBrightness(BlockPos.containing(zone.anchor.add(0,.7,0)))/15f,0,1);
                for (int strand=0;strand<strands;strand++) {
                    double seed=zone.spin+strand*2.399963;
                    double variation=.5+.5*Math.sin(seed*1.41);
                    int layers=far || (strand&1)!=0 ? 1 : 2;
                    for (int layer=0;layer<layers;layer++) {
                        boolean down=layer==1;
                        double period=22.0+4.5*variation;
                        double clock=age-(strand%7)*.68-(down?1.9:0);
                        if (clock<=0) continue;
                        double cycle=Math.floor(clock/period), local=clock-cycle*period;
                        double head=Math.min(1,local/(period-4.3));
                        double tail=Math.max(0,head-(down?.51:.60));
                        double alpha=gain*ready*smooth(local/3.4)*smooth((period-local)/5.2)*(down?.16:.46);
                        if (head-tail<.01 || alpha<.005) continue;
                        double angle=zone.spin+(strand+.28*Math.sin(seed))*TAU/strands+cycle*.43+(down?.11:0);
                        double initialY=down ? .32+.47*variation : .60+1.47*variation;
                        double initialR=RADIUS*(.88+.10*(.5+.5*Math.cos(seed)));
                        int gray=(int)Mth.lerp(light,down?126:148,down?185:213+19*variation);
                        int color=((gray-3)<<16) | (gray<<8) | (gray+4);
                        Rail previous=null;
                        for (int i=0;i<=steps;i++) {
                            double u=i/(double)steps, t=Mth.lerp(u,tail,head);
                            Vec3 point=intake(zone.anchor,angle,initialR,initialY,seed,t);
                            Vec3 tangent=intake(zone.anchor,angle,initialR,initialY,seed,Math.min(1,t+.019))
                                    .subtract(intake(zone.anchor,angle,initialR,initialY,seed,Math.max(0,t-.019)));
                            Vec3 side=tangent.cross(point.subtract(camera)).normalize();
                            if (side.lengthSqr()<.01) side=tangent.cross(new Vec3(0,1,0)).normalize();
                            if (side.lengthSqr()<.01) side=new Vec3(Math.cos(angle),0,Math.sin(angle));
                            if (previous!=null && side.dot(previous.side)<0) side=side.scale(-1);
                            double taper=Math.pow(Math.max(0,Math.sin(Math.PI*u)),.83);
                            double curl=1+.16*Math.sin(seed+t*10.2)+.09*Math.cos(seed*.8+t*16);
                            double width=(.14+(down?.71:.54)*taper)*curl*(1-.36*t);
                            double density=.89+.11*Math.sin(seed*1.9+t*12);
                            Rail rail=new Rail(point,side.scale(width),taper*alpha*density*near(point));
                            if (previous!=null) {
                                strip(previous,rail,-1,-.43,color,1,0,.39);
                                strip(previous,rail,-.43,0,color,1,.39,1);
                                strip(previous,rail,0,.43,color,1,1,.39);
                                strip(previous,rail,.43,1,color,1,.39,0);
                            }
                            previous=rail;
                        }
                    }
                }
            }

            private static Vec3 intake(Vec3 anchor,double angle,double radius,double height,double seed,double phase) {
                double radial=.43*phase+.57*smooth(phase);
                double theta=angle+.79*phase+.13*Math.sin(Math.PI*phase)+.035*Math.sin(seed+phase*8);
                double y=Mth.lerp(.38*phase+.62*smooth(phase),height,.12)
                        +Math.sin(Math.PI*phase)*(.13+.10*Math.sin(seed+phase*6));
                return polar(anchor,theta,Mth.lerp(radial,radius,.41),y);
            }

            // Two worn-out inner walls provide the dense center. Loose advected dust, not a
            // regular geometric outline, carries the silhouette and gives the funnel volume.
            private record Grain(Vec3 pos,int rgb,double alpha) {}

            private record Arc(long seed,double angle,double center,double sweep,double lift,double power) {
                double light(double theta,double u) {
                    double delta=theta-angle;
                    double arc=Math.atan2(Math.sin(delta),Math.cos(delta))/.87;
                    double vertical=(u-center)/.27;
                    return power*smooth(1-arc*arc-vertical*vertical);
                }
            }

            private record Static(Arc main,Arc echo) {
                double light(double theta,double u) {
                    return Math.max(main.light(theta,u),echo==null ? 0 : echo.light(theta,u));
                }
            }

            private void stormBody(Zone zone,double age,double spinAge,double rise,double height,double fade,boolean far,Static charge) {
                for (int layer=0;layer<2;layer++) {
                    int rings=layer==0?(far?13:17):12,slices=layer==0?(far?31:39):28;
                    Grain[] lower=new Grain[slices+1],upper=new Grain[slices+1];
                    for (int j=0;j<=slices;j++) lower[j]=grain(zone,age,spinAge,rise,height,fade,layer,0,j*TAU/slices,charge);
                    for (int i=1;i<=rings;i++) {
                        double u=i/(double)rings;
                        for (int j=0;j<=slices;j++) upper[j]=grain(zone,age,spinAge,rise,height,fade,layer,u,j*TAU/slices,charge);
                        for (int j=0;j<slices;j++) {
                            blob(lower[j]);blob(lower[j+1]);blob(upper[j+1]);blob(upper[j]);
                        }
                        Grain[] swap=lower;lower=upper;upper=swap;
                    }
                }
            }

            private static Vec3 spine(Zone zone,double age,double u) {
                return zone.anchor.add(StormReverseVortexSize.modelSpineX(zone.spin,age,u),0,
                        StormReverseVortexSize.modelSpineZ(zone.spin,age,u));
            }

            private static double wall(double u) { return StormReverseVortexSize.modelWall(u); }

            private Grain grain(Zone zone,double age,double spinAge,double rise,double height,double fade,int layer,
                                double u,double theta,Static charge) {
                double p=theta-zone.spin-spinAge*(.182+.027*layer), shear=u*6.25;
                double swell=.57*Math.sin(3*p-shear+.77*Math.sin(5*p+u*14.1))
                        +.27*Math.sin(5*p+u*16.1+age*.044)
                        +.14*Math.sin(8*p-u*20.2+Math.sin(6*p+u*5.0));
                double fold=.5+.5*Math.sin(4*p-u*11.2+1.43*Math.sin(6*p-u*13.8));
                double streak=.5+.5*Math.sin(12*p-u*19.6+.76*Math.sin(7*p+u*7.1));
                double radius=(wall(u)+(layer==0?.43:.77)*swell+layer*.41)*(.50+.50*rise);
                double y=.078+height*u+(.028+.29*u*u)*Math.sin(3*p-u*8.4+layer);
                Vec3 pos=polar(spine(zone,age,u),theta,radius,y);
                double top=.91+.11*Math.sin(3*p+u*10.5)+.045*Math.sin(8*p-u*12.4);
                double cover=smooth((u+.056)/.12)*smooth((top-u)/.27);
                double a=layer==0 ? (.85+.13*fold) : (.12+.47*smooth((fold+streak-.57)/1.2));
                double shade=.5+.5*Math.sin(theta+1.32);
                double tone=128+24*shade+24*fold+12*streak+15*u+layer*8;
                int rgb=dustTone(tone,1-smooth(u/.62));
                if (charge!=null) rgb=ionTint(rgb,charge.light(theta,u)*.40);
                return new Grain(pos,rgb,smooth(rise)*fade*cover*a*near(pos));
            }

            private static int dustTone(double tone,double soil) {
                // Neutral weather grey aloft; a small amount of warm earth colour stays near the floor.
                int r=Mth.clamp((int)(tone+6*soil),0,255);
                int g=Mth.clamp((int)(tone+2-4*soil),0,255);
                int b=Mth.clamp((int)(tone+5-13*soil),0,255);
                return r<<16|g<<8|b;
            }

            private void blob(Grain g) { vertex(g.pos,g.rgb,g.alpha); }

            private static double dustNoise(long seed,int i) {
                long s=seed+i*0x9E3779B97F4A7C15L;
                s=(s^(s>>>30))*0xBF58476D1CE4E5B9L;
                s=(s^(s>>>27))*0x94D049BB133111EBL;
                return ((s^(s>>>31))>>>11)*0x1.0p-53;
            }

            private void funnel(Zone zone,double age,double rise,double fade,boolean compact,double sparking) {
                double stop=smooth((zone.end()-zone.birth()-age)/16);
                double height=(.71+7.84*rise)*(.74+.26*stop);
                boolean far=compact || zone.anchor.distanceToSqr(camera)>28*28;
                double spinAge=age*StormReverseVortexSize.spin(zone.charge());
                long seed=zone.id*595217L;
                double now=zone.birth()+age;
                double electricAge=now-zone.electricSince();
                double ion=zone.electricSince()<0 ? 0 :
                        smooth((electricAge+.12)/1.04)*smooth((zone.electricUntil()-now)/4.1);
                Static charge=ion<.003 ? null : staticCharge(zone,electricAge,spinAge,seed,ion);
                stormBody(zone,age,spinAge,rise,height,fade,far,charge);

                double formed=smooth(rise)*fade;
                if (formed<.012) return;
                for (int i=0;i<(far?23:37);i++) {
                    long cloud=seed+i*471931L;
                    // Offset and rate are per patch: billows rise, overturn and dissolve independently.
                    double loft=dustNoise(cloud,1)+age*(.0080+.0063*dustNoise(cloud,2));
                    double u=loft-Math.floor(loft);
                    double twist=zone.spin+TAU*dustNoise(cloud,3)+spinAge*(.156+.041*dustNoise(cloud,4))
                            +u*(3.2+1.6*dustNoise(cloud,5))+.19*Math.sin(age*.13+i*1.37);
                    double flare=.19+.89*dustNoise(cloud,6);
                    double radius=(wall(u)+flare)*(.56+.44*rise);
                    Vec3 pos=polar(spine(zone,age,u),twist,radius,.16+height*u);
                    double formation=smooth(u/.16)*smooth((1-u)/(.18+.14*dustNoise(cloud,7)));
                    double swell=.75+.28*Math.sin(age*.16+i*2.61+u*3.8);
                    double width=(.51+.88*dustNoise(cloud,8)+.53*u)*swell*(.53+.47*rise);
                    double vertical=width*(.63+.51*dustNoise(cloud,9));
                    double shade=.50+.50*Math.sin(twist+1.28);
                    double tone=151+33*shade+23*dustNoise(cloud,10)+12*u;
                    int color=dustTone(tone,1-smooth(u/.55));
                    if (charge!=null) color=ionTint(color,charge.light(twist,u)*.34);
                    puff(pos,width,vertical,-.46+.78*dustNoise(cloud,11),color,
                            formation*formed*(.29+.40*dustNoise(cloud,12)),cloud);
                }

                // Dust kicked up at the base travels outward in short, diffuse lobes; no bright impact disk.
                for (int i=0;i<(far?7:11);i++) {
                    long cloud=seed+117031L+i*74929L;
                    double flow=dustNoise(cloud,2)+age*(.018+.011*dustNoise(cloud,3));
                    double u=flow-Math.floor(flow);
                    double angle=zone.spin+TAU*dustNoise(cloud,5)+spinAge*.163-1.27*u;
                    double reach=(1.35+(1.65+1.34*dustNoise(cloud,6))*smooth(u))*(.6+.4*rise);
                    Vec3 p=polar(zone.anchor,angle,reach,.33+.61*u+.12*Math.sin(age*.21+i));
                    double opacity=formed*smooth(u/.18)*smooth((1-u)/.28)*(.32+.27*dustNoise(cloud,7));
                    puff(p,.72+.80*u,.40+.37*u,-.29,dustTone(143+44*dustNoise(cloud,8),.78),opacity,cloud);
                }
                if (charge!=null) {
                    staticArc(zone,age,rise,height,formed,charge.main,far);
                    if (charge.echo!=null) staticArc(zone,age,rise,height,formed,charge.echo,far);
                }
                if (ion>=.003) wrappedArcs(zone,age,spinAge,rise,height,formed*ion,electricAge,seed,far,false);
                // The owner's live rank-three electricity lights the dust only. It does not mark the
                // column as mechanically charged or reuse the separate paid pulse/overcast state.
                if (sparking>=.003)
                    wrappedArcs(zone,age,spinAge,rise,height,formed*sparking*(ion>.05?.69:.91),
                            age+2.8,seed+97139L,far,true);
            }

            // Short staggered sheets of static advect with the dust. They only illuminate this
            // funnel and are unrelated to lightning hits, camera effects or terrain.
            private static Static staticCharge(Zone zone,double elapsed,double spinAge,long seed,double ion) {
                if (elapsed<0) return null;
                long beat=(long)(elapsed/16);
                seed+=beat*27941297L;
                double t=elapsed-beat*16-(beat==0 ? 0 : 1+5*dustNoise(seed,20));
                if (t<0 || t>=8.8) return null;
                double peak=smooth(t/.86)*(1-smooth((t-1.04)/3.2));
                double glimmer=.49*smooth((t-4.15)/1.05)*(1-smooth((t-5.40)/3.4));
                double gain=ion*Math.max(peak,glimmer);
                if (gain<.015) return null;
                double turn=zone.spin+spinAge*.183+TAU*dustNoise(seed,13);
                Arc main=new Arc(seed,turn,.29+.38*dustNoise(seed,14),
                        .60+.77*dustNoise(seed,15),.22+.20*dustNoise(seed,16),gain);
                Arc echo=new Arc(seed+17419,turn+Math.PI+(dustNoise(seed,17)-.5)*.62,
                        .26+.45*dustNoise(seed,18),.53+.64*dustNoise(seed,19),.19+.15*dustNoise(seed,21),gain*.52);
                return new Static(main,echo);
            }

            private static int ionTint(int rgb,double weight) {
                int r=rgb>>16&255,g=rgb>>8&255,b=rgb&255;
                return ((int)(r+(202-r)*weight)<<16)|((int)(g+(216-g)*weight)<<8)|(int)(b+(248-b)*weight);
            }

            private void staticArc(Zone zone,double age,double rise,double height,double formed,Arc arc,boolean far) {
                int n=far?7:11;
                double gain=formed*arc.power;
                Vec3 prev=staticPoint(zone,age,rise,height,arc,0,0,0);
                double width=far?.141:.095;
                for (int i=1;i<=n;i++) {
                    double t=i/(double)n;
                    double twist=(dustNoise(arc.seed,i+24)-.5)*.16;
                    double lo=(dustNoise(arc.seed,i+42)-.5)*.083;
                    Vec3 next=staticPoint(zone,age,rise,height,arc,t,twist,lo);
                    double amp=gain*(.34+.66*Math.sin(Math.PI*(i-.5)/n));
                    staticLine(prev,next,width,amp);
                    if (i==n/2 || !far && i==n-3) {
                        double side=i==n/2 ? 1 : -1;
                        Vec3 elbow=staticPoint(zone,age,rise,height,arc,t+.065,twist+side*.23,lo+.038);
                        Vec3 tip=staticPoint(zone,age,rise,height,arc,t+.135,twist+side*.42,lo+.018);
                        staticLine(next,elbow,width*.67,amp*.73);
                        staticLine(elbow,tip,width*.43,amp*.43);
                    }
                    prev=next;
                }
            }

            private static Vec3 staticPoint(Zone zone,double age,double rise,double height,Arc arc,double t,double twist,double loft) {
                double u=Mth.clamp(arc.center+(t-.5)*arc.lift+loft,.12,.88);
                double theta=arc.angle+(t-.5)*arc.sweep+twist;
                // Ends remain inside the dust while the middle crawls out just beyond the ragged wall.
                double radial=wall(u)*(.50+.50*rise)+(.98*Math.sin(Math.PI*t)-.19)*rise;
                return polar(spine(zone,age,u),theta,radial,.14+height*u);
            }

            private void staticLine(Vec3 a,Vec3 b,double width,double alpha) {
                Vec3 d=b.subtract(a);
                if (d.lengthSqr()<.000003) return;
                Vec3 side=d.cross(a.lerp(b,.5).subtract(camera)).normalize().scale(width);
                Rail first=new Rail(a,side,alpha*near(a)),last=new Rail(b,side,alpha*near(b));
                strip(first,last,-1,0,0x7f91e2,1,0,.51);
                strip(first,last, 0,1,0x7f91e2,1,.51,0);
                strip(first,last,-1,0,0xebf4ff,.34,0,.96);
                strip(first,last, 0,1,0xebf4ff,.34,.96,0);
            }

            private void wrappedArcs(Zone zone,double age,double spinAge,double rise,double height,double glow,
                                     double electricAge,long seed,boolean far,boolean gold) {
                // Two low and two high staggered discharges; the lower pair are on opposite sides
                // so a nearby player can see the electrical sheath without looking over the funnel.
                int nodes=far ? 9 : 13;
                for (int band=0;band<(gold&&far?3:4);band++) {
                    boolean low=(band&1)==0;
                    double period=7.8+band*.50, clock=electricAge+band*2.49+.38;
                    long beat=(long)Math.floor(clock/period), sample=seed+band*59407L+beat*106489L;
                    double phase=clock-beat*period;
                    double pulse=.84+.16*dustNoise(sample,0);
                    double active=4.82+.91*dustNoise(sample,1);
                    double gain=glow*pulse*smooth(phase/.59)*smooth((active-phase)/1.19);
                    if (gain<.02) continue;
                    double turn=zone.spin+spinAge*.210+band*TAU/4+(dustNoise(sample,2)-.5)*.57+(gold?1.02:0);
                    double focus=(low ? .245+band*.049 : .46+band*.056)+(dustNoise(sample,3)-.5)*.079;
                    double sweep=1.17+.53*dustNoise(sample,4);
                    double lift=.24+.105*dustNoise(sample,5);
                    double width=(far?.29:.233)*(low?1.12:.91)*(.92+.13*dustNoise(sample,6));
                    Vec3 prev=wrapPoint(zone,age,rise,height,turn,focus,sweep,lift,0,0,0,0);
                    for (int i=1;i<=nodes;i++) {
                        double t=i/(double)nodes;
                        double theta=(dustNoise(sample,i+14)-.5)*.15;
                        double dy=(dustNoise(sample,i+31)-.5)*.090;
                        double outward=(dustNoise(sample,i+63)-.5)*.37;
                        Vec3 next=wrapPoint(zone,age,rise,height,turn,focus,sweep,lift,t,theta,dy,outward);
                        double crest=Math.sin(Math.PI*(i-.5)/nodes);
                        double a=gain*(.48+.52*crest);
                        wrapLine(prev,next,width*(.64+.36*crest)*(gold?1.18:1),a,gold);
                        if (i==nodes/3 || i==nodes*2/3) {
                            double sign=i==nodes/3 ? -1 : 1;
                            Vec3 elbow=wrapPoint(zone,age,rise,height,turn,focus,sweep,lift,t+.084,
                                    theta+sign*.25,dy-sign*.057,outward+.20);
                            Vec3 tip=wrapPoint(zone,age,rise,height,turn,focus,sweep,lift,t+.19,
                                    theta+sign*.42,dy-sign*.096,outward+.13);
                            wrapLine(next,elbow,width*.65,a*.80,gold);
                            wrapLine(elbow,tip,width*.44,a*.58,gold);
                        }
                        prev=next;
                    }
                }
            }

            private static Vec3 wrapPoint(Zone zone,double age,double rise,double height,double turn,double focus,
                                          double sweep,double lift,double t,double theta,double dy,double outward) {
                double along=Mth.clamp(t,0,1);
                double u=Mth.clamp(focus+(along-.5)*lift+dy,.13,.86);
                double angle=turn+(along-.5)*sweep+theta;
                // Keep most of the white core out past the opaque inner wall and attached to the wind,
                // with endpoints disappearing into the dust instead of falling to targets on the ground.
                double sheath=.77+1.08*Math.sin(Math.PI*along)+outward;
                double radius=wall(u)*(.50+.50*rise)+sheath*rise;
                return polar(spine(zone,age,u),angle,radius,.14+height*u);
            }

            private void wrapLine(Vec3 a,Vec3 b,double width,double alpha,boolean gold) {
                Vec3 d=b.subtract(a);
                double length=d.lengthSqr();
                if (length<.000003) return;
                double k=Mth.clamp(camera.subtract(a).dot(d)/length,0,1);
                double safety=smooth((camera.distanceTo(a.add(d.scale(k)))-.37)/.92);
                if (alpha*safety<.012) return;
                Vec3 side=d.cross(a.lerp(b,.5).subtract(camera)).normalize().scale(width);
                Rail first=new Rail(a,side,alpha*safety),last=new Rail(b,side,alpha*safety);
                strip(first,last,-1,0,gold?0xb87429:0x598cec,1,0,.53);
                strip(first,last, 0,1,gold?0xb87429:0x598cec,1,.53,0);
                strip(first,last,-1,0,gold?0xffbf46:0x9fd5ff,.62,0,.84);
                strip(first,last, 0,1,gold?0xffbf46:0x9fd5ff,.62,.84,0);
                strip(first,last,-1,0,gold?0xfff7ce:0xf5fdff,.32,0,1);
                strip(first,last, 0,1,gold?0xfff7ce:0xf5fdff,.32,1,0);
            }

            private void puff(Vec3 at,double width,double height,double tilt,int rgb,double alpha,long seed) {
                // Radial feathering turns each patch into soft dust rather than a sprite with a visible border.
                double distance=at.distanceTo(camera);
                alpha*=smooth((distance-Math.max(width,height)*.48-.18)/1.28);
                if (alpha<.012) return;
                Vec3 forward=camera.subtract(at).normalize();
                Vec3 horizontal=forward.cross(new Vec3(0,1,0)).normalize();
                if (horizontal.lengthSqr()<.01) horizontal=new Vec3(1,0,0);
                Vec3 vertical=horizontal.cross(forward).normalize();
                if (vertical.lengthSqr()<.01) vertical=new Vec3(0,1,0);
                Vec3 across=horizontal.scale(Math.cos(tilt)).add(vertical.scale(Math.sin(tilt))).scale(width);
                Vec3 up=vertical.scale(Math.cos(tilt)).subtract(horizontal.scale(Math.sin(tilt))).scale(height);
                Vec3 inner=null,edge=null;
                double previous=0;
                final int n=8;
                for (int i=0;i<=n;i++) {
                    int k=i%n;
                    double angle=TAU*k/n;
                    Vec3 direction=across.scale(Math.cos(angle)).add(up.scale(Math.sin(angle)));
                    double roll=.76+.42*dustNoise(seed,k+23);
                    Vec3 nextEdge=at.add(direction.scale(roll));
                    Vec3 nextInner=at.add(direction.scale(roll*(.38+.19*dustNoise(seed,k+31))));
                    double weight=alpha*(.44+.26*dustNoise(seed,k+47));
                    if (inner!=null) {
                        vertex(at,rgb,alpha); vertex(inner,rgb,previous); vertex(nextInner,rgb,weight); vertex(at,rgb,alpha);
                        vertex(inner,rgb,previous);vertex(edge,rgb,0);vertex(nextEdge,rgb,0);vertex(nextInner,rgb,weight);
                    }
                    inner=nextInner;edge=nextEdge;previous=weight;
                }
            }

            private double near(Vec3 point) {
                return smooth((point.distanceTo(camera)-.21)/.72);
            }

            private record Rail(Vec3 center,Vec3 side,double gain) {}

            private void dustRibbon(Rail a,Rail b,int color) {
                strip(a,b,-1,0,color,1,0,.92);
                strip(a,b, 0,1,color,1,.92,0);
            }

            private void strip(Rail a,Rail b,double from,double to,int rgb,double width,double outside,double inside) {
                vertex(a.center.add(a.side.scale(from*width)),rgb,outside*a.gain);
                vertex(b.center.add(b.side.scale(from*width)),rgb,outside*b.gain);
                vertex(b.center.add(b.side.scale(to*width)),rgb,inside*b.gain);
                vertex(a.center.add(a.side.scale(to*width)),rgb,inside*a.gain);
            }

            private void vertex(Vec3 p,int rgb,double alpha) {
                Vec3 v=p.subtract(camera);
                out.vertex(v.x*sx,v.y*sy,v.z*sx)
                        .color(rgb>>16&255,rgb>>8&255,rgb&255,Mth.clamp((int)(255*alpha),0,255)).endVertex();
            }
        }

        private static final class WindMaterial extends RenderType {
            private WindMaterial() {
                super("storm_reverse_vortex_base",DefaultVertexFormat.POSITION_COLOR,VertexFormat.Mode.QUADS,
                        256,false,false,()->{},()->{});
            }

            static RenderType type() {
                return create("xgeneration_storm_reverse_vortex",DefaultVertexFormat.POSITION_COLOR,
                        VertexFormat.Mode.QUADS,32768,false,true,CompositeState.builder()
                                .setShaderState(new ShaderStateShard(GameRenderer::getPositionColorShader))
                                .setTransparencyState(TRANSLUCENT_TRANSPARENCY).setCullState(NO_CULL)
                                .setDepthTestState(LEQUAL_DEPTH_TEST).setWriteMaskState(COLOR_WRITE)
                                .createCompositeState(false));
            }
        }
    }
}
