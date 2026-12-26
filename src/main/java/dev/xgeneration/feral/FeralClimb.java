package dev.xgeneration.feral;

import dev.xgeneration.XGeneration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;

public final class FeralClimb {
    static final int FRONT_HANG = 7, DESCEND=8, DOWN_LEFT=9, DOWN_RIGHT=10, UP_LEFT=11, UP_RIGHT=12, CLAW_SLIDE=13;

    static int climbVisualMode(int mode){
        return switch(mode){
            case UP_LEFT, UP_RIGHT -> 2;
            case DOWN_LEFT, DOWN_RIGHT -> DESCEND;
            default -> mode;
        };
    }

    static boolean descending(int mode){return mode>=DESCEND&&mode<=DOWN_RIGHT;}
    static boolean vertical(int mode){return ascending(mode)||descending(mode)||mode==CLAW_SLIDE;}
    static boolean ascending(int mode){return mode==2||mode==UP_LEFT||mode==UP_RIGHT;}
    static int lateral(int mode){return mode==3||mode==DOWN_LEFT||mode==UP_LEFT?-1:mode==4||mode==DOWN_RIGHT||mode==UP_RIGHT?1:0;}
    private record Grip(int until,byte mode,int pullUntil,net.minecraft.core.Direction wall,
                        boolean fang,net.minecraft.world.level.Level level) {}
    private static final Map<ServerPlayer, Grip> GRIPS = new WeakHashMap<>();
    private record RecentWall(net.minecraft.world.level.Level level,net.minecraft.core.Direction face,int until) {}
    private static final Map<ServerPlayer, RecentWall> RECENT_WALLS = new WeakHashMap<>();
    private static final Map<ServerPlayer, BeastWallHold> BEAST_HOLDS = new WeakHashMap<>();
    private static final Map<UUID, RenderState> REMOTE = new HashMap<>();
    private static final net.minecraftforge.network.simple.SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
        XGeneration.id("feral_climb"), () -> "6", "6"::equals, "6"::equals);

    static void register() {
        CHANNEL.registerMessage(0, Intent.class, Intent::encode, Intent::decode, Intent::handle,
            Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(1, RenderState.class, RenderState::encode, RenderState::decode, RenderState::handle,
            Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        MinecraftForge.EVENT_BUS.addListener(FeralClimb::tick);
        MinecraftForge.EVENT_BUS.addListener(FeralClimb::watch);
    }

    static boolean gripping(ServerPlayer p) { var grip=GRIPS.get(p);return grip!=null; }

    static boolean canGrip(Player p) { return FeralWallMotion.wall(p)!=null; }

    // The client drives existing wall movement, but the server owns every accepted grip's lifetime.
    private static boolean validFangGrip(ServerPlayer p,Grip grip){
        return !grip.fang || grip.level==p.level() && FeralWallMotion.fangClimbing(p)
                && FeralWallMotion.eligible(p) && !dev.xgeneration.storm.StormParalysis.active(p);
    }

    public static net.minecraft.core.Direction contact(Player p){
        var prior=p instanceof ServerPlayer sp?GRIPS.get(sp):null;
        if(prior!=null && p instanceof ServerPlayer sp && !validFangGrip(sp,prior))prior=null;
        boolean beast=FeralWallMotion.beastClimbing(p);
        if(prior!=null&&FeralWallMotion.stillAgainst(p,prior.wall()))return prior.wall();
        if(p instanceof ServerPlayer sp&&!p.onGround()){
            var recent=RECENT_WALLS.get(sp);
            if(recent!=null&&recent.level==p.level()&&p.tickCount<recent.until&&FeralWallMotion.stillAgainst(p,recent.face))return recent.face;
        }
        return FeralWallMotion.wall(p,prior==null||!beast?null:prior.wall());
    }
    public static void release(ServerPlayer p){stop(p);}

    static void sendIntent(int mode) { CHANNEL.sendToServer(new Intent((byte)mode)); }

    static boolean visual(Player p) { return mode(p)!=0; }

    static byte mode(Player p) {
        var state=REMOTE.get(p.getUUID());
        return state==null||FeralDowned.isDown(p)?0:state.mode;
    }

    static net.minecraft.core.Direction renderWall(Player p) {
        var state=REMOTE.get(p.getUUID());
        return state==null?null:state.wall;
    }

    static void clearClient() { REMOTE.clear(); }

    private static void stop(ServerPlayer p) {
        if (GRIPS.remove(p)!=null)
            CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> p), new RenderState(p.getUUID(),(byte)0,null));
    }

    private static void tick(TickEvent.PlayerTickEvent e) {
        if (e.phase!=TickEvent.Phase.END || !(e.player instanceof ServerPlayer p)) return;
        var until=GRIPS.get(p);
        if(p.onGround())RECENT_WALLS.remove(p);
        var hold=BEAST_HOLDS.get(p);
        if(hold!=null){
            if(!FeralWallMotion.beastClimbing(p) || (until==null && p.onGround())) BEAST_HOLDS.remove(p);
            else if(hold.remaining(p.tickCount)==0){stop(p);return;}
        }
        if (until==null) return;
        if(!validFangGrip(p,until)){
            RECENT_WALLS.remove(p);
            stop(p);
            return;
        }
        if (p.tickCount>=until.until || until.mode==CLAW_SLIDE&&p.onGround() || contact(p)==null && !(until.mode==5 && p.tickCount<until.pullUntil && !FeralDowned.isDown(p) && FeralWallMotion.eligible(p))) stop(p);
        else p.resetFallDistance();
    }

    private static void watch(PlayerEvent.StartTracking e) {
        if (e.getEntity() instanceof ServerPlayer watcher && e.getTarget() instanceof ServerPlayer p) {
            var g=GRIPS.get(p);
            // A player can let go outside the watcher's tracking range. Reset any stale cached pose.
            var state=g!=null && validFangGrip(p,g)?new RenderState(p.getUUID(),g.mode,g.wall)
                    :new RenderState(p.getUUID(),(byte)0,null);
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> watcher),state);
        }
    }

    private record Intent(byte mode) {
        void encode(FriendlyByteBuf buf) { buf.writeByte(mode); }
        static Intent decode(FriendlyByteBuf buf) { return new Intent(buf.readByte()); }
        static void handle(Intent message, java.util.function.Supplier<NetworkEvent.Context> supplier) {
            var ctx=supplier.get();
            var p=ctx.getSender();
            if (p!=null) ctx.enqueueWork(() -> {
                if(dev.xgeneration.storm.StormParalysis.active(p) && message.mode!=0)return;
                var prior=GRIPS.get(p);
                if(prior!=null && !validFangGrip(p,prior)){
                    RECENT_WALLS.remove(p);
                    stop(p);
                    prior=null;
                }
                boolean finishing=message.mode==5 && prior!=null && (prior.mode!=5 || p.tickCount<prior.pullUntil) && FeralWallMotion.eligible(p) && !FeralDowned.isDown(p);
                var wall=contact(p);
                boolean beast=FeralWallMotion.beastClimbing(p);
                boolean slide=message.mode==CLAW_SLIDE;
                boolean validSlide=!p.onGround() && wall!=null;
                if(message.mode<1 || (slide?!validSlide:message.mode>(beast?UP_RIGHT:DOWN_RIGHT))
                        || FeralDowned.isDown(p) || wall==null&&!finishing){stop(p);return;}
                if(prior==null && p.onGround())return;
                if(beast && !BEAST_HOLDS.computeIfAbsent(p, ignored -> new BeastWallHold()).begin(p.tickCount)){stop(p);return;}
                int pullUntil=message.mode!=5?0:prior!=null && prior.mode==5?prior.pullUntil:p.tickCount+18;
                var face=wall!=null?wall:prior.wall();
                GRIPS.put(p,new Grip(p.tickCount+10,message.mode,pullUntil,face,FeralWallMotion.fangClimbing(p),p.level()));
                p.resetFallDistance();
                RECENT_WALLS.put(p,new RecentWall(p.level(),face,p.tickCount+20));
                if(!beast)FeralPounce.catchWall(p);
                if (prior==null || prior.mode!=message.mode || prior.wall!=face)
                    CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> p),new RenderState(p.getUUID(),message.mode,face));
            });
            ctx.setPacketHandled(true);
        }
    }

    private record RenderState(UUID who, byte mode, net.minecraft.core.Direction wall) {
        void encode(FriendlyByteBuf buf) { buf.writeUUID(who); buf.writeByte(mode); buf.writeByte(wall==null?-1:wall.get3DDataValue()); }
        static RenderState decode(FriendlyByteBuf buf) {
            var who=buf.readUUID();
            byte mode=buf.readByte(), face=buf.readByte();
            return new RenderState(who,mode,face<0?null:net.minecraft.core.Direction.from3DDataValue(face));
        }
        static void handle(RenderState message, java.util.function.Supplier<NetworkEvent.Context> supplier) {
            var ctx=supplier.get();
            ctx.enqueueWork(() -> {
                if (message.mode!=0) REMOTE.put(message.who,message); else REMOTE.remove(message.who);
            });
            ctx.setPacketHandled(true);
        }
    }
}
