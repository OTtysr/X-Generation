package dev.xgeneration.colossus;

import dev.xgeneration.XGeneration;
import dev.xgeneration.client.ShaderCompat;
import com.mojang.blaze3d.vertex.BufferBuilder;
import net.minecraft.client.renderer.MultiBufferSource;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class ColossusGroundWaveClient {
    private static final double RADIUS=4.25, GRAVITY=.04, DRAG=.98;
    private static final int MAX_AGE=26, MAX_WAVES=4;
    private static final MultiBufferSource.BufferSource EFFECTS=MultiBufferSource.immediate(new BufferBuilder(8192));
    private static final List<Wave> WAVES=new ArrayList<>();

    private record Tile(BlockPos ground,BlockState material,double delay,float[] heights) {}
    private record Wave(ClientLevel world,net.minecraft.world.phys.Vec3 origin,long start,List<Tile> tiles,double end) {}

    private ColossusGroundWaveClient(){}

    static void play(ColossusGroundWave.Packet msg){
        var level=Minecraft.getInstance().level;
        if(level==null||!level.dimension().location().equals(msg.dimension()))return;
        var origin=msg.origin();
        var center=BlockPos.containing(origin.x,origin.y-.03,origin.z);
        var tiles=new ArrayList<Tile>();
        double end=0;
        for(int dz=-4;dz<=4;dz++)for(int dx=-4;dx<=4;dx++){
            // Leave a fixed five-block plus underneath the stomp.
            if(Math.abs(dx)+Math.abs(dz)<=1)continue;
            var column=center.offset(dx,0,dz);
            if(!level.hasChunkAt(column))continue;
            double radius=Math.hypot(column.getX()+.5-origin.x,column.getZ()+.5-origin.z);
            if(radius<.70||radius>RADIUS)continue;
            for(int dy=1;dy>=-2;dy--){
                var at=column.above(dy);
                var block=level.getBlockState(at);
                if(block.getRenderShape()!=RenderShape.MODEL||block.hasBlockEntity()||!block.getFluidState().isEmpty()
                    ||!Block.isShapeFullBlock(block.getCollisionShape(level,at)))continue;
                // Only cover exposed surfaces with vertical travel space; never punch holes.
                if(!level.getBlockState(at.above()).getCollisionShape(level,at.above()).isEmpty()
                    ||!level.getBlockState(at.above(2)).getCollisionShape(level,at.above(2)).isEmpty())continue;

                double delay=(radius-.70)*3.0;
                float[] path=hop(.390-.017*radius);
                tiles.add(new Tile(at,block,delay,path));
                end=Math.max(end,delay+path.length);
                break;
            }
        }
        end=Math.max(end,27);
        if(WAVES.size()>=MAX_WAVES)WAVES.remove(0);
        WAVES.add(new Wave(level,origin,level.getGameTime(),tiles,end));
    }

    // Same per-tick gravity and damping as a falling sand entity; only the initial impulse differs.
    private static float[] hop(double impulse){
        float[] path=new float[MAX_AGE];
        double y=0, velocity=impulse;
        for(int i=1;i<MAX_AGE;i++){
            velocity-=GRAVITY;
            y+=velocity;
            velocity*=DRAG;
            if(y<=0)return java.util.Arrays.copyOf(path,i+1);
            path[i]=(float)y;
        }
        return path;
    }

    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event){
        WAVES.clear();
    }



    private static final net.minecraft.resources.ResourceLocation CRACK=XGeneration.id("textures/misc/colossus_stomp_crack.png");
    private static final double CRACK_RADIUS=1.95;
    private static void crack(Wave wave,double age,com.mojang.blaze3d.vertex.PoseStack pose,
                              net.minecraft.client.renderer.MultiBufferSource buffers,net.minecraft.world.phys.Vec3 camera){
        if(age<=0||age>=27)return;
        var center=wave.origin;
        int y=BlockPos.containing(center.x,center.y-.03,center.z).getY();
        int alpha=(int)(255*Math.min(1,Math.min(age/.8,(27-age)/11)));
        // A single projected decal. Clip it to exposed surfaces so it never hangs above holes.
        int rotation=Math.floorMod(net.minecraft.util.Mth.getSeed(BlockPos.containing(center)),4);
        double left=center.x-CRACK_RADIUS,front=center.z-CRACK_RADIUS,span=2*CRACK_RADIUS;
        var quad=buffers.getBuffer(net.minecraft.client.renderer.RenderType.entityTranslucent(CRACK));
        var m=pose.last();
        for(int z=(int)Math.floor(front);z<front+span;z++)for(int x=(int)Math.floor(left);x<left+span;x++){
            var p=new BlockPos(x,y,z);
            var world=wave.world;
            var block=world.getBlockState(p);
            if(!block.getFluidState().isEmpty()||!Block.isShapeFullBlock(block.getCollisionShape(world,p))
               ||!world.getBlockState(p.above()).getCollisionShape(world,p.above()).isEmpty())continue;
            int light=LevelRenderer.getLightColor(world,p.above());
            for(int i=0;i<4;i++){
                double wx=i>=2?Math.min(x+1,left+span):Math.max(x,left);
                double wz=i==1||i==2?Math.min(z+1,front+span):Math.max(z,front);
                float u=(float)((wx-left)/span),v=(float)((wz-front)/span);
                for(int r=0;r<rotation;r++){float old=u;u=1-v;v=old;}
                quad.vertex(m.pose(),(float)(wx-camera.x),(float)(y+1.006-camera.y),(float)(wz-camera.z))
                    .color(255,255,255,alpha).uv(u,v).overlayCoords(OverlayTexture.NO_OVERLAY)
                    .uv2(light).normal(m.normal(),0,1,0).endVertex();
            }
        }
    }

    @SubscribeEvent public static void render(RenderLevelStageEvent e){
        if(e.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES||WAVES.isEmpty())return;
        var mc=Minecraft.getInstance();
        var level=mc.level;
        if(level==null){WAVES.clear();return;}
        double now=level.getGameTime()+e.getPartialTick();
        WAVES.removeIf(wave->wave.world!=level||now>wave.start+wave.end);
        var pose=e.getPoseStack();
        var camera=e.getCamera().getPosition();
        var buffers=EFFECTS;
        boolean shadow=ShaderCompat.shadowPass();
        for(var wave:WAVES){
            double waveAge=now-wave.start;
            if(!shadow)crack(wave,waveAge,pose,buffers,camera);
            for(var tile:wave.tiles){
                double age=waveAge-tile.delay;
                if(age<=0||age>=tile.heights.length-1)continue;
                var at=tile.ground;
                if(!level.getBlockState(at).equals(tile.material))continue;
                int i=(int)age;
                double t=age-i;
                double y=tile.heights[i]+(tile.heights[i+1]-tile.heights[i])*t;
                if(y<.002)continue;
                pose.pushPose();
                // Full voxel, no spin or sideways travel; it settles on its original cell.
                pose.translate(at.getX()-camera.x,at.getY()+y-camera.y,at.getZ()-camera.z);
                int light=LevelRenderer.getLightColor(level,at.above());
                mc.getBlockRenderer().renderSingleBlock(tile.material,pose,buffers,light,OverlayTexture.NO_OVERLAY);
                pose.popPose();
            }
        }
        // Flush this event's own block models and crack decal before the terrain pass changes.
        buffers.endBatch();
    }
}