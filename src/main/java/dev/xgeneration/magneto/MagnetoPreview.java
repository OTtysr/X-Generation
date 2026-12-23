package dev.xgeneration.magneto;

import com.google.gson.JsonObject;
import dev.xgeneration.XGeneration;
import dev.xgeneration.xavier.XavierAbility;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;
import net.threetag.palladium.PalladiumConfig;
import net.threetag.palladium.condition.Condition;
import net.threetag.palladium.condition.ConditionSerializer;
import net.threetag.palladium.condition.CooldownType;
import net.threetag.palladium.condition.HeldCondition;
import net.threetag.palladium.power.IPowerHolder;
import net.threetag.palladium.power.Power;
import net.threetag.palladium.power.PowerManager;
import net.threetag.palladium.power.PowerUtil;
import net.threetag.palladium.power.ability.Ability;
import net.threetag.palladium.power.ability.AbilityConfiguration;
import net.threetag.palladium.power.ability.AbilityInstance;

/** Native Palladium bindings for the rewritten, command-only Magneto preview. */
public final class MagnetoPreview extends Ability {
    public static final ResourceLocation POWER_ID = XGeneration.id("magneto");
    public static final String INTERCEPT = "magnetic_intercept";
    public static final String GATHER = "magnetic_gather";
    public static final String STORM = "magnetic_storm";
    public static final String THRALL = "magnetic_thrall";
    private static final Map<ServerPlayer, Integer> LAST_FIRE_INPUT = new WeakHashMap<>();
    // A native slot press and a real vanilla crouch must both be present; client and stance packets may cross a tick.
    private record Intent(ResourceKey<Level> dim,int tick) {
        boolean current(ServerPlayer p,int grace){int age=p.tickCount-tick;return age>=0 && age<=grace && dim.equals(p.level().dimension());}
    }
    private static final Map<ServerPlayer,Intent> MODE_INTENT=new WeakHashMap<>(), INTERCEPT_EDGE=new WeakHashMap<>(), AWAIT_CROUCH=new WeakHashMap<>();
    private static final Map<ServerPlayer,ResourceKey<Level>> SELECTING_VOLLEY=new WeakHashMap<>();
    private static boolean modeHeld(ServerPlayer p){return p.level().dimension().equals(SELECTING_VOLLEY.get(p));}
    private static void clearMode(ServerPlayer p){MODE_INTENT.remove(p);INTERCEPT_EDGE.remove(p);AWAIT_CROUCH.remove(p);SELECTING_VOLLEY.remove(p);}
    private static final Map<ServerPlayer, Integer> LAST_CHARGE_PULSE = new WeakHashMap<>();
    private static final Map<ServerPlayer, Integer> LAST_GATHER_INPUT = new WeakHashMap<>();
    private static final Map<ServerPlayer, ResourceKey<Level>> SUSPENDED = new WeakHashMap<>();

    private static final DeferredRegister<Ability> ABILITIES =
        DeferredRegister.create(Ability.REGISTRY.getRegistryKey(), XGeneration.ID);
    private static final DeferredRegister<ConditionSerializer> CONDITIONS =
        DeferredRegister.create(ConditionSerializer.REGISTRY.getRegistryKey(), XGeneration.ID);
    private static final RegistryObject<ConditionSerializer> HOLD =
        CONDITIONS.register("magnetic_intercept_hold", HoldSerializer::new);
    private static final RegistryObject<ConditionSerializer> GATHER_HOLD =
        CONDITIONS.register("magnetic_gather_hold", GatherHoldSerializer::new);

    static {
        ABILITIES.register(INTERCEPT, MagnetoPreview::new);
        ABILITIES.register(GATHER, Gather::new);
        ABILITIES.register(STORM, Ability::new); // Legacy registry entry only; orbit belongs to skill one.
        // Preserve the saved registry ID, without re-enabling the old skills or packets.
        ABILITIES.register("magneto_power", Ability::new);
    }

