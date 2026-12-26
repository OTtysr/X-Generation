package dev.xgeneration.feral;

import dev.xgeneration.storm.StormParalysis;
import java.util.Comparator;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.BooleanSupplier;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.ForgeMod;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.player.AttackEntityEvent;

/** Shared, server-side ordinary claw swipes; never invokes another Player.attack. */
public final class FeralClawSweep {
    public static final double WOLF_REACH=4.25,FANG_REACH=3.25;
    private static final int EXTRA_LIMIT=5;
    private static final float EXTRA_DAMAGE=.65f;
    private static final Map<ServerPlayer,Attempt> LAST=new WeakHashMap<>();
    private static final Map<ServerPlayer,Secondary> SECONDARY=new WeakHashMap<>();
    private record Attempt(ServerLevel world,int tick,boolean air) {}
    private record Secondary(Entity target,DamageSource source) {}
    public record Swing(boolean fang,boolean right,boolean running,double reach,Vec3 origin,float yaw,float pitch) {}
    public interface AirAccess { void xgeneration$airClawSweep(); }

    private FeralClawSweep(){}

    public static boolean eligible(ServerPlayer p){
        boolean fang=FangCombat.canSlash(p);
        return (fang||FeralAbility.clawsOut(p)&&!dev.xgeneration.beast.Beast.appearance(p))
                && p.isAlive()&&!p.isSpectator()&&!p.isSleeping()&&!p.isPassenger()
                && p.getOffhandItem().isEmpty()&&!p.isUsingItem()&&p.containerMenu==p.inventoryMenu
                && !FeralPounce.active(p)&&!FeralSpin.active(p)&&!FeralClimb.gripping(p)
                && !StormParalysis.active(p);
    }

    private static double reach(ServerPlayer p,boolean fang){
        double nativeReach=p.getAttributeValue(ForgeMod.ENTITY_REACH.get());
        if(!Double.isFinite(nativeReach))return 0;
        return Mth.clamp(nativeReach+(fang?.25:0),0,fang?FANG_REACH:WOLF_REACH);
    }

    public static double halfAngle(boolean fang,boolean running){return fang?52:running?55:48;}

    public static Vec3 forward(float yaw,float pitch,boolean right,boolean running){
        return Vec3.directionFromRotation(Mth.clamp(pitch,-56,72),yaw+(running?0:right?6:-6));
    }

    public static Vec3 origin(Player p){return p.getEyePosition().add(0,-.30,0);}

    private static boolean current(ServerPlayer p,Attempt a){
        return a!=null&&a.world==p.serverLevel()&&a.tick==p.tickCount;
    }

    public static boolean airAlready(ServerPlayer p){
        var a=LAST.get(p);return current(p,a)&&a.air;
    }

    /** Same tick primary and custom air packets never resolve two overlapping swipes. */
    private static Swing begin(ServerPlayer p,boolean damaging,boolean air){
        if(!eligible(p)||current(p,LAST.get(p)))return null;
        boolean fang=FangCombat.canSlash(p);
        double reach=damaging?reach(p,fang):0;
        if(air&&!clearAim(p,Math.min(reach(p,fang),p.getAttributeValue(ForgeMod.ENTITY_REACH.get()))))return null;
        LAST.put(p,new Attempt(p.serverLevel(),p.tickCount,air));
        var style=FeralClawVfx.clawSwing(p,fang,(float)reach);
        return new Swing(fang,style.right(),style.running(),reach,origin(p),p.getYRot(),p.getXRot());
    }

    public static Swing beginPrimary(ServerPlayer p,boolean damaging){return begin(p,damaging,false);}
    public static Swing beginAir(ServerPlayer p,boolean damaging){return begin(p,damaging,true);}

    /** Air intent only: reject a client that also has a direct vanilla attack or block hit on the server's aim. */
    private static boolean clearAim(ServerPlayer p,double reach){
        if(reach<=0)return false;
        Vec3 from=p.getEyePosition(),to=from.add(p.getLookAngle().scale(reach));
        var block=p.serverLevel().clip(new ClipContext(from,to,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p));
        if(block.getType()==HitResult.Type.BLOCK)return false;
        for(Entity e:p.serverLevel().getEntities(p,new AABB(from,to).inflate(1),
                entity->entity.isPickable()&&!entity.isSpectator())){
            var box=e.getBoundingBox().inflate(e.getPickRadius());
            if(box.contains(from)||box.clip(from,to).isPresent())return false;
        }
        return true;
    }

