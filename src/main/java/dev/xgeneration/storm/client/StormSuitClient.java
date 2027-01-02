package dev.xgeneration.storm.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import dev.xgeneration.client.PalladiumCapeCompat;
import dev.xgeneration.storm.StormSuits;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Real, independently wearable armor pieces. No replacement skin, player-only weather state or fullbright. */
public final class StormSuitClient {
    private record Fit(StormSuits.Style style, EquipmentSlot slot, boolean slim) {}
    private record Scale(String parent,String name,float w,float h,float d) {}
    private static final Map<Fit,SuitModel> ARMOR=new HashMap<>(), HAND=new HashMap<>();
    private static boolean slim(Entity wearer){return wearer instanceof AbstractClientPlayer p && "slim".equals(p.getModelName());}
    public static boolean worn(LivingEntity e,EquipmentSlot s){return e.getItemBySlot(s).getItem() instanceof StormSuits.Piece p && p.getEquipmentSlot()==s;}
    public static String texture(StormSuits.Style style,Entity wearer,EquipmentSlot slot){
        String suffix=switch(slot){case LEGS->"leggings";case FEET->"boots";default->slim(wearer)?"slim":"wide";};
        return XGeneration.ID+":textures/entity/storm/suits/"+style.key+"_"+suffix+".png";
    }
    public static IClientItemExtensions extension(StormSuits.Piece p){
        return new IClientItemExtensions(){
            @Override public HumanoidModel<?> getHumanoidArmorModel(LivingEntity wearer,ItemStack stack,
                EquipmentSlot slot,HumanoidModel<?> original){
                var m=ARMOR.computeIfAbsent(new Fit(p.style,slot,slim(wearer)),StormSuitClient::bake);
                // Retain only detached motion values, never the wearer: this model cache is shared.
                float pt=Minecraft.getInstance().getFrameTime();
                m.age=wearer.tickCount+pt;
                m.motion=Mth.clamp(wearer.walkAnimation.speed(pt),0,1);
                m.flight=wearer.isFallFlying() || (wearer instanceof AbstractClientPlayer ap && !ap.onGround() &&
                    (ap.getAbilities().flying || ap.getDeltaMovement().horizontalDistanceSqr()>.018));
                m.capeMotion=null;
                m.capeSampled=false;
                m.capePartial=pt;
                m.capeWearer=slot==EquipmentSlot.CHEST && wearer instanceof AbstractClientPlayer player
                    ? new WeakReference<>(player) : null;
                return m;
            }
        };
    }
    private static final float DEG=Mth.PI/180f;
    private static SuitModel bake(Fit f){
        var mesh=HumanoidModel.createMesh(CubeDeformation.NONE,0);
        var root=mesh.getRoot();
        var sizes=new ArrayList<Scale>();
        var slot=f.slot();boolean classic=f.style()==StormSuits.Style.ANIMATED_97;
        root.addOrReplaceChild("head",CubeListBuilder.create(),PartPose.ZERO);
        root.addOrReplaceChild("hat",CubeListBuilder.create(),PartPose.ZERO);
        var torso=CubeListBuilder.create();
        if(slot==EquipmentSlot.CHEST||slot==EquipmentSlot.LEGS)
            torso.texOffs(16,16).addBox(-4,0,-2,8,12,4,new CubeDeformation(slot==EquipmentSlot.CHEST?.34f:.27f,.085f,slot==EquipmentSlot.CHEST?.34f:.27f));
        var body=root.addOrReplaceChild("body",torso,PartPose.ZERO);
        if(slot==EquipmentSlot.CHEST){
            float by=classic?9.64f:10.04f;
            block(body,sizes,"body","belt",classic,0,by,0,8.90f,classic?.71f:.89f,4.80f,0,0,0);
            if(classic){
                block(body,sizes,"body","belt_clasp",true,0,by,-2.49f,1.42f,.95f,.32f,0,0,0);
                block(body,sizes,"body","neck",true,0,.02f,0,4.78f,.72f,3.92f,0,0,0);
            }else{
                block(body,sizes,"body","back_collar",false,0,-.52f,1.81f,5.23f,1.40f,1.18f,-8,0,0);
                for(int s:new int[]{-1,1})
                    block(body,sizes,"body","lapel"+s,false,s*2.27f,-.12f,.14f,.88f,1.58f,3.42f,-5,0,s*8);
            }
        }
        for(boolean right:new boolean[]{true,false}){
            String an=right?"right_arm":"left_arm",ln=right?"right_leg":"left_leg";
            int w=f.slim()?3:4,s=right?-1:1;float x=right?1-w:-1,c=x+w*.5f;
            var arm=CubeListBuilder.create();
            if(slot==EquipmentSlot.CHEST)arm.texOffs(right?40:32,right?16:48)
                .addBox(x,-2,-2,w,12,4,new CubeDeformation(.34f,.08f,.34f));
            var ar=root.addOrReplaceChild(an,arm,PartPose.offset(s*5,f.slim()?2.5f:2,0));
            if(slot==EquipmentSlot.CHEST){
                if(classic){
                    block(ar,sizes,an,"wing",false,c+s*.14f,-2.15f,0,w+.87f,.84f,4.66f,0,0,-s*9);
                    block(ar,sizes,an,"gold_tab",true,c+s*.74f,-2.70f,-.15f,.67f,.12f,3.96f,0,0,-s*9);
                }
                block(ar,sizes,an,"wrist",true,c,6.84f,0,w+.82f,classic?.71f:.53f,4.79f,0,0,0);
            }
            var leg=CubeListBuilder.create();
            if(slot==EquipmentSlot.LEGS||slot==EquipmentSlot.FEET){
                float bulk=slot==EquipmentSlot.FEET?.40f:.27f;
                leg.texOffs(right?0:16,right?16:48).addBox(-2,0,-2,4,12,4,new CubeDeformation(bulk,.055f,bulk));
            }
            root.addOrReplaceChild(ln,leg,PartPose.offset(s*1.9f,12,0));
        }
        var baked=LayerDefinition.create(mesh,64,slot==EquipmentSlot.CHEST?96:64).bakeRoot();
        for(var v:sizes){var part=baked.getChild(v.parent()).getChild(v.name());part.xScale=v.w();part.yScale=v.h();part.zScale=v.d();}
        return new SuitModel(baked,f);
    }
    private static void block(PartDefinition p,List<Scale> parts,String parent,String name,boolean accent,
                              float x,float y,float z,float w,float h,float d,float pitch,float yaw,float roll){
        p.addOrReplaceChild(name,CubeListBuilder.create().texOffs(accent?60:56,16).addBox(-.5f,-.5f,-.5f,1,1,1),
                           PartPose.offsetAndRotation(x,y,z,pitch*DEG,yaw*DEG,roll*DEG));
        parts.add(new Scale(parent,name,w,h,d));
    }
    private static final class SuitModel extends HumanoidModel<LivingEntity>{
        final Fit fit;float age,motion;boolean flight;
        PalladiumCapeCompat.Motion capeMotion;
        WeakReference<AbstractClientPlayer> capeWearer; float capePartial; boolean capeSampled;
        // Reused model-local cloth vertices: no retained wearer, simulation tick, packet or world mutation.
        final Vector3f[] grid=new Vector3f[63];
        SuitModel(ModelPart root,Fit fit){super(root);this.fit=fit;for(int i=0;i<grid.length;i++)grid[i]=new Vector3f();}
        @Override public void renderToBuffer(PoseStack ps,VertexConsumer vc,int light,int overlay,float r,float g,float b,float a){
            super.renderToBuffer(ps,vc,light,overlay,r,g,b,a);
            if(fit.slot()!=EquipmentSlot.CHEST||!body.visible)return;
            ps.pushPose();
            try{
                // Match AgeableListModel's native body group for small humanoid wearers.
                if(young){ps.scale(.5f,.5f,.5f);ps.translate(0,24f/16f,0);}
                body.translateAndRotate(ps);
                // Sample in the actual posed body frame to respect root flight tilt. Cache per request.
                if(!capeSampled){
                    capeSampled=true;
                    var player=capeWearer==null?null:capeWearer.get();
                    capeMotion=PalladiumCapeCompat.sample(player,capePartial,ps);
                    capeWearer=null;
                }
                var external=capeMotion;
                boolean classic=fit.style()==StormSuits.Style.ANIMATED_97;
                if(classic){
                    badge(ps,vc,-3.10f,1.93f,-2.435f,1.84f,light,overlay,r,g,b,a);
                    badge(ps,vc, 3.10f,1.93f,-2.435f,1.84f,light,overlay,r,g,b,a);
                    cloth(ps,vc,-1,external,light,overlay,r,g,b,a);cloth(ps,vc,1,external,light,overlay,r,g,b,a);
                }else{
                    badge(ps,vc,0,10.04f,-2.52f,2.20f,light,overlay,r,g,b,a);
                    cloth(ps,vc,0,external,light,overlay,r,g,b,a);
                }
            }finally{ps.popPose();}
        }
        private Vector3f wristInBody(int side){
            var ap=new PoseStack();(side<0?rightArm:leftArm).translateAndRotate(ap);
            var bp=new PoseStack();body.translateAndRotate(bp);
            var v=new Vector3f(0,6.82f/16f,1.82f/16f);
            ap.last().pose().transformPosition(v);
            return new Matrix4f(bp.last().pose()).invert().transformPosition(v).mul(16);
        }
        private void cloth(PoseStack ps,VertexConsumer vc,int side,PalladiumCapeCompat.Motion external,
                           int light,int overlay,float r,float g,float b,float alpha){
            boolean split=side!=0;var wrist=split?wristInBody(side):null;
            boolean simulated=validMotion(external);
            int nx=split?4:6,ny=simulated?8:4;
            float surge=Math.min(1f,motion*.68f+(flight?.82f:0)),angle=age*.089f;
            // Leave the old procedural cape completely unchanged if the addon is unavailable.
            // With physics active, retain the cut and folds, but let its sampled angles drive motion.
            float flutter=simulated?(.18f-.08f*Mth.clamp(external.wetness(),0,1)):1f;
            if(simulated)surge*=.18f;
            for(int j=0;j<=ny;j++)for(int i=0;i<=nx;i++){
                float u=(float)i/nx,t=(float)j/ny,t2=t*t;
                float x,y,z,phase=angle-.96f*t;
                if(split){
                    // Outer corner reaches the posed wrist, inner corner fastens behind the clavicle.
                    float outer=1-u;
                    float anchorX=Mth.clamp(side*wrist.x+.58f,3.6f,14.8f),anchorY=Mth.clamp(wrist.y,-10f,12f);
                    float anchorZ=Mth.clamp(wrist.z,.25f,7f);
                    x=side*(Mth.lerp(outer,1.06f,anchorX)+t*(1.25f+outer*(1.0f+1.1f*surge)));
                    y=Mth.lerp(t,Mth.lerp(outer,.58f,anchorY),20.25f+1.85f*Mth.sin(Mth.PI*u)+.76f*u-2.8f*surge);
                    z=Mth.lerp(outer,2.61f,anchorZ)+t*(2.25f+1.42f*Mth.sin(Mth.PI*u))+
                        t2*(2.05f+7f*surge+flutter*(.42f+.48f*surge)*Mth.sin(phase+u*4+side*.25f));
                }else{
                    float cross=u*2-1,edge=Math.abs(cross);
                    float width=Mth.lerp(t,3.80f,6.16f+1.20f*surge);
                    x=cross*width+t2*.43f*flutter*Mth.sin(phase);
                    y=Mth.lerp(t,.32f+.25f*edge,21.9f-1.6f*edge-2.3f*surge)+t2*.32f*flutter*Mth.cos(phase+u*4);
                    z=2.61f+t*(2.45f+1.05f*Mth.cos(2*Mth.PI*cross))+
                        t2*(1.90f+8.0f*surge+flutter*(.52f+.43f*surge)*Mth.sin(phase+u*3));
                }
                // A crouched torso tips posteriorly; set the drape back instead of following its rotation into the legs.
                if(crouching)z+=t*5.5f;
                grid[j*(nx+1)+i].set(x/16f,y/16f,z/16f);
            }
            if(simulated)deformCapeRows(grid,nx,ny,side,flight,body.xRot,external);
            for(int j=0;j<ny;j++)for(int i=0;i<nx;i++){
                int k=j*(nx+1)+i;
                var p=grid[k];var q=grid[k+1];var h=grid[k+nx+1];var s=grid[k+nx+2];
                float u0=(float)i/nx,u1=(float)(i+1)/nx,v0=(float)j/ny,v1=(float)(j+1)/ny;
                float ax=q.x-p.x,ay=q.y-p.y,az=q.z-p.z;
                float bx=h.x-p.x,by=h.y-p.y,bz=h.z-p.z;
                float xx=ay*bz-az*by,yy=az*bx-ax*bz,zz=ax*by-ay*bx;
                float den=(float)Math.sqrt(xx*xx+yy*yy+zz*zz);
                if(den<1e-6f)continue;
                float sign=(zz<0?-1:1)/den;xx*=sign;yy*=sign;zz*=sign;
                // Slight thickness separates the gold-edged outer face and the deeper lining in no-cull armor buffers.
                sheet(ps,vc,p,q,s,h,u0,u1,v0,v1,0,.0030f,xx,yy,zz,light,overlay,r,g,b,alpha);
                sheet(ps,vc,p,q,s,h,u0,u1,v0,v1,.5f,-.0030f,-xx,-yy,-zz,light,overlay,r,g,b,alpha);
            }
        }
    }
    private static boolean validMotion(PalladiumCapeCompat.Motion m){
        if(m==null||m.pitch()==null||m.side()==null||m.pitch().length==0||
            m.pitch().length!=m.side().length||m.pitch().length>256)return false;
        if(!Float.isFinite(m.wetness())||!Float.isFinite(m.wallClearance())||
            !Float.isFinite(m.leftFlare())||!Float.isFinite(m.rightFlare()))return false;
        for(float p:m.pitch())if(!Float.isFinite(p))return false;
        for(float s:m.side())if(!Float.isFinite(s))return false;
        return true;
    }
    private static float resample(float[] samples,float t){
        float at=Mth.clamp(t*samples.length-.5f,0,samples.length-1);
        int i=(int)at;
        return Mth.lerp(at-i,samples[i],samples[Math.min(i+1,samples.length-1)]);
    }
    /**
     * Warp the existing tailored panels, in body-local block units. The sampled angles
     * are radians (+pitch toward the back, +side toward model +X), clearance is in blocks.
     * Integrate each longitudinal strip rather than rotating the entire cape as one slab.
     * Row zero is never moved: classic cape wrists/clavicles and film cape shoulders stay attached.
     */
    static void deformCapeRows(Vector3f[] grid,int nx,int ny,int side,boolean flight,float bodyPitch,
                               PalladiumCapeCompat.Motion sample){
        if(!validMotion(sample)||nx<1||ny<1||grid.length<(nx+1)*(ny+1))return;
        int stride=nx+1;
        float clearance=Mth.clamp(sample.wallClearance(),0,1.65f);
        // Keep a trailing drape during native fast flight instead of a rigid vertical board.
        // The model already follows the posed torso; avoid pitching the cape up a second time.
        float positiveTilt=Float.isFinite(bodyPitch)?Mth.clamp(bodyPitch,0,.7f):0;
        float cap=Math.min(flight?1.02f:1.22f,1.26f-positiveTilt);
        for(int i=0;i<=nx;i++){
            Vector3f anchor=grid[i];
            float lastRestY=anchor.y,lastRestZ=anchor.z;
            float y=anchor.y,z=anchor.z,sway=0;
            float farZ=z+clearance;
            float u=(float)i/nx;
            for(int j=1;j<=ny;j++){
                Vector3f point=grid[j*stride+i];
                float baseX=point.x,baseY=point.y,baseZ=point.z;
                float dy=Math.max(.001f,baseY-lastRestY),dz=baseZ-lastRestZ;
                float length=(float)Math.hypot(dy,dz);
                lastRestY=baseY;lastRestZ=baseZ;
                float t=(float)j/ny,mid=(j-.5f)/ny,rootWeight=.30f+.70f*t;
                float rest=(float)Math.atan2(Math.max(0,dz),dy);
                float p=Mth.clamp(resample(sample.pitch(),mid),0,1.54f);
                float target=Mth.clamp(.65f*rest+.85f*p,.06f,cap);
                float angle=Mth.clamp(Mth.lerp(rootWeight,rest,target),.04f,cap);
                float sideAngle=Mth.clamp(resample(sample.side(),mid),-.75f,.75f);
                float shift=length*Mth.sin(sideAngle)*rootWeight*(side==0?.52f:.30f);
                sway+=shift;
                float bendLength=(float)Math.sqrt(Math.max(0,length*length-shift*shift));
                float wantedZ=z+bendLength*Mth.sin(angle);
                // Respect the native wall clearance without losing the strip length. The
                // existing fitted cloth's back contour is the body/leg separation baseline.
                float floor=Math.min(baseZ,farZ);
                float nextZ=Mth.clamp(Math.max(wantedZ,floor),z,Math.min(farZ,z+.97f*bendLength));
                float back=nextZ-z;
                y+=(float)Math.sqrt(Math.max(0,bendLength*bendLength-back*back));
                z=nextZ;
                float flare=Mth.clamp(baseX<0?sample.leftFlare():sample.rightFlare(),0,.72f);
                float x=baseX+sway;
                if(side==0)x+=baseX*flare*t*t*.25f;
                else{
                    // Opposite wing may never cross the centerline, and inner cloth keeps
                    // its original silhouette while the free outside edge can spread.
                    x+=side*(1-u)*flare*t*t*.12f;
                    x=side*Math.max(.015f,side*x);
                }
                point.set(x,y,z);
            }
        }
    }
    private static void sheet(PoseStack ps,VertexConsumer vc,Vector3f p,Vector3f q,Vector3f s,Vector3f h,
                              float l,float rU,float top,float bottom,float uOffset,float dz,
                              float nx,float ny,float nz,int light,int overlay,float r,float g,float b,float a){
        float u0=uOffset+(.125f+31.75f*l)/64f,u1=uOffset+(.125f+31.75f*rU)/64f;
        float v0=(64.125f+31.75f*top)/96f,v1=(64.125f+31.75f*bottom)/96f;
        vert(ps,vc,p.x,p.y,p.z+dz,u0,v0,nx,ny,nz,light,overlay,r,g,b,a);
        vert(ps,vc,q.x,q.y,q.z+dz,u1,v0,nx,ny,nz,light,overlay,r,g,b,a);
        vert(ps,vc,s.x,s.y,s.z+dz,u1,v1,nx,ny,nz,light,overlay,r,g,b,a);
        vert(ps,vc,h.x,h.y,h.z+dz,u0,v1,nx,ny,nz,light,overlay,r,g,b,a);
    }
    private static void badge(PoseStack ps,VertexConsumer vc,float cx,float cy,float z,float diameter,
                              int light,int overlay,float r,float g,float b,float a){
        float x0=(cx-diameter*.5f)/16f,x1=(cx+diameter*.5f)/16f,y0=(cy-diameter*.5f)/16f,y1=(cy+diameter*.5f)/16f;
        float u0=56.08f/64,u1=63.92f/64,v0=20.08f/96,v1=27.92f/96;
        vert(ps,vc,x0,y1,z/16,u0,v1,0,0,-1,light,overlay,r,g,b,a);
        vert(ps,vc,x1,y1,z/16,u1,v1,0,0,-1,light,overlay,r,g,b,a);
        vert(ps,vc,x1,y0,z/16,u1,v0,0,0,-1,light,overlay,r,g,b,a);
        vert(ps,vc,x0,y0,z/16,u0,v0,0,0,-1,light,overlay,r,g,b,a);
    }
    private static void vert(PoseStack ps,VertexConsumer v,float x,float y,float z,float u,float vv,float nx,float ny,float nz,
                             int light,int overlay,float r,float g,float b,float a){
        var p=ps.last();v.vertex(p.pose(),x,y,z).color(r,g,b,a).uv(u,vv).overlayCoords(overlay).uv2(light)
            .normal(p.normal(),nx,ny,nz).endVertex();
    }
    public static void hand(PoseStack ps,MultiBufferSource buffers,int light,AbstractClientPlayer p,ModelPart original,boolean right){
        if(!original.visible||p.isInvisible()||!(p.getItemBySlot(EquipmentSlot.CHEST).getItem() instanceof StormSuits.Piece piece))return;
        var m=HAND.computeIfAbsent(new Fit(piece.style,EquipmentSlot.CHEST,slim(p)),StormSuitClient::bake);
        var sleeve=right?m.rightArm:m.leftArm;sleeve.copyFrom(original);sleeve.visible=true;
        sleeve.render(ps,buffers.getBuffer(RenderType.entityCutoutNoCull(ResourceLocation.parse(texture(piece.style,p,EquipmentSlot.CHEST)))),light,OverlayTexture.NO_OVERLAY);
    }
    private StormSuitClient(){}
}
