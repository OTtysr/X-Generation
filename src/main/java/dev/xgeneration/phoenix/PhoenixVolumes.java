package dev.xgeneration.phoenix;

import dev.xgeneration.client.ShaderCompat;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.*;
import java.util.function.DoubleFunction;

/** Depth-tested, time-varying flame surfaces. Nothing here modifies the hitbox or sends gameplay data back. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class PhoenixVolumes {
    enum Type {FIRE, CHAIN, WINGS, TRANSFORM, VORTEX, FORCE, PSYCHIC, PULL, REBIRTH}
    record Volume(Type type,int owner,Vec3 a,Vec3 b,float range,long start,int life){}
    static final EnumSet<Type> DRAWN=EnumSet.noneOf(Type.class);
    private static final ArrayDeque<Volume> ACTIVE=new ArrayDeque<>();
    private static final Map<Integer,Volume> FOLLOW=new LinkedHashMap<>();
    private static final Vec3 UP=new Vec3(0,1,0), UNIT_X=new Vec3(1,0,0);
    private static final RenderType FLAME=RenderType.entityTranslucentEmissive(
        XGeneration.id("textures/fx/phx_volume.png"),false);
    private static final RenderType FIELD=RenderType.entityTranslucentEmissive(
        XGeneration.id("textures/fx/phx_field.png"),false);
    private static final int HONEY=0xFFBC51,SOLAR=0xFFE5A5,GOLD=0xFF9D36,
        ORANGE=0xFF641B,EMBER=0xDE2415,CRIMSON=0xB71842,MINT=0x6CFDE8,TEAL=0x2699A1;
    private static ClientLevel world;
    static int jetFrames,wingFlightFrames;

    static void show(ClientLevel l,Type type,int id,Vec3 a,Vec3 b,float scale,int life){
        if(l!=world){world=l;ACTIVE.clear();FOLLOW.clear();DRAWN.clear();}
        var volume=new Volume(type,id,a,b,scale,l.getGameTime(),life);
        if(type==Type.TRANSFORM || type==Type.WINGS){
            if(FOLLOW.size()>=24&&!FOLLOW.containsKey(id))FOLLOW.remove(FOLLOW.keySet().iterator().next());
            var old=FOLLOW.get(id);
            if(old==null||old.start()+old.life()<volume.start()+volume.life())FOLLOW.put(id,volume);
            return;
        }
        if(type==Type.FIRE)ACTIVE.removeIf(v->v.type()==Type.FIRE&&v.owner()==id);
        if(ACTIVE.size()>=85)ACTIVE.removeFirst();
        ACTIVE.addLast(volume);
    }
    static void clear(int entity){FOLLOW.remove(entity);}
    @SubscribeEvent public static void render(RenderLevelStageEvent event){
        if(event.getStage()!=RenderLevelStageEvent.Stage.AFTER_PARTICLES || ShaderCompat.shadowPass()) return;
        var mc=Minecraft.getInstance();var level=mc.level;
        PhoenixEffects.tick(level);
        if(level==null){ACTIVE.clear();FOLLOW.clear();world=null;return;}
        if(world!=level){world=level;ACTIVE.clear();FOLLOW.clear();DRAWN.clear();jetFrames=wingFlightFrames=0;}
        long now=level.getGameTime();
        ACTIVE.removeIf(v->now-v.start()>=v.life());
        FOLLOW.values().removeIf(v->now-v.start()>=v.life()||level.getEntity(v.owner())==null);
        var flyers=level.players().stream().filter(p->{
            int style=PhoenixFlight.visual(p);
            return style==PhoenixFlight.WING;
        }).toList();

        var buf=mc.renderBuffers().bufferSource();
        Vec3 eye=event.getCamera().getPosition();
        var f=new Frame(event.getPoseStack().last().pose(),buf.getBuffer(FLAME),eye);
        double t=now+event.getPartialTick();
        int limit=0;
        for(var it=ACTIVE.descendingIterator();it.hasNext()&&limit<40;){
            var v=it.next();
            if(v.a().distanceToSqr(eye)>180*180)continue;
            double age=t-v.start(), u=clamp(age/v.life());
            switch(v.type()){
                case FIRE,CHAIN -> fire(f,v,age,u);
                case VORTEX -> vortex(f,v,age,u);
                case FORCE,PSYCHIC,PULL,REBIRTH -> pulse(f,v,age,u);
                default -> {}
            }
            DRAWN.add(v.type());limit++;
        }
        for(var v:FOLLOW.values()){
            var actor=level.getEntity(v.owner());if(actor==null||actor.distanceToSqr(eye)>85*85)continue;
            if(actor==mc.getCameraEntity()&&mc.options.getCameraType().isFirstPerson())continue;
            // The takeoff/transform flare may linger on the ground, but a live jet flight never carries wings.
            if(actor instanceof Player p&&PhoenixFlight.visual(p)==PhoenixFlight.JET)continue;
            double age=t-v.start();
            if(age<0||age>=v.life())continue;
            wings(f,v,actor,event.getPartialTick(),age,t);
            DRAWN.add(v.type());
        }
        for(var p:flyers){
            if(p.isInvisible()||p.distanceToSqr(eye)>88*88||p==mc.getCameraEntity()&&mc.options.getCameraType().isFirstPerson())continue;
            if(!FOLLOW.containsKey(p.getId())){
                var emergency=new Volume(Type.WINGS,p.getId(),p.position(),p.position(),1,now-24,72);
                wings(f,emergency,p,event.getPartialTick(),24,t);
            }
            wingFlightFrames++;
        }
        buf.endBatch(FLAME);
        if(!PhoenixEffects.fields.isEmpty()||!PhoenixEffects.shields.isEmpty()){
            var shell=new Frame(event.getPoseStack().last().pose(),buf.getBuffer(FIELD),eye);
            for(var field:PhoenixEffects.fields.values()){
                if(eye.distanceTo(field.at())>field.radius()+140)continue;
                double fade=Math.min(1,Math.min((t-field.start()+1)/4,(field.until()-t)/9));
                sphere(shell,field.at(),field.radius(),fade,t,false);
                PhoenixEffects.sphereFrames++;
            }
            for(var sh:PhoenixEffects.shields.entrySet()){
                var actor=level.getEntity(sh.getKey());
                if(actor==null||actor.isInvisible()||actor.distanceToSqr(eye)>100*100)continue;
                var center=actor.getPosition(event.getPartialTick()).add(0,1,0);
                sphere(shell,center,1.85,Math.min(1,(sh.getValue()-t)/8)*.65,t,true);
            }
            buf.endBatch(FIELD);
        }
        PhoenixEffects.outlines(event,level,buf);
    }

    private static void fire(Frame f,Volume v,double age,double u){
        Vec3 d=v.b().subtract(v.a());
        double length=d.length();
        if(length<.55)return;
        boolean chain=v.type()==Type.CHAIN;
        Vec3 forward=d.scale(1/length);
        Vec3 right=normal(forward);
        Vec3 top=forward.cross(right).normalize();
        // A bright core plus offset tongues whose rise and curl change over the cast.
        Vec3 a=v.a().add(forward.scale(chain?0:Math.min(.82,length*.14))).add(0,chain?0:-.30,0);
        double effective=a.distanceTo(v.b());
        double spread=chain?.23:Math.min(1.35,.30+v.range()*.31);
        double opacity=Math.min(1,(1-u)*2.9);
        int count=chain?4:8;
        for(int i=0;i<count;i++){
            final int index=i;
            final double theta=i*Math.PI*2/count;
            final double fraction=i==0?1:Math.min(1,.58+(i%5)*.10);
            final double off=i==0?.035:spread*(.44+(i%4)*.16);
            final double phase=age*.43+v.start()*.12+i*1.7;
            DoubleFunction<Vec3> flow=s->{
                double p=s*fraction;
                double wind=(.15+.85*s)*Math.sin(s*7-phase);
                double whirl=theta+1.25*s+wind*.85;
                double radial=off*Math.pow(s,.78)*(.52+.48*Math.sin(s*2.1));
                return a.add(forward.scale(effective*p))
                    .add(right.scale(Math.cos(whirl)*radial))
                    .add(top.scale(Math.sin(whirl)*radial))
                    .add(UP.scale((chain?.23:.92)*Math.pow(s,2.4)*(index==0?.12:.40+.40*Math.sin(phase+index))));
            };
            double r=chain?(i==0?.13:.085):(i==0?.29:.15+.02*(i%4));
            tube(f,flow,10,4,q->r*(.10+.90*Math.sin(Math.PI*Math.pow(q,.76)))*(.70+.30*q),
                i==0?SOLAR:i%3==0?GOLD:ORANGE,i==0?GOLD:i%3==0?ORANGE:EMBER,(int)((i==0?226:167)*opacity));
        }
    }

    private static void wings(Frame f,Volume v,Entity e,float partial,double age,double time){
        Vec3 feet=e.getPosition(partial);
        Vec3 axis=Vec3.directionFromRotation(0,e.getViewYRot(partial)).multiply(1,0,1).normalize();
        if(axis.lengthSqr()<.5)axis=new Vec3(0,0,1);
        Vec3 aft=axis.scale(-1);
        Vec3 side=axis.cross(UP).normalize();
        boolean flight=e instanceof Player p&&PhoenixFlight.visual(p)==PhoenixFlight.WING;
        float lean=flight?PhoenixFlightPose.lean((Player)e,PhoenixFlight.WING):0;
        Vec3 root=feet.add(0,flight?1.26:1.34,0).add(aft.scale(.36-Math.sin(lean*Math.PI/180)*.36));
        if(flight)root=root.add(0,Math.sin(time*.43)*.065,0);
        double envelope=Math.min(1,Math.min((age+.2)/5,(v.life()-age)/8));
        double flap=flight?Math.sin(time*.43):Math.sin(age*.28);
        double unfold=.58+.42*Math.min(1,age/9);
        for(int sign:new int[]{-1,1})for(int j=0;j<8;j++){
            final int feather=j;
            double edge=(3.85-.195*j)*unfold;
            double rise=(2.04-.355*j+(flight?.86:.26)*flap)*unfold;
            double deep=(.94+.183*j-(flight?.44:.19)*flap)*unfold;
            Vec3 left=side.scale(sign);
            Vec3 start=root.add(left.scale(.18+j*.034)).add(0,-j*.038,0);
            Vec3 c1=root.add(left.scale(.94)).add(aft.scale(.19+j*.04)).add(0,.46-j*.101,0);
            Vec3 c2=root.add(left.scale(edge*.76)).add(aft.scale(deep*.57)).add(0,rise*.60-.23,0);
            Vec3 tip=root.add(left.scale(edge)).add(aft.scale(deep)).add(0,rise,0);
            double wave=time*.31+j*.46+sign*.7;
            DoubleFunction<Vec3> curve=t->cubic(start,c1,c2,tip,t)
                .add(UP.scale(Math.sin(t*5.1-wave)*.23*t*t))
                .add(aft.scale(Math.cos(t*6.4-wave)*.18*t*t));
            double w=.172-.011*j;
            tube(f,curve,10,5,s->w*(.43+.68*Math.sin(Math.PI*s))*Math.pow(1-s,.27),
                j<2?SOLAR:j<5?HONEY:ORANGE,j<3?GOLD:j<6?ORANGE:CRIMSON,(int)((242-j*5)*envelope));
        }
        for(int i=-2;i<=2;i++){
            double j=i;
            Vec3 s=root.add(side.scale(.11*j)).add(0,-.35,0), m=s.add(aft.scale(.58)).add(0,-.56,0);
            Vec3 b=s.add(aft.scale(2.04-Math.abs(j)*.17)).add(side.scale(.21*j)).add(0,-.31+.15*Math.sin(age*.22+j),0);
            tube(f,q->s.lerp(m,q).lerp(m.lerp(b,q),q).add(0,.14*Math.sin(q*6-time*.24+j)*q,0),
                8,4,q->.14*(1-q)+.015,i==0?HONEY:ORANGE,EMBER,(int)(163*envelope));
        }
    }

    /** The nozzle is a point on each posed boot, not a second estimate in world coordinates.
     *  The same render pose (including player translation, yaw, lean, bob and leg rotation)
     *  drives the armor mesh and every point on its exhaust.
     */
    static void jet(PoseStack poses,MultiBufferSource buffers,Player e,double time,ModelPart left,ModelPart right){
        var f=new Frame(new Matrix4f(),buffers.getBuffer(FLAME),Vec3.ZERO);
        double motion=Math.min(1,PhoenixFlightPose.speed(e)*3.0);
        bootJet(f,poses,left,.1f,time,motion);
        bootJet(f,poses,right,-.1f,time+2.7,motion);
        jetFrames++;
    }
    private static Vec3 posed(Matrix4f m,float x,float y,float z){
        Vector3f p=m.transformPosition(x,y,z,new Vector3f());
        return new Vec3(p.x,p.y,p.z);
    }
    static final float SOLE_Y=12f/16f;
    private static void bootJet(Frame f,PoseStack poses,ModelPart leg,float centerX,double t,double motion){
        poses.pushPose();
        try{
            leg.translateAndRotate(poses);
            leg.getChild("boot").translateAndRotate(poses);
            var m=poses.last().pose();
            float x=centerX/16f,z=-.16f/16f;
            Vec3 origin=posed(m,x,SOLE_Y-.016f,z);
            Vec3 sole=posed(m,x,SOLE_Y,z);
            Vec3 down=sole.subtract(origin).normalize();
            Vec3 cross=posed(m,x+1,SOLE_Y,z).subtract(sole).normalize();
            Vec3 fore=posed(m,x,SOLE_Y,z+1).subtract(sole).normalize();
            double length=0.98+1.12*motion+0.09*Math.sin(t*.38);
            DoubleFunction<Vec3> plume=q->origin.add(down.scale(length*q))
                .add(cross.scale(q*q*(.038*Math.sin(t*.47+q*7.6)+.061*Math.sin(t*.23-q*6))))
                .add(fore.scale(q*q*(.13+.16*motion+.084*Math.sin(t*.51-q*6.6))));
            tube(f,plume,16,6,q->(.082+.049*Math.sin(Math.PI*Math.pow(q,.67)))
                *Math.pow(1-q,.62)*(.96+.07*Math.sin(t*.54-q*13))+.007,
                HONEY,EMBER,219);
            // A shorter hot core belongs to the same stream; no free-floating sprites.
            tube(f,q->plume.apply(q*.69),12,5,q->.059*Math.pow(1-q,.64)+.007,
                SOLAR,ORANGE,195);
        }finally{poses.popPose();}
    }

    private static void vortex(Frame f,Volume v,double age,double u){
        double r0=Math.min(12,v.range()*.92);
        double r=r0*Math.pow(1-u,1.44)+.60;
        double opacity=Math.min(1,Math.min((age+.5)/3,(1-u)*4.5));
        for(int j=0;j<4;j++){
            double drift=age*.26+j*Math.PI/2;
            tube(f,q->{
                double at=drift+q*1.34;
                double rad=r*Math.pow(1-q*.92,1.5);
                double height=.45+(1.85+1.3*u)*q*q+.45*Math.sin(drift);
                return v.a().add(Math.cos(at)*rad,height,Math.sin(at)*rad);
            },14,4,q->(.20+.13*Math.sin(q*Math.PI))*Math.pow(1-.68*q,.7),
                j%2==0?GOLD:ORANGE,CRIMSON,(int)(205*opacity));
        }
    }
    private static void pulse(Frame f,Volume v,double age,double u){
        boolean rebirth=v.type()==Type.REBIRTH, pulling=v.type()==Type.PULL, psychic=v.type()==Type.PSYCHIC;
        Vec3 d=v.b().subtract(v.a());double span=d.length();
        int core=rebirth?SOLAR:psychic?0xF4A5FE:MINT;
        int edge=rebirth?EMBER:psychic?0xA430B4:TEAL;
        double fade=Math.min(1,(1-u)*3.4);
        if(span>.13&&!rebirth){
            Vec3 direction=d.scale(1/span), side=normal(direction), high=direction.cross(side).normalize();
            double size=Math.min(.43,.07+.036*v.range());
            for(int i=0;i<(pulling?2:4);i++){
                double phase=i*1.57+age*.43;
                tube(f,q->v.a().lerp(v.b(),q)
                    .add(side.scale(Math.sin(q*12+phase)*Math.sin(q*Math.PI)*size))
                    .add(high.scale(Math.cos(q*11+phase)*Math.sin(q*Math.PI)*size)),
                    9,5,q->size*(.2+.62*Math.sin(q*Math.PI)),core,edge,(int)(203*fade));
            }
        }
        if(!pulling&&(span<.13||rebirth)){
            for(int i=0;i<(rebirth?12:8);i++){
                double turn=i*2.399963;
                double y=(i%4+.65)/(rebirth?4:2.9);
                Vec3 direction=new Vec3(Math.cos(turn),y-.24,Math.sin(turn)).normalize();
                double length=Math.min(3.8,.7+v.range()*.48)*(rebirth?1.4:1);
                tube(f,q->v.a().add(direction.scale(length*(u*.66+q*.51)))
                    .add(0,q*q*(rebirth?.81:.28),0),8,5,
                    q->(.065+length*.015)*Math.sin(Math.PI*q)+.008,core,edge,(int)(219*fade));
            }
        }
    }

    // Supported by a real closed surface. The center stays translucent and the edge
    // brightens smoothly at a grazing angle. No ground ring or camera-facing plane.
    private static void sphere(Frame f,Vec3 center,double radius,double fade,double time,boolean shield){
        if(fade<.005||radius<.05)return;
        int stacks=shield?18:28,slices=shield?32:56;
        Vec3[][] points=new Vec3[stacks+1][slices];
        Vec3 toEye=f.eye().subtract(center);
        boolean inside=toEye.lengthSqr()<=radius*radius;
        int[][] colors=new int[stacks+1][slices],opacity=new int[stacks+1][slices];
        for(int i=0;i<=stacks;i++){
            double phi=Math.PI*i/stacks, y=Math.cos(phi),r=Math.sin(phi);
            for(int j=0;j<slices;j++){
                double theta=2*Math.PI*j/slices;
                Vec3 n=new Vec3(r*Math.cos(theta),y,r*Math.sin(theta));
                Vec3 p=center.add(n.scale(radius));points[i][j]=p;
                double facing=Math.abs(n.dot(f.eye().subtract(p).normalize()));
                double rim=Math.pow(1-facing,3.2);
                double drift=.5+.5*Math.sin(n.x*9+n.y*6+n.z*4-time*.10)*Math.cos(n.z*8-n.y*5+time*.11);
                double veil=inside?.72:1;
                colors[i][j]=mix(0x23BDBA,0xB8FFEF,.72*rim+.17*drift);
                opacity[i][j]=(int)(fade*veil*(17+95*rim+Math.pow(drift,3)*14));
            }
        }
        // Far side first, then the near surface. When the viewpoint is inside, use the interior only.
        for(int layer=0;layer<(inside?1:2);layer++)
            for(int i=0;i<stacks;i++)for(int j=0;j<slices;j++){
                int k=(j+1)%slices;
                Vec3 a=points[i][j],b=points[i][k],c=points[i+1][k],d=points[i+1][j];
                Vec3 mid=a.add(b).add(c).add(d).scale(.25);
                boolean front=mid.subtract(center).dot(f.eye().subtract(mid))>0;
                if(!inside&&front!=(layer==1))continue;
                double dim=inside||front?1:.48;
                vertex(f,a,0,0,colors[i][j],(int)(opacity[i][j]*dim));
                vertex(f,b,0,0,colors[i][k],(int)(opacity[i][k]*dim));
                vertex(f,c,0,0,colors[i+1][k],(int)(opacity[i+1][k]*dim));
                vertex(f,d,0,0,colors[i+1][j],(int)(opacity[i+1][j]*dim));
            }
    }
    private static Vec3 cubic(Vec3 a,Vec3 b,Vec3 c,Vec3 d,double t){
        double s=1-t;
        return a.scale(s*s*s).add(b.scale(3*s*s*t)).add(c.scale(3*s*t*t)).add(d.scale(t*t*t));
    }
    private static double clamp(double t){return Math.max(0,Math.min(1,t));}
    private static Vec3 normal(Vec3 tangent){return (Math.abs(tangent.dot(UP))>.96?UNIT_X:tangent.cross(UP)).normalize();}
    private record Frame(Matrix4f mat,VertexConsumer out,Vec3 eye){}
    private static void tube(Frame f,DoubleFunction<Vec3> origin,int steps,int sides,java.util.function.DoubleUnaryOperator radius,
                             int core,int edge,int opacity){
        if(opacity<3)return;
        // Stable transported frame and denser curves: no alternating face stripes
        // and no abrupt roll whenever the tangent approaches the vertical axis.
        boolean thin=radius.applyAsDouble(.5)<.07;
        int length=Math.min(29,steps+(thin?4:13)),round=thin?6:Math.max(9,sides+4);
        Vec3[][] surface=new Vec3[length+1][round],soft=new Vec3[length+1][round],normals=new Vec3[length+1][round];
        Vec3[] centers=new Vec3[length+1];
        Vec3 basis=null;
        for(int i=0;i<=length;i++){
            double t=i/(double)length;
            Vec3 p=origin.apply(t),dir=origin.apply(Math.min(1,t+.012)).subtract(origin.apply(Math.max(0,t-.012))).normalize();
            if(dir.lengthSqr()<.001)dir=UP;
            if(basis!=null)basis=basis.subtract(dir.scale(basis.dot(dir))).normalize();
            if(basis==null||basis.lengthSqr()<.1)basis=normal(dir);
            Vec3 y=dir.cross(basis).normalize();centers[i]=p;
            double w=Math.max(.006,radius.applyAsDouble(t));
            for(int j=0;j<round;j++){
                double angle=j*Math.PI*2/round;
                Vec3 xscale=basis.scale(Math.cos(angle)),yscale=y.scale(Math.sin(angle));
                Vec3 offset=xscale.add(yscale.scale(.67)).scale(w);
                normals[i][j]=xscale.add(yscale.scale(1.0/.67)).normalize();
                surface[i][j]=p.add(offset);
                soft[i][j]=p.add(offset.scale(1.24));
            }
        }
        // Thin mint outlines already read as precise targeting marks. Fire gets
        // a low-opacity outer surface; its edge transitions into the scene.
        if(!thin)bands(f,soft,normals,centers,length,round,edge,edge,opacity*.20,true);
        bands(f,surface,normals,centers,length,round,core,edge,opacity,false);
    }
    private static void bands(Frame f,Vec3[][] points,Vec3[][] normals,Vec3[] centers,int steps,int sides,
                              int core,int edge,double opacity,boolean halo){
        int[][] colors=new int[steps+1][sides],alphas=new int[steps+1][sides];
        for(int i=0;i<=steps;i++){
            double t=i/(double)steps;
            Vec3 view=f.eye().subtract(centers[i]).normalize();
            double source=Math.min(1,t*15+.30),taper=Math.min(1,(1-t)/.14);
            for(int j=0;j<sides;j++){
                double facing=normals[i][j].dot(view);
                double angle=halo?.66+.24*Math.abs(facing):.22+.57*Math.max(0,facing)+.14*Math.abs(facing);
                colors[i][j]=mix(core,edge,.12+t*.65+.14*(1-Math.max(0,facing)));
                alphas[i][j]=(int)(opacity*source*taper*angle);
            }
        }
        for(int i=0;i<steps;i++){
            float v0=i/(float)steps,v1=(i+1)/(float)steps;
            for(int j=0;j<sides;j++){
                int k=(j+1)%sides;
                float u0=j/(float)sides,u1=(j+1)/(float)sides;
                vertex(f,points[i][j],u0,v0,colors[i][j],alphas[i][j]);
                vertex(f,points[i][k],u1,v0,colors[i][k],alphas[i][k]);
                vertex(f,points[i+1][k],u1,v1,colors[i+1][k],alphas[i+1][k]);
                vertex(f,points[i+1][j],u0,v1,colors[i+1][j],alphas[i+1][j]);
            }
        }
    }
    private static int mix(int a,int b,double t){
        t=clamp(t);int c=0;
        for(int s=0;s<=16;s+=8)c|=(int)(((a>>s&255)*(1-t))+((b>>s&255)*t))<<s;
        return c;
    }
    private static void vertex(Frame f,Vec3 p,float u,float v,int color,int alpha){
        f.out().vertex(f.mat(),(float)(p.x-f.eye().x),(float)(p.y-f.eye().y),(float)(p.z-f.eye().z)).color(color>>16&255,color>>8&255,color&255,alpha)
            .uv(u,v).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(0xF000F0).normal(0,1,0).endVertex();
    }
}
