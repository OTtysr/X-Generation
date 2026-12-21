package dev.xgeneration.storm;

import dev.xgeneration.XGeneration;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Spatial held-LMB hum. Arc updates renew a single loop; they do not replay a sound. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class StormLightningLoop {
    private static final SoundEvent EVENT=SoundEvent.createVariableRangeEvent(XGeneration.id("storm.lightning_loop"));
    private static final int LEASE_TICKS=10, MAX_LOOPS=16;
    private static final double MAX_DISTANCE_SQUARED=22*22;
    private static final Map<Integer,Loop> ACTIVE=new HashMap<>();
    private static ClientLevel scene;

    private StormLightningLoop() {}

    static void refresh(ClientLevel world,int id) {
        Minecraft mc=Minecraft.getInstance();
        if (world==null || world!=mc.level) return;
        updateScene(mc);
        if (!(world.getEntity(id) instanceof Player caster) || !audible(mc,world,caster)) {
            stop(id);
            return;
        }
        Loop existing=ACTIVE.get(id);
        long until=world.getGameTime()+LEASE_TICKS;
        if (existing!=null && existing.caster==caster && !existing.isStopped()) {
            existing.until=until;
            return;
        }
        stop(id);
        if (ACTIVE.size()>=MAX_LOOPS) return;
        Loop loop=new Loop(world,caster,until);
        ACTIVE.put(id,loop);
        mc.getSoundManager().play(loop);
    }

    static void stop(int id) {
        Loop loop=ACTIVE.remove(id);
        if (loop!=null) retire(Minecraft.getInstance(),loop);
    }

    private static void retire(Minecraft mc,Loop loop) {
        loop.finish();
        mc.getSoundManager().stop(loop);
    }

    private static void updateScene(Minecraft mc) {
        if (scene==mc.level) return;
        for (Loop loop:ACTIVE.values()) retire(mc,loop);
        ACTIVE.clear();
        scene=mc.level;
    }

    private static boolean audible(Minecraft mc,ClientLevel world,Player caster) {
        if (mc.level!=world || mc.screen!=null || !mc.isWindowActive()
                || world.getEntity(caster.getId())!=caster || !caster.isAlive() || caster.isSpectator()
                || caster.isSleeping() || mc.options.getSoundSourceVolume(SoundSource.PLAYERS)<=0
                || mc.options.getSoundSourceVolume(SoundSource.MASTER)<=0) return false;
        Entity listener=mc.getCameraEntity();
        return listener!=null && caster.distanceToSqr(listener)<=MAX_DISTANCE_SQUARED
                && (caster!=mc.player || StormControls.localLightningVisualAllowed());
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase!=TickEvent.Phase.END) return;
        Minecraft mc=Minecraft.getInstance();
        updateScene(mc);
        for (Iterator<Loop> it=ACTIVE.values().iterator(); it.hasNext();) {
            Loop loop=it.next();
            if (loop.isStopped() || !loop.active(mc)) {
                it.remove();
                retire(mc,loop);
            }
        }
    }

    @SubscribeEvent
    public static void releaseFrame(TickEvent.RenderTickEvent event) {
        if (event.phase!=TickEvent.Phase.START || ACTIVE.isEmpty()) return;
        Minecraft mc=Minecraft.getInstance();
        updateScene(mc);
        // Cut the owning player's audio on the input frame, not when the server stop returns.
        if (mc.player!=null && ACTIVE.containsKey(mc.player.getId())
                && !StormControls.localLightningVisualAllowed()) stop(mc.player.getId());
    }

    private static final class Loop extends AbstractTickableSoundInstance {
        private final ClientLevel world;
        private final Player caster;
        private long until;

        Loop(ClientLevel world,Player caster,long until) {
            super(EVENT,SoundSource.PLAYERS,RandomSource.create());
            this.world=world;
            this.caster=caster;
            this.until=until;
            looping=true;
            relative=false;
            attenuation=SoundInstance.Attenuation.LINEAR;
            delay=0;
            volume=.40f;
            pitch=1.32f;
            moveToCaster();
        }

        private boolean active(Minecraft mc) {
            return world.getGameTime()<until && audible(mc,world,caster);
        }

        private void moveToCaster() {
            x=caster.getX();
            y=caster.getEyeY()-.3;
            z=caster.getZ();
        }

        private void finish() { stop(); }

        @Override
        public void tick() {
            if (!active(Minecraft.getInstance())) {
                stop();
                return;
            }
            moveToCaster();
        }
    }
}
