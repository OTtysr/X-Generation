package dev.xgeneration.colossus;

import dev.xgeneration.XGeneration;
import dev.xgeneration.iceman.IceWallEntity;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import net.threetag.palladium.power.IPowerHolder;
import net.threetag.palladium.power.PowerUtil;
import net.threetag.palladium.power.SuperpowerUtil;
import net.threetag.palladium.power.ability.Ability;
import net.threetag.palladium.power.ability.AbilityInstance;
import net.threetag.palladium.util.property.IntegerProperty;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

public final class Colossus extends Ability {
    public static final float WIDTH=1.14f, HEIGHT=2.26f/1.8f;
    public static final int CHARGE_TICKS=8, GUARD_TICKS=60, TRANSFORM_TICKS=20, STOMP_WINDUP=8;
    public static final net.minecraft.resources.ResourceLocation ID=XGeneration.id("colossus");
    public static final int ENERGY_CAP=100, PUNCH_COST=35;
    private static final int CHARGE_COST=20, STOMP_COST=30, GUARD_COST=25;
    private static final String ENERGY_KEY="xgeneration.colossus_energy";
    private static final int PUNCH_RELEASE=6, PUNCH_END=12;
    private static final AttributeModifier STEEL_FISTS=new AttributeModifier(
        java.util.UUID.fromString("bb90ed42-ee1d-47a0-9716-077dc6476757"),"Colossus steel fists",6,AttributeModifier.Operation.ADDITION);
    private static final DeferredRegister<Ability> ABILITIES=DeferredRegister.create(Ability.REGISTRY.getRegistryKey(),XGeneration.ID);
    private static final DeferredRegister<MobEffect> EFFECTS=DeferredRegister.create(ForgeRegistries.MOB_EFFECTS,XGeneration.ID);
    private static final IntegerProperty SLOT=(IntegerProperty)new IntegerProperty("slot").configurable("Colossus skill slot");
    // Integrated server and client mirror the same entity ID but hold separate dimensions.
    private static final Map<Player,Form> SERVER_FORM=new WeakHashMap<>(), CLIENT_FORM=new WeakHashMap<>();
    private static final class Form {
        boolean sentSteel;
        int last,step;
        long updated=Long.MIN_VALUE;
    }
    private static final Map<ServerPlayer,State> STATE=new WeakHashMap<>();
    public static final RegistryObject<MobEffect> STEEL=EFFECTS.register("organic_steel",Steel::new);

