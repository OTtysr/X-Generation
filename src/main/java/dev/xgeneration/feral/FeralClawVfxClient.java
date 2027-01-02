package dev.xgeneration.feral;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import dev.xgeneration.client.ShaderCompat;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
final class FeralClawVfxClient {
    private static final MultiBufferSource.BufferSource TRAILS = MultiBufferSource.immediate(new BufferBuilder(8192));
    private static final RenderType TRAIL=RenderType.entityTranslucent(XGeneration.id("textures/misc/feral_pixel.png"));
    private static final int SLASH_TICKS=8, RING_FADE=5, TURN_TICKS=FeralSpin.DURATION/FeralSpin.TURNS;
    private static final List<Slash> SLASHES=new ArrayList<>();
    private static final List<Ring> RINGS=new ArrayList<>();
    private static ClientLevel owner;

    private record Slash(Player player,Vec3 center,Vec3 side,Vec3 up,Vec3 forward,long start,boolean right,boolean beast,boolean fang) {}
    private static final class Ring {
        final Player player;
        final long start;
        final double bearing;
        final Vec3[] centers=new Vec3[FeralSpin.TURNS];
        Ring(Player player,long start){
            this.player=player;
            this.start=start;
            this.bearing=Math.toRadians(player.getYRot())+Math.PI/2;
        }
    }

    private FeralClawVfxClient(){}

    static void recovery(int owner,boolean waiting) {
        var p=Minecraft.getInstance().player;
        if(p!=null && p.getId()==owner)FangClawRecovery.receive(p,waiting);
    }

