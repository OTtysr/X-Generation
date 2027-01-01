package dev.xgeneration.motion;

import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;

/** Render thread only. Publish immutable snapshots once per frame. Null removes the layer. */
public final class PlayerMotion {
    private static final Map<AbstractClientPlayer,MotionMixer.Pose> poses=new WeakHashMap<>();
    private static final Map<AbstractClientPlayer,MotionTrack> tracks=new WeakHashMap<>();

    /** Call on the client thread while enabled. Never retain the player inside a track. */
    public static MotionTrack track(AbstractClientPlayer player) {
        poses.remove(player);
        return tracks.computeIfAbsent(player,ignored -> new MotionTrack());
    }
    public static void publish(AbstractClientPlayer player,MotionMixer.Pose pose) {
        tracks.remove(player);
        if(pose==null) poses.remove(player);
        else poses.put(player,pose);
    }
    private static void rotate(ModelPart part,double x,double y,double z) {
        part.xRot+=x;
        part.yRot+=y;
        part.zRot+=z;
    }
    public static Runnable apply(PlayerModel<?> m,AbstractClientPlayer player,float age) {
        if(MotionCommand.enabled && player==net.minecraft.client.Minecraft.getInstance().player && !poses.containsKey(player))
            PlayerMovement.update(player);
        var track=tracks.get(player);
        var p=track==null ? poses.get(player) : track.sample(age);
        return applyPose(m,p);
    }

    static Runnable applyPose(PlayerModel<?> m,MotionMixer.Pose p) {
        if(p==null) return null;
        ModelPart[] parts={m.head,m.hat,m.body,m.jacket,m.rightArm,m.rightSleeve,
                           m.leftArm,m.leftSleeve,m.rightLeg,m.rightPants,m.leftLeg,m.leftPants};
        float[] old=new float[parts.length*3];
        for(int k=0;k<parts.length;k++) {
            ModelPart part=parts[k];
            old[k*3]=part.xRot;
            old[k*3+1]=part.yRot;
            old[k*3+2]=part.zRot;
            switch(k/2) {
                case 0 -> rotate(part,p.nod(),p.look(),0);
                case 1 -> rotate(part,p.lean(),p.twist(),p.roll());
                case 2 -> rotate(part,p.rightPitch(),p.rightYaw(),p.rightRoll());
                case 3 -> rotate(part,p.leftPitch(),p.leftYaw(),p.leftRoll());
                case 4 -> rotate(part,-p.stride(),0,0);
                case 5 -> rotate(part,p.stride()*.65,0,0);
            }
        }
        return () -> {
            for(int k=0;k<parts.length;k++) {
                parts[k].xRot=old[k*3];
                parts[k].yRot=old[k*3+1];
                parts[k].zRot=old[k*3+2];
            }
        };
    }
}