    private static final class State {
        long guardUntil, stompAt, punchAt=-1, punchReadyAt, rechargeAt;
        int lastEnergy=-1;
        long lastLandingImpact=Long.MIN_VALUE;
        int charge,breakBudget;
        Vec3 direction,punchPreviousFeet;
        final HashSet<Integer> hit=new HashSet<>(), shieldHits=new HashSet<>();
    }
    private static final class Steel extends MobEffect {
        Steel(){
            super(MobEffectCategory.BENEFICIAL,0xAEBECD);
            addAttributeModifier(Attributes.MAX_HEALTH,"b9accc8b-b758-4a7b-aaa2-1fb1e1467eb3",40,AttributeModifier.Operation.ADDITION);
            addAttributeModifier(Attributes.ARMOR,"4079e95a-b0e5-4dd2-bec1-04f1f9226e70",10,AttributeModifier.Operation.ADDITION);
            addAttributeModifier(Attributes.ARMOR_TOUGHNESS,"1cc1c9fa-bab3-4296-90f5-7ce4eef1b820",4,AttributeModifier.Operation.ADDITION);
            addAttributeModifier(Attributes.KNOCKBACK_RESISTANCE,"57415bdd-f134-49c2-aa39-5ecfc9b21c98",.75,AttributeModifier.Operation.ADDITION);
            addAttributeModifier(Attributes.MOVEMENT_SPEED,"71621695-d14a-4af2-bd47-199b069f013f",-.12,AttributeModifier.Operation.MULTIPLY_TOTAL);
        }
        // Preserve the fraction of health through both directions; tapping the toggle cannot heal.
        @Override public void addAttributeModifiers(LivingEntity entity,net.minecraft.world.entity.ai.attributes.AttributeMap map,int amplifier){
            float ratio=entity.getHealth()/entity.getMaxHealth();
            super.addAttributeModifiers(entity,map,amplifier);
            if(ratio>0)entity.setHealth(ratio*entity.getMaxHealth());
            if(entity instanceof ServerPlayer p)syncFists(p,powered(p)&&p.getMainHandItem().isEmpty());
        }
        @Override public void removeAttributeModifiers(LivingEntity entity,net.minecraft.world.entity.ai.attributes.AttributeMap map,int amplifier){
            float ratio=entity.getHealth()/entity.getMaxHealth();
            super.removeAttributeModifiers(entity,map,amplifier);
            if(entity instanceof ServerPlayer p)syncFists(p,false);
            if(ratio>0)entity.setHealth(ratio*entity.getMaxHealth());
        }
    }
    public Colossus(){withProperty(SLOT,0);}
    public static void init(IEventBus bus){
        ABILITIES.register("colossus_power",Colossus::new);ABILITIES.register(bus);EFFECTS.register(bus);
        var forge=MinecraftForge.EVENT_BUS;
        forge.addListener(Colossus::onSize);
        forge.addListener(Colossus::startTracking);
        forge.addListener(Colossus::onTick);
        forge.addListener(Colossus::onHurt);
        forge.addListener(net.minecraftforge.eventbus.api.EventPriority.HIGHEST,Colossus::onAttack);
        forge.addListener(net.minecraftforge.eventbus.api.EventPriority.LOWEST,Colossus::onFall);
        ColossusArrowDeflection.register(forge);
        ColossusGroundWave.register();
        ColossusCombatNetwork.register();
    }
    public static boolean steel(Player p){
        return STEEL.isPresent()&&p.getActiveEffectsMap()!=null&&p.hasEffect(STEEL.get());
    }
    public static boolean powered(Player p){
        return PowerUtil.hasPower(p,ID)||SuperpowerUtil.getSuperpowerIds(p).contains(ID);
    }
    private static Map<Player,Form> forms(Player p){return p.level().isClientSide?CLIENT_FORM:SERVER_FORM;}
    public static float form(Player p,float partial){
        if(p.getActiveEffectsMap()==null)return 0;
        var f=forms(p).get(p);
        if(f==null)return 0;
        return net.minecraft.util.Mth.lerp(net.minecraft.util.Mth.clamp(partial,0f,1f),f.last,f.step)/TRANSFORM_TICKS;
    }
    public static float scaleAt(float base,float amount){return 1+(base-1)*amount;}
    private static void onSize(EntityEvent.Size e){
        if(e.getEntity() instanceof Player p){
            float amount=form(p,1);
            if(amount>0){
                e.setNewSize(e.getNewSize().scale(scaleAt(WIDTH,amount),scaleAt(HEIGHT,amount)));
                e.setNewEyeHeight(e.getNewEyeHeight()*scaleAt(HEIGHT,amount));
            }
        }
    }
    private static void startTracking(net.minecraftforge.event.entity.player.PlayerEvent.StartTracking e){
        if(e.getEntity() instanceof ServerPlayer viewer && e.getTarget() instanceof ServerPlayer target && steel(target))
            viewer.connection.send(new net.minecraft.network.protocol.game.ClientboundUpdateMobEffectPacket(
                target.getId(),target.getEffect(STEEL.get())));
    }

