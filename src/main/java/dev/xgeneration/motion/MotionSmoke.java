package dev.xgeneration.motion;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import static dev.xgeneration.motion.MotionMixer.*;

/** Explicit smoke test against both models baked by the running client. No world required. */
@Mod.EventBusSubscriber(modid="xgeneration",value=Dist.CLIENT)
public final class MotionSmoke {
    private static boolean finished;
    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if(finished || !Boolean.getBoolean("xgeneration.motionSmoke") || event.phase!=TickEvent.Phase.END) return;
        Minecraft mc=Minecraft.getInstance();
        if(!(mc.screen instanceof TitleScreen) || mc.getOverlay()!=null || mc.level!=null) return;
        finished=true;
        try {
            for(boolean slim:new boolean[]{false,true}) {
                var model=new PlayerModel<>(mc.getEntityModels().bakeLayer(slim ? ModelLayers.PLAYER_SLIM : ModelLayers.PLAYER),slim);
                var track=new MotionTrack();
                track.update(new Input(1,.8,0,0,0,1,1,Grip.FREE,false));
                track.sample(1);
                track.swap(false,0,true,1,.42,.28);
                float original=model.rightArm.xRot;
                for(int frame=1;frame<=120;frame++) {
                    var pose=track.sample(1+frame/6.0);
                    Runnable restore=PlayerMotion.applyPose(model,pose);
                    if(Math.abs(model.rightArm.xRot-original-pose.rightPitch())>1e-5 ||
                       model.rightSleeve.xRot!=model.rightArm.xRot ||
                       model.leftSleeve.zRot!=model.leftArm.zRot ||
                       model.jacket.yRot!=model.body.yRot) throw new IllegalStateException("overlay");
                    restore.run();
                    if(model.rightArm.xRot!=original) throw new IllegalStateException("leak");
                }
            }
            System.out.println("MOTION_SMOKE_PASS 240 baked model frames");
        } finally {
            mc.stop();
        }
    }
}