    public static void register(IEventBus bus) {
        // Keep the old temporary entity ID for Forge registry snapshots and its existing renderer.
        // Do not register the retired six ability handlers or their input channel.
        MagnetoImpactAudio.register(bus);
        MagnetoProgression.register(bus);
        MagneticZone.register(bus);
        MagnetoMetal.register(bus);
        ABILITIES.register(bus);
        CONDITIONS.register(bus);
        MagnetoInterceptNet.register();
    }

    public static boolean hasMagneticPower(ServerPlayer player) {
        return player.isAlive() && !player.isRemoved() && !player.isSpectator()
            && !XavierAbility.restricted(player) && PowerUtil.hasPower(player, POWER_ID);
    }

    private static IPowerHolder getHolder(ServerPlayer player) {
        return PowerManager.getPowerHandler(player).map(handler -> handler.getPowerHolders().get(POWER_ID)).orElse(null);
    }

    private static boolean connected(ServerPlayer player) {
        return player.server.getPlayerList().getPlayer(player.getUUID()) == player;
    }

    private static boolean suspended(ServerPlayer player) {
        return player.level().dimension().equals(SUSPENDED.get(player));
    }

    static void suspendFromInput(ServerPlayer player) {
        if (!connected(player) || !hasMagneticPower(player)) return;
        var holder = getHolder(player);
        if (holder == null) return;
        var entry = holder.getAbilities().get(INTERCEPT);
        var gather = holder.getAbilities().get(GATHER);
        SUSPENDED.put(player, player.level().dimension());
        clearMode(player);
        MagnetoBlockControl.abortCharge(player);
        MagnetoBlockControl.clearPreview(player);
        if (entry != null && belongs(entry, holder)) {
            entry.keyPressed = false;
            MagneticIntercept.cancel(player);
            showCooldown(player, entry);
        }
        if (gather != null && isGather(gather, holder)) {
            gather.keyPressed = false;
            MagneticGather.cancel(player);
            showGatherCooldown(player, gather);
        }
    }

    static void resumeFromInput(ServerPlayer player) {
        if (connected(player) && hasMagneticPower(player) && player.containerMenu == player.inventoryMenu)
            SUSPENDED.remove(player);
    }

    private static boolean canSelectVolley(ServerPlayer p,AbilityInstance entry,IPowerHolder holder) {
        return connected(p) && holder!=null && entry!=null && usable(p,entry,holder) && entry.isUnlocked()
            && !PalladiumConfig.Server.isAbilityDisabled(entry.getReference()) && !suspended(p)
            && p.containerMenu==p.inventoryMenu && !MagnetoBlockControl.active(p) && !MagneticGather.active(p);
    }
    // Only an intent. A matching native Palladium press is still required; neither packet alone can switch.
    static void armVolleySelection(ServerPlayer p) {
        var h=getHolder(p); var e=h==null?null:h.getAbilities().get(INTERCEPT);
        if (!canSelectVolley(p,e,h) || modeHeld(p)) return;
        if (e.keyPressed) {
            var edge=INTERCEPT_EDGE.get(p);
            if (edge!=null && edge.current(p,1)) selectVolley(p);
        } else MODE_INTENT.put(p,new Intent(p.level().dimension(),p.tickCount));
    }
    private static void selectVolley(ServerPlayer p) {
        MODE_INTENT.remove(p); INTERCEPT_EDGE.remove(p);
        SELECTING_VOLLEY.put(p,p.level().dimension());
        AWAIT_CROUCH.put(p,new Intent(p.level().dimension(),p.tickCount));
        completeCrouchChord(p);
    }
    private static void completeCrouchChord(ServerPlayer p) {
        Intent pending=AWAIT_CROUCH.get(p);
        if (pending==null) return;
        if (!pending.current(p,4) || suspended(p) || p.containerMenu!=p.inventoryMenu || !hasMagneticPower(p)) {
            AWAIT_CROUCH.remove(p); return;
        }
        // Never synthesize vanilla stance packets. Give the genuine Shift edge time to reach this server.
        if (p.isShiftKeyDown()) { AWAIT_CROUCH.remove(p); MagneticIntercept.toggleVolleyMode(p); }
    }
    /** Server thread only; an input packet cannot start the magnetic hold. */
    public static boolean fireFromInput(ServerPlayer player) {
        return interceptInput(player,0);
    }

