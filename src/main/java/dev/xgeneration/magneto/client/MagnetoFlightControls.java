package dev.xgeneration.magneto.client;

import dev.xgeneration.XGeneration;
import dev.xgeneration.magneto.MagnetoFlightSync;
import dev.xgeneration.magneto.MagnetoGatherOrbSync.Form;
import dev.xgeneration.magneto.MagnetoPreview;
import dev.xgeneration.magneto.MagnetoFlightKinematics;
import dev.xgeneration.magneto.MagnetoPalladiumBoost;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.event.MovementInputUpdateEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import java.util.Set;
import java.util.HashSet;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.power.PowerUtil;
import static dev.xgeneration.magneto.MagnetoFlightSync.*;

/** The first jump is vanilla. Only a genuine second press held for three ticks requests flight. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class MagnetoFlightControls {
    private static final int TAP_WINDOW=9,FIRST_MAX=7,SECOND_HOLD=3,LEASE=5,EXPIRE=28;
    private record View(UUID who,int phase,int rank,long until) {}
    private static final Map<Integer,View> VIEW=new HashMap<>();
    private static ClientLevel level;
    private static LocalPlayer self;
    private static final Set<Player> BOOSTED=new HashSet<>();
    private static Vec3 commanded;
    private static int physicsTick=Integer.MIN_VALUE;
    private static boolean lastJump,tap,second,sending,stopSent,ownSprint,neutralInput;
    private static int ignoreHeld;
    private static int held,window,lastMask=-1,keep,pending;
    private MagnetoFlightControls() {}
    private static void scene(Minecraft mc) {
        if(level!=mc.level){
            for(var p:BOOSTED)MagnetoPalladiumBoost.end(p);
            BOOSTED.clear();level=mc.level;VIEW.clear();
        }
        if(self!=mc.player){
            self=mc.player;ownSprint=false;neutralInput=false;ignoreHeld=0;commanded=null;physicsTick=Integer.MIN_VALUE;sending=stopSent=false;lastMask=-1;keep=pending=0;
            resetGesture(mc.options.keyJump.isDown());
        }
    }
    public static void accept(MagnetoFlightSync.State s) {
        var mc=Minecraft.getInstance();scene(mc);
        if(level==null||!level.dimension().location().equals(s.dim())||s.mode()<0||s.mode()>5||(s.mode()==0?s.rank()!=0:s.rank()<1||s.rank()>3))return;
        if(level.getEntity(s.id())!=null && !level.getEntity(s.id()).getUUID().equals(s.actor()))return;
        if(s.mode()==0){
            var old=VIEW.get(s.id());if(old!=null && old.who().equals(s.actor()))VIEW.remove(s.id());
        }else{
            long now=level.getGameTime();
            VIEW.values().removeIf(v->v.until()<now);
            if(VIEW.size()>=256 && !VIEW.containsKey(s.id())){var it=VIEW.keySet().iterator();it.next();it.remove();}
            VIEW.put(s.id(),new View(s.actor(),s.mode(),s.rank(),now+EXPIRE));
        }
        if(level.getEntity(s.id()) instanceof Player actor)syncBoost(actor);
        if(self!=null && self.getId()==s.id() && self.getUUID().equals(s.actor())){
            pending=0;
            if(s.mode()==0){neutralInput=false;ignoreHeld=0;commanded=null;sending=stopSent=false;lastMask=-1;keep=0;resetGesture(mc.options.keyJump.isDown());}
        }
    }
    private static View sample(Player p){
        if(p==null||level==null||p.level()!=level||!p.isAlive()||p.isRemoved())return null;
        var v=VIEW.get(p.getId());return v!=null&&v.who().equals(p.getUUID())&&v.until()>=level.getGameTime()?v:null;
    }
    public static int mode(Player p){var v=sample(p);return v==null?0:v.phase();}
    public static int rank(Player p){var v=sample(p);return v==null?0:v.rank();}
    public static boolean advanced(Player p){return rank(p)>=2;}
    private static void syncBoost(Player actor){
        if(advanced(actor)&&mode(actor)==5 && !banking(actor) && !(actor==self && (neutralInput || softBlocked(Minecraft.getInstance())))){
            if(MagnetoPalladiumBoost.begin(actor,rank(actor)))BOOSTED.add(actor);
            else if(BOOSTED.remove(actor))MagnetoPalladiumBoost.end(actor);
        }else if(BOOSTED.remove(actor))MagnetoPalladiumBoost.end(actor);
    }

    @SubscribeEvent(priority=EventPriority.LOW)
    public static void flightMotion(MovementInputUpdateEvent e){
        var mc=Minecraft.getInstance();scene(mc);
        if(self==null||e.getEntity()!=self)return;
        int phase=mode(self);
        // While waiting for the server to acknowledge a neutral heartbeat, predict only HOVER, never an input.
        boolean neutral=(neutralInput||softBlocked(mc)||banking(self))&&canNeutral(mc,phase);
        if(neutral){
            if(BOOSTED.contains(self))syncBoost(self);
            phase=MagnetoFlightKinematics.HOVER;
        }
        if(phase<=0||phase==5||self.isCreative()||self.isSpectator()||self.isPassenger()||self.isSleeping()
                ||self.isFallFlying()||self.isInWaterOrBubble()||self.isInLava()||self.onClimbable()
                ||MagnetoPalladiumBoost.active(self)||MagnetoPalladiumBoost.foreignActive(self)){
            commanded=null;return;
        }
        // The server and this one local prediction use the same pre-travel velocity curve.
        // Suppress only vanilla's duplicate acceleration, not Shift, mapped keys, or collision.
        if(physicsTick!=self.tickCount){
            int mask=!neutral&&accessible(mc)?buttons(mc):0;
            commanded=neutral?Vec3.ZERO:MagnetoFlightKinematics.step(commanded==null?self.getDeltaMovement():commanded,
                self.getYRot(),mask,phase,rank(self));
            physicsTick=self.tickCount;
        }
        if(commanded!=null){
            var form=MagnetoGatherOrbClient.form(self);
            if(form==Form.GATHERING||form==Form.BANK_WITH_ORB)
                commanded=phase==MagnetoFlightKinematics.HOVER?Vec3.ZERO:new Vec3(0,Math.min(0,commanded.y),0);
            self.setDeltaMovement(commanded);
        }
        var input=e.getInput();
        input.leftImpulse=0;input.forwardImpulse=0;input.jumping=false;
        if(neutral||(ignoreHeld&SNEAK)!=0)input.shiftKeyDown=false;
    }

    private static boolean softBlocked(Minecraft mc){return mc.screen!=null||!mc.isWindowActive();}
    private static boolean banking(Player p){
        if(p==null)return false;
        var f=MagnetoGatherOrbClient.form(p);
        return f==Form.GATHERING||f==Form.BANK_WITH_ORB;
    }
    private static boolean powered(int phase){return phase==1||phase==2||phase==3||phase==5;}
    private static boolean accessible(Minecraft mc){return !softBlocked(mc)&&!banking(self)&&eligible(mc);}
    private static boolean canNeutral(Minecraft mc,int phase){
        return powered(phase)&&eligible(mc)&&(advanced(self)||banking(self));
    }
    private static boolean eligible(Minecraft mc) {
        if(self==null||level==null||mc.getConnection()==null
                || !self.isAlive()||self.isRemoved()||self.isSpectator()||self.isCreative()||self.isVehicle()
                ||self.isPassenger()||self.isSleeping()||self.isFallFlying()||self.isInWaterOrBubble()
                ||self.isInLava()||self.onClimbable()||!PowerUtil.hasPower(self,MagnetoPreview.POWER_ID))return false;
        return true;
    }
    private static void resetGesture(boolean down){lastJump=down;tap=second=false;held=window=0;}
    private static boolean beginGesture(boolean down) {
        if(window>0)window--;
        if(down&&!lastJump){second=window>0;tap=!second;held=window=0;}
        else if(!down&&lastJump){window=tap&&held<=FIRST_MAX?TAP_WINDOW:0;tap=second=false;held=0;}
        lastJump=down;
        if(down&&(tap||second)&&++held>=(self.onGround()?SECOND_HOLD:1)&&second){resetGesture(true);return true;}
        return false;
    }
    static int buttons(Minecraft mc){
        int down=physicalButtons(mc);
        ignoreHeld&=down;
        return down&~ignoreHeld;
    }
    private static int physicalButtons(Minecraft mc){
        var o=mc.options;
        return (o.keyJump.isDown()?JUMP:0)|(o.keyShift.isDown()?SNEAK:0)
            |(o.keyUp.isDown()?FORWARD:0)|(o.keyDown.isDown()?BACK:0)|(o.keyLeft.isDown()?LEFT:0)
            |(o.keyRight.isDown()?RIGHT:0)|(o.keySprint.isDown()?SPRINT:0);
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e){
        if(e.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();scene(mc);
        boolean jump=mc.options.keyJump.isDown();
        int mode=mode(self);
        if(level!=null){
            // Trackers can receive a snapshot just before the entity spawns.
            for(var entry:VIEW.entrySet())if(entry.getValue().phase()==5 && level.getEntity(entry.getKey()) instanceof Player p)syncBoost(p);
            BOOSTED.removeIf(p->{
                if(mode(p)==5 && advanced(p) && !banking(p) && !(p==self&&(neutralInput||softBlocked(mc))))return false;
                MagnetoPalladiumBoost.end(p);return true;
            });
        }
        // Native input is untouched in propulsion. Bridge its first approved tick: normal magnetic
        // steering deliberately suppresses duplicate vanilla acceleration (and therefore vanilla sprint startup).
        if(self!=null){
            int heldMask=buttons(mc);
            boolean intent=mode==5 && BOOSTED.contains(self) && !neutralInput && !softBlocked(mc)
                    && (heldMask&(SPRINT|FORWARD|BACK|SNEAK))==(SPRINT|FORWARD);
            if(intent && !self.isSprinting()){self.setSprinting(true);ownSprint=true;}
            if(!intent && ownSprint){self.setSprinting(false);ownSprint=false;}
        }
        if((softBlocked(mc)||banking(self))&&canNeutral(mc,mode)){
            if(!neutralInput||++keep>=LEASE){MagnetoFlightSync.neutral();keep=0;}
            neutralInput=true;sending=true;stopSent=false;pending=0;lastMask=-1;
            resetGesture(jump);return;
        }
        if(neutralInput){
            neutralInput=false;keep=0;lastMask=-1;
            // A pre-existing physical action cannot become a new Jump/Shift/sprint merely by closing a menu.
            // Do not write KeyMappings: each input is re-armed by its natural release.
            ignoreHeld=physicalButtons(mc);resetGesture(jump);
            if(accessible(mc)&&powered(mode)){
                MagnetoFlightSync.keys(0);lastMask=0;sending=true;stopSent=false;return;
            }
        }
        if(!accessible(mc)){
            if(!stopSent && (sending||mode>0&&mode!=4) && mc.getConnection()!=null){
                MagnetoFlightSync.stop();stopSent=true;
            }
            sending=false;keep=pending=0;lastMask=-1;resetGesture(jump);return;
        }
        // A server-approved safe landing is not another takeoff request.
        if(mode==4){
            sending=false;lastMask=-1;keep=0;
            if(pending>0){pending--;resetGesture(jump);return;}
            if(beginGesture(jump)){
                // A *new double tap* can re-enter after a bank or interruption; the server alone
                // checks resource and the ORIGINAL level-one deadline, so it cannot reset flight time.
                MagnetoFlightSync.keys(buttons(mc)|BEGIN);
                pending=EXPIRE;stopSent=false;
            }
            return;
        }
        if(mode==0&&pending<=0){
            if(sending){sending=false;lastMask=-1;resetGesture(jump);}
            if(self.getAbilities().mayfly||self.getAbilities().flying||MagnetoPalladiumBoost.foreignActive(self)){resetGesture(jump);return;}
            if(!beginGesture(jump))return;
            int mask=buttons(mc);
            MagnetoFlightSync.keys(mask|BEGIN);lastMask=mask;keep=0;pending=EXPIRE;sending=true;stopSent=false;
            return;
        }
        // While active a single fresh Jump resumes, a release hovers and Shift lowers.
        if(mode==0)pending--;else pending=0;
        int mask=buttons(mc);
        if(mask!=lastMask || ++keep>=LEASE){MagnetoFlightSync.keys(mask);lastMask=mask;keep=0;}
        sending=true;stopSent=false;resetGesture(jump);
    }
}