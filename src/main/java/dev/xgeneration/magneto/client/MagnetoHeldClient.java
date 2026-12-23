package dev.xgeneration.magneto.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.xgeneration.magneto.MagnetoHeldLayout;
import dev.xgeneration.magneto.MagnetoInterceptPattern;
import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.ThrownTrident;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Quaternionf;

/** The real projectile's presentation frame is derived from its owner's interpolated view,
 * not from last server teleport, native arrow angle or a second predicted projectile. */
@Mod.EventBusSubscriber(modid=dev.xgeneration.XGeneration.ID,value=Dist.CLIENT)
public final class MagnetoHeldClient {
    private static final Map<Integer,Binding> HELD=new HashMap<>();
    private static WeakReference<ClientLevel> world=new WeakReference<>(null);
    private static final int MAX=512,LEASE=35;
    private static final class Binding{
        final UUID projectile,owner;final int ownerId,slot;
        long stamp,epoch=-1,sample,clockBias;
        boolean constrained;double change,blend;
        Vec3 from=Vec3.ZERO,to=Vec3.ZERO;
        float fromYaw,fromPitch;double turning=-1000;
        Binding(UUID p,int id,UUID player,int berth){projectile=p;ownerId=id;owner=player;slot=berth;}
    }
    private static UUID modeOwner;
    private static boolean five;
    public static boolean fiveShot(Player viewer){return viewer!=null&&viewer.getUUID().equals(modeOwner)&&five;}
    public static void acceptMode(UUID owner,boolean enabled){modeOwner=owner;five=enabled;}
    @SubscribeEvent public static void logout(net.minecraftforge.client.event.ClientPlayerNetworkEvent.LoggingOut e){
        modeOwner=null;five=false;HELD.clear();
    }
    public record HeldPose(Vec3 position,float yaw,float pitch,int slot) {}

    private MagnetoHeldClient(){}
    private static void attach(ClientLevel level){
        if(world.get()!=level){HELD.clear();world=new WeakReference<>(level);}
    }
    public static void accept(int projectileId,UUID projectileUuid,int casterId,UUID casterUuid,int slot){
        accept(projectileId,projectileUuid,casterId,casterUuid,slot,-1,0,Vec3.ZERO,false);
    }
    public static void accept(int projectileId,UUID projectileUuid,int casterId,UUID casterUuid,int slot,
                              long epoch,long sample,Vec3 relative,boolean constrained){
        ClientLevel level=Minecraft.getInstance().level;
        attach(level);
        if(level==null||projectileId<0||casterId<0||projectileUuid==null||casterUuid==null||slot< -1||slot>=32)return;
        Binding old=HELD.get(projectileId);
        if(slot<0){
            if(old!=null&&old.projectile.equals(projectileUuid)&&old.ownerId==casterId&&old.owner.equals(casterUuid))
                HELD.remove(projectileId);
            MagnetoReturnRender.forget(projectileId,projectileUuid);
            return;
        }
        var item=level.getEntity(projectileId);var caster=level.getEntity(casterId);
        if(item!=null&&(!(item instanceof Projectile)||!item.getUUID().equals(projectileUuid)) ||
           caster!=null&&(!(caster instanceof Player)||!caster.getUUID().equals(casterUuid)))return;
        if(old==null&&HELD.size()>=MAX)return;
        double now=level.getGameTime()+(double)Mth.clamp(Minecraft.getInstance().getFrameTime(),0f,1f);
        boolean same=old!=null&&old.projectile.equals(projectileUuid)&&old.owner.equals(casterUuid)&&old.slot==slot&&old.ownerId==casterId;
        Binding b=same?old:new Binding(projectileUuid,casterId,casterUuid,slot);
        if(same&&epoch>=0&&b.epoch==epoch&&sample<b.sample)return;
        boolean modeChange=same&&b.epoch!=epoch;
        var player=caster instanceof Player pl?pl:null;
        float partial=(float)(now-level.getGameTime());
        boolean retarget=epoch>=0&&(!same||b.epoch!=epoch||constrained||b.constrained);
        HeldPose previous=null;
        if(same&&player!=null&&(retarget||modeChange))previous=present(b,player,partial,now);
        if(modeChange&&previous!=null){b.fromYaw=previous.yaw;b.fromPitch=previous.pitch;b.turning=now;}
        if(epoch>=0&&(!same||modeChange))b.clockBias=sample-level.getGameTime();
        if(retarget||(epoch<0&&modeChange)){
            Vec3 rel=previous!=null?previous.position.subtract(player.getEyePosition(partial)):relative;
            b.from=rel;b.to=relative;b.change=now;b.blend=epoch<0?7:previous==null?0:2;
        }
        b.epoch=epoch;b.constrained=constrained;b.sample=sample;b.stamp=level.getGameTime();
        HELD.put(projectileId,b);
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent tick){
        if(tick.phase!=TickEvent.Phase.END)return;
        ClientLevel level=Minecraft.getInstance().level;attach(level);
        if(level==null||HELD.isEmpty())return;
        long now=level.getGameTime();
        HELD.entrySet().removeIf(entry->{
            Binding b=entry.getValue();
            if(now<b.stamp||now-b.stamp>LEASE)return true;
            var item=level.getEntity(entry.getKey());var caster=level.getEntity(b.ownerId);
            return item!=null&&(item.isRemoved()||!b.projectile.equals(item.getUUID())) ||
                caster!=null&&(!(caster instanceof Player)||!caster.isAlive()||!b.owner.equals(caster.getUUID()));
        });
    }

