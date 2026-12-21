package dev.xgeneration.storm;

import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.DimensionSpecialEffects;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.material.FogType;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.HashMap;
import java.util.Map;

/** Client-only, camera-local visual envelope for server-accepted Storm casts. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class StormOvercastClient {
    private static final int HOLD_TIMEOUT_TICKS = 40; // Accepted hold snapshots arrive every 16 ticks.
    private static final int FROST_PULSE_TICKS = 12;
    private static final int LINGER_TICKS = 50;
    private static final int MAX_SLOTS = 256;
    private static final double VIEW_RANGE_SQR = 96 * 96;
    private static final long NONE = Long.MIN_VALUE;

    private record Source(int entityId, boolean left) {}

    private static final class Input {
        final AbstractClientPlayer caster;
        long heldUntil = NONE;
        long pulseUntil = NONE;

        Input(AbstractClientPlayer caster) {
            this.caster = caster;
        }

        boolean activeAt(long time) {
            return heldUntil > time || pulseUntil > time;
        }
    }

    private static final Map<Source, Input> ACTIVE = new HashMap<>();
    private static ClientLevel observedLevel;
    private static long lingerUntil = NONE;
    private static float previous, current;

    private StormOvercastClient() {}

    /** Called on the client thread by the dimension-validated server cast packet receiver. */
    public static void accept(int entityId, int phase) {
        if (entityId < 0 || phase < 0 || phase > 8) return;
        var mc = Minecraft.getInstance();
        var level = mc.level;
        syncLevel(level);
        if (level == null || mc.player == null) return;
        long now = level.getGameTime();
        var source = new Source(entityId, phase >= 4);
        boolean releasing = phase == 2 || phase == 3 || phase == 6 || phase == 7;
        if (releasing) {
            Input input = ACTIVE.get(source);
            if (input == null) return;
            input.heldUntil = NONE;
            if (!input.activeAt(now)) {
                ACTIVE.remove(source);
                if (ACTIVE.isEmpty()) lingerUntil = now + LINGER_TICKS;
            }
            return;
        }

        if (!(level.getEntity(entityId) instanceof AbstractClientPlayer caster) || !inRange(mc, caster)) return;
        Input input = ACTIVE.get(source);
        if (input == null || input.caster != caster) {
            if (ACTIVE.size() >= MAX_SLOTS && input == null) return;
            input = new Input(caster);
            ACTIVE.put(source, input);
        }
        if (phase == 8) input.pulseUntil = now + FROST_PULSE_TICKS;
        else input.heldUntil = now + HOLD_TIMEOUT_TICKS;
        // Re-entering during linger or fade uses the current blend; it never snaps clear.
        lingerUntil = NONE;
    }

    private static boolean inRange(Minecraft mc, AbstractClientPlayer caster) {
        return mc.player != null && caster.isAlive() && !caster.isRemoved()
                && caster.distanceToSqr(mc.player) <= VIEW_RANGE_SQR;
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        var mc = Minecraft.getInstance();
        var level = mc.level;
        syncLevel(level);
        if (level == null || mc.player == null || mc.isPaused()) return;
        long now = level.getGameTime();

        boolean hadCasts = !ACTIVE.isEmpty();
        ACTIVE.entrySet().removeIf(e -> {
            var input = e.getValue();
            return !input.activeAt(now) || !inRange(mc, input.caster)
                    || level.getEntity(e.getKey().entityId()) != input.caster;
        });
        if (hadCasts && ACTIVE.isEmpty()) lingerUntil = now + LINGER_TICKS;

        previous = current;
        if (!ACTIVE.isEmpty() || now < lingerUntil) current = Math.min(1f, current + 1f / 12f);
        else current = Math.max(0f, current - 1f / 8f);
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut ignored) {
        reset(null);
    }

    private static void syncLevel(ClientLevel level) {
        if (level != observedLevel) reset(level);
    }

    private static void reset(ClientLevel level) {
        observedLevel = level;
        ACTIVE.clear();
        lingerUntil = NONE;
        previous = 0;
        current = 0;
    }

    /** Normalized strength of the synthetic overcast; zero leaves vanilla rendering untouched. */
    public static float strength(float partialTicks) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.level != observedLevel || mc.player == null) return 0;
        float value = Math.max(StormRechargeCloud.cover(partialTicks),
                Mth.lerp(Mth.clamp(partialTicks, 0f, 1f), previous, current));
        value = Math.max(value, StormRollingCloudFx.Client.overcast(partialTicks));
        value = Math.max(value, StormReverseVortexFx.Client.overcast(partialTicks));
        value = Math.max(value, StormLevelTwoWeatherFx.Client.overcast(partialTicks));
        return value * value * (3f - 2f * value);
    }

    /** Stronger cloud-front shading only for an accepted local weather field, not for casts/effects. */
    public static float localStorm(float partialTicks) {
        if (!Float.isFinite(partialTicks)) return 0;
        var level=Minecraft.getInstance().level;
        if (level==null || !level.dimensionType().hasSkyLight()
                || level.effects().skyType()!=DimensionSpecialEffects.SkyType.NORMAL) return 0;
        float raw=Mth.clamp(StormLevelTwoWeatherFx.Client.overcast(Mth.clamp(partialTicks,0f,1f)),0f,1f);
        return raw*raw*(3f-2f*raw);
    }

    /** Used exclusively by the vanilla SKY draw; vanilla weather remains unchanged elsewhere. */
    public static float skyOnlyRainLevel(ClientLevel level,float partialTicks) {
        float original=level.getRainLevel(partialTicks);
        if (level!=Minecraft.getInstance().level) return original;
        return Math.max(original,.92f*localStorm(partialTicks));
    }

    @SubscribeEvent(priority=EventPriority.LOW)
    public static void localStormFog(ViewportEvent.ComputeFogColor event) {
        // Above the native cloud deck the still-bright vanilla biome haze made the local storm
        // look clear again. Tint the existing fog color, without changing any fog distance.
        if (event.getCamera().getFluidInCamera()!=FogType.NONE) return;
        if (event.getCamera().getEntity() instanceof LivingEntity viewer
                && (viewer.hasEffect(MobEffects.BLINDNESS) || viewer.hasEffect(MobEffects.DARKNESS))) return;
        float strength=localStorm((float)event.getPartialTick());
        if (strength<.002f) return;
        float light=event.getRed()*.2126f+event.getGreen()*.7152f+event.getBlue()*.0722f;
        float gray=Mth.clamp(light*.54f,0,1), mix=.62f*strength;
        event.setRed(Mth.lerp(mix,event.getRed(),gray*.96f));
        event.setGreen(Mth.lerp(mix,event.getGreen(),gray));
        event.setBlue(Mth.lerp(mix,event.getBlue(),gray*1.055f));
    }

    static boolean activeOrLingering() {
        var level = Minecraft.getInstance().level;
        return level != null && level == observedLevel && (!ACTIVE.isEmpty() || level.getGameTime() < lingerUntil);
    }

    static long lingerUntil() {
        return Minecraft.getInstance().level == observedLevel ? lingerUntil : NONE;
    }
}
