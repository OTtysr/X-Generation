package dev.xgeneration.apocalypse;

import dev.xgeneration.XGeneration;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.ElderGuardian;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.Tags;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;
import org.joml.Vector3f;

import java.util.Comparator;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Supplier;

/** Giant normal attack, independent of the two giant-form active powers. */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class ApocalypseGiantMelee {
    private static final int COOLDOWN = 12, LIMIT = 16;
    private static final double RANGE = 8, HALF_ANGLE = Math.toRadians(70);
    private static final float DAMAGE = 18;
    private static final String NEXT = "xgeneration.apocalypse.giantSweepUntil";
    private static final DustParticleOptions GOLD = new DustParticleOptions(new Vector3f(.99f,.70f,.26f),1.6f);
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            XGeneration.id("giant_sweep"), () -> "1", "1"::equals, "1"::equals);
    private static final Map<ServerPlayer, Strike> PRIMARY = new WeakHashMap<>();
    private record Strike(long tick, UUID victim) {}

    private ApocalypseGiantMelee() {}

    static void register() {
        CHANNEL.registerMessage(0, AirSwing.class, AirSwing::encode, AirSwing::decode, AirSwing::handle,
                Optional.of(NetworkDirection.PLAY_TO_SERVER));
    }

    /** No client-supplied damage, target, charge duration, pose, or position. */
    private record AirSwing() {
        void encode(FriendlyByteBuf out) {}
        static AirSwing decode(FriendlyByteBuf in) {
            if (in.isReadable()) throw new IllegalArgumentException("Unexpected giant swing data");
            return new AirSwing();
        }
        void handle(Supplier<NetworkEvent.Context> supplier) {
            var ctx = supplier.get();
            var p = ctx.getSender();
            if (p != null) ctx.enqueueWork(() -> {
                if (p.server.getPlayerList().getPlayer(p.getUUID()) == p) sweep(p,null);
            });
            ctx.setPacketHandled(true);
        }
    }

    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
    public static final class Client {
        private Client() {}
        @SubscribeEvent public static void miss(PlayerInteractEvent.LeftClickEmpty event) {
            var p = event.getEntity();
            if (p.level().isClientSide && p.isAlive() && !p.isSpectator() && ApocalypseGiantForm.active(p))
                CHANNEL.sendToServer(new AirSwing());
        }
    }

    private static boolean ready(ServerPlayer p) {
        return p.isAlive() && !p.isRemoved() && !p.isSpectator() && !p.isSleeping() && !p.isPassenger()
                && !p.isUsingItem() && Apocalypse.worn(p) && ApocalypseGiantForm.active(p)
                && !ApocalypsePossession.active(p);
    }

    private static boolean protectedTarget(ServerPlayer p, Entity e) {
        return e == p || p.isAlliedTo(e) || e.isAlliedTo(p) || e.isPassenger() || e.isVehicle()
                || e instanceof OwnableEntity owned && owned.getOwnerUUID() != null
                || e instanceof TamableAnimal animal && animal.isTame()
                || ApocalypseHorsemen.isHorseman(e) || ApocalypsePossession.occupied(e)
                || ApocalypseMindGiant.carrying(e) || e.getPersistentData().contains("VenomMinion");
    }

    private static boolean enemy(ServerPlayer p, Mob m) {
        return m.level() == p.level() && m.isAlive() && !m.isInvulnerable() && !m.isSpectator()
                && (m instanceof Enemy || m.getTarget() == p) && !protectedTarget(p,m);
    }

    private static boolean fixed(Mob m) {
        return m instanceof EnderDragon || m instanceof WitherBoss || m instanceof Warden || m instanceof ElderGuardian
                || m.getMaxHealth() >= 150 || m.getType().is(Tags.EntityTypes.BOSSES);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void attack(AttackEntityEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || !ready(p)) return;
        Entity target = e.getTarget();
        if (target instanceof LivingEntity && protectedTarget(p,target)) { e.setCanceled(true); return; }
        if (target instanceof Mob m && enemy(p,m) && p.hasLineOfSight(m) && p.distanceToSqr(m) <= RANGE*RANGE)
            sweep(p,m);
    }

    /** Shields allies from vanilla sword sweep as well as the extra area. */
    @SubscribeEvent public static void protect(LivingAttackEvent e) {
        var source = e.getSource();
        if (source.is(DamageTypes.PLAYER_ATTACK) && source.getDirectEntity() instanceof ServerPlayer p
                && ready(p) && protectedTarget(p,e.getEntity())) e.setCanceled(true);
    }

    /** Raise the one vanilla primary hit rather than calling hurt() on the same target a second time. */
    @SubscribeEvent(priority = EventPriority.LOW)
    public static void primary(LivingHurtEvent e) {
        var source = e.getSource();
        if (!source.is(DamageTypes.PLAYER_ATTACK) || !(source.getDirectEntity() instanceof ServerPlayer p)
                || !(e.getEntity() instanceof Mob m)) return;
        Strike strike = PRIMARY.get(p);
        if (strike == null || !strike.victim.equals(m.getUUID())) return;
        PRIMARY.remove(p);
        if (e.getAmount() <= 0 || strike.tick != p.level().getGameTime() || !ready(p) || !enemy(p,m)) return;
        e.setAmount(Math.max(DAMAGE,e.getAmount()));
        if (!fixed(m)) launch(p,m);
    }

    static boolean inArc(Vec3 forward, Vec3 displacement) {
        double horizontal = displacement.horizontalDistanceSqr();
        if (horizontal > RANGE*RANGE || Math.abs(displacement.y) > 3.5) return false;
        return horizontal < .01 || forward.dot(new Vec3(displacement.x,0,displacement.z))
                >= Math.sqrt(horizontal) * Math.cos(HALF_ANGLE);
    }

    static boolean sweep(ServerPlayer p, Mob primary) {
        if (!ready(p)) return false;
        long now = p.level().getGameTime();
        if (p.getPersistentData().getLong(NEXT) > now) return false;
        p.getPersistentData().putLong(NEXT,now + COOLDOWN);
        if (primary != null) PRIMARY.put(p,new Strike(now,primary.getUUID()));
        else PRIMARY.remove(p);
        Vec3 forward = Vec3.directionFromRotation(0,p.getYRot());
        Vec3 center = p.getBoundingBox().getCenter();
        var targets = p.serverLevel().getEntitiesOfClass(Mob.class, p.getBoundingBox().inflate(RANGE,3.5,RANGE),
                m -> m != primary && enemy(p,m) && inArc(forward,m.getBoundingBox().getCenter().subtract(center))
                        && p.hasLineOfSight(m));
        targets.sort(Comparator.comparingDouble(m -> m.distanceToSqr(p)));
        int count = primary == null ? 0 : 1;
        for (Mob m : targets) {
            if (count++ >= LIMIT) break;
            Vec3 previous = m.getDeltaMovement();
            boolean anchored = fixed(m);
            if (!m.hurt(p.damageSources().indirectMagic(p,p), DAMAGE)) continue;
            if (anchored) { m.setDeltaMovement(previous); m.hurtMarked = true; }
            else if (m.isAlive()) launch(p,m);
        }
        arc(p,forward);
        return true;
    }

    private static void launch(ServerPlayer p, Mob m) {
        Vec3 offset = m.position().subtract(p.position());
        Vec3 dir = new Vec3(offset.x,0,offset.z).normalize();
        m.setDeltaMovement(dir.scale(1.15).add(0,.65,0));
        m.hurtMarked = true;
    }

    private static void arc(ServerPlayer p, Vec3 forward) {
        var level = p.serverLevel();
        level.playSound(null,p.blockPosition(), SoundEvents.PLAYER_ATTACK_SWEEP, SoundSource.PLAYERS,1.2f,.58f);
        level.playSound(null,p.blockPosition(), SoundEvents.IRON_GOLEM_ATTACK, SoundSource.PLAYERS,.65f,.8f);
        for (int i = -6; i <= 6; i++) {
            Vec3 v = p.position().add(forward.yRot((float)(i*HALF_ANGLE/6)).scale(4.6)).add(0,1.5+i*.07,0);
            level.sendParticles(GOLD,v.x,v.y,v.z,3,.14,.09,.14,.01);
            if ((i & 1) == 0) level.sendParticles(ParticleTypes.SWEEP_ATTACK,v.x,v.y,v.z,1,0,0,0,0);
        }
    }
}
