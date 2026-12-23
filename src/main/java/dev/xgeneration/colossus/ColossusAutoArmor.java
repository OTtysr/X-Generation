package dev.xgeneration.colossus;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayDeque;
import java.util.WeakHashMap;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraftforge.client.model.pipeline.VertexConsumerWrapper;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Adapt ordinary Forge humanoid armor without replacing its textures, parts or custom renderer. */
public final class ColossusAutoArmor extends Model {
    private static final ThreadLocal<Pass> ACTIVE=new ThreadLocal<>();
    private static final WeakHashMap<Player,Item> ADAPTED=new WeakHashMap<>();
    private final HumanoidModel<?> base;
    private final float phase;
    private final boolean slim,beast,juggernaut;

    public ColossusAutoArmor(HumanoidModel<?> base,float phase,Player owner,Item item){
        this(base,phase,owner,false,false);
        ADAPTED.put(owner,item);
    }

    private ColossusAutoArmor(HumanoidModel<?> base,float phase,Player owner,boolean beast,boolean juggernaut){
        super(base::renderType);
        this.base=base;this.phase=phase;this.beast=beast;this.juggernaut=juggernaut;
        boolean skinSlim=owner instanceof net.minecraft.client.player.AbstractClientPlayer p&&"slim".equals(p.getModelName());
        this.slim=juggernaut?JuggernautArmorFit.slimSleeves(base,skinSlim):skinSlim;
    }

    public static Model forBeast(HumanoidModel<?> model,Player owner){
        return new ColossusAutoArmor(model,dev.xgeneration.beast.BeastSilhouette.MUSCLE_BLEND,owner,true,false);
    }
    /** Wrap only Forge's selected humanoid model. The caller still owns textures, tint, trim and foil. */
    public static Model forJuggernaut(HumanoidModel<?> model,Player owner,float factor){
        return new ColossusAutoArmor(model,Mth.clamp(factor,0f,1f),owner,false,true);
    }
    public static void beastHand(HumanoidModel<?> model, Player owner, ModelPart arm, PoseStack pose,
                                 VertexConsumer out, int light, int overlay) {
        var old=ACTIVE.get();
        var pass=new Pass(model,dev.xgeneration.beast.BeastSilhouette.MUSCLE_BLEND,
            owner instanceof net.minecraft.client.player.AbstractClientPlayer p&&"slim".equals(p.getModelName()),true,false,out);
        boolean oldSkip=arm.skipDraw;
        ACTIVE.set(pass);
        arm.skipDraw=false;
        try { arm.render(pose,pass.stream,light,overlay); }
        finally {
            arm.skipDraw=oldSkip;
            if(old==null)ACTIVE.remove();else ACTIVE.set(old);
        }
    }
    public static boolean fitted(Player p){
        return ADAPTED.get(p)==p.getItemBySlot(EquipmentSlot.CHEST).getItem()&&!p.getItemBySlot(EquipmentSlot.CHEST).isEmpty();
    }
    @Override public void renderToBuffer(PoseStack poses,VertexConsumer out,int light,int overlay,
                                         float red,float green,float blue,float alpha){
        Pass old=ACTIVE.get(),pass=new Pass(base,phase,slim,beast,juggernaut,out);
        ACTIVE.set(pass);
        try{base.renderToBuffer(poses,pass.stream,light,overlay,red,green,blue,alpha);}
        finally{if(old==null)ACTIVE.remove();else ACTIVE.set(old);}
    }
    private record Frame(ModelPart part,int bone,Matrix4f toWorld,Matrix4f toBone){}
    private static final class Pass {
        final HumanoidModel<?> model;
        final float phase;final boolean slim,beast,juggernaut;
        final ArrayDeque<Frame> stack=new ArrayDeque<>();
        final Stream stream;
        Pass(HumanoidModel<?> model,float phase,boolean slim,boolean beast,boolean juggernaut,VertexConsumer out){
            this.model=model;this.phase=phase;this.slim=slim;this.beast=beast;this.juggernaut=juggernaut;this.stream=new Stream(this,out);
        }
    }
    public static void enter(ModelPart part,PoseStack poses,VertexConsumer out){
        Pass pass=ACTIVE.get();
        if(pass==null||out!=pass.stream)return;
        int bone=part==pass.model.body?0:part==pass.model.rightArm?1:part==pass.model.leftArm?2
            :(pass.beast||pass.juggernaut)&&part==pass.model.rightLeg?3:(pass.beast||pass.juggernaut)&&part==pass.model.leftLeg?4:-1;
        if(bone<0)return;
        poses.pushPose();
        try{
            part.translateAndRotate(poses);
            var world=new Matrix4f(poses.last().pose());
            if(Math.abs(world.determinant())<.000001f)return;
            pass.stack.push(new Frame(part,bone,world,new Matrix4f(world).invert()));
        }finally{poses.popPose();}
    }
    // These suits create their own mesh instead of calling the anchor's ModelPart.render.
    public static void enterProcedural(ModelPart part,PoseStack poses,VertexConsumer out){
        Pass pass=ACTIVE.get();
        if(pass!=null&&(pass.beast||pass.juggernaut))enter(part,poses,out);
    }