    static boolean retrieveFromInput(ServerPlayer player) {
        return interceptInput(player,1);
    }

    static boolean orbitFromInput(ServerPlayer p) {return interceptInput(p,2);}
    private static boolean interceptInput(ServerPlayer player,int action) {
        if (!hasMagneticPower(player) || !connected(player) || suspended(player) || modeHeld(player)
                || player.containerMenu != player.inventoryMenu) return false;
        var holder = getHolder(player);
        if (holder == null || holder.isInvalid()) return false;
        var entry = holder.getAbilities().get(INTERCEPT);
        if (entry == null || !belongs(entry, holder) || !entry.isUnlocked() || !entry.isEnabled()
                || !entry.keyPressed || PalladiumConfig.Server.isAbilityDisabled(entry.getReference())) return false;
        int now = player.tickCount;
        if (MagnetoBlockControl.active(player) || MagneticGather.active(player) || MagneticIntercept.remainingCooldown(player)>0
                || (action!=0 && MagnetoProgression.level(player)<2) || (action==2 && !player.isShiftKeyDown())
                || (action==1 && player.isShiftKeyDown() && MagnetoProgression.level(player)>=3)) return false;
        Integer previous = LAST_FIRE_INPUT.put(player, now);
        if (previous!=null && previous==now) return false;
        if (action==2 && MagnetoProgression.level(player)>=3) return MagneticIntercept.toggleOrbit(player);
        return action!=0 ? MagneticIntercept.retrieve(player) : MagneticIntercept.fireHeld(player);
    }

    /** Authenticated, rate-bounded and expected-form-specific. No packet can toggle twice to fire. */
    static boolean gatherActionFromInput(ServerPlayer player,int edge) {
        if(edge<0||edge>5||MagnetoBlockControl.active(player)||!connected(player)||suspended(player)||!gatherAvailable(player)
            ||isInterceptHeld(player)||MagneticGather.remainingCooldown(player)>0)return false;
        var holderNow=getHolder(player);
        var gather=holderNow==null?null:holderNow.getAbilities().get(GATHER);
        // A retained ball is used independently of extraction; a delayed input must not fire mid-hold.
        if(gather==null || gather.keyPressed)return false;
        boolean crouch=player.isShiftKeyDown();
        if(((edge==3||edge==4) && !crouch) || ((edge==2||edge==5) && crouch))return false;
        int now=player.tickCount;
        if(java.util.Objects.equals(LAST_GATHER_INPUT.put(player,now),now))return false;
        boolean accepted=switch(edge) {
            case 0 -> MagneticGather.useShield(player);
            case 1 -> MagneticGather.attackHeld(player,true); // fold shield back into a ball only
            case 2 -> MagneticGather.attackHeld(player,false); // independent press, ball only
            case 3 -> MagneticGather.toggleSpikes(player,false); // ball -> spikes, never fire
            case 4 -> MagneticGather.toggleSpikes(player,true); // spikes -> ball, never fire
            case 5 -> MagneticGather.fireSpikes(player);

            default -> false;
        };
        if(accepted && (edge==2 || edge==5)) {
            var holder=getHolder(player);
            var entry=holder==null?null:holder.getAbilities().get(GATHER);
            if(entry!=null)showGatherCooldown(player,entry);
        }
        return accepted;
    }

