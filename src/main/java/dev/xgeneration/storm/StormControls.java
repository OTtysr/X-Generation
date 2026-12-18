package dev.xgeneration.storm;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import dev.xgeneration.XGeneration;
import dev.xgeneration.storm.Storm.Weather;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.MovementInputUpdateEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.PalladiumConfig;
import net.threetag.palladium.client.PalladiumKeyMappings;
import net.threetag.palladium.client.screen.AbilityBarRenderer;

@Mod.EventBusSubscriber(modid=XGeneration.ID, value=Dist.CLIENT)
public final class StormControls {
    private static final Weather[] NORMAL_MODES={Weather.FROST,Weather.WIND,Weather.LIGHTNING};
    private static final Weather[] INFUSED_MODES={Weather.LIGHTNING,Weather.INFUSED};
    private static final Set<Integer> INFUSED_PLAYERS=new HashSet<>();
    private static final Set<Integer> DASHING_PLAYERS=new HashSet<>();
    private static final Set<Integer> RECHARGING_PLAYERS=new HashSet<>();
    private static final Set<Integer> ASCENDING_PLAYERS=new HashSet<>();
    private static final int INFUSION_SLOT=1, RECHARGE_SLOT=2, AVATAR_SLOT=3;
    private static final int RECHARGE_ACK_TIMEOUT=16;
    private static ClientLevel chargeLevel;
    private static Player owner;
    private static int energy=100;
    private static boolean infusionLatched, avatarLatched, avatarHeld;
    private static int avatarPulse;
    private static boolean rechargeLatched, rechargeHeld, rechargeAcknowledged, attackLatched, rechargeHintShown;
    private static int rechargeAge, rechargePulse;
    private static Weather current=Weather.FROST;
    private static boolean channeling;
    private static int retry, charge=-1;
    private static final int THUNDER_FULL_AGE=60;
    private static int rightAge=-1, rightPulse;
    private static boolean rightLatched;
    private static volatile EnergyGauge lastEnergyGauge;

    record EnergyGauge(int left,int top,int right,int bottom,int fillTop,int screenWidth) {}

    static EnergyGauge lastEnergyGauge() { return lastEnergyGauge; }

    private static void refreshChargeLevel(Minecraft mc) {
        if (chargeLevel==mc.level) return;
        chargeLevel=mc.level;
        INFUSED_PLAYERS.clear();
        DASHING_PLAYERS.clear();
        RECHARGING_PLAYERS.clear();
        ASCENDING_PLAYERS.clear();
        avatarHeld=false;
        avatarPulse=0;
        rechargeHeld=rechargeAcknowledged=rechargeHintShown=false;
        rechargeAge=rechargePulse=0;
        energy=100;
        lastEnergyGauge=null;
        current=Weather.FROST;
    }

    /** Client-thread snapshot: only the owner uses energy; observers use the action's visual phases. */
    public static void acceptChargeState(int playerId,int points,boolean infused,int modeOrdinal,
                                         boolean dashing,boolean recharging,boolean ascending) {
        Minecraft mc=Minecraft.getInstance();
        refreshChargeLevel(mc);
        if (mc.level==null) return;
        boolean wasInfused=INFUSED_PLAYERS.contains(playerId);
        if (infused) INFUSED_PLAYERS.add(playerId);
        else INFUSED_PLAYERS.remove(playerId);
        if (infused && dashing) DASHING_PLAYERS.add(playerId);
        else DASHING_PLAYERS.remove(playerId);
        if (recharging) RECHARGING_PLAYERS.add(playerId);
        else RECHARGING_PLAYERS.remove(playerId);
        if (ascending) ASCENDING_PLAYERS.add(playerId);
        else ASCENDING_PLAYERS.remove(playerId);
        if (mc.player==null || mc.player.getId()!=playerId) return;

        energy=Math.max(0,Math.min(100,points));
        Weather[] values=Weather.values();
        Weather mode=modeOrdinal>=0 && modeOrdinal<values.length ? values[modeOrdinal] : current;
        if (mode!=current || wasInfused!=infused) {
            current=mode;
            channeling=false;
            retry=0;
            charge=-1;
            rightAge=-1;
            rightPulse=0;
            rightLatched=mc.options.keyUse.isDown();
        }
    }

    public static boolean infused(Player player) {
        return player!=null && player.level()==chargeLevel && INFUSED_PLAYERS.contains(player.getId());
    }

    public static boolean dashing(Player player) {
        return player!=null && player.isAlive() && player.level()==chargeLevel
                && DASHING_PLAYERS.contains(player.getId());
    }

