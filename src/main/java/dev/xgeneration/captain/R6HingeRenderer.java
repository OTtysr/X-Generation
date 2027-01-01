// XG ModEngine SDK 0.10.0 Forge skin adapter, scoped to shield users.
package dev.xgeneration.captain;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.r6.R15Rig;
import dev.xgeneration.r6.R6Bone;
import dev.xgeneration.r6.R6AttachmentLayout;
import dev.xgeneration.r6.R6PoseMode;
import dev.xgeneration.r6.R6FoldRig;
import dev.xgeneration.r6.R6Pose;
import dev.xgeneration.r6.R6Transform;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.world.entity.HumanoidArm;
import org.joml.Quaternionf;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;

/** Hard-joint skin renderer. A complete validated vanilla layout is required; otherwise use ordinary R6. */
final class R6HingeRenderer {
    record Piece(R6Bone bone,List<R6HingeSkinGeometry.Quad> faces) {}
    record Group(ModelPart original,Piece upper,Piece lower) {}
    record Layout(R6FoldRig.Profile profile,List<Group> ordered) {}
    private static final Map<PlayerModel<?>,Optional<Layout>> LAYOUTS=new WeakHashMap<>();

    private R6HingeRenderer() {}

    static Pass prepare(PlayerModel<?> model,R6Pose pose) {
        return prepare(model,pose,R6PoseMode.HINGE);
    }

    /** R15 shares native cuts but joins the existing side boundaries without cap/filler geometry. */
    static Pass prepare(PlayerModel<?> model,R6Pose pose,R6PoseMode mode) {
        if(mode!=R6PoseMode.HINGE&&mode!=R6PoseMode.R15)throw new IllegalArgumentException("Require a hard-fold mode");
        if(model.getClass()!=PlayerModel.class || model.young || !unitScale(model)) return null;
        Optional<Layout> layout=LAYOUTS.computeIfAbsent(model,m->{
            try{return Optional.of(build(m));}
            catch(IllegalArgumentException ex){return Optional.empty();}
        });
        if(layout.isEmpty()) return null;
        var profile=layout.get().profile;
        try {
            return new Pass(layout.get(),mode==R6PoseMode.R15?R15Rig.project(pose,profile):R6FoldRig.project(pose,profile),mode);
        } catch(IllegalArgumentException ex) {
            // Invalid/custom geometry never emits a partially prepared R15 mesh.
            return null;
        }
    }

    private static boolean unitScale(PlayerModel<?> model) {
        for(ModelPart p:parts(model))
            if(p.xScale!=1 || p.yScale!=1 || p.zScale!=1) return false;
        return true;
    }
    private static List<ModelPart> parts(PlayerModel<?> m) {
        return List.of(m.head,m.body,m.rightArm,m.leftArm,m.rightLeg,m.leftLeg,m.hat,
                m.leftPants,m.rightPants,m.leftSleeve,m.rightSleeve,m.jacket);
    }

    private static Layout build(PlayerModel<?> m) {
        float y=m.rightArm.getInitialPose().y;
        if(y!=2f && y!=2.5f) throw new IllegalArgumentException("Nonstandard shoulders");
        R6FoldRig.Profile profile=y==2.5f?R6FoldRig.Profile.ALEX:R6FoldRig.Profile.STEVE;
        if(m.leftArm.getInitialPose().y!=y) throw new IllegalArgumentException("Different shoulder pivots");
        List<Group> order=new ArrayList<>();
        // This is AgeableListModel's adult headParts/bodyParts order for a vanilla PlayerModel.
        order.add(single(m.head,R6Bone.HEAD));
        order.add(torso(m.body));
        order.add(arm(m.rightArm,R6Bone.RIGHT_UPPER_ARM,R6Bone.RIGHT_LOWER_ARM,profile));
        order.add(arm(m.leftArm,R6Bone.LEFT_UPPER_ARM,R6Bone.LEFT_LOWER_ARM,profile));
        order.add(leg(m.rightLeg,R6Bone.RIGHT_UPPER_LEG,R6Bone.RIGHT_LOWER_LEG));
        order.add(leg(m.leftLeg,R6Bone.LEFT_UPPER_LEG,R6Bone.LEFT_LOWER_LEG));
        order.add(single(m.hat,R6Bone.HEAD));
        order.add(leg(m.leftPants,R6Bone.LEFT_UPPER_LEG,R6Bone.LEFT_LOWER_LEG));
        order.add(leg(m.rightPants,R6Bone.RIGHT_UPPER_LEG,R6Bone.RIGHT_LOWER_LEG));
        order.add(arm(m.leftSleeve,R6Bone.LEFT_UPPER_ARM,R6Bone.LEFT_LOWER_ARM,profile));
        order.add(arm(m.rightSleeve,R6Bone.RIGHT_UPPER_ARM,R6Bone.RIGHT_LOWER_ARM,profile));
        order.add(torso(m.jacket));
        return new Layout(profile,List.copyOf(order));
    }
    private static R6HingeSkinGeometry.Source capture(ModelPart part,float minY,float maxY,float width) {
        var source=R6HingeSkinGeometry.capture(part);var cube=source.cube();
        if(cube.minY!=minY || cube.maxY!=maxY || cube.maxX-cube.minX!=width)
            throw new IllegalArgumentException("Unexpected skin cuboid dimensions");
        return source;
    }
    private static Group single(ModelPart p,R6Bone bone) {
        return new Group(p,new Piece(bone,capture(p,-8,0,8).quads()),null);
    }
    private static Group torso(ModelPart p) {
        return group(p,capture(p,0,12,8),R6Bone.TORSO,R6Bone.PELVIS,6,6,12);
    }
    private static Group arm(ModelPart p,R6Bone upper,R6Bone lower,R6FoldRig.Profile profile) {
        return group(p,capture(p,-2,10,profile.armWidth()),upper,lower,4,0,4);
    }
    private static Group leg(ModelPart p,R6Bone upper,R6Bone lower) {
        return group(p,capture(p,0,12,4),upper,lower,6,0,6);
    }
    private static Group group(ModelPart p,R6HingeSkinGeometry.Source source,R6Bone upper,R6Bone lower,float cut,
                               float upperPivot,float lowerPivot) {
        var split=R6HingeSkinGeometry.split(source,cut,upperPivot,lowerPivot);
        return new Group(p,new Piece(upper,split.upper()),new Piece(lower,split.lower()));
    }

