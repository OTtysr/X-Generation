package dev.xgeneration.apocalypse;

import dev.xgeneration.XGeneration;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/** The fifth power: one specifically chosen, still-living Horseman is the price of rebirth. */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class ApocalypseRitual {
    private static final int RANGE = 32, WINDOW = 300, RECAST = 60;
    private static final Map<ServerPlayer, Vessel> BOUND = new WeakHashMap<>();
    private static final Map<ServerPlayer, Legacy> INHERITED = new WeakHashMap<>();

    private record Vessel(ResourceKey<Level> dimension, UUID mob) {}
    private record Legacy(ResourceKey<Level> dimension, String move, long end, long ready) {}
    private ApocalypseRitual() {}

    static boolean activate(ServerPlayer p) {
        if (!p.isAlive() || p.isRemoved() || p.isSpectator() || !Apocalypse.worn(p)) return false;
        long now = p.level().getGameTime();
        Legacy legacy = inherited(p, now);
        if (legacy != null) {
            if (now < legacy.ready()) {
                hint(p, "cooldown", "继承招式 · 冷却 %s 秒", (legacy.ready()-now+19)/20);
                return false;
            }
            if (!ApocalypseHorsemen.replay(p, legacy.move())) {
                hint(p, "no_target", "附近没有可命中的目标");
                return false;
            }
            INHERITED.replace(p, legacy, new Legacy(legacy.dimension(), legacy.move(), legacy.end(), now+RECAST));
            return true;
        }
        Mob target = aim(p);
        if (target == null) {
            hint(p, "aim", "瞄准 32 格内已强化的己方骑士");
            return false;
        }
        Vessel vessel = new Vessel(p.level().dimension(), target.getUUID());
        if (BOUND.remove(p,vessel)) {
            hint(p, "unbound", "已解除宿主绑定");
            return true;
        }
        BOUND.put(p,vessel);
        hint(p, "bound", "已选定宿主：%s", target.getDisplayName());
        p.level().playSound(null,target.blockPosition(),SoundEvents.RESPAWN_ANCHOR_CHARGE,
                SoundSource.PLAYERS,.7f,1.25f);
        mark(p.serverLevel(),target,14);
        return true;
    }

    static void tick(ServerPlayer p) {
        if (!BOUND.containsKey(p) && !INHERITED.containsKey(p)) return;
        if (!p.isAlive() || p.isRemoved() || p.isSpectator() || !Apocalypse.worn(p)) {
            clear(p);
            return;
        }
        Vessel vessel = BOUND.get(p);
        if (vessel != null) {
            Mob m = resolve(p,vessel);
            if (m == null) {
                BOUND.remove(p);
                hint(p,"lost","宿主已失效，请重新选定骑士");
            } else if (p.tickCount % 15 == 0) mark(p.serverLevel(),m,3);
        }
        long now = p.level().getGameTime();
        Legacy legacy = inherited(p,now);
        if (legacy != null && (legacy.end()-now)%100 == 0 && legacy.end()-now < WINDOW)
            hint(p, "ready", "继承招式 · 剩余 %s 秒", (legacy.end()-now)/20);
    }

    static void clear(ServerPlayer p) {
        BOUND.remove(p);
        INHERITED.remove(p);
    }

    private static Legacy inherited(ServerPlayer p,long now) {
        Legacy legacy = INHERITED.get(p);
        if (legacy == null) return null;
        if (legacy.dimension().equals(p.level().dimension()) && now < legacy.end()) return legacy;
        INHERITED.remove(p);
        hint(p,"expired","继承已结束");
        return null;
    }

    private static Mob resolve(ServerPlayer p,Vessel bound) {
        if (bound == null || !bound.dimension().equals(p.level().dimension())) return null;
        return p.serverLevel().getEntity(bound.mob()) instanceof Mob mob && mob.isAlive()
                && !mob.isRemoved() && ApocalypseHorsemen.isHorseman(p,mob) ? mob : null;
    }

    private static Mob aim(ServerPlayer p) {
        Vec3 from = p.getEyePosition(), end = from.add(p.getLookAngle().scale(RANGE));
        ServerLevel level = p.serverLevel();
        Mob best = null;
        double nearest = Double.POSITIVE_INFINITY;
        for (Mob mob : level.getEntitiesOfClass(Mob.class,new AABB(from,end).inflate(1),
                m -> m.isAlive() && p.distanceToSqr(m) <= RANGE*RANGE && ApocalypseHorsemen.isHorseman(p,m))) {
            AABB box = mob.getBoundingBox().inflate(.15);
            Vec3 hit = box.contains(from) ? from : box.clip(from,end).orElse(null);
            if (hit == null || from.distanceToSqr(hit) >= nearest || !visible(p,from,hit)) continue;
            best = mob;
            nearest = from.distanceToSqr(hit);
        }
        return best;
    }

    /** LivingDeathEvent follows vanilla's totem check. Do not preempt totems via LivingHurtEvent. */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onDeath(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p) || event.isCanceled() || !p.isDeadOrDying()
                || p.isRemoved() || p.isSpectator() || !Apocalypse.worn(p)
                || event.getSource().is(DamageTypeTags.BYPASSES_INVULNERABILITY)) return;
        Vessel selected = BOUND.get(p);
        Mob mob = resolve(p,selected);
        if (mob == null || mob.isPassenger() || mob.isVehicle()) return;
        Vec3 destination = landing(p,mob);
        if (destination == null || !BOUND.remove(p,selected)) return;
        // Unlink before any externally observable callbacks. A reentrant death cannot spend two bodies.
        String move = ApocalypseHorsemen.consume(p,mob);
        if (move == null) return;
        event.setCanceled(true);
        p.setHealth(Math.max(1F,p.getMaxHealth()*.6F));
        p.deathTime = 0;
        p.invulnerableTime = Math.max(p.invulnerableTime,40);
        ApocalypsePossession.clear(p);
        ApocalypseMindGiant.clear(p);
        mob.discard(); // No death loot, XP or second death callback.
        if (p.isPassenger()) p.stopRiding();
        if (p.isVehicle()) p.ejectPassengers();
        if (p.isSleeping()) p.stopSleepInBed(true,true);
        if (p.isFallFlying()) p.stopFallFlying();
        p.clearFire();
        p.setAirSupply(p.getMaxAirSupply());
        p.fallDistance = 0;
        p.setDeltaMovement(Vec3.ZERO);
        p.hurtMarked = true;
        p.connection.teleport(destination.x,destination.y,destination.z,p.getYRot(),p.getXRot());
        long now = p.level().getGameTime();
        INHERITED.put(p,new Legacy(p.level().dimension(), move, now+WINDOW, now));
        p.serverLevel().sendParticles(ParticleTypes.TOTEM_OF_UNDYING,destination.x,destination.y+.9,destination.z,
                45,.35,.65,.35,.15);
        p.level().playSound(null,p.blockPosition(),SoundEvents.TOTEM_USE,SoundSource.PLAYERS,.85F,.72F);
        hint(p,"reborn","夺舍成功，15 秒内再按夺舍仪式可施放继承招式");
    }

    /** Try the exact vessel first, then supported spots in its immediate vicinity. Never force-load. */
    static Vec3 landing(ServerPlayer p,Mob vessel) {
        if (vessel.level() != p.level()) return null;
        Vec3 start = vessel.position();
        for (int dy : new int[]{0,-1,1,-2}) {
            for (int k=0;k<9;k++) {
                int dx = k==0 ? 0 : (int)Math.round(Math.cos((k-1)*Math.PI/4));
                int dz = k==0 ? 0 : (int)Math.round(Math.sin((k-1)*Math.PI/4));
                Vec3 candidate = start.add(dx,dy,dz);
                if (!safe(p,vessel,candidate)) continue;
                if (k==0 && dy==0 || visible(p,vessel.getBoundingBox().getCenter(),candidate.add(0,.9,0)))
                    return candidate;
            }
        }
        return null;
    }

    private static boolean safe(ServerPlayer p,Mob vessel,Vec3 dest) {
        ServerLevel level = p.serverLevel();
        // Check standing height even if the wearer was crawling or swimming when they were hit.
        AABB body = p.getDimensions(Pose.STANDING).makeBoundingBox(dest).deflate(.001);
        if (body.minY-1 < level.getMinBuildHeight() || body.maxY >= level.getMaxBuildHeight()
                || !level.getWorldBorder().isWithinBounds(body) || !loaded(level,body.inflate(1))
                || level.getBlockCollisions(p,body).iterator().hasNext() || level.containsAnyLiquid(body)
                || !level.getBlockCollisions(p,body.move(0,-.13,0)).iterator().hasNext()
                || !level.getEntities(p,body,e -> e != vessel && e.isAlive() && !e.isSpectator()
                        && (e instanceof LivingEntity || e.canBeCollidedWith())).isEmpty()) return false;
        BlockPos feet = BlockPos.containing(body.minX,body.minY-.15,body.minZ);
        BlockPos head = BlockPos.containing(body.maxX,body.maxY,body.maxZ);
        for (BlockPos pos : BlockPos.betweenClosed(feet,head)) {
            var state = level.getBlockState(pos);
            if (state.is(Blocks.FIRE) || state.is(Blocks.SOUL_FIRE) || state.is(Blocks.LAVA)
                    || state.is(Blocks.CACTUS) || state.is(Blocks.MAGMA_BLOCK) || state.is(Blocks.POWDER_SNOW)
                    || state.is(Blocks.CAMPFIRE) || state.is(Blocks.SOUL_CAMPFIRE) || state.is(Blocks.SWEET_BERRY_BUSH)
                    || state.is(Blocks.NETHER_PORTAL) || state.is(Blocks.END_PORTAL) || state.is(Blocks.END_GATEWAY))
                return false;
        }
        return true;
    }

    private static boolean visible(ServerPlayer p, Vec3 from, Vec3 to) {
        return loaded(p.serverLevel(),new AABB(from,to).inflate(.1)) && p.level().clip(
                new ClipContext(from,to,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p)).getType()
                == HitResult.Type.MISS;
    }

    private static boolean loaded(ServerLevel level,AABB box) {
        int x0=(int)Math.floor(box.minX)>>4, x1=(int)Math.floor(box.maxX)>>4;
        int z0=(int)Math.floor(box.minZ)>>4, z1=(int)Math.floor(box.maxZ)>>4;
        for (int x=x0;x<=x1;x++) for (int z=z0;z<=z1;z++)
            if (!level.hasChunkAt(new BlockPos(x<<4,0,z<<4))) return false;
        return true;
    }

    private static void mark(ServerLevel level,Mob mob,int count) {
        level.sendParticles(ParticleTypes.ENCHANT,mob.getX(),mob.getY()+mob.getBbHeight()+.2,mob.getZ(),
                count,.22,.15,.22,.22);
    }

    private static void hint(ServerPlayer p,String key,String fallback,Object... args) {
        p.displayClientMessage(Component.translatableWithFallback(
                "message.xgeneration.apocalypse.ritual." + key,fallback,args),true);
    }
}
