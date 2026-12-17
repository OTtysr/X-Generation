package dev.xgeneration.magik;

import dev.xgeneration.XGeneration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.CameraType;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.effect.MobEffects;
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
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.MovementInputUpdateEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.power.SuperpowerUtil;

/** Forge integrated-client smoke test only. Enable with xgeneration.magikEchoBuffQA=true. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class MagikEchoBuffSmoke {
    private static final boolean ON = Boolean.getBoolean("xgeneration.magikEchoBuffQA");
    private static final float HP = 250f;
    private static final double Y = -60, Z = .5;
    private static final List<Trial> trials = new ArrayList<>();
    private static Trial great, charged, combo, formGreat, formAgain, formCombo, expired;
    private static int clock, passes, fails;
    private static boolean opening;
    private static volatile boolean complete;

    private static final class Trial {
        private final String name;
        private final Husk target, side;
        private int hits;
        private long hitAt = -1, castAt = -1, replayAt = -1;
        private float afterHit = HP, afterReplay = HP;

        private Trial(String name, Husk target, Husk side) {
            this.name = name;
            this.target = target;
            this.side = side;
        }
    }

    private MagikEchoBuffSmoke() {}

    private static void check(String key, boolean ok) {
        if (ok) passes++; else fails++;
        System.out.println("MAGIK_ECHO_BUFF " + key + "=" + (ok ? "PASS" : "FAIL"));
    }

    private static boolean near(float actual, float expected) {
        return Math.abs(actual - expected) < .047f;
    }

    private static boolean equip(ServerPlayer p, int wanted) {
        for (int i = 0; i < 3 && Magik.sword(p.getMainHandItem()) != wanted; i++) {
            if (!Magik.cast(p, 0)) break;
        }
        return Magik.sword(p.getMainHandItem()) == wanted;
    }

    private static void stand(ServerPlayer p, double x) {
        p.connection.teleport(x, Y, Z, 0, 0);
        p.setYRot(0);
        p.setYHeadRot(0);
        p.setXRot(0);
    }

    private static Husk dummy(ServerPlayer p, double x, double z) {
        Husk target = EntityType.HUSK.create(p.serverLevel());
        if (target == null) throw new IllegalStateException("Echo buff test could not create target");
        target.setNoAi(true);
        target.setNoGravity(true);
        target.setSilent(true);
        target.setPersistenceRequired();
        target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(HP);
        target.getAttribute(Attributes.ARMOR).setBaseValue(0);
        target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        var toughness = target.getAttribute(Attributes.ARMOR_TOUGHNESS);
        if (toughness != null) toughness.setBaseValue(0);
        target.setHealth(HP);
        target.moveTo(x, Y, z, 0, 0);
        if (!p.serverLevel().addFreshEntity(target)) throw new IllegalStateException("Echo buff target failed to join");
        return target;
    }

    private static Trial setup(ServerPlayer p, String name, int sword, double x, boolean hasSide) {
        stand(p, x);
        check(name + "_equipped", equip(p, sword));
        Trial trial = new Trial(name, dummy(p, x, Z + 2.4), hasSide ? dummy(p, x + 1.45, Z + 2.1) : null);
        trials.add(trial);
        return trial;
    }

    private static void ordinary(Trial trial, float amount) {
        trial.afterHit = trial.target.getHealth();
        check(trial.name + "_original_one_hit", trial.hits == 1 && near(HP - trial.afterHit, amount));
        check(trial.name + "_original_no_slow", !trial.target.hasEffect(MobEffects.MOVEMENT_SLOWDOWN));
    }

    private static void cast(ServerPlayer p, Trial trial) {
        trial.castAt = p.serverLevel().getGameTime();
        check(trial.name + "_echo_cast", Magik.cast(p, 4));
    }

    private static void replay(Trial trial, float expected, boolean proveSlow) {
        trial.afterReplay = trial.target.getHealth();
        check(trial.name + "_exact_10t_one_replay",
            trial.castAt >= 0 && trial.replayAt == trial.castAt + 10 && trial.hits == 2);
        check(trial.name + "_echo_damage", near(trial.afterHit - trial.afterReplay, expected));
        if (trial.side != null) check(trial.name + "_single_target", near(trial.side.getHealth(), HP));
        if (proveSlow) {
            var slow = trial.target.getEffect(MobEffects.MOVEMENT_SLOWDOWN);
            check(trial.name + "_slow_ii_about_30t",
                slow != null && slow.getAmplifier() == 1 && slow.getDuration() >= 26 && slow.getDuration() <= 30);
        }
        System.out.println("MAGIK_ECHO_BUFF_TRACE " + trial.name + " initialTick=" + trial.hitAt
            + " castTick=" + trial.castAt + " impactTick=" + trial.replayAt + " hitTotal=" + trial.hits
            + " originalDamage=" + (HP - trial.afterHit) + " replayDamage=" + (trial.afterHit - trial.afterReplay));
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void noMouse(InputEvent.InteractionKeyMappingTriggered event) {
        if (!ON) return;
        event.setCanceled(true);
        event.setSwingHand(false);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void noMovement(MovementInputUpdateEvent event) {
        if (!ON) return;
        var input = event.getInput();
        input.forwardImpulse = 0;
        input.leftImpulse = 0;
        input.jumping = false;
        input.shiftKeyDown = false;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void client(TickEvent.ClientTickEvent event) {
        if (!ON) return;
        Minecraft mc = Minecraft.getInstance();
        KeyMapping.releaseAll();
        if (mc.player != null) {
            mc.player.setYRot(0);
            mc.player.setXRot(0);
        }
        if (event.phase != TickEvent.Phase.END) return;
        mc.options.pauseOnLostFocus = false;
        if (!opening && mc.screen instanceof TitleScreen) {
            opening = true;
            mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            String name = "MagikEchoBuffQA-" + UUID.randomUUID();
            mc.createWorldOpenFlows().createFreshLevel(name,
                new LevelSettings(name, GameType.SURVIVAL, false, Difficulty.NORMAL, true,
                    new GameRules(), WorldDataConfiguration.DEFAULT), new WorldOptions(4191L, false, false),
                context -> context.registryOrThrow(Registries.WORLD_PRESET)
                    .getHolderOrThrow(WorldPresets.FLAT).value().createWorldDimensions());
        }
        if (complete) mc.stop();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void damage(LivingDamageEvent event) {
        if (!ON || event.getAmount() <= 0 || event.getEntity().level().isClientSide) return;
        for (Trial trial : trials) {
            if (event.getEntity() != trial.target) continue;
            long t = trial.target.level().getGameTime();
            if (++trial.hits == 1) trial.hitAt = t;
            else if (trial.hits == 2) trial.replayAt = t;
            break;
        }
    }

    @SubscribeEvent
    public static void server(TickEvent.ServerTickEvent event) {
        if (!ON || complete || event.phase != TickEvent.Phase.END) return;
        var players = event.getServer().getPlayerList().getPlayers();
        if (players.isEmpty()) return;
        ServerPlayer p = players.get(0);
        int t = ++clock;
        if (t == 5) {
            p.serverLevel().getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, event.getServer());
            SuperpowerUtil.addSuperpower(p, Magik.ID);
            check("power", Magik.powered(p));
            check("empty_history_rejected", !Magik.cast(p, 4));
        }

        if (t == 18) great = setup(p, "great_floor_18", 1, .5, false);
        if (t == 20) Magik.input(p, Magik.LEFT);
        if (t == 31) ordinary(great, 13);
        if (t == 38) cast(p, great);
        if (t == 44) great.target.invulnerableTime = 0;
        if (t == 47) check("great_not_early", great.hits == 1 && near(great.target.getHealth(), great.afterHit));
        if (t == 50) replay(great, 18, true);
        if (t == 82) check("slow_expires", !great.target.hasEffect(MobEffects.MOVEMENT_SLOWDOWN));

        // Base 30 is above the heavy damage floor once multiplied, so this independently tests the 115% scale.
        if (t == 65) charged = setup(p, "charged_115_percent", 1, 12.5, false);
        if (t >= 68 && t <= 116 && (t - 68) % 4 == 0) Magik.input(p, Magik.CHARGE);
        if (t == 119) Magik.input(p, Magik.RELEASE);
        if (t == 130) ordinary(charged, 30);
        if (t == 137) check("normal_cd_99t_rejected", p.serverLevel().getGameTime() == great.castAt + 99
            && !Magik.cast(p, 4));
        if (t == 138) {
            check("normal_cd_boundary_clock", p.serverLevel().getGameTime() == great.castAt + 100);
            cast(p, charged);
        }
        if (t == 143) charged.target.invulnerableTime = 0;
        if (t == 150) replay(charged, 34.5f, true);

        // The first combo strike records one normal low-damage swing. Sheathing before the next hit cancels
        // the original chain, so a later loss of exactly 10 HP is the floor, not a repeated combo/true finisher.
        if (t == 156) combo = setup(p, "long_combo_floor_10", 2, 24.5, true);
        if (t == 158) Magik.input(p, Magik.CHARGE);
        if (t == 159) Magik.input(p, Magik.RELEASE);
        if (t == 161) {
            ordinary(combo, 1.5f);
            check("long_combo_sheathed", equip(p, 0));
        }
        if (t == 170) stand(p, 36.5);
        if (t == 319) {
            check("long_memory_159t", p.serverLevel().getGameTime() == combo.hitAt + 159);
            cast(p, combo);
        }
        if (t == 331) replay(combo, 10, true);

        if (t == 340) check("darkchylde_started", Magik.cast(p, 3) && Magik.darkchylde(p));
        if (t == 342) formGreat = setup(p, "darkchylde_great_floor_26", 1, 36.5, false);
        if (t == 343) Magik.input(p, Magik.LEFT);
        if (t == 350) ordinary(formGreat, 18);
        if (t == 355) cast(p, formGreat);
        if (t == 360) formGreat.target.invulnerableTime = 0;
        if (t == 367) replay(formGreat, 26, true);

        if (t == 384) formAgain = setup(p, "darkchylde_second_echo", 1, 48.5, false);
        if (t == 388) Magik.input(p, Magik.LEFT);
        if (t == 399) ordinary(formAgain, 18);
        if (t == 404) check("form_cd_49t_rejected", p.serverLevel().getGameTime() == formGreat.castAt + 49
            && !Magik.cast(p, 4));
        if (t == 405) {
            check("form_cd_boundary_clock", p.serverLevel().getGameTime() == formGreat.castAt + 50);
            cast(p, formAgain);
        }
        if (t == 410) formAgain.target.invulnerableTime = 0;
        if (t == 417) replay(formAgain, 26, true);

        if (t == 421) formCombo = setup(p, "darkchylde_long_floor_14", 2, 60.5, true);
        if (t == 423) Magik.input(p, Magik.CHARGE);
        if (t == 424) Magik.input(p, Magik.RELEASE);
        // Form combo cadence is 1t, so cancel in the same server tick that observes its first hit.
        if (t == 425) {
            ordinary(formCombo, 2.05f);
            check("darkchylde_combo_sheathed", equip(p, 0));
        }
        if (t == 455) cast(p, formCombo);
        if (t == 467) replay(formCombo, 14, true);
        if (t == 493) check("normal_combo_did_not_repeat",
            combo.hits == 2 && near(combo.target.getHealth(), combo.afterReplay));

        // Record after form ends; its cooldown resets therefore cannot decide the memory-expiry assertion.
        if (t == 588) {
            check("darkchylde_ended", !Magik.darkchylde(p));
            expired = setup(p, "expired_history", 1, 72.5, false);
        }
        if (t == 590) Magik.input(p, Magik.LEFT);
        if (t == 600) ordinary(expired, 13);
        if (t == 759) {
            check("aged_beyond_160", p.serverLevel().getGameTime() - expired.hitAt > 160);
            check("expired_memory_rejected", !Magik.cast(p, 4));
        }
        if (t == 774) {
            check("expired_does_not_replay", expired.hits == 1 && near(expired.target.getHealth(), expired.afterHit));
            System.out.println("MAGIK_ECHO_BUFF_DONE " + passes + "/" + (passes + fails) + " failures=" + fails);
            complete = true;
        }
    }
}
