package dev.xgeneration.nightcrawler;

import dev.xgeneration.XGeneration;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class NightcrawlerRecovery {
    private static final int DELAY = 60, INTERVAL = 40;
    // Server-thread only. Do not persist a timer across player replacement or relog.
    private static final Map<ServerPlayer, Long> NEXT = new WeakHashMap<>();

    private NightcrawlerRecovery() {}

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void damage(LivingDamageEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && event.getAmount() > 0) {
            NEXT.remove(player);
        }
    }

    @SubscribeEvent
    public static void tick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player)) return;
        if (!player.isAlive() || player.isSpectator() || player.getHealth() >= player.getMaxHealth()
                || !Nightcrawler.powered(player)) {
            NEXT.remove(player);
            return;
        }
        long now = player.level().getGameTime();
        if (now >= NEXT.computeIfAbsent(player, key -> now + DELAY)) {
            NEXT.put(player, now + INTERVAL);
            player.heal(1.0F);
        }
    }
}
