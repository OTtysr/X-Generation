package dev.xgeneration.sentinel;

import com.mojang.brigadier.arguments.FloatArgumentType;
import dev.xgeneration.XGeneration;
import dev.xgeneration.genetics.Genetics;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerWakeUpEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import net.threetag.palladium.power.ability.AbilityUtil;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * Mutant Exposure Alert (变种人暴露警报) & Orbital Heavy Sentinel Hunter System:
 *  - Tracks 0..100 X-Gene exposure for Survival/Adventure mutants in the Overworld
 *  - Active X-Gene power use, Sentinel Factory alarms (+40), and killing Sentinels (+25) raise exposure
 *  - Sheltering underground decays exposure 3.3x faster; sleeping cuts -40; Signal Jammer cuts -60 & masks for 5 min
 *  - Reaching 100 triggers a 3-second orbital targeting laser telegraph followed by a non-destructive Heavy Sentinel sky-drop
 */
public final class MutantAlert {
    private static final String KEY_EXPOSURE = "XGenExposure";
    private static final String KEY_JAM_UNTIL = "XGenJamUntil";
    private static final String KEY_NEXT_DROP = "XGenNextDrop";

    public static final float MAX_EXPOSURE = 100.0f;
    private static final long DROP_COOLDOWN_TICKS = 6000L; // 5 minutes minimum between orbital drops
    private static final long JAM_DURATION_TICKS = 6000L;  // 5 minutes satellite masking per pulse

    private static final DeferredRegister<Item> ITEMS =
        DeferredRegister.create(ForgeRegistries.ITEMS, XGeneration.ID);

    public static final RegistryObject<Item> SENTINEL_CORE = ITEMS.register("sentinel_core",
        () -> new TooltipItem(new Item.Properties().stacksTo(16), "tooltip.xgeneration.sentinel_core"));
    public static final RegistryObject<Item> SIGNAL_JAMMER = ITEMS.register("signal_jammer",
        () -> new SignalJammerItem(new Item.Properties().stacksTo(1)));

    private static final DustParticleOptions CYAN_DUST = new DustParticleOptions(new Vector3f(0.18f, 0.88f, 0.96f), 1.3f);
    private static final DustParticleOptions RED_DUST = new DustParticleOptions(new Vector3f(1.0f, 0.14f, 0.24f), 1.5f);

    private static final Map<ServerPlayer, Integer> LAST_STAGE = new WeakHashMap<>();
    private static final List<PendingDrop> PENDING_DROPS = new ArrayList<>();

    private static final class PendingDrop {
        final ServerLevel level;
        final UUID targetUuid;
        final BlockPos landing;
        int ticksRemaining;
        boolean launchedEntity;

        PendingDrop(ServerLevel level, UUID targetUuid, BlockPos landing, int ticksRemaining) {
            this.level = level;
            this.targetUuid = targetUuid;
            this.landing = landing;
            this.ticksRemaining = ticksRemaining;
        }
    }

    private MutantAlert() {}

    public static void register(IEventBus modBus) {
        ITEMS.register(modBus);
        var forge = MinecraftForge.EVENT_BUS;
        forge.addListener(MutantAlert::onPlayerTick);
        forge.addListener(MutantAlert::onServerTick);
        forge.addListener(MutantAlert::onPlayerClone);
        forge.addListener(MutantAlert::onPlayerWake);
        forge.addListener(MutantAlert::onRegisterCommands);
        forge.addListener(MutantAlert::onServerStopping);
    }

    public static void fillTab(CreativeModeTab.Output out) {
        out.accept(SENTINEL_CORE.get());
        out.accept(SIGNAL_JAMMER.get());
    }

    public static float getExposure(ServerPlayer p) {
        return Mth.clamp(p.getPersistentData().getFloat(KEY_EXPOSURE), 0.0f, MAX_EXPOSURE);
    }

