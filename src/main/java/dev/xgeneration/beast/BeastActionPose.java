package dev.xgeneration.beast;

import com.mojang.math.Axis;
import dev.xgeneration.XGeneration;
import dev.xgeneration.feral.WolverineHandRenderScope;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class BeastActionPose {
    private BeastActionPose(){}
    private static final class Action {
        final long time;
        final boolean sweep;
        float landing=-1;
        boolean struck;
        final float aimY;
        Action(long time,boolean sweep,float aimY){this.time=time;this.sweep=sweep;this.aimY=aimY;}
    }
        private static final Map<Player,Action> ACTIVE=new WeakHashMap<>();
    private static final Map<Player,Long> POUNCE_INPUT_WINDOW=new WeakHashMap<>();

    static boolean canQueuePounce(Player p){
        return p.level().getGameTime()<POUNCE_INPUT_WINDOW.getOrDefault(p,Long.MIN_VALUE);
    }
    private record Basic(long start,boolean right,boolean running){}
    private static final Map<Player,Basic> BASIC=new WeakHashMap<>();
    public record BasicFrame(HumanoidArm arm,float weight,float travel,boolean running){}

    public static void startBasic(Player p,boolean right,boolean running){
        BASIC.put(p,new Basic(p.level().getGameTime(),right,running));
    }

    public static BasicFrame basicFrame(Player p,float partial){
        var swing=BASIC.get(p);
        if(swing==null)return null;
        float age=p.level().getGameTime()-swing.start+partial;
        int length=swing.running?7:8;
        if(age>=length||!Beast.usesBareSlash(p)||dev.xgeneration.feral.FeralTraversalClient.wallVisual(p)){
            BASIC.remove(p);return null;
        }
        return new BasicFrame(swing.right?HumanoidArm.RIGHT:HumanoidArm.LEFT,
            ease((age+.2f)/1.25f)*ease((length-age)/4.25f),
            swing.running?ease((age-.65f)/3.05f):ease(age/3.6f),swing.running);
    }
    public record Frame(float weight,float lean,float twist,float left,float right,float leftReach,float rightReach,float stretch,boolean combo){}

    public static void start(Entity entity,long time,boolean sweep,float aimY){
        if(entity instanceof Player p){
            BASIC.remove(p);
            long local=p.level().getGameTime();
            if(sweep)POUNCE_INPUT_WINDOW.remove(p);else POUNCE_INPUT_WINDOW.put(p,local+60);
            ACTIVE.put(p,new Action(Math.min(local,Math.max(time,local-2)),sweep,Mth.clamp(aimY,-1,1)));
        }
    }

    public static long wallCatchToken(Player p){
        var a=ACTIVE.get(p);
        if(a==null||a.sweep||a.struck)return Long.MIN_VALUE;
        long age=p.level().getGameTime()-a.time;
        return age>=3&&age<=44&&(a.landing<0||age<=a.landing+4)?a.time:Long.MIN_VALUE;
    }

    public static void finish(Entity entity,boolean hit){
        if(!(entity instanceof Player p))return;
        var state=ACTIVE.get(p);
        if(state!=null&&!state.sweep){
            if(state.landing<0)state.landing=Math.max(0,p.level().getGameTime()-state.time+Minecraft.getInstance().getFrameTime());
            state.struck|=hit;
        }
    }

    public static final class Offsets {
        private final ModelPart[] bones;
        private final PartPose[] poses;
        private Offsets(PlayerModel<?> m){
            bones=new ModelPart[]{m.head,m.body,m.rightArm,m.leftArm,m.rightLeg,m.leftLeg,
                    m.hat,m.jacket,m.rightSleeve,m.leftSleeve,m.rightPants,m.leftPants};
            poses=new PartPose[bones.length];
            for(int i=0;i<bones.length;i++)poses[i]=bones[i].storePose();
        }
        public void restore(){for(int i=0;i<bones.length;i++)bones[i].loadPose(poses[i]);}
        private void syncLayers(){for(int i=0;i<6;i++)bones[i+6].loadPose(bones[i].storePose());}
    }

    private static float ease(float t){t=Mth.clamp(t,0,1);return t*t*(3-2*t);}
    private static float wave(float tick,float impact){
        return ease((tick-impact+3.8f)/3.8f)*ease((impact+5-tick)/5);
    }
    public static Frame comboFrame(float age){
        float l=wave(age,4)+wave(age,16),r=wave(age,10)+wave(age,22);
        float lp=ease((age-(age<10?4:16)+2.8f)/4.25f);
        float rp=ease((age-(age<16?10:22)+2.8f)/4.25f);
        // Reuse the original windup-to-cross-body sweep on each arm, mirrored between hits.
        float twist=r*(.53f-1.14f*rp)-l*(.53f-1.14f*lp);
        return new Frame(ease(age/2)*ease((27-age)/4),.21f+.09f*Math.max(l,r),twist,l,r,lp,rp,0,true);
    }

    private static Frame frame(Player p){
        if(dev.xgeneration.feral.FeralTraversalClient.wallVisual(p))return null;
        var a=ACTIVE.get(p);
        if(a==null)return null;
        float age=(p.level().getGameTime()-a.time)+Minecraft.getInstance().getFrameTime();
        if(age<0||age>=(a.sweep?27:51)||!p.isAlive()||!Beast.appearance(p)||p.isPassenger()
            ||p.isSleeping()||p.isFallFlying()||p.isSwimming()){
            ACTIVE.remove(p);return null;
        }
        if(a.sweep)return comboFrame(age);
        if(age>7&&p.onGround()&&a.landing<0)a.landing=age;
        if(a.landing>=0&&age>=a.landing+6){ACTIVE.remove(p);return null;}
        float settle=a.landing<0?0:ease((age-a.landing)/6);
        float recoil=a.struck&&a.landing>=0?.27f*(float)Math.sin(Math.PI*settle):0;
        float reach=ease((age-2)/4.5f);
        float flightLean=.36f+(.45f-.78f*a.aimY)*reach;
        return new Frame(ease(age/1.5f)*(1-settle)*ease((51-age)/5),Mth.lerp(settle,flightLean,.25f)-recoil,
            0,0,0,0,0,reach*(1-.80f*settle)-recoil*.38f,false);
    }

    public static Offsets apply(PlayerModel<?> m,Player p){
        if(WolverineHandRenderScope.active())return null;
        var f=frame(p);
        if(f==null)return applyBasic(m,basicFrame(p,Minecraft.getInstance().getFrameTime()));
        if(f.weight<=0)return null;
        var old=new Offsets(m);
        float w=f.weight,pitch=Mth.lerp(w,m.body.xRot,f.lean),yaw=Mth.lerp(w,m.body.yRot,f.twist);
        float hip=(m.leftLeg.y+m.rightLeg.y)*.5f,rear=(m.leftLeg.z+m.rightLeg.z)*.5f;
        float sin=Mth.sin(pitch),cos=Mth.cos(pitch),sy=Mth.sin(yaw),cy=Mth.cos(yaw);
        float dy=(hip-12*cos-m.body.y)*w,dz=(rear-12*sin*cy-m.body.z)*w,dx=-12*sin*sy*w;
        m.body.xRot=pitch;m.body.yRot=yaw;
        m.body.x+=dx;m.body.y+=dy;m.body.z+=dz;
        m.head.x+=dx;m.head.y+=dy;m.head.z+=dz;
        m.head.xRot-=.13f*w;
        for(int i=0;i<2;i++){
            float dir=i==0?-1:1,action=i==0?f.right:f.left;
            ModelPart arm=i==0?m.rightArm:m.leftArm;
            arm.x=Mth.lerp(w,arm.x,m.body.x+dir*5*cy+2*sin*sy);
            arm.z=Mth.lerp(w,arm.z,m.body.z-dir*5*sy+2*sin*cy);
            arm.y+=dy;
            float rake=i==0?f.rightReach:f.leftReach;
            float x=f.combo?Mth.lerp(action,.38f,-1.44f-.10f*rake):.52f-2.45f*f.stretch;
            float y=f.combo?-dir*(1.17f-2.27f*rake)*action:dir*-.24f;
            arm.xRot=Mth.lerp(w,arm.xRot,x);
            arm.yRot=Mth.lerp(w,arm.yRot,y);
            arm.zRot=Mth.lerp(w,arm.zRot,-dir*(.14f+(f.combo?action*.19f:.19f)));
            if(!f.combo){
                ModelPart leg=i==0?m.rightLeg:m.leftLeg;
                leg.xRot=Mth.lerp(w,leg.xRot,(i==0?-.25f:-.53f)+.87f*f.stretch);
                leg.zRot=Mth.lerp(w,leg.zRot,-dir*.10f);
            }
        }
        old.syncLayers();return old;
    }

    private static Offsets applyBasic(PlayerModel<?> m,BasicFrame f){
        if(f==null||f.weight<=0)return null;
        var old=new Offsets(m);
        boolean right=f.arm==HumanoidArm.RIGHT;
        float dir=right?1:-1,w=f.weight;
        if(f.running){
            // Only ride on top of the run cycle: no hip, leg, or foot displacement.
            // The striking shoulder winds open, then the hand rakes diagonally across the chest.
            float yaw=dir*Mth.lerp(f.travel,.38f,-.48f)*w;
            m.body.yRot+=yaw;
            m.body.xRot+=.11f*w;
            float c=Mth.cos(yaw),s=Mth.sin(yaw);
            for(HumanoidArm side:HumanoidArm.values()){
                float axis=side==HumanoidArm.RIGHT?1:-1;
                ModelPart arm=axis>0?m.rightArm:m.leftArm;
                float x=arm.x-m.body.x,z=arm.z-m.body.z;
                arm.x=m.body.x+x*c+z*s;
                arm.z=m.body.z+z*c-x*s;
                if(side!=f.arm)continue;
                arm.xRot=Mth.lerp(w,arm.xRot,Mth.lerp(f.travel,-1.98f,-.99f));
                arm.yRot=Mth.lerp(w,arm.yRot,axis*Mth.lerp(f.travel,.79f,-1.25f));
                arm.zRot=Mth.lerp(w,arm.zRot,axis*Mth.lerp(f.travel,.35f,-.29f));
            }
            old.syncLayers();return old;
        }
        // Model X points to the character's left, unlike the first-person view.
        // Right winds up on model -X then cuts inward; left is the mirror.
        m.body.yRot=Mth.lerp(w,m.body.yRot,dir*Mth.lerp(f.travel,.27f,-.39f));
        float c=Mth.cos(m.body.yRot),s=Mth.sin(m.body.yRot);
        for(HumanoidArm side:HumanoidArm.values()){
            boolean hit=side==f.arm;
            float axis=side==HumanoidArm.RIGHT?1:-1;
            ModelPart arm=axis>0?m.rightArm:m.leftArm;
            arm.x=Mth.lerp(w,arm.x,m.body.x-axis*5*c);
            arm.z=Mth.lerp(w,arm.z,m.body.z+axis*5*s);
            arm.xRot=Mth.lerp(w,arm.xRot,hit?Mth.lerp(f.travel,-1.63f,-.87f):.12f);
            arm.yRot=Mth.lerp(w,arm.yRot,hit?axis*Mth.lerp(f.travel,.64f,-1.12f):axis*.12f);
            arm.zRot=Mth.lerp(w,arm.zRot,hit?axis*Mth.lerp(f.travel,.22f,-.12f):axis*.08f);
        }
        old.syncLayers();
        return old;
    }

    private static void basicHand(RenderHandEvent e,BasicFrame f){
        if(f==null||f.weight<=.005f)return;
        e.setCanceled(true);
        if(e.getHand()!=net.minecraft.world.InteractionHand.MAIN_HAND)return;
        var mc=Minecraft.getInstance();
        var inv=(dev.xgeneration.forge.mixin.VanillaHandInvoker)mc.getEntityRenderDispatcher().getItemInHandRenderer();
        var pose=e.getPoseStack();
        float dir=f.arm==HumanoidArm.RIGHT?1:-1,w=f.weight,travel=f.travel;
        // Keep the other hand at rest; only the selected arm crosses the view.
        if(f.arm!=mc.player.getMainArm()){
            pose.pushPose();
            try {
                pose.translate(0,-.15*w,.06*w);
                inv.xgeneration$renderPlayerArm(pose,e.getMultiBufferSource(),e.getPackedLight(),e.getEquipProgress(),0,mc.player.getMainArm());
            }finally{pose.popPose();}
        }
        pose.pushPose();
        try{
            float fade=f.arm==mc.player.getMainArm()?0:.30f*(1-w);
            if(f.running){
                pose.translate(dir*(Mth.lerp(travel,.15f,-.52f)*w+fade),
                    Mth.lerp(travel,.25f,-.20f)*w-fade,-.34*w);
                pose.mulPose(Axis.XP.rotationDegrees(Mth.lerp(travel,-11f,7f)*w));
            }else pose.translate(dir*(Mth.lerp(travel,.07f,-.39f)*w+fade),Mth.lerp(travel,.16f,-.13f)*w-fade,-.29*w);
            pose.mulPose(Axis.YP.rotationDegrees(dir*Mth.lerp(travel,-12f,18f)*w));
            pose.mulPose(Axis.ZP.rotationDegrees(dir*Mth.lerp(travel,12f,-19f)*w));
            inv.xgeneration$renderPlayerArm(pose,e.getMultiBufferSource(),e.getPackedLight(),e.getEquipProgress(),0,f.arm);
        }finally{pose.popPose();}
    }

    @SubscribeEvent public static void hands(RenderHandEvent e){
        var mc=Minecraft.getInstance();var p=mc.player;
        if(p==null||p.isInvisible()||!p.getMainHandItem().isEmpty()||!p.getOffhandItem().isEmpty())return;
        var f=frame(p);
        if(f==null){basicHand(e,basicFrame(p,e.getPartialTick()));return;}
        if(f.weight<=.01f)return;
        e.setCanceled(true);
        if(e.getHand()!=net.minecraft.world.InteractionHand.MAIN_HAND)return;
        var inv=(dev.xgeneration.forge.mixin.VanillaHandInvoker)mc.getEntityRenderDispatcher().getItemInHandRenderer();
        var pose=e.getPoseStack();
        for(var hand:HumanoidArm.values()){
            boolean right=hand==HumanoidArm.RIGHT;
            float dir=right?1:-1,drive=f.combo?(right?f.right:f.left):f.stretch;
            float rake=right?f.rightReach:f.leftReach;
            pose.pushPose();
            try{
                pose.translate(dir*(.12+.08*(1-drive))*f.weight,-.15*(1-drive)*f.weight,-.30*drive*f.weight);
                pose.mulPose(Axis.YP.rotationDegrees(dir*(f.combo?(20-45*rake)*drive:8-24*drive)*f.weight));
                pose.mulPose(Axis.XP.rotationDegrees((-5-21*drive)*f.weight));
                inv.xgeneration$renderPlayerArm(pose,e.getMultiBufferSource(),e.getPackedLight(),e.getEquipProgress(),0,hand);
            }finally{pose.popPose();}
        }
    }
}
