package dev.xgeneration.iceman.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.xgeneration.XGeneration;
import dev.xgeneration.client.ShaderCompat;
import dev.xgeneration.iceman.Iceman;
import dev.xgeneration.iceman.IceStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.glfw.GLFW;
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
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class IceCombatClient {
    private static boolean held;
    private static int ticks;
    // A physical Attack press has one meaning. Once claimed, even a rejected
    // or interrupted surge cannot leak into melee/mining until Attack lifts.
    private static boolean attackSeen, attackSuspended, surgeClaimed, surgePending, surgeHeld;
    private static int surgeInputTicks;
    private static final int SURGE_KEEP_TICKS=4;
    // The existing wire format is spread (0=narrow,100=wide), the inverse of solar focus.
    private static final float IDLE_RING=.72f;
    private static float focusTarget=40, focusFrom=40, shownFocus=40;
    private static long focusStartNs, focusChangedNs;
    private static LocalPlayer inputOwner;
    private static ClientLevel inputLevel;
    private record Point(float x,float y) {}
    private record View(LocalPlayer owner,ClientLevel level,Matrix4f worldToClip,Vec3 camera,
                        float partialTick,long ns) {}
    private static View view;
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
        syncOwner(mc);
        if (mc.screen != null || !able(mc)) return;
        if (!held && vanillaInteraction(mc)) return;
        event.setCanceled(true);
        event.setSwingHand(false);
        if (!held) {
            held = true;
            ticks = 0;
            IceStatus.sendCombat((byte)0,focusByte());
        }
    }

    private static boolean surgeWindow(Minecraft mc) {
        return mc.player!=null && mc.level!=null && mc.getConnection()!=null &&
                mc.player.isAlive() && !mc.player.isSpectator() && mc.screen==null &&
                mc.isWindowActive() && !mc.isPaused();
    }

    private static boolean canUseSurge(Minecraft mc) {
        var p=mc.player;
        // Preserve the former native surge's restrictions (held items are OK).
        return surgeWindow(mc) && !mc.options.keyAttack.isUnbound() && mc.options.keyShift.isDown() &&
                Iceman.powered(p) && Iceman.iceForm(p) && Iceman.level(p)>=2 &&
                p.onGround() && !p.getAbilities().flying && !p.isFallFlying() &&
                !p.isPassenger() && !p.isInWater() && !p.isInLava() && !p.isSleeping() &&
                !IceStatus.clientGliding(p);
    }

    private static void syncAttackWindow(Minecraft mc) {
        if (!surgeWindow(mc)) attackSuspended=true;
        else if (attackSuspended) {
            // A key held across a GUI/focus/life transition is not a new press.
            attackSeen=mc.options.keyAttack.isDown();
            attackSuspended=false;
        }
    }

    private static void claimSurge() {
        surgeClaimed=surgePending=true;
        surgeInputTicks=0;
    }

    @SubscribeEvent(priority=EventPriority.LOWEST,receiveCanceled=true)
    public static void surgeAttack(InputEvent.InteractionKeyMappingTriggered event) {
        if (!event.isAttack()) return;
        var mc=Minecraft.getInstance();
        syncOwner(mc);
        syncAttackWindow(mc);
        boolean fresh=!attackSeen;
        attackSeen=true;
        // Respect other role handlers which already claimed this physical press.
        if (!surgeClaimed && !event.isCanceled() && fresh && canUseSurge(mc)) claimSurge();
        if (surgeClaimed) {
            event.setCanceled(true);
            event.setSwingHand(false);
        }
    }

    private static void tickSurgeInput(Minecraft mc) {
        syncAttackWindow(mc);
        boolean attackDown=mc.options.keyAttack.isDown();
        // Minecraft can skip InteractionKeyMappingTriggered during its miss
        // timer. A fresh key edge must still be able to start our own charge,
        // but a previously observed vanilla/other-role hold never converts.
        if (!attackSeen && attackDown && !surgeClaimed && canUseSurge(mc)) claimSurge();
        boolean valid=canUseSurge(mc);
        if (surgePending) {
            if (!attackDown || !valid || ++surgeInputTicks>3) surgePending=false;
            else if (mc.player.isShiftKeyDown()) {
                // ClientTick END follows the vanilla crouch input/movement
                // update, so simultaneous Shift+Attack uses the real stance.
                surgePending=false;
                surgeHeld=true;
                surgeInputTicks=0;
                IceStatus.sendSurgeInput(IceStatus.SURGE_PRESS);
            }
        } else if (surgeHeld) {
            if (!valid || !mc.player.isShiftKeyDown() || !attackDown) {
                surgeHeld=false;
                if (mc.getConnection()!=null) IceStatus.sendSurgeInput(
                        valid && mc.player.isShiftKeyDown() && !attackDown
                                ? IceStatus.SURGE_RELEASE : IceStatus.SURGE_CANCEL);
            } else if (++surgeInputTicks>=SURGE_KEEP_TICKS) {
                surgeInputTicks=0;
                IceStatus.sendSurgeInput(IceStatus.SURGE_KEEP);
            }
        }
        if (!attackDown) surgeClaimed=surgePending=surgeHeld=false;
        attackSeen=attackDown;
    }

    @SubscribeEvent public static void scroll(InputEvent.MouseScrollingEvent event) {
        var mc=Minecraft.getInstance();
        if (!showIceReticle()) return;
        long window=mc.getWindow().getWindow();
        if (!InputConstants.isKeyDown(window,GLFW.GLFW_KEY_LEFT_CONTROL)
                && !InputConstants.isKeyDown(window,GLFW.GLFW_KEY_RIGHT_CONTROL)) return;
        double delta=event.getScrollDelta();
        if (!Double.isFinite(delta) || delta==0) return;
        event.setCanceled(true);
        applyFocusScroll(delta);
    }

    static void applyFocusScroll(double delta) {
        if (!Double.isFinite(delta) || delta==0) return;
        var mc=Minecraft.getInstance();
        syncOwner(mc);
        long now=System.nanoTime();
        updateFocus(now);
        // Same wheel direction and .1 step as Sunspot: up widens, down concentrates.
        int before=focusByte();
        focusTarget=Mth.clamp((float)(focusTarget+delta*10),0f,100f);
        focusFrom=shownFocus;
        focusStartNs=focusChangedNs=now;
        if (held && able(mc) && focusByte()!=before) IceStatus.sendCombat((byte)4,focusByte());
    }

    static void updateFocus(long now) {
        if (focusStartNs==0) return;
        float elapsedMs=(now-focusStartNs)/1_000_000f;
        shownFocus=IceStatus.easeFocus(focusFrom,focusTarget,elapsedMs);
        if (elapsedMs>=95f) focusStartNs=0;
    }

    static int focusByte() { return Math.round(focusTarget); }

    public static float displayedSpread() {
        updateFocus(System.nanoTime());
        return shownFocus;
    }

    static float focusRadius(float spread) { return IceStatus.focusRadius(spread); }

    private static void syncOwner(Minecraft mc) {
        if (inputOwner==mc.player && inputLevel==mc.level) return;
        // Never carry a live gesture to a newly spawned player or world. If
        // the original button is still down, retain only its consume latch.
        attackSeen=mc.options.keyAttack.isDown();
        surgeClaimed&=attackSeen;
        surgePending=surgeHeld=false;
        surgeInputTicks=0;
        attackSuspended=!surgeWindow(mc);
        inputOwner=mc.player;
        inputLevel=mc.level;
        held=false;
        ticks=0;
        view=null;
        shownFocus=focusFrom=focusTarget;
        focusStartNs=focusChangedNs=0;
    }

    private static boolean showIceReticle() {
        var mc=Minecraft.getInstance();
        return mc.player!=null && mc.level!=null && mc.getCameraEntity()==mc.player &&
            mc.player.isAlive() && !mc.player.isSpectator() && mc.screen==null && !mc.options.hideGui &&
            Iceman.iceForm(mc.player) && Iceman.powered(mc.player);
    }

    @SubscribeEvent public static void captureView(RenderLevelStageEvent event) {
        if (event.getStage()!=RenderLevelStageEvent.Stage.AFTER_PARTICLES || ShaderCompat.shadowPass()) return;
        var mc=Minecraft.getInstance();
        if (!showIceReticle() || mc.options.getCameraType().isFirstPerson()) return;
        syncOwner(mc);
        view=new View(mc.player,mc.level,new Matrix4f(event.getProjectionMatrix()).mul(event.getPoseStack().last().pose()),
                event.getCamera().getPosition(),event.getPartialTick(),System.nanoTime());
    }

    @SubscribeEvent public static void replaceCrosshair(RenderGuiOverlayEvent.Pre event) {
        if (event.getOverlay()!=VanillaGuiOverlay.CROSSHAIR.type() || event.isCanceled() || !showIceReticle()) return;
        event.setCanceled(true);
        if (Minecraft.getInstance().options.getCameraType().isFirstPerson())
            drawReticles(event.getGuiGraphics(),event.getWindow().getGuiScaledWidth(),
                    event.getWindow().getGuiScaledHeight(),false);
    }

    @SubscribeEvent public static void ring(RenderGuiOverlayEvent.Post event) {
        if (event.getOverlay()!=VanillaGuiOverlay.HOTBAR.type() || !showIceReticle() ||
                Minecraft.getInstance().options.getCameraType().isFirstPerson()) return;
        drawReticles(event.getGuiGraphics(),event.getWindow().getGuiScaledWidth(),
                event.getWindow().getGuiScaledHeight(),true);
    }

    private static Point crosshairCenter(int width,int height) {
        return new Point((width-15)/2+7.5f,(height-15)/2+7.5f);
    }

    private static Point worldRing(LocalPlayer p,Vec3 direction,int width,int height,long now) {
        View frame=view;
        if (frame==null || frame.owner()!=p || frame.level()!=p.level()
                || now-frame.ns()<0 || now-frame.ns()>120_000_000L) return null;
        Vec3 eye=p.getEyePosition(frame.partialTick());
        double range=IceStatus.focusRange(shownFocus);
        var hit=p.level().clip(new ClipContext(eye,eye.add(direction.scale(range)),
                ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p));
        Vec3 anchor=hit.getType()==HitResult.Type.MISS ? eye.add(direction.scale(range*.55)) : hit.getLocation();
        Vec3 relative=anchor.subtract(frame.camera());
        var clip=frame.worldToClip().transform(new Vector4f((float)relative.x,(float)relative.y,(float)relative.z,1));
        if (!Float.isFinite(clip.w) || clip.w<=.001f) return null;
        float x=(clip.x/clip.w*.5f+.5f)*width, y=(.5f-clip.y/clip.w*.5f)*height;
        return Float.isFinite(x+y) && x>=0 && x<=width && y>=0 && y<=height ? new Point(x,y) : null;
    }

    private static float ringOpacity(LocalPlayer p,long now) {
        if (held && IceStatus.clientSpraying(p)) return 1f;
        if (focusChangedNs==0) return IDLE_RING;
        long elapsed=Math.max(0,now-focusChangedNs);
        if (elapsed<=200_000_000L) return 1f;
        float t=Mth.clamp((elapsed-200_000_000L)/600_000_000f,0f,1f);
        return Mth.lerp(t*t*(3-2*t),1f,IDLE_RING);
    }

    private static void drawReticles(GuiGraphics gui,int width,int height,boolean thirdPerson) {
        var mc=Minecraft.getInstance();
        syncOwner(mc);
        long now=System.nanoTime();
        updateFocus(now);
        // The guide follows only our facing ray; it never locks or attracts the spray to a creature.
        Point center=thirdPerson && view!=null
                ? worldRing(mc.player,mc.player.getViewVector(view.partialTick()),width,height,now) : null;
        if (center==null) center=crosshairCenter(width,height);
        gui.flush();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        try {
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            IceFocusReticles.draw(gui.pose().last().pose(),center.x(),center.y(),focusRadius(shownFocus),
                    ringOpacity(mc.player,now),now);
        } finally {
            RenderSystem.setShaderColor(1f,1f,1f,1f);
            RenderSystem.disableBlend();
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
        syncOwner(mc);
        updateFocus(System.nanoTime());
        tickSurgeInput(mc);
        if (!held) return;
        boolean ok = mc.screen == null && able(mc);
        if (!ok || !mc.options.keyUse.isDown()) {
            held = false;
            if (mc.getConnection() != null) IceStatus.sendCombat((byte)(ok ? 1 : 3),focusByte());
        } else if (++ticks % 12 == 0) {
            IceStatus.sendCombat((byte)2,focusByte());
        }
    }

}