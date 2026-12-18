package dev.xgeneration.storm;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.kosmx.playerAnim.api.TransformType;
import dev.kosmx.playerAnim.api.firstPerson.FirstPersonMode;
import dev.kosmx.playerAnim.api.layered.IAnimation;
import dev.kosmx.playerAnim.core.util.Vec3f;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationFactory;
import dev.xgeneration.XGeneration;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
public final class StormFlightLayer extends RenderLayer<AbstractClientPlayer,PlayerModel<AbstractClientPlayer>> {
    private StormFlightLayer(PlayerRenderer renderer) { super(renderer); }

    @SubscribeEvent public static void layers(EntityRenderersEvent.AddLayers event) {
        for (String skin:event.getSkins()) if (event.getSkin(skin) instanceof PlayerRenderer renderer)
            renderer.addLayer(new StormFlightLayer(renderer));
    }

    @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
        PlayerAnimationFactory.ANIMATION_DATA_FACTORY.registerFactory(XGeneration.id("storm_hover"),40,Hover::new);
    }

    private record Hover(AbstractClientPlayer owner) implements IAnimation {
        public boolean isActive() { return StormPhoton.flying(owner.getId()) && !owner.isSwimming() && !owner.isFallFlying(); }
        public void setupAnim(float delta) {}
        public Vec3f get3DTransform(String part,TransformType type,float delta,Vec3f base) {
            if (type!=TransformType.ROTATION || FirstPersonMode.isFirstPersonPass()) return base;
            float sway=(float)Math.sin((owner.tickCount+delta)*.105)*.04f;
            return switch(part) {
                case "rightArm" -> owner.isUsingItem() || owner.swinging ? base : new Vec3f(-.15f,0,.29f+sway);
                case "leftArm" -> owner.isUsingItem() || owner.swinging ? base : new Vec3f(-.15f,0,-.29f-sway);
                case "rightLeg" -> new Vec3f(-.19f+sway,0,.045f);
                case "leftLeg" -> new Vec3f(.24f-sway,0,-.045f);
                default -> base;
            };
        }
    }

    @Override public void render(PoseStack pose,MultiBufferSource buffers,int light,AbstractClientPlayer player,
            float swing,float amount,float pt,float age,float yaw,float pitch) {
        if (!player.isAlive() || player.isInvisible() || FirstPersonMode.isFirstPersonPass()
                || StormControls.rechargeAction(player)) return;
        boolean infused=StormControls.infused(player);
        if (!infused && !StormPhoton.flying(player.getId())) return;
        int tint=infused?0x8acfff:0xdce8ff;
        var model=getParentModel();
        var out=buffers.getBuffer(RenderType.lightning());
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
