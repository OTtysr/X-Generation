package dev.xgeneration.storm;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** A travelling storm funnel, tied to the rendered caster rather than left at the cast point. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class StormAvatarFx {
    private static final double HEIGHT=20, WIDTH=10.65, DOWN_REACH=17;
    private static final int LEASE=28, DISSOLVE=9, MAX_EYES=12, MAX_NEAR_EYES=4;
    private static final RenderType DUST=RenderType.entityTranslucent(
            XGeneration.id("textures/vfx/storm_avatar_dust.png"),false);
    private static final MultiBufferSource.BufferSource BUFFERS=MultiBufferSource.immediate(new BufferBuilder(65536));
    private static final int[] DUST_GRAYS={0x969696,0xa6a6a6,0xb8b8b8,0x858585,0x929292};
    private static final Map<Integer,Eye> EYES=new HashMap<>();
    private static WeakReference<ClientLevel> world=new WeakReference<>(null);
    private static int lastMeshPanels,lastDustPanels;

    private static final class Eye {
        final long start;
        Vec3 anchor;
        long pulse, expires, stop=Long.MIN_VALUE, sampledAt=Long.MIN_VALUE;
        double ground, previousGround, sampleX, sampleZ;
        boolean groundedTip;
        Eye(long now,Vec3 anchor) { start=pulse=now; this.anchor=anchor; }

        double footing(ClientLevel level,Vec3 center,Entity cameraEntity,float partial) {
            long now=level.getGameTime();
            double dx=center.x-sampleX,dz=center.z-sampleZ;
            if(sampledAt==Long.MIN_VALUE || (now!=sampledAt && (now-sampledAt>=4 || dx*dx+dz*dz>.38))) {
                // Trace downward only. The smoke does not dig, land on vehicles, or stand on water.
                Vec3 top=center.add(0,.27,0),low=center.add(0,-DOWN_REACH,0);
                var hit=level.clip(new ClipContext(top,low,ClipContext.Block.COLLIDER,
                        ClipContext.Fluid.NONE,cameraEntity));
                groundedTip=hit.getType()==HitResult.Type.BLOCK;
                double newY=groundedTip ? Math.min(center.y,hit.getLocation().y) : center.y;
                previousGround=sampledAt==Long.MIN_VALUE ? newY : ground;
                ground=newY;
                sampleX=center.x; sampleZ=center.z; sampledAt=now;
            }
            double blend=smooth((now-sampledAt+partial)/2);
            return Math.min(center.y,previousGround+(ground-previousGround)*blend);
        }
    }

    private StormAvatarFx() {}

    static void accept(StormInfusionFx.Cue cue) {
        var kind=cue.kind();
        if(kind!=StormInfusionFx.Kind.AVATAR_START && kind!=StormInfusionFx.Kind.AVATAR_PULSE
                && kind!=StormInfusionFx.Kind.AVATAR_END)return;
        ClientLevel level=Minecraft.getInstance().level;
        useLevel(level);
        if(level==null || !StormInfusionFx.finite(cue.a()))return;
        long now=level.getGameTime();
        EYES.entrySet().removeIf(e->e.getValue().expires<=now);
        int id=cue.entity();
        Eye eye=EYES.get(id);
        if(kind==StormInfusionFx.Kind.AVATAR_END) {
            if(eye==null || eye.stop!=Long.MIN_VALUE)return;
            eye.stop=now;
            eye.expires=now+DISSOLVE;
        } else {
            if(kind==StormInfusionFx.Kind.AVATAR_START || eye==null || eye.stop!=Long.MIN_VALUE) {
                if(eye==null && EYES.size()>=MAX_EYES)return;
                eye=new Eye(now,cue.a());
                EYES.put(id,eye);
            }
            eye.pulse=now;
            eye.expires=now+LEASE;
        }
        eye.anchor=cue.a();
    }

    private static void useLevel(ClientLevel level) {
        if(world.get()==level)return;
        EYES.clear();
        world=new WeakReference<>(level);
    }

    static int lastPanels() { return lastMeshPanels+lastDustPanels; }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        var stage=event.getStage();
        if(stage!=RenderLevelStageEvent.Stage.AFTER_PARTICLES && stage!=RenderLevelStageEvent.Stage.AFTER_WEATHER)return;
        var mc=Minecraft.getInstance();
        ClientLevel level=mc.level;
        useLevel(level);
        if(level==null || mc.player==null || StormInfusionVisuals.isShadowPass())return;
        float partial=event.getPartialTick();
        boolean afterClouds=StormRechargeCloud.cover(partial)>0;
        if(afterClouds!=(stage==RenderLevelStageEvent.Stage.AFTER_WEATHER))return;
        lastMeshPanels=lastDustPanels=0;
        long nowTick=level.getGameTime();
        EYES.entrySet().removeIf(e->e.getValue().expires<=nowTick);
        if(EYES.isEmpty())return;

        // Match the Forge cloud path: at AFTER_WEATHER global ModelView already includes camera pose.
        var pose=afterClouds ? new PoseStack().last() : event.getPoseStack().last();
        Vec3 camera=event.getCamera().getPosition();
        int drawn=0;
        for(var entry:EYES.entrySet()) {
            if(drawn>=MAX_NEAR_EYES)break;
            int id=entry.getKey();
            Eye eye=entry.getValue();
            Vec3 center=eye.anchor;
            Entity query=mc.player;
            if(eye.stop==Long.MIN_VALUE && level.getEntity(id) instanceof Player caster
                    && caster.isAlive() && !caster.isRemoved()) {
                Vec3 live=caster.getPosition(partial);
                if(StormInfusionFx.finite(live))center=live;
                query=caster;
            }
            double range=center.distanceTo(camera);
            if(range>102 || !level.hasChunkAt(BlockPos.containing(center)))continue;

            double ground=eye.footing(level,center,query,partial);
            Vec3 base=new Vec3(center.x,ground+.04,center.z);
            double now=nowTick+partial, age=now-eye.start;
            double visibility=smooth((age+1)/8)
                    *smooth((eye.expires-now)/(eye.stop==Long.MIN_VALUE?6:DISSOLVE));
            if(visibility<.012)continue;
            double height=(HEIGHT+Math.min(10,center.y-ground))*(.40+.60*smooth((age+1)/12));
            double radius=WIDTH*(.65+.35*smooth((age+1)/12));
            if(eye.stop!=Long.MIN_VALUE)radius*=.83+.17*visibility;
            double bell=Math.max(0,Math.min(1,(camera.y-base.y)/height));
            double cameraR=Math.hypot(camera.x-base.x,camera.z-base.z);
            double estimatedR=.42+radius*Math.pow(bell,1.06);
            boolean inHeight=camera.y>=base.y-.45 && camera.y<=base.y+height+.45;
            double inside=inHeight ? smooth((estimatedR+1.45-cameraR)/1.92) : 0;
            // Looking from inside keeps the eye readable even with a shader's deeper smoke color.
            boolean ownFirstPerson=mc.player.getId()==id && mc.options.getCameraType().isFirstPerson();
            double view=1-(ownFirstPerson?.85:.76)*inside;
            double phase=age+(id&63)*7.31;

            lastMeshPanels+=StormAvatarWeatherMesh.draw(pose,camera,base,height,radius,phase,(float)(visibility*view));
            if(eye.groundedTip && range<74)
                lastDustPanels+=dust(pose,camera,base,age,phase,range,id,visibility,view,now-eye.pulse);
            drawn++;
        }
    }

    private static int dust(PoseStack.Pose pose,Vec3 camera,Vec3 base,double age,double phase,
                            double range,int id,double visibility,double view,double pulseAge) {
        int density=range<30?30:range<53?18:9;
        int drawn=0;
        VertexConsumer out=BUFFERS.getBuffer(DUST);
        try {
            for(int i=0;i<density;i++) {
                int seed=id*19341+i*17669;
                double life=wrap(age*(.021+.012*noise(seed+1))+noise(seed+2));
                double arc=phase*(.148-.029*life)+i*2.399963+life*.93;
                double radius=.70+noise(seed+4)*2.09+life*(1.24+noise(seed+5)*1.98);
                double height=.15+.18*noise(seed+6)+life*life*(.80+noise(seed+7)*1.74);
                double u=Math.cos(arc),v=Math.sin(arc);
                Vec3 point=base.add(u*radius,height,v*radius);
                double proximity=smooth((point.distanceTo(camera)-.65)/1.9);
                if(proximity<.015)continue;
                double envelope=Math.pow(Math.sin(Math.PI*life),.58);
                double pulseLift=Math.max(0,1-pulseAge/8);
                double alpha=visibility*proximity*view*envelope*(.27+.07*pulseLift);
                double width=.54+noise(seed+8)*.88+life*.72;
                double tall=.26+noise(seed+9)*.42+life*.17;
                int rgb=DUST_GRAYS[i%DUST_GRAYS.length];
                Vec3 tangent=new Vec3(-v,0,u).scale(width*.84);
                Vec3 lower=point.add(0,-tall*.48,0),upper=point.add(u*.17,tall*.72,v*.17);
                quad(out,pose,camera,lower.subtract(tangent),lower.add(tangent),upper.add(tangent.scale(.73)),
                        upper.subtract(tangent.scale(.66)),rgb,(float)alpha);
                drawn++;
                if(range<30 && i%5==0) {
                    Vec3 radial=new Vec3(u,0,v).scale(width*.67);
                    quad(out,pose,camera,lower.subtract(radial),lower.add(radial),
                            upper.add(radial.scale(.75)),upper.subtract(radial.scale(.71)),
                            rgb,(float)(alpha*.64));
                    drawn++;
                }
            }
        } finally {
            BUFFERS.endBatch(DUST);
        }
        return drawn;
    }

    private static void quad(VertexConsumer out,PoseStack.Pose pose,Vec3 camera,
                             Vec3 a,Vec3 b,Vec3 c,Vec3 d,int rgb,float alpha) {
        int opa=Math.max(0,Math.min(255,Math.round(alpha*255)));
        if(opa<3)return;
        vertex(out,pose,a.subtract(camera),0,1,rgb,opa);
        vertex(out,pose,b.subtract(camera),1,1,rgb,opa);
        vertex(out,pose,c.subtract(camera),1,0,rgb,(int)(opa*.82));
        vertex(out,pose,d.subtract(camera),0,0,rgb,(int)(opa*.82));
    }

    private static void vertex(VertexConsumer out,PoseStack.Pose pose,Vec3 r,float u,float v,int rgb,int alpha) {
        out.vertex(pose.pose(),(float)r.x,(float)r.y,(float)r.z)
                .color((rgb>>16)&255,(rgb>>8)&255,rgb&255,alpha).uv(u,v)
                .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LightTexture.FULL_BRIGHT)
                .normal(pose.normal(),0,1,0).endVertex();
    }

    private static double wrap(double n) { return n-Math.floor(n); }

    private static double noise(int n) {
        n^=n>>>16;
        n*=0x7feb352d;
        n^=n>>>15;
        n*=0x846ca68b;
        n^=n>>>16;
        return Integer.toUnsignedLong(n)*0x1.0p-32;
    }

    private static double smooth(double n) {
        n=Math.max(0,Math.min(1,n));
        return n*n*(3-2*n);
    }
}
