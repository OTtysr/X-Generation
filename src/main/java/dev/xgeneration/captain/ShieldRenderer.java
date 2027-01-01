package dev.xgeneration.captain;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.xgeneration.XGeneration;
import dev.xgeneration.flight.client.AngelWingMesh;
import dev.xgeneration.r6.R6Transform;
import java.io.IOException;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import org.joml.Quaternionf;
import org.joml.Vector3f;

final class ShieldRenderer {
    private static final Minecraft MC = Minecraft.getInstance();
    private static final RenderType TYPE = RenderType.entityCutoutNoCull(XGeneration.id("textures/item/captain_shield.png"));
    private static AngelWingMesh mesh;
    private static ModelPart steve, alex;

    static void reset() { mesh = null; steve = alex = null; arms.clear(); }

    private static Quaternionf rotation(R6Transform t) {
        return new Quaternionf((float)t.qx(),(float)t.qy(),(float)t.qz(),(float)t.qw());
    }

    private static final java.util.Set<String> BANDS = java.util.Set.of("forearm_bands");
    private static final java.util.Set<String> SHELL = java.util.Set.of("dish", "silver_star");

    /** Centered asset, star on +Z, top on +Y. */
    private static void draw(PoseStack ps, MultiBufferSource buffers, int light, float scale) {
        draw(ps,buffers,light,scale,1,0,false);
    }

    private static void draw(PoseStack ps, MultiBufferSource buffers, int light, float scale,
                             double rim, float bandAngle, boolean slim) {
        if (mesh == null) {
            try (var reader = MC.getResourceManager().openAsReader(XGeneration.id("geo/captain_shield.geo.json"))) {
                mesh = AngelWingMesh.read(reader, "root");
            } catch (IOException ex) {
                throw new IllegalStateException(ex);
            }
        }
        ps.pushPose();
        try {
            var sink = buffers.getBuffer(TYPE);
            ps.pushPose();
            try {
                ps.scale(scale,-scale,scale);
                ps.translate(0,-1,0);
                mesh.render(ps,sink,light,Map.of(),BANDS);
            } finally { ps.popPose(); }
            // The bands fit the sleeve, independently of disc size or FOV.
            // As the arm slips free, they fold against the inside of the dish.
            ps.mulPose(Axis.ZP.rotation(bandAngle));
            ps.scale(slim ? .86f : 1,-1,(float)((slim ? .88 : 1)*(1-.78*rim)));
            ps.translate(0,-1,0);
            mesh.render(ps,sink,light,Map.of(),SHELL);
        } finally { ps.popPose(); }
    }

    /** GUI, dropped items and normal players. Equipped Captain rendering has an explicit owner. */
    static IClientItemExtensions extension() {
        return new IClientItemExtensions() {
            private BlockEntityWithoutLevelRenderer renderer;
            @Override public BlockEntityWithoutLevelRenderer getCustomRenderer() {
                if (renderer == null) renderer = new BlockEntityWithoutLevelRenderer(MC.getBlockEntityRenderDispatcher(), MC.getEntityModels()) {
                    @Override public void renderByItem(ItemStack stack, ItemDisplayContext ctx, PoseStack ps,
                                                       MultiBufferSource buf, int light, int overlay) {
                        boolean third = ctx == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND || ctx == ItemDisplayContext.THIRD_PERSON_LEFT_HAND;
                        ps.pushPose();
                        try {
                            ps.translate(.5,.5,.5);
                            if (third) {
                                ps.mulPose(Axis.XP.rotationDegrees(-90));
                                ps.mulPose(Axis.YP.rotationDegrees(ctx == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND ? 80 : -80));
                            }
                            draw(ps,buf,light,third ? 1.16f : .95f);
                        } finally { ps.popPose(); }
                    }
                };
                return renderer;
            }
        };
    }

    static void held(PoseStack ps, MultiBufferSource buf, int light,
                     CaptainPose pose, boolean slim, boolean left, boolean crouching) {
        var grip = pose.attachment(slim,left);
        ps.pushPose();
        try {
            ps.translate(grip.tx()/16, (grip.ty() + (crouching ? 3.2 : 0))/16, grip.tz()/16);
            ps.mulPose(rotation(grip));
            ps.mulPose(Axis.XP.rotationDegrees(180));
            draw(ps,buf,light,1.16f,pose.rim(),pose.bandAngle(left),slim);
        } finally { ps.popPose(); }
    }

    private static ModelPart skin(boolean slim) {
        if (slim) {
            if (alex == null) alex = MC.getEntityModels().bakeLayer(ModelLayers.PLAYER_SLIM);
            return alex;
        }
        if (steve == null) steve = MC.getEntityModels().bakeLayer(ModelLayers.PLAYER);
        return steve;
    }

    private static final Map<ModelPart,R6HingeSkinGeometry.Split> arms = new java.util.WeakHashMap<>();

