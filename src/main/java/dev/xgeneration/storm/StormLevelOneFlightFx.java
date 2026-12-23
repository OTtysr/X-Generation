package dev.xgeneration.storm;

import dev.xgeneration.client.ShaderCompat;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.kosmx.playerAnim.api.firstPerson.FirstPersonMode;
import dev.xgeneration.XGeneration;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Local wind only: player motion is sampled, never set; no camera or weather changes. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class StormLevelOneFlightFx {
    private static final double VIEW_SQR = 48 * 48;
    static final double NATIVE_STEP_SQR = 1.95 * 1.95;
    private static final int MAX_WAKES = 16, MAX_RINGS = 24, MAX_SPARKS = 10, MAX_SHEARS = 64;
    private static final int TRAIL_LIFE = 9, RING_LIFE = 16, ARC_LIFE = 4, STORM_TRAIL_LIFE = 24;
    private static final int BOOST_TRAIL_LIFE = 34, BOOST_PEEL_LIFE = 8;
    private static final int MAX_GROUND = 20, GROUND_STEPS = 5;
    private static final double GROUND_RANGE = 2.90, GROUND_VIEW_SQR = 24 * 24;
    private static final int MIST = 0xCFCECA, SMOKE = 0x555753, PALE = 0xFFF7E7;
    private static final int BOLT_CORE = 0xF7FBFF, BOLT_EDGE = 0xBEDBFA;
    private static final int STORM_INK = 0x414C57, STORM_SLATE = 0x99ACB8, STORM_RIM = 0xEEF1F3;
    private static final RenderType AIR = WindMaterial.createType();
    private static final double TAU = Math.PI * 2;
    private static final Map<AbstractClientPlayer, Wake> WAKES = new HashMap<>();
    private static final ArrayDeque<Ring> RINGS = new ArrayDeque<>();
    private static final ArrayDeque<Arc> ARCS = new ArrayDeque<>();
    private static final ArrayDeque<Shear> SHEARS = new ArrayDeque<>();
    private static final ArrayDeque<GroundWave> GROUND = new ArrayDeque<>();
    private static final Matrix4f BOOT_VIEW_INVERSE = new Matrix4f();
    private static ClientLevel world;
    private static long nextRumble, bootPass;

    private record Ring(Vec3 center, long birth, int seed, boolean launch) {}
    private record Arc(Vec3 a, Vec3 bend, Vec3 b, Vec3 c, long birth) {}
    private record Shear(Vec3 origin, Vec3 direction, Vec3 bow, double length, long birth, int life, int alpha) {}
    private record Sample(Vec3 feet, Vec3 side, long birth) {}
    private record Boots(Vec3 left, Vec3 right) {
        Vec3 at(int side) { return side == 0 ? left : right; }
    }
    private record BootCapture(Vector3f left, Vector3f right, long pass, int tick, float partial) {}
    private record StormSample(Vec3 feet, Vec3 back, double travel, double sprint, long birth,
                               Boots boots, Vec3 slip) {}
    private record GroundWave(Vec3 contact, Vec3[][] paths, long birth, int life, double pressure, boolean landing) {}

    private static final class Wake {
        final ArrayDeque<Sample> trail = new ArrayDeque<>(TRAIL_LIFE);
        final ArrayDeque<StormSample> stormTrail = new ArrayDeque<>(BOOST_TRAIL_LIFE);
        long seen, nextArc, nextWhoosh, nextFloorSample, nextGroundWave, lastSprint = Long.MIN_VALUE;
        int phase, boost;
        boolean tierTwo;
        double downwash, hoverBlend, angle, groundBlend, previousTravel, travel, waveFlow;
        double previousSprint, sprint;
        Vec3 last, motion = Vec3.ZERO, back, floor, stormFloorProbe;
        BootCapture bootCapture;
        Boots boots;
        int lastBootTick;

        Wake(Vec3 first, Vec3 back, long now) {
            this.last = first;
            this.back = back;
            this.nextArc = now + 24;
        }
    }

    private StormLevelOneFlightFx() {}

    private static void world(ClientLevel current) {
        if (world == current) return;
        world = current;
        WAKES.clear();
        RINGS.clear();
        ARCS.clear();
        SHEARS.clear();
        GROUND.clear();
        nextRumble = bootPass = 0;
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        var mc = Minecraft.getInstance();
        world(mc.level);
        if (world == null || mc.player == null || mc.isPaused()) return;
        long now = world.getGameTime();
        Vec3 observer = mc.gameRenderer.getMainCamera().getPosition();
        ParticleStatus detail = mc.options.particles().get();
        RINGS.removeIf(r -> now - r.birth >= RING_LIFE);
        ARCS.removeIf(a -> now - a.birth >= ARC_LIFE);
        SHEARS.removeIf(s -> now - s.birth >= s.life);
        GROUND.removeIf(g -> now - g.birth >= g.life);
        WAKES.keySet().removeIf(p -> !visible(p, observer));
        update(mc.player, observer, now, detail);
        for (var p : world.players()) if (p != mc.player) update(p, observer, now, detail);
        WAKES.values().removeIf(w -> w.seen != now);
    }

    private static boolean visible(AbstractClientPlayer p, Vec3 eye) {
        return p.isAlive() && !p.isInvisible() && !p.isSpectator() && !p.isPassenger()
                && !p.isInWaterOrBubble() && !p.isInLava() && p.distanceToSqr(eye) < VIEW_SQR;
    }

    private static void update(AbstractClientPlayer p, Vec3 observer, long now, ParticleStatus detail) {
        if (!visible(p, observer)) return;
        int state = StormControls.flightFxState(p);
        if (state == 0) {
            Wake previous = WAKES.remove(p);
            if (previous != null && !previous.tierTwo && p.onGround()) finishGroundWash(p, previous, observer, now, detail);
            return;
        }
        if (!WAKES.containsKey(p) && WAKES.size() >= MAX_WAKES) return;
        Vec3 feet = p.position();
        Vec3 yawBack = Vec3.directionFromRotation(0, p.getYRot()).scale(-1);
        Wake wake = WAKES.computeIfAbsent(p, key -> new Wake(feet, yawBack, now));
        if (wake.phase != 0 && wake.seen == now) return;
        wake.seen = now;
        int oldPhase = wake.phase;
        wake.phase = state;
        boolean tierTwo = StormControls.visualLevelTwo(p);
        if (tierTwo != wake.tierTwo) {
            wake.tierTwo = tierTwo;
            wake.floor = null;
            wake.nextFloorSample = 0;
            wake.groundBlend = wake.previousTravel = wake.travel = 0;
            clearSprint(wake);
            wake.trail.clear();
            wake.stormTrail.clear();
        }
        Vec3 step = feet.subtract(wake.last);
        wake.last = feet;

        // The active native propeller can clear 1.2 blocks in a normal tick. The
        // original correction guard stays exact for ordinary flight and all other movement.
        boolean nativeBoost = tierTwo && (state == 1 || state == 3) && StormControls.flightBoostVisual(p);
        if (step.lengthSqr() > (nativeBoost ? NATIVE_STEP_SQR : 1.44)) {
            wake.trail.clear();
            wake.stormTrail.clear();
            wake.previousTravel = wake.travel = 0;
            clearSprint(wake);
            wake.motion = Vec3.ZERO;
            wake.boost = 0;
            wake.downwash = wake.groundBlend = 0;
            wake.floor = null;
            wake.nextFloorSample = 0;
            wake.back = yawBack;
            return;
        }
        wake.motion = wake.motion.lerp(step, .33);
        double speed = wake.motion.horizontalDistance();
        Vec3 motionBack = speed > .09
                ? new Vec3(-wake.motion.x / speed, 0, -wake.motion.z / speed) : yawBack;
        Vec3 blendedBack = wake.back.lerp(motionBack, speed > .09 ? .34 : .13);
        wake.back = blendedBack.lengthSqr() < .04 ? motionBack : blendedBack.normalize();
        Vec3 side = new Vec3(wake.back.z, 0, -wake.back.x);

        boolean hover = state == 3;
        double fall = -wake.motion.y;
        if (tierTwo) {
            updateStormFlight(p, wake, feet, observer, now, oldPhase, fall, speed, nativeBoost);
            return;
        }
        double targetDownwash = hover ? 0 : state == 2 ? Mth.clamp(.35 + fall * 1.90, .43, 1.0)
                : Mth.clamp((fall - .06) * 3.1, 0, 1);
        double previousDownwash = wake.downwash;
        wake.downwash += (targetDownwash - wake.downwash) * .26;
        wake.hoverBlend += ((hover ? 1.0 : 0.0) - wake.hoverBlend) * .24;
        wake.angle = (wake.angle + spinSpeed(wake)) % TAU;
        trackGroundWash(p, wake, feet, observer, now, detail, state == 2 || state == 1 && fall > .055);

        if (state == 1 && (oldPhase == 0 || oldPhase == 3)) {
            boolean launch = oldPhase == 0;
            while (RINGS.size() >= MAX_RINGS) RINGS.removeFirst();
            RINGS.addLast(new Ring(feet.add(0, .12, 0), now, p.getId(), launch));
            fanOut(feet, p.getId(), now, launch, detail);
            whoosh(wake, feet, observer, now, launch ? .37f : .20f, launch ? .79f : 1.12f);
        } else if ((state == 2 && oldPhase != 2) || (state == 1 && previousDownwash < .44 && wake.downwash >= .44)) {
            whoosh(wake, feet, observer, now, .27f, 1.22f);
        }

        while (!wake.trail.isEmpty() && now - wake.trail.peekLast().birth >= TRAIL_LIFE) wake.trail.removeLast();
        if (!hover && (wake.motion.lengthSqr() > .005 || state == 2)) {
            while (wake.trail.size() >= TRAIL_LIFE) wake.trail.removeLast();
            wake.trail.addFirst(new Sample(feet, side, now));
        }

        boolean quick = state == 1 && wake.downwash < .35 && (speed >= .26 || p.isSprinting() && speed >= .18);
        wake.boost = Mth.clamp(wake.boost + (quick ? 1 : -2), 0, 20);
        boolean charged = state == 1 && wake.boost >= 9;
        int shearRate = detail == ParticleStatus.MINIMAL ? 6 : detail == ParticleStatus.DECREASED ? 4 : 3;
        if (!hover && (speed > .13 || wake.downwash > .48) && Math.floorMod(now + p.getId(), shearRate) == 0) {
            double sign = Math.floorMod(now / shearRate + p.getId(), 2) == 0 ? -1 : 1;
            Vec3 direction = wake.back.scale(.9 - .41 * wake.downwash).add(side.scale(.23 * sign))
                    .add(0, .09 + .91 * wake.downwash, 0).normalize();
            Vec3 root = feet.add(side.scale(sign * (.62 + .17 * wake.downwash)))
                    .add(wake.back.scale(.21)).add(0, -.25 - .20 * wake.downwash, 0);
            addShear(new Shear(root, direction, side.scale(sign * -.16).add(0, .08, 0),
                    .95 + speed * .67 + wake.downwash * .49, now, 9, 163));
        }
        if (charged && detail != ParticleStatus.MINIMAL && now >= wake.nextArc) {
            wake.nextArc = now + 78 + world.random.nextInt(42);
            while (ARCS.size() >= MAX_SPARKS) ARCS.removeFirst();
            double turn = world.random.nextBoolean() ? 1 : -1;
            Vec3 a = feet.add(wake.back.scale(1.18)).add(side.scale(.62 * turn)).add(0, .49, 0);
            ARCS.addLast(new Arc(a, a.add(wake.back.scale(.24)).add(side.scale(.15 * turn)).add(0, -.26, 0),
                    a.add(wake.back.scale(.52)).add(side.scale(-.11 * turn)).add(0, -.17, 0),
                    a.add(wake.back.scale(.82)).add(side.scale(.07 * turn)).add(0, -.41, 0), now));
            if (now >= nextRumble && feet.distanceToSqr(observer) < 16 * 16) {
                nextRumble = now + 92;
                world.playLocalSound(a.x, a.y, a.z, SoundEvents.LIGHTNING_BOLT_THUNDER, SoundSource.PLAYERS,
                        .085f, 1.45f, false);
            }
        }
    }

    private static void updateStormFlight(AbstractClientPlayer player, Wake wake, Vec3 feet, Vec3 observer,
                                          long now, int oldPhase, double fall, double speed, boolean nativeBoost) {
        double dive = Mth.clamp((fall - .038) / .26, 0, 1);
        double pathSpeed = nativeBoost ? Math.max(speed, wake.motion.length() * .78) : speed;
        double drive = Mth.clamp((pathSpeed - .063) / .139, 0, 1) * (1 - .31 * dive);
        drive = drive * drive * (3 - 2 * drive);
        wake.previousTravel = wake.travel;
        wake.travel += (drive - wake.travel) * .25;
        double oldDive = wake.downwash;
        wake.downwash += (dive - oldDive) * .27;
        wake.hoverBlend += ((wake.phase == 3 ? 1.0 : 0.0) - wake.hoverBlend) * .24;
        wake.angle = (wake.angle + spinSpeed(wake)) % TAU;
        wake.waveFlow = (wake.waveFlow + pressureRate(wake)) % 1;

        if (player.onGround()) {
            wake.stormTrail.clear();
            clearSprint(wake);
            return;
        }
        double sprintDrive = nativeBoost ? smooth((wake.motion.dot(player.getLookAngle()) - .075) / .28) : 0;
        wake.previousSprint = wake.sprint;
        wake.sprint += (sprintDrive - wake.sprint) * (sprintDrive > wake.sprint ? .47 : .32);
        if (sprintDrive > .04) wake.lastSprint = now;
        if (wake.sprint < .008) wake.sprint = 0;

        // Clip the hanging column as it approaches a real surface. The specialized ground shock
        // takes over separately; no legacy ground wash or invisible terrain pseudo-floor.
        Vec3 probe = wake.stormFloorProbe;
        if (probe == null || now >= wake.nextFloorSample || movedFromStormFloorProbe(probe, feet)) {
            wake.nextFloorSample = now + 3;
            wake.stormFloorProbe = feet;
            wake.floor = supportBelow(player, feet.add(0, .08, 0), 4.15);
        }
        double clearance = wake.floor == null ? -1 : feet.y - wake.floor.y;
        if (clearance < -.07 || clearance > 4.0) wake.floor = null;

        while (!wake.stormTrail.isEmpty()) {
            StormSample oldest = wake.stormTrail.peekLast();
            if (now - oldest.birth < stormTrailLife(oldest)) break;
            wake.stormTrail.removeLast();
        }
        if (pathSpeed >= .095 && wake.travel > .15) {
            while (wake.stormTrail.size() >= BOOST_TRAIL_LIFE) wake.stormTrail.removeLast();
            Boots boots = wake.sprint > .015 && wake.boots != null && player.tickCount - wake.lastBootTick <= 2
                    ? wake.boots : null;
            Vec3 slip = nativeBoost && wake.motion.lengthSqr() > .006 ? wake.motion.normalize().scale(-1) : wake.back;
            wake.stormTrail.addFirst(new StormSample(feet, wake.back, wake.travel, wake.sprint, now, boots, slip));
        }
        if (wake.phase == 1 && (oldPhase == 0 || oldPhase == 3)) {
            whoosh(wake, feet, observer, now, oldPhase == 0 ? .39f : .21f, oldPhase == 0 ? .75f : 1.06f);
        } else if (wake.downwash > .50 && dive > .62 && (wake.phase == 2 && oldPhase != 2
                || oldDive <= .50)) {
            whoosh(wake, feet, observer, now, .30f, 1.16f);
        }
    }

    private static double stormTrailLife(StormSample sample) {
        return STORM_TRAIL_LIFE + (BOOST_TRAIL_LIFE - STORM_TRAIL_LIFE) * sample.sprint;
    }

    private static void clearSprint(Wake wake) {
        wake.previousSprint = wake.sprint = 0;
        wake.lastSprint = Long.MIN_VALUE;
        wake.bootCapture = null;
        wake.boots = null;
    }

    private static boolean movedFromStormFloorProbe(Vec3 probe, Vec3 feet) {
        double dx = feet.x - probe.x, dz = feet.z - probe.z;
        return dx * dx + dz * dz > .40 * .40 || Mth.floor(feet.x) != Mth.floor(probe.x)
                || Mth.floor(feet.z) != Mth.floor(probe.z);
    }

    private static void trackGroundWash(AbstractClientPlayer player, Wake wake, Vec3 feet, Vec3 observer, long now,
                                        ParticleStatus detail, boolean descending) {
        if (feet.distanceToSqr(observer) >= GROUND_VIEW_SQR) {
            wake.floor = null;
            wake.groundBlend = 0;
            return;
        }
        if (player.onGround()) {
            finishGroundWash(player, wake, observer, now, detail);
            return;
        }
        if (!descending) {
            wake.groundBlend *= .69;
            if (wake.groundBlend < .045) wake.floor = null;
            return;
        }
        if (now >= wake.nextFloorSample) {
            wake.nextFloorSample = now + 2;
            wake.floor = supportBelow(player, feet.add(0, .06, 0), GROUND_RANGE + .06);
        }
        if (wake.floor == null) {
            wake.groundBlend = 0;
            return;
        }
        double clearance = feet.y - wake.floor.y;
        if (clearance < -.07 || clearance > GROUND_RANGE) {
            wake.floor = null;
            wake.groundBlend = 0;
            return;
        }
        wake.groundBlend += (1 - wake.groundBlend) * .45;
        double approach = 1 - Mth.clamp(clearance / GROUND_RANGE, 0, 1);
        double pressure = Mth.clamp(.21 + .57 * approach + .26 * wake.downwash, 0, 1);
        if (now >= wake.nextGroundWave) {
            wake.nextGroundWave = now + (detail == ParticleStatus.MINIMAL ? 8 : approach > .55 ? 5 : 7);
            spawnGroundWave(player, wake, wake.floor, pressure, now, detail, false);
        }
    }

    private static void finishGroundWash(AbstractClientPlayer player, Wake wake, Vec3 observer, long now,
                                         ParticleStatus detail) {
        double pressure = wake.groundBlend * (.56 + .38 * wake.downwash);
        wake.floor = null;
        wake.groundBlend = 0;  // Grounded snapshots can repeat: a single final pulse.
        if (pressure < .18 || player.distanceToSqr(observer) >= GROUND_VIEW_SQR) return;
        Vec3 contact = supportBelow(player, player.position().add(0, .10, 0), .55);
        if (contact != null) spawnGroundWave(player, wake, contact, pressure, now, detail, true);
    }

    private static Vec3 supportBelow(AbstractClientPlayer player, Vec3 top, double depth) {
        BlockPos column = BlockPos.containing(top);
        if (top.y < world.getMinBuildHeight() || top.y >= world.getMaxBuildHeight() + depth
                || !world.hasChunkAt(column)) return null;
        var hit = world.clip(new ClipContext(top, top.add(0, -depth, 0),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, player));
        if (hit.getType() != HitResult.Type.BLOCK || hit.isInside() || hit.getDirection() != Direction.UP
                || !world.getFluidState(hit.getBlockPos()).isEmpty()) return null;
        return hit.getLocation();
    }

    private static void spawnGroundWave(AbstractClientPlayer player, Wake wake, Vec3 at, double pressure,
                                        long now, ParticleStatus detail, boolean landing) {
        int spokes = detail == ParticleStatus.MINIMAL ? 8 : 12;
        Vec3[][] paths = new Vec3[spokes][GROUND_STEPS + 1];
        double yaw = Math.atan2(-wake.back.z, -wake.back.x);
        double advance = Mth.clamp(wake.motion.horizontalDistance() * 2.7, 0, .66);
        double maxRadius = (landing ? 1.29 : 1.02) + 1.40 * pressure;
        boolean hasSurface = false;
        for (int side = 0; side < spokes; side++) {
            double theta = yaw + .18 + (side + .06 * (side % 3)) * TAU / spokes;
            Vec3 ray = new Vec3(Math.cos(theta), 0, Math.sin(theta));
            double asymmetry = 1 + advance * .43 * Math.cos(theta - yaw) + .12 * Math.sin(side * 2.31);
            Vec3[] path = paths[side];
            path[0] = at;
            for (int step = 1; step <= GROUND_STEPS; step++) {
                double reach = maxRadius * asymmetry * step / GROUND_STEPS;
                Vec3 column = at.add(ray.scale(reach)).add(0, .56, 0);
                Vec3 next = supportBelow(player, column, 1.19);
                Vec3 previous = path[step - 1];
                if (next == null || Math.abs(next.y - previous.y) > .53) break;
                double wallCheckY = Math.max(next.y, previous.y) + .075;
                Vec3 from = new Vec3(previous.x, wallCheckY, previous.z);
                Vec3 to = new Vec3(next.x, wallCheckY, next.z);
                var obstruction = world.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER,
                        ClipContext.Fluid.ANY, player));
                if (obstruction.getType() != HitResult.Type.MISS) break;
                path[step] = next;
                hasSurface = true;
            }
        }
        if (!hasSurface) return;
        while (GROUND.size() >= MAX_GROUND) GROUND.removeFirst();
        GROUND.addLast(new GroundWave(at, paths, now, landing ? 15 : 12, pressure, landing));
    }

    private static void drawGroundWave(VertexConsumer out, Matrix4f matrix, GroundWave wave, Vec3 camera, double now) {
        double t = (now - wave.birth) / wave.life;
        if (t < 0 || t >= 1) return;
        double front = .07 + .88 * (1 - (1 - t) * (1 - t));
        double width = (.078 + .036 * wave.pressure) * (1 - .37 * t);
        double lift = .027 + .053 * Math.sin(Math.PI * t);
        int alpha = (int) ((wave.landing ? 178 : 156) * wave.pressure * (1 - t)
                * Mth.clamp(.28 + t * 5, 0, 1));
        if (alpha < 3) return;
        for (int i = 0; i < wave.paths.length; i++) {
            int group = i % (wave.paths.length == 8 ? 4 : 3);
            if (group == (wave.paths.length == 8 ? 3 : 2)) continue;
            Vec3[] a = wave.paths[i], b = wave.paths[(i + 1) % wave.paths.length];
            double skew = .035 * Math.sin(i * 3.01 + wave.birth * .27);
            int aa = group == 0 ? alpha / 3 : alpha;
            int ab = group == (wave.paths.length == 8 ? 2 : 1) ? alpha / 3 : alpha;
            groundBand(out, matrix, camera, a, b, front + skew, width, lift, aa * 3 / 4, ab * 3 / 4, SMOKE);
            groundBand(out, matrix, camera, a, b, front + skew + .016, width * .55, lift + .012, aa, ab, PALE);
        }
    }

    private static void groundBand(VertexConsumer out, Matrix4f matrix, Vec3 camera, Vec3[] a, Vec3[] b,
                                   double front, double width, double lift, int aa, int ab, int color) {
        Vec3 ac = alongGround(a, front, camera, lift);
        Vec3 bc = alongGround(b, front, camera, lift);
        if (ac == null || bc == null || Math.abs(ac.y - bc.y) > .39) return;
        Vec3 ai = alongGround(a, front - width, camera, lift), bi = alongGround(b, front - width, camera, lift);
        Vec3 ao = alongGround(a, front + width, camera, lift), bo = alongGround(b, front + width, camera, lift);
        if (ai != null && bi != null && Math.abs(ai.y - bi.y) <= .39) {
            vertex(out, matrix, ai, 0, color); vertex(out, matrix, bi, 0, color);
            vertex(out, matrix, bc, ab, color); vertex(out, matrix, ac, aa, color);
        }
        if (ao != null && bo != null && Math.abs(ao.y - bo.y) <= .39) {
            vertex(out, matrix, ac, aa, color); vertex(out, matrix, bc, ab, color);
            vertex(out, matrix, bo, 0, color); vertex(out, matrix, ao, 0, color);
        }
    }

    private static Vec3 alongGround(Vec3[] path, double fraction, Vec3 camera, double lift) {
        double step = Mth.clamp(fraction * GROUND_STEPS, 0, GROUND_STEPS);
        int n = Math.min(GROUND_STEPS - 1, (int) step);
        Vec3 a = path[n], b = path[n + 1];
        // Don't bridge air, water, or the side of a sudden step with floating geometry.
        if (a == null || b == null) return null;
        double blend = step - n;
        if (Math.abs(a.y - b.y) > .17) {
            if (blend > .18 && blend < .82) return null;
            Vec3 pos = a.lerp(b, blend);
            return new Vec3(pos.x - camera.x, (blend < .5 ? a.y : b.y) - camera.y + lift, pos.z - camera.z);
        }
        return a.lerp(b, blend).subtract(camera).add(0, lift, 0);
    }

    private static void addShear(Shear shear) {
        while (SHEARS.size() >= MAX_SHEARS) SHEARS.removeFirst();
        SHEARS.addLast(shear);
    }

    private static void fanOut(Vec3 feet, int seed, long now, boolean launch, ParticleStatus detail) {
        int count = detail == ParticleStatus.MINIMAL ? 3 : detail == ParticleStatus.DECREASED ? 5 : 7;
        if (!launch) count = Math.max(2, count - 3);
        for (int i = 0; i < count; i++) {
            double theta = seed * .62 + TAU * (i + (i % 2 == 0 ? .13 : 0)) / count;
            Vec3 radial = new Vec3(Math.cos(theta), 0, Math.sin(theta));
            Vec3 tangent = new Vec3(-radial.z, 0, radial.x);
            Vec3 root = feet.add(radial.scale(.43)).add(0, .09 + (i % 3) * .11, 0);
            Vec3 direction = radial.add(tangent.scale(.51)).add(0, i % 3 == 0 ? .35 : .13, 0).normalize();
            addShear(new Shear(root, direction, tangent.scale(.24).add(0, .07, 0),
                    (launch ? 1.08 : .74) + .16 * (i % 3), now, launch ? 12 : 8, launch ? 190 : 141));
        }
    }

    private static void whoosh(Wake wake, Vec3 feet, Vec3 observer, long now, float volume, float pitch) {
        if (now < wake.nextWhoosh || feet.distanceToSqr(observer) > 18 * 18) return;
        wake.nextWhoosh = now + 17;
        world.playLocalSound(feet.x, feet.y + .28, feet.z, SoundEvents.PLAYER_ATTACK_SWEEP, SoundSource.PLAYERS,
                volume, pitch, false);
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
            if (ShaderCompat.shadowPass()) return;
            bootPass++;
            if (!WAKES.isEmpty()) BOOT_VIEW_INVERSE.set(event.getPoseStack().last().pose()).invert();
            return;
        }
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || world == null || ShaderCompat.shadowPass()
                || WAKES.isEmpty() && RINGS.isEmpty() && ARCS.isEmpty() && SHEARS.isEmpty() && GROUND.isEmpty()) return;
        var mc = Minecraft.getInstance();
        if (mc.level != world) return;
        var buffers = mc.renderBuffers().bufferSource();
        var passMaterial = ShaderCompat.lightType(AIR);
        var out = ShaderCompat.lightBuffer(buffers, passMaterial);
        Matrix4f matrix = event.getPoseStack().last().pose();
        Vec3 camera = event.getCamera().getPosition();
        float pt = event.getPartialTick();
        long now = world.getGameTime();
        boolean minimal = mc.options.particles().get() == ParticleStatus.MINIMAL;
        for (var entry : WAKES.entrySet()) {
            var p = entry.getKey();
            var wake = entry.getValue();
            if (!visible(p, camera)) continue;
            Vec3 foot = p.getPosition(pt).subtract(camera);
            boolean lowDetail = minimal || foot.lengthSqr() > 16 * 16;
            double clearance = wake.floor == null ? -1 : foot.y + camera.y - wake.floor.y;
            if (wake.tierTwo) {
                boolean reduced = lowDetail || mc.options.particles().get() != ParticleStatus.ALL;
                drawStormFlight(out, matrix, p, wake, foot, camera, now + pt, pt, reduced);
            } else {
                drawFunnel(out, matrix, wake, foot, pt, p.getId(), lowDetail, clearance);
                drawTrail(out, matrix, wake, foot, camera, now + pt, lowDetail);
            }
        }
        for (Ring wave : RINGS) {
            if (wave.center.distanceToSqr(camera) >= VIEW_SQR) continue;
            Vec3 at = wave.center.subtract(camera);
            int bands = wave.launch ? 2 : 1;
            for (int i = 0; i < bands; i++) {
                double t = (now - wave.birth + pt - i * 3) / (RING_LIFE - i * 3.0);
                if (t < 0 || t >= 1) continue;
                double strength = (1 - t) * (1 - .5 * t);
                double angle = wave.seed * .31 + .33 * t + i * .20;
                double radius = (wave.launch ? .48 : .52)
                        + (wave.launch ? 2.27 - .48 * i : 1.36) * (1 - (1 - t) * (1 - t));
                for (int part = 0; part < 4; part++) {
                    double start = angle + part * TAU / 4.0 + .10 * (part % 2);
                    int alpha = (int) (strength * (wave.launch ? i == 0 ? 205 : 154 : 137));
                    Vec3 center = at.add(0, .14 * i + .17 * t, 0);
                    ring(out, matrix, center, radius, start, 1.15, .23 * (1 - .64 * t), 7, alpha, SMOKE);
                    ring(out, matrix, center, radius, start + .05, 1.03, .105 * (1 - .52 * t), 7, alpha, PALE);
                }
            }
        }
        for (Shear shear : SHEARS) {
            if (shear.origin.distanceToSqr(camera) < VIEW_SQR)
                drawShear(out, matrix, shear, camera, now + pt);
        }
        for (GroundWave wave : GROUND) {
            if (wave.contact.distanceToSqr(camera) < GROUND_VIEW_SQR)
                drawGroundWave(out, matrix, wave, camera, now + pt);
        }
        buffers.endBatch(passMaterial);
        if (ARCS.isEmpty()) return;
        var lightning = ShaderCompat.lightning();
        var arcs = ShaderCompat.lightBuffer(buffers, lightning);
        for (Arc arc : ARCS) {
            if (arc.a.distanceToSqr(camera) >= VIEW_SQR) continue;
            int alpha = (int) (152 * Mth.clamp(1 - (now - arc.birth + pt) / ARC_LIFE, 0, 1));
            var a = arc.a.subtract(camera);
            var bend = arc.bend.subtract(camera);
            var b = arc.b.subtract(camera);
            var c = arc.c.subtract(camera);
            strip(arcs, matrix, a, bend, .019, .017, alpha, alpha, BOLT_CORE);
            strip(arcs, matrix, bend, b, .017, .014, alpha, alpha * 3 / 4, BOLT_EDGE);
            strip(arcs, matrix, b, c, .014, .009, alpha * 3 / 4, alpha / 2, BOLT_EDGE);
        }
        buffers.endBatch(lightning);
    }

    private static void drawShear(VertexConsumer out, Matrix4f matrix, Shear shear, Vec3 camera, double now) {
        double t = (now - shear.birth) / shear.life;
        if (t < 0 || t >= 1) return;
        double length = shear.length * (.79 + .40 * t);
        Vec3 a = shear.origin.subtract(camera).add(shear.direction.scale((.27 + .51 * t) * t));
        Vec3 b = a.add(shear.direction.scale(length * .54)).add(shear.bow.scale(.74 + .31 * t));
        Vec3 c = a.add(shear.direction.scale(length)).add(shear.bow.scale(1.76 + .44 * t));
        int alpha = (int) (shear.alpha * (1 - t) * Math.min(1, .23 + 5 * t));
        double half = .065 + .035 * (1 - t);
        featherStrip(out, matrix, a, b, .018, half, 0, alpha * 3 / 4, SMOKE);
        featherStrip(out, matrix, b, c, half, .016, alpha * 3 / 4, 0, SMOKE);
        featherStrip(out, matrix, a, b, .01, half * .45, 0, alpha, PALE);
        featherStrip(out, matrix, b, c, half * .45, .008, alpha, 0, PALE);
    }

    private static void drawStormFlight(VertexConsumer out, Matrix4f matrix, AbstractClientPlayer actor,
                                        Wake wake, Vec3 foot, Vec3 camera, double clock, float pt, boolean reduced) {
        if (actor.onGround()) return;
        double speedBlend = Mth.lerp(pt, wake.previousTravel, wake.travel);
        double dive = wake.downwash;
        double spin = wake.angle + pt * spinSpeed(wake) + actor.getId() * .618;
        double height = (2.96 + .65 * dive) * (1 - .60 * speedBlend);
        double rim = (1.51 + .28 * dive) * (1 - .34 * speedBlend);
        if (wake.floor != null) {
            double clearance = foot.y + camera.y - wake.floor.y;
            // Account for the boot offset (.15), the lowest crest (.138), and the
            // widest downward feather (.246) before allowing the base to fade into terrain wash.
            height = Math.min(height, Math.max(0, clearance - .58));
        }
        double pressure = (.97 - .47 * speedBlend) * Mth.clamp((height - .08) * 2.1, 0, 1);
        if (pressure > .02) {
            drawPressureColumn(out, matrix, wake, foot, pt, height, rim, spin, pressure, speedBlend, reduced);
        }
        double sprint = Mth.lerp(pt, wake.previousSprint, wake.sprint);
        Boots boots = sprint > .015 ? renderedBoots(actor, wake, foot, pt) : null;
        drawStormTrail(out, matrix, wake, foot, camera, clock, speedBlend, sprint, boots, reduced);
        if (wake.lastSprint != Long.MIN_VALUE && clock - wake.lastSprint < BOOST_PEEL_LIFE + 2)
            drawSprintPeels(out, matrix, actor, wake, camera, clock, reduced);
        if ((wake.phase == 1 || wake.phase == 3) && pressure > .12 && StormControls.flightLightningVisual(actor)
                && !StormLevelTwoWeatherFx.Client.absorbing(actor)) {
            StormLevelTwoFlightElectricFx.draw(out, matrix, foot, wake.back, spin, clock, height, rim, actor.getId(), reduced);
        }
    }

    /** RenderLayers see the Palladium body matrix and already animated model legs. */
    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class NativeBootLayers {
        @SubscribeEvent
        public static void addLayers(EntityRenderersEvent.AddLayers event) {
            for (String skin : event.getSkins()) if (event.getSkin(skin) instanceof PlayerRenderer renderer)
                renderer.addLayer(new NativeBootSampler(renderer));
        }
    }

    private static final class NativeBootSampler extends RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {
        NativeBootSampler(PlayerRenderer renderer) { super(renderer); }

        @Override public void render(PoseStack stack, MultiBufferSource buffers, int light, AbstractClientPlayer actor,
                                     float swing, float amount, float partial, float age, float yaw, float pitch) {
            if (ShaderCompat.shadowPass()) return;
            Wake wake = WAKES.get(actor);
            if (wake == null || !wake.tierTwo || wake.sprint <= .015 && !StormControls.flightBoostVisual(actor)
                    || FirstPersonMode.isFirstPersonPass()) return;
            var mc = Minecraft.getInstance();
            if (mc.getCameraEntity() == actor && mc.options.getCameraType().isFirstPerson()) return;
            var model = getParentModel();
            if (!model.leftLeg.visible || !model.rightLeg.visible) return;
            wake.bootCapture = new BootCapture(ankle(stack, model.leftLeg), ankle(stack, model.rightLeg),
                    bootPass, actor.tickCount, partial);
        }

        private static Vector3f ankle(PoseStack stack, ModelPart leg) {
            stack.pushPose();
            try {
                leg.translateAndRotate(stack);
                return stack.last().pose().transformPosition(0, 11.5f / 16f, 0, new Vector3f());
            } finally {
                stack.popPose();
            }
        }
    }

    private static Boots renderedBoots(AbstractClientPlayer actor, Wake wake, Vec3 relativeFoot, float partial) {
        BootCapture c = wake.bootCapture;
        if (c == null || c.pass != bootPass - 1 || c.tick != actor.tickCount || Math.abs(c.partial - partial) > .003f) {
            wake.boots = null; // Local first-person or no same-frame body render: use the compact fallback.
            return null;
        }
        var l = BOOT_VIEW_INVERSE.transformPosition(c.left, new Vector3f());
        var r = BOOT_VIEW_INVERSE.transformPosition(c.right, new Vector3f());
        Vec3 left = new Vec3(l.x,l.y,l.z).subtract(relativeFoot);
        Vec3 right = new Vec3(r.x,r.y,r.z).subtract(relativeFoot);
        if (!(left.lengthSqr() < 5 && right.lengthSqr() < 5 && left.distanceToSqr(right) < 2)) {
            wake.boots = null;
            return null;
        }
        wake.lastBootTick = actor.tickCount;
        return wake.boots = new Boots(left, right);
    }

    private static double pressureRate(Wake wake) {
        return .058 + .029 * wake.downwash;
    }

    private static Vec3 pressureSpine(Vec3 foot, Vec3 back, double height, double travel, double dive, double u) {
        double bend = (.17 + 1.12 * travel + .39 * dive) * u * u;
        return foot.add(back.scale(bend)).add(0, -.15 - height * u, 0);
    }

    private static double pressureRadius(double rim, double u) {
        // The footprint spreads below the player, instead of a narrow tip hanging from a wide shoulder.
        return .22 + (rim - .22) * Math.pow(u, .76);
    }

    private static void drawPressureColumn(VertexConsumer out, Matrix4f matrix, Wake wake, Vec3 foot,
                                           float pt, double height, double rim, double spin, double pressure,
                                           double travel, boolean reduced) {
        int layers = reduced ? 4 : 6, elements = reduced ? 2 : 3, steps = reduced ? 8 : 10;
        double flow = wake.waveFlow + pt * pressureRate(wake);
        // Broken, descending layers of compressed air; slate body and tighter white cores for contrast.
        for (int layer = 0; layer < layers; layer++) {
            double u = flow + (layer + .39) / layers;
            u -= Math.floor(u);
            double envelope = Mth.clamp(u * 9, 0, 1) * Mth.clamp((1 - u) * 5.7, 0, 1);
            if (envelope < .025) continue;
            double radius = pressureRadius(rim, u);
            int tone = layer % 3 == 1 ? STORM_SLATE : STORM_RIM;
            for (int piece = 0; piece < elements; piece++) {
                double turn = spin + layer * 2.183
                        + piece * TAU / elements + 1.5 * u;
                double arc = (reduced ? 2.19 : 1.36) + .25 * Math.sin(layer * 1.8 + piece);
                int alpha = (int) (pressure * envelope * (layer % 3 == 1 ? 184 : 225));
                FunnelKnot a = pressureKnot(wake, foot, height, radius, turn, arc, u, travel, alpha, 0);
                for (int i = 1; i <= steps; i++) {
                    FunnelKnot b = pressureKnot(wake, foot, height, radius, turn, arc, u, travel, alpha, i / (double) steps);
                    feather(out, matrix, a.center, b.center, a.edge, b.edge, a.alpha * 4 / 5, b.alpha * 4 / 5, STORM_INK);
                    feather(out, matrix, a.center, b.center, a.edge.scale(.52), b.edge.scale(.52), a.alpha, b.alpha, tone);
                    a = b;
                }
            }
        }
        // Soft spiralling veins link the separated bands; no solid outer cylinder or sprite noise.
        int turns = reduced ? 1 : 2;
        for (int braid = 0; braid < turns; braid++) {
            FunnelKnot a = spineKnot(wake, foot, height, rim, spin + braid * Math.PI, travel, pressure, 0);
            int span = reduced ? 13 : 20;
            for (int i = 1; i <= span; i++) {
                FunnelKnot b = spineKnot(wake, foot, height, rim, spin + braid * Math.PI, travel, pressure, i / (double) span);
                feather(out, matrix, a.center, b.center, a.edge, b.edge, a.alpha, b.alpha, braid == 0 ? STORM_RIM : STORM_SLATE);
                a = b;
            }
        }
    }

    private static FunnelKnot pressureKnot(Wake wake, Vec3 foot, double height, double radius,
                                            double start, double arc, double u, double travel, int alpha, double t) {
        double theta = start + arc * t;
        Vec3 radial = new Vec3(Math.cos(theta), 0, Math.sin(theta));
        double taper = Math.sin(Math.PI * t);
        double crest = .085 * Math.sin(theta * 2 + u * 9.0) + .105 * (t - .5);
        Vec3 center = pressureSpine(foot, wake.back, height, travel, wake.downwash, u)
                .add(radial.scale(radius * (1 + .085 * Math.sin(theta * 2 + u * 8.1)))).add(0, crest, 0);
        // Wider feathers lower in the wind sheet. A diagonal section reads even side-on.
        double width = (.17 + .24 * u) * (.22 + .78 * taper);
        Vec3 edge = radial.scale(width * .72).add(0, width * (.46 + .14 * wake.downwash), 0);
        return new FunnelKnot(center, edge, (int) (alpha * Mth.clamp(taper * 1.34, 0, 1)));
    }

    private static FunnelKnot spineKnot(Wake wake, Vec3 foot, double height, double rim, double phase,
                                         double travel, double opacity, double t) {
        double a = phase + TAU * 1.29 * t;
        Vec3 radial = new Vec3(Math.cos(a), 0, Math.sin(a));
        double r = pressureRadius(rim, t) * (.57 + .12 * Math.cos(a + t * 7));
        Vec3 at = pressureSpine(foot, wake.back, height, travel, wake.downwash, t).add(radial.scale(r));
        double width = .060 + .101 * t;
        return new FunnelKnot(at, radial.scale(width).add(0, width * .29, 0),
                (int) (opacity * 110 * Math.sin(Math.PI * t)));
    }

    private static void drawStormTrail(VertexConsumer out, Matrix4f matrix, Wake wake, Vec3 foot, Vec3 camera,
                                        double now, double travel, double sprint, Boots boots, boolean reduced) {
        if (wake.stormTrail.size() < 2) return;
        for (int i = 0; i < 2; i++) {
            int sign = i == 0 ? -1 : 1;
            Vec3 side = new Vec3(wake.back.z, 0, -wake.back.x);
            Vec3 a = boots != null ? foot.add(boots.at(i)).add(wake.back.scale(.060))
                    : foot.add(side.scale((.38 - .10 * sprint) * sign)).add(wake.back.scale(.22 + .31 * sprint))
                    .add(0, -.12 + i * .13 + .37 * sprint, 0);
            int alphaA = (int) Math.min(255, 214 * travel * (1 + .19 * sprint));
            double widthA = .126 * (1 - .27 * sprint), lastAge = 0;
            for (StormSample s : wake.stormTrail) {
                if (s.birth >= (long) now) continue; // The tick's true position is ahead of the interpolated boot.
                double elapsed = now - s.birth;
                if (elapsed >= BOOST_TRAIL_LIFE) break;
                double life = stormTrailLife(s);
                if (elapsed >= life || reduced && lastAge > 0 && elapsed - lastAge < 1.8) continue;
                double u = elapsed / life;
                double winding = u * TAU * 1.20 + i * Math.PI;
                double ribbon = (.23 + .32 * u) * Mth.clamp(u * 3.8, 0, 1) * (1 - .47 * s.sprint);
                double drift = u * u * (1.04 + s.travel * .31);
                Vec3 sSide = new Vec3(s.back.z, 0, -s.back.x);
                Vec3 b = s.feet.subtract(camera);
                if (s.boots == null) {
                    b = b.add(s.back.scale(.22 + .31 * s.sprint)).add(s.slip.scale(drift))
                            .add(sSide.scale(sign * (.38 + .82 * u) * (1 - .43 * s.sprint) + ribbon * Math.cos(winding)))
                            .add(0, -.12 + i * .13 + .40 * u + .37 * s.sprint + ribbon * Math.sin(winding), 0);
                } else {
                    b = b.add(s.boots.at(i)).add(s.slip.scale(.06 + drift))
                            .add(sSide.scale(sign * .55 * u + ribbon * Math.cos(winding)))
                            .add(0, .38 * u + ribbon * Math.sin(winding), 0);
                }
                double tail = (1 - u) * (1 - u);
                double body = .79 + .21 * Math.cos(winding * 1.4);
                int alphaB = (int) Math.min(255, (i == 0 ? 219 : 203) * s.travel * tail * body * (1 + .32 * s.sprint));
                double widthB = (.11 + .23 * Math.sin(Math.PI * u)) * (.44 + .56 * s.travel) * (1 - .32 * s.sprint);
                // Reconnect only nearby samples. Slow hovering after a turn leaves real wake behind,
                // and a resumed trail never stretches a bright sheet through an unrecorded gap.
                if (elapsed - lastAge <= (reduced ? 3.35 : 2.35) && a.distanceToSqr(b) > .0006) {
                    featherStrip(out, matrix, a, b, widthA, widthB, alphaA * 4 / 5, alphaB * 4 / 5, STORM_INK);
                    featherStrip(out, matrix, a, b, widthA * .47, widthB * .47, alphaA, alphaB, i == 0 ? STORM_RIM : STORM_SLATE);
                }
                a = b;
                alphaA = alphaB;
                widthA = widthB;
                lastAge = elapsed;
            }
        }
    }

    private static void drawSprintPeels(VertexConsumer out, Matrix4f matrix, AbstractClientPlayer actor,
                                         Wake wake, Vec3 camera, double now, boolean reduced) {
        int count = 0;
        int every = reduced ? 4 : 3;
        for (StormSample sample : wake.stormTrail) {
            double age = now - sample.birth;
            if (age >= BOOST_PEEL_LIFE) break;
            if (sample.birth >= (long) now || sample.sprint < .16
                    || Math.floorMod(sample.birth + actor.getId(), every) != 0) continue;
            Vec3 side = new Vec3(sample.back.z, 0, -sample.back.x);
            Vec3 foot = sample.feet.subtract(camera);
            int first = Math.floorMod(sample.birth / every + actor.getId(), 2) == 0 ? -1 : 1;
            for (int k = 0; k < (reduced ? 1 : 2); k++) {
                double part = (age - k * .68) / BOOST_PEEL_LIFE;
                if (part < 0 || part >= 1) continue;
                int sign = k == 0 ? first : -first;
                double shape = smooth(part * 4) * (1 - part) * (1 - part);
                int alpha = (int) (sample.sprint * shape * (k == 0 ? 182 : 149));
                if (alpha < 4) continue;
                double width = (.054 + .036 * sample.sprint) * (1 - .60 * part);
                Vec3 start = sample.boots != null ? foot.add(sample.boots.at(sign < 0 ? 0 : 1))
                        : foot.add(side.scale(sign * .28)).add(sample.back.scale(.28 * sample.sprint))
                        .add(0, -.16 + .39 * sample.sprint, 0);
                Vec3 a = start.add(side.scale(sign * .39 * part)).add(sample.slip.scale(.15 + .72 * part))
                        .add(0, .13 * part, 0);
                Vec3 b = a.add(sample.slip.scale(.58 + .35 * sample.sprint))
                        .add(side.scale(sign * (.12 + .17 * part))).add(0, .04 + .10 * part, 0);
                Vec3 c = b.add(sample.slip.scale(.47 + .46 * sample.sprint))
                        .add(side.scale(sign * (.22 + .18 * part))).add(0, .08 + .09 * part, 0);
                featherStrip(out, matrix, a, b, .015, width, 0, alpha * 3 / 4, STORM_INK);
                featherStrip(out, matrix, b, c, width, .008, alpha * 3 / 4, 0, STORM_INK);
                featherStrip(out, matrix, a, b, .008, width * .58, 0, alpha, STORM_RIM);
                featherStrip(out, matrix, b, c, width * .58, .005, alpha, 0, STORM_RIM);
            }
            if (++count >= (reduced ? 2 : 3)) break;
        }
    }

    private static double smooth(double value) {
        double u = Mth.clamp(value, 0, 1);
        return u * u * (3 - 2 * u);
    }

    private static double spinSpeed(Wake wake) {
        return .47 - .26 * wake.hoverBlend + .27 * wake.downwash;
    }

    private static void drawFunnel(VertexConsumer out, Matrix4f matrix, Wake wake, Vec3 foot, float pt,
                                   int seed, boolean minimal, double clearance) {
        // A small tornado rooted under the boots, with no shell, blocks, or sprite particles.
        double hover = wake.hoverBlend, dive = wake.downwash;
        double height = 1.38 - .54 * hover + .67 * dive;
        if (clearance >= 0 && clearance <= GROUND_RANGE + .14) {
            // Ease the tip onto the sampled surface; don't extend a free-floating funnel to a made-up Y.
            height += (Math.max(.13, clearance - .04) - height) * wake.groundBlend;
        }
        double rim = .97 - .32 * hover + .21 * dive;
        double phase = wake.angle + pt * spinSpeed(wake) + seed * .62;
        int bands = minimal ? 3 : 5;
        int steps = minimal ? 18 : 25;
        for (int band = 0; band < bands; band++) {
            double phaseOffset = phase + TAU * band / bands;
            double twist = TAU * (1.44 - .23 * hover + .17 * dive - .076 * (band % 3));
            boolean inner = band % 3 == 1;
            double opacity = (inner ? 181 : 218) * (1 - .32 * hover) + 27 * dive;
            FunnelKnot a = funnelKnot(foot, wake.back, phaseOffset, twist, height, rim, hover, dive,
                    band, 0, opacity);
            for (int i = 1; i <= steps; i++) {
                FunnelKnot b = funnelKnot(foot, wake.back, phaseOffset, twist, height, rim, hover, dive,
                        band, (double) i / steps, opacity);
                feather(out, matrix, a.center, b.center, a.edge, b.edge, a.alpha * 4 / 5, b.alpha * 4 / 5, SMOKE);
                double core = inner ? .56 : .63;
                feather(out, matrix, a.center, b.center, a.edge.scale(core), b.edge.scale(core),
                        a.alpha, b.alpha, inner ? MIST : PALE);
                a = b;
            }
        }
    }

    private record FunnelKnot(Vec3 center, Vec3 edge, int alpha) {}

    private static FunnelKnot funnelKnot(Vec3 foot, Vec3 back, double phase, double twist, double height,
                                         double rim, double hover, double dive, int band, double t,
                                         double opacity) {
        double theta = phase + twist * t;
        double taper = t * (.56 + .44 * t);
        double radiusShape = band % 3 == 1 ? .78 : band % 3 == 2 ? .91 : 1;
        double r = (.11 + (rim - .11) * taper) * radiusShape;
        Vec3 radial = new Vec3(Math.cos(theta), 0, Math.sin(theta));
        double tip = 1 - t;
        double rise = Math.sin(t * TAU + band * 1.9) * .035;
        Vec3 center = foot.add(back.scale((.32 + .34 * dive) * tip * tip)).add(radial.scale(r))
                .add(0, -height * tip - .06 - .052 * band + rise, 0);
        double half = (.048 + .128 * taper) * (1 - .24 * hover + .23 * dive);
        Vec3 edge = new Vec3(radial.x * .32, .947, radial.z * .32).scale(half);
        // Broader, denser shoulders, but no hard endpoints or solid cylinder faces.
        double fade = Mth.clamp(t / .19, 0, 1) * Mth.clamp((1 - t) / .14, 0, 1);
        int alpha = (int) (opacity * fade * (.51 + .49 * t));
        return new FunnelKnot(center, edge, alpha);
    }

    private static void featherStrip(VertexConsumer out, Matrix4f matrix, Vec3 a, Vec3 b, double wa, double wb,
                                     int aa, int ab, int color) {
        Vec3 normal = b.subtract(a).cross(a.add(b).scale(.5)).normalize();
        if (normal.lengthSqr() >= .001) feather(out, matrix, a, b, normal.scale(wa), normal.scale(wb), aa, ab, color);
    }

    private static void feather(VertexConsumer out, Matrix4f matrix, Vec3 a, Vec3 b, Vec3 da, Vec3 db,
                                int aa, int ab, int color) {
        vertex(out, matrix, a.subtract(da), 0, color);
        vertex(out, matrix, b.subtract(db), 0, color);
        vertex(out, matrix, b, ab, color);
        vertex(out, matrix, a, aa, color);
        vertex(out, matrix, a, aa, color);
        vertex(out, matrix, b, ab, color);
        vertex(out, matrix, b.add(db), 0, color);
        vertex(out, matrix, a.add(da), 0, color);
    }

    private static void drawTrail(VertexConsumer out, Matrix4f matrix, Wake wake, Vec3 foot,
                                  Vec3 camera, double now, boolean minimal) {
        if (wake.trail.size() < 2) return;
        double down = wake.downwash;
        double speed = wake.motion.horizontalDistance();
        int opacity = (int) (Mth.clamp(63 + speed * 145 + down * 32, 63, 143) * (1 - wake.hoverBlend * .92));
        double rootWidth = .039 + Mth.clamp(speed, 0, .6) * .057 + down * .020;
        if (opacity < 8) return;
        Vec3 side = new Vec3(wake.back.z, 0, -wake.back.x);
        // Two short ribbons trace sampled movement rather than pivoting around the camera.
        for (int band = 0; band < (minimal ? 1 : 2); ++band) {
            int sign = band == 0 ? 1 : -1;
            double spread = .41 + down * .13;
            Vec3 a = foot.add(side.scale(sign * spread)).add(0, .08 + .43 * down + band * .11, 0);
            double widthA = rootWidth;
            int alphaA = opacity - band * 21;
            boolean skipPredictedEnd = true;
            for (Sample s : wake.trail) {
                // Current sample is ahead of the interpolated anchor during this render tick.
                if (skipPredictedEnd && s.birth == (long) now) {
                    skipPredictedEnd = false;
                    continue;
                }
                double fade = Mth.clamp(1 - (now - s.birth) / TRAIL_LIFE, 0, 1);
                if (fade <= 0) break;
                double age = 1 - fade;
                Vec3 b = s.feet.subtract(camera).add(s.side.scale(sign * (spread + .25 * age)))
                        .add(0, .08 + .43 * down + band * .11 + age * (.10 + .32 * down), 0);
                double widthB = rootWidth * (.17 + fade * .83);
                int alphaB = (int) ((opacity - band * 21) * fade * fade);
                if (a.distanceToSqr(b) > .0035) {
                    featherStrip(out, matrix, a, b, widthA, widthB, alphaA, alphaB, band == 0 ? MIST : SMOKE);
                    a = b;
                    widthA = widthB;
                    alphaA = alphaB;
                }
            }
        }
    }

    private static void ring(VertexConsumer out, Matrix4f matrix, Vec3 c, double r, double start,
                             double arc, double width, int steps, int alpha, int color) {
        if (alpha <= 0) return;
        for (int i = 0; i < steps; i++) {
            double a = start + arc * i / steps, b = start + arc * (i + 1) / steps;
            double s0 = Math.sin(Math.PI * i / steps), s1 = Math.sin(Math.PI * (i + 1) / steps);
            double w0 = width * (.12 + .88 * s0), w1 = width * (.12 + .88 * s1);
            Vec3 ca = c.add(Math.cos(a) * r, 0, Math.sin(a) * r);
            Vec3 cb = c.add(Math.cos(b) * r, 0, Math.sin(b) * r);
            Vec3 da = new Vec3(Math.cos(a) * w0, 0, Math.sin(a) * w0);
            Vec3 db = new Vec3(Math.cos(b) * w1, 0, Math.sin(b) * w1);
            feather(out, matrix, ca, cb, da, db, (int) (alpha * s0), (int) (alpha * s1), color);
        }
    }

    private static void strip(VertexConsumer out, Matrix4f matrix, Vec3 a, Vec3 b, double wa, double wb,
                              int aa, int ab, int color) {
        Vec3 normal = b.subtract(a).cross(a.add(b).scale(.5)).normalize();
        if (normal.lengthSqr() < .001) return;
        Vec3 da = normal.scale(wa), db = normal.scale(wb);
        vertex(out, matrix, a.subtract(da), aa, color);
        vertex(out, matrix, b.subtract(db), ab, color);
        vertex(out, matrix, b.add(db), ab, color);
        vertex(out, matrix, a.add(da), aa, color);
    }

    private static void vertex(VertexConsumer out, Matrix4f matrix, Vec3 p, int alpha, int color) {
        out.vertex(matrix, (float) p.x, (float) p.y, (float) p.z)
                .color(color >> 16 & 255, color >> 8 & 255, color & 255, alpha).endVertex();
    }
    /** Normal alpha blend, with world depth testing but without writing the transparent airflow to depth. */
    private static final class WindMaterial extends RenderType {
        private WindMaterial() {
            super("storm_wind_base", DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS,
                    256, false, false, () -> {}, () -> {});
        }

        static RenderType createType() {
            return create("xgeneration_storm_wind", DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS,
                    1024, false, true, CompositeState.builder()
                            .setShaderState(new ShaderStateShard(GameRenderer::getPositionColorShader))
                            .setTransparencyState(TRANSLUCENT_TRANSPARENCY).setCullState(NO_CULL)
                            .setDepthTestState(LEQUAL_DEPTH_TEST).setWriteMaskState(COLOR_WRITE)
                            .createCompositeState(false));
        }
    }
}
