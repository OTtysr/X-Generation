package dev.xgeneration.feral;

import dev.xgeneration.deadpool.Deadpool;

import dev.xgeneration.XGeneration;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;

final class FeralSpin {
    static final int TURNS=2, DURATION=24;
    private static final int TICKS_PER_TURN=DURATION/TURNS, HIT_OFFSET=5;
    private static final double RADIUS=4;
    private static final Map<ServerPlayer,Spin> ACTIVE=new WeakHashMap<>();
    private static final net.minecraftforge.network.simple.SimpleChannel CHANNEL=NetworkRegistry.newSimpleChannel(
        XGeneration.id("feral_spin"),()->"1","1"::equals,"1"::equals);
    private static final class Spin {
        final int start;
        final net.minecraft.server.level.ServerLevel level;
        int nextHitAge=HIT_OFFSET;
        Spin(ServerPlayer p){start=p.tickCount;level=p.serverLevel();}
    }

    static void register(){
        CHANNEL.registerMessage(0,Animation.class,Animation::encode,Animation::decode,Animation::handle,
            Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        MinecraftForge.EVENT_BUS.addListener(FeralSpin::tick);
    }

    static boolean active(ServerPlayer p){return ACTIVE.containsKey(p);}

    static boolean eligible(Player p){
        return FeralAbility.clawsOut(p) && p.getOffhandItem().isEmpty() && !p.isPassenger()
            && !p.getAbilities().flying && !p.isFallFlying() && !p.isInWaterOrBubble()
            && !p.isInLava() && !p.onClimbable() && !p.isUsingItem() && !p.isSleeping();
    }

    static void start(ServerPlayer p){
        if(!eligible(p) || active(p) || FeralPounce.active(p) || FeralClimb.gripping(p))return;
        if(!Deadpool.spendEnergy(p,Deadpool.MAX_ENERGY/6f)){
            p.displayClientMessage(Component.translatable("message.xgeneration.feral.spin.empty"),true);
            return;
        }
        ACTIVE.put(p,new Spin(p));
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),new Animation(p.getId()));
    }

    static float spinDegrees(float progress){
        return 360f*TURNS*(.52f*progress+.48f*progress*progress*(3-2*progress));
    }

    private static void tick(TickEvent.PlayerTickEvent e){
        if(e.phase!=TickEvent.Phase.END || !(e.player instanceof ServerPlayer p))return;
        var spin=ACTIVE.get(p);
        if(spin==null)return;
        int age=p.tickCount-spin.start;
        if(age>=DURATION || p.serverLevel()!=spin.level || !eligible(p) || FeralClimb.gripping(p)){
            ACTIVE.remove(p);
            return;
        }
        // Leave the normal damage immunity intact: turns are 12 ticks apart.
        if(age<spin.nextHitAge)return;
        spin.nextHitAge+=TICKS_PER_TURN;
        boolean lastTurn=spin.nextHitAge>=DURATION;
        sweepSound(p,age,lastTurn);
        for(var t:spin.level.getEntitiesOfClass(LivingEntity.class,p.getBoundingBox().inflate(RADIUS,.5,RADIUS),t->valid(p,t))){
            if(!MinecraftForge.EVENT_BUS.post(new AttackEntityEvent(p,t))
                && t.hurt(p.damageSources().playerAttack(p),2f)){
                t.knockback(lastTurn?.45:.12,p.getX()-t.getX(),p.getZ()-t.getZ());
            }
        }
    }

    private static void sweepSound(ServerPlayer p,int age,boolean lastTurn){
        var edge=net.minecraft.world.phys.Vec3.directionFromRotation(0,
            p.getYRot()+spinDegrees((float)age/DURATION));
        double x=p.getX()+edge.x*.78,y=p.getY()+p.getBbHeight()*.53,z=p.getZ()+edge.z*.78;
        // The first bite is heavier; the second has a brighter wind-up pitch.
        var level=p.serverLevel();
        if (FeralImplants.material(p) != null) {
            level.playSound(null, x, y, z, FeralClawVfx.METAL_SPIN.get(), SoundSource.PLAYERS,
                lastTurn ? .93f : .86f, lastTurn ? 1.08f : .96f);
            return;
        }
        level.playSound(null,x,y,z,SoundEvents.TRIDENT_RIPTIDE_1,SoundSource.PLAYERS,
            lastTurn?.48f:.39f,lastTurn?1.54f:1.28f);
        level.playSound(null,x,y,z,SoundEvents.PLAYER_ATTACK_SWEEP,SoundSource.PLAYERS,
            lastTurn?.93f:.86f,lastTurn?1.15f:.86f);
    }

    private static boolean valid(ServerPlayer p,LivingEntity t){
        var box=t.getBoundingBox();
        double dx=Math.max(box.minX-p.getX(),Math.max(0,p.getX()-box.maxX));
        double dz=Math.max(box.minZ-p.getZ(),Math.max(0,p.getZ()-box.maxZ));
        return t!=p && !(t instanceof net.minecraft.world.entity.decoration.ArmorStand) && t.isAlive() && !t.isSpectator() && dx*dx+dz*dz<=RADIUS*RADIUS
            && !t.isAlliedTo(p) && !(t instanceof TamableAnimal pet && pet.isOwnedBy(p))
            && (!(t instanceof Player other) || p.canHarmPlayer(other)) && p.hasLineOfSight(t);
    }

    private record Animation(int entity){
        void encode(FriendlyByteBuf b){b.writeVarInt(entity);}
        static Animation decode(FriendlyByteBuf b){return new Animation(b.readVarInt());}
        static void handle(Animation m,java.util.function.Supplier<NetworkEvent.Context> supplier){
            var ctx=supplier.get();
            ctx.enqueueWork(()->{
                FeralCombatClient.spin(m.entity);
                FeralClawVfxClient.spin(m.entity);
            });
            ctx.setPacketHandled(true);
        }
    }
}
