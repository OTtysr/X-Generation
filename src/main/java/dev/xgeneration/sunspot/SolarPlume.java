package dev.xgeneration.sunspot;

import com.lowdragmc.photon.client.gameobject.emitter.data.EmissionSetting;
import com.lowdragmc.photon.client.gameobject.emitter.data.RendererSetting;
import com.lowdragmc.photon.client.gameobject.emitter.data.material.BlendMode;
import com.lowdragmc.photon.client.gameobject.emitter.data.material.TextureMaterial;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.Constant;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.NumberFunction3;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.color.Gradient;
import com.lowdragmc.photon.client.gameobject.emitter.particle.ParticleConfig;
import com.lowdragmc.photon.client.gameobject.emitter.particle.ParticleEmitter;
import com.mojang.blaze3d.platform.GlStateManager;
import java.util.List;
import java.util.WeakHashMap;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.entity.LivingEntity;
import org.joml.Vector3f;

/** One continuous volume per hand. Photon adds only drifting embers. */
@Mod.EventBusSubscriber(modid="xgeneration",value=Dist.CLIENT)
public final class SolarPlume {
    private static final ResourceLocation SPARK=ResourceLocation.tryParse("photon:textures/particle/kila_tail.png");
    private static final BufferBuilder BUFFER=new BufferBuilder(262144);
    private static final BufferBuilder GLOW=new BufferBuilder(131072);
    private static final WeakHashMap<AbstractClientPlayer,Jet[]> JETS=new WeakHashMap<>();
    private record Jet(int tick,float focus,double length,SolarFire.JetAim aim){}
    private static double side(int slot){return slot==0?-.32:.32;}

    static void emit(AbstractClientPlayer player,float focus,int hands,SolarFire.JetAim left,SolarFire.JetAim right){
        Vec3 eye=player.getEyePosition();
        var camera=Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        if(camera.distanceToSqr(eye)>64*64)return;
        Jet[] jets=JETS.computeIfAbsent(player,k->new Jet[2]);
        for(int slot=0;slot<jets.length;slot++){
            if((hands&(1<<slot))==0)continue;
            var aim=slot==0?left:right;
            if(aim==null)continue;
            Vec3 look=aim.direction();
            var hit=player.level().clip(new net.minecraft.world.level.ClipContext(eye,
                    eye.add(look.scale(SolarFire.range(focus))),net.minecraft.world.level.ClipContext.Block.COLLIDER,
                    net.minecraft.world.level.ClipContext.Fluid.NONE,player));
            double length=eye.distanceTo(hit.getLocation());
            jets[slot]=new Jet(player.tickCount,focus,length,aim);
            if(length>=1 && (player.tickCount&1)==0)
                embers(player,eye,look,SolarAim.rayRight(look,player.getYRot()),focus,length);
        }
    }

