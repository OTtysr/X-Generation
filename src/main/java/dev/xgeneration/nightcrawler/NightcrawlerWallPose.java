package dev.xgeneration.nightcrawler;

import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Replicated, mirrored one-handed hang and plant/push/recover animation. */
public final class NightcrawlerWallPose {
    private record Event(Direction wall,int side,int phase,long at,float from,long contactAt,Frame previous){}
    private static final Map<Player,Event> JOINTS=new WeakHashMap<>();
    private NightcrawlerWallPose(){}

    private record Limb(float pitch,float yaw,float roll){
        Limb blend(Limb to,float t){
            return new Limb(Mth.lerp(t,pitch,to.pitch),Mth.lerp(t,yaw,to.yaw),Mth.lerp(t,roll,to.roll));
        }
    }
    private record Frame(float heading,float lead,float front,float lean,float twist,float headTilt,
                         Limb leftArm,Limb rightArm,Limb leftLeg,Limb rightLeg){
        Frame blend(Frame to,float t){
            return new Frame(Mth.rotLerp(t,heading,to.heading),Mth.lerp(t,lead,to.lead),Mth.lerp(t,front,to.front),
                Mth.lerp(t,lean,to.lean),Mth.lerp(t,twist,to.twist),Mth.lerp(t,headTilt,to.headTilt),
                leftArm.blend(to.leftArm,t),rightArm.blend(to.rightArm,t),leftLeg.blend(to.leftLeg,t),rightLeg.blend(to.rightLeg,t));
        }
    }

    static void accept(ResourceLocation dimension,int id,long at,int stage,int facing,int side){
        var w=Minecraft.getInstance().level;
        if(w==null||!w.dimension().location().equals(dimension)||!(w.getEntity(id) instanceof AbstractClientPlayer p))return;
        var direction=Direction.from3DDataValue(facing);
        if(direction.getAxis().isVertical())return;
        long now=w.getGameTime();
        Event old=JOINTS.get(p);
        float t=old==null?0:Math.max(0,now-old.at+Minecraft.getInstance().getFrameTime());
        Frame previous=old==null?null:sample(p,old,t);
        if(previous!=null&&old.wall!=direction){
            // Translate the previous relative heading into the new wall's coordinate frame.
            previous=new Frame(previous.heading+old.wall.toYRot()-direction.toYRot(),
                previous.lead,previous.front,previous.lean,previous.twist,previous.headTilt,
                previous.leftArm,previous.rightArm,previous.leftLeg,previous.rightLeg);
        }
        long started=Math.min(now,Math.max(now-3,at));
        long contact=old!=null&&old.phase!=0&&!launch(old.phase)?old.contactAt:started;
        JOINTS.put(p,new Event(direction,side<0?-1:1,stage,started,old==null?0:strength(old,t),contact,previous));
    }

    public static int phase(Player p){
        var e=JOINTS.get(p);
        return e==null||(launch(e.phase)&&p.level().getGameTime()-e.at>=duration(e.phase))?0:e.phase;
    }

    public static float visualHeading(Player p){
        var e=JOINTS.get(p);
        return e==null?0:Mth.wrapDegrees(sample(p,e,elapsed(p,e)).heading);
    }

    public static float tailBias(Player p){
        Event e=JOINTS.get(p);
        return e==null?0:-sample(p,e,elapsed(p,e)).lead*strength(e,elapsed(p,e));
    }

    private static float ramp(float n){n=Mth.clamp(n,0,1);return n*n*(3-2*n);}
    public static float turnBlend(float ticks){return ramp(ticks/6);}
    private static boolean launch(int stage){return stage==NightcrawlerAgility.JUMP_OFF||stage==NightcrawlerAgility.BACKFLIP;}
    private static int duration(int stage){return stage==NightcrawlerAgility.BACKFLIP?15:13;}

    // Continuous, single signed revolution: push first, rotate fastest mid-flight, settle upright.
    public static float flipAngle(float age){
        float p=Mth.clamp((age-.65f)/13.35f,0,1);
        return -360*ramp(p);
    }

    public static float visibleFlip(Player p){
        var e=JOINTS.get(p);
        return e==null||e.phase!=NightcrawlerAgility.BACKFLIP?0:flipAngle(elapsed(p,e));
    }
    private static float strength(Event e,float t){
        if(e.phase==0)return e.from*(1-ramp(t/4.5f));
        if(launch(e.phase))return Mth.lerp(ramp(t/1.35f),e.from,1)*(1-ramp((t-(e.phase==NightcrawlerAgility.BACKFLIP?8:5))/(e.phase==NightcrawlerAgility.BACKFLIP?7:8)));
        return Mth.lerp(ramp(t/4),e.from,1);
    }

