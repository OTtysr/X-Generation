package dev.xgeneration.genetics;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class TowerPreviewSmoke {
 static boolean started;
 static int ticks;
 static volatile BlockPos tower;
 static String capture;
 @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e){
  if(!Boolean.getBoolean("xgeneration.towerPreview")||e.phase!=TickEvent.Phase.END)return;
  var mc=Minecraft.getInstance();
  if(mc.screen instanceof net.minecraft.client.gui.screens.AccessibilityOnboardingScreen){mc.options.onboardAccessibility=false;mc.setScreen(new TitleScreen());}
  if(!started&&mc.screen instanceof TitleScreen title){
    started=true;mc.options.pauseOnLostFocus=false;mc.options.hideGui=true;mc.options.fov().set(49);
    mc.createWorldOpenFlows().loadLevel(title,"TowerUVPreview");
  }
  if(mc.player==null||mc.getSingleplayerServer()==null)return;
  if(++ticks==22)GeneticsClientSmoke.server(mc,p->{
    var l=p.serverLevel();tower=p.blockPosition().south();
    l.setDayTime(6000);
    for(int x=-4;x<=4;x++)for(int z=-5;z<=4;z++)l.setBlockAndUpdate(tower.offset(x,-1,z),Blocks.SMOOTH_STONE.defaultBlockState());
    var m=Terrigen.MACHINE.get();var s=m.defaultBlockState();
    l.setBlockAndUpdate(tower,s);l.setBlockAndUpdate(tower.above(),s.setValue(Terrigen.Sublimator.UPPER,true));l.removeBlock(tower.above(2),false);
    var feet=Vec3.atBottomCenterOf(tower.north(4)).add(-.86,0,.2);
    p.connection.teleport(feet.x,feet.y,feet.z,-13,3);
    p.getInventory().setItem(0,new ItemStack(Terrigen.CRYSTAL.get()));
  });
  if(ticks==44&&tower!=null){mc.player.getInventory().selected=0;GeneticsClientSmoke.block(mc,tower);}
  if(ticks==63&&tower!=null){
    if(mc.level.getBlockState(tower).getValue(Terrigen.Sublimator.PHASE)!=1)throw new IllegalStateException("preview was not in charge phase");
    capture="xgen-tower-pixel-fit";
  }
  if(ticks==103){System.out.println("[TOWER-UV-QA] corrected model preview complete");mc.stop();}
 }
 @SubscribeEvent public static void frame(TickEvent.RenderTickEvent e){
  if(e.phase!=TickEvent.Phase.END||capture==null)return;
  var mc=Minecraft.getInstance();String label=capture;capture=null;
  Screenshot.grab(mc.gameDirectory,label+".png",mc.getMainRenderTarget(),msg->System.out.println("[TOWER-UV-QA] "+msg.getString()));
 }
}
