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
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/** Accepted Lv2 local weather and the visual conduit from a selected native sky tile. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,bus=Mod.EventBusSubscriber.Bus.MOD)
public final class StormLevelTwoWeatherFx {
    private static final int FIELD=0, CHARGE=1, BUILDUP=2;
    private static final int MAX_LIFE=StormLevelTwoWeather.LIFE, CAP=StormLevelTwoWeather.CHARGE_TICKS;
    private static final int FULL=255, MAX_RESERVES=256, BUILD_GOAL=100;
    private static final double RADIUS=StormLevelTwoWeather.RADIUS;
    private static final double NATURAL_RADIUS=StormLevelTwoWeather.NATURAL_VIEW_RADIUS;
    private static SimpleChannel channel;

    private StormLevelTwoWeatherFx() {}

    @SubscribeEvent
    public static void setup(FMLCommonSetupEvent event) {
        if (channel!=null) return;
        // Older clients reject active field lifetimes over three minutes.
        channel=NetworkRegistry.newSimpleChannel(XGeneration.id("storm_lv2_weather_fx"),()->"6","6"::equals,"6"::equals);
        channel.registerMessage(0,Cue.class,Cue::encode,Cue::decode,(cue,context)->{
            var ctx=context.get();
            if (cue.valid()) ctx.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->Client.accept(cue)));
            ctx.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    static void field(ServerLevel level,int owner,long castId,Vec3 anchor,int remaining,int[] cloudReserves) {
        field(level,owner,castId,anchor,remaining,cloudReserves,false);
    }

    static void field(ServerLevel level,int owner,long castId,Vec3 anchor,int remaining,int[] cloudReserves,
                      boolean natural) {
        if (cloudReserves==null || cloudReserves.length>MAX_RESERVES) return;
        send(level,new Cue(level.dimension().location(),owner,castId,anchor,FIELD,remaining,
                cloudReserves.clone(),null,0,0,-1,FULL,natural));
    }

    /** Artificial field reserve snapshots follow the actual viewer, not the caster's old location. */
    static void fieldFor(ServerLevel level,ServerPlayer viewer,int owner,long castId,Vec3 anchor,int remaining,
                         int[] cloudReserves) {
        if (channel==null || viewer==null || viewer.serverLevel()!=level || cloudReserves==null
                || cloudReserves.length>MAX_RESERVES) return;
        Cue cue=new Cue(level.dimension().location(),owner,castId,anchor,FIELD,remaining,
                cloudReserves.clone(),null,0,0,-1,FULL,false);
        if (cue.valid() && horizontal(cue.anchor,viewer.position())<=RADIUS*RADIUS)
            channel.send(PacketDistributor.PLAYER.with(()->viewer),cue);
    }

    static void charge(ServerLevel level,int owner,long castId,Vec3 anchor,Vec3 cloud,int progress,int event,
                       int tileKey,int remainingRatio) {
        charge(level,owner,castId,anchor,cloud,progress,event,tileKey,remainingRatio,false);
    }

    static void charge(ServerLevel level,int owner,long castId,Vec3 anchor,Vec3 cloud,int progress,int event,
                       int tileKey,int remainingRatio,boolean natural) {
        send(level,new Cue(level.dimension().location(),owner,castId,anchor,CHARGE,0,null,cloud,progress,
                event,tileKey,remainingRatio,natural));
    }

    static void buildup(ServerLevel level,int owner,long castId,Vec3 anchor,int progress) {
        send(level,new Cue(level.dimension().location(),owner,castId,anchor,BUILDUP,0,null,null,
                progress,0,-1,FULL,false));
    }

    private static void send(ServerLevel level,Cue cue) {
        if (channel==null || !cue.valid()) return;
        double radius=radius(cue.natural);
        for (var player:level.players()) {
            if (horizontal(cue.anchor,player.position())<=radius*radius)
                channel.send(PacketDistributor.PLAYER.with(()->player),cue);
        }
    }

    private record Cue(ResourceLocation dimension,int owner,long id,Vec3 anchor,int kind,int remaining,
                       int[] reserves,Vec3 cloud,int progress,int event,int tile,int ratio,boolean natural) {
        void encode(FriendlyByteBuf buf) {
            buf.writeResourceLocation(dimension);
            buf.writeVarInt(owner);buf.writeVarLong(id);
            point(buf,anchor);buf.writeByte(kind);
            if (kind==FIELD) {
                buf.writeBoolean(natural);buf.writeVarInt(remaining);buf.writeVarIntArray(reserves);
            } else if (kind==BUILDUP) {
                buf.writeByte(progress);
            } else if (kind==CHARGE) {
                buf.writeBoolean(natural);buf.writeByte(event);buf.writeShort(tile);buf.writeByte(ratio);
                if (event!=0) { point(buf,cloud);buf.writeByte(progress); }
            }
        }

        static Cue decode(FriendlyByteBuf buf) {
            var dim=buf.readResourceLocation();
            int owner=buf.readVarInt(); long id=buf.readVarLong();
            var anchor=point(buf);
            int kind=buf.readUnsignedByte();
            if (kind==FIELD) {
                boolean natural=buf.readBoolean();
                return new Cue(dim,owner,id,anchor,kind,buf.readVarInt(),
                        buf.readVarIntArray(MAX_RESERVES),null,0,0,-1,FULL,natural);
            }
            if (kind==BUILDUP) return new Cue(dim,owner,id,anchor,kind,0,null,null,buf.readUnsignedByte(),0,-1,FULL,false);
            if (kind!=CHARGE) return new Cue(dim,owner,id,anchor,kind,0,null,null,0,0,-1,FULL,false);
            boolean natural=buf.readBoolean();
            int event=buf.readUnsignedByte(),tile=buf.readUnsignedShort(),ratio=buf.readUnsignedByte();
            if (event==0) return new Cue(dim,owner,id,anchor,kind,0,null,null,0,event,tile,ratio,natural);
            return new Cue(dim,owner,id,anchor,kind,0,null,point(buf),buf.readUnsignedByte(),event,tile,ratio,natural);
        }

        boolean valid() {
            if (owner<0 || id<0 || !finite(anchor)) return false;
            if (kind==FIELD) {
                int limit=natural ? StormLevelTwoWeather.NATURAL_SNAPSHOT_TICKS : MAX_LIFE;
                if (remaining<0 || remaining>limit || reserves==null || reserves.length>MAX_RESERVES) return false;
                for (int entry:reserves) if (entry<0 || entry>0xffffff) return false;
                return true;
            }
            if (kind==BUILDUP) return !natural && progress>=0 && progress<=BUILD_GOAL;
            if (kind!=CHARGE || event<0 || event>2 || tile<0 || tile>65535 || ratio<0 || ratio>FULL
                    || !StormLevelTwoCloudMap.opaque(tile&255,tile>>>8)) return false;
            double reach=radius(natural)+8;
            return event==0 || finite(cloud) && progress>=0 && progress<=CAP
                    && horizontal(anchor,cloud)<=reach*reach
                    && cloud.y>=StormLevelTwoCloudMap.BASE_Y-.10
                    && cloud.y<=StormLevelTwoCloudMap.BASE_Y+StormLevelTwoCloudMap.HEIGHT+.10;
        }
    }

    private static boolean finite(Vec3 p) {
        return p!=null && Double.isFinite(p.x) && Double.isFinite(p.y) && Double.isFinite(p.z)
                && Math.abs(p.x)<30_000_000 && Math.abs(p.z)<30_000_000 && Math.abs(p.y)<4096;
    }

    private static int key(int x,int z) { return (z&255)<<8 | (x&255); }

    private static double radius(boolean natural) { return natural ? NATURAL_RADIUS : RADIUS; }

    private static double horizontal(Vec3 a,Vec3 b) {
        double x=a.x-b.x,z=a.z-b.z;
        return x*x+z*z;
    }

    private static void point(FriendlyByteBuf buf,Vec3 p) { buf.writeDouble(p.x).writeDouble(p.y).writeDouble(p.z); }
    private static Vec3 point(FriendlyByteBuf buf) { return new Vec3(buf.readDouble(),buf.readDouble(),buf.readDouble()); }

    @Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
    public static final class Client {
        private static final int MAX_FIELDS=16, FIELD_LEASE=55, HELD_LEASE=14, FINISH_LEASE=8, MAX_CHARGES_DRAW=4;
        private static final int RAIN_GRID=10, GRID_SIZE=RAIN_GRID*2+1;
        private static final int OVERVIEW_GRID=13, OVERVIEW_STEP=4, OVERVIEW_SIZE=OVERVIEW_GRID*2+1;
        static final double RAIN_CEILING=StormLevelTwoCloudMap.BASE_Y-.12;
        private static final double NATIVE_CLOUD_TOP=StormLevelTwoCloudMap.BASE_Y+StormLevelTwoCloudMap.HEIGHT;
        private static final double UPPER_SHELF_GAP=128, UPPER_SHELF_AHEAD=15, UPPER_CELL=21;
        private static final int BUILD_LEASE=20, BUILD_FADE=17, RAIN_MATURE=60;
        private static final int SHEET_FIRST=80, SHEET_FIRST_JITTER=22, SHEET_PERIOD=246, SHEET_JITTER=56, THUNDER_DELAY=18;
        private static final int BLUE=0x7199ec, SKY_LIGHT=0xc7ddff, WHITE=0xf3fbff;
        private static final Vec3 UP=new Vec3(0,1,0), SIDE=new Vec3(1,0,0);
        private static final RenderType RAIN=WeatherMaterial.rain(), BOLT=WeatherMaterial.bolt();
        private static final MultiBufferSource.BufferSource BUFFER=MultiBufferSource.immediate(new BufferBuilder(24576));
        private static final Map<Integer,Field> FIELDS=new HashMap<>();
        private static final Map<Integer,Build> BUILDS=new HashMap<>();
        private static final Map<Integer,Charge> CHARGES=new HashMap<>();
        // Natural weather keeps a separate reserve/lease namespace. It must never enter
        // the synthetic bank, rain, dark sky, cloud sheet or thunder loops above and below.
        private static final Map<Integer,Field> NATURAL_FIELDS=new HashMap<>();
        private static final Map<Integer,Charge> NATURAL_CHARGES=new HashMap<>();
        private static final int[] GROUND=new int[GRID_SIZE*GRID_SIZE];
        private static final int[] OVERVIEW_GROUND=new int[OVERVIEW_SIZE*OVERVIEW_SIZE];
        private static ClientLevel world;
        private static int groundX,groundZ,overviewX,overviewZ;
        private static long groundStamp=Long.MIN_VALUE, overviewStamp=Long.MIN_VALUE, lastThunder=Long.MIN_VALUE;

        private record Field(long id,Vec3 anchor,long birth,long end,long lease,Map<Integer,Integer> reserves,
                             double fromSky,double fromRain) {
            int reserve(int key) { return reserves.getOrDefault(key,FULL); }

            double sky(double now) { return Mth.lerp(smooth((now-birth)/28),fromSky,1)*smooth((end-now)/28); }

            double rain(double now) { return Mth.lerp(smooth((now-birth)/RAIN_MATURE),fromRain,1)*smooth((end-now)/28); }

            Field applyReserve(int key,int left) {
                if (reserve(key)==left || !reserves.containsKey(key) && reserves.size()>=MAX_RESERVES) return this;
                var next=new HashMap<>(reserves);
                if (left==FULL) next.remove(key);
                else next.put(key,left);
                return new Field(id,anchor,birth,end,lease,Map.copyOf(next),fromSky,fromRain);
            }
        }

        private record Build(long id,Vec3 anchor,int progress,long mark,double fromSky,double fromRain) {
            boolean live(double now) { return now>=mark && now-mark<(progress==0?BUILD_FADE:BUILD_LEASE+BUILD_FADE); }

            double sky(double now) { return amount(now,fromSky,.18+.64*smooth(progress/(double)BUILD_GOAL)); }

            double rain(double now) { return amount(now,fromRain,.39*smooth((progress-45d)/(BUILD_GOAL-45))); }

            private double amount(double now,double from,double target) {
                double age=now-mark;
                if (progress==0) return from*(1-smooth(age/BUILD_FADE));
                return Mth.lerp(smooth(age/5.5),from,target)*(1-smooth((age-BUILD_LEASE)/BUILD_FADE));
            }
        }

        private record Bank(Vec3 anchor,double strength,double shade) {}

        private record Charge(long id,int owner,Vec3 anchor,Vec3 cloud,int progress,long mark,boolean finished,
                              int tile,int ratio,double previous,boolean natural) {
            double reserve(double now) {
                // Terminal zero must be visually empty; ordinary drain samples ease together.
                return ratio==0?0:Mth.lerp(smooth((now-mark+.35)/5),previous,ratio);
            }
        }

        private record Pick(Vec3 p,int x,int z,boolean locked,double reserve,boolean natural) {
            Pick reserve(double left) { return new Pick(p,x,z,locked,left,natural); }
            Pick natural(boolean flag) { return new Pick(p,x,z,locked,reserve,flag); }
        }

        private record Sheet(int x,int z,long at,long seed,int ratio) {}

        private static void useLevel(ClientLevel next) {
            if (world==next) return;
            world=next;
            FIELDS.clear();
            BUILDS.clear();
            CHARGES.clear();
            NATURAL_FIELDS.clear();
            NATURAL_CHARGES.clear();
            groundStamp=overviewStamp=lastThunder=Long.MIN_VALUE;
        }

        private static boolean live(Field f,double now) { return now>=f.birth && now<Math.min(f.end,f.lease); }

        private static boolean live(Charge c,double now) {
            return now>=c.mark && now-c.mark<(c.finished?FINISH_LEASE:HELD_LEASE);
        }

        private static boolean naturalSky() {
            return world!=null && world.dimensionType().hasSkyLight()
                    && world.dimensionType().effectsLocation().equals(BuiltinDimensionTypes.OVERWORLD_EFFECTS)
                    && (world.isRaining() || world.isThundering());
        }

        private static Charge currentCharge(int owner,double now) {
            Charge local=CHARGES.get(owner), natural=NATURAL_CHARGES.get(owner);
            if (local!=null && !live(local,now)) local=null;
            if (natural==null || !live(natural,now) || !naturalSky()) return local;
            if (local==null || local.finished && !natural.finished || local.finished==natural.finished && natural.mark>local.mark)
                return natural;
            return local;
        }

        private static Charge currentCharge(AbstractClientPlayer player) {
            return player==null || world==null || player.level()!=world || !player.isAlive()
                    ? null : currentCharge(player.getId(),world.getGameTime());
        }

        public static boolean absorbing(AbstractClientPlayer player) {
            Charge c=currentCharge(player);
            return c!=null && !c.finished && c.ratio>0;
        }

        static Vec3 chargeTarget(AbstractClientPlayer player) {
            Charge c=currentCharge(player);
            return c!=null && !c.finished && c.ratio>0 ? c.cloud : null;
        }

        static int chargeProgress(AbstractClientPlayer player) {
            Charge c=currentCharge(player);
            return c!=null ? c.progress : 0;
        }

        private static void accept(Cue cue) {
            var mc=Minecraft.getInstance();
            useLevel(mc.level);
            if (world==null || mc.player==null || !world.dimension().location().equals(cue.dimension)) return;
            var fields=cue.natural ? NATURAL_FIELDS : FIELDS;
            var charges=cue.natural ? NATURAL_CHARGES : CHARGES;
            Field old=fields.get(cue.owner);
            if (cue.kind==FIELD && cue.remaining==0) {
                if (old!=null && old.id==cue.id) fields.remove(cue.owner);
                Charge charge=charges.get(cue.owner);
                if (charge!=null && charge.id==cue.id) charges.remove(cue.owner);
                return;
            }
            long now=world.getGameTime();
            if (cue.kind==BUILDUP && cue.progress==0) {
                Build build=BUILDS.get(cue.owner);
                if (build!=null && build.id==cue.id && build.progress>0)
                    BUILDS.put(cue.owner,new Build(build.id,build.anchor,0,now,build.sky(now),build.rain(now)));
                return;
            }
            double view=radius(cue.natural)+4;
            if (horizontal(cue.anchor,mc.player.position())>view*view) return;
            if (cue.kind==BUILDUP) {
                Build build=BUILDS.get(cue.owner);
                if (old!=null && old.id>=cue.id || build!=null && build.id>cue.id
                        || build==null && BUILDS.size()>=MAX_FIELDS) return;
                double sky=build!=null ? build.sky(now):0, rain=build!=null ? build.rain(now):0;
                BUILDS.put(cue.owner,new Build(cue.id,cue.anchor,cue.progress,now,sky,rain));
                return;
            }
            if (cue.kind==CHARGE) {
                Charge charge=charges.get(cue.owner);
                if (charge!=null && charge.id>cue.id || old!=null && old.id>cue.id) return;
                if (old!=null && old.id==cue.id) fields.put(cue.owner,old.applyReserve(cue.tile,cue.ratio));
                if (cue.event==0) {
                    if (charge!=null && charge.id==cue.id) charges.remove(cue.owner);
                    return;
                }
                if (charge==null && charges.size()>=MAX_FIELDS) return;
                double before=charge!=null && charge.id==cue.id && charge.tile==cue.tile
                        ? charge.reserve(now) : cue.ratio;
                charges.put(cue.owner,new Charge(cue.id,cue.owner,cue.anchor,cue.cloud,cue.progress,now,cue.event==2,
                        cue.tile,cue.ratio,before,cue.natural));
                return;
            }
            if (old!=null && old.id>cue.id || old==null && fields.size()>=MAX_FIELDS) return;
            boolean keeping=old!=null && old.id==cue.id;
            long birth=keeping ? old.birth : cue.natural ? now : now-(MAX_LIFE-cue.remaining);
            long end=now+cue.remaining, lease=Math.min(end,now+FIELD_LEASE);
            // Promote the same viewer-local envelope instead of turning the sky clear then on again.
            Build build=cue.natural ? null : BUILDS.get(cue.owner);
            boolean commit=!keeping && build!=null && build.id<=cue.id;
            double sky=keeping ? old.fromSky : commit ? build.sky(now):0;
            double rain=keeping ? old.fromRain : commit ? build.rain(now):0;
            if (commit) BUILDS.remove(cue.owner);
            var reserves=new HashMap<Integer,Integer>(cue.reserves.length+1);
            for (int packed:cue.reserves) {
                int left=packed&255;
                if (left<FULL) reserves.put(packed>>>8,left);
            }
            fields.put(cue.owner,new Field(cue.id,cue.anchor,birth,end,lease,Map.copyOf(reserves),sky,rain));
        }

        @SubscribeEvent
        public static void tick(TickEvent.ClientTickEvent event) {
            if (event.phase!=TickEvent.Phase.END) return;
            var mc=Minecraft.getInstance();
            StormVortexFanFx.Client.tickFromWeather(mc);
            StormSparkingFx.tickFromWeather(mc);
            useLevel(mc.level);
            if (world==null) return;
            long now=world.getGameTime();
            FIELDS.values().removeIf(f->!live(f,now));
            BUILDS.values().removeIf(b->!b.live(now));
            CHARGES.values().removeIf(c->!live(c,now));
            NATURAL_FIELDS.values().removeIf(f->!live(f,now));
            NATURAL_CHARGES.values().removeIf(c->!live(c,now));
            if (mc.player!=null && !mc.isPaused()) thunder(mc,now);
        }

        @SubscribeEvent
        public static void logout(ClientPlayerNetworkEvent.LoggingOut event) { useLevel(null); }

        /** Two nearby observers derive the same occasional cloud flash from the existing field identity. */
        private static Sheet sheet(Field field,double now,double from,double until) {
            double elapsed=now-field.birth-SHEET_FIRST;
            if (elapsed<0) return null;
            long cycle=(long)(elapsed/SHEET_PERIOD);
            long seed=field.id*138491L+cycle*882377L+BlockPos.containing(field.anchor).asLong()*27L;
            long at=field.birth+SHEET_FIRST+cycle*SHEET_PERIOD+(long)((cycle==0?SHEET_FIRST_JITTER:SHEET_JITTER)*hash(seed,1));
            if (now-at<from || now-at>=until) return null;
            double drift=StormLevelTwoCloudMap.drift(at,0);
            for (int i=0;i<32;i++) {
                double angle=6.28318530718*hash(seed,i*3+7);
                double r=7+45*Math.sqrt(hash(seed,i*3+8));
                int x=StormLevelTwoCloudMap.tileX(field.anchor.x+r*Math.cos(angle),drift);
                int z=StormLevelTwoCloudMap.tileZ(field.anchor.z+r*Math.sin(angle));
                int left=field.reserve(key(x,z));
                if (left>0 && StormLevelTwoCloudMap.opaque(x,z)
                        && horizontal(field.anchor,StormLevelTwoCloudMap.center(x,z,drift))<(RADIUS-8)*(RADIUS-8))
                    return new Sheet(x,z,at,seed,left);
            }
            return null;
        }

        private static void thunder(Minecraft mc,long now) {
            if (lastThunder!=Long.MIN_VALUE && now-lastThunder<98 || FIELDS.isEmpty()) return;
            Vec3 listener=mc.player.getEyePosition();
            Sheet loudest=null;
            double strength=0;
            for (var entry:FIELDS.entrySet()) {
                Field f=entry.getValue();
                if (!live(f,now) || horizontal(f.anchor,listener)>=RADIUS*RADIUS) continue;
                Charge charge=CHARGES.get(entry.getKey());
                if (charge!=null && live(charge,now)) continue;
                double weight=smooth((RADIUS-Math.sqrt(horizontal(f.anchor,listener)))/13);
                if (weight<=strength+.002) continue;
                Sheet candidate=sheet(f,now,THUNDER_DELAY,THUNDER_DELAY+3);
                if (candidate!=null) {
                    double volume=weight*(.47+.53*(candidate.ratio/(double)FULL));
                    if (volume>strength) { loudest=candidate;strength=volume; }
                }
            }
            if (loudest==null) return;
            Vec3 cloud=StormLevelTwoCloudMap.center(loudest.x,loudest.z,StormLevelTwoCloudMap.drift(now,0));
            Vec3 heading=cloud.subtract(listener).multiply(1,.40,1);
            // Thunder is heard below the same selected cloud direction, even far below its Y=192 face.
            Vec3 source=listener.add(heading.scale(Math.min(1,9.2/Math.max(1,heading.length()))));
            world.playLocalSound(source.x,source.y,source.z,SoundEvents.LIGHTNING_BOLT_THUNDER,SoundSource.WEATHER,
                    (float)(.38+.41*strength),(float)(.78+.08*hash(loudest.seed,214)),false);
            lastThunder=now;
        }

        private static double edge(Vec3 a,Vec3 b) {
            return smooth((RADIUS-Math.sqrt(horizontal(a,b)))/16);
        }

        private static double blend(Vec3 position,double now,boolean rain) {
            double gain=0;
            for (Field f:FIELDS.values()) if (live(f,now))
                gain=Math.max(gain,edge(position,f.anchor)*(rain?f.rain(now):f.sky(now)));
            for (Build b:BUILDS.values()) if (b.live(now))
                gain=Math.max(gain,edge(position,b.anchor)*(rain?b.rain(now):b.sky(now)));
            return gain;
        }

        private static Bank strongestBank(Vec3 position,double now) {
            Bank main=null;
            double best=0;
            for (Field f:FIELDS.values()) if (live(f,now)) {
                double strength=f.sky(now),shade=edge(position,f.anchor)*strength;
                if (shade>best) { best=shade;main=new Bank(f.anchor,strength,shade); }
            }
            for (Build b:BUILDS.values()) if (b.live(now)) {
                double strength=b.sky(now),shade=edge(position,b.anchor)*strength;
                if (shade>best) { best=shade;main=new Bank(b.anchor,strength,shade); }
            }
            return main;
        }

        public static float overcast(float partial) {
            var mc=Minecraft.getInstance();
            if (world==null || world!=mc.level || mc.player==null) return 0;
            return (float)blend(mc.gameRenderer.getMainCamera().getPosition(),world.getGameTime()+partial,false);
        }

        /** Align only the native cloud drift with the server-authored cloud geometry, not rain or sky tint. */
        public static int nativeCloudTicks(int vanilla) {
            var mc=Minecraft.getInstance();
            if (world==null || world!=mc.level || mc.player==null) return vanilla;
            long now=world.getGameTime();
            Vec3 p=mc.gameRenderer.getMainCamera().getPosition();
            for (Field f:FIELDS.values()) {
                if (live(f,now) && horizontal(p,f.anchor)<RADIUS*RADIUS)
                    return StormLevelTwoCloudMap.nativeTicks(now);
            }
            for (Build b:BUILDS.values()) if (b.live(now) && horizontal(p,b.anchor)<RADIUS*RADIUS)
                return StormLevelTwoCloudMap.nativeTicks(now);
            if (naturalSky()) {
                int flight=StormControls.flightFxState(mc.player);
                if ((flight==1 || flight==3) && StormControls.visualLevelTwo(mc.player)
                        && StormLevelTwoWeather.naturalExposed(world,mc.player.getEyePosition()))
                    return StormLevelTwoCloudMap.nativeTicks(now);
                for (Field f:NATURAL_FIELDS.values()) if (live(f,now) && horizontal(p,f.anchor)<NATURAL_RADIUS*NATURAL_RADIUS)
                    return StormLevelTwoCloudMap.nativeTicks(now);
                for (Charge c:NATURAL_CHARGES.values()) if (live(c,now) && horizontal(p,c.anchor)<NATURAL_RADIUS*NATURAL_RADIUS)
                    return StormLevelTwoCloudMap.nativeTicks(now);
            }
            return vanilla;
        }

        @SubscribeEvent
        public static void renderLevelTwoWeather(RenderLevelStageEvent event) {
            if (event.getStage()!=RenderLevelStageEvent.Stage.AFTER_WEATHER || ShaderCompat.shadowPass()) return;
            var mc=Minecraft.getInstance();
            // Independent active fans may outlive this viewer's weather radius.
            StormVortexFanFx.Client.renderFromWeather(event,mc);
            StormSparkingFx.renderFromWeather(event,mc);
            useLevel(mc.level);
            if (world==null || mc.player==null) return;
            boolean natural=naturalSky();
            int flight=StormControls.flightFxState(mc.player);
            boolean nativePreview=natural && (flight==1 || flight==3) && StormControls.visualLevelTwo(mc.player);
            if (FIELDS.isEmpty() && BUILDS.isEmpty() && CHARGES.isEmpty()
                    && (!natural || NATURAL_CHARGES.isEmpty() && !nativePreview)) return;
            Vec3 camera=event.getCamera().getPosition();
            double now=world.getGameTime()+event.getPartialTick();
            var passMaterial = ShaderCompat.lightType(BOLT);
            Bank bank=strongestBank(camera,now);
            if (bank!=null && bank.shade>.027) {
                Draw cloudCover=new Draw(ShaderCompat.lightBuffer(BUFFER, passMaterial),camera);
                try {
                    cloudCover.bank(bank,event.getPartialTick());
                    cloudCover.upperCanopy(bank);
                }
                finally { BUFFER.endBatch(passMaterial); }
            }
            double rain=(1-.85*world.getRainLevel(event.getPartialTick()))*blend(camera,now,true);
            if (rain>.018) {
                var rainType = ShaderCompat.shaderPackActive() ? StormParticleMaterials.RAIN : RAIN;
                Draw precipitation=new Draw(StormParticleMaterials.texturedRain(BUFFER, rainType),camera);
                try { precipitation.rain(now,rain,mc.options.particles().get()!=ParticleStatus.ALL); }
                finally { BUFFER.endBatch(rainType); }
            }

            if (FIELDS.isEmpty() && CHARGES.isEmpty() && (!natural || NATURAL_CHARGES.isEmpty() && !nativePreview)) return;
            Draw electric=new Draw(ShaderCompat.lightBuffer(BUFFER, passMaterial),camera);
            try {
                int sheetCount=0;
                for (var field:FIELDS.entrySet()) {
                    Field f=field.getValue();
                    if (!live(f,now) || horizontal(f.anchor,camera)>=RADIUS*RADIUS) continue;
                    Charge charge=CHARGES.get(field.getKey());
                    if (charge!=null && live(charge,now)) continue;
                    Sheet nativeSheet=sheet(f,now,0,6.2);
                    if (nativeSheet==null) continue;
                    electric.ambient(nativeSheet,now,event.getPartialTick(),
                            smooth((RADIUS-Math.sqrt(horizontal(f.anchor,camera)))/13));
                    if (++sheetCount>=2) break;
                }
                var effects=new ArrayList<Charge>();
                for (Charge local:CHARGES.values()) if (currentCharge(local.owner,now)==local) effects.add(local);
                if (natural) for (Charge n:NATURAL_CHARGES.values()) if (currentCharge(n.owner,now)==n) effects.add(n);
                effects.sort(Comparator.comparingDouble(c->horizontal(c.anchor,camera)));
                int drawn=0;
                for (Charge effect:effects) {
                    double view=radius(effect.natural);
                    if (!live(effect,now) || horizontal(effect.anchor,camera)>view*view) continue;
                    if (drawn++>=MAX_CHARGES_DRAW) break;
                    double reserve=effect.reserve(now);
                    Pick cloud=pick(effect.cloud,event.getPartialTick(),true,effect.tile).reserve(reserve)
                            .natural(effect.natural);
                    if (!StormLevelTwoCloudMap.opaque(cloud.x,cloud.z)) continue;
                    electric.cloud(cloud,now,effect.finished ? .89 : .73+.19*effect.progress/CAP);
                    if (!(world.getEntity(effect.owner) instanceof AbstractClientPlayer actor)
                            || !actor.isAlive() || actor.isInvisibleTo(mc.player)) continue;
                    double alpha=effect.finished ? smooth((FINISH_LEASE-(now-effect.mark))/FINISH_LEASE)
                            : .87+.13*Math.sin(now*1.38+effect.owner);
                    float pt=event.getPartialTick();
                    boolean left=StormRechargePose.primaryLeft(actor);
                    boolean first=mc.options.getCameraType().isFirstPerson() && event.getCamera().getEntity()==actor
                            && !event.getCamera().isDetached();
                    Vec3 body=actor.getPosition(pt);
                    Vec3 hand=first ? StormLightningHandPose.absorptionPalm(actor,left,event)
                            : StormRechargePose.renderedPalm(actor,left,pt);
                    Vec3 other=first ? StormLightningHandPose.absorptionPalm(actor,!left,event)
                            : StormRechargePose.renderedPalm(actor,!left,pt);
                    // No guessed shoulder or camera-relative fallback. A missing native endpoint never gets electricity.
                    if (!finite(hand) || hand.distanceToSqr(body)>=9) hand=null;
                    if (!finite(other) || other.distanceToSqr(body)>=9) other=null;
                    double charge=reserve/FULL;
                    if (charge<=.001 || hand==null && other==null) continue;
                    long seed=effect.id*31+effect.owner*3+effect.tile*479L;
                    double progress=effect.finished ? CAP : Math.min(CAP,effect.progress+Math.max(0,now-effect.mark));
                    double drawing=alpha*smooth((progress+1)/10);
                    boolean two=hand!=null && other!=null && hand.distanceToSqr(other)>.0009;
                    Vec3 center=two ? hand.lerp(other,.5) : hand!=null ? hand : other;
                    Vec3 displacement=effect.cloud.subtract(center);
                    double length=displacement.length();
                    Vec3 fork=two && length>.54 ? center.add(displacement.scale(Math.min(.44,1.65/length))) : null;
                    if (fork!=null) {
                        // Both branches receive the same continuous cloud pulse, rather than a beam
                        // to one palm plus an unrelated effect across the actor's chest.
                        electric.skyToHand(cloud,effect.cloud,fork,now,seed,drawing,left?0:1,charge);
                        electric.palmBranch(fork,hand,now,seed,0,drawing,charge);
                        electric.palmBranch(fork,other,now,seed,1,drawing*.95,charge);
                    } else {
                        if (hand!=null)
                            electric.skyToHand(cloud,effect.cloud,hand,now,seed,drawing,left?0:1,charge);
                        if (other!=null && (two || hand==null))
                            electric.skyToHand(cloud,effect.cloud,other,now,seed+56131,drawing*.93,left?1:0,charge);
                    }
                    Vec3 front=Vec3.directionFromRotation(0,actor.yBodyRot);
                    Vec3 sternum=body.add(0,actor.getBbHeight()*.61,0).add(front.scale(.28));
                    double wrist=drawing*smooth((progress-3)/8);
                    if (hand!=null)
                        electric.palm(hand,hand.subtract(first?camera:sternum),now,seed,0,wrist,charge,two);
                    if (other!=null && (two || hand==null))
                        electric.palm(other,other.subtract(first?camera:sternum),now,seed,1,wrist*.96,charge,two);
                }
                Charge own=currentCharge(mc.player.getId(),now);
                if (own==null) {
                    Pick preview=preview(mc,event.getPartialTick(),now);
                    if (preview!=null) electric.cloud(preview,now,.57);
                }
            } finally { BUFFER.endBatch(passMaterial); }
        }

        private static Pick pick(Vec3 at,float partial,boolean locked,int nativeKey) {
            double drift=StormLevelTwoCloudMap.drift(world.getGameTime(),partial);
            int x=StormLevelTwoCloudMap.tileX(at.x,drift),z=StormLevelTwoCloudMap.tileZ(at.z);
            if (nativeKey>=0) {
                // The accepted periodic tile is authoritative even when a packet crossed a moving seam.
                x+=Math.floorMod((nativeKey&255)-x+128,256)-128;
                z+=Math.floorMod((nativeKey>>>8)-z+128,256)-128;
            }
            return new Pick(StormLevelTwoCloudMap.center(x,z,drift),x,z,locked,FULL,false);
        }

        private static Pick preview(Minecraft mc,float partial,double now) {
            var player=mc.player;
            if (mc.screen!=null || !player.isAlive() || player.onGround()) return null;
            int flight=StormControls.flightFxState(player);
            if (flight!=1 && flight!=3) return null;
            Vec3 eye=player.getEyePosition(partial), dir=player.getViewVector(partial);
            Field own=FIELDS.get(player.getId());
            boolean natural=own==null || !live(own,now) || horizontal(eye,own.anchor)>RADIUS*RADIUS;
            if (natural) {
                if (!StormControls.visualLevelTwo(player) || player.isShiftKeyDown()
                        || !StormLevelTwoWeather.naturalExposed(world,eye)) return null;
                own=NATURAL_FIELDS.get(player.getId());
                if (own!=null && !live(own,now)) own=null;
            }
            Vec3 anchor=natural ? player.position() : own.anchor;
            double radius=radius(natural),altitude=StormLevelTwoCloudMap.BASE_Y;
            if (StormLevelTwoWeather.acceptsAltitude(eye.y)) {
                double drift=StormLevelTwoCloudMap.drift(world.getGameTime(),partial);
                int cx=StormLevelTwoCloudMap.tileX(eye.x,drift), cz=StormLevelTwoCloudMap.tileZ(eye.z);
                Pick closest=null,empty=null;
                double activeDistance=Double.POSITIVE_INFINITY, emptyDistance=Double.POSITIVE_INFINITY;
                for (int x=cx-1;x<=cx+1;x++) for (int z=cz-1;z<=cz+1;z++) {
                    Vec3 point=StormLevelTwoWeather.absorbPoint(eye,x,z,drift);
                    if (point==null || horizontal(anchor,point)>radius*radius) continue;
                    double d=eye.distanceToSqr(point);
                    int left=own==null ? FULL : own.reserve(key(x,z));
                    if (d>(left>0?activeDistance:emptyDistance) || natural && !StormLevelTwoWeather.naturalExposed(world,point)
                            || !visibleCloud(player,eye,point)) continue;
                    Pick tile=new Pick(StormLevelTwoCloudMap.center(x,z,drift),x,z,false,left,natural);
                    if (left>0) { closest=tile;activeDistance=d; }
                    else { empty=tile;emptyDistance=d; }
                }
                // A nearby usable neighbor takes precedence over an empty cell, just like the server.
                return closest!=null ? closest : empty;
            }
            if (Math.abs(dir.y)<.13) return null;
            double length=(altitude-eye.y)/dir.y;
            if (length>288 || length<.2) return null;
            Vec3 aimed=eye.add(dir.scale(length));
            Pick tile=pick(aimed,partial,false,-1);
            return StormLevelTwoCloudMap.opaque(tile.x,tile.z) && horizontal(anchor,tile.p)<radius*radius
                    && (!natural || StormLevelTwoWeather.naturalExposed(world,aimed.add(0,.24,0)))
                    ? tile.reserve(own==null ? FULL : own.reserve(key(tile.x,tile.z))).natural(natural) : null;
        }

        private static boolean visibleCloud(AbstractClientPlayer actor,Vec3 a,Vec3 b) {
            BlockPos from=BlockPos.containing(a),to=BlockPos.containing(b);
            if (world.isOutsideBuildHeight(from) || world.isOutsideBuildHeight(to)
                    || !world.getWorldBorder().isWithinBounds(from) || !world.getWorldBorder().isWithinBounds(to)) return false;
            for (int x=Math.min(from.getX(),to.getX())>>4;x<=Math.max(from.getX(),to.getX())>>4;x++)
                for (int z=Math.min(from.getZ(),to.getZ())>>4;z<=Math.max(from.getZ(),to.getZ())>>4;z++)
                    if (!world.getChunkSource().hasChunk(x,z)) return false;
            return world.clip(new ClipContext(a,b,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,actor)).getType()
                    ==HitResult.Type.MISS;
        }

        private static void terrain(int x,int z) {
            long tick=world.getGameTime();
            if (groundStamp!=Long.MIN_VALUE && tick>=groundStamp && tick-groundStamp<7 && x==groundX && z==groundZ) return;
            groundX=x;groundZ=z;groundStamp=tick;
            for (int j=-RAIN_GRID;j<=RAIN_GRID;j++) for (int i=-RAIN_GRID;i<=RAIN_GRID;i++) {
                int px=x+i,pz=z+j;
                GROUND[(j+RAIN_GRID)*GRID_SIZE+i+RAIN_GRID]=world.hasChunkAt(new BlockPos(px,world.getMinBuildHeight(),pz))
                        ? world.getHeight(Heightmap.Types.MOTION_BLOCKING,px,pz) : Integer.MAX_VALUE;
            }
        }

        private static void overviewTerrain(int x,int z) {
            long tick=world.getGameTime();
            if (overviewStamp!=Long.MIN_VALUE && tick>=overviewStamp && tick-overviewStamp<9
                    && overviewX==x && overviewZ==z) return;
            overviewX=x;overviewZ=z;overviewStamp=tick;
            for (int dz=-OVERVIEW_GRID;dz<=OVERVIEW_GRID;dz++) for (int dx=-OVERVIEW_GRID;dx<=OVERVIEW_GRID;dx++) {
                int px=x+dx*OVERVIEW_STEP,pz=z+dz*OVERVIEW_STEP;
                OVERVIEW_GROUND[(dz+OVERVIEW_GRID)*OVERVIEW_SIZE+dx+OVERVIEW_GRID]=
                        world.hasChunkAt(new BlockPos(px,world.getMinBuildHeight(),pz))
                                ? world.getHeight(Heightmap.Types.MOTION_BLOCKING,px,pz) : Integer.MAX_VALUE;
            }
        }

        static double rainOverviewWeight(double cameraY) {
            return smooth((cameraY-(RAIN_CEILING-20))/25);
        }

        private static double firstUpperShelf(ClientLevel scene) {
            return Math.max(NATIVE_CLOUD_TOP+112,scene.getMaxBuildHeight()+24.0);
        }

        private static int upperShelfIndex(double cameraY,double base) {
            // Select a stationary shelf at least 15 blocks above the view. Changing shelves
            // cannot clip the near rain prism, which extends only 12 blocks above the camera.
            return Math.max(0,1+Mth.floor((cameraY+UPPER_SHELF_AHEAD-base)/UPPER_SHELF_GAP));
        }

        static double upperRainCeiling(ClientLevel scene,double cameraY) {
            double base=firstUpperShelf(scene);
            return base+upperShelfIndex(cameraY,base)*UPPER_SHELF_GAP;
        }

        static double rainUpperWeight(double cameraY,double ceiling) {
            return smooth((cameraY-(NATIVE_CLOUD_TOP-3))/13)*smooth((ceiling-cameraY-2)/11);
        }

        static double rainNearBlend(double cameraY) {
            return smooth((cameraY-(RAIN_CEILING-18))/18);
        }

        private static double smooth(double value) {
            double t=Mth.clamp(value,0,1);
            return t*t*(3-2*t);
        }

        private static double hash(long seed,int slot) {
            long x=seed+slot*0x9E3779B97F4A7C15L;
            x=(x^(x>>>30))*0xBF58476D1CE4E5B9L;
            x=(x^(x>>>27))*0x94D049BB133111EBL;
            return ((x^(x>>>31))>>>11)*0x1.0p-53;
        }

        private record Draw(VertexConsumer out,Vec3 camera) {
            void bank(Bank bank,float partial) {
                double drift=StormLevelTwoCloudMap.drift(world.getGameTime(),partial);
                int cx=StormLevelTwoCloudMap.tileX(bank.anchor.x,drift),cz=StormLevelTwoCloudMap.tileZ(bank.anchor.z);
                double low=StormLevelTwoCloudMap.BASE_Y,high=low+StormLevelTwoCloudMap.HEIGHT;
                double distY=Math.max(0,Math.max(low-camera.y,camera.y-high));
                // Keep the native deck at its true Y. The renderer's normal far plane culls it,
                // rather than abruptly clearing the bank at an arbitrary player altitude.
                // Use the cast's true size, not the viewer's edge fade, to choose the physical footprint.
                double radius=RADIUS*(.39+.61*smooth(bank.strength/.79));
                int extent=(int)Math.ceil(radius/StormLevelTwoCloudMap.CELL)+1;
                double viewFade=Math.sqrt(Mth.clamp(bank.shade/Math.max(.01,bank.strength),0,1));
                double sideFade=smooth((22-distY)/17);
                for (int x=cx-extent;x<=cx+extent;x++) for (int z=cz-extent;z<=cz+extent;z++) {
                    if (!StormLevelTwoCloudMap.opaque(x,z)) continue;
                    Vec3 tile=StormLevelTwoCloudMap.center(x,z,drift);
                    double distance=Math.sqrt(horizontal(tile,bank.anchor));
                    double shade=bank.strength*viewFade*smooth((radius-distance)/13);
                    if (shade<.023) continue;
                    long seed=key(x,z)*78431L;
                    int tint=hash(seed,11)<.31 ? 0x384350 : hash(seed,22)<.59 ? 0x29323e : 0x323d46;
                    double half=StormLevelTwoCloudMap.CELL*.5;
                    shade*=.64+.16*hash(seed,31);
                    // In the few blocks between the two native faces, the dark bank's real sides
                    // carry the palette through ascent; coming out of the top never exposes a white sheet.
                    if (camera.y<=high+.10) bankFace(tile,half-.008,low-.026,tint,shade);
                    if (camera.y>=low-.10) bankFace(tile,half-.008,high+.026,tint,shade);
                    if (sideFade<.025) continue;
                    double xl=tile.x-half,xh=tile.x+half,zl=tile.z-half,zh=tile.z+half;
                    if (!StormLevelTwoCloudMap.opaque(x-1,z))
                        bankSide(xl-.025,zl,xl-.025,zh,low,high,tint,shade*sideFade);
                    if (!StormLevelTwoCloudMap.opaque(x+1,z))
                        bankSide(xh+.025,zl,xh+.025,zh,low,high,tint,shade*sideFade);
                    if (!StormLevelTwoCloudMap.opaque(x,z-1))
                        bankSide(xl,zl-.025,xh,zl-.025,low,high,tint,shade*sideFade);
                    if (!StormLevelTwoCloudMap.opaque(x,z+1))
                        bankSide(xl,zh+.025,xh,zh+.025,low,high,tint,shade*sideFade);
                }
            }

            void upperCanopy(Bank bank) {
                double blend=smooth((camera.y-(NATIVE_CLOUD_TOP-5))/17);
                if (blend<.02) return;
                double base=firstUpperShelf(world);
                int active=upperShelfIndex(camera.y,base);
                int cx=Mth.floor(bank.anchor.x/UPPER_CELL),cz=Mth.floor(bank.anchor.z/UPPER_CELL);
                double half=UPPER_CELL*.5;
                double size=RADIUS*(.57+.43*smooth(bank.strength/.79));
                int grid=(int)Math.ceil(size/UPPER_CELL)+1;
                for (int band=Math.max(0,active-2);band<=active+1;band++) {
                    double y=base+UPPER_SHELF_GAP*band;
                    double distance=Math.abs(camera.y-y);
                    double fade=blend*bank.shade*smooth((218-distance)/145)*smooth((distance+.6)/6);
                    if (fade<.035) continue;
                    for (int dz=-grid;dz<=grid;dz++) for (int dx=-grid;dx<=grid;dx++) {
                        double x=(cx+dx+.5)*UPPER_CELL,z=(cz+dz+.5)*UPPER_CELL;
                        double distanceXZ=Math.hypot(x-bank.anchor.x,z-bank.anchor.z);
                        double shade=fade*smooth((size-distanceXZ)/23);
                        if (shade<.036) continue;
                        long seed=(cx+dx)*918799L+(cz+dz)*57157L+band*37813L;
                        double cloudHeight=y+(hash(seed,87)-.4)*2.30;
                        double swell=hash(seed,18);
                        int tint=swell>.65?0x3d4655:swell>.29?0x333d4a:0x2a333f;
                        double inset=swell>.84?.38:.055;
                        double alpha=shade*(.30+.24*swell);
                        quad(new Vec3(x-half+inset,cloudHeight,z-half+inset),
                                new Vec3(x+half-inset,cloudHeight,z-half+inset),
                                new Vec3(x+half-inset,cloudHeight,z+half-inset),
                                new Vec3(x-half+inset,cloudHeight,z+half-inset),tint,alpha);
                    }
                }
            }

            private void bankFace(Vec3 tile,double n,double y,int tint,double alpha) {
                alpha*=smooth((Math.abs(camera.y-y)+.53)/2.7);
                if (alpha<.015) return;
                quad(new Vec3(tile.x-n,y,tile.z-n),new Vec3(tile.x+n,y,tile.z-n),
                        new Vec3(tile.x+n,y,tile.z+n),new Vec3(tile.x-n,y,tile.z+n),tint,alpha);
            }

            private void bankSide(double ax,double az,double bx,double bz,double lo,double hi,int tint,double alpha) {
                if (alpha<.015) return;
                double nearestX=Mth.clamp(camera.x,Math.min(ax,bx),Math.max(ax,bx));
                double nearestZ=Mth.clamp(camera.z,Math.min(az,bz),Math.max(az,bz));
                double fade=smooth(Math.hypot(camera.x-nearestX,camera.z-nearestZ)/1.05);
                if (fade<.03) return;
                quad(new Vec3(ax,lo,az),new Vec3(bx,lo,bz),new Vec3(bx,hi,bz),new Vec3(ax,hi,az),tint,alpha*fade*.88);
            }

            void rain(double now,double gain,boolean reduced) {
                double overview=rainOverviewWeight(camera.y);
                double ceiling=upperRainCeiling(world,camera.y);
                double upper=rainUpperWeight(camera.y,ceiling);
                double bridge=rainNearBlend(camera.y);
                // The near rain is one continuous roof-clipped prism. Its roof opens through the
                // cloud deck instead of fading a lower sheet out before the upper one can appear.
                nearRain(now,gain*(1-overview*(1-bridge)),ceiling,bridge,reduced);
                if (overview>.02) {
                    double skyDistance=Math.max(0,camera.y-RAIN_CEILING);
                    rainBelow(now,gain*overview*(1-.70*upper)*smooth((148-skyDistance)/112),reduced);
                }
            }

            private void nearRain(double now,double gain,double ceiling,double bridge,boolean reduced) {
                if (gain<.015) return;
                int cx=Mth.floor(camera.x),cz=Mth.floor(camera.z);
                terrain(cx,cz);
                double legacyTop=Math.min(camera.y+11,RAIN_CEILING);
                double upperTop=Math.min(camera.y+12,ceiling-.12);
                double top=Mth.lerp(bridge,legacyTop,upperTop);
                double base=camera.y-10;
                for (int z=-RAIN_GRID;z<=RAIN_GRID;z++) for (int x=-RAIN_GRID;x<=RAIN_GRID;x++) {
                    double q=x*x+z*z;
                    if (q>RAIN_GRID*RAIN_GRID || reduced && ((x+z)&1)!=0) continue;
                    int roof=GROUND[(z+RAIN_GRID)*GRID_SIZE+x+RAIN_GRID];
                    double bottom=Math.max(roof+.05+.025*bridge,base);
                    if (bottom>=top-.55) continue;
                    long seed=(cx+x)*918799L+(cz+z)*57157L;
                    double wx=cx+x+.18+.64*hash(seed,1),wz=cz+z+.18+.64*hash(seed,2);
                    Vec3 lower=new Vec3(wx,bottom,wz);
                    double local=blend(lower,now,true);
                    double room=Math.min(gain,local);
                    double density=smooth((Mth.lerp(bridge,.20,.15)+Mth.lerp(bridge,.92,.90)*smooth(local)
                            -hash(seed,8))/Mth.lerp(bridge,.20,.24));
                    double view=Math.sqrt(horizontal(camera,lower));
                    double alpha=Mth.lerp(bridge,.59,.64)*room*density*(1-Mth.lerp(bridge,.45625,.67)*q/100)
                            *smooth((view-.45)/1.32)*smooth((top-bottom)/6);
                    if (alpha<.013) continue;
                    Vec3 side=UP.cross(lower.subtract(camera)).normalize()
                            .scale(Mth.lerp(bridge,.32,.25+.13*hash(seed,7)));
                    double height=top-bottom;
                    // Keep the centerline inside its sampled roof column all the way up.
                    double highX=Mth.clamp(wx+Mth.lerp(bridge,.044,.019)*height,cx+x+.08,cx+x+.92);
                    double highZ=Mth.clamp(wz+Mth.lerp(bridge,.018,-.012)*height,cz+z+.08,cz+z+.92);
                    Vec3 high=new Vec3(highX,top,highZ);
                    rainStrip(lower,high,side,now*.177+hash(seed,5)*5,
                            alpha*Mth.lerp(bridge,.85,.78),alpha);
                }
            }

            private void rainBelow(double now,double gain,boolean reduced) {
                if (gain<.015) return;
                int cx=Mth.floor(camera.x/OVERVIEW_STEP)*OVERVIEW_STEP;
                int cz=Mth.floor(camera.z/OVERVIEW_STEP)*OVERVIEW_STEP;
                overviewTerrain(cx,cz);
                double drift=StormLevelTwoCloudMap.drift(world.getGameTime(),(float)(now-world.getGameTime()));
                for (int z=-OVERVIEW_GRID;z<=OVERVIEW_GRID;z++) for (int x=-OVERVIEW_GRID;x<=OVERVIEW_GRID;x++) {
                    if (x*x+z*z>OVERVIEW_GRID*OVERVIEW_GRID || reduced && ((x+z)&1)!=0) continue;
                    int floor=OVERVIEW_GROUND[(z+OVERVIEW_GRID)*OVERVIEW_SIZE+x+OVERVIEW_GRID];
                    if (floor>=RAIN_CEILING-2) continue;
                    int px=cx+x*OVERVIEW_STEP,pz=cz+z*OVERVIEW_STEP;
                    long seed=px*918799L+pz*57157L;
                    double wx=px+.5+.29*(hash(seed,1)-.5),wz=pz+.5+.29*(hash(seed,2)-.5);
                    int tx=StormLevelTwoCloudMap.tileX(wx,drift),tz=StormLevelTwoCloudMap.tileZ(wz);
                    if (!StormLevelTwoCloudMap.opaque(tx,tz)) continue;
                    double minX=StormLevelTwoCloudMap.lowerX(tx,drift),minZ=StormLevelTwoCloudMap.lowerZ(tz);
                    double dx=wx-minX,dz=wz-minZ,cell=StormLevelTwoCloudMap.CELL;
                    double canopy=smooth(Math.min(Math.min(dx,cell-dx),Math.min(dz,cell-dz))/.72);
                    Vec3 upper=new Vec3(wx,RAIN_CEILING,wz);
                    double local=blend(upper,now,true);
                    double view=Math.sqrt(horizontal(upper,camera));
                    double opacity=.43*Math.min(gain,local)*canopy*smooth((52-view)/19)
                            *(.56+.44*hash(seed,8))*smooth((view-10)/4);
                    if (opacity<.013) continue;
                    double bottom=Math.max(floor+.05,RAIN_CEILING-23-20*hash(seed,6));
                    double fall=RAIN_CEILING-bottom;
                    Vec3 lower=new Vec3(wx+fall*.005,bottom,wz-fall*.003);
                    Vec3 side=UP.cross(upper.subtract(camera)).normalize().scale(.29+.26*hash(seed,7));
                    // Streams remain in the same loaded terrain column and on the underside even high above it.
                    rainStrip(lower,upper,side,now*.168+hash(seed,5)*5,opacity*.28,opacity);
                }
            }

            private void rainStrip(Vec3 lower,Vec3 upper,Vec3 side,double scroll,double near,double far) {
                tex(lower.subtract(side),0,lower.y*.25+scroll,near);
                tex(lower.add(side),1,lower.y*.25+scroll,near);
                tex(upper.add(side),1,upper.y*.25+scroll,far);
                tex(upper.subtract(side),0,upper.y*.25+scroll,far);
            }

            private void tex(Vec3 p,double u,double v,double alpha) {
                Vec3 local=p.subtract(camera);
                out.vertex(local.x,local.y,local.z).uv((float)u,(float)v)
                        .color(177,193,215,(int)(255*Mth.clamp(alpha,0,1))).endVertex();
            }

            void ambient(Sheet cue,double now,float partial,double power) {
                Vec3 at=StormLevelTwoCloudMap.center(cue.x,cue.z,
                        StormLevelTwoCloudMap.drift(world.getGameTime(),partial));
                if (at.distanceToSqr(camera)>300*300) return;
                double age=now-cue.at;
                double first=smooth(age/.75)*(1-smooth((age-1.05)/2.3));
                double echo=.49*smooth((age-3.60)/.62)*(1-smooth((age-4.30)/1.75));
                double gain=power*Math.max(first,echo)*smooth((camera.distanceTo(at)-2.1)/5.0)
                        *(.18+.82*cue.ratio/FULL);
                if (gain<.015) return;
                boolean above=camera.y>StormLevelTwoCloudMap.BASE_Y+StormLevelTwoCloudMap.HEIGHT;
                double y=StormLevelTwoCloudMap.BASE_Y+(above?StormLevelTwoCloudMap.HEIGHT+.06:-.09);
                Vec3 center=new Vec3(at.x,y,at.z);
                long seed=cue.seed;
                double twist=hash(seed,151)*6.28318530718;
                Vec3 along=new Vec3(Math.cos(twist),0,Math.sin(twist)), cross=along.cross(UP);
                // A few light patches only on this tile face. Never alter sky brightness or camera overlays.
                for (int i=0;i<8;i++) {
                    double angle=i*Math.PI/4,next=(i+1)*Math.PI/4;
                    Vec3 a=center.add(along.scale(Math.cos(angle)*4.9)).add(cross.scale(Math.sin(angle)*3.35));
                    Vec3 b=center.add(along.scale(Math.cos(next)*4.9)).add(cross.scale(Math.sin(next)*3.35));
                    color(center,0x9daecc,gain*.28);
                    color(a,0x9daecc,0);color(b,0x9daecc,0);
                    color(center,0x9daecc,gain*.28);
                }
                Vec3 prev=center.add(along.scale(-4.1)).add(0,above?.025:-.025,0);
                for (int i=1;i<=7;i++) {
                    double t=i/7d;
                    Vec3 next=center.add(along.scale(-4.1+t*8.2))
                            .add(cross.scale((hash(seed,174+i)-.5)*1.9*Math.sin(Math.PI*t)))
                            .add(0,above?.032:-.029,0);
                    double alpha=gain*(.38+.62*Math.sin(Math.PI*(i-.5)/7));
                    line(prev,next,.28,BLUE,alpha*.57);
                    line(prev,next,.065,SKY_LIGHT,alpha*.83);
                    if (i==3 || i==5) {
                        double side=i==3 ? -1 : 1;
                        Vec3 knee=next.add(cross.scale(side*1.07)).add(along.scale(.46));
                        Vec3 tip=knee.add(cross.scale(side*.68)).add(along.scale(.74));
                        line(next,knee,.127,BLUE,alpha*.62);
                        line(knee,tip,.052,SKY_LIGHT,alpha*.59);
                    }
                    prev=next;
                }
            }

            void cloud(Pick tile,double now,double power) {
                if (!StormLevelTwoCloudMap.opaque(tile.x,tile.z)) return;
                Vec3 at=tile.p;
                if (at.distanceToSqr(camera)>(tile.locked?157*157:300*300)) return;
                double flicker=.80+.20*Math.sin(now*.52);
                double gain=power*flicker*smooth((at.distanceTo(camera)-1.1)/3.4);
                boolean above=camera.y>StormLevelTwoCloudMap.BASE_Y+StormLevelTwoCloudMap.HEIGHT;
                double n=StormLevelTwoCloudMap.CELL*.5-.12, reserve=tile.reserve/FULL;
                double y=StormLevelTwoCloudMap.BASE_Y+(above?StormLevelTwoCloudMap.HEIGHT+.074:-.078);
                // A softly lit native-size shelf marks the exact same tile even with clouds switched off.
                Vec3 a=new Vec3(at.x-n,y,at.z-n),b=new Vec3(at.x+n,y,at.z-n);
                Vec3 c=new Vec3(at.x+n,y,at.z+n),d=new Vec3(at.x-n,y,at.z+n);
                if (!tile.natural) quad(a,b,c,d,reserve>.001 ? (tile.locked?0x52688e:0x6e819d) : 0x57616b,
                        gain*(tile.locked?.49:.31));
                Vec3[] corners={a,b,c,d};
                for (int i=0;i<4;i++) {
                    Vec3 start=corners[i].add(0,-.022,0),end=corners[(i+1)&3].add(0,-.022,0);
                    int step=tile.locked?4:3;
                    for(int dash=0;dash<step;dash++) {
                        Vec3 from=start.lerp(end,dash/(double)step+.030);
                        Vec3 to=start.lerp(end,(dash+.72)/step);
                        line(from,to,.185,reserve>.001?BLUE:0x748190,gain*(.32+.32*reserve));
                        line(from,to,.057,reserve>.001?SKY_LIGHT:0xa8b5bf,gain*(.37+.48*reserve));
                    }
                }
                if (reserve>.001) veins(tile,y,above,now,gain,reserve);
            }

            void veins(Pick cell,double y,boolean above,double now,double gain,double amount) {
                // Short independent sheets occupy the whole native cell; stored energy, not random
                // cosmetics, controls how many are live and how thick/bright each one remains.
                long base=key(cell.x,cell.z)*36527L+213272L;
                double fullness=amount*(cell.locked?12:10);
                int max=cell.p.distanceToSqr(camera)>56*56?7:12;
                for (int i=0;i<max;i++) {
                    double active=smooth((fullness-i)/.76);
                    if (active<.01) break;
                    long track=base+(i+1)*29873L;
                    double period=3.3+3.7*hash(track,4), clock=now/period+hash(track,9)+i*.27;
                    long tick=(long)Math.floor(clock), seed=track+tick*77377L;
                    double phase=clock-tick, pulse=smooth(phase/.16)*(1-smooth((phase-.43)/.53));
                    double alpha=gain*active*pulse*(.27+.73*Math.sqrt(amount));
                    if (alpha<.029) continue;
                    double gx=((i%4)-1.5)*2.35+(hash(seed,11)-.5)*1.35;
                    double gz=((i/4)-1)*3.05+(hash(seed,12)-.5)*1.55;
                    double theta=hash(seed,14)*6.28318530718;
                    double reach=(.82+1.42*hash(seed,23))*(.60+.40*amount);
                    double width=(.10+.20*Math.sqrt(amount))*(.80+.24*hash(seed,29));
                    Vec3 point=new Vec3(cell.p.x+gx,y+(above?.056:-.055),cell.p.z+gz);
                    Vec3 axis=new Vec3(Math.cos(theta),0,Math.sin(theta)), across=axis.cross(UP);
                    Vec3 prev=insideTile(cell,point.subtract(axis.scale(reach)));
                    int nodes=4+(i&1);
                    for (int j=1;j<=nodes;j++) {
                        double u=j/(double)nodes;
                        Vec3 line=insideTile(cell,point.add(axis.scale((2*u-1)*reach))
                                .add(across.scale((hash(seed,j+41)-.5)*1.16*Math.sin(Math.PI*u)))
                                .add(0,(above?.10:-.10)*Math.sin(Math.PI*u),0));
                        double fade=alpha*(.52+.48*Math.sin(Math.PI*(j-.5)/nodes));
                        line(prev,line,width*1.42,0x745bdd,fade*.65);
                        line(prev,line,width*.70,0x9dd5ff,fade*.82);
                        line(prev,line,width*.24,WHITE,fade*.94);
                        if (j==2 || cell.locked && amount>.44 && j==nodes-1) {
                            double sign=(i+j)%2==0?1:-1;
                            Vec3 middle=insideTile(cell,line.add(across.scale(sign*.53)).add(axis.scale(.24)));
                            Vec3 tip=insideTile(cell,middle.add(across.scale(sign*.49)).add(axis.scale(.48)));
                            line(line,middle,width*.42,BLUE,fade*.76);
                            line(middle,tip,width*.20,SKY_LIGHT,fade*.56);
                        }
                        prev=line;
                    }
                }
            }

            private static Vec3 insideTile(Pick cloud,Vec3 point) {
                double edge=StormLevelTwoCloudMap.CELL*.5-.19;
                return new Vec3(Mth.clamp(point.x,cloud.p.x-edge,cloud.p.x+edge),
                        point.y,Mth.clamp(point.z,cloud.p.z-edge,cloud.p.z+edge));
            }

            void skyToHand(Pick cloud,Vec3 accepted,Vec3 hand,double now,long id,double gain,int index,double charge) {
                double low=StormLevelTwoCloudMap.BASE_Y,high=low+StormLevelTwoCloudMap.HEIGHT;
                double y=hand.y<low ? low-.065 : hand.y>high ? high+.065 : accepted.y;
                Vec3 center=new Vec3(accepted.x,y,accepted.z);
                double span=hand.distanceTo(center);
                if (span<.15 || span>92 || gain<.027) return;
                double strength=Math.pow(charge,.73);
                boolean far=hand.distanceToSqr(camera)>64*64;
                // More energy means close companion arcs and longer forks, not just a brighter thin line.
                int layers=far ? 2 : 3;
                for (int layer=0;layer<layers;layer++) {
                    double layerGain=layer==0 ? 1 : smooth((charge-(layer==1?.23:.56))/.28)*.71;
                    if (layerGain<=.015) continue;
                    long track=id+layer*57427L;
                    long seed=track+((long)Math.floor(now/(layer==0?2.35:2.05)+layer*.37))*307091L;
                    double scatter=(1.20+layer*.75)*(.56+.44*strength);
                    Vec3 start=insideTile(cloud,center.add((2*hash(seed,3)-1)*scatter,0,
                            (2*hash(seed,4)-1)*scatter));
                    Vec3 axis=hand.subtract(start).normalize(), side=axis.cross(UP).normalize();
                    if (side.lengthSqr()<.03) side=SIDE;
                    Vec3 across=side.cross(axis).normalize();
                    int n=layer==0 ? Mth.clamp((int)(span/1.17),9,38)
                            : Mth.clamp((int)(span/2.5),7,21);
                    Vec3 prev=start;
                    for (int i=1;i<=n;i++) {
                        double t=i/(double)n, taper=Math.sin(Math.PI*t);
                        double wander=Math.min(3.1,span*.145)*taper*(.62+.38*strength);
                        double swing=layer==0?0:(layer==1?-1:1)*(.42+.60*strength)*taper;
                        Vec3 p=i==n ? hand : start.lerp(hand,t)
                                .add(side.scale((2*hash(seed,14+i)-1)*wander+swing))
                                .add(across.scale((2*hash(seed,70+i)-1)*wander*.74));
                        double wave=flow((i-.5)/n,now,id,charge);
                        double width=(.105+Math.min(.13,span*.0031)+.17*strength)
                                *(.69+.31*Math.sin(Math.PI*(i-.5)/n))*(layer==0?1:.63);
                        double weight=gain*strength*layerGain;
                        line(prev,p,width*(1.12+.57*wave),0x785aff,weight*(.46+.45*wave));
                        line(prev,p,width*(.63+.49*wave),0x80ceff,weight*(.61+.37*wave));
                        line(prev,p,width*(.25+.24*wave),WHITE,weight*(.56+.42*wave));
                        double fork=layer==0 ? smooth((charge-.09)/.47) : smooth((charge-.48)/.34);
                        if (fork>.02 && i<n-2 && i%(layer==0?5:7)==3) {
                            double sign=(index+i+layer)%2==0?1:-1;
                            double reach=(.33+1.36*fork)*(.63+hash(seed,i+172)*.62);
                            if (span<5) reach*=span/5;
                            Vec3 knee=p.add(side.scale(sign*reach))
                                    .add(across.scale((hash(seed,i+183)-.5)*reach)).add(axis.scale(reach*.58));
                            Vec3 tip=knee.add(side.scale(sign*reach*.49)).add(across.scale(
                                    (hash(seed,i+204)-.5)*reach*1.48)).add(axis.scale(reach*.84));
                            double flash=weight*fork*(.51+.49*wave);
                            line(p,knee,width*.67,BLUE,flash*.86);
                            line(p,knee,width*.29,WHITE,flash*.86);
                            line(knee,tip,width*.26,SKY_LIGHT,flash*.66);
                            if (layer==0 && charge>.65 && !far)
                                line(knee,knee.add(across.scale(reach*.74)).add(axis.scale(reach*.36)),
                                        width*.14,0xbacfff,flash*.34);
                        }
                        prev=p;
                    }
                }
            }

            private static double flow(double t,double now,long seed,double amount) {
                // Transport moves in +t (cloud to actual palm). A fixed clock keeps packets from
                // jumping backward when reserve snapshots update the strength.
                double clock=now*.183+hash(seed,166);
                double first=wrappedDistance(t,clock),second=wrappedDistance(t,clock+.44);
                double width=.115+.105*amount;
                return Math.max(smooth(1-first/width),(.36+.57*amount)*smooth(1-second/(width*.88)));
            }

            private static double wrappedDistance(double t,double clock) {
                double delta=t-(clock-Math.floor(clock));
                return Math.abs(delta-Math.rint(delta));
            }

            void palm(Vec3 hand,Vec3 forearm,double now,long id,int index,double power,double charge,boolean paired) {
                if (power<.025 || charge<=.001 || forearm.lengthSqr()<.001) return;
                Vec3 axis=forearm.normalize(),edge=axis.cross(UP).normalize();
                if (edge.lengthSqr()<.02) edge=SIDE;
                Vec3 up=edge.cross(axis).normalize();
                double incoming=flow(paired?1.19:1,now,id,charge), strength=Math.pow(charge,.72);
                double pressure=power*strength*(.76+.24*incoming);
                // Each coil stays on its captured wrist; cap paired/far geometry instead of doubling it.
                int coils=hand.distanceToSqr(camera)>42*42 ? paired?3:4 : paired?4:6;
                long handSeed=id+index*25831L;
                for (int w=0;w<coils;w++) {
                    double active=w==0?1:smooth((charge*6-w)/.82);
                    if (active<.02) break;
                    long seed=handSeed+w*13469L+(long)Math.floor(now/(2.15+.2*(w%3)))*953L;
                    double angle=now*(w%2==0?.72:-.61)+w*2.399963+hash(seed,193)*1.12;
                    Vec3 prev=null;
                    for (int i=0;i<=6;i++) {
                        double t=i/6d,twist=angle+t*(1.58+.17*w);
                        double reach=(.085+.19*strength)*(.74+.54*incoming)
                                *(.71+.42*Math.sin(Math.PI*t))*(.74+.59*hash(seed,i+204));
                        Vec3 radial=edge.scale(Math.cos(twist)).add(up.scale(Math.sin(twist)));
                        Vec3 q=hand.add(axis.scale((-.32+.53*t)*(.66+.34*strength)))
                                .add(radial.scale(reach));
                        double alpha=pressure*active*(.53+.46*Math.sin(Math.PI*(i-.33)/6));
                        double stroke=.042+.073*strength;
                        if (prev!=null) {
                            line(prev,q,stroke*1.36,0x775dff,alpha*.73);
                            line(prev,q,stroke*.67,0x95ddff,alpha*.90);
                            line(prev,q,stroke*.29,WHITE,alpha);
                        }
                        if ((i==3 || i==5 && w<4) && charge>.20) {
                            double fork=(.08+.25*strength)*(.55+.45*incoming);
                            Vec3 knee=q.add(radial.scale(fork*.67)).add(axis.scale(.06));
                            Vec3 tip=knee.add(radial.scale(fork*.45)).add(up.scale((hash(seed,i+219)-.5)*fork));
                            line(q,knee,stroke*.39,SKY_LIGHT,alpha*.85);
                            line(knee,tip,stroke*.18,WHITE,alpha*.68);
                        }
                        prev=q;
                    }
                }
                // Short localized light at the point of arrival; no camera flash or bloom over the whole view.
                if (charge>.14) {
                    double arrival=pressure*smooth((charge-.14)/.50)*(.28+.72*incoming);
                    Vec3 root=hand.subtract(axis.scale(.125+.04*strength)),tip=hand.add(axis.scale(.095));
                    line(root,tip,.16+.10*strength,BLUE,arrival*.70);
                    line(root,tip,.055+.063*strength,SKY_LIGHT,arrival*.91);
                    line(root,tip,.026+.024*strength,WHITE,arrival);
                }
            }

            void palmBranch(Vec3 fork,Vec3 hand,double now,long id,int index,double gain,double charge) {
                Vec3 delta=hand.subtract(fork);
                double span=delta.length(), strength=Math.pow(charge,.73);
                if (span<.057 || span>5 || gain*strength<.013) return;
                Vec3 axis=delta.scale(1/span),side=axis.cross(UP).normalize();
                if (side.lengthSqr()<.03) side=SIDE;
                Vec3 across=side.cross(axis).normalize();
                long seed=id+index*36587L+(long)Math.floor(now/2.35)*62939L;
                int n=span>1.7?7:5;
                Vec3 a=fork;
                for (int i=1;i<=n;i++) {
                    double t=i/(double)n, wave=flow(1+.19*(i-.5)/n,now,id,charge);
                    double zig=Math.sin(Math.PI*t)*Math.min(.37,span*.25)*(.57+.43*strength);
                    Vec3 b=i==n?hand:fork.lerp(hand,t).add(side.scale((2*hash(seed,73+i)-1)*zig))
                            .add(across.scale((2*hash(seed,91+i)-1)*zig*.68));
                    double weight=gain*strength*(.57+.43*wave);
                    double width=(.071+.109*strength)*(.90+.29*wave);
                    line(a,b,width*1.38,0x785aff,weight*.72);
                    line(a,b,width*.65,0x80ceff,weight*.92);
                    line(a,b,width*.31,WHITE,weight);
                    if (charge>.35 && i==n/2) {
                        double s=(index==0?-1:1)*(.12+.25*strength);
                        Vec3 tip=b.add(side.scale(s)).add(axis.scale(.18));
                        line(b,tip,width*.38,0xc5e3ff,weight*.56);
                    }
                    a=b;
                }
            }

            private void line(Vec3 a,Vec3 b,double width,int color,double gain) {
                Vec3 axis=b.subtract(a);
                double length=axis.lengthSqr();
                if (length<.000005) return;
                double u=Mth.clamp(camera.subtract(a).dot(axis)/length,0,1);
                gain*=smooth((camera.distanceTo(a.add(axis.scale(u)))-.29)/.89);
                if (gain<.013) return;
                Vec3 e=axis.cross(b.lerp(a,.5).subtract(camera)).normalize().scale(width);
                color(a.subtract(e),color,0);color(b.subtract(e),color,0);
                color(b,color,gain);color(a,color,gain);
                color(a,color,gain);color(b,color,gain);
                color(b.add(e),color,0);color(a.add(e),color,0);
            }

            private void quad(Vec3 a,Vec3 b,Vec3 c,Vec3 d,int color,double alpha) {
                color(a,color,alpha);color(b,color,alpha);color(c,color,alpha);color(d,color,alpha);
            }

            private void color(Vec3 p,int rgb,double alpha) {
                Vec3 local=p.subtract(camera);
                out.vertex(local.x,local.y,local.z).color(rgb>>16&255,rgb>>8&255,rgb&255,
                        (int)(255*Mth.clamp(alpha,0,1))).endVertex();
            }
        }

        private static final class WeatherMaterial extends RenderType {
            private WeatherMaterial() {
                super("xgeneration_storm_lv2_weather_base",DefaultVertexFormat.POSITION_COLOR,VertexFormat.Mode.QUADS,
                        256,false,false,()->{},()->{});
            }

            static RenderType rain() {
                return create("xgeneration_storm_lv2_rain",DefaultVertexFormat.POSITION_TEX_COLOR,VertexFormat.Mode.QUADS,
                        24576,false,true,CompositeState.builder()
                                .setShaderState(new ShaderStateShard(GameRenderer::getPositionTexColorShader))
                                .setTextureState(new TextureStateShard(new ResourceLocation("minecraft","textures/environment/rain.png"),false,false))
                                .setTransparencyState(TRANSLUCENT_TRANSPARENCY).setCullState(NO_CULL)
                                .setDepthTestState(LEQUAL_DEPTH_TEST).setWriteMaskState(COLOR_WRITE)
                                .createCompositeState(false));
            }

            static RenderType bolt() {
                return create("xgeneration_storm_lv2_charge",DefaultVertexFormat.POSITION_COLOR,VertexFormat.Mode.QUADS,
                        16384,false,true,CompositeState.builder()
                                .setShaderState(new ShaderStateShard(GameRenderer::getPositionColorShader))
                                .setTransparencyState(TRANSLUCENT_TRANSPARENCY).setCullState(NO_CULL)
                                .setDepthTestState(LEQUAL_DEPTH_TEST).setWriteMaskState(COLOR_WRITE)
                                .createCompositeState(false));
            }
        }
    }
}
