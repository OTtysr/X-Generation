package dev.xgeneration.sentinel;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * S2C network sync and 3D volumetric renderer for Heavy Sentinel's chest reactor plasma beam.
 * Uses pure Forge/Minecraft rendering with zero external mod dependencies.
 */
public final class SentinelFx {
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
        XGeneration.id("sentinel_fx"), () -> "1", "1"::equals, "1"::equals);

    private SentinelFx() {}

    static void register() {
        CHANNEL.registerMessage(0, BeamPacket.class, BeamPacket::write, BeamPacket::read,
            BeamPacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    static void broadcastBeam(ServerLevel level, Vec3 from, Vec3 to, boolean mutantTarget, int durationTicks) {
        var pkt = new BeamPacket(level.dimension().location(), from, to, mutantTarget, durationTicks);
        for (var p : level.players()) {
            if (p.connection != null && p.distanceToSqr(from) <= 96 * 96) {
                CHANNEL.send(PacketDistributor.PLAYER.with(() -> p), pkt);
            }
        }
    }

    record BeamPacket(ResourceLocation dim, Vec3 from, Vec3 to, boolean mutantTarget, int durationTicks) {
        void write(FriendlyByteBuf buf) {
            buf.writeResourceLocation(dim);
            buf.writeDouble(from.x); buf.writeDouble(from.y); buf.writeDouble(from.z);
            buf.writeDouble(to.x);   buf.writeDouble(to.y);   buf.writeDouble(to.z);
            buf.writeBoolean(mutantTarget);
            buf.writeVarInt(durationTicks);
        }

        static BeamPacket read(FriendlyByteBuf buf) {
            ResourceLocation dim = buf.readResourceLocation();
            Vec3 from = new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble());
            Vec3 to = new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble());
            return new BeamPacket(dim, from, to, buf.readBoolean(), buf.readVarInt());
        }

        void handle(Supplier<NetworkEvent.Context> ctxSupplier) {
            var ctx = ctxSupplier.get();
            ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> Client.receive(this)));
            ctx.setPacketHandled(true);
        }
    }

    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
    public static final class Client {
        private static final List<ActiveBeam> BEAMS = new ArrayList<>();

        private record ActiveBeam(ResourceLocation dim, Vec3 from, Vec3 to, boolean mutantTarget,
                                  long startTick, int duration) {}

        static void receive(BeamPacket pkt) {
            ClientLevel level = Minecraft.getInstance().level;
            if (level == null || !level.dimension().location().equals(pkt.dim())) return;
            if (BEAMS.size() >= 24) BEAMS.remove(0);
            BEAMS.add(new ActiveBeam(pkt.dim(), pkt.from(), pkt.to(), pkt.mutantTarget(),
                level.getGameTime(), Math.max(4, pkt.durationTicks())));
        }

        @SubscribeEvent
        public static void onLogout(ClientPlayerNetworkEvent.LoggingOut e) {
            BEAMS.clear();
        }

        @SubscribeEvent
        public static void onRenderWorld(RenderLevelStageEvent e) {
            if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || BEAMS.isEmpty()) return;
            Minecraft mc = Minecraft.getInstance();
            ClientLevel level = mc.level;
            if (level == null) return;

            long now = level.getGameTime();
            float pt = e.getPartialTick();
            ResourceLocation curDim = level.dimension().location();

            Iterator<ActiveBeam> it = BEAMS.iterator();
            while (it.hasNext()) {
                ActiveBeam b = it.next();
                if (!b.dim.equals(curDim) || now - b.startTick >= b.duration) it.remove();
            }
            if (BEAMS.isEmpty()) return;

            Vec3 cam = e.getCamera().getPosition();
            PoseStack pose = e.getPoseStack();
            var buffers = mc.renderBuffers().bufferSource();
            VertexConsumer vc = buffers.getBuffer(RenderType.lightning());

            pose.pushPose();
            pose.translate(-cam.x, -cam.y, -cam.z);
            Matrix4f mat = pose.last().pose();
            float time = now + pt;

            for (ActiveBeam b : BEAMS) {
                float age = (now - b.startTick) + pt;
                float prog = Mth.clamp(age / b.duration, 0f, 1f);
                float fade = 1.0f - prog * prog;
                float pulse = 1.0f + 0.08f * Mth.sin(time * 2.5f);

                // Crimson-magenta plasma for mutant suppression, amber-orange for standard intruder
                float r1 = 1.0f, g1 = b.mutantTarget ? 0.14f : 0.42f, b1 = b.mutantTarget ? 0.36f : 0.08f;
                drawCylinder(mat, vc, b.from, b.to, 0.48f * pulse, r1, g1 * 0.6f, b1, 0.34f * fade);
                drawCylinder(mat, vc, b.from, b.to, 0.27f * pulse, r1, g1, b1, 0.72f * fade);
                drawCylinder(mat, vc, b.from, b.to, 0.12f * pulse, 1.0f, 0.94f, 0.86f, 0.96f * fade);

                // Traveling reactor shockwave rings
                Vec3 delta = b.to.subtract(b.from);
                double len = delta.length();
                if (len > 1.5) {
                    Vec3 axis = delta.scale(1.0 / len);
                    for (int i = 0; i < 3; i++) {
                        double ph = (prog * 1.4 + i / 3.0) % 1.0;
                        Vec3 pos = b.from.add(axis.scale(0.8 + ph * (len - 0.8)));
                        drawRing(mat, vc, pos, axis, 0.52f + (float) ph * 0.35f, 0.10f, r1, g1 + 0.2f, b1 + 0.15f, 0.68f * fade);
                    }
                    drawRing(mat, vc, b.to, axis, 0.55f + prog * 0.95f, 0.16f, r1, g1 + 0.15f, b1 + 0.1f, 0.75f * fade);
                }
            }

            pose.popPose();
            buffers.endBatch(RenderType.lightning());
        }

        private static void drawCylinder(Matrix4f mat, VertexConsumer vc, Vec3 a, Vec3 b,
                                         float radius, float r, float g, float bl, float alpha) {
            Vec3 delta = b.subtract(a);
            if (delta.lengthSqr() < 1e-5 || radius <= 1e-4f || alpha <= 1e-3f) return;
            Vec3 axis = delta.normalize();
            Vec3 ref = Math.abs(axis.y) > 0.96 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0);
            Vec3 u = axis.cross(ref).normalize().scale(radius);
            Vec3 v = axis.cross(u).normalize().scale(radius);
            int sides = 8;
            for (int i = 0; i < sides; i++) {
                double a0 = (Math.PI * 2.0 * i) / sides;
                double a1 = (Math.PI * 2.0 * (i + 1)) / sides;
                Vec3 o0 = u.scale(Math.cos(a0)).add(v.scale(Math.sin(a0)));
                Vec3 o1 = u.scale(Math.cos(a1)).add(v.scale(Math.sin(a1)));
                drawQuad(mat, vc, a.add(o0), a.add(o1), b.add(o1), b.add(o0), r, g, bl, alpha);
            }
        }

        private static void drawRing(Matrix4f mat, VertexConsumer vc, Vec3 center, Vec3 normal,
                                     float radius, float thick, float r, float g, float bl, float alpha) {
            if (radius <= 0.05f || alpha <= 1e-3f) return;
            Vec3 axis = normal.lengthSqr() < 1e-4 ? new Vec3(0, 1, 0) : normal.normalize();
            Vec3 ref = Math.abs(axis.y) > 0.96 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0);
            Vec3 u = axis.cross(ref).normalize();
            Vec3 v = axis.cross(u).normalize();
            float inner = Math.max(0.02f, radius - thick);
            int segs = 12;
            for (int i = 0; i < segs; i++) {
                double a0 = (Math.PI * 2.0 * i) / segs;
                double a1 = (Math.PI * 2.0 * (i + 1)) / segs;
                Vec3 d0 = u.scale(Math.cos(a0)).add(v.scale(Math.sin(a0)));
                Vec3 d1 = u.scale(Math.cos(a1)).add(v.scale(Math.sin(a1)));
                drawQuad(mat, vc,
                    center.add(d0.scale(inner)), center.add(d0.scale(radius)),
                    center.add(d1.scale(radius)), center.add(d1.scale(inner)),
                    r, g, bl, alpha);
            }
        }

        private static void drawQuad(Matrix4f mat, VertexConsumer vc, Vec3 p0, Vec3 p1, Vec3 p2, Vec3 p3,
                                     float r, float g, float bl, float a) {
            vc.vertex(mat, (float) p0.x, (float) p0.y, (float) p0.z).color(r, g, bl, a).endVertex();
            vc.vertex(mat, (float) p1.x, (float) p1.y, (float) p1.z).color(r, g, bl, a).endVertex();
            vc.vertex(mat, (float) p2.x, (float) p2.y, (float) p2.z).color(r, g, bl, a).endVertex();
            vc.vertex(mat, (float) p3.x, (float) p3.y, (float) p3.z).color(r, g, bl, a).endVertex();
            vc.vertex(mat, (float) p3.x, (float) p3.y, (float) p3.z).color(r, g, bl, a).endVertex();
            vc.vertex(mat, (float) p2.x, (float) p2.y, (float) p2.z).color(r, g, bl, a).endVertex();
            vc.vertex(mat, (float) p1.x, (float) p1.y, (float) p1.z).color(r, g, bl, a).endVertex();
            vc.vertex(mat, (float) p0.x, (float) p0.y, (float) p0.z).color(r, g, bl, a).endVertex();
        }
    }
}
