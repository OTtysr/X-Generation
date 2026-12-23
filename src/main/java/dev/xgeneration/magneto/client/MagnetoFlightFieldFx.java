package dev.xgeneration.magneto.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import dev.xgeneration.client.ShaderCompat;
import dev.xgeneration.magneto.MagnetoFlightSync;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;

/** Two quiet dipole field lines curve around the boots. Drawn per frame, never camera/physics effects. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class MagnetoFlightFieldFx {
    private static final Map<Player,Field> FIELDS=new WeakHashMap<>();
    private static final MultiBufferSource.BufferSource BUFFER=MultiBufferSource.immediate(new BufferBuilder(8192));
    private static ClientLevel world;
    private static final class Field {
        int mode, age, grounded;
        float lastAlpha,alpha,lastSpeed,speed;
        Vec3 lastDirection=Vec3.ZERO,direction=Vec3.ZERO;
        long seen;
    }
    private MagnetoFlightFieldFx(){}

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e) {
        if(e.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();var w=mc.level;
        if(w!=world){FIELDS.clear();world=w;}
        if(w==null||mc.player==null||mc.isPaused())return;
        long now=w.getGameTime();
        for(Player p:w.players()){
            if(p.distanceToSqr(mc.player)>52*52 || !p.isAlive() || p.isSpectator() || p.isInvisibleTo(mc.player))continue;
            int mode=MagnetoFlightSync.clientMode(p);
            Field f=FIELDS.get(p);
            // A tracker catching an already flying remote player does not replay their launch.
            if(f==null){f=new Field();f.mode=mode;FIELDS.put(p,f);}
            f.seen=now;
            if(f.mode==0&&mode!=0&&f.age>=4&&f.grounded==0)
                w.playLocalSound(p.getX(),p.getY()+.45,p.getZ(),SoundEvents.AMETHYST_BLOCK_HIT,SoundSource.PLAYERS,.28f,.81f,false);
            if(f.mode!=0&&mode==0&&f.age>=5)f.grounded=4;
            if(f.grounded>0){
                if(mode==0&&p.onGround()){
                    w.playLocalSound(p.getX(),p.getY()+.1,p.getZ(),SoundEvents.ARMOR_EQUIP_IRON,SoundSource.PLAYERS,.19f,.86f,false);
                    f.grounded=0;
                }else --f.grounded;
            }
            f.age=f.mode==mode?Math.min(32,f.age+1):0;f.mode=mode;
            f.lastAlpha=f.alpha;f.lastSpeed=f.speed;f.lastDirection=f.direction;
            float target=mode==0?0:mode==4?.46f:1f;
            f.alpha=Mth.lerp(mode==0?.30f:.29f,f.alpha,target);
            Vec3 d=p.position().subtract(new Vec3(p.xOld,p.yOld,p.zOld));
            double len=d.length();
            float velocity=mode==5?Mth.clamp((float)len/1.45f,0,1):0;
            f.speed=Mth.lerp(.28f,f.speed,velocity);
            Vec3 heading=len>.04&&len<4?d.scale(1/len):p.getLookAngle();
            f.direction=f.direction.lerp(heading,.38);
        }
        FIELDS.values().removeIf(f->f.seen!=now);
    }

    @SubscribeEvent public static void render(RenderLevelStageEvent e){
        if(e.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES||FIELDS.isEmpty()||ShaderCompat.shadowPass())return;
        var mc=Minecraft.getInstance();var w=mc.level;if(w==null||w!=world||mc.player==null)return;
        var quality=mc.options.particles().get();
        Vec3 eye=e.getCamera().getPosition();
        float pt=Mth.clamp(e.getPartialTick(),0f,1f);
        double time=w.getGameTime()+pt;
        var matrix=e.getPoseStack().last().pose();
        VertexConsumer b=null;
        for(var entry:FIELDS.entrySet()){
            Player p=entry.getKey();Field f=entry.getValue();
            if(p==null||p.isRemoved()||!p.isAlive()||p.isInvisibleTo(mc.player))continue;
            float alpha=Mth.lerp(pt,f.lastAlpha,f.alpha);if(alpha<.025f)continue;
            Vec3 loc=p.getPosition(pt);double distance=loc.distanceToSqr(eye);
            if(distance>48*48 || (quality==ParticleStatus.MINIMAL && (distance>16*16||p!=mc.player)))continue;
            double fade=alpha*Mth.clamp((48-Math.sqrt(distance))/12,0,1);
            float speed=Mth.lerp(pt,f.lastSpeed,f.speed);
            double yaw=Math.toRadians(Mth.rotLerp(pt,p.yBodyRotO,p.yBodyRot));
            Vec3 right=new Vec3(-Math.cos(yaw),0,-Math.sin(yaw));
            Vec3 front=new Vec3(-Math.sin(yaw),0,Math.cos(yaw));
            Vec3 wake=f.lastDirection.lerp(f.direction,pt).normalize().scale(-1.28*speed);
            double phase=.095*time+p.getId()*.73;
            int segments=quality==ParticleStatus.MINIMAL?5:distance>26*26?6:10;
            if(b==null)b=MagnetoGatherOrbClient.shardBuffer(BUFFER,true);
            for(int side=-1;side<=1;side+=2){
                Vec3 prev=null;
                for(int i=0;i<=segments;i++){
                    double t=i/(double)segments, arch=Math.sin(Math.PI*t);
                    // Opposite magnetic lobes return toward the knees; these aren't spinning wind rings.
                    Vec3 point=loc.add(right.scale(side*(.16+.33*arch+.022*arch*Math.cos(phase))))
                        .add(0,.02+.97*t+.024*arch*Math.sin(phase+3*t),0)
                        .add(front.scale(-.04+.14*arch*Math.sin(phase*.70+side*.85)))
                        .add(wake.scale((1-t)*(1-t)));
                    if(prev!=null){
                        double mid=(i-.5)/segments;
                        double endFade=Math.sin(Math.PI*mid);
                        double glint=.5+.5*Math.cos(phase*1.55-side*3.1-6.9*mid);
                        int color=side<0?0xad8fce:0xa9acbe;
                        int a=(int)((52+50*glint+24*speed)*fade*endFade);
                        ribbon(b,matrix,prev,point,eye,color,a,(.010+.005*speed)*(.55+.45*endFade));
                    }
                    prev=point;
                }
            }
        }
        if(b!=null)BUFFER.endBatch(MagnetoGatherOrbClient.shardType(true));
    }
    private static void ribbon(VertexConsumer b,Matrix4f m,Vec3 a,Vec3 c,Vec3 eye,int col,int alpha,double half){
        Vec3 n=c.subtract(a).cross(eye.subtract(a));if(n.lengthSqr()<1e-10||alpha<1)return;
        n=n.normalize().scale(half);Vec3 aa=a.subtract(eye),cc=c.subtract(eye);
        vertex(b,m,aa.add(n),col,alpha);vertex(b,m,aa.subtract(n),col,alpha);vertex(b,m,cc.subtract(n),col,alpha);
        vertex(b,m,aa.add(n),col,alpha);vertex(b,m,cc.subtract(n),col,alpha);vertex(b,m,cc.add(n),col,alpha);
    }
    private static void vertex(VertexConsumer b,Matrix4f m,Vec3 p,int c,int a) {
        b.vertex(m,(float)p.x,(float)p.y,(float)p.z).color(c>>16&255,c>>8&255,c&255,a).endVertex();
    }
}