    private static void embers(AbstractClientPlayer player,Vec3 eye,Vec3 look,Vec3 right,float focus,double length){
        Vec3 center=eye.add(look.scale(length*.68));
        Vec3 up=right.cross(look);
        double width=.1+length*.68*SolarFire.spread(focus);
        int amount=3;
        var emitter=new ParticleEmitter();
        var c=emitter.config;
        c.setDuration(2);
        c.setLooping(false);
        c.setSimulationSpace(ParticleConfig.Space.World);
        c.setMaxParticles(amount+1);
        c.setStartLifetime(new Constant(9));
        c.setStartSpeed(new Constant(1));
        c.setStartSize(new NumberFunction3(1,1,1));
        c.emission.setEmissionRate(new Constant(0));
        var burst=new EmissionSetting.Burst();
        burst.time=0;
        burst.setCount(new Constant(amount));
        burst.cycles=1;
        burst.probability=1;
        c.emission.setBursts(List.of(burst));
        c.shape.setShape((particle,owner,pos,rotation,scale)->{
            var rng=particle.getRandomSource();
            double angle=rng.nextDouble()*Math.PI*2;
            Vec3 normal=right.scale(Math.cos(angle)).add(up.scale(Math.sin(angle)));
            particle.setLocalPos(normal.scale(width*(.75+.4*rng.nextDouble())).toVector3f(),true);
            particle.setInternalVelocity(normal.scale(.045).add(look.scale(.12)).add(0,.065,0).toVector3f());
            particle.setInitialScale(new Vector3f(.012f+rng.nextFloat()*.028f));
        });
        c.lights.setEnable(true);
        c.renderer.setBloomEffect(false);
        c.renderer.setLayer(RendererSetting.Layer.Translucent);
        c.material.setMaterial(new TextureMaterial(SPARK));
        c.material.setCull(false);
        c.material.setDepthTest(true);
        c.material.setDepthMask(false);
        var blend=c.material.getBlendMode();
        blend.setEnableBlend(true);
        blend.setSrcColorFactor(GlStateManager.SourceFactor.SRC_ALPHA);
        blend.setDstColorFactor(GlStateManager.DestFactor.ONE);
        blend.setBlendFunc(BlendMode.BlendFuc.ADD);
        c.colorOverLifetime.setEnable(true);
        c.colorOverLifetime.setColor(colors(0xedfff3c9,0xc8ffaf62,0x80bc4b22,0x00602d1d));
        emitter.emmit(()->player.level(),center.toVector3f(),null,null);
    }

