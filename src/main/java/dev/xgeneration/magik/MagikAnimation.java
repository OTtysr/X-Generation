package dev.xgeneration.magik;

import com.google.gson.JsonParser;
import com.mojang.math.Axis;
import dev.xgeneration.XGeneration;
import dev.xgeneration.mixin.VanillaHandInvoker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.threetag.palladium.client.model.animation.PalladiumAnimation;
import net.threetag.palladium.event.PalladiumClientEvents;
import net.threetag.palladium.util.Easing;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class MagikAnimation extends PalladiumAnimation {
    private record Cue(MagikMotion move,long start,int ticks,int interval){}
    private record Point(float time,float[][] pose){}
    private record Frame(float[][] pose,float weight){}
    private static final Map<Integer,Cue> ACTIVE=new HashMap<>();
    private static final Map<Integer,Cue> PULSE=new HashMap<>();
    private final static String[] BONE={"r","l","b","h","rl","ll","cam"};
    private static final EnumMap<MagikMotion,List<Point>> CLIPS=load();
    private static final Set<MagikMotion> OBSERVED=java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static volatile boolean rendererSeen;
    static boolean rendererSeen(){return rendererSeen;}
    private static volatile boolean posedThird,posedFirst;
    static boolean posedThird(){return posedThird;}
    static boolean posedFirst(){return posedFirst;}
    private static net.minecraft.client.multiplayer.ClientLevel world;
    MagikAnimation(){super(51);}
    @Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
    public static class Setup{
        @SubscribeEvent public static void client(FMLClientSetupEvent e){
            PalladiumClientEvents.REGISTER_ANIMATIONS.register(registry ->
                registry.accept(XGeneration.id("magik_motion"),new MagikAnimation()));
        }
    }
    private static EnumMap<MagikMotion,List<Point>> load(){
        var table=new EnumMap<MagikMotion,List<Point>>(MagikMotion.class);
        try(var input=MagikAnimation.class.getResourceAsStream("/assets/xgeneration/animations/magik_player.json");
            var read=new InputStreamReader(Objects.requireNonNull(input),StandardCharsets.UTF_8)){
            var root=JsonParser.parseReader(read).getAsJsonObject();
            for(var entry:root.entrySet()){
                List<Point> points=new ArrayList<>();
                for(var el:entry.getValue().getAsJsonArray()){
                    var item=el.getAsJsonObject();float[][] pose=new float[BONE.length][];
                    for(int i=0;i<BONE.length;i++){
                        var values=item.getAsJsonArray(BONE[i]);pose[i]=new float[values.size()];
                        for(int j=0;j<values.size();j++)pose[i][j]=values.get(j).getAsFloat();
                    }
                    points.add(new Point(item.get("t").getAsFloat(),pose));
                }
                table.put(MagikMotion.valueOf(entry.getKey()),List.copyOf(points));
            }
        }catch(Exception ex){com.mojang.logging.LogUtils.getLogger().error("Could not load the Magik animation curves",ex);}
        return table;
    }
    static boolean hasCurves(MagikMotion m){return CLIPS.containsKey(m);}
    static boolean observed(MagikMotion m){return OBSERVED.contains(m);}
    private static void checkWorld(net.minecraft.client.multiplayer.ClientLevel l){
        if(world!=l){ACTIVE.clear();PULSE.clear();world=l;}
    }
    static void accept(MagikNet.Motion packet){
        var l=Minecraft.getInstance().level;
        if(l==null||!l.dimension().location().equals(packet.dimension()))return;
        checkWorld(l);
        int id=packet.id();var m=packet.motion();
        if(m==MagikMotion.STOP){ACTIVE.remove(id);PULSE.remove(id);return;}
        OBSERVED.add(m);
        long start=l.getGameTime()-Math.max(0L,Math.min(3L,l.getGameTime()-packet.at()));
        var a=new Cue(m,start,packet.duration(),packet.interval());
        if(m==MagikMotion.ARMOR_PULSE){PULSE.put(id,a);return;}
        ACTIVE.put(id,a);
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e){
        if(e.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();checkWorld(mc.level);
        if(world==null)return;
        long t=world.getGameTime();
        if(mc.player!=null&&!rendererSeen){
            rendererSeen=!world.getEntitiesOfClass(Magik.Demon.class,mc.player.getBoundingBox().inflate(20),
                x->mc.getEntityRenderDispatcher().getRenderer(x) instanceof MagikDemonRenderer).isEmpty();
        }
        ACTIVE.entrySet().removeIf(x->t-x.getValue().start()>x.getValue().ticks()+1);
        PULSE.entrySet().removeIf(x->t-x.getValue().start()>x.getValue().ticks());
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e){checkWorld(null);OBSERVED.clear();rendererSeen=false;posedThird=false;posedFirst=false;}
    private static Frame frame(AbstractClientPlayer p,float partial){
        var l=Minecraft.getInstance().level;
        if(l==null||l!=world||!Magik.powered(p)||!p.isAlive()||p.isSleeping()||p.isPassenger())return null;
        var a=ACTIVE.get(p.getId());if(a==null)return null;
        float elapsed=(l.getGameTime()-a.start())+partial;
        if(elapsed<0||elapsed>=a.ticks())return null;
        float progress=elapsed/a.ticks();
        MagikMotion which=a.move();
        if(which==MagikMotion.COMBO){
            int n=Mth.floor(elapsed/Math.max(1,a.interval()));
            which=(n&1)==0?MagikMotion.LONG_CUT_A:MagikMotion.LONG_CUT_B;
            progress=(elapsed%Math.max(1,a.interval()))/Math.max(1,a.interval());
            progress=.12f+progress*.48f; // alternate cuts without snapping to idle between two ticks
        }else if(which==MagikMotion.GREAT_CHARGE||which==MagikMotion.LONG_CHARGE){
            progress=Mth.clamp(elapsed/50f,0,1);
        }
        var track=CLIPS.get(which);if(track==null||track.size()<2)return null;
        Point low=track.get(0),high=track.get(track.size()-1);
        for(int i=1;i<track.size();i++){if(track.get(i).time()>=progress){
            low=track.get(i-1);high=track.get(i);break;
        }}
        float alpha=Mth.clamp((progress-low.time())/Math.max(.0001f,high.time()-low.time()),0,1);
        alpha=alpha*alpha*(3-2*alpha);
        float[][] pose=new float[BONE.length][];
        for(int i=0;i<BONE.length;i++){
            pose[i]=new float[low.pose()[i].length];
            for(int j=0;j<pose[i].length;j++)pose[i][j]=Mth.lerp(alpha,low.pose()[i][j],high.pose()[i][j]);
        }
        float weight=Math.min(1,Math.min((elapsed+.18f)/1.25f,(a.ticks()-elapsed)/2f));
        return new Frame(pose,weight);
    }
    @Override public void animate(Builder b,AbstractClientPlayer p,HumanoidModel<?> model,FirstPersonContext fp,float partial){
        if(fp.firstPerson())return; // The held item/arms use their dedicated, camera-space track below.
        var f=frame(p,partial);
        if(f==null){
            Cue glow=PULSE.get(p.getId());
            if(glow!=null&&world!=null){
                float t=Mth.clamp((world.getGameTime()-glow.start()+partial)/glow.ticks(),0,1);
                float gain=Mth.sin(t*Mth.PI)*.18f;
                if(gain>0)b.get(PlayerModelPart.CHEST).setXRotDegrees(-9).animate(Easing.LINEAR,gain);
            }
            return;
        }
        posedThird=true;
        var a=f.pose;float w=f.weight,mirror=p.getMainArm()==HumanoidArm.RIGHT?1:-1;
        boolean flip=mirror<0;
        float[] head=a[3],body=a[2];
        set(b,PlayerModelPart.CHEST,body,mirror,w);
        set(b,PlayerModelPart.HEAD,head,mirror,w);
        arm(b,PlayerModelPart.RIGHT_ARM,a[flip?1:0],body,-5,mirror,w);
        arm(b,PlayerModelPart.LEFT_ARM,a[flip?0:1],body,5,mirror,w);
        set(b,PlayerModelPart.RIGHT_LEG,a[flip?5:4],mirror,w*.72f);
        set(b,PlayerModelPart.LEFT_LEG,a[flip?4:5],mirror,w*.72f);
    }
    private static void set(Builder b,PlayerModelPart part,float[] rotation,float mirror,float blend){
        b.get(part).setXRotDegrees(rotation[0]).setYRotDegrees(rotation[1]*mirror)
            .setZRotDegrees(rotation[2]*mirror).animate(Easing.LINEAR,blend);
    }
    private static void arm(Builder b,PlayerModelPart part,float[] r,float[] body,float side,float mirror,float blend){
        float roll=body[2]*mirror*Mth.DEG_TO_RAD, yaw=body[1]*mirror*Mth.DEG_TO_RAD;
        b.get(part).setX(side*Mth.cos(yaw)*Mth.cos(roll)).setY(2+side*Mth.sin(roll))
            .setZ(-side*Mth.sin(yaw)).setXRotDegrees(r[0]+body[0]*.28f)
            .setYRotDegrees((r[1]+body[1]*.47f)*mirror).setZRotDegrees((r[2]+body[2]*.52f)*mirror)
            .animate(Easing.LINEAR,blend);
    }
    @SubscribeEvent public static void firstPerson(RenderHandEvent e){
        var mc=Minecraft.getInstance();var p=mc.player;
        if(p==null||p.isInvisible()||p.isUsingItem()||e.getHand()!=InteractionHand.MAIN_HAND)return;
        var f=frame(p,e.getPartialTick());if(f==null)return;
        posedFirst=true;
        boolean sword=Magik.sword(e.getItemStack())>0;
        if(!sword&&!e.getItemStack().isEmpty())return;
        var cam=f.pose()[6];float w=f.weight();
        HumanoidArm hand=p.getMainArm();int s=hand==HumanoidArm.RIGHT?1:-1;
        var pose=e.getPoseStack();pose.pushPose();
        try{
            pose.translate(.56*s*w,-.52*w,-.72*w);
            pose.mulPose(Axis.YP.rotationDegrees(cam[4]*s*w));
            pose.mulPose(Axis.ZP.rotationDegrees(cam[5]*s*w));
            pose.mulPose(Axis.XP.rotationDegrees(cam[3]*w));
            pose.translate(-.56*s*w,-.52*-w,.72*w);
            pose.translate(cam[0]*s*w,cam[1]*w,cam[2]*w);
            var renderer=mc.getEntityRenderDispatcher().getItemInHandRenderer();
            if(sword){
                // Keep the item grip point fixed as it rotates, then place it at the animated wrist.
                pose.translate(s*.56,-.52-.24*Mth.clamp(e.getEquipProgress(),0,.5),-.72);
                renderer.renderItem(p,e.getItemStack(),s>0?ItemDisplayContext.FIRST_PERSON_RIGHT_HAND:ItemDisplayContext.FIRST_PERSON_LEFT_HAND,s<0,pose,e.getMultiBufferSource(),e.getPackedLight());
            }else{
                ((VanillaHandInvoker)renderer).xgeneration$renderPlayerArm(pose,e.getMultiBufferSource(),e.getPackedLight(),0,0,hand);
            }
            e.setCanceled(true);
        }finally{pose.popPose();}
    }
}
