package dev.xgeneration.beast;

import dev.xgeneration.XGeneration;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.threetag.palladium.power.IPowerHolder;
import net.threetag.palladium.power.PowerUtil;
import net.threetag.palladium.power.SuperpowerUtil;
import net.threetag.palladium.power.ability.Ability;
import net.threetag.palladium.power.ability.AbilityInstance;

public final class Beast extends Ability {
    public static final net.minecraft.resources.ResourceLocation ID = XGeneration.id("beast");
    private static final DeferredRegister<Ability> ABILITIES =
        DeferredRegister.create(Ability.REGISTRY.getRegistryKey(), XGeneration.ID);
    public static final net.minecraft.resources.ResourceLocation GRAY_ID=XGeneration.id("beast_gray");
    private static final Map<ServerPlayer, Leap> LEAPS = new WeakHashMap<>();
    private static final String READY = "xgeneration.beast.pounce_ready";
    private static final Map<ServerPlayer,PounceChain> CHAINS=new WeakHashMap<>();
    private static final int REPEAT_WINDOW=18, AIR_LIMIT=36;
    private static final float[] POUNCE_DAMAGE={14f,5f,3f};
    private static final double[] POUNCE_RANGE={1,.79,.68};
    private static final int[] POUNCE_COOLDOWN={16,30,50};
    private static final class PounceChain {
        final net.minecraft.server.level.ServerLevel level;
        int used;
        long readyAt,closeAt,abandonAt;
        Vec3 queued;
        PounceChain(ServerPlayer p){level=p.serverLevel();}
    }
    public static final float WIDTH = 1.05f, HEIGHT = 1.05f;
    private static final Map<Player, Boolean> SIZED_SERVER = new WeakHashMap<>();
    private static final Map<Player, Boolean> SIZED_CLIENT = new WeakHashMap<>();
    private static Map<Player,Boolean> sizes(Player p){return p.level().isClientSide?SIZED_CLIENT:SIZED_SERVER;}
    private record Trait(Attribute attribute, UUID id, double amount, AttributeModifier.Operation operation) {}
    private static final Trait[] TRAITS = {
        trait(Attributes.MAX_HEALTH, 1, 8, AttributeModifier.Operation.ADDITION),
        trait(Attributes.ATTACK_DAMAGE, 2, 2, AttributeModifier.Operation.ADDITION),
        trait(Attributes.MOVEMENT_SPEED, 3, .30, AttributeModifier.Operation.MULTIPLY_TOTAL),
        trait(Attributes.ATTACK_SPEED, 4, .15, AttributeModifier.Operation.MULTIPLY_TOTAL)
    };
    private static final class Leap {
        final long start;
        final Vec3 direction;
        final int stage;
        Vec3 last;
        Leap(ServerPlayer p,Vec3 direction,int stage){
            start=p.serverLevel().getGameTime();this.direction=direction;this.stage=stage;last=p.position();
        }
    }

    public static Vec3 launchVector(Vec3 view){
        Vec3 aim=view.normalize();
        // Mild lift near level aim; steep downward aim stays downward.
        double arc=.75*Math.max(0,1-Math.abs(aim.y)*1.72);
        return new Vec3(1.80*aim.x,1.54*aim.y+arc,1.80*aim.z);
    }

    private static Trait trait(Attribute a, int key, double amount, AttributeModifier.Operation op) {
        return new Trait(a, new UUID(0x27cead887b7c4400L, 0x997ff6a287bff000L | key), amount, op);
    }

    public static void init(IEventBus bus) {

        ABILITIES.register("beast_sweep", BeastSweep::new);
        ABILITIES.register(bus);
        BeastWallKick.register();
        BeastSweep.register();
        var forge = MinecraftForge.EVENT_BUS;
        forge.addListener(Beast::onPlayerTick);
        forge.addListener(Beast::onSize);
        forge.addListener(Beast::refreshSize);
        forge.addListener(Beast::jump);
        forge.addListener(Beast::hurt);
        forge.addListener(Beast::braceLanding);
    }

