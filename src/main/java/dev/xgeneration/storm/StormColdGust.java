package dev.xgeneration.storm;

import dev.xgeneration.iceman.IceShatter;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Shared Wind frost profile for accepted hits and physical vortex captures. */
final class StormColdGust {
    static final int FREEZE_TICKS=13;
    // Match the walking lock of Iceman's sprint frost fist, for much less time.
    private static final int WALK_LOCK_AMPLIFIER=6, REAPPLY_TICKS=26, TERRAIN_RADIUS=2;
    private static final Map<LivingEntity,FreezeWindow> WINDOWS=new WeakHashMap<>();

    private record FreezeWindow(ResourceKey<Level> dimension,long reapplyAt) {}

    private StormColdGust() {}

    static boolean local(ServerPlayer caster) {
        return local(caster.serverLevel(),caster.blockPosition(),BlockPos.containing(caster.getEyePosition()));
    }

    // Common sampling for accepted cosmetic cold wind; never loads terrain.
    static boolean local(Level level,BlockPos feet,BlockPos air) {
        if (level.hasChunkAt(air)) {
            var biome=level.getBiome(air).value();
            // A snowy biome is cold even on a clear day; the weather branch also handles high-altitude snow.
            if (biome.hasPrecipitation() && biome.getBaseTemperature()<.15f) return true;
            if (level.isRaining() && biome.getPrecipitationAt(air)==Biome.Precipitation.SNOW
                    && level.canSeeSky(air)
                    && level.getHeight(Heightmap.Types.MOTION_BLOCKING,air.getX(),air.getZ())<=air.getY()) return true;
        }

        // No global weather, generated chunks, or distant hit position can provide the cold bonus.
        BlockPos.MutableBlockPos sample=new BlockPos.MutableBlockPos();
        for (int dx=-TERRAIN_RADIUS;dx<=TERRAIN_RADIUS;dx++) {
            for (int dz=-TERRAIN_RADIUS;dz<=TERRAIN_RADIUS;dz++) {
                if (dx*dx+dz*dz>TERRAIN_RADIUS*TERRAIN_RADIUS) continue;
                int x=feet.getX()+dx, z=feet.getZ()+dz;
                if (!level.hasChunkAt(sample.set(x,feet.getY(),z))) continue;
                for (int dy=-2;dy<=1;dy++) {
                    sample.set(x,feet.getY()+dy,z);
                    if (level.isOutsideBuildHeight(sample)) continue;
                    var block=level.getBlockState(sample);
                    if (block.is(BlockTags.SNOW) || block.is(BlockTags.ICE) || block.is(Blocks.POWDER_SNOW))
                        return true;
                }
            }
        }
        return false;
    }

    /**
     * An inflated blade hit is legal for its normal damage. Frost also needs a clear path from
     * that swept point to the real body, so the margin cannot freeze through cover.
     */
    static boolean clearBladeContact(ServerPlayer caster,Vec3 from,Vec3 to) {
        var level=caster.serverLevel();
        BlockPos a=BlockPos.containing(from),b=BlockPos.containing(to);
        if (!level.getWorldBorder().isWithinBounds(a) || !level.getWorldBorder().isWithinBounds(b)) return false;
        // The tiny swept margin may graze both sides of a diagonal chunk corner.
        for (int x=Math.min(a.getX(),b.getX())>>4;x<=Math.max(a.getX(),b.getX())>>4;x++)
            for (int z=Math.min(a.getZ(),b.getZ())>>4;z<=Math.max(a.getZ(),b.getZ())>>4;z++)
                if (!level.getChunkSource().hasChunk(x,z)) return false;
        return level.clip(new ClipContext(from,to,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,caster))
                .getType()==HitResult.Type.MISS;
    }

    static void apply(ServerPlayer caster,LivingEntity target) {
        if (!target.isAlive() || !target.canFreeze() || target.level()!=caster.level()) return;
        var level=caster.serverLevel();
        long now=level.getGameTime();
        FreezeWindow previous=WINDOWS.get(target);
        if (previous!=null && level.dimension().equals(previous.dimension()) && now<previous.reapplyAt()) return;
        // Restrain voluntary walking without erasing the real gust knockback or adding freeze damage.
        boolean upgraded=StormProgression.isLevelTwo(caster);
        int duration=upgraded ? 20 : FREEZE_TICKS;
        if (!target.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN,duration,WALK_LOCK_AMPLIFIER,
                false,false,true),caster)) return;
        WINDOWS.put(target,new FreezeWindow(level.dimension(),now+(upgraded ? 40 : REAPPLY_TICKS)));
        IceShatter.showBriefShell(target,duration);
    }
}
