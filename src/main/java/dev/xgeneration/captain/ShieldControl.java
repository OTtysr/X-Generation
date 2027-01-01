package dev.xgeneration.captain;

import static dev.xgeneration.captain.CaptainAction.*;

/** One instance per equipped shield. All times and combo decisions are server ticks. */
final class ShieldControl {
    static final int DOWN = 1, BLOCK = 2, CANCEL = 16;
    private static final int KEEPALIVE_TIMEOUT = 10;
    private static final int CHAIN_TIMEOUT = 16;
    private int keys, lastInput, pressed = -1, queued, lastSwing = -100;
    private boolean wantCast, blockedHit;
    private CaptainAction previousSwing = READY;

    private CaptainAction action = READY;
    private int entered;
    CaptainAction action() { return action; }
    int age(int now) { return now - entered; }

    void input(int next, int now) {
        lastInput = now;
        int old = keys;
        keys = next & (DOWN | BLOCK);
        if ((next & CANCEL) != 0 || (keys & BLOCK) != 0) {
            pressed = -1;
            queued = 0;
            wantCast = false;
            return;
        }
        if (action == CAST || action == FLIGHT || wantCast) return;
        if ((keys & DOWN) != 0 && (old & DOWN) == 0) pressed = now;
        if ((keys & DOWN) == 0 && pressed >= 0) {
            if (now - pressed >= WINDUP.duration) wantCast = true;
            else queued = Math.min(3, queued + 1);
            pressed = -1;
        }
    }

    void impact() { if (action == GUARD) blockedHit = true; }

    private void enter(CaptainAction next, int now) {
        if (action == next) return;
        action = next;
        entered = now;
        blockedHit = false;
    }

    void released(int now) {
        if (action == CAST) enter(FLIGHT, now);
    }

    void caught(int now) {
        if (action == FLIGHT) enter(CATCH, now);
    }

    void tick(int now) {
        if (keys != 0 && now - lastInput > KEEPALIVE_TIMEOUT) input(CANCEL, now);
        if (action == CAST || action == FLIGHT || (action == CATCH && age(now) < 2)) return;
        if ((keys & BLOCK) != 0) {
            previousSwing = READY;
            if (blockedHit) {
                enter(BRACE, now);
                return;
            }
            if (action == BRACE && age(now) < BRACE.duration) return;
            enter(GUARD, now);
            return;
        }
        if (wantCast) {
            queued = 0;
            wantCast = false;
            previousSwing = READY;
            enter(CAST, now);
            return;
        }
        if (action.attack() && age(now) < action.chainTick) return;
        if (pressed >= 0 && now - pressed >= WINDUP.duration) {
            queued = 0;
            enter(AIM, now);
        } else if (queued > 0) {
            queued--;
            if (now - lastSwing > CHAIN_TIMEOUT) previousSwing = READY;
            previousSwing = switch (previousSwing) {
                case CUT -> REVERSE;
                case REVERSE -> BASH;
                default -> CUT;
            };
            lastSwing = now;
            enter(previousSwing, now);
        } else if (pressed >= 0) {
            enter(WINDUP, now);
        } else if (action.guarding() || action == WINDUP || action == AIM
                || age(now) >= action.duration) {
            enter(READY, now);
        }
    }

    boolean disposable(int now) {
        return action == READY && keys == 0 && queued == 0 && now - lastSwing > CHAIN_TIMEOUT;
    }
}
