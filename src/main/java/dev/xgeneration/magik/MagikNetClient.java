package dev.xgeneration.magik;

import net.minecraft.client.Minecraft;

/** Keep client-only effect classes off the dedicated server's packet entry points. */
final class MagikNetClient {
    private MagikNetClient() {}
    static void impact(MagikNet.BladeImpact m) {
        Minecraft client=Minecraft.getInstance();
        if(client.level==null||client.player==null||!client.level.dimension().location().equals(m.dimension()))return;
        if(!finite(m.point().x,m.point().y,m.point().z)||!finite(m.facing().x,m.facing().y,m.facing().z))return;
        MagikCombatImpact.show(m.point(),m.facing(),m.heavy(),m.dark(),m.variant());
        if(client.player.getId()==m.ownerId()&&client.player.isAlive()) MagikCameraShake.hit(m.heavy(),m.variant());
    }
    private static boolean finite(double x,double y,double z) {
        return Double.isFinite(x)&&Double.isFinite(y)&&Double.isFinite(z);
    }
}
