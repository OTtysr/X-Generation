package dev.xgeneration.feral;

import dev.xgeneration.r6.*;
import dev.xgeneration.r6.client.R6RenderBridge;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import net.threetag.palladium.power.PowerUtil;
import net.threetag.palladium.power.SuperpowerUtil;

/** One engine spring layer owns all Fang motion; authoritative combat/traversal state is unchanged. */
final class FangEngineMotion {
    private FangEngineMotion() {}
    private record Strike(FangCombatMotion.Move move, boolean right, int start) {
        double age(Player p, float partial) { return Math.max(0, p.tickCount - start + partial); }
        boolean live(Player p, float partial) { return age(p, partial) < FangCombatMotion.ticks(move); }
        double progress(Player p, float partial) { return Math.min(1, age(p, partial) / FangCombatMotion.ticks(move)); }
    }
    private static final Map<AbstractClientPlayer, Actor> ACTORS = new HashMap<>();
    private static final class Actor {
        final R6RenderBridge.Binding binding;
        Strike strike;
        int releaseTick = -1;
        Actor(AbstractClientPlayer player) {
            binding = R6RenderBridge.bindSpringLayeredAction(player, R6PoseMode.ADAPTIVE,
                R6PoseSpring.Profile.CRISP_COMBAT, R6PoseSpring.Profile.SILKY_ELASTIC,
                (p, partial, base, spring) -> {
                    var target=sample(this,p,partial,base);
                    // On first use interpolate from the native pose, never snap to the new stance.
                    if(target!=null && !spring.isInitialized())spring.snap(base);
                    return target;
                });
        }
    }

    static boolean owns(Player p) {
        return ACTORS.containsKey(p);
    }

    static boolean powered(Player p) {
        return p != null && p.isAlive() && !p.isSpectator() && (PowerUtil.hasPower(p, FangCombat.POWER)
            || SuperpowerUtil.getSuperpowerIds(p).contains(FangCombat.POWER));
    }

    private static boolean specialTraversal(Player p, float partial) {
        return FangTraversalPose.special(p, partial);
    }

    static boolean striking(Player p, float partial) {
        Actor actor = ACTORS.get(p);
        return actor != null && actor.strike != null && actor.strike.live(p, partial)
            && FangCombat.canSlash(p)
            && !FeralDowned.isDown(p) && !specialTraversal(p, partial);
    }

    static void strike(Player player, boolean right, boolean running, boolean cross) {
        strike(player,right,running,cross,!cross&&FangQuadrupedMotion.recentlyQuadruped(player));
    }

    /** This overload consumes the server's accepted gait origin; no speed guess. */
    static void strike(Player player, boolean right, boolean running, boolean cross,boolean quadOrigin) {
        if (!(player instanceof AbstractClientPlayer p) || !powered(p) || FeralDowned.isDown(p)
                || FeralTraversalClient.wallVisual(p)) return;
        if (!FangCombat.canSlash(p)) return;
        // A real server-confirmed strike may interrupt ONLY the grounded cosmetic
        // landing tail. Airborne pounce and wall movement still own the action.
        boolean landedQuad=FeralTraversalClient.quadPounceLanding(p);
        if(landedQuad)FeralTraversalClient.interruptQuadPounceLanding(p);
        if(specialTraversal(p,0))return;
        if (FangRecoveryMotion.downOrRising(p)) FangRecoveryMotion.forget(p);
        var actor = ACTORS.computeIfAbsent(p, Actor::new);
        actor.releaseTick = -1;
        var move=cross?FangCombatMotion.Move.CROSS
            : quadOrigin||landedQuad?FangCombatMotion.Move.QUAD_SLASH
            : running?FangCombatMotion.Move.RUSH:FangCombatMotion.Move.SLASH;
        actor.strike = new Strike(move,right,p.tickCount);
    }

    static double quadStrikeProgress(Player p,float partial) {
        var actor=ACTORS.get(p);
        return actor!=null&&actor.strike!=null&&actor.strike.move==FangCombatMotion.Move.QUAD_SLASH
            &&striking(p,partial)?actor.strike.progress(p,partial):-1;
    }
    static boolean quadStrikeRight(Player p){
        var actor=ACTORS.get(p);
        return actor!=null&&actor.strike!=null&&actor.strike.right;
    }
    // Hold low if the server's gait packet arrived just after local stop;
    // release into the live movement background by the last strike frames.
    private static double quadStrikeMinimum(double progress){
        return .88*R6Curve.SMOOTHSTEP.evalClamped((1-progress)/.24);
    }

