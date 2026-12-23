package dev.xgeneration.magneto.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import dev.xgeneration.XGeneration;
import dev.xgeneration.client.ShaderCompat;
import dev.xgeneration.magneto.MagnetoGatherFx;
import dev.xgeneration.magneto.MagnetoGatherOrbSync.Form;
import dev.xgeneration.magneto.MagnetoShieldGeometry;
import dev.xgeneration.magneto.MagnetoSpikeGeometry;
import org.joml.Matrix3f;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** The cast orb is dense, layered wrought metal that grows in the actual visible hand. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class MagnetoGatherOrbClient {
    private static final Map<Integer,Frame> ORBS=new HashMap<>();
    private static final Map<Integer,Flight> FLIGHTS=new HashMap<>();
    private static final MultiBufferSource.BufferSource BUFFER=MultiBufferSource.immediate(new BufferBuilder(12288));
    private static final MultiBufferSource.BufferSource VISOR_BUFFER=MultiBufferSource.immediate(new BufferBuilder(12288));
    private static ClientLevel attached;
    private static final int EXPIRY=25, FLIGHT_EXPIRY=7, MAX_FLIGHTS=128;
    private static final int CORE=0, TURN=1, RIM=2, SHOULDER=3, FACE=4, LOWER=5;
    private static final int[] STEEL={0x6b747b,0x536473,0xc2d1d7,0x99adb7,0xa5b3b9,0x81939e};
    private static final Vector3f KEY_LIGHT=new Vector3f(-.48f,.79f,.39f).normalize();
    private static final Vector3f FILL_LIGHT=new Vector3f(.64f,-.18f,-.79f).normalize();
    private static final List<Triangle> METAL_MESH=buildMesh();
    // One indexed copy of the hand sphere. Its plates themselves unfold; no crossfaded second model.
    private static final ForgedDisc DISC=new ForgedDisc(METAL_MESH);

    private record Triangle(Vector3f a,Vector3f b,Vector3f c,Vector3f normal,int surface,float tone) {}
    private static final class Frame {
        final UUID owner;
        long seen;
        int mass,cap,lastPositive;
        Form form=Form.GATHERING;
        float fold,previousFold,drawnDisc,split,previousSplit;
        final Vec3[] drawnTips=new Vec3[5];
        int drawnTipsCount;
        long formationSeed,drawnTipsTick,spikeAimTick=Long.MIN_VALUE;
        double spikeAimDistance;
        float wear,targetWear,previousWear,drawnWear,drawnChip;
        boolean lowering;
        float previous,radius,drawnRadius;
        Vec3 drawnCenter;
        long drawnTick;
        Frame(UUID owner,long tick){this.owner=owner;seen=tick;}
    }

    private static final class Flight {
        final UUID owner;
        final int actorId,mass;
        final float radius;
        final Vec3 handCorrection;
        final MagnetoFlightMotion motion;
        Vec3 drawn;
        double lastRenderedAt=Double.NEGATIVE_INFINITY;
        long seen,sampled=Long.MIN_VALUE;
        float drawnRadius;
        Flight(UUID owner,int actorId,int mass,float radius,Vec3 origin,Vec3 handCorrection) {
            this.owner=owner;this.actorId=actorId;this.mass=mass;this.radius=radius;
            this.motion=new MagnetoFlightMotion(origin);
            this.handCorrection=handCorrection;
        }
    }

    private MagnetoGatherOrbClient(){}

    public static void accept(int id,UUID owner,int mass,int cap) {
        accept(id,owner,mass,cap,cap<=0?Form.CLEAR:Form.GATHERING);
    }

    public static void accept(int id,UUID owner,int mass,int cap,Form form) {
        accept(id,owner,mass,cap,form,mass);
    }

    public static void accept(int id,UUID owner,int mass,int cap,Form form,int shieldPeakMass) {
        accept(id,owner,mass,cap,form,shieldPeakMass,0L);
    }
    public static void accept(int id,UUID owner,int mass,int cap,Form form,int shieldPeakMass,long formationSeed) {
        ClientLevel level=Minecraft.getInstance().level;
        attach(level);
        if(level==null || id<0) return;
        if(cap<=0||form==null||form==Form.CLEAR) {
            Frame f=ORBS.get(id);
            if(f!=null&&f.owner.equals(owner)) { f.lowering=true; f.mass=0; f.form=Form.CLEAR; }
            return;
        }
        if(level.getEntity(id)!=null && (!(level.getEntity(id) instanceof Player player)||!player.getUUID().equals(owner))) return;
        Frame old=ORBS.get(id);
        if(old==null||!old.owner.equals(owner)) {
            if(ORBS.size()>=128) return;
            old=new Frame(owner,level.getGameTime());
            old.radius=old.previous=0;
            ORBS.put(id,old);
        }
        old.seen=level.getGameTime();
        // Bank collection is intentionally hand/streams only. Even a stale mass cannot
        // create an orb or accept a fire input before an explicit materialisation.
        int remaining=form==Form.GATHERING?0:Mth.clamp(mass,0,cap);
        if(remaining==0){
            old.previous=old.radius=old.drawnRadius=0;old.lastPositive=0;
            old.drawnCenter=null;old.drawnDisc=old.drawnWear=old.drawnChip=0;
            old.fold=old.previousFold=old.split=old.previousSplit=0;
            old.drawnTipsCount=0;
        }
        if(form==Form.SHIELD){
            float wear=shieldPeakMass<=0?0:Mth.clamp(1f-remaining/(float)shieldPeakMass,0f,1f);
            if(old.form==Form.SHIELD && remaining<old.mass && level.getEntity(id) instanceof Player actor){
                var disc=MagnetoShieldGeometry.of(actor,1,old.mass,cap);
                MagnetoGatherPhoton.shieldFlake(level,disc.center(),disc.normal(),(old.mass-remaining)/(float)Math.max(1,shieldPeakMass));
            }
            old.targetWear=wear;
        }else if(form==Form.GATHERING && old.lowering){old.targetWear=old.wear=old.previousWear=0;}
        old.mass=remaining;
        if(old.mass>0)old.lastPositive=old.mass;
        if(form==Form.SPIKES)old.formationSeed=formationSeed;
        old.form=form;
        old.lowering=false;
        old.cap=cap;
    }

    /** Server flight snapshots carry physics positions; the hand adjustment fades only on this viewer. */
    public static void acceptFlight(int shotId,int actorId,UUID actor,Vec3 previous,Vec3 current,
                                    int mass,int capacity,boolean finished) {
        ClientLevel level=Minecraft.getInstance().level;
        attach(level);
        if(level==null||shotId<0||actorId<0||actor==null||!finite(previous)||!finite(current))return;
        Flight f=FLIGHTS.get(shotId);
        if(f!=null&&(!actor.equals(f.owner)||actorId!=f.actorId))return;
        if(finished){
            FLIGHTS.remove(shotId);
            MagnetoGatherPhoton.stopBallTrail(level,shotId);
            return;
        }
        float radius=radiusFor(mass,capacity);
        if(radius<=0)return;
        if(level.getEntity(actorId)!=null && (!(level.getEntity(actorId) instanceof Player player)
            ||!actor.equals(player.getUUID())))return;
        long now=level.getGameTime();
        boolean starting=f==null;
        if(starting) {
            if(FLIGHTS.size()>=MAX_FLIGHTS)return;
            Vec3 correction=Vec3.ZERO;
            boolean launching=previous.distanceToSqr(current)<1e-9;
            Frame holding=ORBS.get(actorId);
            if(launching&&holding!=null&&actor.equals(holding.owner)){
                if(holding.drawnCenter!=null&&now-holding.drawnTick>=0&&now-holding.drawnTick<=4
                    &&holding.drawnRadius>.012f&&holding.drawnCenter.distanceToSqr(current)<=1.35*1.35) {
                    // Keep the radius the player actually saw, including an unfinished grow animation.
                    radius=holding.drawnRadius;
                    correction=holding.drawnCenter.subtract(current);
                }
                // Do not render a second copy left behind in the palm, regardless of clear-packet order.
                ORBS.remove(actorId);
            }
            f=new Flight(actor,actorId,mass,radius,previous,correction);
            FLIGHTS.put(shotId,f);
        }
        double stamp=Math.max(f.lastRenderedAt,now+(double)Mth.clamp(Minecraft.getInstance().getFrameTime(),0f,1f));
        if(!f.motion.step(previous,current,stamp)&&!starting)return;
        f.seen=now;
        if(starting)sampleTrail(level,shotId,f,now,0);
    }

    /** A terminal contact can end at the true point; canceled/range-only shots just fade. */
    public static void finishFlightTrail(ClientLevel level,int shotId,Vec3 contact,int mass,boolean contacted) {
        if(level==null||level!=attached||!FLIGHTS.containsKey(shotId))return;
        if(contacted&&finite(contact))MagnetoGatherPhoton.ballTrail(level,shotId,contact,mass,true);
    }

    private static void sampleTrail(ClientLevel level,int id,Flight f,long now,float partial) {
        if(f.sampled==now)return;
        f.sampled=now;
        MagnetoGatherPhoton.ballTrail(level,id,flightCenter(level,f,now,partial),f.mass,false,
            frame -> flightVisualPosition(level,id,(float)frame));
    }

    /** Photon and the mesh read the same interpolated center; this never advances simulation. */
    public static Vec3 flightVisualPosition(ClientLevel level,int id,float partial) {
        if(level==null||level!=attached)return null;
        Flight f=FLIGHTS.get(id);
        return f==null?null:flightCenter(level,f,level.getGameTime(),Mth.clamp(partial,0,1));
    }

    private static Vec3 flightCenter(ClientLevel level,Flight f,long now,float partial) {
        Vec3 server=f.motion.center(Math.max(f.lastRenderedAt,now+(double)partial));
        float blend=Mth.clamp(flightAge(f,now,partial)/2.5f,0,1);
        float ease=1-blend*blend*(3-2*blend);
        if(ease<=0||f.handCorrection.lengthSqr()<1e-9)return server;
        Vec3 visible=server.add(f.handCorrection.scale(ease));
        // A local palm nudge never paints on the far side of a wall.
        var clip=level.clip(new ClipContext(server,visible,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,
            level.getEntity(f.actorId)));
        return clip.getType()==HitResult.Type.MISS?visible:clip.getLocation().lerp(server,.06);
    }

    private static float flightAge(Flight f,long now,float partial) {
        return (float)f.motion.age(Math.max(f.lastRenderedAt,now+(double)partial));
    }

    private static boolean finite(Vec3 p) {
        return p!=null&&Double.isFinite(p.x)&&Double.isFinite(p.y)&&Double.isFinite(p.z);
    }

    /** The authoritative zero-mass start raises the hand, but cannot create a visible ball. */
    public static boolean gathering(Player player) {
        if(player.level()!=attached)return false;
        Frame f=ORBS.get(player.getId());
        return f!=null&&!f.lowering&&f.form.gathering()&&f.owner.equals(player.getUUID());
    }

    public static Form form(Player player) {
        if(player==null||player.level()!=attached)return Form.CLEAR;
        var f=ORBS.get(player.getId());
        return f!=null&&!f.lowering&&f.owner.equals(player.getUUID())?f.form:Form.CLEAR;
    }

    /** The reserve enters the torso, never an existing ball. Only direct forging ends at the orb. */
    public static Vec3 collectionPoint(Player actor,float partial,boolean toOrb) {
        return toOrb?visiblePalm(actor,partial):MagnetoGatherFx.collectPoint(actor,partial,false);
    }

    public static boolean controllable(Player player) {
        if(player==null||player.level()!=attached)return false;
        Frame f=ORBS.get(player.getId());
        return f!=null&&f.mass>0&&!f.lowering&&(f.form==Form.HELD||f.form==Form.SHIELD||f.form==Form.SPIKES)&&f.owner.equals(player.getUUID());
    }

    public static long formationSeed(Player actor){
        if(actor==null||actor.level()!=attached)return 0L;
        Frame f=ORBS.get(actor.getId());return f!=null&&actor.getUUID().equals(f.owner)?f.formationSeed:0L;
    }

    public static boolean spiked(Player player){ return controllable(player)&&form(player)==Form.SPIKES; }
    public static int lastDrawnSpikeCount(int actorId){
        Frame f=ORBS.get(actorId);return f==null?0:f.drawnTipsCount;
    }
    public static Vec3 lastDrawnSpikeTip(int actorId,int i){
        Frame f=ORBS.get(actorId);return f==null||i<0||i>=f.drawnTipsCount?null:f.drawnTips[i];
    }
    static void hideLaunchedSpikes(int id,UUID owner) {
        Frame f=ORBS.get(id);
        if(f!=null&&owner.equals(f.owner)&&(f.form==Form.SPIKES||f.form==Form.CLEAR)){
            // The shot has taken the entire metal pool. Do not leave a shrinking second cluster behind.
            f.lowering=true;f.mass=0;f.previous=f.radius=f.drawnRadius=0;f.form=Form.CLEAR;
        }
    }
    static Vec3 launchTip(ClientLevel level,int actorId,UUID owner,int index){
        var f=ORBS.get(actorId);
        if(level!=attached||f==null||!owner.equals(f.owner)||level.getGameTime()-f.drawnTipsTick>3)return null;
        return lastDrawnSpikeTip(actorId,index);
    }

    public static boolean shielded(Player player) {
        return controllable(player)&&ORBS.get(player.getId()).form==Form.SHIELD;
    }

    public static float shieldBlend(Player player,float partial) {
        if(player==null||player.level()!=attached)return 0;
        var f=ORBS.get(player.getId());
        return f!=null&&f.owner.equals(player.getUUID())?fold(f,partial):0;
    }

    private static float fold(Frame f,float partial) {
        float t=Mth.lerp(Mth.clamp(partial,0,1),f.previousFold,f.fold);
        return t*t*(3f-2f*t);
    }

    public static Vec3 lastDrawnHeldCenter(int id) {
        Frame f=ORBS.get(id);return f==null?null:f.drawnCenter;
    }

    /** Largest visual rim notch (in blocks) in the last drawn pose; zero for pristine shields. */
    public static float lastDrawnShieldChip(int id){
        Frame f=ORBS.get(id);return f==null?0:f.drawnChip;
    }

    public static float lastDrawnShieldWear(int id) {
        Frame f=ORBS.get(id);return f==null?0:f.drawnWear;
    }

    public static float lastDrawnShieldRadius(int id) {
        Frame f=ORBS.get(id);return f==null?0:f.drawnDisc;
    }

    /** Same real camera-correct hand position for the orb and the arriving Photon fragments. */
    public static Vec3 visiblePalm(Player player,float partial) {
        var mc=Minecraft.getInstance();
        boolean first=player==mc.player&&player==mc.getCameraEntity()&&mc.options.getCameraType().isFirstPerson();
        Frame data=ORBS.get(player.getId());
        float radius=data!=null&&data.owner.equals(player.getUUID())?Mth.lerp(Mth.clamp(partial,0,1),data.previous,data.radius):0;
        var sampled=MagnetoGatherPose.renderedPalm(player);
        if(sampled!=null){
            Vec3 palm=sampled.point().add(sampled.outward().scale(.04+.64*radius));
            if(first){
                Vec3 camera=mc.gameRenderer.getMainCamera().getPosition(), forward=player.getViewVector(partial);
                double depth=palm.subtract(camera).dot(forward);
                palm=palm.add(forward.scale(Mth.clamp(radius+.13-depth,0,radius>.43f?.45:.26)));
            }
            return palm;
        }
        Vec3 palm=MagnetoGatherFx.palm(player,partial);
        if(!first) return palm;
        float yaw=player.getViewYRot(partial)*Mth.DEG_TO_RAD;
        double sign=player.getMainArm()==HumanoidArm.RIGHT?1:-1;
        Vec3 outward=new Vec3(-Mth.cos(yaw),0,-Mth.sin(yaw)).scale(sign);
        return palm.subtract(outward.scale(.16)).add(player.getViewVector(partial).scale(.17)).add(0,.044,0);
    }
    public static float radiusFor(int mass,int cap) {
        if(mass<=0||cap<=0)return 0;
        int stock=Math.min(mass,Math.min(cap,600));
        return .08f+.35f*Math.min(stock,300)/300f+.21f*Math.max(0,stock-300)/300f;
    }

    public static int renderedMass(int id){Frame f=ORBS.get(id);return f==null?0:f.mass;}
    public static float renderedRadius(int id){Frame f=ORBS.get(id);return f==null?0:f.radius;}
    public static float lastDrawnHeldRadius(int id){Frame f=ORBS.get(id);return f==null?0:f.drawnRadius;}
    public static float flightRadius(int id){Flight f=FLIGHTS.get(id);return f==null?0:f.radius;}
    public static float flightDrawnRadius(int id){Flight f=FLIGHTS.get(id);return f==null?0:f.drawnRadius;}
    public static Vec3 flightDrawnPosition(int id){Flight f=FLIGHTS.get(id);return f==null?null:f.drawn;}
    public static int flightCount(){return FLIGHTS.size();}

    private static void attach(ClientLevel level) {
        if(attached!=level){
            if(attached!=null)for(int id:FLIGHTS.keySet())MagnetoGatherPhoton.stopBallTrail(attached,id);
            ORBS.clear();
            FLIGHTS.clear();
            attached=level;
        }
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if(event.phase!=TickEvent.Phase.END)return;
        ClientLevel level=Minecraft.getInstance().level;
        attach(level);
        if(level==null)return;
        long now=level.getGameTime();
        var flying=FLIGHTS.entrySet().iterator();
        while(flying.hasNext()){
            var entry=flying.next();
            Flight f=entry.getValue();
            if(now-f.seen>FLIGHT_EXPIRY||now-f.seen<0){
                MagnetoGatherPhoton.stopBallTrail(level,entry.getKey());
                flying.remove();
            }else sampleTrail(level,entry.getKey(),f,now,0);
        }
        ORBS.entrySet().removeIf(e -> {
            var player=level.getEntity(e.getKey());
            var frame=e.getValue();
            return now-frame.seen>EXPIRY && !frame.lowering || frame.lowering&&frame.radius<.012f || player!=null&&(!player.getUUID().equals(frame.owner)||player.isRemoved());
        });
        for(Frame f:ORBS.values()){
            f.previousWear=f.wear;
            f.wear=Mth.approach(f.wear,f.targetWear,.27f);
            f.previousSplit=f.split;
            f.split=Mth.approach(f.split,f.form==Form.SPIKES&&!f.lowering?1:0,.18f);
            f.previousFold=f.fold;
            f.fold=Mth.approach(f.fold,f.form==Form.SHIELD&&!f.lowering?1:0,.16f);
            f.previous=f.radius;
            f.radius=Mth.lerp(f.lowering?.58f:.38f,f.radius,radiusFor(f.mass,f.cap));
        }
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if(event.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES||(ORBS.isEmpty()&&FLIGHTS.isEmpty())||ShaderCompat.shadowPass())return;
        ClientLevel level=Minecraft.getInstance().level;
        if(level==null||level!=attached)return;
        Vec3 eye=event.getCamera().getPosition();
        float partial=Mth.clamp(event.getPartialTick(),0,1);
        long now=level.getGameTime();
        PoseStack pose=event.getPoseStack();
        VertexConsumer out=null,visorOut=null;
        for(var e:ORBS.entrySet()){
            if(!(level.getEntity(e.getKey()) instanceof Player player)||!player.isAlive()||player.isInvisible()
                ||!player.getUUID().equals(e.getValue().owner))continue;
            Frame f=e.getValue();
            float radius=Mth.lerp(partial,f.previous,f.radius);
            if(radius<=0)continue;
            Vec3 center=visiblePalm(player,partial);
            if(eye.distanceToSqr(center)>48*48)continue;
            float blend=fold(f,partial),time=spinTime(now,partial,player.getId());
            var mc=Minecraft.getInstance();
            boolean inside=player==event.getCamera().getEntity()&&mc.options.getCameraType().isFirstPerson();
            float split=Mth.lerp(partial,f.previousSplit,f.split);
            split=split*split*(3-2*split);
            f.drawnTipsCount=0;
            if(split>.001f&&f.lastPositive>0&&blend<.5f){
                if(out==null)out=shardBuffer(BUFFER,false);
                if(split<.995f)drawAt(level,pose,out,center,eye,radius*(1-split),time);
                int n=dev.xgeneration.magneto.MagneticGather.spikeCount(f.lastPositive);
                Vec3 look=player.getViewVector(partial);
                float yaw=player.getViewYRot(partial);
                Vec3 feet=player.getPosition(partial),eyes=player.getEyePosition(partial);
                if(f.spikeAimTick!=now){
                    f.spikeAimDistance=MagnetoSpikeGeometry.aimDistance(player,partial,MagnetoSpikeGeometry.range(f.lastPositive));
                    f.spikeAimTick=now;
                }
                for(int i=0;i<n;i++){
                    int share=MagnetoSpikeGeometry.pieceMass(f.lastPositive,i,n);
                    Vec3 ring=MagnetoSpikeGeometry.heldTip(player,partial,i,n,f.formationSeed);
                    Vec3 direction=MagnetoSpikeGeometry.volleyDirection(ring,eyes,look,yaw,i,n,f.spikeAimDistance);
                    // The settled pose has no camera correction. In first person, rear pieces really are behind the player.
                    Vec3 tip=spikeArc(center,ring,feet,split);

                    MagnetoSpikeClient.draw(level,pose,out,tip,eye,direction,share,i,split);
                    f.drawnTips[i]=tip;
                }
                f.drawnTipsTick=now;f.drawnTipsCount=n;
                f.drawnDisc=f.drawnWear=f.drawnChip=0;
            }else if(blend>.0001f&&f.lastPositive>0){
                var disc=MagnetoShieldGeometry.of(player,partial,f.lastPositive,f.cap);
                center=center.lerp(disc.center(),blend);
                f.drawnWear=Mth.lerp(partial,f.previousWear,f.wear);
                if((inside||f.drawnWear>.001f)&&visorOut==null)visorOut=shardBuffer(VISOR_BUFFER,true);
                if(!inside&&out==null)out=shardBuffer(BUFFER,false);
                f.drawnChip=DISC.draw(level,pose,inside?visorOut:out,visorOut,center,eye,disc,radius,time,blend,inside,
                    f.drawnWear,(f.owner.hashCode()&1023)*(.006135923f));
                f.drawnDisc=(float)Mth.lerp(blend,radius,disc.radius());
            }else{
                if(out==null)out=shardBuffer(BUFFER,false);
                drawAt(level,pose,out,center,eye,radius,time);
                f.drawnDisc=0;f.drawnWear=0;f.drawnChip=0;
            }
            if(!f.lowering){
                f.drawnRadius=radius;
                f.drawnCenter=center;
                f.drawnTick=now;
            }
        }
        for(Flight f:FLIGHTS.values()){
            f.lastRenderedAt=Math.max(f.lastRenderedAt,now+(double)partial);
            float age=flightAge(f,now,partial);
            Vec3 center=flightCenter(level,f,now,partial);
            if(eye.distanceToSqr(center)>48*48)continue;
            if(out==null)out=shardBuffer(BUFFER,false);
            drawAt(level,pose,out,center,eye,f.radius,spinTime(now,partial,f.actorId)+age*.11f);
            f.drawn=center;
            f.drawnRadius=f.radius;
        }
        if(out!=null)BUFFER.endBatch(shardType(false));
        if(visorOut!=null)VISOR_BUFFER.endBatch(shardType(true));
    }

    /** Unfold around the sides rather than sweeping a spike through the chest to reach a rear slot. */
    private static Vec3 spikeArc(Vec3 hand,Vec3 ring,Vec3 feet,float t) {
        if(t>=.99999f)return ring;
        if(t<=.00001f)return hand;
        double ax=hand.x-feet.x,az=hand.z-feet.z,bx=ring.x-feet.x,bz=ring.z-feet.z;
        double a=Math.atan2(az,ax),b=Math.atan2(bz,bx);
        double sweep=Math.atan2(Math.sin(b-a),Math.cos(b-a));
        double arch=Math.sin(Math.PI*t);
        double radius=Mth.lerp(t,Math.hypot(ax,az),Math.hypot(bx,bz))+.07*arch;
        return new Vec3(feet.x+Math.cos(a+sweep*t)*radius,Mth.lerp(t,hand.y,ring.y)+.13*arch,
            feet.z+Math.sin(a+sweep*t)*radius);
    }

    private static float spinTime(long tick,float partial,int actorId) {
        return (tick%8192+partial)*.115f+actorId*.13f;
    }

    private static void drawAt(ClientLevel level,PoseStack pose,VertexConsumer out,
                               Vec3 center,Vec3 eye,float radius,float time) {
        int brightness=level.getRawBrightness(BlockPos.containing(center),level.getSkyDarken());
        float light=.52f+.48f*Mth.clamp(brightness/15f,0,1);
        pose.pushPose();
        try {
            pose.translate(center.x-eye.x,center.y-eye.y,center.z-eye.z);
            pose.scale(radius,radius,radius);
            drawOrb(pose,out,time,light,eye.subtract(center).normalize());
        } finally {pose.popPose();}
    }

    private static void drawOrb(PoseStack pose,VertexConsumer out,float time,float light,Vec3 view) {
        // Broad oblique folds roll as a single compressed piece; no floating plates or coloured welds.
        Quaternionf spin=orbSpin(time);
        Quaternionf inverse=new Quaternionf(spin).conjugate();
        Vector3f eye=inverse.transform(new Vector3f((float)view.x,(float)view.y,(float)view.z));
        Vector3f lamp=inverse.transform(new Vector3f(KEY_LIGHT));
        Vector3f fill=inverse.transform(new Vector3f(FILL_LIGHT));
        Vector3f half=new Vector3f(eye).add(lamp);
        if(half.lengthSquared()>.0001f)half.normalize();
        pose.pushPose();
        try {
            pose.mulPose(spin);
            var matrix=pose.last().pose();
            for(Triangle t:METAL_MESH){
                var n=t.normal();
                int rgb=steel(t,n,eye,lamp,fill,half,light);
                int r=rgb>>16&255,g=rgb>>8&255,b=rgb&255;
                vertex(matrix,out,t.a(),r,g,b);
                vertex(matrix,out,t.b(),r,g,b);
                vertex(matrix,out,t.c(),r,g,b);
            }
        } finally {pose.popPose();}
    }

    private static Quaternionf orbSpin(float time) {
        return new Quaternionf().rotationY(time*.72f).rotateZ(.36f+Mth.sin(time*.46f)*.052f).rotateX(-.28f);
    }

    private static int steel(Triangle t,Vector3f n,Vector3f eye,Vector3f lamp,Vector3f fill,Vector3f half,float light) {
        float key=Math.max(0,n.dot(lamp)), back=Math.max(0,n.dot(fill));
        float facing=Mth.clamp(n.dot(eye),0,1);
        float grazing=(1-facing)*(1-facing);
        float cosine=Math.max(0,n.dot(half));
        float glint=cosine*cosine;glint*=glint;glint*=glint;
        int s=t.surface(), metal=STEEL[s];
        // Neutral pale silver on the rolled lip, bluer steel in the folds. No emissive channel.
        float relaxedLight=.22f+.78f*light;
        float shade=(.52f+.45f*key+.12f*back)*relaxedLight*t.tone();
        float whitish=light*(s==RIM?38*glint+14*grazing:
        s==SHOULDER?31*glint+7*grazing:s==TURN?2*glint:22*glint+3*grazing);
        int r=channel((metal>>16&255)*shade+whitish);
        int g=channel((metal>>8&255)*shade+whitish);
        int b=channel((metal&255)*shade+whitish);
        return r<<16|g<<8|b;
    }

    /** The spherical latitude bands become nested hammered plates. A shared indexed vertex stays
     * shared through every pose; the disk has both a convex face and a shallow concave back.
     * Reuse render-thread scratch storage rather than allocating vertices or particles each frame. */
    private static final class ForgedDisc {
        final Triangle[] surfaces;
        final int[] indices;
        final boolean[] flip;
        final Vector3f[] source,unit,current;
        final int[] alpha;
        final float[] radial,edgeNoise,peeled,angle;

        ForgedDisc(List<Triangle> mesh) {
            surfaces=mesh.toArray(Triangle[]::new);
            indices=new int[3*surfaces.length];
            flip=new boolean[surfaces.length];
            var lookup=new IdentityHashMap<Vector3f,Integer>();
            var points=new ArrayList<Vector3f>();
            int k=0;
            for(int i=0;i<surfaces.length;i++){
                Triangle t=surfaces[i];
                for(Vector3f v:new Vector3f[]{t.a(),t.b(),t.c()}){
                    Integer j=lookup.get(v);
                    if(j==null){j=points.size();points.add(v);lookup.put(v,j);}
                    indices[k++]=j;
                }
                flip[i]=new Vector3f(t.b()).sub(t.a()).cross(new Vector3f(t.c()).sub(t.a())).dot(t.normal())<0;
            }
            source=points.toArray(Vector3f[]::new);unit=new Vector3f[source.length];current=new Vector3f[source.length];
            alpha=new int[source.length];radial=new float[source.length];edgeNoise=new float[source.length];
            peeled=new float[source.length];angle=new float[source.length];
            for(int i=0;i<source.length;i++){
                unit[i]=new Vector3f(source[i]).normalize();current[i]=new Vector3f();
                radial[i]=(float)Math.sqrt(unit[i].x*unit[i].x+unit[i].z*unit[i].z);
                angle[i]=(float)Math.atan2(unit[i].z,unit[i].x);edgeNoise[i]=scarEdge(angle[i]);
            }
        }

        float draw(ClientLevel level,PoseStack pose,VertexConsumer out,VertexConsumer field,Vec3 center,Vec3 camera,
                  MagnetoShieldGeometry.Disc disc,float orb,float time,float blend,boolean inside,float wear,float seed) {
            int brightness=level.getRawBrightness(BlockPos.containing(center),level.getSkyDarken());
            float light=.52f+.48f*Mth.clamp(brightness/15f,0,1);
            // Local +Y is the apex: unfolded former latitude bends remain visible as raised rings.
            // Derive a right-handed orientation even if gameplay labels its lateral axis oppositely.
            Vector3f up=vec(disc.up()),normal=vec(disc.normal()),right=new Vector3f(normal).cross(up).normalize();
            Quaternionf orientation=new Quaternionf().setFromNormalized(new Matrix3f().setColumn(0,right)
                .setColumn(1,normal).setColumn(2,up));
            Quaternionf spin=orbSpin(time).slerp(orientation,blend);
            Quaternionf inv=new Quaternionf(spin).conjugate();
            Vector3f cam=inv.transform(vec(camera.subtract(center))),eye=new Vector3f(cam).normalize();
            Vector3f key=inv.transform(new Vector3f(KEY_LIGHT)),fill=inv.transform(new Vector3f(FILL_LIGHT));
            Vector3f half=new Vector3f(eye).add(key);if(half.lengthSquared()>1e-6f)half.normalize();
            float radius=(float)disc.radius(),sag=(float)disc.sag(),depth=.075f*radius,maxChip=0;
            for(int i=0;i<source.length;i++){
                Vector3f v=source[i],d=unit[i];
                float radial=Math.min(1,d.x*d.x+d.z*d.z),facing=.5f+.5f*d.y;
                // Thin thickness at both poles and a rolled, joined perimeter, not two flat billboards.
                float rimWeight=Mth.clamp((this.radial[i]-.61f)/.39f,0,1);
                float chip=wear>.001f&&rimWeight>0?rimLoss(angle[i],seed,wear)*rimWeight:0;
                float outer=1-chip;
                maxChip=Math.max(maxChip,chip*this.radial[i]);
                float y=-sag*radial*outer*outer-depth*(1f-facing) + .16f*radius*(v.length()-1f)*d.y;
                // A ragged island of missing cladding reveals a darker, continuous inner plate.
                // The back is never perforated: only the actual outer disc radius limits the guard.
                float peel=peeled[i]=scar(this.radial[i],edgeNoise[i],wear)*blend;
                y+=radius*peel*(d.y>=0?-.031f:.014f);
                current[i].set(Mth.lerp(blend,v.x*orb,radius*d.x*outer),Mth.lerp(blend,v.y*orb,y),
                    Mth.lerp(blend,v.z*orb,radius*d.z*outer));
                // The caster sees an open aiming area through the inward metal face; broad dark rim reads as solid.
                float rim=Mth.clamp((radial-.35f)/.59f,0,1);rim*=rim*(3f-2f*rim);
                alpha[i]=inside?channel(255f+blend*((17f+201f*rim)-255f)):255;
            }
            pose.pushPose();
            try {
                pose.translate(center.x-camera.x,center.y-camera.y,center.z-camera.z);pose.mulPose(spin);
                Matrix4f mat=pose.last().pose();
                Vector3f n=new Vector3f(),v2=new Vector3f(),toCam=new Vector3f();
                for(int i=0;i<surfaces.length;i++){
                    int first=i*3,ia=indices[first],ib=indices[first+1],ic=indices[first+2];
                    Vector3f a=current[ia],b=current[ib],c=current[ic];
                    n.set(b).sub(a).cross(v2.set(c).sub(a));
                    if(n.lengthSquared()<1e-14f)continue;
                    n.normalize();if(flip[i])n.negate();
                    if(inside&&n.dot(toCam.set(cam).sub(a))<=0)continue; // no back-to-front opacity buildup
                    int rgb=steel(surfaces[i],n,eye,key,fill,half,light);
                    float peel=(peeled[ia]+peeled[ib]+peeled[ic])/3;
                    if(peel>.001f){
                        float dark=1-peel*(surfaces[i].surface()==RIM?.27f:.52f);
                        rgb=channel((rgb>>16&255)*dark)<<16|channel((rgb>>8&255)*dark)<<8|channel((rgb&255)*dark);
                    }
                    out.vertex(mat,a.x,a.y,a.z).color(rgb>>16&255,rgb>>8&255,rgb&255,alpha[ia]).endVertex();
                    out.vertex(mat,b.x,b.y,b.z).color(rgb>>16&255,rgb>>8&255,rgb&255,alpha[ib]).endVertex();
                    out.vertex(mat,c.x,c.y,c.z).color(rgb>>16&255,rgb>>8&255,rgb&255,alpha[ic]).endVertex();
                }
                if(wear>.001f&&blend>.88f){
                    float fade=Mth.clamp((blend-.88f)/.12f,0,1);
                    drawFissures(out,mat,radius,sag,depth,wear,fade,inside,light);
                    tornEdges(out,field,mat,radius,sag,depth,wear,seed,fade,inside,light);
                }
            }finally{pose.popPose();}
            return maxChip*radius*blend;
        }

        // Persistent angular bites: centers, widths and severity thresholds differ, and never re-roll.
        private static final float[] BITE={-.26f,2.04f,4.59f,.83f,3.29f,5.55f};
        private static final float[] START={0,.025f,.105f,.22f,.38f,.57f};
        private static final float[] WIDTH={.50f,.33f,.57f,.37f,.45f,.31f};
        private static final float[] DEPTH={.195f,.135f,.175f,.114f,.169f,.13f};
        private static float rimLoss(float angle,float seed,float wear){
            float worst=0;
            for(int j=0;j<BITE.length&&wear>START[j];j++){
                float d=angle-(seed+BITE[j]);
                if(d< -Mth.PI)d+=Mth.TWO_PI;if(d< -Mth.PI)d+=Mth.TWO_PI;
                if(d>Mth.PI)d-=Mth.TWO_PI;
                float angular=1-Math.abs(d)/(WIDTH[j]*(d<0?.80f:1.16f)); // fractured asymmetric V
                if(angular<=0)continue;
                float progress=(float)Math.sqrt(Mth.clamp((wear-START[j])/(1-START[j]),0,1));
                worst=Math.max(worst,DEPTH[j]*progress*angular);
            }
            return worst;
        }
        private static void tornEdges(VertexConsumer metal,VertexConsumer field,Matrix4f mat,float r,float sag,
                                      float depth,float wear,float seed,float fade,boolean inside,float light){
            for(int j=0;j<BITE.length&&wear>START[j];j++){
                float a=seed+BITE[j],bite=rimLoss(a,seed,wear);
                // Jagged dark fractures start at each torn lip and fork into the remaining plate.
                float rr=1-bite-.022f,x=Mth.cos(a)*rr,z=Mth.sin(a)*rr;
                float reach=.04f+.72f*bite;
                for(int k=1;k<=3;k++){
                    float t=k/3f,ang=a+(k==2?-.23f:.13f)*reach;
                    float nx=Mth.cos(ang)*(rr-t*reach),nz=Mth.sin(ang)*(rr-t*reach);
                    for(int face=inside?-1:1;face>=-1;face-=2)
                        fissure(metal,mat,x,z,nx,nz,r*(.005f+bite*.042f)*(1-.49f*t),r,sag,depth,face,wear,fade,inside,light);
                    x=nx;z=nz;
                }
            }
            if(field==null)return;
            // Only an open bite shows the faint remaining magnetic membrane, all the way to the
            // authoritative guard radius. Never restore an opaque circular metal outline.
            for(int k=0;k<48;k++){
                float a=Mth.TWO_PI*k/48,b=Mth.TWO_PI*(k+1)/48;
                float ha=rimLoss(a,seed,wear),hb=rimLoss(b,seed,wear);
                if(Math.max(ha,hb)<.010f)continue;
                float ia=1-ha,ib=1-hb;
                fieldVertex(field,mat,r,sag,depth,a,ia,fade,49);
                fieldVertex(field,mat,r,sag,depth,b,ib,fade,49);
                fieldVertex(field,mat,r,sag,depth,b,1,fade,24);
                fieldVertex(field,mat,r,sag,depth,a,ia,fade,49);
                fieldVertex(field,mat,r,sag,depth,b,1,fade,24);
                fieldVertex(field,mat,r,sag,depth,a,1,fade,24);
            }
        }
        private static void fieldVertex(VertexConsumer out,Matrix4f m,float r,float sag,float depth,float angle,
                                        float rr,float fade,int alpha){
            out.vertex(m,Mth.cos(angle)*r*rr,-sag*rr*rr-depth*.46f,Mth.sin(angle)*r*rr)
                .color(158,131,183,channel(alpha*fade)).endVertex();
        }

        private static float scarEdge(float angle){
            return .042f*Mth.sin(3*angle+.7f)+.031f*Mth.sin(7*angle-.5f);
        }

        private static float scar(float r,float border,float wear){
            if(wear<.055f)return 0;
            float reach=(wear-.055f)*.84f;
            return Mth.clamp((reach+border*Mth.clamp(wear*5,0,1)-r)*13,0,1);
        }

        // Short forked grooves grow out from the peeling boss. Their positions don't re-roll on a hit.
        private static void drawFissures(VertexConsumer out,Matrix4f mat,float r,float sag,float depth,
                                         float wear,float fade,boolean inside,float light){
            for(int side=inside?-1:1;side>=-1;side-=2){
                for(int branch=0;branch<5;branch++){
                    float strain=Mth.clamp((float)Math.sqrt(wear)*1.35f-.095f*branch,0,1);
                    if(strain<=.035f)continue;
                    float angle=.64f+branch*2.39996f,reach=(.35f+.48f*noise(branch,61))*strain;
                    float x=.035f*Mth.cos(angle),z=.035f*Mth.sin(angle);
                    for(int j=1;j<=6;j++){
                        float q=j/6f,at=angle+(noise(branch*31+j,42)-.5f)*.44f;
                        float rr=.035f+q*reach,nx=rr*Mth.cos(at),nz=rr*Mth.sin(at);
                        float w=(.008f+.009f*strain)*(1-.68f*q)*r;
                        fissure(out,mat,x,z,nx,nz,w,r,sag,depth,side,wear,fade,inside,light);
                        if(j==3&&strain>.36f){
                            float split=at+.51f,dx=nx+Mth.cos(split)*reach*.23f,dz=nz+Mth.sin(split)*reach*.23f;
                            fissure(out,mat,nx,nz,dx,dz,w*.55f,r,sag,depth,side,wear,fade,inside,light);
                        }
                        x=nx;z=nz;
                    }
                }
            }
        }

        private static float skinY(float x,float z,float radius,float sag,float depth,int side,float wear){
            float rr=x*x+z*z;
            float unitY=side*(float)Math.sqrt(Math.max(0,1-rr));
            float peel=scar((float)Math.sqrt(rr),scarEdge((float)Math.atan2(z,x)),wear);
            // Stay on the exposed side of the thin mesh; no depth hacks or through-wall drawing.
            return -sag*rr-depth*(.5f-.5f*unitY)+radius*(peel*(side>0?-.031f:.014f)+(.012f*side));
        }

        private static void fissure(VertexConsumer o,Matrix4f m,float x,float z,float nx,float nz,float w,
                                    float r,float sag,float depth,int side,float wear,float fade,boolean inside,float light){
            float dx=nx-x,dz=nz-z,length=(float)Math.sqrt(dx*dx+dz*dz);
            if(length<.0001f)return;
            float wx=-dz*w/length,wz=dx*w/length;
            float y=skinY(x,z,r,sag,depth,side,wear),ny=skinY(nx,nz,r,sag,depth,side,wear);
            int a=channel((inside?106:245)*fade),c=channel(16*light);
            x*=r;z*=r;nx*=r;nz*=r;
            o.vertex(m,x-wx,y,z-wz).color(c,c+3,c+9,a).endVertex();
            o.vertex(m,nx-wx,ny,nz-wz).color(c,c+3,c+9,a).endVertex();
            o.vertex(m,nx+wx,ny,nz+wz).color(c,c+3,c+9,a).endVertex();
            o.vertex(m,x-wx,y,z-wz).color(c,c+3,c+9,a).endVertex();
            o.vertex(m,nx+wx,ny,nz+wz).color(c,c+3,c+9,a).endVertex();
            o.vertex(m,x+wx,y,z+wz).color(c,c+3,c+9,a).endVertex();
        }

        private static Vector3f vec(Vec3 v){return new Vector3f((float)v.x,(float)v.y,(float)v.z);}
    }

    private static List<Triangle> buildMesh() {
        final int sectors=18;
        // A continuous rounded volume with four crushed, overlapping folds, not a polyhedron covered in flakes.
        var mesh=new ArrayList<Triangle>(1024);
        float[] row={0,.12f,.20f,.39f,.73f,.93f,1};
        float[] radius={.884f,.917f,1f,1.003f,.981f,.951f,.884f};
        int[] part={TURN,RIM,SHOULDER,FACE,LOWER,TURN};
        for(int band=0;band<4;band++) {
            Vector3f[][] strip=new Vector3f[row.length][sectors];
            for(int cut=0;cut<row.length;cut++) {
                for(int sector=0;sector<sectors;sector++) {
                    float meridian=Mth.TWO_PI*sector/sectors;
                    float lo=seam(band,sector,meridian);
                    float hi=seam(band+1,sector,meridian);
                    // A raised lip on the upper face overlaps the buried finish of its neighbour.
                    if(band>0)lo-=.052f;
                    if(band<3)hi+=.040f;
                    float t=row[cut];
                    float polar=Mth.lerp(t,lo,hi);
                    float azimuth=meridian+.16f*(1f-polar/Mth.PI)+.024f*Mth.sin(2f*meridian+.64f*band);
                    float facets=1f+(noise(band*31+sector,4)-.5f)*.019f;
                    float crease=(cut==1||cut==2)?1f+.018f*Mth.sin(3*meridian+band*1.41f):1;
                    strip[cut][sector]=shell(polar,azimuth,radius[cut]*facets*crease);
                }
            }
            for(int cut=0;cut<row.length-1;cut++) {
                for(int sector=0;sector<sectors;sector++) {
                    int next=(sector+1)%sectors;
                    float grain=.948f+.074f*noise(band*19+sector,cut+33);
                    // Sparse angular steel scuffs, never speckled white dots or glowing seams.
                    if(part[cut]==FACE && (sector+band*3)%7==0)grain+=.077f;
                    quad(mesh,strip[cut][sector],strip[cut+1][sector],
                        strip[cut+1][next],strip[cut][next],part[cut],grain);
                }
            }
            if(band==0) endCap(mesh,strip[0],new Vector3f(-.014f,.884f,-.022f));
            if(band==3) endCap(mesh,strip[row.length-1],new Vector3f(.016f,-.881f,.010f));
        }
        // Normalize the largest actual extent. The public radius really is the maximum mesh radius.
        float largest=0;
        for(var t:mesh)largest=Math.max(largest,Math.max(t.a().lengthSquared(),
            Math.max(t.b().lengthSquared(),t.c().lengthSquared())));
        float actual=(float)Math.sqrt(largest);
        if(actual>0) {
            var seen=Collections.newSetFromMap(new IdentityHashMap<Vector3f,Boolean>());
            for(var t:mesh) for(var p:new Vector3f[]{t.a(),t.b(),t.c()}) if(seen.add(p))p.div(actual);
        }
        return List.copyOf(mesh);
    }

    private static float seam(int edge,int sector,float azimuth) {
        if(edge==0)return .105f;
        if(edge==4)return Mth.PI-.105f;
        float ridge=edge==1?.79f:edge==2?1.51f:2.31f;
        float step=(noise(edge*29+sector,7)-.5f)*.112f;
        return ridge+.134f*Mth.sin(azimuth*2+edge*1.32f)
            +.074f*Mth.sin(azimuth*3-edge*.94f)+step;
    }

    private static Vector3f shell(float polar,float azimuth,float height) {
        float s=Mth.sin(polar), c=Mth.cos(polar);
        float waves=(.044f*Mth.sin(3*azimuth+c*.90f)
            +.019f*Mth.cos(5*azimuth-c*2.2f))*s*s;
        float r=(.935f+waves)*height;
        float offset=.041f*(c*c-.4f);
        return new Vector3f(Mth.cos(azimuth)*s*r+offset,c*r*1.024f,Mth.sin(azimuth)*s*r*.972f);
    }

    private static float noise(int seed,int feature){
        int s=(seed*73471+feature*6397+982451653);s=(s^(s>>>16))*0x45d9f3b;
        return ((s^(s>>>16))&1023)*(.0009775171f);
    }

    private static void endCap(List<Triangle> mesh,Vector3f[] ring,Vector3f center) {
        for(int i=0;i<ring.length;i++){
            var a=ring[i];var b=ring[(i+1)%ring.length];
            var n=textureNormal(a,b,center);
            if(n!=null)mesh.add(new Triangle(a,b,center,n,CORE,1.03f));
        }
    }

    private static void quad(List<Triangle> mesh,Vector3f a,Vector3f b,Vector3f c,Vector3f d,int part,float tone) {
        // A folded facet shares one normal on both triangles, so no diagonal d20 shading.
        Vector3f n=textureNormal(a,b,c);
        var second=textureNormal(a,c,d);
        if(n==null)n=second;
        else if(second!=null)n.add(second).normalize();
        if(n==null)return;
        mesh.add(new Triangle(a,b,c,n,part,tone));
        mesh.add(new Triangle(a,c,d,n,part,tone));
    }

    private static Vector3f textureNormal(Vector3f a,Vector3f b,Vector3f c) {
        Vector3f n=new Vector3f(b).sub(a).cross(new Vector3f(c).sub(a));
        if(n.lengthSquared()<1e-9f)return null;
        n.normalize();
        if(n.dot(new Vector3f(a).add(b).add(c))<0)n.negate();
        return n;
    }

    private static int channel(float x){return Mth.clamp((int)x,0,255);}
    private static void vertex(Matrix4f matrix,VertexConsumer out,Vector3f p,int r,int g,int b) {
        out.vertex(matrix,p.x,p.y,p.z).color(r,g,b,255).endVertex();
    }

    static RenderType shardType(boolean trail) {
        if(ShaderCompat.shaderPackActive())return trail?OrbType.PACK_VISOR:OrbType.PACK_METAL;
        return trail?OrbType.VISOR:OrbType.METAL;
    }
    static VertexConsumer shardBuffer(MultiBufferSource buffers,boolean trail) {
        RenderType type=shardType(trail);
        VertexConsumer out=buffers.getBuffer(type);
        return type==OrbType.PACK_VISOR||type==OrbType.PACK_METAL?ShaderCompat.particleColors(out):out;
    }
    private static final class OrbType extends RenderType {
        private static final RenderType METAL=create("xgeneration_magneto_mass_orb",DefaultVertexFormat.POSITION_COLOR,
            VertexFormat.Mode.TRIANGLES,12288,false,false,CompositeState.builder()
            .setShaderState(POSITION_COLOR_SHADER).setCullState(NO_CULL).setWriteMaskState(COLOR_DEPTH_WRITE).createCompositeState(false));
        // Local inner surface only: sufficient rim opacity to judge coverage without obscuring the crosshair.
        private static final RenderType VISOR=create("xgeneration_magneto_shield_inside",DefaultVertexFormat.POSITION_COLOR,
            VertexFormat.Mode.TRIANGLES,12288,false,false,CompositeState.builder().setShaderState(POSITION_COLOR_SHADER)
            .setCullState(NO_CULL).setTransparencyState(TRANSLUCENT_TRANSPARENCY).setWriteMaskState(COLOR_WRITE).createCompositeState(false));
        // Fragment inputs from the particle pipeline, but keep our triangle topology.
        // Opaque metal is already lit on the CPU. The translucent inside of the shield
        // and needle wakes must not occlude the crosshair or exclude later fragments.
        private static final RenderType PACK_METAL=pack(false), PACK_VISOR=pack(true);
        private static RenderType pack(boolean transparent){
            return create(transparent?"xgeneration_magneto_visor_pack":"xgeneration_magneto_metal_pack",DefaultVertexFormat.PARTICLE,
                VertexFormat.Mode.TRIANGLES,12288,false,false,CompositeState.builder()
                .setShaderState(new ShaderStateShard(GameRenderer::getParticleShader))
                .setTextureState(new TextureStateShard(XGeneration.id("textures/vfx/energy_beam.png"),false,false))
                .setLightmapState(LIGHTMAP).setCullState(NO_CULL)
                .setTransparencyState(transparent?TRANSLUCENT_TRANSPARENCY:NO_TRANSPARENCY)
                .setWriteMaskState(transparent?COLOR_WRITE:COLOR_DEPTH_WRITE).createCompositeState(false));
        }
        private OrbType(){
            super("xgeneration_magneto_render_base",DefaultVertexFormat.POSITION_COLOR,VertexFormat.Mode.TRIANGLES,
                2048,false,false,() -> {},() -> {});
        }
    }
}
