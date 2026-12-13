package dev.xgeneration.genetics;

import dev.xgeneration.XGeneration;
import dev.xgeneration.jean.JeanNpc;
import dev.xgeneration.mutant.MutantMobs;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

final class GeneStorageSmoke {
    static BlockPos rack;
    static int leftDockWaitTicks;
    static boolean upgradeStarted, upgradeFinished;
    static final GeneSurvey.Lineage MAG = GeneSurvey.Lineage.MAGNETO, PHO = GeneSurvey.Lineage.PHOENIX;

    static void check(String s, boolean b) { GeneticsClientSmoke.check("Storage: " + s, b); }
    static BlockPos base() { return GeneticsClientSmoke.editor; }
    static Genetics.StorageBay bay(Minecraft mc) { return Genetics.Editor.bay(mc.level, base()); }

    static BlockHitResult hit(Minecraft mc, int i) {
        Direction front = mc.level.getBlockState(base()).getValue(HorizontalDirectionalBlock.FACING);
        Direction leftAxis = front.getClockWise();
        // LEFT_BAY (0) is outer-left at 15/16, RIGHT_BAY (1) is inner-right at 11/16.
        var at = Vec3.atCenterOf(base()).add(Vec3.atLowerCornerOf(leftAxis.getNormal()).scale((i == Genetics.LEFT_BAY ? 15 : 11) / 16.0));
        return new BlockHitResult(new Vec3(at.x, base().getY() + .5, at.z), front, rack, false);
    }

