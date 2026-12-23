package dev.xgeneration.magneto;

import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** Actual in-world material and hit cues. Never played from raw input or from a rendered frame. */
public final class MagnetoSpikeAudio {
    // A player can only have one active volley. Its sound budget covers every spike in the ring.
    private static final Map<ServerPlayer,Budget> BUDGET = new WeakHashMap<>();
    private static final class Budget {
        final ServerLevel level;
        long lastHit;
        int left=3;
        boolean sounded;
        Budget(ServerLevel level) { this.level=level; }
    }

    private MagnetoSpikeAudio() {}

    /** Short scrape, then small high metallic clicks as the sphere splits; silence if no mass formed. */
    public static void form(ServerPlayer actor,int count) {
        if(count<1) return;
        Vec3 at=MagnetoGatherFx.palm(actor,1);
        int n=Math.min(count,5);
        sound(actor.serverLevel(),at,SoundEvents.SHEEP_SHEAR,.29f,1.06f);
        sound(actor.serverLevel(),at,SoundEvents.CHAIN_HIT,.21f+.014f*n,1.72f-.045f*n);
    }

    /** One layered zip for the whole volley; cost and physics remain with the controller. */
    public static void launch(ServerPlayer actor,int count) {
        if(count<1) return;
        ServerLevel level=actor.serverLevel();
        BUDGET.put(actor,new Budget(level));
        Vec3 at=MagnetoSpikeGeometry.orbitCenter(actor,1);
        int n=Math.min(count,5);
        sound(level,at,SoundEvents.TRIDENT_THROW,.42f+.031f*n,1.52f-.052f*n);
        if(n>=2) sound(level,at,SoundEvents.PLAYER_ATTACK_SWEEP,.14f+.025f*n,1.50f-.050f*n);
    }

    /** Only a paid living contact plays. All spikes share a three-note budget with 3 ticks between notes. */
    public static void pierce(ServerLevel level,ServerPlayer actor,Vec3 at,int hitOrdinal) {
        if(hitOrdinal<1) return;
        Budget b=BUDGET.get(actor);
        if(b==null || b.level!=level || b.left<=0) return;
        long now=level.getGameTime();
        if(b.sounded && now-b.lastHit<3) return;
        b.sounded=true; b.lastHit=now; --b.left;
        int index=Mth.clamp(hitOrdinal-1,0,2);
        sound(level,at,SoundEvents.TRIDENT_HIT,.50f-.075f*index,1.44f+.12f*index);
    }

    private static void sound(ServerLevel level,Vec3 at,SoundEvent event,float gain,float pitch) {
        level.playSound(null,at.x,at.y,at.z,event,SoundSource.PLAYERS,gain,
                pitch+(level.random.nextFloat()-.5f)*.045f);
    }
}
