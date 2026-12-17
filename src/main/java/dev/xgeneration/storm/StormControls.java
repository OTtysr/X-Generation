package dev.xgeneration.storm;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import dev.xgeneration.XGeneration;
import dev.xgeneration.storm.Storm.Weather;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.client.PalladiumKeyMappings;

@Mod.EventBusSubscriber(modid=XGeneration.ID, value=Dist.CLIENT)
public final class StormControls {
    private static final Weather[] MODES=Weather.values();
    private static Player owner;
    private static Weather current=Weather.FOG;
    private static boolean channeling;
    private static int retry, charge=-1;

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase!=TickEvent.Phase.END) return;
        Minecraft mc=Minecraft.getInstance();
        if (mc.player!=owner) {
            owner=mc.player;
            channeling=false;
            if (owner==null) current=Weather.FOG;
            else if (Storm.powered(owner)) Storm.send(current.ordinal());
            retry=0;
            charge=-1;
        }
        if (retry>0) retry--;
        boolean accessible=mc.screen==null && mc.isWindowActive() && Storm.powered(mc.player);
        boolean wheel=accessible && PalladiumKeyMappings.ABILITY_KEYS[0].isDown();
        if (charge>=0) {
            if (!accessible || wheel || !owner.getMainHandItem().isEmpty() || owner.isUsingItem()) {
                if (mc.getConnection()!=null) Storm.send(Storm.CANCEL);
                charge=-1;
            } else if (!mc.options.keyAttack.isDown()) {
                Storm.send(Storm.RELEASE);
                charge=-1;
            } else if (++charge%4==0) Storm.send(Storm.FIRE);
        }
        if (channeling && (!accessible || wheel || current!=Weather.LIGHTNING
                || !mc.options.keyAttack.isDown() || !owner.getMainHandItem().isEmpty()
                || owner.isUsingItem() || Storm.aim(owner)==null)) {
            if (mc.getConnection()!=null) Storm.send(Storm.CANCEL);
            channeling=false;
            retry=0;
        }
        if (!accessible) return;
        if (wheel) mc.setScreen(new Wheel());
        else if (mc.options.keyAttack.isDown() && charge<0) fire(mc);
    }

    private static boolean fire(Minecraft mc) {
        if (charge>=0) return true;
        if (!mc.player.getMainHandItem().isEmpty() || mc.player.isUsingItem() || (Storm.aim(mc.player)==null
                && (current!=Weather.WIND || mc.hitResult instanceof net.minecraft.world.phys.BlockHitResult block
                    && block.getType()==net.minecraft.world.phys.HitResult.Type.BLOCK)))
            return false;
        if (current==Weather.WIND) {
            Storm.send(Storm.FIRE);
            charge=0;
        } else if (retry==0) {
            Storm.send(Storm.FIRE);
            channeling=current==Weather.LIGHTNING;
            retry=2;
        }
        return true;
    }

    @SubscribeEvent
    public static void attack(InputEvent.InteractionKeyMappingTriggered event) {
        Minecraft mc=Minecraft.getInstance();
        if (!event.isAttack() || !Storm.powered(mc.player)) return;
        if (mc.screen instanceof Wheel || fire(mc) || mc.hitResult instanceof EntityHitResult) {
            event.setCanceled(true);
            event.setSwingHand(false);
        }
    }

    @SubscribeEvent
    public static void hud(RenderGuiOverlayEvent.Post event) {
        if (event.getOverlay()!=VanillaGuiOverlay.HOTBAR.type()) return;
        Minecraft mc=Minecraft.getInstance();
        if (mc.screen!=null || mc.options.hideGui || mc.player==null) return;
        if (mc.player.hasEffect(WeatherEffects.ICE.get())) {
            event.getGuiGraphics().blit(new net.minecraft.resources.ResourceLocation("minecraft","textures/misc/powder_snow_outline.png"),
                    0,0,0,0,event.getWindow().getGuiScaledWidth(),event.getWindow().getGuiScaledHeight(),
                    event.getWindow().getGuiScaledWidth(),event.getWindow().getGuiScaledHeight());
        }
        if (!Storm.powered(mc.player)) return;
        var g=event.getGuiGraphics();
        int y=event.getWindow().getGuiScaledHeight()-46;
        if (charge>=0) {
            int cx=event.getWindow().getGuiScaledWidth()/2;
            int cy=event.getWindow().getGuiScaledHeight()/2+16;
            for (int i=0;i<5;i++) {
                int x=cx-29+i*12;
                g.fill(x,cy,x+10,cy+4,i<Storm.blades(charge)?0xff72f1c1:0x990d2132);
            }
            g.fill(cx-29,cy+6,cx-29+58*Math.min(Storm.MAX_CHARGE,charge)/Storm.MAX_CHARGE,cy+7,0xffffffff);
        }
        var name=Component.translatable(current.key());
        g.fill(6,y-4,20+mc.font.width(name),y+12,0xbb08162a);
        g.fill(6,y-4,9,y+12,0xff000000|current.rgb);
        g.drawString(mc.font,name,14,y,0xff000000|current.rgb);
    }

    @SubscribeEvent
    public static void fog(net.minecraftforge.client.event.ViewportEvent.RenderFog event) {
        var p=Minecraft.getInstance().player;
        if (p==null) return;
        var effect=p.getEffect(WeatherEffects.FOG.get());
        if (effect==null) return;
        float end=WeatherEffects.radius(effect,event.getFarPlaneDistance(),(float)event.getPartialTick());
        event.setFogShape(com.mojang.blaze3d.shaders.FogShape.SPHERE);
        event.setNearPlaneDistance(Math.min(event.getNearPlaneDistance(),end*.55f));
        event.setFarPlaneDistance(end);
        event.setCanceled(true);
    }

    @SubscribeEvent
    public static void shell(net.minecraftforge.client.event.RenderLivingEvent.Post<?,?> event) {
        var e=event.getEntity();
        if (!e.hasEffect(WeatherEffects.ICE.get()) || e.isInvisible()) return;
        var pose=event.getPoseStack();
        float width=e.getBbWidth()+.28f, height=e.getBbHeight()+.12f;
        pose.pushPose();
        pose.translate(-width/2,0,-width/2);
        pose.scale(width,height,width);
        Minecraft.getInstance().getBlockRenderer().renderSingleBlock(
                net.minecraft.world.level.block.Blocks.ICE.defaultBlockState(),pose,event.getMultiBufferSource(),
                event.getPackedLight(),net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY);
        pose.popPose();
    }

    static final class Wheel extends Screen {
        private static final double ARC=2*Math.PI/MODES.length;
        private int radius;

        Wheel() { super(Component.translatable("ability.xgeneration.storm.weather")); }
        @Override public boolean isPauseScreen() { return false; }
        @Override protected void init() {
            radius=Math.min(108,Math.min(width,height)/2-20);
        }

        @Override public void tick() {
            if (!minecraft.isWindowActive() || !Storm.powered(minecraft.player)) onClose();
        }

        int selected(double x,double y) {
            double dx=x-width/2., dy=y-height/2.;
            if (Math.hypot(dx,dy)<radius*.34) return -1;
            return Math.floorMod((int)Math.floor(Math.atan2(dx,-dy)/ARC+.5),MODES.length);
        }

        private boolean confirm() {
            var mouse=minecraft.mouseHandler;
            var window=minecraft.getWindow();
            int i=selected(mouse.xpos()*width/window.getScreenWidth(),mouse.ypos()*height/window.getScreenHeight());
            return commit(i);
        }

        boolean commit(int i) {
            if (i>=0 && minecraft.isWindowActive() && Storm.powered(minecraft.player)) {
                current=MODES[i];
                Storm.send(i);
            }
            onClose();
            return true;
        }

        @Override public boolean keyReleased(int key,int scan,int mods) {
            if (PalladiumKeyMappings.ABILITY_KEYS[0].matches(key,scan)) return confirm();
            return super.keyReleased(key,scan,mods);
        }
        @Override public boolean mouseReleased(double x,double y,int button) {
            if (PalladiumKeyMappings.ABILITY_KEYS[0].matchesMouse(button)) return confirm();
            return super.mouseReleased(x,y,button);
        }

        private void arc(GuiGraphics g,int sector,double inner,double outer,int color) {
            var buf=Tesselator.getInstance().getBuilder();
            buf.begin(VertexFormat.Mode.TRIANGLE_STRIP,DefaultVertexFormat.POSITION_COLOR);
            for (int k=0;k<=20;k++) {
                double a=sector*ARC+(k/20.-.5)*(ARC-.035);
                for (double r : new double[]{outer,inner}) {
                    buf.vertex(g.pose().last().pose(), (float)(width/2+r*Math.sin(a)),
                            (float)(height/2-r*Math.cos(a)),0).color(color).endVertex();
                }
            }
            BufferUploader.drawWithShader(buf.end());
        }

        @Override public void render(GuiGraphics g,int x,int y,float delta) {
            int active=selected(x,y);
            g.fill(0,0,width,height,0x55041021);
            g.flush();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableCull();
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            for (int i=0;i<MODES.length;i++) {
                int color=MODES[i].rgb;
                int r=radius+(active==i?4:0);
                arc(g,i,radius*.34,r,active==i?0xee000000|color:0xed0b1c33);
                arc(g,i,r-3,r,0xff000000|color);
            }
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
            int cx=width/2,cy=height/2;
            for (int i=0;i<MODES.length;i++) {
                int tx=cx+(int)(radius*.67*Math.sin(i*ARC));
                int ty=cy-(int)(radius*.67*Math.cos(i*ARC));
                var name=Component.translatable(MODES[i].key());
                g.drawString(font,name,tx-font.width(name)/2,ty-4,active==i?0xff071322:0xff000000|MODES[i].rgb,false);
            }
            Weather focus=active<0?current:MODES[active];
            g.drawCenteredString(font,title,cx,cy-11,0xffffffff);
            g.drawCenteredString(font,Component.translatable(focus.key()),cx,cy+3,0xff000000|focus.rgb);
            g.drawCenteredString(font,Component.translatable(active<0?"weather.xgeneration.cancel":focus.key()+".hint"),
                    cx,cy+radius+8,0xffffffff);
        }
    }
}
