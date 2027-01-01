package dev.xgeneration.quicksilver.client;

import com.lowdragmc.photon.client.fx.IEffect;
import com.lowdragmc.photon.client.gameobject.IFXObject;
import com.lowdragmc.photon.client.gameobject.emitter.beam.BeamConfig;
import com.lowdragmc.photon.client.gameobject.emitter.beam.BeamEmitter;
import com.lowdragmc.photon.client.gameobject.emitter.data.MaterialSetting;
import com.lowdragmc.photon.client.gameobject.emitter.data.RendererSetting;
import com.lowdragmc.photon.client.gameobject.emitter.data.material.BlendMode;
import com.lowdragmc.photon.client.gameobject.emitter.data.material.TextureMaterial;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.Constant;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.color.Color;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.xgeneration.XGeneration;
import dev.xgeneration.quicksilver.Quicksilver;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Vector3f;

/**
 * Gear-layered speed afterimages and dense Photon plasma ribbons behind Quicksilver.
 * Trail strands are distributed along the vertical body markings (head sides, torso
 * sides, center of each arm and each leg) and trail straight behind along the path.
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class QuicksilverAfterimageFx {
    private static final ResourceLocation PHOTON_LASER = new ResourceLocation("photon", "textures/particle/laser.png");
    private static final ResourceLocation WHITE_BEAM = new ResourceLocation(XGeneration.ID, "textures/vfx/quicksilver_white_beam.png");
    private static final Map<Integer, GhostState> GHOSTS = new HashMap<>();
    private static final Map<Integer, TrailRig> TRAILS = new HashMap<>();
    private static final int MAX_SNAPSHOTS = 96;
    private static final double MIN_SPEED = 6.5;
    private static final double TELEPORT_SPEED = 400.0;
    private static final double HOLD_TIME = 0.35;
    private static final double HISTORY_LENGTH = 20.0;
    private static final double MAX_RENDER_DISTANCE = 80.0;
    private static final double GHOST_SPAWN_TICKS = 1.0;
    private static final float GHOST_START_ALPHA = 0.14f;
    private static final int TRAIL_SEGMENTS = 12;
    private static final int STRANDS_PER_MARK = 5;

    private enum BodyPartKind { HEAD, TORSO, ARM_RIGHT, ARM_LEFT, LEG_RIGHT, LEG_LEFT }
    private record BodyMark(BodyPartKind kind, double x, double y0, double y1) {}
    private static final BodyMark[] BODY_MARKS = {
            new BodyMark(BodyPartKind.HEAD, -0.140, -0.450, -0.040),
            new BodyMark(BodyPartKind.HEAD,  0.140, -0.450, -0.040),
            new BodyMark(BodyPartKind.TORSO, -0.135, 0.040, 0.700),
            new BodyMark(BodyPartKind.TORSO,  0.135, 0.040, 0.700),
            new BodyMark(BodyPartKind.ARM_RIGHT, -0.0625, 0.280, 0.580),
            new BodyMark(BodyPartKind.ARM_LEFT,   0.0625, 0.280, 0.580),
            new BodyMark(BodyPartKind.LEG_RIGHT, 0.0, 0.360, 0.700),
            new BodyMark(BodyPartKind.LEG_LEFT,  0.0, 0.360, 0.700)
    };
    private record BodyAnchor(BodyPartKind kind, double x, double y, double z, double weight, boolean white) {}
    private static final BodyAnchor[] BODY_ANCHORS = buildAnchors();

    private static ClientLevel level;
    private static PlayerModel<AbstractClientPlayer> wideModel;
    private static PlayerModel<AbstractClientPlayer> slimModel;

    private QuicksilverAfterimageFx() {}

    private record Snapshot(Vec3 pos, float bodyYaw, float viewYaw, float pitch,
                            float limbSwing, float limbSwingAmount, float age, double time,
                            float wallEase, float wallSide, Vec3[] anchors) {}
    private record PathPoint(Snapshot snap, double s) {}
    private record FrozenGhost(Snapshot snap, double born, double lifetime) {}

    private static final class GhostState {
        final ArrayDeque<Snapshot> history = new ArrayDeque<>();
        final List<FrozenGhost> ghosts = new ArrayList<>();
        Vec3 lastPos;
        double lastTime;
        double nextGhostAt;
        float fade;
        int tier;
        double visualTier = 1.0;
        double frameDt = 0.05;
        double smoothedSpeed;
        double holdUntil;
        boolean active;
        List<PathPoint> path = List.of();
        double pathLength;
        double trailLength;
    }

    private static final class TrailRig {
        final List<BeamEmitter> beams = new ArrayList<>();
    }

    private static BodyAnchor[] buildAnchors() {
        List<BodyAnchor> anchors = new ArrayList<>();
        for (BodyMark mark : BODY_MARKS) {
            boolean white = mark.kind() == BodyPartKind.ARM_RIGHT || mark.kind() == BodyPartKind.ARM_LEFT
                    || mark.kind() == BodyPartKind.LEG_RIGHT || mark.kind() == BodyPartKind.LEG_LEFT;
            for (int i = 0; i < STRANDS_PER_MARK; i++) {
                double f = STRANDS_PER_MARK == 1 ? 0.5 : i / (double)(STRANDS_PER_MARK - 1);
                double y = Mth.lerp(f, mark.y0(), mark.y1());
                anchors.add(new BodyAnchor(mark.kind(), mark.x(), y, 0.0, 1.0, white));
            }
        }
        return anchors.toArray(new BodyAnchor[0]);
    }

    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class Reload {
        @SubscribeEvent
        public static void reload(EntityRenderersEvent.AddLayers event) {
            wideModel = null;
            slimModel = null;
        }
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        Minecraft mc = Minecraft.getInstance();
        ClientLevel current = mc.level;
        if (current == null || mc.player == null) {
            level = null;
            GHOSTS.clear();
            clearTrails();
            return;
        }
        if (current != level) {
            level = current;
            GHOSTS.clear();
            clearTrails();
        }
        float partial = event.getPartialTick();
        double now = current.getGameTime() + partial;
        Set<Integer> present = new HashSet<>();
        for (AbstractClientPlayer player : current.players()) {
            present.add(player.getId());
            update(player, player.getPosition(partial), partial, now);
        }
        GHOSTS.keySet().removeIf(id -> !present.contains(id));
        for (Integer id : new ArrayList<>(TRAILS.keySet())) {
            if (!present.contains(id)) removeTrail(id);
        }
        if (GHOSTS.isEmpty() || isShadowPass()) return;

        Vec3 camera = event.getCamera().getPosition();
        PoseStack poses = event.getPoseStack();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        for (AbstractClientPlayer player : current.players()) {
            GhostState state = GHOSTS.get(player.getId());
            if (state == null) {
                removeTrail(player.getId());
                continue;
            }
            if (player.isInvisible() || player.getPosition(partial).distanceToSqr(camera) > MAX_RENDER_DISTANCE * MAX_RENDER_DISTANCE) {
                removeTrail(player.getId());
                continue;
            }
            boolean firstPersonSelf = mc.options.getCameraType().isFirstPerson()
                    && player == mc.getCameraEntity();
            if (firstPersonSelf) {
                removeTrail(player.getId());
                continue;
            }
            int tier = Mth.clamp(state.tier, 1, 6);
            double targetSpan = Math.min(12.0, 2.6 + tier * 1.2);
            boolean keepFading = state.fade > 0.01 && !state.history.isEmpty();
            if (state.active || keepFading) {
                state.path = buildPath(state, Math.max(targetSpan, state.trailLength) + 0.6);
                state.pathLength = state.path.isEmpty() ? 0 : state.path.get(state.path.size() - 1).s();
                if (state.active) {
                    double targetTrail = Math.min(targetSpan, state.pathLength);
                    double ease = 1.0 - Math.exp(-Math.max(0.0, state.frameDt) * 0.6);
                    state.trailLength += (targetTrail - state.trailLength) * ease;
                    state.visualTier += (tier - state.visualTier) * ease;
                }
            } else {
                state.path = List.of();
                state.pathLength = 0;
                state.trailLength = 0;
                state.visualTier = tier;
            }
            if (!state.ghosts.isEmpty()) {
                drawGhosts(player, state, poses, buffers, camera, now);
            }
            boolean showTrail = state.fade > 0.01 && state.trailLength > 0.8 && state.path.size() >= 2;
            if (showTrail) {
                ensureTrail(player.getId(), current, state, tier);
            } else {
                removeTrail(player.getId());
            }
        }
    }

    private static void update(AbstractClientPlayer player, Vec3 pos, float partial, double now) {
        int tier = Quicksilver.speedforceActive(player)
                ? QuicksilverClient.gear(player.getUUID(), Quicksilver.Gear.STRIDE).tier
                : 0;
        boolean eligible = tier >= 1
                && player.isAlive() && !player.isSpectator() && !player.isPassenger()
                && !player.isInvisible()
                && !player.getAbilities().flying && !player.isFallFlying();

        GhostState state = GHOSTS.get(player.getId());
        if (state == null) {
            state = new GhostState();
            state.lastPos = pos;
            state.lastTime = now;
            state.nextGhostAt = now;
            state.visualTier = Math.max(1, tier);
            GHOSTS.put(player.getId(), state);
        }
        double dt = now - state.lastTime;
        state.frameDt = dt > 0 ? dt : 0.05;
        if (dt <= 1e-6) {
            // Paused / duplicate render frame: keep trail and fade untouched to avoid flicker.
            return;
        }
        if (dt < 0 || dt > 20.0) {
            state.history.clear();
            state.ghosts.clear();
            state.fade = 0;
            state.active = false;
            state.smoothedSpeed = 0;
            state.holdUntil = 0;
            state.nextGhostAt = now;
            state.lastPos = pos;
            state.lastTime = now;
            return;
        }
        boolean wallRun = QuicksilverPowersClient.isWallRunning(player);
        float wallEase = QuicksilverAnim.wallBlend(player);
        float wallSide = QuicksilverAnim.wallSide(player);
        double dx = pos.x - state.lastPos.x, dy = wallRun ? (pos.y - state.lastPos.y) : 0.0, dz = pos.z - state.lastPos.z;
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        double instantSpeed = dist / dt * 20.0;
        boolean teleport = instantSpeed > TELEPORT_SPEED;
        if (teleport) {
            state.history.clear();
            state.ghosts.clear();
            state.fade = 0;
            state.active = false;
            state.smoothedSpeed = 0;
            state.holdUntil = 0;
            state.nextGhostAt = now;
        }
        double speedBlend = 1.0 - Math.exp(-Math.min(dt, 2.0) * 8.0);
        state.smoothedSpeed += (instantSpeed - state.smoothedSpeed) * speedBlend;
        boolean above = eligible && !teleport && state.smoothedSpeed > MIN_SPEED;
        if (above) state.holdUntil = now + HOLD_TIME;
        boolean active = eligible && !teleport && (above || now < state.holdUntil);
        boolean wasActive = state.active;
        if (active && !wasActive && state.fade < 0.05f) {
            state.visualTier = tier;
            state.trailLength = Math.min(12.0, 2.6 + tier * 1.2);
        }
        state.active = active;

        float target = active ? 1f : 0f;
        double rate = active ? 2.4 : 1.5;
        float blend = (float)(1.0 - Math.exp(-Math.max(0, dt) * rate));
        state.fade += (target - state.fade) * blend;
        state.tier = tier;

        for (var it = state.ghosts.iterator(); it.hasNext();) {
            FrozenGhost ghost = it.next();
            if (now - ghost.born() >= ghost.lifetime()) it.remove();
        }
        if (active) {
            float bodyYaw = Mth.rotLerp(partial, player.yBodyRotO, player.yBodyRot);
            float viewYaw = player.getViewYRot(partial);
            float pitch = player.getViewXRot(partial);
            float limbSwing = player.walkAnimation.position(partial);
            float limbSwingAmount = player.walkAnimation.speed(partial);
            float age = player.tickCount + partial;
            Vec3[] anchors = computeAnchors(player, pos, partial, bodyYaw, viewYaw, pitch,
                    limbSwing, limbSwingAmount, age, wallEase, wallSide);
            Snapshot snap = new Snapshot(pos, bodyYaw, viewYaw, pitch,
                    limbSwing, limbSwingAmount, age, now, wallEase, wallSide, anchors);
            state.history.addLast(snap);
            int maxGhosts = ghostCount(tier);
            if (now >= state.nextGhostAt) {
                double lifetime = GHOST_SPAWN_TICKS * maxGhosts;
                state.ghosts.add(new FrozenGhost(snap, now, lifetime));
                while (state.ghosts.size() > maxGhosts) state.ghosts.remove(0);
                state.nextGhostAt = now + GHOST_SPAWN_TICKS;
            }
        } else if (now + 1.0 < state.nextGhostAt) {
            state.nextGhostAt = now;
        }
        trim(state, now);
        if (!active && state.fade < 0.005f) {
            state.fade = 0;
            state.history.clear();
        }
        state.lastPos = pos;
        state.lastTime = now;
    }

    private static Vec3[] computeAnchors(AbstractClientPlayer player, Vec3 pos, float partial,
                                         float bodyYaw, float viewYaw, float pitch,
                                         float limbSwing, float limbSwingAmount, float age,
                                         float wallEase, float wallSide) {
        PlayerModel<AbstractClientPlayer> model = modelFor(player);
        applySkinLayers(model, player);
        model.riding = player.isPassenger();
        model.young = false;
        model.crouching = player.isCrouching();
        model.attackTime = player.getAttackAnim(partial);
        model.prepareMobModel(player, limbSwing, limbSwingAmount, partial);
        model.setupAnim(player, limbSwing, limbSwingAmount, age,
                Mth.wrapDegrees(viewYaw - bodyYaw), pitch);

        PoseStack root = new PoseStack();
        root.mulPose(Axis.YP.rotationDegrees(180.0F - bodyYaw));
        root.scale(0.9375F, 0.9375F, 0.9375F);
        root.scale(-1.0F, -1.0F, 1.0F);
        root.translate(0.0D, -1.501D, 0.0D);
        if (wallEase > 0.01f) {
            root.translate(0.0D, 0.75D, 0.39D * wallEase);
            root.mulPose(Axis.XP.rotationDegrees(-87.0F * wallEase));
            root.mulPose(Axis.YP.rotation(wallSide * wallEase));
            root.translate(0.0D, -0.75D, 0.0D);
        }

        Vec3[] out = new Vec3[BODY_ANCHORS.length];
        for (int i = 0; i < BODY_ANCHORS.length; i++) {
            BodyAnchor anchor = BODY_ANCHORS[i];
            root.pushPose();
            try {
                switch (anchor.kind()) {
                    case HEAD -> model.head.translateAndRotate(root);
                    case TORSO -> model.body.translateAndRotate(root);
                    case ARM_RIGHT -> model.rightArm.translateAndRotate(root);
                    case ARM_LEFT -> model.leftArm.translateAndRotate(root);
                    case LEG_RIGHT -> model.rightLeg.translateAndRotate(root);
                    case LEG_LEFT -> model.leftLeg.translateAndRotate(root);
                }
                root.translate(anchor.x(), anchor.y(), anchor.z());
                Vector3f local = root.last().pose().transformPosition(new Vector3f());
                out[i] = pos.add(local.x, local.y, local.z);
            } finally {
                root.popPose();
            }
        }
        return out;
    }

    private static void trim(GhostState state, double now) {
        while (state.history.size() > MAX_SNAPSHOTS) state.history.removeFirst();
        while (!state.history.isEmpty() && now - state.history.peekFirst().time() > 20.0) {
            state.history.removeFirst();
        }
        while (state.history.size() > 2) {
            double total = 0;
            Vec3 prev = state.history.peekLast().pos();
            for (var it = state.history.descendingIterator(); it.hasNext();) {
                Vec3 next = it.next().pos();
                total += prev.distanceTo(next);
                prev = next;
            }
            if (total <= HISTORY_LENGTH) break;
            state.history.removeFirst();
        }
    }

    private static int ghostCount(int tier) {
        return 2;
    }

    private static List<PathPoint> buildPath(GhostState state, double needed) {
        List<PathPoint> path = new ArrayList<>();
        double accum = 0;
        Snapshot prev = null;
        for (var it = state.history.descendingIterator(); it.hasNext();) {
            Snapshot snap = it.next();
            if (prev == null) {
                prev = snap;
                path.add(new PathPoint(snap, 0));
                continue;
            }
            double d = prev.pos().distanceTo(snap.pos());
            if (d < 1e-4) continue;
            if (accum + d > needed) {
                double remain = needed - accum;
                if (remain > 0.02) path.add(new PathPoint(lerp(prev, snap, remain / d), needed));
                break;
            }
            accum += d;
            prev = snap;
            path.add(new PathPoint(snap, accum));
        }
        return path;
    }

    private static void drawGhosts(AbstractClientPlayer player, GhostState state, PoseStack poses,
                                   MultiBufferSource.BufferSource buffers, Vec3 camera, double now) {
        if (state.ghosts.isEmpty()) return;
        PlayerModel<AbstractClientPlayer> model = modelFor(player);
        applySkinLayers(model, player);
        RenderType ghostType = RenderType.entityTranslucent(player.getSkinTextureLocation());
        VertexConsumer consumer = buffers.getBuffer(ghostType);
        poses.pushPose();
        try {
            for (FrozenGhost ghost : state.ghosts) {
                Snapshot snap = ghost.snap();
                double age = now - ghost.born();
                float progress = Mth.clamp((float)(age / Math.max(0.001, ghost.lifetime())), 0f, 1f);
                float alpha = GHOST_START_ALPHA * (float)Math.pow(1.0 - progress, 1.3);
                if (alpha < 0.01f) continue;

                poses.pushPose();
                try {
                    poses.translate(snap.pos().x - camera.x, snap.pos().y - camera.y, snap.pos().z - camera.z);
                    poses.mulPose(Axis.YP.rotationDegrees(180.0F - snap.bodyYaw()));
                    poses.scale(0.9375F, 0.9375F, 0.9375F);
                    poses.scale(-1.0F, -1.0F, 1.0F);
                    poses.translate(0.0D, -1.501D, 0.0D);
                    if (snap.wallEase() > 0.01f) {
                        poses.translate(0.0D, 0.75D, 0.39D * snap.wallEase());
                        poses.mulPose(Axis.XP.rotationDegrees(-87.0F * snap.wallEase()));
                        poses.mulPose(Axis.YP.rotation(snap.wallSide() * snap.wallEase()));
                        poses.translate(0.0D, -0.75D, 0.0D);
                    }
                    model.riding = false;
                    model.young = false;
                    model.crouching = player.isCrouching();
                    model.attackTime = 0f;
                    model.prepareMobModel(player, snap.limbSwing(), snap.limbSwingAmount(), 0f);
                    model.setupAnim(player, snap.limbSwing(), snap.limbSwingAmount(), snap.age(),
                            Mth.wrapDegrees(snap.viewYaw() - snap.bodyYaw()), snap.pitch());
                    model.renderToBuffer(poses, consumer, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY,
                            .64f, .83f, 1f, alpha);
                } finally {
                    poses.popPose();
                }
            }
        } finally {
            poses.popPose();
            buffers.endBatch(ghostType);
        }
    }

    private static void ensureTrail(int playerId, ClientLevel level, GhostState state, int tier) {
        int total = BODY_ANCHORS.length * TRAIL_SEGMENTS;
        TrailRig rig = TRAILS.get(playerId);
        if (rig == null) {
            rig = new TrailRig();
            for (int i = 0; i < total; i++) rig.beams.add(null);
            TRAILS.put(playerId, rig);
        }
        while (rig.beams.size() < total) rig.beams.add(null);
        for (int strand = 0; strand < BODY_ANCHORS.length; strand++) {
            for (int seg = 0; seg < TRAIL_SEGMENTS; seg++) {
                int index = strand * TRAIL_SEGMENTS + seg;
                BeamEmitter old = rig.beams.get(index);
                if (old != null && old.isAlive()) continue;
                if (old != null) {
                    try { old.remove(true); } catch (RuntimeException ignored) {}
                }
                rig.beams.set(index, makeTrailBeam(level, state, playerId, tier, strand, seg));
            }
        }
    }

    private static BeamEmitter makeTrailBeam(ClientLevel level, GhostState state, int playerId, int tier,
                                             int strand, int segment) {
        BeamEmitter beam = new BeamEmitter();
        BeamConfig cfg = beam.getConfig();
        cfg.setDuration(72000);
        cfg.setLooping(false);
        cfg.setStartDelay(0);
        double s0 = state.trailLength * segment / TRAIL_SEGMENTS;
        double s1 = state.trailLength * (segment + 1) / TRAIL_SEGMENTS;
        Vec3 a = anchorPoint(state, state.path, s0, strand);
        Vec3 b = anchorPoint(state, state.path, s1, strand);
        cfg.getEnd().set((float)(b.x - a.x), (float)(b.y - a.y), (float)(b.z - a.z));
        double p = (segment + 0.5) / TRAIL_SEGMENTS;
        float width = beamWidth(1.0, strand, p);
        Constant widthFunc = new Constant(width);
        boolean white = BODY_ANCHORS[strand].white();
        Color colorFunc = new Color(white ? 0xFFFFFFFF : 0xFF98CCFF);
        cfg.setWidth(widthFunc);
        cfg.setEmitRate(new Constant(2.4f + 0.35f * (strand % 3)));
        cfg.setColor(colorFunc);
        cfg.lights.setEnable(true);
        cfg.renderer.setBloomEffect(true);
        cfg.renderer.setBloomColor(white ? 0xFFFFFFFF : 0xFF4FAEFF);
        cfg.renderer.setLayer(RendererSetting.Layer.Translucent);
        cfg.material.setMaterial(new TextureMaterial(white ? WHITE_BEAM : PHOTON_LASER));
        setAdditive(cfg.material);

        TrailBeamEffect effect = new TrailBeamEffect(level, playerId, strand, segment,
                beam, widthFunc, colorFunc);
        beam.emmit(effect, toVec3f(a), null, null);
        return beam;
    }

    private static final class TrailBeamEffect implements IEffect {
        private final ClientLevel level;
        private final int playerId;
        private final int strand;
        private final int segment;
        private final BeamEmitter beam;
        private final Constant widthFunc;
        private final Color colorFunc;

        TrailBeamEffect(ClientLevel level, int playerId, int strand, int segment,
                        BeamEmitter beam, Constant widthFunc, Color colorFunc) {
            this.level = level;
            this.playerId = playerId;
            this.strand = strand;
            this.segment = segment;
            this.beam = beam;
            this.widthFunc = widthFunc;
            this.colorFunc = colorFunc;
        }

        @Override
        public Level getLevel() {
            return level;
        }

        @Override
        public void updateFXObjectFrame(IFXObject obj, float pt) {
            GhostState state = GHOSTS.get(playerId);
            if (state == null || state.path.size() < 2 || state.trailLength <= 0.2) {
                obj.updatePos(new Vector3f(0, -1000, 0));
                beam.getConfig().getEnd().set(0, 0, 0);
                return;
            }
            double time = level.getGameTime() + pt;
            double s0 = state.trailLength * segment / TRAIL_SEGMENTS;
            double s1 = state.trailLength * (segment + 1) / TRAIL_SEGMENTS;
            Vec3 a = anchorPoint(state, state.path, s0, strand);
            Vec3 b = anchorPoint(state, state.path, s1, strand);
            obj.updatePos(toVec3f(a));
            beam.getConfig().getEnd().set((float)(b.x - a.x), (float)(b.y - a.y), (float)(b.z - a.z));

            double p = (s0 + s1) * 0.5 / Math.max(0.001, state.trailLength);
            widthFunc.setNumber(beamWidth(1.0, strand, p));
            double shimmer = 0.53 + 0.13 * Math.sin((s0 + s1) * .55 - time * .42 + strand * 1.91);
            float fade = Mth.clamp(state.fade, 0f, 1f);
            double reach = .58 + .42 * hash(strand, 11);
            double tailFade = Math.pow(1.0 - Mth.clamp(p / reach, 0.0, 1.0), 1.2);
            int alpha = Mth.clamp((int)(255.0 * shimmer * tailFade * fade), 0, 255);
            int rgb = BODY_ANCHORS[strand].white() ? 0x00FFFFFF : 0x00A0D4FF;
            colorFunc.setNumber((alpha << 24) | rgb);
        }
    }

    private static float beamWidth(double tier, int strand, double p) {
        double base = 0.022 + 0.0038 * tier;
        double strandVar = 0.78 + 0.34 * hash(strand + 31, 7);
        double taper = 1.0 - 0.76 * Math.pow(Mth.clamp(p, 0.0, 1.0), 1.2);
        return (float)(base * strandVar * taper);
    }

    private static Vec3 anchorPoint(GhostState state, List<PathPoint> path, double s, int strand) {
        if (path.isEmpty()) return Vec3.ZERO;
        double total = Math.max(0.001, state.trailLength);
        double ss = Mth.clamp(s, 0.0, total);
        Snapshot snap = sample(path, ss);
        if (snap == null) snap = path.get(path.size() - 1).snap();
        return snap.anchors()[strand];
    }

    private static void removeTrail(int playerId) {
        TrailRig rig = TRAILS.remove(playerId);
        if (rig == null) return;
        for (BeamEmitter beam : rig.beams) {
            if (beam == null) continue;
            try { beam.remove(true); } catch (RuntimeException ignored) {}
        }
    }

    private static void clearTrails() {
        for (Integer id : new ArrayList<>(TRAILS.keySet())) removeTrail(id);
    }

    private static void setAdditive(MaterialSetting m) {
        m.setCull(false);
        m.setDepthTest(true);
        m.setDepthMask(false);
        BlendMode bm = m.getBlendMode();
        bm.setEnableBlend(true);
        bm.setSrcColorFactor(GlStateManager.SourceFactor.SRC_ALPHA);
        bm.setDstColorFactor(GlStateManager.DestFactor.ONE);
        bm.setSrcAlphaFactor(GlStateManager.SourceFactor.ONE);
        bm.setDstAlphaFactor(GlStateManager.DestFactor.ONE);
        bm.setBlendFunc(BlendMode.BlendFuc.ADD);
    }

    private static float hash(int seed, int index) {
        int x = seed * 374761393 + index * 668265263;
        x = (x ^ (x >>> 13)) * 1274126177;
        x ^= x >>> 16;
        return (x & 0x7fffffff) / (float)0x7fffffff;
    }

    private static Vector3f toVec3f(Vec3 v) {
        return new Vector3f((float)v.x, (float)v.y, (float)v.z);
    }

    private static PlayerModel<AbstractClientPlayer> modelFor(AbstractClientPlayer p) {
        if ("slim".equals(p.getModelName())) {
            if (slimModel == null) {
                slimModel = new PlayerModel<>(Minecraft.getInstance().getEntityModels().bakeLayer(ModelLayers.PLAYER_SLIM), true);
                slimModel.young = false;
            }
            return slimModel;
        }
        if (wideModel == null) {
            wideModel = new PlayerModel<>(Minecraft.getInstance().getEntityModels().bakeLayer(ModelLayers.PLAYER), false);
            wideModel.young = false;
        }
        return wideModel;
    }

    private static void applySkinLayers(PlayerModel<AbstractClientPlayer> model, AbstractClientPlayer player) {
        model.setAllVisible(true);
        model.hat.visible = player.isModelPartShown(PlayerModelPart.HAT);
        model.jacket.visible = player.isModelPartShown(PlayerModelPart.JACKET);
        model.leftPants.visible = player.isModelPartShown(PlayerModelPart.LEFT_PANTS_LEG);
        model.rightPants.visible = player.isModelPartShown(PlayerModelPart.RIGHT_PANTS_LEG);
        model.leftSleeve.visible = player.isModelPartShown(PlayerModelPart.LEFT_SLEEVE);
        model.rightSleeve.visible = player.isModelPartShown(PlayerModelPart.RIGHT_SLEEVE);
    }

    private static Snapshot sample(List<PathPoint> path, double s) {
        for (int i = 0; i < path.size() - 1; i++) {
            PathPoint a = path.get(i), b = path.get(i + 1);
            if (s > b.s()) continue;
            double seg = b.s() - a.s();
            double f = seg <= 1e-6 ? 0 : Mth.clamp((s - a.s()) / seg, 0, 1);
            return lerp(a.snap(), b.snap(), f);
        }
        return null;
    }

    private static Snapshot lerp(Snapshot a, Snapshot b, double f) {
        float t = (float)Mth.clamp(f, 0, 1);
        Vec3[] anchors = new Vec3[a.anchors().length];
        for (int i = 0; i < anchors.length; i++) {
            anchors[i] = a.anchors()[i].lerp(b.anchors()[i], t);
        }
        return new Snapshot(a.pos().lerp(b.pos(), t),
                Mth.rotLerp(t, a.bodyYaw(), b.bodyYaw()),
                Mth.rotLerp(t, a.viewYaw(), b.viewYaw()),
                Mth.lerp(t, a.pitch(), b.pitch()),
                Mth.lerp(t, a.limbSwing(), b.limbSwing()),
                Mth.lerp(t, a.limbSwingAmount(), b.limbSwingAmount()),
                Mth.lerp(t, a.age(), b.age()),
                Mth.lerp(t, a.time(), b.time()),
                Mth.lerp(t, a.wallEase(), b.wallEase()),
                Mth.lerp(t, a.wallSide(), b.wallSide()),
                anchors);
    }

    private static boolean isShadowPass() {
        return Shadow.rendering();
    }

    private record Shadow(Object api, Method method) {
        boolean isRendering() {
            if (api == null) return false;
            try {
                return Boolean.TRUE.equals(method.invoke(api));
            } catch (ReflectiveOperationException | LinkageError ignored) {
                return false;
            }
        }

        static Shadow find() {
            for (String name : new String[]{"net.irisshaders.iris.api.v0.IrisApi", "net.coderbot.iris.api.v0.IrisApi"}) {
                try {
                    Class<?> type = Class.forName(name);
                    return new Shadow(type.getMethod("getInstance").invoke(null),
                            type.getMethod("isRenderingShadowPass"));
                } catch (ReflectiveOperationException | LinkageError ignored) {
                }
            }
            return new Shadow(null, null);
        }

        static boolean rendering() {
            return CACHED.isRendering();
        }
    }

    private static final Shadow CACHED = Shadow.find();
}