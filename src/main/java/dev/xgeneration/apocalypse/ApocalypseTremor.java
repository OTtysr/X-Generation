package dev.xgeneration.apocalypse;

import dev.xgeneration.XGeneration;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.ElderGuardian;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.Tags;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.*;
import java.util.function.Supplier;

/** 末日重踏: one footfall, three annular fronts. No explosion, block or persistent entity is created. */
public final class ApocalypseTremor {
    static final int GAP = 12, STEPS = 10, FINISH = GAP*2 + STEPS;
    private static final int COOLDOWN = 280;
    private static final String TIMER = "XGenerationApocalypseTremorUntil";
    private static final Map<UUID, Cast> ACTIVE = new HashMap<>();
    private static final BlockParticleOption ROCK =
            new BlockParticleOption(ParticleTypes.BLOCK, Blocks.POLISHED_BASALT.defaultBlockState());
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            XGeneration.id("apocalypse_tremor"), () -> "1", "1"::equals, "1"::equals);

    private ApocalypseTremor() {}

    static void register() {
        CHANNEL.registerMessage(0, Front.class, Front::encode, Front::decode, Front::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    record Front(UUID owner, ResourceLocation dimension, Vec3 center, boolean giant, boolean stop) {
        void encode(FriendlyByteBuf out) {
            out.writeUUID(owner); out.writeResourceLocation(dimension);
            out.writeDouble(center.x); out.writeDouble(center.y); out.writeDouble(center.z);
            out.writeBoolean(giant); out.writeBoolean(stop);
        }

        static Front decode(FriendlyByteBuf in) {
            return new Front(in.readUUID(),in.readResourceLocation(),
                    new Vec3(in.readDouble(),in.readDouble(),in.readDouble()),in.readBoolean(),in.readBoolean());
        }

        void handle(Supplier<NetworkEvent.Context> context) {
            var ctx = context.get();
            ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ApocalypseTremorClient.receive(this)));
            ctx.setPacketHandled(true);
        }

        void send(ServerLevel level) {
            for (var viewer : level.players())
                if (viewer.connection != null && viewer.distanceToSqr(center) <= 112*112)
                    CHANNEL.send(PacketDistributor.PLAYER.with(() -> viewer),this);
        }
    }

    private static final class Cast {
        final ServerLevel level;
        final Front front;
        final long start;
        final Set<UUID> hit = new HashSet<>();
        int last = -1, pulse = -1;
        Cast(ServerPlayer p, Vec3 center, boolean giant) {
            level = p.serverLevel();
            start = level.getGameTime();
            front = new Front(p.getUUID(),level.dimension().location(),center,giant,false);
        }
    }

    static int remaining(ServerPlayer p) {
        return (int)Math.max(0,Math.min(COOLDOWN,p.getPersistentData().getLong(TIMER)
                - p.server.overworld().getGameTime()));
    }

    static boolean activate(ServerPlayer p) {
        if (!p.isAlive() || p.isSpectator() || p.isPassenger() || p.isSleeping()
                || remaining(p)>0 || ACTIVE.containsKey(p.getUUID())) return false;
        ServerLevel level = p.serverLevel();
        boolean giant = ApocalypseGiantForm.active(p);
        Vec3 feet = p.position();
        if (!level.hasChunkAt(p.blockPosition())) return false;
        var floor = level.clip(new ClipContext(feet.add(0,.35,0),feet.add(0,giant?-10:-5,0),
                ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p));
        if (floor.getType()!=HitResult.Type.BLOCK || floor.getDirection()!=Direction.UP
                || !level.getWorldBorder().isWithinBounds(floor.getBlockPos())) {
            p.displayClientMessage(Component.translatableWithFallback(
                    "message.xgeneration.apocalypse.tremor_ground","末日重踏：请靠近地面"),true);
            return false;
        }
        Cast c = new Cast(p,floor.getLocation(),giant);
        ACTIVE.put(p.getUUID(),c);
        p.getPersistentData().putLong(TIMER,p.server.overworld().getGameTime()+COOLDOWN);
        c.front.send(level);
        tick(p);
        return true;
    }

    static void clear(ServerPlayer p) {
        Cast c = ACTIVE.remove(p.getUUID());
        if (c != null) new Front(c.front.owner,c.front.dimension,c.front.center,c.front.giant,true).send(c.level);
    }

    static void tick(ServerPlayer p) {
        Cast c = ACTIVE.get(p.getUUID());
        if (c==null) return;
        if (!p.isAlive() || p.isSpectator() || c.level!=p.level()
                || !c.level.hasChunkAt(BlockPos.containing(c.front.center))) { clear(p); return; }
        long age = c.level.getGameTime()-c.start;
        if (age<0 || age>=FINISH) { ACTIVE.remove(p.getUUID()); return; }
        if (age==c.last) return; // The initial press and the end-of-tick hook can share one server tick.
        c.last=(int)age;
        int pulse=c.last/GAP, step=c.last%GAP;
        if (step>=STEPS) return;
        Vec3 at=c.front.center;
        boolean giant=c.front.giant;
        if (pulse!=c.pulse) {
            c.pulse=pulse;
            c.hit.clear();
            c.level.playSound(null,BlockPos.containing(at),pulse==2?SoundEvents.WARDEN_SONIC_BOOM:SoundEvents.ANVIL_LAND,
                    SoundSource.PLAYERS,giant?2.25f:1.45f,pulse==0?.88f:pulse==1?.70f:.55f);
            c.level.sendParticles(ROCK,at.x,at.y+.2,at.z,giant?60:32,giant?1.7:.8,.28,giant?1.7:.8,.3);
        }
        int cap=giant?96:56;
        if (c.hit.size()>=cap) return;
        double radius=radius(giant,step+1);
        double high=pulse==0?3.25:giant?13:9;
        AABB scan=new AABB(at.x-radius,at.y-2.25,at.z-radius,at.x+radius,at.y+high,at.z+radius);
        for (Mob m:c.level.getEntitiesOfClass(Mob.class,scan,e ->
                !c.hit.contains(e.getUUID()) && inBand(giant,step,e.position().subtract(at).horizontalDistanceSqr())
                && eligible(p,e))) {
            if (ACTIVE.get(p.getUUID())!=c || c.hit.size()>=cap) break;
            if (!visible(p,at,m) || !c.hit.add(m.getUUID())) continue;
            impact(p,c,m,pulse);
        }
    }

    /** Elapsed travel ticks. Shared with the client; clamp the rim and never leave a gap between samples. */
    static double radius(boolean giant,double t) {
        return (giant?32d:18d)*Math.max(0,Math.min(1,t/STEPS));
    }

    static boolean inBand(boolean giant,int step,double horizontalSquared) {
        if (step<0 || step>=STEPS || horizontalSquared<0) return false;
        double inner=radius(giant,step), outer=radius(giant,step+1);
        return (step==0 || horizontalSquared>inner*inner) && horizontalSquared<=outer*outer;
    }

    private static boolean eligible(ServerPlayer p,Mob m) {
        return m.isAlive() && !m.isSpectator() && !m.isInvulnerable() && !m.isPassenger() && !m.isVehicle()
                && (m instanceof Enemy || m.getTarget()==p) && !m.isAlliedTo(p) && !p.isAlliedTo(m)
                && !(m instanceof OwnableEntity owned && owned.getOwnerUUID()!=null)
                && !m.getPersistentData().contains("VenomMinion") && !ApocalypseHorsemen.isHorseman(m)
                && !ApocalypsePossession.occupied(m) && !ApocalypseMindGiant.carrying(m);
    }

    private static boolean visible(ServerPlayer p,Vec3 center,Mob m) {
        Vec3 start=center.add(0,1.15,0);
        Vec3 end=m.position().add(0,Math.min(m.getBbHeight()*.55,1.4),0);
        ServerLevel level=p.serverLevel();
        AABB span=new AABB(start,end);
        if (!level.getWorldBorder().isWithinBounds(m.blockPosition())
                || !level.hasChunksAt(BlockPos.containing(span.minX,span.minY,span.minZ),
                                       BlockPos.containing(span.maxX,span.maxY,span.maxZ))) return false;
        return level.clip(new ClipContext(start,end,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p))
                .getType()==HitResult.Type.MISS;
    }

    static float damage(boolean giant,int pulse) {
        return switch(pulse) {
            case 0 -> giant?16f:12f;
            case 1 -> giant?32f:16f;
            case 2 -> giant?54f:30f;
            default -> 0;
        };
    }

    private static void impact(ServerPlayer p,Cast c,Mob m,int pulse) {
        boolean giant=c.front.giant;
        boolean fixed=m instanceof EnderDragon || m instanceof WitherBoss || m instanceof Warden
                || m instanceof ElderGuardian || m.getMaxHealth()>=150 || m.getType().is(Tags.EntityTypes.BOSSES);
        Vec3 old=m.getDeltaMovement();
        if (!m.hurt(p.damageSources().playerAttack(p),damage(giant,pulse)) || !m.isAlive()) return;
        if (fixed) m.setDeltaMovement(old);
        else {
            Vec3 d=m.position().subtract(c.front.center).multiply(1,0,1);
            double near=1-Math.min(1,d.length()/radius(giant,STEPS));
            Vec3 outward=d.lengthSqr()>.0001?d.normalize():Vec3.directionFromRotation(0,p.getYRot());
            double force=pulse==2 ? (giant?2.25:1.55) : .08;
            double lift=pulse==2 ? (giant?-2.65:-1.85) : .39+.23*near+.18*pulse+(giant?.16:0);
            m.setDeltaMovement(outward.scale(force).add(0,lift,0));
            m.fallDistance=0;
        }
        m.hurtMarked=true;
    }
}
