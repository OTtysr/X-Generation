package dev.xgeneration.beast;

import dev.xgeneration.XGeneration;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.threetag.palladium.power.IPowerHolder;
import net.threetag.palladium.power.PowerUtil;
import net.threetag.palladium.power.SuperpowerUtil;
import net.threetag.palladium.power.ability.Ability;
import net.threetag.palladium.power.ability.AbilityInstance;

public final class Beast extends Ability {
    public static final net.minecraft.resources.ResourceLocation ID = XGeneration.id("beast");
    private static final DeferredRegister<Ability> ABILITIES =
        DeferredRegister.create(Ability.REGISTRY.getRegistryKey(), XGeneration.ID);
    private static final Map<ServerPlayer, Leap> LEAPS = new WeakHashMap<>();
    private static final String READY = "xgeneration.beast.pounce_ready";
    private static final int COOLDOWN = 50;
    public static final float WIDTH = 1.05f, HEIGHT = 1.05f;
    private static final Map<Player, Boolean> SIZED_SERVER = new WeakHashMap<>();
    private static final Map<Player, Boolean> SIZED_CLIENT = new WeakHashMap<>();
    private static Map<Player,Boolean> sizes(Player p){return p.level().isClientSide?SIZED_CLIENT:SIZED_SERVER;}
    private record Trait(Attribute attribute, UUID id, double amount, AttributeModifier.Operation operation) {}
    private static final Trait[] TRAITS = {
        trait(Attributes.MAX_HEALTH, 1, 8, AttributeModifier.Operation.ADDITION),
        trait(Attributes.ATTACK_DAMAGE, 2, 2, AttributeModifier.Operation.ADDITION),
        trait(Attributes.MOVEMENT_SPEED, 3, .22, AttributeModifier.Operation.MULTIPLY_TOTAL),
        trait(Attributes.ATTACK_SPEED, 4, .15, AttributeModifier.Operation.MULTIPLY_TOTAL)
    };
    private record Leap(long start, Vec3 direction, net.minecraft.server.level.ServerLevel level) {}

    private static Trait trait(Attribute a, int key, double amount, AttributeModifier.Operation op) {
        return new Trait(a, new UUID(0x27cead887b7c4400L, 0x997ff6a287bff000L | key), amount, op);
    }

    public static void init(IEventBus bus) {
        ABILITIES.register("beast_pounce", Beast::new);
        ABILITIES.register("beast_sweep", BeastSweep::new);
        ABILITIES.register(bus);
        BeastWallKick.register();
        var forge = MinecraftForge.EVENT_BUS;
        forge.addListener(Beast::onPlayerTick);
        forge.addListener(Beast::onSize);
        forge.addListener(Beast::refreshSize);
        forge.addListener(Beast::jump);
        forge.addListener(Beast::hurt);
        forge.addListener(Beast::braceLanding);
    }

    public static boolean powered(Player p) {
        return PowerUtil.hasPower(p, ID) || SuperpowerUtil.getSuperpowerIds(p).contains(ID);
    }

    public static boolean appearance(Player p) {
        return !p.isSpectator() && powered(p) && dev.xgeneration.colossus.Colossus.form(p, 1) <= 0;
    }

    private static void refreshSize(TickEvent.PlayerTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        var p = e.player;
        boolean sized = appearance(p);
        var sizes = sizes(p);
        if (sized == sizes.containsKey(p)) return;
        if (sized) sizes.put(p, Boolean.TRUE);
        else sizes.remove(p);
        p.refreshDimensions();
    }

    private static void onSize(net.minecraftforge.event.entity.EntityEvent.Size e) {
        if (e.getEntity() instanceof Player p && sizes(p).containsKey(p)) {
            e.setNewSize(e.getNewSize().scale(WIDTH, HEIGHT));
            e.setNewEyeHeight(e.getNewEyeHeight() * HEIGHT);
        }
    }

    public static boolean canClimb(Player p) {
        if (BeastWallKick.releasing(p)) return false;
        if (!p.isAlive() || p.onGround() || p.isSpectator() || p.getAbilities().flying || p.isPassenger()
            || p.isFallFlying() || p.isInWaterOrBubble() || p.isInLava() || !powered(p)) return false;
        if (p.level().isClientSide && p.zza <= .01f) return false;
        Vec3 forward = Vec3.directionFromRotation(0, p.getYRot());
        var body = p.getBoundingBox();
        var gripBand = new net.minecraft.world.phys.AABB(body.minX + .02, body.minY + .22, body.minZ + .02,
            body.maxX - .02, body.minY + p.getBbHeight() * .82, body.maxZ - .02);
        return p.level().getBlockCollisions(p, gripBand.move(forward.scale(.16))).iterator().hasNext();
    }

    @Override
    public void firstTick(LivingEntity e, AbilityInstance entry, IPowerHolder holder, boolean enabled) {
        if (enabled && e instanceof ServerPlayer p) pounce(p);
    }

