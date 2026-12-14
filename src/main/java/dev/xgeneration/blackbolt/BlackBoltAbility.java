package dev.xgeneration.blackbolt;

import dev.xgeneration.XGeneration;
import dev.xgeneration.sentinel.HeavySentinel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.ServerChatEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingFallEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.threetag.palladium.power.IPowerHolder;
import net.threetag.palladium.power.ability.Ability;
import net.threetag.palladium.power.ability.AbilityInstance;
import net.threetag.palladium.util.property.IntegerProperty;
import org.joml.Vector3f;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * 5-slot Palladium ability implementation for Black Bolt (Inhuman King) — ZERO 0-100 grind bar, ZERO block destruction:
 *   0: Whisper · Quasi-Sonic Wave (hold to scale Whisper -> Sharp Call -> Stern Voice; releases conical sonic ripples & shatters projectiles)
 *   1: King's Fist · Electron Strike (high-impact forward lunge + electron shockwave that staggers Heavy Sentinels)
 *   2: Anti-Gravity Winged Flight (toggle free hover & high-speed glide with 3D spread wings)
 *   3: Tuning Fork Electron Beam (precision 44-block silver-blue electron particle lance from forehead)
 *   4: Destructive Roar · "ENOUGH" (0.8s inhale windup -> 32-block wide quasi-sonic devastation corridor)
 *   + Passive Easter Egg: "Vow of Silence" — speaking in chat unleashes a subtle non-destructive accidental whisper ripple!
 */
public final class BlackBoltAbility extends Ability {
    private static final DeferredRegister<Ability> REG =
        DeferredRegister.create(Ability.REGISTRY.getRegistryKey(), XGeneration.ID);
    private static final IntegerProperty SLOT =
        (IntegerProperty) new IntegerProperty("slot").configurable("Black Bolt skill slot");

    private static final DustParticleOptions ELECTRON_BLUE = new DustParticleOptions(new Vector3f(0.45f, 0.86f, 1.0f), 1.25f);
    private static final DustParticleOptions SONIC_VIOLET = new DustParticleOptions(new Vector3f(0.68f, 0.76f, 1.0f), 1.35f);

    private static final Map<ServerPlayer, State> STATES = new WeakHashMap<>();

    private static final class State {
        boolean flightEnabled;
        boolean chargingWhisper;
        int whisperChargeTicks;
        int roarInhaleTicks;
        int roarTorrentTicks;
        Vec3 roarOrigin;
        Vec3 roarDir;

        long nextWhisper;
        long nextFist;
        long nextBeam;
        long nextRoar;
        long nextChatWhisper;
        long lastActionTick = Long.MIN_VALUE;
        int lastActionSlot = -1;

        int forkGlowTicks;
        int syncTick;
    }

    public BlackBoltAbility() {
        withProperty(SLOT, 0);
    }

    public static void init(IEventBus modBus) {
        REG.register("black_bolt_power", BlackBoltAbility::new);
        REG.register(modBus);
        BlackBoltFx.register();
        var forge = MinecraftForge.EVENT_BUS;
        forge.addListener(BlackBoltAbility::onPlayerTick);
        forge.addListener(BlackBoltAbility::onLivingFall);
        forge.addListener(BlackBoltAbility::onServerChat);
        forge.addListener(BlackBoltAbility::onLogout);
        forge.addListener(BlackBoltAbility::onChangedDim);
        forge.addListener(BlackBoltAbility::onDeath);
        forge.addListener(BlackBoltAbility::onServerStopping);
    }

    private static State state(ServerPlayer p) {
        return STATES.computeIfAbsent(p, k -> new State());
    }

    public static boolean isFlightEnabled(ServerPlayer p) {
        State st = STATES.get(p);
        return st != null && st.flightEnabled;
    }

