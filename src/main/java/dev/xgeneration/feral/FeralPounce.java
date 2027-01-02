package dev.xgeneration.feral;

import dev.xgeneration.deadpool.Deadpool;

import dev.xgeneration.XGeneration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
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
    static final int WINDOW=16, COOLDOWN=20;
    private static final double RANGE=12.0, FANG_RANGE=18.0;
    private static final int FANG_WINDOW=22;

    static int flightWindow(boolean fang){
        return fang?FANG_WINDOW:WINDOW;
    }
    private static final Map<ServerPlayer,Flight> FLIGHTS=new WeakHashMap<>();
    private static final Map<ServerPlayer,Integer> READY=new WeakHashMap<>();
    private record Pending(float yaw,float pitch,int expires,net.minecraft.server.level.ServerLevel level) {}
    private static final Map<ServerPlayer,Pending> PENDING=new WeakHashMap<>();
    private static final net.minecraft.core.particles.DustParticleOptions BLOOD_BURST =
        new net.minecraft.core.particles.DustParticleOptions(new org.joml.Vector3f(0.68F, 0.03F, 0.04F), 1.15F);
    private static final net.minecraftforge.network.simple.SimpleChannel CHANNEL=NetworkRegistry.newSimpleChannel(
        XGeneration.id("feral_pounce"), () -> "5", "5"::equals, "5"::equals);

    private static final class Flight {
        final Vec3 start, direction;
        final int begins;
        final boolean fang;
        boolean resolvingFangHit;
        final net.minecraft.server.level.ServerLevel level;
        Vec3 last;
        Flight(ServerPlayer p,Vec3 direction,boolean fang){
            start=last=p.position();
            this.direction=direction;
            this.fang=fang;
            begins=p.tickCount;
            level=p.serverLevel();
        }
    }

    static void register(){
        CHANNEL.registerMessage(0,Intent.class,Intent::encode,Intent::decode,Intent::handle,
            Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(1,Animation.class,Animation::encode,Animation::decode,Animation::handle,
            Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(2,HitFeedback.class,HitFeedback::encode,HitFeedback::decode,HitFeedback::handle,
            Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        MinecraftForge.EVENT_BUS.addListener(FeralPounce::tick);
    }

    static boolean eligible(Player p){
        return (FeralAbility.clawsOut(p) || FangCombat.canSlash(p)) && p.getOffhandItem().isEmpty() && !p.isPassenger()
            && p.onGround() && !p.getAbilities().flying && !p.isFallFlying()
            && !p.isInWaterOrBubble() && !p.isInLava() && !p.onClimbable() && !p.isUsingItem()
            && !p.isSleeping();
    }

    static void request(float yaw,float pitch){CHANNEL.sendToServer(new Intent(yaw,pitch));}

    static boolean active(ServerPlayer p){return FLIGHTS.containsKey(p);}

    static boolean resolvingFangHit(ServerPlayer p){
        var flight=FLIGHTS.get(p);
        return flight!=null && flight.resolvingFangHit;
    }

    static void catchWall(ServerPlayer p){FLIGHTS.remove(p);}

    static boolean start(ServerPlayer p){
        return start(p,p.getYRot(),p.getXRot());
    }

    private static boolean start(ServerPlayer p,float yaw,float pitch){
        if(!Float.isFinite(yaw) || !Float.isFinite(pitch))return false;
        // Use Fang's energy and flight profile whenever its claws are active, matching the HUD.
        boolean fang=FangCombat.canSlash(p);
        if(FeralSpin.active(p) || !eligible(p) || !p.isShiftKeyDown() || FeralClimb.gripping(p)
                || p.containerMenu!=p.inventoryMenu || p.tickCount<READY.getOrDefault(p,0)
                || fang && (active(p) || dev.xgeneration.storm.StormParalysis.active(p)))return false;
        if(fang){
            if(!FangEnergy.spend(p,FangEnergy.POUNCE_COST))return false;
        }else if(!Deadpool.spendEnergy(p,Deadpool.MAX_ENERGY/12f)){
            p.displayClientMessage(Component.translatable("message.xgeneration.feral.pounce.empty"),true);
            return false;
        }
        float aimPitch=Mth.clamp(pitch,-90,90);
        float heading=Mth.wrapDegrees(yaw);
        if(Math.abs(aimPitch)<=32){
            var target=acquire(p,heading,aimPitch,fang);
            if(target!=null){
                Vec3 delta=target.position().subtract(p.position());
                heading=(float)Math.toDegrees(Math.atan2(-delta.x,delta.z));
                aimPitch=(float)Mth.clamp(-Math.toDegrees(Math.atan2(delta.y,delta.horizontalDistance())),-22,22);
            }
        }
        Vec3 launch=launchVelocity(heading,aimPitch,fang);
        // Capture the accepted ground gait BEFORE the skill flight invalidates its lease.
        // This is a rendering choice only: launch, attack, cost, range and cooldown are identical.
        boolean quadOrigin=fang && FangQuadruped.active(p);
        FLIGHTS.put(p,new Flight(p,launch.normalize(),fang));
        READY.put(p,p.tickCount+COOLDOWN);
        velocity(p,launch);
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),new Animation(p.getId(),p.getUUID(),aimPitch,fang,quadOrigin));
        boolean metal = !fang && FeralImplants.material(p) != null;
        p.serverLevel().playSound(null, p.blockPosition(),
            metal ? FeralClawVfx.METAL_POUNCE.get() : SoundEvents.PLAYER_ATTACK_SWEEP,
            SoundSource.PLAYERS, .82f, metal ? 1f : .84f);
        // 起跳瞬间脚下气流爆尘，强化飞扑爆发力
        p.serverLevel().sendParticles(net.minecraft.core.particles.ParticleTypes.CLOUD,
            p.getX(), p.getY() + 0.12, p.getZ(), 7, 0.25, 0.05, 0.25, 0.06);
        return true;
    }

    private static LivingEntity acquire(ServerPlayer p,float yaw,float pitch,boolean fang){
        double range=fang?FANG_RANGE:RANGE;
        Vec3 look=Vec3.directionFromRotation(pitch,yaw);
        LivingEntity best=null;
        double closest=Math.cos(Math.toRadians(24));
        for(var t:p.serverLevel().getEntitiesOfClass(LivingEntity.class,p.getBoundingBox().inflate(range,3,range),
                t->validTarget(p,t) && t.isAttackable() && !(t instanceof net.minecraft.world.entity.decoration.ArmorStand)
                        && (!fang || validFangTarget(p,t)))){
            Vec3 delta=t.position().subtract(p.position());
            if(delta.lengthSqr()>range*range || delta.horizontalDistanceSqr()<.25)continue;
            double score=look.dot(delta.normalize());
            if(score>closest && p.hasLineOfSight(t)){
                closest=score;
                best=t;
            }
        }
        return best;
    }

    static Vec3 launchVelocity(float yaw,float pitch){
        return launchVelocity(yaw,pitch,false);
    }

    static Vec3 launchVelocity(float yaw,float pitch,boolean fang){
        var aim=Vec3.directionFromRotation(Mth.clamp(pitch,-90,90),yaw);
        // Add a small hop for level aim, but keep downward aim from punching into the floor.
        double lift=aim.y>=0?.37+.64*aim.y:Math.max(.12,.37+.39*aim.y);
        if(fang){
            // Stronger horizontal impulse gives real travel, yet stays within motion-packet limits.
            lift*=1+.12*Math.abs(aim.y);
            return new Vec3(aim.x*3.48,lift,aim.z*3.48);
        }
        return new Vec3(aim.x*2.4,lift,aim.z*2.4);
    }

    private static Vec3 atRange(Vec3 start,Vec3 last,Vec3 now,double range){
        // Clip only the Fang flight's last sweep at its real range boundary.
        Vec3 step=now.subtract(last), offset=last.subtract(start);
        double a=step.lengthSqr();
        if(a<=1.0e-8)return last;
        double b=offset.dot(step), c=offset.lengthSqr()-range*range;
        double t=(-b+Math.sqrt(Math.max(0,b*b-a*c)))/a;
        return last.add(step.scale(Mth.clamp(t,0,1)));
    }

    private static void velocity(ServerPlayer p,Vec3 motion){
        p.setDeltaMovement(motion);
        p.connection.send(new ClientboundSetEntityMotionPacket(p.getId(),motion));
    }

    private static void tick(TickEvent.PlayerTickEvent e){
        if(e.phase!=TickEvent.Phase.END || !(e.player instanceof ServerPlayer p))return;
        // The configured sneak+use chord may arrive ahead of vanilla's crouch packet.
        // Allow Fang a two-tick grace period, but never launch without real server sneak state.
        var pending=PENDING.get(p);
        if(pending!=null){
            if(p.tickCount>pending.expires || p.serverLevel()!=pending.level || !eligible(p)
                    || !FangCombat.canSlash(p)
                    || dev.xgeneration.storm.StormParalysis.active(p))PENDING.remove(p);
            else if(p.isShiftKeyDown()){
                PENDING.remove(p);
                start(p,pending.yaw,pending.pitch);
            }
        }
        var f=FLIGHTS.get(p);
        if(f==null)return;
        Vec3 now=p.position();
        Vec3 step=now.subtract(f.last);
        double traveled=now.distanceTo(f.start);
        int age=p.tickCount-f.begins;
        double range=f.fang?FANG_RANGE:RANGE;
        int window=flightWindow(f.fang);
        boolean validClaws=f.fang?FangCombat.canSlash(p)
                && !p.isFallFlying() && !p.isSleeping() && !p.onClimbable()
                && !dev.xgeneration.storm.StormParalysis.active(p):FeralAbility.clawsOut(p);
        if(!validClaws || !p.getOffhandItem().isEmpty() || p.isPassenger() || p.serverLevel()!=f.level
                || p.isInWaterOrBubble() || p.isInLava() || p.getAbilities().flying || age>window
                || (!f.fang && traveled>range+.35) || step.lengthSqr()>20.25){
            FLIGHTS.remove(p);
            return;
        }
        boolean endOfRange=f.fang && traveled>=range;
        if(endOfRange){
            if(f.last.distanceToSqr(f.start)>=range*range){
                FLIGHTS.remove(p);
                return;
            }
            now=atRange(f.start,f.last,now,range);
            step=now.subtract(f.last);
        }
        Vec3 offset=new Vec3(0,.68,0);
        // Follow actual three-dimensional motion so gravity does not pull the player out of the hit sweep.
        Vec3 tangent=step.lengthSqr()>.004?step.normalize():f.direction;
        Vec3 from=f.last.add(offset), to=now.add(offset).add(tangent.scale(Math.min(1.05,Math.max(0,range-traveled))));
        // Clip the actual claw path too: eye sight alone can see over a low obstacle.
        var wall=p.level().clip(new net.minecraft.world.level.ClipContext(from,to,
            net.minecraft.world.level.ClipContext.Block.COLLIDER,net.minecraft.world.level.ClipContext.Fluid.NONE,p));
        if(wall.getType()==net.minecraft.world.phys.HitResult.Type.BLOCK)to=wall.getLocation();
        f.last=now;
        LivingEntity nearest=null;
        double depth=Double.POSITIVE_INFINITY;
        for(var target:p.serverLevel().getEntitiesOfClass(LivingEntity.class,new AABB(from,to).inflate(.85),t->validTarget(p,t) && (!f.fang || validFangTarget(p,t)))){
            var box=target.getBoundingBox().inflate(.62,.43,.62);
            var contact=box.contains(from)?Optional.of(from):box.clip(from,to);
            if(contact.isEmpty() || !p.hasLineOfSight(target))continue;
            double d=contact.get().distanceToSqr(from);
            if(d<depth){depth=d;nearest=target;}
        }
        if(nearest!=null){
            // Wolverine's original material hooks stay unchanged. Keep the Fang marker through
            // hurt() only, so its ordinary-melee heal doesn't stack with its pounce heal.
            if(!f.fang)FLIGHTS.remove(p);
            boolean hitLanded = false;
            boolean metal = !f.fang && FeralImplants.material(p) != null;
            try{
                if(!MinecraftForge.EVENT_BUS.post(new net.minecraftforge.event.entity.player.AttackEntityEvent(p,nearest))){
                    f.resolvingFangHit=f.fang;
                    if(f.fang){
                        int heal=FangFrenzy.pounceHit(p,nearest,p.damageSources().playerAttack(p),9f);
                        if(heal>0){p.heal(heal); hitLanded = true;}
                        else if(nearest.hurtTime > 0) hitLanded = true;
                    } else if (nearest.hurt(p.damageSources().playerAttack(p), 4f)) {
                        hitLanded = true;
                    }
                    f.resolvingFangHit=false;
                }
            }finally{
                FLIGHTS.remove(p); // One hit per activation, including shielded/cancelled hits.
            }
            if(hitLanded){
                var sl = p.serverLevel();
                double hx = nearest.getX(), hy = nearest.getY(0.55), hz = nearest.getZ();
                // 穿刺/撕裂层次音效：金属利爪带金属刺入声，剑齿虎带野兽低吼，共同叠加重击穿透声
                if(metal){
                    sl.playSound(null, hx, hy, hz, FeralClawVfx.METAL_IMPACT.get(), SoundSource.PLAYERS, 1.0f, 0.94f);
                }
                sl.playSound(null, hx, hy, hz, SoundEvents.TRIDENT_HIT, SoundSource.PLAYERS, 0.72f, metal ? 1.15f : 0.90f);
                sl.playSound(null, hx, hy, hz, SoundEvents.PLAYER_ATTACK_CRIT, SoundSource.PLAYERS, 0.95f, f.fang ? 0.76f : 0.86f);
                if(f.fang){
                    sl.playSound(null, hx, hy, hz, SoundEvents.WOLF_GROWL, SoundSource.PLAYERS, 0.42f, 0.62f);
                }
                // 血花、暴击火花与爪痕粒子爆发
                sl.sendParticles(BLOOD_BURST, hx, hy, hz, 18, 0.24, 0.30, 0.24, 0.14);
                sl.sendParticles(net.minecraft.core.particles.ParticleTypes.CRIT, hx, hy, hz, 14, 0.22, 0.26, 0.22, 0.20);
                sl.sendParticles(net.minecraft.core.particles.ParticleTypes.SWEEP_ATTACK, hx, hy, hz, 1, 0.0, 0.0, 0.0, 0.0);
                if(metal){
                    sl.sendParticles(net.minecraft.core.particles.ParticleTypes.ELECTRIC_SPARK, hx, hy, hz, 10, 0.20, 0.25, 0.20, 0.18);
                }
                // 命中目标产生明显受击顿挫与击退，攻击者获得利爪嵌入后的轻微回弹感
                Vec3 dir = f.direction;
                nearest.push(dir.x * 0.42, 0.18, dir.z * 0.42);
                nearest.hurtMarked = true;
                CHANNEL.send(PacketDistributor.PLAYER.with(() -> p), new HitFeedback(f.fang, metal));
            }
            Vec3 motion=p.getDeltaMovement();
            velocity(p, hitLanded
                ? new Vec3(motion.x * 0.12, Math.max(0.11, Math.min(motion.y, 0.14)), motion.z * 0.12)
                : new Vec3(motion.x * 0.24, Math.min(motion.y, 0.07), motion.z * 0.24));
            return;
        }
        if(endOfRange || p.horizontalCollision || age>3 && (p.onGround() || p.verticalCollision))FLIGHTS.remove(p);
    }

    private static boolean validFangTarget(ServerPlayer p,LivingEntity target){
        return target.isAttackable() && !p.isAlliedTo(target)
                && !(target instanceof net.minecraft.world.entity.decoration.ArmorStand)
                && (!(target instanceof Player other) || !other.isCreative());
    }

    static boolean validTarget(ServerPlayer p,LivingEntity target){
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
            if(p!=null)ctx.enqueueWork(()->{
                if(dev.xgeneration.storm.StormParalysis.active(p))return;
                if(!p.isShiftKeyDown() && FangCombat.canSlash(p) && eligible(p)
                        && Float.isFinite(m.yaw) && Float.isFinite(m.pitch) && !active(p)
                        && p.tickCount>=READY.getOrDefault(p,0) && p.containerMenu==p.inventoryMenu){
                    PENDING.putIfAbsent(p,new Pending(m.yaw,m.pitch,p.tickCount+2,p.serverLevel()));
                    return;
                }
                PENDING.remove(p);
                start(p,m.yaw,m.pitch);
            });
            ctx.setPacketHandled(true);
        }
    }
    private record Animation(int entity,UUID actor,float pitch,boolean fang,boolean quadOrigin) {
        void encode(FriendlyByteBuf b){
            b.writeVarInt(entity).writeUUID(actor).writeFloat(pitch).writeBoolean(fang).writeBoolean(quadOrigin);
        }
        static Animation decode(FriendlyByteBuf b){
            return new Animation(b.readVarInt(),b.readUUID(),b.readFloat(),b.readBoolean(),b.readBoolean());
        }
        static void handle(Animation m,java.util.function.Supplier<NetworkEvent.Context> supplier){
            var ctx=supplier.get();
            ctx.enqueueWork(()->FeralTraversalClient.acceptPounceAnimation(m.entity,m.actor,m.pitch,m.fang,m.quadOrigin));
            ctx.setPacketHandled(true);
        }
    }
    private record HitFeedback(boolean fang,boolean metal) {
        void encode(FriendlyByteBuf b){b.writeBoolean(fang);b.writeBoolean(metal);}
        static HitFeedback decode(FriendlyByteBuf b){return new HitFeedback(b.readBoolean(),b.readBoolean());}
        static void handle(HitFeedback m,java.util.function.Supplier<NetworkEvent.Context> supplier){
            var ctx=supplier.get();
            ctx.enqueueWork(()->FeralCombatClient.pounceImpact(m.fang,m.metal));
            ctx.setPacketHandled(true);
        }
    }
}
