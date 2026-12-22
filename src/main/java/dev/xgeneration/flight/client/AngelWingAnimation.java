package dev.xgeneration.flight.client;

import com.mojang.logging.LogUtils;
import dev.xgeneration.XGeneration;
import dev.xgeneration.angel.client.AngelCombatClient;
import java.util.Map;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Quaternionf;

/** Client-only bridge: a shared library, not a shared performer's timeline. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,bus=Mod.EventBusSubscriber.Bus.MOD,value=Dist.CLIENT)
public final class AngelWingAnimation {
    private static final ResourceLocation FILE=XGeneration.id("animations/angel/angel_wings.animation.json");
    private static final ResourceLocation ATTACK_FILE=XGeneration.id("animations/angel/angel_attacks.animation.json");
    private static AngelWingSampler.Library library;
    private static AngelWingCombatOverlay.Library attackLibrary;
    private record Actor(AngelWingSampler flight,AngelWingCombatOverlay attack) {}
    private static final FlightVisualInstances<Actor> INSTANCES=FlightVisualInstances.register(
            XGeneration.id("angel"),()->library==null ? null : new Actor(new AngelWingSampler(library),
                attackLibrary==null?null:new AngelWingCombatOverlay(attackLibrary)),
            (actor,frame)->actor.flight().advance(frame.snapshot(),frame.player().tickCount));
    private AngelWingAnimation() {}

    /** Only the ordinary white-winged Angel has a controller registered here. */
    public static Map<String,Quaternionf> pose(FlightVisuals.Frame frame) {
        var actor=INSTANCES.forFrame(frame);
        if(actor==null)return Map.of();
        float partial=Math.max(0f,Math.min(1f,frame.partialTick()));
        float age=frame.player().tickCount+partial;
        // Always advance/sample the unchanged authored base FIRST, including during combat.
        // Never write into its cached map: other render passes see the identical locomotion phase.
        var base=actor.flight().sample(frame.snapshot(),age);
        if(actor.attack()==null) return base;
        var signal=AngelCombatClient.pose(frame.player(),partial);
        return actor.attack().apply(base,signal.cue(),signal.age(),age,frame.player().onGround(),AngelCombatClient.sequence(frame.player()));
    }

    @SubscribeEvent public static void registerReload(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener)AngelWingAnimation::reload);
    }
    private static void reload(ResourceManager resources) {
        try(var reader=resources.openAsReader(FILE)){
            var loaded=AngelWingSampler.read(reader);
            AngelWingCombatOverlay.Library attacks=null;
            try(var attackReader=resources.openAsReader(ATTACK_FILE)){
                attacks=AngelWingCombatOverlay.read(attackReader,loaded.sampleClip("idle_folded",0));
                try(var chargeReader=resources.openAsReader(XGeneration.id("animations/angel/angel_charge.animation.json"))) {
                    attacks=AngelWingCombatOverlay.withCharge(attacks,chargeReader);
                }catch(Exception e){LogUtils.getLogger().warn("Charge wing animations unavailable; retaining the four base combat clips",e);}
            }catch(Exception e){
                LogUtils.getLogger().warn("Cannot load {}; using the original wing animation without combat overlay",ATTACK_FILE,e);
            }
            library=loaded;
            attackLibrary=attacks;
            INSTANCES.reset();
        } catch(Exception e) {
            LogUtils.getLogger().warn("Could not load {}; retaining the last valid wing animation, or using the legacy attachment",FILE,e);
        }
    }
}
