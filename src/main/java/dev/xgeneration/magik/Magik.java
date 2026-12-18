package dev.xgeneration.magik;

import dev.xgeneration.XGeneration;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.*;
import com.google.common.collect.ImmutableMultimap;
import com.google.common.collect.Multimap;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Vex;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityTeleportEvent;
import net.minecraftforge.event.entity.living.*;
import net.minecraftforge.event.entity.player.*;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.*;
import net.threetag.palladium.power.IPowerHolder;
import net.threetag.palladium.power.SuperpowerUtil;
import net.threetag.palladium.power.ability.Ability;
import net.threetag.palladium.power.ability.AbilityInstance;
import net.threetag.palladium.util.property.IntegerProperty;

import java.util.*;

@Mod.EventBusSubscriber(modid=XGeneration.ID)
public final class Magik {
    public static final ResourceLocation ID=XGeneration.id("magik");
    public static final int MAX_CHARGE=50, PORTAL_DURATION=80, FORM_DURATION=240;
    static final int PORTAL_CD=180, DEMON_CD=240, FORM_CD=900;
    static final int LEFT=0, CHARGE=1, RELEASE=2, ABORT=3, STOP_LEFT=4;
    private static final int ECHO_MEMORY=160, ECHO_DELAY=10, ECHO_COOLDOWN=100, ECHO_SLOW_TICKS=30;
    private static final float ECHO_SCALE=1.15f;
    private static final String OWNER="MagikConjurer";
    private static final UUID BRACER=UUID.fromString("4ee81895-4be3-4618-a44a-f5c7488b7da7");
    private static final ResourceKey<DamageType> CUT=ResourceKey.create(Registries.DAMAGE_TYPE,XGeneration.id("magik_cut"));
    private static final ResourceKey<DamageType> SOUL=ResourceKey.create(Registries.DAMAGE_TYPE,XGeneration.id("magik_soul_damage"));
    private static final DeferredRegister<Item> ITEMS=DeferredRegister.create(ForgeRegistries.ITEMS,XGeneration.ID);
    private static final DeferredRegister<MobEffect> EFFECTS=DeferredRegister.create(ForgeRegistries.MOB_EFFECTS,XGeneration.ID);
    private static final DeferredRegister<EntityType<?>> ENTITIES=DeferredRegister.create(ForgeRegistries.ENTITY_TYPES,XGeneration.ID);
    private static final DeferredRegister<Ability> ABILITIES=DeferredRegister.create(Ability.REGISTRY.getRegistryKey(),XGeneration.ID);
    public static final RegistryObject<Item> GREAT=ITEMS.register("magik_greatsword",()->new MagikSwordItem(12.0,-2.9));
    public static final RegistryObject<Item> LONG=ITEMS.register("magik_longsword",()->new MagikSwordItem(4.0,-1.8));
    public static final RegistryObject<MobEffect> FORM=EFFECTS.register("darkchylde",()->new Marker(MobEffectCategory.BENEFICIAL,0xca3d84));
    public static final RegistryObject<MobEffect> GRIPPED=EFFECTS.register("limbo_grip",()->new Marker(MobEffectCategory.HARMFUL,0x8a309b)
        .addAttributeModifier(Attributes.MOVEMENT_SPEED,"70293282-5499-457f-956e-4c571bf11d6c",-1,net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.MULTIPLY_TOTAL));
    public static final RegistryObject<EntityType<Demon>> DEMON=ENTITIES.register("limbo_demon",()->EntityType.Builder.<Demon>of(Demon::new,MobCategory.MISC)
        .sized(.45f,1.1f).fireImmune().noSave().noSummon().clientTrackingRange(8).updateInterval(1).build("limbo_demon"));
    private static final Map<UUID,State> STATES=new HashMap<>();
    private static final Map<UUID,Grip> GRIPS=new HashMap<>();
    private Magik(){}
    public static void init(IEventBus bus){
        ITEMS.register(bus); EFFECTS.register(bus); ENTITIES.register(bus);
        ABILITIES.register("magik_action",Action::new); ABILITIES.register(bus);
        bus.addListener(Magik::attributes);
        MagikNet.register();
    }
    private static void attributes(net.minecraftforge.event.entity.EntityAttributeCreationEvent e){
        e.put(DEMON.get(),Vex.createAttributes().build());
    }
    public static boolean powered(Player p){return p!=null&&SuperpowerUtil.getSuperpowerIds(p).contains(ID);}
    public static boolean darkchylde(LivingEntity e){return e!=null&&e.hasEffect(FORM.get());}
    public static boolean gripped(LivingEntity e){return e!=null&&e.hasEffect(GRIPPED.get());}
    public static int sword(ItemStack s){return s.is(GREAT.get())?1:s.is(LONG.get())?2:0;}
    private static boolean betterCombat(){return net.minecraftforge.fml.ModList.get().isLoaded("bettercombat");}
    static final class MagikSwordItem extends Item {
        private final Multimap<Attribute,AttributeModifier> attrs;
        MagikSwordItem(double bonusDamage,double speedOffset){
            super(new Item.Properties().stacksTo(1).rarity(Rarity.EPIC).fireResistant());
            ImmutableMultimap.Builder<Attribute,AttributeModifier> b=ImmutableMultimap.builder();
            b.put(Attributes.ATTACK_DAMAGE,new AttributeModifier(BASE_ATTACK_DAMAGE_UUID,"Magik sword damage",bonusDamage,AttributeModifier.Operation.ADDITION));
            b.put(Attributes.ATTACK_SPEED,new AttributeModifier(BASE_ATTACK_SPEED_UUID,"Magik sword speed",speedOffset,AttributeModifier.Operation.ADDITION));
            this.attrs=b.build();
        }
        @Override public Multimap<Attribute,AttributeModifier> getDefaultAttributeModifiers(EquipmentSlot slot){
            return slot==EquipmentSlot.MAINHAND?attrs:super.getDefaultAttributeModifiers(slot);
        }
    }
    static final class Marker extends MobEffect{Marker(MobEffectCategory category,int color){super(category,color);}}
    public static final class Demon extends Vex {
        private static final net.minecraft.network.syncher.EntityDataAccessor<Integer> ANIMATION=
            net.minecraft.network.syncher.SynchedEntityData.defineId(Demon.class,net.minecraft.network.syncher.EntityDataSerializers.INT);
        @Override protected void defineSynchedData(){super.defineSynchedData();entityData.define(ANIMATION,0);}
        public int animationState(){return entityData.get(ANIMATION);}
        void animation(int value){if(animationState()!=value)entityData.set(ANIMATION,value);}
        Demon(EntityType<? extends Vex> type,Level l){super(type,l);setNoAi(true);setInvulnerable(true);setNoGravity(true);noPhysics=true;}
        @Override protected boolean shouldDespawnInPeaceful(){return false;}
        @Override public void checkDespawn(){}
        @Override public boolean removeWhenFarAway(double dist){return false;}
        @Override public boolean isPushable(){return false;}
        @Override public boolean canBeLeashed(Player p){return false;}
        @Override public boolean isPickable(){return false;}
        @Override public boolean isAttackable(){return false;}
    }
    static final class Action extends Ability{
        static final IntegerProperty SLOT=(IntegerProperty)new IntegerProperty("slot").configurable("Magik action slot.");
        Action(){withProperty(SLOT,0);}
        @Override public void firstTick(LivingEntity actor,AbilityInstance entry,IPowerHolder holder,boolean enabled){
            if(enabled&&actor instanceof ServerPlayer p) cast(p,entry.getProperty(SLOT));
        }
    }
    static final class State {
        ResourceKey<Level> dim;
        long portalReady,demonReady,formReady,formEnd,nextSwing,press=-1,chargePulse,leftUntil,strikeReady;
        long lastHit,summonUntil,pendingHit,nextPulse;
        int pendingKind,cutOrder,greatOrder,pendingVariant;
        long echoReady;
        EchoStrike echoMemory;
        PendingEcho echo;
        long feedbackAt=Long.MIN_VALUE;
        float bonus,lastAbsorb;
        int mode,cursor;
        Portal portal;
        Dash dash;
        final List<Wave> waves=new ArrayList<>();
        Spirit spirit,trap;
    }
    record EchoStrike(ResourceKey<Level> dimension, Vec3 origin, Vec3 eye, Vec3 forward,
                      AABB playerBounds, double range, float damage, int style, boolean dark, long struck) {}
    record PendingEcho(EchoStrike strike,long releaseAt) {}
    record Portal(Vec3 a,Vec3 b,Vec3 axis,long expires,long lock){}
    static final class Dash {
        final LivingEntity target; final int total; final ServerLevel level;
        int done; long next;
        Dash(LivingEntity target,int total,ServerLevel level,long now){this.target=target;this.total=total;this.level=level;this.next=now+1;}
    }
    static final class Wave {
        Vec3 tip; final Vec3 dir; final float damage; final double width;
        double left; int hits; final Set<UUID> seen=new HashSet<>();
        Wave(Vec3 at,Vec3 dir,double range,float damage,int hits,double width){
            tip=at; this.dir=dir; left=range; this.damage=damage; this.hits=hits;this.width=width;
        }
    }
    static final class Spirit {
        final Demon body; final long end; LivingEntity target,pendingTarget; long attackAt,grabAt;
        Spirit(Demon body,long end){this.body=body;this.end=end;}
    }
    record Grip(ServerPlayer owner, LivingEntity victim, Vec3 anchor, long end){}
    static State state(ServerPlayer p){return STATES.computeIfAbsent(p.getUUID(),id->{var s=new State();s.dim=p.level().dimension();return s;});}
    static int slashes(int ticks){return 9+Mth.clamp(ticks,0,MAX_CHARGE)/2;}
    static long now(ServerPlayer p){return p.getServer().overworld().getGameTime();}
    private static boolean usable(ServerPlayer p){
        return powered(p)&&p.isAlive()&&!p.isSpectator()&&!p.isSleeping()&&!p.isPassenger()&&!p.isVehicle()&&!gripped(p)&&!dev.xgeneration.storm.StormParalysis.active(p);
    }
    private static boolean mayTarget(ServerPlayer p,LivingEntity t){
        return t!=p&&t.isAlive()&&!t.isSpectator()&&!(t instanceof Demon)&&!p.isAlliedTo(t)
            &&(!(t instanceof Player q)||p.canHarmPlayer(q));
    }
    static boolean cast(ServerPlayer p,int slot){
        if(!usable(p))return false;
        State s=state(p);long t=now(p);
        return switch(slot){
            case 0->cycle(p,s);
            case 1->t>=s.portalReady&&openPortal(p,s,t);
            case 2->t>=s.demonReady&&spawnDemon(p,s,t,false);
            case 3->t>=s.formReady&&s.formEnd==0&&startForm(p,s,t);
            case 4->castEcho(p,s,t);
            default->false;
        };
    }
    private static boolean cycle(ServerPlayer p,State s){
        int present=held(p,s);
        if(present!=0){
            if(present==1){s.mode=2;p.setItemInHand(InteractionHand.MAIN_HAND,conjured(LONG.get(),p));}
            else{p.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);s.mode=0;}
        }else{
            var inv=p.getInventory();var active=p.getMainHandItem();
            if(!active.isEmpty()){
                if(sword(active)>0)p.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
                else{
                    int free=inv.getFreeSlot();
                    if(free<0){msg(p,"need_slot");return false;}
                    inv.setItem(free,active);p.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
                }
            }
            s.mode=1;p.setItemInHand(InteractionHand.MAIN_HAND,conjured(GREAT.get(),p));
        }
        s.press=-1;s.dash=null;s.leftUntil=0;s.pendingKind=0;
        MagikNet.motion(p,s.mode==1?MagikMotion.DRAW_GREAT:s.mode==2?MagikMotion.DRAW_LONG:MagikMotion.SHEATHE,10,0);
        armor(p,s.mode==2);sync(p,s);
        p.serverLevel().playSound(null,p.blockPosition(),SoundEvents.AMETHYST_BLOCK_CHIME,SoundSource.PLAYERS,.65f,.8f+s.mode*.12f);
        return true;
    }
    private static ItemStack conjured(Item item,ServerPlayer p){
        var stack=new ItemStack(item);stack.getOrCreateTag().putUUID(OWNER,p.getUUID());return stack;
    }
    private static int held(ServerPlayer p,State s){
        var stack=p.getMainHandItem();
        return s.mode>0&&s.mode==sword(stack)&&stack.hasTag()&&stack.getTag().hasUUID(OWNER)
            &&stack.getTag().getUUID(OWNER).equals(p.getUUID())?s.mode:0;
    }
    private static void armor(ServerPlayer p,boolean yes){
        var a=p.getAttribute(Attributes.ARMOR);
        if(a==null)return;
        if(yes&&a.getModifier(BRACER)==null)
            a.addTransientModifier(new net.minecraft.world.entity.ai.attributes.AttributeModifier(BRACER,"Soul armor",2,net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADDITION));
        if(!yes)a.removeModifier(BRACER);
    }
    static void input(ServerPlayer p,int type){
        if(p==null||!usable(p)||p.containerMenu!=p.inventoryMenu)return;
        State s=STATES.get(p.getUUID());if(s==null)return;
        long t=now(p);
        if(type==LEFT){
            if(s.summonUntil>t){spawnDemon(p,s,t,true);s.leftUntil=0;return;}
            if(held(p,s)!=0){s.leftUntil=t+8;return;}
            return;
        }
        if(type==STOP_LEFT){s.leftUntil=0;return;}
        if(type==ABORT){if(s.press>=0)MagikNet.motion(p,MagikMotion.STOP,0,0);s.press=-1;s.leftUntil=0;return;}
        if(held(p,s)==0||s.dash!=null)return;
        if(type==CHARGE&&t>=s.strikeReady){
            if(s.press<0){s.press=t;s.pendingKind=0;MagikNet.motion(p,s.mode==1?MagikMotion.GREAT_CHARGE:MagikMotion.LONG_CHARGE,72000,0);p.serverLevel().playSound(null,p.blockPosition(),SoundEvents.AMETHYST_BLOCK_CHIME,SoundSource.PLAYERS,.42f,.66f);}
            s.chargePulse=t;
        }else if(type==RELEASE&&s.press>=0){
            int elapsed=(int)Mth.clamp(t-s.press,0,MAX_CHARGE);s.press=-1;
            release(p,s,t,elapsed);
        }
    }
    private static void release(ServerPlayer p,State s,long t,int ticks){
        s.strikeReady=t+(darkchylde(p)?5:10);
        if(s.mode==1)greatCast(p,s,ticks);
        if(s.mode==2)longCast(p,s,t,ticks);
    }
    private static final MagikMotion[] GREAT_SEQUENCE={
        MagikMotion.GREAT_SWEEP, MagikMotion.GREAT_RETURN, MagikMotion.GREAT_OVERHEAD
    };
    private static final MagikMotion[] LONG_SEQUENCE={
        MagikMotion.LONG_CUT_A, MagikMotion.LONG_CUT_B, MagikMotion.LONG_THRUST, MagikMotion.LONG_LOW_CUT
    };
    private static void melee(ServerPlayer p,State s,long t){
        int kind=held(p,s);if(kind==0)return;
        boolean form=darkchylde(p);
        int duration=kind==1?(form?12:22):(form?5:9);
        s.nextSwing=t+duration;
        s.pendingKind=kind;
        s.pendingHit=t+(kind==1?(form?3:6):(form?1:2));
        MagikMotion[] sequence=kind==1?GREAT_SEQUENCE:LONG_SEQUENCE;
        s.pendingVariant=Math.floorMod(kind==1?s.greatOrder++:s.cutOrder++,sequence.length);
        MagikNet.motion(p,sequence[s.pendingVariant],duration,0);
    }
    private static void meleeImpact(ServerPlayer p,State s,int kind){
        if(kind!=held(p,s)||!usable(p))return;
        boolean form=darkchylde(p);
        rememberEcho(p,s,kind==1?0:1,p.getLookAngle(),
                kind==1?(form?8.0:4.0):3.4,
                kind==1?(form?18:13):(form?8:5),form);
        if(kind==2){
            LivingEntity target=aimed(p,3.4);
            if(target!=null&&bladeDamage(p,target,form?8:5)) bladeContact(p,s,target,false,form,s.pendingVariant);
            p.serverLevel().playSound(null,p.blockPosition(),SoundEvents.PLAYER_ATTACK_SWEEP,SoundSource.PLAYERS,.45f,1.45f);
        }else{
            Vec3 eye=p.getEyePosition(),d=p.getLookAngle();
            double radius=form?8.0:4.0;
            var found=p.serverLevel().getEntitiesOfClass(LivingEntity.class,p.getBoundingBox().inflate(radius,elevation(form),radius),q->mayTarget(p,q));
            var sorted=found.stream().filter(x->{
                Vec3 v=center(x).subtract(eye);return v.lengthSqr()<=radius*radius&&v.normalize().dot(d)>-.03&&clear(p,center(x));
            }).sorted(Comparator.comparingDouble(p::distanceToSqr)).limit(32).toList();
            LivingEntity firstHit=null;
            for(var target:sorted) if(bladeDamage(p,target,form?18:13)&&firstHit==null) firstHit=target;
            if(firstHit!=null) bladeContact(p,s,firstHit,true,form,s.pendingVariant);
            p.serverLevel().playSound(null,p.blockPosition(),SoundEvents.PLAYER_ATTACK_SWEEP,SoundSource.PLAYERS,.80f,.68f);
        }
    }
    private static boolean bladeDamage(ServerPlayer p,LivingEntity victim,float amount) {
        float before=victim.getHealth()+victim.getAbsorptionAmount();
        return hurt(p,victim,amount,CUT) && victim.getHealth()+victim.getAbsorptionAmount()<before-.0001f;
    }
    private static void bladeContact(ServerPlayer p,State s,LivingEntity hit,boolean heavy,boolean dark,int variant) {
        long t=now(p);
        if(s.feedbackAt!=Long.MIN_VALUE && t-s.feedbackAt < (heavy?7:4)) return;
        s.feedbackAt=t;
        Vec3 source=p.getEyePosition();
        Vec3 point=center(hit);
        // Attach the contact to the near side of a large hitbox, without rendering inside it.
        Vec3 incoming=point.subtract(source);
        Vec3 at=incoming.lengthSqr()>.001?point.subtract(incoming.normalize().scale(
                Math.min(.42, hit.getBbWidth()*.37))):point;
        MagikNet.impact(p,at,p.getLookAngle(),heavy,dark,variant);
    }
    private static double elevation(boolean form){return form?3.0:2.0;}
    private static void greatCast(ServerPlayer p,State s,int ticks){
        float fraction=ticks/(float)MAX_CHARGE;boolean form=darkchylde(p);
        float strike=(12+18*fraction)*(form?1.3f:1);
        LivingEntity enemy=aimed(p,5+2*fraction);
        MagikNet.motion(p,MagikMotion.GREAT_RELEASE,form?8:13,0);
        Vec3 dir=p.getLookAngle().normalize();
        var blade=new Wave(p.getEyePosition().add(0,-.16,0),dir,(8+18*fraction)*(form?1.35:1),
            strike*.5f,1+ticks/8+(form?2:0),form?.85:.5);
        // Store the direct cut, never the travelling wave or portal reset.
        rememberEcho(p,s,2,dir,5+2*fraction,strike,form);
        boolean hit=enemy!=null&&hurt(p,enemy,strike,CUT);
        if(hit){
            bladeContact(p,s,enemy,true,form,2);
            blade.seen.add(enemy.getUUID());
            if(ticks>=MAX_CHARGE){s.portalReady=0;sync(p,s);}
        }
        if(s.waves.size()<12)s.waves.add(blade);
        p.serverLevel().playSound(null,p.blockPosition(),SoundEvents.TRIDENT_RIPTIDE_1,SoundSource.PLAYERS,.75f,.95f+fraction*.2f);
        if(ticks>=MAX_CHARGE)blade.seen.add(p.getUUID());
        // A fully charged wave may recharge if its first contact is outside direct slash reach.
        if(ticks>=MAX_CHARGE&&!hit)fullWaves.add(blade);
    }
    private static final Set<Wave> fullWaves=Collections.newSetFromMap(new WeakHashMap<>());
    private static void waveTick(ServerPlayer p,State s){
        var l=p.serverLevel();
        for(var it=s.waves.iterator();it.hasNext();){
            Wave w=it.next();
            Vec3 proposed=w.tip.add(w.dir.scale(Math.min(2.1,w.left)));
            Vec3 end=clip(p,w.tip,proposed);
            var bounds=new AABB(w.tip,end).inflate(w.width);
            final Vec3 start=w.tip;
            var targets=l.getEntitiesOfClass(LivingEntity.class,bounds,e->mayTarget(p,e)&&!w.seen.contains(e.getUUID())&&e.getBoundingBox().inflate(w.width).clip(start,end).isPresent())
                .stream().sorted(Comparator.comparingDouble(e->e.distanceToSqr(start))).toList();
            for(var target:targets){
                w.seen.add(target.getUUID());
                if(hurt(p,target,w.damage,CUT)){
                    w.hits--;
                    if(fullWaves.remove(w)){s.portalReady=0;sync(p,s);}
                    if(w.hits==0)break;
                }
            }
            MagikNet.vfx(l,MagikNet.VfxKind.GREAT_WAVE,end,w.dir,(float)(1.0+w.width),darkchylde(p),0);
            w.left-=start.distanceTo(end);w.tip=end;
            if(w.left<=.01||w.hits==0||end.distanceToSqr(proposed)>.001){it.remove();fullWaves.remove(w);}
        }
    }
    private static void longCast(ServerPlayer p,State s,long t,int ticks){
        LivingEntity target=aimed(p,5);
        Vec3 dest;
        if(target!=null){
            Vec3 from=p.position(), toward=target.position().subtract(from);
            double gap=Math.max(.85,(target.getBbWidth()+p.getBbWidth())*.5+.17);
            dest=from.add(toward.normalize().scale(Math.max(0,toward.length()-gap)));
        }else dest=p.position().add(p.getLookAngle().scale(5));
        Vec3 beforeDash=p.position().add(0,1.0,0);
        Vec3 reached=dashPoint(p,dest);
        if(reached.distanceToSqr(p.position())>.01)magikTeleport(p,reached);
        var l=p.serverLevel();
        MagikNet.vfx(l,MagikNet.VfxKind.DASH_TRAIL,beforeDash,p.position().add(0,1.0,0),1.0f,darkchylde(p),0);
        l.playSound(null,p.blockPosition(),SoundEvents.ENDERMAN_TELEPORT,SoundSource.PLAYERS,.7f,1.5f);
        if(target!=null&&p.distanceTo(target)<=Math.max(1.8,target.getBbWidth()*.5+1.2)&&clear(p,center(target))){
            int cadence=darkchylde(p)?1:2;
            s.dash=new Dash(target,slashes(ticks),l,t);
            MagikNet.motion(p,MagikMotion.COMBO,s.dash.total*cadence+3,cadence);
        }else MagikNet.motion(p,MagikMotion.DASH,8,0);
    }
    private static void dashTick(ServerPlayer p,State s,long t){
        Dash d=s.dash;if(d==null)return;
        if(held(p,s)!=2||d.level!=p.serverLevel()||!mayTarget(p,d.target)||p.distanceTo(d.target)>5.75||!clear(p,center(d.target))){s.dash=null;MagikNet.motion(p,MagikMotion.STOP,0,0);return;}
        if(t<d.next)return;
        boolean form=darkchylde(p);d.done++;
        var target=d.target;
        if(d.done==1){
            Vec3 to=center(target).subtract(p.getEyePosition());
            Vec3 aim=to.lengthSqr()>1.0e-6?to.normalize():p.getLookAngle();
            rememberEcho(p,s,1,aim,Math.min(5.75,Math.max(1.0,to.length()+.45)),
                    form?2.05f:1.5f,form);
        }
        boolean touched=hurt(p,target,form?2.05f:1.5f,CUT);
        if(touched && d.done==1) bladeContact(p,s,target,false,form,2);
        boolean finisher=d.done%3==0&&target.isAlive();
        if(finisher)hurt(p,target,target.getMaxHealth()*.10f,SOUL);
        MagikNet.vfx(p.serverLevel(),MagikNet.VfxKind.LONG_CUT,center(target),p.getLookAngle(),finisher?1.25f:0.90f,form,finisher?2:(d.done&1));
        d.next=t+(form?1:2);
        if(d.done>=d.total||!target.isAlive())s.dash=null;
    }
    private static void rememberEcho(ServerPlayer p,State s,int style,Vec3 forward,double range,float damage,boolean dark){
        s.echoMemory=new EchoStrike(p.level().dimension(),p.position(),p.getEyePosition(),forward.normalize(),
                p.getBoundingBox(),range,damage,style,dark,now(p));
    }
    private static boolean echoLoaded(ServerPlayer p,EchoStrike strike){
        return p.level().dimension().equals(strike.dimension())
                && p.serverLevel().hasChunkAt(BlockPos.containing(strike.origin()));
    }
    private static boolean castEcho(ServerPlayer p,State s,long t){
        if(t<s.echoReady||s.echo!=null){
            p.displayClientMessage(Component.translatable("message.xgeneration.magik.echo_cooldown",
                    String.format(Locale.ROOT,"%.1f",Math.max(s.echoReady-t,
                            s.echo==null?0:s.echo.releaseAt()-t)/20.0)),true);
            return false;
        }
        var strike=s.echoMemory;
        if(strike==null||t-strike.struck()>ECHO_MEMORY){
            s.echoMemory=null;msg(p,"echo_empty");return false;
        }
        if(!echoLoaded(p,strike)){s.echoMemory=null;msg(p,"echo_unavailable");return false;}
        s.echoMemory=null;
        s.echo=new PendingEcho(strike,t+ECHO_DELAY);
        s.echoReady=t+(darkchylde(p)?ECHO_COOLDOWN/2:ECHO_COOLDOWN);
        MagikEchoFx.visual(p.serverLevel(),strike.origin(),strike.forward(),strike.style(),false,strike.dark());
        return true;
    }
    private static void echoTick(ServerPlayer p,State s,long t){
        var pending=s.echo;
        if(pending==null||t<pending.releaseAt())return;
        s.echo=null;
        EchoStrike strike=pending.strike();
        if(!echoLoaded(p,strike))return;
        var level=p.serverLevel();
        MagikEchoFx.visual(level,strike.origin(),strike.forward(),strike.style(),true,strike.dark());
        // Replay from the recorded space, not a locked entity or the owner's current aim.
        // Do not call the normal attack/finisher hooks: no chain, wave, true damage or portal reset.
        float floor=strike.style()==1?(strike.dark()?14f:10f):(strike.dark()?26f:18f);
        float damage=Math.max(floor,strike.damage()*ECHO_SCALE);
        var eye=strike.eye();var dir=strike.forward();double range=strike.range();
        if(strike.style()==0){
            level.getEntitiesOfClass(LivingEntity.class,strike.playerBounds().inflate(range,elevation(strike.dark()),range),v->mayTarget(p,v))
                    .stream().filter(v->{
                        Vec3 center=center(v), delta=center.subtract(eye);
                        return delta.lengthSqr()<=range*range&&delta.normalize().dot(dir)>-.03
                                &&clip(p,eye,center).distanceToSqr(center)<.01;
                    }).sorted(Comparator.comparingDouble(v->v.distanceToSqr(strike.origin())))
                    .limit(32).toList().forEach(v->echoHit(p,v,damage));
        }else{
            var target=strike.style()==1?echoAimed(p,eye,dir,range):aimed(p,eye,dir,range);
            if(target!=null)echoHit(p,target,damage);
        }
    }
    private static void echoHit(ServerPlayer p,LivingEntity target,float damage){
        if(bladeDamage(p,target,damage)&&target.isAlive()){
            target.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN,ECHO_SLOW_TICKS,1,false,false,true),p);
        }
    }
    private static LivingEntity echoAimed(ServerPlayer p,Vec3 origin,Vec3 direction,double range){
        Vec3 end=clip(p,origin,origin.add(direction.scale(range)));
        // Rough motion tolerance, but still one opponent, from the archived line and never through a wall.
        LivingEntity best=null;
        double bestDistance=origin.distanceToSqr(end)+.00001;
        for(var victim:p.serverLevel().getEntitiesOfClass(LivingEntity.class,new AABB(origin,end).inflate(.90),v->mayTarget(p,v))){
            Vec3 center=center(victim);
            if(center.distanceToSqr(origin)>(range+.45)*(range+.45)
                    ||clip(p,origin,center).distanceToSqr(center)>=.01) continue;
            AABB window=victim.getBoundingBox().inflate(.44,.29,.44);
            double distance=window.contains(origin)?0:window.clip(origin,end).map(origin::distanceToSqr).orElse(Double.POSITIVE_INFINITY);
            if(distance<bestDistance){best=victim;bestDistance=distance;}
        }
        return best;
    }
    private static boolean openPortal(ServerPlayer p,State s,long t){
        Vec3 eye=p.getEyePosition(),d=p.getLookAngle();
        var result=p.serverLevel().clip(new ClipContext(eye,eye.add(d.scale(7)),ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p));
        Vec3 raw=result.getLocation();
        if(result.getType()!=HitResult.Type.MISS)raw=raw.add(Vec3.atLowerCornerOf(result.getDirection().getNormal()).scale(.38));
        Vec3 anchor=safeAnchor(p,raw,7);
        if(anchor==null||anchor.distanceTo(p.position())<1.45){msg(p,"no_portal");return false;}
        Vec3 flat=new Vec3(d.x,0,d.z).normalize();if(flat.lengthSqr()<.1)flat=Vec3.directionFromRotation(0,p.getYRot());
        s.portal=new Portal(p.position(),anchor,flat,t+PORTAL_DURATION,t+4);
        s.portalReady=t+(darkchylde(p)?PORTAL_CD/2:PORTAL_CD);
        MagikNet.motion(p,MagikMotion.GATE_OPEN,darkchylde(p)?10:14,0);
        MagikNet.portal(p,s.portal.a(),s.portal.b(),flat,PORTAL_DURATION,darkchylde(p));
        p.level().playSound(null,p.blockPosition(),SoundEvents.PORTAL_TRIGGER,SoundSource.PLAYERS,.45f,1.5f);
        sync(p,s);return true;
    }
    private static void portalTick(ServerPlayer p,State s,long t){
        var a=s.portal;if(a==null)return;
        if(t>=a.expires()){s.portal=null;MagikNet.portal(p,null,null,null,0,false);return;}
        if(t<a.lock())return;
        Vec3 base=null, exitDir=a.axis();
        if(p.position().distanceTo(a.a())<1.15){base=a.b();exitDir=a.axis();}
        else if(p.position().distanceTo(a.b())<1.15){base=a.a();exitDir=a.axis().scale(-1);}
        if(base==null)return;
        // Place the player cleanly in front of the exit portal (outside the 1.15 trigger radius) so they never bounce back!
        Vec3 dest=null;
        for(double step:new double[]{1.55,1.30,1.05,0.75,0.0}){
            Vec3 cand=base.add(exitDir.scale(step));
            if(safe(p,cand)){dest=cand;break;}
        }
        if(dest==null)return;
        Vec3 fromPos=p.position();
        if(magikTeleport(p,dest)){
            s.portal=new Portal(a.a(),a.b(),a.axis(),a.expires(),t+18);
            s.summonUntil=t+80;p.resetFallDistance();
            MagikNet.motion(p,MagikMotion.GATE_STEP,10,0);
            MagikNet.vfx(p.serverLevel(),MagikNet.VfxKind.PORTAL_STEP,fromPos,dest,1.0f,darkchylde(p),0);
            p.level().playSound(null,p.blockPosition(),SoundEvents.ENDERMAN_TELEPORT,SoundSource.PLAYERS,.7f,1.22f);
            sync(p,s);
        }
    }
    private static boolean spawnDemon(ServerPlayer p,State s,long t,boolean trap){
        Demon body=DEMON.get().create(p.serverLevel());if(body==null)return false;
        Vec3 at=trap?p.position():p.getEyePosition().add(p.getLookAngle().scale(2)).add(0,-.55,0);
        body.moveTo(at.x,at.y,at.z,p.getYRot(),0);
        body.setIsCharging(true);
        if(!p.serverLevel().addFreshEntity(body))return false;
        Spirit old=trap?s.trap:s.spirit;if(old!=null)discardSpirit(old);
        body.animation(trap?3:1);
        MagikNet.motion(p,trap?MagikMotion.GATE_DEMON:MagikMotion.DEMON_CALL,darkchylde(p)?10:15,0);
        if(trap){s.trap=new Spirit(body,t+80);s.trap.attackAt=t+7;s.summonUntil=0;}
        else{
            s.spirit=new Spirit(body,t+(darkchylde(p)?160:120));
            s.demonReady=t+(darkchylde(p)?DEMON_CD/2:DEMON_CD);
        }
        MagikNet.vfx(p.serverLevel(),MagikNet.VfxKind.DEMON_SUMMON,at,at,trap?1.45f:1.0f,darkchylde(p),trap?1:0);
        p.level().playSound(null,p.blockPosition(),SoundEvents.VEX_CHARGE,SoundSource.PLAYERS,.7f,.64f);
        sync(p,s);return true;
    }
    private static void spiritTick(ServerPlayer p,State s,long t,boolean isTrap){
        Spirit q=isTrap?s.trap:s.spirit;if(q==null)return;
        if(t>=q.end||!q.body.isAlive()||q.body.level()!=p.level()){
            discardSpirit(q);if(isTrap)s.trap=null;else s.spirit=null;return;
        }
        var l=p.serverLevel();
        if(isTrap){
            Vec3 at=q.body.position();
            if(t==q.attackAt-4)q.body.animation(4);
            if(t>=q.attackAt){
                q.attackAt=t+8;
                for(var e:l.getEntitiesOfClass(LivingEntity.class,q.body.getBoundingBox().inflate(3),x->mayTarget(p,x)&&x.distanceToSqr(at)<=9))
                    hurt(p,e,darkchylde(p)?6:4,CUT);
                MagikNet.vfx(l,MagikNet.VfxKind.DEMON_SLAM,at,at,3.2f,darkchylde(p),0);
                l.playSound(null,BlockPos.containing(at),SoundEvents.GENERIC_EXPLODE,SoundSource.PLAYERS,.45f,1.35f);
            }
            if(t==q.attackAt-5)q.body.animation(3);
        }else{
            if(q.target!=null&&!GRIPS.containsKey(q.target.getUUID())){q.target=null;q.body.animation(1);}
            if(q.pendingTarget!=null){
                var victim=q.pendingTarget;
                if(!mayTarget(p,victim)||p.distanceTo(victim)>5.9||victim.distanceToSqr(q.body.position())>2.7||GRIPS.containsKey(victim.getUUID())){
                    q.pendingTarget=null;q.body.animation(1);
                }else if(t>=q.grabAt){
                    q.pendingTarget=null;
                    if(victim.addEffect(new MobEffectInstance(GRIPPED.get(),30,0,false,false,true),p)){
                        q.target=victim;GRIPS.put(victim.getUUID(),new Grip(p,victim,victim.position(),t+30));
                        MagikNet.vfx(l,MagikNet.VfxKind.DEMON_GRIP,victim.position(),victim.position(),1.0f,darkchylde(p),0);
                    }else q.body.animation(1);
                }
            }
            if(q.target==null&&q.pendingTarget==null){
                Vec3 aim=clip(p,p.getEyePosition(),p.getEyePosition().add(p.getLookAngle().scale(5))).add(0,-.55,0);
                Vec3 relative=aim.subtract(p.position());if(relative.lengthSqr()>25)aim=p.position().add(relative.normalize().scale(5));
                Vec3 step=aim.subtract(q.body.position());
                Vec3 pos=q.body.position().add(step.normalize().scale(Math.min(step.length(),darkchylde(p)?.62:.42)));
                Vec3 fromPlayer=pos.subtract(p.position());if(fromPlayer.lengthSqr()>25)pos=p.position().add(fromPlayer.normalize().scale(5));
                pos=clip(p,q.body.position(),pos);
                q.body.moveTo(pos.x,pos.y,pos.z,p.getYRot(),0);
                var hit=l.getEntitiesOfClass(LivingEntity.class,q.body.getBoundingBox().inflate(.30),x->mayTarget(p,x)&&!GRIPS.containsKey(x.getUUID()));
                if(!hit.isEmpty()) {
                    var victim=hit.get(0);
                    q.pendingTarget=victim;q.grabAt=t+5;q.body.animation(2);
                }
            }else if(q.target!=null){
                Vec3 at=center(q.target).add(0,-.5,0);
                q.body.moveTo(at.x,at.y,at.z,p.getYRot(),0);
            }else{
                Vec3 v=center(q.pendingTarget).subtract(q.body.position());
                q.body.setYRot((float)Math.toDegrees(Math.atan2(-v.x,v.z)));
            }
        }
        if((t&1)==0){
            Vec3 spot=center(q.body);
            l.sendParticles(ParticleTypes.SOUL_FIRE_FLAME,spot.x,spot.y,spot.z,5,.27,.46,.27,.009);
            l.sendParticles(ParticleTypes.SMOKE,spot.x,spot.y,spot.z,3,.22,.34,.22,.01);
        }
    }
    private static void discardSpirit(Spirit s){if(s==null)return;if(s.target!=null)releaseGrip(s.target);s.body.discard();}
    private static boolean startForm(ServerPlayer p,State s,long t){
        s.formEnd=t+FORM_DURATION;s.portalReady=0;s.demonReady=0;s.echoReady=0;
        s.nextSwing=0;s.strikeReady=0;
        p.addEffect(new MobEffectInstance(FORM.get(),FORM_DURATION,0,false,false,true));
        MagikNet.motion(p,MagikMotion.FORM_IN,20,0);
        MagikNet.vfx(p.serverLevel(),MagikNet.VfxKind.DARKCHYLDE_BURST,p.position(),p.position(),1.0f,true,0);
        p.level().playSound(null,p.blockPosition(),SoundEvents.WITHER_SPAWN,SoundSource.PLAYERS,.55f,1.45f);
        sync(p,s);return true;
    }
    private static void endForm(ServerPlayer p,State s,long t){
        s.formEnd=0;s.formReady=t+FORM_CD;s.portalReady=0;s.demonReady=0;s.echoReady=0;s.nextSwing=0;s.strikeReady=0;
        p.removeEffect(FORM.get());MagikNet.motion(p,MagikMotion.FORM_OUT,15,0);
        pulse(p.serverLevel(),center(p),25);sync(p,s);
    }
    @SubscribeEvent public static void tick(TickEvent.PlayerTickEvent e){
        if(e.phase!=TickEvent.Phase.END||!(e.player instanceof ServerPlayer p))return;
        State s=STATES.get(p.getUUID());
        if(!powered(p)||!p.isAlive()||p.isSpectator()){
            if(s!=null){clean(p,s);STATES.remove(p.getUUID());}
            else if(p.tickCount%20==0)cleanSwords(p,0);
            return;
        }
        if(s==null)s=state(p);
        if(!s.dim.equals(p.level().dimension())){
            clean(p,s);s.portal=null;s.waves.clear();s.summonUntil=0;s.dim=p.level().dimension();s.formEnd=0;
        }
        long t=now(p);
        if(s.mode!=0&&held(p,s)==0){s.mode=0;s.press=-1;s.dash=null;s.leftUntil=0;s.pendingKind=0;MagikNet.motion(p,MagikMotion.STOP,0,0);}
        cleanSwords(p,s.mode);
        armor(p,held(p,s)==2);
        reconcile(p,s);
        if(s.bonus>0&&t-s.lastHit>=40)setBonus(p,s,Math.max(0,s.bonus-1));
        if(s.formEnd>0&&(t>=s.formEnd||!darkchylde(p)))endForm(p,s,t);
        if(s.press>=0&&(t-s.chargePulse>12||!usable(p)||p.containerMenu!=p.inventoryMenu)){s.press=-1;MagikNet.motion(p,MagikMotion.STOP,0,0);}
        if(s.press>=0&&t%4==0){Vec3 at=p.getEyePosition().add(p.getLookAngle().scale(.9)).add(0,-.28,0);pulse(p.serverLevel(),at,1);}
        if(usable(p)){
            if(s.pendingKind!=0&&t>=s.pendingHit){int kind=s.pendingKind;s.pendingKind=0;meleeImpact(p,s,kind);}
            portalTick(p,s,t);
            if(s.leftUntil>t&&p.containerMenu==p.inventoryMenu){
                if(s.summonUntil>t)spawnDemon(p,s,t,true);
                else if(s.press<0&&s.dash==null&&t>=s.nextSwing)melee(p,s,t);
            }
            dashTick(p,s,t);
        }else{s.leftUntil=0;s.dash=null;s.pendingKind=0;}
        echoTick(p,s,t);
        waveTick(p,s);spiritTick(p,s,t,false);spiritTick(p,s,t,true);
        if(t%5==0)sync(p,s);
    }
    private static void cleanSwords(ServerPlayer p,int keep){
        var inv=p.getInventory();
        for(int i=0;i<inv.getContainerSize();i++){
            ItemStack stack=inv.getItem(i);
            if(sword(stack)==0)continue;
            if(i==inv.selected&&keep!=0&&sword(stack)==keep&&stack.hasTag()&&stack.getTag().hasUUID(OWNER)&&p.getUUID().equals(stack.getTag().getUUID(OWNER)))continue;
            inv.setItem(i,ItemStack.EMPTY);
        }
        if(sword(p.containerMenu.getCarried())!=0)p.containerMenu.setCarried(ItemStack.EMPTY);
    }
    private static void clean(ServerPlayer p,State s){
        s.echoMemory=null;s.echo=null;
        s.mode=0;s.press=-1;s.dash=null;s.leftUntil=0;s.pendingKind=0;MagikNet.motion(p,MagikMotion.STOP,0,0);
        cleanSwords(p,0);armor(p,false);reconcile(p,s);setBonus(p,s,0);
        discardSpirit(s.spirit);s.spirit=null;discardSpirit(s.trap);s.trap=null;
        p.removeEffect(FORM.get());sync(p,s);
    }
    @SubscribeEvent public static void spawned(EntityJoinLevelEvent e){
        if(!e.getLevel().isClientSide&&e.getEntity() instanceof ItemEntity x&&sword(x.getItem())>0)e.setCanceled(true);
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e){
        if(e.getEntity() instanceof ServerPlayer p){var s=STATES.remove(p.getUUID());if(s!=null)clean(p,s);releaseGrip(p);}
    }
    @SubscribeEvent public static void death(LivingDeathEvent e){
        if(e.getEntity().level().isClientSide)return;
        if(e.getEntity() instanceof ServerPlayer p){var s=STATES.remove(p.getUUID());if(s!=null)clean(p,s);}
        releaseGrip(e.getEntity());
    }
    @SubscribeEvent public static void stop(ServerStoppedEvent e){STATES.clear();GRIPS.clear();fullWaves.clear();}
    @SubscribeEvent(priority=EventPriority.LOWEST) public static void gained(LivingDamageEvent e){
        if(!(e.getSource().getEntity() instanceof ServerPlayer p)||e.getAmount()<=0||!usable(p)||!mayTarget(p,e.getEntity()))return;
        State s=state(p);reconcile(p,s);long tick=now(p);s.lastHit=tick;
        float old=s.bonus;
        setBonus(p,s,Math.min(20,s.bonus+e.getAmount()*.30f));
        if(s.bonus>old+.6f&&tick>=s.nextPulse){
            s.nextPulse=tick+9;MagikNet.motion(p,MagikMotion.ARMOR_PULSE,8,0);
            var at=center(p);p.serverLevel().sendParticles(ParticleTypes.ENCHANT,at.x,at.y,at.z,6,.4,.45,.32,.12);
        }
    }
    private static void reconcile(ServerPlayer p,State s){
        float a=p.getAbsorptionAmount();
        if(a<s.lastAbsorb)s.bonus=Math.max(0,s.bonus-(s.lastAbsorb-a));
        s.lastAbsorb=a;
    }
    private static void setBonus(ServerPlayer p,State s,float next){
        p.setAbsorptionAmount(Math.max(0,p.getAbsorptionAmount()+next-s.bonus));s.bonus=next;s.lastAbsorb=p.getAbsorptionAmount();
    }
    @SubscribeEvent public static void gripTick(LivingEvent.LivingTickEvent e){
        var victim=e.getEntity();if(victim.level().isClientSide)return;
        Grip g=GRIPS.get(victim.getUUID());
        if(g==null)return;
        long elapsed=g.end-now(g.owner);
        if(elapsed<=0||!gripped(victim)||!usable(g.owner)||g.owner.level()!=victim.level()||victim.distanceToSqr(g.anchor)>2.25){releaseGrip(victim);return;}
        if(victim instanceof Mob m){m.getNavigation().stop();m.setTarget(null);}
        victim.stopUsingItem();victim.setDeltaMovement(Vec3.ZERO);victim.hurtMarked=true;
        if(victim.position().distanceToSqr(g.anchor)>.006)victim.setPos(g.anchor.x,g.anchor.y,g.anchor.z);
        if(elapsed%6==0&&hurt(g.owner,victim,darkchylde(g.owner)?4.5f:3,CUT))pulse(g.owner.serverLevel(),center(victim),7);
    }
    private static void releaseGrip(LivingEntity x){if(GRIPS.remove(x.getUUID())!=null)x.removeEffect(GRIPPED.get());}
    @SubscribeEvent(priority=EventPriority.LOWEST) public static void escape(EntityTeleportEvent e){
        if(!e.isCanceled()&&e.getEntity() instanceof LivingEntity l&&!l.level().isClientSide)releaseGrip(l);
    }
    @SubscribeEvent public static void outgoing(LivingAttackEvent e){if(e.getSource().getEntity() instanceof LivingEntity actor&&gripped(actor))e.setCanceled(true);}
    @SubscribeEvent public static void itemUse(LivingEntityUseItemEvent.Start e){if(gripped(e.getEntity()))e.setCanceled(true);}
    @SubscribeEvent public static void playerAttack(AttackEntityEvent e){
        if(gripped(e.getEntity())||(!betterCombat()&&sword(e.getEntity().getMainHandItem())>0))e.setCanceled(true);
    }
    @SubscribeEvent public static void betterCombatHit(LivingHurtEvent e){
        if(!betterCombat()||!(e.getSource().getEntity() instanceof ServerPlayer p)||!usable(p))return;
        int kind=sword(p.getMainHandItem());
        if(kind==0||e.getSource().is(CUT)||e.getSource().is(SOUL))return;
        boolean form=darkchylde(p);
        if(form)e.setAmount(e.getAmount()+(kind==1?5.0f:3.0f));
        State s=state(p);long t=now(p);
        if(t>=s.nextSwing){
            s.nextSwing=t+(kind==1?10:4);
            if(kind==1){
                MagikNet.vfx(p.serverLevel(),MagikNet.VfxKind.GREAT_SWEEP,p.getEyePosition().add(0,-.28,0),p.getLookAngle(),form?8.0f:4.0f,form,0);
            }else{
                Vec3 slashAt=p.getEyePosition().add(p.getLookAngle().scale(1.45)).add(0,-.20,0);
                MagikNet.vfx(p.serverLevel(),MagikNet.VfxKind.LONG_CUT,slashAt,p.getLookAngle(),form?1.25f:1.0f,form,(s.cutOrder++)&1);
            }
        }
    }
    // For Better Combat, honor its animation and hit checks. React to final actual damage,
    // not the earlier LivingHurt event which other mods can still cancel or absorb.
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void betterCombatContact(LivingDamageEvent e) {
        if(!betterCombat()||e.isCanceled()||e.getAmount()<=0
                ||!(e.getSource().getEntity() instanceof ServerPlayer p)||!usable(p)
                ||e.getSource().is(CUT)||e.getSource().is(SOUL)) return;
        State s=STATES.get(p.getUUID());
        if(s==null||e.getSource().getDirectEntity()!=p) return;
        int kind=held(p,s);
        if(kind!=0){
            boolean form=darkchylde(p);
            rememberEcho(p,s,kind==1?0:1,p.getLookAngle(),kind==1?(form?8.0:4.0):3.4,e.getAmount(),form);
            bladeContact(p,s,e.getEntity(),kind==1,form,kind==1?0:s.cutOrder&1);
        }
    }
    @SubscribeEvent public static void rightBlock(PlayerInteractEvent.RightClickBlock e){
        if(gripped(e.getEntity())||sword(e.getItemStack())>0)e.setCanceled(true);
    }
    @SubscribeEvent public static void rightItem(PlayerInteractEvent.RightClickItem e){
        if(gripped(e.getEntity())||sword(e.getItemStack())>0)e.setCanceled(true);
    }
    @SubscribeEvent public static void rightEntity(PlayerInteractEvent.EntityInteract e){
        if(gripped(e.getEntity())||sword(e.getItemStack())>0)e.setCanceled(true);
    }
    @SubscribeEvent public static void rightSpecific(PlayerInteractEvent.EntityInteractSpecific e){
        if(gripped(e.getEntity())||sword(e.getItemStack())>0)e.setCanceled(true);
    }
    @SubscribeEvent public static void leftBlock(PlayerInteractEvent.LeftClickBlock e){
        if(gripped(e.getEntity())||sword(e.getItemStack())>0)e.setCanceled(true);
    }
    private static boolean hurt(ServerPlayer p,LivingEntity e,float amount,ResourceKey<DamageType> key){
        if(!mayTarget(p,e))return false;
        var r=p.serverLevel().registryAccess().registryOrThrow(Registries.DAMAGE_TYPE);
        return e.hurt(new DamageSource(r.getHolderOrThrow(key),p),amount);
    }
    private static Vec3 center(LivingEntity e){return e.position().add(0,e.getBbHeight()*.55,0);}
    private static Vec3 clip(ServerPlayer p,Vec3 a,Vec3 b){
        return p.level().clip(new ClipContext(a,b,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p)).getLocation();
    }
    private static boolean clear(ServerPlayer p,Vec3 b){return clip(p,p.getEyePosition(),b).distanceToSqr(b)<.01;}
    private static LivingEntity aimed(ServerPlayer p,double range){
        return aimed(p,p.getEyePosition(),p.getLookAngle(),range);
    }
    private static LivingEntity aimed(ServerPlayer p,Vec3 a,Vec3 forward,double range){
        Vec3 b=clip(p,a,a.add(forward.scale(range)));
        LivingEntity best=null;double dist=a.distanceToSqr(b)+.005;
        for(var e:p.level().getEntitiesOfClass(LivingEntity.class,new AABB(a,b).inflate(.65),x->mayTarget(p,x))){
            AABB box=e.getBoundingBox().inflate(.16);
            var hit=box.clip(a,b);
            double dd=box.contains(a)?0:hit.map(a::distanceToSqr).orElse(Double.POSITIVE_INFINITY);
            if(dd<dist){best=e;dist=dd;}
        }
        return best;
    }
    private static boolean safe(ServerPlayer p,Vec3 point){
        var l=p.serverLevel();BlockPos pos=BlockPos.containing(point);
        return l.hasChunkAt(pos)&&!l.isOutsideBuildHeight(pos)&&l.getWorldBorder().isWithinBounds(pos)
            &&l.noCollision(p,p.getBoundingBox().move(point.subtract(p.position())))&&!l.getFluidState(pos).is(net.minecraft.tags.FluidTags.LAVA);
    }
    private static Vec3 safeAnchor(ServerPlayer p,Vec3 near,double reach){
        var l=p.serverLevel();Vec3 eye=p.getEyePosition();
        for(double dx:new double[]{0,.42,-.42,.8,-.8})for(double dz:new double[]{0,.42,-.42,.8,-.8}){
            BlockPos origin=BlockPos.containing(near.x+dx,near.y+.75,near.z+dz);
            for(int n=0;n<=4;n++){
                BlockPos foot=origin.below(n);
                Vec3 v=new Vec3(near.x+dx,foot.getY(),near.z+dz);
                if(eye.distanceToSqr(v)>reach*reach||!safe(p,v))continue;
                if(!l.getBlockState(foot.below()).isFaceSturdy(l,foot.below(),net.minecraft.core.Direction.UP))continue;
                Vec3 mid=v.add(0,.65,0);
                if(clip(p,eye,mid).distanceToSqr(mid)<.02)return v;
            }
        }
        return null;
    }
    private static Vec3 dashPoint(ServerPlayer p,Vec3 dst){
        Vec3 from=p.position(),delta=dst.subtract(from);
        int steps=Math.max(1,Mth.ceil(delta.length()/.20));Vec3 best=from;
        for(int i=1;i<=steps;i++){
            Vec3 at=from.add(delta.scale(i/(double)steps));if(!safe(p,at))break;best=at;
        }
        return best;
    }
    private static boolean magikTeleport(ServerPlayer p,Vec3 dst){
        var ev=new EntityTeleportEvent.EnderEntity(p,dst.x,dst.y,dst.z);
        if(net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(ev))return false;
        Vec3 v=new Vec3(ev.getTargetX(),ev.getTargetY(),ev.getTargetZ());
        if(!safe(p,v))return false;
        p.connection.teleport(v.x,v.y,v.z,p.getYRot(),p.getXRot());p.setDeltaMovement(Vec3.ZERO);p.resetFallDistance();return true;
    }
    private static void ring(ServerLevel l,Vec3 p,Vec3 face,long t){
        Vec3 cross=new Vec3(face.z,0,-face.x);
        for(int i=0;i<18;i++){
            double a=i*Math.PI/9+t*.06;
            Vec3 v=p.add(cross.scale(Math.cos(a)*.70)).add(0,1.07+Math.sin(a)*1.04,0);
            l.sendParticles(i%5==0?ParticleTypes.SOUL_FIRE_FLAME:ParticleTypes.WITCH,v.x,v.y,v.z,1,.014,.014,.014,.001);
        }
    }
    private static void pulse(ServerLevel l,Vec3 v,int particles){l.sendParticles(ParticleTypes.WITCH,v.x,v.y,v.z,particles,.27,.24,.27,.04);}
    private static void msg(ServerPlayer p,String key){p.displayClientMessage(Component.translatable("message.xgeneration.magik."+key),true);}
    private static void sync(ServerPlayer p,State s){
        long t=now(p);
        MagikNet.sync(p,(int)Math.max(0,s.portalReady-t),(int)Math.max(0,s.demonReady-t),
            (int)Math.max(0,s.formReady-t),(int)Math.max(0,s.formEnd-t), (int)Math.max(0,s.summonUntil-t));
    }
}
