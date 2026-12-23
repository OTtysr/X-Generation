package dev.xgeneration.magneto.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import dev.xgeneration.client.ShaderCompat;
import dev.xgeneration.magneto.MagnetoSpikeGeometry;
import dev.xgeneration.magneto.MagnetoSpikeSync;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Folded metal splinters, not arrow entities. Held and outbound use exactly the same metal mesh. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class MagnetoSpikeClient {
    private record Key(int volley,int index){}
    private static final class Shard {
        final UUID owner;
        final int mass,index;
        final Vec3 origin,axis,adjust;
        final MagnetoFlightMotion motion;
        double time=Double.NEGATIVE_INFINITY;
        long seen;
        Vec3 drawn;
        Shard(UUID owner,int mass,int index,Vec3 origin,Vec3 axis,Vec3 adjust){
            this.owner=owner;this.mass=mass;this.index=index;this.origin=origin;this.axis=axis;
            this.adjust=adjust;this.motion=new MagnetoFlightMotion(origin);
        }
    }
    private static final Map<Key,Shard> SHARDS=new HashMap<>();
    private static final Map<Key,Long> ENDED=new LinkedHashMap<>();
    private static final MultiBufferSource.BufferSource BODY=MultiBufferSource.immediate(new BufferBuilder(8192));
    private static final MultiBufferSource.BufferSource WAKE=MultiBufferSource.immediate(new BufferBuilder(4096));
    private static ClientLevel attached;
    private MagnetoSpikeClient(){}
    private static void attach(ClientLevel level){if(attached!=level){attached=level;SHARDS.clear();ENDED.clear();}}
    public static int flightCount(){return SHARDS.size();}
    public static Vec3 lastDrawnTip(int volley,int index){var s=SHARDS.get(new Key(volley,index));return s==null?null:s.drawn;}

    public static void accept(MagnetoSpikeSync.Frame frame){
        var mc=Minecraft.getInstance();ClientLevel level=mc.level;attach(level);
        if(level==null||mc.player==null||!level.dimension().location().equals(frame.dimension()))return;
        long now=level.getGameTime();
        for(var c:frame.cues()){
            var key=new Key(c.volleyId(),c.index());
            if(ENDED.containsKey(key))continue;
            var flight=SHARDS.get(key);
            if(flight!=null&&!flight.owner.equals(c.caster()))continue;
            boolean near=mc.player.distanceToSqr(c.current())<72*72;
            var kind=c.kind();
            if(kind==MagnetoSpikeSync.Kind.BLOCK||kind==MagnetoSpikeSync.Kind.PIERCE){
                if(near)MagnetoGatherPhoton.spikeContact(level,c.current(),c.direction(),c.mass(),kind==MagnetoSpikeSync.Kind.BLOCK);
                if(kind==MagnetoSpikeSync.Kind.PIERCE)continue;
            }
            if(kind==MagnetoSpikeSync.Kind.BLOCK||kind==MagnetoSpikeSync.Kind.CANCEL||kind==MagnetoSpikeSync.Kind.STOP){
                SHARDS.remove(key);
                if(ENDED.size()>=512){var i=ENDED.keySet().iterator();i.next();i.remove();}
                ENDED.put(key,now+30);continue;
            }
            if(!near)continue;
            if(flight==null){
                if(SHARDS.size()>=192)continue;
                Vec3 adjust=Vec3.ZERO;
                if(kind==MagnetoSpikeSync.Kind.LAUNCH){
                    Vec3 shown=MagnetoGatherOrbClient.launchTip(level,c.casterId(),c.caster(),c.index());
                    // Only sub-tick player movement is blended. A clipped slot or immediate release mid-morph
                    // always starts at the actual server ring origin, never at the old hand fan.
                    if(shown!=null&&shown.distanceToSqr(c.previous())<.25*.25)adjust=shown.subtract(c.previous());
                    MagnetoGatherOrbClient.hideLaunchedSpikes(c.casterId(),c.caster());
                }
                flight=new Shard(c.caster(),c.mass(),c.index(),c.previous(),c.direction().normalize(),adjust);
                SHARDS.put(key,flight);
            }
            flight.seen=now;
            if(kind==MagnetoSpikeSync.Kind.STEP)
                flight.motion.step(c.previous(),c.current(),Math.max(flight.time,now+Mth.clamp(mc.getFrameTime(),0f,1f)));
        }
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e){
        if(e.phase!=TickEvent.Phase.END)return;
        var level=Minecraft.getInstance().level;attach(level);if(level==null)return;
        long now=level.getGameTime();
        SHARDS.values().removeIf(s->now<s.seen||now-s.seen>8);
        ENDED.values().removeIf(n->n<=now);
    }

    @SubscribeEvent public static void render(RenderLevelStageEvent e){
        if(e.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES||SHARDS.isEmpty()||ShaderCompat.shadowPass())return;
        var mc=Minecraft.getInstance();var level=mc.level;if(level==null||level!=attached)return;
        var eye=e.getCamera().getPosition();float pt=Mth.clamp(e.getPartialTick(),0,1);
        double stamp=level.getGameTime()+pt;
        var pose=e.getPoseStack();VertexConsumer body=null,trail=null;
        for(var s:SHARDS.values()){
            s.time=Math.max(s.time,stamp);
            Vec3 exact=s.motion.center(s.time);
            if(exact.distanceToSqr(eye)>72*72)continue;
            double fade=Math.max(0,1-s.motion.age(s.time)/2.3);
            Vec3 p=exact;
            if(fade>0&&s.adjust.lengthSqr()>.0001){
                p=p.add(s.adjust.scale(fade*fade));
                var clip=level.clip(new ClipContext(exact,p,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,mc.player));
                if(clip.getType()!=HitResult.Type.MISS)p=clip.getLocation().lerp(exact,.08);
            }
            s.drawn=p;
            if(body==null)body=MagnetoGatherOrbClient.shardBuffer(BODY,false);
            draw(level,pose,body,p,eye,s.axis,s.mass,s.index,1);
            double len=MagnetoSpikeGeometry.length(s.mass);
            double traveled=exact.subtract(s.origin).dot(s.axis);
            double tail=Math.min(1.85+len*.6,Math.max(0,traveled-len));
            if(tail>.02){
                if(trail==null)trail=MagnetoGatherOrbClient.shardBuffer(WAKE,true);
                Vec3 head=p.subtract(s.axis.scale(len*.92));
                Vec3 side=s.axis.cross(eye.subtract(head));
                if(side.lengthSqr()<1e-8)side=s.axis.cross(Math.abs(s.axis.y)>.93?new Vec3(1,0,0):new Vec3(0,1,0));
                side=side.normalize();
                Vec3 end=head.subtract(s.axis.scale(tail));
                Vec3 shoulder=head.lerp(end,.23);
                double width=.35*MagnetoSpikeGeometry.halfWidth(s.mass);
                var m=pose.last().pose();
                v(trail,m,head.subtract(eye),0xb4c4dc,110);
                v(trail,m,shoulder.add(side.scale(width)).subtract(eye),0x9aabcf,90);
                v(trail,m,end.subtract(eye),0x5f597a,0);
                v(trail,m,head.subtract(eye),0xb4c4dc,110);
                v(trail,m,end.subtract(eye),0x5f597a,0);
                v(trail,m,shoulder.subtract(side.scale(width)).subtract(eye),0x9aabcf,90);
            }
        }
        if(body!=null)BODY.endBatch(MagnetoGatherOrbClient.shardType(false));
        if(trail!=null)WAKE.endBatch(MagnetoGatherOrbClient.shardType(true));
    }

    private static void v(VertexConsumer out,Matrix4f m,Vec3 p,int color,int a){
        out.vertex(m,(float)p.x,(float)p.y,(float)p.z).color(color>>16&255,color>>8&255,color&255,a).endVertex();
    }

    // Flattened asymmetric hexagon: raised ridge, polished bevel, oxidised groove and blunt broken tail.
    private static final float[] SX={1,.27f,-.65f,-1,-.28f,.68f}, SY={.02f,.68f,.49f,-.04f,-.58f,-.43f};
    private static final int[] SIDES={0xc6d1d9,0x8495a4,0x53616f,0x72818c,0x96a5ae,0xd4dce0};
    private static final float[] RAD={0,.76f,1,.61f,0}, Z={0,-.55f,-.77f,-.89f,-1};
    static void draw(ClientLevel level,PoseStack pose,VertexConsumer out,Vec3 tip,Vec3 eye,Vec3 direction,int mass,int index,float blend){
        if(blend<=.001f||mass<=0)return;
        var q=new Quaternionf().rotationTo(0,0,1,(float)direction.x,(float)direction.y,(float)direction.z).rotateZ(index*.83f+.35f);
        float length=(float)MagnetoSpikeGeometry.length(mass), width=(float)MagnetoSpikeGeometry.halfWidth(mass);
        int brightness=level.getRawBrightness(BlockPos.containing(tip),level.getSkyDarken());
        float light=.45f+.55f*Mth.clamp(brightness/15f,0,1);
        pose.pushPose();
        try{
            pose.translate(tip.x-eye.x,tip.y-eye.y,tip.z-eye.z);
            pose.mulPose(q);pose.scale(width*blend,width*blend,length*blend);
            Matrix4f mat=pose.last().pose();
            for(int b=0;b<4;b++)for(int k=0;k<6;k++){
                int j=(k+1)%6,c=SIDES[k];
                float tone=light*(b==1?1.05f:b==2?.55f:b==3?.69f:.90f);
                int r=Math.min(255,Math.round((c>>16&255)*tone)),g=Math.min(255,Math.round((c>>8&255)*tone)),bl=Math.min(255,Math.round((c&255)*tone));
                if(b!=0){vertex(out,mat,b,k,r,g,bl);vertex(out,mat,b,j,r,g,bl);vertex(out,mat,b+1,j,r,g,bl);}
                if(b!=3){vertex(out,mat,b,k,r,g,bl);vertex(out,mat,b+1,j,r,g,bl);vertex(out,mat,b+1,k,r,g,bl);}
            }
        }finally{pose.popPose();}
    }
    private static void vertex(VertexConsumer out,Matrix4f m,int band,int k,int r,int g,int b){
        out.vertex(m,SX[k]*RAD[band]+(band==3?.16f:0),SY[k]*RAD[band],Z[band]).color(r,g,b,255).endVertex();
    }
}
