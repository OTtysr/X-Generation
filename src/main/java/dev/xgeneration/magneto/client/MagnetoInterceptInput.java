package dev.xgeneration.magneto.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.xgeneration.XGeneration;
import dev.xgeneration.magneto.MagnetoInterceptNet;
import dev.xgeneration.magneto.MagnetoPreview;
import dev.xgeneration.magneto.MagnetoProgression;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.client.PalladiumKeyMappings;
import net.threetag.palladium.client.screen.AbilityBarRenderer;
import net.threetag.palladium.network.AbilityKeyPressedMessage;
import net.threetag.palladium.power.ability.AbilityReference;
import org.lwjgl.glfw.GLFW;

/** Native Attack/Use are claimed only by an active magnetic field or a controllable gathered mass. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class MagnetoInterceptInput {
    private static final AbilityReference INTERCEPT =
        new AbilityReference(MagnetoPreview.POWER_ID, MagnetoPreview.INTERCEPT);
    private static final AbilityReference GATHER =
        new AbilityReference(MagnetoPreview.POWER_ID, MagnetoPreview.GATHER);
    private static LocalPlayer owner;
    private static ClientLevel world;
    private static boolean useSeen;
    // Consume any vanilla use/repeats queued by an already routed raw press (even a sub-tick tap).
    private static boolean claimedUsePress;
    // Native interactions can repeat across hands and ticks; only send the initial edge.
    private static boolean attackSeen;
    private static boolean needsFreshPress;
    private static boolean lastHeld;
    private static InputConstants.Key modeKey;
    private record InterceptUse(boolean crouch,int expires) {}
    private static InterceptUse queuedInterceptUse;
    private static void requestInterceptUse(Minecraft mc) {
        queuedInterceptUse=new InterceptUse(mc.options.keyShift.isDown(),owner.tickCount+3);
        flushInterceptUse(mc);
    }
    private static void flushInterceptUse(Minecraft mc) {
        var click=queuedInterceptUse;
        if(click==null)return;
        if(!interceptAction(mc,mc.options.keyUse) || mc.options.keyShift.isDown()!=click.crouch()
                || owner.tickCount>click.expires()) { queuedInterceptUse=null; return; }
        // Let vanilla send the real crouch before the Use intent. Never spoof a stance or extract on a failed orbit.
        if(owner.isShiftKeyDown()!=click.crouch())return;
        queuedInterceptUse=null;
        if(click.crouch())MagnetoInterceptNet.sendOrbit();else MagnetoInterceptNet.sendRetrieve();
    }
    private record ShapeClick(boolean fromSpikes,boolean crouch,int expires) {}
    private static ShapeClick queuedShape;
    private static boolean chargeSent;
    private static int nextChargePulse;
    private static final int KEEP_INTERVAL=5;

    private MagnetoInterceptInput() {}

    private static void updateOwner(Minecraft mc) {
        if (owner != mc.player || world != mc.level) {
            owner = mc.player;
            world = mc.level;
            claimedUsePress=false;
            modeKey=null; queuedInterceptUse=null;
            useSeen = mc.options.keyUse.isDown();
            attackSeen = mc.options.keyAttack.isDown();
            needsFreshPress = lastHeld = chargeSent = false;
            queuedShape=null;
            MagnetoBlockControlInput.reset();
        }
    }

    private static boolean inGame(Minecraft mc) {
        return owner != null && world != null && mc.getConnection() != null && mc.screen == null
            && mc.isWindowActive() && owner.isAlive() && !owner.isSpectator();
    }

    private static KeyMapping selectedKey(AbilityReference reference, boolean requireActive) {
        var list = AbilityBarRenderer.getSelectedList();
        var keys = PalladiumKeyMappings.ABILITY_KEYS;
        if (list == null || keys == null) return null;
        var entries = list.getDisplayedAbilities();
        for (int i = 0; i < Math.min(keys.length, entries.length); i++) {
            var entry = entries[i];
            if (entry == null || !reference.equals(entry.getReference())) continue;
            var key = keys[i];
            return entry.isUnlocked() && (!requireActive || entry.isEnabled()) && key != null && !key.isUnbound()
                ? key : null;
        }
        return null;
    }

    static boolean holdingBankSlot(Minecraft mc) {
        if(!inGame(mc) || needsFreshPress)return false;
        var key=selectedKey(GATHER,false);
        return key!=null && key.isDown() && !MagnetoBlockControlInput.visibleOrPending(mc) && !MagnetoBlockControlInput.inTransit(mc);
    }

    private static boolean interceptAction(Minecraft mc,KeyMapping action) {
        if (!inGame(mc) || modeKey!=null || needsFreshPress || action.isUnbound() || MagnetoGatherOrbClient.controllable(owner)) return false;
        var field=selectedKey(INTERCEPT,true);
        if (field==null || !field.isDown() || field.getKey().equals(action.getKey())) return false;
        // At level one Use still interacts with the world as usual.
        return action!=mc.options.keyUse || MagnetoProgression.isLevelTwo(owner);
    }
    private static boolean gatherAction(Minecraft mc,KeyMapping action) {
        if (!inGame(mc) || needsFreshPress || action.isUnbound() || !MagnetoGatherOrbClient.controllable(owner)) return false;
        var gather=selectedKey(GATHER,false);
        // The collecting key itself is not an independent native Attack/Use press.
        return gather!=null && !gather.isDown() && !gather.getKey().equals(action.getKey());
    }

    /** Important: Attack + native slot two may start at zero bank and with no previous ball. */
    private static boolean chargingSlot(Minecraft mc) {
        var attack=mc.options.keyAttack;
        if(!inGame(mc)||needsFreshPress||attack.isUnbound()||MagnetoBlockControlInput.overridesCharge(mc))return false;
        var collect=selectedKey(GATHER,false);
        return collect!=null && collect.isDown() && !collect.getKey().equals(attack.getKey())
            && !interceptAction(mc,attack);
    }

    private static void stopCharge(Minecraft mc) {
        if(!chargeSent)return;
        chargeSent=false;
        if(mc.getConnection()!=null)MagnetoInterceptNet.stopOrbCharge();
    }

    private static void updateCharge(Minecraft mc) {
        if(!mc.options.keyAttack.isDown() || !chargingSlot(mc)){stopCharge(mc);return;}
        // Disarm the shot until physical Attack release, even when slot two is released first.
        attackSeen=true;
        int now=owner.tickCount;
        if(!chargeSent) {
            chargeSent=true;
            nextChargePulse=now+KEEP_INTERVAL;
            MagnetoInterceptNet.startOrbCharge();
        } else if(now-nextChargePulse>=0) {
            nextChargePulse=now+KEEP_INTERVAL;
            MagnetoInterceptNet.keepOrbCharge();
        }
    }
    /** An Attack has one meaning captured at its physical edge, never recomputed from a later pose. */
    private static void requestShapeAttack(Minecraft mc) {
        if(queuedShape!=null)return;
        queuedShape=new ShapeClick(MagnetoGatherOrbClient.spiked(owner),mc.options.keyShift.isDown(),owner.tickCount+2);
        flushShapeAttack(mc);
    }

    private static void flushShapeAttack(Minecraft mc) {
        var click=queuedShape;
        if(click==null)return;
        if(!gatherAction(mc,mc.options.keyAttack) || MagnetoGatherOrbClient.shielded(owner)
                || MagnetoGatherOrbClient.spiked(owner)!=click.fromSpikes() || mc.options.keyShift.isDown()!=click.crouch()
                || owner.tickCount>click.expires()) {queuedShape=null;return;}
        // Simultaneous crouch+Attack: let vanilla send the stance first instead of forging a crouch packet.
        if(owner.isShiftKeyDown()!=click.crouch())return;
        queuedShape=null;
        if(click.crouch()) {
            if(click.fromSpikes())MagnetoInterceptNet.rejoinGatherBall();
            else MagnetoInterceptNet.spreadGatherSpikes();
        } else if(click.fromSpikes())MagnetoInterceptNet.launchGatherSpikes();
        else MagnetoInterceptNet.launchGatherBall();
    }

    private static void consume(InputEvent.InteractionKeyMappingTriggered event) {
        event.setSwingHand(false);
        event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void use(InputEvent.InteractionKeyMappingTriggered event) {
        if ((!event.isUseItem() && !event.isAttack()) || event.isCanceled()) return;
        var mc = Minecraft.getInstance();
        updateOwner(mc);
        boolean attack=event.isAttack();
        if(!attack && claimedUsePress && inGame(mc)) {consume(event);return;}
        var key=attack?mc.options.keyAttack:mc.options.keyUse;
        boolean newEdge=attack?!attackSeen:!useSeen;
        if (attack) attackSeen=true;
        else useSeen=true;
        if (inGame(mc) && !needsFreshPress && !key.isUnbound()
                && (MagnetoBlockControlInput.visibleOrPending(mc) || !interceptAction(mc,key))
                && MagnetoBlockControlInput.button(mc,selectedKey(GATHER,false),attack,newEdge)) {
            queuedShape=null;
            stopCharge(mc);
            consume(event);
        } else if (attack && chargingSlot(mc)) {
            updateCharge(mc);
            consume(event);
        } else if (gatherAction(mc,key)) {
            // A shield folds on the first Attack, and only a new physical press launches the ball.
            if (newEdge) {
                boolean shield=MagnetoGatherOrbClient.shielded(owner);
                if (attack) {
                    if (shield) MagnetoInterceptNet.restoreGatherBall();
                    else requestShapeAttack(mc);
                } else if (!shield && !MagnetoGatherOrbClient.spiked(owner)) MagnetoInterceptNet.deployGatherShield();
            }
            consume(event);
        } else if (interceptAction(mc,key)) {
            if (newEdge) {
                if (attack) MagnetoInterceptNet.sendFire();
                else requestInterceptUse(mc);
            }
            consume(event);
        }
    }
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void scroll(InputEvent.MouseScrollingEvent event) {
        var mc=Minecraft.getInstance();
        updateOwner(mc);
        if (!event.isCanceled() && inGame(mc) && !needsFreshPress
                && MagnetoBlockControlInput.scroll(mc,selectedKey(GATHER,false),event.getScrollDelta()))
            event.setCanceled(true);
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        var mc = Minecraft.getInstance();
        updateOwner(mc);
        if (inGame(mc)) {
            var interceptKey = selectedKey(INTERCEPT, false);
            var gatherKey = selectedKey(GATHER, false);
            boolean lostRetainedPage=(MagnetoGatherOrbClient.controllable(owner) || MagnetoBlockControlInput.visibleOrPending(mc)) && gatherKey==null;
            if (!needsFreshPress && (lostRetainedPage || (interceptKey == null && gatherKey == null && lastHeld))) {
                // The newly selected power page doesn't deliver the old slot's release.
                suspend();
            } else {
                lastHeld = (interceptKey != null && interceptKey.isDown()) || (gatherKey != null && gatherKey.isDown());
            }
        } else if (owner != null && world != null && mc.getConnection() != null && !needsFreshPress
                && (lastHeld || MagnetoGatherOrbClient.controllable(owner) || MagnetoBlockControlInput.visibleOrPending(mc) || selectedKey(INTERCEPT, true) != null || selectedKey(GATHER, true) != null)) {
            // Palladium may also skip a release while a menu is open.
            suspend();
        }
        if(inGame(mc) && !needsFreshPress) MagnetoBlockControlInput.tick(mc,selectedKey(GATHER,false));
        updateCharge(mc);
        flushShapeAttack(mc);
        flushInterceptUse(mc);
        if (!mc.options.keyAttack.isDown()) attackSeen=false;
        else if (!interceptAction(mc,mc.options.keyAttack) && !gatherAction(mc,mc.options.keyAttack)) attackSeen=true;
        if (!mc.options.keyUse.isDown()) {
            useSeen = false;
        } else if (!interceptAction(mc,mc.options.keyUse) && !gatherAction(mc,mc.options.keyUse)) {
            useSeen = true;

        }
    }

    private static void suspend() {
        needsFreshPress = true;
        modeKey=null; queuedInterceptUse=null;
        lastHeld = false;
        MagnetoBlockControlInput.cancelCharge(Minecraft.getInstance());
        MagnetoBlockControlInput.stopSizing(Minecraft.getInstance());
        MagnetoBlockControlInput.reset();
        MagnetoInterceptNet.sendSuspend();
    }

    private static void edge(int action, InputConstants.Key key) {
        var mc = Minecraft.getInstance();
        updateOwner(mc);
        if(modeKey!=null && modeKey.equals(key) && action==GLFW.GLFW_RELEASE) {
            modeKey=null;
            if(inGame(mc) && !needsFreshPress)new AbilityKeyPressedMessage(INTERCEPT,false).send();
        }
        if(action==GLFW.GLFW_PRESS && modeKey==null && inGame(mc) && mc.getOverlay()==null) {
            var slot=selectedKey(INTERCEPT,false);
            if(slot!=null && slot.isActiveAndMatches(key) && !mc.options.keyShift.isUnbound() && !mc.options.keyShift.getKey().equals(key) && mc.options.keyShift.isDown()) {
                if(needsFreshPress){needsFreshPress=false;MagnetoInterceptNet.sendResume();}
                modeKey=key;
                MagnetoInterceptNet.selectVolleyMode();
                new AbilityKeyPressedMessage(INTERCEPT,true).send();
                return; // Native duplicate press is ignored server-side until release; GLFW_REPEAT never switches.
            }
        }
        // Focus/menu loss deliberately retains physical blocks, but invalidates the throw lease.
        // A NEW bound Attack/Use press on that same ability page can operate the retained group.
        // Never resume on gaining focus, a polling tick, a queued vanilla click, key repeat, or release.
        if(action==GLFW.GLFW_PRESS && needsFreshPress && inGame(mc) && mc.getOverlay()==null
                && MagnetoBlockControlClient.isHolding(owner)) {
            var slot=selectedKey(GATHER,false);
            boolean attack=mc.options.keyAttack.isActiveAndMatches(key), use=mc.options.keyUse.isActiveAndMatches(key);
            if(slot!=null && !slot.getKey().equals(key) && (attack || use)) {
                needsFreshPress=false;
                MagnetoInterceptNet.sendResume(); // ordered before any new charge/return intent
                if(attack) attackSeen=false;

            }
        }
        if(action==GLFW.GLFW_PRESS && mc.options.keyUse.getKey().equals(key)) {
            // Route a real press even during vanilla's use delay. The old path waited for
            // startUseItem: a quick second click could be counted as already down before it arrived.
            claimedUsePress=false;
            if(inGame(mc) && !needsFreshPress && mc.getOverlay()==null && mc.options.keyUse.isActiveAndMatches(key)) {
                var slot=selectedKey(GATHER,false);
                if(slot!=null && !slot.getKey().equals(key)
                        && (MagnetoBlockControlInput.visibleOrPending(mc) || !interceptAction(mc,mc.options.keyUse))
                        && MagnetoBlockControlInput.button(mc,slot,false,true)) {
                    claimedUsePress=true; useSeen=true; queuedShape=null;
                    stopCharge(mc);
                } else if(interceptAction(mc,mc.options.keyUse)) {
                    claimedUsePress=true; useSeen=true; requestInterceptUse(mc);
                }
            }
        }
        if(mc.options.keyAttack.getKey().equals(key) && (action==GLFW.GLFW_PRESS || action==GLFW.GLFW_RELEASE)) {
            var slot=inGame(mc) && !needsFreshPress ? selectedKey(GATHER,false) : null;
            boolean valid=slot!=null && !slot.getKey().equals(key) && !mc.player.isUsingItem();
            MagnetoBlockControlInput.physicalAttack(mc,action==GLFW.GLFW_PRESS,valid);
        }
        if (action == GLFW.GLFW_RELEASE) {
            if (mc.options.keyUse.getKey().equals(key)) {useSeen=false; MagnetoBlockControlInput.released(false);}
            if (mc.options.keyAttack.getKey().equals(key)) {
                attackSeen=false;
                stopCharge(mc);
            } else if(chargeSent) {
                var collect=selectedKey(GATHER,false);
                if(collect==null || collect.getKey().equals(key))stopCharge(mc);
            }
        }
        if (action != GLFW.GLFW_PRESS || !needsFreshPress || !inGame(mc)) return;
        var reference = INTERCEPT;
        var abilityKey = selectedKey(reference, false);
        if (abilityKey == null || !abilityKey.isActiveAndMatches(key)) {
            reference = GATHER;
            abilityKey = selectedKey(reference, false);
            if (abilityKey == null || !abilityKey.isActiveAndMatches(key)) return;
        }
        needsFreshPress = false;
        MagnetoInterceptNet.sendResume();
        // A native press after the raw physical edge covers Palladium's stale pre-menu latch.
        // The regular next-tick copy of the same press is harmless.
        new AbilityKeyPressedMessage(reference, true).send();
    }

    @SubscribeEvent
    public static void keyboard(InputEvent.Key event) {
        edge(event.getAction(), InputConstants.getKey(event.getKey(), event.getScanCode()));
    }

    @SubscribeEvent
    public static void mouse(InputEvent.MouseButton.Post event) {
        edge(event.getAction(), InputConstants.Type.MOUSE.getOrCreate(event.getButton()));
    }
}
