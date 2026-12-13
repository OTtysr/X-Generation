package dev.xgeneration.phoenix;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import java.util.List;
public final class PhoenixMobFx {
    private PhoenixMobFx(){}
    public static void cast(LivingEntity actor,int cast,LivingEntity foe){
        var start=actor.position();var hand=start.add(0,1.38,0);
        var toward=foe!=null?foe.position().add(0,foe.getBbHeight()*.57,0):hand.add(actor.getLookAngle().scale(2.4));
        switch(cast){
            case 1 -> send(actor,PhoenixFx.Kind.THROW,hand,toward,.9,0);
            case 2 -> {
                if(foe!=null)PhoenixFx.fromMob(actor,PhoenixFx.Kind.SPACE,foe.position(),foe.position(),.75,24,List.of(foe.getId()));
            }
            case 3 -> send(actor,PhoenixFx.Kind.ENMITY,hand,toward,.67,0);
            case 4 -> send(actor,PhoenixFx.Kind.SHIELD,start,start,1,32);
            case 5 -> send(actor,PhoenixFx.Kind.FORM,start,start,1,0);
            case 6 -> send(actor,PhoenixFx.Kind.FIRE,hand,toward,.8,0);
            case 7 -> send(actor,PhoenixFx.Kind.FIRE,hand,toward,1.35,0);
            case 8 -> send(actor,PhoenixFx.Kind.INWARD,toward,start.add(0,1,0),1.2,0);
        }
    }
    private static void send(LivingEntity actor,PhoenixFx.Kind kind,Vec3 a,Vec3 b,double radius,int hold){
        PhoenixFx.fromMob(actor,kind,a,b,radius,hold,List.of());
    }
}
