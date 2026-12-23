package dev.xgeneration.iceman.client;

import dev.xgeneration.MasteryPanel.Meter;
import dev.xgeneration.MasteryPanel.Progress;
import dev.xgeneration.iceman.IceStatus;
import dev.xgeneration.iceman.Iceman;
import java.util.List;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;

public final class IceMasteryPanel {
    private IceMasteryPanel() {}

    public static Progress progress(LocalPlayer player) {
        if(!Iceman.powered(player))return null;
        String key="gui.xgeneration.iceman.";
        int level=Iceman.level(player);
        int trail=IceStatus.clientTrailSteps(),blocked=IceStatus.clientProjectileBlocked()?1:0;
        int shots=IceStatus.clientMasteryProjectiles(),frozen=IceStatus.clientMasteryFrozenTargets();
        var meters=level==1
            ?List.of(Meter.count(key+"steps",trail,Iceman.TRAIL_MASTERY),Meter.count(key+"guard",blocked,1))
            :List.of(Meter.count(key+"guard",shots,Iceman.ELITE_PROJECTILE_MASTERY),
                Meter.count(key+"freeze",frozen,Iceman.ELITE_SHELL_MASTERY));
        return new Progress(level,3,meters,List.of(Component.translatable(key+"progress",level),
            Component.translatable("gui.xgeneration.mastery.level",2),
            Component.translatable(key+"trail",trail,Iceman.TRAIL_MASTERY),
            Component.translatable(key+"blocked",blocked,1),
            Component.translatable("gui.xgeneration.mastery.level",3),
            Component.translatable(key+"projectiles",shots,Iceman.ELITE_PROJECTILE_MASTERY),
            Component.translatable(key+"frozen_targets",frozen,Iceman.ELITE_SHELL_MASTERY)));
    }
}