    static void interrupt(Player p) {
        var actor = ACTORS.get(p);
        if (actor != null) actor.strike = null;
    }

    private static boolean vanillaOccupiesHands(AbstractClientPlayer p) {
        var mc = Minecraft.getInstance();
        if (p == mc.player && mc.gameMode != null && mc.gameMode.isDestroying() && !striking(p, 0)
                && !FeralDowned.isDown(p) && !specialTraversal(p, 0)) return true;
        return !FeralDowned.isDown(p) && (p.isUsingItem() || !p.getMainHandItem().isEmpty()
            || !p.getOffhandItem().isEmpty() || p.isSleeping() || p.isPassenger());
    }

    private static boolean competingMotion(AbstractClientPlayer p) {
        return !FangCombat.canSlash(p) && (FeralAbility.clawsOut(p)
            || dev.xgeneration.deadpool.Deadpool.powered(p)
            || dev.xgeneration.beast.Beast.powered(p)
            || dev.xgeneration.beast.BeastHuman.active(p)
            || dev.xgeneration.colossus.Colossus.form(p,1)>0
            || dev.xgeneration.hulk.GammaPower.getProgress(p)>0);
    }

    private static boolean eligible(AbstractClientPlayer p) {
        return powered(p) && !vanillaOccupiesHands(p) && !competingMotion(p)
            && (FangTraversalPose.locomotionEligible(p) || FangCombat.canSlash(p)
                || FangDeployMotion.active(p,0) || FangRecoveryMotion.active(p) || FeralDowned.isDown(p));
    }

    static void tick(Minecraft mc) {
        ACTORS.entrySet().removeIf(entry -> {
            var p = entry.getKey();
            var actor = entry.getValue();
            if (p.isRemoved() || p.level() != mc.level || !powered(p) || competingMotion(p)) {
                FangTraversalPose.forget(p);
                FangQuadrupedMotion.forget(p);
                actor.binding.close();
                FangRecoveryMotion.forget(p);
                return true;
            }
            if(vanillaOccupiesHands(p)){
                // Release the render slot for normal item use/interaction, but keep the
                // locomotion clock and authoritative recovery state alive.
                actor.binding.close();
                return true;
            }
            if (actor.strike != null && (!actor.strike.live(p, 0)
                || FeralDowned.isDown(p) || specialTraversal(p, 0)
                || !FangCombat.canSlash(p))) {
                actor.strike = null;
            }
            if (eligible(p)) {
                actor.releaseTick = -1;
                return false;
            }
            if (actor.releaseTick < 0) actor.releaseTick = p.tickCount;
            if (p.tickCount - actor.releaseTick < 12) return false;
            actor.binding.close();
            return true;
        });
        if (mc.level != null) for (var p : mc.level.players()) {
            if (!powered(p) || competingMotion(p)) {
                FangTraversalPose.forget(p);
                FangQuadrupedMotion.forget(p);
                continue;
            }
            if(!mc.isPaused()){
                FangTraversalPose.tick(p);
                FangQuadrupedMotion.tick(p);
            }
            FangRecoveryMotion.tick(p);
            if (eligible(p)) ACTORS.computeIfAbsent(p, Actor::new);
        }
        if (mc.player == null || !powered(mc.player) || competingMotion(mc.player) || !mc.options.getCameraType().isFirstPerson()
            || !mc.player.getMainHandItem().isEmpty() || !mc.player.getOffhandItem().isEmpty()
            || mc.player.isInvisible() || mc.player.isUsingItem()) FangHands.reset();
    }

