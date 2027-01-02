package dev.xgeneration;

import dev.xgeneration.magneto.MagnetoPreview;
import dev.xgeneration.apocalypse.Apocalypse;
import dev.xgeneration.phoenix.Phoenix;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.registries.DeferredRegister;

@Mod(XGeneration.ID)
public final class XGeneration {
    public static final String ID = "xgeneration";

    private static final DeferredRegister<CreativeModeTab> TABS =
            DeferredRegister.create(Registries.CREATIVE_MODE_TAB, ID);

    static {
        TABS.register("main", () -> CreativeModeTab.builder()
                .title(Component.translatable("itemGroup." + ID))
                    .icon(()->new net.minecraft.world.item.ItemStack(dev.xgeneration.genetics.Genetics.BLOCK_ITEM.get()))
                .displayItems((params, output) -> {
                    output.accept(dev.xgeneration.genetics.Genetics.BLOCK_ITEM.get());
                    output.accept(dev.xgeneration.genetics.Genetics.STORAGE.get());
                    output.accept(dev.xgeneration.genetics.Genetics.SYRINGE.get());
                    dev.xgeneration.genetics.GeneSurvey.fillTab(output);
                    dev.xgeneration.feral.ImplantChamber.fillTab(output);
                    dev.xgeneration.feral.AlloyFurnace.fillTab(output);
                    for(var profile:dev.xgeneration.genetics.Genetics.CREATIVE_SAMPLE_POWERS){
                        output.accept(dev.xgeneration.genetics.Genetics.freshGeneSample(profile));
                        if(profile.equals(id("beast")))output.accept(dev.xgeneration.beast.BeastHuman.CATALYST.get());
                    }
                    output.accept(dev.xgeneration.genetics.Genetics.freshGeneSample(id("deadpool")));
                    output.accept(dev.xgeneration.captain.Captain.SHIELD.get());
                    output.accept(dev.xgeneration.hulk.CrimsonRuby.ITEM.get());
                    dev.xgeneration.genetics.Terrigen.fillTab(output);
                    dev.xgeneration.mutant.MutantMobs.fillTab(output);
                    output.accept(dev.xgeneration.sentinel.HeavySentinel.EGG.get());
                    dev.xgeneration.sentinel.MutantAlert.fillTab(output);
                    dev.xgeneration.weapon.DesertEagle.fillTab(output);
                    dev.xgeneration.weapon.Shotgun.fillTab(output);
                    dev.xgeneration.weapon.Gatling.fillTab(output);
                    dev.xgeneration.weapon.Grenade.fillTab(output);
                    dev.xgeneration.weapon.DeadpoolKatana.fillTab(output);
                })
                .build());
    }

    static {
        TABS.register("equipment", () -> CreativeModeTab.builder()
                .title(Component.translatable("itemGroup.xgeneration.equipment"))
                .icon(() -> new net.minecraft.world.item.ItemStack(dev.xgeneration.cyclops.Cyclops.VISOR.get()))
                .displayItems((params, output) -> {
                    dev.xgeneration.feral.WolverineSuits.fillTab(output);
                    dev.xgeneration.feral.FangSuits.fillTab(output);
                    dev.xgeneration.colossus.ColossusSuits.fillTab(output);
                    dev.xgeneration.nightcrawler.NightcrawlerSuits.fillTab(output);
                    dev.xgeneration.beast.BeastSuits.fillTab(output);
                    dev.xgeneration.iceman.IcemanSuits.fillTab(output);
                    dev.xgeneration.shadowcat.ShadowcatSuits.fillTab(output);
                    dev.xgeneration.storm.StormSuits.fillTab(output);
                    dev.xgeneration.magneto.MagnetoSuits.fillTab(output);
                    dev.xgeneration.deadpool.DeadpoolSuits.fillTab(output);
                    dev.xgeneration.hulk.JuggernautSuits.fillTab(output);
                    dev.xgeneration.cyclops.Cyclops.fillTab(output);
                    dev.xgeneration.clothing.BusinessSuit.fillTab(output);
                }).build());
    }