    public static boolean powered(Player p) {
        return blue(p)||gray(p);
    }

    public static boolean blue(Player p){
        return PowerUtil.hasPower(p,ID)||SuperpowerUtil.getSuperpowerIds(p).contains(ID);
    }
    public static boolean gray(Player p){
        return !blue(p)&&(PowerUtil.hasPower(p,GRAY_ID)||SuperpowerUtil.getSuperpowerIds(p).contains(GRAY_ID));
    }
    private static int pounceLimit(Player p){return gray(p)?1:POUNCE_DAMAGE.length;}

    public static boolean appearance(Player p) {
        return !p.isSpectator() && powered(p) && dev.xgeneration.colossus.Colossus.form(p, 1) <= 0;
    }

    private static void refreshSize(TickEvent.PlayerTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        var p = e.player;
        boolean sized = appearance(p);
        var sizes = sizes(p);
        if (sized == sizes.containsKey(p)) return;
        if (sized) sizes.put(p, Boolean.TRUE);
        else sizes.remove(p);
        p.refreshDimensions();
    }

    private static void onSize(net.minecraftforge.event.entity.EntityEvent.Size e) {
        if (e.getEntity() instanceof Player p && sizes(p).containsKey(p)) {
            e.setNewSize(e.getNewSize().scale(WIDTH, HEIGHT));
            e.setNewEyeHeight(e.getNewEyeHeight() * HEIGHT);
        }
    }

    public static boolean usesBareSlash(Player p){
        return p.isAlive()&&appearance(p)&&p.getMainHandItem().isEmpty()&&p.getOffhandItem().isEmpty()
            &&(!(p instanceof ServerPlayer server)||(!pouncing(server)&&!BeastSweep.active(server)));
    }

    public static boolean canUseWall(Player p){
        return p.isAlive()&&appearance(p)&&!BeastWallKick.releasing(p)
            &&(!(p instanceof ServerPlayer server)||(!pouncing(server)&&!BeastSweep.active(server)));
    }

    public static boolean canClimb(Player p){
        return !p.onGround()&&canUseWall(p)&&dev.xgeneration.feral.FeralClimb.contact(p)!=null;
    }

    private static boolean canPounce(ServerPlayer p){
        return p.isAlive()&&!p.isSpectator()&&powered(p)&&!p.isPassenger()&&!p.isSleeping()
            &&!p.isInWaterOrBubble()&&!p.isInLava()&&!p.getAbilities().flying
            &&p.getMainHandItem().isEmpty()&&p.getOffhandItem().isEmpty()
            &&!BeastSweep.active(p);
    }

    public static boolean pounce(ServerPlayer p) {
        if(!canPounce(p)||!p.isShiftKeyDown())return false;
        long now=p.serverLevel().getGameTime();
        var aim=p.getLookAngle().normalize();
        var chain=CHAINS.get(p);
        if(chain==null){
            if(!p.onGround()||now<p.getPersistentData().getLong(READY))return false;
            chain=new PounceChain(p);
            CHAINS.put(p,chain);
            startPounce(p,chain,aim);
            return true;
        }
        var current=LEAPS.get(p);
        int planned=current==null?chain.used:current.stage+1;
        if(chain.level!=p.serverLevel()||planned>=pounceLimit(p)||chain.queued!=null
            ||(chain.closeAt>0&&now>=chain.closeAt)||(chain.closeAt==0&&chain.abandonAt>0&&now>=chain.abandonAt))return false;
        if(!LEAPS.containsKey(p)&&p.onGround()&&now>=chain.readyAt)startPounce(p,chain,aim);
        else chain.queued=aim;
        return true;
    }

    private static void startPounce(ServerPlayer p,PounceChain chain,Vec3 aim){
        chain.queued=null;
        chain.closeAt=chain.abandonAt=0;
        int stage=chain.used;
        LEAPS.put(p,new Leap(p,aim,stage));
        // A stage is spent only at launch, not when buffering a click.
        BeastWallKick.pose(p,false,(float)aim.y);
    }

