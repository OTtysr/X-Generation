package dev.xgeneration.feral;

import dev.xgeneration.MasteryPanel.Meter;
import dev.xgeneration.MasteryPanel.Progress;
import java.util.List;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.threetag.palladium.power.PowerUtil;

/** Compact mastery panel header for Sabretooth (Fang) Level 1 -> Level 2. */
public final class FangMasteryPanel {
    private FangMasteryPanel() {}

    public static Progress progress(LocalPlayer player) {
        if (!PowerUtil.hasPower(player, FangCombat.POWER)) return null;
        String key = "gui.xgeneration.fang.mastery.";
        int value = FangProgression.progress(player);
        int max = FangProgression.REQUIRED;
        int level = FangProgression.level(player);
        return new Progress(
                level,
                FangProgression.MAX_LEVEL,
                List.of(Meter.count(key + "hunt", value, max)),
                List.of(
                        Component.translatable(key + "title", level, FangProgression.MAX_LEVEL),
                        Component.translatable(key + "progress", value, max),
                        Component.translatable(key + (level >= 2 ? "unlocked" : "goal"))
                )
        );
    }
}
