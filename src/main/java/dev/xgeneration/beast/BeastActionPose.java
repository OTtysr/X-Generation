package dev.xgeneration.beast;

import dev.xgeneration.feral.WolverineHandRenderScope;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;

/** Client only. World tracking packets are keyed by entity instance, not reusable numeric id. */
public final class BeastActionPose {
    private BeastActionPose() {}
    private record Action(long time, boolean sweep) {}
    private static final Map<Player, Action> ACTIVE = new WeakHashMap<>();

    public static void start(Entity entity, long time, boolean sweep) {
        if (entity instanceof Player p) {
            long local=p.level().getGameTime();
            ACTIVE.put(p,new Action(Math.min(local,Math.max(time,local-2)),sweep));
        }
    }

    public static final class Offsets {
        private final ModelPart[] bones;
        private final PartPose[] poses;
        private Offsets(PlayerModel<?> m) {
            bones = new ModelPart[]{m.head,m.body,m.rightArm,m.leftArm,m.rightLeg,m.leftLeg,
                    m.hat,m.jacket,m.rightSleeve,m.leftSleeve,m.rightPants,m.leftPants};
            poses = new PartPose[bones.length];
            for (int i=0;i<bones.length;i++) poses[i]=bones[i].storePose();
        }
        public void restore() {
            for (int i=0;i<bones.length;i++) bones[i].loadPose(poses[i]);
        }
        private void syncLayers() {
            for (int i=0;i<6;i++) bones[i+6].loadPose(bones[i].storePose());
        }
    }

    private static float ease(float t) {
        t=Mth.clamp(t,0f,1f);
        return t*t*(3-2*t);
    }

    public static Offsets apply(PlayerModel<?> m, Player p) {
        Action action=ACTIVE.get(p);
        if (action==null || WolverineHandRenderScope.active()) return null;
        float age=(p.level().getGameTime()-action.time())+Minecraft.getInstance().getFrameTime();
        boolean sweep=action.sweep();
        float end=sweep?8f:14f;
        if (age<0 || age>=end || !p.isAlive() || !Beast.appearance(p)
                || p.isPassenger() || p.isSleeping() || p.isFallFlying() || p.isSwimming()) {
            ACTIVE.remove(p);
            return null;
        }
        float weight=ease(age/1.4f)*ease((end-age)/(sweep?4f:5f));
        if (weight<=0) return null;
        Offsets old=new Offsets(m);
        boolean right=p.getMainArm()==HumanoidArm.RIGHT;
        float side=right?1f:-1f;
        float reach=ease((age-.8f)/(sweep?2.4f:2.8f));
        float pitch=Mth.lerp(weight,m.body.xRot,sweep?.21f:.38f+.46f*reach);
        float yaw=Mth.lerp(weight,m.body.yRot,side*(sweep?.53f-1.14f*reach:.13f));

        // Hips anchor the torso. Carry neck and shoulder pivots along its arc.
        float hip=(m.leftLeg.y+m.rightLeg.y)*.5f;
        float rear=(m.leftLeg.z+m.rightLeg.z)*.5f;
        float sin=Mth.sin(pitch), cos=Mth.cos(pitch), sy=Mth.sin(yaw), cy=Mth.cos(yaw);
        float dy=(hip-12*cos-m.body.y)*weight;
        float dz=(rear-12*sin*cy-m.body.z)*weight;
        float dx=-12*sin*sy*weight;
        m.body.xRot=pitch;
        m.body.yRot=yaw;
        m.body.x+=dx; m.body.y+=dy; m.body.z+=dz;
        m.head.x+=dx; m.head.y+=dy; m.head.z+=dz;
        m.head.xRot=Mth.lerp(weight,m.head.xRot,Mth.clamp(m.head.xRot,-.7f,.4f)-.09f);
        for (int i=0;i<2;i++) {
            boolean lead=(i==0)==right;
            float dir=i==0?-1f:1f;
            ModelPart arm=i==0?m.rightArm:m.leftArm;
            arm.x=Mth.lerp(weight,arm.x,m.body.x+dir*5*cy+2*sin*sy);
            arm.z=Mth.lerp(weight,arm.z,m.body.z-dir*5*sy+2*sin*cy);
            arm.y+=dy;
            float swing=sweep?(lead?-1.44f:.38f):.54f-(lead?2.54f:2.21f)*reach;
            arm.xRot=Mth.lerp(weight,arm.xRot,swing);
            arm.yRot=Mth.lerp(weight,arm.yRot,sweep&&lead?side*(1.17f-2.27f*reach):dir*-.19f);
            arm.zRot=Mth.lerp(weight,arm.zRot,-dir*(sweep?.29f:.36f));
            if (!sweep) {
                ModelPart leg=i==0?m.rightLeg:m.leftLeg;
                leg.xRot=Mth.lerp(weight,leg.xRot,lead?.18f+.86f*reach:-.57f+.83f*reach);
                leg.zRot=Mth.lerp(weight,leg.zRot,-dir*.12f);
            }
        }
        old.syncLayers();
        return old;
    }
}