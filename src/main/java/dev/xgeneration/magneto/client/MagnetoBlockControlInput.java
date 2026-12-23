package dev.xgeneration.magneto.client;

import dev.xgeneration.magneto.MagnetoGatherOrbSync.Form;
import dev.xgeneration.magneto.MagnetoInterceptNet;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

/** Client intent routing only. Never guesses which blocks are legal or moves a real block. */
public final class MagnetoBlockControlInput {
    private enum Wheel { NONE, COUNT, SHAPE, DISTANCE }
    private enum End { NONE, CHARGE, RETURN }
    private static Wheel wheel = Wheel.NONE;
    private static int detents;
    private static double fraction;
    private static boolean queuedGrab, waitingGrab, attackLatch, useLatch, endSent, previewShown;
    private static int grabAt, waitUntil, nextPulse;
    private static boolean charging, sizeLeased;
    private static int nextSizePulse;
    private static End afterGrab = End.NONE;

    private MagnetoBlockControlInput() {}

    static void reset() {
        resetWheel();
        queuedGrab = waitingGrab = attackLatch = useLatch = endSent = previewShown = false;
        afterGrab = End.NONE; charging=sizeLeased=false;
        MagnetoBlockControlClient.hidePreview();
    }
    private static void resetWheel() {
        wheel = Wheel.NONE; detents = 0; fraction = 0;
    }
    private static boolean emptyHandsForm(Minecraft mc) {
        Form form=MagnetoGatherOrbClient.form(mc.player);
        return form==Form.CLEAR || form==Form.GATHERING;
    }
    private static boolean slotReady(Minecraft mc, KeyMapping slot) {
        return slot != null && slot.isDown() && !inTransit(mc) && emptyHandsForm(mc) && !mc.options.keyAttack.isDown()
            && !slot.getKey().equals(mc.options.keyUse.getKey());
    }
    private static boolean held(Minecraft mc) {
        return MagnetoBlockControlClient.isHolding(mc.player);
    }
    static boolean inTransit(Minecraft mc) {
        // Render frames mark both already-thrown and returning groups as non-grippable. While they
        // still own their source cells, do not consume normal attack, hotbar wheel or Use inputs.
        return mc.player!=null && MagnetoBlockControlClient.visibleCount(mc.player)>0 && !held(mc);
    }
    private static Wheel modifier(Minecraft mc) {
        if(mc.options.keyShift.isDown()) return Wheel.SHAPE;
        if(mc.options.keySprint.isDown()) return Wheel.COUNT;
        return Wheel.NONE;
    }
    static void stopSizing(Minecraft mc) {
        if(sizeLeased && mc.getConnection()!=null) MagnetoInterceptNet.selectingSize(false);
        sizeLeased=false;
    }
    private static void sizing(Minecraft mc,boolean want) {
        if(!want) {stopSizing(mc);return;}
        int now=mc.player.tickCount;
        if(!sizeLeased || now-nextSizePulse>=0) {
            nextSizePulse=now+4; sizeLeased=true;
            MagnetoInterceptNet.selectingSize(true);
        }
    }
    private static boolean grabbing() { return queuedGrab || waitingGrab; }
    static boolean overridesCharge(Minecraft mc) {
        return attackLatch || charging || grabbing() || held(mc) || inTransit(mc);
    }
    static boolean visibleOrPending(Minecraft mc) {
        return grabbing() || held(mc);
    }
    private static void discardGrab() {
        waitingGrab = queuedGrab = false; afterGrab = End.NONE;
    }
    /** Rejection across dimension/respawn must not cancel a new avatar's input. */
    public static void rejected(net.minecraft.resources.ResourceLocation dimension, int entityId) {
        var mc=Minecraft.getInstance();
        if(mc.player!=null && mc.player.getId()==entityId && mc.player.level().dimension().location().equals(dimension))
            { discardGrab(); endSent=charging=false; }
    }

