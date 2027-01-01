package dev.xgeneration.jeangrey;

import dev.xgeneration.PsychicShield;
import dev.xgeneration.XGeneration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingChangeTargetEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.threetag.palladium.power.IPowerHolder;
import net.threetag.palladium.power.ability.Ability;
import net.threetag.palladium.power.ability.AbilityInstance;
import net.threetag.palladium.util.property.IntegerProperty;
import net.threetag.palladium.util.property.PalladiumProperty;
import net.threetag.palladium.util.property.PropertyManager;
import net.threetag.palladium.util.property.SyncType;

/**
 * 琴·葛蕾主动技能（二技能「心灵错乱」与三技能「念力重压场」）的服务端权威控制器。
 *
 * <p>复用 Palladium 技能栏原生按键与冷却进度同步；防心灵头盔判定复用跨角色共享的
 * {@link PsychicShield}，重压场压飞状态通过 {@link #isGravitySuppressed(Entity)} 对各飞行控制器暴露。
 */
public final class JeanGreyPsychicSkills extends Ability {
    static final PalladiumProperty<Integer> MODE = new IntegerProperty("jean_mode").sync(SyncType.EVERYONE);

    public static final class ModeSwitch extends Ability {
        @Override
        public void registerUniqueProperties(PropertyManager properties) {
            super.registerUniqueProperties(properties);
            properties.register(MODE, JeanGrey.BARRAGE);
        }

        @Override
        public void firstTick(LivingEntity entity, AbilityInstance entry, IPowerHolder holder, boolean enabled) {
            if (!enabled || !(entity instanceof ServerPlayer player) || !player.isAlive() || player.isSpectator()) return;
            int next = (entry.getProperty(MODE) + 1) % 3;
            entry.setUniqueProperty(MODE, next);
            if (next == JeanGrey.HUMAN) {
                removeWellsOwnedBy(player.server, player.getUUID());
                // End only this caster's ongoing influence. Incoming debuffs and cooldowns stay intact.
                SCRAMBLED_PLAYERS.replaceAll((id, effect) -> effect.casterId().equals(player.getUUID())
                    ? new ScrambledPlayer(effect.dimension(), effect.casterId(), 0, effect.totalTicks()) : effect);
                for (var effect : CONFUSED_MOBS.values()) {
                    if (effect.casterId.equals(player.getUUID())) effect.untilTick = 0;
                }
            }
            JeanGreyTelekinesis.onAttackModeSwitched(player, next);
        }
    }

    public static final int SLOT_MIND_SCRAMBLE = 1;
    public static final int SLOT_GRAVITY_WELL = 2;

    /** 心灵错乱冷却（11 秒）；被防心灵头盔免疫时进入短冷却（4 秒）。 */
    public static final int MIND_SCRAMBLE_COOLDOWN_TICKS = 220;
    public static final int MIND_SCRAMBLE_BLOCKED_COOLDOWN_TICKS = 80;
    /** 心灵错乱对玩家持续时间（3.8 秒）与对生物持续时间（12 秒）。 */
    public static final int MIND_SCRAMBLE_PLAYER_TICKS = 76;
    public static final int MIND_SCRAMBLE_MOB_TICKS = 240;

    /** 念力重压场冷却（14 秒）、持续时间（4.8 秒）与垂直圆柱覆盖区间。 */
    public static final int GRAVITY_WELL_COOLDOWN_TICKS = 280;
    public static final int GRAVITY_WELL_DURATION_TICKS = 96;
    public static final double GRAVITY_WELL_MIN_Y_OFFSET = -1.5;
    public static final double GRAVITY_WELL_MAX_Y_OFFSET = 10.5;
    /** 念力重压场地面移速压制系数（-45%，仍可正常格挡、攻击与释放技能）。 */
    public static final double GRAVITY_WELL_SLOW_AMOUNT = -0.45;

    private static final UUID GRAVITY_WELL_SLOW_ID = UUID.fromString("7d31c8b2-4e92-4a51-9f30-6b81d4a90c12");
    private static final IntegerProperty SLOT =
            (IntegerProperty) new IntegerProperty("slot").configurable("Jean Grey psychic skill slot");
    private static final DeferredRegister<Ability> ABILITIES =
            DeferredRegister.create(Ability.REGISTRY.getRegistryKey(), XGeneration.ID);

