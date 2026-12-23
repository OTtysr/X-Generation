package dev.xgeneration.storm;

import dev.xgeneration.client.ShaderCompat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.kosmx.playerAnim.api.TransformType;
import dev.kosmx.playerAnim.api.firstPerson.FirstPersonMode;
import dev.kosmx.playerAnim.api.layered.IAnimation;
import dev.kosmx.playerAnim.core.util.Vec3f;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationAccess;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationFactory;
import dev.xgeneration.XGeneration;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.threetag.palladium.entity.PalladiumPlayerExtension;
import org.joml.Matrix4f;
import org.joml.Vector3f;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
public final class StormFlightLayer extends RenderLayer<AbstractClientPlayer,PlayerModel<AbstractClientPlayer>> {
    private static final ResourceLocation DIRECTIONAL_POSE=XGeneration.id("storm_hover");
    private StormFlightLayer(PlayerRenderer renderer) { super(renderer); }

    @SubscribeEvent public static void layers(EntityRenderersEvent.AddLayers event) {
        for (String skin:event.getSkins()) if (event.getSkin(skin) instanceof PlayerRenderer renderer)
            renderer.addLayer(new StormFlightLayer(renderer));
    }

    @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
        PlayerAnimationFactory.ANIMATION_DATA_FACTORY.registerFactory(DIRECTIONAL_POSE,40,Hover::new);
    }

    /** Native Palladium owns every pose channel while its Storm boost is armed or still fading out. */
    static boolean palladiumPose(AbstractClientPlayer player,float partial) {
        if (StormControls.flightBoostVisual(player)) return true;
        if (!(player instanceof PalladiumPlayerExtension extension)) return false;
        var handler=extension.palladium$getFlightHandler();
        // FlightAnimation uses this same hover envelope for its entire render pose, including
        // its tail after the handler's flight type has already returned to NONE.
        return handler!=null && (handler.getFlightType().isNotNull()
                || handler.getHoveringAnimation(Mth.clamp(partial,0f,1f))>0f);
    }

    // Exact additive root rotation, in radians, from the player-specific animation layer.
    static Vec3f flightRootPose(AbstractClientPlayer player,float partial) {
        var animation=PlayerAnimationAccess.getPlayerAssociatedData(player).get(DIRECTIONAL_POSE);
        if (!(animation instanceof Hover hover) || !hover.eligible() || palladiumPose(player,partial)) return Vec3f.ZERO;
        var steering=hover.root(partial);
        float active=1-StormRechargePose.weight(player,partial);
        return new Vec3f(steering.getX()*active,steering.getY(),steering.getZ()*active);
    }

    private static final class Hover implements IAnimation {
        private final AbstractClientPlayer owner;
        private float weight, previousWeight;
        private float forward, previousForward, left, previousLeft;
        private float fall, previousFall;
        private double sampleX, sampleY, sampleZ;

        Hover(AbstractClientPlayer owner) { this.owner=owner; }

        private boolean eligible() {
            return owner.isAlive() && !owner.isSpectator() && !owner.isPassenger()
                    && !owner.isSleeping() && !owner.isSwimming() && !owner.isFallFlying();
        }

        private int phase() { return owner.onGround() ? 0 : StormControls.flightFxState(owner); }

        @Override public boolean isActive() {
            // PlayerAnimator only ticks active tracks. Keep the ordinary blend state alive, even
            // as get3DTransform entirely yields to Palladium, so the outgoing pose is reset.
            return eligible() && (phase()!=0 || weight>0 || previousWeight>0);
        }

        @Override public void tick() {
            int phase=phase();
            previousWeight=weight;
            previousForward=forward;
            previousLeft=left;
            previousFall=fall;
            if (palladiumPose(owner,1f)) previousWeight=weight=0f;
            else weight=Mth.clamp(weight+(phase==0?-.25f:.28f),0f,1f);

            // Read actual world travel for both locals and observers. A new session has no previous
            // animation sample; use that entity's current tick delta rather than its old position.
            double x=owner.getX(),y=owner.getY(),z=owner.getZ();
            double dx=x-(previousWeight>0?sampleX:owner.xo);
            double dy=y-(previousWeight>0?sampleY:owner.yo);
            double dz=z-(previousWeight>0?sampleZ:owner.zo);
            sampleX=x; sampleY=y; sampleZ=z;
            double speed=Math.hypot(dx,dz);
            if (!(speed<1.2) || !(Math.abs(dy)<1.2)) {
                speed=dx=dy=dz=0; // Skip teleports and network corrections.
            }
            float targetForward=0,targetLeft=0;
            if (phase!=0 && speed>.025 && Float.isFinite(owner.yBodyRot)) {
                float yaw=owner.yBodyRot*Mth.DEG_TO_RAD;
                double sine=Mth.sin(yaw), cosine=Mth.cos(yaw);
                // Normalize as one vector, so diagonals blend instead of stacking two maximum leans.
                double lift=phase==3?.44:phase==2?.70:1;
                double strength=Mth.clamp((speed-.025)/.26,0,1)*lift/speed;
                targetForward=(float)((-dx*sine+dz*cosine)*strength);
                targetLeft=(float)((dx*cosine+dz*sine)*strength);
            }
            float steerRate=targetForward==0 && targetLeft==0?.28f:.41f;
            forward=Mth.lerp(steerRate,forward,targetForward);
            left=Mth.lerp(steerRate,left,targetLeft);
            float vertical=Mth.clamp((float)((-dy-.04)*3.8),0f,1f);
            float targetFall=phase==2?Math.max(.43f,vertical):phase==1 || phase==3 && owner.isShiftKeyDown()?vertical:0f;
            fall=Mth.lerp(.34f,fall,targetFall);
        }

        @Override public void setupAnim(float delta) {}
        @Override public FirstPersonMode getFirstPersonMode(float delta) { return FirstPersonMode.VANILLA; }

        private float weight(float t) {
            float w=Mth.lerp(t,previousWeight,weight);
            return w*w*(3f-2f*w);
        }

        private Vec3f root(float partial) {
            float t=Mth.clamp(partial,0f,1f), w=weight(t);
            float fore=Mth.lerp(t,previousForward,forward);
            float side=Mth.lerp(t,previousLeft,left);
            float nose=-fore*(fore>=0?.40f:.29f)-.15f*Mth.lerp(t,previousFall,fall);
            float bank=.38f*side;
            float angle=Mth.sqrt(nose*nose+bank*bank);
            // Keep boots visibly centered over the physical wind wake through banked descents.
            if (angle>.46f) w*=.46f/angle;
            return new Vec3f(w*nose,0,w*bank);
        }

        @Override public Vec3f get3DTransform(String part,TransformType type,float delta,Vec3f base) {
            if (!eligible() || type!=TransformType.ROTATION || FirstPersonMode.isFirstPersonPass()
                    || palladiumPose(owner,delta)) return base;
            float t=Mth.clamp(delta,0f,1f), w=weight(t);
            if (w<=0) return base;
            float fore=Mth.lerp(t,previousForward,forward), side=Mth.lerp(t,previousLeft,left);
            float falling=Mth.lerp(t,previousFall,fall);
            float sway=Mth.sin((owner.tickCount+delta)*.09f)*.023f*(1f-falling);
            boolean armsFree=!owner.isUsingItem() && !owner.swinging && owner.getAttackAnim(t)<=.025f;
            float armPitch=-.08f+.28f*fore+.39f*falling;
            float armSpread=.56f-.22f*Math.max(0f,fore)-.15f*Math.min(0f,fore)-.29f*falling;
            // The root tips the third-person silhouette, not the camera or the entity.
            return switch (part) {
                case "body" -> {
                    var pose=root(delta);
                    yield new Vec3f(base.getX()+pose.getX(),base.getY(),base.getZ()+pose.getZ());
                }
                case "rightArm" -> armsFree ? blend(base,w,armPitch+.12f*side,0,armSpread-.15f*side+sway) : base;
                case "leftArm" -> armsFree ? blend(base,w,armPitch-.12f*side,0,-armSpread-.15f*side-sway) : base;
                case "rightLeg" -> blend(base,w,-.09f-.19f*fore+.15f*falling-.075f*side+sway,0,.067f-.083f*side);
                case "leftLeg" -> blend(base,w,.10f+.19f*fore+.23f*falling+.075f*side-sway,0,-.067f-.083f*side);
                default -> base;
            };
        }

        private static Vec3f blend(Vec3f base,float w,float x,float y,float z) {
            return new Vec3f(Mth.lerp(w,base.getX(),x),Mth.lerp(w,base.getY(),y),Mth.lerp(w,base.getZ(),z));
        }
    }

    @Override public void render(PoseStack pose,MultiBufferSource buffers,int light,AbstractClientPlayer player,
            float swing,float amount,float pt,float age,float yaw,float pitch) {
        if (ShaderCompat.shadowPass()) return;
        if (!player.isAlive() || player.isInvisible() || FirstPersonMode.isFirstPersonPass()
                || StormRechargePose.charging(player)) return;
        boolean infused=StormControls.infused(player);
        if (!infused && (!StormPhoton.flying(player.getId()) || StormControls.visualLevelTwo(player))) return;
        int tint=infused?0x8acfff:0xdce8ff;
        var model=getParentModel();
        var out=ShaderCompat.lightBuffer(buffers);
        for (ModelPart part:new ModelPart[]{model.head,model.body,model.leftArm,model.rightArm,model.leftLeg,model.rightLeg}) {
            if (!part.visible) continue;
            part.visit(pose,(stack,path,index,cube)->{
                shell(out,stack.pose(),cube,.083f,19,tint);
                shell(out,stack.pose(),cube,.058f,40,tint);
                shell(out,stack.pose(),cube,.037f,145,tint);
            });
        }
    }

    private static final int[][] FACES={{0,2,3,1},{4,5,7,6},{0,1,5,4},{2,6,7,3},{0,4,6,2},{1,3,7,5}};

    // Offset the expanded silhouette behind the opaque skin along each eye ray.
    // Perspective stays fixed and the scene depth buffer still hides occluded limbs.
    private static void shell(VertexConsumer out,Matrix4f pose,ModelPart.Cube box,float pad,int alpha,int color) {
        Vector3f[] v=new Vector3f[8];
        for (int i=0;i<8;i++) {
            Vector3f p=pose.transformPosition((i&1)==0?box.minX/16-pad:box.maxX/16+pad,
                    (i&2)==0?box.minY/16-pad:box.maxY/16+pad,
                    (i&4)==0?box.minZ/16-pad:box.maxZ/16+pad,new Vector3f());
            if (p.z>-.15f) return;
            v[i]=p.mul(1-.62f/p.z);
        }
        for (int[] face:FACES) for (int i:face)
            out.vertex(v[i].x,v[i].y,v[i].z).color(color>>16&255,color>>8&255,color&255,alpha).endVertex();
    }
}