    public static boolean pounce(ServerPlayer p) {
        if (!p.isAlive() || p.isSpectator() || !powered(p) || p.isPassenger() || !p.onGround()
            || p.isInWaterOrBubble() || p.getAbilities().flying) return false;
        long now = p.serverLevel().getGameTime();
        if (now < p.getPersistentData().getLong(READY)) return false;
        p.getPersistentData().putLong(READY, now + COOLDOWN);
        Vec3 dir = Vec3.directionFromRotation(0, p.getYRot());
        LEAPS.put(p, new Leap(now, dir, p.serverLevel()));
        BeastWallKick.pose(p,false);
        p.setDeltaMovement(dir.scale(.93).add(0, .52, 0));
        p.hurtMarked = true;
        p.serverLevel().playSound(null, p, SoundEvents.PLAYER_ATTACK_SWEEP, SoundSource.PLAYERS, .75f, .75f);
        return true;
    }

    private static void jump(LivingEvent.LivingJumpEvent e) {
        if (e.getEntity() instanceof Player p && !p.isInWaterOrBubble() && !p.isInLava() && powered(p)) {
            p.setDeltaMovement(p.getDeltaMovement().add(0, .105, 0));
        }
    }

    private static void braceLanding(net.minecraftforge.event.entity.living.LivingFallEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || e.getDistance() < 5f || !p.isShiftKeyDown()
            || !p.isAlive() || p.isSpectator() || p.isPassenger() || p.getAbilities().flying
            || p.isInWaterOrBubble() || !powered(p)) return;
        e.setDamageMultiplier(e.getDamageMultiplier() * .30f);
        p.serverLevel().sendParticles(ParticleTypes.CLOUD,p.getX(),p.getY()+.12,p.getZ(),6,.23,.04,.23,.025);
        p.serverLevel().playSound(null,p,SoundEvents.PLAYER_SMALL_FALL,SoundSource.PLAYERS,.52f,.82f);
    }

    private static void hurt(LivingHurtEvent e) {
        if (e.getEntity() instanceof ServerPlayer p && powered(p) && e.getSource().is(DamageTypes.FALL)) {
            e.setAmount(e.getAmount() * .30f);
        }
    }

    private static boolean targetable(ServerPlayer p, LivingEntity e) {
        return e != p && e.isAlive() && !e.isSpectator() && !p.isAlliedTo(e) && !e.isAlliedTo(p)
            && (!(e instanceof Player other) || p.canHarmPlayer(other)) && p.hasLineOfSight(e);
    }

    private static void onPlayerTick(TickEvent.PlayerTickEvent e) {
        if (e.phase != TickEvent.Phase.END || !(e.player instanceof ServerPlayer p)) return;
        boolean active = p.isAlive() && !p.isSpectator() && powered(p);
        if (p.tickCount % 5 == 0) {
            for (Trait t : TRAITS) {
                var a = p.getAttribute(t.attribute);
                if (a == null) continue;
                if (active && a.getModifier(t.id) == null)
                    a.addTransientModifier(new AttributeModifier(t.id, "Beast physiology", t.amount, t.operation));
                else if (!active && a.getModifier(t.id) != null) {
                    a.removeModifier(t.id);
                    if (t.attribute == Attributes.MAX_HEALTH && p.getHealth() > p.getMaxHealth()) {
                        p.setHealth(p.getMaxHealth());
                    }
                }
            }
        }
        Leap leap = LEAPS.get(p);
        if (leap == null) return;
        long age = p.serverLevel().getGameTime() - leap.start;
        if (!active || p.serverLevel() != leap.level || p.isPassenger()
            || age > 15 || (age > 2 && (p.onGround() || p.horizontalCollision))) {
            LEAPS.remove(p);
            return;
        }
        if (age < 2) return;
        LivingEntity best = null;
        double distance = Double.POSITIVE_INFINITY;
        var contact = p.getBoundingBox().inflate(.29, .20, .29).expandTowards(leap.direction.scale(.36));
        for (LivingEntity other : p.serverLevel().getEntitiesOfClass(LivingEntity.class, contact, l -> targetable(p, l))) {
            Vec3 offset = other.position().subtract(p.position());
            if (offset.dot(leap.direction) >= -.18 && offset.lengthSqr() < distance) {
                best = other;
                distance = offset.lengthSqr();
            }
        }
        if (best == null) return;
        LEAPS.remove(p);
        if (!best.hurt(p.damageSources().playerAttack(p), 7f)) return;
        best.knockback(.67, -leap.direction.x, -leap.direction.z);
        p.serverLevel().sendParticles(ParticleTypes.CRIT, best.getX(), best.getY(.55), best.getZ(), 9, .21, .28, .21, .11);
        p.serverLevel().playSound(null, best, SoundEvents.PLAYER_ATTACK_CRIT, SoundSource.PLAYERS, .9f, .8f);
    }
}

