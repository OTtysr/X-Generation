package dev.xgeneration.sunspot;

import dev.xgeneration.XGeneration;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.network.AbilityKeyPressedMessage;
import net.threetag.palladium.power.ability.AbilityReference;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
final class SunspotFlightQa {
    private static final String OUTPUT=System.getProperty("xgeneration.sunspotFlightQa","");
    private static final AbilityReference FORM=new AbilityReference(XGeneration.id("sunspot"),"black_form");
    private static LocalPlayer owner;
    private static net.minecraft.client.CameraType priorView;
    private static float drawnPitch;
    private static boolean cruisePose,boostPose,returnPose,hoverPose,hoverNoCost,normalWithoutTap,boostAfterNewTap;
    private static int hoverEnergy;
    private static float strongestBank;
    private static int straightArms;
    private static boolean blockbenchAngles,blockbenchPivots;
    private static float bobLow=1,bobHigh=-1;
    static void renderedNaturalMotion(net.minecraft.client.player.AbstractClientPlayer p,float bob){
        if(p!=owner || stage!=3)return;
        bobLow=Math.min(bobLow,bob);bobHigh=Math.max(bobHigh,bob);
    }
    static void renderedOrdinaryModel(net.minecraft.client.player.AbstractClientPlayer p,net.minecraft.client.model.PlayerModel<?> model){
        if(p==owner && (stage==62 || stage==63)){
            float arms=model.leftArm.xRot-model.rightArm.xRot;
            float legs=model.rightLeg.xRot-model.leftLeg.xRot;
            if(stage==62 && arms>.23f && legs>.17f && model.body.zRot<-.028f)rightWeightShift=true;
            if(stage==63 && arms<-.23f && legs<-.17f && model.body.zRot>.028f)leftWeightShift=true;
        }
        if(p!=owner || stage!=3)return;
        blockbenchAngles=Math.abs(model.rightArm.xRot-.34631f)<.025f
                && Math.abs(model.leftArm.xRot-.34631f)<.025f
                && Math.abs(model.rightLeg.xRot-.78492f)<.03f
                && Math.abs(model.leftLeg.xRot-.17437f)<.025f
                && Math.abs(model.body.xRot-.08727f)<.02f;
        blockbenchPivots=Math.abs(model.rightLeg.z+2.25f)<.12f && Math.abs(model.leftLeg.z-.75f)<.12f
                && Math.abs(model.rightLeg.y-13f)<.15f && Math.abs(model.leftLeg.y-12.25f)<.15f;
    }
    private static boolean noseClimb,fullBodyFollowsAim,fullBodyFollowsClimbingAim;
    private static boolean rightSidePose,leftSidePose,rightWeightShift,leftWeightShift,rightSettled,leftSettled;
    private static boolean rightCaptured,leftCaptured,settleCaptured;
    private static boolean dashSettled;
    static void renderedSideDash(net.minecraft.client.player.AbstractClientPlayer p,float flash,float roll,float yawError,float pitch){
        if(p!=owner || (stage!=62 && stage!=63))return;
        dashSettled=Math.abs(flash)<.02f && Math.abs(roll)<1f && Math.abs(yawError)<1f && Math.abs(pitch)<4f;
        if(Math.abs(yawError)>1f || pitch>12f)return;
        if(stage==62 && flash>.56f && roll>6f && roll<14f)rightSidePose=true;
        if(stage==63 && flash<-.56f && roll<-6f && roll>-14f)leftSidePose=true;
    }
    static void renderedAimAlignment(net.minecraft.client.player.AbstractClientPlayer p,float dot,float viewPitch){
        if(p!=owner || stage>=99 || dot<.999f)return;
        if(Math.abs(viewPitch)<8f)fullBodyFollowsAim=true;
        if(viewPitch<-16f)fullBodyFollowsClimbingAim=true;
    }
    private static boolean priorPause;
    private static double flightStartY;
    private static volatile net.minecraft.world.entity.animal.IronGolem sprayTarget;
    private static boolean sprayInBoost,sprayHit,flightSprayCaptured,trackingTestTarget;
    private static volatile boolean solarDamageVerified;
    static void renderedFlyingSpray(net.minecraft.client.player.AbstractClientPlayer p){
        if(p==owner && stage==47 && drawnPitch>68)sprayInBoost=true;
    }
    static void renderedStraightArm(net.minecraft.client.player.AbstractClientPlayer p,String arm,float weight,float bend){
        if(p!=owner || stage>=99 || weight<.999f || Math.abs(bend)>.001f)return;
        straightArms|="rightArm".equals(arm)?1:2;
    }
    static void renderedBank(net.minecraft.client.player.AbstractClientPlayer p,float amount){
        if(p==owner && stage<99)strongestBank=Math.max(strongestBank,Math.abs(amount));
    }
    static void renderedPose(net.minecraft.client.player.AbstractClientPlayer p,float pitch){
        if(p==owner && stage<99)drawnPitch=pitch;
    }
    private static void capture(Minecraft mc,String name){
        try(var image=net.minecraft.client.Screenshot.takeScreenshot(mc.getMainRenderTarget())){
            var dir=Path.of(OUTPUT);
            Files.createDirectories(dir);
            image.writeToFile(dir.resolve(name+".png"));
        }catch(Exception error){com.mojang.logging.LogUtils.getLogger().error("Sunspot pose capture",error);}
    }
    private static CompletableFuture<Snapshot> pending;
    private static Vec3 saved,origin;
    private static GameType mode;
    private static float yaw,pitch,base;
    private static int savedEnergy,stage,deadline,phaseTick,measuredDrain;
    private static long measuredTicks;
    private static Snapshot boostStart;
    private static boolean started,initialForm,ctrl,granted,normal,accelerated,spent,release,empty,regen,revoked;
    private record Snapshot(GameType mode,Vec3 pos,float yaw,float pitch,int energy,boolean flying,boolean mayfly,float speed,long gameTick){}
    static boolean driving(LocalPlayer p){return p!=null && p==owner && stage<99 && started;}

