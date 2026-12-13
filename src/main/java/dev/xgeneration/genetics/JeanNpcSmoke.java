package dev.xgeneration.genetics;

import dev.xgeneration.jean.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import java.util.*;
final class JeanNpcSmoke {
    static volatile int id=-1,witness=-1;
    static volatile BlockPos stage;
    static final Set<Integer> green=java.util.concurrent.ConcurrentHashMap.newKeySet(),red=java.util.concurrent.ConcurrentHashMap.newKeySet();
    static void check(String s,boolean ok){GeneticsClientSmoke.check("Jean Grey: "+s,ok);}
    static JeanMob mob(Minecraft mc){return mc.level.getEntity(id) instanceof JeanMob j?j:null;}
    static JeanMob mob(ServerPlayer p){return p.serverLevel().getEntity(id) instanceof JeanMob j?j:null;}
    static void move(ServerPlayer p,Vec3 target){p.connection.teleport(target.x,target.y,target.z,0,7);}
    static void setup(ServerPlayer p){
        var l=p.serverLevel();
        stage=GeneticsClientSmoke.editor;
        l.setDayTime(6000);
        for(int x=-6;x<=6;x++)for(int z=-6;z<=6;z++){
            l.setBlockAndUpdate(stage.offset(x,-1,z),Blocks.SMOOTH_STONE.defaultBlockState());
            for(int y=0;y<=3;y++)l.removeBlock(stage.offset(x,y,z),false);
            if(Math.abs(x)==6||Math.abs(z)==6)
                for(int y=0;y<2;y++)l.setBlockAndUpdate(stage.offset(x,y,z),Blocks.STONE.defaultBlockState());
        }
        l.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,new AABB(stage).inflate(12)).forEach(net.minecraft.world.entity.Entity::discard);
        l.getEntitiesOfClass(Terrigen.Mist.class,new AABB(stage).inflate(12)).forEach(net.minecraft.world.entity.Entity::discard);
        var j=JeanNpc.TYPE.get().create(l);if(j==null)throw new IllegalStateException("Jean missing");
        j.moveTo(Vec3.atBottomCenterOf(stage));j.setPersistenceRequired();l.addFreshEntity(j);id=j.getId();
        var v=EntityType.VILLAGER.create(l);if(v==null)throw new IllegalStateException("villager missing");
        v.setNoAi(true);v.moveTo(Vec3.atBottomCenterOf(stage.east(2).south(1)));l.addFreshEntity(v);witness=v.getId();
        move(p,Vec3.atBottomCenterOf(stage.north(3)));
        Objects.requireNonNull(p.getAttribute(Attributes.MAX_HEALTH)).setBaseValue(90);p.setHealth(90);
        p.getInventory().setItem(0,ItemStack.EMPTY);p.getInventory().selected=0;
        check("has persistent neutral AI, ordinary locomotion and a health pool",j instanceof net.minecraft.world.entity.NeutralMob&&j.getMaxHealth()>=40&&j.getNavigation()!=null);
        var natural=l.getEntitiesOfClass(JeanMob.class,new AABB(stage).inflate(128)).stream().filter(k->k.getId()!=id).count();
        System.out.println("[JEAN-NPC-QA] other naturally present nearby="+natural);
    }
    static void run(Minecraft mc,int tick){
        var j=mob(mc);
        if(j!=null&&j.getCastKind()!=0)(j.isPhoenix()?red:green).add(j.getCastKind());
        switch(tick){
            case 610 -> GeneticsClientSmoke.server(mc,JeanNpcSmoke::setup);
            case 650 -> {
                mc.options.hideGui=true;mc.options.fov().set(46);
                GeneticsClientSmoke.server(mc,p->{
                    var m=mob(p);check("remains calm near a player and bystander before a hit",m.getTarget()==null&&!m.isPhoenix()&&p.getHealth()==90);
                    move(p,m.position().add(0,0,-2.65));
                });
            }
            case 657 -> GeneticsClientSmoke.shot="xgen-jean-neutral";
            case 663 -> { if(j!=null)mc.gameMode.interact(mc.player,j,InteractionHand.MAIN_HAND); }
            case 668 -> GeneticsClientSmoke.server(mc,p->move(p,mob(p).position().add(0,0,-2.15)));
            case 672 -> {
                mc.options.hideGui=false;mc.options.fov().set(70);
                if(j!=null){mc.player.getInventory().selected=0;mc.gameMode.attack(mc.player,j);}
            }
            case 691 -> GeneticsClientSmoke.server(mc,p->{
                var m=mob(p);
                check("real player hit provokes the NPC and selects only that attacker",m.getTarget()==p&&m.getHealth()<m.getMaxHealth());
            });
            case 777 -> GeneticsClientSmoke.server(mc,p->{
                var m=mob(p);
                var v=(net.minecraft.world.entity.LivingEntity)p.serverLevel().getEntity(witness);
                check("ordinary combat visibly casts and damages the attacker",!green.isEmpty()&&p.getHealth()<90);
                check("nearby neutral villager takes no damage or aggression",v.getHealth()==v.getMaxHealth()&&m.getTarget()==p);
                m.setHealth(m.getMaxHealth()*.31f);
                move(p,m.position().add(0,0,-3.3));
            });
            case 814 -> {
                mc.options.hideGui=true;mc.options.fov().set(46);
                var m=mob(mc);check("low health in combat changes the real synced form and two textures play",m!=null&&m.isPhoenix());
            }
            case 822 -> GeneticsClientSmoke.shot="xgen-jean-dark-phoenix";
            case 895 -> GeneticsClientSmoke.server(mc,p->{
                var m=mob(p);
                check("Phoenix executes a separate offensive cast set",red.stream().anyMatch(k->k>=6&&k<=8));
                var pos=stage.north(53);
                var level=p.serverLevel();for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)level.setBlockAndUpdate(pos.offset(x,-1,z),Blocks.STONE.defaultBlockState());
                move(p,Vec3.atBottomCenterOf(pos));
            });
            case 946 -> GeneticsClientSmoke.server(mc,p->{
                var m=mob(p);
                check("running out of leash clears revenge and returns her to calm",m.getTarget()==null&&!m.isPhoenix());
            });
            case 959 -> {
                System.out.println("[JEAN-NPC-QA] green casts="+green+" phoenix casts="+red);
                System.out.println("[SURVEY-QA] DONE checks="+GeneticsClientSmoke.checks.get()+" failed="+GeneticsClientSmoke.failed.get());mc.stop();
            }
        }
    }
}