    private static final Map<UUID, CasterCooldowns> CASTERS = new HashMap<>();
    private static final Map<UUID, ScrambledPlayer> SCRAMBLED_PLAYERS = new HashMap<>();
    private static final Map<UUID, ConfusedMob> CONFUSED_MOBS = new HashMap<>();
    private static final Map<Integer, GravityWell> ACTIVE_WELLS = new HashMap<>();
    private static final Map<UUID, Long> GRAVITY_SUPPRESSED = new HashMap<>();
    private static final Map<LivingEntity, Long> GRAVITY_SLOWED = new WeakHashMap<>();
    private static final AtomicInteger NEXT_WELL_ID = new AtomicInteger(1);

    private static boolean initialized;

    private static final class CasterCooldowns {
        long mindReadyTick;
        int mindMaxCd = MIND_SCRAMBLE_COOLDOWN_TICKS;
        long mindLastPressTick = Long.MIN_VALUE;
        long gravityReadyTick;
        int gravityMaxCd = GRAVITY_WELL_COOLDOWN_TICKS;
        long gravityLastPressTick = Long.MIN_VALUE;
    }

    private record ScrambledPlayer(ResourceKey<Level> dimension, UUID casterId, long untilTick, int totalTicks) {}

    private static final class ConfusedMob {
        final ResourceKey<Level> dimension;
        final UUID casterId;
        long untilTick;
        final int totalTicks;
        long lastRetargetTick;

        ConfusedMob(ResourceKey<Level> dimension, UUID casterId, long untilTick, int totalTicks, long now) {
            this.dimension = dimension;
            this.casterId = casterId;
            this.untilTick = untilTick;
            this.totalTicks = totalTicks;
            this.lastRetargetTick = now;
        }
    }

    private static final class GravityWell {
        final int id;
        final ResourceKey<Level> dimension;
        final UUID ownerId;
        final int ownerEntityId;
        final Vec3 center;
        final double radius;
        final long startTick;
        final long untilTick;
        final int totalTicks;
        long lastSyncTick;

        GravityWell(
                int id,
                ResourceKey<Level> dimension,
                UUID ownerId,
                int ownerEntityId,
                Vec3 center,
                double radius,
                long startTick,
                int totalTicks) {
            this.id = id;
            this.dimension = dimension;
            this.ownerId = ownerId;
            this.ownerEntityId = ownerEntityId;
            this.center = center;
            this.radius = radius;
            this.startTick = startTick;
            this.untilTick = startTick + totalTicks;
            this.totalTicks = totalTicks;
            this.lastSyncTick = startTick;
        }
    }

    public JeanGreyPsychicSkills() {
        withProperty(SLOT, SLOT_MIND_SCRAMBLE);
    }

    /**
     * 在模组构造阶段注册 Palladium 主动能力类型并挂接 Forge 事件。
     */
    public static synchronized void init(IEventBus modBus) {
        if (initialized) {
            return;
        }
        initialized = true;
        ABILITIES.register("jean_grey_mode", ModeSwitch::new);
        ABILITIES.register("jean_grey_psychic", JeanGreyPsychicSkills::new);
        ABILITIES.register(modBus);

        var forge = MinecraftForge.EVENT_BUS;
        forge.addListener(JeanGreyPsychicSkills::onServerTick);
        forge.addListener(JeanGreyPsychicSkills::onLivingTick);
        forge.addListener(JeanGreyPsychicSkills::onChangeTarget);
        forge.addListener(JeanGreyPsychicSkills::onStartTracking);
        forge.addListener(JeanGreyPsychicSkills::onChangeDimension);
        forge.addListener(JeanGreyPsychicSkills::onDeath);
        forge.addListener(JeanGreyPsychicSkills::onLogout);
        forge.addListener(JeanGreyPsychicSkills::onServerStopping);
    }

    /**
     * 跨角色权威查询：判断该实体当前是否处于敌方「念力重压场」的压飞范围内。
     * 供本模组各飞行控制器（琴·葛蕾、万磁王、暴风女、太阳黑子等）统一复用，避免硬编码重复判定。
     */
    public static boolean isGravitySuppressed(Entity entity) {
        if (entity == null || entity.level() == null) {
            return false;
        }
        if (entity.level().isClientSide) {
            return false;
        }
        if (!(entity.level() instanceof ServerLevel level)) {
            return false;
        }
        Long until = GRAVITY_SUPPRESSED.get(entity.getUUID());
        if (until == null) {
            return false;
        }
        long now = level.getServer().overworld().getGameTime();
        if (now > until) {
            GRAVITY_SUPPRESSED.remove(entity.getUUID());
            return false;
        }
        return true;
    }

