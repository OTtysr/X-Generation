package dev.xgeneration.magneto.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import dev.xgeneration.magneto.MagneticPlatformCell;
import dev.xgeneration.magneto.MagnetoBlockControlSync;
import dev.xgeneration.magneto.MagnetoBlockControlSync.Frame;
import dev.xgeneration.magneto.MagnetoBlockControlSync.Kind;
import dev.xgeneration.magneto.MagnetoBlockControlSync.Part;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.RenderTypeHelper;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.client.model.data.ModelData;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Draws the actual block models. This renderer never spawns entities or edits the client level. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class MagnetoBlockControlClient {
    @Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
    public static final class Platforms {
        @SubscribeEvent public static void register(net.minecraftforge.client.event.EntityRenderersEvent.RegisterRenderers e){
            e.registerEntityRenderer(MagneticPlatformCell.TYPE.get(),net.minecraft.client.renderer.entity.NoopRenderer::new);
        }
    }
    @SubscribeEvent public static void mine(TickEvent.ClientTickEvent e){
        if(e.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();
        if(mc.player==null || mc.screen!=null || !mc.isWindowActive() || !mc.options.keyAttack.isDown()
            || mc.player.isSpectator() || holdingLocal())return;
        if(mc.hitResult instanceof net.minecraft.world.phys.EntityHitResult hit && hit.getEntity() instanceof MagneticPlatformCell cell
            && cell.owner()!=mc.player.getId()){
            MagnetoBlockControlSync.mine(cell.getId());
            if(!mc.player.swinging)mc.player.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
        }
    }
    private record Key(UUID owner,UUID group){}
    private static final class Piece {
        final BlockState state;
        final boolean natural,opaque;
        boolean enclosed;
        Vec3 offset,from,to,drawn;
        double at=0,duration=1,s0=0,s1=1;
        int remaining,capacity,stage=-1;
        Piece(Part part,Vec3 start,Vec3 target,Vec3 offset,double now,double dt){
            this.state=part.state();this.opaque=state.canOcclude()&&state.isSolidRender(world,part.origin());this.natural=dev.xgeneration.magneto.MagnetoNaturalMass.capacity(state)>0;
            quality(part.remaining(),part.capacity());this.offset=offset;from=start;to=target;at=now;duration=dt;
        }
        void quality(int left,int cap){
            remaining=left;capacity=cap;
            float dep=cap>1?(cap-left)/(cap-1f):0;
            stage=natural?dev.xgeneration.magneto.MagneticMassCracks.naturalStageFor(dep):dev.xgeneration.magneto.MagneticMassCracks.stageFor(dep);
        }
        // Monotone Hermite on the LAST real swept segment. Do not project a loose block ahead through a wall.
        double t(double now){return Mth.clamp((now-at)/duration,0d,1d);}
        Vec3 position(double now){
            double t=t(now),u=t*t,v=u*t;
            return from.lerp(to,Mth.clamp(-2*v+3*u+(v-2*u+t)*s0+(v-u)*s1,0d,1d));
        }
        Vec3 velocity(double now){
            if(now>at+duration+.03)return Vec3.ZERO;
            double t=t(now);
            return to.subtract(from).scale((6*t*(1-t)+(3*t*t-4*t+1)*s0+(3*t*t-2*t)*s1)/duration);
        }
        void update(Vec3 target,double now,double span,double cadence){
            if(to.distanceToSqr(target)<1e-10)return;
            Vec3 start=position(now),v=velocity(now),axis=target.subtract(start);
            double length=axis.length();axis=length>1e-6?axis.scale(1/length):Vec3.ZERO;
            double old=Math.max(length,1e-6);
            double in=Mth.clamp(v.dot(axis)*span/old,0d,2d);
            double out=Mth.clamp(target.subtract(to).dot(axis)*span/(old*cadence),0d,2d);
            double scale=in+out>3?3/(in+out):1;
            from=start;to=target;at=now;duration=span;s0=in*scale;s1=out*scale;
        }
    }
    private static final class Group {
        final int entity;
        final Map<BlockPos,Piece> pieces=new LinkedHashMap<>();
        boolean flight; long seen; double lastUpdate,drawTime=Double.NEGATIVE_INFINITY,cadence=1;
        Group(int entity){this.entity=entity;}
    }
    private static final Map<Key,Group> GROUPS=new HashMap<>();
    private static final MultiBufferSource.BufferSource MODELS=MultiBufferSource.immediate(new BufferBuilder(32768));
    private record Crack(BlockPos origin,Vec3 center,BlockState state,int stage){}
    private static final MultiBufferSource.BufferSource CRACKS=MultiBufferSource.immediate(new BufferBuilder(16384));
    private static final MultiBufferSource.BufferSource LINES=MultiBufferSource.immediate(new BufferBuilder(4096));
    private static ClientLevel world;
    private static int selected,impactBudget,shatterBudget;
    private static long shatterTick=Long.MIN_VALUE;
    private record Edge(BlockPos start,int axis){}
    private record Line(BlockPos start,int axis,int length){}
    private static boolean spherePreview;
    private static int lastDrawnEdgeCount;
    private static List<Line> outlineEdges=List.of();
    private static Key charging;
    private static int chargeTicks;
    private static double chargeStamp;
    private static long previewTick,lastImpactTick=Long.MIN_VALUE;
    private static List<BlockPos> outline=List.of();
    private static void attach(ClientLevel level){if(world!=level){world=level;shakePower=0;GROUPS.clear();charging=null;hidePreview();lastImpactTick=shatterTick=Long.MIN_VALUE;}}
    public static boolean isHolding(Player p){
        if(p==null||p.level()!=world)return false;
        for(var e:GROUPS.entrySet())if(!e.getValue().flight&&e.getValue().entity==p.getId()&&e.getKey().owner.equals(p.getUUID()))return true;
        return false;
    }
    public static boolean holdingLocal(){return isHolding(Minecraft.getInstance().player);}
    public static void hidePreview(){selected=0;outline=List.of();outlineEdges=List.of();lastDrawnEdgeCount=0;}
    public static int visibleCount(Player p){if(p==null||p.level()!=world)return 0;int n=0;for(var e:GROUPS.entrySet())if(e.getValue().entity==p.getId()&&e.getKey().owner.equals(p.getUUID()))n+=e.getValue().pieces.size();return n;}
    private static Piece ownedPiece(Player owner,BlockPos source){
        if(owner==null||world!=owner.level())return null;
        for(var kv:GROUPS.entrySet()){
            var g=kv.getValue();if(g.entity!=owner.getId()||!kv.getKey().owner.equals(owner.getUUID()))continue;
            var piece=g.pieces.get(source);if(piece!=null)return piece;
        }
        return null;
    }
    public static int crackStage(Player owner,BlockPos source){var p=ownedPiece(owner,source);return p==null?-1:p.stage;}
    public static Vec3 drawnCenter(Player owner,BlockPos source){var p=ownedPiece(owner,source);return p==null?null:p.drawn;}
    public static void accept(Frame f){
        var mc=Minecraft.getInstance();var level=mc.level;attach(level);
        if(level==null||mc.player==null||!level.dimension().location().equals(f.dimension()))return;
        var actor=level.getEntity(f.entity());
        // Initial tracking can arrive immediately before vanilla's spawn. Postpone drawing until UUID also matches.
        if(actor!=null&&(!(actor instanceof Player)||!actor.getUUID().equals(f.owner())))return;
        var key=new Key(f.owner(),f.group());long tick=level.getGameTime();
        if(f.kind()==Kind.END){GROUPS.remove(key);if(key.equals(charging))charging=null;return;}
        if(f.kind()==Kind.SLAM){
            if(actor==mc.player)shake(mc,.35f+.052f*f.selected());
            return;
        }
        if(f.kind()==Kind.CHARGE){
            if(f.entity()!=mc.player.getId()||!f.owner().equals(mc.player.getUUID()))return;
            if(f.selected()<0){if(key.equals(charging))charging=null;}
            else{charging=key;chargeTicks=f.selected();chargeStamp=tick+Mth.clamp(mc.getFrameTime(),0f,1f);}
            return;
        }
        if(f.kind()==Kind.PREVIEW){
            if(f.entity()!=mc.player.getId()||!f.owner().equals(mc.player.getUUID()))return;
            selected=f.selected();spherePreview=f.flight();if(!outline.equals(f.outline())){outline=f.outline();outlineEdges=boundary(outline);}previewTick=tick;return;
        }
        if(f.kind()==Kind.QUALITY){
            var g=GROUPS.get(key);
            if(g==null||g.entity!=f.entity())return;
            for(var q:f.wear()){var piece=g.pieces.get(q.origin());if(piece!=null)piece.quality(q.remaining(),q.capacity());}
            g.seen=tick;return;
        }
        if(f.kind()==Kind.SHATTER){
            var g=GROUPS.get(key);int visible=(int)f.parts().stream().filter(x->mc.player.distanceToSqr(x.center())<64*64).count();
            for(var part:f.parts()){
                var removed=g==null?null:g.pieces.remove(part.origin());
                if(actor==null||visible==0||mc.player.distanceToSqr(part.center())>=64*64)continue;
                Vec3 incoming=removed==null?Vec3.ZERO:removed.to.subtract(removed.from).normalize();
                shatter(level,part,incoming,tick,visible);
            }
            if(g!=null&&g.pieces.isEmpty()){GROUPS.remove(key);if(key.equals(charging))charging=null;}
            else if(g!=null)markEnclosed(g);
            return;
        }
        if(f.kind()==Kind.HIT){
            if(actor==mc.player && !f.parts().isEmpty()){
                var group=GROUPS.get(key);
                int count=group==null?1:group.pieces.size();
                float distance=(float)mc.player.position().distanceTo(f.anchor());
                shake(mc,(.85f+Math.min(1.35f,.15f*(float)Math.sqrt(count)))*Math.max(0,1-distance/56f));
            }
            if(actor!=null&&!f.parts().isEmpty()&&mc.player.distanceToSqr(f.anchor())<64*64)impact(level,f.parts().get(0),tick);
            return;
        }
        double now=tick+Mth.clamp(mc.getFrameTime(),0f,1f);
        var g=GROUPS.get(key);
        if(g==null||g.entity!=f.entity()){
            if(f.kind()==Kind.MOVE||GROUPS.size()>=128)return;
            g=new Group(f.entity());g.lastUpdate=now-1;GROUPS.put(key,g);
        }
        now=Math.max(now,g.drawTime);
        double dt=Mth.clamp(now-g.lastUpdate,1d,4d);
        g.cadence=.55*g.cadence+.45*dt;
        double span=Mth.clamp(g.cadence+.22,1.15d,4.22d);
        g.seen=tick;g.flight=f.flight();g.lastUpdate=now;
        if(f.flight()&&key.equals(charging))charging=null;
        if(f.kind()==Kind.MOVE){
            for(var pc:g.pieces.values())pc.update(f.anchor().add(pc.offset),now,span,dt);
        }else{
            var keep=new HashSet<BlockPos>();
            for(var part:f.parts()){
                var at=part.origin();keep.add(at);Vec3 target=part.center(),off=target.subtract(f.anchor());
                var pc=g.pieces.get(at);
                if(pc==null||pc.state!=part.state()){
                    // Ease out of the terrain only on a real pickup, never on a join/heartbeat.
                    var start=f.kind()==Kind.LIFT?Vec3.atCenterOf(at):target;
                    g.pieces.put(at,new Piece(part,start,target,off,now,2));
                }else{pc.offset=off;if(pc.remaining!=part.remaining()||pc.capacity!=part.capacity())pc.quality(part.remaining(),part.capacity());pc.update(target,now,span,dt);}
            }
            g.pieces.keySet().retainAll(keep);markEnclosed(g);
        }
        if(!f.flight()&&f.owner().equals(mc.player.getUUID()))hidePreview();
    }
    /** Gravity and terrain collision come from vanilla's terrain-chip particles, never from replicated entities. */
    private static void shatter(ClientLevel level,Part part,Vec3 incoming,long tick,int visible){
        var mc=Minecraft.getInstance();var mode=mc.options.particles().get();
        if(tick!=shatterTick){shatterTick=tick;shatterBudget=mode==net.minecraft.client.ParticleStatus.MINIMAL?24:mode==net.minecraft.client.ParticleStatus.DECREASED?60:110;}
        int cap=mode==net.minecraft.client.ParticleStatus.MINIMAL?24:mode==net.minecraft.client.ParticleStatus.DECREASED?60:110;
        int n=Math.min(shatterBudget,Math.max(1,Math.min(13,cap/Math.max(1,visible))));
        shatterBudget-=n;var r=level.random;var p=part.center();
        var mat=new BlockParticleOption(ParticleTypes.BLOCK,part.state()).setPos(part.origin());
        for(int i=0;i<n;i++){
            var ray=new Vec3(r.nextDouble()-.5,r.nextDouble()-.28,r.nextDouble()-.5).normalize();
            double w=.07+.16*r.nextDouble();var v=ray.scale(w).add(incoming.scale(.04+.09*r.nextDouble())).add(0,.045,0);
            var at=p.add(ray.scale(.08+.24*r.nextDouble()));
            var chip=mc.particleEngine.createParticle(mat,at.x,at.y,at.z,0,0,0);
            if(chip!=null){chip.setParticleSpeed(v.x,v.y,v.z);chip.scale(i%3==0?1.55f:.85f);
                chip.setLifetime(13+r.nextInt(12));}
        }
    }
    /** In a solid 7-wide cube, 125 enclosed models (and their crack decals) never reach the surface.
     * Only optimize faces whose neighbor is a still-aligned full, occluding block. Transparent modded
     * materials don't mask their neighbors. Source membership, physics and hits still include every cell. */
    private static void markEnclosed(Group g){
        for(var entry:g.pieces.entrySet()){
            var own=entry.getValue();own.enclosed=true;
            for(var dir:net.minecraft.core.Direction.values()){
                var n=g.pieces.get(entry.getKey().relative(dir));
                if(n==null||!n.opaque||n.offset.distanceToSqr(own.offset.add(dir.getStepX(),dir.getStepY(),dir.getStepZ()))>.000004){
                    own.enclosed=false;break;}
            }
        }
    }
    /** Retain only actual exposed edges of the server-selected cells, not a grid of 49 overlapping boxes.
     * Four cells can meet along an axis edge; adjacent pairs are flat/coplanar and need no edge.
     * Diagonal pairs touch only at that edge and both still need a silhouette. */
    private static List<Line> boundary(List<BlockPos> cells){
        if(cells.isEmpty())return List.of();
        // Small bounded flood-fill: a cavity sealed completely within the selection is not an external contour.
        int x0=Integer.MAX_VALUE,y0=x0,z0=x0,x1=Integer.MIN_VALUE,y1=x1,z1=x1;
        for(var p:cells){x0=Math.min(x0,p.getX());x1=Math.max(x1,p.getX());y0=Math.min(y0,p.getY());y1=Math.max(y1,p.getY());z0=Math.min(z0,p.getZ());z1=Math.max(z1,p.getZ());}
        var solid=new HashSet<>(cells);
        if(x1-x0<=6&&y1-y0<=6&&z1-z0<=6){
            var visited=new HashSet<BlockPos>();var pending=new ArrayDeque<BlockPos>();var start=new BlockPos(x0-1,y0-1,z0-1);
            visited.add(start);pending.add(start);
            while(!pending.isEmpty()){
                var p=pending.removeFirst();for(var d:net.minecraft.core.Direction.values()){
                    var q=p.relative(d);if(q.getX()<x0-1||q.getX()>x1+1||q.getY()<y0-1||q.getY()>y1+1||q.getZ()<z0-1||q.getZ()>z1+1||solid.contains(q))continue;
                    if(visited.add(q))pending.add(q);
                }
            }
            for(int x=x0;x<=x1;x++)for(int y=y0;y<=y1;y++)for(int z=z0;z<=z1;z++){var p=new BlockPos(x,y,z);if(!visited.contains(p))solid.add(p);}
        }
        var masks=new HashMap<Edge,Integer>();
        for(var pos:solid)for(int axis=0;axis<3;axis++)for(int a=0;a<2;a++)for(int b=0;b<2;b++){
            var from=axis==0?pos.offset(0,a,b):axis==1?pos.offset(a,0,b):pos.offset(a,b,0);
            var edge=new Edge(from,axis);int quad=1<<(a*2+b);
            masks.merge(edge,quad,(x,y)->x|y);
        }
        var contour=new HashSet<Edge>();masks.forEach((edge,mask)->{int n=Integer.bitCount(mask);if(n==1||n==3||mask==6||mask==9)contour.add(edge);});
        // Merge uninterrupted collinear unit edges. A complete cube, whatever its width, emits only twelve lines.
        var merged=new ArrayList<Line>();for(var e:contour){
            int x=e.axis==0?1:0,y=e.axis==1?1:0,z=e.axis==2?1:0;
            if(contour.contains(new Edge(e.start.offset(-x,-y,-z),e.axis)))continue;
            int run=1;while(contour.contains(new Edge(e.start.offset(run*x,run*y,run*z),e.axis)))run++;
            merged.add(new Line(e.start,e.axis,run));
        }
        return List.copyOf(merged);
    }
    private static double shakeStart;
    private static float shakePower;
    static void shake(Minecraft mc,float power){
        if(mc.level==null || power<=0)return;
        shakeStart=mc.level.getGameTime()+mc.getFrameTime();
        shakePower=power;
    }
    @SubscribeEvent public static void camera(net.minecraftforge.client.event.ViewportEvent.ComputeCameraAngles e){
        var mc=Minecraft.getInstance();
        if(shakePower==0 || world==null || world!=mc.level || mc.player==null || e.getCamera().getEntity()!=mc.player)return;
        double age=world.getGameTime()+e.getPartialTick()-shakeStart;
        if(age<0 || age>=6){shakePower=0;return;}
        float fade=1-(float)age/6;
        float strength=shakePower*fade*fade*mc.options.damageTiltStrength().get().floatValue();
        e.setPitch(e.getPitch()-strength*(float)Math.cos(age*2.4));
        e.setRoll(e.getRoll()+strength*.48f*(float)Math.sin(age*3.1));
    }
    private static void impact(ClientLevel level,Part part,long tick){
        if(lastImpactTick!=tick){lastImpactTick=tick;impactBudget=0;}
        if(impactBudget++>=2)return;
        var r=level.random;var p=part.center();var fx=new BlockParticleOption(ParticleTypes.BLOCK,part.state()).setPos(part.origin());
        for(int i=0;i<9;i++){double a=r.nextDouble()*2*Math.PI,s=.045+r.nextDouble()*.15;
            level.addParticle(fx,p.x+(r.nextDouble()-.5)*.23,p.y+(r.nextDouble()-.5)*.19,p.z+(r.nextDouble()-.5)*.23,
                Math.cos(a)*s,.04+r.nextDouble()*.12,Math.sin(a)*s);}
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e){
        if(e.phase!=TickEvent.Phase.END)return;var mc=Minecraft.getInstance();attach(mc.level);
        if(world==null)return;long t=world.getGameTime();
        GROUPS.entrySet().removeIf(k->{var ent=world.getEntity(k.getValue().entity);return t-k.getValue().seen>28||t<k.getValue().seen
            ||ent!=null&&(!(ent instanceof Player)||!ent.getUUID().equals(k.getKey().owner));});
        if(charging!=null&&(!GROUPS.containsKey(charging)||mc.player==null||mc.screen!=null||!mc.isWindowActive()))charging=null;
        if(t-previewTick>17||mc.player==null||mc.screen!=null)hidePreview();
    }
    private static boolean selecting(Minecraft mc){
        return selected>0&&mc.player!=null&&mc.screen==null&&!mc.options.hideGui&&mc.isWindowActive()&&MagnetoInterceptInput.holdingBankSlot(mc);
    }
    public static List<BlockPos> previewOrigins(Player owner){return owner!=null&&owner==Minecraft.getInstance().player&&owner.level()==world?outline:List.of();}
    public static boolean previewVisible(Player owner){var mc=Minecraft.getInstance();return owner!=null&&owner==mc.player&&selecting(mc);}
    public static int lastDrawnOutlineEdges(){return lastDrawnEdgeCount;}
    /** Measurable local mirror of the authorized server grip: -1 = no active charge; no damage authority. */
    public static float chargeFraction(float partial){
        if(charging==null||world==null)return -1;
        var g=GROUPS.get(charging);
        if(g==null||g.flight||!isHolding(Minecraft.getInstance().player))return -1;
        if(chargeTicks>=40)return 1;
        double elapsed=Mth.clamp(world.getGameTime()+Mth.clamp(partial,0f,1f)-chargeStamp,0d,4d);
        return (float)Math.min(.999,(chargeTicks+elapsed)/40.);
    }
    public static boolean showChargeRing(){
        var mc=Minecraft.getInstance();
        return mc.player!=null&&mc.screen==null&&!mc.options.hideGui&&mc.isWindowActive()&&chargeFraction(0)>=0;
    }
    @SubscribeEvent public static void chargeRing(RenderGuiOverlayEvent.Post e){
        if(e.getOverlay()!=VanillaGuiOverlay.CROSSHAIR.type()||!showChargeRing())return;
        var gui=e.getGuiGraphics();float progress=chargeFraction(e.getPartialTick());
        // Vanilla centers the sight using integer half-width/height even on odd window dimensions.
        int cx=e.getWindow().getGuiScaledWidth()/2,cy=e.getWindow().getGuiScaledHeight()/2;
        var buf=gui.bufferSource().getBuffer(RenderType.gui());var matrix=gui.pose().last().pose();
        for(int i=0;i<4;i++){
            double start=i/4d+.006,end=(i+1)/4d-.006;
            arc(buf,matrix,cx,cy,start,end,11f,13.4f,0xcc33273b);
            arc(buf,matrix,cx,cy,start,end,11.6f,12.8f,0x99765b82);
            if(progress>start)arc(buf,matrix,cx,cy,start,Math.min(end,progress),11.35f,13.1f,progress>=1?0xfff9ddff:0xffdfa3f5);
        }
        gui.flush();
    }
    private static void arc(VertexConsumer out,org.joml.Matrix4f mat,int cx,int cy,double start,double end,float inner,float outer,int color){
        if(end<=start)return;
        int pieces=Math.max(1,(int)Math.ceil((end-start)*96));
        for(int i=0;i<pieces;i++){
            double a=2*Math.PI*(start+(end-start)*i/pieces)-Math.PI/2;
            double b=2*Math.PI*(start+(end-start)*(i+1)/pieces)-Math.PI/2;
            vertex(out,mat,cx,cy,a,outer,color);vertex(out,mat,cx,cy,a,inner,color);
            vertex(out,mat,cx,cy,b,inner,color);vertex(out,mat,cx,cy,b,outer,color);
        }
    }
    private static void vertex(VertexConsumer v,org.joml.Matrix4f mat,int x,int y,double a,float r,int color){
        v.vertex(mat,x+(float)Math.cos(a)*r,y+(float)Math.sin(a)*r,0).color(color).endVertex();
    }
    @SubscribeEvent public static void selectionCount(RenderGuiOverlayEvent.Post event){
        if(event.getOverlay()!=VanillaGuiOverlay.HOTBAR.type())return;var mc=Minecraft.getInstance();
        if(!selecting(mc))return;
        // Only visible in the selection gesture. First number = actually eligible now; second = chosen maximum.
        int width=MagnetoBlockControlSync.previewWidth(selected,spherePreview);
        if(width<=0)return;
        var name=net.minecraft.network.chat.Component.translatable("xgeneration.magneto.block_control.preview."+(spherePreview?"sphere":"cube")).getString();
        var str=name+" "+(spherePreview?"\u2300"+width:width+"\u00d7"+width+"\u00d7"+width)+"  "+outline.size()+"/"+selected;
        int x=event.getWindow().getGuiScaledWidth()/2+8,y=event.getWindow().getGuiScaledHeight()/2+6;
        event.getGuiGraphics().drawString(mc.font,str,x,y,outline.isEmpty()?0xffa3a0aa:0xffe6c5f1,true);
    }
    @SubscribeEvent public static void draw(RenderLevelStageEvent e){
        if(e.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES)return;
        lastDrawnEdgeCount=0;if(world==null)return;
        var mc=Minecraft.getInstance();if(mc.level!=world||mc.player==null)return;
        boolean preview=selecting(mc)&&!outline.isEmpty();
        if(GROUPS.isEmpty()&&!preview)return;
        var eye=e.getCamera().getPosition();var pose=e.getPoseStack();var renderer=mc.getBlockRenderer();
        double now=world.getGameTime()+Mth.clamp(e.getPartialTick(),0f,1f);
        var random=RandomSource.create(0L);boolean drew=false;var decals=new ArrayList<Crack>();
        for(var entry:GROUPS.entrySet()){
            var g=entry.getValue();var entity=world.getEntity(g.entity);
            if(!(entity instanceof Player)||!entity.getUUID().equals(entry.getKey().owner))continue;
            g.drawTime=Math.max(g.drawTime,now);
            for(var part:g.pieces.entrySet()){
                var pc=part.getValue();if(pc.enclosed)continue;var p=pc.position(g.drawTime);
                if(eye.distanceToSqr(p)>128*128)continue;
                var sample=BlockPos.containing(p);
                if(!world.hasChunkAt(sample)||!e.getFrustum().isVisible(new AABB(p.x-.55,p.y-.55,p.z-.55,p.x+.55,p.y+.55,p.z+.55)))continue;
                if(pc.state.getRenderShape()!=RenderShape.MODEL)continue;
                pc.drawn=p;
                int stage=pc.stage;
                if(mc.hitResult instanceof net.minecraft.world.phys.EntityHitResult hit && hit.getEntity() instanceof MagneticPlatformCell cell
                    && cell.owner()==entity.getId() && cell.source().equals(part.getKey()))stage=Math.max(stage,cell.stage());
                if(stage>=0&&eye.distanceToSqr(p)<96*96)decals.add(new Crack(part.getKey(),p,pc.state,stage));
                pose.pushPose();pose.translate(p.x-eye.x-.5,p.y-eye.y-.5,p.z-eye.z-.5);
                try{
                    // Falling-block pipeline: preserves modded models, multilayer materials and biome tint;
                    // position drives world lighting, source drives vanilla's deterministic model variant.
                    var model=renderer.getBlockModel(pc.state);
                    long seed=pc.state.getSeed(part.getKey());random.setSeed(seed);
                    for(var layer:model.getRenderTypes(pc.state,random,ModelData.EMPTY)){
                        random.setSeed(seed);pose.pushPose();
                        try{renderer.getModelRenderer().tesselateBlock(world,model,pc.state,sample,pose,
                            MODELS.getBuffer(RenderTypeHelper.getMovingBlockRenderType(layer)),false,random,seed,OverlayTexture.NO_OVERLAY,ModelData.EMPTY,layer);
                            drew=true;
                        }finally{pose.popPose();}
                    }
                }finally{pose.popPose();}
            }
        }
        if(drew)MODELS.endBatch();
        // The vanilla multiply/depth-offset decal must follow the opaque/translucent base flush.
        // Use the same model layers, position, seed and lighting sample as that moving piece. No painted cube shell.
        if(!decals.isEmpty()){
            decals.sort(Comparator.comparingInt(Crack::stage));
            try{for(var c:decals){
                var sample=BlockPos.containing(c.center);var type=net.minecraft.client.resources.model.ModelBakery.DESTROY_TYPES.get(c.stage);
                long seed=c.state.getSeed(c.origin);var model=renderer.getBlockModel(c.state);random.setSeed(seed);
                pose.pushPose();
                try{
                    pose.translate(c.center.x-eye.x-.5,c.center.y-eye.y-.5,c.center.z-eye.z-.5);
                    var base=pose.last();var decal=new com.mojang.blaze3d.vertex.SheetedDecalTextureGenerator(CRACKS.getBuffer(type),base.pose(),base.normal(),1f);
                    for(var layer:model.getRenderTypes(c.state,random,ModelData.EMPTY)){
                        random.setSeed(seed);pose.pushPose();
                        try{renderer.getModelRenderer().tesselateBlock(world,model,c.state,sample,pose,decal,
                            false,random,seed,OverlayTexture.NO_OVERLAY,ModelData.EMPTY,layer);}
                        finally{pose.popPose();}
                    }
                }finally{pose.popPose();}
            }}finally{CRACKS.endBatch();}
        }
        if(preview){
            VertexConsumer lines=LINES.getBuffer(RenderType.lines());
            var entry=pose.last();for(var edge:outlineEdges){
                var pos=edge.start;var point=Vec3.atLowerCornerOf(pos);
                if(point.distanceToSqr(eye)>64*64)continue;
                // Lift the line a fraction toward the camera so it never flickers against the selected face.
                var p=point.add(eye.subtract(point).normalize().scale(.003)).subtract(eye);
                int dx=edge.axis==0?1:0,dy=edge.axis==1?1:0,dz=edge.axis==2?1:0;
                lastDrawnEdgeCount++;
                lines.vertex(entry.pose(),(float)p.x,(float)p.y,(float)p.z).color(236,221,254,242).normal(entry.normal(),dx,dy,dz).endVertex();
                lines.vertex(entry.pose(),(float)p.x+dx*edge.length,(float)p.y+dy*edge.length,(float)p.z+dz*edge.length).color(250,242,255,247).normal(entry.normal(),dx,dy,dz).endVertex();
            }
            LINES.endBatch();
        }
    }
    private MagnetoBlockControlClient(){}
}