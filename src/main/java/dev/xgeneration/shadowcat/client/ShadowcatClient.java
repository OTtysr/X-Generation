package dev.xgeneration.shadowcat.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.xgeneration.XGeneration;
import dev.xgeneration.shadowcat.Shadowcat;
import dev.xgeneration.shadowcat.ShadowcatDive;
import dev.xgeneration.shadowcat.ShadowcatNet;
import dev.xgeneration.shadowcat.ShadowcatProgress;
import java.util.ArrayDeque;
import net.minecraft.client.Minecraft;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.EntityHitResult;
import net.threetag.palladium.client.PalladiumKeyMappings;
import net.threetag.palladium.client.screen.AbilityBarRenderer;
import net.threetag.palladium.power.ability.AbilityReference;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.MovementInputUpdateEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

/** Sample the native, remappable slot, but only if the selected page actually assigns it to Kitty. */
@Mod.EventBusSubscriber(modid=XGeneration.ID, value=Dist.CLIENT)
public final class ShadowcatClient {
    private static final AbilityReference PHASE = new AbilityReference(XGeneration.id("shadowcat"), "phase");
    private static final int TAP_TICKS=6;
    private enum Mode { HELD, LATCHED }
    private static LocalPlayer owner;
    private static ClientLevel world;
    private static boolean wasDown, closeOnRelease, confirmed;
    private static Mode intent;
    private static long pressedAt;
    private static int nextRequest, request, closingRequest, waiting, renew;
    private static int verticalSent,verticalTicks;
    private static boolean verticalDriven,jumpConsumed,downWasSampled,useWasDown;
    private static final ArrayDeque<Integer> GRAB_CLICKS=new ArrayDeque<>(2);
    private ShadowcatClient() {}