    public static void triggerSkillForTest(ServerPlayer p, int slot, float chargeRatio) {
        State st = state(p);
        long now = p.serverLevel().getGameTime();
        switch (slot) {
            case 0 -> releaseWhisper(p, st, now, Mth.clamp(chargeRatio, 0f, 1f));
            case 1 -> performKingsFist(p, st, now);
            case 2 -> setFlight(p, st, !st.flightEnabled);
            case 3 -> performForkBeam(p, st, now);
            case 4 -> startDestructiveRoar(p, st, now);
        }
    }

    public static final int CHAT_MAX_CHARS = 40;

    public record ChatWaveStats(int rawChars, int effectiveChars, boolean capped,
                                float ratio, float range, float radius, float damage,
                                float knockback, int durationTicks, int cooldownTicks, boolean staggerSentinel) {}

    public static int countSpokenChars(String text) {
        if (text == null || text.isEmpty()) return 0;
        int count = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if (!Character.isWhitespace(cp)) count++;
            i += Character.charCount(cp);
        }
        return count;
    }

    public static ChatWaveStats computeChatStats(String message) {
        int raw = countSpokenChars(message);
        if (raw <= 0) {
            return new ChatWaveStats(0, 0, false, 0f, 0f, 0f, 0f, 0f, 0, 0, false);
        }
        int effective = Math.min(CHAT_MAX_CHARS, raw);
        boolean capped = raw >= CHAT_MAX_CHARS;
        float linear = Mth.clamp((effective - 1) / (float) (CHAT_MAX_CHARS - 1), 0f, 1f);
        float curve = (float) Math.pow(linear, 0.85);
        float range = Mth.lerp(curve, 9.0f, 28.0f);
        float radius = Mth.lerp(curve, 2.6f, 6.8f);
        float damage = Mth.lerp(curve, 6.0f, 24.0f);
        float knock = Mth.lerp(curve, 0.95f, 2.35f);
        int duration = Math.round(Mth.lerp(curve, 14f, 24f));
        int cooldown = Math.round(Mth.lerp(curve, 60f, 140f));
        return new ChatWaveStats(raw, effective, capped, curve, range, radius, damage, knock, duration, cooldown, effective >= 15);
    }

    public static ChatWaveStats triggerChatWhisperForTest(ServerPlayer p, String message) {
        State st = state(p);
        st.nextChatWhisper = 0;
        return triggerSpokenChatWave(p, st, p.serverLevel().getGameTime(), message);
    }

    // ==================== PALLADIUM LIFECYCLE ====================
    @Override
    public void firstTick(LivingEntity entity, AbilityInstance entry, IPowerHolder holder, boolean enabled) {
        if (!enabled || !(entity instanceof ServerPlayer p)) return;
        int slot = entry.getProperty(SLOT);
        State st = state(p);
        long now = p.serverLevel().getGameTime();

        if (slot == 0) {
            if (now < st.nextWhisper) {
                p.displayClientMessage(Component.translatable("message.xgeneration.black_bolt.cd",
                    String.format(java.util.Locale.ROOT, "%.1f", (st.nextWhisper - now) / 20.0)), true);
                return;
            }
            st.chargingWhisper = true;
            st.whisperChargeTicks = 0;
            st.forkGlowTicks = 24;
            BlackBoltFx.broadcastPose(p, BlackBoltFx.Pose.WHISPER_CHARGE, 28);
            p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.AMETHYST_BLOCK_RESONATE, SoundSource.PLAYERS, 0.7f, 0.75f);
            sync(p, st, 0f);
            return;
        }
        if (slot == 2) {
            setFlight(p, st, true);
            return;
        }

        if (st.lastActionTick == now && st.lastActionSlot == slot) return;
        st.lastActionTick = now;
        st.lastActionSlot = slot;

        switch (slot) {
            case 1 -> performKingsFist(p, st, now);
            case 3 -> performForkBeam(p, st, now);
            case 4 -> startDestructiveRoar(p, st, now);
        }
    }

    @Override
    public void tick(LivingEntity entity, AbilityInstance entry, IPowerHolder holder, boolean enabled) {
        if (!(entity instanceof ServerPlayer p)) return;
        int slot = entry.getProperty(SLOT);
        State st = state(p);
        if (slot == 0 && enabled && st.chargingWhisper) {
            st.whisperChargeTicks = Math.min(24, st.whisperChargeTicks + 1);
            st.forkGlowTicks = 12;
        }
        if (slot == 2 && enabled && !st.flightEnabled) {
            setFlight(p, st, true);
        }
    }

    @Override
    public void lastTick(LivingEntity entity, AbilityInstance entry, IPowerHolder holder, boolean enabled) {
        if (!(entity instanceof ServerPlayer p)) return;
        int slot = entry.getProperty(SLOT);
        State st = STATES.get(p);
        if (st == null) return;
        if (slot == 0 && st.chargingWhisper) {
            float ratio = Mth.clamp(st.whisperChargeTicks / 24.0f, 0f, 1f);
            st.chargingWhisper = false;
            st.whisperChargeTicks = 0;
            releaseWhisper(p, st, p.serverLevel().getGameTime(), ratio);
        } else if (slot == 2) {
            setFlight(p, st, false);
        }
    }

    // ==================== SLOT 0: WHISPER · QUASI-SONIC CONE ====================
    private static void releaseWhisper(ServerPlayer p, State st, long now, float charge) {
        if (now < st.nextWhisper) return;
        ServerLevel lvl = p.serverLevel();
        Vec3 dir = p.getLookAngle().normalize();
        Vec3 origin = p.getEyePosition().add(dir.scale(0.65)).add(0, -0.15, 0);

        float range = Mth.lerp(charge, 13.0f, 24.0f);
        float maxRadius = Mth.lerp(charge, 3.0f, 6.4f);
        float damage = Mth.lerp(charge, 7.5f, 17.5f);
        float knock = Mth.lerp(charge, 1.05f, 2.05f);

        st.nextWhisper = now + (charge > 0.55f ? 52 : 28);
        st.forkGlowTicks = 22;

        BlackBoltFx.broadcastWave(lvl, BlackBoltFx.WaveKind.WHISPER_CONE, p.getId(), origin, dir, range, maxRadius, 18);
        BlackBoltFx.broadcastPose(p, BlackBoltFx.Pose.WHISPER_RELEASE, 14);
        lvl.playSound(null, p.blockPosition(), SoundEvents.WARDEN_SONIC_BOOM, SoundSource.PLAYERS,
            0.85f + charge * 0.55f, Mth.lerp(charge, 1.45f, 0.85f));
        lvl.sendParticles(SONIC_VIOLET, origin.x + dir.x, origin.y + dir.y, origin.z + dir.z, 18, 0.5, 0.5, 0.5, 0.08);

        applySonicCone(lvl, p, origin, dir, range, maxRadius, damage, knock, charge >= 0.6f);
        sync(p, st, 0.25f + charge * 0.45f);
    }

    // ==================== SLOT 1: KING'S FIST · ELECTRON STRIKE ====================
    private static void performKingsFist(ServerPlayer p, State st, long now) {
        if (now < st.nextFist) {
            p.displayClientMessage(Component.translatable("message.xgeneration.black_bolt.cd",
                String.format(java.util.Locale.ROOT, "%.1f", (st.nextFist - now) / 20.0)), true);
            return;
        }
        ServerLevel lvl = p.serverLevel();
        Vec3 dir = p.getLookAngle().normalize();
        Vec3 horiz = new Vec3(dir.x, Mth.clamp(dir.y, -0.25, 0.35), dir.z).normalize();

        // Forward kinetic surge!
        p.setDeltaMovement(horiz.scale(1.65).add(0, 0.16, 0));
        p.hurtMarked = true;
        p.fallDistance = 0f;

        Vec3 hitCenter = p.getEyePosition().add(dir.scale(3.2)).add(0, -0.35, 0);
        st.nextFist = now + 70; // 3.5s CD
        st.forkGlowTicks = 24;

        BlackBoltFx.broadcastWave(lvl, BlackBoltFx.WaveKind.KINGS_FIST_SHOCK, p.getId(), hitCenter, dir, 4.8f, 4.4f, 16);
        BlackBoltFx.broadcastPose(p, BlackBoltFx.Pose.KINGS_FIST, 14);
        lvl.playSound(null, BlockPos.containing(hitCenter), SoundEvents.GENERIC_EXPLODE, SoundSource.PLAYERS, 1.0f, 1.35f);
        lvl.playSound(null, BlockPos.containing(hitCenter), SoundEvents.LIGHTNING_BOLT_IMPACT, SoundSource.PLAYERS, 0.9f, 1.45f);
        lvl.sendParticles(ELECTRON_BLUE, hitCenter.x, hitCenter.y, hitCenter.z, 32, 1.2, 0.9, 1.2, 0.14);

        DamageSource src = quasiSonicSource(lvl, p);
        LivingEntity primary = null;
        double bestDist = Double.MAX_VALUE;
        var candidates = lvl.getEntitiesOfClass(LivingEntity.class, new AABB(hitCenter, hitCenter).inflate(4.6), e -> validTarget(p, e));
        for (LivingEntity e : candidates) {
            double d = e.distanceToSqr(hitCenter);
            if (d < bestDist) {
                bestDist = d;
                primary = e;
            }
        }
        for (LivingEntity e : candidates) {
            boolean mainHit = (e == primary);
            e.invulnerableTime = 0;
            e.hurt(src, mainHit ? 16.5f : 9.0f);
            Vec3 away = e.position().subtract(p.position());
            Vec3 push = (away.lengthSqr() < 0.01 ? dir : away.normalize()).scale(mainHit ? 1.55 : 1.05);
            e.setDeltaMovement(push.x, mainHit ? 0.58 : 0.36, push.z);
            e.hurtMarked = true;
            if (e instanceof HeavySentinel hs) {
                hs.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 55, 4, false, false));
                hs.getNavigation().stop();
                lvl.sendParticles(ParticleTypes.ELECTRIC_SPARK, hs.getX(), hs.getY() + 3.0, hs.getZ(), 20, 1.0, 1.4, 1.0, 0.14);
            }
        }
        sync(p, st, 0.35f);
    }

    // ==================== SLOT 2: ANTI-GRAVITY WINGED FLIGHT ====================
    private static void setFlight(ServerPlayer p, State st, boolean enable) {
        st.flightEnabled = enable;
        if (!p.isCreative() && !p.isSpectator()) {
            p.getAbilities().mayfly = enable;
            if (enable) {
                p.getAbilities().flying = true;
                p.getAbilities().setFlyingSpeed(0.085f);
            } else {
                p.getAbilities().flying = false;
                p.getAbilities().setFlyingSpeed(0.05f);
            }
            p.onUpdateAbilities();
        }
        if (enable) {
            p.setDeltaMovement(p.getDeltaMovement().x, Math.max(p.getDeltaMovement().y, 0.32), p.getDeltaMovement().z);
            p.hurtMarked = true;
            p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.ELYTRA_FLYING, SoundSource.PLAYERS, 0.7f, 1.35f);
        }
        sync(p, st, 0f);
    }

    // ==================== SLOT 3: TUNING FORK ELECTRON BEAM ====================
    private static void performForkBeam(ServerPlayer p, State st, long now) {
        if (now < st.nextBeam) {
            p.displayClientMessage(Component.translatable("message.xgeneration.black_bolt.cd",
                String.format(java.util.Locale.ROOT, "%.1f", (st.nextBeam - now) / 20.0)), true);
            return;
        }
        ServerLevel lvl = p.serverLevel();
        Vec3 dir = p.getLookAngle().normalize();
        Vec3 start = p.getEyePosition().add(0, 0.12, 0).add(dir.scale(0.35));
        double maxRange = 44.0;
        Vec3 end = start.add(dir.scale(maxRange));

        HitResult hit = lvl.clip(new ClipContext(start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        double reach = hit.getType() == HitResult.Type.MISS ? maxRange : Math.max(1.5, hit.getLocation().distanceTo(start));
        Vec3 impact = start.add(dir.scale(reach));

        st.nextBeam = now + 60; // 3.0s CD
        st.forkGlowTicks = 28;

        BlackBoltFx.broadcastWave(lvl, BlackBoltFx.WaveKind.FORK_BEAM, p.getId(), start, dir, (float) reach, 0.42f, 14);
        BlackBoltFx.broadcastPose(p, BlackBoltFx.Pose.FORK_BEAM, 14);
        lvl.playSound(null, p.blockPosition(), SoundEvents.BEACON_ACTIVATE, SoundSource.PLAYERS, 1.0f, 1.75f);
        lvl.playSound(null, BlockPos.containing(impact), SoundEvents.LIGHTNING_BOLT_IMPACT, SoundSource.PLAYERS, 0.85f, 1.55f);
        lvl.sendParticles(ELECTRON_BLUE, impact.x, impact.y, impact.z, 20, 0.55, 0.55, 0.55, 0.10);

        DamageSource src = quasiSonicSource(lvl, p);
        AABB box = new AABB(start, impact).inflate(1.35);
        for (LivingEntity e : lvl.getEntitiesOfClass(LivingEntity.class, box, cand -> validTarget(p, cand))) {
            if (distanceToSegment(e.getBoundingBox().getCenter(), start, impact) <= 1.25) {
                e.invulnerableTime = 0;
                e.hurt(src, 14.0f);
                e.setDeltaMovement(dir.scale(0.85).add(0, 0.25, 0));
                e.hurtMarked = true;
            }
        }
        sync(p, st, 0.22f);
    }

    // ==================== SLOT 4: DESTRUCTIVE ROAR · "ENOUGH" ====================
    private static void startDestructiveRoar(ServerPlayer p, State st, long now) {
        if (st.roarInhaleTicks > 0 || st.roarTorrentTicks > 0) return;
        if (now < st.nextRoar) {
            p.displayClientMessage(Component.translatable("message.xgeneration.black_bolt.cd",
                String.format(java.util.Locale.ROOT, "%.1f", (st.nextRoar - now) / 20.0)), true);
            return;
        }
        st.roarInhaleTicks = 16; // 0.8s dramatic inhale windup!
        st.nextRoar = now + 320; // 16s CD
        st.forkGlowTicks = 48;

        ServerLevel lvl = p.serverLevel();
        Vec3 dir = p.getLookAngle().normalize();
        Vec3 mouth = p.getEyePosition().add(dir.scale(0.6)).add(0, -0.15, 0);
        BlackBoltFx.broadcastWave(lvl, BlackBoltFx.WaveKind.ROAR_INHALE, p.getId(), mouth, dir, 6.0f, 5.5f, 16);
        BlackBoltFx.broadcastPose(p, BlackBoltFx.Pose.ROAR_INHALE, 18);
        lvl.playSound(null, p.blockPosition(), SoundEvents.WARDEN_SONIC_CHARGE, SoundSource.PLAYERS, 1.5f, 0.72f);
        p.displayClientMessage(Component.translatable("message.xgeneration.black_bolt.roar_charge"), true);
        sync(p, st, 0.30f);
    }

    private static void tickRoar(ServerPlayer p, State st) {
        ServerLevel lvl = p.serverLevel();
        if (st.roarInhaleTicks > 0) {
            st.roarInhaleTicks--;
            st.forkGlowTicks = 24;
            if (st.roarInhaleTicks % 3 == 0) {
                Vec3 m = p.getEyePosition().add(p.getLookAngle().scale(0.6));
                lvl.sendParticles(ELECTRON_BLUE, m.x, m.y, m.z, 8, 1.4, 1.0, 1.4, -0.05);
            }
            if (st.roarInhaleTicks == 0) {
                // UNLEASH DESTRUCTIVE ROAR!
                st.roarTorrentTicks = 22;
                st.roarDir = p.getLookAngle().normalize();
                st.roarOrigin = p.getEyePosition().add(st.roarDir.scale(0.75)).add(0, -0.15, 0);
                BlackBoltFx.broadcastWave(lvl, BlackBoltFx.WaveKind.ROAR_TORRENT, p.getId(),
                    st.roarOrigin, st.roarDir, 32.0f, 7.6f, 26);
                BlackBoltFx.broadcastPose(p, BlackBoltFx.Pose.ROAR_UNLEASH, 24);
                lvl.playSound(null, p.blockPosition(), SoundEvents.WARDEN_SONIC_BOOM, SoundSource.PLAYERS, 2.0f, 0.62f);
                lvl.playSound(null, p.blockPosition(), SoundEvents.ENDER_DRAGON_GROWL, SoundSource.PLAYERS, 1.4f, 0.58f);
                p.displayClientMessage(Component.translatable("message.xgeneration.black_bolt.roar_unleash"), true);
                // Slight recoil pushback on Black Bolt himself
                p.setDeltaMovement(p.getDeltaMovement().subtract(st.roarDir.scale(0.55)).add(0, 0.12, 0));
                p.hurtMarked = true;
                sync(p, st, 0.95f);
            }
            return;
        }

        if (st.roarTorrentTicks > 0) {
            st.roarTorrentTicks--;
            st.forkGlowTicks = 16;
            if (st.roarTorrentTicks % 4 == 0) {
                Vec3 dir = p.getLookAngle().normalize();
                Vec3 origin = p.getEyePosition().add(dir.scale(0.7)).add(0, -0.15, 0);
                applySonicCone(lvl, p, origin, dir, 32.0f, 7.6f, 6.2f, 2.15f, true);
            }
        }
    }

    // ==================== VOW OF SILENCE · CHAT SONIC ATTACK (SCALES WITH LENGTH, CAPPED) ====================
    private static void onServerChat(ServerChatEvent e) {
        ServerPlayer sp = e.getPlayer();
        if (sp == null || !sp.isAlive() || sp.isSpectator() || !BlackBolt.worn(sp)) return;
        String raw = e.getRawText();
        if (raw == null || raw.isBlank()) {
            raw = e.getMessage() != null ? e.getMessage().getString() : "";
        }
        if (countSpokenChars(raw) <= 0) return;

        State st = state(sp);
        long now = sp.serverLevel().getGameTime();
        if (now < st.nextChatWhisper) {
            sp.displayClientMessage(Component.translatable("message.xgeneration.black_bolt.chat_cd",
                String.format(java.util.Locale.ROOT, "%.1f", (st.nextChatWhisper - now) / 20.0)), true);
            return;
        }
        triggerSpokenChatWave(sp, st, now, raw);
    }

    private static ChatWaveStats triggerSpokenChatWave(ServerPlayer sp, State st, long now, String message) {
        ChatWaveStats stats = computeChatStats(message);
        if (stats.rawChars() <= 0) return stats;

        st.nextChatWhisper = now + stats.cooldownTicks();
        st.forkGlowTicks = Math.round(Mth.lerp(stats.ratio(), 16f, 34f));

        ServerLevel lvl = sp.serverLevel();
        Vec3 dir = sp.getLookAngle().normalize();
        Vec3 origin = sp.getEyePosition().add(dir.scale(0.65)).add(0, -0.14, 0);

        BlackBoltFx.broadcastWave(lvl, BlackBoltFx.WaveKind.CHAT_WHISPER, sp.getId(),
            origin, dir, stats.range(), stats.radius(), stats.durationTicks());
        BlackBoltFx.broadcastPose(sp,
            stats.ratio() >= 0.65f ? BlackBoltFx.Pose.ROAR_UNLEASH : BlackBoltFx.Pose.WHISPER_RELEASE,
            stats.ratio() >= 0.65f ? 18 : 12);

        lvl.playSound(null, sp.blockPosition(), SoundEvents.WARDEN_SONIC_BOOM, SoundSource.PLAYERS,
            Mth.lerp(stats.ratio(), 0.70f, 1.85f), Mth.lerp(stats.ratio(), 1.60f, 0.68f));
        if (stats.ratio() >= 0.70f) {
            lvl.playSound(null, sp.blockPosition(), SoundEvents.ENDER_DRAGON_GROWL, SoundSource.PLAYERS, 0.9f, 0.65f);
            sp.setDeltaMovement(sp.getDeltaMovement().subtract(dir.scale(0.35 * stats.ratio())).add(0, 0.08, 0));
            sp.hurtMarked = true;
        }
        lvl.sendParticles(SONIC_VIOLET, origin.x + dir.x, origin.y + dir.y, origin.z + dir.z,
            Math.round(Mth.lerp(stats.ratio(), 10f, 34f)), 0.55, 0.55, 0.55, 0.08);

        applySonicCone(lvl, sp, origin, dir, stats.range(), stats.radius(), stats.damage(), stats.knockback(), stats.staggerSentinel());

        Component capTag = stats.capped()
            ? Component.translatable("message.xgeneration.black_bolt.chat_capped")
            : Component.empty();
        sp.displayClientMessage(Component.translatable("message.xgeneration.black_bolt.chat_wave",
            stats.effectiveChars(),
            capTag,
            Math.round(stats.range()),
            String.format(java.util.Locale.ROOT, "%.1f", stats.damage())), true);
        sync(sp, st, Mth.lerp(stats.ratio(), 0.18f, 0.78f));
        return stats;
    }

    // ==================== SHARED QUASI-SONIC CONE LOGIC (ZERO BLOCK DAMAGE) ====================
    private static void applySonicCone(ServerLevel lvl, ServerPlayer caster, Vec3 origin, Vec3 dir,
                                       float range, float maxRadius, float damage, float knockback, boolean staggerSentinel) {
        Vec3 tip = origin.add(dir.scale(range));
        AABB box = new AABB(origin, tip).inflate(maxRadius);

        // Shatter hostile projectiles in cone
        for (Projectile proj : lvl.getEntitiesOfClass(Projectile.class, box, pr -> pr.isAlive() && pr.getOwner() != caster)) {
            Vec3 to = proj.position().subtract(origin);
            double along = to.dot(dir);
            if (along < 0 || along > range) continue;
            double allowedR = 1.2 + (along / range) * maxRadius;
            if (to.subtract(dir.scale(along)).length() <= allowedR) {
                lvl.sendParticles(SONIC_VIOLET, proj.getX(), proj.getY(), proj.getZ(), 5, 0.15, 0.15, 0.15, 0.04);
                proj.discard();
            }
        }

        DamageSource src = quasiSonicSource(lvl, caster);
        for (LivingEntity mob : lvl.getEntitiesOfClass(LivingEntity.class, box, e -> validTarget(caster, e))) {
            Vec3 to = mob.getBoundingBox().getCenter().subtract(origin);
            double along = to.dot(dir);
            if (along < -0.5 || along > range) continue;
            double allowedR = 1.45 + (Math.max(0.0, along) / range) * maxRadius;
            double perp = to.subtract(dir.scale(along)).length();
            if (perp <= allowedR) {
                mob.invulnerableTime = 0;
                mob.hurt(src, damage);
                Vec3 push = dir.scale(knockback).add(0, Math.min(0.85, 0.30 + knockback * 0.22), 0);
                mob.setDeltaMovement(push);
                mob.hurtMarked = true;
                lvl.sendParticles(ELECTRON_BLUE, mob.getX(), mob.getY() + mob.getBbHeight() * 0.5, mob.getZ(), 8, 0.35, 0.35, 0.35, 0.06);
                if (staggerSentinel && mob instanceof HeavySentinel hs) {
                    hs.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 60, 4, false, false));
                    hs.getNavigation().stop();
                }
            }
        }
    }

    // ==================== TICK & LIFECYCLE ====================
    private static void onPlayerTick(TickEvent.PlayerTickEvent e) {
        if (e.phase != TickEvent.Phase.END || !(e.player instanceof ServerPlayer p)) return;
        boolean worn = BlackBolt.worn(p);
        State st = STATES.get(p);
        if (!worn) {
            if (st != null) {
                if (st.flightEnabled) setFlight(p, st, false);
                STATES.remove(p);
            }
            return;
        }
        if (st == null) st = state(p);
        if (st.forkGlowTicks > 0) st.forkGlowTicks--;

        // Maintain Anti-Gravity flight perks & subtle electron glide particles
        if (st.flightEnabled) {
            if (!p.isCreative() && !p.isSpectator() && !p.getAbilities().mayfly) {
                p.getAbilities().mayfly = true;
                p.getAbilities().setFlyingSpeed(0.085f);
                p.onUpdateAbilities();
            }
            p.fallDistance = 0f;
            if (p.getAbilities().flying && p.tickCount % 3 == 0 && p.getDeltaMovement().lengthSqr() > 0.02) {
                p.serverLevel().sendParticles(ELECTRON_BLUE, p.getX(), p.getY() + 0.9, p.getZ(), 2, 0.55, 0.15, 0.55, 0.01);
            }
        }

        if (st.roarInhaleTicks > 0 || st.roarTorrentTicks > 0) {
            tickRoar(p, st);
        }

        if (++st.syncTick >= 3) {
            st.syncTick = 0;
            sync(p, st, 0f);
        }
    }

    private static void onLivingFall(LivingFallEvent e) {
        if (e.getEntity() instanceof ServerPlayer p && BlackBolt.worn(p)) {
            e.setDamageMultiplier(0.0f);
        }
    }

    private static void sync(ServerPlayer p, State st, float shake) {
        float whisperRatio = st.chargingWhisper ? Mth.clamp(st.whisperChargeTicks / 24.0f, 0f, 1f) : 0f;
        boolean airborneWings = st.flightEnabled && (p.getAbilities().flying || !p.onGround());
        BlackBoltFx.syncStatus(p, airborneWings, whisperRatio, st.roarInhaleTicks, st.forkGlowTicks, shake);
    }

    private static void cleanup(ServerPlayer p) {
        State st = STATES.remove(p);
        if (st != null && st.flightEnabled) {
            setFlight(p, st, false);
        }
    }

    private static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) cleanup(p);
    }

    private static void onChangedDim(PlayerEvent.PlayerChangedDimensionEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) {
            State st = STATES.get(p);
            if (st != null) sync(p, st, 0f);
        }
    }

    private static void onDeath(LivingDeathEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) cleanup(p);
    }

    private static void onServerStopping(ServerStoppingEvent e) {
        STATES.clear();
    }

    private static DamageSource quasiSonicSource(ServerLevel lvl, ServerPlayer attacker) {
        var holder = lvl.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).getHolderOrThrow(BlackBolt.QUASI_SONIC_DAMAGE);
        return new DamageSource(holder, attacker);
    }

    private static boolean validTarget(ServerPlayer attacker, LivingEntity e) {
        if (e == attacker || !e.isAlive() || e.isSpectator()) return false;
        if (e instanceof Player && !attacker.serverLevel().getServer().isPvpAllowed()) return false;
        if (e instanceof OwnableEntity own && attacker.getUUID().equals(own.getOwnerUUID())) return false;
        return true;
    }

    private static double distanceToSegment(Vec3 p, Vec3 a, Vec3 b) {
        Vec3 ab = b.subtract(a);
        double len2 = ab.lengthSqr();
        if (len2 < 1e-5) return p.distanceTo(a);
        double t = Mth.clamp(p.subtract(a).dot(ab) / len2, 0.0, 1.0);
        return p.distanceTo(a.add(ab.scale(t)));
    }
}
