package dev.xgeneration.apocalypse;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.xgeneration.XGeneration;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderPlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Giant form scales the player's own vanilla body, skin, and equipped armor instead of
 * replacing them with a forced Apocalypse suit mesh.
 */
public final class ApocalypseClient {
    private static final float GIANT_SCALE = 1.75F;

    private ApocalypseClient() {}

    static boolean giantVisible(AbstractClientPlayer p) {
        return p != null && p.isAlive() && !p.isSpectator() && !p.isInvisible()
            && Apocalypse.worn(p) && (ApocalypseGiantForm.active(p) || ApocalypseMindGiantClient.active(p.getId()));
    }

    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
    public static final class Projection {
        private static int scaledDepth;

        private Projection() {}

        @SubscribeEvent(priority = EventPriority.LOWEST)
        public static void pre(RenderPlayerEvent.Pre event) {
            if (!(event.getEntity() instanceof AbstractClientPlayer p) || !giantVisible(p)) return;
            PoseStack poses = event.getPoseStack();
            poses.pushPose();
            poses.scale(GIANT_SCALE, GIANT_SCALE, GIANT_SCALE);
            scaledDepth++;
        }

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public static void post(RenderPlayerEvent.Post event) {
            if (scaledDepth <= 0) return;
            scaledDepth--;
            event.getPoseStack().popPose();
        }
    }
}