    public record Shape(float holdPitch,float holdRoll,float freePitch,float freeRoll,float nearLeg,float farLeg,
                        float nearOut,float farOut,float torsoLean,float torsoTwist,float headTilt){}
    public static Shape shape(int phase,float tick){
        if(phase==3){
            float press=ramp((tick-1.35f)/2.1f), flight=ramp((tick-3.7f)/3.4f);
            float load=1-ramp((tick-1.0f)/2.1f);
            return new Shape(
                Mth.lerp(press,-2.39f,-.61f)+.58f*flight,
                .19f*load-.14f*press,
                -.16f-.49f*press+.26f*flight,.16f+.15f*press-.08f*flight,
                Mth.lerp(flight,Mth.lerp(press,Mth.lerp(ramp(tick/1.55f),-.33f,-.56f),-.12f),-.28f),
                Mth.lerp(flight,Mth.lerp(press,-.22f,-.38f),-.58f),
                Mth.lerp(flight,Mth.lerp(press,-.26f,-.55f),-.12f),.11f+.04f*press,
                .10f+.13f*press-.23f*flight,-.06f+.10f*press-.17f*flight,-.07f+.10f*press);
        }
        float swing=Mth.sin(tick*.31f)*(float)Math.exp(-tick*.12f);
        float drift=Mth.sin(tick*.145f);
        return new Shape(-2.38f,.19f,.085f-.21f*swing+.092f*drift,.125f+.062f*swing,
            -.36f+.083f*swing,-.105f-.093f*swing-.058f*drift,-.179f,.077f+.025f*drift,
            .085f+.079f*swing+.022f*drift,-.025f-.057f*swing,-.065f+.050f*drift);
    }

    private static Frame flipFrame(float t){
        // Close the hips during the flip without introducing non-vanilla knee bends.
        float push=ramp(t/2.2f),tuck=ramp((t-1.85f)/3.25f)*(1-ramp((t-8.4f)/3.35f));
        float open=ramp((t-9.15f)/4.1f);
        Limb lead=new Limb(-1.93f+.93f*push+.67f*tuck+.27f*open,.075f,.11f+.18f*open);
        Limb follow=new Limb(-1.97f+.98f*push+.69f*tuck+.25f*open,-.075f,-.10f-.16f*open);
        return new Frame(0,0,1,.02f*tuck,-.063f*tuck,-.016f,
            lead,follow,new Limb(-.17f-.60f*tuck+.20f*open,0,-.078f),
            new Limb(-.24f-.66f*tuck+.23f*open,0,.079f));
    }

    private static Frame sample(Player p,Event e,float t){
        if(e.phase==0&&e.previous!=null)return e.previous;
        float age=hangAge(p,e);
        var shape=shape(e.phase,e.phase==3?t:age);
        float side=e.side;
        Frame aim;
        if(e.phase==NightcrawlerAgility.BACKFLIP){
            aim=flipFrame(t);
        }else if(e.phase==NightcrawlerAgility.FRONT){
            float sway=Mth.sin(age*.16f)*.027f;
            aim=new Frame(0,0,1,sway,.096f,-.025f,
                new Limb(-1.92f,.10f,.10f),new Limb(-1.98f,-.10f,-.10f),
                new Limb(-.20f+sway,0,-.076f),new Limb(-.25f-sway,0,.076f));
        }else{
            Limb grab=new Limb(shape.holdPitch,-side*.12f,side*shape.holdRoll);
            Limb free=new Limb(shape.freePitch,side*.14f,side*shape.freeRoll);
            Limb near=new Limb(shape.nearLeg,0,side*shape.nearOut);
            Limb back=new Limb(shape.farLeg,0,side*shape.farOut);
            float heading=e.phase==3?Mth.wrapDegrees(p.getYRot()-e.wall.toYRot()):side*90;
            aim=new Frame(heading,side,0,side*shape.torsoLean,shape.torsoTwist,side*shape.headTilt,
                side>0?grab:free,side>0?free:grab,side>0?near:back,side>0?back:near);
        }
        return e.previous==null?aim:e.previous.blend(aim,launch(e.phase)?ramp(t/3.4f):turnBlend(t));
    }

    private static float hangAge(Player p,Event e){
        return Math.max(0,p.level().getGameTime()-e.contactAt+Minecraft.getInstance().getFrameTime());
    }
    private static float elapsed(Player p,Event e){
        return Math.max(0,p.level().getGameTime()-e.at+Minecraft.getInstance().getFrameTime());
    }

