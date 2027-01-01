package dev.xgeneration.motion;

import net.minecraft.client.*;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.world.*;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import java.nio.file.*;
import java.util.UUID;

@Mod.EventBusSubscriber(modid="xgeneration",value=Dist.CLIENT)
public final class MotionVideo {
    private static final boolean enabled=Boolean.getBoolean("xgeneration.motionVideo");
    private static final boolean weapons=Boolean.getBoolean("xgeneration.motionWeapons");
    private static final String[] items={"desert_eagle","shotgun","gatling","frag_grenade"};
    private static String previous="";
    private static void equip(Minecraft mc) {
        int time=ticks-40;
        if(time>=0 && time<items.length*40 && time%20==0) {
            var server=mc.getSingleplayerServer();
            var uuid=mc.player.getUUID();
            var item=net.minecraftforge.registries.ForgeRegistries.ITEMS.getValue(
                new net.minecraft.resources.ResourceLocation("xgeneration",items[time/40]));
            boolean off=time%40!=0;
            server.execute(() -> {
                var player=server.getPlayerList().getPlayer(uuid);
                if(player==null || item==null) return;
                var stack=off ? player.getMainHandItem() : item.getDefaultInstance();
                if(!stack.is(item)) throw new IllegalStateException("QA item changed before swap");
                var empty=net.minecraft.world.item.ItemStack.EMPTY;
                player.setItemInHand(InteractionHand.MAIN_HAND,off?empty:stack);
                player.setItemInHand(InteractionHand.OFF_HAND,off?stack:empty);
                player.inventoryMenu.broadcastChanges();
            });
        }
        String current=mc.player.getMainHandItem()+" / "+mc.player.getOffhandItem();
        if(!current.equals(previous)) {
            System.out.println("MOTION_HAND frame="+frames+" view="+mc.options.getCameraType()+" tick="+ticks+" "+current);
            previous=current;
        }
    }
    private static String world;
    private static CameraType camera;
    private static boolean pause,done;
    private static int ticks,frames;
    private static Path output;
    private static final java.util.concurrent.ExecutorService writer=java.util.concurrent.Executors.newSingleThreadExecutor();
    private static final java.util.concurrent.Semaphore slots=new java.util.concurrent.Semaphore(5);
    private static void command(String action) {
        boolean ok=net.minecraftforge.client.ClientCommandHandler.runCommand("xmotion "+action);
        System.out.println("MOTION_COMMAND "+action+" "+ok+" enabled="+MotionCommand.enabled);
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent e) throws Exception {
        if(!enabled || done || e.phase!=TickEvent.Phase.END) return;
        var mc=Minecraft.getInstance();
        if(world==null && mc.screen instanceof TitleScreen title && mc.getOverlay()==null) {
            // Explicitly select an existing disposable QA save; never create or select a user world.
            String selected=System.getProperty("xgeneration.motionQaWorld","");
            if(!selected.matches("SurveyQA-[0-9a-fA-F-]{36}") ||
                !Files.isRegularFile(mc.gameDirectory.toPath().resolve("saves").resolve(selected).resolve("level.dat"))) {
                done=true;
                System.err.println("MOTION_VIDEO requires xgeneration.motionQaWorld naming an existing SurveyQA save; no world opened");
                return;
            }
            world=selected;
            output=Path.of("../build","motion-capture-"+UUID.randomUUID());
            Files.createDirectories(output);
            System.out.println("MOTION_WORLD "+world);
            pause=mc.options.pauseOnLostFocus;
            camera=mc.options.getCameraType();
            mc.options.pauseOnLostFocus=false;
            mc.createWorldOpenFlows().loadLevel(title,world);
            return;
        }
        // Reuse GeneStorageSmoke's narrow confirmation for the explicitly selected QA save.
        if(world!=null && mc.screen instanceof net.minecraft.client.gui.screens.ConfirmScreen confirm
            && confirm.getTitle().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents title
            && "selectWorld.backupQuestion.experimental".equals(title.getKey())) {
            confirm.children().stream().filter(child -> child instanceof net.minecraft.client.gui.components.Button)
                .map(child -> (net.minecraft.client.gui.components.Button) child)
                .filter(button -> button.active && button.getMessage().equals(net.minecraft.network.chat.CommonComponents.GUI_PROCEED))
                .findFirst().ifPresent(button -> button.onPress());
            return;
        }
        if(world==null || mc.player==null || mc.screen!=null || mc.getSingleplayerServer()==null) return;
        if(!world.equals(mc.getSingleplayerServer().getWorldData().getLevelName())) return;
        var p=mc.player;
        if(++ticks==1 || weapons) mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT);
        p.setXRot(0);
        p.setYRot(30*(float)Math.sin(ticks*.047));
        if(weapons) p.yBodyRot=p.getYRot()+38;
        if(ticks==42) command("on");
        if(weapons) {
            equip(mc);
            if(ticks==245) command("off");
        } else {
            if(ticks==55) PlayerMotion.track(p).swap(false,0,true,0,.42,.28);
            if(ticks==80) PlayerMotion.track(p).swap(true,0,false,0,.42,.28);
            if(ticks==207) p.swing(InteractionHand.MAIN_HAND);
            if(ticks==100 && p.onGround()) p.jumpFromGround();
            if(ticks==121) PlayerMotion.track(p).swap(false,0,true,1,.42,.28);
            if(ticks==144) PlayerMotion.track(p).mixer().hit(true,0);
            if(ticks==160) PlayerMotion.track(p).swap(true,1,false,2,.42,.28);
            if(ticks==188) command("heavy left");
            if(ticks==225) command("off");
        }
        if(ticks>=(weapons?260:240)) {
            done=true;
            mc.options.setCameraType(camera);
            mc.options.pauseOnLostFocus=pause;
            System.out.println("MOTION_VIDEO frames="+frames);
            writer.shutdown();
            writer.awaitTermination(20,java.util.concurrent.TimeUnit.SECONDS);
            mc.stop();
        }
    }

    @SubscribeEvent
    public static void render(TickEvent.RenderTickEvent e) throws Exception {
        if(!enabled || done || ticks<40 || frames>=ticks-39 || e.phase!=TickEvent.Phase.END) return;
        var mc=Minecraft.getInstance();
        if(mc.screen!=null || mc.level==null) return;
        if(!slots.tryAcquire()) return;
        var image=Screenshot.takeScreenshot(mc.getMainRenderTarget());
        Path file=output.resolve(String.format("%04d.png",frames++));
        writer.execute(() -> {
            try(image) { image.writeToFile(file); }
            catch(java.io.IOException ex) { throw new java.io.UncheckedIOException(ex); }
            finally { slots.release(); }
        });
    }
}