    @Override
    public void firstTick(LivingEntity entity, AbilityInstance entry, IPowerHolder holder, boolean enabled) {
        if (!enabled || !(entity instanceof ServerPlayer player)) {
            return;
        }
        int slot = entry.getProperty(SLOT);
        if (slot == SLOT_MIND_SCRAMBLE) {
            castMindScramble(player);
        } else if (slot == SLOT_GRAVITY_WELL) {
            castGravityWell(player);
        }
    }

    @Override
    public void tick(LivingEntity entity, AbilityInstance entry, IPowerHolder holder, boolean enabled) {
        if (!(entity instanceof ServerPlayer player) || player.connection == null) {
            return;
        }
        int slot = entry.getProperty(SLOT);
        CasterCooldowns cd = CASTERS.get(player.getUUID());
        long now = now(player);
        int remaining = 0;
        int maxCd = 0;
        if (cd != null) {
            if (slot == SLOT_MIND_SCRAMBLE) {
                remaining = (int) Math.max(0L, cd.mindReadyTick - now);
                maxCd = remaining == 0 ? 0 : cd.mindMaxCd;
            } else if (slot == SLOT_GRAVITY_WELL) {
                remaining = (int) Math.max(0L, cd.gravityReadyTick - now);
                maxCd = remaining == 0 ? 0 : cd.gravityMaxCd;
            }
        }
        if (entry.cooldown != remaining || entry.maxCooldown != maxCd) {
            entry.cooldown = remaining;
            entry.maxCooldown = maxCd;
            entry.syncState(player);
        }
    }

    private static long now(ServerPlayer player) {
        return player.server.overworld().getGameTime();
    }

    private static boolean canCastBase(ServerPlayer player) {
        return player != null
                && JeanGrey.active(player)
                && player.isAlive()
                && !player.isRemoved()
                && !player.isSpectator()
                && !player.isSleeping();
    }

    /**
     * 二技能「心灵错乱」：锁定准星内敌方玩家或生物；佩戴万磁王/红坦克防心灵头盔者免疫。
     */
    private static void castMindScramble(ServerPlayer caster) {
        if (!canCastBase(caster)) {
            return;
        }
        long now = now(caster);
        CasterCooldowns cd = CASTERS.computeIfAbsent(caster.getUUID(), ignored -> new CasterCooldowns());
        if (cd.mindLastPressTick == now || cd.mindReadyTick > now) {
            return;
        }
        cd.mindLastPressTick = now;

        LivingEntity target = findMindScrambleTarget(caster, JeanGrey.MIND_SCRAMBLE_REACH);
        if (target == null) {
            caster.displayClientMessage(Component.translatable("message.xgeneration.jean_grey.mind_no_target"), true);
            return;
        }

        ServerLevel level = caster.serverLevel();
        JeanGreyNet.broadcastCastAction(caster, JeanGreyNet.CAST_SINGLE);

        // 跨角色反制：防心灵头盔完全免疫心灵错乱
        if (PsychicShield.isMindShielded(target)) {
            cd.mindMaxCd = MIND_SCRAMBLE_BLOCKED_COOLDOWN_TICKS;
            cd.mindReadyTick = now + MIND_SCRAMBLE_BLOCKED_COOLDOWN_TICKS;
            caster.displayClientMessage(Component.translatable("message.xgeneration.jean_grey.mind_blocked"), true);
            if (target instanceof ServerPlayer targetPlayer) {
                targetPlayer.displayClientMessage(
                        Component.translatable("message.xgeneration.jean_grey.mind_resisted"), true);
            }
            JeanGreyNet.broadcastMindScramble(level, target, 14, 14, true);
            level.playSound(null, target.getX(), target.getEyeY(), target.getZ(),
                    SoundEvents.AMETHYST_CLUSTER_BREAK, SoundSource.PLAYERS, 0.75F, 1.45F);
            return;
        }

        cd.mindMaxCd = MIND_SCRAMBLE_COOLDOWN_TICKS;
        cd.mindReadyTick = now + MIND_SCRAMBLE_COOLDOWN_TICKS;

        if (target instanceof ServerPlayer victim) {
            int currentSlot = victim.getInventory().selected;
            int seed = (int) (now ^ victim.getId() * 31L ^ caster.getId() * 17L);
            int slippedSlot = JeanGreyTelekinesisMath.pickSlippedHotbarSlot(currentSlot, seed);
            victim.getInventory().selected = slippedSlot;
            if (victim.connection != null) {
                victim.connection.send(new ClientboundSetCarriedItemPacket(slippedSlot));
            }
            SCRAMBLED_PLAYERS.put(
                    victim.getUUID(),
                    new ScrambledPlayer(level.dimension(), caster.getUUID(), now + MIND_SCRAMBLE_PLAYER_TICKS, MIND_SCRAMBLE_PLAYER_TICKS));
            JeanGreyNet.broadcastMindScramble(
                    level, victim, MIND_SCRAMBLE_PLAYER_TICKS, MIND_SCRAMBLE_PLAYER_TICKS, false);
            level.playSound(null, victim.getX(), victim.getEyeY(), victim.getZ(),
                    SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.85F, 0.62F);
            caster.displayClientMessage(
                    Component.translatable("message.xgeneration.jean_grey.mind_hit", victim.getDisplayName()), true);
            return;
        }

        if (target instanceof Mob mob) {
            CONFUSED_MOBS.put(
                    mob.getUUID(),
                    new ConfusedMob(
                            level.dimension(),
                            caster.getUUID(),
                            now + MIND_SCRAMBLE_MOB_TICKS,
                            MIND_SCRAMBLE_MOB_TICKS,
                            now));
            retargetConfusedMob(level, mob, caster.getUUID());
            JeanGreyNet.broadcastMindScramble(level, mob, MIND_SCRAMBLE_MOB_TICKS, MIND_SCRAMBLE_MOB_TICKS, false);
            level.playSound(null, mob.getX(), mob.getEyeY(), mob.getZ(),
                    SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.75F, 0.72F);
            caster.displayClientMessage(
                    Component.translatable("message.xgeneration.jean_grey.mind_hit", mob.getDisplayName()), true);
        }
    }

