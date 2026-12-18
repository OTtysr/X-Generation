package dev.xgeneration.feral;

import dev.xgeneration.XGeneration;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;

final class FeralPounce {
    static final int COST=FeralRecovery.UNITS_PER_POINT, WINDOW=16, COOLDOWN=20;
    private static final double RANGE=7.0;
    private static final Map<ServerPlayer,Flight> FLIGHTS=new WeakHashMap<>();
    private static final Map<ServerPlayer,Integer> READY=new WeakHashMap<>();
    private static final net.minecraftforge.network.simple.SimpleChannel CHANNEL=NetworkRegistry.newSimpleChannel(
        XGeneration.id("feral_pounce"), () -> "2", "2"::equals, "2"::equals);

    private static final class Flight {
        final Vec3 start, direction;
        final int begins;
        final net.minecraft.server.level.ServerLevel level;
        Vec3 last;
        Flight(ServerPlayer p,Vec3 direction){
            start=last=p.position();
            this.direction=direction;
            begins=p.tickCount;
            level=p.serverLevel();
        }
    }

    static void register(){
        CHANNEL.registerMessage(0,Intent.class,Intent::encode,Intent::decode,Intent::handle,
            Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(1,Animation.class,Animation::encode,Animation::decode,Animation::handle,
            Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        MinecraftForge.EVENT_BUS.addListener(FeralPounce::tick);
    }

    static boolean eligible(Player p){
        return FeralAbility.clawsOut(p) && p.getOffhandItem().isEmpty() && !p.isPassenger()
            && p.onGround() && !p.getAbilities().flying && !p.isFallFlying()
            && !p.isInWaterOrBubble() && !p.isInLava() && !p.onClimbable() && !p.isUsingItem()
            && !p.isSleeping();
    }

    static void request(float yaw,float pitch){CHANNEL.sendToServer(new Intent(yaw,pitch));}

    static boolean active(ServerPlayer p){return FLIGHTS.containsKey(p);}

    static void catchWall(ServerPlayer p){FLIGHTS.remove(p);}

    static boolean start(ServerPlayer p){
        return start(p,p.getYRot(),p.getXRot());
    }

    private static boolean start(ServerPlayer p,float yaw,float pitch){
        if(!Float.isFinite(yaw) || !Float.isFinite(pitch))return false;
        if(FeralSpin.active(p) || !eligible(p) || !p.isShiftKeyDown() || FeralClimb.gripping(p)
                || p.containerMenu!=p.inventoryMenu || p.tickCount<READY.getOrDefault(p,0))return false;
        if(!FeralRecovery.spend(p,COST)){
            p.displayClientMessage(Component.translatable("message.xgeneration.feral.pounce.empty"),true);
            return false;
        }
        float aimPitch=Mth.clamp(pitch,-90,90);
        Vec3 launch=launchVelocity(Mth.wrapDegrees(yaw),aimPitch);
        FLIGHTS.put(p,new Flight(p,launch.normalize()));
        READY.put(p,p.tickCount+COOLDOWN);
        velocity(p,launch);
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),new Animation(p.getId(),aimPitch));
        p.serverLevel().playSound(null,p.blockPosition(),SoundEvents.PLAYER_ATTACK_SWEEP,SoundSource.PLAYERS,.75f,.84f);
        return true;
    }

    static Vec3 launchVelocity(float yaw,float pitch){
        var aim=Vec3.directionFromRotation(Mth.clamp(pitch,-90,90),yaw);
        // Add a small hop for level aim, but keep downward aim from punching into the floor.
        double lift=aim.y>=0?.37+.64*aim.y:Math.max(.12,.37+.39*aim.y);
        return new Vec3(aim.x*1.11,lift,aim.z*1.11);
    }

    private static void velocity(ServerPlayer p,Vec3 motion){
        p.setDeltaMovement(motion);
        p.connection.send(new ClientboundSetEntityMotionPacket(p.getId(),motion));
    }

