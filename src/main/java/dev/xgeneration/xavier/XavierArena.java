package dev.xgeneration.xavier;

import dev.xgeneration.XGeneration;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.*;
import net.minecraft.server.level.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.portal.PortalInfo;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.util.ITeleporter;
import java.util.*;

final class XavierArena {
    static final ResourceKey<Level> WORLD=ResourceKey.create(Registries.DIMENSION,XGeneration.id("astral_arena"));
    static final String RETURN="XG_XavierAstralReturn";
    private static final Map<UUID,Duel> DUELS=new HashMap<>();
    static final class Duel {
        final UUID owner,other; final long until; final Vec3 center;
        LivingEntity challenger,challenged;
        Duel(ServerPlayer p,LivingEntity e,long until,Vec3 center){
            owner=p.getUUID();other=e.getUUID();challenger=p;challenged=e;this.until=until;this.center=center;
        }
        LivingEntity opponent(LivingEntity e){return e.getUUID().equals(owner)?challenged:challenger;}
    }
    static Duel get(LivingEntity e){return DUELS.get(e.getUUID());}
    static boolean restricted(LivingEntity e){return e.level().dimension().equals(WORLD)||get(e)!=null;}
    static boolean validPair(LivingEntity a,LivingEntity b){Duel d=get(a);return d!=null&&d==get(b)&&a!=b;}
    private static void remember(LivingEntity e){
        CompoundTag t=new CompoundTag();t.putString("level",e.level().dimension().location().toString());
        t.putDouble("x",e.getX());t.putDouble("y",e.getY());t.putDouble("z",e.getZ());
        t.putFloat("yaw",e.getYRot());t.putFloat("pitch",e.getXRot());
        if(e instanceof Mob m)t.putBoolean("persistent",m.isPersistenceRequired());
        t.putInt("fire",e.getRemainingFireTicks());
        e.getPersistentData().put(RETURN,t);
    }
    private static Entity move(LivingEntity e,ServerLevel dest,Vec3 at,float yaw,float pitch){
        if(!e.isAlive())return null;
        e.stopRiding();
        e.setDeltaMovement(Vec3.ZERO);e.fallDistance=0;
        if(e instanceof ServerPlayer p){p.teleportTo(dest,at.x,at.y,at.z,yaw,pitch);return p.level()==dest?p:null;}
        if(e.level()==dest){e.moveTo(at.x,at.y,at.z,yaw,pitch);return e;}
        return e.changeDimension(dest,new ITeleporter(){
            @Override public PortalInfo getPortalInfo(Entity ent,ServerLevel dest,java.util.function.Function<ServerLevel,PortalInfo> unused){
                return new PortalInfo(at,Vec3.ZERO,yaw,pitch);
            }
            @Override public Entity placeEntity(Entity e,ServerLevel a,ServerLevel b,float yaw,java.util.function.Function<Boolean,Entity> reposition){return reposition.apply(false);}
            @Override public boolean playTeleportSound(ServerPlayer p,ServerLevel a,ServerLevel b){return false;}
        });
    }
    static boolean start(ServerPlayer p,LivingEntity target,long t){
        var world=p.server.getLevel(WORLD);
        if(world==null||restricted(p)||restricted(target)||target.isPassenger()||target.isVehicle()
                ||target instanceof net.minecraft.world.entity.boss.enderdragon.EnderDragon
                ||target instanceof ServerPlayer player&&(player.isCreative()||player.isSpectator())
                ||XavierAbility.ghost(target))return false;
        // Give each simultaneous pair its own private, non-overlapping platform.
        int slot=0;outer:for(;slot<32;slot++){
            for(Duel d:DUELS.values())if(d.center.x==slot*96+.5)continue outer;
            break;
        }
        if(slot==32)return false;
        Vec3 center=new Vec3(slot*96+.5,82,.5);
        BlockPos floor=BlockPos.containing(center).below();
        for(int x=-12;x<=12;x++)for(int z=-12;z<=12;z++){
            var pos=floor.offset(x,0,z);
            var block=(x*x+z*z>133||Math.abs(x)==12||Math.abs(z)==12)?Blocks.POLISHED_BLACKSTONE:
                (Math.abs(x)==7&&Math.abs(z)<=7||Math.abs(z)==7&&Math.abs(x)<=7?Blocks.CALCITE:
                ((x+z)&1)==0?Blocks.SMOOTH_BASALT:Blocks.POLISHED_DEEPSLATE);
            if(!world.getBlockState(pos).is(block))world.setBlock(pos,block.defaultBlockState(),2);
        }
        remember(p);remember(target);
        if(target instanceof Mob m)m.setPersistenceRequired();
        Duel duel=new Duel(p,target,t+200,center);
        DUELS.put(duel.owner,duel);DUELS.put(duel.other,duel);
        var moved=move(target,world,center.add(0,0,-5),0,0);
        if(!(moved instanceof LivingEntity next)){end(duel);return false;}
        duel.challenged=next;
        if(move(p,world,center.add(0,0,5),180,0)==null){end(duel);return false;}
        p.clearFire();next.clearFire();
        if(next instanceof Mob m)m.setTarget(p);
        return true;
    }
    static void tick(LivingEntity e,long now){
        Duel d=get(e);
        if(d==null){if(e.getPersistentData().contains(RETURN))restore(e);return;}
        if(!d.challenged.isAlive()||!d.challenger.isAlive()||now>=d.until||
           !d.challenger.level().dimension().equals(WORLD)||!d.challenged.level().dimension().equals(WORLD)){end(d);return;}
        if(Math.abs(e.getX()-d.center.x)>11.85||Math.abs(e.getZ()-d.center.z)>11.85||e.getY()<81||e.getY()>92){
            Vec3 to=d.center.add(e==d.challenger?0:2,0,e==d.challenger?5:-5);
            move(e,(ServerLevel)e.level(),to,e.getYRot(),e.getXRot());
        }
    }
    static void end(Duel d){
        if(d==null)return;
        DUELS.remove(d.owner);DUELS.remove(d.other);
        restore(d.challenger);restore(d.challenged);
    }
    private static void restore(LivingEntity e){
        if(e==null||!e.isAlive()||!(e.level() instanceof ServerLevel from)||!e.getPersistentData().contains(RETURN))return;
        CompoundTag t=e.getPersistentData().getCompound(RETURN);
        var id=ResourceLocation.tryParse(t.getString("level"));
        var dest=id==null?null:from.getServer().getLevel(ResourceKey.create(Registries.DIMENSION,id));
        Vec3 at=dest==null?Vec3.atBottomCenterOf(from.getServer().overworld().getSharedSpawnPos()):new Vec3(t.getDouble("x"),t.getDouble("y"),t.getDouble("z"));
        if(dest==null)dest=from.getServer().overworld();
        if(e instanceof Mob m&&!t.getBoolean("persistent")&&m.isPersistenceRequired()){
            // Restore the flag through vanilla's saved data when it was added only for the duel.
            var nbt=new CompoundTag();m.addAdditionalSaveData(nbt);nbt.putBoolean("PersistenceRequired",false);m.readAdditionalSaveData(nbt);
        }
        e.getPersistentData().remove(RETURN);
        var returned=move(e,dest,at,t.getFloat("yaw"),t.getFloat("pitch"));
        if(returned==null)e.getPersistentData().put(RETURN,t);else returned.setRemainingFireTicks(t.getInt("fire"));
    }
    static void deathDrops(net.minecraftforge.event.entity.living.LivingDropsEvent ev){
        if(!(ev.getEntity().level() instanceof ServerLevel world)||!world.dimension().equals(WORLD))return;
        var t=ev.getEntity().getPersistentData().getCompound(RETURN);
        var id=ResourceLocation.tryParse(t.getString("level"));
        var dest=id==null?null:world.getServer().getLevel(ResourceKey.create(Registries.DIMENSION,id));
        if(dest==null)return;
        for(var item:ev.getDrops()){
            var copy=new net.minecraft.world.entity.item.ItemEntity(dest,t.getDouble("x"),t.getDouble("y")+.2,t.getDouble("z"),item.getItem().copy());
            copy.setDefaultPickUpDelay();dest.addFreshEntity(copy);
        }
        ev.getDrops().clear();
    }
}
