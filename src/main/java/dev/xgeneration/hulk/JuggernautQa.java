package dev.xgeneration.hulk;

import com.mojang.logging.LogUtils;
import dev.xgeneration.XGeneration;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;
import net.threetag.palladium.power.SuperpowerUtil;
import net.threetag.palladium.power.ability.AbilityInstance;
import net.threetag.palladium.power.ability.AbilityUtil;

/**
 * Opt-in integrated-client visual QA for the two Juggernaut suits.
 *
 * <p>Enabled only with {@code -Dxgeneration.juggernautQA=<output dir>} together with
 * {@code -Dxgeneration.juggernautQAWorld=<existing SurveyQA save>} and
 * {@code -Dxgeneration.juggernautQAFrames=<frame dir>}. The harness reuses that existing
 * disposable save, grants gamma through a real {@code crimson_ruby} in the inventory, equips
 * the round-cube and DMC four-piece sets, and records both untransformed and transformed views.
 * A final negative check removes the ruby and confirms the server strips the suit from a
 * non-Juggernaut player. All inventory and armor stacks are restored before the client exits.</p>
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class JuggernautQa {
    private static final String OUTPUT = System.getProperty("xgeneration.juggernautQA", "").trim();
    private static final String QA_WORLD = System.getProperty("xgeneration.juggernautQAWorld", "").trim();
    private static final String FRAMES = System.getProperty("xgeneration.juggernautQAFrames", "").trim();
    private static final String[] PIECE_SUFFIX = {"helmet", "chestplate", "leggings", "boots"};
    private static final EquipmentSlot[] ARMOR = {
        EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET
    };
    private static final List<String> NOTES = Collections.synchronizedList(new ArrayList<>());
    private static final List<String> MARKS = Collections.synchronizedList(new ArrayList<>());
    private static final ItemStack[] SAVED_ARMOR = new ItemStack[4];
    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor();
    private static final Semaphore FRAME_SLOTS = new Semaphore(5);

    private static boolean launched, done, recording, cleaned, snapshotTaken;
    private static int ticks, step, stepTicks, frames, recordStartTick;
    private static long recordStartNanos, recordEndNanos;
    private static UUID playerId;
    private static CameraType previousCamera;
    private static boolean previousPause;
    private static Path outDir, frameDir;
    private static volatile boolean serverBusy;
    private static volatile String serverMessage = "";
    private static List<ItemStack> savedItems, savedOffhand;
    private static int savedSelected;

    private JuggernautQa() {
    }

    @FunctionalInterface
    private interface ServerTask {
        void run(MinecraftServer server, ServerPlayer player) throws Exception;
    }

    private static void note(String line) {
        System.out.println("JUGGERNAUT_QA " + line);
        NOTES.add(line);
    }

    @SubscribeEvent
    public static void clientTick(TickEvent.ClientTickEvent event) {
        if (OUTPUT.isEmpty() || done || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        try {
            if (!launched) {
                if (mc.screen instanceof TitleScreen title && mc.getOverlay() == null) {
                    if (!QA_WORLD.matches("SurveyQA-[0-9a-fA-F-]{36}")
                        || !Files.isRegularFile(mc.gameDirectory.toPath().resolve("saves")
                            .resolve(QA_WORLD).resolve("level.dat"))) {
                        finish(mc, "invalid xgeneration.juggernautQAWorld: " + QA_WORLD);
                        return;
                    }
                    if (FRAMES.isEmpty()) {
                        finish(mc, "xgeneration.juggernautQAFrames is required");
                        return;
                    }
                    outDir = Path.of(OUTPUT);
                    frameDir = Path.of(FRAMES);
                    Files.createDirectories(outDir);
                    Files.createDirectories(frameDir);
                    previousCamera = mc.options.getCameraType();
                    previousPause = mc.options.pauseOnLostFocus;
                    mc.options.pauseOnLostFocus = false;
                    launched = true;
                    note("world.load=" + QA_WORLD + " screen=" + title.getClass().getSimpleName());
                    mc.createWorldOpenFlows().loadLevel(title, QA_WORLD);
                }
                return;
            }
            // Reuse the narrow confirmation path for the explicitly selected disposable QA save.
            if (mc.screen instanceof ConfirmScreen confirm
                && confirm.getTitle().getContents() instanceof TranslatableContents title
                && "selectWorld.backupQuestion.experimental".equals(title.getKey())) {
                confirm.children().stream().filter(child -> child instanceof Button)
                    .map(child -> (Button) child)
                    .filter(button -> button.active && button.getMessage().equals(CommonComponents.GUI_PROCEED))
                    .findFirst().ifPresent(Button::onPress);
                return;
            }
            if (mc.player == null || mc.getSingleplayerServer() == null || mc.screen != null) return;
            MinecraftServer server = mc.getSingleplayerServer();
            if (!QA_WORLD.equals(server.getWorldData().getLevelName())) return;
            ticks++;
            stepTicks++;
            if (!serverBusy && serverMessage.contains(":ERR")) {
                finish(mc, serverMessage);
                return;
            }
            switch (step) {
                case 0 -> {
                    if (mc.player.tickCount < 20) return;
                    playerId = mc.player.getUUID();
                    mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT);
                    mc.player.setYRot(0.0F);
                    mc.player.setYHeadRot(0.0F);
                    mc.player.setXRot(0.0F);
                    mc.player.yBodyRot = 0.0F;
                    mc.player.yBodyRotO = 0.0F;
                    note("camera.front=" + mc.options.getCameraType());
                    runServer(mc, "setup", JuggernautQa::setup);
                    step = 1;
                    stepTicks = 0;
                }
                case 1 -> {
                    if (serverBusy || stepTicks < 25 || !"setup:ok".equals(serverMessage)) return;
                    if (!wearing(mc.player, JuggernautSuits.Style.ROUND_CUBE)) {
                        if (stepTicks > 120) {
                            finish(mc, "client did not receive the round_cube armor");
                        }
                        return;
                    }
                    startRecording();
                    shot(mc, "juggernaut-round-cube-front.png", "round_cube_front");
                    step = 2;
                    stepTicks = 0;
                }
                case 2 -> {
                    if (stepTicks < 40) return;
                    mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                    step = 3;
                    stepTicks = 0;
                }
                case 3 -> {
                    if (stepTicks < 40) return;
                    shot(mc, "juggernaut-round-cube-back.png", "round_cube_back");
                    runServer(mc, "transformOn", (srv, sp) -> toggleAbility(sp));
                    step = 4;
                    stepTicks = 0;
                }
                case 4 -> {
                    if (serverBusy || !"transformOn:ok".equals(serverMessage)) return;
                    int progress = GammaPower.getProgress(mc.player);
                    if (progress >= GammaPower.TRANSFORM_TICKS) {
                        note("transform.on progress=" + progress + " clientEnabled="
                            + AbilityUtil.isEnabled(mc.player, GammaPower.POWER_ID, "gamma_transform"));
                        step = 5;
                        stepTicks = 0;
                    } else if (stepTicks > 220) {
                        finish(mc, "transform progress timeout, progress=" + progress);
                    }
                }
                case 5 -> {
                    if (stepTicks < 12) return;
                    shot(mc, "juggernaut-round-cube-transformed-back.png", "round_cube_transformed_back");
                    step = 6;
                    stepTicks = 0;
                }
                case 6 -> {
                    if (stepTicks < 40) return;
                    mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT);
                    step = 7;
                    stepTicks = 0;
                }
                case 7 -> {
                    if (stepTicks < 40) return;
                    shot(mc, "juggernaut-round-cube-transformed-front.png", "round_cube_transformed_front");
                    runServer(mc, "styleDmc", (srv, sp) -> {
                        equipStyle(sp, JuggernautSuits.Style.DMC);
                        if (!wearing(sp, JuggernautSuits.Style.DMC)) {
                            throw new IllegalStateException("DMC armor was not equipped");
                        }
                        note("server.dmc.equipped=true");
                    });
                    step = 8;
                    stepTicks = 0;
                }
                case 8 -> {
                    if (serverBusy || stepTicks < 25 || !"styleDmc:ok".equals(serverMessage)) return;
                    if (!wearing(mc.player, JuggernautSuits.Style.DMC)) {
                        if (stepTicks > 120) {
                            finish(mc, "client did not receive the DMC armor");
                        }
                        return;
                    }
                    shot(mc, "juggernaut-dmc-transformed-front.png", "dmc_transformed_front");
                    step = 9;
                    stepTicks = 0;
                }
                case 9 -> {
                    if (stepTicks < 40) return;
                    mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                    step = 10;
                    stepTicks = 0;
                }
                case 10 -> {
                    if (stepTicks < 40) return;
                    shot(mc, "juggernaut-dmc-transformed-back.png", "dmc_transformed_back");
                    runServer(mc, "transformOff", (srv, sp) -> toggleAbility(sp));
                    step = 11;
                    stepTicks = 0;
                }
                case 11 -> {
                    if (serverBusy || !"transformOff:ok".equals(serverMessage)) return;
                    int progress = GammaPower.getProgress(mc.player);
                    if (progress <= 0) {
                        note("transform.off progress=" + progress);
                        step = 12;
                        stepTicks = 0;
                    } else if (stepTicks > 220) {
                        finish(mc, "untransform timeout, progress=" + progress);
                    }
                }
                case 12 -> {
                    if (stepTicks < 40) return;
                    mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT);
                    step = 13;
                    stepTicks = 0;
                }
                case 13 -> {
                    if (stepTicks < 40) return;
                    shot(mc, "juggernaut-dmc-front.png", "dmc_front");
                    step = 14;
                    stepTicks = 0;
                }
                case 14 -> {
                    if (stepTicks < 40) return;
                    mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                    step = 15;
                    stepTicks = 0;
                }
                case 15 -> {
                    if (stepTicks < 40) return;
                    shot(mc, "juggernaut-dmc-back.png", "dmc_back");
                    runServer(mc, "restrict", (srv, sp) -> {
                        removeRubies(sp);
                        CrimsonRuby.syncPower(sp);
                        boolean powered = SuperpowerUtil.hasSuperpower(sp, GammaPower.POWER_ID);
                        boolean canWear = JuggernautSuits.canWear(sp);
                        boolean cleared = true;
                        for (EquipmentSlot slot : ARMOR) {
                            if (sp.getItemBySlot(slot).getItem() instanceof JuggernautSuits.Piece) cleared = false;
                        }
                        note("restrict.powered=" + powered + " canWear=" + canWear + " armorCleared=" + cleared);
                        if (powered || canWear || !cleared) {
                            throw new IllegalStateException("non-Juggernaut restriction did not clear the suit");
                        }
                    });
                    step = 16;
                    stepTicks = 0;
                }
                case 16 -> {
                    if (serverBusy || !"restrict:ok".equals(serverMessage)) return;
                    shot(mc, "juggernaut-no-power.png", "no_power_no_suit");
                    stopRecording();
                    finish(mc, null);
                }
                default -> finish(mc, "unexpected QA step " + step);
            }
        } catch (Throwable failure) {
            LogUtils.getLogger().error("Juggernaut QA failed", failure);
            finish(mc, failure.toString());
        }
    }

    @SubscribeEvent
    public static void renderTick(TickEvent.RenderTickEvent event) {
        if (!recording || done || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != null || mc.level == null) return;
        if (frames >= ticks - recordStartTick + 1) return;
        if (!FRAME_SLOTS.tryAcquire()) return;
        try {
            var image = Screenshot.takeScreenshot(mc.getMainRenderTarget());
            int index = frames++;
            Path file = frameDir.resolve(String.format(Locale.ROOT, "%04d.png", index));
            WRITER.execute(() -> {
                try (image) {
                    image.writeToFile(file);
                } catch (Exception failure) {
                    LogUtils.getLogger().error("Juggernaut QA frame write failed {}", file, failure);
                } finally {
                    FRAME_SLOTS.release();
                }
            });
        } catch (Throwable failure) {
            FRAME_SLOTS.release();
            LogUtils.getLogger().error("Juggernaut QA frame capture failed", failure);
        }
    }

    private static void startRecording() {
        recordStartTick = ticks;
        recordStartNanos = System.nanoTime();
        recordEndNanos = 0L;
        frames = 0;
        recording = true;
        note("record.start frames=0");
    }

    private static void stopRecording() {
        if (!recording) return;
        recording = false;
        recordEndNanos = System.nanoTime();
        note("record.stop frames=" + frames + " elapsedMs="
            + (recordEndNanos - recordStartNanos) / 1_000_000L);
    }

    private static void mark(String label) {
        Minecraft mc = Minecraft.getInstance();
        long elapsedMs = (System.nanoTime() - recordStartNanos) / 1_000_000L;
        String line = String.format(Locale.ROOT,
            "mark %s frame=%d elapsedMs=%d progress=%d camera=%s",
            label, frames, elapsedMs, GammaPower.getProgress(mc.player), mc.options.getCameraType());
        MARKS.add(line);
        note(line);
    }

    private static void shot(Minecraft mc, String name, String label) throws Exception {
        mark(label);
        Path target = outDir.resolve(name);
        try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            image.writeToFile(target);
        }
        long size = Files.size(target);
        note("screenshot." + name + " bytes=" + size + " frame=" + frames
            + " progress=" + GammaPower.getProgress(mc.player));
        if (size < 5_000L) throw new IllegalStateException("screenshot looks empty: " + target);
    }

    private static void runServer(Minecraft mc, String action, ServerTask task) {
        MinecraftServer server = mc.getSingleplayerServer();
        if (server == null) throw new IllegalStateException("no integrated server");
        serverBusy = true;
        serverMessage = "";
        server.execute(() -> {
            try {
                ServerPlayer sp = playerId == null ? null : server.getPlayerList().getPlayer(playerId);
                if (sp == null) throw new IllegalStateException("no server player");
                task.run(server, sp);
                serverMessage = action + ":ok";
            } catch (Throwable failure) {
                LogUtils.getLogger().error("Juggernaut QA server task {} failed", action, failure);
                serverMessage = action + ":ERR " + failure;
            } finally {
                serverBusy = false;
            }
        });
    }

    private static void setup(MinecraftServer server, ServerPlayer sp) {
        savedItems = new ArrayList<>();
        for (ItemStack stack : sp.getInventory().items) savedItems.add(stack.copy());
        savedOffhand = new ArrayList<>();
        for (ItemStack stack : sp.getInventory().offhand) savedOffhand.add(stack.copy());
        for (int i = 0; i < ARMOR.length; i++) SAVED_ARMOR[i] = sp.getItemBySlot(ARMOR[i]).copy();
        savedSelected = sp.getInventory().selected;
        snapshotTaken = true;
        boolean hadRuby = CrimsonRuby.inInventory(sp);
        if (!hadRuby && !sp.getInventory().add(new ItemStack(CrimsonRuby.ITEM.get()))) {
            throw new IllegalStateException("no free inventory slot for crimson_ruby");
        }
        CrimsonRuby.syncPower(sp);
        boolean powered = SuperpowerUtil.hasSuperpower(sp, GammaPower.POWER_ID);
        note("setup.hadRuby=" + hadRuby + " gammaPowered=" + powered + " canWear=" + JuggernautSuits.canWear(sp));
        if (!powered || !JuggernautSuits.canWear(sp)) {
            throw new IllegalStateException("crimson_ruby did not grant the gamma power");
        }
        equipStyle(sp, JuggernautSuits.Style.ROUND_CUBE);
        if (!wearing(sp, JuggernautSuits.Style.ROUND_CUBE)) {
            throw new IllegalStateException("round_cube armor was not equipped");
        }
        note("server.roundCube.equipped=true");
    }

    private static void equipStyle(ServerPlayer sp, JuggernautSuits.Style style) {
        for (int i = 0; i < ARMOR.length; i++) {
            ResourceLocation id = XGeneration.id("juggernaut_" + style.key + "_" + PIECE_SUFFIX[i]);
            Item item = ForgeRegistries.ITEMS.getValue(id);
            if (item == null) throw new IllegalStateException("missing suit item " + id);
            sp.setItemSlot(ARMOR[i], new ItemStack(item));
        }
        sp.getInventory().setChanged();
        sp.containerMenu.broadcastChanges();
        sp.inventoryMenu.broadcastChanges();
    }

    private static boolean wearing(net.minecraft.world.entity.player.Player player, JuggernautSuits.Style style) {
        for (EquipmentSlot slot : ARMOR) {
            ItemStack stack = player.getItemBySlot(slot);
            if (!(stack.getItem() instanceof JuggernautSuits.Piece piece) || piece.style != style) return false;
        }
        return true;
    }

    private static void toggleAbility(ServerPlayer sp) {
        AbilityInstance instance = AbilityUtil.getInstance(sp, GammaPower.POWER_ID, "gamma_transform");
        if (instance == null) throw new IllegalStateException("gamma_transform ability instance missing");
        instance.keyPressed(sp, true);
        note("server.ability.keyPressed gamma_transform");
    }

    private static void removeRubies(ServerPlayer sp) {
        var inventory = sp.getInventory();
        boolean removed = false;
        for (int i = 0; i < inventory.items.size(); i++) {
            if (inventory.items.get(i).is(CrimsonRuby.ITEM.get())) {
                inventory.items.set(i, ItemStack.EMPTY);
                removed = true;
            }
        }
        for (int i = 0; i < inventory.offhand.size(); i++) {
            if (inventory.offhand.get(i).is(CrimsonRuby.ITEM.get())) {
                inventory.offhand.set(i, ItemStack.EMPTY);
                removed = true;
            }
        }
        inventory.setChanged();
        note("restrict.rubyRemoved=" + removed);
    }

    private static void restore(MinecraftServer server) {
        if (cleaned || !snapshotTaken) return;
        ServerPlayer sp = server.getPlayerList().getPlayer(playerId);
        if (sp == null) return;
        try {
            if (AbilityUtil.isEnabled(sp, GammaPower.POWER_ID, "gamma_transform")) toggleAbility(sp);
        } catch (Throwable failure) {
            note("cleanup.toggleError=" + failure);
        }
        for (int i = 0; i < savedItems.size(); i++) sp.getInventory().items.set(i, savedItems.get(i).copy());
        for (int i = 0; i < savedOffhand.size(); i++) sp.getInventory().offhand.set(i, savedOffhand.get(i).copy());
        for (int i = 0; i < ARMOR.length; i++) sp.setItemSlot(ARMOR[i], SAVED_ARMOR[i].copy());
        sp.getInventory().selected = savedSelected;
        sp.getInventory().setChanged();
        sp.containerMenu.broadcastChanges();
        sp.inventoryMenu.broadcastChanges();
        CrimsonRuby.syncPower(sp);
        cleaned = true;
        note("cleanup.restored=true gammaPowered=" + SuperpowerUtil.hasSuperpower(sp, GammaPower.POWER_ID));
    }

    private static void finish(Minecraft mc, String error) {
        if (done) return;
        done = true;
        recording = false;
        if (recordEndNanos == 0L && recordStartNanos != 0L) recordEndNanos = System.nanoTime();
        if (error != null) note("ERROR " + error);
        if (launched && !cleaned && snapshotTaken) {
            MinecraftServer server = mc.getSingleplayerServer();
            if (server != null) {
                CountDownLatch latch = new CountDownLatch(1);
                server.execute(() -> {
                    try {
                        restore(server);
                    } catch (Throwable failure) {
                        LogUtils.getLogger().error("Juggernaut QA restore failed", failure);
                        note("cleanup.error=" + failure);
                    } finally {
                        latch.countDown();
                    }
                });
                try {
                    latch.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }
        try {
            WRITER.shutdown();
            WRITER.awaitTermination(30, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        try {
            if (outDir == null) outDir = Path.of(OUTPUT);
            Files.createDirectories(outDir);
            Files.writeString(outDir.resolve("qa-result.txt"), report(error));
            Files.writeString(outDir.resolve("marks.txt"), String.join("\n", MARKS) + "\n");
        } catch (Exception failure) {
            LogUtils.getLogger().error("Juggernaut QA result write failed", failure);
        }
        if (launched) {
            mc.options.setCameraType(previousCamera);
            mc.options.pauseOnLostFocus = previousPause;
        }
        mc.stop();
    }

    private static String report(String error) {
        StringBuilder text = new StringBuilder();
        text.append("ok=").append(error == null).append('\n');
        text.append("world=").append(QA_WORLD).append('\n');
        text.append("frames=").append(frames).append('\n');
        long elapsedMs = recordStartNanos == 0L ? 0L
            : ((recordEndNanos == 0L ? System.nanoTime() : recordEndNanos) - recordStartNanos) / 1_000_000L;
        text.append("elapsedMs=").append(elapsedMs).append('\n');
        synchronized (NOTES) {
            for (String line : NOTES) text.append(line).append('\n');
        }
        return text.toString();
    }
}