    /**
     * 三技能「念力重压场」：在准星指向处展开 4.8 秒、半径 5.5 格的重力压制区，强制击落飞行目标并压制地面机动。
     */
    private static void castGravityWell(ServerPlayer caster) {
        if (!canCastBase(caster)) {
            return;
        }
        long now = now(caster);
        CasterCooldowns cd = CASTERS.computeIfAbsent(caster.getUUID(), ignored -> new CasterCooldowns());
        if (cd.gravityLastPressTick == now || cd.gravityReadyTick > now) {
            return;
        }
        cd.gravityLastPressTick = now;

        ServerLevel level = caster.serverLevel();
        Vec3 center = resolveGravityWellCenter(caster, JeanGrey.GRAVITY_WELL_REACH);
        if (center == null || !level.hasChunkAt(BlockPos.containing(center))) {
            return;
        }

        // 每位琴·葛蕾同时仅保留一个活跃重压场
        removeWellsOwnedBy(level.getServer(), caster.getUUID());

        int wellId = NEXT_WELL_ID.getAndIncrement();
        GravityWell well = new GravityWell(
                wellId,
                level.dimension(),
                caster.getUUID(),
                caster.getId(),
                center,
                JeanGrey.GRAVITY_WELL_RADIUS,
                now,
                GRAVITY_WELL_DURATION_TICKS);
        ACTIVE_WELLS.put(wellId, well);

        cd.gravityMaxCd = GRAVITY_WELL_COOLDOWN_TICKS;
        cd.gravityReadyTick = now + GRAVITY_WELL_COOLDOWN_TICKS;

        JeanGreyNet.broadcastCastAction(caster, JeanGreyNet.CAST_ENTITY_THROW);
        JeanGreyNet.broadcastGravityWell(
                level,
                well.id,
                well.ownerEntityId,
                well.center,
                (float) well.radius,
                GRAVITY_WELL_DURATION_TICKS,
                GRAVITY_WELL_DURATION_TICKS,
                false);
        level.playSound(null, center.x, center.y, center.z,
                SoundEvents.BEACON_DEACTIVATE, SoundSource.PLAYERS, 0.80F, 0.58F);
        level.playSound(null, center.x, center.y, center.z,
                SoundEvents.WARDEN_SONIC_CHARGE, SoundSource.PLAYERS, 0.35F, 0.45F);
    }