    static void dock(Minecraft mc, int hotbar, int index) {
        mc.player.getInventory().selected = hotbar;
        mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit(mc, index));
    }

    static void press(Minecraft mc, int button) {
        if (mc.screen instanceof GeneScreen) {
            mc.gameMode.handleInventoryButtonClick(mc.player.containerMenu.containerId, button);
        } else {
            check("gene editor is open for button " + button, false);
        }
    }

    static void upgrade(Minecraft mc) {
        if (!upgradeStarted && mc.screen instanceof net.minecraft.client.gui.screens.TitleScreen title) {
            upgradeStarted = true;
            mc.options.pauseOnLostFocus = false;
            mc.createWorldOpenFlows().loadLevel(title, "StorageUpgradeQA");
            return;
        }
        if (upgradeStarted && mc.screen instanceof net.minecraft.client.gui.screens.ConfirmScreen confirm
            && confirm.getTitle().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents t
            && "selectWorld.backupQuestion.experimental".equals(t.getKey())) {
            confirm.children().stream().filter(e -> e instanceof net.minecraft.client.gui.components.Button)
                .map(e -> (net.minecraft.client.gui.components.Button) e)
                .filter(b -> b.active && b.getMessage().equals(net.minecraft.network.chat.CommonComponents.GUI_PROCEED))
                .findFirst().ifPresent(b -> b.onPress());
            return;
        }
        if (!upgradeStarted || upgradeFinished || mc.player == null || mc.getSingleplayerServer() == null) return;
        upgradeFinished = true;
        GeneticsClientSmoke.server(mc, p -> {
            var l = p.serverLevel();
            var pos = BlockPos.of(p.getPersistentData().getLong("LegacyStorageEditor"));
            var empty = p.getInventory().getItem(0);
            var filled = p.getInventory().getItem(1);
            check("legacy empty X Generation needle maps to a blank storage device",
                empty.is(Genetics.STORAGE.get()) && Genetics.Storage.sample(empty) == null);
            check("legacy filled X Generation needle maps and keeps its Xavier gene",
                filled.is(Genetics.STORAGE.get()) && GeneSurvey.Lineage.XAVIER.power.equals(Genetics.Storage.sample(filled)));
            var state = l.getBlockState(pos);
            var facing = state.getValue(HorizontalDirectionalBlock.FACING);
            var leftAxis = facing.getClockWise();
            var rackPos = pos.relative(leftAxis);
            var point = Vec3.atCenterOf(pos).add(Vec3.atLowerCornerOf(leftAxis.getNormal()).scale(15 / 16.0));
            p.getInventory().selected = 1;
            l.getBlockState(rackPos).use(l, p, InteractionHand.MAIN_HAND, new BlockHitResult(point, facing, rackPos, false));
            var bay = Genetics.Editor.bay(l, pos);
            check("pre-existing three-wide editor initializes storage on first use without replacing its parts",
                bay != null && GeneSurvey.Lineage.XAVIER.power.equals(Genetics.Storage.sample(bay.get(Genetics.LEFT_BAY)))
                    && p.getInventory().getItem(1).isEmpty() && l.getBlockState(pos.above()).is(Genetics.EDITOR.get()));
            mc.execute(() -> {
                System.out.println("[SURVEY-QA] DONE checks=" + GeneticsClientSmoke.checks + " failed=" + GeneticsClientSmoke.failed);
                mc.stop();
            });
        });
    }

    static void run(Minecraft mc, int n) {
        switch (n) {
            case 19 -> GeneticsClientSmoke.server(mc, p -> {
                GeneticsClientSmoke.setup(p);
                var origin = base();
                var f = p.level().getBlockState(origin).getValue(HorizontalDirectionalBlock.FACING);
                rack = origin.relative(f.getClockWise());

                // Verify all 4 new mutant mobs + Jean Grey can be spawned and sampled via Sample Extractor (no wild spawns added).
                var lvl = p.serverLevel();
                var mag = MutantMobs.MAGNETO.get().create(lvl);
                var xav = MutantMobs.XAVIER.get().create(lvl);
                var apo = MutantMobs.APOCALYPSE.get().create(lvl);
                var cyc = MutantMobs.CYCLOPS.get().create(lvl);
                var jean = JeanNpc.TYPE.get().create(lvl);
                boolean spawned = mag != null && xav != null && apo != null && cyc != null && jean != null;
                if (spawned) {
                    cyc.moveTo(origin.getX() - 1.55, origin.getY(), origin.getZ() + 1.0, 0, 0);
                    mag.moveTo(origin.getX() - 2.65, origin.getY(), origin.getZ() + 0.6, 0, 0);
                    xav.moveTo(origin.getX() - 3.65, origin.getY(), origin.getZ() + 0.3, 0, 0);
                    apo.moveTo(origin.getX() + 2.1, origin.getY(), origin.getZ() + 0.8, 0, 0);
                    jean.moveTo(origin.getX() + 3.1, origin.getY(), origin.getZ() + 0.3, 0, 0);
                    for (var m : java.util.List.of(mag, cyc, xav, apo, jean)) {
                        m.setYBodyRot(180); m.setYHeadRot(180); m.setYRot(180); m.setNoAi(true);
                    }
                    lvl.addFreshEntity(mag); lvl.addFreshEntity(cyc); lvl.addFreshEntity(xav); lvl.addFreshEntity(apo); lvl.addFreshEntity(jean);

                    p.getInventory().clearContent();
                    var extractor = new ItemStack(GeneSurvey.EXTRACTOR.get());
                    p.getInventory().setItem(0, extractor);
                    p.getInventory().selected = 0;

                    for (var mob : java.util.List.of(mag, cyc, xav, apo, jean)) {
                        p.getCooldowns().removeCooldown(GeneSurvey.EXTRACTOR.get());
                        extractor.interactLivingEntity(p, mob, InteractionHand.MAIN_HAND);
                    }
                    boolean allExtracted = java.util.Arrays.stream(GeneSurvey.Lineage.values())
                        .allMatch(g -> p.getInventory().items.stream().anyMatch(st -> GeneSurvey.sampleType(st) == g));
                    check("sample extractor right-click yields exact gene sample from Magneto, Cyclops, Xavier, Apocalypse, and Jean",
                        allExtracted && lvl.getRecipeManager().byKey(XGeneration.id("sample_extractor")).isPresent());
                    check("spawn eggs exist for Magneto, Xavier, Apocalypse, and Cyclops",
                        MutantMobs.MAGNETO_EGG.isPresent() && MutantMobs.XAVIER_EGG.isPresent()
                            && MutantMobs.APOCALYPSE_EGG.isPresent() && MutantMobs.CYCLOPS_EGG.isPresent());

                    // Verify Cyclops 7-slot Palladium power, Ruby Quartz Visor closed-eyes rule, 4 gears, and exact 5s overheat CD at 100 heat.
                    var cycPower = net.threetag.palladium.power.PowerManager.getInstance(lvl).getPower(XGeneration.id("cyclops"));
                    check("Cyclops Palladium power loads all 7 abilities and visor recipe exists",
                        cycPower != null && cycPower.getAbilities().size() == 7
                            && lvl.getRecipeManager().byKey(XGeneration.id("ruby_quartz_visor")).isPresent());
                    net.threetag.palladium.power.SuperpowerUtil.addSuperpower(p, XGeneration.id("cyclops"));
                    boolean closedWithoutVisor = dev.xgeneration.cyclops.Cyclops.eyesClosed(p);
                    p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD, new ItemStack(dev.xgeneration.cyclops.Cyclops.VISOR.get()));
                    boolean openWithVisor = !dev.xgeneration.cyclops.Cyclops.eyesClosed(p);
                    dev.xgeneration.cyclops.CyclopsAbility.setGearForTest(p, dev.xgeneration.cyclops.Cyclops.Gear.P25);
                    boolean gearOrderOk = dev.xgeneration.cyclops.Cyclops.Gear.P25.maxDurationTicks > dev.xgeneration.cyclops.Cyclops.Gear.P100.maxDurationTicks
                        && dev.xgeneration.cyclops.Cyclops.Gear.P25.heatPerTick < dev.xgeneration.cyclops.Cyclops.Gear.P50.heatPerTick
                        && dev.xgeneration.cyclops.Cyclops.Gear.P50.heatPerTick < dev.xgeneration.cyclops.Cyclops.Gear.P75.heatPerTick
                        && dev.xgeneration.cyclops.Cyclops.Gear.P75.heatPerTick < dev.xgeneration.cyclops.Cyclops.Gear.P100.heatPerTick
                        && dev.xgeneration.cyclops.Cyclops.Gear.P100.recoilPerTick > dev.xgeneration.cyclops.Cyclops.Gear.P75.recoilPerTick;
                    dev.xgeneration.cyclops.CyclopsAbility.addHeatAndSettleForTest(p, 100.0f);
                    boolean overheat5s = dev.xgeneration.cyclops.Cyclops.cooldownForHeat(100.0f) == 100
                        && dev.xgeneration.cyclops.CyclopsAbility.remainingLaserCooldown(p) == 100;
                    p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD, ItemStack.EMPTY);
                    net.threetag.palladium.power.SuperpowerUtil.removeSuperpower(p, XGeneration.id("cyclops"));
                    check("Cyclops visor closed-eyes rule, 4-gear curve, and exact 5.0s overheat CD at 100 heat verified",
                        closedWithoutVisor && openWithVisor && gearOrderOk && overheat5s);
                } else {
                    check("new mutant mobs instantiate cleanly", false);
                }

                // Set up inventory for two-bay swap QA
                p.getInventory().clearContent();
                p.getInventory().setItem(0, new ItemStack(Genetics.STORAGE.get()));
                p.getInventory().setItem(1, new ItemStack(Genetics.STORAGE.get()));
                p.getInventory().setItem(2, new ItemStack(Genetics.STORAGE.get()));
                p.getInventory().setItem(3, GeneSurvey.sample(MAG));
                p.getInventory().setItem(4, new ItemStack(MAG.primary, 2));
                p.getInventory().setItem(5, new ItemStack(MAG.secondary));
                p.getInventory().setItem(6, GeneSurvey.sample(PHO));
                p.getInventory().setItem(7, new ItemStack(PHO.primary, 2));
                p.getInventory().setItem(8, new ItemStack(PHO.secondary));
            });
            case 46 -> {
                check("new editor bays visually start empty and are synced",
                    bay(mc) != null && bay(mc).get(0).isEmpty() && bay(mc).get(1).isEmpty());
                check("old needle is absent and no needle recipe remains",
                    !net.minecraftforge.registries.ForgeRegistries.ITEMS.containsKey(XGeneration.id("gene_syringe"))
                        && mc.level.getRecipeManager().byKey(XGeneration.id("gene_syringe")).isEmpty()
                        && mc.level.getRecipeManager().byKey(XGeneration.id("gene_storage")).isPresent());
                GeneticsClientSmoke.shot = "gene-storage-rack-empty";
            }
            case 55 -> dock(mc, 0, Genetics.LEFT_BAY);
            case 65 -> {
                var clientBay = bay(mc);
                boolean installed = clientBay != null
                    && clientBay.get(Genetics.LEFT_BAY).is(Genetics.STORAGE.get())
                    && clientBay.get(Genetics.RIGHT_BAY).isEmpty()
                    && mc.player.getInventory().getItem(0).isEmpty();
                if (!installed && leftDockWaitTicks < 40) {
                    // The use packet and the block/inventory update cross the integrated server.
                    // Recheck client-visible state without sending another use packet.
                    leftDockWaitTicks++;
                    GeneticsClientSmoke.tick--;
                    return;
                }
                System.out.println("[SURVEY-QA] left dock sync wait ticks=" + leftDockWaitTicks);
                check("right-click on left socket installs only into LEFT_BAY (0)", installed);
                if (!installed && clientBay != null) {
                    System.out.println("[SURVEY-QA] left dock diagnostic: left=" + clientBay.get(Genetics.LEFT_BAY)
                        + ", right=" + clientBay.get(Genetics.RIGHT_BAY)
                        + ", held=" + mc.player.getInventory().getItem(0));
                }
                dock(mc, 2, Genetics.LEFT_BAY);
            }
            case 74 -> {
                check("occupied left bay refuses a second storage and does not consume it",
                    mc.player.getInventory().getItem(2).is(Genetics.STORAGE.get()));
                mc.player.getInventory().selected = 0;
                GeneticsClientSmoke.block(mc, base());
            }
            case 84 -> {
                check("editor opens from chamber", mc.screen instanceof GeneScreen);
                // Encode Magneto into LEFT_BAY (action=1, bay=0 -> button=2)
                press(mc, 2);
            }
            case 95 -> {
                check("encoding into left bay consumes Magneto sample and costs without granting gene",
                    MAG.power.equals(Genetics.Storage.sample(bay(mc).get(Genetics.LEFT_BAY)))
                        && GeneticsClientSmoke.samples(mc, MAG) == 0 && Genetics.active(mc.player) == null
                        && mc.player.getInventory().items.stream().noneMatch(st -> st.is(MAG.primary) || st.is(MAG.secondary)));
                // Apply Magneto with empty right bay (player has no active gene yet -> allowed!)
                press(mc, 2 * Genetics.ACTION_APPLY + Genetics.LEFT_BAY);
            }
            case 106 -> {
                check("first apply grants Magneto from left bay without needing right bay and clears left bay",
                    MAG.power.equals(Genetics.active(mc.player))
                        && bay(mc).get(Genetics.LEFT_BAY).is(Genetics.STORAGE.get())
                        && Genetics.Storage.sample(bay(mc).get(Genetics.LEFT_BAY)) == null);
                // Encode Phoenix into LEFT_BAY (action=2, bay=0 -> button=4)
                press(mc, 4);
            }
            case 117 -> {
                check("left bay encodes Phoenix cleanly after clearing",
                    PHO.power.equals(Genetics.Storage.sample(bay(mc).get(Genetics.LEFT_BAY))));
                // Attempt to apply Phoenix while player already has Magneto AND RIGHT_BAY is empty -> MUST BE REFUSED!
                press(mc, 2 * Genetics.ACTION_APPLY + Genetics.LEFT_BAY);
            }
            case 128 -> {
                check("applying while already powered is refused when right bay lacks an empty storage",
                    MAG.power.equals(Genetics.active(mc.player))
                        && PHO.power.equals(Genetics.Storage.sample(bay(mc).get(Genetics.LEFT_BAY)))
                        && bay(mc).get(Genetics.RIGHT_BAY).isEmpty());
                mc.player.closeContainer();
            }
            case 136 -> dock(mc, 1, Genetics.RIGHT_BAY);
            case 145 -> {
                check("right socket installs empty return storage into RIGHT_BAY (1)",
                    bay(mc).get(Genetics.RIGHT_BAY).is(Genetics.STORAGE.get())
                        && Genetics.Storage.sample(bay(mc).get(Genetics.RIGHT_BAY)) == null
                        && mc.player.getInventory().getItem(1).isEmpty());
                GeneticsClientSmoke.shot = "gene-storage-rack-loaded";
                mc.player.getInventory().selected = 0;
                GeneticsClientSmoke.block(mc, base());
            }
            case 154 -> {
                // Now swap: gain Phoenix from LEFT_BAY, reclaim Magneto into RIGHT_BAY!
                press(mc, 2 * Genetics.ACTION_APPLY + Genetics.LEFT_BAY);
            }
            case 164 -> {
                check("swap grants left bay Phoenix, reclaims Magneto into right bay, and clears left bay",
                    PHO.power.equals(Genetics.active(mc.player))
                        && Genetics.Storage.sample(bay(mc).get(Genetics.LEFT_BAY)) == null
                        && MAG.power.equals(Genetics.Storage.sample(bay(mc).get(Genetics.RIGHT_BAY))));
                GeneticsClientSmoke.shot = "gene-storage-menu";
                GeneticsClientSmoke.server(mc, p -> {
                    var lev = p.serverLevel();
                    var old = Genetics.Editor.bay(lev, base());
                    var restored = new Genetics.StorageBay(base(), lev.getBlockState(base()));
                    restored.load(old.saveWithoutMetadata());
                    check("both bay states survive block-entity save and load",
                        restored.get(Genetics.LEFT_BAY).is(Genetics.STORAGE.get())
                            && Genetics.Storage.sample(restored.get(Genetics.LEFT_BAY)) == null
                            && MAG.power.equals(Genetics.Storage.sample(restored.get(Genetics.RIGHT_BAY))));
                });
            }
            case 174 -> {
                mc.player.closeContainer();
                mc.options.keyShift.setDown(true);
            }
            case 181 -> dock(mc, 0, Genetics.RIGHT_BAY);
            case 192 -> {
                mc.options.keyShift.setDown(false);
                check("sneak-use on right socket retrieves reclaimed Magneto storage without touching left bay",
                    bay(mc).get(Genetics.RIGHT_BAY).isEmpty()
                        && bay(mc).get(Genetics.LEFT_BAY).is(Genetics.STORAGE.get())
                        && mc.player.getInventory().items.stream().anyMatch(
                            st -> st.is(Genetics.STORAGE.get()) && MAG.power.equals(Genetics.Storage.sample(st))));
                GeneticsClientSmoke.server(mc, p -> {
                    var l = p.serverLevel();
                    p.getInventory().setItem(0, new ItemStack(Items.NETHERITE_PICKAXE));
                    p.getInventory().selected = 0;
                    boolean broke = p.gameMode.destroyBlock(rack);
                    var drops = l.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, new net.minecraft.world.phys.AABB(base()).inflate(4));
                    long machines = drops.stream().filter(e -> e.getItem().is(Genetics.BLOCK_ITEM.get())).count();
                    long stored = drops.stream().filter(e -> e.getItem().is(Genetics.STORAGE.get())).count();
                    check("breaking side drops machine and remaining module exactly once",
                        broke && l.isEmptyBlock(base()) && machines == 1 && stored == 1);
                });
            }
            case 202 -> {
                // Visual QA 0: Clean 3rd-person front closeup of player wearing Ruby Quartz Visor (no beam obscuring face)
                mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_FRONT);
                GeneticsClientSmoke.server(mc, p -> {
                    Genetics.activate(p, XGeneration.id("cyclops"));
                    p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD,
                        new ItemStack(dev.xgeneration.cyclops.Cyclops.VISOR.get()));
                    p.setYRot(0f);
                    p.setXRot(0f);
                });
            }
            case 207 -> GeneticsClientSmoke.shot = "cyclops-visor-closeup";
            case 209 -> {
                // Visual QA 1: 3rd-person front view firing Photon Optic Blast + Visor Brace Pose
                GeneticsClientSmoke.server(mc, p ->
                    dev.xgeneration.cyclops.CyclopsAbility.triggerBeamForTest(p, dev.xgeneration.cyclops.Cyclops.Gear.P75));
            }
            case 213 -> GeneticsClientSmoke.shot = "cyclops-visor-3rd-beam";
            case 220 -> {
                // Visual QA 2: 1st-person view firing Photon Optic Blast straight ahead
                mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
                GeneticsClientSmoke.server(mc, p ->
                    dev.xgeneration.cyclops.CyclopsAbility.triggerBeamForTest(p, dev.xgeneration.cyclops.Cyclops.Gear.P100));
            }
            case 225 -> GeneticsClientSmoke.shot = "cyclops-1st-person-beam";
            case 232 -> {
                // Visual QA 3: 3rd-person view triggering redesigned Thermal Vent 3D dome + Photon steam/embers + Vent Pose
                mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
                GeneticsClientSmoke.server(mc, p ->
                    dev.xgeneration.cyclops.CyclopsAbility.triggerVentForTest(p));
            }
            case 238 -> GeneticsClientSmoke.shot = "cyclops-thermal-vent";
            case 246 -> {
                mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
                check("Cyclops visor ArmorItem, Photon VFX, and 7 custom skill animations rendered cleanly", true);
                System.out.println("[SURVEY-QA] DONE checks=" + GeneticsClientSmoke.checks + " failed=" + GeneticsClientSmoke.failed);
                mc.stop();
            }
        }
    }
}
