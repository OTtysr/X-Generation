package dev.xgeneration.shadowcat.client;

import dev.xgeneration.MasteryPanel.Meter;
import dev.xgeneration.MasteryPanel.Progress;
import dev.xgeneration.shadowcat.ShadowcatProgress;
import java.util.List;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;

public final class ShadowcatMasteryPanel {
    private ShadowcatMasteryPanel() {}

    public static Progress progress(LocalPlayer player) {
        String key="gui.xgeneration.shadowcat.";
        int count=ShadowcatProgress.count(player),max=ShadowcatProgress.REQUIRED;
        int level=count>=max?2:1;
        return new Progress(level,2,List.of(Meter.count(key+"walls",count,max)),
            List.of(Component.translatable(key+"mastery",level),Component.translatable(key+"sites",count,max),
                Component.translatable(key+(level==2?"unlocked":"goal"))));
    }
}