    /**
     * 沿视线以轻度容错锥角搜索可施放心灵错乱的首个敌方生物/玩家（必须无实心方块遮挡）。
     */
    private static LivingEntity findMindScrambleTarget(ServerPlayer caster, double reach) {
        ServerLevel level = caster.serverLevel();
        Vec3 eye = caster.getEyePosition();
        Vec3 look = caster.getLookAngle();
        if (look.lengthSqr() < 1.0E-6) {
            return null;
        }
        Vec3 dir = look.normalize();
        Vec3 maxEnd = JeanGrey.loadedRayEnd(level, eye, dir, reach);
        BlockHitResult blocker = level.clip(
                new ClipContext(eye, maxEnd, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, caster));
        Vec3 clipEnd = blocker.getType() == HitResult.Type.BLOCK ? blocker.getLocation() : maxEnd;

        AABB box = new AABB(eye, clipEnd).inflate(1.25);
        LivingEntity best = null;
        double bestScore = Double.MAX_VALUE;
        for (LivingEntity candidate : level.getEntitiesOfClass(
                LivingEntity.class, box, e -> isValidMindTarget(caster, e))) {
            AABB inflated = candidate.getBoundingBox().inflate(0.55);
            var hit = inflated.clip(eye, clipEnd);
            if (hit.isEmpty()) {
                continue;
            }
            double distSqr = eye.distanceToSqr(hit.get());
            if (distSqr < bestScore) {
                Vec3 center = candidate.getBoundingBox().getCenter();
                BlockHitResult los = level.clip(
                        new ClipContext(eye, center, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, caster));
                if (los.getType() == HitResult.Type.MISS) {
                    bestScore = distSqr;
                    best = candidate;
                }
            }
        }
        return best;
    }

    private static boolean isValidMindTarget(ServerPlayer caster, LivingEntity candidate) {
        if (!JeanGrey.isTelekineticEntity(caster, candidate)) {
            return false;
        }
        if (candidate instanceof ServerPlayer sp) {
            return !sp.isCreative() && !sp.isSpectator() && caster.canHarmPlayer(sp);
        }
        return candidate instanceof Mob;
    }

    /**
     * 解析「念力重压场」的落点：优先贴合准星瞄准的飞行敌方下方或实心方块表面；若瞄准空域则落于 16 格处。
     */
    private static Vec3 resolveGravityWellCenter(ServerPlayer caster, double reach) {
        ServerLevel level = caster.serverLevel();
        Vec3 eye = caster.getEyePosition();
        Vec3 look = caster.getLookAngle();
        if (look.lengthSqr() < 1.0E-6) {
            return null;
        }
        Vec3 dir = look.normalize();
        Vec3 maxEnd = JeanGrey.loadedRayEnd(level, eye, dir, reach);
        BlockHitResult blockHit = level.clip(
                new ClipContext(eye, maxEnd, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, caster));
        Vec3 clipEnd = blockHit.getType() == HitResult.Type.BLOCK ? blockHit.getLocation() : maxEnd;

        // 若准星直接对准空中敌方目标，优先以该目标正下方地面（8 格内）或脚下位置为中心
        LivingEntity aimed = findMindScrambleTarget(caster, reach);
        if (aimed != null && eye.distanceToSqr(aimed.position()) <= eye.distanceToSqr(clipEnd) + 4.0) {
            Vec3 feet = aimed.position();
            BlockHitResult down = level.clip(new ClipContext(
                    feet.add(0.0, 0.2, 0.0),
                    feet.add(0.0, -9.0, 0.0),
                    ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE,
                    caster));
            if (down.getType() == HitResult.Type.BLOCK) {
                return down.getLocation();
            }
            return feet;
        }

        if (blockHit.getType() == HitResult.Type.BLOCK) {
            Vec3 loc = blockHit.getLocation();
            if (blockHit.getDirection() == Direction.UP) {
                return new Vec3(loc.x, blockHit.getBlockPos().getY() + 1.0, loc.z);
            }
            return loc;
        }

        Vec3 airPoint = JeanGrey.loadedRayEnd(level, eye, dir, Math.min(16.0, reach));
        BlockHitResult groundCheck = level.clip(new ClipContext(
                airPoint, airPoint.add(0.0, -8.0, 0.0), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, caster));
        return groundCheck.getType() == HitResult.Type.BLOCK ? groundCheck.getLocation() : airPoint;
    }

    private static void retargetConfusedMob(ServerLevel level, Mob mob, UUID casterId) {
        if (mob == null || !mob.isAlive() || mob.isRemoved()) {
            return;
        }
        Entity casterEntity = level.getEntity(casterId);
        mob.setTarget(null);
        mob.setLastHurtByMob(null);

        AABB search = mob.getBoundingBox().inflate(18.0);
        Mob nearest = null;
        double bestDistSqr = Double.MAX_VALUE;
        for (Mob other : level.getEntitiesOfClass(Mob.class, search, m -> isValidConfusionVictim(mob, m, casterEntity))) {
            double d = mob.distanceToSqr(other);
            if (d < bestDistSqr) {
                bestDistSqr = d;
                nearest = other;
            }
        }
        if (nearest != null) {
            mob.setTarget(nearest);
        }
    }

