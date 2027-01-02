package dev.xgeneration.sunspot;

import dev.xgeneration.XGeneration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.threetag.palladium.condition.ConditionSerializer;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;
import net.threetag.palladium.power.ability.AbilityUtil;
import net.threetag.palladium.power.SuperpowerUtil;

@Mod.EventBusSubscriber(modid=XGeneration.ID)
public final class SolarFire {
    private static final SimpleChannel NET=NetworkRegistry.newSimpleChannel(
            XGeneration.id("solar_fire"),()->"26","26"::equals,"26"::equals);
    static final int LEFT=1, RIGHT=2, BOTH=LEFT|RIGHT;
    private static final DeferredRegister<ConditionSerializer> CONDITIONS=
        DeferredRegister.create(ConditionSerializer.REGISTRY.getRegistryKey(),XGeneration.ID);
    static final net.minecraftforge.registries.RegistryObject<ConditionSerializer> TOGGLE=
        CONDITIONS.register("sunspot_toggle",SolarTrackingToggle.Serializer::new);
    static final net.minecraftforge.registries.RegistryObject<ConditionSerializer> MASTERY=
        CONDITIONS.register("sunspot_mastered",SolarMasteryCondition.Serializer::new);
    private static final String MANUAL_KEY="xgeneration:sunspot_manual";
    private static final String HITS_KEY="xgeneration:sunspot_hits", KILLS_KEY="xgeneration:sunspot_kills";
    static final int HIT_GOAL=60, KILL_GOAL=6;
    static final int SPARKING_HIT_GOAL=140, SPARKING_KILL_GOAL=14;
    private static final int RAYS=49;
    static final int ENERGY_CAP=200;
    private static final int REGEN_DELAY=20;
    private static final String ENERGY_KEY="xgeneration:sunspot_energy";
    private static final net.minecraft.resources.ResourceLocation POWER=XGeneration.id("sunspot");
    private static final class Clock {
        long input=-1,damage=-1,lastDemand=-100;
        int sent=-2;
        boolean sentTracking;
        int sentHits=-1,sentKills=-1;
        long nextTrainingTick;
        int firedHands;
    }
    private static final Map<ServerPlayer,Clock> CLOCKS=SunspotLifeState.newMap();
    private record Fire(float focus,int hands,boolean dual,float split,float slope,int left,int right){
        void write(FriendlyByteBuf b){b.writeFloat(focus).writeByte(hands).writeBoolean(dual).writeFloat(split)
                .writeFloat(slope); b.writeVarInt(left).writeVarInt(right);}
        static Fire read(FriendlyByteBuf b){return new Fire(b.readFloat(),b.readUnsignedByte(),b.readBoolean(),
                b.readFloat(),b.readFloat(),b.readVarInt(),b.readVarInt());}
    }
    record JetAim(int target,Vec3 direction,float manualSlope){
        void write(FriendlyByteBuf b){b.writeVarInt(target).writeFloat((float)direction.x)
                .writeFloat((float)direction.y).writeFloat((float)direction.z).writeFloat(manualSlope);}
        static JetAim read(FriendlyByteBuf b){return new JetAim(b.readVarInt(),new Vec3(b.readFloat(),b.readFloat(),b.readFloat()),b.readFloat());}
    }
    private record Stream(int id,float focus,int hands,JetAim left,JetAim right){
        void write(FriendlyByteBuf b){
            b.writeVarInt(id).writeFloat(focus).writeByte(hands);
            if((hands&LEFT)!=0)left.write(b);
            if((hands&RIGHT)!=0)right.write(b);
        }
        static Stream read(FriendlyByteBuf b){
            int id=b.readVarInt();float f=b.readFloat();int h=b.readUnsignedByte();
            return new Stream(id,f,h,(h&LEFT)!=0?JetAim.read(b):null,(h&RIGHT)!=0?JetAim.read(b):null);
        }
    }
    private record Energy(int amount,boolean tracking,int hits,int kills){}
    private record Boost(boolean holding,boolean moving){}
    private record FlightPose(int id,int mode){}
    private record Sun(int id,int mode,long charge,int remaining){}
    private record PalmInput(PalmThrust thrust){}
    private record PalmPose(int id,PalmThrust thrust){}
    private record DrainFx(int playerId,float[] coords){}
    private record CombatAction(int playerId,int action,int duration,int param,float tx,float ty,float tz){}
    private record CombatFx(int playerId,int kind,float px,float py,float pz,float dx,float dy,float dz,float strength){}
    private record MeteorWave(int playerId,float x,float y,float z,float radius,float dropHeight){}
    private record DimLight(long pos,int light,int originalLight,int durationTicks,int elapsedTicks){}
    private record MiniSunSync(int id,int ownerId,boolean alive,boolean charging,
                               float x,float y,float z,float vx,float vy,float vz,
                               float radius,float charge,float intensity){}
    private record MiniSunBurst(float x,float y,float z,float radius,boolean superNova){}

