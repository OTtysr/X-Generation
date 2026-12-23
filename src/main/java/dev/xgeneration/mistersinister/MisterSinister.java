package dev.xgeneration.mistersinister;

import dev.xgeneration.XGeneration;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.DeferredRegister;
import net.threetag.palladium.power.IPowerHolder;
import net.threetag.palladium.power.SuperpowerUtil;
import net.threetag.palladium.power.ability.Ability;
import net.threetag.palladium.power.ability.AbilityInstance;

/**
 * 凶兆先生（Mister Sinister）模块入口与肢体系统。
 * 伤害按命中部位落到独立肢体生命值，肢体每 3 秒缓慢自愈 1 点，技能“快速愈合”立即治疗伤势最重的肢体。
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class MisterSinister {
    public static final ResourceLocation ID = XGeneration.id("mister_sinister");
    public static final float MAX_LIMB_HP = 20f;
    public static final float HEAL_AMOUNT = 10f;
    public static final int HEAL_COOLDOWN = 200;
    public static final int REGEN_INTERVAL = 60;
    private static final String KEY_PREFIX = "xgeneration.mister_sinister.limb.";
    private static final String HEAL_READY = "xgeneration.mister_sinister.heal_ready";
    private static final DeferredRegister<Ability> ABILITIES =
        DeferredRegister.create(Ability.REGISTRY.getRegistryKey(), XGeneration.ID);

    public enum Limb {
        HEAD("head"), TORSO("torso"), LEFT_ARM("left_arm"),
        RIGHT_ARM("right_arm"), LEFT_LEG("left_leg"), RIGHT_LEG("right_leg");

        public final String key;

        Limb(String key) {
            this.key = key;
        }

        public float max() {
            return MAX_LIMB_HP;
        }

        public String translationKey() {
            return "hud.xgeneration.mister_sinister.limb." + key;
        }
    }

    private MisterSinister() {}

    public static void init(IEventBus modBus) {
        ABILITIES.register("mister_sinister_limb_heal", LimbHeal::new);
        ABILITIES.register(modBus);
        MisterSinisterNet.register();
    }

    public static boolean powered(Player player) {
        return player != null && SuperpowerUtil.getSuperpowerIds(player).contains(ID);
    }

    public static float current(ServerPlayer player, Limb limb) {
        var data = player.getPersistentData();
        String key = KEY_PREFIX + limb.key;
        return data.contains(key) ? Mth.clamp(data.getFloat(key), 0f, limb.max()) : limb.max();
    }

    private static void store(ServerPlayer player, Limb limb, float hp) {
        player.getPersistentData().putFloat(KEY_PREFIX + limb.key, Mth.clamp(hp, 0f, limb.max()));
    }

    private static void reset(ServerPlayer player) {
        var data = player.getPersistentData();
        for (Limb limb : Limb.values()) data.remove(KEY_PREFIX + limb.key);
        data.remove(HEAL_READY);
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onHurt(LivingHurtEvent event) {
        if (event.getEntity().level().isClientSide || !(event.getEntity() instanceof ServerPlayer player)) return;
        if (!powered(player) || player.isSpectator() || player.isCreative()) return;
        DamageSource source = event.getSource();
        if (source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)) return;
        float amount = event.getAmount();
        if (amount <= 0f) return;
        Limb limb = chooseLimb(player, source);
        float hp = current(player, limb);
        float absorbed = Math.min(hp, amount);
        store(player, limb, hp - absorbed);
        event.setAmount(amount - absorbed);
        if (absorbed > 0f) MisterSinisterNet.sync(player);
    }

    private static Limb chooseLimb(ServerPlayer player, DamageSource source) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        if (source.is(DamageTypeTags.IS_FALL)) return rng.nextBoolean() ? Limb.LEFT_LEG : Limb.RIGHT_LEG;
        if (source.is(DamageTypeTags.IS_PROJECTILE)) {
            double roll = rng.nextDouble();
            if (roll < 0.25) return Limb.HEAD;
            if (roll < 0.70) return Limb.TORSO;
            return rng.nextBoolean() ? Limb.LEFT_ARM : Limb.RIGHT_ARM;
        }
        if (source.is(DamageTypeTags.IS_EXPLOSION)) return Limb.values()[rng.nextInt(Limb.values().length)];
        Entity attacker = source.getEntity();
        if (attacker != null && attacker != player && attacker instanceof LivingEntity) {
            double dy = attacker.getEyeY() - player.getEyeY();
            if (dy > 0.6) return Limb.HEAD;
            if (dy < -0.6) return rng.nextBoolean() ? Limb.LEFT_LEG : Limb.RIGHT_LEG;
            Vec3 to = attacker.position().subtract(player.position());
            Vec3 flat = new Vec3(to.x, 0, to.z);
            Vec3 look = player.getLookAngle();
            Vec3 flatLook = new Vec3(look.x, 0, look.z);
            if (flat.lengthSqr() > 1e-4 && flatLook.lengthSqr() > 1e-4) {
                double dot = flat.normalize().dot(flatLook.normalize());
                if (dot > 0.35) {
                    double roll = rng.nextDouble();
                    if (roll < 0.35) return Limb.HEAD;
                    if (roll < 0.80) return Limb.TORSO;
                    return rng.nextBoolean() ? Limb.LEFT_ARM : Limb.RIGHT_ARM;
                }
                if (dot < -0.35) return Limb.TORSO;
                Vec3 flatRight = new Vec3(-look.z, 0, look.x).normalize();
                return flat.dot(flatRight) > 0 ? Limb.RIGHT_ARM : Limb.LEFT_ARM;
            }
            return Limb.TORSO;
        }
        return Limb.TORSO;
    }

    @SubscribeEvent
    public static void regen(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player)) return;
        if (!player.isAlive() || !powered(player)) return;
        if (player.level().getGameTime() % REGEN_INTERVAL != 0) return;
        for (Limb limb : Limb.values()) {
            float hp = current(player, limb);
            if (hp < limb.max()) store(player, limb, Math.min(limb.max(), hp + 1f));
        }
        MisterSinisterNet.sync(player);
    }

    static boolean heal(ServerPlayer player) {
        if (!powered(player) || !player.isAlive()) return false;
        Limb target = null;
        float best = 1f;
        for (Limb limb : Limb.values()) {
            float hp = current(player, limb);
            if (hp < limb.max()) {
                float ratio = hp / limb.max();
                if (target == null || ratio < best) {
                    target = limb;
                    best = ratio;
                }
            }
        }
        if (target == null) {
            message(player, "hud.xgeneration.mister_sinister.no_injury");
            return false;
        }
        long now = player.level().getGameTime();
        long ready = player.getPersistentData().getLong(HEAL_READY);
        if (now < ready) {
            int seconds = (int) Math.ceil((ready - now) / 20.0);
            message(player, "hud.xgeneration.mister_sinister.cooldown", seconds);
            return false;
        }
        store(player, target, Math.min(target.max(), current(player, target) + HEAL_AMOUNT));
        player.getPersistentData().putLong(HEAL_READY, now + HEAL_COOLDOWN);
        MisterSinisterNet.sync(player);
        message(player, "hud.xgeneration.mister_sinister.healed", Component.translatable(target.translationKey()));
        if (player.level() instanceof ServerLevel level) {
            level.playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.8f, 1.2f);
            level.sendParticles(ParticleTypes.HEART, player.getX(), player.getY() + 1.0, player.getZ(),
                10, 0.35, 0.5, 0.35, 0.0);
        }
        return true;
    }

    private static void message(ServerPlayer player, String key, Object... args) {
        player.displayClientMessage(Component.translatable(key, args), true);
    }

    @SubscribeEvent
    public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) MisterSinisterNet.sync(player);
    }

    @SubscribeEvent
    public static void respawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            reset(player);
            MisterSinisterNet.sync(player);
        }
    }

    public static final class LimbHeal extends Ability {
        @Override
        public void firstTick(LivingEntity actor, AbilityInstance entry, IPowerHolder holder, boolean enabled) {
            if (enabled && actor instanceof ServerPlayer player) heal(player);
        }
    }
}