    private static boolean isValidConfusionVictim(Mob self, Mob other, Entity caster) {
        if (other == null || other == self || !other.isAlive() || other.isRemoved()) {
            return false;
        }
        if (other instanceof EnderDragon || other instanceof WitherBoss) {
            return false;
        }
        if (caster != null && (other.isAlliedTo(caster) || caster.isAlliedTo(other))) {
            return false;
        }
        return true;
    }

    private static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        var server = event.getServer();
        long now = server.overworld().getGameTime();

        // 1. 维护玩家「心灵错乱」计时与清理
        if (!SCRAMBLED_PLAYERS.isEmpty()) {
            Iterator<Map.Entry<UUID, ScrambledPlayer>> it = SCRAMBLED_PLAYERS.entrySet().iterator();
            while (it.hasNext()) {
                var entry = it.next();
                UUID playerId = entry.getKey();
                ScrambledPlayer state = entry.getValue();
                ServerPlayer victim = server.getPlayerList().getPlayer(playerId);
                if (victim == null || !victim.isAlive() || !victim.level().dimension().equals(state.dimension())
                        || now >= state.untilTick() || PsychicShield.isMindShielded(victim)) {
                    it.remove();
                    if (victim != null) {
                        JeanGreyNet.broadcastMindScramble(victim.serverLevel(), victim, 0, state.totalTicks(), false);
                    }
                } else if (now % 15 == 0) {
                    int rem = (int) Math.max(1L, state.untilTick() - now);
                    JeanGreyNet.broadcastMindScramble(victim.serverLevel(), victim, rem, state.totalTicks(), false);
                }
            }
        }

        // 2. 维护生物「心灵错乱」互殴改向
        if (!CONFUSED_MOBS.isEmpty()) {
            Iterator<Map.Entry<UUID, ConfusedMob>> it = CONFUSED_MOBS.entrySet().iterator();
            while (it.hasNext()) {
                var entry = it.next();
                ConfusedMob cm = entry.getValue();
                ServerLevel level = server.getLevel(cm.dimension);
                Entity raw = level == null ? null : level.getEntity(entry.getKey());
                if (!(raw instanceof Mob mob) || !mob.isAlive() || mob.isRemoved() || now >= cm.untilTick) {
                    it.remove();
                    if (raw instanceof Mob expiredMob && level != null) {
                        if (cm.untilTick == 0) expiredMob.setTarget(null);
                        JeanGreyNet.broadcastMindScramble(level, expiredMob, 0, cm.totalTicks, false);
                    }
                    continue;
                }
                LivingEntity curTarget = mob.getTarget();
                boolean targetInvalid = curTarget == null || !curTarget.isAlive() || curTarget.getUUID().equals(cm.casterId);
                if (targetInvalid || now - cm.lastRetargetTick >= 20) {
                    cm.lastRetargetTick = now;
                    retargetConfusedMob(level, mob, cm.casterId);
                }
                if (now % 20 == 0) {
                    int rem = (int) Math.max(1L, cm.untilTick - now);
                    JeanGreyNet.broadcastMindScramble(level, mob, rem, cm.totalTicks, false);
                }
            }
        }

        // 3. 维护「念力重压场」压飞与地面减速
        if (!ACTIVE_WELLS.isEmpty()) {
            Iterator<Map.Entry<Integer, GravityWell>> it = ACTIVE_WELLS.entrySet().iterator();
            while (it.hasNext()) {
                GravityWell well = it.next().getValue();
                ServerLevel level = server.getLevel(well.dimension);
                if (level == null || now >= well.untilTick) {
                    it.remove();
                    if (level != null) {
                        JeanGreyNet.broadcastGravityWell(
                                level, well.id, well.ownerEntityId, well.center, (float) well.radius,
                                0, well.totalTicks, true);
                    }
                    continue;
                }
                tickGravityWell(level, well, now);
                if (now - well.lastSyncTick >= 15) {
                    well.lastSyncTick = now;
                    int rem = (int) Math.max(1L, well.untilTick - now);
                    JeanGreyNet.broadcastGravityWell(
                            level, well.id, well.ownerEntityId, well.center, (float) well.radius,
                            rem, well.totalTicks, false);
                }
            }
        }

