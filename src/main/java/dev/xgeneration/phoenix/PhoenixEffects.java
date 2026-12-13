package dev.xgeneration.phoenix;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.event.RenderLevelStageEvent;

import java.util.*;

/** View-only state keyed by actual server-selected entity IDs; no client target guessing or glowing flags. */
final class PhoenixEffects {
    record Field(Vec3 at,float radius,long start,long until){}
    record Tracked(LinkedHashSet<Integer> ids,long until){}
    static final Map<Integer,Field> fields=new LinkedHashMap<>();
    private static final Map<Integer,Tracked> frozen=new LinkedHashMap<>(),carried=new LinkedHashMap<>();
    static final Map<Integer,Long> shields=new LinkedHashMap<>();
    static final Set<Integer> renderedFrozen=new HashSet<>(), renderedCarried=new HashSet<>();
    static int sphereFrames;
    static final Map<Integer,Integer> looks=new HashMap<>();
    private static ClientLevel world;
    private static final RenderType EDGE=RenderType.entityTranslucentEmissive(
        XGeneration.id("textures/fx/phx_outline.png"),false);

    static <T> void store(Map<Integer,T> map,int id,T data){
        if(map.size()>=32&&!map.containsKey(id))map.remove(map.keySet().iterator().next());
        map.put(id,data);
    }
    static void tick(ClientLevel level){
        if(world!=level){
            world=level;looks.clear();fields.clear();frozen.clear();carried.clear();shields.clear();
            renderedFrozen.clear();renderedCarried.clear();sphereFrames=0;
        }
        if(level!=null){
            long now=level.getGameTime();
            fields.values().removeIf(f->now>=f.until);
            frozen.values().removeIf(f->now>=f.until);
            carried.values().removeIf(f->now>=f.until);
            shields.values().removeIf(f->now>=f);
        }
    }
    static void receive(PhoenixFx.Cue c){
        var level=Minecraft.getInstance().level;
        if(level==null||!level.dimension().location().equals(c.dim())||
            !PhoenixFx.finite(c.a())||!PhoenixFx.finite(c.b())||!Float.isFinite(c.size()))return;
        tick(level);
        var a=c.a();var b=c.b();var size=c.size();int id=c.entity();long now=level.getGameTime();
        switch(c.kind()){
            case SPACE -> {
                store(fields,id,new Field(a.add(0,.48,0),size+.5f,now,now+c.hold()));
                store(frozen,id,new Tracked(new LinkedHashSet<>(c.targets()),now+c.hold()));
            }
            case LOCK -> {var f=frozen.get(id);if(f!=null)f.ids.removeAll(c.targets());}
            case CONTROL -> store(carried,id,new Tracked(new LinkedHashSet<>(c.targets()),now+c.hold()));
            case VISUAL -> {if(c.hold()==0)looks.remove(id);else looks.put(id,c.hold());}
            case CONTROL_CLEAR -> carried.remove(id);
            case CLEAR -> {carried.remove(id);frozen.remove(id);fields.remove(id);shields.remove(id);PhoenixVolumes.clear(id);}
            case SHIELD -> store(shields,id,now+c.hold());
            case DESCENT -> PhoenixVolumes.show(level,PhoenixVolumes.Type.WINGS,id,a,b,1,c.hold());
            case FORM -> PhoenixVolumes.show(level,PhoenixVolumes.Type.TRANSFORM,id,a,b,1,22);
            case CHAIN -> PhoenixVolumes.show(level,PhoenixVolumes.Type.CHAIN,id,a,b,size,14);
            case FIRE -> PhoenixVolumes.show(level,PhoenixVolumes.Type.FIRE,id,a,b,size,14);
            case COLLAPSE -> PhoenixVolumes.show(level,PhoenixVolumes.Type.VORTEX,id,a,b,size,35);
            case STEP, THROW, IMPACT, ENMITY, REFLECT, INWARD -> PhoenixVolumes.show(level,
                switch(c.kind()){
                    case ENMITY -> PhoenixVolumes.Type.PSYCHIC;
                    case INWARD -> PhoenixVolumes.Type.PULL;
                    default -> PhoenixVolumes.Type.FORCE;
                },id,a,b,size,c.kind()==PhoenixFx.Kind.IMPACT?17:10);
            case REBIRTH -> PhoenixVolumes.show(level,PhoenixVolumes.Type.REBIRTH,id,a,b,size,26);
        }
    }

    static void outlines(RenderLevelStageEvent event,ClientLevel level,MultiBufferSource.BufferSource buf){
        renderedFrozen.clear();renderedCarried.clear();
        if(carried.isEmpty()&&frozen.isEmpty())return;
        var eye=event.getCamera().getPosition();float pt=event.getPartialTick();
        int pulse=(int)(21*Math.sin((level.getGameTime()+pt)*.19));
        var out=buf.getBuffer(EDGE);
        var carryIds=new HashSet<Integer>();
        for(var track:carried.values())carryIds.addAll(track.ids);
        var seen=new HashSet<Integer>();
        for(var track:frozen.values()){
            for(int id:track.ids){
                if(carryIds.contains(id)||!seen.add(id))continue;
                if(level.getEntity(id) instanceof Mob m&&visible(event,m,eye)){
                    int old=PhoenixSilhouette.drawn;
                    PhoenixSilhouette.renderFacets(out,221+pulse,b->capture(event,m,eye,pt,b));
                    if(PhoenixSilhouette.drawn>old)renderedFrozen.add(id);
                }
            }
        }
        seen.clear();
        for(var track:carried.values()){
            var blocks=new ArrayList<Display.BlockDisplay>();
            for(int id:track.ids){
                if(!seen.add(id))continue;
                var entity=level.getEntity(id);
                if(!visible(event,entity,eye))continue;
                if(entity instanceof Display.BlockDisplay block){blocks.add(block);continue;}
                if(entity instanceof Mob m){
                    int old=PhoenixSilhouette.drawn;
                    PhoenixSilhouette.renderFacets(out,234+pulse,b->capture(event,m,eye,pt,b));
                    if(PhoenixSilhouette.drawn>old)renderedCarried.add(id);
                }
            }
            if(!blocks.isEmpty()){
                int old=PhoenixSilhouette.drawn;
                PhoenixSilhouette.renderFacets(out,234+pulse,b->blocks.forEach(block->capture(event,block,eye,pt,b)));
                if(PhoenixSilhouette.drawn>old)blocks.forEach(block->renderedCarried.add(block.getId()));
            }
        }
        buf.endBatch(EDGE);
    }
    private static boolean visible(RenderLevelStageEvent e,Entity entity,Vec3 eye){
        if(entity==null||entity.isInvisible()||!entity.isAlive()||entity.distanceToSqr(eye)>180*180)return false;
        return e.getFrustum()==null||e.getFrustum().isVisible(entity.getBoundingBox().inflate(1));
    }
    private static <E extends Entity> void capture(RenderLevelStageEvent event,E e,Vec3 eye,float pt,MultiBufferSource sink){
        var dispatcher=Minecraft.getInstance().getEntityRenderDispatcher();
        var renderer=dispatcher.getRenderer(e);
        var d=e.getPosition(pt).subtract(eye).add(renderer.getRenderOffset(e,pt));
        PoseStack poses=event.getPoseStack();poses.pushPose();
        try{
            poses.translate(d.x,d.y,d.z);
            renderer.render(e,Mth.rotLerp(pt,e.yRotO,e.getYRot()),pt,poses,sink,0xF000F0);
        }finally{poses.popPose();}
    }
}
