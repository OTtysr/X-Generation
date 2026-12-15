package dev.xgeneration.nightcrawler;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.xgeneration.XGeneration;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
public final class NightcrawlerTail extends RenderLayer<AbstractClientPlayer,PlayerModel<AbstractClientPlayer>> {
    private static final ModelLayerLocation LAYER=new ModelLayerLocation(XGeneration.id("nightcrawler_tail"),"main");
    private static final RenderType TAIL=RenderType.entityCutoutNoCull(XGeneration.id("textures/entity/nightcrawler_tail.png"));
    private static final int SEGMENTS=5;
    private static final Map<AbstractClientPlayer,Long> BLINKS=new WeakHashMap<>();
    private record Jab(int target,long start,long release,net.minecraft.world.phys.Vec3 point){}
    private static final Map<AbstractClientPlayer,Jab> JABS=new WeakHashMap<>();
    private final ModelPart base,bar,tip;
    private final ModelPart[] joints=new ModelPart[SEGMENTS];

    private NightcrawlerTail(PlayerRenderer renderer,ModelPart mesh){
        super(renderer);
        base=mesh.getChild("s0");
        bar=mesh.getChild("bar"); tip=mesh.getChild("tip");
        joints[0]=base;
        for(int i=1;i<SEGMENTS;i++)joints[i]=joints[i-1].getChild("s"+i);
    }
    @SubscribeEvent public static void definitions(EntityRenderersEvent.RegisterLayerDefinitions e){
        e.registerLayerDefinition(LAYER,NightcrawlerTail::mesh);
    }
    @SubscribeEvent public static void layers(EntityRenderersEvent.AddLayers e){
        for(String skin:e.getSkins())if(e.getSkin(skin) instanceof PlayerRenderer renderer)
            renderer.addLayer(new NightcrawlerTail(renderer,e.getEntityModels().bakeLayer(LAYER)));
    }
    static void blink(ResourceLocation dimension,int entity){
        var w=Minecraft.getInstance().level;
        if(w!=null&&w.dimension().location().equals(dimension)&&w.getEntity(entity) instanceof AbstractClientPlayer p)
            BLINKS.put(p,w.getGameTime());
    }
    static void sting(ResourceLocation dim,int caster,int target){
        var world=Minecraft.getInstance().level;
        if(world==null||!world.dimension().location().equals(dim)||!(world.getEntity(caster) instanceof AbstractClientPlayer p))return;
        long now=world.getGameTime();
        if(target!=0)JABS.put(p,new Jab(target,now,-1,null));
        else{
            Jab last=JABS.get(p);
            if(last!=null)JABS.put(p,new Jab(last.target,last.start,now,last.point));
        }
    }
    public static float blinkAge(AbstractClientPlayer p){
        Long t=BLINKS.get(p);
        return t==null?999:p.level().getGameTime()-t;
    }

    private static LayerDefinition mesh(){
        MeshDefinition mesh=new MeshDefinition();
        PartDefinition pivot=mesh.getRoot();
        for(int i=0;i<SEGMENTS;i++){
            float w=1.45f-i*.14f;
            CubeListBuilder cubes=CubeListBuilder.create().texOffs(0,0).addBox(-w/2,-w/2,-.35f,w,w,3.55f);
            if(i==SEGMENTS-1){
                // A flat, stepped arrowhead, rather than a round tuft.
                cubes.texOffs(0,8).addBox(-1.25f,-.31f,2.39f,2.5f,.62f,.80f)
                    .texOffs(0,8).addBox(-.87f,-.30f,3.18f,1.74f,.6f,.78f)
                    .texOffs(0,8).addBox(-.48f,-.28f,3.95f,.96f,.56f,.70f)
                    .texOffs(0,8).addBox(-.22f,-.25f,4.63f,.44f,.50f,.65f);
            }
            pivot=pivot.addOrReplaceChild("s"+i,cubes,i==0?PartPose.offset(0,9.0f,1.80f):PartPose.offset(0,0,2.83f));
        }
        mesh.getRoot().addOrReplaceChild("bar",CubeListBuilder.create().texOffs(0,0)
            .addBox(-.54f,-.54f,-.08f,1.08f,1.08f,1.16f),PartPose.ZERO);
        mesh.getRoot().addOrReplaceChild("tip",CubeListBuilder.create().texOffs(0,8)
            .addBox(-1.15f,-.32f,-1.55f,2.30f,.64f,.65f)
            .texOffs(0,8).addBox(-.72f,-.30f,-.91f,1.44f,.60f,.67f)
            .texOffs(0,8).addBox(-.28f,-.26f,-.26f,.56f,.52f,.76f),PartPose.ZERO);
        return LayerDefinition.create(mesh,16,16);
    }