    private static KeyMapping key() {
        var keys=PalladiumKeyMappings.ABILITY_KEYS;
        return keys==null || keys.length==0 ? null : keys[0];
    }
    private static boolean keyDown() {
        var k=key();
        return k!=null && !k.isUnbound() && k.isDown();
    }
    private static boolean selected() {
        var list=AbilityBarRenderer.getSelectedList();
        if (list==null) return false;
        var a=list.getDisplayedAbilities();
        return a.length>0 && a[0]!=null && a[0].isUnlocked() && PHASE.equals(a[0].getReference());
    }
    private static boolean available(Minecraft mc) {
        return owner!=null && world!=null && owner==mc.player && world==mc.level && mc.getConnection()!=null
            && mc.screen==null && mc.isWindowActive() && owner.isAlive() && !owner.isSpectator()
            && !owner.isPassenger() && !owner.isSleeping() && Shadowcat.powered(owner) && selected();
    }
    private static void resetInput() {
        intent=null; confirmed=false; closeOnRelease=false; request=waiting=renew=0;
    }
    private static void stop(Minecraft mc, boolean release) {
        if(intent==null) return;
        closingRequest=request;
        vertical(mc,0,0,false);
        resetInput();
        if(mc.getConnection()!=null) {
            if(release) ShadowcatNet.sendInput(false);
            else ShadowcatNet.sendCancel();
        }
    }
    private static void press(Minecraft mc) {
        if(!available(mc)) return;
        if(intent!=null) {
            // Already latched: this gesture keeps phase while physically held and
            // closes on release. A quick click therefore acts as the off switch.
            if(intent==Mode.LATCHED) closeOnRelease=true;
            return;
        }
        // Starts after our ordered release/cancel can precede the old OFF reply,
        // but never take over a passenger, recovery or somebody else's request.
        if(Shadowcat.active(owner)) {
            int running=ShadowcatNet.clientPhaseRequest(owner);
            if(running==0 || running!=closingRequest) return;
        }
        closingRequest=0;
        request=nextRequest=nextRequest==Integer.MAX_VALUE?1:nextRequest+1;
        intent=Mode.HELD;
        pressedAt=world.getGameTime();
        ShadowcatNet.sendStart(request);
    }
    private static void release(Minecraft mc) {
        if(intent==null) return;
        if(!available(mc)) { stop(mc,false); return; }
        if(intent==Mode.LATCHED) {
            if(closeOnRelease) stop(mc,false);
            return;
        }
        long duration=world.getGameTime()-pressedAt;
        if(duration>=0 && duration<TAP_TICKS) {
            // Promote this exact request, which may still be waiting for its HOLD
            // ACK. The server does not restart, charge again or re-link a passenger.
            intent=Mode.LATCHED;
            confirmed=false; waiting=0;
            ShadowcatNet.sendLatch(request);
        } else stop(mc,true);
    }
    private static boolean canDive(Minecraft mc) {
        return available(mc) && intent!=null && ShadowcatNet.clientOwnedPhase(owner)
            && ShadowcatNet.clientPhaseRequest(owner)==request;
    }
    private static void vertical(Minecraft mc,int keys,int prediction,boolean tick) {
        ShadowcatDive.clientIntent(prediction);
        // Send before vanilla puts the corresponding move on the connection. Keep the
        // short server lease alive only while there is real input to renew.
        if(keys!=verticalSent || (tick && keys!=0 && ++verticalTicks>=4)) {
            if(mc.getConnection()!=null) ShadowcatNet.sendVertical(keys);
            verticalSent=keys; verticalTicks=0;
        }
    }
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void verticalMove(MovementInputUpdateEvent event) {
        var mc=Minecraft.getInstance();
        var p=mc.player;
        if(p==null || event.getEntity()!=p) return;
        var input=event.getInput();
        boolean up=mc.options.keyJump.isDown();
        if(!up) jumpConsumed=false;
        boolean driving=canDive(mc);
        boolean inSolid=driving&&ShadowcatDive.canRise(p);
        boolean down=driving&&input.shiftKeyDown&&p.getXRot()>=ShadowcatDive.DOWN_PITCH;
        boolean downReady=down&&downWasSampled;
        downWasSampled=down;
        int keys=driving?(up?(down?2:1):down?-1:0):0;
        // Vanilla sends the sneak/rotation update after this input hook. Delay
        // just descent prediction for one tick, preserving vanilla outside until then.
        int prediction=down&&!downReady?(up?1:0):keys;
        vertical(mc,keys,prediction,true);

        // This press was used to climb, not jump. Don't let held Space turn back
        // into a vanilla jump when the player's head and feet leave the wall.
        if(inSolid&&up) jumpConsumed=true;
        if(jumpConsumed || inSolid) input.jumping=false;
        double speed=driving?ShadowcatDive.clientVelocity(p):Double.NaN;
        var velocity=p.getDeltaMovement();
        if(Double.isFinite(speed)) {
            p.setDeltaMovement(velocity.x,speed,velocity.z);
            verticalDriven=true;
        } else if(verticalDriven) {
            // Cancel only the residual small phase boost, not a separate attack/launch.
            if(velocity.y>0 && velocity.y<.24)
                p.setDeltaMovement(velocity.x,0,velocity.z);
            verticalDriven=false;
        }
    }
    private static boolean canGrab(Minecraft mc) {
        return canDive(mc) && ShadowcatProgress.level(owner)>=2;
    }
    private static void captureGrab(Minecraft mc) {
        if(!canGrab(mc) || (!owner.isShiftKeyDown() && !mc.options.keyShift.isDown()) || GRAB_CLICKS.size()>=4)
            return;
        if(mc.hitResult instanceof EntityHitResult hit && hit.getEntity() instanceof Player target
                && target!=owner && target.isAlive() && target.level()==world)
            GRAB_CLICKS.addLast(target.getId());
    }
    private static void grabKey(Minecraft mc,int action,InputConstants.Key code) {
        var use=mc.options.keyUse;
        if(use.isUnbound() || !use.getKey().equals(code)) return;
        if(action==GLFW.GLFW_RELEASE) useWasDown=false;
        else if(action==GLFW.GLFW_PRESS && use.isActiveAndMatches(code)) {
            if(!useWasDown) captureGrab(mc);
            useWasDown=true;
        }
    }
    private static void flushGrab(Minecraft mc,boolean useDown) {
        if(canGrab(mc)) {
            // Handle native code-set input too. Physical events above catch short taps
            // that both start and end between ticks. Neither path repeats a held key.
            if(useDown && !useWasDown) captureGrab(mc);
            // Vanilla sends its crouch command before END, so same-tick crouch-right
            // click is still validated as a crouch server-side.
            if(owner.isShiftKeyDown()) while(!GRAB_CLICKS.isEmpty())
                ShadowcatNet.sendGrabClick(GRAB_CLICKS.removeFirst());
        }
        GRAB_CLICKS.clear();
        useWasDown=useDown;
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        owner=null; world=null; wasDown=useWasDown=false; resetInput(); closingRequest=0; GRAB_CLICKS.clear();
        verticalSent=verticalTicks=0; verticalDriven=jumpConsumed=downWasSampled=false; ShadowcatDive.clientIntent(0);
        ShadowcatAppearance.reset();
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e) {
        if (e.phase!=TickEvent.Phase.END) return;
        var mc=Minecraft.getInstance();
        boolean down=keyDown(),useDown=mc.options.keyUse.isDown();
        if(owner!=mc.player || world!=mc.level) {
            stop(mc,false); vertical(mc,0,0,false); closingRequest=0; verticalDriven=jumpConsumed=downWasSampled=false;
            owner=mc.player; world=mc.level; wasDown=down; useWasDown=useDown; GRAB_CLICKS.clear();
            ShadowcatAppearance.reset();
        }
        if(owner==null || world==null || mc.getConnection()==null) return;
        ShadowcatAppearance.update(world);
        if(!available(mc)) stop(mc,false);
        else {
            if(down && !wasDown) press(mc);
            if(!down && wasDown) release(mc);
            if(intent!=null) {
                boolean current=Shadowcat.active(owner) && ShadowcatNet.clientPhaseRequest(owner)==request
                    && (ShadowcatNet.clientToggled(owner)==(intent==Mode.LATCHED));
                if(current) confirmed=true;
                if(confirmed && !current) resetInput(); // exhaustion/restoration: fresh press required
                else if(!confirmed && ++waiting>32) stop(mc,false); // rejected/lost response
                else if(++renew>=4) { renew=0; ShadowcatNet.sendInput(true); }
            }
        }
        if(!canDive(mc)) vertical(mc,0,0,false);
        flushGrab(mc,useDown);
        wasDown=down;
    }
    // Catch even a very brief click between ticks. GLFW_REPEAT is not a new edge.
    private static void edge(int action,InputConstants.Key code) {
        var mc=Minecraft.getInstance();
        grabKey(mc,action,code);
        if(action==GLFW.GLFW_RELEASE && mc.options.keyJump.getKey().equals(code)) jumpConsumed=false;
        var k=key();
        if(k==null || k.isUnbound() || !k.getKey().equals(code)) return;
        if(action==GLFW.GLFW_RELEASE) {
            if(wasDown) release(mc);
            wasDown=false;
        } else if(action==GLFW.GLFW_PRESS && k.isActiveAndMatches(code)) {
            if(!wasDown) press(mc);
            wasDown=true;
        }
    }
    @SubscribeEvent public static void keyboard(InputEvent.Key e) {
        edge(e.getAction(),InputConstants.getKey(e.getKey(),e.getScanCode()));
    }
    @SubscribeEvent public static void mouse(InputEvent.MouseButton.Post e) {
        edge(e.getAction(),InputConstants.Type.MOUSE.getOrCreate(e.getButton()));
    }
    @SubscribeEvent public static void attack(InputEvent.InteractionKeyMappingTriggered e) {
        var p=Minecraft.getInstance().player;
        if (p!=null && e.isAttack() && Shadowcat.active(p)) {e.setSwingHand(false); e.setCanceled(true);}
    }
}
