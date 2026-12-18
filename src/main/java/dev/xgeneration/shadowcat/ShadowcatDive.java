package dev.xgeneration.shadowcat;

import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** The only vertical assist is a fresh, bounded intent within actual contiguous ordinary geometry. */
public final class ShadowcatDive {
    public static final double STEP=.18;
    public static final float DOWN_PITCH=55f;
    private static final long LEASE=12;
    private static final double EPS=1e-6;
    private static final Map<ServerPlayer,Intent> SERVER=new WeakHashMap<>();
    private static final Intent CLIENT=new Intent();
    private static Player local;
    private ShadowcatDive(){}

    private static final class Intent {
        int raw;
        boolean downSpent,jumpConsumed,wasInside,controlled;
        long until=-1,observedTick=-1;
        double observedY;
        ResourceKey<Level> dimension;
        void request(int key) {
            raw=key;
            if(!down())downSpent=false;
            if(!up())jumpConsumed=false;
        }
        boolean down(){return raw==-1||raw==2;}
        boolean up(){return raw>0;}
        void reset(){
            raw=0;downSpent=jumpConsumed=wasInside=controlled=false;
            until=observedTick=-1;observedY=0;dimension=null;
        }
    }
    private static boolean valid(int requested){return requested>=-1&&requested<=2;}
    /** Signed input: -1 crouch+look down, +1 jump, +2 both (jump wins), 0 neutral. */
    public static void clientIntent(int requested){if(valid(requested))CLIENT.request(requested);}
    public static void serverIntent(ServerPlayer p,int requested){
        if(!valid(requested)||!Shadowcat.isOwnerActive(p))return;
        var input=SERVER.computeIfAbsent(p,s->new Intent());
        input.dimension=p.level().dimension();
        input.request(requested);
        input.until=p.level().getGameTime()+LEASE;
    }
    static void reset(ServerPlayer p){SERVER.remove(p);}
    private static Intent server(ServerPlayer p){
        var input=SERVER.get(p);
        return input!=null && p.level().dimension().equals(input.dimension)
            && p.level().getGameTime()<=input.until && Shadowcat.isOwnerActive(p)
            ?input:null;
    }
    private static boolean clientOwner(Player p){
        return p.level().isClientSide&&Shadowcat.active(p)&&ShadowcatNet.clientPhaseRequest(p)!=0;
    }
    private static int direction(Player p,Intent input){
        if(input==null)return 0;
        if(input.up())return 1;
        return input.down()&&!input.downSpent&&p.isShiftKeyDown()&&p.getXRot()>=DOWN_PITCH?-1:0;
    }
    static int direction(Player p){
        return p.level().isClientSide?(clientOwner(p)?direction(p,CLIENT):0):
            p instanceof ServerPlayer sp?direction(sp,server(sp)):0;
    }
    public static boolean canRise(Player p){
        return Shadowcat.active(p)&&(p.level().isClientSide?clientOwner(p):
            p instanceof ServerPlayer sp&&Shadowcat.isOwnerActive(sp))
            && ShadowcatMovement.ordinaryOverlap(p,p.getBoundingBox());
    }
    public static boolean clientSuppressJump(Player p){
        if(!p.level().isClientSide||!CLIENT.up())return false;
        if(canRise(p))CLIENT.jumpConsumed=true;
        return CLIENT.jumpConsumed;
    }
    /** NaN preserves vanilla; a finite value changes only the vertical part of local travel. */
    public static double clientVelocity(Player p){
        if(local!=p){local=p;CLIENT.wasInside=CLIENT.controlled=CLIENT.downSpent=CLIENT.jumpConsumed=false;}
        if(!Shadowcat.active(p)){
            CLIENT.wasInside=CLIENT.controlled=CLIENT.downSpent=false;
            return Double.NaN;
        }
        var box=p.getBoundingBox();
        boolean inside=ShadowcatMovement.ordinaryOverlap(p,box);
        if(CLIENT.wasInside&&!inside&&CLIENT.controlled&&CLIENT.down())CLIENT.downSpent=true;
        CLIENT.wasInside=inside;
        int mode=direction(p);
        if(mode!=0){
            double possible=ShadowcatMovement.controlledVertical(p,box,mode*STEP);
            if(Double.isFinite(possible)){
                CLIENT.controlled=true;
                return possible;
            }
        }
        if(!inside)CLIENT.controlled=false;
        return inside?0:Double.NaN;
    }

    /** Called after the native move was accepted, before updating safe points and the teammate tether. */
    static void observe(ServerPlayer owner,Vec3 before){
        var input=server(owner);
        if(input==null)return;
        input.observedTick=owner.level().getGameTime();input.observedY=0;
        if(before==null)return;
        var moved=owner.position().subtract(before);
        int d=direction(owner,input);
        if(d==0||Math.abs(moved.y)<=EPS||Math.abs(moved.y)>STEP+EPS||Math.signum(moved.y)!=d)return;
        var oldBox=owner.getBoundingBox().move(moved.reverse());
        double legal=ShadowcatMovement.controlledVertical(owner,oldBox,moved.y);
        if(!Double.isFinite(legal)||Math.abs(legal-moved.y)>EPS)return;
        input.observedY=moved.y;
        if(input.down()&&!ShadowcatMovement.ordinaryOverlap(owner,owner.getBoundingBox()))input.downSpent=true;
        owner.resetFallDistance();
    }
    public static boolean ownerDisplaced(ServerPlayer owner,double actual){
        var input=server(owner);
        return input!=null&&input.observedTick==owner.level().getGameTime()&&
            Math.abs(input.observedY)>EPS&&Math.abs(input.observedY-actual)<=EPS;
    }
    public static boolean verticalActive(ServerPlayer owner){
        int d=direction(owner);return d!=0&&Double.isFinite(ShadowcatMovement.controlledVertical(owner,owner.getBoundingBox(),d*STEP));
    }
}
