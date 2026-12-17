package dev.xgeneration.magik;

import dev.xgeneration.XGeneration;
import java.util.UUID;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.power.SuperpowerUtil;

/** Integrated-client test only. Enable with -Dxgeneration.magikEchoQA=true on the game JVM. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class MagikEchoSmoke {
    private static final boolean ON = Boolean.getBoolean("xgeneration.magikEchoQA");
    private static final double Y = -60, Z = .5, FIRST_X = .5, SECOND_X = 12.5, THIRD_X = 24.5,
        COMBO_X = 36.5, FOURTH_X = 48.5;
    private static final float FULL = 250f, EPS = .025f;
    private static int clock, passes, failures, greatEvents, longEvents, comboEvents;
    private static double emptyDashStart;
    private static long greatCastAt = -1, greatEchoAt = -1, longCastAt = -1, longEchoAt = -1,
        comboCastAt = -1, comboEchoAt = -1;
    private static float greatAfterAttack = FULL, greatAfterEcho = FULL;
    private static float longAfterAttack = FULL, longAfterEcho = FULL;
    private static float comboAfterAttack = FULL, comboAfterEcho = FULL;
    private static Husk greatTarget, greatBehind, greatDecoy, longTarget, longSide, longDecoy,
        comboTarget, comboSide, comboDecoy;
    private static boolean opening;
    private static volatile boolean completed;

    private MagikEchoSmoke() {}

    private static void expect(String name, boolean condition) {
        if (condition) passes++; else failures++;
        System.out.println("MAGIK_ECHO " + name + "=" + (condition ? "PASS" : "FAIL"));
    }

    private static void face(ServerPlayer player, double x, float yaw) {
        player.connection.teleport(x, Y, Z, yaw, 0);
        player.setYRot(yaw);
        player.setXRot(0);
        player.setYHeadRot(yaw);
    }

    private static Husk dummy(ServerPlayer player, double x, double z) {
        var level = player.serverLevel();
        Husk mob = EntityType.HUSK.create(level);
        if (mob == null) throw new IllegalStateException("Echo QA could not create its training target");
        mob.setNoAi(true);
        mob.setSilent(true);
        mob.setNoGravity(true);
        mob.setPersistenceRequired();
        mob.getAttribute(Attributes.MAX_HEALTH).setBaseValue(FULL);
        mob.getAttribute(Attributes.ARMOR).setBaseValue(0);
        mob.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        var toughness = mob.getAttribute(Attributes.ARMOR_TOUGHNESS);
        if (toughness != null) toughness.setBaseValue(0);
        mob.setHealth(FULL);
        mob.moveTo(x, Y, z, 0, 0);
        if (!level.addFreshEntity(mob)) throw new IllegalStateException("Echo QA target failed to join");
        return mob;
    }

    private static boolean near(float a, float b) {
        return Math.abs(a - b) < EPS;
    }

    private static boolean untouched(Husk target) {
        return target != null && target.isAlive() && near(target.getHealth(), FULL);
    }

    @SubscribeEvent
    public static void client(TickEvent.ClientTickEvent event) {
        if (!ON || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        mc.options.pauseOnLostFocus = false;
        if (!opening && mc.screen instanceof TitleScreen) {
            opening = true;
            mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            String name = "MagikEchoQA-" + UUID.randomUUID();
            mc.createWorldOpenFlows().createFreshLevel(name,
                new LevelSettings(name, GameType.SURVIVAL, false, Difficulty.NORMAL, true,
                    new GameRules(), WorldDataConfiguration.DEFAULT),
                new WorldOptions(4191L, false, false),
                context -> context.registryOrThrow(Registries.WORLD_PRESET)
                    .getHolderOrThrow(WorldPresets.FLAT).value().createWorldDimensions());
        }
        if (completed) mc.stop();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void observeDamage(LivingDamageEvent event) {
        if (!ON || event.getAmount() <= 0 || event.getEntity().level().isClientSide) return;
        long tick = event.getEntity().level().getGameTime();
        if (event.getEntity() == greatTarget && ++greatEvents == 2) greatEchoAt = tick;
        if (event.getEntity() == longTarget && ++longEvents == 2) longEchoAt = tick;
        if (event.getEntity() == comboTarget && ++comboEvents == 2) comboEchoAt = tick;
    }

    @SubscribeEvent
    public static void server(TickEvent.ServerTickEvent event) {
        if (!ON || completed || event.phase != TickEvent.Phase.END) return;
        var players = event.getServer().getPlayerList().getPlayers();
        if (players.isEmpty()) return;
        ServerPlayer player = players.get(0);
        int t = ++clock;
        if (t == 5) {
            player.serverLevel().getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING)
                .set(false, event.getServer());
            face(player, FIRST_X, 0);
            SuperpowerUtil.addSuperpower(player, Magik.ID);
            expect("power_available", Magik.powered(player));
            expect("equip_great", Magik.cast(player, 0) && Magik.sword(player.getMainHandItem()) == 1);
            expect("empty_history_rejected", !Magik.cast(player, 4));
        }
        if (t == 24) {
            greatTarget = dummy(player, FIRST_X, Z + 2.4);
            greatBehind = dummy(player, FIRST_X, Z - 2.4);
            greatDecoy = dummy(player, SECOND_X, Z - 2.4);
        }
        if (t == 26) Magik.input(player, Magik.LEFT);
        if (t == 38) {
            greatAfterAttack = greatTarget.getHealth();
            expect("great_attack_once", greatEvents == 1 && near(FULL - greatAfterAttack, 13f));
            expect("great_behind_untouched_on_attack", untouched(greatBehind));
        }
        if (t == 43) {
            greatCastAt = player.serverLevel().getGameTime();
            expect("great_echo_cast_no_history_did_not_burn_cooldown", Magik.cast(player, 4));
        }
        if (t == 44) expect("great_duplicate_cast_rejected", !Magik.cast(player, 4));
        if (t == 45) {
            face(player, SECOND_X, 180);
            expect("switch_to_long_before_great_echo", Magik.cast(player, 0)
                && Magik.sword(player.getMainHandItem()) == 2);
        }
        if (t == 50) greatTarget.invulnerableTime = 0;
        if (t == 52) expect("great_does_not_impact_early",
            greatEvents == 1 && near(greatTarget.getHealth(), greatAfterAttack));
        if (t == 56) {
            greatAfterEcho = greatTarget.getHealth();
            expect("great_exact_10t_and_once", greatEchoAt == greatCastAt + 10 && greatEvents == 2);
            expect("great_original_spot_60_percent_damage", near(greatAfterAttack - greatAfterEcho, 7.8f));
            expect("great_forward_snapshot_behind_untouched", untouched(greatBehind));
            expect("great_current_player_decoy_untouched", untouched(greatDecoy));
            System.out.println("MAGIK_ECHO great_ticks cast=" + greatCastAt + " impact=" + greatEchoAt
                + " attackHP=" + greatAfterAttack + " replayHP=" + greatAfterEcho);
        }
        if (t == 213) {
            expect("great_not_repeated_past_cooldown",
                greatEvents == 2 && near(greatTarget.getHealth(), greatAfterEcho));
            expect("great_history_consumed_no_self_record", !Magik.cast(player, 4));
        }
        if (t == 230) {
            face(player, SECOND_X, 0);
            longTarget = dummy(player, SECOND_X, Z + 2.4);
            longSide = dummy(player, SECOND_X + 1.45, Z + 2.1);
            longDecoy = dummy(player, THIRD_X, Z - 2.4);
        }
        if (t == 236) Magik.input(player, Magik.LEFT);
        if (t == 243) {
            longAfterAttack = longTarget.getHealth();
            expect("long_attack_once", longEvents == 1 && near(FULL - longAfterAttack, 5f));
            expect("long_side_untouched_on_attack", untouched(longSide));
        }
        if (t == 246) {
            longCastAt = player.serverLevel().getGameTime();
            expect("long_echo_cast_after_cooldown", Magik.cast(player, 4));
        }
        if (t == 247) {
            face(player, THIRD_X, 180);
            expect("sheathe_before_long_echo", Magik.cast(player, 0)
                && Magik.sword(player.getMainHandItem()) == 0);
        }
        if (t == 252) longTarget.invulnerableTime = 0;
        if (t == 255) expect("long_does_not_impact_early",
            longEvents == 1 && near(longTarget.getHealth(), longAfterAttack));
        if (t == 259) {
            longAfterEcho = longTarget.getHealth();
            expect("long_exact_10t_and_once", longEchoAt == longCastAt + 10 && longEvents == 2);
            expect("long_original_spot_60_percent_damage", near(longAfterAttack - longAfterEcho, 3f));
            expect("long_replay_remains_single_target", untouched(longSide));
            expect("long_current_player_decoy_untouched", untouched(longDecoy));
            System.out.println("MAGIK_ECHO long_ticks cast=" + longCastAt + " impact=" + longEchoAt
                + " attackHP=" + longAfterAttack + " replayHP=" + longAfterEcho);
        }
        if (t == 415) {
            expect("long_not_repeated_past_cooldown",
                longEvents == 2 && near(longTarget.getHealth(), longAfterEcho));
            expect("long_history_consumed_no_self_record", !Magik.cast(player, 4));
        }
        if (t == 418) expect("reequip_great_for_dash_test", Magik.cast(player, 0)
            && Magik.sword(player.getMainHandItem()) == 1);
        if (t == 420) expect("reequip_long_for_dash_test", Magik.cast(player, 0)
            && Magik.sword(player.getMainHandItem()) == 2);
        if (t == 425) {
            face(player, THIRD_X, 0);
            emptyDashStart = player.getZ();
        }
        if (t == 428) Magik.input(player, Magik.CHARGE);
        if (t == 429) Magik.input(player, Magik.RELEASE);
        if (t == 434) {
            expect("targetless_dash_actually_moved", player.getZ() > emptyDashStart + 2.0);
            expect("targetless_dash_records_no_echo", !Magik.cast(player, 4));
        }
        if (t == 440) {
            face(player, COMBO_X, 0);
            comboTarget = dummy(player, COMBO_X, Z + 2.4);
            comboSide = dummy(player, COMBO_X + 1.45, Z + 2.1);
            comboDecoy = dummy(player, FOURTH_X, Z - 2.4);
        }
        if (t == 447) Magik.input(player, Magik.CHARGE);
        if (t == 448) Magik.input(player, Magik.RELEASE);
        if (t == 450) {
            comboAfterAttack = comboTarget.getHealth();
            expect("combo_first_slash_only_before_replay",
                comboEvents == 1 && near(FULL - comboAfterAttack, 1.5f));
            expect("combo_dash_actually_reached_target", player.distanceTo(comboTarget) < 1.8);
            comboCastAt = player.serverLevel().getGameTime();
            expect("combo_echo_cast_after_first_slash", Magik.cast(player, 4));
            // Cancel the rest of the original combo before its second hit, then move away.
            expect("combo_sheathed_before_further_hits", Magik.cast(player, 0)
                && Magik.sword(player.getMainHandItem()) == 0);
            face(player, FOURTH_X, 180);
        }
        if (t == 456) comboTarget.invulnerableTime = 0;
        if (t == 459) expect("combo_does_not_impact_early",
            comboEvents == 1 && near(comboTarget.getHealth(), comboAfterAttack));
        if (t == 463) {
            comboAfterEcho = comboTarget.getHealth();
            expect("combo_replays_exactly_one_slash_at_10t",
                comboEchoAt == comboCastAt + 10 && comboEvents == 2);
            expect("combo_echo_is_60_percent_ordinary_hit_no_true_damage",
                near(comboAfterAttack - comboAfterEcho, .9f));
            expect("combo_replay_side_and_current_decoys_untouched",
                untouched(comboSide) && untouched(comboDecoy));
            System.out.println("MAGIK_ECHO combo_ticks cast=" + comboCastAt + " impact=" + comboEchoAt
                + " attackHP=" + comboAfterAttack + " replayHP=" + comboAfterEcho);
        }
        if (t == 622) {
            expect("combo_not_repeated_past_cooldown",
                comboEvents == 2 && near(comboTarget.getHealth(), comboAfterEcho));
            expect("combo_history_consumed_no_self_record", !Magik.cast(player, 4));
            System.out.println("MAGIK_ECHO_DONE " + passes + "/" + (passes + failures)
                + " failures=" + failures);
            completed = true;
        }
    }
}
