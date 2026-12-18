package dev.xgeneration.feral;

import dev.xgeneration.XGeneration;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;

public final class FeralClawVfx {
    private record Swing(long tick, boolean right) {}
    private static final Map<ServerPlayer,Swing> LAST = new WeakHashMap<>();
    private record SprintSample(net.minecraft.server.level.ServerLevel level,double x,double z,long tick,long movedAt) {}
    private static final Map<ServerPlayer,SprintSample> SPRINT = new WeakHashMap<>();
    private static final net.minecraftforge.network.simple.SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
        XGeneration.id("feral_claw_vfx"), ()->"5", "5"::equals, "5"::equals);

    private FeralClawVfx() {}

    static void register() {
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(FeralClawVfx::sampleSprint);
        CHANNEL.registerMessage(0, Request.class, (m,b)->{}, b->new Request(), Request::handle,
            Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(1, Slash.class, Slash::encode, Slash::decode, Slash::handle,
            Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    static void request() {
        CHANNEL.sendToServer(new Request());
    }

    public static void beastSlash(ServerPlayer p,boolean right,boolean cross){
        beastSlash(p,right,cross,0);
    }

    public static void beastSlash(ServerPlayer p,boolean right,boolean cross,float reach){
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),
            new Slash(p.getId(),p.getYRot(),p.getXRot(),right,cross,true,false,reach));
    }

    private static boolean groundedSprint(ServerPlayer p){
        return p.isSprinting()&&p.onGround()&&!p.isPassenger()&&!p.isInWaterOrBubble()&&!p.isInLava()&&!p.getAbilities().flying;
    }

    private static void sampleSprint(net.minecraftforge.event.TickEvent.PlayerTickEvent event){
        if(event.phase!=net.minecraftforge.event.TickEvent.Phase.END||!(event.player instanceof ServerPlayer p))return;
        if(!groundedSprint(p)){SPRINT.remove(p);return;}
        var level=p.serverLevel();long now=level.getGameTime();
        var old=SPRINT.get(p);long moved=Long.MIN_VALUE;
        if(old!=null&&old.level==level&&now>=old.tick&&now-old.tick<=2){
            double dx=p.getX()-old.x,dz=p.getZ()-old.z, distance=dx*dx+dz*dz;
            // Position packets currently apply server motion without updating xo or deltaMovement.
            if(distance<=4.0)moved=distance>.0025?now:old.movedAt;
        }
        SPRINT.put(p,new SprintSample(level,p.getX(),p.getZ(),now,moved));
    }

    private static boolean beastSprintSwing(ServerPlayer p){
        if(!groundedSprint(p))return false;
        var sample=SPRINT.get(p);
        if(sample==null||sample.level!=p.serverLevel())return false;
        long now=p.serverLevel().getGameTime();
        if(now<sample.tick||now-sample.tick>2)return false;
        double dx=p.getX()-sample.x,dz=p.getZ()-sample.z,distance=dx*dx+dz*dz;
        return distance>.0025&&distance<=4.0 || sample.movedAt!=Long.MIN_VALUE&&now>=sample.movedAt&&now-sample.movedAt<=1;
    }

    private record Request() {
        private static void handle(Request m, Supplier<NetworkEvent.Context> supplier) {
            var ctx=supplier.get();
            var p=ctx.getSender();
            if(p!=null)ctx.enqueueWork(()->{
                if(dev.xgeneration.storm.StormParalysis.active(p))return;
                boolean beast=dev.xgeneration.beast.Beast.appearance(p);
                if((beast?!dev.xgeneration.beast.Beast.usesBareSlash(p):!FeralAbility.clawsOut(p))
                    || !p.getOffhandItem().isEmpty() || p.isUsingItem() ||
                    FeralSpin.active(p) || FeralPounce.active(p) || FeralClimb.gripping(p) ||
                    p.containerMenu!=p.inventoryMenu) return;
                long now=p.serverLevel().getGameTime();
                var last=LAST.get(p);
                if(last!=null && now>=last.tick && now-last.tick<4)return;
                boolean running=beast?beastSprintSwing(p):p.isSprinting();
                boolean lastRight=last!=null && last.right;
                boolean right=!lastRight;
                // Ordinary and sprint slashes share one authoritative left/right sequence.
                LAST.put(p,new Swing(now,right));
                if(beast){
                    CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),
                        new Slash(p.getId(),p.getYRot(),p.getXRot(),right,running,true,true,0));
                    return;
                }
                p.serverLevel().playSound(null,p.getX(),p.getEyeY()-.16,p.getZ(),
                    SoundEvents.PLAYER_ATTACK_SWEEP,SoundSource.PLAYERS,.64f,right?1.28f:1.16f);
                p.serverLevel().playSound(null,p.getX(),p.getEyeY()-.16,p.getZ(),
                    SoundEvents.TRIDENT_THROW,SoundSource.PLAYERS,.25f,right?1.63f:1.47f);
                CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),
                    new Slash(p.getId(),p.getYRot(),p.getXRot(),right,running,false,false,0));
            });
            ctx.setPacketHandled(true);
        }
    }

    private record Slash(int entity,float yaw,float pitch,boolean right,boolean running,boolean beast,boolean basic,float reach) {
        void encode(FriendlyByteBuf b){b.writeVarInt(entity).writeFloat(yaw).writeFloat(pitch).writeBoolean(right).writeBoolean(running).writeBoolean(beast).writeBoolean(basic).writeFloat(reach);}
        static Slash decode(FriendlyByteBuf b){return new Slash(b.readVarInt(),b.readFloat(),b.readFloat(),b.readBoolean(),b.readBoolean(),b.readBoolean(),b.readBoolean(),b.readFloat());}
        static void handle(Slash m, Supplier<NetworkEvent.Context> supplier) {
            var ctx=supplier.get();
            ctx.enqueueWork(()->FeralClawVfxClient.slash(m.entity,m.yaw,m.pitch,m.right,m.running,m.beast,m.basic,m.reach));
            ctx.setPacketHandled(true);
        }
    }
}