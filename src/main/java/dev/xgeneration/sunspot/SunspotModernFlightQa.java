package dev.xgeneration.sunspot;

import dev.xgeneration.XGeneration;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.commands.Commands;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import net.minecraft.client.Minecraft;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

/**
 * Passive telemetry for the dedicated Sunspot playtest world. Input comes through the
 * normal GLFW and Minecraft callbacks; this observer never changes keys, aim, flight,
 * pose, energy, world state, or render parameters.
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class SunspotModernFlightQa {
    private static final String OUTPUT = System.getProperty("xgeneration.sunspotModernFlightQa", "");
    private static final String WORLD = "X-Generation 16-41 Clean QA";
    private static final Trace CLIENT = new Trace("client", "ns,tick,camera,focused,menu,w,a,s,d,jump,shift,ctrl,attack,use,alt,form,flying,ground,x,y,z,yaw,pitch,bodyYaw,headYaw,abilitySpeed,energy,cameraYaw,cameraPitch,roll,fov,motionSprint,motionSpeed,launch,recovery,flightWiden");
    private static final Trace SERVER = new Trace("server", "ns,tick,form,flying,mayfly,ground,x,y,z,yaw,pitch,abilitySpeed,energy,tracking");
    private static final Trace DAMAGE = new Trace("damage", "ns,tick,target,x,y,z,damage,hpBefore,px,py,pz,energy");
    private static final long START = System.nanoTime();
    private static double cameraYaw, cameraPitch, roll, fov;

    private SunspotModernFlightQa() {}

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void angles(ViewportEvent.ComputeCameraAngles event) {
        if (OUTPUT.isBlank()) return;
        cameraYaw = event.getYaw();
        cameraPitch = event.getPitch();
        roll = event.getRoll();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void fov(ViewportEvent.ComputeFov event) {
        if (!OUTPUT.isBlank() && event.usedConfiguredFov()) fov = event.getFOV();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void client(TickEvent.ClientTickEvent event) {
        if (OUTPUT.isBlank() || event.phase != TickEvent.Phase.END) return;
        var mc = Minecraft.getInstance();
        var p = mc.player;
        var server = mc.getSingleplayerServer();
        if (p == null || mc.level == null || server == null || !WORLD.equals(server.getWorldData().getLevelName())) {
            CLIENT.close();
            return;
        }
        var keys = mc.options;
        long window = mc.getWindow().getWindow();
        var motion = SolarAerobatics.sample(p);
        var lens = SunspotFlightCamera.current();
        CLIENT.write(System.nanoTime() - START, mc.level.getGameTime(), keys.getCameraType(),
                mc.isWindowActive(), mc.screen != null, keys.keyUp.isDown(), keys.keyLeft.isDown(),
                keys.keyDown.isDown(), keys.keyRight.isDown(), keys.keyJump.isDown(), keys.keyShift.isDown(),
                GLFW.glfwGetKey(window, GLFW.GLFW_KEY_LEFT_CONTROL) == GLFW.GLFW_PRESS
                        || GLFW.glfwGetKey(window, GLFW.GLFW_KEY_RIGHT_CONTROL) == GLFW.GLFW_PRESS,
                GLFW.glfwGetMouseButton(window, GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS,
                GLFW.glfwGetMouseButton(window, GLFW.GLFW_MOUSE_BUTTON_RIGHT) == GLFW.GLFW_PRESS,
                GLFW.glfwGetKey(window, GLFW.GLFW_KEY_LEFT_ALT) == GLFW.GLFW_PRESS
                        || GLFW.glfwGetKey(window, GLFW.GLFW_KEY_RIGHT_ALT) == GLFW.GLFW_PRESS,
                SolarFlight.powered(p), p.getAbilities().flying, p.onGround(), p.getX(), p.getY(), p.getZ(),
                p.getYRot(), p.getXRot(), p.yBodyRot, p.yHeadRot, p.getAbilities().getFlyingSpeed(),
                SolarFireClient.currentEnergy(), cameraYaw, cameraPitch, roll, fov, motion.sprinting(),
                motion.speed(), motion.launch(), motion.recovery(), lens.widen());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void server(TickEvent.PlayerTickEvent event) {
        if (OUTPUT.isBlank() || event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer p)
                || p.serverLevel().getServer().isDedicatedServer()
                || !WORLD.equals(p.serverLevel().getServer().getWorldData().getLevelName())) return;
        SERVER.write(System.nanoTime() - START, p.serverLevel().getGameTime(), SolarFlight.powered(p),
                p.getAbilities().flying, p.getAbilities().mayfly, p.onGround(), p.getX(), p.getY(), p.getZ(), p.getYRot(),
                p.getXRot(), p.getAbilities().getFlyingSpeed(), SolarFire.energy(p), SolarFire.tracking(p));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void solarDamage(LivingDamageEvent event) {
        if (OUTPUT.isBlank() || !(event.getSource().getEntity() instanceof ServerPlayer p)
                || p.serverLevel().getServer().isDedicatedServer()
                || !WORLD.equals(p.serverLevel().getServer().getWorldData().getLevelName())
                || !event.getSource().is(ResourceKey.create(Registries.DAMAGE_TYPE, XGeneration.id("solar_fire")))
                || !event.getEntity().getTags().contains("xg_modern_flight_qa")) return;
        var target = event.getEntity();
        DAMAGE.write(System.nanoTime() - START, p.serverLevel().getGameTime(), target.getId(),
                target.getX(), target.getY(), target.getZ(), event.getAmount(), target.getHealth(),
                p.getX(), p.getY(), p.getZ(), SolarFire.energy(p));
    }

    /** QA-only fixture command, registered only in an explicitly instrumented integrated preview. */
    @SubscribeEvent
    public static void setup(RegisterCommandsEvent event) {
        if (OUTPUT.isBlank()) return;
        event.getDispatcher().register(Commands.literal("xgeneration_sunspot_qa_energy")
                .requires(s -> s.hasPermission(2) && !s.getServer().isDedicatedServer()
                        && WORLD.equals(s.getServer().getWorldData().getLevelName()))
                .then(Commands.argument("units", IntegerArgumentType.integer(0, 199)).executes(context -> {
                    int units = IntegerArgumentType.getInteger(context, "units");
                    ServerPlayer player = context.getSource().getPlayerOrException();
                    // Spending the fixture's extra unit synchronizes and defers ordinary regeneration.
                    SolarFire.setEnergy(player, units + 1);
                    SolarFire.spendEnergy(player, 1);
                    return 1;
                })));
    }

    private static final class Trace {
        private final String name, header;
        private BufferedWriter writer;
        private boolean failed;

        Trace(String name, String header) {
            this.name = name;
            this.header = header;
        }

        void write(Object... values) {
            if (failed) return;
            try {
                if (writer == null) {
                    var dir = Path.of(OUTPUT);
                    Files.createDirectories(dir);
                    var path = dir.resolve(name + ".csv");
                    boolean empty = !Files.exists(path) || Files.size(path) == 0;
                    writer = Files.newBufferedWriter(path, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                    if (empty) {
                        writer.write(header);
                        writer.newLine();
                    }
                }
                for (int i = 0; i < values.length; i++) {
                    if (i > 0) writer.write(',');
                    writer.write(String.valueOf(values[i]));
                }
                writer.newLine();
                writer.flush();
            } catch (IOException | RuntimeException ex) {
                failed = true;
                close();
                com.mojang.logging.LogUtils.getLogger().warn("Sunspot {} flight telemetry disabled", name, ex);
            }
        }

        void close() {
            if (writer == null) return;
            try {
                writer.close();
            } catch (IOException ignored) {
                // Best-effort diagnostics; must never affect flight or world saving.
            } finally {
                writer = null;
            }
        }
    }
}
