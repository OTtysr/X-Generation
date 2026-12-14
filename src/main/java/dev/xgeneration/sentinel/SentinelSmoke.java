package dev.xgeneration.sentinel;

import java.util.UUID;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.AccessibilityOnboardingScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Opt-in integrated server test, excluded from the distributable. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class SentinelSmoke {
    private static final boolean FACTORY = Boolean.getBoolean("xgeneration.factoryQA");
    private static final boolean ALERT = Boolean.getBoolean("xgeneration.alertQA");
    private static final boolean ENABLED = FACTORY || ALERT || Boolean.getBoolean("xgeneration.sentinelQA");
    private static String world;
    private static HeavySentinel mob;
    private static int ticks;
    private static volatile int photo;
    private static volatile boolean done;
    private static boolean moved, hit, sawDeath, sawBeamCharge;

    @SubscribeEvent public static void client(TickEvent.ClientTickEvent event) {
        if (!ENABLED || event.phase != TickEvent.Phase.END) return;
        var mc = Minecraft.getInstance();
        if (world == null && mc.screen instanceof AccessibilityOnboardingScreen) mc.setScreen(new TitleScreen());
        if (world == null && mc.screen instanceof TitleScreen) {
            world = "SentinelQA-"+UUID.randomUUID();
            mc.options.pauseOnLostFocus = false;
            mc.options.hideGui = !ALERT;
            mc.options.tutorialStep = net.minecraft.client.tutorial.TutorialSteps.NONE;
            mc.createWorldOpenFlows().createFreshLevel(world,
                new LevelSettings(world,GameType.SURVIVAL,false,Difficulty.NORMAL,true,new GameRules(),WorldDataConfiguration.DEFAULT),
                new WorldOptions(1541,FACTORY,false),r -> r.registryOrThrow(Registries.WORLD_PRESET)
                    .getOrThrow(FACTORY ? WorldPresets.NORMAL : WorldPresets.FLAT).createWorldDimensions());
        }
        if (photo != 0 && mc.player != null) {
            int frame = photo;
            photo = 0;
            Screenshot.grab(mc.gameDirectory, "sentinel-"+frame+".png",mc.getMainRenderTarget(), msg -> {});
        }
        if (done) mc.stop();
    }

    @SubscribeEvent public static void server(TickEvent.ServerTickEvent event) {
        if (!ENABLED || event.phase != TickEvent.Phase.END || world == null
                || !world.equals(event.getServer().getWorldData().getLevelName())) return;
        var level = event.getServer().overworld();
        if (level.players().isEmpty() || done) return;
        ServerPlayer p = level.players().get(0);
        int t = ++ticks;
        if (FACTORY) {
            factory(level,p,t);
            return;
        }
        if (ALERT) {
            alert(level,p,t);
            return;
        }
        if (t == 40) {
            level.setDayTime(6000);
            level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false,event.getServer());
            p.connection.teleport(.5,-60,.5,0,-12);
            check("egg",HeavySentinel.EGG.get().getType(null) == HeavySentinel.TYPE.get());
            mob = HeavySentinel.TYPE.get().create(level);
            mob.moveTo(.5,-60,13.5,180,0);
            mob.guard(mob.blockPosition(),16,true);
            level.addFreshEntity(mob);
            check("collision",mob.getBbHeight()==6 && mob.getBbWidth()==3.5f && level.noCollision(mob));
        }
        if (t < 40) return;
        if (t == 85) {
            check("sleep",mob.dormant() && mob.getTarget()==null);
            mob.alert();
        }
        if (t == 115 || t == 160 || t == 205 || t == 235 || t == 282) photo=t;
        if (t > 115 && t < 258) {
            if (t % 10 == 0) System.out.println("SentinelQA t="+t+" distance="+mob.distanceTo(p)
                +" strike="+mob.strikeAge()+" health="+p.getHealth()+" charging="+mob.chargingBeam());
            moved |= mob.getZ()<11 && mob.getTarget()==p;
            hit |= p.getHealth()<20;
            sawBeamCharge |= mob.chargingBeam();
        }
        if (t == 258) {
            check("path",moved);
            check("melee_or_beam",hit);
            // Verify NBT reload does NOT replay wake animation when already awake
            CompoundTag saved = new CompoundTag();
            mob.addAdditionalSaveData(saved);
            mob.readAdditionalSaveData(saved);
            check("reload_no_rewake", !mob.dormant() && mob.wakeAge() >= 32);
            // Move outside 16-block guard zone and verify de-aggro when not retaliating
            p.connection.teleport(.5,-60,-14.5,0,-8);
        }
        if (t == 288) {
            check("boundary",mob.getTarget()==null);
            // Attack from outside patrol ring (24 blocks away) -> must retaliate and charge ranged beam!
            mob.hurt(level.damageSources().playerAttack(p), 5);
            check("hurt_retaliate", mob.hurtTime > 0 && mob.getTarget() == p);
        }
        if (t > 288 && t < 335) {
            sawBeamCharge |= mob.chargingBeam();
        }
        if (t == 335) {
            check("anti_kite_beam", sawBeamCharge);
            mob.hurt(level.damageSources().playerAttack(p), 1000);
        }
        if (t > 335 && t < 355) sawDeath |= mob.deathTime>0;
        if (t == 348) photo=t;
        if (t == 370) {
            var drops = level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                mob.getBoundingBox().inflate(6));
            boolean hasSampleDrop = drops.stream().anyMatch(it -> it.getItem().is(dev.xgeneration.genetics.GeneSurvey.SAMPLE_ITEM.get()));
            check("death_and_sample_drop", sawDeath && mob.isRemoved() && hasSampleDrop);
            System.out.println("SentinelQA DONE");
            done=true;
        }
    }

    private static void factory(net.minecraft.server.level.ServerLevel level, ServerPlayer p, int t) {
        BlockPos start = new BlockPos(0, 140, 0);
        BlockPos dock = start.offset(16,0,25);
        BlockPos panel = start.offset(27,2,25);
        if (t == 30) {
            p.setGameMode(GameType.CREATIVE);
            p.setNoGravity(true);
            p.getAbilities().flying=true;
            p.onUpdateAbilities();
            level.setDayTime(3000);
            p.connection.teleport(-8,170,-31,-26,21);
            var structure = level.getStructureManager().getOrCreate(XGeneration.id("sentinel_factory"));
            check("template",structure.placeInWorld(level,start,start,
                new net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings(),level.random,2));
            check("dock",level.getBlockState(dock).is(FactoryControls.PAD.get())
                && level.getBlockState(dock).getValue(FactoryControls.STATUS)==FactoryControls.Status.STANDBY);
            check("console",level.getBlockState(panel).is(FactoryControls.PANEL.get())
                && level.getBlockState(panel).getValue(FactoryControls.STATUS)==FactoryControls.Status.STANDBY);
            check("smoking_chimneys",
                level.getBlockState(start.offset(3,32,32)).is(Blocks.CAMPFIRE)
                    && level.getBlockState(start.offset(29,32,32)).is(Blocks.CAMPFIRE));
            var loot = level.getBlockEntity(start.offset(16,2,36));
            check("core_loot",loot instanceof net.minecraft.world.Container box
                && box.countItem(dev.xgeneration.genetics.Genetics.STORAGE.get())==1
                && box.countItem(dev.xgeneration.genetics.Terrigen.CRYSTAL.get())==1
                && box.countItem(dev.xgeneration.genetics.GeneSurvey.SAMPLE_ITEM.get())==1);
        }
        if (t == 110 || t == 190 || t == 220) photo=1000+t;
        if (t == 80) p.connection.teleport(16.5,142,15.5,0,-6);
        if (t == 120) {
            // Pre-placed dormant Sentinel should already be standing ominously on the standby dock!
            var guards = level.getEntitiesOfClass(HeavySentinel.class, new net.minecraft.world.phys.AABB(dock).inflate(6));
            check("dormant_preplaced", guards.size()==1 && guards.get(0).dormant() && !guards.get(0).permanentlyDisabled());
            level.getBlockState(panel).use(level,p,net.minecraft.world.InteractionHand.MAIN_HAND,
                new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(panel),
                    net.minecraft.core.Direction.NORTH,panel,false));
            check("shutdown",
                level.getBlockState(dock).is(FactoryControls.PAD.get())
                    && level.getBlockState(dock).getValue(FactoryControls.STATUS)==FactoryControls.Status.DISABLED
                    && level.getBlockState(panel).getValue(FactoryControls.STATUS)==FactoryControls.Status.DISABLED
                    && guards.get(0).permanentlyDisabled());
            p.setGameMode(GameType.SURVIVAL);
            p.setNoGravity(false);
            p.connection.teleport(16.5,141,19.0,0,-10);
        }
        if (t == 145) {
            var guards = level.getEntitiesOfClass(HeavySentinel.class, p.getBoundingBox().inflate(15));
            check("bypass_stays_disabled", guards.size()==1 && guards.get(0).dormant() && guards.get(0).permanentlyDisabled());
            // Reset dock + console to STANDBY and remove disabled sentinel to verify live awakening alarm
            guards.forEach(net.minecraft.world.entity.Entity::discard);
            level.setBlockAndUpdate(dock, FactoryControls.PAD.get().defaultBlockState());
            level.setBlockAndUpdate(panel, FactoryControls.PANEL.get().defaultBlockState());
        }
        if (t == 175) {
            var guards = level.getEntitiesOfClass(HeavySentinel.class, p.getBoundingBox().inflate(15));
            check("one_awake_guard", guards.size()==1 && !guards.get(0).dormant());
            check("active_status",
                level.getBlockState(dock).getValue(FactoryControls.STATUS)==FactoryControls.Status.ACTIVE
                    && level.getBlockState(panel).getValue(FactoryControls.STATUS)==FactoryControls.Status.ACTIVE);
        }
        if (t == 205) {
            p.setNoGravity(true);
            p.getAbilities().flying=true;
            p.onUpdateAbilities();
            p.connection.teleport(-5,168,-24,-26,18);
        }
        if (t == 265) photo=1265;
        if (t == 275) {
            p.setGameMode(GameType.CREATIVE);
            var id = XGeneration.id("sentinel_factory");
            var registry = level.registryAccess().registryOrThrow(Registries.STRUCTURE);
            var entry = registry.getHolderOrThrow(net.minecraft.resources.ResourceKey.create(Registries.STRUCTURE,id));
            var found = level.getChunkSource().getGenerator().findNearestMapStructure(level,
                net.minecraft.core.HolderSet.direct(entry),p.blockPosition(),12,false);
            check("locate",found!=null);
            if (found!=null) {
                var pos = found.getFirst();
                System.out.println("SentinelQA natural "+pos);
                var generated = level.getChunkAt(pos).getStartForStructure(entry.value());
                check("worldgen",generated != null && generated.isValid());
                if (generated != null && generated.isValid()) {
                    var bb = generated.getBoundingBox();
                    System.out.println("SentinelQA bounds "+bb);
                    var piece = (net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece)generated.getPieces().get(0);
                    var rotation = piece.getRotation();
                    var origin = piece.getPosition();
                    var pad = origin.offset(new BlockPos(16,0,25).rotate(rotation));
                    level.getChunkAt(pad);
                    check("natural dock",level.getBlockState(pad).is(FactoryControls.PAD.get()));
                    var service = origin.offset(new BlockPos(27,2,25).rotate(rotation));
                    level.getChunkAt(service);
                    check("natural panel",level.getBlockState(service).is(FactoryControls.PANEL.get()));
                    boolean clear = true;
                    for (int x : new int[]{16,28}) for (int z=0;z<25;z++) {
                        int y = Math.max(0,Math.min(11,17-z));
                        var floor = origin.offset(new BlockPos(x,y,z).rotate(rotation));
                        level.getChunkAt(floor);
                        clear &= !level.isEmptyBlock(floor) && level.isEmptyBlock(floor.above()) && level.isEmptyBlock(floor.above(2));
                    }
                    check("walkways",clear);
                    var view = origin.offset(new BlockPos(-5,26,-24).rotate(rotation));
                    p.connection.teleport(view.getX()+.5,view.getY(),view.getZ()+.5,
                        -26+rotation.ordinal()*90,18);
                    return;
                }
            }
            done=true;
        }
        if (t == 450) photo=1450;
        if (t == 490) done=true;
    }

    private static void alert(net.minecraft.server.level.ServerLevel level, ServerPlayer p, int t) {
        if (t == 30) {
            level.setDayTime(6000);
            level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, level.getServer());
            p.connection.teleport(.5, -60, .5, 180, -10);
            // 1. Non-mutant player should NOT gain exposure
            MutantAlert.addExposure(p, 50.0f, true);
            check("non_mutant_ignored", MutantAlert.getExposure(p) == 0.0f);
            // 2. Grant Cyclops X-Gene and verify exposure buildup & Stage 2 HUD
            net.threetag.palladium.power.SuperpowerUtil.addSuperpower(p, XGeneration.id("cyclops"));
            MutantAlert.addExposure(p, 82.0f, false);
            check("mutant_exposure_gain", MutantAlert.getExposure(p) >= 81.0f);
            // 3. Verify recipes exist for Signal Jammer and Sentinel Core -> Gene Storage
            check("recipes_loaded",
                level.getRecipeManager().byKey(XGeneration.id("signal_jammer")).isPresent()
                    && level.getRecipeManager().byKey(XGeneration.id("gene_storage_from_core")).isPresent());
        }
        if (t == 45) photo = 2045; // Capture Stage 2 red satellite-lock HUD pill!
        if (t == 55) {
            // 4. Signal Jammer slashes 60 exposure and blocks further gains while active
            MutantAlert.activateJammer(p);
            float afterJam = MutantAlert.getExposure(p);
            MutantAlert.addExposure(p, 40.0f, false);
            check("jammer_slash_and_block", MutantAlert.isJammed(p) && afterJam <= 25.0f && MutantAlert.getExposure(p) <= afterJam);
        }
        if (t == 65) photo = 2065; // Capture cyan JAMMED HUD pill!
        if (t == 75) {
            // 5. Force 100 exposure orbital drop sequence (60 ticks telegraph -> sky-drop Heavy Sentinel)
            p.getPersistentData().putLong("XGenJamUntil", 0L);
            p.getPersistentData().putLong("XGenNextDrop", 0L);
            boolean launched = MutantAlert.tryScheduleDrop(p, true);
            check("orbital_drop_scheduled", launched && MutantAlert.getExposure(p) == 0.0f);
        }
        if (t == 90) {
            // Aim player directly at the orbital targeting beacon for clear screenshot
            BlockPos lp = MutantAlert.pendingLandingFor(p.getUUID());
            if (lp != null) {
                p.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES,
                    net.minecraft.world.phys.Vec3.atCenterOf(lp).add(0, 4.0, 0));
            }
        }
        if (t == 98) photo = 2098; // Capture vertical crimson orbital targeting laser & converging reticle rings!
        if (t == 155) {
            var hunters = level.getEntitiesOfClass(HeavySentinel.class, p.getBoundingBox().inflate(40));
            check("orbital_sentinel_landed", hunters.size() == 1 && hunters.get(0).isOrbitalHunter() && hunters.get(0).onGround());
            if (!hunters.isEmpty()) {
                mob = hunters.get(0);
                p.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, mob.getEyePosition());
            }
        }
        if (t == 165) photo = 2165; // Capture landed orbital Heavy Sentinel hunter!
        if (t == 175 && mob != null) {
            mob.hurt(level.damageSources().playerAttack(p), 1000.0f);
        }
        if (t == 205) {
            var drops = mob != null ? level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                mob.getBoundingBox().inflate(8)) : java.util.List.<net.minecraft.world.entity.item.ItemEntity>of();
            long cores = drops.stream().filter(it -> it.getItem().is(MutantAlert.SENTINEL_CORE.get())).count();
            check("hunter_drops_sentinel_core", cores >= 1);
            System.out.println("SentinelQA ALERT DONE");
            done = true;
        }
    }

    private static void check(String name,boolean pass) {
        System.out.println("SentinelQA "+name+" "+(pass?"PASS":"FAIL"));
    }
}
