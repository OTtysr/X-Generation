package dev.xgeneration.captain;

import static dev.xgeneration.captain.Captain.*;
import static dev.xgeneration.captain.CaptainAction.*;
import static dev.xgeneration.captain.ShieldControl.*;
import static dev.xgeneration.r6.R6Bone.*;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.xgeneration.XGeneration;
import dev.xgeneration.r6.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.*;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.*;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.*;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class CaptainClient {
    private static final Minecraft MC = Minecraft.getInstance();
    private static final Map<Integer, View> views = new HashMap<>();
    private static int sent, heartbeat;

    private static final class View {
        Frame frame;
        long received, started;
        Vec3 previous;
        CaptainPose from;
        double transition, reach;

        CaptainPose sample(double now) {
            var pose = CaptainPose.sample(frame.action(), now - started);
            if (from != null && now - started < transition)
                pose = from.blend(pose, ease((now - started) / transition));
            if (frame.action() == FLIGHT && frame.returning())
                pose = pose.blend(CaptainPose.sample(CATCH, 0), reach);
            return pose;
        }

        void accept(Frame f, Player p, long now) {
            var old = frame == null ? READY : frame.action();
            if (old != f.action() || frame == null) {
                from = frame == null ? CaptainPose.sample(READY, now) : sample(now);
                started = now - f.age();
                transition = f.action().blendTicks;
            } else if (Math.abs(now - started - f.age()) > 2) {
                started = now - f.age();
            }
            previous = old == FLIGHT ? frame.point() : f.point();
            reach = f.returning() ? ease((5 - p.getEyePosition().distanceTo(f.point())) / 4) : 0;
            frame = f;
            received = now;
        }
    }

    static void receive(Frame f) {
        if (MC.level == null || !(MC.level.getEntity(f.id()) instanceof Player p)) return;
        views.computeIfAbsent(f.id(), id -> new View()).accept(f, p, MC.level.getGameTime());
    }

    private static CaptainPose poseFor(Player p, float partial) {
        var v = views.get(p.getId());
        double now = p.level().getGameTime() + (double) partial;
        return v == null ? CaptainPose.sample(READY, now) : v.sample(now);
    }

    @SubscribeEvent public static void unload(LevelEvent.Unload e) {
        if (e.getLevel().isClientSide()) {
            views.clear();
            skins.clear();
            sent = 0;
            ShieldRenderer.reset();
        }
    }

    private static void send(int keys) {
        NET.sendToServer(new Input(keys));
        sent = keys & (DOWN | BLOCK);
        heartbeat = 0;
    }

    @SubscribeEvent public static void click(InputEvent.InteractionKeyMappingTriggered e) {
        if (!active(MC.player) || (!e.isAttack() && !e.isUseItem())) return;
        e.setSwingHand(false);
        e.setCanceled(true);
        if (e.isAttack() && sent == 0) send(DOWN);
        if (e.isUseItem() && (sent & BLOCK) == 0) send(BLOCK);
    }

    @SubscribeEvent public static void input(TickEvent.ClientTickEvent e) {
        if (e.phase != TickEvent.Phase.END || MC.level == null) return;
        views.values().removeIf(v -> MC.level.getGameTime() - v.received > 12);
        if (!active(MC.player) || MC.screen != null || !MC.isWindowActive()) {
            if (sent != 0 && MC.player != null) send(CANCEL);
            return;
        }
        var o = MC.options;
        int keys = o.keyUse.isDown() ? BLOCK : o.keyAttack.isDown() ? DOWN : 0;
        if (sent != keys || (keys != 0 && ++heartbeat >= 4)) send(keys);
    }

    private static final Map<PlayerModel<?>, R6HingeRenderer.Pass> skins = new IdentityHashMap<>();

    public static boolean renderR15(PlayerModel<?> model, PoseStack stack, com.mojang.blaze3d.vertex.VertexConsumer sink,
                                    int light, int overlay, float red, float green, float blue, float alpha) {
        var pass = skins.get(model);
        if (pass == null) return false;
        pass.draw(stack, sink, light, overlay, red, green, blue, alpha);
        return true;
    }

    @SubscribeEvent public static void afterPlayer(RenderPlayerEvent.Post e) {
        skins.remove(e.getRenderer().getModel());
    }

    private static R6Transform pitch(double rotation) { return R6Transform.axisAngle(1,0,0,rotation); }

    private static R6Pose mirrorPose(R6Pose source) {
        var result = new EnumMap<R6Bone,R6Transform>(R6Bone.class);
        for (var bone : R6Bone.values()) {
            String id = bone.name();
            var other = id.startsWith("RIGHT_") ? R6Bone.valueOf("LEFT_"+id.substring(6))
                : id.startsWith("LEFT_") ? R6Bone.valueOf("RIGHT_"+id.substring(5)) : bone;
            result.put(other, mirror(source.get(bone)));
        }
        return new R6Pose(result);
    }

    // SDK R6RenderBridge rigid projection. The game still draws each of the
    // six vanilla cuboids, including its original UVs, outer layer and armor.
    private static void rigidPart(ModelPart part, ModelPart layer, R6Transform transform) {
        var bind = part.getInitialPose();
        double[] r = transform.eulerZYX();
        part.setPos(bind.x + (float)transform.tx(), bind.y + (float)transform.ty(), bind.z + (float)transform.tz());
        part.setRotation((float)r[0], (float)r[1], (float)r[2]);
        layer.setPos(part.x,part.y,part.z);
        layer.setRotation(part.xRot,part.yRot,part.zRot);
    }

    /** Project onto the vanilla parts so skin layers, armor and player renderers share the same pose. */
    public static Runnable pose(PlayerModel<?> m, Player p, float age, float walk, float amount) {
        if (!active(p) || p.isSleeping() || p.isFallFlying() || p.isVisuallySwimming()) return null;
        var pose = poseFor(p, age - (float)Math.floor(age));
        var parts = new ModelPart[]{m.head,m.hat,m.body,m.jacket,m.rightArm,m.rightSleeve,m.leftArm,m.leftSleeve,
            m.rightLeg,m.rightPants,m.leftLeg,m.leftPants};
        PartPose[] saved = new PartPose[parts.length];
        for (int i=0; i<parts.length; i++) saved[i] = parts[i].storePose();
        boolean left = p.getMainArm() == HumanoidArm.LEFT;
        R6Pose body = left ? mirrorPose(pose.body()) : pose.body();
        var look = R6Transform.axisAngle(0,1,0,m.head.yRot).compose(pitch(m.head.xRot));
        body = body.with(HEAD,body.get(HEAD).compose(look));
        if (p.isCrouching()) {
            body = body.with(ROOT, R6Transform.translation(0,3.2,0).compose(body.get(ROOT)));
        }
        if (!p.isPassenger() && pose.stride() > 0) {
            body = body.with(RIGHT_UPPER_LEG,body.get(RIGHT_UPPER_LEG).compose(pitch(m.rightLeg.xRot * pose.stride())))
                .with(LEFT_UPPER_LEG,body.get(LEFT_UPPER_LEG).compose(pitch(m.leftLeg.xRot * pose.stride())));
            var free = left ? RIGHT_UPPER_ARM : LEFT_UPPER_ARM;
            if (p.getOffhandItem().isEmpty())
                body = body.with(free,body.get(free).compose(pitch(Math.cos(walk*.6662)*amount*pose.stride()*(left ? -.55 : .55))));
        }
        if (rigid()) {
            var projected = R6Rig.projectRigid(body);
            rigidPart(m.head,m.hat,projected.get(HEAD));
            rigidPart(m.body,m.jacket,projected.get(TORSO));
            rigidPart(m.rightArm,m.rightSleeve,projected.get(RIGHT_UPPER_ARM));
            rigidPart(m.leftArm,m.leftSleeve,projected.get(LEFT_UPPER_ARM));
            rigidPart(m.rightLeg,m.rightPants,projected.get(RIGHT_UPPER_LEG));
            rigidPart(m.leftLeg,m.leftPants,projected.get(LEFT_UPPER_LEG));
            return () -> {
                for (int i=0; i<parts.length; i++) parts[i].loadPose(saved[i]);
            };
        }
        var pass = R6HingeRenderer.prepare(m,body,mode());
        if (pass == null) return null;
        skins.put(m,pass);
        pass.setLegacyAnchors(m);
        return () -> {
            skins.remove(m,pass);
            for (int i=0; i<parts.length; i++) parts[i].loadPose(saved[i]);
        };
    }

    static IClientItemExtensions extension() { return ShieldRenderer.extension(); }

    public static boolean held(Player player, HumanoidArm arm, PoseStack ps, MultiBufferSource buf, int light) {
        if (player.getMainArm() != arm || !active(player)) return false;
        var v = views.get(player.getId());
        if (v != null && v.frame.action() == FLIGHT) return true;
        if (player.isSleeping() || player.isFallFlying() || player.isVisuallySwimming()) return false;
        var pose = poseFor(player, MC.getFrameTime());
        boolean slim = player instanceof AbstractClientPlayer cp && "slim".equals(cp.getModelName());
        ShieldRenderer.held(ps, buf, light, pose, slim, arm == HumanoidArm.LEFT, player.isCrouching());
        return true;
    }

    @SubscribeEvent(priority=EventPriority.LOW)
    public static void hand(RenderHandEvent e) {
        var p = MC.player;
        if (!active(p) || MC.getCameraEntity() != p || e.getHand() != InteractionHand.MAIN_HAND ||
            !e.getItemStack().is(SHIELD.get()) || !MC.options.getCameraType().isFirstPerson()) return;
        e.setCanceled(true);
        var v = views.get(p.getId());
        ShieldRenderer.firstPerson(e, p, poseFor(p,e.getPartialTick()), v != null && v.frame.action() == FLIGHT);
    }

    @SubscribeEvent public static void world(RenderLevelStageEvent e) {
        if (e.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES || views.isEmpty() || MC.level==null) return;
        var ps = e.getPoseStack();
        var buf = MC.renderBuffers().bufferSource();
        Vec3 camera = e.getCamera().getPosition();
        float t = e.getPartialTick();
        boolean drawn = false;
        for (View v : views.values()) {
            Frame f = v.frame;
            if (!(MC.level.getEntity(f.id()) instanceof Player p) || !active(p)) continue;
            if (f.action() == AIM && p == MC.player && !MC.options.hideGui) {
                int number=0;
                for (int id : f.marks()) {
                    number++;
                    var target = MC.level.getEntity(id);
                    if (target == null) continue;
                    Vec3 at = target.getPosition(t).subtract(camera).add(0, target.getBbHeight()+.35, 0);
                    ps.pushPose();
                    ps.translate(at.x,at.y,at.z);
                    ps.mulPose(e.getCamera().rotation());
                    ps.scale(-.032f,-.032f,.032f);
                    MC.font.drawInBatch("["+number+"]",-7,0,0xffffce53,true,ps.last().pose(),buf,
                        Font.DisplayMode.NORMAL,0x880d203e,LightTexture.FULL_BRIGHT);
                    ps.popPose();
                    drawn = true;
                }
            }
            if (f.action()!=FLIGHT) continue;
            Vec3 pos = v.previous.lerp(f.point(),t);
            ShieldRenderer.world(ps, buf, p, pos, camera, t, v.reach, f.point().subtract(v.previous), MC.level.getGameTime() + t - v.started);
            drawn = true;
        }
        if (drawn) buf.endBatch();
    }
}