    /** The chord is a short lease, not a request to create mass. Stop always wins over throttling. */
    static boolean gatherChargeFromInput(ServerPlayer player,boolean down) {
        if(!connected(player))return false;
        if(!down) {
            LAST_CHARGE_PULSE.remove(player);
            return MagneticGather.setOrbGathering(player,false);
        }
        if(MagnetoBlockControl.active(player)||suspended(player)||!gatherAvailable(player)||isInterceptHeld(player)
                ||MagneticGather.remainingCooldown(player)>0)return false;
        var holder=getHolder(player);
        var nativeGather=holder==null?null:holder.getAbilities().get(GATHER);
        if(nativeGather==null || !nativeGather.keyPressed || !nativeGather.isEnabled())return false;
        int now=player.tickCount;
        if(java.util.Objects.equals(LAST_CHARGE_PULSE.put(player,now),now))return false;
        return MagneticGather.setOrbGathering(player,true);
    }

    public static boolean isInterceptHeld(ServerPlayer player) {
        if (modeHeld(player)) return false;
        var holder = getHolder(player);
        if (holder == null || holder.isInvalid() || suspended(player)) return false;
        var entry = holder.getAbilities().get(INTERCEPT);
        return entry != null && belongs(entry, holder) && entry.isUnlocked() && entry.isEnabled()
            && entry.keyPressed && MagneticIntercept.remainingCooldown(player) == 0;
    }

    private static boolean belongs(AbilityInstance entry, IPowerHolder holder) {
        return POWER_ID.equals(holder.getPower().getId()) && INTERCEPT.equals(entry.id);
    }

    private static boolean usable(ServerPlayer player, AbilityInstance entry, IPowerHolder holder) {
        return belongs(entry, holder) && !holder.isInvalid() && hasMagneticPower(player);
    }

    private static void showCooldown(ServerPlayer player, AbilityInstance entry) {
        int ticks = MagneticIntercept.remainingCooldown(player);
        if (ticks > 0 && entry.cooldown < ticks) entry.startCooldown(player, ticks);
    }

    @Override
    public void firstTick(LivingEntity entity, AbilityInstance entry, IPowerHolder holder, boolean enabled) {
        if (enabled && entity instanceof ServerPlayer player && belongs(entry, holder)) {
            if (modeHeld(player)) {completeCrouchChord(player);return;}
            if (usable(player, entry, holder) && !MagnetoBlockControl.active(player) && !MagneticGather.active(player)) {
                INTERCEPT_EDGE.remove(player); // Once a field exists, later modifiers cannot steal the hold.
                MagneticIntercept.begin(player);
            }
            else entry.keyPressed = false;
        }
    }

    @Override
    public void tick(LivingEntity entity, AbilityInstance entry, IPowerHolder holder, boolean enabled) {
        if (!enabled || !(entity instanceof ServerPlayer player) || !belongs(entry, holder)) return;
        if (modeHeld(player)) {completeCrouchChord(player);return;}
        if (usable(player, entry, holder)) {
            MagneticIntercept.tick(player);
            if (MagneticIntercept.remainingCooldown(player) > 0) {
                entry.keyPressed = false;
                showCooldown(player, entry);
            }
        } else {
            entry.keyPressed = false;
        }
    }

    @Override
    public void lastTick(LivingEntity entity, AbilityInstance entry, IPowerHolder holder, boolean enabled) {
        // Palladium also calls lastTick on removal/reload. Never throw on that path.
        if (enabled && entity instanceof ServerPlayer player && belongs(entry, holder)) {
            if (modeHeld(player)){clearMode(player); return;}
            MagneticIntercept.cancel(player);
            if (usable(player, entry, holder)) showCooldown(player, entry);
        }
    }

    private static final class Hold extends HeldCondition {
        private Hold() {
            super(0, AbilityConfiguration.KeyType.KEY_BIND, false);
        }

        @Override
        public CooldownType getCooldownType() {
            return CooldownType.STATIC;
        }

