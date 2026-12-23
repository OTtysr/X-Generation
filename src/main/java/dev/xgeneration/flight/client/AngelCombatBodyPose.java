package dev.xgeneration.flight.client;

import com.google.common.collect.MapMaker;
import dev.xgeneration.angel.AngelCombat.Cue;
import java.util.Map;
import dev.xgeneration.XGeneration;
import dev.xgeneration.angel.client.AngelCombatClient;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;

/** Artist poses, evaluated from server-confirmed action age. Never changes player root, legs, view or movement. */
final class AngelCombatBodyPose {
    private static final ResourceLocation ANGEL=XGeneration.id("angel");
    static boolean belongsTo(ResourceLocation id){return ANGEL.equals(id);}
    // Age, shoulder flexion, arm outward yaw, arm separation, sternum pitch, neck counter-pitch, torso roll. Degrees.
    private static final float[][] GROUND={{0,0,0,0,0,0,0},{2.5f,28,11,28,4,-4,-2},{4.25f,-41,-9,31,10,-8,2},
            {5.8f,-20,-3,20,6,-5,1},{9,0,0,0,0,0,0}};
    private static final float[][] AIR={{0,0,0,0,0,0,0},{2.5f,48,9,32,4,-4,-2},{4.25f,-19,-8,43,8,-6,2},
            {5.8f,3,-3,27,4,-3,1},{9,0,0,0,0,0,0}};
    private static final float[][] CHARGE={{0,0,0,0,0,0,0},{5,7,9,22,1,-1,0},
            {14,-19,-10,10,3,-3,0},{24,-38,-13,5,5,-5,0}};
    private static final float[][] LAUNCH={{0,0,0,0,0,0,0},{1.6f,-9,-5,20,7,-7,0},
            {5,38,4,9,5,-4,0}};
    private static final float[][] HIT={{0,-64,-19,-7,5,-5,0},{1.9f,-17,6,55,9,-7,0},
            {3.7f,2,9,33,4,-4,0},{7,9,4,21,0,0,0}};
    // Heavy ground sweep: torso winds back, both arms swing broad and low, then pull in.
    private static final float[][] HEAVY={{0,0,0,0,0,0,0},{5,-27,16,26,8,-6,-5},{10,-14,12,31,6,-5,-3},
            {13,26,-10,38,11,-7,3},{16,13,-7,29,6,-4,2},{22,0,0,0,0,0,0}};
    // Wing Guard: upright torso (zero hip/leg misalignment) with arms tucked protectively across chest.
    private static final float[][] GUARD={{0,0,0,0,0,0,0},{3,-52,-28,-12,0,0,0},{6,-56,-32,-14,0,0,0}};
    // Aerial Carry: upright torso with both arms stretched forward and slightly down gripping the carried target.
    private static final float[][] CARRY={{0,0,0,0,0,0,0},{3,-64,16,-8,0,0,0},{6,-68,18,-10,0,0,0}};
    private static float smooth(float x){float t=Mth.clamp(x,0,1);return t*t*(3-2*t);}
    private static float sample(float[][] k,float t,int c){
        if(t<=k[0][0])return k[0][c];
        for(int i=1;i<k.length;i++)if(t<=k[i][0])return Mth.lerp(smooth((t-k[i-1][0])/(k[i][0]-k[i-1][0])),k[i-1][c],k[i][c]);
        return k[k.length-1][c];
    }
    // Render-only offsets captured from the last actual preparation or release pose. When a close obstacle
    // is hit after only a tick, the hands must not jump straight to a fully drawn pose.
    // Weak identity keys are important: a respawn or another world can reuse an entity id.
    private static final Map<AbstractClientPlayer,Carry> DIVE_POSES=new MapMaker().weakKeys().makeMap();
    private static final class Carry {
        int tick=-1; float age=-1; Cue cue=Cue.NONE;
        final float[] last=new float[9],entry=new float[9],base=new float[9],out=new float[9];
    }
    private static void readModel(PlayerModel<?> m,float[] v){
        v[0]=m.body.xRot;v[1]=m.body.zRot;v[2]=m.head.xRot;
        v[3]=m.rightArm.xRot;v[4]=m.rightArm.yRot;v[5]=m.rightArm.zRot;
        v[6]=m.leftArm.xRot;v[7]=m.leftArm.yRot;v[8]=m.leftArm.zRot;
    }
    private static void writeModel(PlayerModel<?> m,float[] v,boolean arms){
        m.body.xRot=v[0];m.body.zRot=v[1];m.head.xRot=v[2];
        if(arms){m.rightArm.xRot=v[3];m.rightArm.yRot=v[4];m.rightArm.zRot=v[5];
            m.leftArm.xRot=v[6];m.leftArm.yRot=v[7];m.leftArm.zRot=v[8];}
    }
    private static Carry capture(PlayerModel<?> model,AbstractClientPlayer player,Cue cue,float age){
        if(cue!=Cue.DASH_CHARGE && cue!=Cue.DIVE_READY && cue!=Cue.DIVE_IMPACT && cue!=Cue.DIVE_RECOVER)return null;
        Carry c=DIVE_POSES.computeIfAbsent(player,k->new Carry());
        int gap=player.tickCount-c.tick;
        boolean fresh=c.tick>=0 && gap>=0 && gap<=3;
        if(cue!=c.cue || age+.75f<c.age || !fresh){
            boolean continues=fresh && ((cue==Cue.DIVE_READY && c.cue==Cue.DASH_CHARGE)
                    || ((cue==Cue.DIVE_RECOVER || cue==Cue.DIVE_IMPACT)
                        && (c.cue==Cue.DIVE_READY || c.cue==Cue.DASH_CHARGE)));
            if(continues)System.arraycopy(c.last,0,c.entry,0,c.entry.length);
            else java.util.Arrays.fill(c.entry,0f);
        }
        c.tick=player.tickCount;c.cue=cue;c.age=age;readModel(model,c.base);return c;
    }
    static void apply(PlayerModel<?> m, AbstractClientPlayer p,AngelCombatClient.Pose action,boolean air){
        float t=action.age(),w;float[][] keys;
        switch(action.cue()){
            case BUFFET_GROUND,BUFFET_AIR->{if(t<0||t>=9)return;keys=air?AIR:GROUND;w=smooth(t/1.7f)*(1-smooth((t-5.75f)/3.25f));}
            case DASH_CHARGE->{if(!air||t<0)return;keys=CHARGE;w=smooth(t/3.5f);}
            case DIVE_READY->{if(!air||t<0)return;keys=LAUNCH;w=1;}
            case DIVE_IMPACT->{if(t<0||t>=7)return;keys=HIT;w=1-smooth((t-3.5f)/3.5f);}
            case DIVE_RECOVER->{if(t<0||t>=6)return;keys=LAUNCH;w=1;}
            case HEAVY_SLASH->{if(t<0||t>=22)return;keys=HEAVY;w=1;}
            case WING_GUARD->{if(t<0)return;keys=GUARD;w=smooth(t/3f);}
            case CARRY_HOLD->{if(t<0)return;keys=CARRY;w=smooth(t/3f);}
            default->{return;}
        }
        Carry c=capture(m,p,action.cue(),action.age());
        if(w<=0){
            if(c!=null)java.util.Arrays.fill(c.last,0f);
            return;
        }
        m.body.xRot+=sample(keys,t,4)*w*Mth.DEG_TO_RAD;
        m.body.zRot+=sample(keys,t,6)*w*Mth.DEG_TO_RAD;
        m.head.xRot+=sample(keys,t,5)*w*Mth.DEG_TO_RAD;
        // Ordinary item use still has priority. No first-person hand or skin-layer desynchronisation.
        if(!p.isUsingItem()){
            float x=sample(keys,t,1), y=sample(keys,t,2), z=sample(keys,t,3);
            arms(m.rightArm,x,-y,z,w); arms(m.leftArm,x,y,-z,w);
            m.leftSleeve.copyFrom(m.leftArm);m.rightSleeve.copyFrom(m.rightArm);
        }
        if(c!=null){
            readModel(m,c.out);
            float bridge=action.cue()==Cue.DIVE_READY?smooth(action.age()/2.5f)
                    :action.cue()==Cue.DIVE_IMPACT?smooth(action.age()/2f):1;
            float fade=1-smooth(action.age()/6f);
            for(int i=0;i<c.last.length;i++){
                float delta=action.cue()==Cue.DIVE_RECOVER?c.entry[i]*fade
                        :Mth.lerp(bridge,c.entry[i],c.out[i]-c.base[i]);
                c.last[i]=delta;c.out[i]=c.base[i]+delta;
            }
            writeModel(m,c.out,!p.isUsingItem());
            if(!p.isUsingItem()){m.leftSleeve.copyFrom(m.leftArm);m.rightSleeve.copyFrom(m.rightArm);}
        }
        m.jacket.copyFrom(m.body);m.hat.copyFrom(m.head);
    }
    private static void arms(ModelPart arm,float x,float y,float z,float w){
        arm.xRot=Mth.lerp(w,arm.xRot,x*Mth.DEG_TO_RAD);
        arm.yRot=Mth.lerp(w,arm.yRot,y*Mth.DEG_TO_RAD);
        arm.zRot=Mth.lerp(w,arm.zRot,z*Mth.DEG_TO_RAD);
    }
    private AngelCombatBodyPose(){}
}
