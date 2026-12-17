package dev.xgeneration.iceman.client;

import dev.xgeneration.XGeneration;
import dev.xgeneration.iceman.Iceman;
import dev.xgeneration.iceman.IceStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.util.Mth;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.level.block.*;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.MovementInputUpdateEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class IceCombatClient {
    private static boolean held;
    private static int ticks;
    private static int focus = 40;
    private static float shownFocus = 40, previousFocus = 40;
    private IceCombatClient() {}

    private static boolean able(Minecraft mc) {
        return mc.player != null && mc.level != null && mc.player.isAlive() && !mc.player.isSpectator() &&
            !mc.player.isPassenger() && mc.player.getMainHandItem().isEmpty() &&
            mc.player.getOffhandItem().isEmpty() && !mc.player.isUsingItem() && Iceman.powered(mc.player) && Iceman.iceForm(mc.player);
    }

    private static boolean vanillaInteraction(Minecraft mc) {
        if (mc.hitResult instanceof EntityHitResult e && e.getEntity() instanceof AbstractVillager) return true;
        if (!(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) return false;
        var state = mc.level.getBlockState(hit.getBlockPos());
        var block = state.getBlock();
        // Preserve ordinary empty-hand interactions, including modded machines with block entities.
        return state.hasBlockEntity() || block instanceof DoorBlock || block instanceof TrapDoorBlock ||
            block instanceof FenceGateBlock || block instanceof ButtonBlock || block instanceof LeverBlock ||
            block instanceof CraftingTableBlock || block instanceof AnvilBlock;
    }

    @SubscribeEvent public static void use(InputEvent.InteractionKeyMappingTriggered event) {
        if (!event.isUseItem()) return;
        var mc = Minecraft.getInstance();
        if (mc.screen != null || !able(mc)) return;
        if (!held && vanillaInteraction(mc)) return;
        event.setCanceled(true);
        event.setSwingHand(false);
        if (!held) {
            held = true;
            ticks = 0;
            IceStatus.sendCombat((byte)0,focus);
        }
    }

    @SubscribeEvent public static void scroll(InputEvent.MouseScrollingEvent event) {
        var mc=Minecraft.getInstance();
        if (!showIceReticle() || !Screen.hasControlDown()) return;
        double delta=event.getScrollDelta();
        if (delta == 0) return;
        event.setCanceled(true);
        int step=Mth.clamp((int)Math.round(Math.abs(delta)),1,4)*5;
        int newFocus=Mth.clamp(focus + (delta > 0 ? -step : step),0,100);
        if (newFocus != focus) {
            focus=newFocus;
            if (held && able(mc)) IceStatus.sendCombat((byte)4,focus);
        }
    }

    private static boolean showIceReticle() {
        var mc=Minecraft.getInstance();
        return mc.player!=null && mc.level!=null && !mc.player.isSpectator() &&
            mc.screen==null && !mc.options.hideGui && Iceman.iceForm(mc.player) && Iceman.powered(mc.player);
    }

    @SubscribeEvent public static void replaceCrosshair(RenderGuiOverlayEvent.Pre event) {
        if (event.getOverlay()==VanillaGuiOverlay.CROSSHAIR.type() && showIceReticle()) event.setCanceled(true);
    }

    @SubscribeEvent public static void ring(RenderGuiOverlayEvent.Post event) {
        if (event.getOverlay()!=VanillaGuiOverlay.HOTBAR.type() || !showIceReticle() ||
                !Minecraft.getInstance().options.getCameraType().isFirstPerson()) return;
        var mc=Minecraft.getInstance();
        int height=event.getWindow().getGuiScaledHeight(), width=event.getWindow().getGuiScaledWidth();
        // Keep the tiny focused ring, but make the spread end visibly wider.
        // Screen-space guide only: the synchronized 0..100 frost focus stays unchanged.
        float wide = Mth.clamp(Math.min(width,height) * .12f, 14f, 23.5f);
        float radius = Mth.lerp(Mth.lerp(event.getPartialTick(),previousFocus,shownFocus)/100f,3.7f,wide);
        drawRing(event.getGuiGraphics(),width/2,height/2,radius);
    }

    private static void drawRing(GuiGraphics g,int x,int y,float r) {
        // Coverage-based single rim, so the changing radius has no chunky outline
        // and the ring remains readable against both ice mist and dark terrain.
        double outer=(r+.90)*(r+.90), inner=(r-.90)*(r-.90);
        for (int dy=-Mth.ceil(r+1);dy<=Mth.ceil(r+1);dy++) {
            double y2=dy*(double)dy;
            int start=(int)Math.floor(Math.sqrt(Math.max(0,inner-y2)));
            int end=(int)Math.ceil(Math.sqrt(Math.max(0,outer-y2)));
            float top=Mth.clamp(1-(dy+r)/(2f*r),0,1);
            int rgb=(Math.round(Mth.lerp(top,137,214))<<16) |
                (Math.round(Mth.lerp(top,207,247))<<8) | 255;
            for (int dx=start;dx<=end;dx++) {
                double error=Math.abs(Math.sqrt(y2+dx*(double)dx)-r);
                int alpha=(int)Math.round(Math.max(0,1-error/.90)*218);
                if (alpha==0) continue;
                int color=(alpha<<24)|rgb;
                g.fill(x+dx,y+dy,x+dx+1,y+dy+1,color);
                if (dx!=0) g.fill(x-dx,y+dy,x-dx+1,y+dy+1,color);
            }
        }
    }

    @SubscribeEvent public static void holdWallStance(MovementInputUpdateEvent e) {
        var mc=Minecraft.getInstance();
        if (e.getEntity()!=mc.player || !held || !mc.options.keyShift.isDown() ||
                !IceStatus.clientChannelingArc(e.getEntity())) return;
        var input=e.getInput();
        input.leftImpulse=input.forwardImpulse=0;
        input.up=input.down=input.left=input.right=input.jumping=false;
        // Keep sneak state and mouse look live. Releasing either key hands movement back immediately.
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        var mc = Minecraft.getInstance();
        previousFocus = shownFocus;
        shownFocus = IceStatus.advanceFocus(shownFocus, focus);
        if (!held) return;
        boolean ok = mc.screen == null && able(mc);
        if (!ok || !mc.options.keyUse.isDown()) {
            held = false;
            if (mc.getConnection() != null) IceStatus.sendCombat((byte)(ok ? 1 : 3),focus);
        } else if (++ticks % 12 == 0) {
            IceStatus.sendCombat((byte)2,focus);
        }
    }

}