    public static long getJamRemaining(ServerPlayer p) {
        long until = p.getPersistentData().getLong(KEY_JAM_UNTIL);
        return Math.max(0L, until - p.serverLevel().getGameTime());
    }

    public static boolean isJammed(ServerPlayer p) {
        return getJamRemaining(p) > 0L;
    }

    public static void setExposure(ServerPlayer p, float value) {
        float clamped = Mth.clamp(value, 0.0f, MAX_EXPOSURE);
        p.getPersistentData().putFloat(KEY_EXPOSURE, clamped);
        LAST_STAGE.put(p, stageOf(clamped));
        syncToClient(p);
    }

    /** Adds exposure if the player is a Survival/Adventure mutant in the Overworld (respecting Signal Jammer). */
    public static void addExposure(ServerPlayer p, float delta, boolean bypassJamCheck) {
        if (p == null || !p.isAlive() || p.isCreative() || p.isSpectator()) return;
        if (!p.level().dimension().equals(Level.OVERWORLD)) return;
        if (Genetics.active(p) == null) return;
        if (!bypassJamCheck && isJammed(p)) return;

        float prev = getExposure(p);
        float next = Mth.clamp(prev + delta, 0.0f, MAX_EXPOSURE);
        p.getPersistentData().putFloat(KEY_EXPOSURE, next);

        int prevStage = LAST_STAGE.getOrDefault(p, stageOf(prev));
        int nextStage = stageOf(next);
        if (nextStage > prevStage) {
            if (nextStage == 1) {
                p.displayClientMessage(Component.translatable("message.xgeneration.alert.stage1"), true);
                p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.65f, 0.55f);
            } else if (nextStage == 2) {
                p.displayClientMessage(Component.translatable("message.xgeneration.alert.stage2"), true);
                p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.BEACON_ACTIVATE, SoundSource.PLAYERS, 0.9f, 1.45f);
            }
        }
        LAST_STAGE.put(p, nextStage);

        if (next >= MAX_EXPOSURE - 0.001f) {
            tryScheduleDrop(p, false);
        }
        syncToClient(p);
    }

    /** Activates Signal Jammer: slashes 60 exposure and masks satellite tracking for 5 minutes. */
    public static void activateJammer(ServerPlayer p) {
        long now = p.serverLevel().getGameTime();
        p.getPersistentData().putLong(KEY_JAM_UNTIL, now + JAM_DURATION_TICKS);
        float next = Math.max(0.0f, getExposure(p) - 60.0f);
        p.getPersistentData().putFloat(KEY_EXPOSURE, next);
        LAST_STAGE.put(p, stageOf(next));

        p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.BEACON_DEACTIVATE, SoundSource.PLAYERS, 1.15f, 1.25f);
        p.serverLevel().sendParticles(CYAN_DUST, p.getX(), p.getY() + 1.1, p.getZ(), 28, 1.2, 0.8, 1.2, 0.08);
        p.displayClientMessage(Component.translatable("message.xgeneration.alert.jammed"), true);
        syncToClient(p);
    }

    /** Schedules an orbital Heavy Sentinel drop near the player (returns true if launched). */
    public static boolean tryScheduleDrop(ServerPlayer p, boolean force) {
        if (!p.level().dimension().equals(Level.OVERWORLD)) return false;
        ServerLevel level = p.serverLevel();
        long now = level.getGameTime();
        if (!force) {
            long nextAllowed = p.getPersistentData().getLong(KEY_NEXT_DROP);
            if (now < nextAllowed) return false;
            if (hasPendingDrop(p.getUUID())) return false;
        }
        BlockPos landing = findLandingSite(level, p.blockPosition());
        if (landing == null) return false;

        p.getPersistentData().putFloat(KEY_EXPOSURE, 0.0f);
        p.getPersistentData().putLong(KEY_NEXT_DROP, now + DROP_COOLDOWN_TICKS);
        LAST_STAGE.put(p, 0);

        PENDING_DROPS.add(new PendingDrop(level, p.getUUID(), landing, 60));
        SentinelFx.broadcastDropBeacon(level, Vec3.atBottomCenterOf(landing), 60);
        level.playSound(null, p.blockPosition(), SoundEvents.BEACON_ACTIVATE, SoundSource.HOSTILE, 1.4f, 0.58f);
        level.playSound(null, landing, SoundEvents.WARDEN_SONIC_CHARGE, SoundSource.HOSTILE, 1.3f, 0.85f);
        p.displayClientMessage(Component.translatable("message.xgeneration.alert.drop_incoming"), true);
        syncToClient(p);
        return true;
    }

    private static boolean hasPendingDrop(UUID uuid) {
        return pendingLandingFor(uuid) != null;
    }

    public static BlockPos pendingLandingFor(UUID uuid) {
        for (PendingDrop d : PENDING_DROPS) {
            if (d.targetUuid.equals(uuid)) return d.landing;
        }
        return null;
    }

    private static BlockPos findLandingSite(ServerLevel level, BlockPos center) {
        for (int attempt = 0; attempt < 18; attempt++) {
            double angle = (Math.PI * 2.0 * attempt) / 12.0 + level.random.nextDouble() * 0.4;
            int dist = 14 + level.random.nextInt(9);
            int x = center.getX() + Mth.floor(Math.cos(angle) * dist);
            int z = center.getZ() + Mth.floor(Math.sin(angle) * dist);
            BlockPos probe = new BlockPos(x, center.getY(), z);
            if (!level.hasChunkAt(probe)) continue;
            int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            if (y <= level.getMinBuildHeight() + 2 || Math.abs(y - center.getY()) > 20) continue;
            BlockPos ground = new BlockPos(x, y - 1, z);
            BlockPos stand = new BlockPos(x, y, z);
            if (!level.getBlockState(ground).isSolidRender(level, ground)) continue;
            if (!level.getFluidState(stand).isEmpty() || !level.getFluidState(ground).isEmpty()) continue;
            if (level.canSeeSky(stand) && level.isEmptyBlock(stand) && level.isEmptyBlock(stand.above(2))) {
                return stand;
            }
        }
        // Safe fallback: open sky 14 blocks north if available
        int fx = center.getX(), fz = center.getZ() - 14;
        int fy = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, fx, fz);
        return new BlockPos(fx, Math.max(fy, center.getY()), fz);
    }

    private static void onPlayerTick(TickEvent.PlayerTickEvent e) {
        if (e.phase != TickEvent.Phase.END || !(e.player instanceof ServerPlayer p)) return;
        if ((p.tickCount % 10) != 0) return;

        ResourceLocation activeGene = Genetics.active(p);
        boolean eligible = p.isAlive() && !p.isCreative() && !p.isSpectator()
            && p.level().dimension().equals(Level.OVERWORLD) && activeGene != null;

        if (!eligible) {
            if (getExposure(p) > 0.0f && activeGene == null) {
                setExposure(p, 0.0f);
            } else if ((p.tickCount % 20) == 0) {
                syncToClient(p);
            }
            return;
        }

        float cur = getExposure(p);
        boolean jammed = isJammed(p);
        boolean openSky = p.serverLevel().canSeeSky(p.blockPosition());

        if (jammed) {
            if (cur > 0.0f) {
                p.getPersistentData().putFloat(KEY_EXPOSURE, Math.max(0.0f, cur - 1.5f));
                LAST_STAGE.put(p, stageOf(getExposure(p)));
            }
            syncToClient(p);
            return;
        }

        // Detect active Palladium abilities for the player's current X-Gene
        int enabledCount = AbilityUtil.getEnabledInstances(p, activeGene).size();
        if (enabledCount > 0) {
            float gain = openSky ? 2.6f : 1.1f;
            addExposure(p, gain, false);
        } else if (cur > 0.0f) {
            // Underground / indoor shelter clears exposure 3.3x faster!
            float decay = openSky ? 0.35f : 1.15f;
            float next = Math.max(0.0f, cur - decay);
            p.getPersistentData().putFloat(KEY_EXPOSURE, next);
            LAST_STAGE.put(p, stageOf(next));
            syncToClient(p);
        } else if ((p.tickCount % 20) == 0) {
            syncToClient(p);
        }
    }

    private static void onServerTick(TickEvent.ServerTickEvent e) {
        if (e.phase != TickEvent.Phase.END || PENDING_DROPS.isEmpty()) return;
        Iterator<PendingDrop> it = PENDING_DROPS.iterator();
        while (it.hasNext()) {
            PendingDrop d = it.next();
            d.ticksRemaining--;
            ServerLevel lvl = d.level;
            BlockPos lp = d.landing;

            if (d.ticksRemaining % 8 == 0 && d.ticksRemaining > 0) {
                lvl.sendParticles(RED_DUST, lp.getX() + 0.5, lp.getY() + 0.4, lp.getZ() + 0.5, 10, 1.4, 0.3, 1.4, 0.04);
            }
            if (d.ticksRemaining == 40 || d.ticksRemaining == 20) {
                lvl.playSound(null, lp, SoundEvents.BEACON_ACTIVATE, SoundSource.HOSTILE, 1.1f, d.ticksRemaining == 20 ? 1.45f : 1.1f);
            }
            // Launch sky-dropping Heavy Sentinel 14 ticks before impact
            if (!d.launchedEntity && d.ticksRemaining <= 14) {
                d.launchedEntity = true;
                spawnOrbitalSentinel(d);
            }
            if (d.ticksRemaining <= 0) {
                it.remove();
            }
        }
    }

    private static void spawnOrbitalSentinel(PendingDrop d) {
        ServerLevel lvl = d.level;
        HeavySentinel hunter = HeavySentinel.TYPE.get().create(lvl);
        if (hunter == null) return;

        double dropY = d.landing.getY() + 24.0;
        hunter.moveTo(d.landing.getX() + 0.5, dropY, d.landing.getZ() + 0.5, lvl.random.nextFloat() * 360.0f, 0.0f);
        hunter.guard(d.landing, 30, false);
        hunter.markOrbitalHunter(d.targetUuid, 3600);
        hunter.setDeltaMovement(0.0, -1.65, 0.0);

        ServerPlayer target = lvl.getServer().getPlayerList().getPlayer(d.targetUuid);
        if (target != null && target.isAlive() && !target.isCreative() && !target.isSpectator()) {
            hunter.setTarget(target);
        }
        if (lvl.addFreshEntity(hunter)) {
            lvl.playSound(null, d.landing, SoundEvents.FIREWORK_ROCKET_LAUNCH, SoundSource.HOSTILE, 1.4f, 0.55f);
            lvl.sendParticles(ParticleTypes.FLAME, hunter.getX(), hunter.getY() + 2.0, hunter.getZ(), 24, 1.2, 1.5, 1.2, 0.12);
        }
    }

    private static void onPlayerClone(PlayerEvent.Clone e) {
        if (!(e.getOriginal() instanceof ServerPlayer oldP) || !(e.getEntity() instanceof ServerPlayer newP)) return;
        if (e.isWasDeath()) {
            newP.getPersistentData().putFloat(KEY_EXPOSURE, 0.0f);
        } else {
            newP.getPersistentData().putFloat(KEY_EXPOSURE, oldP.getPersistentData().getFloat(KEY_EXPOSURE));
        }
        newP.getPersistentData().putLong(KEY_JAM_UNTIL, oldP.getPersistentData().getLong(KEY_JAM_UNTIL));
        newP.getPersistentData().putLong(KEY_NEXT_DROP, oldP.getPersistentData().getLong(KEY_NEXT_DROP));
    }

    private static void onPlayerWake(PlayerWakeUpEvent e) {
        if (e.getEntity() instanceof ServerPlayer sp && !e.wakeImmediately()) {
            setExposure(sp, Math.max(0.0f, getExposure(sp) - 40.0f));
        }
    }

    private static void onServerStopping(ServerStoppingEvent e) {
        PENDING_DROPS.clear();
        LAST_STAGE.clear();
    }

    private static void onRegisterCommands(RegisterCommandsEvent e) {
        e.getDispatcher().register(Commands.literal("xgen")
            .requires(src -> src.hasPermission(2))
            .then(Commands.literal("alert")
                .then(Commands.literal("set")
                    .then(Commands.argument("value", FloatArgumentType.floatArg(0, 100))
                        .executes(ctx -> {
                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                            float val = FloatArgumentType.getFloat(ctx, "value");
                            setExposure(sp, val);
                            if (val >= MAX_EXPOSURE - 0.001f) tryScheduleDrop(sp, true);
                            ctx.getSource().sendSuccess(() -> Component.literal("X-Gene Exposure = " + Math.round(getExposure(sp))), false);
                            return 1;
                        })))
                .then(Commands.literal("add")
                    .then(Commands.argument("delta", FloatArgumentType.floatArg(-100, 100))
                        .executes(ctx -> {
                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                            addExposure(sp, FloatArgumentType.getFloat(ctx, "delta"), true);
                            ctx.getSource().sendSuccess(() -> Component.literal("X-Gene Exposure = " + Math.round(getExposure(sp))), false);
                            return 1;
                        })))
                .then(Commands.literal("clear")
                    .executes(ctx -> {
                        ServerPlayer sp = ctx.getSource().getPlayerOrException();
                        setExposure(sp, 0.0f);
                        sp.getPersistentData().putLong(KEY_NEXT_DROP, 0L);
                        ctx.getSource().sendSuccess(() -> Component.literal("X-Gene Exposure cleared."), false);
                        return 1;
                    }))
                .then(Commands.literal("jam")
                    .executes(ctx -> {
                        ServerPlayer sp = ctx.getSource().getPlayerOrException();
                        activateJammer(sp);
                        return 1;
                    }))
                .then(Commands.literal("drop")
                    .executes(ctx -> {
                        ServerPlayer sp = ctx.getSource().getPlayerOrException();
                        boolean ok = tryScheduleDrop(sp, true);
                        ctx.getSource().sendSuccess(() -> Component.literal(ok ? "Orbital Sentinel drop launched!" : "No valid overworld landing site."), false);
                        return ok ? 1 : 0;
                    }))));
    }

    private static int stageOf(float exposure) {
        if (exposure >= 70.0f) return 2;
        if (exposure >= 30.0f) return 1;
        return 0;
    }

    private static void syncToClient(ServerPlayer p) {
        SentinelFx.sendAlertStatus(p, getExposure(p), (int) Math.min(Integer.MAX_VALUE, getJamRemaining(p)),
            hasPendingDrop(p.getUUID()));
    }

    private static final class TooltipItem extends Item {
        private final String tipKey;
        TooltipItem(Properties props, String tipKey) {
            super(props);
            this.tipKey = tipKey;
        }
        @Override
        public void appendHoverText(ItemStack stack, Level level, List<Component> tip, TooltipFlag flag) {
            tip.add(Component.translatable(tipKey).withStyle(ChatFormatting.GRAY));
        }
    }

    public static final class SignalJammerItem extends Item {
        public SignalJammerItem(Properties props) {
            super(props);
        }

        @Override
        public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
            ItemStack stack = player.getItemInHand(hand);
            if (!level.isClientSide && player instanceof ServerPlayer sp) {
                activateJammer(sp);
                player.getCooldowns().addCooldown(this, 400); // 20s cooldown
            }
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
        }

        @Override
        public void appendHoverText(ItemStack stack, Level level, List<Component> tip, TooltipFlag flag) {
            tip.add(Component.translatable("tooltip.xgeneration.signal_jammer").withStyle(ChatFormatting.AQUA));
        }
    }
}
