package dev.xgeneration.xavier;

import dev.xgeneration.XGeneration;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.*;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.*;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.*;
import net.minecraftforge.event.entity.player.*;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.*;
import net.minecraftforge.registries.DeferredRegister;
import net.threetag.palladium.power.*;
import net.threetag.palladium.power.ability.*;
import net.threetag.palladium.util.property.IntegerProperty;

import java.util.*;

public final class XavierAbility extends Ability {
    private static final String SPIRIT="XG_XavierSpirit";
    private static final DeferredRegister<Ability> REG=DeferredRegister.create(Ability.REGISTRY.getRegistryKey(),XGeneration.ID);
    private static final IntegerProperty SLOT=(IntegerProperty)new IntegerProperty("slot").configurable("Xavier skill slot");
    private static final net.minecraft.resources.ResourceKey<net.minecraft.world.damagesource.DamageType> DAMAGE=ResourceKey.create(Registries.DAMAGE_TYPE,XGeneration.id("mental_damage"));
    private static final int[] CD={60,140,440,480,0,640};
    private static final Map<ServerPlayer,State> STATES=new WeakHashMap<>();
    private record Wave(ResourceKey<Level> dim,Vec3 start,Vec3 dir,long tick,double reach,Set<UUID> visited){}
    private static final class State{
        final long[] cooldown=new long[6],pressed=new long[6];
        final Map<UUID,Integer> exposure=new HashMap<>();
        final List<Wave> waves=new ArrayList<>();
        UUID lock,suppress,fieldLock;
        long spirit,pressure,domain;
        State(){Arrays.fill(pressed,Long.MIN_VALUE);}
    }
    public XavierAbility(){withProperty(SLOT,0);}
    public static void init(IEventBus mod){
        REG.register("xavier_power",XavierAbility::new);REG.register(mod);XavierFx.register();
        var b=MinecraftForge.EVENT_BUS;
        b.addListener(XavierAbility::playerTick);b.addListener(XavierAbility::livingTick);
        b.addListener(EventPriority.HIGHEST,XavierAbility::onDamage);
        b.addListener(EventPriority.HIGHEST,XavierAbility::interact);
        b.addListener(EventPriority.HIGHEST,XavierAbility::interactSpecific);
        b.addListener(EventPriority.HIGHEST,XavierAbility::rightBlock);
        b.addListener(EventPriority.HIGHEST,XavierAbility::leftBlock);
        b.addListener(EventPriority.HIGHEST,XavierAbility::item);
        b.addListener(EventPriority.HIGHEST,XavierAbility::attackEntity);
        b.addListener(EventPriority.HIGHEST,XavierAbility::pickup);
        b.addListener(EventPriority.HIGHEST,XavierAbility::travel);
        b.addListener(XavierAbility::logout);b.addListener(XavierAbility::join);
        b.addListener(XavierAbility::changed);
        b.addListener(XavierAbility::stop);
        b.addListener(XavierArena::deathDrops);
    }
    public static boolean powered(LivingEntity e){return e!=null&&PowerUtil.hasPower(e,XGeneration.id("xavier"));}
    public static boolean ghost(LivingEntity e){return e.getPersistentData().contains(SPIRIT);}
    public static boolean restricted(LivingEntity e){return ghost(e)||XavierArena.restricted(e);}
    public static boolean inDuel(LivingEntity a,LivingEntity b){return XavierArena.validPair(a,b);}
    public static boolean opponentSpell(LivingEntity a,LivingEntity b,float amount){
        return inDuel(a,b)&&hit(a,b,amount);
    }
    private static long now(ServerPlayer p){return p.server.overworld().getGameTime();}
    private static void tell(ServerPlayer p,String key,Object... args){p.displayClientMessage(Component.translatable("message.xgeneration.xavier."+key,args),true);}
    @Override public void firstTick(LivingEntity e,AbilityInstance i,IPowerHolder h,boolean enabled){
        if(enabled&&e instanceof ServerPlayer p)cast(p,i.getProperty(SLOT));
    }
    @Override public void tick(LivingEntity e,AbilityInstance i,IPowerHolder h,boolean enabled){
        if(!(e instanceof ServerPlayer p)||p.connection==null)return;
        int s=i.getProperty(SLOT);var state=STATES.get(p);
        if(s<0||s>=CD.length)return;
        int remaining=state==null?0:(int)Math.max(0,state.cooldown[s]-now(p));
        if(i.cooldown!=remaining||i.maxCooldown!=(remaining==0?0:CD[s])){
            i.cooldown=remaining;i.maxCooldown=remaining==0?0:CD[s];i.syncState(p);
        }
    }
    static boolean cast(ServerPlayer p,int slot){
        if(slot<0||slot>=CD.length||!p.isAlive()||p.isSpectator()||ghost(p)||!powered(p))return false;
        var duel=XavierArena.get(p);
        if(XavierArena.restricted(p)&&(duel==null||slot==2||slot==3||slot==4))return false;
        var s=STATES.computeIfAbsent(p,q->new State());long t=now(p);
        if(s.pressed[slot]==t||s.cooldown[slot]>t)return false;
        s.pressed[slot]=t;
        var locked=target(p,s.lock);var aimed=locked==null?aim(p,48):locked;
        if(duel!=null&&aimed!=duel.opponent(p))aimed=duel.opponent(p);
        switch(slot){
            case 0 -> {
                Vec3 a=p.getEyePosition().add(0,-.26,0), dir=aimed!=null&&(locked!=null||duel!=null)?center(aimed).subtract(a).normalize():p.getLookAngle();
                var end=clip(p,a,a.add(dir.scale(42)));
                var visited=new HashSet<UUID>();
                if(aimed!=null&&(locked!=null||duel!=null)){
                    strike(p,aimed,dir);visited.add(aimed.getUUID());
                }
                s.waves.add(new Wave(p.level().dimension(),a,dir,t,a.distanceTo(end),visited));
                XavierFx.broadcast(p,0,a,end,0,20);
            }
            case 1 -> {
                if(aimed==null){tell(p,"no_target");return false;}
                s.suppress=aimed.getUUID();s.pressure=t+80;
                hit(p,aimed,3.5f);
                XavierFx.broadcast(p,1,p.getEyePosition(),center(aimed),aimed.getId(),80);
            }
            case 2 -> {
                if(!beginSpirit(p,s,t))return false;
            }
            case 3 -> {
                if(aimed==null||!XavierArena.start(p,aimed,t)){tell(p,"no_arena");return false;}
                s.waves.clear();s.pressure=0;s.domain=0;s.exposure.clear();s.lock=null;XavierFx.local(p,3,0,0);
                tell(p,"arena",10);
            }
            case 4 -> {
                if(s.lock!=null){s.lock=null;XavierFx.local(p,3,0,0);tell(p,"unlocked");}
                else{
                    if(aimed==null){tell(p,"no_target");return false;}
                    s.lock=aimed.getUUID();XavierFx.local(p,3,aimed.getId(),0);tell(p,"locked",aimed.getDisplayName());
                }
            }
            case 5 -> {
                s.domain=t+80;s.exposure.clear();s.fieldLock=s.lock;
                XavierFx.broadcast(p,2,p.position(),p.position(),locked==null?0:locked.getId(),80);
            }
            default -> {return false;}
        }
        s.cooldown[slot]=t+CD[slot];
        var sound=switch(slot){
            case 0 -> net.minecraft.sounds.SoundEvents.EVOKER_PREPARE_ATTACK;
            case 2,3 -> net.minecraft.sounds.SoundEvents.RESPAWN_ANCHOR_DEPLETE.value();
            case 5 -> net.minecraft.sounds.SoundEvents.BEACON_ACTIVATE;
            default -> net.minecraft.sounds.SoundEvents.AMETHYST_BLOCK_CHIME;
        };
        p.serverLevel().playSound(null,p.blockPosition(),sound,net.minecraft.sounds.SoundSource.PLAYERS,.55f,slot==5?.66f:slot==4?1.37f:.89f);
        return true;
    }
    static Vec3 center(LivingEntity e){return e.getBoundingBox().getCenter();}
    private static Vec3 clip(ServerPlayer p,Vec3 a,Vec3 b){
        return p.level().clip(new ClipContext(a,b,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p)).getLocation();
    }
    private static DamageSource source(LivingEntity p){
        return new DamageSource(p.level().registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).getHolderOrThrow(DAMAGE),p);
    }
    private static boolean hit(LivingEntity p,LivingEntity e,float amount){return e.hurt(source(p),amount);}
    private static boolean legal(ServerPlayer p,LivingEntity e){
        if(e==null||e==p||!e.isAlive()||e.isRemoved()||e.isInvulnerable()||e.isSpectator()||e.level()!=p.level()||ghost(e))return false;
        if(XavierArena.get(p)!=null||XavierArena.restricted(e))return inDuel(p,e);
        if(e.isAlliedTo(p)||p.isAlliedTo(e)||e instanceof OwnableEntity own&&own.getOwnerUUID()!=null)return false;
        return !(e instanceof ServerPlayer sp)||!sp.isCreative()&&p.canHarmPlayer(sp);
    }
    private static boolean hostile(ServerPlayer p,LivingEntity e,UUID locked){
        return legal(p,e)&&(inDuel(p,e)||e.getUUID().equals(locked)||e instanceof Enemy&&!(e instanceof NeutralMob)||e instanceof Mob m&&m.getTarget()==p||p.getLastHurtByMob()==e);
    }
    private static LivingEntity target(ServerPlayer p,UUID id){
        var e=id==null?null:p.serverLevel().getEntity(id);
        return e instanceof LivingEntity l&&legal(p,l)?l:null;
    }
    private static LivingEntity aim(ServerPlayer p,double distance){
        Vec3 a=p.getEyePosition(),b=clip(p,a,a.add(p.getLookAngle().scale(distance)));
        LivingEntity out=null;double best=Double.MAX_VALUE;
        for(var e:p.serverLevel().getEntitiesOfClass(LivingEntity.class,new AABB(a,b).inflate(1),e->legal(p,e))){
            var at=e.getBoundingBox().inflate(.21).clip(a,b);
            if(at.isPresent()&&at.get().distanceToSqr(a)<best){out=e;best=at.get().distanceToSqr(a);}
        }
        return out;
    }
    private static void strike(ServerPlayer p,LivingEntity e,Vec3 dir){
        if(hit(p,e,9)&&!XavierArena.restricted(p)){
            var horizontal=new Vec3(dir.x,0,dir.z).normalize();
            e.push(horizontal.x*1.08,.66,horizontal.z*1.08);e.hurtMarked=true;
        }
    }
    private static void wave(ServerPlayer p,State s,long t){
        var it=s.waves.iterator();
        while(it.hasNext()){
            var w=it.next();double front=Math.min(w.reach,(t-w.tick)*2.4),tail=Math.max(0,front-3);
            if(!w.dim.equals(p.level().dimension())||t-w.tick>Math.ceil(w.reach/2.4)+1){it.remove();continue;}
            Vec3 a=w.start.add(w.dir.scale(tail)),b=w.start.add(w.dir.scale(front));
            for(var e:p.serverLevel().getEntitiesOfClass(LivingEntity.class,new AABB(a,b).inflate(2.55),
                e->hostile(p,e,s.lock)&&!w.visited.contains(e.getUUID()))){
                Vec3 off=center(e).subtract(w.start);double along=off.dot(w.dir);
                if(along<tail-1||along>front+1||off.subtract(w.dir.scale(along)).lengthSqr()>6.25)continue;
                if(p.serverLevel().clip(new ClipContext(w.start,center(e),ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p)).getType()!=HitResult.Type.MISS)continue;
                w.visited.add(e.getUUID());strike(p,e,w.dir);
            }
        }
    }
    private static void field(ServerPlayer p,State s,long t){
        var set=p.serverLevel().getEntitiesOfClass(LivingEntity.class,p.getBoundingBox().inflate(18),
            e->e.distanceToSqr(p)<=324&&hostile(p,e,s.fieldLock));
        var linked=target(p,s.fieldLock);
        if(linked!=null&&!set.contains(linked))set.add(linked);
        for(var e:set){
            int elapsed=s.exposure.merge(e.getUUID(),1,Integer::sum);
            if(!XavierArena.restricted(p)){
                // Vanilla Slowness VII would reduce 105%; use a temporary exact -90% movement modifier.
                slow(e,t);
            }
            if(elapsed%4==0)hit(p,e,2.0f);
            if(e.isAlive()&&elapsed>=40&&e.getHealth()<e.getMaxHealth()*.30f)hit(p,e,Float.MAX_VALUE/2);
        }
    }
    private static final UUID SLOW_ID=UUID.fromString("bf8996c4-ee90-4def-97a8-5c3e567b1847");
    private static final Map<LivingEntity,Long> SLOWED=new WeakHashMap<>();
    private static void slow(LivingEntity e,long t){
        var a=e.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED);
        if(a!=null){
            if(a.getModifier(SLOW_ID)==null)a.addTransientModifier(new net.minecraft.world.entity.ai.attributes.AttributeModifier(
                SLOW_ID,"Xavier astral suppression",-.90,net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.MULTIPLY_TOTAL));
            SLOWED.put(e,t+2);
        }
    }
    private static boolean beginSpirit(ServerPlayer p,State s,long t){
        if(p.isPassenger()||p.isSleeping()||XavierArena.restricted(p))return false;
        var backup=new CompoundTag();
        backup.putInt("mode",p.gameMode.getGameModeForPlayer().getId());backup.putFloat("speed",p.getAbilities().getFlyingSpeed());
        backup.putBoolean("flying",p.getAbilities().flying);backup.putBoolean("invisible",p.isInvisible());backup.putDouble("x",p.getX());backup.putDouble("y",p.getY());backup.putDouble("z",p.getZ());
        p.closeContainer();p.stopUsingItem();
        // Set spectator before the state marker so Forge's game-mode event sees the requested transition.
        if(!p.setGameMode(GameType.SPECTATOR))return false;
        p.getPersistentData().put(SPIRIT,backup);
        p.getAbilities().setFlyingSpeed(.18f);p.onUpdateAbilities();p.setCamera(p);p.fallDistance=0;
        s.spirit=t+200;s.lock=null;s.pressure=s.domain=0;s.exposure.clear();s.waves.clear();
        XavierFx.local(p,3,0,0);XavierFx.local(p,4,0,200);tell(p,"spirit",10);
        return true;
    }
    private static void leaveSpirit(ServerPlayer p){
        if(!ghost(p))return;
        var saved=p.getPersistentData().getCompound(SPIRIT);p.getPersistentData().remove(SPIRIT);
        p.setCamera(p);
        Vec3 end=null;var current=p.position();
        for(int n=0;n<=8;n++){
            Vec3 at=current.add(0,n,0);
            if(at.y<p.level().getMaxBuildHeight()-2&&at.y>p.level().getMinBuildHeight()&&
               p.serverLevel().hasChunkAt(BlockPos.containing(at))&&p.serverLevel().getWorldBorder().isWithinBounds(BlockPos.containing(at))&&
               p.level().noCollision(p,p.getBoundingBox().move(at.subtract(current)))&&!p.level().containsAnyLiquid(p.getBoundingBox().move(at.subtract(current)))){end=at;break;}
        }
        if(end==null)end=new Vec3(saved.getDouble("x"),saved.getDouble("y"),saved.getDouble("z"));
        p.connection.teleport(end.x,end.y,end.z,p.getYRot(),p.getXRot());
        p.setGameMode(GameType.byId(saved.getInt("mode")));p.noPhysics=p.isSpectator();p.setInvisible(p.isSpectator()||saved.getBoolean("invisible"));
        p.getAbilities().setFlyingSpeed(saved.getFloat("speed"));
        p.getAbilities().flying=p.getAbilities().mayfly&&saved.getBoolean("flying");p.onUpdateAbilities();
        p.setDeltaMovement(Vec3.ZERO);p.fallDistance=0;
        var s=STATES.get(p);if(s!=null)s.spirit=0;
        XavierFx.local(p,4,0,0);
    }
    private static void playerTick(TickEvent.PlayerTickEvent ev){
        if(ev.phase!=TickEvent.Phase.END||!(ev.player instanceof ServerPlayer p))return;
        var s=STATES.get(p);long t=now(p);
        if(ghost(p)){
            if(s==null||t>=s.spirit||!powered(p)||!p.isAlive()||!p.isSpectator()){leaveSpirit(p);return;}
            if(p.getCamera()!=p)p.setCamera(p);
            if(!p.getAbilities().flying){p.getAbilities().flying=true;p.onUpdateAbilities();}
            p.fallDistance=0;
            if(t%20==0)tell(p,"spirit",(s.spirit-t+19)/20);
            return;
        }
        if(s==null)return;
        if(!powered(p)||!p.isAlive()){
            XavierArena.end(XavierArena.get(p));
            STATES.remove(p);XavierFx.local(p,3,0,0);return;
        }
        var locked=target(p,s.lock);
        if(locked!=null){
            // Server owns the facing for casts; the client cue does the same on camera input.
            Vec3 d=center(locked).subtract(p.getEyePosition());
            float yaw=(float)Math.toDegrees(Math.atan2(-d.x,d.z)),pitch=(float)-Math.toDegrees(Math.atan2(d.y,d.horizontalDistance()));
            p.setYRot(yaw);p.setYHeadRot(yaw);p.setXRot(pitch);
            if(t%20==0)XavierFx.local(p,3,locked.getId(),0);
        }else if(s.lock!=null){s.lock=null;XavierFx.local(p,3,0,0);}
        if(s.pressure>t&&t%8==0){var e=target(p,s.suppress);if(e!=null)hit(p,e,3.5f);}
        if(s.domain>t)field(p,s,t);
        if(!s.waves.isEmpty())wave(p,s,t);
    }
    private static void livingTick(LivingEvent.LivingTickEvent ev){
        var e=ev.getEntity();if(!(e.level() instanceof ServerLevel world))return;
        long t=world.getServer().overworld().getGameTime();Long until=SLOWED.get(e);
        if(until!=null&&t>=until){
            var a=e.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED);
            if(a!=null)a.removeModifier(SLOW_ID);
            SLOWED.remove(e);
        }
        if(XavierArena.restricted(e)||e.getPersistentData().contains(XavierArena.RETURN)){
            XavierArena.tick(e,t);
            var duel=XavierArena.get(e);
            if(duel!=null&&t%20==0&&e instanceof ServerPlayer p)tell(p,"arena",(duel.until-t+19)/20);
        }
    }
    private static void onDamage(LivingAttackEvent e){
        if(e.getEntity().level().isClientSide)return;
        var a=e.getSource().getEntity();var v=e.getEntity();
        if(ghost(v)||a instanceof LivingEntity l&&ghost(l)){e.setCanceled(true);return;}
        if(XavierArena.restricted(v)||a instanceof LivingEntity l&&XavierArena.restricted(l)){
            if(!e.getSource().is(DAMAGE)||!(a instanceof LivingEntity l)||!inDuel(l,v))e.setCanceled(true);
        }
    }
    private static void interact(PlayerInteractEvent.EntityInteract e){if(restricted(e.getEntity()))e.setCanceled(true);}
    private static void interactSpecific(PlayerInteractEvent.EntityInteractSpecific e){if(restricted(e.getEntity()))e.setCanceled(true);}
    private static void rightBlock(PlayerInteractEvent.RightClickBlock e){if(restricted(e.getEntity()))e.setCanceled(true);}
    private static void leftBlock(PlayerInteractEvent.LeftClickBlock e){if(restricted(e.getEntity()))e.setCanceled(true);}
    private static void item(PlayerInteractEvent.RightClickItem e){if(restricted(e.getEntity()))e.setCanceled(true);}
    private static void attackEntity(AttackEntityEvent e){if(restricted(e.getEntity()))e.setCanceled(true);}
    private static void pickup(EntityItemPickupEvent e){if(restricted(e.getEntity()))e.setCanceled(true);}
    private static void travel(net.minecraftforge.event.entity.EntityTravelToDimensionEvent e){
        // Normal portals must not bypass spirit restrictions. Arena travel itself uses controlled teleportation.
        if(e.getEntity() instanceof LivingEntity l&&ghost(l))e.setCanceled(true);
    }
    private static void changed(PlayerEvent.PlayerChangedDimensionEvent ev){
        if(ev.getEntity() instanceof ServerPlayer p){
            if(ghost(p))leaveSpirit(p);
            var s=STATES.get(p);
            if(s!=null){s.waves.clear();s.lock=null;s.pressure=0;s.domain=0;XavierFx.local(p,3,0,0);}
        }
    }
    private static void logout(PlayerEvent.PlayerLoggedOutEvent ev){
        if(ev.getEntity() instanceof ServerPlayer p){leaveSpirit(p);XavierArena.end(XavierArena.get(p));STATES.remove(p);}
    }
    private static void join(PlayerEvent.PlayerLoggedInEvent ev){
        if(ev.getEntity() instanceof ServerPlayer p&&ghost(p))leaveSpirit(p);
    }
    private static void stop(ServerStoppingEvent ev){
        for(var p:ev.getServer().getPlayerList().getPlayers()){leaveSpirit(p);XavierArena.end(XavierArena.get(p));}
        STATES.clear();SLOWED.clear();
    }
}
