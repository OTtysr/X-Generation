package dev.xgeneration.apocalypse;

import dev.xgeneration.client.ShaderCompat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Locally reconstructed pressure front. The server sends one start packet, not a particle packet per arc. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class ApocalypseTremorClient {
    private record Seen(ApocalypseTremor.Front front, long start) {}
    private static final Map<UUID,Seen> FRONTS=new LinkedHashMap<>();
    private static final BlockParticleOption CHIPS =
            new BlockParticleOption(ParticleTypes.BLOCK, Blocks.POLISHED_BASALT.defaultBlockState());
    private ApocalypseTremorClient() {}

    static void receive(ApocalypseTremor.Front f) {
        var level=Minecraft.getInstance().level;
        if (level==null || !level.dimension().location().equals(f.dimension())) return;
        FRONTS.remove(f.owner());
        if (!f.stop()) {
            if (FRONTS.size()>=16) FRONTS.remove(FRONTS.keySet().iterator().next());
            FRONTS.put(f.owner(),new Seen(f,level.getGameTime()));
        }
    }

    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) { FRONTS.clear(); }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase!=TickEvent.Phase.END || FRONTS.isEmpty()) return;
        var mc=Minecraft.getInstance();
        var level=mc.level;
        if (level==null || mc.player==null) { FRONTS.clear(); return; }
        var it=FRONTS.values().iterator();
        while (it.hasNext()) {
            Seen seen=it.next();
            var f=seen.front;
            long age=level.getGameTime()-seen.start;
            if (age<0 || age>=ApocalypseTremor.FINISH || !f.dimension().equals(level.dimension().location())) {
                it.remove(); continue;
            }
            int travel=(int)(age%ApocalypseTremor.GAP);
            if (travel>=ApocalypseTremor.STEPS || mc.player.distanceToSqr(f.center())>64*64) continue;
            double r=ApocalypseTremor.radius(f.giant(),travel+.65);
            int n=f.giant()?18:11;
            for (int i=0;i<n;i++) {
                double a=(i+.38*travel)*Math.PI*2/n;
                Vec3 point=f.center().add(Math.cos(a)*r,.12,Math.sin(a)*r);
                if (!level.hasChunkAt(BlockPos.containing(point))) continue;
                level.addParticle(CHIPS,point.x,point.y,point.z,Math.cos(a)*.13,
                        .13+level.random.nextDouble()*(age>=24?.6:.28),Math.sin(a)*.13);
            }
        }
    }

    @SubscribeEvent public static void world(RenderLevelStageEvent event) {
        if (event.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES || FRONTS.isEmpty() || ShaderCompat.shadowPass()) return;
        var mc=Minecraft.getInstance();
        if (mc.level==null) return;
        Vec3 eye=event.getCamera().getPosition();
        var stack=event.getPoseStack();
        var buffers=mc.renderBuffers().bufferSource();
        var type=ShaderCompat.lightning();
        var vertices=ShaderCompat.lightBuffer(buffers, type);
        for (Seen seen:FRONTS.values()) {
            var f=seen.front;
            if (!mc.level.dimension().location().equals(f.dimension()) || eye.distanceToSqr(f.center())>112*112) continue;
            double age=mc.level.getGameTime()-seen.start+event.getPartialTick();
            if (age<0 || age>=ApocalypseTremor.FINISH) continue;
            int pulse=(int)age/ApocalypseTremor.GAP;
            double step=age-pulse*ApocalypseTremor.GAP;
            if (step>=ApocalypseTremor.STEPS) continue;
            double r=ApocalypseTremor.radius(f.giant(),step+.45);
            float fade=(float)Math.min(1,(ApocalypseTremor.STEPS-step)*.85);
            stack.pushPose();
            stack.translate(f.center().x-eye.x,f.center().y-eye.y+.105,f.center().z-eye.z);
            Matrix4f mat=stack.last().pose();
            int n=f.giant()?96:64;
            double h=(f.giant()?1.22:.72)*(pulse==2?1.5:1);
            double width=f.giant()?1.2:.75;
            // Broad, translucent upturned crest and a much narrower, broken white rim.
            for (int i=0;i<n;i++) {
                double a=i*2*Math.PI/n,b=(i+1)*2*Math.PI/n;
                double lip=h*(.42+.52*Math.pow(Math.sin(7*a+pulse),4));
                arc(vertices,mat,a,b,Math.max(0,r-width),r,lip,.04,pulse,fade*.38f);
                if (i%8!=0) arc(vertices,mat,a,b,Math.max(0,r-.18),r+.04,.22,.03,pulse,fade*.88f);
            }
            stack.popPose();
        }
        buffers.endBatch(type);
    }

    private static void arc(VertexConsumer v, Matrix4f mat,double a,double b,double inner,double outer,
                            double innerY,double outerY,int pulse,float alpha) {
        point(v,mat,a,inner,innerY,pulse,alpha*.28f);
        point(v,mat,b,inner,innerY,pulse,alpha*.28f);
        point(v,mat,b,outer,outerY,pulse,alpha);
        point(v,mat,a,outer,outerY,pulse,alpha);
    }

    private static void point(VertexConsumer v, Matrix4f mat,double a,double r,double y,int pulse,float alpha) {
        v.vertex(mat,(float)(r*Math.cos(a)),(float)y,(float)(r*Math.sin(a)))
                .color(pulse==2?1f:.63f,pulse==2?.73f:.9f,pulse==2?.45f:1f,alpha).endVertex();
    }
}