        @Override
        public void onKeyPressed(LivingEntity entity, AbilityInstance entry, Power power, IPowerHolder holder) {
            if (entity instanceof ServerPlayer player) {
                if (modeHeld(player)) return;
                if (!canSelectVolley(player,entry,holder)) return;
                if (!entry.keyPressed) {
                    var request=MODE_INTENT.remove(player);
                    if (request!=null && request.current(player,4)) {
                        selectVolley(player);
                        super.onKeyPressed(entity,entry,power,holder);
                        return;
                    }
                    INTERCEPT_EDGE.put(player,new Intent(player.level().dimension(),player.tickCount));
                }
                if (!usable(player, entry, holder) || suspended(player) || MagnetoBlockControl.active(player) || MagneticGather.active(player)
                        || player.containerMenu != player.inventoryMenu) return;
                if (MagneticIntercept.remainingCooldown(player) > 0) {
                    showCooldown(player, entry);
                    return;
                }
            }
            super.onKeyPressed(entity, entry, power, holder);
        }

        @Override
        public void onKeyReleased(LivingEntity entity, AbilityInstance entry, Power power, IPowerHolder holder) {
            boolean held = entry.keyPressed;
            super.onKeyReleased(entity, entry, power, holder);
            if (entity instanceof ServerPlayer p) {
                boolean selected=modeHeld(p); if(selected)completeCrouchChord(p); clearMode(p);
                if (selected) return; // No field or field cooldown for a mode-selection chord.
            }
            if (held && entry.isUnlocked() && entry.isEnabled() && entity instanceof ServerPlayer player
                    && usable(player, entry, holder)) {
                MagneticIntercept.cancel(player);
                showCooldown(player, entry);
            }
        }

        @Override
        public ConditionSerializer getSerializer() {
            return HOLD.get();
        }
    }

    private static boolean isGather(AbilityInstance entry, IPowerHolder holder) {
        return POWER_ID.equals(holder.getPower().getId()) && GATHER.equals(entry.id);
    }

    private static boolean canGather(ServerPlayer player, AbilityInstance entry, IPowerHolder holder) {
        return isGather(entry, holder) && hasMagneticPower(player) && !holder.isInvalid() && !suspended(player)
            && player.containerMenu == player.inventoryMenu;
    }

    /** Ability may be key-up/disabled-by-hold while a real ball or shield is retained. */
    static boolean gatherAvailable(ServerPlayer player) {
        var holder = getHolder(player);
        if (holder == null || holder.isInvalid() || !connected(player)) return false;
        var entry = holder.getAbilities().get(GATHER);
        return entry != null && entry.isUnlocked() && canGather(player,entry,holder)
            && !PalladiumConfig.Server.isAbilityDisabled(entry.getReference());
    }

    /** Power authority independent of whether an inventory/menu currently suspends controls. */
    static boolean controlUnlocked(ServerPlayer p){
        if(!connected(p)||!hasMagneticPower(p))return false;
        var h=getHolder(p);if(h==null || h.isInvalid())return false;
        var e=h.getAbilities().get(GATHER);return e!=null && isGather(e,h) && e.isUnlocked()
            && !PalladiumConfig.Server.isAbilityDisabled(e.getReference());
    }

    static boolean gatherHeld(ServerPlayer player) {
        var h=getHolder(player);
        var e=h==null?null:h.getAbilities().get(GATHER);
        // Native keyPressed is set before the first enabled tick; no C2S packet can set it here.
        return e!=null && isGather(e,h) && e.keyPressed && gatherAvailable(player);
    }

    private static void showGatherCooldown(ServerPlayer player, AbilityInstance entry) {
        int ticks = MagneticGather.remainingCooldown(player);
        if (ticks > 0 && entry.cooldown < ticks) entry.startCooldown(player, ticks);
    }