    public static final class Offsets{
        final ModelPart[] parts;
        final float[][] previous;
        final boolean[] previousSkip;
        Offsets(ModelPart[] parts){
            this.parts=parts;previous=new float[parts.length][6];previousSkip=new boolean[parts.length];
            for(int i=0;i<parts.length;i++){
                var p=parts[i];previous[i]=new float[]{p.x,p.y,p.z,p.xRot,p.yRot,p.zRot};
                previousSkip[i]=p.skipDraw;
            }
        }
        public void restore(){
            for(int i=0;i<parts.length;i++){
                var p=parts[i];var r=previous[i];
                p.x=r[0];p.y=r[1];p.z=r[2];p.xRot=r[3];p.yRot=r[4];p.zRot=r[5];
                p.skipDraw=previousSkip[i];
            }
        }
    }

    private static Quaternionf defaultRotation(ModelPart part){
        return new Quaternionf().rotationZYX(part.zRot,part.yRot,part.xRot);
    }
    private static void rotation(ModelPart part,Quaternionf q){
        // ModelPart renders Rz * Ry * Rx. Recover that exact order, including at +/-90
        // where a generic Euler extractor can choose a very different limb orientation.
        var m=q.get(new org.joml.Matrix3f());
        double horizontal=Math.hypot(m.m00(),m.m01());
        part.yRot=(float)Math.atan2(-m.m02(),horizontal);
        if(horizontal>1.0e-5){
            part.xRot=(float)Math.atan2(m.m12(),m.m22());
            part.zRot=(float)Math.atan2(m.m01(),m.m00());
        }else{
            part.xRot=0;
            part.zRot=(float)Math.atan2(-m.m10(),m.m11());
        }
    }
    private static void position(ModelPart part,Vector3f p){
        part.x=p.x;part.y=p.y;part.z=p.z;
    }
    private static void joint(ModelPart part,Vector3f base,Quaternionf torso,float x,float y,float z,
                              float pitch,float yaw,float roll,float blend){
        // The pivot is a point on the actual torso, even during the entry/exit blend.
        position(part,torso.transform(new Vector3f(x,y,z)).add(base));
        Quaternionf relative=new Quaternionf().rotationZYX(roll,yaw,pitch);
        rotation(part,defaultRotation(part).slerp(new Quaternionf(torso).mul(relative),blend));
    }

    private static final class Vec3Grab {
        private static Vector3f wrist(Vector3f base,Quaternionf body,float side,float shoulderY,Shape shape){
            Vector3f hand=new Quaternionf(body).rotateZYX(side*shape.holdRoll,-side*.12f,shape.holdPitch)
                .transform(new Vector3f(0,8.65f,0));
            return hand.add(body.transform(new Vector3f(side*5,shoulderY,0))).add(base);
        }

        static void shift(Player p,Event e,Vector3f origin,Quaternionf torso,float turn,float side,
                          float shoulderY,Shape shape,float gain,float bodyYaw){
            if(gain<=.001f)return;
            Shape dead=shape(1,0);
            Quaternionf neutral=new Quaternionf().rotationY(turn).rotateZ(side*dead.torsoLean).rotateX(dead.torsoTwist);
            Vector3f base=neutral.transform(new Vector3f(0,-12,0)).add(-side*.34f,12.1f,0);
            Vector3f anchor=wrist(base,neutral,side,shoulderY,dead);
            Vector3f actual=wrist(origin,torso,side,shoulderY,shape);
            Vector3f correction=anchor.sub(actual);
            origin.add(Mth.clamp(correction.x,-.58f,.58f)*gain,
                Mth.clamp(correction.y,-.46f,.46f)*gain,Mth.clamp(correction.z,-.58f,.58f)*gain);

            var normal=net.minecraft.world.phys.Vec3.atLowerCornerOf(e.wall.getNormal());
            var start=p.position().add(0,1.54,0);
            var ray=p.level().clip(new net.minecraft.world.level.ClipContext(start,start.add(normal.scale(.92)),
                net.minecraft.world.level.ClipContext.Block.COLLIDER,net.minecraft.world.level.ClipContext.Fluid.NONE,p));
            if(ray.getType()!=net.minecraft.world.phys.HitResult.Type.BLOCK)return;
            var localX=net.minecraft.world.phys.Vec3.directionFromRotation(0,bodyYaw-90);
            var localZ=net.minecraft.world.phys.Vec3.directionFromRotation(0,bodyYaw+180);
            float nx=(float)normal.dot(localX),nz=(float)normal.dot(localZ);
            Vector3f held=wrist(origin,torso,side,shoulderY,shape);
            float plane=(float)ray.getLocation().subtract(start).dot(normal)*16f;
            float offset=Mth.clamp(plane-.97f-held.x*nx-held.z*nz,-1f,1.22f)*gain;
            origin.add(nx*offset,0,nz*offset);
        }
    }