    public static HeldPose pose(Projectile item,float partial){
        if(item==null||item.level()!=world.get()||item.isRemoved())return null;
        Binding b=HELD.get(item.getId());
        if(b==null||!b.projectile.equals(item.getUUID()))return null;
        long age=item.level().getGameTime()-b.stamp;
        if(age<0||age>LEASE||!(item.level().getEntity(b.ownerId) instanceof Player caster)||
            !b.owner.equals(caster.getUUID())||!caster.isAlive())return null;
        float pt=Mth.clamp(partial,0,1);
        return present(b,caster,pt,item.level().getGameTime()+(double)pt);
    }
    private static HeldPose present(Binding b,Player caster,float pt,double now){
        float yaw=caster==Minecraft.getInstance().player?caster.getViewYRot(pt):Mth.rotLerp(pt,caster.yRotO,caster.getYRot());
        float pitch=caster==Minecraft.getInstance().player?caster.getViewXRot(pt):Mth.lerp(pt,caster.xRotO,caster.getXRot());
        Vec3 look=Vec3.directionFromRotation(pitch,yaw);
        Vec3 eye=caster.getEyePosition(pt);
        Vec3 target;
        float shownYaw=-yaw,shownPitch=-pitch;
        if(b.epoch>=0){
            double time=now+b.clockBias;
            Vec3 ideal=MagnetoInterceptPattern.orbitPosition(Vec3.ZERO,b.slot,time);
            target=b.constrained?b.to:ideal;
            // The tangent keeps the real arrow/trident nose on its path, not on the caster's gaze.
            Vec3 d=MagnetoInterceptPattern.orbitPosition(Vec3.ZERO,b.slot,time+.04)
                .subtract(MagnetoInterceptPattern.orbitPosition(Vec3.ZERO,b.slot,time-.04));
            shownYaw=(float)Math.toDegrees(Math.atan2(d.x,d.z));
            shownPitch=(float)Math.toDegrees(Math.atan2(d.y,d.horizontalDistance()));
        }else target=MagnetoHeldLayout.slot(Vec3.ZERO,look,yaw,b.slot);
        double t=b.blend<=0?1:Mth.clamp((now-b.change)/b.blend,0.,1.);
        if(t<1)target=MagnetoInterceptPattern.transitionPosition(Vec3.ZERO,b.from,target,b.slot,t);
        float turn=Mth.clamp((float)((now-b.turning)/6),0,1);
        if(turn<1){shownYaw=Mth.rotLerp(turn,b.fromYaw,shownYaw);shownPitch=Mth.lerp(turn,b.fromPitch,shownPitch);}
        return new HeldPose(eye.add(target),shownYaw,shownPitch,b.slot);
    }

    public static Vec3 position(Projectile item,float partial){
        HeldPose pose=pose(item,partial);
        return pose==null?null:pose.position;
    }

    /** Match LevelRenderer.renderEntity's xOld inputs; xo can belong to a different native tick. */
    static Vec3 vanillaPosition(Projectile item,float pt){
        return new Vec3(Mth.lerp((double)pt,item.xOld,item.getX()),Mth.lerp((double)pt,item.yOld,item.getY()),
            Mth.lerp((double)pt,item.zOld,item.getZ()));
    }

    public static void apply(Projectile item,float pt,PoseStack stack){
        HeldPose held=pose(item,pt);
        if(held==null&&!MagnetoReturnRender.has(item))return;
        Vec3 raw=vanillaPosition(item,pt);
        Vec3 target=MagnetoReturnRender.display(item,pt,raw,held==null?null:held.position);
        Vec3 shift=target.subtract(raw);
        stack.translate(shift.x,shift.y,shift.z);
        if(held==null||!(item instanceof AbstractArrow arrow))return; // TaCZ owns its own orientation convention
        // ArrowRenderer rotates by Y(yaw-90), Z(pitch+shake); TridentRenderer uses Z(pitch+90).
        // Cancel exactly that native rotation before substituting the stable caster orientation.
        float rawY=Mth.lerp(pt,item.yRotO,item.getYRot())-90;
        float rawX=Mth.lerp(pt,item.xRotO,item.getXRot());
        float extra=0;
        if(item instanceof ThrownTrident){extra=90;rawX+=90;}
        else if(arrow.shakeTime>pt){float shake=arrow.shakeTime-pt;rawX-=Mth.sin(shake*3)*shake;}
        Quaternionf nativePose=new Quaternionf().rotationY(rawY*Mth.DEG_TO_RAD).rotateZ(rawX*Mth.DEG_TO_RAD);
        Quaternionf fixed=new Quaternionf().rotationY((held.yaw-90)*Mth.DEG_TO_RAD)
            .rotateZ((held.pitch+extra)*Mth.DEG_TO_RAD).mul(nativePose.conjugate());
        stack.mulPose(fixed);
    }
}