    private static ClientLevel level(){
        var level=Minecraft.getInstance().level;
        if(level!=owner){owner=level;SLASHES.clear();RINGS.clear();}
        return level;
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void attack(InputEvent.InteractionKeyMappingTriggered event){
        var mc=Minecraft.getInstance();
        var p=mc.player;
        if(!event.isAttack() || event.getHand()!=InteractionHand.MAIN_HAND || p==null ||
            !(FeralAbility.clawsOut(p)||FangCombat.canSlash(p)||dev.xgeneration.beast.Beast.usesBareSlash(p)) || !p.getOffhandItem().isEmpty() || p.isUsingItem() ||
            (mc.hitResult!=null && mc.hitResult.getType()==HitResult.Type.BLOCK))return;
        // Native entity clicks already enter Player.attack on the server. Only a real MISS needs
        // an intent to resolve contacts elsewhere in the claw arc. Beast's old visual path is unchanged.
        boolean nativeBeast=!FangCombat.canSlash(p)&&dev.xgeneration.beast.Beast.appearance(p)&&dev.xgeneration.beast.Beast.usesBareSlash(p);
        if(nativeBeast||mc.hitResult==null||mc.hitResult.getType()==HitResult.Type.MISS)FeralClawVfx.request();
    }

    static void slash(int id,float yaw,float pitch,boolean right,boolean running,boolean beast,boolean basic,boolean fang,boolean quadOrigin,float reach,float sweepReach){
        var level=level();
        if(level==null || !(level.getEntity(id) instanceof Player p))return;
        // Delayed Fang packets must not replay a claw-only action after retraction.
        if(fang && !FangCombat.canSlash(p))return;
        if(fang)FeralCombatClient.fangSwing(p,right,running,quadOrigin);
        else if(!beast)FeralCombatClient.basicSwing(p,right,running);
        else if(basic)dev.xgeneration.beast.BeastActionPose.startBasic(p,right,running);
        // Non-basic Beast trails already have their own pounce/combo action. A player
        // owning both powers must not accidentally switch those to a Fang claw pose.
        addSlash(level,p,yaw,pitch,right,running,beast,reach,fang,fang&&quadOrigin);
    }

    private static void addSlash(ClientLevel level,Player p,float yaw,float pitch,boolean right,boolean cross,boolean beast,float reach,boolean fang,boolean quad){
        int sign=right?1:-1;
        var forward=Vec3.directionFromRotation(quad?Mth.clamp(pitch,-18,24):Mth.clamp(pitch,-56,72),
            yaw+(cross?0:6f*sign));
        var side=forward.cross(new Vec3(0,1,0)).normalize();
        // The actual quad claw arc is below vanilla eye height. This is solely
        // the trail visual, not the server's damage origin or effective reach.
        var origin=quad?p.getEyePosition().add(0,-Math.min(.9,p.getEyeHeight()*.50),0):p.getEyePosition();
        var center=origin.add(forward.scale(quad?1.25:reach>0?Mth.clamp(reach,.80f,1.72f):cross?1.72+.012*sign:1.42))
            .add(side.scale((quad?.26:cross?.11:.34)*sign)).add(0,quad?-.10:cross?-.37:-.12,0);
        if(SLASHES.size()>=24)SLASHES.remove(0);
        var vertical=side.cross(forward).normalize();
        double roll=Math.toRadians((quad?58:cross?43:24)*sign);
        var tiltedSide=side.scale(Math.cos(roll)).subtract(vertical.scale(Math.sin(roll)));
        var tiltedUp=vertical.scale(Math.cos(roll)).add(side.scale(Math.sin(roll)));
        SLASHES.add(new Slash(p,center,tiltedSide,tiltedUp,forward,level.getGameTime(),right,beast,fang));
    }

    static void spin(int id){
        var level=level();
        if(level==null || !(level.getEntity(id) instanceof Player p))return;
        if(RINGS.size()>=12)RINGS.remove(0);
        RINGS.add(new Ring(p,level.getGameTime()));
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event){
        if(event.getStage()!=RenderLevelStageEvent.Stage.AFTER_PARTICLES || ShaderCompat.shadowPass())return;
        var level=level();
        if(level==null)return;
        long now=level.getGameTime();
        SLASHES.removeIf(s->now-s.start>=SLASH_TICKS ||
            s.fang && (s.player.isRemoved() || !FangCombat.canSlash(s.player)));
        RINGS.removeIf(r->r.player.isRemoved() || now-r.start>=FeralSpin.DURATION+RING_FADE ||
            !FeralAbility.clawsOut(r.player));
        if(SLASHES.isEmpty() && RINGS.isEmpty())return;

        var camera=event.getCamera().getPosition();
        var pose=event.getPoseStack();
        var buffers=TRAILS;
        var mesh=buffers.getBuffer(TRAIL);
        float partial=event.getPartialTick();
        pose.pushPose();
        try{
            pose.translate(-camera.x,-camera.y,-camera.z);
            var matrix=pose.last();
            for(var slash:SLASHES)slash(mesh,matrix,slash,(now-slash.start)+partial);
            for(var ring:RINGS)rings(mesh,matrix,ring,(now-ring.start)+partial,partial);
        }finally{pose.popPose();}
        buffers.endBatch(TRAIL);
    }

    private static void slash(VertexConsumer mesh,PoseStack.Pose matrix,Slash slash,float age){
        float progress=Mth.clamp((age+.65f)/2.8f,.12f,1f);
        float alpha=Mth.clamp((SLASH_TICKS-age)/4f,0f,1f);
        Vec3 normal=slash.forward.scale(-1);
        int rim=slash.beast?2:1;
        float width=slash.beast?.47f:1f;
        for(int blade=-rim;blade<=rim;blade++){
            for(int i=0;i<9;i++){
                double a=progress*i/9,b=progress*(i+1)/9;
                Vec3 p=slashPoint(slash,blade,a),q=slashPoint(slash,blade,b);
                float w1=(float)Math.sin(Math.PI*a),w2=(float)Math.sin(Math.PI*b);
                float edge1=(.004f+w1*.059f)*width,edge2=(.004f+w2*.059f)*width;
                ribbon(mesh,matrix,p,q,slash.side,normal,edge1,edge2,92,167,205,alpha*.49f);
                ribbon(mesh,matrix,p.add(normal.scale(.003)),q.add(normal.scale(.003)),slash.side,normal,
                    edge1*.50f,edge2*.50f,225,250,255,alpha*.96f);
            }
        }
    }

    private static Vec3 slashPoint(Slash slash,int blade,double t){
        double curve=(slash.right?1:-1)*(.32*(t-.46)*(t-.46)-.137*t);
        double height=(.57-t*1.23)*(1-.12*Math.abs(blade))+.043*blade;
        double scale=slash.beast?.32:1;
        double spacing=slash.beast?.071:.167;
        return slash.center.add(slash.side.scale(blade*spacing+curve*scale))
            .add(slash.forward.scale(.08*scale*Math.sin(t*Math.PI))).add(slash.up.scale(height*scale));
    }

    private static void rings(VertexConsumer mesh,PoseStack.Pose matrix,Ring ring,float age,float partial){
        var player=ring.player;
        var current=player.getPosition(partial).add(0,player.getBbHeight()*.52,0);
        for(int turn=0;turn<FeralSpin.TURNS;turn++){
            float local=age-turn*TURN_TICKS;
            if(local<0 || local>=TURN_TICKS+RING_FADE)continue;
            if(local<TURN_TICKS || ring.centers[turn]==null)ring.centers[turn]=current;
            var center=ring.centers[turn];
            float progress=Mth.clamp(local/TURN_TICKS,0f,1f);
            float fade=Mth.clamp(1f-Math.max(0f,local-TURN_TICKS)/RING_FADE,0f,1f);
            float pulse=(float)Math.sin(progress*Math.PI);
            if(local<TURN_TICKS){
                double phase=Math.toRadians(FeralSpin.spinDegrees((turn+progress)/FeralSpin.TURNS));
                double travel=phase-turn*Math.PI*2;
                float alpha=fade*Mth.clamp(local/.85f,0f,1f);
                for(int hand=0;hand<2;hand++)for(int blade=-1;blade<=1;blade++){
                    double radius=1.53+blade*.13+turn*.20+pulse*.22;
                    double tip=ring.bearing+phase+hand*Math.PI+blade*.065;
                    double arc=Math.min(travel,1.82+blade*.17+pulse*.67+turn*.14);
                    double y=center.y+blade*.078+turn*.072;
                    int steps=Math.max(2,(int)Math.ceil(arc*10));
                    for(int i=0;i<steps;i++){
                        float u=(float)i/steps,v=(float)(i+1)/steps;
                        double a=tip-arc+arc*u,b=tip-arc+arc*v;
                        float w1=bladeWidth(u),w2=bladeWidth(v);
                        float intensity=(float)Math.pow((u+v)*.5f,1.25)*alpha;
                        double ra=radius+.16*u*u, rb=radius+.16*v*v;
                        ringStrip(mesh,matrix,center,y,ra,rb,a,b,w1,w2,66,152,212,intensity*.69f);
                        ringStrip(mesh,matrix,center,y+.006,ra,rb,a,b,w1*.42f,w2*.42f,229,254,255,intensity*.95f);
                    }
                    if(blade>=0 && travel>.28){
                        // Fast, thin cuts farther outside the blades, with a short lag.
                        double a=tip-.83-blade*.22,b=tip-.19;
                        double outside=radius+.27+blade*.096;
                        ringStrip(mesh,matrix,center,y+.11,outside,outside+.24,a,b,.002f,.027f,
                            139,215,255,alpha*(.35f+.33f*pulse));
                    }
                }
            }else{
                // Faint expanding afterimage of the full path rather than a solid standing ring.
                double drift=(local-TURN_TICKS)*.075;
                for(int blade=-1;blade<=1;blade++){
                    double r=1.76+blade*.138+turn*.20+drift;
                    double y=center.y+blade*.062+turn*.072;
                    for(int i=0;i<48;i++){
                        double a=ring.bearing+i*Math.PI/24,b=a+Math.PI/24;
                        ringStrip(mesh,matrix,center,y,r,r,a,b,.014f,.014f,96,176,223,fade*fade*.32f);
                    }
                }
            }
        }
    }

    private static float bladeWidth(float t){
        // Very thin wake, broad cutting edge, pointed leading tip.
        return .005f+.13f*(float)Math.pow(t,1.3)*Math.min(1f,(1f-t)*10f);
    }

    private static final Vec3 UP=new Vec3(0,1,0);
    private static void ringStrip(VertexConsumer out,PoseStack.Pose mat,Vec3 c,double y,double ra,double rb,double a,double b,
                                  float aw,float bw,int r,int g,int bl,float alpha){
        var va=new Vec3(Math.cos(a),0,Math.sin(a));
        var vb=new Vec3(Math.cos(b),0,Math.sin(b));
        var center=new Vec3(c.x,y,c.z);
        quad(out,mat,center.add(va.scale(ra-aw)),center.add(va.scale(ra+aw)),
            center.add(vb.scale(rb+bw)),center.add(vb.scale(rb-bw)),UP,r,g,bl,alpha);
    }

    private static void ribbon(VertexConsumer out,PoseStack.Pose mat,Vec3 a,Vec3 b,Vec3 across,Vec3 normal,
                               float aw,float bw,int r,int g,int bl,float alpha){
        quad(out,mat,a.subtract(across.scale(aw)),a.add(across.scale(aw)),
            b.add(across.scale(bw)),b.subtract(across.scale(bw)),normal,r,g,bl,alpha);
    }

    private static void quad(VertexConsumer out,PoseStack.Pose mat,Vec3 a,Vec3 b,Vec3 c,Vec3 d,
                             Vec3 normal,int r,int g,int bl,float alpha){
        int opacity=Mth.clamp(Math.round(alpha*255),0,255);
        if(opacity==0)return;
        for(var v:new Vec3[]{a,b,c,d}){
            out.vertex(mat.pose(),(float)v.x,(float)v.y,(float)v.z).color(r,g,bl,opacity).uv(.5f,.5f)
                .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LightTexture.FULL_BRIGHT)
                .normal(mat.normal(),(float)normal.x,(float)normal.y,(float)normal.z).endVertex();
        }
    }
}