    @SubscribeEvent public static void render(RenderLevelStageEvent e){
        if(e.getStage()!=RenderLevelStageEvent.Stage.AFTER_PARTICLES)return;
        var mc=Minecraft.getInstance();
        JETS.entrySet().removeIf(entry->{
            var player=entry.getKey();
            if(player.level()!=mc.level || player.isRemoved())return true;
            var jets=entry.getValue();
            for(int i=0;i<jets.length;i++){
                if(jets[i]!=null && player.tickCount-jets[i].tick()>12)jets[i]=null;
            }
            return jets[0]==null && jets[1]==null;
        });
        if(mc.level==null || (JETS.isEmpty() && !PalmThrustClient.hasGrants()))return;
        // Soft flame edges need the full alpha range without entity shader cutoffs.
        var out=BUFFER;
        out.begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_COLOR);
        GLOW.begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_COLOR);
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        try {
            boolean firstPerson=mc.options.getCameraType().isFirstPerson();
            Vec3 camera=e.getCamera().getPosition();
            Matrix4f matrix=e.getPoseStack().last().pose();
            Matrix4f viewProjection=new Matrix4f(e.getProjectionMatrix()).mul(matrix);
            Matrix4f inverse=firstPerson?new Matrix4f(viewProjection).invert():null;
            Matrix4f inverseWorld=new Matrix4f(matrix).invert();
            if(PalmThrustClient.hasGrants())for(var player:mc.level.players()){
                PalmThrust thrust=PalmThrustClient.current(player);
                if(!thrust.active() || player.distanceToSqr(camera)>64*64 || player.isInvisible())continue;
                float pt=e.getPartialTick();
                boolean local=firstPerson && mc.getCameraEntity()==player;
                Vec3 eye=player.getEyePosition(pt).subtract(camera);
                Vec3 right=SolarAim.screenRight(player.getViewYRot(pt));
                for(int slot=0;slot<2;slot++){
                    if(!thrust.uses(slot))continue;
                    Vec3 axis=thrust.exhaust(player,slot,pt);
                    Vec3 hand=local?null:SolarFireClient.modelPalm(player,slot,inverseWorld,pt,eye);
                    if(hand!=null)axis=SolarFireClient.modelExhaust(player,slot,inverseWorld);
                    if(hand==null)hand=eye.add(right.scale(side(slot))).add(0,local?-.28:-.31,0)
                            .add(local?player.getViewVector(pt).scale(.51):axis.scale(.57));
                    if(local){
                        Vec3 palm=SolarFireClient.worldPalm(player,slot,viewProjection,inverse,hand,player.tickCount);
                        if(palm!=null)hand=palm;
                    }
                    double power=thrust.focus()/255.0;
                    Vec3 start=camera.add(hand);
                    Vec3 end=clip(player,start,start.add(axis.scale(1.35+power*1.65))).getLocation();
                    // Exhaust reuses the fire material, never the damaging stream or its target locks.
                    draw(out,matrix.transformPosition(hand.toVector3f()),
                            matrix.transformPosition(end.subtract(camera).toVector3f()),
                            matrix.transformDirection(SolarAim.rayRight(axis,player.getViewYRot(pt)).toVector3f()),
                            new Jet(player.tickCount,(float)(.48+.46*power),start.distanceTo(end),null),
                            player.tickCount+pt,local,slot==0?41:87);
                }
            }
            for(var entry:JETS.entrySet()){
                var p=entry.getKey();
                var jets=entry.getValue();
                float pt=e.getPartialTick();
                Vec3 eye=p.getEyePosition(pt).subtract(camera);
                Vec3 right=SolarAim.screenRight(p.getViewYRot(pt));
                boolean local=firstPerson && mc.player==p && mc.getCameraEntity()==p;
                for(int slot=0;slot<jets.length;slot++){
                    var jet=jets[slot];
                    if(jet==null || jet.length<.68 || PalmThrustClient.current(p).uses(slot))continue;
                    boolean fresh=p.tickCount-jet.tick<=2;
                    Vec3 direction=fresh?SolarFireClient.shownDirection(p,slot,pt,jet.aim):jet.aim.direction();
                    Vec3 hand=eye.add(right.scale(side(slot))).add(direction.scale(.66)).add(0,-.23,0);
                    if(local){
                        Vec3 depthReference=eye.add(p.getViewVector(pt).scale(.58)).add(0,-.23,0);
                        Vec3 palm=SolarFireClient.worldPalm(p,slot,viewProjection,inverse,depthReference,jet.tick);
                        if(palm!=null)hand=palm;
                        else if(jet.aim.manualSlope()<.83f)continue;
                        // At a full side shot the hand itself can leave the item pass. The
                        // off-camera world emitter still exists and uses the same lateral ray.
                        if(clip(p,camera,camera.add(hand)).getType()!=HitResult.Type.MISS)continue;
                    }else{
                        Vec3 palm=SolarFireClient.modelPalm(p,slot,inverseWorld,pt,eye);
                        if(palm!=null)hand=palm;
                    }
                    Vec3 axis=direction;
                    if(fresh){
                        Vec3 guide=null;
                        if(local && jet.aim.manualSlope()>=0){
                            // The hand pass and world use different projections. Guide the local
                            // palm's visual jet toward the HUD ring at the original ray depth.
                            guide=SolarFireClient.manualRingInWorld(slot,viewProjection,inverse,
                                    eye.add(direction.scale(jet.length)));
                        }else{
                            Vec3 shown=SolarFireClient.shownTarget(p,slot,jet.aim.target(),pt);
                            if(shown!=null)guide=shown.subtract(camera);
                        }
                        if(guide!=null){
                            Vec3 toTarget=guide.subtract(hand);
                            if(toTarget.dot(direction)>.03)axis=toTarget.normalize();
                        }
                    }
                    // Preserve the simulation ray's reach and still clip the rendered jet from its palm.
                    double remaining=jet.length-hand.subtract(eye).dot(direction);
                    double projection=axis.dot(direction);
                    if(remaining<=.03 || projection<=.08)continue;
                    Vec3 end=hand.add(axis.scale(remaining/projection));
                    Vec3 handWorld=camera.add(hand);
                    var stop=clip(p,handWorld,camera.add(end));
                    if(stop.getType()!=HitResult.Type.MISS)end=stop.getLocation().subtract(camera);
                    Vector3f a=matrix.transformPosition(hand.toVector3f());
                    Vector3f b=matrix.transformPosition(end.toVector3f());
                    draw(out,a,b,matrix.transformDirection(SolarAim.rayRight(axis,p.getViewYRot(pt)).toVector3f()),
                            jet,p.tickCount+pt,local,slot==0?137:0);
                }
            }
            out.setQuadSorting(VertexSorting.DISTANCE_TO_ORIGIN);
            var batch=out.endOrDiscardIfEmpty();
            if(batch!=null)BufferUploader.drawWithShader(batch);
            // A soft additive pass accents the hot core; smoke remains in the alpha pass.
            var halo=GLOW.endOrDiscardIfEmpty();
            if(halo!=null){
                RenderSystem.blendFuncSeparate(GlStateManager.SourceFactor.SRC_ALPHA,
                        GlStateManager.DestFactor.ONE,GlStateManager.SourceFactor.ZERO,GlStateManager.DestFactor.ONE);
                BufferUploader.drawWithShader(halo);
            }
        } finally {
            RenderSystem.defaultBlendFunc();
            RenderSystem.enableCull();
            RenderSystem.depthMask(true);
            RenderSystem.disableBlend();
        }
    }

    private static HitResult clip(AbstractClientPlayer p,Vec3 from,Vec3 to){
        return p.level().clip(new ClipContext(from,to,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p));
    }

    // A train of separate hot parcels, not any continuous cone or cylindrical surface.
    // Each parcel has its own swept, twisting lobes. Crossed open sheets give depth
    // without closing the visible gaps between tongues.
    private static final float BIRTH_STEP=1.25f;
    private static final float FLAME_WIDTH=2.35f;
    private static final float FLAME_SPREAD=1.55f;
    private static final int TRAIL=12, STATIONS=10, PLANES=3;
    private static final float[] ACROSS={-1,-.57f,0,.57f,1};
    private static final float[] EDGE={0,.45f,1,.45f,0};
    private static final int[] TEMPERATURE={0x6f1d0b,0xbd3609,0xf36616,0xffa635,0xffe39a,0xffffdd};

    private static float unit(int seed){
        int x=seed*0x9e3779b9;
        x=(x^(x>>>16))*0x7feb352d;
        x=(x^(x>>>15))*0x846ca68b;
        return ((x^(x>>>16))&0xffff)/65535f;
    }
    private static float smooth(float x){x=Mth.clamp(x,0,1);return x*x*(3-2*x);}

    private static void draw(VertexConsumer out,Vector3f a,Vector3f b,Vector3f right,
                             Jet jet,float time,boolean first,int phase){
        Vector3f axis=new Vector3f(b).sub(a);
        float length=axis.length();
        if(length<.001f)return;
        axis.normalize();
        Vector3f up=new Vector3f(right).cross(axis).normalize();
        axis.cross(up,right).normalize();
        float spread=(float)SolarFire.spread(jet.focus);
        float lastEmit=Math.min(time,jet.tick+1f);
        int latest=Mth.floor(lastEmit/BIRTH_STEP);
        float nozzle=Math.min(.64f,length*.15f);
        if(time-jet.tick<2 && nozzle>.02f){
            // Short white-hot licks give the jet a source, never a full-length beam.
            for(int i=0;i<3;i++){
                float angle=time*.43f+i*2.39996f;
                ribbon(GLOW,a,axis,right,up,0,nozzle*(.74f+.22f*Mth.sin(angle)),angle,
                        .011f,(.046f+i*.008f)*1.70f,.02f,.87f,.08f,first?63:86,1,false);
            }
        }
        nearField(out,a,axis,right,up,length,spread,time,jet.tick,first);
        for(int j=0;j<TRAIL;j++){
            int birth=latest-j;
            int seed=birth*91+phase;
            float age=(time-birth*BIRTH_STEP)/(8.4f+3.2f*unit(seed+1));
            if(age<0 || age>=1)continue;
            float progress=age*(1.14f-.14f*age);
            float d=length*progress;
            float fade=smooth(age/.1f)*smooth((1-age)/.26f);
            float angle=birth*2.3999632f+(unit(seed+2)-.5f)*1.8f;
            float fan=.08f+(float)Math.sqrt(progress)*(.12f+spread*d*.57f);
            float reach=Math.min(length-d,length*(.1f+.14f*unit(seed+3))+.19f);
            if(reach<.04f)continue;
            float offset=FLAME_SPREAD*fan*(.26f+.99f*unit(seed+4));
            float width=FLAME_WIDTH*(fan*(.27f+.23f*unit(seed+5))+.045f);
            float bend=(.44f+unit(seed+6)*1.65f)*(birth%2==0?1:-1);
            float lift=1.28f*(length*.047f*progress*progress+fan*.18f);
            float heat=.88f-.47f*progress+.10f*unit(seed+7);
            float alpha=fade*(first?163:194);
            ribbon(out,a,axis,right,up,d,reach,angle,offset,width,lift,bend,.19f,alpha,heat,false);
            // Split a tongue part-way along. It curls outward and extinguishes separately.
            if(j>0 && unit(seed+8)>.13f){
                float forkAt=d+reach*.21f;
                float forkReach=Math.min(length-forkAt,reach*(.55f+.32f*unit(seed+9)));
                ribbon(out,a,axis,right,up,forkAt,forkReach,
                        angle+bend*.35f,offset+width*.53f,width*.69f,lift*1.38f,-bend*1.25f,.91f,
                        alpha*.73f,heat-.15f,false);
            }
            if(age<.68f){
                ribbon(GLOW,a,axis,right,up,d,reach*.77f,angle,offset,width*.60f,lift,bend,.19f,
                        alpha*.26f,heat+.13f,false);
            }
            if(age>.39f && j%2==0){
                // Smoke hangs above and behind the burnt parcel, never wraps the whole stream.
                float smokeFade=smooth((age-.39f)/.27f)*fade;
                ribbon(out,a,axis,right,up,d,reach*.73f,angle+.32f,offset*.74f,
                        width*2.02f,lift*2.4f+.14f,-bend*.64f,.45f,smokeFade*(first?28:43),.34f,true);
            }
        }
    }

    // Layer a denser clutch of individual flame tongues only near the hand.
    // Their visible reach is capped independently of the unchanged rear train.
    private static void nearField(VertexConsumer out,Vector3f a,Vector3f axis,Vector3f right,Vector3f up,
                                  float length,float spread,float time,int lastTick,boolean first){
        float zone=Math.min(3.15f,length*.49f);
        float residual=1-smooth((time-lastTick-1f)/3f);
        if(zone<.035f || residual<=0)return;
        float strength=Mth.clamp(zone/.9f,0,1);
        float clock=Math.min(time,lastTick+1f)*.68f;
        for(int i=0;i<7;i++){
            float cycle=clock+i*.618034f;
            int round=Mth.floor(cycle);
            float age=cycle-round;
            int seed=round*113+i*71;
            float d=zone*(.012f+.58f*age);
            float reach=Math.min(zone-d,zone*(.30f+.31f*unit(seed+21)));
            float flare=smooth(age/.14f)*smooth((1-age)/.21f);
            float angle=i*2.39996f+unit(seed+22)*1.35f+(age-.5f)*.80f;
            float offset=(.045f+zone*(.036f+.18f*spread))*(.58f+age*.70f);
            float width=(.17f+zone*(.048f+.24f*spread))*(.72f+.43f*unit(seed+23))*strength;
            float bend=(.48f+unit(seed+25)*.85f)*(i%2==0?1:-1);
            float heat=.80f-.19f*age+.12f*unit(seed+27);
            float alpha=residual*flare*(first?101:126);
            ribbon(out,a,axis,right,up,d,reach,angle,offset,width,.04f+age*.10f,
                    bend,.21f,alpha,heat,false);
            if((i&1)==0){
                ribbon(GLOW,a,axis,right,up,d,reach*.74f,angle,offset,width*.50f,.04f+age*.10f,
                        bend,.21f,alpha*.32f,heat+.11f,false);
            }
        }
    }

    private static void ribbon(VertexConsumer out,Vector3f a,Vector3f axis,Vector3f right,Vector3f up,
                               float d,float reach,float angle,float offset,float width,float lift,float bend,
                               float twist,float alpha,float heat,boolean smoke){
        if(alpha<1 || reach<=.015f)return;
        float[][] rows=new float[2][ACROSS.length*4];
        int[][] cols=new int[2][ACROSS.length];
        for(int plane=0;plane<PLANES;plane++){
            float baseAngle=angle+plane*Mth.PI/PLANES;
            for(int i=0;i<=STATIONS;i++){
                int r=i&1,pr=r^1;
                float t=(float)i/STATIONS;
                float arc=angle+bend*t*t;
                float spread=offset*(.62f+.72f*t);
                float wave=width*.47f*Mth.sin(t*Mth.PI*1.38f+twist)*t;
                float x=spread*Mth.cos(arc)+wave*Mth.cos(angle+1.57f);
                float y=spread*Mth.sin(arc)+wave*Mth.sin(angle+1.57f)+lift*(.54f+.85f*t*t);
                float dist=d+reach*t;
                float cx=a.x+axis.x*dist+right.x*x+up.x*y;
                float cy=a.y+axis.y*dist+right.y*x+up.y*y;
                float cz=a.z+axis.z*dist+right.z*x+up.z*y;
                float roll=baseAngle+(bend+twist)*t;
                float edgeX=Mth.cos(roll),edgeY=Mth.sin(roll);
                float shape=(.40f+.60f*Mth.sin(t*Mth.PI))*(1-.78f*t*t);
                float w=width*shape;
                float tail=smooth(t/.21f)*smooth((1-t)/.30f);
                for(int k=0;k<ACROSS.length;k++){
                    int n=k*4;
                    float pix=w*ACROSS[k];
                    rows[r][n]=cx+pix*(right.x*edgeX+up.x*edgeY);
                    rows[r][n+1]=cy+pix*(right.y*edgeX+up.y*edgeY);
                    rows[r][n+2]=cz+pix*(right.z*edgeX+up.z*edgeY);
                    rows[r][n+3]=alpha*EDGE[k]*tail*(plane==0?.93f:.71f);
                    float hot=heat-.33f*t-.30f*Math.abs(ACROSS[k]);
                    cols[r][k]=smoke?mix(0x302720,0x6d594c,.2f+.47f*t+EDGE[k]*.15f):temperature(hot);
                }
                if(i>0)for(int k=0;k+1<ACROSS.length;k++){
                    vertex(out,rows[pr],k,cols[pr][k]);
                    vertex(out,rows[pr],k+1,cols[pr][k+1]);
                    vertex(out,rows[r],k+1,cols[r][k+1]);
                    vertex(out,rows[r],k,cols[r][k]);
                }
            }
        }
    }

    private static int temperature(float heat){
        float at=Mth.clamp(heat,0,1)*(TEMPERATURE.length-1);
        int index=Math.min(Mth.floor(at),TEMPERATURE.length-2);
        return mix(TEMPERATURE[index],TEMPERATURE[index+1],at-index);
    }
    private static int mix(int a,int b,float t){
        int r=Math.round(Mth.lerp(t,(a>>16)&255,(b>>16)&255));
        int g=Math.round(Mth.lerp(t,(a>>8)&255,(b>>8)&255));
        int bl=Math.round(Mth.lerp(t,a&255,b&255));
        return (r<<16)|(g<<8)|bl;
    }

    private static void vertex(VertexConsumer out,float[] row,int k,int color){
        int n=k*4;
        out.vertex(row[n],row[n+1],row[n+2])
                .color(color>>16&255,color>>8&255,color&255,(int)row[n+3]).endVertex();
    }

    private static Gradient colors(int... values){
        var g=new Gradient();
        var curve=g.getGradientColor();
        curve.getAP().clear();
        curve.getRP().clear();
        curve.getGP().clear();
        curve.getBP().clear();
        for(int i=0;i<values.length;i++){
            float t=(float)i/(values.length-1);
            int v=values[i];
            curve.addAlpha(t,(v>>>24)/255f);
            curve.addRGB(t,((v>>>16)&255)/255f,((v>>>8)&255)/255f,(v&255)/255f);
        }
        return g;
    }
}