    static void refresh(Player p){
        boolean wanted=steel(p);
        var forms=forms(p);
        var f=forms.get(p);
        if(f==null){
            if(!wanted)return;
            f=new Form();forms.put(p,f);
        }
        long now=p.level().getGameTime();
        if(f.updated==now)return;
        f.updated=now;f.last=f.step;
        if(wanted&&f.step<TRANSFORM_TICKS&&p instanceof ServerPlayer server){
            float next=(f.step+1f)/TRANSFORM_TICKS;
            var dims=p.getDimensions(p.getPose()).scale(scaleAt(WIDTH,next),scaleAt(HEIGHT,next));
            if(p.level().getBlockCollisions(p,dims.makeBoundingBox(p.position()).deflate(.001)).iterator().hasNext()){
                server.removeEffect(STEEL.get());wanted=false;
                server.displayClientMessage(Component.translatable("message.xgeneration.colossus.space"),true);
            }
        }
        // Player effects normally sync to their owner. Observers need both edges for the skin and scale.
        if(p instanceof ServerPlayer server && f.sentSteel!=wanted){
            f.sentSteel=wanted;
            if(wanted)
                server.serverLevel().getChunkSource().broadcast(server,
                    new net.minecraft.network.protocol.game.ClientboundUpdateMobEffectPacket(p.getId(),p.getEffect(STEEL.get())));
            else
                server.serverLevel().getChunkSource().broadcast(server,
                    new net.minecraft.network.protocol.game.ClientboundRemoveMobEffectPacket(p.getId(),STEEL.get()));
        }
        if(wanted&&f.step<TRANSFORM_TICKS)f.step++;
        else if(!wanted&&f.step>0)f.step--;
        if(f.last!=f.step)p.refreshDimensions();
        if(f.last==0&&f.step==0&&!wanted)forms.remove(p);
    }
    @Override public void firstTick(LivingEntity entity,AbilityInstance entry,IPowerHolder holder,boolean enabled){
        if(enabled&&entity instanceof ServerPlayer p)use(p,entry.getProperty(SLOT));
    }
    static boolean use(ServerPlayer p,int slot){
        if(!p.isAlive()||p.isSpectator()||!powered(p))return false;
        if(slot==0){
            if(steel(p)){
                p.removeEffect(STEEL.get());
                State active=STATE.get(p);
                if(active!=null){
                    if(active.punchAt>=0)stopPunch(p,active);
                    if(active.guardUntil>p.level().getGameTime())ColossusCombatNetwork.pose(p,ColossusCombatNetwork.GUARD_END);
                    endCharge(p,active,false);active.stompAt=0;active.guardUntil=0;
                }
            }else{
                EntityDimensions size=p.getDimensions(p.getPose()).scale(WIDTH,HEIGHT);
                if(p.isPassenger()||!p.level().noCollision(p,size.makeBoundingBox(p.position()).deflate(.001))){
                    p.displayClientMessage(Component.translatable("message.xgeneration.colossus.space"),true);
                    return false;
                }
                p.addEffect(new MobEffectInstance(STEEL.get(),-1,0,false,false,false));
            }
            var w=p.serverLevel();
            w.playSound(null,p.blockPosition(),SoundEvents.IRON_GOLEM_REPAIR,SoundSource.PLAYERS,.78f,steel(p)?.80f:1.27f);
            w.sendParticles(ParticleTypes.ELECTRIC_SPARK,p.getX(),p.getY()+.95,p.getZ(),26,.34,.55,.34,.035);
            return true;
        }
        if(!steel(p)){
            p.displayClientMessage(Component.translatable("message.xgeneration.colossus.need_steel"),true);
            return false;
        }
        State s=STATE.computeIfAbsent(p,k->new State());
        if(s.punchAt>=0)return false;
        if(slot==1){
            if(!p.onGround()||p.isPassenger()||s.stompAt!=0||s.charge>0||!spend(p,s,CHARGE_COST))return false;
            s.direction=Vec3.directionFromRotation(0,p.getYRot());
            s.hit.clear();s.shieldHits.clear();s.charge=CHARGE_TICKS;s.breakBudget=6;
            ColossusCombatNetwork.pose(p,ColossusCombatNetwork.CHARGE_START);
            p.serverLevel().playSound(null,p.blockPosition(),SoundEvents.IRON_GOLEM_STEP,SoundSource.PLAYERS,1,.65f);
            return true;
        }
        if(slot==2){
            if(!p.onGround()||p.isPassenger()||s.stompAt!=0||!spend(p,s,STOMP_COST))return false;
            endCharge(p,s,false);
            s.stompAt=p.level().getGameTime()+STOMP_WINDUP;
            ColossusGroundWave.windup(p);
            return true;
        }
        if(slot==3){
            if(!spend(p,s,GUARD_COST))return false;
            s.guardUntil=p.level().getGameTime()+GUARD_TICKS;
            ColossusCombatNetwork.pose(p,ColossusCombatNetwork.GUARD_START);
            p.serverLevel().playSound(null,p.blockPosition(),SoundEvents.SHIELD_BLOCK,SoundSource.PLAYERS,.8f,.64f);
            p.serverLevel().sendParticles(ParticleTypes.ELECTRIC_SPARK,p.getX(),p.getY()+1,p.getZ(),14,.3,.45,.3,.04);
            return true;
        }
        return false;
    }

    public static int energy(ServerPlayer p){
        var data=p.getPersistentData();
        return data.contains(ENERGY_KEY)?net.minecraft.util.Mth.clamp(data.getInt(ENERGY_KEY),0,ENERGY_CAP):ENERGY_CAP;
    }
    private static void syncEnergy(ServerPlayer p,State s,int value){
        if(s.lastEnergy!=value){
            s.lastEnergy=value;
            ColossusCombatNetwork.energy(p,value);
        }
    }
    private static void recoverEnergy(ServerPlayer p,State s){
        int energy=energy(p);
        long t=p.level().getGameTime();
        if(energy<ENERGY_CAP&&t>=s.rechargeAt&&(t&3)==0)
            p.getPersistentData().putInt(ENERGY_KEY,++energy);
        syncEnergy(p,s,energy);
    }
    private static boolean spend(ServerPlayer p,State s,int cost){
        int value=energy(p);
        if(value<cost){
            p.displayClientMessage(Component.translatable("message.xgeneration.colossus.energy",cost),true);
            return false;
        }
        p.getPersistentData().putInt(ENERGY_KEY,value-cost);
        s.rechargeAt=p.level().getGameTime()+30;
        syncEnergy(p,s,value-cost);
        return true;
    }

