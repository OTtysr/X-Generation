package dev.xgeneration.phoenix;
import dev.xgeneration.XGeneration;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.eventbus.api.IEventBus;
import net.threetag.palladium.power.PowerUtil;

public final class Phoenix {
    private Phoenix() {}
    public static void init(IEventBus bus){PhoenixAbility.register(bus);PhoenixCooldownIcon.register(bus);PhoenixFx.register();}
    public static boolean worn(LivingEntity e){return e!=null&&PowerUtil.hasPower(e,XGeneration.id("phoenix"));}

    public static boolean redVisual(LivingEntity e){
        return e instanceof net.minecraft.server.level.ServerPlayer p?PhoenixAbility.red(p)&&worn(p):
               e instanceof net.minecraft.world.entity.player.Player client && PhoenixFlight.redClient(client);
    }
}
