package dev.xgeneration.iceman.client;

import dev.xgeneration.XGeneration;
import dev.xgeneration.iceman.IceStatus;
import dev.xgeneration.iceman.Iceman;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.MovementInputUpdateEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Crouch is thrust, not vanilla creative fly-down. Horizontal motion follows yaw only. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class IceFlightClient {
    private static final int DOUBLE_JUMP_WINDOW = 8;
    private static LocalPlayer local;
    private static ClientLevel localLevel;
    private static boolean sent, driven, jumpWasDown;
    private static int lease, liftTicks;
    private static long firstJump = -1;
    private IceFlightClient() {}

    private static void updateContext(Minecraft mc) {
        if(mc.player==local && mc.level==localLevel) return;
        local=mc.player;
        localLevel=mc.level;
        sent=false;
        driven=false;
        lease=liftTicks=0;
        firstJump=-1;
        jumpWasDown=mc.options.keyJump.isDown();
    }

    private static boolean canToggle(Minecraft mc) {
        return local!=null && localLevel!=null && mc.getConnection()!=null && mc.screen==null
            && local.isAlive() && !local.isSpectator() && !local.isPassenger() && !local.isSleeping()
            && Iceman.powered(local) && Iceman.iceForm(local) && mc.options.keyShift.isDown();
    }

    private static void detectDoubleJump(Minecraft mc, MovementInputUpdateEvent e) {
        boolean down=mc.options.keyJump.isDown();
        boolean pressed=down && !jumpWasDown;
        jumpWasDown=down;
        if(!canToggle(mc)) {
            firstJump=-1;
            return;
        }
        long now=localLevel.getGameTime();
        if(firstJump>=0 && (now<firstJump || now-firstJump>DOUBLE_JUMP_WINDOW)) firstJump=-1;
        if(!pressed) return;
        if(firstJump>=0) {
            firstJump=-1;
            // Consume only the second qualifying jump so creative double-jump cannot
            // toggle vanilla flight too. The first tap keeps its normal jump behavior.
            e.getInput().jumping=false;
            IceStatus.sendFlightToggle();
        } else {
            firstJump=now;
        }
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e) {
        if(e.phase!=TickEvent.Phase.END) return;
        var mc=Minecraft.getInstance();
        updateContext(mc);
        if(!canToggle(mc)) {
            firstJump=-1;
            jumpWasDown=mc.options.keyJump.isDown();
        }
        if(local==null || mc.getConnection()==null) return;
        boolean held=mc.screen==null && local.isAlive() && !local.isSpectator() &&
            IceStatus.clientFlightArmed() && Iceman.iceForm(local) && mc.options.keyShift.isDown();
        if(held!=sent || (held && ++lease>=5)){
            sent=held;
            lease=0;
            IceStatus.sendFlightInput(held);
        }
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void move(MovementInputUpdateEvent e) {
        var mc=Minecraft.getInstance();
        if(e.getEntity()!=mc.player || mc.player==null) return;
        updateContext(mc);
        detectDoubleJump(mc,e);
        var player=mc.player;
        boolean active=IceStatus.clientGliding(player) && player.getAbilities().flying;
        if(!active){
            if(driven){
                var v=player.getDeltaMovement();
                player.setDeltaMovement(v.x*.14,Math.min(0,v.y),v.z*.14);
            }
            driven=false;liftTicks=0;
            return;
        }
        if(!driven && (player.onGround() || player.isInWater())) liftTicks=4;
        driven=true;
        var input=e.getInput();
        input.leftImpulse=input.forwardImpulse=0;
        input.up=input.down=input.left=input.right=input.jumping=input.shiftKeyDown=false;
        Iceman.driveFlight(player,player.onGround() || player.isInWater() || liftTicks-- > 0);
    }
}