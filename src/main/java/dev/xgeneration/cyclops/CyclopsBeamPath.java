package dev.xgeneration.cyclops;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.Vec3;

/** The same client-only physical eye path drives the solid core and Photon glow.
 * A live beam can only use the length approved by its newest server snapshot. */
final class CyclopsBeamPath {
    record Segment(Vec3 from,Vec3 to,Vec3 right) {}
    record Sweep(Segment head,Vec3 baseForward,Vec3 baseRight,double reach,double angle,Vec3 origin,double nearClip) {}
    private static final Vec3 UP=new Vec3(0,1,0);
    /** Eye tracking remains exact; only pixels too close to the camera are omitted. */
    static final double FIRST_PERSON_NEAR_CLIP=.85;

    static boolean firstPerson(CyclopsBeamOwner.Owner owner) {
        LivingEntity actor=owner==null?null:owner.entity();
        var mc=net.minecraft.client.Minecraft.getInstance();
        return actor instanceof Player && mc.getCameraEntity()==actor && mc.options.getCameraType().isFirstPerson();
    }

    private static Segment visible(CyclopsEyeAnchor.Anchor eye,Vec3 from,Vec3 end,Vec3 right) {
        if(eye==null || !eye.firstPerson())return fixed(from,end,right);
        Vec3 delta=end.subtract(from);
        double length=delta.length();
        // Endpoint/occlusion are already resolved at the true eye: never step beyond them.
        Vec3 near=length<=FIRST_PERSON_NEAR_CLIP?end:from.add(delta.scale(FIRST_PERSON_NEAR_CLIP/length));
        return fixed(near,end,right);
    }
    private CyclopsBeamPath() {}

    static CyclopsEyeAnchor.Anchor anchor(CyclopsBeamOwner.Owner owner,float partialTick) {
        LivingEntity actor=owner==null?null:owner.entity();
        if(!(actor instanceof Player) || !(actor.level() instanceof ClientLevel level))return null;
        return CyclopsEyeAnchor.sample(level,actor.getId(),partialTick);
    }

    /** Player sustained casts follow their real posed eye on every frame.
     * Mob beams use their actual server origin/target (some originate elsewhere). */
    static Segment continuous(CyclopsBeamOwner.Owner owner,Vec3 packetFrom,Vec3 packetTo,float partialTick) {
        LivingEntity actor=owner==null?null:owner.entity();
        if(actor==null)return null;
        CyclopsEyeAnchor.Anchor eye=anchor(owner,partialTick);
        if(eye==null)return fixed(packetFrom,packetTo,null);
        double length=packetFrom.distanceTo(packetTo);
        Vec3 direction=eye.forward().normalize();
        if(!finite(eye.origin()) || direction.lengthSqr()<.9 || !Double.isFinite(length))
            return fixed(packetFrom,packetTo,null);
        Vec3 origin=eye.origin();
        Vec3 end=clip(owner,origin,origin.add(direction.scale(length)));
        return visible(eye,origin,end,eye.right());
    }

    /** A once-fired path retains its real server hit. Only its muzzle may track
     * the posed head (ricochet first segment is sampled once and frozen). */
    static Segment anchored(CyclopsBeamOwner.Owner owner,Vec3 packetFrom,Vec3 packetTo,float partialTick) {
        if(owner==null || !owner.valid())return null;
        CyclopsEyeAnchor.Anchor eye=anchor(owner,partialTick);
        return eye==null ? fixed(packetFrom,packetTo,null) : visible(eye,eye.origin(),packetTo,eye.right());
    }

    static Segment fixed(Vec3 from,Vec3 to,Vec3 hint) {
        return new Segment(from,to,right(to.subtract(from),hint));
    }

    static Vec3 right(Vec3 direction,Vec3 hint) {
        Vec3 f=direction.normalize();
        if(f.lengthSqr()<.9)return hint==null?new Vec3(1,0,0):hint.normalize();
        if(hint!=null && finite(hint)){
            Vec3 projected=hint.subtract(f.scale(hint.dot(f)));
            if(projected.lengthSqr()>1e-7)return projected.normalize();
        }
        return f.cross(Math.abs(f.y)>.96?new Vec3(0,0,1):UP).normalize();
    }

    static Vec3 clip(CyclopsBeamOwner.Owner owner,Vec3 from,Vec3 to) {
        LivingEntity actor=owner==null?null:owner.entity();
        if(!(actor instanceof Player) || from.distanceToSqr(to)<1e-8)return to;
        return actor.level().clip(new ClipContext(from,to,ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE,actor)).getLocation();
    }

    /** Wide sweep already animates the third-person head. Do not rotate it twice.
     * When that model isn't visible (first person), reproduce its single sweep
     * around the actual view. The wake is still drawn from the same frame basis. */
    static Sweep sweep(CyclopsBeamOwner.Owner owner,Vec3 packetFrom,Vec3 packetTo,float progress,float partialTick) {
        LivingEntity actor=owner==null?null:owner.entity();
        if(actor==null)return null;
        Vec3 original=packetTo.subtract(packetFrom);
        double reach=original.length();
        if(!Double.isFinite(reach) || reach<.01)return null;
        float p=Mth.clamp(progress,0f,1f);
        float eased=p<.5f?4f*p*p*p:1f-(float)Math.pow(-2f*p+2f,3)/2f;
        double heading=Mth.lerp(eased,-34.0,34.0);
        double radians=Math.toRadians(heading), c=Math.cos(radians), s=Math.sin(radians);
        CyclopsEyeAnchor.Anchor eye=anchor(owner,partialTick);
        Vec3 from=eye==null?packetFrom:eye.origin();
        Vec3 forward=eye==null?original.normalize():eye.forward().normalize();
        Vec3 r=right(forward,eye==null?null:eye.right());
        Vec3 baseF,baseR,headF,headR;
        if(eye!=null && eye.modelSample() && !eye.firstPerson()){
            headF=forward;
            headR=r;
            baseF=headF.scale(c).subtract(headR.scale(s)).normalize();
            baseR=headF.scale(s).add(headR.scale(c)).normalize();
        }else{
            baseF=forward;
            baseR=r;
            headF=baseF.scale(c).add(baseR.scale(s)).normalize();
            headR=baseR.scale(c).subtract(baseF.scale(s)).normalize();
        }
        Vec3 tip=clip(owner,from,from.add(headF.scale(reach)));
        return new Sweep(visible(eye,from,tip,headR),baseF,baseR,reach,heading,from,eye!=null && eye.firstPerson()?FIRST_PERSON_NEAR_CLIP:0);
    }

    private static boolean finite(Vec3 v) {
        return v!=null && Double.isFinite(v.x) && Double.isFinite(v.y) && Double.isFinite(v.z);
    }
}