    static final class Pass {
        final Layout layout;
        final Map<R6Bone,R6Transform> transforms;
        final Map<Group,R15MiterSkinGeometry.Joined> miters;
        Pass(Layout layout,Map<R6Bone,R6Transform> transforms,R6PoseMode mode) {
            this.layout=layout;this.transforms=transforms;
            if(mode==R6PoseMode.R15){
                var joined=new java.util.LinkedHashMap<Group,R15MiterSkinGeometry.Joined>();
                for(Group g:layout.ordered)if(g.lower!=null)
                    joined.put(g,R15MiterSkinGeometry.join(g.upper.faces,g.lower.faces,
                            transforms.get(g.upper.bone),transforms.get(g.lower.bone)));
                miters=Map.copyOf(joined);
            }else miters=Map.of();
        }
        void draw(PoseStack stack,VertexConsumer sink,int light,int overlay,float r,float g,float b,float a) {
            for(Group group:layout.ordered) {
                if(!group.original.visible || group.original.skipDraw) continue;
                var joined=miters.get(group);
                if(joined!=null){
                    // Both pieces already use the same model-pixel cut ring. Keep this
                    // one stack matrix for both sides to prevent float re-projection cracks.
                    R6HingeSkinGeometry.draw(joined.upper(),false,stack.last(),sink,light,overlay,r,g,b,a);
                    R6HingeSkinGeometry.draw(joined.lower(),false,stack.last(),sink,light,overlay,r,g,b,a);
                    continue;
                }
                var upper=transforms.get(group.upper.bone);
                var lower=group.lower==null?null:transforms.get(group.lower.bone);
                boolean caps=lower!=null && !sameRotation(upper,lower);
                drawPiece(group.upper,upper,caps,stack,sink,light,overlay,r,g,b,a);
                if(group.lower!=null) drawPiece(group.lower,lower,caps,stack,sink,light,overlay,r,g,b,a);
            }
        }
        /** The vanilla layer continues to own its push/pop and existing item transforms. */
        void translateHeldArm(PoseStack stack,HumanoidArm arm) {
            var frame=R6AttachmentLayout.heldArmFrame(transforms,R6PoseMode.HINGE,layout.profile,
                    arm==HumanoidArm.RIGHT?R6Bone.RIGHT_UPPER_ARM:R6Bone.LEFT_UPPER_ARM);
            stack.translate(frame.tx()/16,frame.ty()/16,frame.tz()/16);
            stack.mulPose(new Quaternionf((float)frame.qx(),(float)frame.qy(),(float)frame.qz(),(float)frame.qw()));
        }
        // Keep legacy layer anchor fields coherent with proximal bones. This is not a guarantee
        // that custom deforming armor/equipment layers have segmented geometry.
        void setLegacyAnchors(PlayerModel<?> m) {
            set(m.head,m.hat,transforms.get(R6Bone.HEAD),0);
            set(m.body,m.jacket,transforms.get(R6Bone.TORSO),-6);
            set(m.rightArm,m.rightSleeve,transforms.get(R6Bone.RIGHT_UPPER_ARM),0);
            set(m.leftArm,m.leftSleeve,transforms.get(R6Bone.LEFT_UPPER_ARM),0);
            set(m.rightLeg,m.rightPants,transforms.get(R6Bone.RIGHT_UPPER_LEG),0);
            set(m.leftLeg,m.leftPants,transforms.get(R6Bone.LEFT_UPPER_LEG),0);
        }
        private static void set(ModelPart p,ModelPart outer,R6Transform t,double y) {
            double[] pos=t.rotate(0,y,0),r=t.eulerZYX();
            p.setPos((float)(t.tx()+pos[0]),(float)(t.ty()+pos[1]),(float)(t.tz()+pos[2]));
            p.setRotation((float)r[0],(float)r[1],(float)r[2]);
            outer.setPos(p.x,p.y,p.z);outer.setRotation(p.xRot,p.yRot,p.zRot);
        }
        private static boolean sameRotation(R6Transform a,R6Transform b) {
            return Math.abs(a.qx()*b.qx()+a.qy()*b.qy()+a.qz()*b.qz()+a.qw()*b.qw())>1-1e-9;
        }
        private static void drawPiece(Piece piece,R6Transform t,boolean caps,PoseStack stack,VertexConsumer sink,
                                      int light,int overlay,float r,float g,float b,float a) {
            stack.pushPose();
            try {
                stack.translate(t.tx()/16,t.ty()/16,t.tz()/16);
                stack.mulPose(new Quaternionf((float)t.qx(),(float)t.qy(),(float)t.qz(),(float)t.qw()));
                R6HingeSkinGeometry.draw(piece.faces,caps,stack.last(),sink,light,overlay,r,g,b,a);
            } finally {stack.popPose();}
        }
    }
}
