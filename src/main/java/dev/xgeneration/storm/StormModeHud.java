package dev.xgeneration.storm;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import net.threetag.palladium.client.screen.AbilityBarRenderer;
import net.threetag.palladium.client.screen.power.ListPowerTab;
import net.threetag.palladium.client.screen.power.PowersScreen;
import net.threetag.palladium.power.PowerManager;
import net.threetag.palladium.power.ability.Ability;
import net.threetag.palladium.power.ability.AbilityInstance;
import net.threetag.palladium.util.property.PalladiumProperty;

/** Change the existing Palladium slots, not their keys or the shared data pack. */
final class StormModeHud {
    private StormModeHud() {}

    static void sync(Player player,boolean lightning) {
        Minecraft mc=Minecraft.getInstance();
        if (player==null || player!=mc.player) return;
        var holder=PowerManager.getPowerHandler(player).map(handler->handler.getPowerHolders().get(Storm.ID)).orElse(null);
        if (holder==null) return;
        var abilities=holder.getAbilities();
        var curtain=abilities.get("wind_curtain");
        var fog=abilities.get("ground_fog");
        var rain=abilities.get("conductive_rain");
        var cloud=abilities.get("rolling_thundercloud");
        var vortex=abilities.get("reverse_vortex");
        boolean barChanged=setHidden(curtain,Ability.HIDDEN_IN_BAR,lightning)
                | setHidden(fog,Ability.HIDDEN_IN_BAR,lightning)
                | setHidden(rain,Ability.HIDDEN_IN_BAR,!lightning)
                | setHidden(vortex,Ability.HIDDEN_IN_BAR,lightning)
                | setHidden(cloud,Ability.HIDDEN_IN_BAR,!lightning);
        boolean powersChanged=setHidden(curtain,Ability.HIDDEN_IN_GUI,lightning)
                | setHidden(fog,Ability.HIDDEN_IN_GUI,lightning)
                | setHidden(rain,Ability.HIDDEN_IN_GUI,!lightning)
                | setHidden(vortex,Ability.HIDDEN_IN_GUI,lightning)
                | setHidden(cloud,Ability.HIDDEN_IN_GUI,!lightning)
                | setHidden(abilities.get("wind_drill"),Ability.HIDDEN_IN_GUI,lightning);
        if (barChanged) AbilityBarRenderer.updateCurrentLists();
        // Normally the mode wheel closes before Powers opens. If its server reply arrives late,
        // rebuild only the open Storm list using Palladium's public tab lifecycle.
        if (powersChanged && mc.screen instanceof PowersScreen screen && screen.selectedTab instanceof ListPowerTab tab
                && tab.getTitle().equals(holder.getPower().getName())) {
            tab.onClosed();
            tab.onOpened();
        }
    }

    private static boolean setHidden(AbilityInstance ability,PalladiumProperty<Boolean> property,boolean hidden) {
        if (ability==null || Boolean.TRUE.equals(ability.getProperty(property))==hidden) return false;
        // getProperty prefers an instance override. Registering here writes this local holder only;
        // unlike changing the shared ability configuration, it affects no server or other power.
        ability.getPropertyManager().register(property,hidden);
        return true;
    }
}