    private static void arm(ModelPart part, PoseStack ps, com.mojang.blaze3d.vertex.VertexConsumer sink, int light,
                            float reach) {
        var mesh = arms.computeIfAbsent(part, a -> R6HingeSkinGeometry.split(R6HingeSkinGeometry.capture(a),4,0,4));
        // Only extend the camera end of the sleeve. Preserve every vertex
        // at the elbow and beyond, including the hand touching the rim.
        var upper = mesh.upper();
        var lower = mesh.lower();
        if (CaptainAction.rigid()) {
            ps.pushPose();
            try {
                ps.scale(1,Math.max(1,(reach-4.8f)/6),1);
                ps.translate(0,-4.0/16,0);
                R6HingeSkinGeometry.draw(upper,false,ps.last(),sink,light,OverlayTexture.NO_OVERLAY,1,1,1,1);
            } finally { ps.popPose(); }
        } else {
            float extra = Math.max(0,reach-10.8f);
            upper = upper.stream().map(q -> new R6HingeSkinGeometry.Quad(
                q.vertices().stream().map(v -> v.y() < 0 ? v.shiftY(extra) : v).toList(),
                q.nx(),q.ny(),q.nz(),q.cap())).toList();
            var bend = R6Transform.axisAngle(1,0,0,.42);
            var offset = bend.rotate(0,-4,0);
            var joined = R15MiterSkinGeometry.join(upper,lower,bend.withTranslation(offset[0],offset[1],offset[2]),R6Transform.IDENTITY);
            R6HingeSkinGeometry.draw(joined.upper(),false,ps.last(),sink,light,OverlayTexture.NO_OVERLAY,1,1,1,1);
            lower = joined.lower();
        }
        R6HingeSkinGeometry.draw(lower,false,ps.last(),sink,light,OverlayTexture.NO_OVERLAY,1,1,1,1);
    }

    /** A separate vanilla arm avoids mutating PlayerRenderer's shared pose or triggering a nested hand render. */
    static void firstPerson(RenderHandEvent e, AbstractClientPlayer p, CaptainPose pose, boolean flying) {
        var ps = e.getPoseStack();
        var buf = e.getMultiBufferSource();
        boolean left = p.getMainArm() == HumanoidArm.LEFT;
        int side = left ? -1 : 1;
        var v = pose.firstPerson(left);
        float x = (float)v.tx()/16, y = (float)(v.ty()/16 - e.getEquipProgress()*.38);
        float z = -(float)v.tz()/16;
        var q = rotation(v);
        var wrist = pose.firstPersonHand(left);
        var grip = new Vector3f((float)wrist.tx()/16,(float)wrist.ty()/16-e.getEquipProgress()*.38f,-(float)wrist.tz()/16);
        if (!p.isInvisible()) {
            boolean slim = "slim".equals(p.getModelName());
            var root = skin(slim);
            var dir = new Vector3f(grip).sub(.45f*side,-.53f,.08f);
            float reach = dir.length()*16;
            dir.normalize();
            ps.pushPose();
            try {
                ps.translate(grip.x,grip.y,grip.z);
                ps.mulPose(new Quaternionf().rotationTo(0,1,0,dir.x,dir.y,dir.z));
                String prefix = left ? "left_" : "right_";
                var sink = buf.getBuffer(RenderType.entityTranslucent(p.getSkinTextureLocation()));
                ModelPart arm = root.getChild(prefix+"arm"), sleeve = root.getChild(prefix+"sleeve");
                boolean showSleeve = p.isModelPartShown(left ? PlayerModelPart.LEFT_SLEEVE : PlayerModelPart.RIGHT_SLEEVE);
                ps.translate(side * (slim ? .5 : 1) / 16, -4.8/16, 0);
                arm(arm,ps,sink,e.getPackedLight(),reach);
                if (showSleeve) arm(sleeve,ps,sink,e.getPackedLight(),reach);
            } finally { ps.popPose(); }
        }
        if (flying) return;
        ps.pushPose();
        try {
            ps.translate(x,y,z);
            ps.mulPose(q);
            ps.mulPose(Axis.YP.rotationDegrees(180));
            draw(ps,buf,e.getPackedLight(),CaptainPose.VIEW_SCALE,pose.rim(),0,"slim".equals(p.getModelName()));
        } finally { ps.popPose(); }
    }

    private static Quaternionf worldRotation(Player p, R6Transform socket) {
        return Axis.YP.rotationDegrees(-p.yBodyRot).rotateX((float)Math.PI)
            .mul(rotation(socket)).rotateX((float)Math.PI);
    }

    static void world(PoseStack ps, MultiBufferSource buf, Player p, Vec3 pos, Vec3 camera, float t,
                      double reach, Vec3 velocity, double age) {
        var at = pos.subtract(camera);
        ps.pushPose();
        try {
            ps.translate(at.x,at.y,at.z);
            boolean left = p.getMainArm() == HumanoidArm.LEFT;
            float yaw = (float)Math.atan2(velocity.x, velocity.z);
            float bank = (float)Math.atan2(velocity.y, velocity.horizontalDistance());
            // Start the spin at release, independent of player age. Tilt only
            // the flight plane into the trajectory, never flip a vertical disc.
            var spin = new Quaternionf().rotationY(yaw).rotateX(-bank - (float)Math.PI/2)
                .rotateZ((left ? -1 : 1) * (float)age * 1.08f);
            if (age < 1.75) {
                var socket = CaptainPose.sample(CaptainAction.FLIGHT,0).attachment(false,left);
                var start = worldRotation(p,socket).rotateZ((left ? -1 : 1) * (float)age * 1.08f);
                spin = start.slerp(spin, (float)CaptainAction.ease(age / 1.75));
            }
            if (reach > 0) {
                var socket = CaptainPose.sample(CaptainAction.CATCH,0).attachment(false,left);
                spin.slerp(worldRotation(p,socket),(float)reach);
            }
            ps.mulPose(spin);
            draw(ps,buf,LevelRenderer.getLightColor(p.level(), BlockPos.containing(pos)),1.09f);
        } finally { ps.popPose(); }
    }
}
