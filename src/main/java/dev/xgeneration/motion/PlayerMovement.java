package dev.xgeneration.motion;

import java.util.WeakHashMap;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import static dev.xgeneration.motion.MotionMixer.*;

/** Optional vanilla movement preview. Does not inspect powers or change player state. */
final class PlayerMovement {
    private static final WeakHashMap<AbstractClientPlayer,PlayerMovement> states=new WeakHashMap<>();
    private int tick=-1, hurt;
    private boolean swinging;

    private static Grip grip(net.minecraft.world.item.ItemStack stack) {
        var id=net.minecraftforge.registries.ForgeRegistries.ITEMS.getKey(stack.getItem());
        if(id==null || !"xgeneration".equals(id.getNamespace())) return Grip.FREE;
        return switch(id.getPath()) {
            case "desert_eagle" -> Grip.PISTOL;
            case "uzi" -> Grip.SMG;
            case "shotgun" -> Grip.SHOTGUN;
            case "gatling" -> Grip.ROTARY;
            case "frag_grenade" -> Grip.SINGLE;
            default -> Grip.FREE;
        };
    }

    static void update(AbstractClientPlayer p) {
        if(!p.isAlive() || p.isPassenger() || p.isSwimming() || p.isFallFlying()
                || p.isSleeping() || p.isUsingItem() || p.getAbilities().flying) {
            states.remove(p);
            PlayerMotion.publish(p,null);
            return;
        }
        var state=states.computeIfAbsent(p,key -> new PlayerMovement());
        if(state.tick==p.tickCount) return;
        state.tick=p.tickCount;
        var track=PlayerMotion.track(p);
        double speed=Math.min(1,p.getDeltaMovement().horizontalDistance()/.28);
        double turn=Mth.clamp(Mth.wrapDegrees(p.yBodyRot-p.yBodyRotO)/24,-1,1);
        boolean left=p.getMainArm()==HumanoidArm.LEFT;
        Grip hold=grip(p.getMainHandItem());
        if(hold==Grip.FREE && p.getMainHandItem().isEmpty()) {
            hold=grip(p.getOffhandItem());
            left=!left;
        }
        if(hold!=Grip.FREE && !p.getMainHandItem().isEmpty() && !p.getOffhandItem().isEmpty())
            hold=Grip.SINGLE;
        track.update(new Input(speed,turn,p.isCrouching()?1:0,p.onGround()?0:1,0,1,1,hold,left));
        if(p.hurtTime>state.hurt) track.mixer().hit(false,1);
        else if(p.swinging && !state.swinging && p.getMainHandItem().isEmpty())
            track.mixer().play(Clip.LIGHT,left);
        state.swinging=p.swinging;
        state.hurt=p.hurtTime;
    }
}