    private static R6Pose sample(Actor actor, AbstractClientPlayer p, float partial, R6Pose base) {
        if (!powered(p) || competingMotion(p) || vanillaOccupiesHands(p)) return null;
        if (FangRecoveryMotion.downOrRising(p) || FeralDowned.isDown(p))
            return FangRecoveryMotion.sample(p, partial, base);
        if(FeralTraversalClient.wallVisual(p))return FangTraversalPose.sample(p,partial,base);
        if(FeralTraversalClient.quadPounce(p)){
            double phase=FeralTraversalClient.quadPouncePhase(p,partial);
            var ordinary=FangTraversalPose.locomotion(p,partial,base,false);
            return FangQuadrupedMotion.skillPounce(p,partial,base,ordinary==null?base:ordinary,
                phase,FeralCombatClient.fangPouncePitch(p));
        }
        if (specialTraversal(p, partial)) return FangTraversalPose.sample(p, partial, base);
        if (striking(p, partial)) {
            var strike = actor.strike;
            var move=FangTraversalPose.locomotion(p,partial,base,true);
            var background=move==null?base:move;
            if(strike.move==FangCombatMotion.Move.QUAD_SLASH){
                var quad=FangQuadrupedMotion.blendAtLeast(p,partial,base,background,
                    quadStrikeMinimum(strike.progress(p,partial)));
                return FangCombatMotion.quadBody(strike.move,strike.right,strike.age(p,partial),
                    base,quad,p.onGround());
            }
            var pose=FangCombatMotion.body(strike.move,strike.right,strike.age(p,partial),background,p.isCrouching());
            // Combat holds the same crouched legs / airborne phase as the preceding movement.
            // Re-track from the native gaze, not the already adaptive-corrected background.
            double tuck=p.isCrouching()?Math.toRadians(3)*Math.sin(Math.PI*strike.progress(p,partial)):0;
            return FangHeadPose.track(base,pose,tuck);
        }
        var move=FangTraversalPose.sample(p,partial,base);
        var recovery = FangRecoveryMotion.sample(p, partial, move==null?base:move);
        if (recovery != null) return recovery;
        if(FangDeployMotion.active(p,partial))
            move=FangDeployMotion.sample(p,partial,move==null?base:move);
        // Four-foot run is only a locomotion sub-state: higher priority wall,
        // pounce, strike and social/recovery actions continue to own the spring.
        if(FangQuadrupedMotion.weight(p,partial)>0 || FangQuadrupedMotion.jumpWeight(p,partial)>0)
            return FangQuadrupedMotion.blend(p,partial,base,move==null?base:move);
        return move;
    }

    static boolean visualHandsOwner(LocalPlayer p){
        return powered(p) && !competingMotion(p);
    }

    static boolean combatHands(LocalPlayer p, float partial) {
        return striking(p, partial) || FangRecoveryMotion.active(p) || specialTraversal(p, partial);
    }

    static R6Pose hands(LocalPlayer p, float partial) {
        if (!powered(p) || competingMotion(p) || vanillaOccupiesHands(p)) return null;
        var base = FangHands.idle(p);
        // Recovery owns both arms while downed/rising.
        if (FangRecoveryMotion.downOrRising(p) || FeralDowned.isDown(p))
            return FangRecoveryMotion.handPose(p, partial, base);
        if(FeralTraversalClient.wallVisual(p))return FangTraversalPose.hands(p,partial,base);
        if(FeralTraversalClient.quadPounce(p)){
            double phase=FeralTraversalClient.quadPouncePhase(p,partial);
            var ordinary=FangTraversalPose.backgroundHands(p,partial,base);
            var quad=FangQuadrupedHands.sample(p,partial,ordinary,FangQuadrupedMotion.pounceCarry(phase));
            return FangQuadrupedHands.pounce(quad,phase);
        }
        if (specialTraversal(p, partial)) return FangTraversalPose.hands(p, partial, base);
        if (striking(p, partial)) {
            var s = ACTORS.get(p).strike;
            if(s.move==FangCombatMotion.Move.QUAD_SLASH){
                var ordinary=FangTraversalPose.backgroundHands(p,partial,base);
                var quad=FangQuadrupedHands.sample(p,partial,ordinary,quadStrikeMinimum(s.progress(p,partial)));
                return FangQuadrupedHands.swipe(quad,s.right,s.progress(p,partial));
            }
            return s.move == FangCombatMotion.Move.CROSS ? FangHands.cross(s.progress(p, partial))
                : FangHands.strike(s.move == FangCombatMotion.Move.RUSH, s.right, s.progress(p, partial));
        }
        var recovery = FangRecoveryMotion.handPose(p, partial, base);
        if (recovery != null) return recovery;
        // No invented wrist gesture while fully retracted, or when native bare
        // hand attack owns the swing. Actual reveal/retract is handled by FangHands.
        if(FangClaws.presence(p,partial)<=0 || !FangCombat.canSlash(p)&&p.swinging)return null;
        var normal=FangTraversalPose.hands(p,partial,base);
        if(normal==null && FangQuadrupedMotion.weight(p,partial)<=0 && FangQuadrupedMotion.jumpWeight(p,partial)<=0)return null;
        var quad=FangQuadrupedClient.hands(p,partial,normal==null?base:normal);
        return quad==null?normal:quad;
    }

    static void clear() {
        ACTORS.values().forEach(actor -> actor.binding.close());
        ACTORS.clear();
        FangRecoveryMotion.clear();
        FangTraversalPose.clear();
        FangQuadrupedMotion.clear();
        FangHands.reset();
    }
}