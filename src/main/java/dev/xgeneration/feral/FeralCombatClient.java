package dev.xgeneration.feral;

import com.mojang.math.Axis;
import dev.xgeneration.XGeneration;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.HitResult;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.client.event.RenderPlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class FeralCombatClient {
    private record PouncePose(int start,float pitch,boolean fang) {}
    private static final Map<Player,PouncePose> POUNCES=new WeakHashMap<>();
    private static final Map<Player,Integer> SPINS=new WeakHashMap<>();
    private static final java.util.Set<java.util.UUID> SPIN_POSES=new java.util.HashSet<>();
    private record BasicSwing(HumanoidArm arm,int began,boolean running) {}
    private static final Map<Player,BasicSwing> BASIC_SWINGS=new WeakHashMap<>();
    private static boolean useLatched;

    static void fangSwing(Player p,boolean right,boolean running){
        fangSwing(p,right,running,false);
    }

    static void fangSwing(Player p,boolean right,boolean running,boolean quadOrigin){
        FangEngineMotion.strike(p,right,running,false,quadOrigin);
        BASIC_SWINGS.remove(p);
    }

    static void fangCrossSwing(Player p,boolean right,boolean cross){
        if(!cross){fangSwing(p,right,false);return;}
        FangEngineMotion.strike(p,right,false,true);
    }

    // Kept as a no-op entry point for the shared mixin; Fang poses belong to the engine layer.
    public static void poseFang(HumanoidModel<?> model,LivingEntity entity,float partial){}
    private static int impactStartTick = -1000;
    private static int launchStartTick = -1000;
    private static boolean impactFang;
    private static int impactSide = 1;
    private static int roarStartTick = -1000;
    private static boolean roarLv2;
    private static int frenzyStartTick = -1000;
    private static boolean frenzyLv2;
    private static int frenzyHitTick = -1000;
    private static boolean frenzyHitLv2;
    private static boolean frenzyHitFinisher;
    private static int frenzyHitSide = 1;
    private static int hotIgniteTick = -1000;
    private static int hotHitTick = -1000;
    private static int hotHitSide = 1;
    private static int vibAbsorbTick = -1000;
    private static float vibAbsorbPower;
    private static int vibReleaseTick = -1000;
    private static float vibReleasePower;
    private static int vibReleaseSide = 1;

    static void reset(){
        WolverineStrike.clear();
        WolverineHands.reset();
        FangEngineMotion.clear();POUNCES.clear();SPINS.clear();SPIN_POSES.clear();BASIC_SWINGS.clear();
        useLatched=false;impactStartTick=-1000;launchStartTick=-1000;
        roarStartTick=-1000;frenzyStartTick=-1000;frenzyHitTick=-1000;
        hotIgniteTick=-1000;hotHitTick=-1000;vibAbsorbTick=-1000;vibReleaseTick=-1000;
    }

    static void pounce(int id,float pitch,boolean fang){
        var mc=Minecraft.getInstance();
        var level=mc.level;
        if(level!=null && level.getEntity(id) instanceof Player p){
            if(fang)FangEngineMotion.interrupt(p);
            else WolverineStrike.play(p,"pounce",p.getMainArm()==HumanoidArm.RIGHT,pitch);
            POUNCES.put(p,new PouncePose(p.tickCount,pitch,fang));
            if(p==mc.player) launchStartTick=p.tickCount;
        }
    }

    /** 飞扑插中/撕裂目标时的客户端镜头震动、FOV 顿挫与第一人称利爪回扯反馈。 */
    static void pounceImpact(boolean fang, boolean metal){
        var p=Minecraft.getInstance().player;
        if(p==null)return;
        impactStartTick=p.tickCount;
        impactFang=fang;
        impactSide=-impactSide;
    }

    /** 剑齿虎震吼：仰头震颤与气浪 FOV 外扩。 */
    static void roarFeedback(int actorId, boolean levelTwo){
        FangRecoveryMotion.social(actorId,false,levelTwo);
        var p=Minecraft.getInstance().player;
        if(p==null || p.getId()!=actorId)return;
        roarStartTick=p.tickCount;
        roarLv2=levelTwo;
    }

    /** 剑齿虎二技能（嗜血狂暴）开启瞬间：肾上腺素震颤与 FOV 脉冲。 */
    static void frenzyStartFeedback(int actorId, boolean levelTwo){
        FangRecoveryMotion.social(actorId,true,levelTwo);
        var p=Minecraft.getInstance().player;
        if(p==null || p.getId()!=actorId)return;
        frenzyStartTick=p.tickCount;
        frenzyLv2=levelTwo;
    }

    /** 剑齿虎二技能（嗜血狂暴）开启后的每次有效攻击：干脆交替翻滚 + 镜头顿挫。 */
    static void frenzyHitFeedback(boolean levelTwo, boolean finisher){
        var p=Minecraft.getInstance().player;
        if(p==null)return;
        frenzyHitTick=p.tickCount;
        frenzyHitLv2=levelTwo;
        frenzyHitFinisher=finisher;
        frenzyHitSide=-frenzyHitSide;
    }

    /** 金刚狼艾德曼热爪点燃：热浪 FOV 外扩 + 炽热微震。 */
    static void hotClawIgniteFeedback(){
        var p=Minecraft.getInstance().player;
        if(p==null)return;
        hotIgniteTick=p.tickCount;
    }

    /** 金刚狼艾德曼热爪命中：灼烧切入顿挫 + 交替翻滚。 */
    static void hotClawHitFeedback(){
        var p=Minecraft.getInstance().player;
        if(p==null)return;
        hotHitTick=p.tickCount;
        hotHitSide=-hotHitSide;
    }

    /** 金刚狼振金吸收伤害：沉稳阻尼微震 + 能量内收感。 */
    static void vibraniumAbsorbFeedback(float ratio){
        var p=Minecraft.getInstance().player;
        if(p==null)return;
        vibAbsorbTick=p.tickCount;
        vibAbsorbPower=Mth.clamp(ratio,0.25f,1.0f);
    }

    /** 金刚狼振金动能释放：音爆级重击顿挫 + FOV 冲击回弹。 */
    static void vibraniumReleaseFeedback(float ratio){
        var p=Minecraft.getInstance().player;
        if(p==null)return;
        vibReleaseTick=p.tickCount;
        vibReleasePower=Mth.clamp(ratio,0.35f,1.0f);
        vibReleaseSide=-vibReleaseSide;
    }

    @SubscribeEvent
    public static void onCameraImpact(net.minecraftforge.client.event.ViewportEvent.ComputeCameraAngles event){
        var p=Minecraft.getInstance().player;
        if(p==null)return;
        float partial=(float)event.getPartialTick();
        // 起跳前冲微倾
        float launchAge=(p.tickCount-launchStartTick)+partial;
        if(launchAge>=0f && launchAge<10f){
            float lt=1f-launchAge/10f;
            event.setPitch(event.getPitch()+1.8f*lt*lt);
        }
        // 插中目标瞬间：干脆的仰头上挑 + 阻尼翻滚震动
        float hitAge=(p.tickCount-impactStartTick)+partial;
        if(hitAge>=0f && hitAge<8f){
            float decay=1f-hitAge/8f;
            float power=(impactFang?1.22f:1.0f)*decay*decay;
            float pitchKick=-4.2f*power*Mth.sin(Math.min(1f,hitAge/3.5f)*Mth.HALF_PI);
            float rollShake=impactSide*3.6f*power*Mth.cos(hitAge*2.1f);
            event.setPitch(event.getPitch()+pitchKick);
            event.setRoll(event.getRoll()+rollShake);
        }
        // 震吼：仰头咆哮 + 高频声浪震颤（二级力度更强）
        float roarAge=(p.tickCount-roarStartTick)+partial;
        if(roarAge>=0f && roarAge<14f){
            float decay=1f-roarAge/14f;
            float amp=(roarLv2?1.35f:1.0f)*decay*decay;
            float headBack=-3.8f*amp*Mth.sin(Math.min(1f,roarAge/4.5f)*Mth.HALF_PI);
            float tremorP=1.35f*amp*Mth.sin(roarAge*3.4f);
            float tremorR=2.4f*amp*Mth.cos(roarAge*4.1f);
            event.setPitch(event.getPitch()+headBack+tremorP);
            event.setRoll(event.getRoll()+tremorR);
        }
        // 二技能开启：短暂肾上腺素低沉抖动
        float fStartAge=(p.tickCount-frenzyStartTick)+partial;
        if(fStartAge>=0f && fStartAge<10f){
            float decay=1f-fStartAge/10f;
            float amp=(frenzyLv2?1.2f:1.0f)*decay*decay;
            event.setPitch(event.getPitch()-1.9f*amp*Mth.sin(fStartAge*1.8f));
            event.setRoll(event.getRoll()+2.1f*amp*Mth.cos(fStartAge*3.6f));
        }
        // 二技能开启后的每次撕裂命中：左右交替干脆甩头顿挫
        float fHitAge=(p.tickCount-frenzyHitTick)+partial;
        if(fHitAge>=0f && fHitAge<5.5f){
            float decay=1f-fHitAge/5.5f;
            float amp=(frenzyHitLv2?1.25f:1.0f)*(frenzyHitFinisher?1.2f:1.0f)*decay*decay;
            float kick=-2.4f*amp*Mth.sin(Math.min(1f,fHitAge/2.2f)*Mth.HALF_PI);
            float snap=frenzyHitSide*2.7f*amp*Mth.cos(fHitAge*2.4f);
            event.setPitch(event.getPitch()+kick);
            event.setRoll(event.getRoll()+snap);
        }
        // 艾德曼热爪点燃：炽热高频微震
        float hotIgAge=(p.tickCount-hotIgniteTick)+partial;
        if(hotIgAge>=0f && hotIgAge<11f){
            float decay=1f-hotIgAge/11f;
            float amp=decay*decay;
            event.setPitch(event.getPitch()-2.2f*amp*Mth.sin(hotIgAge*1.9f));
            event.setRoll(event.getRoll()+2.0f*amp*Mth.cos(hotIgAge*3.8f));
        }
        // 艾德曼热爪命中：滚烫切入顿挫 + 交替甩头
        float hotHitAge=(p.tickCount-hotHitTick)+partial;
        if(hotHitAge>=0f && hotHitAge<5.5f){
            float decay=1f-hotHitAge/5.5f;
            float amp=decay*decay;
            event.setPitch(event.getPitch()-2.3f*amp*Mth.sin(Math.min(1f,hotHitAge/2.0f)*Mth.HALF_PI));
            event.setRoll(event.getRoll()+hotHitSide*2.4f*amp*Mth.cos(hotHitAge*2.6f));
        }
        // 振金吸收伤害：沉稳共振微颤
        float vibAbsAge=(p.tickCount-vibAbsorbTick)+partial;
        if(vibAbsAge>=0f && vibAbsAge<6f){
            float decay=1f-vibAbsAge/6f;
            float amp=vibAbsorbPower*decay*decay;
            event.setPitch(event.getPitch()+1.4f*amp*Mth.sin(vibAbsAge*2.6f));
            event.setRoll(event.getRoll()+1.6f*amp*Mth.cos(vibAbsAge*4.2f));
        }
        // 振金动能释放：音爆冲击上挑 + 强阻尼翻滚
        float vibRelAge=(p.tickCount-vibReleaseTick)+partial;
        if(vibRelAge>=0f && vibRelAge<9f){
            float decay=1f-vibRelAge/9f;
            float amp=vibReleasePower*decay*decay;
            event.setPitch(event.getPitch()-4.8f*amp*Mth.sin(Math.min(1f,vibRelAge/3.0f)*Mth.HALF_PI));
            event.setRoll(event.getRoll()+vibReleaseSide*4.0f*amp*Mth.cos(vibRelAge*2.3f));
        }
    }

    @SubscribeEvent
    public static void onFovImpact(net.minecraftforge.client.event.ViewportEvent.ComputeFov event){
        var p=Minecraft.getInstance().player;
        if(p==null)return;
        float partial=(float)event.getPartialTick();
        double fov=event.getFOV();
        // 起跳速度感 FOV 略微拉开
        float launchAge=(p.tickCount-launchStartTick)+partial;
        if(launchAge>=0f && launchAge<12f){
            float lt=launchAge/12f;
            float env=Mth.sin(lt*Mth.PI);
            fov+=5.5D*env;
        }
        // 插中瞬间镜头瞬间收紧再弹回，制造扎实顿挫感
        float hitAge=(p.tickCount-impactStartTick)+partial;
        if(hitAge>=0f && hitAge<7f){
            float ht=hitAge/7f;
            float punch=Mth.sin(ht*Mth.PI)*(1f-ht*0.35f);
            fov-=(impactFang?6.5D:5.2D)*punch;
        }
        // 震吼冲击波 FOV 外扩
        float roarAge=(p.tickCount-roarStartTick)+partial;
        if(roarAge>=0f && roarAge<14f){
            float rt=roarAge/14f;
            float wave=Mth.sin(rt*Mth.PI)*(1f-rt*0.25f);
            fov+=(roarLv2?10.5D:7.2D)*wave;
        }
        // 二技能开启瞬间 FOV 爆发脉冲
        float fStartAge=(p.tickCount-frenzyStartTick)+partial;
        if(fStartAge>=0f && fStartAge<10f){
            float ft=fStartAge/10f;
            fov+=(frenzyLv2?6.8D:5.2D)*Mth.sin(ft*Mth.PI);
        }
        // 二技能开启后的每次命中短促收紧顿挫
        float fHitAge=(p.tickCount-frenzyHitTick)+partial;
        if(fHitAge>=0f && fHitAge<5f){
            float ht=fHitAge/5f;
            float crunch=Mth.sin(ht*Mth.PI)*(1f-ht*0.3f);
            fov-=(frenzyHitLv2?4.2D:3.1D)*(frenzyHitFinisher?1.2D:1.0D)*crunch;
        }
        // 艾德曼热爪点燃：热浪外扩
        float hotIgAge=(p.tickCount-hotIgniteTick)+partial;
        if(hotIgAge>=0f && hotIgAge<11f){
            fov+=6.0D*Mth.sin((hotIgAge/11f)*Mth.PI);
        }
        // 艾德曼热爪命中：短促收紧灼烧感
        float hotHitAge=(p.tickCount-hotHitTick)+partial;
        if(hotHitAge>=0f && hotHitAge<5f){
            float ht=hotHitAge/5f;
            fov-=3.6D*Mth.sin(ht*Mth.PI)*(1f-ht*0.3f);
        }
        // 振金吸收：能量内收微缩
        float vibAbsAge=(p.tickCount-vibAbsorbTick)+partial;
        if(vibAbsAge>=0f && vibAbsAge<6f){
            fov-=2.6D*vibAbsorbPower*Mth.sin((vibAbsAge/6f)*Mth.PI);
        }
        // 振金动能释放：先紧缩再冲击波外扩回弹
        float vibRelAge=(p.tickCount-vibReleaseTick)+partial;
        if(vibRelAge>=0f && vibRelAge<9f){
            if(vibRelAge<2.8f){
                fov-=4.8D*vibReleasePower*Mth.sin((vibRelAge/2.8f)*Mth.PI);
            }else{
                float rt=(vibRelAge-2.8f)/6.2f;
                fov+=5.8D*vibReleasePower*Mth.sin(rt*Mth.PI)*(1f-rt*0.3f);
            }
        }
        event.setFOV(fov);
    }

    static void spin(int id){
        var level=Minecraft.getInstance().level;
        if(level!=null && level.getEntity(id) instanceof Player p){
            SPINS.put(p,p.tickCount);
            WolverineStrike.play(p,"spin",p.getMainArm()==HumanoidArm.RIGHT,0);
        }
    }

    private static float spinFrame(Player p,float partial){
        var start=SPINS.get(p);
        return start==null?-1:Mth.clamp((p.tickCount-start+partial)/FeralSpin.DURATION,0,1);
    }

    static void endThirdPerson(RenderPlayerEvent.Post event){
        if(SPIN_POSES.remove(event.getEntity().getUUID()))event.getPoseStack().popPose();
    }

    // A claw-only action is canceled, not merely hidden, when claws become unavailable.
    // Otherwise extending them again inside the old animation window replays an obsolete leap.
    private static PouncePose pouncePose(Player p){
        var pose=POUNCES.get(p);
        if(pose!=null && pose.fang && !FangCombat.canSlash(p)){
            POUNCES.remove(p);
            return null;
        }
        return pose;
    }

    static float pounceFrame(Player p,float partial){
        var start=pouncePose(p);
        if(start==null)return -1;
        return Mth.clamp((p.tickCount-start.start+partial)/(start.fang?20f:14f),0,1);
    }

    static float fangPounceFrame(Player p,float partial){
        var pose=pouncePose(p);
        return pose!=null && pose.fang ? pounceFrame(p,partial) : -1;
    }

    static float fangPouncePitch(Player p){
        var pose=pouncePose(p);
        return pose!=null && pose.fang ? pose.pitch : 0;
    }

    static int pounceWallToken(Player p){
        var pose=pouncePose(p);
        if(pose==null || pose.fang && !FeralWallMotion.fangClimbing(p))return Integer.MIN_VALUE;
        int window=FeralPounce.flightWindow(pose.fang);
        return p.tickCount-pose.start<=window+2?pose.start:Integer.MIN_VALUE;
    }

    static void tick(Minecraft mc){
        WolverineStrike.tick(mc);
        if(!mc.options.getCameraType().isFirstPerson() || !FeralAbility.clawsOut(mc.player))WolverineHands.reset();
        if(!mc.options.keyUse.isDown())useLatched=false;
        if(mc.level!=null && !mc.isPaused()){
            POUNCES.entrySet().removeIf(entry->{
                var p=entry.getKey();
                return entry.getValue().fang && (p.level()!=mc.level || p.isRemoved()
                    || !FangCombat.canSlash(p));
            });
            for(var player:mc.level.players())FangClaws.tick(player);
        }
    }

    static void interact(InputEvent.InteractionKeyMappingTriggered e,Player p,boolean grip){
        if(p==null || !e.isUseItem())return;
        // Keep repeated right-clicks from firing again until the player releases the button.
        if(useLatched){
            e.setCanceled(true);
            e.setSwingHand(false);
            return;
        }
        boolean fang=FangCombat.canSlash(p);
        boolean sneaking=p.isShiftKeyDown() || fang && Minecraft.getInstance().options.keyShift.isDown();
        if(grip || !sneaking || !FeralPounce.eligible(p))return;
        useLatched=true;
        e.setCanceled(true);
        e.setSwingHand(false);
        if(e.getHand()==InteractionHand.MAIN_HAND)FeralPounce.request(p.getYRot(),p.getXRot());
    }

    private static float reach(float frame){
        if(frame<0 || frame>=1)return 0;
        return (float)Math.pow(Mth.sin(frame*Mth.PI),.65);
    }

    static void basicSwing(Player p,boolean right,boolean running){
        WolverineStrike.play(p,running?"rush":"slash",right,0);
        BASIC_SWINGS.put(p,new BasicSwing(right?HumanoidArm.RIGHT:HumanoidArm.LEFT,p.tickCount,running));
    }

    static HumanoidArm basicArm(Player player,float partial){
        return basicProgress(player,partial)<0?null:BASIC_SWINGS.get(player).arm;
    }

    private static float basicProgress(Player player,float partial){
        var swing=BASIC_SWINGS.get(player);
        if(swing==null)return -1;
        float age=player.tickCount-swing.began+partial;
        int duration=swing.running?WolverineRunningAnimation.ticks(swing.arm):WolverineRunningAnimation.basicTicks(swing.arm);
        return age>=duration?-1:Mth.clamp(age/duration,0,1);
    }

    private static boolean localAirOrEntityAttack(Player p){
        var mc=Minecraft.getInstance();
        return p==mc.player && p.swinging &&
            (mc.hitResult==null || mc.hitResult.getType()!=HitResult.Type.BLOCK);
    }

    public static boolean poseAlternateClaw(HumanoidModel<?> model,LivingEntity entity,float partial){
        if(entity instanceof Player player){
            if(FangEngineMotion.striking(player,partial))return true;
            // Suppress a local vanilla punch in the brief interval before server confirmation.
            if(FangCombat.canSlash(player)&&localAirOrEntityAttack(player))return true;
        }
        if(!(entity instanceof Player p) || !FeralAbility.clawsOut(p) || !p.getOffhandItem().isEmpty()
            || p.isUsingItem() || FeralClimb.mode(p)!=0)return false;
        if(WolverineStrike.playing(p))return true;
        if(reach(spinFrame(p,partial))>0 || reach(pounceFrame(p,partial))>0)return false;

        float frame=basicProgress(p,partial);
        if(frame<0)return localAirOrEntityAttack(p);
        var arm=basicArm(p,partial);
        var part=arm==HumanoidArm.RIGHT?model.rightArm:model.leftArm;
        if(runningSwing(p,partial)){
            poseRunningDiagonalArm(part,arm,frame);
            return true;
        }
        poseBasicClaw(part,arm,frame);
        // Do not run the vanilla main-hand swing on top of the selected arm.
        return true;
    }

    private static void poseBasicClaw(net.minecraft.client.model.geom.ModelPart part,HumanoidArm arm,float frame){
        float side=arm==HumanoidArm.RIGHT?1:-1;
        float push=reach(frame);
        var keyed=WolverineRunningAnimation.basicSample(arm,frame);
        if(keyed!=null){
            part.xRot+=keyed.x();
            part.yRot+=keyed.y();
            part.zRot+=keyed.z();
            return;
        }
        part.xRot-=(1.82f+.39f*frame)*push;
        part.yRot-=side*push*(.35f+.68f*frame);
        part.zRot+=side*.52f*push;
    }

    private static float crossCut(float frame){
        float t=Mth.clamp((frame-.11f)/.55f,0,1);
        return t*t*(3-2*t);
    }

    private static float crossWeight(float frame){
        return Mth.clamp(frame/.14f,0,1)*Mth.clamp((1-frame)/.23f,0,1);
    }

    private static void poseRunningDiagonalArm(net.minecraft.client.model.geom.ModelPart part,HumanoidArm arm,float frame){
        var keyed=WolverineRunningAnimation.sample(arm,frame);
        if(keyed!=null){
            float weight=crossWeight(frame);
            part.xRot=Mth.lerp(weight,part.xRot,keyed.x());
            part.yRot=Mth.lerp(weight,part.yRot,keyed.y());
            part.zRot=Mth.lerp(weight,part.zRot,keyed.z());
            return;
        }
        int side=arm==HumanoidArm.RIGHT?-1:1;
        float cut=crossCut(frame), weight=crossWeight(frame);
        // Endpoint travels inward and down in front of the chest, never over the head.
        float dx=side*Mth.lerp(cut,2.85f,-8.65f);
        float dy=Mth.lerp(cut,1.55f,6.35f)+(side==1?.43f:0);
        float dz=-8.2f-1.55f*reach(frame);
        part.xRot=Mth.lerp(weight,part.xRot,(float)Math.atan2(dz,Math.hypot(dx,dy)));
        part.yRot=Mth.lerp(weight,part.yRot,0);
        part.zRot=Mth.lerp(weight,part.zRot,(float)Math.atan2(-dx,dy));
    }

    static boolean runningSwing(Player player,float partial){
        return basicProgress(player,partial)>=0 && BASIC_SWINGS.get(player).running;
    }

    public static UpperBodyOffsets poseRunningClawLean(HumanoidModel<?> model,LivingEntity entity,float partial){
        if(!(entity instanceof Player p) || !p.getOffhandItem().isEmpty() || p.isUsingItem()
            || p.isCrouching() || FeralClimb.mode(p)!=0 || reach(spinFrame(p,partial))>0
            || reach(pounceFrame(p,partial))>0)return null;
        if(WolverineStrike.playing(p))return null;
        if(FangEngineMotion.owns(p))return null;
        float push=runningSwing(p,partial)&&FeralAbility.clawsOut(p)?reach(basicProgress(p,partial)):0;
        if(push<=0)return null;

        // This is an upper-body pose around the waist. Pitching the torso in place around
        // its shoulder pivot moves its lower edge away from the hips while the legs run.
        float bend=.15f*push;
        float hipY=model.body.y+12*Mth.cos(model.body.xRot);
        float hipZ=model.body.z+12*Mth.sin(model.body.xRot);
        var offsets=new UpperBodyOffsets(model,bend,hipY,hipZ);
        model.body.xRot+=bend;
        model.head.xRot+=.05f*push;
        model.hat.copyFrom(model.head);
        return offsets;
    }

    static UpperBodyOffsets pivotTorso(HumanoidModel<?> model,float pitch,float yaw,float roll){
        var torso=model.body;
        var current=new org.joml.Quaternionf().rotationZYX(torso.zRot,torso.yRot,torso.xRot);
        var hip=current.transform(new org.joml.Vector3f(0,12,0)).add(torso.x,torso.y,torso.z);
        torso.xRot+=pitch;
        torso.yRot+=yaw;
        torso.zRot+=roll;
        var delta=new org.joml.Quaternionf().rotationZYX(torso.zRot,torso.yRot,torso.xRot).mul(current.invert());
        return new UpperBodyOffsets(model,delta,hip.x,hip.y,hip.z);
    }

    public static final class UpperBodyOffsets {
        private final net.minecraft.client.model.geom.ModelPart[] parts;
        private final org.joml.Vector3f[] previous,applied;

        UpperBodyOffsets(HumanoidModel<?> model,float bend,float hipY,float hipZ){
            this(model,new org.joml.Quaternionf().rotationX(bend),model.body.x,hipY,hipZ);
        }

        UpperBodyOffsets(HumanoidModel<?> model,org.joml.Quaternionf delta,float hipX,float hipY,float hipZ){
            parts=new net.minecraft.client.model.geom.ModelPart[]{model.body,model.head,model.leftArm,model.rightArm,model.hat};
            previous=new org.joml.Vector3f[parts.length];applied=new org.joml.Vector3f[parts.length];
            for(int i=0;i<parts.length;i++){
                var part=parts[i];
                previous[i]=new org.joml.Vector3f(part.x,part.y,part.z);
                var result=delta.transform(new org.joml.Vector3f(part.x-hipX,part.y-hipY,part.z-hipZ))
                    .add(hipX,hipY,hipZ);
                applied[i]=result;
                part.setPos(result.x,result.y,result.z);
            }
        }

        public void restore(){
            for(int i=0;i<parts.length;i++){
                var part=parts[i];
                // Don't overwrite a position set by a different model hook after our render.
                if(part.x==applied[i].x)part.x=previous[i].x;
                if(part.y==applied[i].y)part.y=previous[i].y;
                if(part.z==applied[i].z)part.z=previous[i].z;
            }
        }
    }

    private static final HumanoidModel.ArmPose CLAW_POUNCE=HumanoidModel.ArmPose.create("XGENERATION_CLAW_POUNCE",false,
        FeralCombatClient::blendPounceArm);

    static void blendPounceArm(HumanoidModel<?> model,LivingEntity entity,HumanoidArm hand){
            if(!(entity instanceof Player p))return;
            var arm=hand==HumanoidArm.RIGHT?model.rightArm:model.leftArm;
            float sign=hand==HumanoidArm.RIGHT?1:-1;
            float frame=pounceFrame(p,Minecraft.getInstance().getFrameTime());
            float push=reach(frame);
            var pose=POUNCES.get(p);
            float pitch=pose==null?0:pose.pitch;
            float aim=Mth.clamp(pitch/90f,-1f,1f);
            arm.xRot=Mth.lerp(push,arm.xRot,-1.94f+frame*.39f+aim*.87f);
            arm.yRot=Mth.lerp(push,arm.yRot,-sign*.22f);
            arm.zRot=Mth.lerp(push,arm.zRot,sign*.33f);
            var leg=hand==HumanoidArm.RIGHT?model.rightLeg:model.leftLeg;
            leg.xRot=Mth.lerp(push,leg.xRot,hand==p.getMainArm()?-.64f:.46f);
            if(hand==HumanoidArm.RIGHT)model.body.xRot+=(.31f+.22f*aim)*push;
    }

    private static final HumanoidModel.ArmPose CLAW_SPIN=HumanoidModel.ArmPose.create("XGENERATION_CLAW_SPIN",false,
        (model,entity,hand)->{
            if(!(entity instanceof Player p))return;
            var arm=hand==HumanoidArm.RIGHT?model.rightArm:model.leftArm;
            float sign=hand==HumanoidArm.RIGHT?1:-1;
            float frame=spinFrame(p,Minecraft.getInstance().getFrameTime());
            float openness=reach(frame);
            boolean lead=hand==p.getMainArm();
            arm.xRot=Mth.lerp(openness,arm.xRot,lead?-1.02f:-.69f);
            arm.yRot=Mth.lerp(openness,arm.yRot,-sign*(lead?.31f:.49f));
            arm.zRot=Mth.lerp(openness,arm.zRot,sign*(lead?1.24f:1.01f));
            if(hand==HumanoidArm.RIGHT)model.body.xRot+=.15f*openness;
        });

    static void thirdPerson(RenderPlayerEvent.Pre event){
        var p=event.getEntity();
        boolean wolverine=FeralAbility.clawsOut(p);
        if(!p.getOffhandItem().isEmpty() || p.isUsingItem() || !wolverine && !FangCombat.canSlash(p))return;
        var model=event.getRenderer().getModel();
        // XG ModEngine is the sole Fang animation owner, including pounce.
        if(FangEngineMotion.owns(p) || FangCombat.canSlash(p))return;
        if(!wolverine)return;
        float spin=spinFrame(p,event.getPartialTick());
        if(spin>=0 && spin<1){
            var stack=event.getPoseStack();
            stack.pushPose();
            SPIN_POSES.add(p.getUUID());
            float angle=FeralSpin.spinDegrees(spin);
            stack.mulPose(Axis.YP.rotationDegrees(angle));
            if(!WolverineStrike.playing(p))model.leftArmPose=model.rightArmPose=CLAW_SPIN;
            return;
        }
        float leap=pounceFrame(p,event.getPartialTick());
        if(!WolverineStrike.playing(p) && leap>=0 && leap<1)model.leftArmPose=model.rightArmPose=CLAW_POUNCE;
    }

    @SubscribeEvent
    public static void firstPerson(RenderHandEvent event){
        var mc=Minecraft.getInstance();
        var p=mc.player;
        if(p!=null && FangEngineMotion.visualHandsOwner(p) && !p.isInvisible() && !p.isUsingItem()
                && !p.isSleeping() && !p.isPassenger() && mc.getCameraEntity()==p
                && mc.options.getCameraType().isFirstPerson()
                && p.getMainHandItem().isEmpty() && p.getOffhandItem().isEmpty()){
            var partial=event.getPartialTick();
            if(!FangEngineMotion.combatHands(p,partial) && mc.gameMode!=null
                    && (mc.gameMode.isDestroying() || p.swinging && mc.hitResult!=null && mc.hitResult.getType()==HitResult.Type.BLOCK)){
                FangHands.reset();
                return;
            }
            if(FangHands.render(p,event,FangEngineMotion.hands(p,partial),
                    FangEngineMotion.combatHands(p,partial))){
                event.setCanceled(true);
                return;
            }
            // A local click may precede its authoritative slash packet: suppress the
            // vanilla punch, but never predict a confirmed hit or replay a legacy animation.
            if(FangCombat.canSlash(p) && !FeralTraversalClient.wallVisual(p)
                    && localAirOrEntityAttack(p)){
                if(event.getHand()==InteractionHand.MAIN_HAND)
                    renderFirstPersonThrust(mc,event,p.getMainArm(),0);
                event.setCanceled(true);
                return;
            }
            if(FangCombat.canSlash(p))return;
        }
        if(p==null || p.isInvisible() || p.isUsingItem() || !FeralAbility.clawsOut(p)
                || !p.getOffhandItem().isEmpty()){
            WolverineHands.reset();
            return;
        }
        if(event.getHand()!=InteractionHand.MAIN_HAND || !event.getItemStack().isEmpty())return;
        float age=p.tickCount-impactStartTick+event.getPartialTick();
        float impact=age<0||age>=7?0:age<2.2f?Mth.sin(age/2.2f*Mth.HALF_PI):Mth.cos((age-2.2f)/4.8f*Mth.HALF_PI);
        if(WolverineHands.render(p,event,hitKick(p,event.getPartialTick()),impact))event.setCanceled(true);
    }

    private static float hitKick(Player p,float partial){
        float fHitAge=(p.tickCount-frenzyHitTick)+partial;
        float frenzyKick=(fHitAge>=0f && fHitAge<4.5f)?Mth.sin((fHitAge/4.5f)*Mth.PI)*(frenzyHitLv2?1.2f:1.0f):0f;
        float hotAge=(p.tickCount-hotHitTick)+partial;
        float hotKick=(hotAge>=0f && hotAge<4.5f)?Mth.sin((hotAge/4.5f)*Mth.PI)*1.05f:0f;
        float vibAge=(p.tickCount-vibReleaseTick)+partial;
        float vibKick=(vibAge>=0f && vibAge<6f)?Mth.sin((vibAge/6f)*Mth.PI)*1.45f*vibReleasePower:0f;
        return Math.max(frenzyKick,Math.max(hotKick,vibKick));
    }

    static float firstPersonThrust(float swing){
        // Fast extension, with a slightly longer recoil into the vanilla idle pose.
        float t=Mth.clamp(swing<.34f?swing/.34f:(1-swing)/.66f,0,1);
        return t*t*(3-2*t);
    }

    private static void renderFirstPersonThrust(Minecraft mc,RenderHandEvent event,HumanoidArm arm,float frame){
        var renderer=(dev.xgeneration.forge.mixin.VanillaHandInvoker)mc.getEntityRenderDispatcher().getItemInHandRenderer();
        float extension=firstPersonThrust(frame);
        float punchKick=hitKick(mc.player,event.getPartialTick());
        int side=arm==HumanoidArm.RIGHT?1:-1;
        var pose=event.getPoseStack();
        pose.pushPose();
        try{
            pose.translate(-side*(.31f*extension+.08f*punchKick),.07f*extension-.04f*punchKick,-.57f*extension-.14f*punchKick);
            // Move the wrist forward along depth. Tilt the claws around the wrist, not around the camera.
            pose.translate(side*.65f,-.60f,-.78f);
            pose.mulPose(Axis.XP.rotationDegrees(-38f*extension-12f*punchKick));
            pose.mulPose(Axis.ZP.rotationDegrees(side*10f*punchKick));
            pose.translate(-side*.65f,.60f,.78f);
            renderer.xgeneration$renderPlayerArm(pose,event.getMultiBufferSource(),event.getPackedLight(),
                event.getEquipProgress(),0,arm);
        }finally{
            pose.popPose();
        }
    }

    private static void renderArm(PlayerRenderer renderer,AbstractClientPlayer p,RenderHandEvent event,
            HumanoidArm arm,float follow,float dive) {
        var pose=event.getPoseStack();
        int side=arm==HumanoidArm.RIGHT?1:-1;
        float drive=Math.max(follow*.9f,dive);
        // Vanilla empty-hand anchor plus a mirrored raise and diagonal slash.
        float hitAge=(p.tickCount-impactStartTick)+event.getPartialTick();
        float jab=0f, rip=0f;
        if(dive>.01f && hitAge>=0f && hitAge<7f){
            if(hitAge<2.2f){
                jab=Mth.sin((hitAge/2.2f)*Mth.HALF_PI);
            }else{
                float t=(hitAge-2.2f)/4.8f;
                jab=1f-t;
                rip=Mth.sin(t*Mth.PI);
            }
        }
        pose.pushPose();
        pose.translate(
            side*(.64f-.28f*drive-.11f*follow-.14f*jab+.12f*rip),
            -.60f-.50f*(1-drive)+.25f*follow-event.getEquipProgress()*.3f+.06f*jab-.09f*rip,
            -.72f-.18f*dive-.24f*jab+.10f*rip
        );
        pose.mulPose(Axis.YP.rotationDegrees(side*(45+57*follow-20*dive-16*jab+22*rip)));
        pose.mulPose(Axis.ZP.rotationDegrees(side*(-19*follow+7*dive+14*jab-18*rip)));
        pose.mulPose(Axis.XP.rotationDegrees(-14f*jab+10f*rip));
        drawAnchoredHand(renderer,p,event,arm,side);
        pose.popPose();
    }

    private static void drawAnchoredHand(PlayerRenderer renderer,AbstractClientPlayer p,RenderHandEvent event,
            HumanoidArm arm,int side){
        var pose=event.getPoseStack();
        pose.translate(side*-1,3.6,3.5);
        pose.mulPose(Axis.ZP.rotationDegrees(side*120));
        pose.mulPose(Axis.XP.rotationDegrees(200));
        pose.mulPose(Axis.YP.rotationDegrees(side*-135));
        pose.translate(side*5.6,0,0);
        if(arm==HumanoidArm.RIGHT)renderer.renderRightHand(pose,event.getMultiBufferSource(),event.getPackedLight(),p);
        else renderer.renderLeftHand(pose,event.getMultiBufferSource(),event.getPackedLight(),p);
    }
}
