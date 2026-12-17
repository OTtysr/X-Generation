package dev.xgeneration.magik;

import com.mojang.blaze3d.platform.NativeImage;
import dev.xgeneration.XGeneration;
import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.UUID;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.MovementInputUpdateEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Visual packet smoke test for the integrated Forge client. Never ship this class. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class MagikEchoPhotonSmoke {
    private static final boolean ON = Boolean.getBoolean("xgeneration.magikEchoPhotonQA");
    private static final Vec3 VIEW = new Vec3(.5, -60, .5);
    private static final Vec3 ANCHOR = new Vec3(.5, -60, 4.5);
    private static final Vec3 FORWARD = new Vec3(0, 0, 1);
    private static final int HEAVY_SEAM = 50, HEAVY_CUT = 60, LIGHT_SEAM = 105, LIGHT_CUT = 115;
    private static final int VIOLET = 0, GOLD = 1, BLUE = 2;
    private static final int[] expected = {VIOLET, GOLD, VIOLET, BLUE};
    private static final int[] baseline = new int[3];
    private static final int[] best = {-1, -1, -1, -1};
    private static final String[] shots = {
        "heavy-seam-violet", "heavy-release-gold", "light-seam-violet", "light-release-blue"
    };
    private static final int[][] peakCounts = new int[4][];
    private static final int[] peakTicks = new int[4];
    private static int sampledTick = -1;
    private static boolean opening;
    private static volatile int clock;
    private static volatile boolean done;

    private MagikEchoPhotonSmoke() {}

    @SubscribeEvent
    public static void noMovement(MovementInputUpdateEvent event) {
        if (!ON) return;
        var input = event.getInput();
        input.leftImpulse = 0;
        input.forwardImpulse = 0;
        input.jumping = false;
        input.shiftKeyDown = false;
    }

    @SubscribeEvent
    public static void noMouse(InputEvent.InteractionKeyMappingTriggered event) {
        if (!ON) return;
        event.setCanceled(true);
        event.setSwingHand(false);
    }

    @SubscribeEvent
    public static void client(TickEvent.ClientTickEvent event) {
        if (!ON) return;
        Minecraft mc = Minecraft.getInstance();
        if (event.phase == TickEvent.Phase.START) {
            if (mc.player != null) {
                mc.player.setYRot(0);
                mc.player.setXRot(7);
                mc.options.setCameraType(CameraType.FIRST_PERSON);
            }
            return;
        }
        mc.options.pauseOnLostFocus = false;
        if (!opening && mc.screen instanceof TitleScreen) {
            opening = true;
            mc.options.hideGui = true;
            mc.options.setCameraType(CameraType.FIRST_PERSON);
            mc.options.particles().set(ParticleStatus.ALL);
            String name = "MagikEchoPhotonQA-" + UUID.randomUUID();
            mc.createWorldOpenFlows().createFreshLevel(name,
                new LevelSettings(name, GameType.SURVIVAL, false, Difficulty.NORMAL, true,
                    new GameRules(), WorldDataConfiguration.DEFAULT),
                new WorldOptions(4191L, false, false),
                context -> context.registryOrThrow(Registries.WORLD_PRESET)
                    .getHolderOrThrow(WorldPresets.FLAT).value().createWorldDimensions());
        }
        if (done) {
            int count = 0;
            for (int n = 0; n < shots.length; n++) {
                boolean pass = best[n] >= 12;
                if (pass) count++;
                System.out.println("MAGIK_ECHO_PHOTON " + shots[n] + "=" + (pass ? "PASS" : "FAIL")
                    + " tick=" + peakTicks[n] + " deltaPixels=" + best[n] + " peak="
                    + Arrays.toString(peakCounts[n]) + " baseline=" + Arrays.toString(baseline));
            }
            System.out.println("MAGIK_ECHO_PHOTON_DONE " + count + "/" + shots.length
                + " heavyRelease=" + (best[1] >= 12) + " lightRelease=" + (best[3] >= 12));
            mc.stop();
        }
    }

    @SubscribeEvent
    public static void server(TickEvent.ServerTickEvent event) {
        if (!ON || event.phase != TickEvent.Phase.END || done) return;
        var players = event.getServer().getPlayerList().getPlayers();
        if (players.isEmpty()) return;
        var player = players.get(0);
        var level = player.serverLevel();
        int t = ++clock;
        if (t == 5) {
            var rules = level.getGameRules();
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, event.getServer());
            rules.getRule(GameRules.RULE_DAYLIGHT).set(false, event.getServer());
            rules.getRule(GameRules.RULE_WEATHER_CYCLE).set(false, event.getServer());
            level.setDayTime(1000);
            level.setWeatherParameters(6000, 0, false, false);
            player.connection.teleport(VIEW.x, VIEW.y, VIEW.z, 0, 7);
            // Neutral backdrop/floor. Large enough to eliminate sky and grass inside the sample window.
            var gray = Blocks.GRAY_CONCRETE.defaultBlockState();
            for (int x = -10; x <= 10; x++) {
                for (int z = -1; z <= 13; z++) level.setBlock(new BlockPos(x, -61, z), gray, 3);
                for (int y = -60; y <= -48; y++) level.setBlock(new BlockPos(x, y, 13), gray, 3);
            }
        }
        if (t == HEAVY_SEAM || t == LIGHT_SEAM) {
            boolean heavy = t == HEAVY_SEAM;
            MagikNet.vfx(level, MagikNet.VfxKind.ECHO_RIFT, ANCHOR, FORWARD,
                heavy ? 4f : 3.4f, false, heavy ? 0 : 1);
            System.out.println("MAGIK_ECHO_PHOTON_PACKET " + t + " rift " + (heavy ? "heavy" : "light"));
        }
        if (t == HEAVY_CUT || t == LIGHT_CUT) {
            boolean heavy = t == HEAVY_CUT;
            MagikNet.vfx(level, MagikNet.VfxKind.ECHO_CUT, ANCHOR, FORWARD,
                heavy ? 4f : 3.4f, false, heavy ? 0 : 1);
            System.out.println("MAGIK_ECHO_PHOTON_PACKET " + t + " cut " + (heavy ? "heavy" : "light"));
        }
        if (t >= 146) done = true;
    }

    private static int stage(int t) {
        if (t > HEAVY_SEAM && t < HEAVY_CUT) return 0;
        if (t > HEAVY_CUT && t < HEAVY_CUT + 14) return 1;
        if (t > LIGHT_SEAM && t < LIGHT_CUT) return 2;
        if (t > LIGHT_CUT && t < LIGHT_CUT + 14) return 3;
        return -1;
    }

    @SubscribeEvent
    public static void frame(TickEvent.RenderTickEvent event) {
        if (!ON || event.phase != TickEvent.Phase.END) return;
        int t = clock;
        if (t == sampledTick) return;
        int stage = stage(t);
        boolean base = t >= 40 && t <= 47;
        if (!base && stage < 0) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.screen != null) return;
        sampledTick = t;
        try (NativeImage frame = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            int[] counts = colors(frame);
            if (base) {
                for (int n = 0; n < baseline.length; n++) baseline[n] = Math.max(baseline[n], counts[n]);
                return;
            }
            int hue = expected[stage];
            int score = Math.max(0, counts[hue] - baseline[hue]);
            if (score <= best[stage]) return;
            best[stage] = score;
            peakCounts[stage] = counts;
            peakTicks[stage] = t;
            // Save the actual render, not a pixel filter or fabricated effect. Retain max evidence per phase.
            File dir = new File(mc.gameDirectory, "screenshots");
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Could not create screenshot directory");
            frame.writeToFile(new File(dir, "magik-echo-photon-" + shots[stage] + ".png"));
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot save Forge Echo visual QA output", ex);
        }
    }

    private static int[] colors(NativeImage frame) {
        int[] colors = new int[3];
        int w = frame.getWidth(), h = frame.getHeight();
        for (int y = h * 14 / 100; y < h * 88 / 100; y++) {
            for (int x = w * 23 / 100; x < w * 77 / 100; x++) {
                int rgba = frame.getPixelRGBA(x, y);
                int red = rgba & 255, green = (rgba >>> 8) & 255, blue = (rgba >>> 16) & 255;
                if (blue >= 105 && red >= 73 && blue >= green + 17 && red >= green + 15) colors[VIOLET]++;
                if (red >= 135 && green >= 82 && red >= green - 14
                    && green >= blue + 19 && red >= blue + 34) colors[GOLD]++;
                if (blue >= 125 && green >= 85 && blue >= red + 26 && green >= red + 11
                    && blue >= green - 12) colors[BLUE]++;
            }
        }
        return colors;
    }
}
