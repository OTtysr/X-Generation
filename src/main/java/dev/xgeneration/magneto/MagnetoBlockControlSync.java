package dev.xgeneration.magneto;

import dev.xgeneration.XGeneration;
import dev.xgeneration.magneto.client.MagnetoBlockControlClient;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.network.*;

/** Client mining requests contain only a transient entity id. The server resolves and checks the hit. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,bus=Mod.EventBusSubscriber.Bus.MOD)
public final class MagnetoBlockControlSync {
    public static final int LIMIT=343;
    private static final UUID PREVIEW_ID=new UUID(0,0);
    private static final net.minecraftforge.network.simple.SimpleChannel NET=NetworkRegistry.newSimpleChannel(
        XGeneration.id("magneto_block_pose"),()->"5","5"::equals,"5"::equals);
    public record Part(BlockPos origin,BlockState state,Vec3 center,int remaining,int capacity) {
        /** Transient hit flash only; authoritative pieces supply real reserves. */
        public Part(BlockPos origin,BlockState state,Vec3 center){this(origin,state,center,1,1);}
        Part translate(Vec3 delta){return new Part(origin,state,center.add(delta),remaining,capacity);}
    }
    public record Wear(BlockPos origin,int remaining,int capacity){}
    public enum Kind { LIFT, FULL, MOVE, END, PREVIEW, HIT, CHARGE, SHATTER, QUALITY, GRIP, SLAM }
    public record Frame(ResourceLocation dimension,int entity,UUID owner,UUID group,Kind kind,boolean flight,
                        Vec3 anchor,List<Part> parts,int selected,List<BlockPos> outline,List<Wear> wear) {
        public Frame{parts=List.copyOf(parts);outline=List.copyOf(outline);wear=List.copyOf(wear);}
        public Frame(ResourceLocation dimension,int entity,UUID owner,UUID group,Kind kind,boolean flight,
                     Vec3 anchor,List<Part> parts,int selected,List<BlockPos> outline){
            this(dimension,entity,owner,group,kind,flight,anchor,parts,selected,outline,List.of());
        }
        void write(FriendlyByteBuf b) {
            b.writeResourceLocation(dimension);b.writeVarInt(entity);b.writeUUID(owner);b.writeUUID(group);b.writeByte(kind.ordinal());
            if(kind==Kind.END)return;
            if(kind==Kind.QUALITY){
                b.writeVarInt(wear.size());for(var q:wear){b.writeBlockPos(q.origin);b.writeVarInt(q.remaining);b.writeVarInt(q.capacity);}return;
            }
            if(kind==Kind.CHARGE || kind==Kind.SLAM){b.writeByte(selected);return;}
            if(kind==Kind.PREVIEW){
                b.writeVarInt(selected);b.writeBoolean(flight);b.writeBoolean(!outline.isEmpty());
                if(!outline.isEmpty()){
                    int width=previewWidth(selected,flight);var base=minimum(outline);b.writeBlockPos(base);
                    // The mask is exactly the authorized positions, NOT a filled guessed box. At width seven it is only 48 bytes.
                    long[] words=new long[(width*width*width+63)/64];
                    for(var at:outline){int x=at.getX()-base.getX(),y=at.getY()-base.getY(),z=at.getZ()-base.getZ();
                        if(x>=0&&y>=0&&z>=0&&x<width&&y<width&&z<width){int bit=x+width*(y+width*z);words[bit>>>6]|=1L<<(bit&63);}}
                    for(long w:words)b.writeLong(w);
                }return;
            }
            b.writeBoolean(flight);b.writeDouble(anchor.x);b.writeDouble(anchor.y);b.writeDouble(anchor.z);
            if(kind==Kind.MOVE)return;
            b.writeVarInt(parts.size());
            for(var p:parts){b.writeBlockPos(p.origin);b.writeVarInt(Block.getId(p.state));
                if(kind==Kind.FULL||kind==Kind.LIFT){b.writeVarInt(p.remaining);b.writeVarInt(p.capacity);}
                Vec3 off=p.center.subtract(anchor);b.writeFloat((float)off.x);b.writeFloat((float)off.y);b.writeFloat((float)off.z);}
        }
        static Frame read(FriendlyByteBuf b) {
            var dim=b.readResourceLocation();int id=b.readVarInt();var owner=b.readUUID();var group=b.readUUID();
            int ord=b.readUnsignedByte();if(id<0||ord>=Kind.values().length)throw new IllegalArgumentException("Invalid magnetic block header");
            var k=Kind.values()[ord];boolean flight=false;Vec3 anchor=Vec3.ZERO;int selected=0;
            List<Part> parts=new ArrayList<>();List<BlockPos> outline=new ArrayList<>();
            if(k==Kind.QUALITY){
                int n=bounded(b.readVarInt());if(n==0)throw new IllegalArgumentException("Empty magnetic quality");
                var wear=new ArrayList<Wear>(n);var seen=new HashSet<BlockPos>();
                for(int i=0;i<n;i++){
                    var at=b.readBlockPos();int left=b.readVarInt(),cap=b.readVarInt();
                    if(!seen.add(at)||left<=0||cap<left)throw new IllegalArgumentException("Invalid magnetic quality");
                    wear.add(new Wear(at,left,cap));
                }
                return new Frame(dim,id,owner,group,k,false,anchor,parts,0,outline,wear);
            }else if(k==Kind.CHARGE || k==Kind.SLAM){
                selected=b.readByte();if(selected< -1||selected>40)throw new IllegalArgumentException("Invalid magnetic throw charge");
            }else if(k==Kind.PREVIEW){
                selected=bounded(b.readVarInt());flight=b.readBoolean();int width=previewWidth(selected,flight);
                if(width<0)throw new IllegalArgumentException("Invalid selection shape");
                if(b.readBoolean()){
                    if(width==0)throw new IllegalArgumentException("Empty selection width");
                    var base=b.readBlockPos();int volume=width*width*width;
                    for(int start=0;start<volume;start+=64){long word=b.readLong();
                        while(word!=0){int bit=start+Long.numberOfTrailingZeros(word);word&=word-1;
                            if(bit>=volume||outline.size()>=selected)throw new IllegalArgumentException("Invalid selection mask");
                            outline.add(base.offset(bit%width,bit/width%width,bit/(width*width)));}
                    }
                }
            }else if(k!=Kind.END){
                flight=b.readBoolean();anchor=new Vec3(b.readDouble(),b.readDouble(),b.readDouble());
                if(!position(anchor))throw new IllegalArgumentException("Invalid magnetic block anchor");
                if(k!=Kind.MOVE){
                    int n=bounded(b.readVarInt());if((k==Kind.GRIP?n!=0:n==0)||k==Kind.HIT&&n!=1)throw new IllegalArgumentException("Invalid block group size");
                    Set<BlockPos> unique=new HashSet<>();
                    for(int i=0;i<n;i++){
                        var origin=b.readBlockPos();int stateId=b.readVarInt();var state=Block.BLOCK_STATE_REGISTRY.byId(stateId);
                        int left=k==Kind.SHATTER?0:1,cap=1;
                        if(k==Kind.FULL||k==Kind.LIFT){
                            left=b.readVarInt();cap=b.readVarInt();if(left<1||left>cap)throw new IllegalArgumentException("Invalid live block reserve");
                        }
                        var center=anchor.add(b.readFloat(),b.readFloat(),b.readFloat());
                        if(!unique.add(origin)||state==null||state.isAir()||!position(center)||center.distanceToSqr(anchor)>256*256)
                            throw new IllegalArgumentException("Invalid magnetic block part");
                        parts.add(new Part(origin,state,center,left,cap));
                    }
                }
            }
            return new Frame(dim,id,owner,group,k,flight,anchor,parts,selected,outline);
        }
    }
    private static int bounded(int n){if(n<0||n>LIMIT)throw new IllegalArgumentException("Magnetic block bound");return n;}
    private static boolean position(Vec3 p){return p!=null&&Math.abs(p.x)<=3.01e7&&Math.abs(p.z)<=3.01e7&&Math.abs(p.y)<=2.05e3;}
    private static Frame frame(ServerPlayer p,UUID id,Kind k,boolean flying,Vec3 a,List<Part> parts,int selected,List<BlockPos> outline){
        return new Frame(p.level().dimension().location(),p.getId(),p.getUUID(),id,k,flying,a,parts,selected,outline);
    }
    private static void broadcast(ServerPlayer p,Frame f){if(p.connection!=null)NET.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),f);}
    private static void direct(ServerPlayer p,Frame f){if(p.connection!=null)NET.send(PacketDistributor.PLAYER.with(()->p),f);}
    private record Key(ResourceLocation dimension,UUID owner,UUID group){}
    private record Live(Frame lastFull,Vec3 anchor,long last,long refreshed){}
    private static final Map<Key,Live> LIVE=new HashMap<>();
    private record Selection(Frame frame,long tick){}
    private static final Map<UUID,Selection> PREVIEWS=new HashMap<>();
    private record Charge(UUID group,int value,long stamp){}
    private static final Map<UUID,Charge> CHARGES=new HashMap<>();
    /** Negative cancels; at forty the grip persists until the physical attack key actually releases. */
    public static void charge(ServerPlayer p,UUID group,int ticks){
        if(p==null||group==null)return;
        int value=Math.min(40,Math.max(-1,ticks));long now=p.level().getGameTime();
        var before=CHARGES.get(p.getUUID());
        if(value<0){
            if(before==null||!before.group.equals(group))return;
            CHARGES.remove(p.getUUID());
        }else{
            if(before!=null&&before.group.equals(group)&&now>=before.stamp&&now-before.stamp<12&&
                (before.value==value||(value>before.value&&value<40&&value-before.value<4)))return;
            CHARGES.put(p.getUUID(),new Charge(group,value,now));
        }
        direct(p,frame(p,group,Kind.CHARGE,false,Vec3.ZERO,List.of(),value,List.of()));
    }
    static void slam(ServerPlayer p,UUID group,int strength){
        direct(p,frame(p,group,Kind.SLAM,false,Vec3.ZERO,List.of(),strength,List.of()));
    }
    static void grip(ServerPlayer p,UUID group,Vec3 center){
        broadcast(p,frame(p,group,Kind.GRIP,false,center,List.of(),0,List.of()));
    }
    public static void snapshot(ServerPlayer p,UUID group,boolean flying,List<Part> parts){
        if(p==null||group==null||parts==null||parts.isEmpty()||parts.size()>LIMIT)return;
        // First part is a stable formation pivot. Only the pivot goes over the wire for ordinary rigid movement.
        Vec3 anchor=parts.get(0).center();if(!position(anchor))return;
        var key=new Key(p.level().dimension().location(),p.getUUID(),group);var old=LIVE.get(key);long now=p.level().getGameTime();
        boolean full=old==null||old.lastFull.entity!=p.getId()||old.lastFull.flight!=flying||old.lastFull.parts.size()!=parts.size()||old.refreshed<0;
        List<Wear> wear=null;
        if(!full){
            var last=old.lastFull;var delta=anchor.subtract(last.anchor);
            for(int i=0;i<parts.size();i++){
                var cur=parts.get(i);var prev=last.parts.get(i);
                if(!cur.origin.equals(prev.origin)||cur.state!=prev.state||cur.center.distanceToSqr(prev.center.add(delta))>.000004){full=true;break;}
                if(cur.remaining!=prev.remaining||cur.capacity!=prev.capacity){
                    if(wear==null)wear=new ArrayList<>();
                    wear.add(new Wear(cur.origin,cur.remaining,cur.capacity));
                }
            }
        }
        if(full){
            var f=frame(p,group,old==null&&!flying?Kind.LIFT:Kind.FULL,flying,anchor,parts,0,List.of());
            LIVE.put(key,new Live(f,anchor,now,now));broadcast(p,f);
        }else{
            // Static holds still send heartbeats. Never resend 49 identical reserves just to move one pivot.
            boolean move=anchor.distanceToSqr(old.anchor)>1e-10||now-old.refreshed>=8;
            Frame baseline=old.lastFull;
            if(wear!=null){
                baseline=frame(p,group,Kind.FULL,flying,anchor,parts,0,List.of());
                broadcast(p,new Frame(p.level().dimension().location(),p.getId(),p.getUUID(),group,Kind.QUALITY,
                    flying,Vec3.ZERO,List.of(),0,List.of(),wear));
            }
            LIVE.put(key,new Live(baseline,anchor,now,move||wear!=null?now:old.refreshed));
            if(move)broadcast(p,frame(p,group,Kind.MOVE,flying,anchor,List.of(),0,List.of()));
        }
    }
    /** A returning formation follows the physics owner's snapshots, but is no longer an active grip. */
    public static void returning(ServerPlayer p,UUID group,List<Part> pieces){snapshot(p,group,true,pieces);}
    /** Emit only after each source has been irrevocably consumed by its authoritative escrow transaction. */
    public static void shatter(ServerPlayer p,UUID group,List<Part> destroyed){
        if(p==null||group==null||destroyed==null||destroyed.isEmpty()||destroyed.size()>LIMIT)return;
        var actual=destroyed.stream().filter(x->x!=null&&x.origin()!=null&&x.state()!=null&&!x.state().isAir()&&position(x.center())).toList();
        if(actual.isEmpty())return;
        var lost=new HashSet<BlockPos>();for(var part:actual)lost.add(part.origin());
        var key=new Key(p.level().dimension().location(),p.getUUID(),group);
        var prior=LIVE.get(key);
        // Update the late-tracker cache at the same instant as the shatter, rather than waiting for the next movement tick.
        if(prior!=null){
            var old=prior.lastFull;var delta=prior.anchor.subtract(old.anchor);
            var survive=old.parts.stream().filter(x->!lost.contains(x.origin())).map(x->x.translate(delta)).toList();
            if(survive.isEmpty())LIVE.remove(key);
            else{
                var live=frame(p,group,Kind.FULL,old.flight,survive.get(0).center(),survive,0,List.of());
                LIVE.put(key,new Live(live,live.anchor,p.level().getGameTime(),-1));
            }
        }
        broadcast(p,frame(p,group,Kind.SHATTER,true,actual.get(0).center(),actual,0,List.of()));
    }
    public static void shatter(ServerPlayer p,UUID group,BlockPos origin,BlockState state,Vec3 center){
        shatter(p,group,List.of(new Part(origin,state,center)));
    }
    public static void clear(ServerPlayer p,UUID group){
        if(p==null||group==null)return;
        charge(p,group,-1);
        LIVE.remove(new Key(p.level().dimension().location(),p.getUUID(),group));
        broadcast(p,frame(p,group,Kind.END,false,Vec3.ZERO,List.of(),0,List.of()));
    }
    public static void impact(ServerPlayer p,UUID group,BlockPos origin,BlockState mat,Vec3 point){
        if(p!=null&&origin!=null&&group!=null&&mat!=null&&!mat.isAir()&&position(point))
            broadcast(p,frame(p,group,Kind.HIT,true,point,List.of(new Part(origin,mat,point)),0,List.of()));
    }
    static int previewSlots(int width,boolean sphere){return width==0?0:!sphere?width*width*width:width==1?1:width==3?7:width==5?33:123;}
    public static int previewWidth(int slots,boolean sphere){
        if(slots==0)return 0;
        for(int w=1;w<=7;w+=2)if(slots==previewSlots(w,sphere))return w;return -1;
    }
    private static BlockPos minimum(List<BlockPos> positions){
        int x=Integer.MAX_VALUE,y=x,z=x;for(var p:positions){x=Math.min(x,p.getX());y=Math.min(y,p.getY());z=Math.min(z,p.getZ());}
        return new BlockPos(x,y,z);
    }
    public static void preview(ServerPlayer p,int slots,List<BlockPos> cells){preview(p,slots,cells,false);}
    public static void preview(ServerPlayer p,int width,boolean sphere,List<BlockPos> cells){
        if(width!=0&&width!=1&&width!=3&&width!=5&&width!=7)return;
        int slots=previewSlots(width,sphere);
        preview(p,slots,cells,sphere);
    }
    public static void preview(ServerPlayer p,int selected,List<BlockPos> candidates,boolean sphere){
        if(p==null||candidates==null||previewWidth(selected,sphere)<0)return;
        int cap=Math.max(0,Math.min(LIMIT,selected));var positions=candidates.stream().limit(cap).map(BlockPos::immutable).distinct().toList();
        var f=frame(p,PREVIEW_ID,Kind.PREVIEW,sphere,Vec3.ZERO,List.of(),cap,positions);
        var old=PREVIEWS.get(p.getUUID());long now=p.level().getGameTime();
        if(cap==0){if(old!=null){PREVIEWS.remove(p.getUUID());direct(p,f);}return;}
        if(old!=null&&old.frame.equals(f)&&now-old.tick<8)return;
        PREVIEWS.put(p.getUUID(),new Selection(f,now));direct(p,f);
    }
    @Mod.EventBusSubscriber(modid=XGeneration.ID) public static final class Lifecycle {
        @SubscribeEvent public static void tracking(PlayerEvent.StartTracking e){
            if(!(e.getEntity() instanceof ServerPlayer viewer)||!(e.getTarget() instanceof ServerPlayer actor))return;
            for(var entry:LIVE.entrySet()){
                var k=entry.getKey();var data=entry.getValue();var f=data.lastFull;
                if(!k.owner.equals(actor.getUUID())||!k.dimension.equals(viewer.level().dimension().location())||f.entity!=actor.getId())continue;
                var delta=data.anchor.subtract(f.anchor);
                var parts=f.parts.stream().map(part->part.translate(delta)).toList();
                direct(viewer,frame(actor,k.group,Kind.FULL,f.flight,data.anchor,parts,0,List.of()));
            }
        }
        @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e){UUID id=e.getEntity().getUUID();LIVE.keySet().removeIf(k->k.owner.equals(id));PREVIEWS.remove(id);CHARGES.remove(id);}
        @SubscribeEvent public static void cleanup(TickEvent.ServerTickEvent e){
            if(e.phase!=TickEvent.Phase.END||e.getServer().getTickCount()%40!=0)return;
            LIVE.entrySet().removeIf(x->{var p=e.getServer().getPlayerList().getPlayer(x.getKey().owner);return p==null||!p.level().dimension().location().equals(x.getKey().dimension)||p.level().getGameTime()-x.getValue().last>40;});
            PREVIEWS.entrySet().removeIf(x->{var p=e.getServer().getPlayerList().getPlayer(x.getKey());return p==null||p.level().getGameTime()-x.getValue().tick>40;});
        }
        @SubscribeEvent public static void stop(ServerStoppedEvent e){LIVE.clear();PREVIEWS.clear();CHARGES.clear();}
    }
    private record Mine(int id){}
    public static void mine(int id){NET.sendToServer(new Mine(id));}
    @SubscribeEvent public static void setup(FMLCommonSetupEvent e){e.enqueueWork(()->{NET.registerMessage(0,Frame.class,Frame::write,Frame::read,(msg,s)->{
        var ctx=s.get();ctx.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->MagnetoBlockControlClient.accept(msg)));ctx.setPacketHandled(true);
    },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        NET.registerMessage(1,Mine.class,(m,b)->b.writeVarInt(m.id),b->new Mine(b.readVarInt()),(m,s)->{
            var ctx=s.get();var player=ctx.getSender();
            if(player!=null)ctx.enqueueWork(()->MagnetoBlockControl.mine(player,m.id));
            ctx.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_SERVER));
    });}
    private MagnetoBlockControlSync(){}
}