    public static boolean recharging(Player player) {
        return player!=null && player.isAlive() && player.level()==chargeLevel
                && RECHARGING_PLAYERS.contains(player.getId());
    }

    public static boolean ascending(Player player) {
        return player!=null && player.isAlive() && player.level()==chargeLevel
                && ASCENDING_PLAYERS.contains(player.getId());
    }

    /** The cloud and input lock span both approach flight and the actual recharge. */
    public static boolean rechargeAction(Player player) {
        return ascending(player) || recharging(player);
    }

    @SubscribeEvent
    public static void leaveDashTracking(EntityLeaveLevelEvent event) {
        if (event.getLevel()==chargeLevel && event.getEntity() instanceof Player player) {
            INFUSED_PLAYERS.remove(player.getId());
            DASHING_PLAYERS.remove(player.getId());
            RECHARGING_PLAYERS.remove(player.getId());
            ASCENDING_PLAYERS.remove(player.getId());
        }
    }

    private static boolean rechargeKeyDown() {
        return PalladiumKeyMappings.ABILITY_KEYS[RECHARGE_SLOT].isDown();
    }

    private static boolean canAttemptRecharge(Minecraft mc) {
        var p=mc.player;
        return mc.getConnection()!=null && mc.screen==null && mc.isWindowActive()
                && Storm.powered(p) && !StormParalysis.active(p) && energy<100
                && !p.isPassenger() && !p.isVehicle() && !p.isSleeping() && !p.isFallFlying()
                && !p.isInWaterOrBubble() && !p.isInLava() && !dashing(p);
    }

    private static boolean canHoldRecharge(Minecraft mc) {
        // Only the server can assess the route from outside the recharge altitude.
        return canAttemptRecharge(mc) && Storm.inRechargeDimension(mc.player);
    }

    private static boolean rechargeControlsLocked(Minecraft mc) {
        return rechargeAction(mc.player) || rechargeHeld
                || (!rechargeLatched && rechargeKeyDown() && canHoldRecharge(mc));
    }

    private static void suppressRechargeAttacks(Minecraft mc) {
        if (mc.getConnection()!=null && (charge>=0 || channeling)) Storm.send(Storm.CANCEL);
        charge=-1;
        channeling=false;
        retry=0;
        stopRight(mc,Storm.RIGHT_CANCEL);
        attackLatched=mc.options.keyAttack.isDown();
        rightLatched=mc.options.keyUse.isDown();
    }

