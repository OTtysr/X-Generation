package dev.xgeneration.angel.client;

import dev.xgeneration.angel.AngelCombat;

/** No world/geometry access. The server alone times charge. Press/release can occupy the same game tick. */
public final class AngelHeldInput {
    private static final int RETRY=4;
    private long nextAttempt,leftReady,rightReady,heavyReady,busyUntil;
    private boolean pending,confirmed,pendingHeavy,waitLeftRelease,waitRightRelease;

    public AngelCombat.Action poll(long now,boolean leftDown,boolean rightDown,boolean airborne){
        waitLeftRelease&=leftDown;waitRightRelease&=rightDown;
        if(pendingHeavy && (!rightDown || now>=nextAttempt))pendingHeavy=false;
        if(pending && (!airborne || !rightDown)){
            pending=confirmed=false;
            nextAttempt=now+RETRY;
            return airborne?AngelCombat.Action.CHARGE_RELEASE:AngelCombat.Action.CHARGE_CANCEL;
        }
        if(pending){
            if(!confirmed&&now>=nextAttempt){nextAttempt=now+RETRY;return AngelCombat.Action.CHARGE_BEGIN;}
            return null;
        }
        if(now<nextAttempt||now<busyUntil)return null;
        if(rightDown&&!waitRightRelease&&airborne&&now>=rightReady){
            pending=true;confirmed=false;nextAttempt=now+RETRY;return AngelCombat.Action.CHARGE_BEGIN;
        }
        // Ground heavy slash: a new Use press while standing, separate from the airborne dash. Hold does not repeat.
        if(rightDown&&!waitRightRelease&&!airborne&&now>=heavyReady){
            pendingHeavy=true;waitRightRelease=true;nextAttempt=now+RETRY;return AngelCombat.Action.HEAVY_SLASH;
        }
        if(leftDown&&!waitLeftRelease&&now>=leftReady){nextAttempt=now+RETRY;return AngelCombat.Action.BUFFET;}
        return null;
    }
    public void confirm(AngelCombat.Cue cue,long start,long now){
        switch(cue){
            case DASH_CHARGE->{if(pending)confirmed=true;}
            case BUFFET_GROUND,BUFFET_AIR->{leftReady=until(start,AngelCombat.BUFFET_CD,now);busyUntil=until(start,cue.duration,now);}
            case DIVE_READY->{rightReady=until(start,AngelCombat.DIVE_CD,now);busyUntil=until(start,cue.duration,now);}
            case DIVE_IMPACT,DIVE_RECOVER->busyUntil=until(start,cue.duration,now);
            case HEAVY_SLASH->{heavyReady=until(start,AngelCombat.HEAVY_CD,now);busyUntil=until(start,cue.duration,now);pendingHeavy=false;}
            case NONE->{busyUntil=0;pendingHeavy=false;if(pending&&confirmed){pending=confirmed=false;waitRightRelease=true;}}
        }
    }
    private static long until(long start,int n,long now){return Math.min(now+n,Math.max(now,start+n));}
    /** Clear potentially stale mouse-downs when a menu/other owner gains control; true if a server cancel is needed. */
    public boolean suspend(boolean leftDown,boolean rightDown){
        waitLeftRelease=leftDown;waitRightRelease=rightDown;boolean cancel=pending||pendingHeavy;pending=confirmed=pendingHeavy=false;return cancel;
    }
    public void reset(){nextAttempt=leftReady=rightReady=heavyReady=busyUntil=0;pending=confirmed=pendingHeavy=waitLeftRelease=waitRightRelease=false;}
}
