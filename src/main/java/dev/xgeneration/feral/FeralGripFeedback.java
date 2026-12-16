package dev.xgeneration.feral;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** Wolverine's wall strikes are driven by travel, not key repeat or rendering framerate. */
final class FeralGripFeedback {
    static final double STRIDE=.56;
    private Vec3 previous;
    private Direction wall;
    private double distance,visualDistance,previousVisualDistance,slideDust;
    private int lastSide, strikes, lastStrikeTick;

    void reset(){wall=null;previous=null;distance=visualDistance=previousVisualDistance=slideDust=0;lastSide=0;strikes=0;lastStrikeTick=-100;}
    void tick(LocalPlayer p,Direction contact,int mode){
        if(contact==null||mode==0){reset();return;}
        Vec3 point=p.position();
        if(contact!=wall || previous==null){
            reset();wall=contact;previous=point;
            impact(p,contact,0,2);
            return;
        }
        Vec3 d=point.subtract(previous);
        previous=point;
        previousVisualDistance=visualDistance;
        if(mode==FeralClimb.CLAW_SLIDE){
            double down=Mth.clamp(-d.y,0,1.5);
            slideDust+=down;
            visualDistance-=down;
            if(slideDust>=.38){slideDust%=.38;scrape(p,contact);}
            return;
        }
        slideDust=0;
        if(d.lengthSqr()>.36)return;
        boolean down=FeralClimb.descending(mode),climb=mode==2||down,shimmy=mode==3||mode==4;
        if(climb||shimmy){
            var tangent=contact.getClockWise();
            double delta=climb?Math.max(0,down?-d.y:d.y):Math.max(0,(d.x*tangent.getStepX()+d.z*tangent.getStepZ())*(mode==3?-1:1));
            if(delta>.012){
                int prior=(int)(distance/STRIDE);
                distance+=delta;
                visualDistance+=down?-delta:delta;
                int crossed=(int)(distance/STRIDE);
                if(crossed>prior)impact(p,contact,(crossed&1)==1?1:-1,1);
            }
        }
        int side=mode==1?-1:mode==6?1:0;
        if(side!=0&&side!=lastSide&&p.tickCount-lastStrikeTick>=3)impact(p,contact,side,1);
        lastSide=side;
    }
    float phase(float partial){
        return phaseFor(Mth.lerp(partial,previousVisualDistance,visualDistance));
    }
    static float phaseFor(double distance){
        double cycle=(distance/STRIDE*Math.PI)%Mth.TWO_PI;
        return (float)(cycle<0?cycle+Mth.TWO_PI:cycle);
    }
    private void scrape(LocalPlayer p,Direction face){
        var tangent=face.getClockWise();
        double front=p.getBbWidth()*.5+.024;
        double x=p.getX()+front*face.getStepX()+.22*tangent.getStepX(),y=p.getY()+1.32;
        double z=p.getZ()+front*face.getStepZ()+.22*tangent.getStepZ();
        var pos=BlockPos.containing(x+.13*face.getStepX(),y,z+.13*face.getStepZ());
        var b=p.level().getBlockState(pos);
        if(b.isAir())b=p.level().getBlockState(pos.below());
        if(b.isAir())return;
        p.level().playLocalSound(x,y,z,SoundEvents.AXE_SCRAPE,SoundSource.BLOCKS,.25f,.76f+p.getRandom().nextFloat()*.17f,false);
        var dust=new BlockParticleOption(ParticleTypes.BLOCK,b);
        for(int i=0;i<3;i++)p.level().addParticle(dust,x,y-.11*i,z,
            -.038*face.getStepX(),-.13,-.038*face.getStepZ());
        if(p.tickCount-lastStrikeTick>=4){FeralWallCamera.contact(p,1,false);lastStrikeTick=p.tickCount;}
    }

    private void impact(LocalPlayer p,Direction face,int hand,int weight){
        FeralWallCamera.contact(p,hand,weight==2);
        var tangent=face.getClockWise();
        double along=hand*.24,front=p.getBbWidth()*.5+.035;
        double x=p.getX()+front*face.getStepX()+along*tangent.getStepX();
        double y=p.getY()+1.26;
        double z=p.getZ()+front*face.getStepZ()+along*tangent.getStepZ();
        var pos=BlockPos.containing(x+.11*face.getStepX(),y,z+.11*face.getStepZ());
        var b=p.level().getBlockState(pos);
        if(b.isAir())b=p.level().getBlockState(pos.below());
        if(b.isAir())return;
        strikes++;lastStrikeTick=p.tickCount;
        float tuning=hand==1?1.10f:hand==-1?1.00f:.90f;
        p.level().playLocalSound(x,y,z,SoundEvents.CHAIN_HIT,SoundSource.PLAYERS,
            weight==2?.68f:.40f,tuning,false);
        p.level().playLocalSound(x,y,z,b.getSoundType().getHitSound(),SoundSource.BLOCKS,
            weight==2?.56f:.33f,weight==2?.83f:1.03f,false);
        if(weight==2)p.level().playLocalSound(x,y,z,SoundEvents.AXE_SCRAPE,SoundSource.PLAYERS,.31f,.85f,false);
        var dust=new BlockParticleOption(ParticleTypes.BLOCK,b);
        for(int i=0;i<(weight==2?7:3);i++)p.level().addParticle(dust,
            x-.045*face.getStepX(),y,z-.045*face.getStepZ(),
            -.085*face.getStepX()+p.getRandom().nextGaussian()*.028,
            -.055+p.getRandom().nextGaussian()*.018,
            -.085*face.getStepZ()+p.getRandom().nextGaussian()*.028);
    }
}