    public static void exit(ModelPart part,VertexConsumer out){
        Pass pass=ACTIVE.get();
        if(pass!=null&&out==pass.stream&&!pass.stack.isEmpty()&&pass.stack.peek().part()==part){
            pass.stream.flush();
            pass.stack.pop();
        }
    }

    private record Vertex(Vector3f p,float r,float g,float b,float a,float u,float v,int overlay,int light,float nx,float ny,float nz){}
    private record Point(Vector3f p,float r,float g,float b,float a,float u,float v){}
    private static final class Stream extends VertexConsumerWrapper {
        private final Pass pass;
        private final VertexConsumer output;
        private final Vertex[] quad=new Vertex[4];
        private int count;
        private float x,y,z,r=1,g=1,b=1,a=1,u,v,nx,ny,nz;
        private int overlay,light;
        Stream(Pass pass,VertexConsumer output){super(output);this.pass=pass;this.output=output;}
        @Override public void vertex(float x,float y,float z,float r,float g,float b,float a,float u,float v,
                                     int overlay,int light,float nx,float ny,float nz){
            var frame=pass.stack.peek();
            if(frame==null){output.vertex(x,y,z,r,g,b,a,u,v,overlay,light,nx,ny,nz);return;}
            quad[count++]=new Vertex(new Vector3f(x,y,z),r,g,b,a,u,v,overlay,light,nx,ny,nz);
            if(count==4){tessellate(frame);count=0;}
        }
        // Procedural humanoid suits may submit attributes one at a time.
        private boolean collecting(){return (pass.beast||pass.juggernaut)&&!pass.stack.isEmpty();}
        @Override public VertexConsumer vertex(double x,double y,double z){
            if(!collecting()){output.vertex(x,y,z);return this;}
            this.x=(float)x;this.y=(float)y;this.z=(float)z;return this;
        }
        @Override public VertexConsumer color(int r,int g,int b,int a){
            if(!collecting()){output.color(r,g,b,a);return this;}
            this.r=r/255f;this.g=g/255f;this.b=b/255f;this.a=a/255f;return this;
        }
        @Override public VertexConsumer uv(float u,float v){
            if(!collecting()){output.uv(u,v);return this;}
            this.u=u;this.v=v;return this;
        }
        @Override public VertexConsumer overlayCoords(int u,int v){
            if(!collecting()){output.overlayCoords(u,v);return this;}
            this.overlay=(u&65535)|(v<<16);return this;
        }
        @Override public VertexConsumer uv2(int u,int v){
            if(!collecting()){output.uv2(u,v);return this;}
            this.light=(u&65535)|(v<<16);return this;
        }
        @Override public VertexConsumer normal(float nx,float ny,float nz){
            if(!collecting()){output.normal(nx,ny,nz);return this;}
            this.nx=nx;this.ny=ny;this.nz=nz;return this;
        }
        @Override public void endVertex(){
            if(collecting())vertex(x,y,z,r,g,b,a,u,v,overlay,light,nx,ny,nz);
            else output.endVertex();
        }