    static boolean tryPunch(ServerPlayer p){
        if(!p.isAlive()||p.isSpectator()||!powered(p)||!steel(p)||!p.isShiftKeyDown()
            ||!p.getMainHandItem().isEmpty()||!p.onGround()||p.isPassenger()||p.isInWaterOrBubble()
            ||p.onClimbable()||p.getAbilities().flying)return false;
        var s=STATE.computeIfAbsent(p,k->new State());
        long now=p.level().getGameTime();
        if(now<s.punchReadyAt||s.punchAt>=0||s.stompAt!=0||s.charge>0||!spend(p,s,PUNCH_COST))return false;
        s.punchAt=now;s.punchReadyAt=now+22;
        s.punchPreviousFeet=p.position();
        s.direction=Vec3.directionFromRotation(0,p.getYRot()).normalize();
        p.fallDistance=0;
        velocity(p,s.direction.scale(.34).add(0,.43,0));
        var w=p.serverLevel();
        w.playSound(null,p.blockPosition(),SoundEvents.IRON_GOLEM_STEP,SoundSource.PLAYERS,.60f,.84f);
        w.sendParticles(ParticleTypes.CLOUD,p.getX(),p.getY()+.10,p.getZ(),6,.27,.05,.27,.018);
        ColossusCombatNetwork.pose(p,0);
        return true;
    }

    private static void velocity(ServerPlayer p,Vec3 movement){
        p.setDeltaMovement(movement);
        p.hurtMarked=true;
    }
    private static void stopPunch(ServerPlayer p,State s){
        s.punchAt=-1;
        ColossusCombatNetwork.pose(p,2);
    }
    private static void tickPunch(ServerPlayer p,State s){
        long age=p.level().getGameTime()-s.punchAt;
        boolean landed=age>2&&p.onGround();
        if(!p.isAlive()||!steel(p)||p.isPassenger()||p.isInWaterOrBubble()
            ||!p.getMainHandItem().isEmpty()||(landed&&age<PUNCH_RELEASE)){
            stopPunch(p,s);return;
        }
        if(age>=PUNCH_END){s.punchAt=-1;return;}
        Vec3 feet=p.position(), previous=s.punchPreviousFeet;
        s.punchPreviousFeet=feet;
        if(previous==null||previous.distanceToSqr(feet)>2.25)previous=feet;
        if(p.horizontalCollision&&wallPunchContact(p,feet,previous,s.direction,1.10,
                Double.POSITIVE_INFINITY)==null){stopPunch(p,s);return;}
        if(age<PUNCH_RELEASE)return;
        Vec3 d=s.direction;
        var world=p.serverLevel();
        if(age==PUNCH_RELEASE){
            velocity(p,d.scale(.70).add(0,Math.min(.05,p.getDeltaMovement().y),0));
            world.playSound(null,p.blockPosition(),SoundEvents.PLAYER_ATTACK_SWEEP,SoundSource.PLAYERS,.72f,.78f);
        }
        // Trace forward from the chest, limiting the reach to visible targets in the lunge path.
        Vec3 a=feet.add(0,p.getBbHeight()*.48,0), b=a.add(d.scale(2.65)).add(0,-.65,0);
        LivingEntity target=null;
        Vec3 contact=null;
        double best=Double.POSITIVE_INFINITY;
        for(var candidate:world.getEntitiesOfClass(LivingEntity.class,p.getBoundingBox().expandTowards(d.scale(2.65)).inflate(.7,1.25,.7),v->enemy(p,v))){
            if(candidate.position().subtract(p.position()).dot(d)<.12||!p.hasLineOfSight(candidate))continue;
            var hitbox=candidate.getBoundingBox().inflate(.6,.85,.6);
            var point=hitbox.clip(a,b);
            if(point.isEmpty()&&!hitbox.contains(a))continue;
            Vec3 hit=candidate.getBoundingBox().getCenter();
            var wall=world.clip(new net.minecraft.world.level.ClipContext(a,hit,
                net.minecraft.world.level.ClipContext.Block.COLLIDER,net.minecraft.world.level.ClipContext.Fluid.NONE,p));
            double distance=a.distanceToSqr(point.orElse(a));
            if(wall.getType()==net.minecraft.world.phys.HitResult.Type.MISS&&distance<best){
                best=distance;target=candidate;contact=hit;
            }
        }
        var panel=wallPunchContact(p,feet,previous,d,2.10,best);
        if(panel!=null){
            if(!panel.wall().damageGroundWall(12))return;
            contact=panel.point();
        } else {
            if(landed){stopPunch(p,s);return;}
            if(target==null||!target.hurt(p.damageSources().playerAttack(p),12))return;
            liftPunchedTarget(target,d);
        }
        velocity(p,d.scale(.085).add(0,Math.min(-.08,p.getDeltaMovement().y),0));
        var impact=net.minecraft.core.BlockPos.containing(contact);
        world.playSound(null,impact,SoundEvents.IRON_GOLEM_ATTACK,SoundSource.PLAYERS,1.05f,.72f);
        world.playSound(null,impact,SoundEvents.PLAYER_ATTACK_KNOCKBACK,SoundSource.PLAYERS,.92f,.76f);
        world.sendParticles(ParticleTypes.CRIT,contact.x,contact.y,contact.z,18,.30,.21,.30,.27);
        world.sendParticles(ParticleTypes.ELECTRIC_SPARK,contact.x,contact.y,contact.z,12,.23,.18,.23,.13);
        s.punchAt=-1;
        ColossusCombatNetwork.pose(p,1);
    }