    private static boolean inside(Vec3 delta,Vec3 forward,Vec3 side,Vec3 up,double reach,double tan){
        if(delta.lengthSqr()>reach*reach)return false;
        double depth=delta.dot(forward);
        return depth>=0 && Math.abs(delta.dot(side))<=depth*tan+.08
                && Math.abs(delta.dot(up))<=.76+depth*.10;
    }

    /** Box intersection rather than entity centre: attacks can graze a side or hit a low mob. */
    public static boolean inArc(Vec3 origin,float yaw,float pitch,boolean right,boolean running,boolean fang,AABB box,double reach){
        return contact(origin,yaw,pitch,right,running,fang,box,reach)!=null;
    }

    private static Vec3 contact(Vec3 origin,float yaw,float pitch,boolean right,boolean running,boolean fang,AABB box,double reach){
        if(!(reach>0))return null;
        Vec3 f=forward(yaw,pitch,right,running),s=f.cross(new Vec3(0,1,0)).normalize(),u=s.cross(f).normalize();
        double tan=Math.tan(Math.toRadians(halfAngle(fang,running)));
        double[] xs={box.minX,(box.minX+box.maxX)*.5,box.maxX,Mth.clamp(origin.x,box.minX,box.maxX)};
        double[] ys={box.minY,(box.minY+box.maxY)*.5,box.maxY,Mth.clamp(origin.y,box.minY,box.maxY)};
        double[] zs={box.minZ,(box.minZ+box.maxZ)*.5,box.maxZ,Mth.clamp(origin.z,box.minZ,box.maxZ)};
        Vec3 best=null;double near=Double.POSITIVE_INFINITY;
        for(double x:xs)for(double y:ys)for(double z:zs){
            Vec3 pos=new Vec3(x,y,z),d=pos.subtract(origin);double d2=d.lengthSqr();
            if(d2<near&&inside(d,f,s,u,reach,tan)){best=pos;near=d2;}
        }
        // Sample the closest box point along the centre and both outer edges as well.
        for(int angle=-1;angle<=1;angle++){
            double a=Math.toRadians(halfAngle(fang,running)*angle);
            Vec3 ray=f.scale(Math.cos(a)).add(s.scale(Math.sin(a)));
            for(int i=1;i<=6;i++){
                Vec3 pos=origin.add(ray.scale(reach*i/6.0));
                pos=new Vec3(Mth.clamp(pos.x,box.minX,box.maxX),Mth.clamp(pos.y,box.minY,box.maxY),Mth.clamp(pos.z,box.minZ,box.maxZ));
                Vec3 d=pos.subtract(origin);double d2=d.lengthSqr();
                if(d2<near&&inside(d,f,s,u,reach,tan)){best=pos;near=d2;}
            }
        }
        return best;
    }

    private static boolean valid(ServerPlayer p,LivingEntity t){
        return FeralPounce.validTarget(p,t)&&t.isAttackable()&&!p.isAlliedTo(t)&&!(t instanceof ArmorStand)
                &&(!(t instanceof Player other)||!other.isCreative())
                &&(!(t instanceof OwnableEntity pet)||!p.getUUID().equals(pet.getOwnerUUID()));
    }

    private record Candidate(LivingEntity target,Vec3 contact,double distance) {}
    private static java.util.List<Candidate> candidates(ServerPlayer p,Swing swing,Entity primary){
        var result=new java.util.ArrayList<Candidate>();
        if(swing==null||swing.reach<=0)return result;
        for(LivingEntity t:p.serverLevel().getEntitiesOfClass(LivingEntity.class,p.getBoundingBox().inflate(swing.reach+1),
                e->e!=primary&&valid(p,e))){
            Vec3 at=contact(swing.origin,swing.yaw,swing.pitch,swing.right,swing.running,swing.fang,t.getBoundingBox(),swing.reach);
            if(at==null||!p.hasLineOfSight(t)||p.serverLevel().clip(new ClipContext(p.getEyePosition(),at,
                    ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p)).getType()==HitResult.Type.BLOCK)continue;
            result.add(new Candidate(t,at,at.distanceToSqr(swing.origin)));
        }
        result.sort(Comparator.comparingDouble(Candidate::distance).thenComparingInt(c->c.target.getId()));
        return result.size()>28?result.subList(0,28):result;
    }

