package dev.xgeneration.sentinel;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.event.TickEvent;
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
 * S2C network sync and client visuals for Heavy Sentinel & Mutant Exposure Alert:
 *  - 3D volumetric Sentinel Chest Reactor Plasma Beam
 *  - 3D Orbital Satellite Targeting Laser Column + shrinking ground reticle rings during sky-drop telegraph
 *  - Sleek top-right frosted X-Gene Exposure / Signal Jammer / Drop Inbound HUD pill (auto-hides when safe)
 */
public final class SentinelFx {
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
        XGeneration.id("sentinel_fx"), () -> "2", "2"::equals, "2"::equals);

    private SentinelFx() {}

    static void register() {
        CHANNEL.registerMessage(0, BeamPacket.class, BeamPacket::write, BeamPacket::read,
            BeamPacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(1, DropBeaconPacket.class, DropBeaconPacket::write, DropBeaconPacket::read,
            DropBeaconPacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(2, AlertStatusPacket.class, AlertStatusPacket::write, AlertStatusPacket::read,
            AlertStatusPacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    static void broadcastBeam(ServerLevel level, Vec3 from, Vec3 to, boolean mutantTarget, int durationTicks) {
        var pkt = new BeamPacket(level.dimension().location(), from, to, mutantTarget, durationTicks);
        for (var p : level.players()) {
            if (p.connection != null && p.distanceToSqr(from) <= 96 * 96) {
                CHANNEL.send(PacketDistributor.PLAYER.with(() -> p), pkt);
            }
        }
    }

    static void broadcastDropBeacon(ServerLevel level, Vec3 landing, int durationTicks) {
        var pkt = new DropBeaconPacket(level.dimension().location(), landing, durationTicks);
        for (var p : level.players()) {
            if (p.connection != null && p.distanceToSqr(landing) <= 128 * 128) {
                CHANNEL.send(PacketDistributor.PLAYER.with(() -> p), pkt);
            }
        }
    }

    static void sendAlertStatus(ServerPlayer player, float exposure, int jamTicks, boolean dropIncoming) {
        if (player.connection == null) return;
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
            new AlertStatusPacket(exposure, jamTicks, dropIncoming));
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
            ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> Client.receiveBeam(this)));
            ctx.setPacketHandled(true);
        }
    }

    record DropBeaconPacket(ResourceLocation dim, Vec3 landing, int durationTicks) {
        void write(FriendlyByteBuf buf) {
            buf.writeResourceLocation(dim);
            buf.writeDouble(landing.x); buf.writeDouble(landing.y); buf.writeDouble(landing.z);
            buf.writeVarInt(durationTicks);
        }

        static DropBeaconPacket read(FriendlyByteBuf buf) {
            return new DropBeaconPacket(buf.readResourceLocation(),
                new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble()), buf.readVarInt());
        }

        void handle(Supplier<NetworkEvent.Context> ctxSupplier) {
            var ctx = ctxSupplier.get();
            ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> Client.receiveBeacon(this)));
            ctx.setPacketHandled(true);
        }
    }

    record AlertStatusPacket(float exposure, int jamTicks, boolean dropIncoming) {
        void write(FriendlyByteBuf buf) {
            buf.writeFloat(exposure);
            buf.writeVarInt(jamTicks);
            buf.writeBoolean(dropIncoming);
        }

        static AlertStatusPacket read(FriendlyByteBuf buf) {
            return new AlertStatusPacket(buf.readFloat(), buf.readVarInt(), buf.readBoolean());
        }

        void handle(Supplier<NetworkEvent.Context> ctxSupplier) {
            var ctx = ctxSupplier.get();
            ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> Client.receiveAlert(this)));
            ctx.setPacketHandled(true);
        }
    }

    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
    public static final class Client {
        private static final List<ActiveBeam> BEAMS = new ArrayList<>();
        private static final List<ActiveBeacon> BEACONS = new ArrayList<>();

        private static float exposure;
        private static int jamTicks;
        private static boolean dropIncoming;

        private record ActiveBeam(ResourceLocation dim, Vec3 from, Vec3 to, boolean mutantTarget,
                                  long startTick, int duration) {}

        private record ActiveBeacon(ResourceLocation dim, Vec3 landing, long startTick, int duration) {}

        static void receiveBeam(BeamPacket pkt) {
            ClientLevel level = Minecraft.getInstance().level;
            if (level == null || !level.dimension().location().equals(pkt.dim())) return;
            if (BEAMS.size() >= 24) BEAMS.remove(0);
            BEAMS.add(new ActiveBeam(pkt.dim(), pkt.from(), pkt.to(), pkt.mutantTarget(),
                level.getGameTime(), Math.max(4, pkt.durationTicks())));
        }

        static void receiveBeacon(DropBeaconPacket pkt) {
            ClientLevel level = Minecraft.getInstance().level;
            if (level == null || !level.dimension().location().equals(pkt.dim())) return;
            if (BEACONS.size() >= 8) BEACONS.remove(0);
            BEACONS.add(new ActiveBeacon(pkt.dim(), pkt.landing(), level.getGameTime(), Math.max(10, pkt.durationTicks())));
        }

        static void receiveAlert(AlertStatusPacket pkt) {
            exposure = pkt.exposure();
            jamTicks = pkt.jamTicks();
            dropIncoming = pkt.dropIncoming();
        }

        @SubscribeEvent
        public static void onLogout(ClientPlayerNetworkEvent.LoggingOut e) {
            BEAMS.clear();
            BEACONS.clear();
            exposure = 0f;
            jamTicks = 0;
            dropIncoming = false;
        }

        @SubscribeEvent
        public static void onClientTick(TickEvent.ClientTickEvent e) {
            if (e.phase != TickEvent.Phase.END) return;
            if (jamTicks > 0) jamTicks--;
        }

        @SubscribeEvent
        public static void onOverlay(RenderGuiOverlayEvent.Post e) {
            if (e.getOverlay() != VanillaGuiOverlay.HOTBAR.type()) return;
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.options.hideGui || mc.screen != null) return;
            if (!dropIncoming && jamTicks <= 0 && exposure < 1.0f) return;

            GuiGraphics g = e.getGuiGraphics();
            int sw = e.getWindow().getGuiScaledWidth();
            int w = 138, h = 28;
            int x = sw - w - 10;
            int y = 10;

            boolean pulse = ((mc.player.tickCount / 5) & 1) == 0;
            int border;
            int fillCol;
            Component title;
            String rightVal;
            float ratio;

            if (dropIncoming) {
                border = pulse ? 0xFFFF2438 : 0xFFB71C1C;
                fillCol = 0xFFFF2438;
                title = Component.translatable("hud.xgeneration.alert.incoming");
                rightVal = "100%";
                ratio = 1.0f;
            } else if (jamTicks > 0) {
                border = 0xFF2AD4E8;
                fillCol = 0xFF2AD4E8;
                title = Component.translatable("hud.xgeneration.alert.jammed", Math.max(1, (jamTicks + 19) / 20));
                rightVal = Math.round(exposure) + "%";
                ratio = Mth.clamp(jamTicks / 6000.0f, 0.0f, 1.0f);
            } else if (exposure >= 70.0f) {
                border = pulse ? 0xFFFF2A3E : 0xFFD32F2F;
                fillCol = 0xFFEF4444;
                title = Component.translatable("hud.xgeneration.alert.locked");
                rightVal = Math.round(exposure) + "%";
                ratio = Mth.clamp(exposure / MutantAlert.MAX_EXPOSURE, 0.0f, 1.0f);
            } else {
                border = exposure >= 30.0f ? 0xFFF59E0B : 0xAA8898AA;
                fillCol = exposure >= 30.0f ? 0xFFF59E0B : 0xFF38BDF8;
                title = Component.translatable("hud.xgeneration.alert.title");
                rightVal = Math.round(exposure) + "%";
                ratio = Mth.clamp(exposure / MutantAlert.MAX_EXPOSURE, 0.0f, 1.0f);
            }

            // Sleek frosted translucent pill + crisp 100% opaque foreground
            g.fill(x + 1, y + 1, x + w - 1, y + h - 1, 0xBE12161E);
            g.fill(x + 1, y, x + w - 1, y + 1, border);
            g.fill(x + 1, y + h - 1, x + w - 1, y + h, border);
            g.fill(x, y + 1, x + 1, y + h - 1, border);
            g.fill(x + w - 1, y + 1, x + w, y + h - 1, border);

            int titleCol = dropIncoming || exposure >= 70.0f ? 0xFFFF6B7A : (jamTicks > 0 ? 0xFF6CEEF8 : 0xFFE8EEF5);
            g.drawString(mc.font, title, x + 6, y + 5, titleCol, false);
            int rw = mc.font.width(rightVal);
            g.drawString(mc.font, rightVal, x + w - rw - 6, y + 5, 0xFFFFFFFF, false);

            int bx = x + 6, by = y + 17, bw = w - 12, bh = 6;
            g.fill(bx, by, bx + bw, by + bh, 0xFF1E2430);
            int fw = Math.round((bw - 2) * ratio);
            if (fw > 0) {
                g.fill(bx + 1, by + 1, bx + 1 + fw, by + bh - 1, fillCol);
            }
        }

        @SubscribeEvent
        public static void onRenderWorld(RenderLevelStageEvent e) {
            if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
            if (BEAMS.isEmpty() && BEACONS.isEmpty()) return;
            Minecraft mc = Minecraft.getInstance();
            ClientLevel level = mc.level;
            if (level == null) return;

            long now = level.getGameTime();
            float pt = e.getPartialTick();
            ResourceLocation curDim = level.dimension().location();

            BEAMS.removeIf(b -> !b.dim.equals(curDim) || now - b.startTick >= b.duration);
            BEACONS.removeIf(b -> !b.dim.equals(curDim) || now - b.startTick >= b.duration);
            if (BEAMS.isEmpty() && BEACONS.isEmpty()) return;

            Vec3 cam = e.getCamera().getPosition();
            PoseStack pose = e.getPoseStack();
            var buffers = mc.renderBuffers().bufferSource();
            VertexConsumer vc = buffers.getBuffer(RenderType.lightning());

            pose.pushPose();
            pose.translate(-cam.x, -cam.y, -cam.z);
            Matrix4f mat = pose.last().pose();
            float time = now + pt;

            // 1. Heavy Sentinel Chest Reactor Plasma Beams
            for (ActiveBeam b : BEAMS) {
                float age = (now - b.startTick) + pt;
                float prog = Mth.clamp(age / b.duration, 0f, 1f);
                float fade = 1.0f - prog * prog;
                float pulse = 1.0f + 0.08f * Mth.sin(time * 2.5f);

                float r1 = 1.0f, g1 = b.mutantTarget ? 0.14f : 0.42f, b1 = b.mutantTarget ? 0.36f : 0.08f;
                drawCylinder(mat, vc, b.from, b.to, 0.48f * pulse, r1, g1 * 0.6f, b1, 0.34f * fade);
                drawCylinder(mat, vc, b.from, b.to, 0.27f * pulse, r1, g1, b1, 0.72f * fade);
                drawCylinder(mat, vc, b.from, b.to, 0.12f * pulse, 1.0f, 0.94f, 0.86f, 0.96f * fade);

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

            // 2. Orbital Satellite Targeting Laser Columns & Converging Reticle Rings
            for (ActiveBeacon b : BEACONS) {
                float age = (now - b.startTick) + pt;
                float prog = Mth.clamp(age / b.duration, 0f, 1f);
                float pulse = 0.75f + 0.25f * Mth.sin(time * 0.95f);
                Vec3 ground = b.landing.add(0, 0.12, 0);
                Vec3 sky = b.landing.add(0, 68.0, 0);

                // Vertical orbital laser column tightening as drop approaches
                float beamScale = Mth.lerp(prog, 1.35f, 0.42f);
                drawCylinder(mat, vc, ground, sky, 0.65f * beamScale, 1.0f, 0.10f, 0.22f, 0.26f * pulse);
                drawCylinder(mat, vc, ground, sky, 0.28f * beamScale, 1.0f, 0.20f, 0.30f, 0.62f * pulse);
                drawCylinder(mat, vc, ground, sky, 0.10f * beamScale, 1.0f, 0.88f, 0.92f, 0.92f);

                // Outer hazard zone ring + shrinking inner lock-on ring
                Vec3 up = new Vec3(0, 1, 0);
                drawRing(mat, vc, ground, up, 3.6f, 0.24f, 1.0f, 0.16f, 0.26f, 0.75f * pulse);
                float shrinkR = Mth.lerp(prog, 4.2f, 0.55f);
                drawRing(mat, vc, ground.add(0, 0.08, 0), up, shrinkR, 0.18f, 1.0f, 0.84f, 0.88f, 0.92f);
                // Descending satellite scan ring
                float scanY = Mth.lerp((time * 0.045f) % 1.0f, 26.0f, 0.2f);
                drawRing(mat, vc, b.landing.add(0, scanY, 0), up, 2.2f, 0.14f, 1.0f, 0.22f, 0.34f, 0.65f);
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
            int segs = 16;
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
