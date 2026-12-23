package dev.xgeneration.storm;

import dev.xgeneration.client.ShaderCompat;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.kosmx.playerAnim.api.TransformType;
import dev.kosmx.playerAnim.api.firstPerson.FirstPersonMode;
import dev.kosmx.playerAnim.api.layered.IAnimation;
import dev.kosmx.playerAnim.core.util.Vec3f;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationFactory;
import dev.xgeneration.XGeneration;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;
import org.joml.Matrix4f;

/** Presentation only: sparse authorized samples, never a client projectile or a collision query. */
public final class StormReturningBladeFx {
    private static final double RADIUS = 48;
    static final int CHARGE_WINDUP = 5, CHARGE_STOP = 6, CHARGE_READY = 7;
    private static SimpleChannel channel;

    private StormReturningBladeFx() {}

    static void register(SimpleChannel net) {
        channel = net;
        net.registerMessage(2, Cue.class, Cue::encode, Cue::decode, (msg, context) -> {
            var ctx = context.get();
            ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> Client.accept(msg)));
            ctx.setPacketHandled(true);
        }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    /** S2C drill travel (0, 2-4) and charge lifecycle (5-7); 1 remains reserved. */
    static void emit(ServerPlayer owner, int kind, Vec3 pos, Vec3 velocity) {
        if (channel == null || kind < 0 || kind == 1 || kind > CHARGE_READY || !finite(pos) || !finite(velocity)
                || velocity.lengthSqr() > 16) return;
        var level = owner.serverLevel();
        channel.send(PacketDistributor.NEAR.with(() -> new PacketDistributor.TargetPoint(
                pos.x, pos.y, pos.z, RADIUS, level.dimension())),
                new Cue(level.dimension().location(), owner.getId(), kind, pos, velocity));
    }

    private static boolean finite(Vec3 p) {
        return Double.isFinite(p.x) && Double.isFinite(p.y) && Double.isFinite(p.z);
    }

    private record Cue(ResourceLocation dimension, int owner, int kind, Vec3 pos, Vec3 velocity) {
        static void encode(Cue cue, FriendlyByteBuf buf) {
            buf.writeResourceLocation(cue.dimension);
            buf.writeVarInt(cue.owner).writeByte(cue.kind);
            buf.writeDouble(cue.pos.x).writeDouble(cue.pos.y).writeDouble(cue.pos.z);
            buf.writeFloat((float) cue.velocity.x).writeFloat((float) cue.velocity.y).writeFloat((float) cue.velocity.z);
        }

