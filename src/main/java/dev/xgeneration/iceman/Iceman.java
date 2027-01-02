
package dev.xgeneration.iceman;

import dev.xgeneration.XGeneration;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.particles.ItemParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.vehicle.MinecartTNT;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.event.level.ExplosionEvent;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.ProjectileImpactEvent;
import net.minecraftforge.event.entity.living.LivingFallEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.threetag.palladium.power.IPowerHolder;
import net.threetag.palladium.power.PowerUtil;
import net.threetag.palladium.power.SuperpowerUtil;
import net.threetag.palladium.power.ability.Ability;
import net.threetag.palladium.power.ability.AbilityInstance;
import net.threetag.palladium.util.property.IntegerProperty;

public final class Iceman extends Ability {
    public static final ResourceLocation ID = XGeneration.id("iceman");
    public static final int MAX_COLD = 100, MASTER_COLD = 200, TRAIL_MASTERY = 12, WALL_COST = 12;
    public static final int ELITE_PROJECTILE_MASTERY=3, ELITE_SHELL_MASTERY=8;
    private static final double ELITE_FLIGHT_SCALE = 1.15;
    private static final int FLIGHT_HOLD_LEASE_TICKS = 12;
    public static final int PUNCH_IMPACT = 7, PUNCH_DURATION = 18;
    public static final int SURGE_IMPACT=7, SURGE_DURATION=16, SURGE_COST=30;
    public static final int SURGE_CHARGE_TICKS=60;
    private static final int SURGE_MIN_CHARGE=6, SURGE_COOLDOWN=160;
    private static final int SURGE_INPUT_LEASE=12, SURGE_SNEAK_GRACE=2;
    private static final String DATA = "xgeneration.iceman", COLD = "cold", STEPS = "trail_steps", BLOCKED = "wall_blocked";
    private static final String ELITE_SHOTS="mastery_iii_projectiles", ELITE_TARGETS="mastery_iii_shells";
    private static final String LEVEL_II_SHOT="level_ii_projectile";
    private static final IntegerProperty SLOT = (IntegerProperty)new IntegerProperty("slot").configurable("Iceman skill slot");
    private static final DeferredRegister<Ability> ABILITIES = DeferredRegister.create(Ability.REGISTRY.getRegistryKey(), XGeneration.ID);
    private static final DeferredRegister<MobEffect> EFFECTS = DeferredRegister.create(ForgeRegistries.MOB_EFFECTS, XGeneration.ID);
    private static final AttributeModifier SLIDE = new AttributeModifier(
        UUID.fromString("c6051f40-ef7d-47f8-88ef-7909aeb51189"), "Iceman ice glide", .36, AttributeModifier.Operation.MULTIPLY_TOTAL);
    private static final Map<ServerPlayer, State> ACTIVE = new WeakHashMap<>();
    private static final class State {
        boolean form, gliding, hadMayfly, hadFlying, spraying;
        long wallReady, formReady, flightRiseUntil, flightInputUntil = -1;
        long punchStart=-1, landedAt=-10;
        float landedDistance;
        Vec3 landedPos;
        boolean punchPending;
        long surgeReady, surgeStarted=-1, surgeLastChargeSync=-10;
        boolean surgeHeld;
        long surgeInputUntil=-1, surgePendingUntil=-1;
        long surgePunchStart=-1, surgeWaveStart=-1;
        int nextSurgeStep, surgePulseLimit, surgeReleaseCharge;
        boolean surgeEmitted;
        Vec3 surgeOrigin;
        IceTerrain.SurgeCast surgeCast;
        int upkeepTicks;
        Vec3 previous, flightPoint;
        ResourceLocation dimension;
        int lastStatus = -1;
    }
    private static final class IceBody extends MobEffect {
        IceBody() { super(MobEffectCategory.BENEFICIAL, 0x81d9f6); }
        @Override public boolean isDurationEffectTick(int duration, int amplifier) { return false; }
    }
    private static final net.minecraftforge.registries.RegistryObject<MobEffect> BODY = EFFECTS.register("ice_body", IceBody::new);

    public Iceman() { withProperty(SLOT, 0); }
    public static void init(IEventBus bus) {
        ABILITIES.register("iceman_power", Iceman::new);
        ABILITIES.register(bus);
        EFFECTS.register(bus);
        IceSurgeMastery.register(bus);
        var forge = MinecraftForge.EVENT_BUS;
        forge.addListener(Iceman::onPlayerTick);
        forge.addListener(Iceman::preventSurgeMelee);
        forge.addListener(Iceman::preventSurgeDigging);
        forge.addListener(EventPriority.LOWEST, IceBodyGuard::defend);
        IceFallCushion.register();
        forge.addListener(IceShatter::tick);
        forge.addListener(IceHumanFist::tick);
        forge.addListener(EventPriority.LOWEST, Iceman::onFall);
        forge.addListener(EventPriority.LOWEST, Iceman::death);
        forge.addListener(EventPriority.LOWEST, Iceman::projectile);
        forge.addListener(EventPriority.LOWEST, Iceman::shieldBlast);
        forge.addListener(Iceman::logout);
        forge.addListener(Iceman::login);
        forge.addListener(Iceman::respawn);
        forge.addListener(Iceman::cloneFist);
        forge.addListener(Iceman::changeDimension);
        forge.addListener(Iceman::trackForm);
        IceStatus.register();
    }
    public static boolean powered(Player player) {
        return PowerUtil.hasPower(player, ID) || SuperpowerUtil.getSuperpowerIds(player).contains(ID);
    }
    public static boolean iceForm(Player player) {
        return BODY.isPresent() && player.hasEffect(BODY.get());
    }
    public static int level(Player player) {
        if (player.level().isClientSide) return IceStatus.clientLevel();
        var data=get(player);
        if (data.getInt(STEPS)<TRAIL_MASTERY || !data.getBoolean(BLOCKED)) return 1;
        return evidenceCount(data,ELITE_SHOTS,ELITE_PROJECTILE_MASTERY)>=ELITE_PROJECTILE_MASTERY &&
                evidenceCount(data,ELITE_TARGETS,ELITE_SHELL_MASTERY)>=ELITE_SHELL_MASTERY ? 3 : 2;
    }

