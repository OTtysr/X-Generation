package dev.xgeneration.magik;

import dev.xgeneration.client.ShaderCompat;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class MagikEchoArc {
    private static final RenderType TYPE=RenderType.entityTranslucentEmissive(XGeneration.id("textures/vfx/echo_ribbon.png"),false);
    private static final RenderType SIGIL=RenderType.entityTranslucentEmissive(XGeneration.id("textures/vfx/echo_sigil.png"),false);
    private static final RenderType SEAM=RenderType.entityTranslucentEmissive(XGeneration.id("textures/vfx/echo_seam.png"),false);
    private static final MultiBufferSource.BufferSource BUFFER=MultiBufferSource.immediate(new BufferBuilder(16384));
    private static final List<Cut> CUTS=new ArrayList<>();
    private static final List<Rift> RIFTS=new ArrayList<>();
    private record Cut(ClientLevel level,Vec3 center,Vec3 forward,Vec3 right,int style,boolean dark,long start) {}
    private record Rift(ClientLevel level,Vec3 center,Vec3 forward,Vec3 right,int style,boolean dark,long start) {}
    private MagikEchoArc(){}
    static void addRift(ClientLevel lvl,Vec3 center,Vec3 forward,Vec3 right,int style,boolean dark){
        if(RIFTS.size()>=16)RIFTS.remove(0);
        RIFTS.add(new Rift(lvl,center,forward,right,style,dark,lvl.getGameTime()));
    }
    static void add(ClientLevel lvl,Vec3 center,Vec3 forward,Vec3 right,int style,boolean dark){
        if(CUTS.size()>=16)CUTS.remove(0);
        CUTS.add(new Cut(lvl,center,forward,right,style,dark,lvl.getGameTime()));
    }
    @SubscribeEvent public static void clear(ClientPlayerNetworkEvent.LoggingOut e){CUTS.clear();RIFTS.clear();}
    @SubscribeEvent public static void render(RenderLevelStageEvent e){
        if(e.getStage()!=RenderLevelStageEvent.Stage.AFTER_PARTICLES||(CUTS.isEmpty()&&RIFTS.isEmpty()) || ShaderCompat.shadowPass()) return;
        var level=Minecraft.getInstance().level;
        if(level==null){CUTS.clear();RIFTS.clear();return;}
        long now=level.getGameTime();
        CUTS.removeIf(c->c.level()!=level||now-c.start()>10||now<c.start());
        RIFTS.removeIf(c->c.level()!=level||now-c.start()>16||now<c.start());
        Vec3 camera=e.getCamera().getPosition();
        if(!RIFTS.isEmpty())renderRifts(e,camera,now);
        if(CUTS.isEmpty())return;
        VertexConsumer v=BUFFER.getBuffer(TYPE);
        PoseStack.Pose pose=e.getPoseStack().last();
        for(var cut:CUTS){
            double age=now-cut.start()+e.getPartialTick();
            float alpha=(float)Math.max(0,Math.min(1,1-(age-3.0)/6.5));
            alpha*=Math.min(1,(float)(age+.45)*.8f);
            // A point-blank caster can see the cut, but never a full-screen bright plane.
            alpha*=Math.min(1,.30f+(float)camera.distanceTo(cut.center())*.31f);
            if(alpha<.025f)continue;
            double end=Math.min(1,.16+age*.37);
            int color=cut.style()==1?(cut.dark()?0xb584ff:0x65ccff):(cut.dark()?0xff7ba2:0xffb13d);
            int core=cut.style()==1?0xdaf5ff:0xfff0b1;
            // The delayed outer edge occupies a different depth, rather than stacking an identical quad.
            if(age>1.2)blade(e,v,pose,camera,cut,Math.min(1,.08+(age-1.2)*.36),
                    alpha*.28f,color,core,true);
            blade(e,v,pose,camera,cut,end,alpha,color,core,false);
            if(age>1.4)groundWave(v,pose,camera,cut,age,alpha,color);
        }
        BUFFER.endBatch(TYPE);
    }
    private static void blade(RenderLevelStageEvent e,VertexConsumer v,PoseStack.Pose pose,Vec3 camera,
                              Cut cut,double end,float alpha,int color,int core,boolean ghost){
        int segments=24;
        for(int i=0;i<segments;i++){
                double a=i/(double)segments,b=(i+1)/(double)segments;
                if(a>=end)break;
                b=Math.min(b,end);
                Vec3 ca=center(cut,a).subtract(camera), cb=center(cut,b).subtract(camera);
                if(ghost){
                    var offset=cut.forward().scale(.31).add(0,.115,0);
                    ca=ca.add(offset);cb=cb.add(offset);
                }
                Vec3 wa=width(cut,a).scale(ghost?1.17:1), wb=width(cut,b).scale(ghost?1.17:1);
                int caRgb=mix(color,core,(float)(.28+.65*Math.pow(a,3)));
                int cbRgb=mix(color,core,(float)(.28+.65*Math.pow(b,3)));
                int aa=(int)(230*alpha*endFade(a)), ab=(int)(230*alpha*endFade(b));
                vertex(v,pose,ca.subtract(wa),(float)a,0,caRgb,aa);
                vertex(v,pose,cb.subtract(wb),(float)b,0,cbRgb,ab);
                vertex(v,pose,cb.add(wb),(float)b,1,cbRgb,ab);
                vertex(v,pose,ca.add(wa),(float)a,1,caRgb,aa);
        }
    }
    private static void groundWave(VertexConsumer v,PoseStack.Pose p,Vec3 cam,Cut c,double age,float alpha,int color){
        if(c.style()==2||age>8)return;
        double radius=.36+age*(c.style()==1?.16:.31);
        double baseW=c.style()==1?.035:.065;
        Vec3 root=c.center().add(0,-.94,0).subtract(cam);
        for(int i=0;i<20;i++){
            double s0=i/20.0,s1=(i+1)/20.0;
            double a=(2*s0-1)*1.37,b=(2*s1-1)*1.37;
            Vec3 d0=c.forward().scale(Math.cos(a)).add(c.right().scale(Math.sin(a)));
            Vec3 d1=c.forward().scale(Math.cos(b)).add(c.right().scale(Math.sin(b)));
            int brightness=(int)(88*alpha*Math.sin(Math.PI*(i+.5)/20));
            vertex(v,p,root.add(d0.scale(radius-baseW)),(float)s0,0,color,brightness);
            vertex(v,p,root.add(d1.scale(radius-baseW)),(float)s1,0,color,brightness);
            vertex(v,p,root.add(d1.scale(radius+baseW)),(float)s1,1,color,brightness);
            vertex(v,p,root.add(d0.scale(radius+baseW)),(float)s0,1,color,brightness);
        }
    }
    private static void renderRifts(RenderLevelStageEvent e,Vec3 camera,long now){
        var pose=e.getPoseStack().last();
        var body=BUFFER.getBuffer(TYPE);
        for(Rift r:RIFTS){
            double age=now-r.start()+e.getPartialTick();
            double open=Math.min(1,.04+age*.145)*Math.min(1,Math.max(0,(16-age)*.23));
            if(open>.015)tear(body,pose,camera,r,age,open);
        }
        BUFFER.endBatch(TYPE);
        // Each texture gets its own full batch: no shared fallback-buffer interleaving.
        var rings=BUFFER.getBuffer(SIGIL);
        for(Rift r:RIFTS){
            double age=now-r.start()+e.getPartialTick();
            double open=Math.min(1,.10+age*.19);
            double decay=Math.min(1,Math.max(0,(16-age)/5.5));
            double near=Math.min(1,.36+camera.distanceTo(r.center())*.31);
            int a=(int)(166*decay*near*open);
            double radius=(r.style()==1?.76:1.00)*open;
            var right=r.right().scale(.87).add(r.forward().scale(.46)).normalize();
            var anchor=r.center().subtract(camera);
            int purple=r.dark()?0xcf56f2:0x9b62ff;
            ellipse(rings,pose,anchor.add(r.forward().scale(.10)),right,radius*.84,radius*1.09,age*.19,purple,a);
            ellipse(rings,pose,anchor.add(r.forward().scale(.23)),r.right(),radius*1.03,radius*1.31,
                    -age*.11,r.dark()?0xff8db6:0x6ba6fe,(int)(a*.47));
        }
        BUFFER.endBatch(SIGIL);
        var seam=BUFFER.getBuffer(SEAM);
        for(Rift r:RIFTS){
            double age=now-r.start()+e.getPartialTick();
            double open=Math.min(1,.11+age*.19);
            double decay=Math.min(1,Math.max(0,(15-age)/5.0));
            double near=Math.min(1,.36+camera.distanceTo(r.center())*.31);
            var p=r.center().subtract(camera);
            var right=r.right().scale(.92).add(r.forward().scale(.38)).normalize();
            int c=r.dark()?0xffb7ed:0xdcb5ff;
            ellipse(seam,pose,p,right,.46*open,1.24*open,.105,c,(int)(207*decay*near));
        }
        BUFFER.endBatch(SEAM);
    }
    /** Depth-bearing, asymmetric fracture: near lip, black inner cavity, far lip. */
    private static void tear(VertexConsumer v,PoseStack.Pose pose,Vec3 cam,Rift r,double age,double open){
        Vec3 c=r.center().subtract(cam);
        var spine=r.right().scale(.89).add(r.forward().scale(.44)).normalize();
        int bright=r.dark()?0xfabaed:0xc59aff, rim=r.dark()?0xb7309f:0x784fdd;
        int core=r.dark()?0x210917:0x130c23;
        int strength=(int)(219*open*Math.min(1,.49+cam.distanceTo(r.center())*.23));
        for(int i=0;i<12;i++){
            double f0=i/12.0,f1=(i+1)/12.0;
            Vec3[] a=rimAt(c,r.forward(),spine,f0,age,open), b=rimAt(c,r.forward(),spine,f1,age,open);
            // Four connected strips, not coincident emissive copies.
            fractureQuad(v,pose,a[0],b[0],b[1],a[1],rim,bright,strength);
            fractureQuad(v,pose,a[1],b[1],b[2],a[2],bright,core,strength);
            fractureQuad(v,pose,a[2],b[2],b[3],a[3],core,rim,strength);
            fractureQuad(v,pose,a[3],b[3],b[4],a[4],rim,0x483179,strength);
        }
    }
    private static Vec3[] rimAt(Vec3 c,Vec3 forward,Vec3 side,double f,double age,double open){
        double shape=Math.sin(f*Math.PI),t=2*f-1;
        double jag=shape*(Math.sin(f*37+1.3)*.033+Math.sin(f*73+.4)*.018)+.16*t;
        double width=open*(.23*shape+.045*Math.sin(f*22)*shape);
        double height=t*(.37+.90*Math.min(1,age*.17));
        Vec3 spine=c.add(0,height,0).add(side.scale(jag));
        return new Vec3[]{
            spine.add(side.scale(-width-.12*open*shape)).add(forward.scale(-.10*shape)),
            spine.add(side.scale(-width*.69)).add(forward.scale(-.15*shape)),
            spine.add(side.scale(width*.04)).add(forward.scale(.18*shape)),
            spine.add(side.scale(width*.84)).add(forward.scale(-.14*shape)),
            spine.add(side.scale(width+.10*open*shape)).add(forward.scale(-.07*shape))
        };
    }
    private static void fractureQuad(VertexConsumer v,PoseStack.Pose p,Vec3 a,Vec3 b,Vec3 c,Vec3 d,int outer,int inner,int alpha){
        vertex(v,p,a,0,.21f,outer,(int)(alpha*.78));
        vertex(v,p,b,1,.21f,outer,(int)(alpha*.78));
        vertex(v,p,c,1,.62f,inner,alpha);
        vertex(v,p,d,0,.62f,inner,alpha);
    }
    private static void ellipse(VertexConsumer v,PoseStack.Pose p,Vec3 ctr,Vec3 right,double rx,double ry,double twist,int rgb,int alpha){
        Vec3 vertical=new Vec3(0,1,0);
        Vec3 x=right.scale(Math.cos(twist)*rx).add(vertical.scale(Math.sin(twist)*rx));
        Vec3 y=vertical.scale(Math.cos(twist)*ry).subtract(right.scale(Math.sin(twist)*ry));
        vertex(v,p,ctr.subtract(x).add(y),0,0,rgb,alpha);
        vertex(v,p,ctr.add(x).add(y),1,0,rgb,alpha);
        vertex(v,p,ctr.add(x).subtract(y),1,1,rgb,alpha);
        vertex(v,p,ctr.subtract(x).subtract(y),0,1,rgb,alpha);
    }
    private static double endFade(double t){return Math.sin(Math.PI*(.045+.91*t));}
    private static Vec3 center(Cut c,double f){
        double angle=(2*f-1)*(c.style()==2?1.21:c.style()==0?1.30:1.23);
        double sn=Math.sin(angle),bow=Math.cos(angle)-Math.cos(c.style()==2?1.21:c.style()==0?1.30:1.23);
        if(c.style()==2)return c.center().add(c.forward().scale(1.03+.74*bow))
                .add(c.right().scale(.06+.57*bow+.17*sn)).add(0,.22+1.02*sn,0);
        boolean large=c.style()==0;
        return c.center().add(c.right().scale((large?1.53:.9)*sn))
                .add(c.forward().scale((large?.74:.62)+(large?.98:.64)*bow))
                .add(0,(large?.36:.18)*sn+.37*bow,0);
    }
    private static Vec3 width(Cut c,double f){
        double w=(.042+Math.sin(Math.PI*f)*(c.style()==1?.105:.15));
        return c.style()==2?c.right().scale(w).add(c.forward().scale(.29*w)):
                new Vec3(0,w,0).add(c.forward().scale(w*.36));
    }
    private static int mix(int a,int b,float k){
        int r=(int)((a>>16&255)*(1-k)+(b>>16&255)*k);
        int g=(int)((a>>8&255)*(1-k)+(b>>8&255)*k);
        int bl=(int)((a&255)*(1-k)+(b&255)*k);
        return r<<16|g<<8|bl;
    }
    private static void vertex(VertexConsumer v,PoseStack.Pose p,Vec3 pt,float u,float t,int rgb,int alpha){
        v.vertex(p.pose(),(float)pt.x,(float)pt.y,(float)pt.z).color(rgb>>16&255,rgb>>8&255,rgb&255,alpha)
            .uv(u,t).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LightTexture.FULL_BRIGHT)
            .normal(p.normal(),0,1,0).endVertex();
    }
}
