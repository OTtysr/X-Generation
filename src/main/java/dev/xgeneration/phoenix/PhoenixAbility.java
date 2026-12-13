package dev.xgeneration.phoenix;

import dev.xgeneration.XGeneration;
import static dev.xgeneration.phoenix.PhoenixFx.Kind.*;
import net.minecraft.core.BlockPos;


import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.*;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.*;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.threetag.palladium.power.IPowerHolder;
import net.threetag.palladium.power.ability.Ability;
import net.threetag.palladium.power.ability.AbilityInstance;
import net.threetag.palladium.util.property.IntegerProperty;
import java.util.*;

public final class PhoenixAbility extends Ability {
    static final int FORM_TICKS=3600, WINDOW=200, DESCEND=100, AUTO_DESCEND=200, AUTO_STACKS=8;
    static final int REBIRTH=2400;
    private static final int[] GREEN_CD={0,220,28,12,200,90,240},RED_CD={0,100,75,130,300};
    static final String FORM="XG_PhoenixFormUntil",REBORN="XG_PhoenixRebirthUntil";
    static final ResourceKey<DamageType> COSMIC=ResourceKey.create(Registries.DAMAGE_TYPE,XGeneration.id("cosmic_phoenix_fire"));
    private static final DeferredRegister<Ability> REG=DeferredRegister.create(Ability.REGISTRY.getRegistryKey(),XGeneration.ID);
    private static final net.threetag.palladium.util.property.PalladiumProperty<Integer> SLOT=new IntegerProperty("slot").configurable("Phoenix skill slot");
    private static final Map<ServerPlayer,State> STATES=new WeakHashMap<>();
    private static final Map<Mob,Hold> FROZEN=new WeakHashMap<>();
    private static final Map<Mob,Turned> TURNED=new WeakHashMap<>();
    private static final Map<Mob,Long> MARKS=new WeakHashMap<>();
    private static final Set<String> STRUCTURE=Set.of("planks","bricks","brick","stone","cobblestone","masonry","terracotta","concrete","glass","stairs","slab","fence","wall","door","pillar","quartz","tiles","copper");
    record Hold(UUID owner,Vec3 point,long until,boolean noAi,boolean noGravity){}
    record Turned(UUID owner,long until){}
    record Ghost(BlockState block,Vec3 offset,Display.BlockDisplay view){}
    static final class State {
        final long[] green=new long[7],red=new long[7],press=new long[7];
        long anger, lastHit=Long.MIN_VALUE, descent, reflect, breath, afterFall;
        Mob grabbed; boolean oldGravity; long carryUntil;
        final List<Ghost> ghosts=new ArrayList<>();
        Vec3 collapsePoint,ghostStart,ghostEnd; long collapseEnd,ghostLand;
        State(){Arrays.fill(press,Long.MIN_VALUE);}
    }

