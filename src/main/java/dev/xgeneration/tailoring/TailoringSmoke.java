package dev.xgeneration.tailoring;

import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ServerboundContainerButtonClickPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.io.File;
import java.util.List;
import java.util.UUID;

/** Disposable integrated survival test; enable only with -PtailoringQA. */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class TailoringSmoke {
    private static final boolean ON = Boolean.getBoolean("xgeneration.tailoringQA");
    private static final int ROSTER_INDEX = 0;
    private static volatile BlockPos table;
    private static volatile int craftContainer = -1;
    private static volatile boolean shot, done;
    private static int serverTicks;
    private static boolean prepared;

    private TailoringSmoke() {}

    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
    public static final class Client {
        private static boolean created, clicked, sent;
        private static int ticks, screenTicks;
        private static long started;

        @SubscribeEvent
        public static void tick(TickEvent.ClientTickEvent event) {
            if (!ON || event.phase != TickEvent.Phase.END) return;
            Minecraft mc = Minecraft.getInstance();
            if (!created && mc.screen instanceof TitleScreen) {
                created = true;
                started = System.nanoTime();
                String name = "TailoringQA-" + UUID.randomUUID();
                mc.createWorldOpenFlows().createFreshLevel(name,
                    new LevelSettings(name, GameType.SURVIVAL, false, Difficulty.NORMAL, true,
                        new GameRules(), WorldDataConfiguration.DEFAULT),
                    new WorldOptions(1L, false, false),
                    r -> r.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT)
                        .value().createWorldDimensions());
            }
            if (done) {
                mc.stop();
                return;
            }
            if (created && System.nanoTime() - started > 180_000_000_000L) {
                check("fresh_world_and_client_server_completion", false);
            }
            if (mc.player == null || mc.level == null || mc.gameMode == null) return;
            BlockPos pos = table;
            if (!clicked && pos != null && mc.screen == null &&
                mc.level.getBlockState(pos).is(TailoringTable.BLOCK.get()) && ++ticks >= 8) {
                clicked = true;
                mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, new BlockHitResult(
                    Vec3.atCenterOf(pos).add(0.0, 0.0, -0.5), Direction.NORTH, pos, false));
            }
            if (mc.screen instanceof WardrobeScreen wardrobe && ++screenTicks == 8) {
                check("right_click_opens_wardrobe_screen", true);
                File out = new File(mc.gameDirectory, "screenshots/tailoring-wardrobe.png");
                if (!out.getParentFile().isDirectory() && !out.getParentFile().mkdirs()) {
                    throw new IllegalStateException("Cannot create QA screenshot directory: " + out.getParentFile());
                }
                try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
                    image.writeToFile(out);
                    check("wardrobe_screenshot", out.isFile() && out.length() > 0);
                } catch (Exception ex) {
                    throw new IllegalStateException("Cannot capture tailoring wardrobe QA screenshot", ex);
                }
                check("wheel_targets_next_outfit",
                    wardrobe.mouseScrolled(wardrobe.width / 2.0, wardrobe.height / 2.0, -1) && wardrobe.currentOutfit() == 1);
            }
            if (mc.screen instanceof WardrobeScreen wardrobe && screenTicks == 10) {
                check("carousel_moves_instead_of_snapping", wardrobe.carouselPosition() > 0 && wardrobe.carouselPosition() < 1.25);
            }
            if (mc.screen instanceof WardrobeScreen wardrobe && screenTicks == 34) {
                check("wheel_arrives_on_next_outfit", Math.abs(wardrobe.carouselPosition() - 1) < .08);
                capture(mc, "tailoring-wardrobe-next.png");
                wardrobe.mouseScrolled(wardrobe.width / 2.0, wardrobe.height / 2.0, 1);
                check("wheel_can_return_to_previous_outfit", wardrobe.currentOutfit() == ROSTER_INDEX);
                shot = true;
            }
            if (!sent && craftContainer >= 0 && mc.screen instanceof WardrobeScreen &&
                mc.player.containerMenu.containerId == craftContainer) {
                sent = true;
                mc.player.connection.send(new ServerboundContainerButtonClickPacket(craftContainer, ROSTER_INDEX));
            }
        }
        private static void capture(Minecraft mc, String name) {
            File file = new File(mc.gameDirectory, "screenshots/" + name);
            try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
                image.writeToFile(file);
            } catch (Exception ex) {
                throw new IllegalStateException("Cannot capture " + name, ex);
            }
        }
    }

    @SubscribeEvent
    public static void tick(TickEvent.ServerTickEvent event) {
        if (!ON || event.phase != TickEvent.Phase.END || done || !event.getServer().isSingleplayer()) return;
        var players = event.getServer().getPlayerList().getPlayers();
        if (players.size() != 1) return;
        ServerPlayer player = players.get(0);
        var level = player.serverLevel();
        int ticks = ++serverTicks;
        if (ticks == 30) {
            level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, event.getServer());
            check("survival_mode", player.gameMode.getGameModeForPlayer() == GameType.SURVIVAL);
            BlockPos pos = player.blockPosition().offset(0, 0, 2);
            check("table_block_placed", level.setBlockAndUpdate(pos, TailoringTable.BLOCK.get().defaultBlockState()));
            table = pos;
        }
        if (ticks <= 30) return;
        if (ticks > 600) check("wardrobe_open_and_craft_timeout", false);
        AbstractContainerMenu menu = player.containerMenu;
        if (!shot || menu == player.inventoryMenu || menu.getType() != TailoringTable.MENU.get()) return;
        var entry = TailoringCatalog.entries().get(ROSTER_INDEX);
        List<Item> pieces = entry.pieces().stream().map(ItemStack::getItem).toList();
        if (!prepared) {
            check("eighteen_outfits_available", TailoringCatalog.entries().size() == 18);
            check("catalogue_complete_distinct_set", pieces.size() == 4 && pieces.stream().distinct().count() == 4);
            check("initial_inventory_has_no_set_pieces", pieces.stream().allMatch(piece -> count(player, piece) == 0));
            check("empty_materials_rejected",
                !menu.clickMenuButton(player, ROSTER_INDEX) &&
                    pieces.stream().allMatch(piece -> count(player, piece) == 0));
            menu.getSlot(0).set(new ItemStack(TailoringTable.CLOTH.get(), entry.cloth() + 2));
            check("missing_pigment_rejected_without_charging_cloth",
                !menu.clickMenuButton(player, ROSTER_INDEX) &&
                    menu.getSlot(0).getItem().getCount() == entry.cloth() + 2 &&
                    pieces.stream().allMatch(piece -> count(player, piece) == 0));
            menu.getSlot(1).set(new ItemStack(TailoringTable.PIGMENT.get(), entry.pigment() + 3));
            var original = new java.util.ArrayList<ItemStack>(36);
            for (int i = 0; i < 36; i++) {
                original.add(player.getInventory().getItem(i).copy());
                player.getInventory().setItem(i, new ItemStack(net.minecraft.world.item.Items.STICK, 64));
            }
            check("full_inventory_rejected_without_material_loss",
                !menu.clickMenuButton(player, ROSTER_INDEX) &&
                    menu.getSlot(0).getItem().getCount() == entry.cloth() + 2 &&
                    menu.getSlot(1).getItem().getCount() == entry.pigment() + 3);
            for (int i = 0; i < 36; i++) player.getInventory().setItem(i, original.get(i));
            menu.broadcastChanges();
            prepared = true;
            craftContainer = menu.containerId;
            return;
        }
        if (pieces.stream().noneMatch(piece -> count(player, piece) > 0)) return;
        check("survival_crafts_exactly_one_complete_set_via_packet",
            pieces.stream().allMatch(piece -> count(player, piece) == 1));
        check("survival_cost_matches_catalogue",
            menu.getSlot(0).getItem().is(TailoringTable.CLOTH.get()) &&
            menu.getSlot(0).getItem().getCount() == 2 &&
            menu.getSlot(1).getItem().is(TailoringTable.PIGMENT.get()) &&
            menu.getSlot(1).getItem().getCount() == 3);
        player.closeContainer();
        check("closing_returns_leftover_materials",
            count(player, TailoringTable.CLOTH.get()) == 2 && count(player, TailoringTable.PIGMENT.get()) == 3);
        System.out.println("TAILORING_QA_DONE " + entry.key());
        done = true;
    }

    private static int count(ServerPlayer player, Item item) {
        return player.getInventory().countItem(item);
    }

    private static void check(String name, boolean ok) {
        System.out.println("TAILORING_QA " + name + "=" + (ok ? "PASS" : "FAIL"));
        if (!ok) throw new IllegalStateException("Tailoring QA failed: " + name);
    }
}