    public XGeneration() {
        IEventBus bus = FMLJavaModLoadingContext.get().getModEventBus();
        // All three Angel channels must register at construction, before Forge locks networking.
        dev.xgeneration.flight.AeroFlightEngine.init(bus);
        dev.xgeneration.angel.AngelCombatNetwork.init();
        TABS.register(bus);
        dev.xgeneration.clothing.BusinessSuit.register(bus);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(XGeneration::ignoreRemovedTailoringMappings);
        dev.xgeneration.genetics.Genetics.register(bus);
        dev.xgeneration.genetics.Terrigen.register(bus);
        dev.xgeneration.jean.JeanNpc.register(bus);
        dev.xgeneration.mutant.MutantMobs.register(bus);
        dev.xgeneration.sentinel.HeavySentinel.register(bus);
        dev.xgeneration.sentinel.FactoryControls.register(bus);
        dev.xgeneration.sentinel.MutantAlert.register(bus);
        MagnetoPreview.register(bus);
        dev.xgeneration.magneto.MagnetoSuits.register(bus);
        dev.xgeneration.deadpool.DeadpoolSuits.register(bus);
        Apocalypse.init(bus);
        Phoenix.init(bus);
        dev.xgeneration.xavier.XavierAbility.init(bus);
        dev.xgeneration.cyclops.Cyclops.init(bus);
        dev.xgeneration.colossus.Colossus.init(bus);
        dev.xgeneration.nightcrawler.Nightcrawler.init(bus);
        dev.xgeneration.beast.Beast.init(bus);
        dev.xgeneration.beast.BeastHuman.init(bus);
        dev.xgeneration.beast.BeastSuits.init(bus);
        dev.xgeneration.iceman.IcemanSuits.init(bus);
        dev.xgeneration.storm.Storm.init(bus);
        dev.xgeneration.storm.StormSuits.init(bus);
        dev.xgeneration.iceman.Iceman.init(bus);
        dev.xgeneration.shadowcat.Shadowcat.init(bus);
        dev.xgeneration.shadowcat.ShadowcatSuits.init(bus);
        dev.xgeneration.sunspot.SunspotBlocks.register(bus);
        dev.xgeneration.sunspot.SolarFire.init(bus);
        dev.xgeneration.captain.Captain.register(bus);
        dev.xgeneration.nightcrawler.NightcrawlerSuits.init(bus);
        dev.xgeneration.colossus.ColossusSuits.init(bus);
        dev.xgeneration.feral.FeralAbility.init(bus);
        dev.xgeneration.feral.ImplantChamber.register(bus);
        dev.xgeneration.feral.AlloyFurnace.register(bus);
        dev.xgeneration.feral.WolverineSuits.register(bus);
        dev.xgeneration.feral.FangSuits.register(bus);
        dev.xgeneration.quicksilver.Quicksilver.init();
        dev.xgeneration.blackbolt.BlackBolt.init(bus);
        dev.xgeneration.scarletwitch.ScarletWitch.init(bus);
        dev.xgeneration.hulk.Hulk.init(bus);
        dev.xgeneration.weapon.DesertEagle.init(bus);
        dev.xgeneration.weapon.Shotgun.init(bus);
        dev.xgeneration.weapon.Gatling.init(bus);
        dev.xgeneration.weapon.Grenade.init(bus);
        dev.xgeneration.weapon.DeadpoolKatana.init(bus);
        dev.xgeneration.jeangrey.JeanGrey.init(bus);
        dev.xgeneration.deadpool.Deadpool.init(bus);
        dev.xgeneration.flight.AngelFlightGene.init();
        dev.xgeneration.flight.FlightTestAccess.init();
    }

    // Experimental wardrobe saves may still contain these now-unregistered entries.
    private static void ignoreRemovedTailoringMappings(net.minecraftforge.registries.MissingMappingsEvent event) {
        ResourceLocation table = id("tailoring_table");
        for (var entry : event.getMappings(Registries.BLOCK, ID)) {
            if (table.equals(entry.getKey())) entry.ignore();
        }
        for (var entry : event.getMappings(Registries.ITEM, ID)) {
            if (table.equals(entry.getKey()) || id("tailoring_cloth").equals(entry.getKey())
                    || id("tailoring_pigment").equals(entry.getKey())
                    || id("gene_collector").equals(entry.getKey())) entry.ignore();
        }
        for (var entry : event.getMappings(Registries.MENU, ID)) {
            if (table.equals(entry.getKey())) entry.ignore();
        }
    }

    public static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(ID, path);
    }
}
