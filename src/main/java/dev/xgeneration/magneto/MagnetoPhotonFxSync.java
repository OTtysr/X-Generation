package dev.xgeneration.magneto;

import dev.xgeneration.XGeneration;
import dev.xgeneration.magneto.client.MagnetoPhotonFxClient;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/** Batches presentation events only; no target, movement, LOS, damage or client action input. */
public final class MagnetoPhotonFxSync {
    public static final int VIEW_RADIUS = 48;
    private static final double SOURCE_PATH_LIMIT = 34;
    private static final int MAX_PER_LEVEL = 192, MAX_PER_PACKET = 32;
    private static final int MAX_FLIGHTS_PER_LEVEL = 96, MAX_FLIGHTS_PER_PACKET = 24;
    private static final double FLIGHT_STEP_LIMIT = 3;
    private static final String VERSION = "7";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(XGeneration.id("magneto_photon"),
        () -> VERSION, VERSION::equals, VERSION::equals);
    private static final Map<ServerLevel,List<Cue>> PENDING = new IdentityHashMap<>();
    private static final Map<ServerLevel,List<FlightCue>> PENDING_FLIGHTS = new IdentityHashMap<>();

    private MagnetoPhotonFxSync() {}

    @Mod.EventBusSubscriber(modid = XGeneration.ID, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class Bootstrap {
        @SubscribeEvent public static void common(FMLCommonSetupEvent event) {
            event.enqueueWork(() -> {
                CHANNEL.registerMessage(0, Frame.class, Frame::write, Frame::read, Frame::handle,
                    Optional.of(NetworkDirection.PLAY_TO_CLIENT));
                CHANNEL.registerMessage(1, FlightFrame.class, FlightFrame::write, FlightFrame::read, FlightFrame::handle,
                    Optional.of(NetworkDirection.PLAY_TO_CLIENT));
            });
        }
    }

    public enum Kind {
        REFLECT, BURST, CAPTURE, BLOCK_PULL, ITEM_PULL, HELD, NATURAL_PULL, RETRIEVE, BANK_FEED;
        int priority(){return this==RETRIEVE?2:this==CAPTURE?3:ordinal()+1;}

        boolean axis() { return this == REFLECT || this == CAPTURE || this == HELD; }
        boolean path() { return this == BURST || this == BLOCK_PULL || this == ITEM_PULL || this == NATURAL_PULL || this == RETRIEVE || this == BANK_FEED; }
    }

    public record Cue(Kind kind, Vec3 a, Vec3 b, int id, int extra, int amount, boolean flag,int paidWeight) {
        public Cue(Kind kind,Vec3 a,Vec3 b,int id,int extra,int amount,boolean flag) {
            this(kind,a,b,id,extra,amount,flag,0);
        }
        public boolean valid() {
            if (kind == null || !position(a) || b == null || id < 0 || extra < 0 || amount < 0 || amount > 255) return false;
            if(paidWeight<0 || paidWeight>127 || paidWeight>0 && (flag || !(kind==Kind.BLOCK_PULL
                    || kind==Kind.NATURAL_PULL || kind==Kind.ITEM_PULL && amount==0))) return false;
            if (kind.axis()) {
                double size = b.lengthSqr();
                if (!Double.isFinite(size) || size < .25 || size > 1.5) return false;
            } else if (!position(b) || a.distanceToSqr(b) > SOURCE_PATH_LIMIT*SOURCE_PATH_LIMIT) return false;
            return switch (kind) {
                case CAPTURE, HELD, RETRIEVE -> id > 0;
                case REFLECT -> amount >= 1 && amount <= 32;
                case BURST -> amount >= 1;
                case BANK_FEED -> id>0 && amount>0 && a.distanceToSqr(b)<9;
                case BLOCK_PULL, ITEM_PULL, NATURAL_PULL -> extra > 0;
            };
        }

        boolean nearby(Vec3 viewer) {
            double radiusSq = (double)VIEW_RADIUS*VIEW_RADIUS;
            // Keep a paid item's arrival audience centered on b, exactly as for an unweighted arrival.
            if (kind==Kind.ITEM_PULL && paidWeight>0) return b.distanceToSqr(viewer)<=radiusSq;
            return a.distanceToSqr(viewer) <= radiusSq || kind.path() && b.distanceToSqr(viewer) <= radiusSq;
        }

        public boolean isNear(Vec3 viewer) { return nearby(viewer); }

        private static boolean position(Vec3 p) {
            return p != null && Math.abs(p.x) <= 30_000_001 && Math.abs(p.y) <= 30_000_001 && Math.abs(p.z) <= 30_000_001;
        }

        void write(FriendlyByteBuf out) {
            out.writeByte(kind.ordinal());
            Wire.writeVec(out,a);
            if (kind.axis()) {
                out.writeFloat((float)b.x); out.writeFloat((float)b.y); out.writeFloat((float)b.z);
            } else Wire.writeVec(out,b);
            switch (kind) {
                case CAPTURE, HELD, RETRIEVE -> out.writeVarInt(id);
                case REFLECT -> out.writeByte(amount);
                case BURST -> { out.writeByte(amount); out.writeBoolean(flag); }
                case BLOCK_PULL, ITEM_PULL, NATURAL_PULL -> { out.writeVarInt(id); out.writeVarInt(extra); out.writeByte(amount); out.writeByte((paidWeight<<1)|(flag?1:0)); }
                case BANK_FEED -> { out.writeVarInt(id); out.writeByte(amount); }
            }
        }

        static Cue read(FriendlyByteBuf in) {
            int type = in.readUnsignedByte();
            var kinds = Kind.values();
            if (type >= kinds.length) throw new IllegalArgumentException("Unknown Magneto Photon cue");
            Kind kind = kinds[type];
            Vec3 at = Wire.readVec(in);
            Vec3 aux = kind.axis() ? new Vec3(in.readFloat(),in.readFloat(),in.readFloat()) : Wire.readVec(in);
            return switch (kind) {
                case CAPTURE, HELD, RETRIEVE -> new Cue(kind,at,aux,in.readVarInt(),0,0,false);
                case REFLECT -> new Cue(kind,at,aux,0,0,in.readUnsignedByte(),false);
                case BURST -> new Cue(kind,at,aux,0,0,in.readUnsignedByte(),in.readBoolean());
                case BLOCK_PULL, ITEM_PULL, NATURAL_PULL -> {
                    int material=in.readVarInt(), caster=in.readVarInt(), fraction=in.readUnsignedByte(), route=in.readUnsignedByte();
                    yield new Cue(kind,at,aux,material,caster,fraction,(route&1)!=0,route>>>1);
                }
                case BANK_FEED -> new Cue(kind,at,aux,in.readVarInt(),0,in.readUnsignedByte(),false);
            };
        }
    }

    public record Frame(ResourceLocation dimension, List<Cue> cues) {
        void write(FriendlyByteBuf out) {
            out.writeResourceLocation(dimension);
            out.writeByte(cues.size());
            for (Cue cue : cues) cue.write(out);
        }
        static Frame read(FriendlyByteBuf in) {
            ResourceLocation dimension = in.readResourceLocation();
            int count = in.readUnsignedByte();
            if (count == 0 || count > MAX_PER_PACKET) throw new IllegalArgumentException("Invalid Magneto Photon cue batch");
            var cues = new ArrayList<Cue>(count);
            for (int i=0;i<count;i++) {
                Cue cue = Cue.read(in);
                if (cue.valid()) cues.add(cue);
            }
            return new Frame(dimension, List.copyOf(cues));
        }
        void handle(Supplier<NetworkEvent.Context> supplier) {
            var context = supplier.get();
            context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> MagnetoPhotonFxClient.accept(this)));
            context.setPacketHandled(true);
        }
    }

    public enum FlightKind {
        LAUNCH, STEP, IMPACT, CANCEL;

        int priority() { return this == IMPACT || this == CANCEL ? 0 : this == LAUNCH ? 1 : 2; }
    }

    /** Cosmetic interpolation samples and terminal feedback from the server's collision sweep. */
    public record FlightCue(FlightKind kind,int shotId,int casterId,UUID caster,Vec3 previous,Vec3 current,
                            Vec3 incoming,int mass,int capacity,boolean contact,boolean paidHit,MagnetoImpactSurface surface) {
        public FlightCue(FlightKind kind,int shotId,int casterId,UUID caster,Vec3 previous,Vec3 current,
                         Vec3 incoming,int mass,int capacity,boolean contact,boolean paidHit) {
            this(kind,shotId,casterId,caster,previous,current,incoming,mass,capacity,contact,paidHit,MagnetoImpactSurface.NONE);
        }
        public boolean valid() {
            if (kind == null || shotId <= 0 || casterId <= 0 || caster == null || !Cue.position(previous)
                    || !Cue.position(current) || previous.distanceToSqr(current) > FLIGHT_STEP_LIMIT*FLIGHT_STEP_LIMIT
                    || mass < 1 || capacity < mass || capacity > 4096 || incoming == null) return false;
            if (surface == null || !surface.valid()) return false;
            if (surface.block() && (kind != FlightKind.IMPACT || !contact || paidHit
                    || Vec3.atCenterOf(surface.pos()).distanceToSqr(current) > 16)) return false;
            if (kind != FlightKind.IMPACT) return incoming.equals(Vec3.ZERO) && !contact && !paidHit;
            double size = incoming.lengthSqr();
            return Double.isFinite(size) && size >= .90 && size <= 1.10 && (!paidHit || contact);
        }

        public boolean isNear(Vec3 viewer) {
            double radiusSq = (double)VIEW_RADIUS*VIEW_RADIUS;
            return previous.distanceToSqr(viewer) <= radiusSq || current.distanceToSqr(viewer) <= radiusSq;
        }

        void write(FriendlyByteBuf out) {
            out.writeByte(kind.ordinal());
            out.writeVarInt(shotId);
            out.writeVarInt(casterId);
            out.writeUUID(caster);
            out.writeVarInt(mass);
            out.writeVarInt(capacity);
            Wire.writeVec(out,current);
            // Launch/cancel use just one point; only impacts need an incoming direction.
            if (kind == FlightKind.STEP || kind == FlightKind.IMPACT) Wire.writeVec(out,previous);
            if (kind == FlightKind.IMPACT) {
                out.writeFloat((float)incoming.x);
                out.writeFloat((float)incoming.y);
                out.writeFloat((float)incoming.z);
                out.writeByte((contact ? 1 : 0) | (paidHit ? 2 : 0) | (surface.block() ? 4 : 0));
                if (surface.block()) surface.write(out);
            }
        }

        static FlightCue read(FriendlyByteBuf in) {
            int type = in.readUnsignedByte();
            var kinds = FlightKind.values();
            if (type >= kinds.length) throw new IllegalArgumentException("Unknown Magneto flight cue");
            FlightKind kind = kinds[type];
            int shot = in.readVarInt(), casterId = in.readVarInt();
            UUID caster = in.readUUID();
            int mass = in.readVarInt(), capacity = in.readVarInt();
            Vec3 current = Wire.readVec(in);
            Vec3 previous = kind == FlightKind.STEP || kind == FlightKind.IMPACT ? Wire.readVec(in) : current;
            if (kind != FlightKind.IMPACT)
                return new FlightCue(kind,shot,casterId,caster,previous,current,Vec3.ZERO,mass,capacity,false,false);
            Vec3 axis = new Vec3(in.readFloat(),in.readFloat(),in.readFloat());
            int flags = in.readUnsignedByte();
            if ((flags & ~7) != 0) throw new IllegalArgumentException("Invalid Magneto flight impact flags");
            var surface = (flags & 4) != 0 ? MagnetoImpactSurface.read(in) : MagnetoImpactSurface.NONE;
            return new FlightCue(kind,shot,casterId,caster,previous,current,axis,mass,capacity,(flags & 1) != 0,(flags & 2) != 0,surface);
        }
    }

    public record FlightFrame(ResourceLocation dimension,List<FlightCue> cues) {
        void write(FriendlyByteBuf out) {
            out.writeResourceLocation(dimension);
            out.writeByte(cues.size());
            for (FlightCue cue : cues) cue.write(out);
        }
        static FlightFrame read(FriendlyByteBuf in) {
            ResourceLocation dimension = in.readResourceLocation();
            int count = in.readUnsignedByte();
            if (count == 0 || count > MAX_FLIGHTS_PER_PACKET)
                throw new IllegalArgumentException("Invalid Magneto flight cue batch");
            var cues = new ArrayList<FlightCue>(count);
            for (int i=0;i<count;i++) {
                FlightCue cue = FlightCue.read(in);
                if (cue.valid()) cues.add(cue);
            }
            return new FlightFrame(dimension,List.copyOf(cues));
        }
        void handle(Supplier<NetworkEvent.Context> supplier) {
            var context = supplier.get();
            context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> MagnetoPhotonFxClient.acceptFlight(this)));
            context.setPacketHandled(true);
        }
    }

    // Keep codecs independent of the channel's Forge initialization.
    private static final class Wire {
        static void writeVec(FriendlyByteBuf out,Vec3 vec) {
            out.writeDouble(vec.x); out.writeDouble(vec.y); out.writeDouble(vec.z);
        }
        static Vec3 readVec(FriendlyByteBuf in) {
            return new Vec3(in.readDouble(),in.readDouble(),in.readDouble());
        }
    }

    public static void capture(ServerLevel level, int projectileId, Vec3 position, Vec3 axis) {
        queue(level,new Cue(Kind.CAPTURE,position,axis,projectileId,0,0,false));
    }
    public static void retrieve(ServerLevel level,int projectileId,Vec3 source,Vec3 slot){
        queue(level,new Cue(Kind.RETRIEVE,source,slot,projectileId,0,0,false));
    }
    public static void held(ServerLevel level, int projectileId, Vec3 position, Vec3 axis) {
        queue(level,new Cue(Kind.HELD,position,axis,projectileId,0,0,false));
    }
    public static void reflect(ServerLevel level, Vec3 origin, Vec3 axis, int count) {
        queue(level,new Cue(Kind.REFLECT,origin,axis,0,0,Mth.clamp(count,1,32),false));
    }
    public static void pull(ServerLevel level, Vec3 source, Vec3 hand, int materialId, int casterId,
                            float fraction, boolean item) {
        pull(level,source,hand,materialId,casterId,fraction,item,true);
    }
    public static void pull(ServerLevel level, Vec3 source, Vec3 hand,int materialId,int casterId,float fraction,boolean item,boolean toOrb) {
        pull(level,source,hand,materialId,casterId,fraction,item,toOrb,0);
    }
    public static void pull(ServerLevel level, Vec3 source, Vec3 hand,int materialId,int casterId,float fraction,boolean item,boolean toOrb,int paidWeight) {
        if (!Float.isFinite(fraction)) return;
        queue(level,new Cue(item ? Kind.ITEM_PULL : Kind.BLOCK_PULL,source,hand,materialId,casterId,
            Math.round(Mth.clamp(fraction,0f,1f)*255f),toOrb,toOrb?0:Mth.clamp(paidWeight,0,127)));
    }
    public static void pullNatural(ServerLevel level,Vec3 source,Vec3 hand,int materialId,int casterId,float fraction) {
        pullNatural(level,source,hand,materialId,casterId,fraction,true);
    }
    public static void pullNatural(ServerLevel level,Vec3 source,Vec3 hand,int materialId,int casterId,float fraction,boolean toOrb) {
        pullNatural(level,source,hand,materialId,casterId,fraction,toOrb,0);
    }
    public static void pullNatural(ServerLevel level,Vec3 source,Vec3 hand,int materialId,int casterId,float fraction,boolean toOrb,int paidWeight) {
        if (!Float.isFinite(fraction)) return;
        queue(level,new Cue(Kind.NATURAL_PULL,source,hand,materialId,casterId,
            Math.round(Mth.clamp(fraction,0f,1f)*255f),toOrb,toOrb?0:Mth.clamp(paidWeight,0,127)));
    }
    static void bankFeed(ServerLevel level,Vec3 chest,Vec3 hand,int caster,int amount) {
        if(amount>0)queue(level,new Cue(Kind.BANK_FEED,chest,hand,caster,0,Math.min(255,amount),false));
    }
    public static void burst(ServerLevel level, Vec3 hand, Vec3 end, float strength, boolean hit) {
        if (!Float.isFinite(strength) || strength <= 0) return;
        queue(level,new Cue(Kind.BURST,hand,end,0,0,Math.max(1,Math.round(Mth.clamp(strength,0f,1f)*255f)),hit));
    }

    private static void queue(ServerLevel level,Cue cue) {
        if (level == null || !cue.valid() || level.players().isEmpty()) return;
        var pending = PENDING.computeIfAbsent(level,l -> new ArrayList<>());
        if (pending.size() < MAX_PER_LEVEL) pending.add(cue);
        else if (cue.kind().priority() < Kind.HELD.priority()) {
            for (int i=pending.size()-1;i>=0;i--) {
                if (pending.get(i).kind().priority() > cue.kind().priority()) {
                    pending.set(i,cue);
                    break;
                }
            }
        }
    }

    static boolean flight(ServerLevel level,FlightCue cue) {
        if (level == null || !cue.valid() || level.players().isEmpty()) return false;
        var pending = PENDING_FLIGHTS.computeIfAbsent(level,l -> new ArrayList<>());
        if (pending.size() >= MAX_FLIGHTS_PER_LEVEL) {
            // A terminal cue matters more than interpolation. Removing before appending
            // keeps insertion order even if a same-tick launch and impact both exist.
            int priority = cue.kind().priority();
            int replacement = -1;
            for (int i=pending.size()-1;i>=0;i--) {
                if (pending.get(i).kind().priority() > priority) { replacement=i; break; }
            }
            if (replacement < 0) return false;
            pending.remove(replacement);
        }
        pending.add(cue);
        return true;
    }

    @Mod.EventBusSubscriber(modid = XGeneration.ID)
    public static final class Flush {
        @SubscribeEvent public static void tick(TickEvent.ServerTickEvent event) {
            if (event.phase != TickEvent.Phase.END) return;
            flushFlights(event);
            if (PENDING.isEmpty()) return;
            var it = PENDING.entrySet().iterator();
            while (it.hasNext()) {
                var next = it.next();
                ServerLevel level = next.getKey();
                if (level.getServer() != event.getServer()) continue;
                var pending = next.getValue();
                it.remove();
                pending.sort(Comparator.comparingInt(cue -> cue.kind().priority()));
                for (var player : level.players()) {
                    if (player.connection == null) continue;
                    var batch = new ArrayList<Cue>();
                    for (Cue cue : pending) {
                        if (!cue.nearby(player.position())) continue;
                        batch.add(cue);
                        if (batch.size() >= MAX_PER_PACKET) break;
                    }
                    if (!batch.isEmpty()) CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                        new Frame(level.dimension().location(),List.copyOf(batch)));
                }
            }
        }

        private static void flushFlights(TickEvent.ServerTickEvent event) {
            var it = PENDING_FLIGHTS.entrySet().iterator();
            while (it.hasNext()) {
                var next = it.next();
                ServerLevel level = next.getKey();
                if (level.getServer() != event.getServer()) continue;
                var pending = next.getValue();
                it.remove();
                for (var player : level.players()) {
                    if (player.connection == null) continue;
                    var nearby = new ArrayList<FlightCue>();
                    for (FlightCue cue : pending) if (cue.isNear(player.position())) nearby.add(cue);
                    if (nearby.size() > MAX_FLIGHTS_PER_PACKET) {
                        for (int priority=2;priority>=0 && nearby.size()>MAX_FLIGHTS_PER_PACKET;priority--)
                            for (int i=nearby.size()-1;i>=0 && nearby.size()>MAX_FLIGHTS_PER_PACKET;i--)
                                if (nearby.get(i).kind().priority() == priority) nearby.remove(i);
                    }
                    if (!nearby.isEmpty()) CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                        new FlightFrame(level.dimension().location(),List.copyOf(nearby)));
                }
            }
        }

        @SubscribeEvent public static void stopping(ServerStoppingEvent event) {
            PENDING.keySet().removeIf(level -> level.getServer() == event.getServer());
            PENDING_FLIGHTS.keySet().removeIf(level -> level.getServer() == event.getServer());
        }
    }
}
