package dev.xgeneration.storm;

import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** View-only, local feedback for confirmed Storm actions. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class StormImpactFeedback {
    private static final double RADIUS = 14;
    private static Pulse pulse;
    private static ClientLevel handLevel;
    private static int handOwner=-1;
    private static long handTick=Long.MIN_VALUE;

    private enum Style {
        LIGHTNING(220_000_000L, 2.5, 1.19f, -.78f),
        SPARKING_STRIKE(245_000_000L, 2.4, 1.48f, -.96f),
        SPARKING_HAND(140_000_000L, 1.8, .41f, -.32f),
        SHOVE(165_000_000L, 2.0, .53f, -.37f),
        RECOIL(175_000_000L, 2.0, .57f, .55f),
        CLOUD_DRAW(180_000_000L, 1.9, 0f, .24f),
        CLOUD_OVERFLOW(215_000_000L, 2.1, 0f, .43f),
        CLOUD_BREAKTHROUGH(260_000_000L, 2.0, 0f, .91f);

        private final long duration;
        private final double oscillation;
        private final float roll, pitch;

        Style(long duration, double oscillation, float roll, float pitch) {
            this.duration = duration;
            this.oscillation = oscillation;
            this.roll = roll;
            this.pitch = pitch;
        }
    }

    private record Pulse(ClientLevel level, LocalPlayer player, long start, float gain, float side, Style style) {}

    private StormImpactFeedback() {}

    // The packet has already been validated and accepted on the client thread.
    static void lightningImpact(Vec3 impact, float strength) { lightningImpact(impact,strength,false); }

    static void lightningImpact(Vec3 impact,float strength,boolean sparking) {
        Minecraft mc = Minecraft.getInstance();
        if (!canPlay(mc) || !(strength > 0) || !Float.isFinite(strength)
                || mc.options.screenEffectScale().get() <= 0) return;

        Vec3 delta = impact.subtract(mc.player.getEyePosition());
        double distanceSquared = delta.lengthSqr();
        if (!Double.isFinite(distanceSquared) || distanceSquared >= RADIUS * RADIUS) return;

        double normalized = Math.sqrt(distanceSquared) / RADIUS;
        double fade = (1 - normalized) * (1 - normalized) * (1 + 2 * normalized);
        Vec3 view = mc.player.getLookAngle();
        float side = view.z * delta.x - view.x * delta.z < 0 ? -1 : 1;
        begin(mc,(float)fade*Math.min(1,strength),side,sparking?Style.SPARKING_STRIKE:Style.LIGHTNING);
    }

    // Direct accepted hits only, not airborne/wall outlets or every update of the held stream.
    static void sparkingHandImpact(int caster) {
        Minecraft mc=Minecraft.getInstance();
        if (!canPlay(mc) || mc.player.getId()!=caster || mc.options.screenEffectScale().get()<=0) return;
        long now=mc.level.getGameTime();
        if (handLevel==mc.level && handOwner==caster && now>=handTick && now-handTick<13) return;
        handLevel=mc.level;
        handOwner=caster;
        handTick=now;
        begin(mc,1f,mc.player.getMainArm()==HumanoidArm.RIGHT?1:-1,Style.SPARKING_HAND);
    }

    // Only the owner of an accepted gust or drill release feels the kick of casting it.
    static void windKick(int owner, float strength, boolean recoil) {
        Minecraft mc = Minecraft.getInstance();
        if (!canPlay(mc) || mc.player.getId() != owner || !(strength > 0) || !Float.isFinite(strength)
                || mc.options.screenEffectScale().get() <= 0) return;
        float side = mc.player.getMainArm() == HumanoidArm.RIGHT ? 1 : -1;
        begin(mc, Math.min(1, strength), recoil ? -side : side, recoil ? Style.RECOIL : Style.SHOVE);
    }

    // Confirmed absorption is a small pitch-only pulse. The one breakthrough interrupts but never stacks.
    static void cloudCharge(int owner, boolean overflow, boolean breakthrough) {
        Minecraft mc=Minecraft.getInstance();
        if (!canPlay(mc) || mc.player.getId()!=owner || mc.options.screenEffectScale().get()<=0) return;
        ParticleStatus detail=mc.options.particles().get();
        if (detail==ParticleStatus.MINIMAL) return;
        Style style=breakthrough ? Style.CLOUD_BREAKTHROUGH : overflow ? Style.CLOUD_OVERFLOW : Style.CLOUD_DRAW;
        begin(mc,detail==ParticleStatus.DECREASED ? .55f : 1f,1,style,breakthrough);
    }

    private static void begin(Minecraft mc, float gain, float side, Style style) {
        begin(mc,gain,side,style,false);
    }

    private static void begin(Minecraft mc, float gain, float side, Style style, boolean replace) {
        long now=System.nanoTime();
        // Several nearby strikes or a lightning + wind combination cannot stack or extend a pulse.
        if (replace || active(mc,now)==null) pulse=new Pulse(mc.level,mc.player,now,gain,side,style);
    }

    @SubscribeEvent
    public static void cameraAngles(ViewportEvent.ComputeCameraAngles event) {
        if (pulse == null) return;
        Minecraft mc = Minecraft.getInstance();
        long now = System.nanoTime();
        Pulse present = active(mc, now);
        if (present == null || event.getCamera().getEntity() != present.player()) return;
        double scale = Mth.clamp(mc.options.screenEffectScale().get(), 0, 1);
        if (scale <= 0) {
            pulse = null;
            return;
        }
        Style style = present.style();
        double age = (double) (now - present.start()) / style.duration;
        double decay = (1 - age) * (1 - age);
        float wave = (float) (Math.sin(age * Math.PI * style.oscillation) * decay * present.gain() * scale);
        event.setRoll(event.getRoll() + style.roll * wave * present.side());
        event.setPitch(event.getPitch() + style.pitch * wave);
    }

    @SubscribeEvent
    public static void clientTick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.END && pulse != null)
            active(Minecraft.getInstance(), System.nanoTime());
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut ignored) {
        pulse=null;
        handLevel=null;
        handOwner=-1;
        handTick=Long.MIN_VALUE;
    }

    private static Pulse active(Minecraft mc, long now) {
        if (pulse != null && (!canPlay(mc) || pulse.level() != mc.level || pulse.player() != mc.player
                || now - pulse.start() >= pulse.style().duration)) pulse = null;
        return pulse;
    }

    private static boolean canPlay(Minecraft mc) {
        return mc.level != null && mc.player != null && mc.player.isAlive() && !mc.player.isSpectator()
                && !mc.isPaused() && mc.screen == null && mc.getCameraEntity() == mc.player;
    }
}