    static boolean simulatedControl(LocalPlayer p){return p!=null && p==owner && ctrl;}
    private static void query(Minecraft mc,LocalPlayer p,Function<ServerPlayer,Snapshot> action){
        var server=mc.getSingleplayerServer();
        var id=p.getUUID();
        pending=new CompletableFuture<>();
        var result=pending;
        server.execute(()->{
            var s=server.getPlayerList().getPlayer(id);
            if(s!=null)result.complete(action.apply(s));
        });
    }
    private static Vec3 targetInFlight(ServerPlayer s){
        return s.getEyePosition().add(Vec3.directionFromRotation(0,s.getYRot()).scale(8.5))
                .add(SolarAim.screenRight(s.getYRot()).scale(.85)).add(0,-1.35,0);
    }
    private static Snapshot snapshot(ServerPlayer s){
        var a=s.getAbilities();
        return new Snapshot(s.gameMode.getGameModeForPlayer(),s.position(),s.getYRot(),s.getXRot(),
                SolarFire.energy(s),a.flying,a.mayfly,a.getFlyingSpeed(),s.serverLevel().getGameTime());
    }
    private static void toggle(){new AbilityKeyPressedMessage(FORM,true).send();new AbilityKeyPressedMessage(FORM,false).send();}

    @SubscribeEvent public static void step(TickEvent.ClientTickEvent event){
        if(event.phase!=TickEvent.Phase.END || OUTPUT.isBlank() || stage==99)return;
        var mc=Minecraft.getInstance();
        var p=mc.player;
        var server=mc.getSingleplayerServer();
        if(p==null || mc.screen!=null || server==null ||
                !"X-Generation 16-41 Clean QA".equals(server.getWorldData().getLevelName()))return;
        if(started && p.tickCount>deadline){finish(mc,p);return;}
        switch(stage){
            case 0 -> {
                if(FORM.getEntry(p)==null)return;
                owner=p; initialForm=FORM.getEntry(p).isEnabled();
                priorView=mc.options.getCameraType();
                priorPause=mc.options.pauseOnLostFocus;
                mc.options.pauseOnLostFocus=false;
                mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
                started=true;deadline=p.tickCount+410;
                query(mc,p,s->{
                    Snapshot old=snapshot(s);
                    s.setGameMode(GameType.SURVIVAL);
                    s.getAbilities().flying=false;
                    s.onUpdateAbilities();
                    s.teleportTo(s.serverLevel(),s.getX(),s.getY()+12,s.getZ(),s.getYRot(),s.getXRot());
                    SolarFire.setEnergy(s,60);
                    return old;
                });
                if(!initialForm)toggle();
                stage=1;
            }
            case 1 -> {
                if(!pending.isDone())return;
                var old=pending.join();
                saved=old.pos;mode=old.mode;savedEnergy=old.energy;yaw=old.yaw;pitch=old.pitch;base=old.speed;
                stage=2;
            }
            case 2 -> {
                if(!p.getAbilities().mayfly || !SolarFlight.powered(p) || p.isCreative())return;
                granted=true;
                p.setXRot(0);p.xRotO=0;
                mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_FRONT);
                p.getAbilities().flying=true;
                p.connection.send(new net.minecraft.network.protocol.game.ServerboundPlayerAbilitiesPacket(p.getAbilities()));
                phaseTick=p.tickCount;stage=3;
            }
            case 3 -> {
                if(!p.getAbilities().flying || p.tickCount-phaseTick<20 || drawnPitch>3f)return;
                cruisePose=true;
                capture(mc,"sunspot-cruise");
                mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
                normal=Math.abs(p.getAbilities().getFlyingSpeed()-base)<.001;
                origin=p.position();ctrl=true;mc.options.keyUp.setDown(true);
                mc.options.keyRight.setDown(true);
                phaseTick=p.tickCount;stage=4;
            }
            case 4 -> {
                if(p.tickCount-phaseTick>=2)ctrl=false;
                if(p.tickCount-phaseTick<11 || p.getAbilities().getFlyingSpeed()<base*2f
                        || drawnPitch<34 || drawnPitch>58)return;
                boostPose=true;
                capture(mc,"sunspot-boost");
                accelerated=p.position().distanceToSqr(origin)>.5;
                query(mc,p,SunspotFlightQa::snapshot);
                stage=5;
            }
            case 5 -> {
                if(!pending.isDone())return;
                boostStart=pending.join();
                phaseTick=p.tickCount;stage=50;
            }
            case 50 -> {
                if(p.tickCount-phaseTick<10)return;
                query(mc,p,SunspotFlightQa::snapshot);
                stage=51;
            }
            case 51 -> {
                if(!pending.isDone())return;
                var s=pending.join();
                measuredTicks=s.gameTick-boostStart.gameTick;
                measuredDrain=boostStart.energy-s.energy;
                spent=boostStart.flying && s.flying && boostStart.speed>base*2f && s.speed>base*2f
                        && measuredTicks>=7 && measuredDrain==measuredTicks;
                mc.options.keyRight.setDown(false);
                mc.options.keyUp.setDown(false);
                phaseTick=p.tickCount;stage=40;
            }
            case 40 -> {
                if(p.tickCount-phaseTick<5 || p.getAbilities().getFlyingSpeed()>base+.001)return;
                query(mc,p,SunspotFlightQa::snapshot);
                stage=41;
            }
            case 41 -> {
                if(!pending.isDone() || p.tickCount-phaseTick<14)return;
                hoverEnergy=pending.join().energy;
                hoverPose=drawnPitch<3f;
                query(mc,p,SunspotFlightQa::snapshot);
                stage=42;
            }
            case 42 -> {
                if(!pending.isDone())return;
                var idle=pending.join();
                hoverNoCost=idle.energy==hoverEnergy && Math.abs(idle.speed-base)<.001;
                mc.options.keyUp.setDown(true);
                phaseTick=p.tickCount;stage=43;
            }
            case 43 -> {
                if(p.tickCount-phaseTick<11)return;
                normalWithoutTap=Math.abs(p.getAbilities().getFlyingSpeed()-base)<.001 && drawnPitch<3f && !ctrl;
                query(mc,p,s->{SolarFire.setEnergy(s,70);return snapshot(s);});
                stage=44;
            }
            case 44 -> {
                if(!pending.isDone())return;
                ctrl=true;phaseTick=p.tickCount;stage=45;
            }
            case 45 -> {
                if(p.tickCount-phaseTick>=2)ctrl=false;
                if(p.tickCount-phaseTick<10 || p.getAbilities().getFlyingSpeed()<base*2f || drawnPitch<70)return;
                boostAfterNewTap=true;
                p.setXRot(0);p.xRotO=0;
                query(mc,p,s->{
                    var level=s.serverLevel();
                    var dummy=net.minecraft.world.entity.EntityType.IRON_GOLEM.create(level);
                    if(dummy!=null){
                        Vec3 where=targetInFlight(s);
                        dummy.moveTo(where.x,where.y,where.z,s.getYRot(),0);
                        dummy.setNoAi(true);dummy.setNoGravity(true);dummy.setSilent(true);
                        if(level.addFreshEntity(dummy))sprayTarget=dummy;
                    }
                    return snapshot(s);
                });
                phaseTick=p.tickCount;stage=46;
            }
            case 46 -> {
                if(pending.isDone() && sprayTarget!=null && p.level().getEntity(sprayTarget.getId())!=null){
                    trackingTestTarget=true;
                    mc.options.keyAttack.setDown(true);
                    mc.options.keyUse.setDown(true);
                    phaseTick=p.tickCount;stage=47;
                } else if(p.tickCount-phaseTick>10){
                    ctrl=true;phaseTick=p.tickCount;stage=6;
                }
            }
            case 47 -> {
                sprayHit=solarDamageVerified;
                if(trackingTestTarget && !sprayHit){
                    var sid=p.getUUID();
                    server.execute(()->{
                        var dummy=sprayTarget;
                        var s=server.getPlayerList().getPlayer(sid);
                        if(dummy==null || s==null || !dummy.isAlive())return;
                        var hit=dummy.getLastDamageSource();
                        if(hit!=null && hit.is(net.minecraft.resources.ResourceKey.create(
                                net.minecraft.core.registries.Registries.DAMAGE_TYPE,XGeneration.id("solar_fire")))){
                            solarDamageVerified=true;
                        } else {
                            var where=targetInFlight(s);
                            dummy.teleportTo(where.x,where.y,where.z);
                        }
                    });
                }
                if(sprayInBoost && !flightSprayCaptured){
                    capture(mc,"sunspot-boost-spray");
                    flightSprayCaptured=true;
                }
                if((sprayInBoost && sprayHit) || p.tickCount-phaseTick>14){
                    var completed=sprayTarget;
                    if(completed!=null)server.execute(completed::discard);
                    mc.options.keyAttack.setDown(false);
                    mc.options.keyUse.setDown(false);
                    ctrl=true;phaseTick=p.tickCount;stage=6;
                }
            }
            case 6 -> {
                if(p.tickCount-phaseTick>=2)ctrl=false;
                if(p.tickCount-phaseTick<9 || p.getAbilities().getFlyingSpeed()>base+.001 || drawnPitch>3f)return;
                returnPose=true;
                release=p.getAbilities().flying;
                query(mc,p,s->{SolarFire.setEnergy(s,6);return snapshot(s);});
                phaseTick=p.tickCount;stage=7;
            }
            case 7 -> {
                if(!pending.isDone() || p.tickCount-phaseTick<4)return;
                ctrl=true;
                phaseTick=p.tickCount;
                stage=8;
            }
            case 8 -> {
                if(p.tickCount-phaseTick>=2)ctrl=false;
                if(p.tickCount-phaseTick<12)return;
                query(mc,p,SunspotFlightQa::snapshot);
                stage=9;
            }
            case 9 -> {
                if(!pending.isDone())return;
                var s=pending.join();
                empty=s.energy==0 && s.flying && Math.abs(s.speed-base)<.001;
                if(!empty && p.tickCount-phaseTick<22){stage=8;return;}
                ctrl=false;phaseTick=p.tickCount;stage=10;
            }
            case 10 -> {
                if(p.tickCount-phaseTick<34)return;
                query(mc,p,SunspotFlightQa::snapshot);
                stage=11;
            }
            case 11 -> {
                if(!pending.isDone())return;
                var restored=pending.join();
                regen=restored.energy>0 && Math.abs(restored.speed-base)<.001;
                mc.options.keyUp.setDown(false);
                query(mc,p,s->{SolarFire.setEnergy(s,70);return snapshot(s);});
                phaseTick=p.tickCount;stage=59;
            }
            case 59 -> {
                if(!pending.isDone() || p.tickCount-phaseTick<5)return;
                p.setXRot(-24);p.xRotO=-24;
                flightStartY=p.getY();
                mc.options.keyUp.setDown(true);
                ctrl=true;phaseTick=p.tickCount;stage=60;
            }
            case 60 -> {
                if(p.tickCount-phaseTick>=2)ctrl=false;
                if(p.tickCount-phaseTick<13)return;
                noseClimb=p.getY()>flightStartY+.30 && p.getAbilities().getFlyingSpeed()>.09f;
                p.setXRot(0);p.xRotO=0;
                mc.options.keyUp.setDown(false);
                mc.options.keyRight.setDown(true);
                phaseTick=p.tickCount;stage=62;
            }
            case 62 -> {
                if(rightSidePose && !rightCaptured && !dashSettled){capture(mc,"sunspot-right-strafe");rightCaptured=true;}
                if(p.tickCount-phaseTick<16)return;
                rightSettled=dashSettled && mc.options.keyRight.isDown() && p.getAbilities().getFlyingSpeed()>base*2f;
                if(rightSettled && !settleCaptured){capture(mc,"sunspot-side-settled");settleCaptured=true;}
                mc.options.keyRight.setDown(false);
                mc.options.keyLeft.setDown(true);
                phaseTick=p.tickCount;stage=63;
            }
            case 63 -> {
                if(leftSidePose && !leftCaptured && !dashSettled){capture(mc,"sunspot-left-strafe");leftCaptured=true;}
                if(p.tickCount-phaseTick<16)return;
                leftSettled=dashSettled && mc.options.keyLeft.isDown() && p.getAbilities().getFlyingSpeed()>base*2f;
                mc.options.keyLeft.setDown(false);
                toggle();
                stage=12;
            }
            case 12 -> {
                if(SolarFlight.powered(p) || p.getAbilities().mayfly || p.getAbilities().flying)return;
                revoked=true;
                finish(mc,p);
            }
            default -> {}
        }
    }

    private static void finish(Minecraft mc,LocalPlayer p){
        int ended=stage;
        stage=99;ctrl=false;mc.options.keyUp.setDown(false);
        mc.options.keyRight.setDown(false);
        mc.options.keyUse.setDown(false);
        mc.options.keyAttack.setDown(false);
        var target=sprayTarget;
        if(target!=null && mc.getSingleplayerServer()!=null)mc.getSingleplayerServer().execute(target::discard);
        mc.options.keyLeft.setDown(false);
        if(priorView!=null){mc.options.setCameraType(priorView);mc.options.pauseOnLostFocus=priorPause;}
        if(SolarFlight.powered(p)!=initialForm)toggle();
        if(saved!=null)query(mc,p,s->{
            s.setGameMode(mode);
            s.getAbilities().flying=false;
            s.onUpdateAbilities();
            s.setDeltaMovement(Vec3.ZERO);
            s.teleportTo(s.serverLevel(),saved.x,saved.y,saved.z,yaw,pitch);
            SolarFire.setEnergy(s,savedEnergy);
            return snapshot(s);
        });
        try{
            var dir=Path.of(OUTPUT);
            Files.createDirectories(dir);
            Files.writeString(dir.resolve("qa-result.txt"),"stage="+ended+"\nsurvivalFlight="+granted+
                    "\nordinarySpeed="+normal+"\nboostAfterCtrlReleased="+accelerated+"\nsharedEnergySpent="+spent+"\nboostEnergySpent="+measuredDrain+"\nboostTicksMeasured="+measuredTicks+
                    "\nsecondTapKeepsFlight="+release+"\nzeroEnergyKeepsFlight="+empty+"\nrecovery="+regen+
                    "\nrevokeOnExit="+revoked+"\ncruisePose="+cruisePose+"\nboostPose="+boostPose+"\nreturnPose="+returnPose
                    +"\nhoverReturnsToOrdinaryPose="+hoverPose+"\nhoverFree="+hoverNoCost
                    +"\nmovementAloneIsNormal="+normalWithoutTap+"\nnewTapRestartsBoost="+boostAfterNewTap+"\narcBankCameraDegrees="+strongestBank+"\nbothArmsRenderedStraight="+(straightArms==3)+"\nfireKeepsBoostPose="+sprayInBoost+"\nfireHitsInBoost="+sprayHit+"\nforwardFollowsNose="+noseClimb+"\nblockbenchAngles="+blockbenchAngles+"\nblockbenchPivots="+blockbenchPivots+"\nbodyOnCrosshair="+fullBodyFollowsAim+"\nbodyOnRaisedCrosshair="+fullBodyFollowsClimbingAim+"\nsubtleFlightMotion="+(bobHigh-bobLow>.009f && bobHigh-bobLow<.106f)+"\nrenderedBobSpan="+(bobHigh-bobLow)+"\nrightSidePose="+rightSidePose+"\nleftSidePose="+leftSidePose+"\nrightWeightShift="+rightWeightShift+"\nleftWeightShift="+leftWeightShift+"\nrightSettlesWhileHeld="+rightSettled+"\nleftSettlesWhileHeld="+leftSettled+"\n");
        }catch(Exception ex){com.mojang.logging.LogUtils.getLogger().error("Sunspot flight smoke test",ex);}
    }
}