    public static void init(IEventBus bus){
        CONDITIONS.register(bus);
        NET.registerMessage(0,Fire.class,Fire::write,Fire::read,(m,c)->{
            var ctx=c.get();
            ctx.enqueueWork(()->fire(ctx.getSender(),m));
            ctx.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_SERVER));
        NET.registerMessage(1,Stream.class,Stream::write,Stream::read,(m,c)->{
            var ctx=c.get();
            ctx.enqueueWork(()->SolarFireClient.receive(m.id,m.focus,m.hands,m.left,m.right));
            ctx.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        NET.registerMessage(2,Energy.class,(m,b)->{
            b.writeVarInt(m.amount).writeBoolean(m.tracking);
            b.writeVarInt(m.hits).writeVarInt(m.kills);
        },b->new Energy(b.readVarInt(),b.readBoolean(),b.readVarInt(),b.readVarInt()),(m,c)->{
            var ctx=c.get();
            ctx.enqueueWork(()->SolarFireClient.syncEnergy(m.amount,m.tracking,m.hits,m.kills));
            ctx.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        NET.registerMessage(3,Boost.class,(m,b)->b.writeBoolean(m.holding).writeBoolean(m.moving),
                b->new Boost(b.readBoolean(),b.readBoolean()),(m,c)->{
            var ctx=c.get();
            ctx.enqueueWork(()->SolarFlight.input(ctx.getSender(),m.holding,m.moving));
            ctx.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_SERVER));
        NET.registerMessage(4,FlightPose.class,(m,b)->b.writeVarInt(m.id).writeByte(m.mode),
                b->new FlightPose(b.readVarInt(),b.readUnsignedByte()),(m,c)->{
            var ctx=c.get();
            ctx.enqueueWork(()->SunspotFlightPose.receive(m.id,m.mode));
            ctx.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        NET.registerMessage(7,Sun.class,(m,b)->{b.writeVarInt(m.id).writeByte(m.mode);b.writeVarLong(m.charge).writeByte(m.remaining);},
                b->new Sun(b.readVarInt(),b.readUnsignedByte(),b.readVarLong(),b.readUnsignedByte()),(m,c)->{
            var ctx=c.get();
            ctx.enqueueWork(()->SolarFireClient.sun(m.id,m.mode,m.charge,m.remaining));
            ctx.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        NET.registerMessage(5,PalmInput.class,(m,b)->m.thrust.write(b),b->new PalmInput(PalmThrust.read(b)),(m,c)->{
            var ctx=c.get();
            ctx.enqueueWork(()->SolarFlight.inputThrust(ctx.getSender(),m.thrust));
            ctx.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_SERVER));
        NET.registerMessage(6,PalmPose.class,(m,b)->m.thrust.write(b.writeVarInt(m.id)),
                b->new PalmPose(b.readVarInt(),PalmThrust.read(b)),(m,c)->{
            var ctx=c.get();
            ctx.enqueueWork(()->PalmThrustClient.receive(m.id,m.thrust));
            ctx.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        NET.registerMessage(9,DrainFx.class,(m,b)->{
            b.writeVarInt(m.playerId).writeVarInt(m.coords.length);
            for(float v:m.coords)b.writeFloat(v);
        },b->{
            int id=b.readVarInt();
            int len=Math.min(36,Math.max(0,b.readVarInt()));
            float[] arr=new float[len];
            for(int i=0;i<len;i++)arr[i]=b.readFloat();
            return new DrainFx(id,arr);
        },(m,c)->{
            var ctx=c.get();
            ctx.enqueueWork(()->{
                var list=new java.util.ArrayList<Vec3>(m.coords.length/3);
                for(int i=0;i+2<m.coords.length;i+=3)list.add(new Vec3(m.coords[i],m.coords[i+1],m.coords[i+2]));
                SolarCombatVfx.onDrainFx(m.playerId,list);
            });
            ctx.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        NET.registerMessage(10,CombatAction.class,(m,b)->{
            b.writeVarInt(m.playerId).writeByte(m.action);
            b.writeVarInt(m.duration).writeVarInt(m.param);
            b.writeFloat(m.tx).writeFloat(m.ty).writeFloat(m.tz);
        },b->new CombatAction(b.readVarInt(),b.readUnsignedByte(),b.readVarInt(),b.readVarInt(),
                b.readFloat(),b.readFloat(),b.readFloat()),(m,c)->{
            var ctx=c.get();
            ctx.enqueueWork(()->SolarCombatClient.receiveAction(m.playerId,m.action,m.duration,m.param,
                    new Vec3(m.tx,m.ty,m.tz)));
            ctx.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        NET.registerMessage(11,CombatFx.class,(m,b)->{
            b.writeVarInt(m.playerId).writeByte(m.kind);
            b.writeFloat(m.px).writeFloat(m.py).writeFloat(m.pz);
            b.writeFloat(m.dx).writeFloat(m.dy).writeFloat(m.dz).writeFloat(m.strength);
        },b->new CombatFx(b.readVarInt(),b.readUnsignedByte(),
                b.readFloat(),b.readFloat(),b.readFloat(),
                b.readFloat(),b.readFloat(),b.readFloat(),b.readFloat()),(m,c)->{
            var ctx=c.get();
            ctx.enqueueWork(()->SolarCombatVfx.onCombatFx(m.playerId,m.kind,
                    new Vec3(m.px,m.py,m.pz),new Vec3(m.dx,m.dy,m.dz),m.strength));
            ctx.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        NET.registerMessage(12,MeteorWave.class,(m,b)->{
            b.writeVarInt(m.playerId);
            b.writeFloat(m.x).writeFloat(m.y).writeFloat(m.z);
            b.writeFloat(m.radius).writeFloat(m.dropHeight);
        },b->new MeteorWave(b.readVarInt(),b.readFloat(),b.readFloat(),b.readFloat(),b.readFloat(),b.readFloat()),(m,c)->{
            var ctx=c.get();
            ctx.enqueueWork(()->SolarCombatVfx.onMeteorWave(m.playerId,new Vec3(m.x,m.y,m.z),m.radius,m.dropHeight));
            ctx.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        NET.registerMessage(13,DimLight.class,(m,b)->{
            b.writeLong(m.pos);
            b.writeVarInt(m.light);
            b.writeVarInt(m.originalLight);
            b.writeVarInt(m.durationTicks);
            b.writeVarInt(m.elapsedTicks);
        },b->new DimLight(b.readLong(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt()),(m,c)->{
            var ctx=c.get();
            ctx.enqueueWork(()->SolarCombatVfx.onDimLight(m.pos,m.light,m.originalLight,m.durationTicks,m.elapsedTicks));
            ctx.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        NET.registerMessage(14,MiniSunSync.class,(m,b)->{
            b.writeVarInt(m.id);b.writeVarInt(m.ownerId);
            b.writeBoolean(m.alive);b.writeBoolean(m.charging);
            b.writeFloat(m.x).writeFloat(m.y).writeFloat(m.z);
            b.writeFloat(m.vx).writeFloat(m.vy).writeFloat(m.vz);
            b.writeFloat(m.radius).writeFloat(m.charge).writeFloat(m.intensity);
        },b->new MiniSunSync(b.readVarInt(),b.readVarInt(),b.readBoolean(),b.readBoolean(),
                b.readFloat(),b.readFloat(),b.readFloat(),
                b.readFloat(),b.readFloat(),b.readFloat(),
                b.readFloat(),b.readFloat(),b.readFloat()),(m,c)->{
            var ctx=c.get();
            ctx.enqueueWork(()->SolarCombatVfx.onMiniSunSync(m.id,m.ownerId,m.alive,m.charging,
                    new Vec3(m.x,m.y,m.z),new Vec3(m.vx,m.vy,m.vz),m.radius,m.charge,m.intensity));
            ctx.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        NET.registerMessage(15,MiniSunBurst.class,(m,b)->{
            b.writeFloat(m.x).writeFloat(m.y).writeFloat(m.z).writeFloat(m.radius);
            b.writeBoolean(m.superNova);
        },b->new MiniSunBurst(b.readFloat(),b.readFloat(),b.readFloat(),b.readFloat(),b.readBoolean()),(m,c)->{
            var ctx=c.get();
            ctx.enqueueWork(()->SolarCombatVfx.onMiniSunBurst(new Vec3(m.x,m.y,m.z),m.radius,m.superNova));
            ctx.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    static void syncMiniSun(net.minecraft.server.level.ServerLevel level,int id,int ownerId,boolean alive,boolean charging,
                            Vec3 pos,Vec3 vel,float radius,float charge,float intensity){
        NET.send(PacketDistributor.DIMENSION.with(level::dimension),
                new MiniSunSync(id,ownerId,alive,charging,
                        (float)pos.x,(float)pos.y,(float)pos.z,
                        (float)vel.x,(float)vel.y,(float)vel.z,
                        radius,charge,intensity));
    }

    static void syncMiniSunBurst(net.minecraft.server.level.ServerLevel level,Vec3 pos,float radius,boolean superNova){
        NET.send(PacketDistributor.DIMENSION.with(level::dimension),
                new MiniSunBurst((float)pos.x,(float)pos.y,(float)pos.z,radius,superNova));
    }

    static void syncDimLight(net.minecraft.server.level.ServerLevel level,net.minecraft.core.BlockPos pos,
                             int light,int originalLight,int durationTicks,int elapsedTicks){
        NET.send(PacketDistributor.TRACKING_CHUNK.with(()->level.getChunkAt(pos)),
                new DimLight(pos.asLong(),light,originalLight,durationTicks,elapsedTicks));
    }

    static void syncDrainFx(ServerPlayer p,List<Vec3> points){
        int n=Math.min(12,points.size());
        float[] arr=new float[n*3];
        for(int i=0;i<n;i++){
            Vec3 v=points.get(i);
            arr[i*3]=(float)v.x;arr[i*3+1]=(float)v.y;arr[i*3+2]=(float)v.z;
        }
        NET.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),new DrainFx(p.getId(),arr));
    }

    static void syncCombatAction(ServerPlayer p,int action,int duration,int param,Vec3 diveTarget){
        NET.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),
                new CombatAction(p.getId(),action,duration,param,
                        (float)diveTarget.x,(float)diveTarget.y,(float)diveTarget.z));
    }

    static void syncCombatFx(ServerPlayer p,int kind,Vec3 pos,Vec3 dir,float strength){
        NET.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),
                new CombatFx(p.getId(),kind,(float)pos.x,(float)pos.y,(float)pos.z,
                        (float)dir.x,(float)dir.y,(float)dir.z,strength));
    }

    static void syncMeteorWave(ServerPlayer p,Vec3 origin,float radius,float dropHeight){
        NET.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),
                new MeteorWave(p.getId(),(float)origin.x,(float)origin.y,(float)origin.z,radius,dropHeight));
    }

    static net.minecraft.world.damagesource.DamageSource damageSource(ServerPlayer p){
        return new net.minecraft.world.damagesource.DamageSource(p.level().registryAccess()
                .registryOrThrow(net.minecraft.core.registries.Registries.DAMAGE_TYPE)
                .getHolderOrThrow(TYPE),p);
    }

    static void syncEnergyNow(ServerPlayer p){
        sync(p,CLOCKS.computeIfAbsent(p,k->new Clock()),energy(p));
    }

    static void syncFlightPose(ServerPlayer p,int mode){
        NET.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),new FlightPose(p.getId(),mode));
    }

    static void syncFlightPoseTo(ServerPlayer observer,ServerPlayer p,int mode){
        NET.send(PacketDistributor.PLAYER.with(()->observer),new FlightPose(p.getId(),mode));
    }

    static void sendThrust(PalmThrust thrust){
        NET.sendToServer(new PalmInput(thrust));
    }

    static void syncThrust(ServerPlayer p,PalmThrust thrust){
        NET.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),new PalmPose(p.getId(),thrust));
    }

    static void sendBoost(boolean holding,boolean moving){NET.sendToServer(new Boost(holding,moving));}

    static void send(float focus,int hands,boolean dual,float split,float slope,SolarAim.Plan plan){
        NET.sendToServer(new Fire(focus,hands,dual,split,slope,plan.left().target(),plan.right().target()));
    }

    static boolean mastered(int hits,int kills){
        return hits>=HIT_GOAL && kills>=KILL_GOAL;
    }

    static boolean mastered(ServerPlayer p){
        var data=p.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
        return mastered(data.getInt(HITS_KEY),data.getInt(KILLS_KEY));
    }

    static boolean sparkingUnlocked(int hits,int kills){
        return hits>=SPARKING_HIT_GOAL && kills>=SPARKING_KILL_GOAL;
    }

    static boolean sparkingUnlocked(ServerPlayer p){
        if(p==null)return false;
        var data=p.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
        return sparkingUnlocked(data.getInt(HITS_KEY),data.getInt(KILLS_KEY));
    }

    /** Normalized cumulative mastery, derived solely from authoritative training counters. */
    public static int heroXp(ServerPlayer p){
        var data=p.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
        int hits=Mth.clamp(data.getInt(HITS_KEY),0,SPARKING_HIT_GOAL);
        int kills=Mth.clamp(data.getInt(KILLS_KEY),0,SPARKING_KILL_GOAL);
        if(mastered(hits,kills)){
            int hitXp=(hits-HIT_GOAL)*100/(SPARKING_HIT_GOAL-HIT_GOAL);
            int killXp=(kills-KILL_GOAL)*100/(SPARKING_KILL_GOAL-KILL_GOAL);
            return 100+Math.min(hitXp,killXp);
        }
        return Math.min(hits*100/HIT_GOAL,kills*100/KILL_GOAL);
    }

    /** Server command adapter. Only training counters are advanced/reset, never solar charge or combat. */
    public static void setHeroXp(ServerPlayer p,int xp,boolean preserve){
        xp=Mth.clamp(xp,0,200);
        var root=p.getPersistentData();
        var data=root.getCompound(Player.PERSISTED_NBT_TAG);
        int oldHits=data.getInt(HITS_KEY),oldKills=data.getInt(KILLS_KEY);
        // Round down to native whole events; the command ledger keeps sub-event XP.
        // Thus neither tier can unlock a single XP early.
        int hits=xp<100?xp*HIT_GOAL/100:HIT_GOAL+(xp-100)*(SPARKING_HIT_GOAL-HIT_GOAL)/100;
        int kills=xp<100?xp*KILL_GOAL/100:KILL_GOAL+(xp-100)*(SPARKING_KILL_GOAL-KILL_GOAL)/100;
        if(preserve){
            hits=Math.max(hits,oldHits);
            kills=Math.max(kills,oldKills);
        }
        data.putInt(HITS_KEY,hits);
        data.putInt(KILLS_KEY,kills);
        if(!mastered(oldHits,oldKills) && mastered(hits,kills))data.putBoolean(MANUAL_KEY,true);
        root.put(Player.PERSISTED_NBT_TAG,data);
        if(SuperpowerUtil.hasSuperpower(p,POWER))syncEnergyNow(p);
    }
    static boolean tracking(ServerPlayer p){
        var data=p.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
        return mastered(data.getInt(HITS_KEY),data.getInt(KILLS_KEY)) && !data.getBoolean(MANUAL_KEY);
    }

    static void damageJet(ServerPlayer p,LivingEntity target,net.minecraft.world.damagesource.DamageSource source,float damage){
        if(!target.isAlive() || !target.hurt(source,damage))return;
        var root=p.getPersistentData();
        var data=root.getCompound(Player.PERSISTED_NBT_TAG);
        int hits=data.getInt(HITS_KEY),kills=data.getInt(KILLS_KEY);
        if(sparkingUnlocked(hits,kills))return;
        boolean hadMastery=mastered(hits,kills);
        // Retain existing first promotion thresholds; further genuine outcomes
        // extend the same counters towards rank three with no migration/reset.
        int hitGoal=hadMastery?SPARKING_HIT_GOAL:HIT_GOAL;
        int killGoal=hadMastery?SPARKING_KILL_GOAL:KILL_GOAL;
        var clock=CLOCKS.computeIfAbsent(p,k->new Clock());
        long now=p.serverLevel().getGameTime();
        if(hits<hitGoal && now>=clock.nextTrainingTick){
            data.putInt(HITS_KEY,++hits);
            clock.nextTrainingTick=now+10;
        }
        if(kills<killGoal && !target.isAlive() && target instanceof net.minecraft.world.entity.monster.Enemy)
            data.putInt(KILLS_KEY,++kills);
        boolean reachedMastery=!hadMastery && mastered(hits,kills);
        boolean reachedSparking=sparkingUnlocked(hits,kills);
        if(reachedMastery)data.putBoolean(MANUAL_KEY,true);
        root.put(Player.PERSISTED_NBT_TAG,data);
        if(reachedMastery)
            p.displayClientMessage(Component.translatable("message.xgeneration.sunspot.mastered"),false);
        if(reachedSparking)
            p.displayClientMessage(Component.translatable("message.xgeneration.sunspot.sparking_unlocked"),false);
        if(reachedMastery || reachedSparking)sync(p,clock,energy(p));
    }

    static void toggleTracking(ServerPlayer p){
        if(!SuperpowerUtil.hasSuperpower(p,POWER))return;
        var progress=p.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
        int hits=progress.getInt(HITS_KEY),kills=progress.getInt(KILLS_KEY);
        if(!mastered(hits,kills))return; // Level progress is shown in Powers, not in the action bar.
        boolean next=!tracking(p);
        var root=p.getPersistentData();
        var data=root.getCompound(Player.PERSISTED_NBT_TAG);
        data.putBoolean(MANUAL_KEY,!next);
        root.put(Player.PERSISTED_NBT_TAG,data);
        sync(p,CLOCKS.computeIfAbsent(p,k->new Clock()),energy(p));
        p.displayClientMessage(Component.translatable(next?"message.xgeneration.sunspot.tracking":
                "message.xgeneration.sunspot.manual"),true);
    }

    static JetAim jet(SolarAim.Ray ray,boolean tracking,float slope){
        return new JetAim(ray.target(),ray.direction(),tracking?-1:slope);
    }

    static void syncSun(ServerPlayer p,int mode,long charge,int remaining){
        NET.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),new Sun(p.getId(),mode,charge,remaining));
    }
    static boolean holdingBlackout(Player p){return AbilityUtil.isEnabled(p,POWER,"blackout");}

    static boolean holdingHaymaker(Player p){return AbilityUtil.isEnabled(p,POWER,"haymaker");}

    static boolean holdingMeteor(Player p){return AbilityUtil.isEnabled(p,POWER,"meteor_drop");}

    static boolean holdingMiniSun(Player p){return AbilityUtil.isEnabled(p,POWER,"mini_sun");}

    static boolean blackForm(Player p){return AbilityUtil.isEnabled(p,POWER,"black_form");}

    static int availableHands(Player p){
        if(p==null || !p.isAlive() || p.isSpectator() || !blackForm(p))return 0;
        int main=p.getMainArm()==HumanoidArm.LEFT?LEFT:RIGHT;
        return (p.getMainHandItem().isEmpty()?main:0) | (p.getOffhandItem().isEmpty()?(BOTH^main):0);
    }

    static boolean enabled(Player p){return availableHands(p)!=0;}

    static int affordableHands(int hands,int energy){
        if(energy<=0)return 0;
        return energy==1?Integer.lowestOneBit(hands):hands;
    }

    @SubscribeEvent public static void melee(AttackEntityEvent event){
        if((availableHands(event.getEntity())&LEFT)!=0)event.setCanceled(true);
    }

    static int energy(ServerPlayer p){
        var data=p.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
        return data.contains(ENERGY_KEY,99)?Mth.clamp(data.getInt(ENERGY_KEY),0,ENERGY_CAP):ENERGY_CAP;
    }

    static void setEnergy(ServerPlayer p,int value){
        var root=p.getPersistentData();
        var data=root.getCompound(Player.PERSISTED_NBT_TAG);
        data.putInt(ENERGY_KEY,value);
        root.put(Player.PERSISTED_NBT_TAG,data);
    }

    static boolean spendEnergy(ServerPlayer p,int cost){
        int current=energy(p);
        if(current<=0 || cost<=0)return false;
        Clock clock=CLOCKS.computeIfAbsent(p,k->new Clock());
        clock.lastDemand=p.serverLevel().getGameTime();
        int left=Math.max(0,current-cost);
        setEnergy(p,left);
        sync(p,clock,left);
        return true;
    }

    private static void sync(ServerPlayer p,Clock clock,int value){
        boolean tracking=tracking(p);
        var data=p.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
        int hits=data.getInt(HITS_KEY),kills=data.getInt(KILLS_KEY);
        if(clock.sent==value && clock.sentTracking==tracking && clock.sentHits==hits && clock.sentKills==kills)return;
        clock.sentHits=hits;
        clock.sentKills=kills;
        NET.send(PacketDistributor.PLAYER.with(()->p),new Energy(value,tracking,hits,kills));
        clock.sent=value;
        clock.sentTracking=tracking;
    }

    @SubscribeEvent public static void recover(TickEvent.PlayerTickEvent event){
        if(event.phase!=TickEvent.Phase.END || !(event.player instanceof ServerPlayer p))return;
        Clock clock=CLOCKS.get(p);
        if(!SuperpowerUtil.hasSuperpower(p,POWER)){
            if(clock!=null)sync(p,clock,-1);
            return;
        }
        if(clock==null)clock=CLOCKS.computeIfAbsent(p,k->new Clock());
        int charge=energy(p);
        if(p.isAlive() && !SolarAbsorption.seekingSource(p) && charge<ENERGY_CAP
                && p.serverLevel().getGameTime()-clock.lastDemand>REGEN_DELAY){
            setEnergy(p,++charge);
        }
        sync(p,clock,charge);
    }

    static double range(float f){return 7+23*f;}
    static double spread(float f){return .006+.48*(1-f)*(1-f)/(1+3*f);}
    static float total(float f){return 8f*(1+.1f*(1-f));}

    static Vec3 direction(Vec3 look,Vec3 right,float focus,double radius,double angle){
        double slope=spread(focus)*radius;
        return look.add(right.scale(slope*Math.cos(angle)))
                .add(right.cross(look).scale(slope*Math.sin(angle))).normalize();
    }

    static boolean hasTarget(Player p, Vec3 dir, float focus){
        return traceCone(p,dir,focus,null);
    }

    // Query the cone's enclosing box once; every actual hit still needs a sampled,
    // unobstructed ray. The same 49 rays drive aim feedback and server damage.
    private static boolean traceCone(Player p, Vec3 look, float focus, Map<LivingEntity,Integer> hits){
        Vec3 start=p.getEyePosition();
        double reach=range(focus);
        var bounds=new AABB(start,start.add(look.scale(reach))).inflate(reach*spread(focus)+.12);
        var targets=p.level().getEntitiesOfClass(LivingEntity.class,bounds,
                e->SolarAim.eligible(p,e));
        if(targets.isEmpty())return false;
        boolean found=traceRay(p,start,look,reach,targets,hits);
        if(found && hits==null)return true;
        Vec3 right=SolarAim.rayRight(look,p.getYRot());
        for(int i=1;i<RAYS;i++){
            Vec3 dir=direction(look,right,focus,Math.sqrt((i-.5)/(RAYS-1)),i*2.3999632297);
            if(traceRay(p,start,dir,reach,targets,hits)){
                if(hits==null)return true;
                found=true;
            }
        }
        return found;
    }

    private static boolean traceRay(Player p, Vec3 start, Vec3 dir, double reach,
                                    List<LivingEntity> targets, Map<LivingEntity,Integer> hits){
        Vec3 end=start.add(dir.scale(reach));
        double limit=-1;
        boolean found=false;
        for(var target:targets){
            AABB box=target.getBoundingBox();
            Vec3 point=box.contains(start)?start:box.clip(start,end).orElse(null);
            if(point==null)continue;
            if(limit<0){
                // Raycast terrain only if a body intersects the ray; never stop at a body.
                limit=p.level().clip(new ClipContext(start,end,ClipContext.Block.COLLIDER,
                        ClipContext.Fluid.NONE,p)).getLocation().distanceToSqr(start);
            }
            if(point.distanceToSqr(start)>=limit)continue;
            if(hits==null)return true;
            hits.merge(target,1,Integer::sum);
            found=true;
        }
        return found;
    }

    static int firingHands(ServerPlayer p){
        Clock clock=CLOCKS.get(p);
        return clock!=null && clock.input==p.serverLevel().getGameTime()?clock.firedHands:0;
    }

    private static void fire(ServerPlayer p,Fire input){
        float focus=input.focus,split=input.split,slope=input.slope;
        if(p==null || !Float.isFinite(focus) || focus<0 || focus>1 || p.isUsingItem() || (input.hands&~BOTH)!=0
                || !Float.isFinite(split) || split<0 || split>SolarAim.MAX_SPLIT
                || !Float.isFinite(slope) || slope<0 || slope>SolarAim.MAX_MANUAL)return;
        if(SolarAbsorption.absorbing(p) || SolarCombat.busy(p))return;
        int hands=input.hands&availableHands(p);
        if(hands==0)return;
        Clock clock=CLOCKS.computeIfAbsent(p,k->new Clock());
        long now=p.serverLevel().getGameTime();
        if(now==clock.input)return;
        clock.input=now;
        clock.firedHands=0;
        SolarSprayMelt.stop(p);
        int charge=energy(p);
        boolean tracking=tracking(p),dual=tracking||input.dual||hands==BOTH;
        var plan=SolarAim.resolve(p,focus,tracking,dual,split,slope,hands,input.left,input.right);
        hands&=plan.allowed();
        if(hands==0)return;
        clock.lastDemand=now;
        if(charge<=0)return;
        hands=affordableHands(hands,charge);
        clock.firedHands=hands;
        int activeCount=Integer.bitCount(hands);
        setEnergy(p,charge-activeCount);
        sync(p,clock,charge-activeCount);
        SolarSprayMelt.onFire(p,hands,plan,focus,now);
        NET.send(PacketDistributor.TRACKING_ENTITY.with(()->p),new Stream(p.getId(),focus,hands,
                jet(plan.left(),tracking,slope),jet(plan.right(),tracking,slope)));
        SolarWhip.onFire(p,hands,plan,focus,now);
        // Shoot your own flying Mini-Sun with dual-hand plasma beams to supercharge & detonate it mid-air!
        Vec3 beamStart=p.getEyePosition();
        double beamReach=range(focus);
        if((hands&LEFT)!=0)SolarMiniSun.tryBeamCharge(p,beamStart,plan.left().direction(),beamReach);
        if((hands&RIGHT)!=0)SolarMiniSun.tryBeamCharge(p,beamStart,plan.right().direction(),beamReach);
        if(now<clock.damage)return;
        clock.damage=now+10;
        var hits=new HashMap<LivingEntity,Integer>();
        if((hands&LEFT)!=0)traceCone(p,plan.left().direction(),focus,hits);
        if((hands&RIGHT)!=0)traceCone(p,plan.right().direction(),focus,hits);
        var source=damageSource(p);
        // A single damage event per victim avoids losing pellets to vanilla hurt resistance.
        for(var entry:hits.entrySet())damageJet(p,entry.getKey(),source,total(focus)*(1+SolarAbsorption.power(p))*entry.getValue()/RAYS);
    }

    private static final net.minecraft.resources.ResourceKey<net.minecraft.world.damagesource.DamageType> TYPE=
            net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DAMAGE_TYPE,
                    XGeneration.id("solar_fire"));
}
