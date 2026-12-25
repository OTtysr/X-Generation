package dev.xgeneration.magneto;

import dev.xgeneration.XGeneration;
import java.util.Optional;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Finite curved front guard, not a generic resistance or invulnerability effect. */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class MagnetoGatherShield {
    private MagnetoGatherShield() {}
    private record Passage(Vec3 position,long tick,Vec3 hit,Vec3 normal,long crossed) {}
    private static final Map<ServerPlayer,Map<UUID,Passage>> PASSAGES = new WeakHashMap<>();
    private static boolean supported(AbstractArrow arrow) {
        return arrow.getType()==EntityType.ARROW || arrow.getType()==EntityType.SPECTRAL_ARROW
                || arrow.getType()==EntityType.TRIDENT;
    }

    // An arrow reaches the player's hitbox after it has crossed the disc. Keep actual, local
    // positions while THIS shield is raised; never extend an arrow backwards to an invented origin.
    @SubscribeEvent
    public static void observe(TickEvent.PlayerTickEvent event) {
        if (event.phase!=TickEvent.Phase.END || !(event.player instanceof ServerPlayer p)) return;
        int mass = MagneticGather.shieldMass(p);
        if (mass<=0) { PASSAGES.remove(p); return; }
        long now=p.serverLevel().getGameTime();
        var seen=PASSAGES.computeIfAbsent(p,k->new HashMap<>());
        seen.values().removeIf(old->now-old.tick()>2);
        var disc=MagnetoShieldGeometry.of(p,1f,mass,MagneticGather.activeCapacity(p));
        for (AbstractArrow a:p.serverLevel().getEntitiesOfClass(AbstractArrow.class,p.getBoundingBox().inflate(3.8),
                e->supported(e) && e.isAlive() && e.getDeltaMovement().lengthSqr()>.0001)) {
            Vec3 cur=a.position(), hit=null, normal=null;
            long crossed=0;
            Passage old=seen.get(a.getUUID());
            if (old!=null && old.tick()<now && cur.distanceToSqr(old.position())<25
                    && a.getDeltaMovement().dot(disc.normal())<0) {
                Optional<Vec3> exact=disc.firstFrontContact(old.position(),cur);
                if (exact.isPresent() && clearTo(p,old.position(),exact.get())) {
                    hit=exact.get(); normal=disc.normal(); crossed=now;
                } else if (old.hit()!=null && now-old.crossed()<=12 && old.normal().dot(disc.normal())>.90
                        && cur.distanceToSqr(old.hit())<9) {
                    hit=old.hit(); normal=old.normal(); crossed=old.crossed();
                }
            }
            seen.put(a.getUUID(),new Passage(cur,now,hit,normal,crossed));
        }
    }
    private static boolean clearTo(ServerPlayer p,Vec3 from,Vec3 at) {
        return p.level().clip(new ClipContext(from,at,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p))
                .getType()==HitResult.Type.MISS;
    }

    /** Triggered only by a successful voluntary change of shape. */
    static void transform(ServerPlayer player, boolean opening) {
        PASSAGES.remove(player);
        Vec3 at = MagnetoGatherFx.palm(player,1);
        ServerLevel level = player.serverLevel();
        level.playSound(null,at.x,at.y,at.z,SoundEvents.ARMOR_EQUIP_NETHERITE,
                SoundSource.PLAYERS,opening ? .54f : .34f,opening ? 1.18f : .86f);
        level.playSound(null,at.x,at.y,at.z,opening ? SoundEvents.CHAIN_PLACE : SoundEvents.NETHERITE_BLOCK_HIT,
                SoundSource.PLAYERS,opening ? .24f : .18f,opening ? 1.40f : .94f);
    }

    /** Fully funded, confirmed attack: cancel once so vanilla can reject the hit normally. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void guard(LivingAttackEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || !Float.isFinite(e.getAmount()) || e.getAmount()<=0) return;
        int mass = MagneticGather.shieldMass(p);
        if (mass<=0 || e.getAmount() > mass*.5f) return;
        Optional<Vec3> at = contact(p,mass,e.getSource());
        int cost = Math.max(1,(int)Math.ceil(e.getAmount()*2.0));
        if (at.isEmpty() || !MagneticGather.spendShield(p,cost)) return;
        e.setCanceled(true);
        impact(p.serverLevel(),at.get(),cost==mass,cost);
    }

    /** No recursive hurt call: insufficient mass only absorbs its paid share of the same attack. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void partial(LivingHurtEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || !Float.isFinite(e.getAmount()) || e.getAmount()<=0) return;
        int mass = MagneticGather.shieldMass(p);
        if (mass<=0) return;
        Optional<Vec3> at = contact(p,mass,e.getSource());
        if (at.isEmpty()) return;
        float blocked = Math.min(e.getAmount(),mass*.5f);
        int debit = Math.max(1,(int)Math.ceil(blocked*2.0));
        if (!MagneticGather.spendShield(p,debit)) return;
        e.setAmount(Math.max(0,e.getAmount()-blocked));
        impact(p.serverLevel(),at.get(),debit==mass,debit);
    }

    private static Optional<Vec3> contact(ServerPlayer p,int mass,DamageSource s) {
        boolean lightning=s instanceof dev.xgeneration.storm.Storm.ArcDamage;
        if (p.isCreative() || p.isSpectator() || !p.isAlive() || p.isInvulnerableTo(s)
                || (!lightning && s.is(DamageTypeTags.BYPASSES_SHIELD)) || s.is(DamageTypeTags.IS_EXPLOSION)) return Optional.empty();
        Entity direct = s.getDirectEntity();
        var disc = MagnetoShieldGeometry.of(p,1f,mass,MagneticGather.activeCapacity(p));
        if (direct instanceof AbstractArrow a && supported(a) && (s.is(DamageTypes.ARROW) || s.is(DamageTypes.TRIDENT))) {
            Vec3 velocity=a.getDeltaMovement();
            if (!hostile(p,a.getOwner()) || a.getPierceLevel()>0 || velocity.dot(disc.normal())>=0)
                return Optional.empty();
            Vec3 predicted=a.position().add(velocity);
            var seen=PASSAGES.get(p);
            var old=seen==null?null:seen.get(a.getUUID());
            long now=p.serverLevel().getGameTime();
            if (old!=null && now-old.tick()<=2) {
                if (old.hit()!=null && now-old.crossed()<=12 && old.normal().dot(disc.normal())>.90
                        && old.hit().distanceToSqr(disc.center())<=disc.radius()*disc.radius()+.15
                        && clearTo(p,old.hit(),a.position())) return Optional.of(old.hit());
                Optional<Vec3> cross=disc.firstFrontContact(old.position(),predicted);
                if (cross.isPresent() && clearTo(p,old.position(),cross.get())) return cross;
            }
            // Fast/new arrows can hit before the first local observation.
            Optional<Vec3> cross=disc.firstFrontContact(a.position(),predicted);
            return cross.filter(at->clearTo(p,a.position(),at));
        }
        if (direct instanceof LivingEntity attacker && direct==s.getEntity() && hostile(p,attacker)
                && (lightning || s.is(DamageTypes.MOB_ATTACK) || s.is(DamageTypes.MOB_ATTACK_NO_AGGRO) || s.is(DamageTypes.PLAYER_ATTACK))) {
            // Vanilla melee provides no impact point: trace the swing toward the wearer's torso.
            return disc.firstFrontContact(attacker.getEyePosition(),p.position().add(0,p.getBbHeight()*.65,0));
        }
        return Optional.empty();
    }

    private static boolean hostile(ServerPlayer defender, Entity source) {
        if (source==null) return true; // Vanilla dispenser arrow.
        if (source==defender || source.isSpectator() || defender.isAlliedTo(source)
                || source.isAlliedTo(defender)) return false;
        if (source instanceof OwnableEntity pet && pet.getOwnerUUID()!=null) {
            if (pet.getOwnerUUID().equals(defender.getUUID())) return false;
            if (pet.getOwner() instanceof Player owner) return mayFight(defender,owner);
        }
        return !(source instanceof Player player) || mayFight(defender,player);
    }

    private static boolean mayFight(ServerPlayer p, Player attacker) {
        return p.getServer()!=null && p.getServer().isPvpAllowed() && !attacker.isSpectator()
                && !attacker.isAlliedTo(p) && !p.isAlliedTo(attacker)
                && attacker.canHarmPlayer(p) && p.canHarmPlayer(attacker);
    }

    private static void impact(ServerLevel level, Vec3 at, boolean shattered, int cost) {
        float weight = Math.min(1f,cost/24f);
        level.playSound(null,at.x,at.y,at.z,SoundEvents.NETHERITE_BLOCK_HIT,
                SoundSource.PLAYERS,.46f+.25f*weight,1.10f-.29f*weight);
        level.playSound(null,at.x,at.y,at.z,shattered ? SoundEvents.CHAIN_BREAK : SoundEvents.CHAIN_HIT,
                SoundSource.PLAYERS,shattered ? .51f : .21f,shattered ? .90f : 1.46f);
        level.sendParticles(ParticleTypes.ELECTRIC_SPARK,at.x,at.y,at.z,shattered ? 7 : 3,.045,.045,.045,.039);
    }
}
