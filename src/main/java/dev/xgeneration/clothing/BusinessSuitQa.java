package dev.xgeneration.clothing;

import com.mojang.blaze3d.platform.NativeImage;
import dev.xgeneration.XGeneration;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
final class BusinessSuitQa {
    private static final String OUT=System.getProperty("xgeneration.businessSuitQa","");
    private static final EquipmentSlot[] SLOTS={EquipmentSlot.CHEST,EquipmentSlot.LEGS,EquipmentSlot.FEET};
    private static boolean started,done,firstCaptured;
    private static volatile boolean equipped,recipes;
    private static CameraType saved;
    private static float pitch;
    private static int ticks;
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e){
        if(OUT.isBlank()||done||e.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();var p=mc.player;var srv=mc.getSingleplayerServer();
        if(p==null || srv==null || mc.screen!=null || !"X-Generation 16-41 Clean QA".equals(srv.getWorldData().getLevelName()))return;
        if(!started){
            if(p.tickCount<12)return;
            started=true; saved=mc.options.getCameraType();pitch=p.getXRot();
            var who=p.getUUID();
            srv.execute(()->{
                var owner=srv.getPlayerList().getPlayer(who);if(owner==null)return;
                var pieces=new net.minecraft.world.item.Item[]{BusinessSuit.JACKET.get(),BusinessSuit.TROUSERS.get(),BusinessSuit.SHOES.get()};
                recipes=true;
                for(String name:new String[]{"jacket","trousers","shoes"})
                    recipes &= srv.getRecipeManager().byKey(XGeneration.id("business_suit_"+name)).isPresent();
                for(int i=0;i<SLOTS.length;i++){
                    var slot=SLOTS[i];var item=pieces[i];
                    if(owner.getItemBySlot(slot).isEmpty())owner.setItemSlot(slot,new ItemStack(item));
                    else if(!owner.getItemBySlot(slot).is(item) && owner.getInventory().getFreeSlot()>=0)owner.getInventory().add(new ItemStack(item));
                }
                equipped=owner.getItemBySlot(EquipmentSlot.CHEST).is(pieces[0])
                    &&owner.getItemBySlot(EquipmentSlot.LEGS).is(pieces[1])
                    &&owner.getItemBySlot(EquipmentSlot.FEET).is(pieces[2]);
            });
            mc.options.setCameraType(CameraType.FIRST_PERSON);
            return;
        }
        ++ticks;
        try{
            Path dir=Path.of(OUT);Files.createDirectories(dir);
            if(!firstCaptured && ticks>=13){
                if(BusinessSuitClient.sleeveDraws>0)try(NativeImage shot=Screenshot.takeScreenshot(mc.getMainRenderTarget())){
                    shot.writeToFile(dir.resolve("business-suit-first.png"));
                }
                firstCaptured=true;
                p.setXRot(-1);p.xRotO=-1;mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT);
            }
            if(ticks>=27){
                if(equipped && BusinessSuitClient.wornDraws>0)try(NativeImage shot=Screenshot.takeScreenshot(mc.getMainRenderTarget())){
                    shot.writeToFile(dir.resolve("business-suit-front.png"));
                }
                mc.options.setCameraType(saved);p.setXRot(pitch);p.xRotO=pitch;
                Files.writeString(dir.resolve("qa-result.txt"),"recipes="+recipes+"\nfullSetEquipped="+equipped+"\nthirdPersonPasses="+BusinessSuitClient.wornDraws+"\nfirstPersonSleeves="+BusinessSuitClient.sleeveDraws+"\nnoArmorPoints="+(((net.minecraft.world.item.ArmorItem)BusinessSuit.JACKET.get()).getDefense()==0)+"\n");
                done=true;
            }
        }catch(Exception ex){done=true;mc.options.setCameraType(saved);com.mojang.logging.LogUtils.getLogger().error("Business suit QA",ex);}
    }
}
