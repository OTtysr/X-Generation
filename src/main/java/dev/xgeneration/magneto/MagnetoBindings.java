package dev.xgeneration.magneto;

import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.client.PalladiumKeyMappings;

/** Mirror the native remappable Palladium slot states to disambiguate tap vs hold.
 * This is NOT an extra set of keybindings. Only a native power action can start a cast. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class MagnetoBindings {
    private static int last;

    private MagnetoBindings() {}

    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        last = 0;
    }

    @SubscribeEvent public static void sample(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.getConnection() == null) {
            last = 0;
            return;
        }
        int mask = 0;
        if (mc.screen == null && mc.isWindowActive() && mc.player.isAlive()
                && !mc.player.isSpectator() && Magneto.worn(mc.player)) {
            var keys = PalladiumKeyMappings.ABILITY_KEYS;
            for (int i = 0; i < Math.min(keys.length, MagnetoAbility.SLOTS); i++) {
                if (keys[i].isDown()) mask |= 1 << i;
            }
        }
        if (last != mask) {
            MagnetoNetwork.keys(mask);
            last = mask;
        }
    }
}
