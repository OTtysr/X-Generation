package dev.xgeneration.genetics;

import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.AccessibilityOnboardingScreen;
import net.minecraft.client.tutorial.TutorialSteps;
import net.minecraft.core.BlockPos;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class EditorUpgradeSmoke {
    static boolean started;
    static int ticks;
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e) {
        if (!Boolean.getBoolean("xgeneration.upgradeSmoke") || e.phase!=TickEvent.Phase.END) return;
        var mc=Minecraft.getInstance();
        if (mc.screen instanceof AccessibilityOnboardingScreen) {
            mc.options.onboardAccessibility=false;
            mc.setScreen(new TitleScreen());
        }
        if (!started && mc.screen instanceof TitleScreen title){
            started=true;
            mc.options.pauseOnLostFocus=false;
            mc.options.tutorialStep=TutorialSteps.NONE;
            mc.createWorldOpenFlows().loadLevel(title,"UpgradeFromAlpha4");
        }
        if(!started || mc.player==null || mc.getSingleplayerServer()==null || ++ticks!=80)return;
        var p=mc.player.blockPosition();boolean hasEditor=false;
        for(var b:BlockPos.betweenClosed(p.offset(-8,-3,-8),p.offset(8,3,8)))
            if(mc.level.getBlockState(b).is(Genetics.EDITOR.get())){hasEditor=true;break;}
        boolean retained=GeneSurvey.Lineage.PHOENIX.power.equals(Genetics.active(mc.player));
        System.out.println("[UPGRADE-QA] old world loaded, existing editor="+hasEditor+", saved Phoenix power="+retained);
        mc.stop();
    }
}