    public static int masteryTrailSteps(Player player) {
        return net.minecraft.util.Mth.clamp(get(player).getInt(STEPS),0,TRAIL_MASTERY);
    }
    public static boolean masteryWallBlocked(Player player) { return get(player).getBoolean(BLOCKED); }
    public static int eliteProjectileBlocks(Player player) {
        return evidenceCount(get(player),ELITE_SHOTS,ELITE_PROJECTILE_MASTERY);
    }
    public static int eliteFrozenTargets(Player player) {
        return evidenceCount(get(player),ELITE_TARGETS,ELITE_SHELL_MASTERY);
    }

    /**
     * Native mastery work, normalized to 100 XP per stage. Use the least complete
     * required objective, so finishing just one objective cannot unlock a tier.
     */
    public static int heroXp(ServerPlayer p) {
        if (level(p)==1) {
            return masteryWallBlocked(p) ? masteryTrailSteps(p)*100/TRAIL_MASTERY : 0;
        }
        return 100+Math.min(eliteProjectileBlocks(p)*100/ELITE_PROJECTILE_MASTERY,
            eliteFrozenTargets(p)*100/ELITE_SHELL_MASTERY);
    }

    /**
     * Apply administrator XP to the same persisted evidence read by the normal
     * level/skill gates. Round down towards the tier boundary: partial XP must
     * never satisfy a whole unfinished objective ahead of its threshold.
     */
    public static void setHeroXp(ServerPlayer p,int xp,boolean preserve) {
        xp = net.minecraft.util.Mth.clamp(xp,0,200);
        int oldLevel=level(p);
        var data=edit(p);

        int steps=Math.min(xp,100)*TRAIL_MASTERY/100;
        data.putInt(STEPS,preserve ? Math.max(masteryTrailSteps(p),steps) : steps);
        boolean blocked=xp>=100 || (preserve && masteryWallBlocked(p));
        data.putBoolean(BLOCKED,blocked);
        if (!blocked) data.remove(LEVEL_II_SHOT);

        int elite=Math.max(0,xp-100);
        creditEvidence(data,ELITE_SHOTS,elite*ELITE_PROJECTILE_MASTERY/100,preserve);
        creditEvidence(data,ELITE_TARGETS,elite*ELITE_SHELL_MASTERY/100,preserve);

        // A direct change does not trigger the training FX or refill cold.
        // Only revoke active state that would no longer be allowed.
        if (level(p)<oldLevel && data.contains(COLD)) setCold(p,data.getInt(COLD));
        if (powered(p)) {
            var s=state(p);
            if (level(p)<2 && (s.form || iceForm(p))) {
                IceCombat.forget(p);
                stopForm(p,s);
            }
            sync(p,s);
        }
    }

    private static final String XP_RECEIPT_PREFIX="xgeneration:hero_xp_credit/";

    private static void creditEvidence(CompoundTag data,String key,int target,boolean preserve) {
        var list=data.getList(key,Tag.TAG_STRING);
        if (!preserve) {
            while (list.size()>target) {
                // Retain real gameplay receipts in preference to command credits.
                int remove=list.size()-1;
                for (int i=list.size()-1;i>=0;i--) {
                    if (list.getString(i).startsWith(XP_RECEIPT_PREFIX)) {
                        remove=i;
                        break;
                    }
                }
                list.remove(remove);
            }
        }
        int index=0;
        while (list.size()<target) {
            // Credit entries are deliberately not entity UUIDs: a subsequent real
            // projectile or mob can never collide with an administrator receipt.
            var credit=StringTag.valueOf(XP_RECEIPT_PREFIX+(index++));
            if (!list.contains(credit)) list.add(credit);
        }
        if (list.isEmpty()) data.remove(key);
        else data.put(key,list);
    }

    private static int evidenceCount(CompoundTag data,String key,int cap) {
        return data.contains(key,Tag.TAG_LIST) ? Math.min(cap,data.getList(key,Tag.TAG_STRING).size()) : 0;
    }

    private static boolean addEvidence(CompoundTag data,String key,UUID id,int cap) {
        // Small capped lists persist across disconnect/death, so the same shot
        // bouncing twice or the same mob thawing twice does not count again.
        var list=data.getList(key,Tag.TAG_STRING);
        if (list.size()>=cap) return false;
        String unique=id.toString();
        for (int i=0;i<list.size();i++) if (unique.equals(list.getString(i))) return false;
        list.add(StringTag.valueOf(unique));
        data.put(key,list);
        return true;
    }

    private static boolean hostileMasteryTarget(ServerPlayer player,LivingEntity target) {
        return target instanceof Enemy && IceCombat.canDamage(player,target);
    }

    static void recordFocusedShell(ServerPlayer player,LivingEntity target) {
        // Caller is the real focused spray coat hook, not melee, cold exposure, or shatter.
        if (level(player)!=2 || !valid(player) || !iceForm(player) || !target.canFreeze() ||
                !hostileMasteryTarget(player,target)) return;
        if (addEvidence(edit(player),ELITE_TARGETS,target.getUUID(),ELITE_SHELL_MASTERY))
            syncEliteMastery(player);
    }

    private static void syncEliteMastery(ServerPlayer player) {
        if (level(player)==3) {
            sound(player,1.72f);
        }
        sync(player,state(player));
    }

