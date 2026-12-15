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
    private final boolean slim;

    public ColossusAutoArmor(HumanoidModel<?> base,float phase,Player owner,Item item){
        super(base::renderType);
        this.base=base;this.phase=phase;
        this.slim=owner instanceof net.minecraft.client.player.AbstractClientPlayer p&&"slim".equals(p.getModelName());
        ADAPTED.put(owner,item);
    }
    public static boolean fitted(Player p){
        return ADAPTED.get(p)==p.getItemBySlot(EquipmentSlot.CHEST).getItem()&&!p.getItemBySlot(EquipmentSlot.CHEST).isEmpty();
    }
    @Override public void renderToBuffer(PoseStack poses,VertexConsumer out,int light,int overlay,
                                         float red,float green,float blue,float alpha){
        Pass old=ACTIVE.get(),pass=new Pass(base,phase,slim,out);
        ACTIVE.set(pass);
        try{base.renderToBuffer(poses,pass.stream,light,overlay,red,green,blue,alpha);}
        finally{if(old==null)ACTIVE.remove();else ACTIVE.set(old);}
    }
    private record Frame(ModelPart part,int bone,Matrix4f toWorld,Matrix4f toBone){}
    private static final class Pass {
        final HumanoidModel<?> model;
        final float phase;final boolean slim;
        final ArrayDeque<Frame> stack=new ArrayDeque<>();
        final Stream stream;
        Pass(HumanoidModel<?> model,float phase,boolean slim,VertexConsumer out){
            this.model=model;this.phase=phase;this.slim=slim;this.stream=new Stream(this,out);
        }
    }
    public static void enter(ModelPart part,PoseStack poses,VertexConsumer out){
        Pass pass=ACTIVE.get();
        if(pass==null||out!=pass.stream)return;
        int bone=part==pass.model.body?0:part==pass.model.rightArm?1:part==pass.model.leftArm?2:-1;
        if(bone<0)return;
        poses.pushPose();
        try{
            part.translateAndRotate(poses);
            var world=new Matrix4f(poses.last().pose());
            if(Math.abs(world.determinant())<.000001f)return;
            pass.stack.push(new Frame(part,bone,world,new Matrix4f(world).invert()));
        }finally{poses.popPose();}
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
        Stream(Pass pass,VertexConsumer output){super(output);this.pass=pass;this.output=output;}
        @Override public void vertex(float x,float y,float z,float r,float g,float b,float a,float u,float v,
                                     int overlay,int light,float nx,float ny,float nz){
            var frame=pass.stack.peek();
            if(frame==null){output.vertex(x,y,z,r,g,b,a,u,v,overlay,light,nx,ny,nz);return;}
            quad[count++]=new Vertex(new Vector3f(x,y,z),r,g,b,a,u,v,overlay,light,nx,ny,nz);
            if(count==4){tessellate(frame);count=0;}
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
            int u=Mth.clamp((int)Math.ceil(a.distance(b)/2.30f),1,6);
            int v=Mth.clamp((int)Math.ceil(a.distance(d)/1.90f),1,7);
            var ps=new Point[(u+1)*(v+1)];
            for(int j=0;j<=v;j++)for(int i=0;i<=u;i++){
                float s=i/(float)u,t=j/(float)v;
                var point=new Vector3f(a).lerp(b,s).lerp(new Vector3f(d).lerp(c,s),t);
                adapt(point,f.bone(),pass.phase,pass.slim);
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

    private static void adapt(Vector3f p,int bone,float phase,boolean slim){
        if(bone==0){
            float z=Mth.clamp((Math.abs(p.z)-.4f)/1.45f,0,1)*Mth.clamp((7-Math.abs(p.z))/2.3f,0,1);
            float peak=ColossusSuitFit.sample(ColossusMuscles.TORSO,p.y,p.z<0?1:2);
            p.z+=Math.copySign(z*peak*phase*ColossusSuitFit.chestAcross(p.x),p.z);
        }else{
            int side=bone==1?-1:1;
            float extent=Mth.clamp((p.x*side-.22f)/(slim?1.78f:2.78f),0,1);
            float z=Mth.clamp(Math.abs(p.z)/2f,0,1);
            p.x+=side*ColossusSuitFit.sample(ColossusMuscles.ARM,p.y,1)*extent*phase;
            p.z+=Math.copySign(ColossusSuitFit.sample(ColossusMuscles.ARM,p.y,p.z<0?2:3)*z*phase,p.z);
        }
    }
}