    private static void closeChain(ServerPlayer p,PounceChain chain){
        CHAINS.remove(p);
        if(chain.used>0)p.getPersistentData().putLong(READY,p.serverLevel().getGameTime()+(gray(p)?27:POUNCE_COOLDOWN[chain.used-1]));
    }

    static boolean pouncing(ServerPlayer p){return LEAPS.containsKey(p);}

    private static void jump(LivingEvent.LivingJumpEvent e) {
        if (e.getEntity() instanceof Player p && !p.isInWaterOrBubble() && !p.isInLava() && powered(p)) {
            p.setDeltaMovement(p.getDeltaMovement().add(0, .105, 0));
        }
    }

    private static void braceLanding(net.minecraftforge.event.entity.living.LivingFallEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || e.getDistance() < 5f || !p.isShiftKeyDown()
            || !p.isAlive() || p.isSpectator() || p.isPassenger() || p.getAbilities().flying
            || p.isInWaterOrBubble() || !powered(p)) return;
        e.setDamageMultiplier(e.getDamageMultiplier() * .30f);
        p.serverLevel().sendParticles(ParticleTypes.CLOUD,p.getX(),p.getY()+.12,p.getZ(),6,.23,.04,.23,.025);
        p.serverLevel().playSound(null,p,SoundEvents.PLAYER_SMALL_FALL,SoundSource.PLAYERS,.52f,.82f);
    }

    private static void hurt(LivingHurtEvent e) {
        if (e.getEntity() instanceof ServerPlayer p && powered(p) && e.getSource().is(DamageTypes.FALL)) {
            e.setAmount(e.getAmount() * .30f);
        }
    }

    private static void endPounce(ServerPlayer p,boolean hit){
        LEAPS.remove(p);
        BeastWallKick.finishPounce(p,hit);
        var chain=CHAINS.get(p);
        if(chain==null)return;
        if(chain.used>=pounceLimit(p)){closeChain(p,chain);return;}
        long now=p.serverLevel().getGameTime();
        chain.readyAt=now+(hit?10:4);
        chain.abandonAt=now+AIR_LIMIT;
        if(p.onGround())chain.closeAt=now+REPEAT_WINDOW;
    }

    private static void pounceImpact(ServerPlayer p,LivingEntity hit,Vec3 contact,Vec3 direction,int stage){
        endPounce(p,true);
        var w=p.serverLevel();
        Vec3 away=direction.multiply(1,0,1).normalize();
        if(away.lengthSqr()<.01)away=hit.position().subtract(p.position()).multiply(1,0,1).normalize();
        hit.knockback(.91*POUNCE_RANGE[stage],-away.x,-away.z);
        hit.hurtMarked=true;
        Vec3 travel=p.getDeltaMovement();
        p.setDeltaMovement(away.x*.22,net.minecraft.util.Mth.clamp(travel.y*.47,-.32,.32),away.z*.22);
        p.hurtMarked=true;
        w.sendParticles(ParticleTypes.CRIT,contact.x,contact.y,contact.z,15,.26,.28,.26,.16);
        w.sendParticles(ParticleTypes.CLOUD,contact.x,contact.y,contact.z,7,.15,.17,.15,.11);
        dev.xgeneration.feral.FeralClawVfx.beastSlash(p,
            p.getMainArm()==net.minecraft.world.entity.HumanoidArm.RIGHT,true,
            (float)p.position().distanceTo(hit.position()));
        w.playSound(null,hit,SoundEvents.PLAYER_ATTACK_CRIT,SoundSource.PLAYERS,1,.73f);
        w.playSound(null,hit,SoundEvents.RAVAGER_ATTACK,SoundSource.PLAYERS,.55f,1.21f);
        BeastWallKick.impact(p,148-stage*24);
    }

    private static void onPlayerTick(TickEvent.PlayerTickEvent e) {
        if (e.phase != TickEvent.Phase.END || !(e.player instanceof ServerPlayer p)) return;
        boolean active = p.isAlive() && !p.isSpectator() && powered(p);
        if (p.tickCount % 5 == 0) {
            for (Trait t : TRAITS) {
                var a = p.getAttribute(t.attribute);
                if (a == null) continue;
                double amount=gray(p)&&t.attribute==Attributes.MAX_HEALTH?6:gray(p)&&t.attribute==Attributes.MOVEMENT_SPEED?.22:t.amount;
                var before=a.getModifier(t.id);
                if(before!=null&&(!active||before.getAmount()!=amount))a.removeModifier(t.id);
                if(active&&a.getModifier(t.id)==null)
                    a.addTransientModifier(new AttributeModifier(t.id,"Beast physiology",amount,t.operation));
                if(t.attribute==Attributes.MAX_HEALTH&&p.getHealth()>p.getMaxHealth())p.setHealth(p.getMaxHealth());
            }
        }
        var chain=CHAINS.get(p);
        if(chain==null)return;
        Leap leap=LEAPS.get(p);
        long now=p.serverLevel().getGameTime();
        if(!active||chain.level!=p.serverLevel()||!canPounce(p)){
            if(leap!=null)endPounce(p,false);
            if(CHAINS.containsKey(p))closeChain(p,chain);
            return;
        }
        if(leap==null){
            if(p.onGround()&&chain.closeAt==0)chain.closeAt=now+REPEAT_WINDOW;
            if((chain.closeAt>0&&now>=chain.closeAt)||(chain.closeAt==0&&now>=chain.abandonAt)){
                closeChain(p,chain);return;
            }
            if(chain.queued!=null&&p.onGround()&&now>=chain.readyAt)startPounce(p,chain,chain.queued);
            return;
        }
        long age=now-leap.start;
        if(age>43){endPounce(p,false);return;}
        if(age<3)return;
        if(age==3){
            if(!p.onGround()){endPounce(p,false);if(CHAINS.containsKey(p))closeChain(p,chain);return;}
            leap.last=p.position();
            chain.used++;
            p.setDeltaMovement(launchVector(leap.direction).scale(gray(p)?.83:POUNCE_RANGE[leap.stage]));
            p.hurtMarked=true;
            p.serverLevel().sendParticles(ParticleTypes.CLOUD,p.getX(),p.getY()+.09,p.getZ(),7,.25,.06,.25,.045);
            p.serverLevel().playSound(null,p,SoundEvents.PLAYER_ATTACK_SWEEP,SoundSource.PLAYERS,.82f,.69f);
            return;
        }
        // Test the actual swept path after collision resolution. A fast pounce must not pass through mobs or walls.
        double chest=p.getBbHeight()*.50,w=p.getBbWidth()*.52+.19,h=p.getBbHeight()*.48;
        Vec3 from=leap.last.add(0,chest,0), to=p.position().add(0,chest,0);
        leap.last=p.position();
        if(to.distanceToSqr(from)<12){
            var contact=new net.minecraft.world.phys.AABB(from,to).inflate(w,h,w);
            record Contact(LivingEntity target,Vec3 position,double distance){}
            var contacts=new java.util.ArrayList<Contact>();
            for(var candidate:p.serverLevel().getEntitiesOfClass(LivingEntity.class,contact,t->BeastMeleeTarget.canHit(p,t))){
                if(to.distanceToSqr(from)<=.004&&candidate.position().subtract(p.position())
                    .multiply(1,0,1).dot(leap.direction)<-.05)continue;
                var box=candidate.getBoundingBox().inflate(w,h,w);
                var at=box.contains(from)?java.util.Optional.of(from):box.clip(from,to);
                at.ifPresent(point->contacts.add(new Contact(candidate,point,from.distanceToSqr(point))));
            }
            contacts.sort(java.util.Comparator.comparingDouble(Contact::distance));
            for(var hit:contacts)if(BeastHitFeel.skillHit(p,hit.target(),gray(p)?10f:POUNCE_DAMAGE[leap.stage])){
                pounceImpact(p,hit.target(),hit.position().lerp(hit.target().getBoundingBox().getCenter(),.48),leap.direction,leap.stage);
                return;
            }
        }
        if(age>5&&(p.onGround()||p.horizontalCollision))endPounce(p,false);
    }
}
