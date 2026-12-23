package dev.xgeneration.magneto.client;

import dev.xgeneration.XGeneration;
import dev.xgeneration.magneto.MagnetoPreview;
import net.minecraft.client.Minecraft;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.client.screen.power.ListPowerTab;
import net.threetag.palladium.client.screen.power.PowersScreen;
import net.threetag.palladium.power.PowerManager;
import net.threetag.palladium.power.ability.Ability;
import net.threetag.palladium.power.ability.AbilityInstance;
import net.threetag.palladium.util.property.PalladiumProperty;

/** 4.5.x has no hidden_when_locked property; use the native server-synced unlock state. */
@Mod.EventBusSubscriber(modid=XGeneration.ID, value=Dist.CLIENT)
public final class MagnetoMasteryVisibility {
    private MagnetoMasteryVisibility() {}
    @SubscribeEvent public static void afterTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        var mc = Minecraft.getInstance();
        if (mc.player == null) return;
        var holder = PowerManager.getPowerHandler(mc.player).map(h -> h.getPowerHolders().get(MagnetoPreview.POWER_ID)).orElse(null);
        if (holder == null) return;
        var thrall = holder.getAbilities().get(MagnetoPreview.THRALL);
        boolean listChanged = hideLocked(thrall, Ability.HIDDEN_IN_GUI);
        if (listChanged && mc.screen instanceof PowersScreen screen && screen.selectedTab instanceof ListPowerTab tab
                && tab.getTitle().equals(holder.getPower().getName())) {
            tab.onClosed();
            tab.onOpened();
        }
    }
    private static boolean hideLocked(AbilityInstance ability, PalladiumProperty<Boolean> property) {
        if (ability == null || Boolean.TRUE.equals(ability.getProperty(property)) == !ability.isUnlocked()) return false;
        ability.getPropertyManager().register(property, !ability.isUnlocked());
        return true;
    }
}