    /** Input edges only; the server owns progress, lock lifetime and recharge eligibility. */
    private static boolean updateRecharge(Minecraft mc) {
        boolean down=rechargeKeyDown();
        if (!down) {
            rechargeLatched=false;
            rechargeHintShown=false;
        }
        if (rechargeHeld) {
            boolean active=rechargeAction(mc.player);
            boolean ended=rechargeAcknowledged && !active;
            if (active) {
                rechargeAcknowledged=true;
                rechargeAge=0;
            } else rechargeAge++;
            if (!down || !canHoldRecharge(mc) || ended || rechargeAge>=RECHARGE_ACK_TIMEOUT) {
                rechargeHeld=rechargeAcknowledged=false;
                rechargeAge=rechargePulse=0;
                if (!ended && mc.getConnection()!=null) Storm.send(Storm.RECHARGE_RELEASE);
            } else if (++rechargePulse==4) {
                rechargePulse=0;
                Storm.send(Storm.RECHARGE_KEEP);
            }
            suppressRechargeAttacks(mc);
            return true; // No queued attack or right discharge on this release tick.
        }
        if (down && !rechargeLatched) {
            if (canHoldRecharge(mc)) {
                rechargeLatched=true;
                suppressRechargeAttacks(mc);
                rechargeHeld=true;
                rechargeAcknowledged=false;
                rechargeAge=rechargePulse=0;
                Storm.send(Storm.RECHARGE_PRESS);
                return true;
            }
            if (!rechargeHintShown && canAttemptRecharge(mc) && !Storm.inRechargeDimension(mc.player)) {
                rechargeHintShown=true;
                mc.player.displayClientMessage(Component.translatable("hud.xgeneration.storm.recharge_clouds"),true);
            }
        }
        if (rechargeAction(mc.player)) {
            suppressRechargeAttacks(mc);
            return true;
        }
        return false;
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void immobilizeRechargeInput(MovementInputUpdateEvent event) {
        Minecraft mc=Minecraft.getInstance();
        if (event.getEntity()!=mc.player || !rechargeControlsLocked(mc)) return;
        // Entity.move is pinned during flight, so it cannot clear the stale takeoff ground bit.
        if (ascending(mc.player)) event.getEntity().setOnGround(false);
        event.getEntity().setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        var input=event.getInput();
        input.forwardImpulse=input.leftImpulse=0;
        input.up=input.down=input.left=input.right=input.jumping=input.shiftKeyDown=false;
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void blockRechargeInteraction(InputEvent.InteractionKeyMappingTriggered event) {
        if (!event.isAttack() && !event.isUseItem()) return;
        Minecraft mc=Minecraft.getInstance();
        if (!rechargeControlsLocked(mc)
                && !(event.isAttack() && attackLatched && Storm.powered(mc.player))) return;
        event.setCanceled(true);
        event.setSwingHand(false);
    }

    /** A physical press opens one hold. Interruption can never re-arm it before key-up. */
    private static boolean updateAvatar(Minecraft mc,boolean allowed,boolean down,boolean pressed) {
        if (!allowed || !down || mc.getConnection()==null) {
            if (avatarHeld && mc.getConnection()!=null) Storm.send(Storm.AVATAR_RELEASE);
            avatarHeld=false;
            avatarPulse=0;
            return false;
        }
        if (pressed) {
            avatarHeld=true;
            avatarPulse=0;
            Storm.send(Storm.AVATAR);
            return true;
        }
        if (avatarHeld && ++avatarPulse>=4) {
            avatarPulse=0;
            Storm.send(Storm.AVATAR_KEEP);
        }
        return false;
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase!=TickEvent.Phase.END) return;
        Minecraft mc=Minecraft.getInstance();
        refreshChargeLevel(mc);
        boolean infusionDown=PalladiumKeyMappings.ABILITY_KEYS[INFUSION_SLOT].isDown();
        boolean infusionPressed=infusionDown && !infusionLatched;
        infusionLatched=infusionDown;
        boolean avatarDown=PalladiumKeyMappings.ABILITY_KEYS[AVATAR_SLOT].isDown();
        boolean avatarKeyReadable=mc.screen==null && mc.isWindowActive();
        boolean avatarPressed=avatarKeyReadable && avatarDown && !avatarLatched && mc.player==owner;
        // Opening a screen releases every KeyMapping even if its physical key is still held.
        // Re-arm only after an unfocused/menu interruption has returned and the key is truly up.
        avatarLatched=!avatarKeyReadable || avatarDown;
        if (mc.player!=owner) {
            owner=mc.player;
            channeling=false;
            retry=0;
            charge=-1;
            rightAge=-1;
            rightPulse=0;
            rightLatched=mc.options.keyUse.isDown();
            rechargeLatched=rechargeKeyDown();
            rechargeHeld=rechargeAcknowledged=rechargeHintShown=false;
            rechargeAge=rechargePulse=0;
            attackLatched=false;
            avatarHeld=false;
            avatarPulse=0;
        }
        if (mc.level!=null && owner!=null && owner.tickCount%40==0) {
            INFUSED_PLAYERS.removeIf(id -> id!=owner.getId() && mc.level.getEntity(id)==null);
            DASHING_PLAYERS.removeIf(id -> id!=owner.getId() && mc.level.getEntity(id)==null);
            RECHARGING_PLAYERS.removeIf(id -> id!=owner.getId() && mc.level.getEntity(id)==null);
            ASCENDING_PLAYERS.removeIf(id -> id!=owner.getId() && mc.level.getEntity(id)==null);
        }
        if (!mc.options.keyAttack.isDown()) attackLatched=false;
        boolean accessible=mc.screen==null && mc.isWindowActive() && Storm.powered(mc.player)
                && !StormParalysis.active(mc.player);
        // A menu or a simultaneous recharge must close the hold before other tick paths return.
        boolean avatarAllowed=accessible && mc.player!=null && mc.player.isAlive()
                && !dashing(mc.player) && !rechargeControlsLocked(mc);
        boolean avatarStarted=updateAvatar(mc,avatarAllowed,avatarDown,avatarPressed);
        if (updateRecharge(mc) || avatarStarted) return;
        if (retry>0) retry--;
        if (accessible && infusionPressed) {
            Storm.send(Storm.INFUSE);
            return;
        }
        boolean wheel=accessible && PalladiumKeyMappings.ABILITY_KEYS[0].isDown();
        boolean useDown=mc.options.keyUse.isDown();
        if (rightAge>=0) {
            if (!accessible || !rightReady(mc.player)) {
                stopRight(mc,Storm.RIGHT_CANCEL);
            } else if (!useDown || wheel) {
                // The release precedes the mode packet; already released areas keep running.
                stopRight(mc,Storm.RIGHT_RELEASE);
            } else {
                if (rightAge<THUNDER_FULL_AGE) rightAge++;
                // Heartbeats stay independent from the capped visual charge counter.
                if (++rightPulse==4) {
                    rightPulse=0;
                    Storm.send(Storm.RIGHT_KEEP);
                }
            }
        }
        if (!useDown) rightLatched=false;
        if (charge>=0) {
            if (!accessible || wheel || !owner.getMainHandItem().isEmpty() || owner.isUsingItem()) {
                if (mc.getConnection()!=null) Storm.send(Storm.CANCEL);
                charge=-1;
            } else if (!mc.options.keyAttack.isDown()) {
                Storm.send(Storm.RELEASE);
                charge=-1;
            } else if (++charge%4==0) Storm.send(Storm.FIRE);
        }
        if (channeling && (!accessible || wheel || current==Weather.WIND
                || !mc.options.keyAttack.isDown() || !owner.getMainHandItem().isEmpty()
                || owner.isUsingItem() || Storm.aim(owner)==null)) {
            if (mc.getConnection()!=null) {
                boolean normalRelease=accessible && !wheel && current!=Weather.WIND
                        && !mc.options.keyAttack.isDown() && owner.getMainHandItem().isEmpty()
                        && !owner.isUsingItem();
                Storm.send(normalRelease ? Storm.RELEASE : Storm.CANCEL);
            }
            channeling=false;
            retry=0;
        }
        if (!accessible) return;
        if (wheel) mc.setScreen(new Wheel());
        else if (mc.options.keyAttack.isDown() && !attackLatched && charge<0) {
            if (current==Weather.INFUSED) repeatMelee(mc);
            else fire(mc);
        }
    }

    private static void repeatMelee(Minecraft mc) {
        var player=mc.player;
        if (player==null || mc.gameMode==null || dashing(player) || rightAge>=0 || player.isUsingItem()
                || player.getAttackStrengthScale(0)<1f || !(mc.hitResult instanceof EntityHitResult hit)
                || !Storm.valid(player,hit.getEntity())) return;
        // Send the same hit and swing as a normal click, with the vanilla reticle and attack recovery.
        mc.gameMode.attack(player,hit.getEntity());
        player.swing(InteractionHand.MAIN_HAND);
    }

    private static boolean fire(Minecraft mc) {
        if (current==Weather.INFUSED || StormParalysis.active(mc.player)) return false;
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
            channeling=true;
            retry=2;
        }
        return true;
    }

