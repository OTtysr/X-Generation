package dev.xgeneration.nightcrawler;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;

public final class NightcrawlerTeam {
    public static final int MAX_PASSENGERS=3;
    private static final int JOIN_TICKS=20*20;
    private static final double JOIN_RANGE_SQ=16;
    private static final String READY="xgeneration.nightcrawler_team";
    private record Consent(UUID leader,long end){}
    public record Seat(ServerPlayer rider,Vec3 destination){}
    private static final Map<ServerPlayer,Consent> WAITING=new WeakHashMap<>();

    private NightcrawlerTeam(){}
    static void register(){MinecraftForge.EVENT_BUS.addListener(NightcrawlerTeam::join);}
    private static void join(PlayerInteractEvent.EntityInteract e){
        if(e.getHand()!=InteractionHand.MAIN_HAND||!(e.getEntity() instanceof ServerPlayer rider)
            ||!(e.getTarget() instanceof ServerPlayer leader)||!rider.isShiftKeyDown()||!rider.getMainHandItem().isEmpty()
            ||!Nightcrawler.canCast(leader)||!close(rider,leader)||!rider.hasLineOfSight(leader))return;
        if(!NightcrawlerProgress.team(leader)){
            rider.displayClientMessage(Component.translatable("message.xgeneration.nightcrawler.team_locked"),true);
            e.setCancellationResult(InteractionResult.CONSUME);
            e.setCanceled(true);
            return;
        }
        boolean enabled=toggle(rider,leader);
        rider.displayClientMessage(Component.translatable(enabled?"message.xgeneration.nightcrawler.joined":"message.xgeneration.nightcrawler.left",leader.getDisplayName()),true);
        leader.displayClientMessage(Component.translatable(enabled?"message.xgeneration.nightcrawler.member_joined":"message.xgeneration.nightcrawler.member_left",rider.getDisplayName()),true);
        e.setCancellationResult(InteractionResult.SUCCESS);
        e.setCanceled(true);
    }
    private static boolean close(ServerPlayer rider,ServerPlayer leader){
        return rider!=leader&&rider.isAlive()&&!rider.isSpectator()&&!rider.isPassenger()&&!rider.isVehicle()
            &&!rider.isSleeping()&&rider.level()==leader.level()&&rider.distanceToSqr(leader)<=JOIN_RANGE_SQ;
    }
    private static boolean enrolled(ServerPlayer rider,ServerPlayer leader){
        var consent=WAITING.get(rider);
        return consent!=null&&consent.leader().equals(leader.getUUID())&&consent.end()>leader.serverLevel().getGameTime()
            &&close(rider,leader)&&rider.hasLineOfSight(leader);
    }
    static boolean toggle(ServerPlayer rider,ServerPlayer leader){
        if(enrolled(rider,leader)){WAITING.remove(rider);return false;}
        WAITING.put(rider,new Consent(leader.getUUID(),leader.serverLevel().getGameTime()+JOIN_TICKS));
        return true;
    }

    public static boolean rescue(ServerPlayer leader){
        if(!NightcrawlerProgress.team(leader)||NightcrawlerSting.target(leader)!=null||!Nightcrawler.canCast(leader)||!Nightcrawler.ready(leader,READY))return false;
        var riders=leader.serverLevel().players().stream()
            .filter(p->p.connection!=null&&enrolled(p,leader))
            .sorted(Comparator.comparingDouble(leader::distanceToSqr))
            .limit(MAX_PASSENGERS).toList();
        if(riders.isEmpty()){
            leader.displayClientMessage(Component.translatable("message.xgeneration.nightcrawler.no_group"),true);
            return false;
        }
        Vec3 end=Nightcrawler.ground(leader,Nightcrawler.aim(leader,12));
        List<Seat> seats=end==null?List.of():plan(leader,end,riders);
        if(seats.size()!=riders.size()+1||seats.stream().anyMatch(seat->Nightcrawler.approved(seat.rider(),seat.destination())==null)){
            leader.displayClientMessage(Component.translatable("message.xgeneration.nightcrawler.no_group_landing"),true);
            return false;
        }
        Nightcrawler.spend(leader,READY,100);
        for(Seat seat:seats){
            ServerPlayer p=seat.rider();
            Nightcrawler.move(p,seat.destination(),p.getYRot(),p.getXRot(),p==leader);
            if(p!=leader)WAITING.remove(p);
        }
        NightcrawlerProgress.completed(leader);
        leader.displayClientMessage(Component.translatable("message.xgeneration.nightcrawler.carried",riders.size()),true);
        return true;
    }

    // Reserve a distinct standing AABB per person before moving anyone.
    public static List<Seat> plan(ServerPlayer leader,Vec3 end,List<ServerPlayer> riders){
        if(riders.isEmpty()||riders.size()>MAX_PASSENGERS||!Nightcrawler.valid(leader,end))return List.of();
        ArrayList<Seat> seats=new ArrayList<>();
        ArrayList<AABB> reserved=new ArrayList<>();
        seats.add(new Seat(leader,end));reserved.add(box(leader,end));
        for(var rider:riders){
            if(!close(rider,leader)||seats.stream().anyMatch(s->s.rider()==rider))return List.of();
            Vec3 picked=null;
            for(double radius:new double[]{.95,1.48}){
                for(int i=0;i<8;i++){
                    double theta=(i*.25)*Math.PI;
                    var hint=end.add(Math.cos(theta)*radius,0,Math.sin(theta)*radius);
                    Vec3 p=Nightcrawler.nearSurface(rider,hint,end.y,0);
                    if(p==null||Math.abs(p.y-end.y)>.60)continue;
                    AABB test=box(rider,p);
                    if(reserved.stream().anyMatch(test::intersects))continue;
                    picked=p;break;
                }
                if(picked!=null)break;
            }
            if(picked==null)return List.of();
            seats.add(new Seat(rider,picked));reserved.add(box(rider,picked));
        }
        return List.copyOf(seats);
    }
    private static AABB box(ServerPlayer p,Vec3 pos){
        return p.getDimensions(Pose.STANDING).makeBoundingBox(pos).inflate(.07,0,.07);
    }
}