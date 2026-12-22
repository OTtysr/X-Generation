package dev.xgeneration.flight.client;

import com.mojang.blaze3d.vertex.PoseStack;
import org.joml.Quaternionf;
import dev.xgeneration.flight.FlightProfile;
import dev.xgeneration.flight.FlightSnapshot;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.util.Mth;

/** Shared upright humanoid visual response; existing Angel coefficients are deliberately unchanged. */
final class HumanoidFlightBodyRig implements FlightVisuals.BodyRig {
    static final HumanoidFlightBodyRig INSTANCE=new HumanoidFlightBodyRig();
    private HumanoidFlightBodyRig() {}
    @Override public boolean stabilizeGait() { return true; }

    private record Frame(float blend, float lean, float pitch, float heading, float bank, float hover, float brake,
                         float launch, float beat, float fast, float pressure) {}

    private static Frame frame(FlightSnapshot s, FlightProfile profile) {
        float spread=unit(s.spread()), hover=unit(s.hoverBlend()), brake=unit(s.brakeBlend());
        float twist=unit(s.sweepBack()), pulse=unit(s.flapPulse());
        float ratio=(float)(s.speed()/Math.max(.15,profile.cruiseSpeed()));
        float fast=unit(ratio), pressure=smooth((ratio-.72f)/.83f);
        float beat=(float)Math.sin(s.flapPhase()*Math.PI*2);
        // The rig's neutral lean is anatomy, NOT aircraft pitch. Preserve the
        // signed body attitude from the solver in a separate rotation. A pilot
        // can pull up while still descending; do not infer pitch from the camera
        // or replace it with a speed-to-angle lookup.
        float up=unit(s.verticalSpeed()/.55f)*pulse;
        float lean=31f+11f*fast+11f*pressure+4f*twist-12f*up;
        lean=Mth.lerp(hover,lean,4f+beat);lean=Mth.lerp(brake,lean,-7f);
        float pitch=Mth.clamp(s.pitchDeg(),-83f,83f)*(1f-.55f*hover)*(1f-.28f*brake);
        float bank=Mth.clamp(s.bankDeg(),-70f,70f)*(1f-.45f*brake);
        return new Frame(smooth(spread/.38f),lean,pitch,s.yawDeg(),bank,hover,brake,
                pulse,beat,fast,pressure);
    }
    private static float smooth(float x){float t=unit(x);return t*t*(3f-2f*t);}
    private static float unit(float v){return Mth.clamp(v,0,1);}

    @Override public void applyRoot(FlightVisuals.Frame ctx, PoseStack pose, float renderedBodyYaw) {
        AbstractClientPlayer p=ctx.player();
        Frame f=frame(ctx.snapshot(), ctx.profile()); if(f.blend<=0) return;
        float hip=p.getBbHeight()*.54f;
        // setupRotations has already applied 180-vanillaBodyYaw. Replace ONLY
        // its heading discrepancy; pitch then roll about the flight axis.
        // The solver uses negative bank for right-wing-down. With vanilla's
        // model-axis inversion that is also the signed rotation at this hook.
        float deltaHeading=Mth.wrapDegrees(f.heading-renderedBodyYaw);
        Quaternionf target=new Quaternionf().rotateY(-deltaHeading*Mth.DEG_TO_RAD)
                .rotateX(-f.pitch*Mth.DEG_TO_RAD).rotateZ(f.bank*Mth.DEG_TO_RAD)
                .rotateX(-f.lean*Mth.DEG_TO_RAD);
        pose.translate(0,hip,0);
        pose.mulPose(f.blend>=.9999f ? target : new Quaternionf().slerp(target,f.blend));
        pose.translate(0,-hip,0);
    }

    @Override public void applyLimbs(FlightVisuals.Frame ctx, PlayerModel<?> m) {
        AbstractClientPlayer p=ctx.player();
        float partial=ctx.partialTick();
        Frame f=frame(ctx.snapshot(), ctx.profile());
        // Absolute legs from the very first airborne frame: even if a remote player's
        // distance based walker is still running, a sprint must never kick the feet.
        float upright=Math.max(f.hover, f.brake);
        float trail=7f+2*f.fast-5*upright+2*f.launch-3*f.pressure;
        rotations(m.rightLeg, trail-3.1f-2.5f*upright,-1.5f,2.7f);
        rotations(m.leftLeg,  trail+3.1f+2.5f*upright, 1.5f,-2.7f);
        // Shift is an air brake, not the vanilla hunched/crouched stance in mid-air.
        if(m.crouching) {
            m.body.xRot=0; m.body.y=0; m.head.y=0;
            m.rightArm.y=m.rightArm.getInitialPose().y; m.leftArm.y=m.leftArm.getInitialPose().y;
            m.rightLeg.y=m.rightLeg.getInitialPose().y; m.leftLeg.y=m.leftLeg.getInitialPose().y;
            m.rightLeg.z=m.rightLeg.getInitialPose().z; m.leftLeg.z=m.leftLeg.getInitialPose().z;
        }
        float w=f.blend;
        float vanillaYaw=Mth.rotLerp(partial,p.yBodyRotO,p.yBodyRot);
        float yawCorrection=Mth.wrapDegrees(f.heading-vanillaYaw);
        m.head.yRot=Mth.clamp(Mth.wrapDegrees(m.head.yRot/Mth.DEG_TO_RAD-yawCorrection*w),-78,78)*Mth.DEG_TO_RAD;
        m.head.xRot=Mth.clamp(m.head.xRot-Mth.clamp(.74f*f.lean+.83f*f.pitch,-69,83)*w*Mth.DEG_TO_RAD,-1.23f,1.12f);
        m.head.zRot-=f.bank*.36f*w*Mth.DEG_TO_RAD;
        // Don't replace shield, bow, eating or melee actions, even when the feet are stabilized.
        if(!p.isUsingItem() && !p.swinging && p.getAttackAnim(partial)<=.01f) {
            float spread=17+9*f.hover+24*f.brake+11*f.launch+4*f.beat*(f.hover+f.launch)-11*f.pressure;
            float sweep=8+13*f.fast+16*f.pressure-23*f.brake-9*f.hover+7*f.launch*f.beat;
            blend(m.rightArm,sweep-1.5f,-4,spread,w);
            blend(m.leftArm,sweep+1.5f,4,-spread,w);
        }
        m.hat.copyFrom(m.head);m.jacket.copyFrom(m.body);
        m.leftPants.copyFrom(m.leftLeg);m.rightPants.copyFrom(m.rightLeg);
        m.leftSleeve.copyFrom(m.leftArm);m.rightSleeve.copyFrom(m.rightArm);
    }
    private static void rotations(ModelPart p,float x,float y,float z){
        p.xRot=x*Mth.DEG_TO_RAD;p.yRot=y*Mth.DEG_TO_RAD;p.zRot=z*Mth.DEG_TO_RAD;
    }
    private static void blend(ModelPart p,float x,float y,float z,float amount){
        p.xRot=Mth.lerp(amount,p.xRot,x*Mth.DEG_TO_RAD);p.yRot=Mth.lerp(amount,p.yRot,y*Mth.DEG_TO_RAD);
        p.zRot=Mth.lerp(amount,p.zRot,z*Mth.DEG_TO_RAD);
    }
}

