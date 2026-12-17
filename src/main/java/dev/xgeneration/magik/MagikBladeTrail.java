package dev.xgeneration.magik;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.kosmx.playerAnim.api.firstPerson.FirstPersonMode;
import dev.xgeneration.XGeneration;
import java.util.ArrayDeque;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Owned by one swing. Samples are taken from the actual held OBJ, never a timed arc. */
public final class MagikBladeTrail {
    private static final RenderType RIBBON = RenderType.entityTranslucentEmissive(
            XGeneration.id("textures/vfx/magik_slash.png"), false);
    private record Sample(double time, Vector3f root, Vector3f tip) {}
    private final ArrayDeque<Sample> points = new ArrayDeque<>();
    private boolean firstPerson;
    private final boolean fixedGrip;
    private float twist;
    private final float start, finish, recovery;
    float phase;

    // In clip ticks, so both forms use the same contact window.
    MagikBladeTrail(MagikMotion motion) {
        fixedGrip=motion==MagikMotion.GREAT_SWEEP||motion==MagikMotion.GREAT_RETURN||motion==MagikMotion.GREAT_OVERHEAD;
        switch (motion) {
            case GREAT_SWEEP -> { start=4; finish=10; recovery=16; }
            case GREAT_RETURN -> { start=4; finish=12; recovery=18; }
            case GREAT_OVERHEAD -> { start=4; finish=10; recovery=17; }
            case LONG_CUT_A, LONG_CUT_B -> { start=1; finish=4; recovery=8; }
            case LONG_THRUST -> { start=0; finish=4; recovery=7; }
            case LONG_LOW_CUT -> { start=1; finish=5; recovery=8; }
            case GREAT_RELEASE -> { start=0; finish=4; recovery=9; }
            case DASH -> { start=1; finish=4; recovery=7; }
            case COMBO -> { start=0; finish=recovery=Float.POSITIVE_INFINITY; }
            default -> throw new IllegalArgumentException(motion.name());
        }
    }

    public static void capture(LivingEntity actor, ItemStack stack, ItemDisplayContext display, boolean left,
                               PoseStack pose, MultiBufferSource buffers) {
        if (!(actor instanceof AbstractClientPlayer player) || stack.isEmpty()) return;
        int kind=Magik.sword(stack);
        if (kind==0 || left!=(player.getMainArm()==net.minecraft.world.entity.HumanoidArm.LEFT)) return;
        var trail=MagikAnimation.trail(player);
        if (trail==null || trail.phase>=trail.recovery) return;
        var mc=Minecraft.getInstance();
        if (mc.level!=player.level() || mc.screen!=null) return;
        boolean fp=FirstPersonMode.isFirstPersonPass();
        if (player==mc.player && fp!=mc.options.getCameraType().isFirstPerson()) return;
        if (trail.firstPerson!=fp) {
            trail.points.clear();
            trail.firstPerson=fp;
            trail.twist=0;
        }

        // The OBJ is centred at (0.5,0.5,0.5) by ItemRenderer. Both blades run along
        // model +Y, with the tip at Y=1.362 (great) or 1.371 (long).
        pose.pushPose();
        Matrix4f model;
        try {
            mc.getItemRenderer().getModel(stack,mc.level,actor,actor.getId())
                    .getTransforms().getTransform(display).apply(left,pose);
            model=new Matrix4f(pose.last().pose());
        } finally {
            pose.popPose();
        }
        Vector3f root=model.transformPosition(0,kind==1?.15f:.115f,0,new Vector3f());
        Vector3f tip=model.transformPosition(0,kind==1?.862f:.871f,0,new Vector3f());
        trail.draw(root,tip,buffers,player,kind,mc,pose,model);
    }

    // In OBJ space X runs between cutting edges, Y along the grip, Z through
    // the flat. Roll X onto the travel tangent at the outer third of the blade.
    // Looking at the camera instead would push the broad face into the target.
    private void turnEdge(PoseStack pose, Matrix4f model, Vector3f root, Vector3f tip,
                          Sample last, Quaternionf inverse) {
        if (last!=null && phase>start && phase<=finish) {
            Vector3f motion=new Vector3f(root).sub(last.root)
                    .lerp(new Vector3f(tip).sub(last.tip),.7f);
            if (!firstPerson) motion.rotate(inverse);
            new Matrix4f(model).invert().transformDirection(motion);
            if (motion.x*motion.x+motion.z*motion.z>1e-7f) {
                float angle=(float)Math.atan2(-motion.z,motion.x);
                // A double-edged sword can reverse without flipping the grip.
                twist=angle-Math.round((angle-twist)/Mth.PI)*Mth.PI;
            }
        }
        if (twist==0) return;
        float roll=twist;
        if (phase>finish) roll*=1-Mth.smoothstep((phase-finish)/(recovery-finish));
        Matrix4f local=new Matrix4f(pose.last().pose()).invert().mul(model);
        Vector3f axis=local.transformDirection(0,1,0,new Vector3f()).normalize();
        Vector3f grip=local.getTranslation(new Vector3f());
        pose.translate(grip.x,grip.y,grip.z);
        pose.mulPose(new Quaternionf().rotationAxis(roll,axis));
        pose.translate(-grip.x,-grip.y,-grip.z);
    }

