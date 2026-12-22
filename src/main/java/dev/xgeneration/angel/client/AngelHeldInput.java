package dev.xgeneration.angel.client;

import dev.xgeneration.angel.AngelCombat;

/** No world/geometry access. The server alone times charge. Press/release can occupy the same game tick. */
public final class AngelHeldInput {
    private static final int RETRY=4;
    private long nextAttempt,leftReady,rightReady,busyUntil;
    private boolean pending,confirmed,waitLeftRelease,waitRightRelease;

    public AngelCombat.Action poll(long now,boolean leftDown,boolean rightDown,boolean airborne){
        waitLeftRelease&=leftDown;waitRightRelease&=rightDown;
        if(pending && (!airborne || !rightDown)){
            pending=confirmed=false;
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
        if(leftDown&&!waitLeftRelease&&now>=leftReady){nextAttempt=now+RETRY;return AngelCombat.Action.BUFFET;}
        return null;
    }
    public void confirm(AngelCombat.Cue cue,long start,long now){
        switch(cue){
            case DASH_CHARGE->{if(pending)confirmed=true;}
            case BUFFET_GROUND,BUFFET_AIR->{leftReady=until(start,AngelCombat.BUFFET_CD,now);busyUntil=until(start,cue.duration,now);}
            case DIVE_READY->{rightReady=until(start,AngelCombat.DIVE_CD,now);busyUntil=until(start,cue.duration,now);}
            case DIVE_IMPACT,DIVE_RECOVER->busyUntil=until(start,cue.duration,now);
            case NONE->{busyUntil=0;if(pending&&confirmed){pending=confirmed=false;waitRightRelease=true;}}
        }
    }
    private static long until(long start,int n,long now){return Math.min(now+n,Math.max(now,start+n));}
    /** Clear potentially stale mouse-downs when a menu/other owner gains control; true if a server cancel is needed. */
    public boolean suspend(boolean leftDown,boolean rightDown){
        waitLeftRelease=leftDown;waitRightRelease=rightDown;boolean cancel=pending;pending=confirmed=false;return cancel;
    }
    public void reset(){nextAttempt=leftReady=rightReady=busyUntil=0;pending=confirmed=waitLeftRelease=waitRightRelease=false;}
}
