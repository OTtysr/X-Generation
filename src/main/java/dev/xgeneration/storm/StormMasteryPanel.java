package dev.xgeneration.storm;

import dev.xgeneration.MasteryPanel.Meter;
import dev.xgeneration.MasteryPanel.Progress;
import java.util.List;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;

public final class StormMasteryPanel {
    private StormMasteryPanel() {}

    public static Progress progress(LocalPlayer player) {
        if(!Storm.powered(player))return null;
        String TEXT="gui.xgeneration.storm.mastery.";
        var progress=StormProgression.progress(player);
        int level=progress.level(),overflow=progress.overflowPoints(),target=StormProgression.OVERLOAD_POINTS;
        int sparks=StormControls.sparkFxTicks(player),sparkSeconds=(sparks+19)/20;
        var meters=level==1?List.of(
            Meter.count(TEXT+"flight",progress.seconds(),StormProgression.FLIGHT_SECONDS),
            Meter.count(TEXT+"wind",progress.wind(),StormProgression.WIND_HITS),
            Meter.count(TEXT+"lightning",progress.lightning(),StormProgression.LIGHTNING_HITS))
            :List.of(sparks>0?new Meter(Component.translatable(TEXT+"sparking",sparkSeconds),sparks,StormProgression.SPARKING_TICKS)
                :Meter.count(TEXT+"overflow",overflow,target));
        Component title=Component.translatable(TEXT+"title",level);
        List<Component> lines=level==1
                ? List.of(title,
                        Component.translatable(TEXT+"flight_full",progress.seconds(),StormProgression.FLIGHT_SECONDS),
                        Component.translatable(TEXT+"wind_full",progress.wind(),StormProgression.WIND_HITS),
                        Component.translatable(TEXT+"lightning_full",progress.lightning(),StormProgression.LIGHTNING_HITS),
                        Component.translatable(TEXT+"hint"))
                : List.of(title,
                        sparks>0 ? Component.translatable(TEXT+"sparking",sparkSeconds)
                                : Component.translatable(TEXT+"overflow_full",overflow,target),
                        Component.translatable(TEXT+"cost_discount"),
                        Component.translatable(TEXT+(sparks>0 ? "sparking_active" : "overflow_hint")),
                        level==2 ? Component.translatable(TEXT+"unlock_three",target)
                                : Component.translatable(TEXT+"sparking_repeat",target));
        return new Progress(level,3,meters,lines);
    }
}
