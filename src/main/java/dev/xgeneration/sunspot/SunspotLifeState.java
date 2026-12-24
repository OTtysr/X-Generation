package dev.xgeneration.sunspot;

import com.google.common.collect.MapMaker;
import java.util.Map;
import net.minecraft.world.entity.player.Player;

/** Transient ability state belongs to one player object, not its reusable network ID or persistent UUID. */
final class SunspotLifeState {
    private SunspotLifeState() {}

    static <P extends Player, V> Map<P, V> newMap() {
        // Entity.equals/hashCode compare entity IDs. Vanilla gives the respawned player the same
        // ID as the corpse, while resetting tickCount to zero. Weak keys here compare by identity.
        return new MapMaker().weakKeys().makeMap();
    }
}