    private static boolean rightReady(Player p) {
        return p!=null && p.getMainHandItem().isEmpty() && p.getOffhandItem().isEmpty()
                && !p.isUsingItem() && !p.isSleeping() && !StormParalysis.active(p);
    }

    private static void stopRight(Minecraft mc,int command) {
        if (rightAge<0) return;
        rightAge=-1;
        rightPulse=0;
        if (mc.getConnection()!=null) Storm.send(command);
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void useWeather(InputEvent.InteractionKeyMappingTriggered event) {
        if (!event.isUseItem() || event.getHand()!=InteractionHand.MAIN_HAND) return;
        Minecraft mc=Minecraft.getInstance();
        if (rightAge>=0) {
            if (!Storm.powered(mc.player) || !rightReady(mc.player)) {
                stopRight(mc,Storm.RIGHT_CANCEL);
                return;
            }
            // Minecraft repeats use while a button is held. Do not let an active
            // weather gesture start another cast or open an interaction mid-aim.
            event.setCanceled(true);
            event.setSwingHand(false);
            return;
        }
        if (rightLatched) return;
        rightLatched=true;
        if (mc.screen!=null || !mc.isWindowActive() || !Storm.powered(mc.player) || !rightReady(mc.player)
                || PalladiumKeyMappings.ABILITY_KEYS[0].isDown()) return;
        // Give all normal close-range block and entity interactions precedence.
        // A clear use click still aims the skill up to 32 blocks on the server.
        if (mc.hitResult instanceof EntityHitResult hit) {
            if (!(hit.getEntity() instanceof net.minecraft.world.entity.monster.Enemy)) return;
        } else if (mc.hitResult instanceof net.minecraft.world.phys.BlockHitResult block
                && block.getType()==HitResult.Type.BLOCK) {
            var state=mc.level.getBlockState(block.getBlockPos());
            if (state.hasBlockEntity() || state.getMenuProvider(mc.level,block.getBlockPos())!=null
                    || !state.isCollisionShapeFullBlock(mc.level,block.getBlockPos())) return;
        }
        rightAge=0;
        rightPulse=0;
        Storm.send(Storm.RIGHT_PRESS);
        event.setCanceled(true);
        event.setSwingHand(false);
    }

    @SubscribeEvent
    public static void attack(InputEvent.InteractionKeyMappingTriggered event) {
        Minecraft mc=Minecraft.getInstance();
        if (!event.isAttack() || !Storm.powered(mc.player) || attackLatched) return;
        if (StormParalysis.active(mc.player)) return; // The status allows ordinary empty-hand punches.
        if (dashing(mc.player) || mc.screen instanceof Wheel || fire(mc)
                || current!=Weather.INFUSED && mc.hitResult instanceof EntityHitResult) {
            event.setCanceled(true);
            event.setSwingHand(false);
        }
    }

    @SubscribeEvent
    public static void hud(RenderGuiOverlayEvent.Post event) {
        if (event.getOverlay()!=VanillaGuiOverlay.HOTBAR.type()) return;
        lastEnergyGauge=null;
        Minecraft mc=Minecraft.getInstance();
        if (mc.screen!=null || mc.options.hideGui || mc.player==null) return;
        if (mc.player.hasEffect(WeatherEffects.ICE.get())) {
            event.getGuiGraphics().blit(new net.minecraft.resources.ResourceLocation("minecraft","textures/misc/powder_snow_outline.png"),
                    0,0,0,0,event.getWindow().getGuiScaledWidth(),event.getWindow().getGuiScaledHeight(),
                    event.getWindow().getGuiScaledWidth(),event.getWindow().getGuiScaledHeight());
        }
        if (!Storm.powered(mc.player)) return;
        var g=event.getGuiGraphics();
        drawEnergy(g,mc.player,event.getWindow().getGuiScaledWidth(),event.getWindow().getGuiScaledHeight());
        if (charge>=0) {
            int cx=event.getWindow().getGuiScaledWidth()/2;
            int cy=event.getWindow().getGuiScaledHeight()/2+16;
            for (int i=0;i<5;i++) {
                int x=cx-29+i*12;
                g.fill(x,cy,x+10,cy+4,i<Storm.blades(charge)?0xff72f1c1:0x990d2132);
            }
            g.fill(cx-29,cy+6,cx-29+58*Math.min(Storm.MAX_CHARGE,charge)/Storm.MAX_CHARGE,cy+7,0xffffffff);
        }
        if (rightAge>=0) {
            int accent=0xff000000|current.rgb;
            int cx=event.getWindow().getGuiScaledWidth()/2;
            int cy=event.getWindow().getGuiScaledHeight()/2+(charge>=0?33:22);
            boolean chargingRight=current==Weather.LIGHTNING || current==Weather.INFUSED;
            var hint=Component.translatable(current.key()
                    +(chargingRight && rightAge==THUNDER_FULL_AGE?".right.ready":".right.hold"));
            g.drawCenteredString(mc.font,hint,cx,cy-9,accent);
            if (chargingRight) {
                g.fill(cx-39,cy+1,cx+39,cy+4,0xba08162a);
                g.fill(cx-38,cy+2,cx-38+76*rightAge/THUNDER_FULL_AGE,cy+3,accent);
            }
        }
    }


    private static void drawEnergy(GuiGraphics g,Player player,int width,int height) {
        var position=PalladiumConfig.Client.ABILITY_BAR_POSITION.get();
        if (position==AbilityBarRenderer.Position.HIDDEN) return;
        boolean top=position==AbilityBarRenderer.Position.TOP_LEFT
                || position==AbilityBarRenderer.Position.TOP_RIGHT;
        // Match Wolverine's narrow rail and inset from the Palladium skill icons.
        int x=width-33, y=top?29:height-137, w=5, h=110;
        int bottom=y+h, fillTop=bottom-(h*energy+99)/100;
        boolean charging=recharging(player), approaching=ascending(player);
        int accent=charging?0xffd6f7ff:approaching?0xff9ddcf8:infused(player)?0xffb8edff:0xff69c7ff;
        g.fill(x-1,y-1,x+w+1,bottom+1,0xd56396c3);
        g.fill(x,y,x+w,bottom,0xd31b2b43);
        if (fillTop<bottom) {
            g.fillGradient(x,fillTop,x+w,bottom,accent,0xff2861ab);
            g.fill(x,fillTop,x+w,fillTop+1,0xffdef4ff);
        }
        var font=Minecraft.getInstance().font;
        String value=energy+"%";
        g.drawString(font,value,x-4-font.width(value),y+1,0xffeefaff,true);
        if(charging || approaching) {
            var label=Component.translatable(approaching ? "hud.xgeneration.storm.recharge_ascending"
                    : "hud.xgeneration.storm.recharging");
            g.drawString(font,label,x-4-font.width(label),y+12,accent,true);
        }
        lastEnergyGauge=new EnergyGauge(x,y,x+w,bottom,fillTop,width);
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
        private int radius;

        private Weather[] modes() {
            return infused(minecraft.player)?INFUSED_MODES:NORMAL_MODES;
        }

        Wheel() { super(Component.translatable("ability.xgeneration.storm.weather")); }
        @Override public boolean isPauseScreen() { return false; }
        @Override protected void init() {
            radius=Math.min(108,Math.min(width,height)/2-20);
        }

        @Override public void tick() {
            if (!minecraft.isWindowActive() || !Storm.powered(minecraft.player)
                    || StormParalysis.active(minecraft.player) || rechargeAction(minecraft.player)) onClose();
        }

        int selected(double x,double y) {
            double dx=x-width/2., dy=y-height/2.;
            if (Math.hypot(dx,dy)<radius*.34) return -1;
            int count=modes().length;
            return Math.floorMod((int)Math.floor(Math.atan2(dx,-dy)/(2*Math.PI/count)+.5),count);
        }

        private boolean confirm() {
            var mouse=minecraft.mouseHandler;
            var window=minecraft.getWindow();
            int i=selected(mouse.xpos()*width/window.getScreenWidth(),mouse.ypos()*height/window.getScreenHeight());
            return commit(i);
        }

        boolean commit(int i) {
            Weather[] choices=modes();
            if (i>=0 && i<choices.length && minecraft.isWindowActive() && Storm.powered(minecraft.player)
                    && !StormParalysis.active(minecraft.player) && !rechargeAction(minecraft.player)) {
                stopRight(minecraft,Storm.RIGHT_RELEASE);
                Storm.send(choices[i].ordinal());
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

        private void arc(GuiGraphics g,int sector,double angle,double inner,double outer,int color) {
            var buf=Tesselator.getInstance().getBuilder();
            buf.begin(VertexFormat.Mode.TRIANGLE_STRIP,DefaultVertexFormat.POSITION_COLOR);
            for (int k=0;k<=20;k++) {
                double a=sector*angle+(k/20.-.5)*(angle-.035);
                for (double r : new double[]{outer,inner}) {
                    buf.vertex(g.pose().last().pose(), (float)(width/2+r*Math.sin(a)),
                            (float)(height/2-r*Math.cos(a)),0).color(color).endVertex();
                }
            }
            BufferUploader.drawWithShader(buf.end());
        }

        @Override public void render(GuiGraphics g,int x,int y,float delta) {
            Weather[] choices=modes();
            double angle=2*Math.PI/choices.length;
            int active=selected(x,y);
            g.fill(0,0,width,height,0x55041021);
            g.flush();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableCull();
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            for (int i=0;i<choices.length;i++) {
                int color=choices[i].rgb;
                int r=radius+(active==i?4:0);
                arc(g,i,angle,radius*.34,r,active==i?0xee000000|color:0xed0b1c33);
                arc(g,i,angle,r-3,r,0xff000000|color);
            }
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
            int cx=width/2,cy=height/2;
            for (int i=0;i<choices.length;i++) {
                int tx=cx+(int)(radius*.67*Math.sin(i*angle));
                int ty=cy-(int)(radius*.67*Math.cos(i*angle));
                var name=Component.translatable(choices[i].key());
                g.drawString(font,name,tx-font.width(name)/2,ty-4,active==i?0xff071322:0xff000000|choices[i].rgb,false);
            }
            Weather focus=active<0?current:choices[active];
            g.drawCenteredString(font,title,cx,cy-11,0xffffffff);
            g.drawCenteredString(font,Component.translatable(focus.key()),cx,cy+3,0xff000000|focus.rgb);
            g.drawCenteredString(font,Component.translatable(active<0?"weather.xgeneration.cancel":focus.key()+".hint"),
                    cx,cy+radius+8,0xffffffff);
        }
    }
}
