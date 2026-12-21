package dev.xgeneration.sunspot;

import dev.xgeneration.XGeneration;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.network.AbilityKeyPressedMessage;
import net.threetag.palladium.power.ability.AbilityReference;

/** Explicit opt-in smoke test; never runs outside the existing local QA arena. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
final class SunspotSprayQa {
    private static final String OUTPUT=System.getProperty("xgeneration.sunspotSprayQa","");
    private static final AbilityReference FORM=new AbilityReference(XGeneration.id("sunspot"),"black_form");
    private static final AbilityReference REMOVED=new AbilityReference(XGeneration.id("sunspot"),String.join("_","black","sun","punch"));
    private static int stage, tick;
    private static AbstractClientPlayer owner;
    private static volatile IronGolem dummy;
    private static CameraType view;
    private static float yaw,pitch;
    private static boolean form,ring,pressed,turnedForm,finished;
    static void sawRing(AbstractClientPlayer p,boolean emitting){if(stage==2 && p==owner && emitting)ring=true;}
    @SubscribeEvent public static void step(TickEvent.ClientTickEvent e){
        if(e.phase!=TickEvent.Phase.END || OUTPUT.isBlank() || finished)return;
        var mc=Minecraft.getInstance(); var p=mc.player;var server=mc.getSingleplayerServer();
        if(p==null||server==null||mc.screen!=null||!"X-Generation 16-41 Clean QA".equals(server.getWorldData().getLevelName()))return;
        if(stage==0){
            if(FORM.getEntry(p)==null || mc.options.keyUse.isDown())return;
            owner=p;view=mc.options.getCameraType();yaw=p.getYRot();pitch=p.getXRot();
            if(!FORM.getEntry(p).isEnabled()){new AbilityKeyPressedMessage(FORM,true).send();new AbilityKeyPressedMessage(FORM,false).send();turnedForm=true;}
            var id=p.getUUID();stage=1;tick=p.tickCount;
            server.execute(()->{
                var s=server.getPlayerList().getPlayer(id);if(s==null)return;
                var level=s.serverLevel();var g=EntityType.IRON_GOLEM.create(level);if(g==null)return;
                var at=s.position().add(Vec3.directionFromRotation(0,yaw).scale(2.8));
                g.moveTo(at.x,at.y,at.z,yaw,0);g.setNoAi(true);g.setNoGravity(true);g.setSilent(true);
                g.addTag("xgeneration_sunspot_spray_qa");
                if(level.addFreshEntity(g))dummy=g;
            });
        } else if(stage==1){
            form|=SolarFire.enabled(p);
            if (p.tickCount-tick>60){done(mc,p);return;}
            if(dummy==null || !form || !(p.level().getEntity(dummy.getId()) instanceof IronGolem g))return;
            var d=SolarAim.point(g,1).subtract(p.getEyePosition());
            var y=(float)Math.toDegrees(Math.atan2(-d.x,d.z));
            var x=-(float)Math.toDegrees(Math.atan2(d.y,Math.hypot(d.x,d.z)));
            p.setYRot(y);p.yRotO=y;p.setXRot(x);p.xRotO=x;
            mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            mc.options.keyUse.setDown(true);pressed=true;tick=p.tickCount;stage=2;
        } else if(p.tickCount-tick>38 || (ring && damaged(p))){
            done(mc,p);
        }
    }
    private static boolean damaged(AbstractClientPlayer p){
        return dummy!=null && p.level().getEntity(dummy.getId()) instanceof IronGolem g && g.getHealth()<g.getMaxHealth();
    }
    private static void done(Minecraft mc,AbstractClientPlayer p){
        finished=true;
        if(pressed)mc.options.keyUse.setDown(false);
        var g=dummy;var server=mc.getSingleplayerServer();
        boolean damaged=damaged(p);
        if(g!=null && server!=null)server.execute(g::discard);
        if(view!=null)mc.options.setCameraType(view);
        p.setYRot(yaw);p.yRotO=yaw;p.setXRot(pitch);p.xRotO=pitch;
        if(turnedForm){new AbilityKeyPressedMessage(FORM,true).send();new AbilityKeyPressedMessage(FORM,false).send();}
        try{
            var dir=Path.of(OUTPUT);Files.createDirectories(dir);
            Files.writeString(dir.resolve("qa-result.txt"),"punchAbsent="+(REMOVED.getEntry(p)==null)+"\nblackForm="+form
                    +"\nsprayHit="+damaged+"\nthirdPersonSprayRing="+ring+"\n"
                    +"gltfAbsent="+(!net.minecraftforge.fml.ModList.get().isLoaded("gltf_renderer_api"))+"\n");
        }catch(Exception ex){com.mojang.logging.LogUtils.getLogger().error("Sunspot spray smoke test",ex);}
    }
}