        static Cue decode(FriendlyByteBuf buf) {
            return new Cue(buf.readResourceLocation(), buf.readVarInt(), buf.readUnsignedByte(),
                    new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble()),
                    new Vec3(buf.readFloat(), buf.readFloat(), buf.readFloat()));
        }
    }

    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
    public static final class Client {
        private static final int MAX_DRILLS = 24, MAX_HITS = 16, STALE_TICKS = 8;
        private static final int CHARGE_STALE_TICKS = 18, CANCEL_POSE_TICKS = 3;
        private static final double HELD_LENGTH = 1.62, TIP_LEAD = .47, FLIGHT_LENGTH = 2.35;
        private static final double FORMED_REACH = HELD_LENGTH + TIP_LEAD;
        private static final int SLATE = 0x51595E, IVORY = 0xF5F1E8, SILVER = 0xC4CCC9;
        private static final RenderType AIR = DrillMaterial.createType();
        private static final Map<Integer, Flight> ACTIVE = new HashMap<>();
        private static final Map<Integer, Cast> CASTS = new HashMap<>();
        private static final Map<Integer, StoppedCharge> STOPPED = new HashMap<>();
        private static final Map<Integer, Charge> CHARGES = new HashMap<>();
        private static final ArrayDeque<Contact> CONTACTS = new ArrayDeque<>();
        private static ClientLevel level;

        private record Contact(Vec3 p, Vec3 direction, long birth) {}
        private record Charge(long birth, long stamp, long readyAt,int duration) {}
        private record StoppedCharge(Charge charge, long stamp) {}
        private record Cast(long stamp, float pitch, float heldAge) {}

        private static final class Flight {
            final Vec3 origin;
            final long birth;
            final boolean formed;
            final double handedness;
            Vec3 old, point, direction;
            long stamp;
            boolean ended;

            Flight(Vec3 point, Vec3 velocity, long now, long spinBirth, boolean formed, double handedness) {
                origin = old = this.point = point;
                direction = safeDirection(velocity);
                stamp = now;
                birth = spinBirth;
                this.formed = formed;
                this.handedness = handedness;
            }

            double along(Vec3 position) {
                return position.subtract(origin).dot(direction);
            }

            Vec3 display(double now) {
                // Only interpolate between authoritative tips, including the final clipped endpoint.
                return old.lerp(point, Mth.clamp((now - stamp) / (ended ? 1.25 : 2.0), 0, 1));
            }

            void update(Vec3 next, Vec3 velocity, boolean end, long now) {
                Vec3 from = display(now);
                old = from.distanceToSqr(next) <= 8 * 8 ? from : next;
                point = next;
                if (velocity.lengthSqr() > .0005) direction = safeDirection(velocity);
                stamp = now;
                ended = end;
            }
        }

        private record Shape(Vec3 center, Vec3 forward, Vec3 wing, Vec3 up, Vec3 tailOffset) {
            Vec3 p(double forwardDistance, double across, double height) {
                return center.add(forward.scale(forwardDistance)).add(wing.scale(across)).add(up.scale(height));
            }
        }

        private static void useLevel(ClientLevel current) {
            if (level == current) return;
            level = current;
            ACTIVE.clear();
            CASTS.clear();
            CHARGES.clear();
            STOPPED.clear();
            CONTACTS.clear();
        }

        private static Vec3 safeDirection(Vec3 v) {
            return v.lengthSqr() < .0005 ? new Vec3(0, 0, 1) : v.normalize();
        }

        private static Shape shape(Vec3 center, Vec3 axis, double grip) {
            Vec3 lateral = new Vec3(axis.z, 0, -axis.x).normalize();
            if (lateral.lengthSqr() < .01) lateral = new Vec3(1, 0, 0);
            Vec3 up = axis.cross(lateral).normalize();
            // The aft wind gathers just off center at the casting hand; the actual tip stays on the aim axis.
            Vec3 heel = lateral.scale(.21 * grip).add(up.scale(-.17 * Math.abs(grip)));
            return new Shape(center, axis, lateral, up, heel);
        }

        private static double handedness(AbstractClientPlayer player) {
            return player.getMainArm() == HumanoidArm.RIGHT ? -1 : 1;
        }

        private static double growth(Charge charge, double now) {
            return charge.readyAt >= 0 ? 1 : ease(Mth.clamp(
                    (now - charge.birth) / charge.duration, 0, .97));
        }

        private static double ease(double t) {
            t = Mth.clamp(t, 0, 1);
            return t * t * (3 - 2 * t);
        }

        private static void accept(Cue cue) {
            var mc = Minecraft.getInstance();
            useLevel(mc.level);
            if (level == null || mc.player == null || !level.dimension().location().equals(cue.dimension)
                    || cue.owner < 0 || cue.kind < 0 || cue.kind > CHARGE_READY || !finite(cue.pos) || !finite(cue.velocity)
                    || cue.velocity.lengthSqr() > 16.05) return;
            if (cue.kind == 1) return; // Legacy return sample is not part of the drill.
            long now = level.getGameTime();
            if (cue.kind == CHARGE_STOP) {
                // Successful releases send STOP just before SPAWN. Stash phase briefly, never render this mesh.
                Charge last = CHARGES.remove(cue.owner);
                if (last != null && (STOPPED.size() < MAX_DRILLS || STOPPED.containsKey(cue.owner)))
                    STOPPED.put(cue.owner, new StoppedCharge(last, now));
                return;
            }
            if (cue.kind == 2) {
                Flight f = ACTIVE.get(cue.owner);
                if (f != null && !f.ended) f.update(cue.pos, cue.velocity, true, level.getGameTime());
                return;
            }
            if (mc.player.distanceToSqr(cue.pos) > (RADIUS + 2) * (RADIUS + 2)) return;
            if (cue.kind == CHARGE_WINDUP || cue.kind == CHARGE_READY) {
                STOPPED.remove(cue.owner);
                Charge old = CHARGES.get(cue.owner);
                if (old != null && now - old.stamp >= CHARGE_STALE_TICKS) old = null;
                if (old == null && CHARGES.size() >= MAX_DRILLS && !CHARGES.containsKey(cue.owner)) return;
                long birth = old == null ? now : old.birth;
                long ready = old == null ? -1 : old.readyAt;
                if (cue.kind == CHARGE_READY && ready < 0) ready = now;
                int duration=level.getEntity(cue.owner) instanceof net.minecraft.world.entity.player.Player p
                        && StormControls.visualLevelTwo(p) ? 9 : Storm.CYCLONE_DRILL_CHARGE_TICKS;
                CHARGES.put(cue.owner, new Charge(birth, now, ready,duration));
                return;
            }
            if (cue.kind == 3) {
                while (CONTACTS.size() >= MAX_HITS) CONTACTS.removeFirst();
                CONTACTS.addLast(new Contact(cue.pos, safeDirection(cue.velocity), now));
                return;
            }
            Flight state = ACTIVE.get(cue.owner);
            if (cue.kind == 4) {
                StormImpactFeedback.windKick(cue.owner,.45f,false);
                Charge charge = CHARGES.remove(cue.owner);
                StoppedCharge stopped = STOPPED.remove(cue.owner);
                if (charge == null && stopped != null && now - stopped.stamp <= 2) charge = stopped.charge;
                long spinBirth = charge == null ? now - Storm.CYCLONE_DRILL_CHARGE_TICKS : charge.birth;
                if (CASTS.size() >= MAX_DRILLS && !CASTS.containsKey(cue.owner))
                    CASTS.remove(CASTS.keySet().iterator().next());
                float pitch = (float)Math.toDegrees(Math.asin(Mth.clamp(-safeDirection(cue.velocity).y, -1, 1)));
                CASTS.put(cue.owner, new Cast(now, pitch, now - spinBirth));
                double grip = level.getEntity(cue.owner) instanceof AbstractClientPlayer caster ? handedness(caster) : -1;
                if (ACTIVE.size() < MAX_DRILLS || state != null)
                    ACTIVE.put(cue.owner, new Flight(cue.pos, cue.velocity, now, spinBirth, true, grip));
                return;
            }
            if (state == null) {
                if (ACTIVE.size() >= MAX_DRILLS) return;
                ACTIVE.put(cue.owner, new Flight(cue.pos, cue.velocity, now, now, false, 0));
            } else if (!state.ended) state.update(cue.pos, cue.velocity, false, now);
        }

        @SubscribeEvent
        public static void render(RenderLevelStageEvent e) {
            if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || ShaderCompat.shadowPass()) return;
            var mc = Minecraft.getInstance();
            useLevel(mc.level);
            if (level == null) return;
            long tick = level.getGameTime();
            ACTIVE.values().removeIf(v -> tick - v.stamp >= (v.ended ? 3 : STALE_TICKS));
            CASTS.values().removeIf(c -> tick - c.stamp >= 10);
            STOPPED.values().removeIf(c -> tick - c.stamp >= CANCEL_POSE_TICKS);
            CONTACTS.removeIf(c -> tick - c.birth >= 5);
            CHARGES.values().removeIf(c -> tick - c.stamp >= CHARGE_STALE_TICKS);
            if (ACTIVE.isEmpty() && CONTACTS.isEmpty() && CHARGES.isEmpty()) return;
            Vec3 cam = e.getCamera().getPosition();
            double now = tick + e.getPartialTick();
            Matrix4f matrix = e.getPoseStack().last().pose();
            var buffers = mc.renderBuffers().bufferSource();
            var passMaterial = ShaderCompat.lightType(AIR);
            var out = ShaderCompat.lightBuffer(buffers, passMaterial);
            boolean reduced = mc.options.particles().get() != ParticleStatus.ALL;
            for (var entry : CHARGES.entrySet()) {
                if (!(level.getEntity(entry.getKey()) instanceof AbstractClientPlayer caster)
                        || !caster.isAlive() || caster.isSpectator() || caster.isSleeping()) continue;
                float partial = e.getPartialTick();
                Vec3 eye = caster.getEyePosition(partial);
                double distance = eye.distanceToSqr(cam);
                if (distance > RADIUS * RADIUS) continue;
                Charge charge = entry.getValue();
                double growth = growth(charge, now);
                if (growth < .01) continue;
                Vec3 forward = safeDirection(caster.getViewVector(partial));
                double length = HELD_LENGTH * growth;
                Vec3 tip = eye.add(forward.scale(TIP_LEAD + length));
                drawDrill(out, matrix, cam, shape(tip, forward, handedness(caster) * growth),
                        now - charge.birth, length, growth, (int)(240 * growth), reduced || tip.distanceToSqr(cam) > 24 * 24);
            }
            for (Flight f : ACTIVE.values()) {
                Vec3 center = f.display(now);
                double fade = f.ended ? (3 - (now - f.stamp)) / 2.0 : (STALE_TICKS - (now - f.stamp)) / 3.0;
                double length = Math.min(FLIGHT_LENGTH, .26 + center.distanceTo(f.origin));
                double grip = 0, modelScale = 1;
                if (f.formed) {
                    // The spawn cue anchors the exact eye position and released aim. Until the sampled tip
                    // catches the visible held tip, keep that mesh in place instead of snapping back into the eye.
                    double distanceAlong = f.along(center);
                    center = f.origin.add(f.direction.scale(Math.max(FORMED_REACH, distanceAlong)));
                    double settled = ease((distanceAlong - FORMED_REACH) / 2.4);
                    length = Mth.lerp(settled, HELD_LENGTH, FLIGHT_LENGTH);
                    grip = f.handedness * (1 - settled);
                    // A very close obstruction can end the shot before its sample reaches the held tip.
                    // Collapse the short remainder against the reachable end, never show a fading tip beyond it.
                    double endAlong = f.along(f.point);
                    if (f.ended && endAlong < FORMED_REACH) {
                        center = f.point;
                        length = Math.max(0, endAlong - TIP_LEAD);
                        modelScale = length / HELD_LENGTH;
                        grip *= modelScale;
                        fade = (1 - (now - f.stamp) / 1.35) * Math.sqrt(modelScale);
                    }
                }
                double distance = center.distanceToSqr(cam);
                if (distance > RADIUS * RADIUS) continue;
                int alpha = (int)(240 * Mth.clamp(fade, 0, 1));
                if (alpha > 0) drawDrill(out, matrix, cam, shape(center, f.direction, grip),
                        now - f.birth, length, modelScale, alpha, reduced || distance > 24 * 24);
            }
            for (Contact hit : CONTACTS) {
                if (hit.p.distanceToSqr(cam) <= RADIUS * RADIUS)
                    drawContact(out, matrix, cam, shape(hit.p, hit.direction, 0), (now - hit.birth) / 5.0);
            }
            buffers.endBatch(passMaterial);
        }

        // A charge and its launched drill share this mesh, material and angular clock.
        private static void drawDrill(VertexConsumer out, Matrix4f matrix, Vec3 cam, Shape s,
                                      double age, double length, double scale, int alpha, boolean low) {
            double spin = age * .70;
            drawOuterGusts(out, matrix, cam, s, spin, length, scale, alpha, low);
            int strands = low ? 2 : 3, steps = low ? 13 : 22;
            for (int strand = 0; strand < strands; strand++) {
                double phase = spin + Math.PI * 2 * strand / strands;
                int color = strand == 0 ? IVORY : SILVER;
                Vec3 prev = coil(s, phase, length, 0, scale).subtract(cam);
                for (int i = 1; i <= steps; i++) {
                    double u = (double)i / steps, v = (double)(i - 1) / steps;
                    Vec3 next = coil(s, phase, length, u, scale).subtract(cam);
                    Vec3 tangent = next.subtract(prev);
                    Vec3 normal = tangent.cross(prev.add(next).scale(.5)).normalize();
                    if (normal.lengthSqr() < .01) normal = s.wing;
                    Vec3 a = normal.scale(band(v) * scale), b = normal.scale(band(u) * scale);
                    int aa = (int)(alpha * density(v) * coreFade(prev));
                    int ab = (int)(alpha * density(u) * coreFade(next));
                    // A smoke-grey underside keeps the off-white air filaments readable against the sky.
                    feather(out, matrix, prev, next, a.scale(1.45), b.scale(1.45), aa * 2 / 3, ab * 2 / 3, SLATE);
                    feather(out, matrix, prev, next, a.scale(.70), b.scale(.70), aa, ab, color);
                    prev = next;
                }
            }
        }

        // Sparse, low-opacity wind outside the core: visual only, not an enlarged projectile.
        private static void drawOuterGusts(VertexConsumer out, Matrix4f matrix, Vec3 cam, Shape s,
                                           double spin, double length, double scale, int alpha, boolean low) {
            int strands = low ? 1 : 2, steps = low ? 9 : 16;
            for (int strand = 0; strand < strands; strand++) {
                double phase = spin * .88 + .55 + strand * Math.PI;
                double from = .19 + .13 * strand, to = .98 - .07 * strand;
                double radiusScale = (1.68 + .09 * strand) * scale;
                Vec3 prev = coil(s, phase, length, from, radiusScale).subtract(cam);
                for (int i = 1; i <= steps; i++) {
                    double v = (double)(i - 1) / steps, u = (double)i / steps;
                    Vec3 next = coil(s, phase, length, Mth.lerp(u, from, to), radiusScale).subtract(cam);
                    Vec3 normal = next.subtract(prev).cross(prev.add(next).scale(.5)).normalize();
                    if (normal.lengthSqr() < .01) normal = s.wing;
                    double wa = Math.sin(Math.PI * v), wb = Math.sin(Math.PI * u);
                    Vec3 a = normal.scale((.022 + .050 * wa) * scale), b = normal.scale((.022 + .050 * wb) * scale);
                    int aa = (int)(alpha * .55 * wa * cameraFade(prev));
                    int ab = (int)(alpha * .55 * wb * cameraFade(next));
                    if (aa > 0 || ab > 0) {
                        feather(out, matrix, prev, next, a.scale(1.38), b.scale(1.38), aa * 3 / 4, ab * 3 / 4, SLATE);
                        feather(out, matrix, prev, next, a.scale(.72), b.scale(.72), aa, ab,
                                strand == 0 ? IVORY : SILVER);
                    }
                    prev = next;
                }
            }
        }

        private static double cameraFade(Vec3 cameraOffset) {
            // Only the outer gust fades near the lens, so the caster can keep the crosshair clear.
            return Mth.clamp((cameraOffset.length() - .62) / 1.18, 0, 1);
        }

        private static double coreFade(Vec3 cameraOffset) {
            return Mth.clamp((cameraOffset.length() - .31) / .40, 0, 1);
        }

        private static Vec3 coil(Shape s, double phase, double length, double u, double radiusScale) {
            double radius = (.012 + .47 * Math.pow(u, .78)) * Math.min(1, .40 + length * .38) * radiusScale;
            double twist = phase - u * (Math.PI * 2 * 1.35);
            return s.p(-length * u, radius * Math.cos(twist), radius * Math.sin(twist)).add(s.tailOffset.scale(u));
        }

        private static double band(double u) {
            return (.026 + .045 * Math.sin(Math.PI * u)) * (1 - .55 * u);
        }

        private static double density(double u) {
            return Mth.clamp((1 - u) / .36, 0, 1);
        }

        // Brief radial wake on confirmed contact only; no camera displacement.
        private static void drawContact(VertexConsumer out, Matrix4f matrix, Vec3 cam, Shape s, double t) {
            if (t < 0 || t >= 1) return;
            int alpha = (int)(215 * (1 - t) * (1 - t));
            for (int i = 0; i < 5; i++) {
                double a = i * (Math.PI * 2 / 5) + .24;
                double r = .07 + .32 * t, radius = r + .20 + .12 * t;
                Vec3 p = s.p(-.02, r * Math.cos(a), r * Math.sin(a)).subtract(cam);
                Vec3 q = s.p(-.18 - .19 * t, radius * Math.cos(a + .27),
                        radius * Math.sin(a + .27)).subtract(cam);
                Vec3 width = q.subtract(p).cross(p.add(q)).normalize().scale(.048);
                feather(out, matrix, p, q, width, width.scale(.20), alpha, 0, IVORY);
            }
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

        private static void vertex(VertexConsumer out, Matrix4f matrix, Vec3 p, int alpha, int color) {
            out.vertex(matrix, (float) p.x, (float) p.y, (float) p.z)
                    .color(color >> 16 & 255, color >> 8 & 255, color & 255, alpha).endVertex();
        }

        private static boolean hasPose(AbstractClientPlayer player) {
            if (level == null || player.level() != level) return false;
            int id = player.getId();
            long now = level.getGameTime();
            Charge charge = CHARGES.get(id);
            Cast cast = CASTS.get(id);
            StoppedCharge stop = STOPPED.get(id);
            return charge != null && now - charge.stamp < CHARGE_STALE_TICKS
                    || cast != null && now - cast.stamp < 10
                    || stop != null && now - stop.stamp < CANCEL_POSE_TICKS;
        }
    }

    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        @SubscribeEvent
        public static void setup(FMLClientSetupEvent event) {
            PlayerAnimationFactory.ANIMATION_DATA_FACTORY.registerFactory(XGeneration.id("storm_wind_drill_cast"),
                    44, Throw::new);
        }
    }

    private record Throw(AbstractClientPlayer player) implements IAnimation {
        @Override public boolean isActive() {
            return player.isAlive() && !player.isRemoved() && !player.isSpectator() && !player.isSleeping()
                    && !player.isPassenger() && !player.isSwimming() && !player.isFallFlying() && Client.hasPose(player);
        }

        @Override public void setupAnim(float delta) {}
        @Override public FirstPersonMode getFirstPersonMode(float delta) { return FirstPersonMode.VANILLA; }

        @Override public Vec3f get3DTransform(String part, TransformType type, float delta, Vec3f base) {
            boolean right = player.getMainArm() == HumanoidArm.RIGHT;
            if (type != TransformType.ROTATION || FirstPersonMode.isFirstPersonPass()
                    || !(right ? "rightArm" : "leftArm").equals(part) || !isActive() || player.isUsingItem()
                    || player.swinging || player.getAttackAnim(delta) > .045f
                    || StormCastAnimation.animationPhase(player) >= 0 || StormControls.curtainTicks(player) > 0
                    || StormWindCurtainPose.animationAge(player, delta) >= 0) return base;

            int id = player.getId();
            double now = player.level().getGameTime() + Mth.clamp(delta, 0f, 1f);
            float sign = right ? 1 : -1;
            Client.Charge charge = Client.CHARGES.get(id);
            if (charge != null && now - charge.stamp < Client.CHARGE_STALE_TICKS) {
                float age = (float)(now - charge.birth);
                return blend(base, brace(age, player.getViewXRot(delta), sign), smooth(age / 4));
            }

            Client.Cast cast = Client.CASTS.get(id);
            if (cast != null) {
                float t = (float)(now - cast.stamp);
                if (t < 0 || t >= 10) return base;
                Vec3f hold = brace(cast.heldAge, cast.pitch, sign);
                Vec3f push = new Vec3f(-1.48f + pitchOffset(cast.pitch), -.12f * sign, -.04f * sign);
                if (t < 2.5f) return blend(hold, push, smooth(t / 2.5f));
                return blend(base, push, 1 - smooth((t - 2.5f) / 7.5f));
            }

            Client.StoppedCharge stopped = Client.STOPPED.get(id);
            if (stopped != null) {
                float t = (float)(now - stopped.stamp);
                float heldAge = stopped.stamp - stopped.charge.birth;
                float weight = smooth(heldAge / 4) * (1 - smooth(t / Client.CANCEL_POSE_TICKS));
                return blend(base, brace(heldAge, player.getViewXRot(delta), sign), weight);
            }
            return base;
        }

        private static Vec3f brace(float age, float pitch, float sign) {
            float idle = (float)Math.sin(age * .37f) * .035f;
            return new Vec3f(-1.12f + pitchOffset(pitch) * .76f + idle,
                    (-.23f + .5f * idle) * sign, .19f * sign);
        }

        private static float pitchOffset(float pitch) {
            return Mth.clamp(pitch, -80f, 75f) * .013f;
        }

        private static Vec3f blend(Vec3f base, Vec3f target, float w) {
            return new Vec3f(Mth.lerp(w, base.getX(), target.getX()),
                    Mth.lerp(w, base.getY(), target.getY()), Mth.lerp(w, base.getZ(), target.getZ()));
        }

        private static float smooth(float t) {
            return (float)Client.ease(t);
        }
    }

    private static final class DrillMaterial extends RenderType {
        private DrillMaterial() {
            super("storm_wind_drill_base", DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS,
                    256, false, false, () -> {}, () -> {});
        }

        static RenderType createType() {
            return create("xgeneration_storm_wind_drill", DefaultVertexFormat.POSITION_COLOR,
                    VertexFormat.Mode.QUADS, 1024, false, true, CompositeState.builder()
                            .setShaderState(new ShaderStateShard(GameRenderer::getPositionColorShader))
                            .setTransparencyState(TRANSLUCENT_TRANSPARENCY).setCullState(NO_CULL)
                            .setDepthTestState(LEQUAL_DEPTH_TEST).setWriteMaskState(COLOR_WRITE)
                            .createCompositeState(false));
        }
    }
}
