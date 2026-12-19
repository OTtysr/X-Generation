package dev.xgeneration.storm;

import dev.xgeneration.XGeneration;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/** Discrete, owner-only cues for already credited cloud energy. No cosmetic prediction or gameplay writes. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,bus=Mod.EventBusSubscriber.Bus.MOD)
final class StormCloudChargeFeedback {
    private static final int DRAW=0, OVERFLOW=1, BREAKTHROUGH=2;
    private static final WeakHashMap<ServerPlayer,Beat> BEATS=new WeakHashMap<>();
    private static SimpleChannel channel;

    private record Beat(ResourceLocation dimension,long at,int kind) {}

    private StormCloudChargeFeedback() {}

    @SubscribeEvent
    public static void setup(FMLCommonSetupEvent event) {
        if (channel!=null) return;
        channel=NetworkRegistry.newSimpleChannel(XGeneration.id("storm_cloud_charge_feedback"),
                ()->"1","1"::equals,"1"::equals);
        channel.registerMessage(0,Cue.class,Cue::encode,Cue::decode,(cue,context)->{
            var ctx=context.get();
            if (cue.valid()) ctx.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                    ()->()->Client.play(cue)));
            ctx.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    static void accepted(ServerPlayer player,boolean overflow,boolean breakthrough) {
        if (channel==null || player==null || player.connection==null || !player.isAlive() || player.isRemoved()
                || player.isCreative() || player.isSpectator()) return;
        var level=player.serverLevel();
        var dimension=level.dimension().location();
        long now=level.getGameTime();
        Beat old=BEATS.get(player);
        if (old!=null && old.dimension.equals(dimension) && now>=old.at) {
            long gap=now-old.at;
            boolean rising=overflow && old.kind==DRAW;
            if (!breakthrough && gap<(rising?3:overflow?8:11)) return;
            if (breakthrough && gap==0 && old.kind==BREAKTHROUGH) return;
        }
        int kind=breakthrough?BREAKTHROUGH:overflow?OVERFLOW:DRAW;
        BEATS.put(player,new Beat(dimension,now,kind));
        channel.send(PacketDistributor.PLAYER.with(()->player),new Cue(dimension,player.getUUID(),player.getId(),now,kind));
    }

    private record Cue(ResourceLocation dimension,UUID owner,int actor,long at,int kind) {
        void encode(FriendlyByteBuf buf) {
            buf.writeResourceLocation(dimension);
            buf.writeUUID(owner);
            buf.writeVarInt(actor);
            buf.writeVarLong(at);
            buf.writeByte(kind);
        }

        static Cue decode(FriendlyByteBuf buf) {
            return new Cue(buf.readResourceLocation(),buf.readUUID(),buf.readVarInt(),buf.readVarLong(),
                    buf.readUnsignedByte());
        }

        boolean valid() { return actor>=0 && at>=0 && kind>=DRAW && kind<=BREAKTHROUGH; }
    }

    private static final class Client {
        private static ClientLevel scene;
        private static LocalPlayer owner;
        private static long last=Long.MIN_VALUE;
        private static int lastKind=-1;

        static void play(Cue cue) {
            var mc=Minecraft.getInstance();
            LocalPlayer who=mc.player;
            if (scene!=mc.level || owner!=who) {
                scene=mc.level;
                owner=who;
                last=Long.MIN_VALUE;
                lastKind=-1;
            }
            if (scene==null || who==null || !who.isAlive() || who.isRemoved() || who.isSpectator() || who.isCreative()
                    || mc.isPaused() || mc.screen!=null || who.getId()!=cue.actor || !who.getUUID().equals(cue.owner)
                    || !scene.dimension().location().equals(cue.dimension)) return;
            // This is an accepted live tick, not a state snapshot that can replay a burst on rejoin.
            long age=scene.getGameTime()-cue.at;
            if (cue.at<last || cue.at==last && cue.kind<=lastKind || age< -3 || age>9) return;
            last=cue.at;
            lastKind=cue.kind;
            if (cue.kind==BREAKTHROUGH) {
                sound(who,SoundEvents.TRIDENT_HIT,.33f,.83f);
                sound(who,SoundEvents.AMETHYST_BLOCK_CHIME,.31f,1.11f);
            } else if (cue.kind==OVERFLOW) {
                sound(who,SoundEvents.TRIDENT_RIPTIDE_1,.17f,.69f);
                sound(who,SoundEvents.AMETHYST_BLOCK_HIT,.17f,.92f);
            } else {
                sound(who,SoundEvents.AMETHYST_BLOCK_HIT,.15f,.77f);
            }
            StormImpactFeedback.cloudCharge(who.getId(),cue.kind==OVERFLOW,cue.kind==BREAKTHROUGH);
        }

        private static void sound(LocalPlayer who,SoundEvent sound,float volume,float pitch) {
            scene.playLocalSound(who.getX(),who.getY()+who.getBbHeight()*.55,who.getZ(),sound,
                    SoundSource.PLAYERS,volume,pitch,false);
        }
    }
}
