package dev.xgeneration.flight;

import com.mojang.brigadier.CommandDispatcher;
import dev.xgeneration.XGeneration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Operator preview override, separate from the normal Angel X-gene. Off restores the gene profile.
 *
 * <p>Command: {@code /xgenflight angel | archangel | off | status}
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class FlightTestAccess {
    public static final int MODE_OFF = 0;
    public static final int MODE_ANGEL = 1;
    public static final int MODE_ARCHANGEL = 2;

    private static final String NBT_KEY = "xgeneration:aero_flight_test_mode";
    private static final Map<UUID, Integer> CLIENT_MODES = new ConcurrentHashMap<>();
    private static boolean registered;

    private FlightTestAccess() {}

    public static synchronized void init() {
        if (registered) return;
        registered = true;
        FlightRegistry.registerProvider(
                1000,
                FlightProfile.angel(),
                p -> modeOf(p) == MODE_ANGEL
        );
        FlightRegistry.registerProvider(
                1000,
                FlightProfile.archangel(),
                p -> modeOf(p) == MODE_ARCHANGEL
        );
    }

    public static int modeOf(Player player) {
        if (player == null) return MODE_OFF;
        // An integrated client shares a JVM, never the authority for another world's players.
        return player.level().isClientSide ? CLIENT_MODES.getOrDefault(player.getUUID(), MODE_OFF)
                : player.getPersistentData().getInt(NBT_KEY);
    }

    public static void setClientMode(UUID playerId, int mode) {
        if (mode == MODE_OFF) {
            CLIENT_MODES.remove(playerId);
        } else {
            CLIENT_MODES.put(playerId, mode);
        }
    }

    public static void setServerMode(ServerPlayer player, int mode) {
        if (mode == MODE_OFF) {
            player.getPersistentData().remove(NBT_KEY);
        } else {
            player.getPersistentData().putInt(NBT_KEY, mode);
        }
        FlightNetwork.broadcastTestMode(player, mode);
    }

    public static String modeName(int mode) {
        return switch (mode) {
            case MODE_ANGEL -> "angel";
            case MODE_ARCHANGEL -> "archangel";
            default -> "off";
        };
    }

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        register(event.getDispatcher());
    }

    private static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("xgenflight")
                .requires(src -> src.hasPermission(2))
                .then(Commands.literal("angel").executes(ctx -> apply(ctx.getSource(), MODE_ANGEL)))
                .then(Commands.literal("archangel").executes(ctx -> apply(ctx.getSource(), MODE_ARCHANGEL)))
                .then(Commands.literal("off").executes(ctx -> apply(ctx.getSource(), MODE_OFF)))
                .then(Commands.literal("status").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    int mode = modeOf(player);
                    ctx.getSource().sendSuccess(
                            () -> Component.literal("§b[XGen Flight]§r 当前试飞模式: §e" + modeName(mode)),
                            false
                    );
                    return 1;
                }))
        );
    }

    private static int apply(CommandSourceStack source, int mode) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        setServerMode(player, mode);
        if (mode == MODE_OFF) {
            source.sendSuccess(() -> Component.literal("§b[XGen Flight]§r 已关闭试飞模式。"), false);
        } else {
            source.sendSuccess(() -> Component.translatable("message.xgeneration.flight.preview",
                    Component.translatable(mode == MODE_ANGEL ? "suit.xgeneration.angel" : "hud.xgeneration.flight.archangel"),
                    Component.keybind("key.forward"), Component.keybind("key.jump"), Component.keybind("key.sneak")), false);
        }
        return 1;
    }

    @SubscribeEvent
    public static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            FlightNetwork.sendTestModeTo(sp, sp.getUUID(), modeOf(sp));
        }
    }

    @SubscribeEvent
    public static void onStartTracking(PlayerEvent.StartTracking event) {
        if (event.getTarget() instanceof ServerPlayer target && event.getEntity() instanceof ServerPlayer viewer) {
            FlightNetwork.sendTestModeTo(viewer, target.getUUID(), modeOf(target));
        }
    }

    @SubscribeEvent
    public static void onPlayerClone(PlayerEvent.Clone event) {
        if (event.getEntity() instanceof ServerPlayer next && event.getOriginal() instanceof ServerPlayer old) {
            int mode = old.getPersistentData().getInt(NBT_KEY);
            if (mode != MODE_OFF) {
                next.getPersistentData().putInt(NBT_KEY, mode);
            }
        }
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp)
            FlightNetwork.sendTestModeTo(sp, sp.getUUID(), modeOf(sp));
    }

    @SubscribeEvent
    public static void onDimensionChange(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp)
            FlightNetwork.sendTestModeTo(sp, sp.getUUID(), modeOf(sp));
    }

    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = net.minecraftforge.api.distmarker.Dist.CLIENT)
    public static final class ClientEvents {
        @SubscribeEvent
        public static void onDisconnect(net.minecraftforge.client.event.ClientPlayerNetworkEvent.LoggingOut event) {
            CLIENT_MODES.clear();
        }

        @SubscribeEvent
        public static void onLeave(net.minecraftforge.event.entity.EntityLeaveLevelEvent event) {
            if (event.getLevel().isClientSide && event.getEntity() instanceof Player p)
                CLIENT_MODES.remove(p.getUUID());
        }
    }

    public record TestModePacket(UUID playerId, int mode) {
        public static void encode(TestModePacket m, FriendlyByteBuf buf) {
            buf.writeUUID(m.playerId);
            buf.writeByte(m.mode);
        }

        public static TestModePacket decode(FriendlyByteBuf buf) {
            return new TestModePacket(buf.readUUID(), buf.readUnsignedByte());
        }
    }
}
