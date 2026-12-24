package dev.xgeneration.cyclops;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.kosmx.playerAnim.api.firstPerson.FirstPersonMode;
import dev.xgeneration.XGeneration;
import dev.xgeneration.client.ShaderCompat;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** A visual-only optic anchor sampled from the final rendered head, not a server damage ray. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class CyclopsEyeAnchor {
    private static final float PIXEL=1f/16f;
    private static final float BARE_EYE_Y=-3.5f*PIXEL, BARE_EYE_Z=-4.16f*PIXEL;
    private static final double VANILLA_PLAYER_SCALE=.9375;
    private static final Map<AbstractClientPlayer,HeadSample> WORLD_HEADS=new IdentityHashMap<>();
    private static final Matrix4f INVERSE_WORLD_POSE=new Matrix4f();
    private static ClientLevel scene;
    private static long frame,inverseFrame=-1;
    private static Vec3 sampledCamera=Vec3.ZERO;

    public record Anchor(Vec3 origin,Vec3 forward,Vec3 right,boolean modelSample,boolean firstPerson) {}
    private record HeadSample(Vector3f optic,Vector3f forward,Vector3f right,float partial) {}

    private CyclopsEyeAnchor() {}

    @Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        @SubscribeEvent public static void layers(EntityRenderersEvent.AddLayers event){
            for(String skin:event.getSkins())if(event.getSkin(skin) instanceof PlayerRenderer renderer)
                renderer.addLayer(new Sampler(renderer));
        }
    }

    @SubscribeEvent public static void beginFrame(TickEvent.RenderTickEvent event){
        if(event.phase!=TickEvent.Phase.START)return;
        frame++;
        inverseFrame=-1;
        WORLD_HEADS.clear();
        scene=Minecraft.getInstance().level;
    }

    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event){
        WORLD_HEADS.clear();
        scene=null;
        inverseFrame=-1;
    }

    // Player layers render with the fully animated body/root/head pose already
    // composed. Invert the exact world view after the entity pass, as Storm's
    // native palm sampler does. A shadow or another frame cannot overwrite it.
    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void afterEntities(RenderLevelStageEvent event){
        if(event.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES || ShaderCompat.shadowPass()
                || WORLD_HEADS.isEmpty())return;
        Matrix4f matrix=event.getPoseStack().last().pose();
        float determinant=matrix.determinant();
        if(!Float.isFinite(determinant) || Math.abs(determinant)<1e-8f)return;
        INVERSE_WORLD_POSE.set(matrix).invert();
        sampledCamera=event.getCamera().getPosition();
        inverseFrame=frame;
    }

    /** Returns a world-space origin/axes for the actual player optic. Mobs keep their own beam anchors. */
    public static Anchor sample(ClientLevel level,int ownerId,float partial){
        if(level==null || !(level.getEntity(ownerId) instanceof AbstractClientPlayer player)
                || !player.isAlive() || player.isRemoved() || player.isSpectator())return null;
        var mc=Minecraft.getInstance();
        var camera=mc.gameRenderer.getMainCamera();
        boolean first=mc.getCameraEntity()==player && mc.options.getCameraType().isFirstPerson();
        if(first && camera.isInitialized() && camera.getEntity()==player && !camera.isDetached()){
            // The native first-person pass has no rendered face. Its camera
            // is at the actual eyes: use its basis (no world-up pole flip)
            // with only enough forward depth for the near clipping plane.
            Vec3 forward=vec(camera.getLookVector()).normalize();
            Vec3 right=vec(camera.getLeftVector()).scale(-1).normalize();
            Vec3 origin=camera.getPosition().add(forward.scale(.12));
            Anchor eye=anchor(origin,forward,right,false,true);
            if(eye!=null)return eye;
        }
        if(!first && scene==level && inverseFrame==frame
                && sampledCamera.distanceToSqr(camera.getPosition())<.0001){
            HeadSample sample=WORLD_HEADS.get(player);
            if(sample!=null && Math.abs(sample.partial-partial)<.007f){
                Vector3f p=INVERSE_WORLD_POSE.transformPosition(sample.optic,new Vector3f());
                Vec3 world=sampledCamera.add(p.x,p.y,p.z);
                Vec3 forward=vec(INVERSE_WORLD_POSE.transformDirection(sample.forward,new Vector3f()));
                Vec3 right=vec(INVERSE_WORLD_POSE.transformDirection(sample.right,new Vector3f()));
                if(world.distanceToSqr(player.getPosition(partial))<9){
                    Anchor result=anchor(world,forward,right,true,false);
                    if(result!=null)return result;
                }
            }
        }
        return analytic(player,partial,first);
    }

    private static Anchor analytic(AbstractClientPlayer player,float partial,boolean first){
        Vec3 forward=player.getViewVector(partial).normalize();
        // Physical horizontal right at the head yaw remains stable at either
        // vertical pitch pole, unlike a conditional cross with a world-up axis.
        Vec3 right=Vec3.directionFromRotation(0,player.getViewYRot(partial)+90).normalize();
        Vec3 eye=player.getEyePosition(partial);
        if(first)return anchor(eye.add(forward.scale(.12)),forward,right,false,true);
        Vec3 up=right.cross(forward).normalize();
        Vector3f local=opticPoint(new PoseStack(),player,partial);
        double scale=VANILLA_PLAYER_SCALE;
        // Approximate the undisplayed head pivot only if it hasn't rendered
        // (e.g. outside frustum or a particle tick before entity rendering).
        Vec3 world=eye.add(0,BARE_EYE_Y*scale,0)
                .add(right.scale(-local.x*scale)).add(up.scale(-local.y*scale))
                .add(forward.scale(-local.z*scale));
        return anchor(world,forward,right,false,false);
    }

    /** Same center and fit as the actual ruby-glow strips in VisorRenderLayer. */
    private static Vector3f opticPoint(PoseStack stack,AbstractClientPlayer player,float partial){
        float lift=CyclopsClient.visorLift(player,partial);
        if(!Cyclops.hasVisor(player) || lift>=.45f)
            return stack.last().pose().transformPosition(0,BARE_EYE_Y,BARE_EYE_Z,new Vector3f());
        stack.pushPose();
        try{
            var item=player.getItemBySlot(EquipmentSlot.HEAD);
            if(CyclopsSuits.integratedVisor(item)){
                boolean classic=item.getItem() instanceof CyclopsSuits.Piece piece && piece.style==CyclopsSuits.Style.CLASSIC;
                CyclopsSuitClient.integratedVisorTransform(stack,lift,classic);
                if(classic)stack.translate(0,0,CyclopsSuitClient.CLASSIC_LENS_INSET*PIXEL);
                // Lens-local rubyStrip is centered at y=.545px, z=-1.158px.
                return stack.last().pose().transformPosition(0,.545f*PIXEL,-1.178f*PIXEL,new Vector3f());
            }
            // Standalone Ruby Quartz Visor: exact fit and slit from the
            // existing renderer, just .02 model-pixel outside its glow plane.
            stack.translate(0,.95f*PIXEL,-.35f*PIXEL);
            stack.scale(1.09f,1.04f,1.09f);
            if(lift>.01f){
                stack.translate(0,-.10*lift,-.025*lift);
                stack.mulPose(Axis.XP.rotationDegrees(-28f*lift));
            }
            return stack.last().pose().transformPosition(0,-4.75f*PIXEL,-4.70f*PIXEL,new Vector3f());
        }finally{stack.popPose();}
    }

    private static Anchor anchor(Vec3 origin,Vec3 forward,Vec3 right,boolean model,boolean first){
        if(!finite(origin) || !finite(forward) || !finite(right)
                || forward.lengthSqr()<1e-7 || right.lengthSqr()<1e-7)return null;
        Vec3 f=forward.normalize();
        // Strip any tiny non-orthogonality from nonuniform model scaling.
        Vec3 r=right.subtract(f.scale(right.dot(f))).normalize();
        return finite(r) && r.lengthSqr()>.5?new Anchor(origin,f,r,model,first):null;
    }

    private static boolean finite(Vec3 p){
        return Double.isFinite(p.x) && Double.isFinite(p.y) && Double.isFinite(p.z);
    }
    private static Vec3 vec(Vector3f v){return new Vec3(v.x,v.y,v.z);}

    private static final class Sampler extends RenderLayer<AbstractClientPlayer,PlayerModel<AbstractClientPlayer>> {
        Sampler(PlayerRenderer renderer){super(renderer);}

        @Override public void render(PoseStack stack,MultiBufferSource buffers,int light,AbstractClientPlayer player,
                                     float swing,float amount,float partial,float age,float yaw,float pitch){
            if(ShaderCompat.shadowPass() || player.level()!=scene || !player.isAlive()
                    || player.isRemoved() || player.isInvisible() || FirstPersonMode.isFirstPersonPass())return;
            if(!Cyclops.worn(player) && !Cyclops.hasVisor(player)
                    && CyclopsAnimation.activePoseOf(player.getId())==CyclopsFx.Pose.NONE)return;
            ModelPart head=getParentModel().head;
            if(!head.visible)return;
            stack.pushPose();
            try{
                head.translateAndRotate(stack);
                Matrix4f matrix=stack.last().pose();
                Vector3f forward=matrix.transformDirection(new Vector3f(0,0,-1),new Vector3f());
                Vector3f right=matrix.transformDirection(new Vector3f(-1,0,0),new Vector3f());
                Vector3f optic=opticPoint(stack,player,partial);
                WORLD_HEADS.put(player,new HeadSample(optic,forward,right,partial));
            }finally{stack.popPose();}
        }
    }
}