    private static void tick(TickEvent.PlayerTickEvent e){
        if(e.phase!=TickEvent.Phase.END || !(e.player instanceof ServerPlayer p))return;
        var f=FLIGHTS.get(p);
        if(f==null)return;
        Vec3 now=p.position();
        Vec3 step=now.subtract(f.last);
        double traveled=now.distanceTo(f.start);
        int age=p.tickCount-f.begins;
        if(!FeralAbility.clawsOut(p) || !p.getOffhandItem().isEmpty() || p.isPassenger() || p.serverLevel()!=f.level
                || p.isInWaterOrBubble() || p.isInLava() || p.getAbilities().flying || age>WINDOW
                || traveled>RANGE+.35
                || step.lengthSqr()>9){
            FLIGHTS.remove(p);
            return;
        }
        Vec3 offset=new Vec3(0,.68,0);
        // Follow actual three-dimensional motion so gravity does not pull the player out of the hit sweep.
        Vec3 tangent=step.lengthSqr()>.004?step.normalize():f.direction;
        Vec3 from=f.last.add(offset), to=now.add(offset).add(tangent.scale(Math.min(.67,Math.max(0,RANGE-traveled))));
        // Clip the actual claw path too: eye sight alone can see over a low obstacle.
        var wall=p.level().clip(new net.minecraft.world.level.ClipContext(from,to,
            net.minecraft.world.level.ClipContext.Block.COLLIDER,net.minecraft.world.level.ClipContext.Fluid.NONE,p));
        if(wall.getType()==net.minecraft.world.phys.HitResult.Type.BLOCK)to=wall.getLocation();
        f.last=now;
        LivingEntity nearest=null;
        double depth=Double.POSITIVE_INFINITY;
        for(var target:p.serverLevel().getEntitiesOfClass(LivingEntity.class,new AABB(from,to).inflate(.85),t->validTarget(p,t))){
            var box=target.getBoundingBox().inflate(.24);
            var contact=box.contains(from)?Optional.of(from):box.clip(from,to);
            if(contact.isEmpty() || !p.hasLineOfSight(target))continue;
            double d=contact.get().distanceToSqr(from);
            if(d<depth){depth=d;nearest=target;}
        }
        if(nearest!=null){
            FLIGHTS.remove(p); // One hit per activation, including shielded hits.
            if(!MinecraftForge.EVENT_BUS.post(new net.minecraftforge.event.entity.player.AttackEntityEvent(p,nearest))) nearest.hurt(p.damageSources().playerAttack(p),4f); // Shares claw material/charge hooks.
            Vec3 motion=p.getDeltaMovement();
            velocity(p,new Vec3(motion.x*.24,Math.min(motion.y,.07),motion.z*.24));
            return;
        }
        if(p.horizontalCollision || age>3 && (p.onGround() || p.verticalCollision))FLIGHTS.remove(p);
    }

    private static boolean validTarget(ServerPlayer p,LivingEntity target){
        return target!=p && target.isAlive() && !target.isSpectator() && !target.isAlliedTo(p)
            && !(target instanceof TamableAnimal pet && pet.isOwnedBy(p))
            && (!(target instanceof Player other) || p.canHarmPlayer(other));
    }

    private record Intent(float yaw,float pitch) {
        void encode(FriendlyByteBuf b){b.writeFloat(yaw).writeFloat(pitch);}
        static Intent decode(FriendlyByteBuf b){return new Intent(b.readFloat(),b.readFloat());}
        private static void handle(Intent m,java.util.function.Supplier<NetworkEvent.Context> supplier){
            var ctx=supplier.get();
            var p=ctx.getSender();
            if(p!=null)ctx.enqueueWork(()->{if(!dev.xgeneration.storm.StormParalysis.active(p))start(p,m.yaw,m.pitch);});
            ctx.setPacketHandled(true);
        }
    }
    private record Animation(int entity,float pitch) {
        void encode(FriendlyByteBuf b){b.writeVarInt(entity).writeFloat(pitch);}
        static Animation decode(FriendlyByteBuf b){return new Animation(b.readVarInt(),b.readFloat());}
        static void handle(Animation m,java.util.function.Supplier<NetworkEvent.Context> supplier){
            var ctx=supplier.get();
            ctx.enqueueWork(()->FeralCombatClient.pounce(m.entity,m.pitch));
            ctx.setPacketHandled(true);
        }
    }
}