    private static GroundPanelHit wallPunchContact(ServerPlayer p,Vec3 feet,Vec3 previous,Vec3 facing,
                                                    double reach,double limit){
        GroundPanelHit bestHit=null;
        // A large steel forearm sweeps down during the hop. These coplanar traces cover
        // height changes between ticks without widening into the neighboring wall panels.
        Vec3 middle=previous.lerp(feet,.5);
        double chest=p.getBbHeight()*.58;
        for(Vec3 step:List.of(feet,middle,previous)){
            for(int plane=0;plane<3;plane++){
                double height=plane==0?chest:plane==1?Math.max(.76,chest-.32):.73;
                double drop=plane==0?.28:plane==1?.44:.51;
                Vec3 a=step.add(0,height,0),b=a.add(facing.scale(reach)).add(0,-drop,0);
                var hit=findGroundPanel(p,a,b,limit);
                if(hit==null)continue;
                double distance=a.distanceToSqr(hit.point());
                if(distance<limit){limit=distance;bestHit=hit;}
            }
        }
        return bestHit;
    }

    private record GroundPanelHit(IceWallEntity wall,Vec3 point){}
    private static GroundPanelHit findGroundPanel(ServerPlayer p,Vec3 from,Vec3 to,double limit){
        var world=p.serverLevel();
        var blocked=world.clip(new net.minecraft.world.level.ClipContext(from,to,
            net.minecraft.world.level.ClipContext.Block.COLLIDER,net.minecraft.world.level.ClipContext.Fluid.NONE,p));
        Vec3 tip=blocked.getLocation();
        GroundPanelHit hit=null;
        for(var candidate:world.getEntitiesOfClass(IceWallEntity.class,
                new net.minecraft.world.phys.AABB(from,tip).inflate(.001),v->v.arcStroke()&&!v.roundShield())){
            var point=candidate.groundWallContact(from,tip);
            if(point.isEmpty())continue;
            double distance=from.distanceToSqr(point.get());
            if(distance<limit){limit=distance;hit=new GroundPanelHit(candidate,point.get());}
        }
        return hit;
    }