    public PhoenixAbility(){withProperty(SLOT,0);}
    static void register(IEventBus mod){
        REG.register("phoenix_power",PhoenixAbility::new);
        REG.register(mod);
        var bus=MinecraftForge.EVENT_BUS;
        bus.addListener(PhoenixAbility::playerTick);
        bus.addListener(PhoenixAbility::mobTick);
        bus.addListener(PhoenixAbility::entityLoad);
        bus.addListener(EventPriority.HIGHEST,PhoenixAbility::attack);
        bus.addListener(EventPriority.LOW,PhoenixAbility::hurt);
        bus.addListener(EventPriority.HIGH,PhoenixAbility::death);
        bus.addListener(PhoenixAbility::fall);
        bus.addListener(PhoenixAbility::logout);
        bus.addListener(PhoenixAbility::dimension);
        bus.addListener(PhoenixAbility::clonePlayer);
        bus.addListener(PhoenixAbility::stop);
    }
    static State state(ServerPlayer p){return STATES.computeIfAbsent(p,v->new State());}
    static long now(ServerPlayer p){return p.server.overworld().getGameTime();}
    static boolean available(ServerPlayer p){return p.isAlive()&&!p.isSpectator()&&Phoenix.worn(p);}
    static boolean red(ServerPlayer p){return p.getPersistentData().getLong(FORM)>now(p);}
    static boolean descending(State s,long t){return t<s.descent;}
    static double bonus(long anger){return Math.log1p(anger*.18);}
    static long angerAfter(long stacks,long previous,long current){
        return previous==Long.MIN_VALUE || current-previous>WINDOW ? 0 : stacks==Long.MAX_VALUE ? stacks : stacks+1;
    }
    static boolean canCast(State s,boolean r,int slot,long t){
        if(slot<0||slot>=7||t==s.press[slot]||r&&(slot==0||slot>4))return false;
        return cooldownRemaining(s,r,slot,t)==0;
    }
    static int cooldownRemaining(State s,boolean red,int slot,long now){
        if(s==null||slot<=0||slot>=(red?RED_CD:GREEN_CD).length||red&&slot<4&&descending(s,now))return 0;
        return (int)Math.max(0,Math.min((red?RED_CD:GREEN_CD)[slot],(red?s.red:s.green)[slot]-now));
    }
    @Override public void tick(LivingEntity entity,AbilityInstance instance,IPowerHolder holder,boolean enabled){
        if(!(entity instanceof ServerPlayer p)||p.connection==null)return;
        int slot=instance.getProperty(SLOT);boolean red=red(p);
        int left=available(p)?cooldownRemaining(STATES.get(p),red,slot,now(p)):0;
        int max=left>0?(red?RED_CD:GREEN_CD)[slot]:0;
        // Palladium ticks its own static timer, and sends actual changes to the native skill bar.
        // If a cast misses, or Descent clears a slot, mirror the result instead of imposing a second cooldown.
        if(instance.cooldown!=left||instance.maxCooldown!=max){
            instance.cooldown=left;instance.maxCooldown=max;
            instance.syncState(p);
        }
    }
    static void descend(State s,long t,boolean auto){
        s.descent=Math.max(s.descent,t+(auto?AUTO_DESCEND:DESCEND));
        for(int i=1;i<=3;i++)s.red[i]=0;
        if(auto)s.anger=0;
    }
    static float amount(State s,long t,float base){
        return (float)(base*(1+bonus(s.anger)*1.52+(descending(s,t)?1.35:0)));
    }
    static double radius(State s,long t,double base){
        return base+9*bonus(s.anger)+(descending(s,t)?8:0);
    }
    private static void message(ServerPlayer p,String key,Object... args){
        p.displayClientMessage(Component.translatable("message.xgeneration.phoenix."+key,args),true);
    }
    @Override public void firstTick(LivingEntity e,AbilityInstance i,IPowerHolder h,boolean enabled){
        if(enabled&&e instanceof ServerPlayer p)cast(p,i.getProperty(SLOT));
    }
    static boolean cast(ServerPlayer p,int slot){
        if(dev.xgeneration.xavier.XavierAbility.restricted(p))return false;
        if(!available(p))return false;
        State s=state(p);long t=now(p);boolean r=red(p);
        if(!canCast(s,r,slot,t)) {
            if(slot>=0&&slot<7&&(r?s.red:s.green)[slot]>t&&s.press[slot]!=t)
                message(p,"cooldown",((r?s.red:s.green)[slot]-t+19)/20);
            return false;
        }
        s.press[slot]=t;
        if(slot==0){
            drop(p,s);s.anger=0;s.lastHit=Long.MIN_VALUE;s.reflect=0;
            PhoenixFx.track(p,CLEAR,0);
            p.getPersistentData().putLong(FORM,t+FORM_TICKS);
            message(p,"red",180);
            PhoenixFx.point(p,PhoenixFx.Kind.FORM,p.position(),1);

            return true;
        }
        if(r){
            switch(slot){
                case 1 -> {if(!chain(p,s,t))return false;}
                case 2 -> {s.breath=t+12; breath(p,s,t);}
                case 3 -> collapse(p,s,t);
                case 4 -> {descend(s,t,false);message(p,"descent",5);PhoenixFx.track(p,DESCENT,DESCEND);}
                default -> {return false;}
            }
            if(slot==4||!descending(s,t))s.red[slot]=t+RED_CD[slot];
        }else{
            switch(slot){
                case 1 -> stasis(p,s,t);
                case 2 -> step(p,s,t);
                case 3 -> {if(!control(p,s,t))return false;}
                case 4 -> enmity(p,s,t);
                case 5 -> impulse(p,s,t);
                case 6 -> {s.reflect=t+70+Math.round(45*bonus(s.anger));PhoenixFx.track(p,SHIELD,(int)(s.reflect-t));}
                default -> {return false;}
            }
            s.green[slot]=t+GREEN_CD[slot];
        }
        return true;
    }
    private static boolean hostile(ServerPlayer p,Mob m){
        return m.isAlive()&&!m.isSpectator()&&!m.isInvulnerable()&&m.level()==p.level()&&!m.isAlliedTo(p)&&!p.isAlliedTo(m)
            && !(m instanceof OwnableEntity a&&a.getOwnerUUID()!=null)
            && (m instanceof Enemy||m.getTarget()==p||TURNED.containsKey(m))
            && !m.getPersistentData().contains("VenomMinion");
    }
    private static List<Mob> mobs(ServerPlayer p,Vec3 at,double r){
        var out=p.serverLevel().getEntitiesOfClass(Mob.class,new AABB(at,at).inflate(r),m->hostile(p,m)&&m.distanceToSqr(at)<=r*r);
        out.sort(Comparator.comparingDouble(m->m.distanceToSqr(at)));
        return out;
    }
    private static HitResult block(ServerPlayer p,double distance){
        Vec3 a=p.getEyePosition(),b=a.add(p.getLookAngle().scale(distance));
        return p.serverLevel().clip(new ClipContext(a,b,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p));
    }
    private static Mob target(ServerPlayer p,double distance,boolean enemies){
        Vec3 a=p.getEyePosition(),b=block(p,distance).getLocation();
        Mob found=null;double nearest=Double.MAX_VALUE;
        AABB area=new AABB(a,b).inflate(1);
        for(Mob m:p.serverLevel().getEntitiesOfClass(Mob.class,area,x->x.isAlive()&&!x.isInvulnerable()
                &&!(x instanceof OwnableEntity o&&o.getOwnerUUID()!=null)&&(!enemies||hostile(p,x)))){
            var h=m.getBoundingBox().inflate(.22).clip(a,b);
            if(h.isPresent()&&h.get().distanceToSqr(a)<nearest){nearest=h.get().distanceToSqr(a);found=m;}
        }
        return found;
    }
    private static boolean clearPath(ServerPlayer p,Vec3 a,Vec3 b){
        return p.serverLevel().clip(new ClipContext(a,b,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p)).getType()==HitResult.Type.MISS;
    }
    static void stasis(ServerPlayer p,State s,long t){
        double r=radius(s,t,10);int n=0;
        var ids=new ArrayList<Integer>();
        for(Mob m:mobs(p,p.position(),r)){
            if(n++>=96)break;
            Hold old=FROZEN.get(m);
            if(old!=null&&!old.owner().equals(p.getUUID()))continue;
            FROZEN.put(m,new Hold(p.getUUID(),m.position(),t+100,old!=null?old.noAi():m.isNoAi(),old!=null?old.noGravity():m.isNoGravity()));
            MARKS.put(m,t+FORM_TICKS);pin(m,FROZEN.get(m));ids.add(m.getId());
        }
        PhoenixFx.send(p,SPACE,p.position(),p.position(),r,100,ids);
    }
    private static void pin(Mob m,Hold h){
        m.getPersistentData().putBoolean("XG_PhoenixHeld",true);
        m.getPersistentData().putBoolean("XG_PhoenixOldAI",h.noAi());
        m.getPersistentData().putBoolean("XG_PhoenixOldGravity",h.noGravity());
        m.setNoAi(true);m.setNoGravity(true);m.getNavigation().stop();
        // Keep stored coordinates without modifying dimensions or terrain.
        m.setPos(h.point().x,h.point().y,h.point().z);m.setDeltaMovement(Vec3.ZERO);m.hurtMarked=true;m.fallDistance=0;
    }
    private static void release(Mob m,Hold h){
        m.setNoAi(h.noAi());m.setNoGravity(h.noGravity());FROZEN.remove(m);
        m.getPersistentData().remove("XG_PhoenixHeld");m.getPersistentData().remove("XG_PhoenixOldAI");m.getPersistentData().remove("XG_PhoenixOldGravity");
    }
    private static void step(ServerPlayer p,State s,long t){
        Vec3 look=p.getLookAngle();
        Vec3 dst=block(p,14).getLocation();
        double d=p.getEyePosition().distanceTo(dst);
        Vec3 speed=(look.y<-.38&&d<5)?new Vec3(look.x*.48,.10,look.z*.48):
            look.scale(Math.min(2.26,Math.max(.48,(d-.65)*.22)));
        p.setDeltaMovement(speed);p.hurtMarked=true;p.fallDistance=0;s.afterFall=t+90;
        PhoenixFx.send(p,STEP,p.position().add(0,.12,0),p.position().add(speed.scale(3)),1,0);

    }
    static void enmity(ServerPlayer p,State s,long t){
        var list=mobs(p,p.position(),radius(s,t,11));int n=Math.min(36,list.size());
        for(int i=0;i<n;i++){
            var m=list.get(i);TURNED.put(m,new Turned(p.getUUID(),t+160));
            MARKS.put(m,t+FORM_TICKS);
            if(n>1)m.setTarget(list.get((i+1)%n));else m.setTarget(null);
            if(i<16)PhoenixFx.send(p,ENMITY,m.getEyePosition(),n>1?list.get((i+1)%n).getEyePosition():m.getEyePosition(),1,0);

        }
    }
    static void impulse(ServerPlayer p,State s,long t){
        Vec3 a=p.getEyePosition(),b=block(p,radius(s,t,22)).getLocation();
        PhoenixFx.send(p,IMPACT,a,b,radius(s,t,2.7),0);
        int count=0;
        double r=radius(s,t,2.7);
        for(Mob m:mobs(p,p.position(),radius(s,t,24))){
            if(count>=48)break;
            Vec3 c=m.getBoundingBox().getCenter();
            if(segment(c,a,b)>r*r||!clearPath(p,a,c))continue;
            m.hurt(p.damageSources().indirectMagic(p,p),amount(s,t,16));
            MARKS.put(m,t+FORM_TICKS);
            if(!FROZEN.containsKey(m)){m.setDeltaMovement(p.getLookAngle().scale(1.25).add(0,.28,0));m.hurtMarked=true;}
            count++;
        }
    }
    static double segment(Vec3 c,Vec3 a,Vec3 b){
        Vec3 d=b.subtract(a);double k=d.lengthSqr()<1e-9?0:Math.max(0,Math.min(1,c.subtract(a).dot(d)/d.lengthSqr()));
        return c.distanceToSqr(a.add(d.scale(k)));
    }
    static boolean chain(ServerPlayer p,State s,long t){
        Mob first=target(p,radius(s,t,27),true);
        if(first==null){
            var list=mobs(p,block(p,22).getLocation(),radius(s,t,5));
            first=list.stream().filter(m->clearPath(p,p.getEyePosition(),m.getBoundingBox().getCenter())).findFirst().orElse(null);
        }
        if(first==null)return false;
        Set<Mob> hit=new HashSet<>(),visited=new HashSet<>();
        Mob current=first;Vec3 from=p.getEyePosition();
        int limit=descending(s,t)?11:7;
        for(int hop=0;hop<limit&&current!=null;hop++){
            visited.add(current);
            Vec3 to=current.getBoundingBox().getCenter();PhoenixFx.send(p,CHAIN,from,to,1,0);
            if(hit.add(current))cosmic(p,current,amount(s,t,24));
            double reach=from.distanceTo(to)/2+1.1;
            for(Mob m:mobs(p,from.lerp(to,.5),reach)){
                Vec3 c=m.getBoundingBox().getCenter();
                if(segment(c,from,to)<.90&&clearPath(p,from,c)&&hit.add(m))cosmic(p,m,amount(s,t,12));
                if(hit.size()>=60)break;
            }
            from=to;Vec3 origin=to;
            var next=mobs(p,to,radius(s,t,9));
            current=next.stream().filter(m->!visited.contains(m)&&MARKS.getOrDefault(m,0L)>t
                &&clearPath(p,origin,m.getBoundingBox().getCenter())).findFirst().orElse(null);
            if(current==null)current=next.stream().filter(m->!visited.contains(m)
                &&clearPath(p,origin,m.getBoundingBox().getCenter())).findFirst().orElse(null);
        }
        return true;
    }
    private static void cosmic(ServerPlayer p,Mob m,float amt){
        var type=p.serverLevel().registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).getHolderOrThrow(COSMIC);
        m.hurt(new DamageSource(type,p,p),amt);
    }
    static void breath(ServerPlayer p,State s,long t){
        Vec3 a=p.getEyePosition(),b=block(p,radius(s,t,20)).getLocation();
        PhoenixFx.send(p,FIRE,a,b,radius(s,t,1.9),0);
        int n=0;
        for(Mob m:mobs(p,p.position(),radius(s,t,23))){
            Vec3 c=m.getBoundingBox().getCenter();
            if(segment(c,a,b)>Math.pow(radius(s,t,1.9),2)||!clearPath(p,a,c))continue;
            cosmic(p,m,amount(s,t,10));if(++n>=36)break;
        }
    }
    static void collapse(ServerPlayer p,State s,long t){
        HitResult hit=block(p,radius(s,t,29));
        Vec3 to=hit.getLocation().add(0,.55,0);
        if(hit instanceof BlockHitResult face&&hit.getType()!=HitResult.Type.MISS)
            to=to.add(Vec3.atLowerCornerOf(face.getDirection().getNormal()).scale(.38));
        s.collapsePoint=to;s.collapseEnd=t+34;
        PhoenixFx.point(p,COLLAPSE,hit.getLocation(),radius(s,t,13));

        pull(p,s,t,to);
    }
    private static void pull(ServerPlayer p,State s,long t,Vec3 to){
        int n=0;
        for(Mob m:mobs(p,to,radius(s,t,13))){
            if(!clearPath(p,to,m.getBoundingBox().getCenter()))continue;
            Hold h=FROZEN.get(m);if(h!=null&&h.owner().equals(p.getUUID()))release(m,h);
            if(!FROZEN.containsKey(m)){
                Vec3 d=to.subtract(m.getBoundingBox().getCenter());
                m.setDeltaMovement(d.scale(Math.min(.36,2.2/Math.max(1,d.length()))));m.hurtMarked=true;m.fallDistance=0;
                MARKS.put(m,t+FORM_TICKS);
            }
            if(n<7&&t%6==0)PhoenixFx.send(p,INWARD,m.getBoundingBox().getCenter(),to,1,0);
            if(++n>=96)break;
        }
    }
    private static boolean control(ServerPlayer p,State s,long t){
        if(s.grabbed!=null||!s.ghosts.isEmpty()){
            Vec3 end=block(p,radius(s,t,32)).getLocation();
            if(s.grabbed!=null&&s.grabbed.isAlive()){
                Mob m=s.grabbed;PhoenixFx.send(p,THROW,m.getBoundingBox().getCenter(),end,1.35,0);m.setNoGravity(s.oldGravity);s.grabbed=null;
                m.setDeltaMovement(p.getLookAngle().scale(2.15).add(0,.17,0));m.hurtMarked=true;
            }
            if(!s.ghosts.isEmpty()){
                if(s.ghostLand>t)return false;
                s.ghostStart=s.ghosts.get(0).view().position();s.ghostEnd=end;s.ghostLand=t+8;syncControl(p,s,13);
                PhoenixFx.send(p,THROW,s.ghostStart,end,Math.min(5,1+s.ghosts.size()*.05),0);
                return true;
            }
            drop(p,s);return true;
        }
        Mob m=target(p,radius(s,t,24),false);
        if(m!=null){
            Hold h=FROZEN.get(m);
            if(h!=null&&!h.owner().equals(p.getUUID()))return false;
            if(h!=null){
                release(m,h);
                PhoenixFx.send(p,LOCK,p.position(),m.position(),1,0,List.of(m.getId()));
            }
            s.grabbed=m;s.oldGravity=m.isNoGravity();s.carryUntil=t+200;
            syncControl(p,s,20);
            MARKS.put(m,t+FORM_TICKS);return true;
        }
        if(!(block(p,radius(s,t,24)) instanceof BlockHitResult h)||h.getType()==HitResult.Type.MISS)return false;
        BlockPos origin=h.getBlockPos();var level=p.serverLevel();
        if(!level.hasChunkAt(origin)||!level.getWorldBorder().isWithinBounds(origin))return false;
        BlockState seed=level.getBlockState(origin);
        if(seed.isAir()||!seed.getFluidState().isEmpty())return false;
        boolean tree=seed.is(BlockTags.LOGS)||seed.is(BlockTags.LEAVES), built=isBuilt(seed);
        int max=tree?45:built?64:1;
        var todo=new ArrayDeque<BlockPos>();var seen=new HashSet<BlockPos>();todo.add(origin);seen.add(origin);
        while(!todo.isEmpty()&&s.ghosts.size()<max){
            BlockPos pos=todo.remove();
            if(!level.hasChunkAt(pos)||!level.getWorldBorder().isWithinBounds(pos)||origin.distSqr(pos)>100)continue;
            BlockState material=level.getBlockState(pos);
            if(!pos.equals(origin)&&!(tree?(material.is(BlockTags.LOGS)||material.is(BlockTags.LEAVES)):built&&isBuilt(material)))continue;
            var display=EntityType.BLOCK_DISPLAY.create(level);
            if(display==null)continue;
            CompoundTag nbt=new CompoundTag();
            nbt.put("block_state",net.minecraft.nbt.NbtUtils.writeBlockState(material));display.load(nbt);
            display.addTag("xg_phoenix_projection");
            Vec3 offset=Vec3.atLowerCornerOf(pos.subtract(origin));
            Vec3 position=p.getEyePosition().add(p.getLookAngle().scale(6)).add(offset);
            display.setPos(position.x,position.y,position.z);
            if(level.hasChunkAt(display.blockPosition())&&level.getWorldBorder().isWithinBounds(display.blockPosition())
               &&level.addFreshEntity(display))s.ghosts.add(new Ghost(material,offset,display));
            if(max>1)for(var dir:net.minecraft.core.Direction.values()){
                BlockPos next=pos.relative(dir);if(seen.add(next))todo.add(next);
            }
        }
        s.carryUntil=t+200;
        if(!s.ghosts.isEmpty()){message(p,"projection",s.ghosts.size());syncControl(p,s,20);}
        return !s.ghosts.isEmpty();
    }
    private static boolean isBuilt(BlockState b){
        if(b.isAir()||!b.getFluidState().isEmpty())return false;
        String id=net.minecraftforge.registries.ForgeRegistries.BLOCKS.getKey(b.getBlock()).getPath();
        // Avoid sampling natural rock strata when the player aims at a cave wall.
        return !id.equals("stone")&&STRUCTURE.stream().anyMatch(id::contains);
    }
    private static void carry(ServerPlayer p,State s,long t){
        if(s.ghostLand>0){
            double f=Math.max(0,Math.min(1,1-(s.ghostLand-t)/8d));
            Vec3 center=s.ghostStart.lerp(s.ghostEnd,f).add(0,Math.sin(f*Math.PI)*.75,0);
            moveGhosts(p,s,center);
            if(t>=s.ghostLand){
                int n=0;Vec3 end=s.ghostEnd;

                for(Mob m:mobs(p,end,Math.min(12,radius(s,t,3+s.ghosts.size()*.12)))){
                    if(!clearPath(p,end,m.getBoundingBox().getCenter()))continue;
                    m.hurt(p.damageSources().indirectMagic(p,p),amount(s,t,8+s.ghosts.size()*.42f));
                    MARKS.put(m,t+FORM_TICKS);if(++n>=24)break;
                }
                drop(p,s);
            }
            return;
        }
        if(t>=s.carryUntil||red(p)){drop(p,s);return;}
        Vec3 goal=block(p,6).getLocation().subtract(p.getLookAngle().scale(.35));
        if(t%8==0)syncControl(p,s,20);
        if(s.grabbed!=null){
            Mob m=s.grabbed;
            if(!m.isAlive()||m.level()!=p.level()||m.distanceToSqr(p)>900){drop(p,s);return;}
            m.setNoGravity(true);m.getNavigation().stop();
            Vec3 d=goal.subtract(m.getBoundingBox().getCenter());
            m.setDeltaMovement(d.scale(Math.min(.35,1.25/Math.max(1,d.length()))));
            m.hurtMarked=true;m.fallDistance=0;
        }
        moveGhosts(p,s,goal);
    }
    private static void moveGhosts(ServerPlayer p,State s,Vec3 goal){
        for(Ghost g:s.ghosts){
            Vec3 target=goal.add(g.offset());
            var pos=BlockPos.containing(target);var e=g.view();
            if(!e.isRemoved()&&p.serverLevel().hasChunkAt(pos)&&p.serverLevel().getWorldBorder().isWithinBounds(pos))
                e.setPos(target.x,target.y,target.z);
        }
    }
    private static void syncControl(ServerPlayer p,State s,int life){
        var ids=s.grabbed!=null?List.of(s.grabbed.getId()):s.ghosts.stream().map(g->g.view().getId()).toList();
        if(!ids.isEmpty())PhoenixFx.send(p,CONTROL,p.position(),p.position(),1,life,ids);
    }
    private static void drop(ServerPlayer p,State s){
        PhoenixFx.track(p,CONTROL_CLEAR,0);
        if(s.grabbed!=null){s.grabbed.setNoGravity(s.oldGravity);s.grabbed=null;}
        for(Ghost g:s.ghosts)g.view().discard();
        s.ghosts.clear();s.ghostLand=0;
    }
    private static void playerTick(TickEvent.PlayerTickEvent ev){
        if(ev.phase!=TickEvent.Phase.END||!(ev.player instanceof ServerPlayer p))return;
        if(!available(p)){
            PhoenixFlight.sync(p,false,false,false);
            if(STATES.containsKey(p)){
                clear(p);p.getPersistentData().remove(FORM);
            }
            return;
        }
        long t=now(p);State s=state(p);boolean r=red(p);
        PhoenixFlight.sync(p,true,r,descending(s,t));
        if(!r&&p.getPersistentData().contains(FORM)){
            p.getPersistentData().remove(FORM);s.anger=0;s.lastHit=Long.MIN_VALUE;s.descent=0;s.breath=0;
            s.red[4]=0;PhoenixFx.track(p,CLEAR,0);message(p,"green");
        }
        if(!s.ghosts.isEmpty()||s.grabbed!=null)carry(p,s,t);
        if(r&&s.collapsePoint!=null&&t<s.collapseEnd&&t%3==0)pull(p,s,t,s.collapsePoint);
        if(r&&s.breath>t&&t%3==0&&s.press[2]!=t)breath(p,s,t);
        if(r&&descending(s,t)&&t%3==0){

            p.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED,6,1,false,false));
            p.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST,6,1,false,false));
            p.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE,6,1,false,false));
        }
        if(t%20==0&&(r||s.lastHit!=Long.MIN_VALUE&&t-s.lastHit<=WINDOW)){
            if(r)message(p,descending(s,t)?"hud_descent":"hud_red",
                (p.getPersistentData().getLong(FORM)-t+19)/20,s.anger,Math.max(0,(s.descent-t+19)/20));
            else message(p,"hud_green",s.anger);
        }
    }
    private static void entityLoad(net.minecraftforge.event.entity.EntityJoinLevelEvent ev){
        if(ev.getLevel().isClientSide||!ev.loadedFromDisk())return;
        if(ev.getEntity().getTags().contains("xg_phoenix_projection")){ev.setCanceled(true);return;}
        if(ev.getEntity() instanceof Mob m&&m.getPersistentData().getBoolean("XG_PhoenixHeld"))
            release(m,new Hold(m.getUUID(),m.position(),0,m.getPersistentData().getBoolean("XG_PhoenixOldAI"),
                m.getPersistentData().getBoolean("XG_PhoenixOldGravity")));
    }
    private static void mobTick(LivingEvent.LivingTickEvent ev){
        if(!(ev.getEntity() instanceof Mob m)||!(m.level() instanceof ServerLevel level))return;
        long t=level.getServer().overworld().getGameTime();Hold h=FROZEN.get(m);
        if(h!=null){
            var owner=level.getServer().getPlayerList().getPlayer(h.owner());
            if(t>=h.until()||owner==null||owner.level()!=m.level()||!available(owner)){release(m,h);}
            else{pin(m,h);return;}
        }
        Turned c=TURNED.get(m);
        if(c!=null){
            var owner=level.getServer().getPlayerList().getPlayer(c.owner());
            if(t>=c.until()||owner==null||owner.level()!=m.level()||!available(owner)){
                TURNED.remove(m);m.setTarget(null);
            }else if(t%5==0){
                var near=mobs(owner,m.position(),20);
                m.setTarget(near.stream().filter(o->o!=m).findFirst().orElse(null));
            }
        }
    }
    private static void attack(LivingAttackEvent ev){
        if(ev.getEntity().level().isClientSide)return;
        if(ev.getSource().getEntity() instanceof Mob m &&
           (FROZEN.containsKey(m)||TURNED.containsKey(m)&&ev.getEntity() instanceof ServerPlayer p&&TURNED.get(m).owner().equals(p.getUUID()))){
            ev.setCanceled(true);
        }
    }
    private static void hurt(LivingHurtEvent ev){
        if(!(ev.getEntity() instanceof ServerPlayer p)||!available(p)||ev.getAmount()<=0)return;
        if(!(ev.getSource().getEntity() instanceof LivingEntity attacker)||attacker==p)return;
        long t=now(p);State s=state(p);
        s.anger=angerAfter(s.anger,s.lastHit,t);s.lastHit=t;
        boolean r=red(p);
        if(r&&s.anger>=AUTO_STACKS){
            descend(s,t,true);PhoenixFx.track(p,DESCENT,AUTO_DESCEND);message(p,"auto",10);

        }
        if(!r&&t<s.reflect&&!attacker.isAlliedTo(p)){
            float force=ev.getAmount();
            ev.setCanceled(true);
            attacker.hurt(p.damageSources().indirectMagic(p,p),amount(s,t,force));
            PhoenixFx.send(p,REFLECT,p.position().add(0,1.15,0),attacker.getBoundingBox().getCenter(),1,0);

        }
    }
    private static void death(LivingDeathEvent ev){
        if(!(ev.getEntity() instanceof ServerPlayer p)||p.isSpectator()||!Phoenix.worn(p)||!red(p))return;
        long t=now(p);var nbt=p.getPersistentData();
        if(nbt.getLong(REBORN)>t||ev.getSource().is(net.minecraft.world.damagesource.DamageTypes.GENERIC_KILL))return;
        nbt.putLong(REBORN,t+REBIRTH);
        ev.setCanceled(true);p.setHealth(p.getMaxHealth()*.7f);p.clearFire();
        p.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE,60,3,false,true));
        p.addEffect(new MobEffectInstance(MobEffects.REGENERATION,100,1,false,true));

        PhoenixFx.point(p,PhoenixFx.Kind.REBIRTH,p.position(),1);
        message(p,"rebirth",REBIRTH/20);
    }
    private static void fall(LivingFallEvent ev){
        if(ev.getEntity() instanceof ServerPlayer p&&available(p)){
            State s=STATES.get(p);if(s!=null&&s.afterFall>now(p))ev.setCanceled(true);
        }
    }
    private static void clear(ServerPlayer p){
        State s=STATES.remove(p);if(s!=null){drop(p,s);PhoenixFx.track(p,CLEAR,0);}
        for(var e:new ArrayList<>(FROZEN.entrySet()))if(e.getKey()!=null&&e.getValue().owner().equals(p.getUUID()))release(e.getKey(),e.getValue());
        for(var e:new ArrayList<>(TURNED.entrySet()))if(e.getKey()!=null&&e.getValue().owner().equals(p.getUUID())){
            e.getKey().setTarget(null);TURNED.remove(e.getKey());
        }
    }
    private static void logout(PlayerEvent.PlayerLoggedOutEvent ev){if(ev.getEntity() instanceof ServerPlayer p)clear(p);}
    private static void dimension(PlayerEvent.PlayerChangedDimensionEvent ev){if(ev.getEntity() instanceof ServerPlayer p)clear(p);}
    private static void clonePlayer(PlayerEvent.Clone ev){
        if(ev.getOriginal() instanceof ServerPlayer old&&ev.getEntity() instanceof ServerPlayer p){
            clear(old);
            for(String key:List.of(FORM,REBORN))
                p.getPersistentData().putLong(key,old.getPersistentData().getLong(key));
        }
    }
    private static void stop(ServerStoppingEvent ev){
        for(var p:ev.getServer().getPlayerList().getPlayers())clear(p);
        STATES.clear();FROZEN.clear();TURNED.clear();MARKS.clear();
    }
}
