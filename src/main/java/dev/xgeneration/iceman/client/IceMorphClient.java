package dev.xgeneration.iceman.client;

import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.util.Mth;

/** Clients start the frost front on the server's successful form cue, not on effect refresh. */
public final class IceMorphClient {
    static final int STAGES = 12;
    private static final int DURATION = 26;
    private static ClientLevel world;
    private static final Map<Integer,Long> STARTS = new LinkedHashMap<>();

    private IceMorphClient() {}

    static void switchWorld(ClientLevel level) {
        if (world != level) {
            STARTS.clear();
            world = level;
        }
    }

    static void begin(ClientLevel level, int entityId) {
        switchWorld(level);
        long time = level.getGameTime();
        STARTS.entrySet().removeIf(e -> time - e.getValue() >= DURATION);
        if (STARTS.size() >= 64) STARTS.remove(STARTS.keySet().iterator().next());
        STARTS.put(entityId,time);
    }

    public static int stage(AbstractClientPlayer player) {
        return Math.min(enteredStage(player),dev.xgeneration.iceman.IceStatus.clientBodyStage(player));
    }

    private static int enteredStage(AbstractClientPlayer player) {
        if (player.level() != world) return STAGES;
        Long start = STARTS.get(player.getId());
        if (start == null) return STAGES;
        long elapsed = world.getGameTime() - start;
        if (elapsed >= DURATION) {
            STARTS.remove(player.getId());
            return STAGES;
        }
        return Mth.clamp((int)(elapsed * STAGES / DURATION),0,STAGES-1);
    }
}