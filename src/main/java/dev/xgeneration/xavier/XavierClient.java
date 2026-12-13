package dev.xgeneration.xavier;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.*;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.*;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.*;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;
import java.util.*;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class XavierClient {
    private static final List<Visual> FX=new ArrayList<>();
    private static PostChain arenaEffect;
    private static int lock;
    private static long spirit,ticks;
    private static final double TAU=Math.PI*2;
    private static final Vec3[] STARS=new Vec3[260];
    static{
        Random r=new Random(1312);
        for(int i=0;i<STARS.length;i++){
            double f=r.nextDouble()*TAU,u=r.nextDouble()*2-1,rr=Math.sqrt(1-u*u)*(28+r.nextDouble()*44);
            STARS[i]=new Vec3(Math.cos(f)*rr,u*(28+r.nextDouble()*44),Math.sin(f)*rr);
        }
    }
    private record Visual(XavierFx.Cue c,long born){}
    @Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
    public static final class DimensionEffects {
        @SubscribeEvent public static void dimension(RegisterDimensionSpecialEffectsEvent e){
            e.register(XGeneration.id("astral_arena"),new DimensionSpecialEffects(Float.NaN,false,DimensionSpecialEffects.SkyType.NONE,false,false){
                @Override public Vec3 getBrightnessDependentFogColor(Vec3 c,float v){return new Vec3(.014,.014,.014);}
                @Override public boolean isFoggyAt(int x,int z){return false;}
            });
        }
    }
    static void receive(XavierFx.Cue p){
        if(p.kind()==3){lock=p.target();return;}
        if(p.kind()==4){spirit=p.time()==0?0:ticks+p.time();return;}
        FX.add(new Visual(p,ticks));
        if(FX.size()>80)FX.remove(0);
    }
    @SubscribeEvent public static void clientTick(TickEvent.ClientTickEvent ev){
        if(ev.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();
        boolean astral=mc.level!=null&&mc.level.dimension().equals(XavierArena.WORLD);
        if(astral&&mc.gameRenderer.currentEffect()==null){
            mc.gameRenderer.loadEffect(XGeneration.id("shaders/post/astral_mono.json"));
            arenaEffect=mc.gameRenderer.currentEffect();
        }else if(!astral&&arenaEffect!=null){
            if(mc.gameRenderer.currentEffect()==arenaEffect)mc.gameRenderer.shutdownEffect();
            arenaEffect=null;
        }
        if(mc.level==null||mc.player==null){FX.clear();lock=0;spirit=0;return;}
        ticks++;
        FX.removeIf(v->ticks-v.born>=v.c.time()||!mc.level.dimension().location().equals(v.c.dimension()));
        face(mc,1);
    }
    @SubscribeEvent public static void view(ViewportEvent.ComputeCameraAngles ev){
        var mc=Minecraft.getInstance();
        var d=face(mc,(float)ev.getPartialTick());
        if(d!=null){
            ev.setYaw((float)Math.toDegrees(Math.atan2(-d.x,d.z)));
            ev.setPitch((float)-Math.toDegrees(Math.atan2(d.y,d.horizontalDistance())));
        }
    }
    private static Vec3 face(Minecraft mc,float pt){
        if(lock==0||mc.player==null||mc.level==null||mc.player.isSpectator()||mc.getCameraEntity()!=mc.player)return null;
        if(!(mc.level.getEntity(lock) instanceof LivingEntity e)||!e.isAlive())return null;
        Vec3 d=e.getPosition(pt).add(0,e.getBbHeight()*.57,0).subtract(mc.player.getEyePosition(pt));
        mc.player.setYRot((float)Math.toDegrees(Math.atan2(-d.x,d.z)));
        mc.player.setXRot((float)-Math.toDegrees(Math.atan2(d.y,d.horizontalDistance())));
        return d;
    }
    @SubscribeEvent public static void scroll(InputEvent.MouseScrollingEvent e){if(ticks<spirit)e.setCanceled(true);}
    @SubscribeEvent public static void click(InputEvent.InteractionKeyMappingTriggered e){
        var mc=Minecraft.getInstance();
        if(ticks<spirit||mc.level!=null&&mc.level.dimension().equals(XavierArena.WORLD)){e.setSwingHand(false);e.setCanceled(true);}
    }
    @SubscribeEvent public static void scene(RenderLevelStageEvent e){
        if(e.getStage()!=RenderLevelStageEvent.Stage.AFTER_PARTICLES)return;
        var mc=Minecraft.getInstance();if(mc.level==null)return;
        boolean arena=mc.level.dimension().equals(XavierArena.WORLD);
        if(FX.isEmpty()&&!arena&&lock==0)return;
        var poses=e.getPoseStack();poses.pushPose();var camera=e.getCamera().getPosition();poses.translate(-camera.x,-camera.y,-camera.z);
        var matrix=poses.last().pose();
        RenderSystem.enableBlend();RenderSystem.defaultBlendFunc();RenderSystem.enableDepthTest();RenderSystem.depthMask(false);RenderSystem.disableCull();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        var b=Tesselator.getInstance().getBuilder();b.begin(VertexFormat.Mode.TRIANGLES,DefaultVertexFormat.POSITION_COLOR);
        float partial=e.getPartialTick();
        if(arena&&mc.player!=null){
            Vec3 origin=new Vec3(Math.floor((mc.player.getX()+48)/96)*96+.5,82,.5);
            for(int i=0;i<STARS.length;i++){
                Vec3 s=origin.add(STARS[i]);double size=(i%19==0?.29:.104)*(1+i%3*.25);int c=188+i%68;
                oct(b,matrix,s,size,c,c,c,110+i%125);
            }
        }
        if(lock!=0&&mc.level.getEntity(lock) instanceof LivingEntity marked){
            var at=marked.getPosition(partial).add(0,marked.getBbHeight()+.4+Math.sin((ticks+partial)*.16)*.066,0);
            oct(b,matrix,at,.095,244,212,255,238);
        }
        for(var v:FX){
            var c=v.c;double age=ticks-v.born+partial,fade=1-Math.max(0,age-(c.time()-8))/8;
            var owner=mc.level.getEntity(c.source());var target=mc.level.getEntity(c.target());
            if(c.kind()==0){
                Vec3 d=c.b().subtract(c.a());double r=d.length();
                if(r>.01&&age*2.4<=r+3){
                    d=d.normalize();double distance=Math.min(r,age*2.4);
                    for(int i=0;i<3;i++)torus(b,matrix,c.a().add(d.scale(Math.max(0,distance-i*.63))),d,1.92+i*.22,.09+i*.04,226+i*9,175+i*14,255,(int)((190-i*54)*fade));
                }
            }else if(c.kind()==1&&target instanceof LivingEntity l){
                Vec3 at=target.getPosition(partial).add(0,l.getBbHeight()*.87,0);
                shell(b,matrix,at,.60,154,107,240,(int)(29*fade),16,10);
                for(int i=0;i<5;i++){
                    double a=age*.21+i*TAU/5;
                    oct(b,matrix,at.add(Math.cos(a)*.62,Math.sin(a*.81)*.36,Math.sin(a)*.62),.10,230,193,255,(int)(205*fade));
                }
                if(owner!=null){
                    Vec3 from=owner.getEyePosition(partial).add(0,-.19,0);
                    beam(b,matrix,from,at,.031,212,172,255,(int)(110*fade));
                }
            }else if(c.kind()==2){
                Vec3 origin=owner==null?c.a():owner.getPosition(partial);
                double expand=Math.min(1,.57+age*.1);
                shell(b,matrix,origin,18*expand,245,178,66,(int)(30*fade),48,28);
                shell(b,matrix,origin,17.86*expand,255,213,110,(int)(11*fade),38,24);
                for(int i=0;i<98;i++){
                    var pt=STARS[i].normalize().scale((5+(i*17)%122/10.0)*expand);
                    double a=age*.016;
                    Vec3 at=origin.add(pt.x*Math.cos(a)+pt.z*Math.sin(a),pt.y,pt.z*Math.cos(a)-pt.x*Math.sin(a));
                    oct(b,matrix,at,.07+i%7*.021,255,212,114,(int)((120+i%84)*fade));
                }
                if(target!=null&&target.position().distanceToSqr(origin)>324)
                    beam(b,matrix,origin.add(0,1.2,0),target.getPosition(partial).add(0,1,0),.043,255,218,123,(int)(164*fade));
            }
        }
        var rendered=b.endOrDiscardIfEmpty();if(rendered!=null)BufferUploader.drawWithShader(rendered);
        RenderSystem.enableCull();RenderSystem.depthMask(true);RenderSystem.disableBlend();poses.popPose();
    }
    private static void vert(BufferBuilder b,Matrix4f m,Vec3 v,int r,int g,int blue,int a){b.vertex(m,(float)v.x,(float)v.y,(float)v.z).color(r,g,blue,Mth.clamp(a,0,255)).endVertex();}
    private static void tri(BufferBuilder b,Matrix4f m,Vec3 p,Vec3 q,Vec3 t,int r,int g,int c,int a){vert(b,m,p,r,g,c,a);vert(b,m,q,r,g,c,a);vert(b,m,t,r,g,c,a);}
    private static void quad(BufferBuilder b,Matrix4f m,Vec3 a,Vec3 c,Vec3 d,Vec3 e,int r,int g,int blue,int alpha){tri(b,m,a,c,d,r,g,blue,alpha);tri(b,m,a,d,e,r,g,blue,alpha);}
    private static void oct(BufferBuilder b,Matrix4f m,Vec3 p,double s,int r,int g,int c,int a){
        Vec3 top=p.add(0,s*1.7,0),bottom=p.add(0,-s*1.7,0);
        Vec3[] sides={p.add(s,0,0),p.add(0,0,s),p.add(-s,0,0),p.add(0,0,-s)};
        for(int i=0;i<4;i++){tri(b,m,top,sides[i],sides[(i+1)%4],r,g,c,a);tri(b,m,bottom,sides[i],sides[(i+1)%4],r,g,c,a*2/3);}
    }
    private static Vec3 sphere(Vec3 p,double r,double u,double v){return p.add(r*Math.sin(v)*Math.cos(u),r*Math.cos(v),r*Math.sin(v)*Math.sin(u));}
    private static void shell(BufferBuilder b,Matrix4f m,Vec3 p,double rad,int r,int g,int c,int a,int lon,int lat){
        for(int j=0;j<lat;j++)for(int i=0;i<lon;i++){
            double u=i*TAU/lon,v=j*Math.PI/lat,w=(i+1)*TAU/lon,y=(j+1)*Math.PI/lat;
            int alpha=a*(72+(int)(28*Math.sin(v)*Math.sin(v)))/100;
            quad(b,m,sphere(p,rad,u,v),sphere(p,rad,w,v),sphere(p,rad,w,y),sphere(p,rad,u,y),r,g,c,alpha);
        }
    }
    private static Vec3 normal(Vec3 d){return (Math.abs(d.y)>.9?new Vec3(1,0,0):new Vec3(0,1,0)).cross(d).normalize();}
    private static void beam(BufferBuilder b,Matrix4f m,Vec3 a,Vec3 p,double radius,int r,int g,int c,int alpha){
        Vec3 d=p.subtract(a).normalize(),u=normal(d).scale(radius),v=u.cross(d);
        Vec3[] axes={u,v,u.scale(-1),v.scale(-1)};
        for(int i=0;i<4;i++){Vec3 x=axes[i],y=axes[(i+1)%4];quad(b,m,a.add(x),a.add(y),p.add(y),p.add(x),r,g,c,alpha);}
    }
    private static Vec3 torusPoint(Vec3 p,Vec3 d,Vec3 u,Vec3 v,double rad,double thick,double angle,double tube){
        return p.add(u.scale(Math.cos(angle)*(rad+thick*Math.cos(tube)))).add(v.scale(Math.sin(angle)*(rad+thick*Math.cos(tube)))).add(d.scale(thick*Math.sin(tube)));
    }
    private static void torus(BufferBuilder b,Matrix4f m,Vec3 p,Vec3 d,double rad,double thick,int r,int g,int c,int alpha){
        Vec3 u=normal(d),v=d.cross(u);
        for(int i=0;i<48;i++)for(int j=0;j<8;j++){
            double a=i*TAU/48,k=(i+1)*TAU/48,q=j*TAU/8,w=(j+1)*TAU/8;
            quad(b,m,torusPoint(p,d,u,v,rad,thick,a,q),torusPoint(p,d,u,v,rad,thick,k,q),
                torusPoint(p,d,u,v,rad,thick,k,w),torusPoint(p,d,u,v,rad,thick,a,w),r,g,c,alpha*(8-j/2)/8);
        }
    }
}
