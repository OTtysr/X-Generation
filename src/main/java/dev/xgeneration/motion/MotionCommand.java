package dev.xgeneration.motion;

import net.minecraft.client.Minecraft;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid="xgeneration",value=Dist.CLIENT)
public final class MotionCommand {
    static boolean enabled=Boolean.getBoolean("xgeneration.genericMotion");

    @SubscribeEvent
    public static void register(RegisterClientCommandsEvent event) {
        var root=Commands.literal("xmotion");
        root.then(Commands.literal("off").executes(c -> {
            enabled=false;
            var player=Minecraft.getInstance().player;
            if(player!=null) PlayerMotion.publish(player,null);
            c.getSource().sendSystemMessage(Component.literal("Motion OFF"));
            return 1;
        }));
        root.then(Commands.literal("on").executes(c -> {
            enabled=true;
            c.getSource().sendSystemMessage(Component.literal("Motion ON"));
            return 1;
        }));
        for(var clip:MotionMixer.Clip.values()) {
            var action=Commands.literal(clip.name().toLowerCase(java.util.Locale.ROOT));
            for(boolean left:new boolean[]{true,false}) {
                action.then(Commands.literal(left ? "left" : "right").executes(c -> {
                    var p=Minecraft.getInstance().player;
                    if(p==null || !enabled) return 0;
                    return PlayerMotion.track(p).mixer().play(clip,left) ? 1 : 0;
                }));
            }
            root.then(action);
        }
        event.getDispatcher().register(root);
    }
}
