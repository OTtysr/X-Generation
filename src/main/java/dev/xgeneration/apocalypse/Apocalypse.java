package dev.xgeneration.apocalypse;
import dev.xgeneration.XGeneration;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.eventbus.api.IEventBus;
import net.threetag.palladium.power.PowerUtil;

public final class Apocalypse {
    private Apocalypse() {}
    public static void init(IEventBus bus){ApocalypseAbility.register(bus);ApocalypseMindGiant.register();ApocalypsePossession.register();ApocalypseGiantMelee.register();ApocalypseTremor.register();}
    /** Read-only cross-power ownership check for temporary controllers. */
    public static boolean externallyControlled(net.minecraft.world.entity.Entity e){return ApocalypseHorsemen.isHorseman(e)||ApocalypsePossession.occupied(e)||ApocalypseMindGiant.carrying(e);}
    public static boolean worn(LivingEntity e){return e!=null&&PowerUtil.hasPower(e,XGeneration.id("apocalypse"));}
}