    public static Offsets apply(PlayerModel<?> m,Player p){
        var e=JOINTS.get(p);
        if(e==null||!Nightcrawler.powered(p)||p.isSpectator()||p.isFallFlying()||p.isVisuallySwimming())return null;
        float t=elapsed(p,e);
        float a=strength(e,t);
        if(a<=.002f){
            if(e.phase==0||launch(e.phase))JOINTS.remove(p);
            return null;
        }
        Frame frame=sample(p,e,t);
        float lead=frame.lead;
        float side=lead<0?-1:1;
        var parts=new ModelPart[]{m.head,m.body,m.leftArm,m.rightArm,m.leftLeg,m.rightLeg,m.hat,m.jacket,m.leftSleeve,m.rightSleeve,m.leftPants,m.rightPants};
        var previous=new Offsets(parts);
        float desired=e.wall.toYRot()+frame.heading;
        float bodyYaw=Mth.rotLerp(Minecraft.getInstance().getFrameTime(),p.yBodyRotO,p.yBodyRot);
        float turn=Mth.wrapDegrees(desired-bodyYaw)*Mth.DEG_TO_RAD;
        Quaternionf idle=defaultRotation(m.body);
        Quaternionf target=new Quaternionf().rotationY(turn).rotateZ(frame.lean).rotateX(frame.twist);
        Quaternionf torso=new Quaternionf(idle).slerp(target,a);
        Vector3f originalHip=idle.transform(new Vector3f(0,12,0)).add(m.body.x,m.body.y,m.body.z);
        Vector3f forwardHip=new Quaternionf().rotationY(turn).transform(new Vector3f(0,12.08f,3.18f));
        Vector3f hangHip=new Vector3f(-lead*.34f,12.1f,0).lerp(forwardHip,frame.front);
        Vector3f hip=originalHip.lerp(hangHip,a);
        Vector3f origin=torso.transform(new Vector3f(0,-12,0)).add(hip);
        boolean slim=p instanceof AbstractClientPlayer skin&&"slim".equals(skin.getModelName());
        float shoulderY=slim?2.5f:2f;
        if(!launch(e.phase)){
            float time=hangAge(p,e);
            float weight=ramp(time/4.5f)*a*(1-frame.front)*ramp(Math.abs(lead));
            float drop=.63f*ramp(time/6f)-.27f*Mth.sin(time*.72f)*(float)Math.exp(-time*.13f);
            origin.y+=drop*weight;
            // Let the old hand release and the new hand settle instead of translating the
            // whole body across the wall before the limbs have changed sides.
            Vec3Grab.shift(p,e,origin,torso,turn,side,shoulderY,shape(1,time),weight,bodyYaw);
        }
        position(m.body,origin);rotation(m.body,torso);
        Limb l=frame.leftArm,r=frame.rightArm;
        joint(m.leftArm,origin,torso,5,shoulderY,0,l.pitch,l.yaw,l.roll,a);
        joint(m.rightArm,origin,torso,-5,shoulderY,0,r.pitch,r.yaw,r.roll,a);
        l=frame.leftLeg;r=frame.rightLeg;
        joint(m.leftLeg,origin,torso,1.90f,11.68f,0,l.pitch,l.yaw,l.roll,a);
        joint(m.rightLeg,origin,torso,-1.90f,11.68f,0,r.pitch,r.yaw,r.roll,a);
        joint(m.head,origin,torso,0,0,0,Mth.lerp(frame.front,-.065f,-.14f),lead*.25f,frame.headTilt,a);
        if(e.phase==NightcrawlerAgility.BACKFLIP){
            // Rotate every rig anchor as one body around the centre, not just the torso.
            // Run after arm/leg posing so boots, sleeves and the tail inherit the same motion.
            float axis=Mth.wrapDegrees(e.wall.toYRot()-bodyYaw)*Mth.DEG_TO_RAD;
            Quaternionf spin=new Quaternionf().rotationY(axis)
                .rotateX(flipAngle(t)*Mth.DEG_TO_RAD).rotateY(-axis);
            Vector3f pivot=new Vector3f(0,11.25f,.14f);
            for(int i=0;i<6;i++){
                ModelPart part=parts[i];
                var local=new Vector3f(part.x,part.y,part.z).sub(pivot);
                position(part,spin.transform(local).add(pivot));
                rotation(part,new Quaternionf(spin).mul(defaultRotation(part)));
            }
        }
        m.hat.copyFrom(m.head);m.jacket.copyFrom(m.body);
        m.rightSleeve.copyFrom(m.rightArm);m.leftSleeve.copyFrom(m.leftArm);
        m.rightPants.copyFrom(m.rightLeg);m.leftPants.copyFrom(m.leftLeg);
        return previous;
    }
}