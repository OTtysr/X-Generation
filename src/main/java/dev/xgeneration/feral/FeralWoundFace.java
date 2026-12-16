package dev.xgeneration.feral;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

/** Transforms a model-local wound plane into a specific player-model face. */
enum FeralWoundFace {
    FRONT(0), BACK(180), SIDE_NEGATIVE_X(90), SIDE_POSITIVE_X(-90);

    private final int yaw;
    FeralWoundFace(int yaw){this.yaw=yaw;}
    void orient(PoseStack pose){if(yaw!=0)pose.mulPose(Axis.YP.rotationDegrees(yaw));}

    static float armOutside(boolean slim){return slim?2.32f:3.32f;}
}
