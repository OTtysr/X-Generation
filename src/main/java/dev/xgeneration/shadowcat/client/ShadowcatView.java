package dev.xgeneration.shadowcat.client;

import dev.xgeneration.XGeneration;
import dev.xgeneration.shadowcat.Shadowcat;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderBlockScreenEffectEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Native inside-solid view, without removing walls, moving the camera, or changing the player. */
@Mod.EventBusSubscriber(modid=XGeneration.ID, value=Dist.CLIENT)
public final class ShadowcatView {
    private static final TagKey<Block> IMPASSABLE=TagKey.create(Registries.BLOCK,XGeneration.id("shadowcat_phase_immune"));
    private ShadowcatView() {}

    public static boolean protectedBlock(BlockState state) {
        return state.is(Blocks.BEDROCK) || state.is(IMPASSABLE);
    }
    public static boolean caveView(Camera camera) {
        var mc=Minecraft.getInstance();
        var player=mc.player;
        var level=mc.level;
        if(player==null || level==null || mc.screen!=null || !mc.isWindowActive()
                || camera!=mc.gameRenderer.getMainCamera() || camera.getEntity()!=player
                || camera.isDetached() || !mc.options.getCameraType().isFirstPerson()
                || player.isSpectator() || !player.isAlive() || !Shadowcat.active(player)) return false;
        var eye=camera.getPosition();
        var pos=BlockPos.containing(eye);
        var border=level.getWorldBorder();
        if(eye.x<=border.getMinX() || eye.x>=border.getMaxX() || eye.z<=border.getMinZ() || eye.z>=border.getMaxZ()
                || level.isOutsideBuildHeight(pos) || level.getChunkForCollisions(pos.getX()>>4,pos.getZ()>>4)==null) return false;
        var state=level.getBlockState(pos);
        if(protectedBlock(state) || !state.isSolidRender(level,pos) || !state.isViewBlocking(level,pos)) return false;
        var local=eye.subtract(pos.getX(),pos.getY(),pos.getZ());
        for(var box:state.getCollisionShape(level,pos,CollisionContext.of(player)).toAabbs())
            if(box.contains(local)) return true;
        return false;
    }

    @SubscribeEvent public static void blockOverlay(RenderBlockScreenEffectEvent event) {
        var mc=Minecraft.getInstance();
        // Keep fire, fluid, and any protected-block overlay selected by vanilla.
        if(event.getPlayer()==mc.player && event.getOverlayType()==RenderBlockScreenEffectEvent.OverlayType.BLOCK
                && !protectedBlock(event.getBlockState()) && caveView(mc.gameRenderer.getMainCamera()))
            event.setCanceled(true);
    }
}
