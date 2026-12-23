package dev.xgeneration.angel.client;

import dev.xgeneration.XGeneration;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Client-side zero-lag hand-snap for Angel Aerial Carry so the carried entity stays glued
 * between Angel's outstretched hands even during 25+ blocks/s flight (eliminates 3-tick vanilla lerp lag).
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class AngelCarryClient {
    private static final Map<Integer, Integer> LINKS = new HashMap<>();

    private AngelCarryClient() {}

    public static void sync(int carrierId, int targetId) {
        if (targetId < 0) {
            LINKS.remove(carrierId);
        } else {
            LINKS.put(carrierId, targetId);
        }
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent e) {
        if (e.phase != TickEvent.Phase.END || LINKS.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.isPaused()) return;
        for (Iterator<Map.Entry<Integer, Integer>> it = LINKS.entrySet().iterator(); it.hasNext(); ) {
            var entry = it.next();
            Entity carrierEnt = level.getEntity(entry.getKey());
            Entity targetEnt = level.getEntity(entry.getValue());
            if (!(carrierEnt instanceof Player p) || !(targetEnt instanceof LivingEntity t)
                    || !p.isAlive() || !t.isAlive() || p.isRemoved() || t.isRemoved()) {
                it.remove();
                continue;
            }
            Vec3 fwd = new Vec3(p.getLookAngle().x, 0, p.getLookAngle().z);
            if (fwd.lengthSqr() > 1e-4) fwd = fwd.normalize();
            else fwd = new Vec3(0, 0, 1);
            double handY = p.onGround() ? 0.92 : 0.45;
            double feetY = handY - Math.min(1.20, t.getBbHeight() * 0.72);
            Vec3 pos = p.position().add(fwd.scale(0.64)).add(0, feetY, 0);
            t.setPos(pos.x, pos.y, pos.z);
            t.xo = pos.x;
            t.yo = pos.y;
            t.zo = pos.z;
            t.setDeltaMovement(Vec3.ZERO);
        }
    }

    @SubscribeEvent public static void onLogout(ClientPlayerNetworkEvent.LoggingOut e) { LINKS.clear(); }
    @SubscribeEvent public static void onUnload(LevelEvent.Unload e) { LINKS.clear(); }
}
