package dev.xgeneration.sunspot;

import java.util.Map;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.kosmx.playerAnim.api.TransformType;
import dev.kosmx.playerAnim.api.firstPerson.FirstPersonMode;
import dev.kosmx.playerAnim.api.layered.IAnimation;
import dev.kosmx.playerAnim.core.util.Vec3f;
import dev.kosmx.playerAnim.impl.Helper;
import dev.kosmx.playerAnim.impl.animation.IBendHelper;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationFactory;
import dev.xgeneration.XGeneration;
import dev.xgeneration.feral.WolverineHandRenderScope;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.MovementInputUpdateEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import org.joml.Quaternionf;

/**
 * Guaranteed visible full-body action poses for Sunspot's Blackout, Haymaker,
 * Grab-and-Punch combo (拉住人给上一拳), and Meteor Drop.
 * Drives PlayerModel directly at setupAnim TAIL (via ColossusProportionsMixin) so
 * poses never get lost to layer ordering, while player-animation-lib handles body drop.
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class SolarCombatClient {
    private SolarCombatClient() {}

    private static final float DEG = Mth.DEG_TO_RAD;

    static final class ClientState {
        int action;
        int startTick;
        int duration;
        int param;
        Vec3 diveTarget = Vec3.ZERO;
    }

    private static final Map<AbstractClientPlayer, ClientState> STATES = SunspotLifeState.newMap();

    private static float shakeMag;
    private static float shakePrev;
    private static float blackoutVignette;
    private static float blackoutVignettePrev;

    static void receiveAction(int playerId, int action, int duration, int param, Vec3 diveTarget) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || !(mc.level.getEntity(playerId) instanceof AbstractClientPlayer p) || !p.isAlive() || p.isRemoved()) return;
        if (action == SolarCombat.ACTION_NONE) {
            STATES.remove(p);
            return;
        }
        ClientState s = STATES.computeIfAbsent(p, k -> new ClientState());
        s.action = action;
        s.startTick = p.tickCount;
        s.duration = Math.max(1, duration);
        s.param = param;
        s.diveTarget = diveTarget;

        if (p == mc.player) {
            switch (action) {
                case SolarCombat.ACTION_HAYMAKER_PUNCH -> addShake(0.55f + 0.45f * (param / 100f));
                case SolarCombat.ACTION_THROW -> addShake(0.85f);
                case SolarCombat.ACTION_METEOR_LEAP -> addShake(0.45f);
                case SolarCombat.ACTION_METEOR_LAND -> addShake(1.75f);
                case SolarCombat.ACTION_MINISUN_THROW -> addShake(0.55f + 0.50f * (param / 100f));
            }
        }
    }

    static ClientState state(AbstractClientPlayer p) {
        ClientState s = STATES.get(p);
        if (s == null) return null;
        if (actionExpired(p,s)) {
            STATES.remove(p);
            return null;
        }
        return s;
    }

    private static boolean actionExpired(AbstractClientPlayer p, ClientState s) {
        int age = p.tickCount - s.startTick;
        // Haymaker alone may hold twelve ticks past the charge animation before auto-throw.
        int grace = s.action == SolarCombat.ACTION_HAYMAKER_CHARGE ? 16 : 4;
        return age < 0 || age > s.duration + grace || p.isRemoved() || !p.isAlive();
    }

    static boolean actionActive(AbstractClientPlayer p) {
        return state(p) != null || SolarFireClient.absorbing(p);
    }

    static boolean meteorDiving(AbstractClientPlayer p) {
        ClientState s = state(p);
        return s != null && s.action == SolarCombat.ACTION_METEOR_DIVE;
    }

    static void addShake(float amount) {
        shakeMag = Math.min(2.4f, shakeMag + amount);
    }

    static float sampleShake(float pt) {
        return Mth.lerp(pt, shakePrev, shakeMag);
    }

    /** Pitch the entire player body head-down along the meteor dive vector. */
    static boolean overrideTilt(AbstractClientPlayer p, PoseStack stack, float bodyYaw, float partial) {
        ClientState s = state(p);
        if (s == null || s.action != SolarCombat.ACTION_METEOR_DIVE) return false;
        Vec3 dir = s.diveTarget.subtract(p.getPosition(partial));
        if (dir.lengthSqr() < 1e-4) dir = new Vec3(0, -1, 0);
        else dir = dir.normalize();
        double horiz = Math.max(0.05, Math.hypot(dir.x, dir.z));
        float targetPitch = (float) Math.atan2(-dir.y, horiz);
        float tilt = Mth.clamp(Mth.HALF_PI + targetPitch, 0.9f, 2.85f);
        float lookYaw = Mth.wrapDegrees(p.getViewYRot(partial) - bodyYaw) * DEG;
        float hip = p.getBbHeight() * 0.49f;
        stack.translate(0, hip, 0);
        stack.mulPose(new Quaternionf().rotateY(-lookYaw).rotateX(-tilt));
        stack.translate(0, -hip, 0);
        return true;
    }

    /** Directly applies crisp articulated poses to PlayerModel every rendered frame. */
    private record ChargePose(float previous, float current, float previousAir, float currentAir) {}
    private static final Map<AbstractClientPlayer, ChargePose> CHARGE_POSE = SunspotLifeState.newMap();

    @SubscribeEvent
    public static void chargeTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof AbstractClientPlayer p)) return;
        if (!p.isAlive() || p.isRemoved() || p.isSpectator()) {
            CHARGE_POSE.remove(p);
            return;
        }
        ChargePose pose = CHARGE_POSE.get(p);
        boolean charging = SolarFireClient.absorbing(p);
        if (pose == null && !charging) return;
        float from = pose == null ? 0f : pose.current;
        float to = Mth.clamp(from + (charging ? 1f / 8f : -1f / 6f), 0f, 1f);
        // Only a genuine accepted hover gets the aerial stance. During release keep
        // that stance while its charge weight fades into the live flight baseline.
        boolean airborne = charging ? SunspotFlightPose.absorbingHover(p)
                : pose != null && pose.currentAir > 0f && !p.onGround();
        float airFrom = pose == null ? (airborne ? 1f : 0f) : pose.currentAir;
        float airTo = Mth.clamp(airFrom + (airborne ? 1f / 6f : -1f / 6f), 0f, 1f);
        if (from == 0f && to == 0f) CHARGE_POSE.remove(p);
        else CHARGE_POSE.put(p, new ChargePose(from, to, airFrom, airTo));
    }

    public static void applyModelPose(PlayerModel<?> model, LivingEntity entity) {
        if (!(entity instanceof AbstractClientPlayer p) || WolverineHandRenderScope.active()
                || FirstPersonMode.isFirstPersonPass()) return;
        float pt = Minecraft.getInstance().getFrameTime();
        float clock = p.tickCount + pt;
        ClientState s = state(p);

        if (s != null) {
            float age = Math.max(0f, p.tickCount - s.startTick + pt);
            float t = Mth.clamp(age / Math.max(1f, s.duration), 0f, 1f);
            switch (s.action) {
                case SolarCombat.ACTION_HAYMAKER_CHARGE -> poseCharge(model, age, clock);
                case SolarCombat.ACTION_HAYMAKER_PUNCH -> posePunch(model, t);
                case SolarCombat.ACTION_GRAB_HOLD -> poseGrab(model, age, clock, p.getViewXRot(pt));
                case SolarCombat.ACTION_THROW -> poseGrabPunch(model, t);
                case SolarCombat.ACTION_METEOR_LEAP -> poseLeap(model, t);
                case SolarCombat.ACTION_METEOR_DIVE -> poseDive(model, clock);
                case SolarCombat.ACTION_METEOR_LAND -> poseLand(model, t);
                case SolarCombat.ACTION_MINISUN_CHARGE -> poseMiniSunCharge(model, age, clock);
                case SolarCombat.ACTION_MINISUN_THROW -> poseMiniSunThrow(model, t);
            }
            syncOverlays(model);
            return;
        }

        ChargePose pose = CHARGE_POSE.get(p);
        if (pose != null) {
            poseBlackout(model, clock, smooth(Mth.lerp(pt, pose.previous, pose.current)),
                    smooth(Mth.lerp(pt, pose.previousAir, pose.currentAir)));
            syncOverlays(model);
        }
    }

    public static void resetPivots(PlayerModel<?> m) {
        m.body.setPos(0f, 0f, 0f);
        m.jacket.setPos(0f, 0f, 0f);
        m.rightArm.setPos(-5f, 2f, 0f);
        m.leftArm.setPos(5f, 2f, 0f);
        m.rightLeg.setPos(-1.9f, 12f, 0f);
        m.leftLeg.setPos(1.9f, 12f, 0f);
        m.rightSleeve.setPos(-5f, 2f, 0f);
        m.leftSleeve.setPos(5f, 2f, 0f);
        m.rightPants.setPos(-1.9f, 12f, 0f);
        m.leftPants.setPos(1.9f, 12f, 0f);
    }

    /** Glue shoulder and hip pivots directly to the rotated torso box so limbs never detach from body. */
    private static void attachLimbsToBody(PlayerModel<?> m) {
        Quaternionf q = new Quaternionf().rotationZYX(m.body.zRot, m.body.yRot, m.body.xRot);
        org.joml.Vector3f ra = q.transform(new org.joml.Vector3f(-5f, 2f, 0f));
        org.joml.Vector3f la = q.transform(new org.joml.Vector3f(5f, 2f, 0f));
        org.joml.Vector3f rl = q.transform(new org.joml.Vector3f(-1.9f, 12f, 0f));
        org.joml.Vector3f ll = q.transform(new org.joml.Vector3f(1.9f, 12f, 0f));
        m.rightArm.setPos(m.body.x + ra.x, m.body.y + ra.y, m.body.z + ra.z);
        m.leftArm.setPos(m.body.x + la.x, m.body.y + la.y, m.body.z + la.z);
        m.rightLeg.setPos(m.body.x + rl.x, m.body.y + rl.y, m.body.z + rl.z);
        m.leftLeg.setPos(m.body.x + ll.x, m.body.y + ll.y, m.body.z + ll.z);
    }

    private static void syncOverlays(PlayerModel<?> m) {
        m.hat.copyFrom(m.head);
        m.jacket.copyFrom(m.body);
        m.rightSleeve.copyFrom(m.rightArm);
        m.leftSleeve.copyFrom(m.leftArm);
        m.rightPants.copyFrom(m.rightLeg);
        m.leftPants.copyFrom(m.leftLeg);
    }

    private static void bend(ModelPart part, float amount) {
        if (Helper.isBendEnabled()) IBendHelper.INSTANCE.bend(part, 0f, 0f);
    }

    /** Authentic blocky Minecraft style: zero joint bending, so SunspotLayer's aura matches every edge exactly. */
    static Float activeBend(AbstractClientPlayer p, String bone) {
        return Helper.isBendEnabled() && actionActive(p) ? 0f : null;
    }

    private static void mixRot(ModelPart part, float x, float y, float z, float w) {
        part.xRot = Mth.lerp(w, part.xRot, x);
        part.yRot = Mth.lerp(w, part.yRot, y);
        part.zRot = Mth.lerp(w, part.zRot, z);
    }

    private static void poseBlackout(PlayerModel<?> m, float clock, float w, float air) {
        // Ground: the established planted A-frame. Air: relaxed hovering legs and
        // open hands at the sides, both drawing inward without a prone sprint pose.
        float pulse = Mth.sin(clock * 0.30f) * 0.03f;
        float tremor = Mth.sin(clock * 4.0f) * 0.015f;
        mixRot(m.body, 0f, 0f, 0f, w);
        mixRot(m.head, Mth.lerp(air, -0.16f + tremor * 0.4f, m.head.xRot),
                Mth.lerp(air, 0f, m.head.yRot), Mth.lerp(air, 0f, m.head.zRot), w);
        float armPitch = Mth.lerp(air, 0.08f, -0.06f);
        float armSpread = Mth.lerp(air, 0.48f, 0.57f);
        float armYaw = Mth.lerp(air, 0.08f, 0.11f);
        mixRot(m.rightArm, armPitch + tremor, armYaw, armSpread + pulse, w);
        mixRot(m.leftArm, armPitch - tremor, -armYaw, -armSpread - pulse, w);
        float legSpread = Mth.lerp(air, 0.13f, 0.065f);
        mixRot(m.rightLeg, -0.18f * air, 0.06f, legSpread, w);
        mixRot(m.leftLeg, 0.10f * air, -0.06f, -legSpread, w);
        float gather = 4f * w * (1f - w);
        m.body.xRot += 0.10f * gather * (1f - 0.72f * air);
        m.rightArm.xRot -= 0.30f * gather;
        m.leftArm.xRot -= 0.30f * gather;
        if (w >= 0.99f) zeroBends(m);
    }

    private static void zeroBends(PlayerModel<?> m) {
        bend(m.rightArm, 0f);
        bend(m.leftArm, 0f);
        bend(m.rightLeg, 0f);
        bend(m.leftLeg, 0f);
        bend(m.rightSleeve, 0f);
        bend(m.leftSleeve, 0f);
        bend(m.rightPants, 0f);
        bend(m.leftPants, 0f);
    }

    private static void poseCharge(PlayerModel<?> m, float age, float clock) {
        float c = smooth(Mth.clamp(age / 12f, 0f, 1f));
        float tremor = c > 0.5f ? Mth.sin(clock * 3.1f) * 0.04f * c : 0f;
        mixRot(m.body, 0.08f, 0.50f + tremor, 0.04f, c);
        mixRot(m.rightArm, 0.62f + tremor, 0.18f, 0.36f, c);
        mixRot(m.leftArm, -1.05f, -0.32f, -0.18f, c);
        mixRot(m.rightLeg, 0.24f, 0.06f, 0.10f, c);
        mixRot(m.leftLeg, -0.26f, -0.06f, -0.08f, c);
        attachLimbsToBody(m);
        zeroBends(m);
    }

    private static void posePunch(PlayerModel<?> m, float t) {
        float punchW = t < 0.20f ? easeOutExpo(t / 0.20f) : 1f - smooth((t - 0.52f) / 0.48f);
        float fromWind = t < 0.20f ? 1f - easeOutExpo(t / 0.20f) : 0f;
        mixRot(m.body, 0.16f, Mth.lerp(fromWind, -0.62f, 0.50f), -0.05f, punchW);
        mixRot(m.rightArm,
                Mth.lerp(fromWind, -1.62f, 0.62f),
                Mth.lerp(fromWind, -0.26f, 0.18f),
                Mth.lerp(fromWind, -0.06f, 0.36f), punchW);
        mixRot(m.leftArm, 0.62f, -0.24f, -0.38f, punchW);
        mixRot(m.rightLeg, 0.30f, 0.08f, 0.10f, punchW);
        mixRot(m.leftLeg, -0.32f, -0.06f, -0.08f, punchW);
        attachLimbsToBody(m);
        zeroBends(m);
    }

    private static void poseGrab(PlayerModel<?> m, float age, float clock, float viewPitch) {
        float w = smooth(Mth.clamp(age / 3f, 0f, 1f));
        float tremor = Mth.sin(clock * 2.2f) * 0.025f;
        float aimPitch = Mth.clamp(viewPitch * DEG * 0.68f, -0.5f, 0.5f);
        // Pure blocky Minecraft silhouette: LEFT arm straight forward grabbing victim, RIGHT arm straight back!
        mixRot(m.body, 0.06f, 0.46f, 0.02f, w);
        mixRot(m.leftArm, -1.55f + aimPitch + tremor, 0.0f, 0.0f, w);
        mixRot(m.rightArm, 0.68f + tremor, 0.22f, 0.42f, w);
        mixRot(m.rightLeg, 0.20f, 0.06f, 0.10f, w);
        mixRot(m.leftLeg, -0.20f, -0.06f, -0.10f, w);
        attachLimbsToBody(m);
        zeroBends(m);
    }

    /** Grab-Punch combo with pure straight blocky Minecraft arms & legs. */
    private static void poseGrabPunch(PlayerModel<?> m, float t) {
        float w = t < 0.64f ? 1f : 1f - smooth((t - 0.64f) / 0.36f);
        float strike = t < 0.25f ? 0f : easeOutExpo(Mth.clamp((t - 0.25f) / 0.20f, 0f, 1f));
        mixRot(m.body,
                Mth.lerp(strike, 0.06f, 0.20f),
                Mth.lerp(strike, 0.50f, -0.72f),
                Mth.lerp(strike, 0.03f, -0.07f), w);
        mixRot(m.rightArm,
                Mth.lerp(strike, 0.72f, -1.62f),
                Mth.lerp(strike, 0.24f, -0.28f),
                Mth.lerp(strike, 0.44f, -0.06f), w);
        mixRot(m.leftArm,
                Mth.lerp(strike, -1.52f, 0.68f),
                Mth.lerp(strike, 0.0f, -0.24f),
                Mth.lerp(strike, 0.0f, -0.42f), w);
        mixRot(m.rightLeg, Mth.lerp(strike, 0.20f, 0.34f), 0.08f, 0.10f, w);
        mixRot(m.leftLeg, Mth.lerp(strike, -0.22f, -0.36f), -0.06f, -0.10f, w);
        attachLimbsToBody(m);
        zeroBends(m);
    }

    private static void poseLeap(PlayerModel<?> m, float t) {
        float soar = smooth(Mth.clamp((t - 0.15f) / 0.45f, 0f, 1f));
        m.body.setRotation(Mth.lerp(soar, 0.22f, -0.10f), 0f, 0f);
        m.rightArm.setRotation(Mth.lerp(soar, 0.48f, -2.78f), 0f, 0.20f);
        m.leftArm.setRotation(Mth.lerp(soar, 0.48f, -1.15f), 0f, -0.32f);
        m.leftLeg.setRotation(Mth.lerp(soar, -0.34f, -0.56f), 0f, -0.08f);
        m.rightLeg.setRotation(Mth.lerp(soar, -0.28f, 0.22f), 0f, 0.08f);
        attachLimbsToBody(m);
        zeroBends(m);
    }

    private static void poseDive(PlayerModel<?> m, float clock) {
        float buzz = Mth.sin(clock * 2.2f) * 0.03f;
        m.body.setRotation(0.06f, -0.14f, 0f);
        m.head.xRot = -0.26f;
        m.rightArm.setRotation(-3.04f + buzz, 0f, 0.05f);
        m.leftArm.setRotation(0.28f + buzz, 0f, -0.18f);
        m.rightLeg.setRotation(0.06f, 0f, 0.04f);
        m.leftLeg.setRotation(0.14f, 0f, -0.04f);
        attachLimbsToBody(m);
        zeroBends(m);
    }

    private static void poseLand(PlayerModel<?> m, float t) {
        float w = t < 0.48f ? 1f : 1f - smooth((t - 0.48f) / 0.52f);
        mixRot(m.body, 0.46f, 0.22f, -0.05f, w);
        m.head.xRot = Mth.lerp(w, m.head.xRot, -0.44f);
        mixRot(m.rightArm, -0.78f, -0.14f, 0.16f, w);
        mixRot(m.leftArm, 0.54f, -0.28f, -0.72f, w);
        mixRot(m.leftLeg, -0.92f, -0.12f, -0.16f, w);
        mixRot(m.rightLeg, 0.34f, 0.10f, 0.14f, w);
        attachLimbsToBody(m);
        zeroBends(m);
    }

    /** Authentic blocky Minecraft Spirit Bomb pose: both straight arms lifted overhead, zero joint bending! */
    private static void poseMiniSunCharge(PlayerModel<?> m, float age, float clock) {
        float w = smooth(Mth.clamp(age / 5f, 0f, 1f));
        float charge = Mth.clamp(age / 50f, 0f, 1f);
        float tremor = charge > 0.35f ? Mth.sin(clock * (3.2f + charge * 2.0f)) * 0.025f * charge : 0f;
        m.body.setRotation(0f, 0f, 0f);
        m.head.setRotation(Mth.lerp(w, m.head.xRot, -0.44f), 0f, 0f);
        mixRot(m.rightArm, -2.92f + tremor, 0f, 0.22f + 0.06f * charge, w);
        mixRot(m.leftArm, -2.92f - tremor, 0f, -0.22f - 0.06f * charge, w);
        mixRot(m.rightLeg, 0f, 0.05f, 0.10f, w);
        mixRot(m.leftLeg, 0f, -0.05f, -0.10f, w);
        zeroBends(m);
    }

    /** Both straight arms slam forward to launch the Mini-Sun. */
    private static void poseMiniSunThrow(PlayerModel<?> m, float t) {
        float w = t < 0.25f ? easeOutExpo(t / 0.25f) : 1f - smooth((t - 0.45f) / 0.55f);
        mixRot(m.body, 0.16f, 0f, 0f, w);
        mixRot(m.rightArm, -1.58f, -0.08f, 0.12f, w);
        mixRot(m.leftArm, -1.58f, 0.08f, -0.12f, w);
        mixRot(m.rightLeg, 0.22f, 0.05f, 0.08f, w);
        mixRot(m.leftLeg, -0.22f, -0.05f, -0.08f, w);
        attachLimbsToBody(m);
        zeroBends(m);
    }

    @SubscribeEvent
    public static void clientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        shakePrev = shakeMag;
        shakeMag *= 0.72f;
        if (shakeMag < 0.01f) shakeMag = 0f;

        blackoutVignettePrev = blackoutVignette;
        boolean draining = mc.player != null && SolarFireClient.absorbing(mc.player);
        blackoutVignette = Mth.lerp(draining ? 0.16f : 0.14f, blackoutVignette, draining ? 1f : 0f);
        if (blackoutVignette < 0.01f) blackoutVignette = 0f;

        if (mc.level == null) {
            CHARGE_POSE.clear();
            STATES.clear();
            return;
        }
        STATES.entrySet().removeIf(e -> {
            AbstractClientPlayer p = e.getKey();
            ClientState s = e.getValue();
            return p.level() != mc.level || actionExpired(p,s);
        });
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        STATES.clear();
        shakeMag = shakePrev = 0f;
        blackoutVignette = blackoutVignettePrev = 0f;
    }

    /** Prevent pilot input while actually absorbing; an existing flight may hover. */
    @SubscribeEvent
    public static void lockBlackoutMovement(MovementInputUpdateEvent event) {
        Minecraft mc = Minecraft.getInstance();
        var p = mc.player;
        if (p == null || event.getEntity() != p) return;
        // The server may be searching without any energy source. A held key alone is not an intake.
        boolean channeling = SolarFireClient.absorbing(p);
        ClientState cs = state(p);
        if (!channeling && cs != null && cs.action == SolarCombat.ACTION_MINISUN_CHARGE) {
            event.getInput().forwardImpulse *= 0.58f;
            event.getInput().leftImpulse *= 0.58f;
            return;
        }
        if (!channeling) return;
        var input = event.getInput();
        input.forwardImpulse = 0f;
        input.leftImpulse = 0f;
        input.up = false;
        input.down = false;
        input.left = false;
        input.right = false;
        input.jumping = false;
        input.shiftKeyDown = false;
        // Flight is preserved when already active. SolarAerobatics holds its velocity
        // at zero; the server alone owns entitlement and the successful intake state.
    }

    @SubscribeEvent
    public static void blackoutOverlay(RenderGuiOverlayEvent.Post event) {
        if (event.getOverlay() != VanillaGuiOverlay.VIGNETTE.type()) return;
        float v = Mth.lerp(event.getPartialTick(), blackoutVignettePrev, blackoutVignette);
        if (v <= 0.01f) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.options.hideGui) return;
        int w = event.getWindow().getGuiScaledWidth();
        int h = event.getWindow().getGuiScaledHeight();
        var g = event.getGuiGraphics();
        // Progressive diegetic blackout: surrounding screen grows noticeably darker as energy & overcharge climb!
        float charge = Math.min(1.6f, SolarFireClient.sunIntensity(mc.player));
        float norm = Mth.clamp(charge / 1.5f, 0f, 1f);
        float throb = charge > 0.55f
                ? (0.5f + 0.5f * Mth.sin((mc.player.tickCount + event.getPartialTick()) * (0.24f + norm * 0.22f))) * 28f * norm
                : 0f;
        int centerAlpha = Math.min(125, Math.round(v * (24f + 78f * norm) + throb * 0.45f));
        int edgeAlpha = Math.min(238, Math.round(v * (88f + 138f * norm) + throb));
        g.fill(0, 0, w, h, (centerAlpha << 24) | 0x040207);
        int bandY = Math.max(28, h / 3);
        int bandX = Math.max(36, w / 3);
        g.fillGradient(0, 0, w, bandY, (edgeAlpha << 24) | 0x010104, 0x00000000);
        g.fillGradient(0, h - bandY, w, h, 0x00000000, (edgeAlpha << 24) | 0x010104);
        // Subtle vertical left/right darkening bands drawn via thin horizontal fill strips using rotated/stepped alpha.
        int edgeSide = Math.round(edgeAlpha * 0.56f);
        for (int s = 0; s < 12; s++) {
            float t = (12 - s) / 12f;
            int a = Math.round(edgeSide * t * t);
            int sw = Math.max(1, (bandX + 11) / 12);
            int x0 = s * sw;
            int x1 = w - (s + 1) * sw;
            g.fill(x0, 0, x0 + sw, h, (a << 24) | 0x010104);
            g.fill(x1, 0, x1 + sw, h, (a << 24) | 0x010104);
        }
    }

    /** First-person BOTH hands choreography: left hand grabs while right fist pulls back & smashes through! */
    @SubscribeEvent
    public static void renderHand(RenderHandEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        AbstractClientPlayer p = mc.player;
        float pt = event.getPartialTick();
        PoseStack pose = event.getPoseStack();
        boolean main = event.getHand() == InteractionHand.MAIN_HAND;

        ClientState s = state(p);
        if (s != null) {
            float age = Math.max(0f, p.tickCount - s.startTick + pt);
            float t = Mth.clamp(age / Math.max(1f, s.duration), 0f, 1f);
            switch (s.action) {
                case SolarCombat.ACTION_HAYMAKER_CHARGE -> {
                    if (!main) return;
                    float c = Mth.clamp(age / 14f, 0f, 1f);
                    float shake = c > 0.55f ? Mth.sin((p.tickCount + pt) * 3.1f) * 0.025f * c : 0f;
                    pose.translate(0.24f * c + shake, -0.08f * c, 0.28f * c);
                    pose.mulPose(Axis.YP.rotationDegrees(-32f * c));
                    pose.mulPose(Axis.XP.rotationDegrees(-18f * c));
                }
                case SolarCombat.ACTION_HAYMAKER_PUNCH -> {
                    if (!main) return;
                    float swing = t < 0.20f ? easeOutExpo(t / 0.20f) : 1f - smooth((t - 0.30f) / 0.70f);
                    pose.translate(-0.24f * swing, 0.06f * swing, -0.54f * swing);
                    pose.mulPose(Axis.YP.rotationDegrees(26f * swing));
                    pose.mulPose(Axis.XP.rotationDegrees(-34f * swing));
                    pose.mulPose(Axis.ZP.rotationDegrees(-20f * swing));
                }
                case SolarCombat.ACTION_GRAB_HOLD -> {
                    float tremor = Mth.sin((p.tickCount + pt) * 1.8f) * 0.018f;
                    if (!main) {
                        // Left hand extended forward holding victim!
                        pose.translate(0.14f, 0.08f + tremor, -0.34f);
                        pose.mulPose(Axis.XP.rotationDegrees(-24f));
                    } else {
                        // Right fist pulled far back charging the punch!
                        pose.translate(0.26f + tremor, -0.08f, 0.28f);
                        pose.mulPose(Axis.YP.rotationDegrees(-34f));
                        pose.mulPose(Axis.XP.rotationDegrees(-16f));
                    }
                }
                case SolarCombat.ACTION_THROW -> {
                    float strike = t < 0.25f ? 0f : (t < 0.50f ? easeOutExpo((t - 0.25f) / 0.25f) : 1f - smooth((t - 0.50f) / 0.50f));
                    if (!main) {
                        pose.translate(0.12f * (1f - strike), 0.06f * (1f - strike), Mth.lerp(strike, -0.36f, 0.24f));
                    } else {
                        pose.translate(Mth.lerp(strike, 0.26f, -0.26f), Mth.lerp(strike, -0.08f, 0.08f), Mth.lerp(strike, 0.28f, -0.56f));
                        pose.mulPose(Axis.YP.rotationDegrees(Mth.lerp(strike, -34f, 28f)));
                        pose.mulPose(Axis.XP.rotationDegrees(Mth.lerp(strike, -16f, -38f)));
                    }
                }
                case SolarCombat.ACTION_METEOR_DIVE -> {
                    if (!main) return;
                    pose.translate(-0.14f, 0.16f, -0.34f);
                    pose.mulPose(Axis.XP.rotationDegrees(-46f));
                }
                case SolarCombat.ACTION_METEOR_LAND -> {
                    if (!main) return;
                    float drop = 1f - smooth(t);
                    pose.translate(-0.10f * drop, -0.32f * drop, -0.24f * drop);
                    pose.mulPose(Axis.XP.rotationDegrees(42f * drop));
                }
                case SolarCombat.ACTION_MINISUN_CHARGE -> {
                    float c = smooth(Mth.clamp(age / 6f, 0f, 1f));
                    float charge = Mth.clamp(age / 50f, 0f, 1f);
                    float shake = charge > 0.35f ? Mth.sin((p.tickCount + pt) * 4.2f) * 0.015f * charge : 0f;
                    float sign = main ? 1f : -1f;
                    pose.translate(0.14f * sign * c + shake, 0.24f * c, -0.06f * c);
                    pose.mulPose(Axis.XP.rotationDegrees(-46f * c));
                    pose.mulPose(Axis.ZP.rotationDegrees(-14f * sign * c));
                }
                case SolarCombat.ACTION_MINISUN_THROW -> {
                    float push = t < 0.25f ? easeOutExpo(t / 0.25f) : 1f - smooth((t - 0.35f) / 0.65f);
                    float sign = main ? 1f : -1f;
                    pose.translate(-0.10f * sign * push, 0.04f * push, -0.46f * push);
                    pose.mulPose(Axis.XP.rotationDegrees(-32f * push));
                }
            }
            return;
        }

        if (SolarFireClient.absorbing(p)) {
            // Clean heroic power-up fists pushed slightly down-and-out at lower edges with subtle tremor.
            float tremor = Mth.sin((p.tickCount + pt) * 4.1f) * 0.012f;
            float sign = main ? 1f : -1f;
            pose.translate(0.16f * sign + tremor, -0.12f, 0.02f);
            pose.mulPose(Axis.ZP.rotationDegrees(-12f * sign));
            pose.mulPose(Axis.XP.rotationDegrees(-14f));
        }
    }

    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        @SubscribeEvent
        public static void setup(FMLClientSetupEvent event) {
            PlayerAnimationFactory.ANIMATION_DATA_FACTORY.registerFactory(
                    XGeneration.id("sunspot_action"), 70, BodyDropAnim::new);
        }
    }

    /** Only handles root body vertical drop during the 3-point superhero crater crouch. */
    private record BodyDropAnim(AbstractClientPlayer player) implements IAnimation {
        @Override
        public boolean isActive() {
            ClientState s = state(player);
            return s != null && s.action == SolarCombat.ACTION_METEOR_LAND;
        }

        @Override
        public void setupAnim(float delta) {}

        @Override
        public Vec3f get3DTransform(String part, TransformType type, float delta, Vec3f base) {
            if (FirstPersonMode.isFirstPersonPass() || type != TransformType.POSITION || !"body".equals(part))
                return base;
            ClientState s = state(player);
            if (s == null || s.action != SolarCombat.ACTION_METEOR_LAND) return base;
            float age = Math.max(0f, player.tickCount - s.startTick + delta);
            float t = Mth.clamp(age / Math.max(1f, s.duration), 0f, 1f);
            float w = t < 0.48f ? 1f : 1f - smooth((t - 0.48f) / 0.52f);
            return new Vec3f(base.getX(), base.getY() + 4.3f * w, base.getZ());
        }
    }

    private static float smooth(float x) {
        x = Mth.clamp(x, 0f, 1f);
        return x * x * (3f - 2f * x);
    }

    private static float easeOutExpo(float x) {
        x = Mth.clamp(x, 0f, 1f);
        return x >= 1f ? 1f : 1f - (float) Math.pow(2.0, -10.0 * x);
    }
}
