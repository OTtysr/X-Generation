package dev.xgeneration.magneto;
import dev.xgeneration.XGeneration;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.eventbus.api.IEventBus;
import net.threetag.palladium.power.PowerUtil;

public final class Magneto {
    private Magneto() {}
    public static void init(IEventBus bus){MagneticZone.register(bus);MagnetoAbility.register(bus);MagnetoNetwork.register();}
    public static boolean worn(LivingEntity e){return e!=null&&PowerUtil.hasPower(e,XGeneration.id("magneto"));}
}