    /** Returns true for the whole owned physical press, including native break/use repeats. */
    static boolean button(Minecraft mc, KeyMapping slot, boolean attack, boolean fresh) {
        if(attack ? attackLatch : useLatch) return true;
        if(slot == null || inTransit(mc)) return false;
        if(held(mc) || grabbing()) {
            if(attack) attackLatch=true; else useLatch=true;
            if(fresh && !attack) {
                // Return wins over a pending charge and is safe to retry. It never sends a new lift.
                if(held(mc)) setDown(mc); else afterGrab=End.RETURN;
            } else if(fresh && !endSent && afterGrab!=End.RETURN) {
                if(held(mc)) {
                    if(mc.options.keyAttack.isDown()) startCharge(mc);
                } else afterGrab=End.CHARGE;
            }
            return true;
        }
        if(!attack && slotReady(mc,slot)) {
            useLatch=true;
            if(fresh) {
                queuedGrab=true; afterGrab=End.NONE;
                // A synced native bank proves this slot press arrived: do not delay an ordinary click
                // just long enough to lose it if the player immediately releases the skill key.
                if(detents==0 && MagnetoGatherOrbClient.form(mc.player)==Form.GATHERING) sendGrab(mc);
                else grabAt=mc.player.tickCount+1;
            }
            return true;
        }
        return false;
    }
    private static void setDown(Minecraft mc) {
        cancelCharge(mc);
        endSent=true;
        MagnetoInterceptNet.returnBlocks();
    }
    private static void startCharge(Minecraft mc) {
        if(charging || endSent) return;
        charging=true; nextPulse=mc.player.tickCount+4;
        MagnetoInterceptNet.startBlockThrow();
    }
    static void cancelCharge(Minecraft mc) {
        if(!charging) return;
        charging=false;
        if(mc.getConnection()!=null) MagnetoInterceptNet.abortBlockThrow();
    }
    /** Only a genuine physical release throws; keyReleaseAll, screen changes and lost focus never do. */
    static void physicalAttack(Minecraft mc, boolean down, boolean eligible) {
        if(down) {
            if(!attackLatch && eligible && held(mc)) {
                attackLatch=true;
                startCharge(mc);
            }
        } else {
            attackLatch=false;
            if(afterGrab==End.CHARGE) afterGrab=End.NONE;
            if(!charging) return;
            if(!eligible || !held(mc)) { cancelCharge(mc); return; }
            charging=false; endSent=true;
            MagnetoInterceptNet.throwBlocks();
            MagnetoBlockControlClient.shake(mc,.65f);
        }
    }

    static boolean scroll(Minecraft mc, KeyMapping slot, double delta) {
        if(slot==null || !Double.isFinite(delta) || delta==0) return false;
        Wheel target;
        if(held(mc)) target=Wheel.DISTANCE;
        else if(slotReady(mc,slot)) target=modifier(mc);
        else return false;
        if(target==Wheel.NONE) return false;
        if(target!=wheel) { resetWheel(); wheel=target; }
        fraction+=Math.max(-32,Math.min(32,delta));
        int whole=(int)fraction;
        fraction-=whole;
        // 1×1 -> 3×3 -> 5×5 -> 7×7: no need to queue more than the entire width ladder.
        // Rank, selected width and the resulting source cells remain server-authoritative.
        int maxSteps=target==Wheel.COUNT ? 3 : target==Wheel.SHAPE ? 4 : 10;
        detents=Math.max(-maxSteps,Math.min(maxSteps,detents+whole));
        return true;
    }

    static void released(boolean attack) {
        if(attack) attackLatch=false;
        else useLatch=false;
    }
    static void tick(Minecraft mc, KeyMapping slot) {
        if(!mc.options.keyAttack.isDown()) {
            attackLatch=false;
            if(afterGrab==End.CHARGE) afterGrab=End.NONE;
            cancelCharge(mc); // no matching physical release: do not infer a shot
        }
        if(!mc.options.keyUse.isDown()) useLatch=false;
        if(slot==null) {cancelCharge(mc); stopSizing(mc); reset(); return;}
        boolean holding=held(mc);
        boolean selecting=!holding && slotReady(mc,slot);
        Wheel current=holding ? Wheel.DISTANCE : selecting ? modifier(mc) : Wheel.NONE;
        sizing(mc,current==Wheel.COUNT);
        if(!selecting && previewShown) MagnetoBlockControlClient.hidePreview();
        previewShown=selecting;
        // A new wheel context cannot inherit unused distance/count detents from its predecessor.
        if(wheel!=Wheel.NONE && wheel!=current) resetWheel();
        // Let vanilla's stance packet precede a shape detent, or the first size detent after standing.
        if(detents!=0 && (wheel==Wheel.DISTANCE || mc.player.isShiftKeyDown()==(wheel==Wheel.SHAPE))) {
            int step=Integer.signum(detents);
            if(wheel==Wheel.COUNT) MagnetoInterceptNet.changeBlockCount(step);
            else if(wheel==Wheel.SHAPE) MagnetoInterceptNet.changeBlockShape(step);
            else MagnetoInterceptNet.changeBlockDistance(step);
            detents-=step;
        }
        int now=mc.player.tickCount;
        if(holding) {
            waitingGrab=queuedGrab=false;
            if(!endSent && afterGrab==End.RETURN) setDown(mc);
            else if(!endSent && afterGrab==End.CHARGE && mc.options.keyAttack.isDown()) startCharge(mc);
            if(charging && now-nextPulse>=0) {
                nextPulse=now+4;
                MagnetoInterceptNet.sustainBlockThrow();
            }
            afterGrab=End.NONE;
            return;
        }
        cancelCharge(mc);
        endSent=false;
        if(waitingGrab && now-waitUntil>=0) discardGrab();
        if(!queuedGrab) return;
        if(!slot.isDown() || !emptyHandsForm(mc)) {discardGrab(); return;}
        if(inTransit(mc)) {discardGrab();return;}
        if(now-grabAt<0 || detents!=0) return;
        sendGrab(mc);
    }
    private static void sendGrab(Minecraft mc) {
        queuedGrab=false; waitingGrab=true; waitUntil=mc.player.tickCount+40;
        MagnetoInterceptNet.liftBlocks();
    }
}