        // 4. 清理过期的压飞标记
        if (!GRAVITY_SUPPRESSED.isEmpty() && now % 10 == 0) {
            GRAVITY_SUPPRESSED.values().removeIf(until -> until < now);
        }
    }

    private static void tickGravityWell(ServerLevel level, GravityWell well, long now) {
        ServerPlayer owner = level.getServer().getPlayerList().getPlayer(well.ownerId);
        AABB bounds = new AABB(
                well.center.x - well.radius,
                well.center.y + GRAVITY_WELL_MIN_Y_OFFSET,
                well.center.z - well.radius,
                well.center.x + well.radius,
                well.center.y + GRAVITY_WELL_MAX_Y_OFFSET,
                well.center.z + well.radius);

        List<LivingEntity> entities = level.getEntitiesOfClass(LivingEntity.class, bounds);
        for (LivingEntity target : entities) {
            if (!isAffectedByGravityWell(owner, well.ownerId, target)) {
                continue;
            }
            if (!JeanGreyTelekinesisMath.isInsideGravityWell(
                    well.center, target.position(), well.radius,
                    GRAVITY_WELL_MIN_Y_OFFSET, GRAVITY_WELL_MAX_Y_OFFSET)) {
                continue;
            }
            GRAVITY_SUPPRESSED.put(target.getUUID(), now + 2);
            applyGravityWellSlow(target, now);

            if (target instanceof ServerPlayer sp) {
                boolean abilitiesChanged = false;
                if (sp.getAbilities().flying) {
                    sp.getAbilities().flying = false;
                    abilitiesChanged = true;
                }
                if (abilitiesChanged) {
                    sp.onUpdateAbilities();
                }
                if (sp.isFallFlying()) {
                    sp.stopFallFlying();
                }
            }

            Vec3 vel = target.getDeltaMovement();
            if (!target.onGround() && !target.isInWaterOrBubble() && !target.isInLava()) {
                Vec3 next = JeanGreyTelekinesisMath.gravityWellAirVelocity(vel);
                target.setDeltaMovement(next);
                target.hurtMarked = true;
                if (target instanceof ServerPlayer sp && sp.connection != null) {
                    sp.connection.send(new ClientboundSetEntityMotionPacket(sp.getId(), next));
                }
            } else if (target.onGround() && vel.y > 0.02) {
                Vec3 next = JeanGreyTelekinesisMath.gravityWellGroundVelocity(vel);
                target.setDeltaMovement(next);
                target.hurtMarked = true;
                if (target instanceof ServerPlayer sp && sp.connection != null) {
                    sp.connection.send(new ClientboundSetEntityMotionPacket(sp.getId(), next));
                }
            }
        }
    }

    private static boolean isAffectedByGravityWell(ServerPlayer owner, UUID ownerId, LivingEntity target) {
        if (target == null || !target.isAlive() || target.isRemoved() || target.isSpectator() || target.isInvulnerable()) {
            return false;
        }
        if (target.getUUID().equals(ownerId)) {
            return false;
        }
        if (target instanceof EnderDragon || target instanceof WitherBoss) {
            return false;
        }
        if (owner != null) {
            if (owner.isAlliedTo(target) || target.isAlliedTo(owner)) {
                return false;
            }
            if (target instanceof ServerPlayer sp && !owner.canHarmPlayer(sp)) {
                return false;
            }
        }
        if (target instanceof Player p && (p.isCreative() || p.isSpectator() || p.getAbilities().invulnerable)) {
            return false;
        }
        return true;
    }

    private static void applyGravityWellSlow(LivingEntity target, long now) {
        AttributeInstance attr = target.getAttribute(Attributes.MOVEMENT_SPEED);
        if (attr != null) {
            if (attr.getModifier(GRAVITY_WELL_SLOW_ID) == null) {
                attr.addTransientModifier(new AttributeModifier(
                        GRAVITY_WELL_SLOW_ID,
                        "Jean Grey gravity well suppression",
                        GRAVITY_WELL_SLOW_AMOUNT,
                        AttributeModifier.Operation.MULTIPLY_TOTAL));
            }
            GRAVITY_SLOWED.put(target, now + 2);
        }
    }

    private static void onLivingTick(LivingEvent.LivingTickEvent event) {
        LivingEntity entity = event.getEntity();
        if (!(entity.level() instanceof ServerLevel level)) {
            return;
        }
        Long until = GRAVITY_SLOWED.get(entity);
        if (until != null) {
            long now = level.getServer().overworld().getGameTime();
            if (now >= until) {
                AttributeInstance attr = entity.getAttribute(Attributes.MOVEMENT_SPEED);
                if (attr != null) {
                    attr.removeModifier(GRAVITY_WELL_SLOW_ID);
                }
                GRAVITY_SLOWED.remove(entity);
            }
        }
    }

    /**
     * 防止处于「心灵错乱」中的生物在持续期内重新把仇恨锁回琴·葛蕾身上。
     */
    private static void onChangeTarget(LivingChangeTargetEvent event) {
        if (event.getEntity().level().isClientSide) {
            return;
        }
        ConfusedMob cm = CONFUSED_MOBS.get(event.getEntity().getUUID());
        if (cm == null) {
            return;
        }
        LivingEntity newTarget = event.getNewTarget();
        if (newTarget != null && newTarget.getUUID().equals(cm.casterId)) {
            event.setCanceled(true);
        }
    }

    private static void onStartTracking(PlayerEvent.StartTracking event) {
        if (!(event.getEntity() instanceof ServerPlayer viewer)) {
            return;
        }
        long now = viewer.server.overworld().getGameTime();
        if (event.getTarget() instanceof ServerPlayer targetPlayer) {
            ScrambledPlayer sp = SCRAMBLED_PLAYERS.get(targetPlayer.getUUID());
            if (sp != null && now < sp.untilTick()) {
                JeanGreyNet.sendMindScrambleTo(
                        viewer, sp.dimension().location(), targetPlayer.getId(),
                        (int) Math.max(1L, sp.untilTick() - now), sp.totalTicks());
            }
        } else if (event.getTarget() instanceof Mob mob) {
            ConfusedMob cm = CONFUSED_MOBS.get(mob.getUUID());
            if (cm != null && now < cm.untilTick) {
                JeanGreyNet.sendMindScrambleTo(
                        viewer, cm.dimension.location(), mob.getId(),
                        (int) Math.max(1L, cm.untilTick - now), cm.totalTicks);
            }
        }
    }

    private static void onChangeDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            clearPlayerState(player);
        }
    }

    private static void onDeath(LivingDeathEvent event) {
        LivingEntity entity = event.getEntity();
        if (entity instanceof ServerPlayer player) {
            clearPlayerState(player);
        } else if (!entity.level().isClientSide) {
            CONFUSED_MOBS.remove(entity.getUUID());
            GRAVITY_SUPPRESSED.remove(entity.getUUID());
            AttributeInstance attr = entity.getAttribute(Attributes.MOVEMENT_SPEED);
            if (attr != null) {
                attr.removeModifier(GRAVITY_WELL_SLOW_ID);
            }
            GRAVITY_SLOWED.remove(entity);
        }
    }

    private static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            clearPlayerState(player);
            CASTERS.remove(player.getUUID());
        }
    }

    private static void clearPlayerState(ServerPlayer player) {
        UUID id = player.getUUID();
        ScrambledPlayer prev = SCRAMBLED_PLAYERS.remove(id);
        if (prev != null && player.connection != null) {
            JeanGreyNet.broadcastMindScramble(player.serverLevel(), player, 0, prev.totalTicks(), false);
        }
        GRAVITY_SUPPRESSED.remove(id);
        AttributeInstance attr = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (attr != null) {
            attr.removeModifier(GRAVITY_WELL_SLOW_ID);
        }
        GRAVITY_SLOWED.remove(player);
        removeWellsOwnedBy(player.server, id);
    }

    private static void removeWellsOwnedBy(net.minecraft.server.MinecraftServer server, UUID ownerId) {
        if (server == null || ACTIVE_WELLS.isEmpty()) {
            return;
        }
        List<GravityWell> toRemove = new ArrayList<>();
        for (GravityWell well : ACTIVE_WELLS.values()) {
            if (well.ownerId.equals(ownerId)) {
                toRemove.add(well);
            }
        }
        for (GravityWell well : toRemove) {
            ACTIVE_WELLS.remove(well.id);
            ServerLevel level = server.getLevel(well.dimension);
            if (level != null) {
                JeanGreyNet.broadcastGravityWell(
                        level, well.id, well.ownerEntityId, well.center, (float) well.radius,
                        0, well.totalTicks, true);
            }
        }
    }

    private static void onServerStopping(ServerStoppingEvent event) {
        for (LivingEntity slowed : List.copyOf(GRAVITY_SLOWED.keySet())) {
            AttributeInstance attr = slowed.getAttribute(Attributes.MOVEMENT_SPEED);
            if (attr != null) {
                attr.removeModifier(GRAVITY_WELL_SLOW_ID);
            }
        }
        CASTERS.clear();
        SCRAMBLED_PLAYERS.clear();
        CONFUSED_MOBS.clear();
        ACTIVE_WELLS.clear();
        GRAVITY_SUPPRESSED.clear();
        GRAVITY_SLOWED.clear();
    }
}