    private void draw(Vector3f root, Vector3f tip, MultiBufferSource buffers, AbstractClientPlayer player,
                      int kind, Minecraft mc, PoseStack pose, Matrix4f model) {
        double now=player.tickCount+(double)mc.getFrameTime();
        double span=kind==1?2.65:1.75;
        if (Magik.darkchylde(player)) span*=.68;
        // Store world-relative positions for other players. The hand pass instead
        // stays in view space so the trail follows first-person camera movement.
        var camera=mc.gameRenderer.getMainCamera();
        Vector3f origin=camera.getPosition().subtract(player.position()).toVector3f();
        if (!firstPerson) {
            root.rotate(camera.rotation()).add(origin);
            tip.rotate(camera.rotation()).add(origin);
        }
        Sample last=points.peekLast();
        if (last!=null && (now<last.time || last.root.distanceSquared(root)>9)) points.clear();
        while (!points.isEmpty() && (now-points.peekFirst().time>span || points.size()>=64)) points.removeFirst();
        if (!points.isEmpty() && now==points.peekLast().time) points.removeLast();
        Quaternionf inverse=new Quaternionf(camera.rotation()).conjugate();
        if(!fixedGrip) turnEdge(pose,model,root,tip,points.peekLast(),inverse);
        if (phase<start) points.clear();
        if (phase<=finish) points.addLast(new Sample(now,root,tip));
        if (points.size()<2) return;

        boolean dark=Magik.darkchylde(player);
        int color=dark?0xff357f:kind==1?0xffbb40:0x79edff;
        VertexConsumer out=buffers.getBuffer(RIBBON);
        Vector3f oldTip=null,oldRoot=null;
        float previous=0;
        for (Sample s:points) {
            float strength=(float)(1-(now-s.time)/span);
            Vector3f edge=new Vector3f(s.tip);
            Vector3f inner=new Vector3f(s.root);
            if (!firstPerson) {
                edge.sub(origin).rotate(inverse);
                inner.sub(origin).rotate(inverse);
            }
            if (oldTip!=null) {
                // Keep the two endpoints on the actual blade. A thin outer rim
                // and a soft base frame the broad, translucent body of the cut.
                Vector3f rim=new Vector3f(edge).lerp(inner,.055f);
                Vector3f base=new Vector3f(edge).lerp(inner,.90f);
                Vector3f oldRim=new Vector3f(oldTip).lerp(oldRoot,.055f);
                Vector3f oldBase=new Vector3f(oldTip).lerp(oldRoot,.90f);
                strip(out,oldTip,edge,oldRim,rim,previous,strength,.10f,.14f,
                        dark?0xff9abb:kind==1?0xffec9e:0xe6ffff,240,220);
                strip(out,oldRim,rim,oldBase,base,previous,strength,.14f,.57f,color,198,154);
                strip(out,oldBase,base,oldRoot,inner,previous,strength,.57f,.64f,color,154,60);
            }
            previous=oldTip==null ? 0 : strength;
            oldTip=edge;
            oldRoot=inner;
        }
    }

    private static void strip(VertexConsumer out, Vector3f a, Vector3f b, Vector3f c, Vector3f d,
                              float previous, float now, float u, float v, int rgb, int top, int bottom) {
        vertex(out,a,previous,u,rgb,top);
        vertex(out,b,now,u,rgb,top);
        vertex(out,d,now,v,rgb,bottom);
        vertex(out,c,previous,v,rgb,bottom);
    }

    private static void vertex(VertexConsumer out, Vector3f v, float strength, float along, int rgb, int opacity) {
        // The slash texture fades vertically. Map that gradient to elapsed time,
        // not distance down the sword, so the cutting edge glows to the guard.
        out.vertex(v.x,v.y,v.z).color(rgb>>16&255,rgb>>8&255,rgb&255,(int)(opacity*strength))
                .uv(along,.11f+.19f*(1-strength)).overlayCoords(OverlayTexture.NO_OVERLAY)
                .uv2(0xf000f0).normal(0,0,1).endVertex();
    }
}
