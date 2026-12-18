package dev.xgeneration.iceman.client;

import dev.xgeneration.XGeneration;
import dev.xgeneration.iceman.IceStatus;
import dev.xgeneration.iceman.Iceman;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.MovementInputUpdateEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Each crouch + double jump starts one continuous, look-directed flight. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class IceFlightClient {
    private static final int DOUBLE_JUMP_WINDOW = 8;
    private static LocalPlayer local;
    private static ClientLevel localLevel;
    private static boolean startQueued, requested, driven, jumpWasDown, crouchReleased;
    private static int lease, liftTicks, unconfirmedTicks, startSerial;
    private static long firstJump = -1;
    private IceFlightClient() {}

    private static void updateContext(Minecraft mc) {
        if(mc.player==local && mc.level==localLevel) return;
        local=mc.player;
        localLevel=mc.level;
        startQueued=requested=crouchReleased=false;
        driven=false;
        lease=liftTicks=unconfirmedTicks=0;
        firstJump=-1;
        jumpWasDown=mc.options.keyJump.isDown();
    }

    private static boolean canStart(Minecraft mc) {
        return local!=null && localLevel!=null && mc.getConnection()!=null && mc.screen==null && mc.isWindowActive()
            && local.isAlive() && !local.isSpectator() && !local.isPassenger() && !local.isSleeping()
            && Iceman.powered(local) && Iceman.iceForm(local) && !crouchReleased && mc.options.keyShift.isDown();
    }

    private static void detectDoubleJump(Minecraft mc, MovementInputUpdateEvent e) {
        boolean down=mc.options.keyJump.isDown();
        boolean pressed=down && !jumpWasDown;
        jumpWasDown=down;
        if(!canStart(mc)) {
            firstJump=-1;
            return;
        }
        if(requested || startQueued) {
            firstJump=-1;
            // Do not hand a second double-tap to vanilla creative flight either.
            e.getInput().jumping=false;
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
            startQueued=true;
        } else {
            firstJump=now;
        }
    }

    /** A late server acknowledgment never starts or resumes local input by itself. */
    public static boolean flightRequested() { return requested && startSerial!=IceStatus.clientFlightStarts(); }

    private static void endRequest(Minecraft mc) {
        startQueued=false;
        firstJump=-1;
        if(!requested) return;
        requested=false;
        lease=unconfirmedTicks=0;
        if(mc.player==local && mc.getConnection()!=null) IceStatus.sendFlightInput(false);
    }

    // Catch release/repress between game ticks. Respect remapped keyboard and mouse crouch.
    private static void crouchInput(Minecraft mc,int action) {
        if(action==org.lwjgl.glfw.GLFW.GLFW_PRESS) crouchReleased=false;
        if(action!=org.lwjgl.glfw.GLFW.GLFW_RELEASE) return;
        crouchReleased=true;
        endRequest(mc);
    }
    @SubscribeEvent public static void key(InputEvent.Key e) {
        var mc=Minecraft.getInstance();
        if(mc.options.keyShift.matches(e.getKey(),e.getScanCode())) crouchInput(mc,e.getAction());
    }
    @SubscribeEvent public static void mouse(InputEvent.MouseButton.Post e) {
        var mc=Minecraft.getInstance();
        if(mc.options.keyShift.matchesMouse(e.getButton())) crouchInput(mc,e.getAction());
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e) {
        if(e.phase!=TickEvent.Phase.END) return;
        var mc=Minecraft.getInstance();
        updateContext(mc);
        if(!canStart(mc)) {
            endRequest(mc);
            jumpWasDown=mc.options.keyJump.isDown();
            return;
        }
        if(startQueued) {
            // Vanilla has sent its crouch transition by END. Do not suppress this
            // tick's shift input due to a glide update left over from an earlier flight.
            startQueued=false;
            requested=true;
            startSerial=IceStatus.clientFlightStarts();
            lease=unconfirmedTicks=0;
            IceStatus.sendFlightStart();
            IceStatus.sendFlightInput(true);
            return;
        }
        if(!requested) return;
        // Keep the first lease alive while the start confirmation is in flight.
        // If start was refused or the server ended it, never reissue a start.
        if(flightRequested()) {
            if(!IceStatus.clientFlightActive()) { endRequest(mc); return; }
        }
        else if(++unconfirmedTicks>=40) {
            endRequest(mc);
            return;
        }
        if(++lease>=5) {
            lease=0;
            IceStatus.sendFlightInput(true);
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