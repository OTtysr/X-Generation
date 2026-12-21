package dev.xgeneration.storm;

import java.util.WeakHashMap;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceKey;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** Short, spatial cues for accepted wind actions. No gameplay, tick loop or local camera control. */
final class StormWindFeedback {
    private static final WeakHashMap<ServerPlayer,BladeBeat> BLADE_BEATS=new WeakHashMap<>();
    private record BladeBeat(ResourceKey<Level> dimension,long at) {}

    private StormWindFeedback() {}

    static void gust(ServerPlayer player, Vec3 palm, Vec3 aim, boolean recoil) {
        ServerLevel level=player.serverLevel();
        Vec3 at=palm.add(aim.scale(.19));
        sound(level,at,SoundEvents.TRIDENT_RIPTIDE_1,recoil ? .61f : .48f,recoil ? .77f : .95f);
        sound(level,at,SoundEvents.PLAYER_ATTACK_SWEEP,recoil ? .46f : .68f,recoil ? 1.20f : 1.02f);
    }

    static void gustContact(ServerLevel level, Vec3 at, boolean living) {
        sound(level,at,living ? SoundEvents.PLAYER_ATTACK_KNOCKBACK : SoundEvents.WOOL_HIT,
                living ? .55f : .36f,living ? .83f : .87f);
        air(level,at,ParticleTypes.POOF,living ? 6 : 4,.15,.13,.095);
    }

    static void bladeContact(ServerPlayer player,Vec3 at) {
        ServerLevel level=player.serverLevel();
        long now=level.getGameTime();
        BladeBeat previous=BLADE_BEATS.get(player);
        if (previous!=null && previous.dimension.equals(level.dimension()) && now>=previous.at && now-previous.at<5) return;
        BLADE_BEATS.put(player,new BladeBeat(level.dimension(),now));
        sound(level,at,SoundEvents.PLAYER_ATTACK_SWEEP,.46f,1.33f);
        if (at.distanceToSqr(player.position())>13*13)
            player.playNotifySound(SoundEvents.PLAYER_ATTACK_SWEEP,SoundSource.PLAYERS,.22f,1.48f);
    }

    static void fanContact(ServerLevel level,Vec3 at) {
        sound(level,at,SoundEvents.PLAYER_ATTACK_KNOCKBACK,.43f,.81f);
    }

    static void curtainStart(ServerPlayer player) {
        Vec3 at=front(player);
        sound(player.serverLevel(),at,SoundEvents.TRIDENT_RIPTIDE_1,.36f,1.26f);
        sound(player.serverLevel(),at,SoundEvents.PLAYER_ATTACK_SWEEP,.45f,.83f);
    }

    static void curtainBlock(ServerLevel level, Vec3 at, Vec3 bent) {
        sound(level,at,SoundEvents.SHIELD_BLOCK,.44f,1.27f);
        sound(level,at,SoundEvents.PLAYER_ATTACK_SWEEP,.32f,1.43f);
        Vec3 kick=bent.scale(.22);
        for(int i=0;i<4;i++) {
            Vec3 edge=at.add(0,(i-1.5)*.09,0).add(kick.scale(i*.24));
            level.sendParticles(ParticleTypes.CLOUD,edge.x,edge.y,edge.z,0,kick.x,kick.y+(.03*i),kick.z,1);
        }
    }

    static void curtainStop(ServerPlayer player) {
        sound(player.serverLevel(),front(player),SoundEvents.CANDLE_EXTINGUISH,.35f,1.17f);
    }

    static void charge(ServerPlayer player, boolean drill, boolean drillReady) {
        sound(player.serverLevel(),player.getEyePosition(),drillReady ? SoundEvents.CROSSBOW_QUICK_CHARGE_1
                : SoundEvents.PHANTOM_FLAP,drillReady ? .40f : (drill ? .47f : .31f),
                drillReady ? 1.49f : (drill ? 1.30f : 1.52f));
    }

    static void drillRelease(ServerPlayer player, Vec3 at) {
        sound(player.serverLevel(),at,SoundEvents.TRIDENT_RIPTIDE_2,.60f,.87f);
        sound(player.serverLevel(),at,SoundEvents.PLAYER_ATTACK_SWEEP,.67f,1.20f);
    }

    static void drillContact(ServerLevel level, Vec3 at, boolean wall) {
        sound(level,at,wall ? SoundEvents.PLAYER_ATTACK_STRONG : SoundEvents.PLAYER_ATTACK_KNOCKBACK,
                wall ? .56f : .52f,wall ? .66f : .90f);
        air(level,at,ParticleTypes.POOF,wall ? 8 : 6,.17,.15,.13);
    }

    static void fog(ServerLevel level, Vec3 anchor, boolean deploy) {
        sound(level,anchor,deploy ? SoundEvents.FIRE_EXTINGUISH : SoundEvents.PHANTOM_FLAP,
                deploy ? .47f : .49f,deploy ? 1.43f : .77f);
    }

    static void flightLift(ServerPlayer player,boolean ground) {
        sound(player.serverLevel(),player.position().add(0,.20,0),SoundEvents.TRIDENT_RIPTIDE_1,
                ground ? .35f : .29f,ground ? 1.18f : 1.34f);
    }

    static void flightLand(ServerPlayer player) {
        Vec3 at=player.position().add(0,.16,0);
        sound(player.serverLevel(),at,SoundEvents.WOOL_FALL,.36f,.88f);
        sound(player.serverLevel(),at,SoundEvents.PLAYER_ATTACK_SWEEP,.25f,1.38f);
        air(player.serverLevel(),at,ParticleTypes.CLOUD,7,.35,.05,.045);
    }

    private static Vec3 front(ServerPlayer player) {
        return player.position().add(0,1.14,0).add(Vec3.directionFromRotation(0,player.getYRot()).scale(.85));
    }

    private static void sound(ServerLevel level,Vec3 at,SoundEvent event,float volume,float pitch) {
        level.playSound(null,at.x,at.y,at.z,event,SoundSource.PLAYERS,volume,pitch);
    }

    private static void air(ServerLevel level,Vec3 at,SimpleParticleType particle,int count,
                            double width,double height,double speed) {
        level.sendParticles(particle,at.x,at.y,at.z,count,width,height,width,speed);
    }
}
