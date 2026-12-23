package dev.xgeneration.magneto.client;

import dev.xgeneration.MasteryPanel.Meter;
import dev.xgeneration.MasteryPanel.Progress;
import dev.xgeneration.magneto.MagnetoProgression;
import java.util.List;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;

public final class MagnetoMasteryPanel {
    private MagnetoMasteryPanel() {}

    public static Progress progress(LocalPlayer player) {
        String key="gui.xgeneration.magneto.mastery.";
        var p=MagnetoProgression.Client.progress(player);
        int r=MagnetoProgression.REFLECT_REQUIRED,h=MagnetoProgression.HIT_REQUIRED;
        return new Progress(p.complete()?2:1,2,List.of(
            Meter.count(key+"reflect",p.returns(),r),Meter.count(key+"hit",p.impacts(),h)),
            List.of(Component.translatable("ability.xgeneration.magneto.mastery_two"),
                Component.translatable(key+"reflect_hint",p.returns(),r),
                Component.translatable(key+"hit_hint",p.impacts(),h)));
    }
}
