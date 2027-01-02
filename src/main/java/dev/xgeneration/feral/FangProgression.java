package dev.xgeneration.feral;

import dev.xgeneration.XGeneration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;
import net.threetag.palladium.power.PowerUtil;
import org.joml.Vector3f;

/** Sabretooth (Fang) Level 1 -> Level 2 mastery progression, client sync, and combat feedback packets. */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class FangProgression {
    public static final int REQUIRED = 100;
    public static final int MAX_LEVEL = 2;
    private static final String KEY = "xgeneration.fang.hunt_xp";

    static final byte FB_ROAR = 1;
    static final byte FB_FRENZY_START = 2;
    static final byte FB_FRENZY_HIT = 3;

    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            XGeneration.id("fang_progression"), () -> "2", "2"::equals, "2"::equals);
    private static final Map<Integer, Integer> CLIENT_PROGRESS = new HashMap<>();

    private FangProgression() {}

    static void register() {
        CHANNEL.registerMessage(0, Sync.class, Sync::encode, Sync::decode, Sync::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(1, CombatFeedback.class, CombatFeedback::encode, CombatFeedback::decode,
                CombatFeedback::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    public static int progress(Player p) {
        if (p == null) return 0;
        if (p.level().isClientSide) return Mth.clamp(CLIENT_PROGRESS.getOrDefault(p.getId(), 0), 0, REQUIRED);
        return Mth.clamp(p.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG).getInt(KEY), 0, REQUIRED);
    }

    public static int level(Player p) {
        return progress(p) >= REQUIRED ? 2 : 1;
    }

    public static boolean isLevelTwo(Player p) {
        return level(p) >= 2;
    }

    /** Level 1: 4-hit rapid combo; Level 2: 5-hit rapid combo. */
    public static int comboLimit(Player p) {
        return isLevelTwo(p) ? 5 : 4;
    }

    /** Level 1: 5 blocks; Level 2: 9 blocks. */
    public static double roarRadius(Player p) {
        return isLevelTwo(p) ? 9.0 : 5.0;
    }

    /** Level 1: 1.0 (2.0 frenzy); Level 2: 2.0 (3.5 frenzy). */
    public static float lifesteal(Player p, boolean frenzy) {
        if (isLevelTwo(p)) return frenzy ? 3.5f : 2.0f;
        return frenzy ? 2.0f : 1.0f;
    }

    /** Level 1: 2 (3 frenzy); Level 2: 3 (5 frenzy). */
    public static int pounceLifesteal(Player p, boolean frenzy) {
        if (isLevelTwo(p)) return frenzy ? 5 : 3;
        return frenzy ? 3 : 2;
    }

    public static int heroXp(ServerPlayer p) {
        return progress(p);
    }

    public static void setHeroXp(ServerPlayer p, int xp, boolean preserve) {
        int before = progress(p);
        int target = Mth.clamp(xp, 0, REQUIRED);
        if (preserve) target = Math.max(before, target);
        if (target == before) {
            sync(p);
            return;
        }
        write(p, target);
        sync(p);
        if (before < REQUIRED && target >= REQUIRED) {
            celebrateLevelTwo(p);
        }
    }

    public static void recordProgress(ServerPlayer p, int delta) {
        if (p == null || delta <= 0 || !PowerUtil.hasPower(p, FangCombat.POWER)) return;
        int before = progress(p);
        if (before >= REQUIRED) return;
        int next = Math.min(REQUIRED, before + delta);
        write(p, next);
        sync(p);
        if (before < REQUIRED && next >= REQUIRED) {
            celebrateLevelTwo(p);
        }
    }

    private static void write(ServerPlayer p, int value) {
        CompoundTag root = p.getPersistentData();
        if (!root.contains(Player.PERSISTED_NBT_TAG, Tag.TAG_COMPOUND)) {
            root.put(Player.PERSISTED_NBT_TAG, new CompoundTag());
        }
        root.getCompound(Player.PERSISTED_NBT_TAG).putInt(KEY, Mth.clamp(value, 0, REQUIRED));
    }

    private static void celebrateLevelTwo(ServerPlayer p) {
        p.displayClientMessage(Component.translatable("message.xgeneration.fang.level_up"), true);
        var world = p.serverLevel();
        world.playSound(null, p.blockPosition(), SoundEvents.RAVAGER_ROAR, SoundSource.PLAYERS, 1.0f, 0.9f);
        world.playSound(null, p.blockPosition(), SoundEvents.WOLF_GROWL, SoundSource.PLAYERS, 1.0f, 0.55f);
        world.sendParticles(new DustParticleOptions(new Vector3f(0.85f, 0.16f, 0.08f), 1.4f),
                p.getX(), p.getY() + 1.0, p.getZ(), 32, 0.55, 0.65, 0.55, 0.08);
        sendRoarFeedback(p, true);
    }

    public static void sync(ServerPlayer p) {
        if (p == null || p.connection == null || p.isRemoved()) return;
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> p), new Sync(p.getId(), progress(p)));
    }

    public static void sendRoarFeedback(ServerPlayer p, boolean levelTwo) {
        if (p == null || p.connection == null || p.isRemoved()) return;
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> p), new CombatFeedback(p.getId(), FB_ROAR, levelTwo, false));
    }

    public static void sendFrenzyStart(ServerPlayer p, boolean levelTwo) {
        if (p == null || p.connection == null || p.isRemoved()) return;
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> p), new CombatFeedback(p.getId(), FB_FRENZY_START, levelTwo, false));
    }

    public static void sendFrenzyHit(ServerPlayer p, boolean levelTwo, boolean finisher) {
        if (p == null || p.connection == null || p.isRemoved()) return;
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> p), new CombatFeedback(p.getId(), FB_FRENZY_HIT, levelTwo, finisher));
    }

    @SubscribeEvent
    public static void login(PlayerEvent.PlayerLoggedInEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) sync(p);
    }

    @SubscribeEvent
    public static void respawn(PlayerEvent.PlayerRespawnEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) sync(p);
    }

    @SubscribeEvent
    public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) sync(p);
    }

    @SubscribeEvent
    public static void tracking(PlayerEvent.StartTracking e) {
        if (e.getEntity() instanceof ServerPlayer viewer && e.getTarget() instanceof ServerPlayer target) {
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> viewer), new Sync(target.getId(), progress(target)));
        }
    }

    @SubscribeEvent
    public static void clonePlayer(PlayerEvent.Clone e) {
        if (e.getOriginal() instanceof ServerPlayer from && e.getEntity() instanceof ServerPlayer to) {
            int val = progress(from);
            if (val > 0) write(to, val);
        }
    }

    private record Sync(int entityId, int progress) {
        void encode(FriendlyByteBuf b) { b.writeVarInt(entityId).writeVarInt(progress); }
        static Sync decode(FriendlyByteBuf b) { return new Sync(b.readVarInt(), b.readVarInt()); }
        static void handle(Sync msg, java.util.function.Supplier<NetworkEvent.Context> sup) {
            var ctx = sup.get();
            ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> {
                int oldVal = CLIENT_PROGRESS.getOrDefault(msg.entityId, 0);
                CLIENT_PROGRESS.put(msg.entityId, Mth.clamp(msg.progress, 0, REQUIRED));
                var level = net.minecraft.client.Minecraft.getInstance().level;
                if (level != null && (oldVal >= REQUIRED) != (msg.progress >= REQUIRED)
                        && level.getEntity(msg.entityId) instanceof Player p) {
                    p.refreshDimensions();
                }
            }));
            ctx.setPacketHandled(true);
        }
    }

    private record CombatFeedback(int actorId, byte kind, boolean levelTwo, boolean finisher) {
        void encode(FriendlyByteBuf b) { b.writeVarInt(actorId).writeByte(kind).writeBoolean(levelTwo).writeBoolean(finisher); }
        static CombatFeedback decode(FriendlyByteBuf b) { return new CombatFeedback(b.readVarInt(), b.readByte(), b.readBoolean(), b.readBoolean()); }
        static void handle(CombatFeedback msg, java.util.function.Supplier<NetworkEvent.Context> sup) {
            var ctx = sup.get();
            ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> {
                if (msg.kind == FB_ROAR) FeralCombatClient.roarFeedback(msg.actorId, msg.levelTwo);
                else if (msg.kind == FB_FRENZY_START) FeralCombatClient.frenzyStartFeedback(msg.actorId, msg.levelTwo);
                else if (msg.kind == FB_FRENZY_HIT) FeralCombatClient.frenzyHitFeedback(msg.levelTwo, msg.finisher);
            }));
            ctx.setPacketHandled(true);
        }
    }

    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
    public static final class ClientCleanup {
        @SubscribeEvent
        public static void logout(ClientPlayerNetworkEvent.LoggingOut e) {
            CLIENT_PROGRESS.clear();
        }
    }
}