    public static final class Gather extends Ability {
        @Override
        public void firstTick(LivingEntity entity, AbilityInstance entry, IPowerHolder holder, boolean enabled) {
            if (!enabled || !(entity instanceof ServerPlayer player) || !isGather(entry, holder)) return;
            if (MagnetoBlockControl.active(player)) return;
            if (!canGather(player, entry, holder) || isInterceptHeld(player) || !MagneticGather.begin(player)) {
                entry.keyPressed = false;
                showGatherCooldown(player, entry);
            }
        }

        @Override
        public void tick(LivingEntity entity, AbilityInstance entry, IPowerHolder holder, boolean enabled) {
            if (!enabled || !(entity instanceof ServerPlayer player) || !isGather(entry, holder)) return;
            if (MagnetoBlockControl.active(player)) return;
            if (canGather(player, entry, holder) && MagneticGather.tick(player)) return;
            entry.keyPressed = false;
            MagneticGather.cancel(player);
            showGatherCooldown(player, entry);
        }

        @Override
        public void lastTick(LivingEntity entity, AbilityInstance entry, IPowerHolder holder, boolean enabled) {
            // A true key-up was already latched by GatherHold. Forced teardown still discards charge.
            if (enabled && entity instanceof ServerPlayer player && isGather(entry, holder)) {
                MagnetoBlockControl.clearPreview(player);
                if (!MagneticGather.retained(player) || !canGather(player,entry,holder) || !gatherAvailable(player))
                    MagneticGather.cancel(player);
                showGatherCooldown(player, entry);
            }
        }
    }

    private static final class GatherHold extends HeldCondition {
        private GatherHold() { super(0, AbilityConfiguration.KeyType.KEY_BIND, false); }

        @Override
        public CooldownType getCooldownType() { return CooldownType.STATIC; }

        @Override
        public void onKeyPressed(LivingEntity entity, AbilityInstance entry, Power power, IPowerHolder holder) {
            if (entity instanceof ServerPlayer player) {
                if (!canGather(player, entry, holder) || isInterceptHeld(player) || MagnetoBlockControl.active(player)) return;
                if (MagneticGather.remainingCooldown(player) > 0) {
                    showGatherCooldown(player, entry);
                    return;
                }
            }
            super.onKeyPressed(entity, entry, power, holder);
        }

        @Override
        public void onKeyReleased(LivingEntity entity, AbilityInstance entry, Power power, IPowerHolder holder) {
            boolean held = entry.keyPressed;
            super.onKeyReleased(entity, entry, power, holder);
            if (held && entity instanceof ServerPlayer player && isGather(entry, holder)) {
                MagnetoBlockControl.clearPreview(player);
                // isEnabled follows this held condition, so it can already be false on genuine key-up.
                if (entry.isUnlocked() && canGather(player, entry, holder)
                        && !PalladiumConfig.Server.isAbilityDisabled(entry.getReference()))
                    MagneticGather.release(player);
                else
                    MagneticGather.cancel(player);
                showGatherCooldown(player, entry);
            }
        }

        @Override
        public ConditionSerializer getSerializer() { return GATHER_HOLD.get(); }
    }

    private static final class GatherHoldSerializer extends HeldCondition.Serializer {
        @Override
        public Condition make(JsonObject json) { return new GatherHold(); }

        @Override
        public String getDocumentationDescription() {
            return "Hold slot two to bank magnetic energy. Hold Attack with slot two to feed material directly to a separate ball. Release Attack to bank again; release slot two to stop. Then Use opens the ball shield. Attack folds a shield first, crouch + Attack switches ball/spikes, and a fresh Attack while standing launches the held form.";
        }
    }

    private static final class HoldSerializer extends HeldCondition.Serializer {
        @Override
        public Condition make(JsonObject json) {
            return new Hold();
        }

        @Override
        public String getDocumentationDescription() {
            return "Hold the intercept slot: Attack fires held projectiles; at level two, Use recalls a lodged projectile. Releasing ends the field.";
        }
    }
}
