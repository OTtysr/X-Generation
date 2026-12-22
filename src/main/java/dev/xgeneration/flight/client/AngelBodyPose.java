package dev.xgeneration.flight.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.kosmx.playerAnim.api.firstPerson.FirstPersonMode;
import dev.xgeneration.feral.WolverineHandRenderScope;
import dev.xgeneration.flight.FlightProfile;
import dev.xgeneration.flight.FlightRegistry;
import dev.xgeneration.flight.FlightSnapshot;
import dev.xgeneration.sunspot.SolarAerobatics;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.threetag.palladium.entity.PalladiumPlayerExtension;

/** Client pose dispatcher. Historical mixin entry points; no character IDs or wing dependencies. */
public final class AngelBodyPose {
    private AngelBodyPose() {}

    private static boolean allowed(AbstractClientPlayer p,float partial) {
        if (FirstPersonMode.isFirstPersonPass() || WolverineHandRenderScope.active()
                || !p.isAlive() || p.isSpectator() || p.isSleeping() || p.isSwimming()
                || p.isInWaterOrBubble() || p.isInLava() || p.isPassenger() || p.isAutoSpinAttack()
                || p.isFallFlying() || p.getAbilities().flying) return false;
        if (p instanceof LocalPlayer lp && SolarAerobatics.sample(lp).flying()) return false;
        // Palladium applies its own flight animation later in humanoid preRender. Yield both
        // the root AND limbs through its fade-out, so simultaneous powers never tilt twice.
        if (p instanceof PalladiumPlayerExtension extension) {
            var handler=extension.palladium$getFlightHandler();
            if(handler!=null && (handler.getFlightType().isNotNull() || handler.getHoveringAnimation(unit(partial))>0)) return false;
        }
        return true;
    }

    private static FlightVisuals.Frame frame(AbstractClientPlayer p,float partial) {
        if(!allowed(p,partial)) return null;
        FlightSnapshot s = FlightClientState.snapshotFor(p);
        if (!s.isFlying()) return null;
        FlightProfile profile = FlightRegistry.activeProfile(p);
        if (profile == null) return null;
        return new FlightVisuals.Frame(p,profile,s,partial);
    }

    private static float unit(float v){return Mth.clamp(v,0,1);}

    public static void applyRoot(AbstractClientPlayer p,PoseStack pose,float partial) {
        applyRoot(p,pose,Mth.rotLerp(partial,p.yBodyRotO,p.yBodyRot),partial);
    }

    public static void applyRoot(AbstractClientPlayer p,PoseStack pose,float renderedBodyYaw,float partial) {
        FlightVisuals.Frame ctx=frame(p,partial);
        if(ctx!=null) FlightVisuals.forProfile(ctx.profile().id()).body().applyRoot(ctx,pose,renderedBodyYaw);
    }

    public static void applyLimbs(PlayerModel<?> m,AbstractClientPlayer p,float partial) {
        FlightVisuals.Frame ctx=frame(p,partial);
        if(ctx!=null) FlightVisuals.forProfile(ctx.profile().id()).body().applyLimbs(ctx,m);
        // Combat can also begin on foot. No model or camera callback outside an accepted event.
        var action=dev.xgeneration.angel.client.AngelCombatClient.pose(p,partial);
        if(action.cue()!=dev.xgeneration.angel.AngelCombat.Cue.NONE && (ctx!=null || allowed(p,partial))){
            FlightProfile owner=ctx==null?FlightRegistry.activeProfile(p):ctx.profile();
            if(owner!=null && AngelCombatBodyPose.belongsTo(owner.id()))
                AngelCombatBodyPose.apply(m,p,action,ctx!=null);
        }
    }
}
