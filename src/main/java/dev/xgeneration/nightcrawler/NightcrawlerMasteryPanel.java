package dev.xgeneration.nightcrawler;

import dev.xgeneration.MasteryPanel.Meter;
import dev.xgeneration.MasteryPanel.Progress;
import java.util.List;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;

public final class NightcrawlerMasteryPanel {
    private NightcrawlerMasteryPanel() {}

    public static Progress progress(LocalPlayer player) {
        int n=NightcrawlerControls.syncedBlinkCount();
        int team=NightcrawlerProgress.TEAM_AT,cap=NightcrawlerProgress.CAP_AT;
        int level=n<team?1:n<cap?2:3;
        var meter=Meter.count("hud.xgeneration.nightcrawler.practice",n,level==1?team:cap);
        return new Progress(level,3,List.of(meter),List.of(meter.label(),
            Component.translatable("gui.xgeneration.nightcrawler.goals",team,cap,NightcrawlerProgress.MAX_CAP)));
    }
}
