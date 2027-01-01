package dev.xgeneration.weapon;

import com.mojang.blaze3d.platform.InputConstants;
import dev.xgeneration.XGeneration;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.CameraType;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

/**
 * 武器自动实机验证（仅在 JVM 参数 {@code -Dxgeneration.weaponQA=true} 时启用）：
 * 自动创建超平坦创造世界，依次验证创造搜索、第一人称/第三人称渲染、乌兹全自动连射与换弹、
 * 霰弹枪单发齐射/泵动/逐发装填与打断，并保存截图与结果摘要到 {@code run/weapon-qa/}。
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class WeaponQa {
    private static final boolean ON = Boolean.getBoolean("xgeneration.weaponQA");
    private static final InputConstants.Key MOUSE_LEFT = InputConstants.Type.MOUSE.getOrCreate(0);
    private static final InputConstants.Key MOUSE_RIGHT = InputConstants.Type.MOUSE.getOrCreate(1);
    private static final InputConstants.Key KEY_R = InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_R);

    private static boolean launched;
    private static int stage;
    private static int stageTick;
    private static int uziSlot = -1;
    private static int shotgunSlot = -1;
    private static int ammoBefore;
    private static float rotBefore;
    private static int uziShots;
    private static float uziRotAfter;
    private static int shotgunAmmoAfterReload;
    private static int shotgunAmmoAfterInterrupt;
    private static int shotgunAmmoAfterRefill;
    private static boolean shotgunReloadActiveMid;
    private static boolean shotgunReloadCancelled;
    private static int uziReloadAmmo;
    private static final List<String> SUMMARY = new ArrayList<>();
    private static final StringBuilder SEARCH_LOG = new StringBuilder();

    private WeaponQa() {
    }

    private static void log(String message) {
        System.out.println("WEAPON_QA " + message);
        SUMMARY.add(message);
    }

    private static void shot(Minecraft mc, String name) {
        File dir = new File(mc.gameDirectory, "weapon-qa");
        dir.mkdirs();
        try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            image.writeToFile(new File(dir, name + ".png"));
            log("screenshot " + name + ".png");
        } catch (Exception failure) {
            log("screenshot failed " + name + ": " + failure);
        }
    }

    private static Object field(Object target, String name) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(target);
    }

    private static ServerPlayer serverPlayer(Minecraft mc) {
        if (mc.getSingleplayerServer() == null) return null;
        var players = mc.getSingleplayerServer().getPlayerList().getPlayers();
        return players.isEmpty() ? null : players.get(0);
    }

    private static int serverAmmo(Minecraft mc, boolean shotgun) {
        ServerPlayer sp = serverPlayer(mc);
        if (sp == null) return -999;
        ItemStack stack = sp.getMainHandItem();
        if (shotgun ? !stack.is(Shotgun.ITEM.get()) : !stack.is(Uzi.ITEM.get())) return -998;
        return shotgun ? Shotgun.ammo(stack) : Uzi.ammo(stack);
    }

    private static boolean serverReloading(Minecraft mc) {
        ServerPlayer sp = serverPlayer(mc);
        if (sp == null) return false;
        var tag = sp.getMainHandItem().getTag();
        return tag != null && tag.getLong("ReloadEnd") > sp.level().getGameTime();
    }

    private static void selectSlot(Minecraft mc, int slot) {
        if (slot < 0) return;
        mc.player.getInventory().selected = slot;
        mc.player.connection.send(new ServerboundSetCarriedItemPacket(slot));
    }

    private static int findSlot(Minecraft mc, net.minecraft.world.item.Item item) {
        for (int i = 0; i < 9; i++) {
            if (mc.player.getInventory().getItem(i).is(item)) return i;
        }
        return -1;
    }

    private static void runCreativeSearch(Minecraft mc, CreativeModeInventoryScreen screen) {
        try {
            Object searchBoxObj = field(screen, "searchBox");
            if (!(searchBoxObj instanceof EditBox searchBox)) {
                log("searchBox not found");
                return;
            }
            Field selectedTabField = CreativeModeInventoryScreen.class.getDeclaredField("selectedTab");
            selectedTabField.setAccessible(true);
            CreativeModeTab tab = (CreativeModeTab) selectedTabField.get(null);
            if (tab == null || !tab.hasSearchBar()) {
                screen.keyPressed(GLFW.GLFW_KEY_T, 0, 0);
                tab = (CreativeModeTab) selectedTabField.get(null);
            }
            log("creative search tab hasBar=" + (tab != null && tab.hasSearchBar()));
            Method refresh = CreativeModeInventoryScreen.class.getDeclaredMethod("refreshSearchResults");
            refresh.setAccessible(true);
            var menu = screen.getMenu();
            Field itemsField = menu.getClass().getDeclaredField("items");
            itemsField.setAccessible(true);
            for (String term : new String[]{"沙漠", "乌兹", "霰弹枪", "uzi", "shotgun", "desert eagle"}) {
                searchBox.setValue(term);
                refresh.invoke(screen);
                @SuppressWarnings("unchecked")
                List<ItemStack> items = (List<ItemStack>) itemsField.get(menu);
                List<String> names = new ArrayList<>();
                boolean uzi = false, shotgun = false, eagle = false;
                for (ItemStack stack : items) {
                    if (stack.isEmpty()) continue;
                    names.add(stack.getItem().toString().replace("xgeneration:", "") + "=" + stack.getHoverName().getString());
                    if (stack.is(Uzi.ITEM.get())) uzi = true;
                    if (stack.is(Shotgun.ITEM.get())) shotgun = true;
                    if (stack.is(DesertEagle.ITEM.get())) eagle = true;
                }
                String line = "search[" + term + "] count=" + names.size() + " uzi=" + uzi + " shotgun=" + shotgun
                    + " eagle=" + eagle + " names=" + names.subList(0, Math.min(8, names.size()));
                log(line);
                SEARCH_LOG.append(line).append('\n');
            }
            searchBox.setValue("乌兹");
            refresh.invoke(screen);
        } catch (Exception failure) {
            log("creative search check failed: " + failure);
            failure.printStackTrace();
        }
    }

    private static void writeSummary(Minecraft mc) {
        File dir = new File(mc.gameDirectory, "weapon-qa");
        dir.mkdirs();
        try {
            Files.write(Path.of(dir.getAbsolutePath(), "summary.txt"), SUMMARY);
            Files.write(Path.of(dir.getAbsolutePath(), "search.txt"), SEARCH_LOG.toString().getBytes());
        } catch (Exception failure) {
            System.out.println("WEAPON_QA summary write failed " + failure);
        }
    }

    @SubscribeEvent
    public static void onTick(TickEvent.ClientTickEvent event) {
        if (!ON || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        if (!launched) {
            if (mc.screen instanceof TitleScreen) {
                launched = true;
                mc.options.pauseOnLostFocus = false;
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                String name = "WeaponQA-" + UUID.randomUUID();
                GameRules rules = new GameRules();
                rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
                mc.createWorldOpenFlows().createFreshLevel(name,
                    new LevelSettings(name, GameType.CREATIVE, false, Difficulty.PEACEFUL, true, rules, WorldDataConfiguration.DEFAULT),
                    new WorldOptions(446L, false, false),
                    r -> r.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT).value().createWorldDimensions());
                stage = 1;
                stageTick = 0;
            }
            return;
        }
        if (mc.player == null || mc.level == null) return;
        if (!mc.isWindowActive()) mc.setWindowActive(true);
        stageTick++;

        switch (stage) {
            case 1 -> {
                if (stageTick < 70 || serverPlayer(mc) == null) return;
                ServerPlayer sp = serverPlayer(mc);
                log("world ready player=" + mc.player.getName().getString() + " gameMode=" + sp.gameMode.getGameModeForPlayer());
                ItemStack uziStack = new ItemStack(Uzi.ITEM.get());
                ItemStack shotgunStack = new ItemStack(Shotgun.ITEM.get());
                ItemStack eagleStack = new ItemStack(DesertEagle.ITEM.get());
                sp.getInventory().add(uziStack);
                sp.getInventory().add(shotgunStack);
                sp.getInventory().add(eagleStack);
                sp.getInventory().setChanged();
                sp.inventoryMenu.broadcastChanges();
                log("given uzi/shotgun/desert_eagle to server inventory");
                stage = 2;
                stageTick = 0;
            }
            case 2 -> {
                if (stageTick < 15) return;
                uziSlot = findSlot(mc, Uzi.ITEM.get());
                shotgunSlot = findSlot(mc, Shotgun.ITEM.get());
                log("client slots uzi=" + uziSlot + " shotgun=" + shotgunSlot
                    + " uziName=" + new ItemStack(Uzi.ITEM.get()).getHoverName().getString()
                    + " shotgunName=" + new ItemStack(Shotgun.ITEM.get()).getHoverName().getString()
                    + " eagleName=" + new ItemStack(DesertEagle.ITEM.get()).getHoverName().getString());
                var registry = mc.level.registryAccess().registryOrThrow(Registries.CREATIVE_MODE_TAB);
                CreativeModeTab mainTab = registry.get(XGeneration.id("main"));
                if (mainTab != null) {
                    var items = mainTab.getDisplayItems();
                    boolean u = items.stream().anyMatch(s -> s.is(Uzi.ITEM.get()));
                    boolean sh = items.stream().anyMatch(s -> s.is(Shotgun.ITEM.get()));
                    boolean de = items.stream().anyMatch(s -> s.is(DesertEagle.ITEM.get()));
                    log("main tab size=" + items.size() + " uzi=" + u + " shotgun=" + sh + " eagle=" + de);
                } else {
                    log("main tab missing in registry");
                }
                var searchItems = CreativeModeTabs.searchTab().getDisplayItems();
                log("searchTab items=" + searchItems.size()
                    + " uzi=" + searchItems.stream().anyMatch(s -> s.is(Uzi.ITEM.get()))
                    + " shotgun=" + searchItems.stream().anyMatch(s -> s.is(Shotgun.ITEM.get()))
                    + " eagle=" + searchItems.stream().anyMatch(s -> s.is(DesertEagle.ITEM.get())));
                CreativeModeInventoryScreen screen = new CreativeModeInventoryScreen(
                    mc.player, mc.player.connection.enabledFeatures(), true);
                mc.setScreen(screen);
                stage = 3;
                stageTick = 0;
            }
            case 3 -> {
                if (stageTick == 2) {
                    if (mc.screen instanceof CreativeModeInventoryScreen screen) {
                        runCreativeSearch(mc, screen);
                    } else {
                        log("creative screen not open");
                    }
                }
                if (stageTick == 12) shot(mc, "creative-search-uzi");
                if (stageTick == 14) {
                    try {
                        if (mc.screen instanceof CreativeModeInventoryScreen screen) {
                            Object box = field(screen, "searchBox");
                            if (box instanceof EditBox editBox) {
                                editBox.setValue("沙漠");
                                Method refresh = CreativeModeInventoryScreen.class.getDeclaredMethod("refreshSearchResults");
                                refresh.setAccessible(true);
                                refresh.invoke(screen);
                            }
                        }
                    } catch (Exception failure) {
                        log("desert search screenshot setup failed " + failure);
                    }
                }
                if (stageTick == 22) shot(mc, "creative-search-desert");
                if (stageTick == 28) {
                    mc.setScreen(null);
                    stage = 4;
                    stageTick = 0;
                }
            }
            case 4 -> {
                if (stageTick == 1) selectSlot(mc, uziSlot);
                if (stageTick == 28) {
                    log("uzi held slot=" + mc.player.getInventory().selected + " main=" + mc.player.getMainHandItem().getItem());
                    shot(mc, "uzi-hip");
                }
                if (stageTick == 34) {
                    stage = 5;
                    stageTick = 0;
                }
            }
            case 5 -> {
                if (stageTick == 1) KeyMapping.set(MOUSE_RIGHT, true);
                if (stageTick == 32) shot(mc, "uzi-ads");
                if (stageTick == 36) {
                    KeyMapping.set(MOUSE_RIGHT, false);
                    stage = 6;
                    stageTick = 0;
                }
            }
            case 6 -> {
                if (stageTick == 1) {
                    ammoBefore = serverAmmo(mc, false);
                    rotBefore = mc.player.getXRot();
                    log("uzi burst start ammo=" + ammoBefore + " rot=" + rotBefore);
                    KeyMapping.set(MOUSE_LEFT, true);
                }
                if (stageTick == 9) shot(mc, "uzi-firing");
                if (stageTick == 34) KeyMapping.set(MOUSE_LEFT, false);
                if (stageTick == 42) {
                    int after = serverAmmo(mc, false);
                    uziShots = ammoBefore - after;
                    uziRotAfter = mc.player.getXRot();
                    log("uzi burst end ammo=" + after + " shots=" + uziShots + " rot=" + uziRotAfter);
                    shot(mc, "uzi-after-burst");
                    stage = 7;
                    stageTick = 0;
                }
            }
            case 7 -> {
                if (stageTick == 1) KeyMapping.click(KEY_R);
                if (stageTick == 13) shot(mc, "uzi-reload-magout");
                if (stageTick == 36) shot(mc, "uzi-reload-rack");
                if (stageTick == 58) {
                    uziReloadAmmo = serverAmmo(mc, false);
                    log("uzi reload complete ammo=" + uziReloadAmmo + " reloading=" + serverReloading(mc));
                    stage = 8;
                    stageTick = 0;
                }
            }
            case 8 -> {
                if (stageTick == 1) selectSlot(mc, shotgunSlot);
                if (stageTick == 28) {
                    log("shotgun held slot=" + mc.player.getInventory().selected + " main=" + mc.player.getMainHandItem().getItem());
                    shot(mc, "shotgun-hip");
                }
                if (stageTick == 34) {
                    stage = 9;
                    stageTick = 0;
                }
            }
            case 9 -> {
                if (stageTick == 1) KeyMapping.set(MOUSE_RIGHT, true);
                if (stageTick == 32) shot(mc, "shotgun-ads");
                if (stageTick == 36) {
                    KeyMapping.set(MOUSE_RIGHT, false);
                    stage = 10;
                    stageTick = 0;
                }
            }
            case 10 -> {
                if (stageTick == 1) {
                    ammoBefore = serverAmmo(mc, true);
                    rotBefore = mc.player.getXRot();
                    log("shotgun fire start ammo=" + ammoBefore + " rot=" + rotBefore);
                    KeyMapping.click(MOUSE_LEFT);
                }
                if (stageTick == 4) shot(mc, "shotgun-fire");
                if (stageTick == 9) shot(mc, "shotgun-pump");
                if (stageTick == 36) {
                    int after = serverAmmo(mc, true);
                    log("shotgun fire end ammo=" + after + " rot=" + mc.player.getXRot()
                        + " serverReloading=" + serverReloading(mc));
                    stage = 11;
                    stageTick = 0;
                }
            }
            case 11 -> {
                if (stageTick == 1) KeyMapping.click(MOUSE_LEFT);
                if (stageTick == 27) KeyMapping.click(MOUSE_LEFT);
                if (stageTick == 22) shot(mc, "shotgun-pump2");
                if (stageTick == 62) {
                    log("shotgun after two more shots ammo=" + serverAmmo(mc, true));
                    stage = 12;
                    stageTick = 0;
                }
            }
            case 12 -> {
                if (stageTick == 1) KeyMapping.click(KEY_R);
                if (stageTick == 8) shot(mc, "shotgun-reload");
                if (stageTick == 16) {
                    int ammo = serverAmmo(mc, true);
                    boolean reloading = serverReloading(mc);
                    shotgunReloadActiveMid = reloading;
                    log("shotgun mid-reload ammo=" + ammo + " reloading=" + reloading);
                    KeyMapping.click(MOUSE_LEFT);
                }
                if (stageTick == 23) {
                    int ammo = serverAmmo(mc, true);
                    boolean reloading = serverReloading(mc);
                    shotgunReloadCancelled = !reloading;
                    shotgunAmmoAfterInterrupt = ammo;
                    log("shotgun after interrupt ammo=" + ammo + " reloading=" + reloading);
                    stage = 13;
                    stageTick = 0;
                }
            }
            case 13 -> {
                if (stageTick == 4) KeyMapping.click(KEY_R);
                if (stageTick == 22) shot(mc, "shotgun-reload-cycle2");
                if (stageTick == 72) {
                    shotgunAmmoAfterRefill = serverAmmo(mc, true);
                    shotgunAmmoAfterReload = shotgunAmmoAfterRefill;
                    log("shotgun refill complete ammo=" + shotgunAmmoAfterRefill + " reloading=" + serverReloading(mc));
                    stage = 14;
                    stageTick = 0;
                }
            }
            case 14 -> {
                if (stageTick == 1) {
                    mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                    selectSlot(mc, uziSlot);
                }
                if (stageTick == 22) shot(mc, "uzi-third-person");
                if (stageTick == 24) selectSlot(mc, shotgunSlot);
                if (stageTick == 44) shot(mc, "shotgun-third-person");
                if (stageTick == 48) {
                    mc.options.setCameraType(CameraType.FIRST_PERSON);
                    mc.setScreen(new InventoryScreen(mc.player));
                }
                if (stageTick == 60) shot(mc, "inventory");
                if (stageTick == 66) {
                    mc.setScreen(null);
                    stage = 15;
                    stageTick = 0;
                }
            }
            case 15 -> {
                if (stageTick == 2) {
                    log("RESULT uziShots=" + uziShots + " uziRotAfter=" + uziRotAfter + " uziReloadAmmo=" + uziReloadAmmo
                        + " shotgunReloadMid=" + shotgunReloadActiveMid + " shotgunInterruptAmmo=" + shotgunAmmoAfterInterrupt
                        + " shotgunCancelled=" + shotgunReloadCancelled + " shotgunRefillAmmo=" + shotgunAmmoAfterRefill);
                    writeSummary(mc);
                    log("QA done, stopping client");
                }
                if (stageTick == 30) mc.stop();
                if (stageTick == 260) {
                    System.out.println("WEAPON_QA stop timed out, halting");
                    Runtime.getRuntime().halt(0);
                }
            }
            default -> {
            }
        }
    }
}