        void flush(){
            for(int i=0;i<count;i++){
                var v=quad[i];var p=v.p();
                output.vertex(p.x,p.y,p.z,v.r(),v.g(),v.b(),v.a(),v.u(),v.v(),v.overlay(),v.light(),v.nx(),v.ny(),v.nz());
            }
            count=0;
        }
        private void tessellate(Frame f){
            var q0=quad[0];var q1=quad[1];var q2=quad[2];var q3=quad[3];
            Vector3f a=f.toBone().transformPosition(new Vector3f(q0.p())).mul(16),b=f.toBone().transformPosition(new Vector3f(q1.p())).mul(16);
            Vector3f c=f.toBone().transformPosition(new Vector3f(q2.p())).mul(16),d=f.toBone().transformPosition(new Vector3f(q3.p())).mul(16);
            int u=Mth.clamp((int)Math.ceil(a.distance(b)/(pass.beast?1.20f:2.30f)),1,pass.beast?12:6);
            int v=Mth.clamp((int)Math.ceil(a.distance(d)/(pass.beast?.87f:1.90f)),1,pass.beast?15:7);
            if(pass.juggernaut){
                // Profile changes only along the limb/torso. Don't grid-tessellate flat armor badges.
                u=Mth.clamp(Mth.ceil(Math.abs(a.y-b.y)/2.5f),1,7);
                v=Mth.clamp(Mth.ceil(Math.abs(a.y-d.y)/2.5f),1,7);
            }
            var ps=new Point[(u+1)*(v+1)];
            for(int j=0;j<=v;j++)for(int i=0;i<=u;i++){
                float s=i/(float)u,t=j/(float)v;
                var point=new Vector3f(a).lerp(b,s).lerp(new Vector3f(d).lerp(c,s),t);
                if(pass.juggernaut)JuggernautArmorFit.adapt(point,f.bone(),pass.phase,pass.slim);
                else adapt(point,f.bone(),pass.phase,pass.slim,pass.beast);
                f.toWorld().transformPosition(point.mul(1/16f));
                ps[j*(u+1)+i]=new Point(point,mix(s,t,q0.r(),q1.r(),q2.r(),q3.r()),mix(s,t,q0.g(),q1.g(),q2.g(),q3.g()),
                    mix(s,t,q0.b(),q1.b(),q2.b(),q3.b()),mix(s,t,q0.a(),q1.a(),q2.a(),q3.a()),
                    mix(s,t,q0.u(),q1.u(),q2.u(),q3.u()),mix(s,t,q0.v(),q1.v(),q2.v(),q3.v()));
            }
            var orig=new Vector3f(q0.nx(),q0.ny(),q0.nz());
            for(int j=0;j<v;j++)for(int i=0;i<u;i++){
                int at=j*(u+1)+i;Point p=ps[at],q=ps[at+1],r=ps[at+u+2],s=ps[at+u+1];
                var n=new Vector3f(q.p()).sub(p.p()).cross(new Vector3f(s.p()).sub(p.p()));
                if(n.lengthSquared()<.0000001f)n.set(orig);else{
                    n.normalize();if(n.dot(orig)<0)n.negate();
                }
                write(p,n,q0);write(q,n,q0);write(r,n,q0);write(s,n,q0);
            }
        }
        private static float mix(float u,float v,float a,float b,float c,float d){
            return Mth.lerp(v,Mth.lerp(u,a,b),Mth.lerp(u,d,c));
        }
        private void write(Point p,Vector3f n,Vertex light){
            var q=p.p();
            output.vertex(q.x,q.y,q.z,p.r(),p.g(),p.b(),p.a(),p.u(),p.v(),light.overlay(),light.light(),n.x,n.y,n.z);
        }
    }

    private static void adapt(Vector3f p,int bone,float phase,boolean slim,boolean beast){
        if(bone==0){
            float z=beast?Mth.clamp(Math.abs(p.z)/2f,0,1):
                Mth.clamp((Math.abs(p.z)-.4f)/1.45f,0,1)*Mth.clamp((7-Math.abs(p.z))/2.3f,0,1);
            float peak=ColossusSuitFit.sample(ColossusMuscles.TORSO,p.y,p.z<0?1:2);
            p.z+=Math.copySign(z*peak*phase*ColossusSuitFit.chestAcross(p.x),p.z);
            if(beast){
                p.x*=dev.xgeneration.beast.BeastSilhouette.waistScale(p.y,phase);
                p.z*=dev.xgeneration.beast.BeastSilhouette.waistDepthScale(p.y,phase);
            }
        }else if(bone<3){
            int side=bone==1?-1:1;
            float extent=Mth.clamp((p.x*side-.22f)/(slim?1.78f:2.78f),0,1);
            float z=Mth.clamp(Math.abs(p.z)/2f,0,1);
            p.x+=side*ColossusSuitFit.sample(ColossusMuscles.ARM,p.y,1)*extent*phase;
            p.z+=Math.copySign(ColossusSuitFit.sample(ColossusMuscles.ARM,p.y,p.z<0?2:3)*z*phase,p.z);
            if(beast){
                float palm=dev.xgeneration.beast.BeastSilhouette.smooth(p.y,6.25f,9.2f);
                p.x+=side*.27f*extent*palm;
                p.z*=1+.18f*palm;
            }
        }else{
            p.x*=dev.xgeneration.beast.BeastSilhouette.legX(p.y);
            p.z+=Math.copySign((dev.xgeneration.beast.BeastSilhouette.legZ(p.y,p.z<0?-1:1)-2)
                *Mth.clamp(Math.abs(p.z)/2f,0,1),p.z);
        }
    }
}
