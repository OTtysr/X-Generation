package dev.xgeneration.storm;

import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** Local audio for a real charged-vortex pulse; never creates a lightning entity. */
final class StormVortexThunder {
    private static final int CRACK_INTERVAL=20, ROLL_INTERVAL=40;
    private static final int RETAIN_TICKS=100, MAX_RECENT=128;
    // These are short server-tick leases, not per-player or per-world persistent state.
    private static final Map<ServerLevel,Map<Long,Pulse>> RECENT=new WeakHashMap<>();
    private static final Map<ServerLevel,Map<Cast,Long>> CONTACTS=new WeakHashMap<>();

    private record Pulse(long crack,long roll) {}
    private record Cast(int owner,long id) {}

    private StormVortexThunder() {}

    /** One spatial impulse for an actual accepted hit, never the purely decorative gold arcs. */
    static void contact(ServerLevel level,int owner,long id,Vec3 point,long now,int tier,boolean alreadyRolling) {
        if (tier<1 || tier>3 || point==null || !Double.isFinite(point.lengthSqr())
                || !level.hasChunkAt(BlockPos.containing(point))) return;
        Map<Cast,Long> recent=CONTACTS.computeIfAbsent(level,key->new HashMap<>());
        recent.values().removeIf(t->now<t || now-t>RETAIN_TICKS);
        Cast cast=new Cast(owner,id);
        Long last=recent.get(cast);
        if (last!=null && now-last<16 || last==null && recent.size()>=MAX_RECENT) return;
        recent.put(cast,now);
        StormVortexFanFx.impact(level,owner,id,point,tier);
        // A manually charged column already played its own pulse crack/roll; do not double it.
        if (alreadyRolling) return;
        float volume=tier==3?.99f:.66f;
        level.playSound(null,point.x,point.y+.72,point.z,SoundEvents.LIGHTNING_BOLT_THUNDER,SoundSource.WEATHER,
                volume,tier==3?.83f:.94f);
    }

    static void pulse(ServerLevel level,Vec3 anchor,double height,long now) {
        if (anchor==null || now<0 || !Double.isFinite(height) || height<=0
                || !Double.isFinite(anchor.x) || !Double.isFinite(anchor.y) || !Double.isFinite(anchor.z)) return;
        BlockPos at=BlockPos.containing(anchor);
        if (!level.hasChunkAt(at)) return;

        boolean roll;
        synchronized (RECENT) {
            Map<Long,Pulse> byAnchor=RECENT.computeIfAbsent(level,key->new HashMap<>());
            byAnchor.values().removeIf(p->now<p.crack || now-p.crack>RETAIN_TICKS);
            long key=at.asLong();
            Pulse previous=byAnchor.get(key);
            if (previous!=null && now-previous.crack<CRACK_INTERVAL) return;
            if (previous==null && byAnchor.size()>=MAX_RECENT) return;
            roll=previous==null || now-previous.roll>=ROLL_INTERVAL;
            byAnchor.put(key,new Pulse(now,roll ? now : previous.roll));
        }

        // Different heights make the crack and the soft follow-through read as one spatial vortex.
        // Use extracted seed bits instead of advancing the combat/world random stream.
        long seed=at.asLong()*0x9E3779B97F4A7C15L+now*0xBF58476D1CE4E5B9L;
        float vary=(float)((seed>>>40)/16777216.0);
        double low=Mth.clamp(.19*height,1.1,2.6), middle=Mth.clamp(.37*height,2,5.4);
        level.playSound(null,anchor.x,anchor.y+low,anchor.z,SoundEvents.LIGHTNING_BOLT_IMPACT,
                SoundSource.PLAYERS,.97f,1.19f+vary*.11f);
        // The longer sample is layered at most every other pulse to avoid a constant wall of thunder.
        if (roll) level.playSound(null,anchor.x,anchor.y+middle,anchor.z,SoundEvents.LIGHTNING_BOLT_THUNDER,
                SoundSource.WEATHER,.88f,.78f+vary*.07f);
    }
}
