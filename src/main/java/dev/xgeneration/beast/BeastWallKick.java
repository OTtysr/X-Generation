package dev.xgeneration.beast;

import dev.xgeneration.XGeneration;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

public final class BeastWallKick {
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
        XGeneration.id("beast_kick"), () -> "5", "5"::equals, "5"::equals);
    private static final Map<Player, Integer> SERVER_LOCK = new WeakHashMap<>();
    private static final Map<Player, Integer> CLIENT_LOCK = new WeakHashMap<>();
    private record Kick() {}
    private record Pounce() {}
    private record Motion(int entityId,long start,boolean sweep,float aimY) {}
    private record Finish(int entityId,boolean hit) {}
    private record Impact(int strength) {}

    static void impact(ServerPlayer p,int strength){
        if(p.connection!=null)CHANNEL.send(net.minecraftforge.network.PacketDistributor.PLAYER.with(()->p),new Impact(strength));
    }

    static void pose(ServerPlayer p,boolean sweep){
        pose(p,sweep,(float)p.getLookAngle().y);
    }

    static void pose(ServerPlayer p,boolean sweep,float aimY){
        CHANNEL.send(net.minecraftforge.network.PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),
            new Motion(p.getId(),p.serverLevel().getGameTime(),sweep,aimY));
    }

    static void finishPounce(ServerPlayer p,boolean hit){
        if(p.connection!=null)
            CHANNEL.send(net.minecraftforge.network.PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),new Finish(p.getId(),hit));
    }

    private BeastWallKick() {}

    public static void register() {
        CHANNEL.registerMessage(0, Kick.class, (message, buffer) -> {}, buffer -> new Kick(),
            (message, context) -> {
                var ctx = context.get();
                ctx.enqueueWork(() -> {var p=ctx.getSender();if(p!=null && !dev.xgeneration.storm.StormParalysis.active(p))kick(p);});
                ctx.setPacketHandled(true);
            }, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(1,Motion.class,(m,b)->{
            b.writeVarInt(m.entityId());b.writeLong(m.start());b.writeBoolean(m.sweep());b.writeFloat(m.aimY());
        },b->new Motion(b.readVarInt(),b.readLong(),b.readBoolean(),b.readFloat()),(m,context)->{
            var ctx=context.get();
            ctx.enqueueWork(()->net.minecraftforge.fml.DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->Input.pose(m)));
            ctx.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(4,Finish.class,(m,b)->{b.writeVarInt(m.entityId());b.writeBoolean(m.hit());},
            b->new Finish(b.readVarInt(),b.readBoolean()),(m,context)->{
                var ctx=context.get();
                ctx.enqueueWork(()->net.minecraftforge.fml.DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->Input.finish(m)));
                ctx.setPacketHandled(true);
            },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(3,Pounce.class,(m,b)->{},b->new Pounce(),(m,context)->{
            var ctx=context.get();
            ctx.enqueueWork(()->{var p=ctx.getSender();if(p!=null && !dev.xgeneration.storm.StormParalysis.active(p))Beast.pounce(p);});
            ctx.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(2,Impact.class,(m,b)->b.writeByte(m.strength()),b->new Impact(b.readUnsignedByte()),(m,context)->{
            var ctx=context.get();
            ctx.enqueueWork(()->net.minecraftforge.fml.DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->BeastHitFeel.Client.impact(m.strength())));
            ctx.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    // Temporarily disable the climbable speed clamp while pushing off.
    public static boolean releasing(Player player) {
        var lock = player.level().isClientSide ? CLIENT_LOCK : SERVER_LOCK;
        Integer until = lock.get(player);
        if (until == null) return false;
        if (player.tickCount < until) return true;
        lock.remove(player);
        return false;
    }

    public static void requestKick(Player p){
        if(p.level().isClientSide&&!releasing(p)){
            CLIENT_LOCK.put(p,p.tickCount+8);
            CHANNEL.sendToServer(new Kick());
        }
    }

    private static void kick(ServerPlayer p) {
        if(p==null||!Beast.canUseWall(p)||p.onGround())return;
        var wall=dev.xgeneration.feral.FeralClimb.contact(p);
        if(wall==null)return;
        dev.xgeneration.feral.FeralClimb.release(p);
        SERVER_LOCK.put(p, p.tickCount + 8);
        // Push away from the actual wall face, even when the camera turns sideways.
        Vec3 away = Vec3.atLowerCornerOf(wall.getNormal()).scale(-.68);
        p.setDeltaMovement(away.add(0, .58, 0));
        p.hurtMarked = true;
        p.fallDistance = 0;
        p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.PLAYER_ATTACK_SWEEP,
            SoundSource.PLAYERS, .45f, 1.35f);
    }

    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
    public static final class Input {
        private static boolean useHeld;
        @SubscribeEvent
        public static void use(net.minecraftforge.client.event.InputEvent.InteractionKeyMappingTriggered e){
            var mc=net.minecraft.client.Minecraft.getInstance();var p=mc.player;
            if(!e.isUseItem()||p==null||mc.screen!=null||!Beast.appearance(p)||!p.isShiftKeyDown()
                ||(!p.onGround()&&!BeastActionPose.canQueuePounce(p))||p.isPassenger()||p.isInWaterOrBubble()||p.isInLava()||p.getAbilities().flying
                ||!p.getMainHandItem().isEmpty()||!p.getOffhandItem().isEmpty())return;
            e.setCanceled(true);
            e.setSwingHand(false);
            if(e.getHand()==net.minecraft.world.InteractionHand.MAIN_HAND&&!useHeld){
                useHeld=true;
                CHANNEL.sendToServer(new Pounce());
            }
        }
        private static void pose(Motion m){
            var level=net.minecraft.client.Minecraft.getInstance().level;
            if(level!=null) BeastActionPose.start(level.getEntity(m.entityId()),m.start(),m.sweep(),m.aimY());
        }

        private static void finish(Finish m){
            var level=net.minecraft.client.Minecraft.getInstance().level;
            if(level!=null)BeastActionPose.finish(level.getEntity(m.entityId()),m.hit());
        }

        @SubscribeEvent
        public static void onTick(TickEvent.ClientTickEvent event) {
            if (event.phase != TickEvent.Phase.END) return;
            var mc = net.minecraft.client.Minecraft.getInstance();
            if(!mc.options.keyUse.isDown())useHeld=false;
        }
    }
}