    private static void liftPunchedTarget(LivingEntity target,Vec3 direction){
        var event=net.minecraftforge.common.ForgeHooks.onLivingKnockBack(target,.65f,-direction.x,-direction.z);
        if(event.isCanceled())return;
        double resistance=target.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE);
        // The steel punch can shove a vanilla iron golem, but its weight still halves the impulse.
        if(target.getType()==net.minecraft.world.entity.EntityType.IRON_GOLEM)resistance=Math.min(resistance,.50);
        double strength=Math.max(0,event.getStrength()*(1-resistance));
        if(strength<=0)return;
        Vec3 away=new Vec3(-event.getRatioX(),0,-event.getRatioZ()).normalize();
        if(away.lengthSqr()==0)return;
        // Separate the stronger horizontal shove from the small vertical pop.
        double lift=net.minecraft.util.Mth.clamp(.10+strength*.285,.10,.30);
        Vec3 velocity=away.scale(Math.min(.72,strength));
        target.setDeltaMovement(velocity.x,lift,velocity.z);
        target.hasImpulse=true;
        target.hurtMarked=true;
    }
    private static boolean enemy(ServerPlayer p,LivingEntity e){
        return e!=p&&e.isAlive()&&!p.isAlliedTo(e)&&!e.isAlliedTo(p)
            &&(!(e instanceof Player other)||(!other.isSpectator()&&p.canHarmPlayer(other)));
    }
    private static void syncFists(ServerPlayer p,boolean active){
        var damage=p.getAttribute(Attributes.ATTACK_DAMAGE);
        if(damage==null)return;
        boolean applied=damage.getModifier(STEEL_FISTS.getId())!=null;
        if(active&&!applied)damage.addTransientModifier(STEEL_FISTS);
        else if(!active&&applied)damage.removeModifier(STEEL_FISTS.getId());
    }

    private static void onAttack(net.minecraftforge.event.entity.player.AttackEntityEvent e){
        // Read the selected slot before vanilla calculates damage and its cooldown.
        // This also handles scrolling from a sword to a fist and back in the same tick.
        if(e.getEntity() instanceof ServerPlayer p && steel(p)&&powered(p)&&p.isAlive()&&!p.isSpectator()){
            // The selected-slot packet can arrive just before the attack packet in the
            // same tick. Reconcile vanilla's item modifiers before adding steel fists.
            ((dev.xgeneration.forge.mixin.ColossusEquipmentInvoker)p).xgeneration$refreshEquipmentForSteelAttack();
            syncFists(p,p.getMainHandItem().isEmpty());
        }
    }

    private static void onTick(TickEvent.PlayerTickEvent e){
        if(e.phase!=TickEvent.Phase.END)return;
        Player player=e.player;
        if(player instanceof ServerPlayer p){
            boolean owns=powered(p)&&p.isAlive()&&!p.isSpectator();
            State s=owns?STATE.computeIfAbsent(p,k->new State()):STATE.remove(p);
            if(owns)recoverEnergy(p,s);
            if(steel(p)&&!owns)p.removeEffect(STEEL.get());
            syncFists(p,owns&&steel(p)&&p.getMainHandItem().isEmpty());
            if(s!=null&&s.punchAt>=0)tickPunch(p,s);
            if(s!=null&&s.stompAt!=0){
                if(!steel(p)||!p.onGround()||p.isPassenger())s.stompAt=0;
                else if(p.level().getGameTime()>=s.stompAt){s.stompAt=0;stomp(p);}
            }
            if(steel(p)&&s!=null&&s.charge>0)tickCharge(p,s);
        }
        if(!player.level().isClientSide)refresh(player);
    }

    private static void endCharge(ServerPlayer p,State s,boolean blocked){
        if(s.charge<=0)return;
        s.charge=0;
        ColossusCombatNetwork.pose(p,ColossusCombatNetwork.CHARGE_END);
        if(blocked){
            velocity(p,new Vec3(0,Math.min(0,p.getDeltaMovement().y),0));
            p.serverLevel().playSound(null,p.blockPosition(),SoundEvents.IRON_GOLEM_DAMAGE,SoundSource.PLAYERS,.72f,.70f);
            ColossusCombatNetwork.pose(p,ColossusCombatNetwork.CHARGE_HIT);
        }
    }
    private static boolean brittle(ServerPlayer p,net.minecraft.core.BlockPos at,
                                    net.minecraft.world.level.block.state.BlockState state){
        var w=p.serverLevel();
        float hardness=state.getDestroySpeed(w,at);
        return hardness>=0&&hardness<35&&!state.hasBlockEntity()&&state.getFluidState().isEmpty()
            &&!state.is(net.minecraft.world.level.block.Blocks.OBSIDIAN)&&!state.is(net.minecraft.world.level.block.Blocks.CRYING_OBSIDIAN)
            &&p.mayInteract(w,at)&&w.getWorldBorder().isWithinBounds(at);
    }

    // Test the next movement in order. Do not mine alongside the player or through a blocking wall.
    private static boolean clearChargePath(ServerPlayer p,State s,Vec3 movement){
        var w=p.serverLevel();
        var hull=p.getBoundingBox().deflate(.023);
        boolean burst=false;
        boolean roundShields=IceWallEntity.hasRoundShields(w);
        for(int i=1;i<=5;i++){
            var ahead=hull.move(movement.scale(i/5.0));
            var contacts=new java.util.ArrayList<net.minecraft.core.BlockPos>();
            var states=new java.util.ArrayList<net.minecraft.world.level.block.state.BlockState>();
            for(var pos:net.minecraft.core.BlockPos.betweenClosed(
                net.minecraft.core.BlockPos.containing(ahead.minX,ahead.minY,ahead.minZ),
                net.minecraft.core.BlockPos.containing(ahead.maxX,ahead.maxY,ahead.maxZ))){
                if(!w.hasChunkAt(pos))return false;
                var state=w.getBlockState(pos);
                if(state.isAir())continue;
                double forward=(pos.getX()+.5-p.getX())*s.direction.x+(pos.getZ()+.5-p.getZ())*s.direction.z;
                if(forward<.18)continue;
                boolean touches=state.getCollisionShape(w,pos,net.minecraft.world.phys.shapes.CollisionContext.of(p)).toAabbs().stream()
                    .anyMatch(box->box.move(pos.getX(),pos.getY(),pos.getZ()).intersects(ahead));
                if(!touches)continue;
                if(!brittle(p,pos,state))return false;
                contacts.add(pos.immutable());states.add(state);
            }
            if(contacts.size()>s.breakBudget)return false;
            for(int j=0;j<contacts.size();j++){
                var pos=contacts.get(j);var state=states.get(j);
                // Use the normal player path so game mode, spawn protection and Forge claim hooks still apply.
                if(!p.gameMode.destroyBlock(pos))return false;
                s.breakBudget--;
                w.levelEvent(2001,pos,net.minecraft.world.level.block.Block.getId(state));
                if(!burst){
                    burst=true;
                    var sound=state.getSoundType(w,pos,p);
                    w.playSound(null,pos,sound.getBreakSound(),SoundSource.BLOCKS,.94f,.77f);
                    ColossusCombatNetwork.pose(p,ColossusCombatNetwork.CHARGE_HIT);
                }
            }
            if (roundShields) {
                // Only the real .67-block movement threatens the disc, not the .82-block
                // preflight used for breaking terrain. An unbreakable block returned above.
                var impactHull=hull.move(movement.scale(Math.min(i/5.0,.67/.82)));
                var shapes=new java.util.ArrayList<net.minecraft.world.phys.shapes.VoxelShape>();
                for(var shield:w.getEntitiesOfClass(IceWallEntity.class,impactHull,
                        v->v.roundShield()&&!v.isRemoved()&&v.remainingTicks()>0)){
                    shapes.clear();
                    shield.appendShieldCollisions(impactHull,shapes);
                    if(!shapes.isEmpty()&&s.shieldHits.add(shield.getId())&&shield.damageRoundShield(24f)&&!burst){
                        burst=true;
                        ColossusCombatNetwork.pose(p,ColossusCombatNetwork.CHARGE_HIT);
                    }
                }
            }
        }
        return true;
    }

    private static void tickCharge(ServerPlayer p,State s){
        if(p.isPassenger()||!p.isAlive()||p.isInWaterOrBubble()){endCharge(p,s,false);return;}
        Vec3 d=s.direction;
        Vec3 movement=d.scale(.67);
        if(!clearChargePath(p,s,d.scale(.82))){endCharge(p,s,true);return;}
        velocity(p,movement.add(0,Math.min(.05,p.getDeltaMovement().y),0));
        var area=p.getBoundingBox().inflate(.26,.14,.26).expandTowards(d.scale(.6));
        for(var target:p.level().getEntitiesOfClass(LivingEntity.class,area,v->enemy(p,v)&&p.hasLineOfSight(v))){
            if(s.hit.size()>=4)break;
            if(s.hit.add(target.getId())&&target.hurt(p.damageSources().playerAttack(p),chargeOrStompDamage(p,6))){
                target.knockback(.85,-d.x,-d.z);
                p.serverLevel().playSound(null,target.blockPosition(),SoundEvents.IRON_GOLEM_ATTACK,SoundSource.PLAYERS,.86f,.82f);
                p.serverLevel().sendParticles(ParticleTypes.CRIT,target.getX(),target.getY()+target.getBbHeight()*.55,target.getZ(),11,.26,.23,.26,.13);
                ColossusCombatNetwork.pose(p,ColossusCombatNetwork.CHARGE_HIT);
            }
        }
        if((s.charge&1)==0)p.serverLevel().sendParticles(ParticleTypes.CLOUD,
            p.getX()-d.x*.3,p.getY()+.13,p.getZ()-d.z*.3,4,.25,.05,.25,.013);
        if(s.charge==1)endCharge(p,s,false);else s.charge--;
    }

    private static void groundImpact(ServerPlayer p){
        var w=p.serverLevel();Vec3 at=p.position();
        w.playSound(null,p.blockPosition(),SoundEvents.GENERIC_EXPLODE,SoundSource.PLAYERS,.82f,.68f);
        w.playSound(null,p.blockPosition(),SoundEvents.IRON_GOLEM_ATTACK,SoundSource.PLAYERS,1.03f,.65f);
        var floor=w.getBlockState(p.getOnPos());
        if(!floor.isAir()){
            var dust=new net.minecraft.core.particles.BlockParticleOption(ParticleTypes.BLOCK,floor);
            w.sendParticles(dust,at.x,at.y+.18,at.z,24,.51,.12,.51,.16);
        }
        w.sendParticles(ParticleTypes.POOF,at.x,at.y+.18,at.z,13,.55,.07,.55,.10);
        ColossusGroundWave.broadcast(p);
    }
    private static void stomp(ServerPlayer p){
        ServerLevel w=p.serverLevel();
        Vec3 origin=p.position();
        groundImpact(p);
        w.getEntitiesOfClass(LivingEntity.class,p.getBoundingBox().inflate(3.1,.4,3.1),
                v->enemy(p,v)&&v.distanceToSqr(p)<=3.1*3.1&&p.hasLineOfSight(v)).stream()
            .sorted(Comparator.comparingDouble(p::distanceToSqr)).limit(6).forEach(v->{
                if(v.hurt(w.damageSources().playerAttack(p),chargeOrStompDamage(p,5)))
                    v.knockback(.85,origin.x-v.getX(),origin.z-v.getZ());
            });
    }

    private static void onFall(net.minecraftforge.event.entity.living.LivingFallEvent e){
        if(!(e.getEntity() instanceof ServerPlayer p)||!p.isAlive()||!steel(p)||!powered(p)
            ||p.isSpectator()||p.isPassenger()||p.getAbilities().flying||p.isInWaterOrBubble()
            ||!Float.isFinite(e.getDistance())||e.getDistance()<6f||e.getDamageMultiplier()<=0)return;
        var w=p.serverLevel();
        var ground=p.getOnPos();
        var surface=w.getBlockState(ground);
        if(!surface.getFluidState().isEmpty()||surface.getCollisionShape(w,ground).isEmpty()
            ||surface.is(net.minecraft.world.level.block.Blocks.SLIME_BLOCK))return;
        var s=STATE.computeIfAbsent(p,k->new State());
        long now=w.getGameTime();
        if(s.lastLandingImpact==now)return;
        s.lastLandingImpact=now;
        s.stompAt=0;endCharge(p,s,false);
        if(s.punchAt>=0)stopPunch(p,s);
        float distance=e.getDistance();
        boolean heavy=distance>=16f;
        double radius=heavy?3.1:1.4;
        float damage=heavy?Math.min(18f,11f+(distance-16f)*.4f):4f+(distance-6f)*.50f;
        Vec3 origin=p.position();
        if(!heavy)w.playSound(null,p.blockPosition(),SoundEvents.IRON_GOLEM_STEP,SoundSource.PLAYERS,.88f,.69f);
        w.sendParticles(new net.minecraft.core.particles.BlockParticleOption(ParticleTypes.BLOCK,surface),
            origin.x,origin.y+.06,origin.z,heavy?25:10,heavy?.64:.30,.12,heavy?.64:.30,.10);
        if(heavy)groundImpact(p);
        for(var target:w.getEntitiesOfClass(LivingEntity.class,p.getBoundingBox().inflate(radius,.4,radius),
            v->enemy(p,v)&&Math.abs(v.getY()-origin.y)<1.5&&v.distanceToSqr(p)<=radius*radius&&p.hasLineOfSight(v))
            .stream().sorted(Comparator.comparingDouble(p::distanceToSqr)).limit(heavy?8:3).toList()){
            if(target.hurt(p.damageSources().playerAttack(p),damage))target.knockback(heavy?1.0:.53,origin.x-target.getX(),origin.z-target.getZ());
        }
    }
    private static float chargeOrStompDamage(ServerPlayer p,float damage){
        // Preserve the previous skill balance; stronger fists are for basic attacks.
        return damage+(p.getMainHandItem().isEmpty()?3:0);
    }
    private static void onHurt(LivingHurtEvent e){
        if(e.getEntity() instanceof ServerPlayer p&&steel(p)){
            var source=e.getSource();
            if(source.is(DamageTypes.FALL)&&e.getAmount()>0)
                e.setAmount(Math.min(3f,e.getAmount()*.12f));
            if(source.getEntity() instanceof LivingEntity attacker){
                if(source.getDirectEntity()==attacker&&!source.is(net.minecraft.tags.DamageTypeTags.BYPASSES_ARMOR))
                    e.setAmount(e.getAmount()*.55f);
                State s=STATE.get(p);
                if(s!=null&&p.level().getGameTime()<s.guardUntil)e.setAmount(e.getAmount()*.4f);
            }
        }
    }
}