    /** Fang only: preserve the old victim's immunity except its own preceding exact claw source. */
    public static boolean chainHit(LivingEntity victim,DamageSource preceding,BooleanSupplier hurt){
        int old=victim.invulnerableTime;
        boolean chain=old>10&&preceding!=null&&victim.getLastDamageSource()==preceding;
        if(chain)victim.invulnerableTime=0;
        try{return hurt.getAsBoolean();}
        finally{if(chain)victim.invulnerableTime=Math.max(old,victim.invulnerableTime);}
    }

    public static boolean secondary(ServerPlayer p,Entity target,DamageSource source){
        var marker=SECONDARY.get(p);return marker!=null&&marker.target==target&&marker.source==source;
    }

    private static boolean sideHit(ServerPlayer p,LivingEntity target,DamageSource source,float amount,DamageSource preceding){
        var marker=SECONDARY.put(p,new Secondary(target,source));
        try{return chainHit(target,preceding,()->target.hurt(source,amount));}
        finally{if(marker==null)SECONDARY.remove(p);else SECONDARY.put(p,marker);}
    }

    private static float base(ServerPlayer p){return (float)p.getAttributeValue(Attributes.ATTACK_DAMAGE);}

    private static float chargedBase(ServerPlayer p,float strength){
        return base(p)*(.2f+.8f*strength*strength);
    }

    private static float reduced(ServerPlayer p,boolean fang,float strength){
        // Compute a fraction of the ordinary claw value; don't repeat rage or discharge stored vibranium.
        return Math.max(1,chargedBase(p,strength)+(fang?0:5+FeralImplants.meleeBonus(p)))*EXTRA_DAMAGE;
    }

    private static void impact(ServerPlayer p,LivingEntity t,Vec3 at){
        if(t.isAlive()){
            Vec3 out=t.position().subtract(p.position()).multiply(1,0,1);
            if(out.lengthSqr()>.0001)t.knockback(.23,-out.x,-out.z);
        }
        p.serverLevel().sendParticles(ParticleTypes.CRIT,at.x,at.y,at.z,3,.09,.10,.09,.075);
    }

    /** Native primary already acted; apply only reduced damage to distinct visible secondary targets. */
    public static void followUp(ServerPlayer p,Swing swing,Entity primary,DamageSource source,DamageSource preceding,float strength){
        int hits=0;
        for(var c:candidates(p,swing,primary)){
            if(!valid(p,c.target)||MinecraftForge.EVENT_BUS.post(new AttackEntityEvent(p,c.target)))continue;
            float before=c.target.getHealth()+c.target.getAbsorptionAmount();
            if(sideHit(p,c.target,source,reduced(p,swing.fang,strength),preceding)&&c.target.getHealth()+c.target.getAbsorptionAmount()<before){
                impact(p,c.target,c.contact);
                if(++hits==EXTRA_LIMIT)break;
            }
        }
    }

    /** With no aimed vanilla target, the nearest accepted contact is the one real primary-equivalent hit. */
    public static boolean airHit(ServerPlayer p,Swing swing,DamageSource source,DamageSource preceding,float strength){
        boolean lead=false;int extra=0;
        for(var c:candidates(p,swing,null)){
            if(!valid(p,c.target)||MinecraftForge.EVENT_BUS.post(new AttackEntityEvent(p,c.target)))continue;
            float before=c.target.getHealth()+c.target.getAbsorptionAmount();
            boolean hit=lead?sideHit(p,c.target,source,reduced(p,swing.fang,strength),preceding):
                    chainHit(c.target,preceding,()->FangFrenzy.primaryHit(p,c.target,source,()->c.target.hurt(source,chargedBase(p,strength))));
            if(hit&&c.target.getHealth()+c.target.getAbsorptionAmount()<before){
                impact(p,c.target,c.contact);
                if(!lead)lead=true;
                else if(++extra==EXTRA_LIMIT)break;
            }
        }
        return lead;
    }
}