    // Each joint trails the previous one. The parameters are also used by isolated renderer checks.
    public static float[] rotation(int joint,float age,float gait,float stride,boolean crouch,boolean airborne,boolean swimming,float blinkAge){
        float drive=Mth.clamp(stride,0,1);
        float ripple=.28f*drive*Mth.sin(gait*.82f-joint*.56f);
        float idle=(.14f-.08f*drive)*Mth.sin(age*.115f-joint*.52f);
        float snap=blinkAge>=0&&blinkAge<11?(1-blinkAge/11f)*Mth.sin((blinkAge+.9f)*.44f):0;
        float pitch=joint==0?-.27f:.24f+joint*.085f;
        pitch+=joint==0?-.19f*drive: -.20f*drive;
        if(crouch)pitch-=joint==0?.16f:.10f;
        if(airborne)pitch-=joint==0?.35f:.06f;
        if(swimming)pitch=joint==0?-.1f:.07f;
        return new float[]{pitch+(.075f+.04f*drive)*Mth.cos(age*.17f-joint*.43f)-snap*.30f,
            idle+ripple+snap*(joint%2==0?.35f:.25f),.055f*Mth.sin(age*.12f-joint*.32f)};
    }
    @Override public void render(PoseStack pose,MultiBufferSource buffers,int light,AbstractClientPlayer p,
                                 float gait,float strength,float partial,float age,float yaw,float pitch){
        if(p.isInvisible()||p.isSpectator()||!Nightcrawler.powered(p))return;
        var body=getParentModel().body;
        if(!body.visible)return;
        float snap=blinkAge(p)+partial;
        float bias=NightcrawlerWallPose.tailBias(p);
        for(int i=0;i<SEGMENTS;i++){
            float[] angles=rotation(i,age,gait,strength,p.isCrouching(),!p.onGround(),p.isVisuallySwimming(),snap);
            joints[i].xRot=angles[0]-.11f*Math.abs(bias);
            joints[i].yRot=angles[1]*(1-.65f*Math.abs(bias))+bias*(i==0?.37f:.13f);
            joints[i].zRot=angles[2];
        }
        pose.pushPose();
        try{
            body.translateAndRotate(pose);
            var vertices=buffers.getBuffer(TAIL);
            int overlay=LivingEntityRenderer.getOverlayCoords(p,0);
            if(!drawJab(p,body,pose,vertices,light,overlay,partial))base.render(pose,vertices,light,overlay);
        }finally{pose.popPose();}
    }

    private boolean drawJab(AbstractClientPlayer p,ModelPart body,PoseStack pose,
                            com.mojang.blaze3d.vertex.VertexConsumer vertices,int light,int overlay,float partial){
        Jab jab=JABS.get(p);
        if(jab==null)return false;
        long now=p.level().getGameTime();
        long release=jab.release<0?jab.start+24:jab.release;
        float time=(now-jab.start)+partial;
        float fade=smooth(time/2.5f)*(1-smooth((now-release+partial)/4f));
        if(now>=release+4){JABS.remove(p);return false;}
        if(fade<.015f)return false;
        var point=jab.point;
        var victim=p.level().getEntity(jab.target);
        if(jab.release<0&&victim instanceof net.minecraft.world.entity.LivingEntity e){
            var d=e.getPosition(partial).add(0,e.getBbHeight()*.55,0).subtract(p.getPosition(partial));
            double distance=d.length();
            if(distance<=6){
                float yaw=Mth.rotLerp(partial,p.yBodyRotO,p.yBodyRot);
                var forward=net.minecraft.world.phys.Vec3.directionFromRotation(0,yaw);
                var right=net.minecraft.world.phys.Vec3.directionFromRotation(0,yaw-90);
                var local=new org.joml.Vector3f((float)(d.dot(right)*16-body.x),
                    (float)((1.501-d.y)*16-body.y),(float)(-d.dot(forward)*16-body.z));
                new org.joml.Quaternionf().rotationZYX(body.zRot,body.yRot,body.xRot).invert().transform(local);
                point=new net.minecraft.world.phys.Vec3(local.x,local.y,local.z);
                JABS.put(p,new Jab(jab.target,jab.start,jab.release,point));
            }
        }
        if(point==null)return false;
        var start=new net.minecraft.world.phys.Vec3(base.x,base.y,base.z);
        double turn=point.x>=0?1:-1;
        var c1=start.add(8*turn,2,12);
        var c2=point.add(5*turn,2,7);
        // Crossfade the entire curve against where the freely moving tail would be.
        var idle=new net.minecraft.world.phys.Vec3[SEGMENTS+1];
        idle[0]=start;
        var rot=new org.joml.Quaternionf();
        for(int i=0;i<SEGMENTS;i++){
            var joint=joints[i];
            rot.mul(new org.joml.Quaternionf().rotationZYX(joint.zRot,joint.yRot,joint.xRot));
            var step=rot.transform(new org.joml.Vector3f(0,0,i==SEGMENTS-1?4.8f:2.83f));
            idle[i+1]=idle[i].add(step.x,step.y,step.z);
        }
        var last=start;
        org.joml.Quaternionf orientation=new org.joml.Quaternionf();
        for(int i=1;i<=12;i++){
            double t=i/12d,u=1-t,k=t*SEGMENTS;
            int index=Math.min((int)k,SEGMENTS-1);
            var free=idle[index].lerp(idle[index+1],k-index);
            var strike=start.scale(u*u*u).add(c1.scale(3*u*u*t)).add(c2.scale(3*u*t*t)).add(point.scale(t*t*t));
            var next=free.lerp(strike,fade);
            var step=next.subtract(last);
            float length=(float)step.length();
            if(length>.005f){
                orientation=new org.joml.Quaternionf().rotationTo(0,0,1,(float)(step.x/length),(float)(step.y/length),(float)(step.z/length));
                pose.pushPose();
                pose.translate(last.x/16,last.y/16,last.z/16);
                pose.mulPose(orientation);
                float width=1.22f-i*.035f;
                pose.scale(width,width,length);
                bar.render(pose,vertices,light,overlay);
                pose.popPose();
            }
            last=next;
        }
        pose.pushPose();
        pose.translate(last.x/16,last.y/16,last.z/16);
        pose.mulPose(orientation);
        tip.render(pose,vertices,light,overlay);
        pose.popPose();
        return true;
    }
    private static float smooth(float n){float t=Mth.clamp(n,0,1);return t*t*(3-2*t);}
}
