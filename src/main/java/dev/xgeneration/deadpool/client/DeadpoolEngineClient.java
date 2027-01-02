package dev.xgeneration.deadpool.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.xgengine.ability.AbilityController;
import dev.xgengine.core.EngineId;
import dev.xgeneration.XGeneration;
import dev.xgeneration.deadpool.Deadpool;
import dev.xgeneration.deadpool.engine.DeadpoolEngineNet;
import dev.xgeneration.deadpool.engine.DeadpoolEnginePure;
import dev.xgeneration.deadpool.engine.DeadpoolKit;
import dev.xgeneration.r6.R6PoseMode;
import dev.xgeneration.r6.client.R6RenderBridge;
import dev.xgeneration.weapon.DeadpoolKatana;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.power.ability.AbilityUtil;
import org.lwjgl.glfw.GLFW;

/**
 * Client-side XG ModEngine 0.26.0 integration for Deadpool:
 * <ul>
 *   <li>Manages {@link R6RenderBridge#bindLocomotion} and {@link R6RenderBridge#bindAction}
 *       in {@link R6PoseMode#ADAPTIVE} for every tracked Deadpool player (local & remote);</li>
 *   <li>Drives {@link DeadpoolMotion} Motion Matching and action layering;</li>
 *   <li>Routes Combat Roll ({@code Left Alt}) and Sneak+RMB Katana Deflect intents to the server;</li>
 *   <li>Feeds {@link DeadpoolPhoton} and {@link DeadpoolMorpheHud} from authoritative server snapshots.</li>
 * </ul>
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class DeadpoolEngineClient {
    private static final class BoundActor {
        final AbstractClientPlayer player;
        final DeadpoolMotion motion;
        R6RenderBridge.Binding locoBinding;
        R6RenderBridge.Binding actionBinding;

        BoundActor(AbstractClientPlayer player) {
            this.player = player;
            this.motion = new DeadpoolMotion("slim".equals(player.getModelName()));
            this.locoBinding = R6RenderBridge.bindLocomotion(player, R6PoseMode.ADAPTIVE, motion::sampleLocomotion);
            this.actionBinding = R6RenderBridge.bindLayeredAction(player, R6PoseMode.ADAPTIVE, motion::sampleAction);
        }

        void close() {
            if (actionBinding != null) { actionBinding.close(); actionBinding = null; }
            if (locoBinding != null) { locoBinding.close(); locoBinding = null; }
            motion.clear();
        }
    }

    private static final Map<Integer, BoundActor> ACTORS = new HashMap<>();
    private static int localComboStage;
    private static boolean localDeflectActive;
    private static int localRollCooldown;
    private static int localActionIdx = -1;
    private static boolean wasRollAbilityHeld;

    private DeadpoolEngineClient() {}

    public static int localComboStage() { return localComboStage; }
    public static boolean localDeflectActive() { return localDeflectActive; }
    public static int localRollCooldown() { return localRollCooldown; }

    /** Returns true while Deadpool's 0.26.0 engine is driving an active action for this entity. */
    public static boolean hasActiveAction(int entityId) {
        BoundActor actor = ACTORS.get(entityId);
        return actor != null && actor.motion.hasActiveAction();
    }

    /** Returns true while the local Deadpool player is executing an authoritative katana combo/deflect/roll. */
    public static boolean isLocalEngineCombatActive() {
        return localActionIdx >= 0;
    }

    public static void acceptState(DeadpoolEngineNet.StatePacket pkt) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && mc.player.getId() == pkt.entityId()) {
            localActionIdx = pkt.actionIdx();
            localComboStage = pkt.comboStage();
            localDeflectActive = pkt.deflectActive();
            localRollCooldown = pkt.rollCooldownTicks();
        }
        if (mc.level == null) return;
        Entity ent = mc.level.getEntity(pkt.entityId());
        if (!(ent instanceof AbstractClientPlayer player) || !Deadpool.powered(player)) return;
        BoundActor actor = ensureBound(player);
        EngineId actionId = DeadpoolKit.actionByIndex(pkt.actionIdx());
        actor.motion.syncAction(actionId, pkt.actionTick(), pkt.actionDuration(), pkt.rollDir(), pkt.leftHanded());
    }

    public static void acceptFx(DeadpoolEngineNet.FxCuePacket pkt) {
        EngineId fxId = DeadpoolKit.fxByIndex(pkt.fxIdx());
        if (fxId == null) return;
        DeadpoolPhoton.trigger(pkt.entityId(), fxId, pkt.socket(), pkt.x(), pkt.y(), pkt.z());
    }

    private static BoundActor ensureBound(AbstractClientPlayer player) {
        BoundActor existing = ACTORS.get(player.getId());
        boolean slim = "slim".equals(player.getModelName());
        if (existing != null && existing.player == player && existing.motion.isSlim() == slim) {
            return existing;
        }
        if (existing != null) existing.close();
        BoundActor fresh = new BoundActor(player);
        ACTORS.put(player.getId(), fresh);
        return fresh;
    }

    private static void clearAll() {
        for (BoundActor a : ACTORS.values()) a.close();
        ACTORS.clear();
        DeadpoolPhoton.clear();
        localComboStage = 0;
        localDeflectActive = false;
        localRollCooldown = 0;
        localActionIdx = -1;
        wasRollAbilityHeld = false;
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            if (!ACTORS.isEmpty()) clearAll();
            return;
        }

        // 1. Bind & tick every loaded Deadpool player (local + remote viewers).
        for (AbstractClientPlayer p : mc.level.players()) {
            if (Deadpool.powered(p) && p.isAlive() && !p.isSpectator()) {
                ensureBound(p).motion.tick(p);
            }
        }
        Iterator<Map.Entry<Integer, BoundActor>> it = ACTORS.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, BoundActor> e = it.next();
            AbstractClientPlayer p = e.getValue().player;
            if (p.isRemoved() || p.level() != mc.level || !Deadpool.powered(p) || !p.isAlive() || p.isSpectator()) {
                e.getValue().close();
                it.remove();
            }
        }

        // 2. Step EngineFxGraph particle emitters.
        DeadpoolPhoton.tick(mc);

        // 3. Poll Deadpool 3rd Palladium skill (combat_roll) on rising edge with 8-way WASD direction.
        LocalPlayer local = mc.player;
        boolean canRoll = Deadpool.powered(local) && local.isAlive() && !local.isSpectator()
            && !DeadpoolClient.isLocalDowned() && mc.screen == null && mc.isWindowActive();
        boolean rollHeld = canRoll && AbilityUtil.isEnabled(local, Deadpool.ID, Deadpool.COMBAT_ROLL_ABILITY);
        if (rollHeld && !wasRollAbilityHeld) {
            int dir8 = DeadpoolEnginePure.quantizeRollDirection(local.input.forwardImpulse, local.input.leftImpulse);
            DeadpoolEngineNet.sendInput(DeadpoolKit.ABILITY_COMBAT_ROLL, AbilityController.Input.PRESS, dir8);
        }
        wasRollAbilityHeld = rollHeld;
        if (!Deadpool.powered(local)) {
            localComboStage = 0;
            localDeflectActive = false;
            localRollCooldown = 0;
            localActionIdx = -1;
        }
    }

    /** Sneak + Right-Click while holding katanas triggers authoritative Katana Deflect Guard. */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onMouseDeflect(InputEvent.MouseButton.Pre event) {
        if (event.getAction() != GLFW.GLFW_PRESS) return;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.screen != null || !mc.isWindowActive()) return;
        if (!Deadpool.powered(player) || DeadpoolClient.isLocalDowned()) return;
        if (!player.isShiftKeyDown() || !DeadpoolKatana.isHoldingAny(player)) return;

        var useKey = mc.options.keyUse.getKey();
        if (useKey.getType() == InputConstants.Type.MOUSE && event.getButton() == useKey.getValue()) {
            DeadpoolEngineNet.sendInput(DeadpoolKit.ABILITY_KATANA_DEFLECT, AbilityController.Input.PRESS);
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        clearAll();
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        clearAll();
    }
}
