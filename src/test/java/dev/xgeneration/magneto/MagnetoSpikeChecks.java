package dev.xgeneration.magneto;

import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

public final class MagnetoSpikeChecks {
    static void check(boolean v,String msg){if(!v)throw new AssertionError(msg);}
    public static void main(String... args){
        int cases=0;
        for(int total=1;total<=600;total++){
            int n=MagneticGather.spikeCount(total),sum=0;
            check(n==(total+119)/120 && n>=1&&n<=5,"count threshold");
            for(int i=0;i<n;i++){
                int m=MagnetoSpikeGeometry.pieceMass(total,i,n);sum+=m;
                check(m>0&&m<=120,"allocation");
                check(MagnetoSpikeGeometry.damage(m,0)>MagnetoSpikeGeometry.damage(m,1)
                    &&MagnetoSpikeGeometry.damage(m,1)>MagnetoSpikeGeometry.damage(m,2),"falloff");
            }
            var feet=new Vec3(12.25,71.50,-43.25);
            var eye=feet.add(0,1.62,0);
            float bodyYaw=-37, aimYaw=83;
            var held=new ArrayList<Vec3>();
            for(int i=0;i<n;i++){
                var o=MagnetoSpikeGeometry.orbitTip(feet,1.8,bodyYaw,i,n);held.add(o);
                check(Math.abs(o.y-(feet.y+1.8*.72))<1e-9 && Math.abs(Math.hypot(o.x-feet.x,o.z-feet.z)-1.1)<1e-9,"horizontal body orbit");
            }
            if(n>1)for(int i=0;i<n;i++){
                double chord=held.get(i).distanceTo(held.get((i+1)%n));
                check(Math.abs(chord-2*1.1*Math.sin(Math.PI/n))<1e-9,"equal orbit spacing");
            }
            for(double pitch:List.of(-90.,-89.99,-42.,0.,31.,89.99,90.)){
                double cp=Math.cos(Math.toRadians(pitch)),a=Math.toRadians(aimYaw);
                Vec3 axis=new Vec3(-Math.sin(a)*cp,-Math.sin(Math.toRadians(pitch)),Math.cos(a)*cp).normalize();
                for(double distance:List.of(.2,1.35,3.5,7.0,11.0,MagnetoSpikeGeometry.range(total))){
                    double plane=Math.max(1.35,distance),r=n==1?0:Math.min(.90,Math.max(.07,plane*.042));
                    Vec3 center=eye.add(axis.scale(plane)),mean=Vec3.ZERO;
                    var radial=new ArrayList<Vec3>();
                    for(int i=0;i<n;i++){
                        Vec3 origin=held.get(i);
                        Vec3 d=MagnetoSpikeGeometry.volleyDirection(origin,eye,axis,aimYaw,i,n,distance);
                        check(Math.abs(d.lengthSqr()-1)<1e-9&&d.dot(axis)>0,"finite forward flight including vertical and point-blank aims");
                        double along=center.subtract(origin).dot(axis)/d.dot(axis);
                        Vec3 delta=origin.add(d.scale(along)).subtract(center);
                        check(Math.abs(delta.dot(axis))<1e-9&&Math.abs(delta.length()-r)<1e-9,"exact crosshair circle radius");
                        mean=mean.add(delta);radial.add(delta);cases++;
                    }
                    check(mean.scale(1./n).length()<1e-9,"circle centroid on crosshair");
                    if(n>1)for(int i=0;i<n;i++){
                        var v=radial.get(i);var w=radial.get((i+1)%n);
                        check(Math.abs(v.dot(w)/(r*r)-Math.cos(2*Math.PI/n))<1e-8,"circle equal angular spacing, antipodes and 3D roll");
                    }
                }
            }
            check(sum==total,"mass duplication or loss");
        }
        var dim=ResourceLocation.tryParse("minecraft:overworld");
        var id=UUID.fromString("c2a1889a-e02d-4c50-a3c6-eb1902377168");
        var a=new Vec3(128.25,71.5,-109.25);var dir=new Vec3(0,0,1);var b=a.add(dir.scale(1.85));
        var cues=new ArrayList<MagnetoSpikeSync.Cue>();
        for(var kind:MagnetoSpikeSync.Kind.values()){
            var c=new MagnetoSpikeSync.Cue(kind,126,id,22,4,5,120,a,b,dir);
            check(c.valid(),"valid cue");cues.add(c);
        }
        var frame=new MagnetoSpikeSync.Frame(dim,cues);cues.clear();
        var bytes=new FriendlyByteBuf(Unpooled.buffer());
        try{
            frame.write(bytes);var copy=MagnetoSpikeSync.Frame.read(bytes);
            check(frame.equals(copy)&&bytes.readableBytes()==0,"wire");
        }finally{bytes.release();}
        check(!new MagnetoSpikeSync.Cue(MagnetoSpikeSync.Kind.STEP,1,id,1,0,1,121,a,b,dir).valid(),"oversize spike");
        check(!new MagnetoSpikeSync.Cue(MagnetoSpikeSync.Kind.STEP,1,id,1,5,5,1,a,b,dir).valid(),"invalid index");
        check(!new MagnetoSpikeSync.Cue(MagnetoSpikeSync.Kind.STEP,1,id,1,0,1,1,a,a.add(4,0,0),dir).valid(),"teleport");
        System.out.println("OK 600 mass totals, "+cases+" body-ring to reticle-disc sweeps, falloff, all six packet kinds, wire validation");
    }
}