    public static int maxCold(Player player) { return level(player) >= 2 ? MASTER_COLD : MAX_COLD; }
    public static int cold(Player player) {
        if (player.level().isClientSide) return IceStatus.clientCold();
        var data = get(player);
        int max = maxCold(player);
        return data.contains(COLD) ? net.minecraft.util.Mth.clamp(data.getInt(COLD), 0, max) : max;
    }
    private static CompoundTag get(Player player) {
        return player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG).getCompound(DATA);
    }
    private static CompoundTag edit(Player player) {
        var nbt = player.getPersistentData();
        if (!nbt.contains(Player.PERSISTED_NBT_TAG, 10)) nbt.put(Player.PERSISTED_NBT_TAG, new CompoundTag());
        var kept = nbt.getCompound(Player.PERSISTED_NBT_TAG);
        if (!kept.contains(DATA, 10)) kept.put(DATA, new CompoundTag());
        return kept.getCompound(DATA);
    }
    static CompoundTag guardData(ServerPlayer p) { return edit(p); }
    static CompoundTag guardRead(ServerPlayer p) { return get(p); }
    private static void setCold(Player player, int value) {
        edit(player).putInt(COLD, net.minecraft.util.Mth.clamp(value, 0, maxCold(player)));
    }
    private static boolean valid(ServerPlayer p) {
        return p.isAlive() && !p.isSpectator() && powered(p);
    }
    private static State state(ServerPlayer p) {
        return ACTIVE.computeIfAbsent(p, k -> {
            var s = new State();
            s.previous = p.position();
            s.dimension = p.level().dimension().location();
            return s;
        });
    }
    @Override public void firstTick(LivingEntity entity, AbilityInstance entry, IPowerHolder holder, boolean enabled) {
        if (!enabled || !(entity instanceof ServerPlayer p)) return;
        // The old slot 3 is intentionally inert. Surge has its own crouch/attack gesture.
        activate(p,entry.getProperty(SLOT));
    }

    public static boolean activate(ServerPlayer p, int slot) {
        if (!valid(p)) return false;
        var s = state(p);
        long time = p.level().getGameTime();
        int cold = cold(p);
        switch (slot) {
            case 1 -> {
                if (groundPunching(p) || p.isPassenger() || time < s.wallReady || cold < WALL_COST
                        || !canPunchGround(p)) return false;
                IceCombat.forget(p);
                s.spraying=false;
                s.punchStart=time;
                s.punchPending=true;
                s.wallReady=time+100;
                IceStatus.punch(p,time,false);
                sync(p,s);
                return true;
            }
            case 2 -> {
                if (s.form) {
                    stopForm(p,s);
                    s.formReady = time + 16;
                    IceAttackVisuals.skillCue(p,3);
                    sync(p,s);
                    return true;
                }
                if (level(p) < 2) return false;
                if (time < s.formReady || cold < 10) {
                    return false;
                }
                if (!p.addEffect(new MobEffectInstance(BODY.get(), 60, 0, false, false, false))) return false;
                // A real full-body transformation retires any human-only charge immediately.
                IceHumanFist.clear(p,true);
                s.form = true;
                IceBodyGuard.formStarted(p);
                setCold(p,cold-5);
                IceAttackVisuals.skillCue(p,1);
                IceStatus.bodyForm(p,BODY.get(),p.getEffect(BODY.get()),null);
                sync(p,s);
                return true;
            }
            default -> { return false; }
        }
    }
    /** Total cold remains at most the old thirty points, charged only for
     * successful progressive groups rather than one up-front payment. */
    private static int surgePulseCost(int step) {
        return SURGE_COST*(step+1)/IceTerrain.SURGE_PULSES - SURGE_COST*step/IceTerrain.SURGE_PULSES;
    }

    private static boolean surgeFormEligible(ServerPlayer p,State s) {
        return valid(p) && level(p)>=2 && s.form && iceForm(p);
    }

    private static boolean surgeGroundEligible(ServerPlayer p,State s) {
        return surgeFormEligible(p,s) && !s.gliding && canPunchGround(p);
    }

    private static boolean surgeInputEligible(ServerPlayer p,State s) {
        return surgeFormEligible(p,s) && s.dimension.equals(p.level().dimension().location())
                && !p.isRemoved() && !p.hasDisconnected()
                && !dev.xgeneration.storm.StormParalysis.active(p)
                && !dev.xgeneration.storm.StormChargeLock.active(p);
    }

    /** The combo sends edges plus a short lease, never a claimed charge or target. */
    static void surgeInput(ServerPlayer p,byte action) {
        if (action<IceStatus.SURGE_PRESS || action>IceStatus.SURGE_CANCEL || !valid(p)) return;
        State s=state(p);
        long now=p.level().getGameTime();
        if (action==IceStatus.SURGE_PRESS) {
            if (s.surgeHeld || !surgeInputEligible(p,s)) return;
            s.surgeHeld=true;
            s.surgeInputUntil=now+SURGE_INPUT_LEASE;
            if (p.isShiftKeyDown()) startSurge(p);
            else {
                // Input may precede vanilla's sneak command in the same frame.
                // Never start charging unless the server observes actual crouch.
                s.surgePendingUntil=now+SURGE_SNEAK_GRACE;
            }
            return;
        }
        if (!s.surgeHeld) return;
        if (action==IceStatus.SURGE_CANCEL || now>s.surgeInputUntil || !surgeInputEligible(p,s)) {
            cancelSurgeInput(p,s);
            return;
        }
        if (action==IceStatus.SURGE_KEEP) {
            if (s.surgePendingUntil<0 && !p.isShiftKeyDown()) {
                cancelSurgeInput(p,s);
                return;
            }
            s.surgeInputUntil=now+SURGE_INPUT_LEASE;
            return;
        }
        // Only explicit release while still sneaking can consume a real charge.
        // A pending, cancelled or expired press never releases even one wave.
        if (!p.isShiftKeyDown() || s.surgePendingUntil>=0) {
            cancelSurgeInput(p,s);
            return;
        }
        clearSurgeInput(s);
        releaseSurge(p,s,now);
    }

    private static void clearSurgeInput(State s) {
        s.surgeHeld=false;
        s.surgeInputUntil=s.surgePendingUntil=-1;
    }

    private static void cancelSurgeInput(ServerPlayer p,State s) {
        clearSurgeInput(s);
        // Input changes after release cannot cancel an already committed ground strike.
        if (s.surgeStarted>=0) stopSurge(p,s,true);
    }

    private static void tickSurgeInput(ServerPlayer p,State s,long now) {
        if (!s.surgeHeld) return;
        if (now>s.surgeInputUntil || !surgeInputEligible(p,s) || !surgeGroundEligible(p,s)) {
            cancelSurgeInput(p,s);
            return;
        }
        if (s.surgePendingUntil>=0) {
            if (now>s.surgePendingUntil) cancelSurgeInput(p,s);
            else if (p.isShiftKeyDown()) {
                s.surgePendingUntil=-1;
                startSurge(p);
            }
            return;
        }
        if (!p.isShiftKeyDown()) {
            cancelSurgeInput(p,s);
            return;
        }
        tickSurgeCharge(p,s,now);
    }

    private static boolean surgeReservesAttack(Player player) {
        if (!(player instanceof ServerPlayer p)) return false;
        State s=ACTIVE.get(p);
        return s!=null && s.surgeStarted>=0 && p.isShiftKeyDown();
    }

    private static void preventSurgeMelee(net.minecraftforge.event.entity.player.AttackEntityEvent event) {
        if (surgeReservesAttack(event.getEntity())) event.setCanceled(true);
    }

    private static void preventSurgeDigging(net.minecraftforge.event.entity.player.PlayerInteractEvent.LeftClickBlock event) {
        if (surgeReservesAttack(event.getEntity())) event.setCanceled(true);
    }

    private static void startSurge(ServerPlayer p) {
        if (!valid(p)) return;
        State s=state(p);
        long now=p.level().getGameTime();
        if (groundPunching(p) || s.surgePulseLimit>0) return;
        String reason=level(p)<2?"locked":!s.form||!iceForm(p)?"form":
                now<s.surgeReady?"cooldown":cold(p)<surgePulseCost(0)?"cold":null;
        if (reason!=null) {
            p.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                    "message.xgeneration.iceman.surge."+reason,Math.max(0,(s.surgeReady-now+19)/20)),true);
            return;
        }
        if (!surgeGroundEligible(p,s)) return;
        IceCombat.forget(p);
        s.spraying=false;
        s.surgeStarted=now;
        s.surgeLastChargeSync=now-3;
        tickSurgeCharge(p,s,now);
        sync(p,s);
    }

    private static void tickSurgeCharge(ServerPlayer p,State s,long now) {
        if (s.surgeStarted<0) return;
        long elapsed=now-s.surgeStarted;
        if (elapsed<0 || !surgeGroundEligible(p,s) || cold(p)<surgePulseCost(0)) {
            stopSurge(p,s,true);
            return;
        }
        // Hands build cold, but do not spend skill cold or create ground spikes.
        // Keep refreshing even at the cap; holding max never auto-releases.
        if (now-s.surgeLastChargeSync>=3) {
            s.surgeLastChargeSync=now;
            IceStatus.surgeCharge(p,(int)Math.min(SURGE_CHARGE_TICKS,elapsed));
        }
    }

    private static void releaseSurge(ServerPlayer p,State s,long now) {
        if (s.surgeStarted<0) return;
        long elapsed=now-s.surgeStarted;
        s.surgeStarted=-1;
        IceStatus.surgeCharge(p,-1); // Consume the only charge BEFORE validating the release.
        if (elapsed<SURGE_MIN_CHARGE || now<s.surgeReady || !surgeGroundEligible(p,s)
                || cold(p)<surgePulseCost(0)) return;

        int ticks=(int)Math.min(SURGE_CHARGE_TICKS,elapsed);
        // Charge scales the number of distinct rounds, independent of the
        // travel interval. Six ticks yields one round; three seconds yields all seven.
        s.surgePulseLimit=Math.min(IceTerrain.SURGE_PULSES,
                (ticks*IceTerrain.SURGE_PULSES+SURGE_CHARGE_TICKS-1)/SURGE_CHARGE_TICKS);
        s.surgeReleaseCharge=ticks;
        s.surgePunchStart=now;
        s.surgeWaveStart=-1;
        s.surgeOrigin=p.position(); // drift guard during wind-up only; impact captures the actual floor/aim
        s.surgeCast=null;
        s.nextSurgeStep=0;
        s.surgeEmitted=false;
        IceCombat.forget(p);
        s.spraying=false;
        IceStatus.punch(p,now,true);
        sync(p,s);
    }

    private static void tickReleasedSurge(ServerPlayer p,State s,long now) {
        if (s.surgePulseLimit<=0) return;
        if (!surgeFormEligible(p,s)) { stopSurge(p,s,true); return; }
        if (s.surgeCast==null) {
            // Wait until the charged fist actually reaches the floor. No
            // concurrent scheduled rows, and nothing from a canceled wind-up.
            if (now<s.surgePunchStart || !surgeGroundEligible(p,s) || s.surgeOrigin==null
                    || p.distanceToSqr(s.surgeOrigin)>2.25 || cold(p)<surgePulseCost(0)) {
                stopSurge(p,s,true);
                return;
            }
            if (now-s.surgePunchStart<SURGE_IMPACT) return;
            var cast=IceTerrain.beginSurge(p);
            if (cast==null) { stopSurge(p,s,true); return; }
            s.surgeCast=cast;
            s.surgeWaveStart=now;
            s.surgeOrigin=cast.origin;
            surgeStrikeFeedback(p,IceTerrain.surgeImpactPoint(p,cast),
                    s.surgeReleaseCharge/(float)SURGE_CHARGE_TICKS);
        }

        // The punch sends the wave into the ground. Its captured origin and
        // direction no longer follow subsequent walking/turning of the caster.
        long age=now-s.surgeWaveStart;
        if (age<0) { stopSurge(p,s,true); return; }
        int step=(int)(age/IceTerrain.SURGE_PULSE_TICKS);
        if (step>=s.surgePulseLimit) { finishSurgeWave(p,s); return; }
        if (step<s.nextSurgeStep) return;
        s.nextSurgeStep=step+1;
        int cost=surgePulseCost(step);
        if (cold(p)<cost) { finishSurgeWave(p,s); return; }
        // A lagging server must never catch up by spawning several groups at once.
        if (IceTerrain.surgePulse(p,s.surgeCast,step)) {
            setCold(p,cold(p)-cost);
            s.surgeEmitted=true;
            sync(p,s);
        }
        if (s.nextSurgeStep>=s.surgePulseLimit) finishSurgeWave(p,s);
    }

    private static void surgeStrikeFeedback(ServerPlayer p,Vec3 contact,float charge) {
        float strength=net.minecraft.util.Mth.clamp(charge,0,1);
        var impactPos=net.minecraft.core.BlockPos.containing(contact);
        // A low, weighty ground contact and a sharper ice fracture layer;
        // both scale with actual stored charge, not the number of visual spawns.
        p.level().playSound(null,impactPos,SoundEvents.IRON_GOLEM_STEP,
                SoundSource.PLAYERS,.78f+.62f*strength,.66f-.12f*strength);
        p.level().playSound(null,impactPos,SoundEvents.GENERIC_EXPLODE,
                SoundSource.PLAYERS,.34f+.48f*strength,.75f-.13f*strength);
        p.level().playSound(null,impactPos,SoundEvents.GLASS_BREAK,
                SoundSource.PLAYERS,.52f+.40f*strength,1.18f-.24f*strength);
        // Dedicated surge contact: local supported crack + camera kick. Actual
        // moving ice entities, not a fake whole-route splash, draw the wave.
        IceAttackVisuals.surgeImpact(p.serverLevel(),contact,p.getId(),1f+.65f*strength);
    }

    private static void finishSurgeWave(ServerPlayer p,State s) {
        if (s.surgePulseLimit<=0) return;
        // Any actual group pays the original eight-second cooldown; a blocked
        // contact cannot be spammed but also doesn't waste a full successful CD.
        s.surgeReady=p.level().getGameTime()+(s.surgeEmitted?SURGE_COOLDOWN:16);
        s.surgeCast=null;
        s.surgeOrigin=null;
        s.surgeWaveStart=-1;
        s.surgePulseLimit=0;
        s.surgeReleaseCharge=0;
        s.nextSurgeStep=0;
        s.surgeEmitted=false;
        // Leave the one ground-punch pose to finish recovering naturally.
    }

    private static void stopSurge(ServerPlayer p,State s,boolean notify) {
        boolean charging=s.surgeStarted>=0;
        boolean punching=s.surgePunchStart>=0
                && p.level().getGameTime()-s.surgePunchStart<SURGE_DURATION;
        clearSurgeInput(s);
        s.surgeStarted=-1;
        if (s.surgePulseLimit>0) finishSurgeWave(p,s);
        s.surgePunchStart=-1;
        if (notify && p.connection!=null) {
            if (charging) IceStatus.surgeCharge(p,-1);
            if (punching) IceStatus.cancelPunch(p);
        }
    }

    private static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer p)) return;
        var s = ACTIVE.get(p);
        if (!valid(p)) {
            if (s != null || iceForm(p)) forget(p,true);
            return;
        }
        if (s == null) s=state(p);
        long time = p.level().getGameTime();
        Vec3 pos = p.position(), previous = s.previous, delta = pos.subtract(previous);
        var dim = p.level().dimension().location();
        boolean moving = dim.equals(s.dimension) && delta.horizontalDistanceSqr() >= .0016 &&
            delta.horizontalDistanceSqr() <= 1.44 && !p.isPassenger() && !p.isFallFlying() && !p.getAbilities().flying;
        s.previous = pos;
        boolean sameDimension = dim.equals(s.dimension);
        s.dimension = dim;
        if (s.form) {
            if (!iceForm(p) || cold(p) <= 0) stopForm(p,s);
            else {
                if (time % 20 == 0) {
                    p.addEffect(new MobEffectInstance(BODY.get(),60,0,false,false,false));
                    IceStatus.bodyForm(p,BODY.get(),p.getEffect(BODY.get()),null);
                }
            }
        } else if (iceForm(p)) stopForm(p,s);
        IceBodyGuard.tick(p,s.form && iceForm(p));
        if (!sameDimension) cancelSurgeInput(p,s);
        else tickSurgeInput(p,s,time);
        if (s.gliding) {
            if (!canContinueFlight(p,s) || time > s.flightInputUntil) {
                stopFlight(p,s);
            } else {
                driveFlight(p,p.onGround() || p.isInWater() || time < s.flightRiseUntil);
                if (!p.getAbilities().flying) {
                    p.getAbilities().flying=true;
                    p.onUpdateAbilities();
                }
                IceStatus.channelGlide(p,true);
                if (time % 2 == 0 && !p.onGround()) {
                    IceTerrain.flight(p,s.flightPoint != null && s.flightPoint.distanceToSqr(pos) < 9 ? s.flightPoint : pos);
                    s.flightPoint = pos;
                }
                p.resetFallDistance();
            }
        }
        // One continuous meter clock: a single point per second while gliding,
        // or one per two seconds in idle ice form, rather than stacking both.
        if (s.form) {
            s.upkeepTicks += s.gliding ? 2 : 1;
            if (s.upkeepTicks >= 40) {
                s.upkeepTicks -= 40;
                setCold(p,cold(p)-1);
            }
        }
        tickLanding(p,s,time);
        boolean supported = !s.gliding && !p.getAbilities().flying && !p.isPassenger() &&
            IceTerrain.hold(p, s.form && iceForm(p));
        if (s.form && iceForm(p) && cold(p) > 0 && sameDimension && !s.gliding &&
                !p.getAbilities().flying && !p.isPassenger() && !p.isFallFlying() && !p.isShiftKeyDown()) {
            supported |= IceTerrain.trail(p,true,moving ? delta : Vec3.ZERO);
            supported |= IceTerrain.onTrail(p);
        }
        // First stage can still be mastered in survival without its former active trail key.
        if (moving && p.onGround() && level(p)==1 && naturalTrainingSurface(p)) {
            var data=edit(p);
            if (data.getInt(STEPS)<TRAIL_MASTERY) {
                data.putInt(STEPS,data.getInt(STEPS)+1);
                if (level(p)==2) mastered(p);
            }
        }
        tickPunch(p,s,time);
        tickReleasedSurge(p,s,time);
        boolean attacking = IceCombat.tick(p);
        s.spraying = attacking && iceForm(p) && cold(p) > 0;
        if (cold(p) <= 0) {
            if (s.form) stopForm(p,s);
        }
        // Recover 10 cold per second normally, or 5 before upkeep in ice form.
        if (!attacking && !groundPunching(p) && !s.gliding && cold(p) < maxCold(p) && time % 4 == 0) {
            setCold(p,cold(p)+(s.form ? 1 : 2));
        }
        boolean glide = s.form && supported && moving && !p.isShiftKeyDown();
        speed(p,glide);
        sync(p,s);
    }
    static boolean gliding(ServerPlayer p) {
        var s=ACTIVE.get(p);
        return s!=null && s.gliding;
    }

    static boolean groundPunching(ServerPlayer p) {
        var s=ACTIVE.get(p);
        long now=p.level().getGameTime();
        return s!=null && (s.surgeStarted>=0
                || (s.surgePunchStart>=0 && now-s.surgePunchStart<SURGE_DURATION)
                || (s.punchStart>=0 && now-s.punchStart<PUNCH_DURATION));
    }

    private static boolean naturalTrainingSurface(ServerPlayer p) {
        var floor=p.level().getBlockState(p.getOnPos());
        return floor.is(net.minecraft.tags.BlockTags.ICE) ||
            floor.is(net.minecraft.world.level.block.Blocks.SNOW) ||
            floor.is(net.minecraft.world.level.block.Blocks.SNOW_BLOCK);
    }

    private static void onFall(LivingFallEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p) || event.isCanceled() || !valid(p)) return;
        float distance=event.getDistance();
        var s=ACTIVE.get(p);
        if (s==null || !s.form || !iceForm(p) || s.gliding || !Float.isFinite(distance) ||
                distance<4 || p.getAbilities().flying || p.isFallFlying() || p.isPassenger() ||
                p.isInWater() || p.isInLava() || p.onClimbable()) return;
        long now=p.level().getGameTime();
        if (now<s.wallReady || cold(p)<WALL_COST) return;
        s.landedAt=now;
        s.landedPos=p.position();
        s.landedDistance=distance;
    }

    private static void tickLanding(ServerPlayer p, State s, long now) {
        if (s.landedPos==null) return;
        if (now-s.landedAt>2 || p.distanceToSqr(s.landedPos)>2.25 || !s.form || !iceForm(p)) {
            s.landedPos=null;
            return;
        }
        if (!canPunchGround(p)) return;
        float distance=s.landedDistance;
        s.landedPos=null;
        if (groundPunching(p) || s.gliding || now<s.wallReady || cold(p)<WALL_COST) return;
        float scale=1f+.65f*net.minecraft.util.Mth.clamp((distance-4f)/16f,0,1);
        if (!IceTerrain.spikeRing(p,true,p.position(),scale)) return;
        IceCombat.forget(p);
        s.spraying=false;
        s.wallReady=now+100;
        s.punchPending=false;
        s.punchStart=now-PUNCH_IMPACT;
        IceStatus.punch(p,s.punchStart,false);
        strikeFeedback(p,p.position(),true,scale,WALL_COST,p.position());
    }

    private static boolean canPunchGround(ServerPlayer p) {
        if (!p.onGround() || p.getAbilities().flying || p.isFallFlying() || p.isPassenger() ||
                p.isInWater() || p.isInLava() || p.isSleeping()) return false;
        var world=p.serverLevel();
        var supporting=net.minecraft.core.BlockPos.containing(p.getX(),p.getY()-.065,p.getZ());
        if (!world.hasChunkAt(supporting)) return false;
        var floor=world.getBlockState(supporting);
        return (floor.getFluidState().isEmpty() && !floor.getCollisionShape(world,supporting).isEmpty())
                || IceTerrain.groundedDryTrail(p);
    }

    private static void tickPunch(ServerPlayer p,State s,long now) {
        if (!s.punchPending) return;
        long age=now-s.punchStart;
        if (age<PUNCH_IMPACT) return;
        s.punchPending=false;
        int cold=cold(p);
        boolean advanced=s.form && iceForm(p);
        Vec3 center=p.position();
        if (cold<WALL_COST || !canPunchGround(p) || !IceTerrain.spikeRing(p,advanced,center)) {
            s.wallReady=now+16;
            return;
        }
        strikeFeedback(p,center,advanced,1,WALL_COST,center);
    }

    private static void strikeFeedback(ServerPlayer p,Vec3 center,boolean advanced,float scale,int cost,Vec3 end) {
        setCold(p,cold(p)-cost);
        p.level().playSound(null,p.blockPosition(),SoundEvents.IRON_GOLEM_STEP,SoundSource.PLAYERS,1.0f,.59f);
        p.level().playSound(null,p.blockPosition(),SoundEvents.GENERIC_EXPLODE,SoundSource.PLAYERS,.58f,.72f);
        sound(p,.90f);
        IceAttackVisuals.groundPunch(p.serverLevel(),center,advanced,p.getId(),scale,end);
    }

    static boolean useCombatCold(ServerPlayer p, int amount) {
        int remaining = cold(p);
        if (remaining < amount) {
            return false;
        }
        setCold(p, remaining - amount);
        return true;
    }

    private static void projectile(ProjectileImpactEvent event) {
        if (event.isCanceled() || event.getImpactResult()!=ProjectileImpactEvent.ImpactResult.DEFAULT ||
            !(event.getRayTraceResult() instanceof EntityHitResult hit) ||
            !(hit.getEntity() instanceof IceWallEntity wall) ||
            !(wall.level() instanceof ServerLevel level)) return;
        var projectile=event.getProjectile();
        if (!wall.canBeCollidedWith()) return;
        Vec3 contact=hit.getLocation();
        if (IceProjectilePins.vanillaArrow(projectile)) {
            AbstractArrow arrow=(AbstractArrow)projectile;
            if (IceProjectilePins.isPinned(arrow)) {
                event.setImpactResult(ProjectileImpactEvent.ImpactResult.SKIP_ENTITY);
                return;
            }
            // The vanilla Level overload reports an entity anchor rather than the
            // true ray point. Only a verified physical ice contact can pin an arrow.
            contact=IceProjectilePins.contact(arrow,wall);
            if (contact==null) {
                event.setImpactResult(ProjectileImpactEvent.ImpactResult.SKIP_ENTITY);
                return;
            }
            if (!IceProjectilePins.pin(arrow,wall,contact)) return;
            // SKIP_ENTITY avoids vanilla's rejected hurt() rebound. The existing
            // arrow tick hook re-parks after Forge finishes this capture tick.
            event.setImpactResult(ProjectileImpactEvent.ImpactResult.SKIP_ENTITY);
        }
        // Only forged round shields spend their existing durability; a pinned
        // arrow cannot repeat this impact or the distinct-projectile mastery credit.
        var source=projectile.getOwner();
        var owner=wall.ownerId();
        if (owner==null || (source!=null && owner.equals(source.getUUID()))) return;
        boolean blockedByIce=true;
        if (wall.roundShield() && projectile instanceof AbstractArrow)
            wall.damageRoundShield(2f);
        if (!(source instanceof LivingEntity shooter)) return;
        var player=level.getServer().getPlayerList().getPlayer(owner);
        if (player==null || player.serverLevel()!=level || !valid(player) ||
                player.distanceToSqr(contact)>144) return;
        int tier=level(player);
        UUID shot=projectile.getUUID();
        if (tier==1) {
            // The original Lv2 unlock criterion is deliberately unchanged.
            var data=edit(player);
            if (!data.getBoolean(BLOCKED)) data.putUUID(LEVEL_II_SHOT,shot);
            data.putBoolean(BLOCKED,true);
            if (level(player)==2) mastered(player);
            sync(player,state(player));
        } else if (tier==2 && blockedByIce && hostileMasteryTarget(player,shooter)) {
            var data=edit(player);
            if (data.hasUUID(LEVEL_II_SHOT) && shot.equals(data.getUUID(LEVEL_II_SHOT))) return;
            if (addEvidence(data,ELITE_SHOTS,shot,ELITE_PROJECTILE_MASTERY))
                syncEliteMastery(player);
        }
    }
    private static void shieldBlast(ExplosionEvent.Detonate event) {
        if (!(event.getLevel() instanceof ServerLevel world)) return;
        var direct=event.getExplosion().getDirectSourceEntity();
        if (!(direct instanceof PrimedTnt) && !(direct instanceof MinecartTNT)) return;
        Vec3 at=event.getExplosion().getPosition();
        var area=new AABB(at,at).inflate(6.5);
        for (IceWallEntity wall:world.getEntitiesOfClass(IceWallEntity.class,area,
                s->s.roundShield() && s.isAlive())) {
            Vec3 delta=at.subtract(wall.position()), normal=wall.shieldNormal();
            double axial=delta.dot(normal);
            double depth=Math.max(0,Math.abs(axial)-IceWallEntity.SHIELD_HALF_DEPTH);
            double inPlane=Math.sqrt(Math.max(0,delta.lengthSqr()-axial*axial));
            double edge=Math.max(0,inPlane-wall.shieldRadius());
            double distance=Math.hypot(depth,edge);
            if (distance>=6.5) continue;
            double pressure=30.0 * Math.min(1,Math.max(0,(6.5-distance)/3.1));
            float exposed=Explosion.getSeenPercent(at,wall);
            if (exposed>0 && pressure*exposed>=1)
                wall.damageRoundShield((float)(pressure*exposed));
        }
    }

    private static void mastered(ServerPlayer p) {
        setCold(p, MASTER_COLD);
        var world = p.serverLevel();
        var shards = new ItemParticleOption(ParticleTypes.ITEM, new ItemStack(Items.ICE));
        double yaw = p.getRandom().nextDouble() * Math.PI * 2;
        for (int i = 0; i < 24; i++) {
            double angle = yaw + i * 2.39996323;
            double side = Math.cos(angle), front = Math.sin(angle);
            double height = .26 + (i % 8) * .19;
            double radial = .14 + p.getRandom().nextDouble() * .20;
            world.sendParticles(shards, p.getX() + side * .24, p.getY() + height, p.getZ() + front * .24,
                0, side * radial, .06 + height * .10, front * radial, 1.0);
        }
        world.sendParticles(ParticleTypes.SNOWFLAKE, p.getX(), p.getY(0.55), p.getZ(),
            9, .32, .45, .32, .035);
        sound(p,1.8f);
    }
    private static void sound(ServerPlayer p,float pitch) {
        p.level().playSound(null,p.blockPosition(),SoundEvents.GLASS_PLACE,SoundSource.PLAYERS,.65f,pitch);
    }
    private static void sync(ServerPlayer p,State s) {
        if(p.connection==null)return;
        int level = level(p);
        int status = (level<<9) | (s.form?256:0) | (s.gliding?2048:0) | (s.spraying?4096:0) | cold(p)
            | IceStatus.packOwnerDetails(p,level,s.form);
        if (status!=s.lastStatus) {
            s.lastStatus=status;
            IceStatus.send(p,status);
        }
    }
    private static void speed(ServerPlayer p,boolean sliding) {
        var speed = p.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed==null) return;
        if (sliding && speed.getModifier(SLIDE.getId())==null) speed.addTransientModifier(SLIDE);
        else if (!sliding) speed.removeModifier(SLIDE.getId());
    }
    private static boolean canContinueFlight(ServerPlayer p, State s) {
        return s.form && iceForm(p) && level(p)>=2 && IceBodyGuard.complete(p) && cold(p)>0 &&
            !p.isPassenger() && !p.isSleeping() && !p.isFallFlying() && !p.isInLava() &&
            !groundPunching(p) && !IceCombat.formingWall(p);
    }

    /** This packet represents both space taps within one physical crouch hold. */
    static void startFlightGesture(ServerPlayer p) {
        if (!valid(p) || !p.isShiftKeyDown()) return;
        var s=ACTIVE.get(p);
        if (s==null || s.gliding || cold(p)<8 || !canContinueFlight(p,s)) return;
        long now=p.level().getGameTime();
        s.flightInputUntil=now+FLIGHT_HOLD_LEASE_TICKS;
        startPush(p,s,now);
        sync(p,s);
    }

    static void flightInput(ServerPlayer p, boolean held) {
        var s=ACTIVE.get(p);
        if (s==null || !s.gliding) return;
        long now=p.level().getGameTime();
        // Vanilla's fly-down input is suppressed during ice flight, so use the
        // physical crouch heartbeat. It can extend a live session, never start one.
        if (!held || now>s.flightInputUntil) {
            stopFlight(p,s);
            sync(p,s);
        } else {
            s.flightInputUntil=now+FLIGHT_HOLD_LEASE_TICKS;
        }
    }

    /** Propulsion along the complete look vector; no manual strafe, jump or fly-down. */
    public static void driveFlight(Player p, boolean lift) {
        // The local flight controller calls this too, using the already-synced mastery level.
        double scale=level(p)>=3 ? ELITE_FLIGHT_SCALE : 1.0;
        double speed=Math.min(.64*scale,Math.max(.31*scale,p.getDeltaMovement().length()+.107*scale));
        Vec3 thrust=Vec3.directionFromRotation(p.getXRot(),p.getYRot()).scale(speed);
        // Only a flat takeoff needs a short lift to clear the ground. Aiming down
        // never forces a climb, and vanilla collisions still clip thrust at surfaces.
        double takeoffLift=.24*scale;
        if (lift && thrust.y>=0 && thrust.y<takeoffLift) thrust=new Vec3(thrust.x,takeoffLift,thrust.z);
        p.setDeltaMovement(thrust);
    }

    private static void startPush(ServerPlayer p, State s, long time) {
        var abilities=p.getAbilities();
        s.hadMayfly=abilities.mayfly;
        s.hadFlying=abilities.flying;
        s.gliding=true;
        s.flightPoint=p.position();
        s.flightRiseUntil=time+(p.onGround()||p.isInWater()?4:0);
        abilities.mayfly=true;
        abilities.flying=true;
        p.onUpdateAbilities();
        IceAttackVisuals.skillCue(p,2);
    }

    private static void stopFlight(ServerPlayer p, State s) {
        s.flightInputUntil=-1;
        if (!s.gliding) return;
        s.gliding=false;
        s.flightPoint=null;
        IceStatus.channelGlide(p,false);
        if (!p.isSpectator()) {
            var abilities=p.getAbilities();
            abilities.mayfly=p.isCreative() || s.hadMayfly;
            abilities.flying=abilities.mayfly && s.hadFlying;
            p.onUpdateAbilities();
            Vec3 motion=p.getDeltaMovement();
            p.setDeltaMovement(motion.x*.14,Math.min(0,motion.y),motion.z*.14);
            if (p.connection!=null) p.connection.send(new ClientboundSetEntityMotionPacket(p));
        }
    }

    static void breakIceBody(ServerPlayer p) {
        var s=state(p);
        IceCombat.forget(p);
        stopForm(p,s);
        sync(p,s);
    }
    private static void stopForm(ServerPlayer p,State s) {
        boolean wasVisible=s.form || iceForm(p);
        if(wasVisible) IceHumanFist.clear(p,true);
        IceBodyGuard.setAnchored(p,false);
        stopSurge(p,s,true);
        stopFlight(p, s);
        s.spraying=false;
        s.form=false;
        if(iceForm(p))p.removeEffect(BODY.get());
        if(wasVisible) IceStatus.bodyForm(p,BODY.get(),null,null);
        speed(p,false);
    }
    private static void forget(ServerPlayer p,boolean notify) {
        IceHumanFist.clear(p,notify);
        IceBodyGuard.setAnchored(p,false);
        IceCombat.forget(p);
        State s = ACTIVE.remove(p);
        boolean wasVisible=(s!=null && s.form) || iceForm(p);
        if (s != null) {
            stopSurge(p,s,notify);
            stopFlight(p, s);
        }
        if (iceForm(p)) p.removeEffect(BODY.get());
        if(wasVisible) IceStatus.bodyForm(p,BODY.get(),null,null);
        speed(p,false);
        if (notify && p.connection!=null) IceStatus.send(p,0);
    }
    private static void trackForm(PlayerEvent.StartTracking event) {
        if (!(event.getEntity() instanceof ServerPlayer observer) || !(event.getTarget() instanceof ServerPlayer target)
                || observer==target || observer.connection==null || observer.serverLevel()!=target.serverLevel()) return;
        // A newly tracking client must see the very same live charge without
        // waiting for the periodic advertisement, and never replay formation FX.
        int fistTicks=IceHumanFist.remaining(target);
        if(fistTicks>0) IceStatus.fistTo(observer,target,fistTicks);
        State s=ACTIVE.get(target);
        // The vanilla spawn bundle precedes the tracking event. Send the real effect as-is,
        // not a new morph cue or an effect mutation that would reset body recovery.
        MobEffectInstance effect=s!=null && s.form && valid(target) ? target.getEffect(BODY.get()) : null;
        if (effect==null && s==null && !iceForm(target)) return;
        IceStatus.bodyForm(target,BODY.get(),effect,observer);
        if(effect!=null) IceStatus.bodyIntegrityFor(observer,target,IceBodyGuard.visualStage(target));
    }
    private static void death(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p)) return;
        IceHumanFist.clear(p,true);
        State s=ACTIVE.get(p);
        if (s!=null) stopSurge(p,s,true);
    }

    private static void cloneFist(PlayerEvent.Clone event){
        // Forge may replace a player with a new object reusing the same entity ID
        // before an end-of-tick cleanup. The new incarnation never inherits a fist.
        if(event.getOriginal() instanceof ServerPlayer original) IceHumanFist.clear(original,false);
    }

    private static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if(event.getEntity() instanceof ServerPlayer p){
            IceHumanFist.clear(p,false);
            if(ACTIVE.containsKey(p) || iceForm(p)) forget(p,false);
        }
    }
    private static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if(event.getEntity() instanceof ServerPlayer p){
            IceHumanFist.clear(p,true);
            if(ACTIVE.containsKey(p) || iceForm(p)) forget(p,true);
        }
    }
    private static void respawn(PlayerEvent.PlayerRespawnEvent event) {
        if(event.getEntity() instanceof ServerPlayer p){
            IceHumanFist.clear(p,true);
            if(ACTIVE.containsKey(p) || iceForm(p)) forget(p,true);
        }
    }
    private static void changeDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if(event.getEntity() instanceof ServerPlayer p){
            IceHumanFist.clear(p,true);
            if(ACTIVE.containsKey(p) || iceForm(p)) forget(p,true);
        }
    }
}
