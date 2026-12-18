package dev.xgeneration.storm;

import dev.xgeneration.XGeneration;
import dev.xgeneration.genetics.XGene;
import dev.xgeneration.genetics.GeneSurvey;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.power.SuperpowerUtil;

@Mod.EventBusSubscriber(modid=XGeneration.ID)
public final class StormSmoke {
    private static final boolean ON=Boolean.getBoolean("xgeneration.stormQA");
    private static final boolean SKY_ONLY=Boolean.getBoolean("xgeneration.stormOvercastQA");
    private static final boolean BLIZZARD_ONLY=Boolean.getBoolean("xgeneration.stormBlizzardFrostbiteQA");
    private static final boolean NATIVE_CLOUD_ONLY=Boolean.getBoolean("xgeneration.stormNativeCloudOnly");
    private static final boolean THUNDER_ONLY=NATIVE_CLOUD_ONLY || Boolean.getBoolean("xgeneration.stormThunderInfusionQA");
    private static final Husk[] thunderTargets=new Husk[3];
    private static Husk thunderCollision,thunderBehind;
    private static float thunderHp;
    private static double thunderBefore,thunderLaunchEnergy;
    private static int thunderParalysisTicks;
    private static Husk thunderHoldTarget;
    private static volatile int thunderHoldTargetId=-1;
    private static volatile boolean thunderHoldInputSampled;
    private static double thunderHoldStartingEnergy,thunderHoldReleasedEnergy;
    private static float thunderHoldReleasedHealth;
    private static volatile boolean thunderAuraSeen,thunderAuraCleared;
    private static volatile boolean dashPoseChargeSampled,dashPoseInCharge,dashPoseRendered,dashPoseRestored;
    private static volatile float dashPoseLean;
    private static Husk infusionMeleePrimary,infusionMeleeSecond,infusionSkyTarget,infusionLanceTarget;
    private static float infusionSkyPreReleaseHp,infusionSkyEarlyDamage;
    private static boolean infusionSkyAimedFrozen,infusionSkyEarlyShattered;
    private static volatile int infusionFxSeen,infusionFxPictures;
    private static volatile int infusionSharedSegments;
    private static final int PICTURE_MELEE=1,PICTURE_CHAIN=2,PICTURE_DASH_WAKE=4,PICTURE_DASH_IMPACT=8,
            PICTURE_SKY_CHARGE=16,PICTURE_SKY_STRIKE=32,PICTURE_AURA=64,PICTURE_LANCE=128;
    private static final java.util.ArrayList<Integer> frostLeftHits=new java.util.ArrayList<>();
    private static final java.util.ArrayList<Integer> frostRightHits=new java.util.ArrayList<>();
    private static Husk frostNear, frostWide, frostOutside, frostLeft, frostLate, frostReleased, frostRecast;
    private static float frostLeftHp=220, frostRightHp=220;
    private static double frostNormalSpeed;
    private static boolean frostUsedFreeze, frostUsedVanillaSlowness;
    private static boolean launched;
    private static volatile boolean done;
    private static volatile boolean auraSeen, auraStopped;
    private static volatile int ticks;
    private static volatile boolean pressed, opened, selected;
    private static float hp;
    private static final Husk[] chain=new Husk[7];
    private static Husk target,side,chilled;
    private static volatile boolean seen;
    private static int fails;
    private static volatile int beamSamples, beamGaps;
    private static volatile boolean stopped;
    private static volatile int castObservations;
    private static volatile boolean castAssets;
    private static volatile int leftCastObservations;
    private static volatile boolean bothArmsRightCast;
    private static volatile int overcastObserved;
    private static double clearSky=-1, clearCloud=-1, rainSky=-1;
    private static int overcastScreens;

    private static boolean leftScreenshot, thunderScreenshot;
    private static final double RECHARGE_QA_HEIGHT=182;
    private static final int RECHARGE_QA_RELEASE=667;
    private static final double RECHARGE_QA_ASCENT_Y=105;
    private static final BlockPos RECHARGE_QA_TAKEOFF_BLOCK=new BlockPos(118,104,0);
    private static net.minecraft.world.level.block.state.BlockState rechargePlatformPrevious;
    private static boolean ascentGroundedBeforePress;
    private static final int RECHARGE_QA_CANCEL_PRESS=918,RECHARGE_QA_CANCEL_RELEASE=930;
    private static final int RECHARGE_QA_ASCENT_PRESS=948,RECHARGE_QA_ASCENT_RELEASE=1034;
    private static double ascentCancelEnergy,ascentCancelPeak,ascentBefore;
    private static Vec3 ascentCancelReleasePos;
    private static long ascentCancelSyncTick;
    private static boolean ascentCancelStayedPut=true;
    private static long ascentCancelPreviousRelease,ascentPreviousRelease,ascentStarted=-1;
    private static boolean ascentCancelTravel,ascentTravelSeen,ascentStillTravelingAfterWarmup;
    private static boolean ascentArrived,ascentGainOnlyAtBand=true;
    private static volatile boolean ascentCloudBeforeBand,ascentEarlyStrike,ascentStrikeSeen,ascentClientReachedBand;
    private static final int RECHARGE_QA_MIN_COLUMNS=21,RECHARGE_QA_MIN_ARCS=60,RECHARGE_QA_MIN_SEGMENTS=1500;
    private static Husk rechargeTarget;
    private static Vec3 rechargeAnchor;
    private static double rechargeBefore,rechargeReleased,rechargeIdleStart,rechargeAfterHit,rechargeKeyBefore;
    private static float rechargeHp;
    private static volatile boolean rechargeFrame,rechargePoseReleased;
    private static volatile boolean rechargeBothPalmsRaised,rechargeBoltsHitBothPalms,rechargeGaugeFillsUp;
    private static volatile boolean rechargeCloudLit,rechargeCloudBeforeLightning,rechargeCloudSourced,rechargeLightningFromCloudBase;
    private static final int RECHARGE_QA_REUSE_PLACE=1066,RECHARGE_QA_REUSE_PRESS=1080,RECHARGE_QA_REUSE_RELEASE=1126;
    private static final int RECHARGE_QA_PULL_PLACE=1140,RECHARGE_QA_PULL_PRESS=1154,RECHARGE_QA_PULL_RELEASE=1200;
    private static volatile Vec3 rechargeReuseSpot,rechargePullSpot;
    private static volatile boolean rechargeReusedNative,rechargeReusedStrike,rechargePulledNative,rechargePulledStrike;
    private static volatile boolean rechargeReuseInitiallyCovered,rechargePullInitiallyClear,rechargePulledCloudRetained;
    private static volatile boolean rechargeDenseLightning;
    private static volatile String rechargeDensityPeak="no rendered density sample";
    private static volatile String rechargePoseTail="no client sample";
    private static long rechargeKeyServerBeforeRelease;
    private static final String[] LEFT_CAST_CLIPS={"storm_cast_left_start","storm_cast_left_hold",
            "storm_cast_left_release","storm_cast_left_pulse"};

    private static final String[] CAST_CLIPS={"storm_cast_start","storm_cast_hold","storm_cast_release"};
    private static void check(String key,boolean ok){
        System.out.println("STORM_QA "+key+"="+(ok?"PASS":"FAIL"));
        if(!ok)fails++;
    }
    @Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
    public static class Client {
        private static net.minecraft.world.entity.decoration.ArmorStand dashCamera;
        private static int rechargeGaugeFirstFillTop=-1;
        private static boolean rechargeCloudScreenshot,rechargeAscentScreenshot,rechargeReuseScreenshot,rechargeRetainedScreenshot;
        private static int rechargeReuseInitialCount=-1,rechargePullCountAtStrike=-1;
        private static int rechargeCloudFixtureResetTick=-1;
        private static com.mojang.blaze3d.platform.NativeImage rechargePeakImage;
        private static int rechargePeakScore,rechargeBestMeasuredScore;
        private static String rechargePeakTrace;
        private static long rechargeFirstCloudTick=Long.MAX_VALUE;
        private static StormRechargeCloud.Source firstSource;
        private static double initialApproach;
        private static final boolean CAPTURE_RECHARGE=Boolean.getBoolean("xgeneration.captureRecharge");
        private static int capturedTick=-1;
        private static StormInfusionFx.Cue ascentOldCue;

        @SubscribeEvent
        public static void dashPreviewCamera(net.minecraftforge.client.event.ViewportEvent.ComputeCameraAngles e) {
            int t=ticks;
            if (!ON || !THUNDER_ONLY || t<115 || t>=175) return;
            var mc=Minecraft.getInstance();
            var player=mc.player;
            if (player==null || mc.level==null || mc.options.getCameraType().isFirstPerson()) return;
            if (dashCamera==null || dashCamera.level()!=mc.level)
                dashCamera=new net.minecraft.world.entity.decoration.ArmorStand(mc.level,0,0,0);
            Vec3 center=player.getPosition((float)e.getPartialTick()).add(0,1.03,0);
            Vec3 view=center.add(-3.05,1.05,2.55);
            Vec3 direction=center.subtract(view);
            float yaw=(float)Math.toDegrees(Math.atan2(-direction.x,direction.z));
            float pitch=(float)-Math.toDegrees(Math.atan2(direction.y,direction.horizontalDistance()));
            dashCamera.moveTo(view.x,view.y-dashCamera.getEyeHeight(),view.z,yaw,pitch);
            // Camera-only orbit. Never turn or teleport the actual client player for a screenshot.
            e.getCamera().setup(mc.level,dashCamera,false,false,1f);
            e.setYaw(yaw);
            e.setPitch(pitch);
            e.setRoll(0);
        }

        @SubscribeEvent
        public static void dashPreviewFrame(TickEvent.RenderTickEvent e) {
            int t=ticks;
            if (!ON || !THUNDER_ONLY || e.phase!=TickEvent.Phase.END || t<117 || t>=175) return;
            var mc=Minecraft.getInstance();
            var player=mc.player;
            if (player==null || mc.screen!=null || mc.options.getCameraType().isFirstPerson()) return;
            boolean dashing=StormControls.dashing(player);
            boolean applied=StormDashPose.rendered(player);
            float weight=StormDashPose.weight(player,e.renderTickTime);
            if (t<128) {
                dashPoseChargeSampled=true;
                dashPoseInCharge|=dashing || applied || weight>.04f;
            } else if (t<145 && dashing && applied && weight>.55f) {
                float lean=StormDashPose.lastLean(player);
                if (!dashPoseRendered && lean>35f) {
                    dashPoseLean=lean;
                    takeDashFrame(mc,"active");
                    dashPoseRendered=true;
                }
            } else if (t>=151 && !dashing && !applied && weight<.04f && dashPoseRendered && !dashPoseRestored) {
                takeDashFrame(mc,"recovered");
                dashPoseRestored=true;
            }
        }

        // Deliberate orbit for visual QA only; the real player and the game-owned hit path stay untouched.
        @SubscribeEvent
        public static void infusionPreviewCamera(net.minecraftforge.client.event.ViewportEvent.ComputeCameraAngles e) {
            int t=ticks;
            if (!ON || !THUNDER_ONLY || (t<408 || t>=600) && (t<81 || t>=90)) return;
            var mc=Minecraft.getInstance();
            if (mc.player==null || mc.level==null) return;
            if (dashCamera==null || dashCamera.level()!=mc.level)
                dashCamera=new net.minecraft.world.entity.decoration.ArmorStand(mc.level,0,0,0);
            Vec3 center,view;
            if (t<90) {
                center=new Vec3(.5,-58.75,.5);
                view=center.add(-3.4,1.15,3.4);
            } else if (t<433) {
                center=new Vec3(68.5,-58.9,1.65);
                view=center.add(-3.45,1.05,2.2);
            } else if (t<452) {
                center=new Vec3(69.55,-58.9,2.35);
                view=center.add(-4.0,1.65,3.8);
            } else if (t<565) {
                center=new Vec3(84.5,t<519?-58.25:-53.1,10.0);
                view=center.add(t<519?-10.3:-13.9,t<519?5.0:4.8,t<519?-8.1:-11.5);
            } else {
                center=new Vec3(102.5,-58.8,5.0);
                view=center.add(-8.3,2.7,-3.2);
            }
            Vec3 direction=center.subtract(view);
            float yaw=(float)Math.toDegrees(Math.atan2(-direction.x,direction.z));
            float pitch=(float)-Math.toDegrees(Math.atan2(direction.y,direction.horizontalDistance()));
            dashCamera.moveTo(view.x,view.y-dashCamera.getEyeHeight(),view.z,yaw,pitch);
            e.getCamera().setup(mc.level,dashCamera,false,false,1f);
            e.setYaw(yaw);
            e.setPitch(pitch);
            e.setRoll(0);
        }

        @SubscribeEvent
        public static void infusionFxFrames(TickEvent.RenderTickEvent e) {
            if (!ON || !THUNDER_ONLY || e.phase!=TickEvent.Phase.END) return;
            var mc=Minecraft.getInstance();
            int t=ticks;
            if (mc.player==null || mc.level==null || mc.screen!=null || t<75) return;
            for (StormInfusionFx.Kind kind:StormInfusionFx.Kind.values()) {
                if (StormInfusionFx.lastClientCue(kind)!=null) infusionFxSeen|=1<<kind.ordinal();
            }
            if (t>=82 && t<89) infusionFrame(mc,StormInfusionFx.Kind.AURA_ON,PICTURE_AURA,
                    "aura",.5,1.5);
            if (t>=134 && t<144) infusionFrame(mc,StormInfusionFx.Kind.DASH_STEP,PICTURE_DASH_WAKE,
                    "dash-wake",20.5,1.5);
            if (t>=137 && t<153) infusionFrame(mc,StormInfusionFx.Kind.DASH_HIT,PICTURE_DASH_IMPACT,
                    "dash-impact",20.5,1.5);
            if (t>=422 && t<431) infusionFrame(mc,StormInfusionFx.Kind.MELEE,PICTURE_MELEE,
                    "melee",68.5,1.75);
            if (t>=444 && t<452) infusionFrame(mc,StormInfusionFx.Kind.CHAIN,PICTURE_CHAIN,
                    "chain",68.5,3.75);
            if (t>=503 && t<518) infusionFrame(mc,StormInfusionFx.Kind.SKY_CHARGE,PICTURE_SKY_CHARGE,
                    "sky-charge",84.5,4.0);
            if (t>=521 && t<564) infusionFrame(mc,StormInfusionFx.Kind.SKY_STRIKE,PICTURE_SKY_STRIKE,
                    "sky-strike",84.5,4.0);
            if (t>=579 && t<596) infusionFrame(mc,StormInfusionFx.Kind.THUNDER_LANCE,PICTURE_LANCE,
                    "lance",102.5,1.5);
        }

        private static void infusionFrame(Minecraft mc,StormInfusionFx.Kind kind,int mask,
                                          String phase,double x,double radius) {
            if ((infusionFxPictures&mask)!=0) return;
            var cue=StormInfusionFx.lastClientCue(kind);
            if (cue==null || Math.abs(cue.a().x-x)>radius) return;
            int drawn=StormInfusionVisuals.lastSegments();
            if (drawn<=0) return; // Require that the world-stage batch actually drew geometry.
            try(var img=net.minecraft.client.Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
                img.writeToFile(new java.io.File(mc.gameDirectory,"storm-infusion-fx-"+phase+".png"));
            } catch(java.io.IOException ex) { throw new IllegalStateException(ex); }
            infusionSharedSegments=Math.max(infusionSharedSegments,drawn);
            infusionFxPictures|=mask;
            System.out.println("STORM_INFUSION_FX_FRAME "+phase+" tick="+ticks+" sharedSegments="+drawn);
        }

        @SubscribeEvent
        public static void rechargePreviewCamera(net.minecraftforge.client.event.ViewportEvent.ComputeCameraAngles e) {
            int t=ticks;
            if(!ON || !THUNDER_ONLY) return;
            var mc=Minecraft.getInstance();
            if(mc.player==null || mc.level==null) return;
            double y=mc.player.getY();
            boolean ascending=t>=RECHARGE_QA_ASCENT_PRESS && t<RECHARGE_QA_ASCENT_RELEASE
                    && y>=159 && y<179 && StormControls.ascending(mc.player);
            boolean stationary=(t>=621 && t<(CAPTURE_RECHARGE?694:674)
                    || t>=RECHARGE_QA_REUSE_PRESS && t<RECHARGE_QA_REUSE_RELEASE
                    || t>=RECHARGE_QA_PULL_PRESS && t<=RECHARGE_QA_PULL_RELEASE+29) && y>=180 && y<=184;
            if(!ascending && !stationary) return;
            if(dashCamera==null || dashCamera.level()!=mc.level)
                dashCamera=new net.minecraft.world.entity.decoration.ArmorStand(mc.level,0,0,0);
            double cloudGap=Storm.RECHARGE_CLOUD_HEIGHT-y;
            Vec3 center=mc.player.getPosition((float)e.getPartialTick()).add(0,ascending?cloudGap*.55:5.9,0);
            Vec3 view=center.add(-2.5,-1.9,ascending?Math.max(20,cloudGap+3):19);
            Vec3 direction=center.subtract(view);
            float yaw=(float)Math.toDegrees(Math.atan2(-direction.x,direction.z));
            float pitch=(float)-Math.toDegrees(Math.atan2(direction.y,direction.horizontalDistance()));
            dashCamera.moveTo(view.x,view.y-dashCamera.getEyeHeight(),view.z,yaw,pitch);
            e.getCamera().setup(mc.level,dashCamera,false,false,1f);
            e.setYaw(yaw);
            e.setPitch(pitch);
            e.setRoll(0);
        }

        @SubscribeEvent
        public static void rechargePreviewFrame(TickEvent.RenderTickEvent e) {
            int t=ticks;
            if(ON && THUNDER_ONLY && CAPTURE_RECHARGE && e.phase==TickEvent.Phase.END && capturedTick!=t
                    && ((t>=621 && t<=693) || (t>=808 && t<=877))) {
                capturedTick=t;
                var client=Minecraft.getInstance();
                try(var image=net.minecraft.client.Screenshot.takeScreenshot(client.getMainRenderTarget())) {
                    image.writeToFile(new java.io.File(client.gameDirectory,"recharge-shot-"+t+".png"));
                } catch(java.io.IOException ex) { throw new IllegalStateException(ex); }
            }
            if(!ON || !THUNDER_ONLY || e.phase!=TickEvent.Phase.END || t<621 || t>=699) return;
            var mc=Minecraft.getInstance();
            var player=mc.player;
            if(player==null || mc.level==null || mc.screen!=null) return;
            float weight=StormRechargePose.weight(player,e.renderTickTime);
            boolean hasStrikeCue=StormInfusionFx.lastClientCue(StormInfusionFx.Kind.RECHARGE_HIT)!=null;
            if(firstSource==null)firstSource=StormRechargeCloud.find(player);
            if(firstSource==null)return;

            Vec3 cloud=firstSource.origins(e.renderTickTime)[0];
            if(t<RECHARGE_QA_RELEASE && !hasStrikeCue && StormControls.recharging(player)
                    && firstSource.onCloud(cloud,e.renderTickTime)) {
                if(rechargeFirstCloudTick==Long.MAX_VALUE) {
                    rechargeFirstCloudTick=mc.level.getGameTime();
                    initialApproach=firstSource.approach(e.renderTickTime);
                }
                rechargeCloudLit|=firstSource.rendered && StormInfusionVisuals.lastSegments()>100;
                rechargeCloudSourced|=firstSource.rendered && (firstSource.usedOverhead
                        || firstSource.approach(e.renderTickTime)>initialApproach+4);
                if(rechargeCloudSourced && !rechargeCloudScreenshot) {
                    try(var img=net.minecraft.client.Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
                        img.writeToFile(new java.io.File(mc.gameDirectory,"storm-recharge-cloud-entry.png"));
                    } catch(java.io.IOException ex) { throw new IllegalStateException(ex); }
                    rechargeCloudScreenshot=true;
                }
            }
            if(t<RECHARGE_QA_RELEASE && StormControls.recharging(player) && StormRechargePose.rendered(player)
                    && weight>.5f && hasStrikeCue && StormInfusionVisuals.lastSegments()>0) {
                rechargeFrame=true;
                var gauge=StormControls.lastEnergyGauge();
                boolean rightVertical=gauge!=null && gauge.screenWidth()-gauge.left()==33
                        && gauge.right()-gauge.left()==5 && gauge.bottom()-gauge.top()==110
                        && gauge.fillTop()>gauge.top() && gauge.fillTop()<gauge.bottom();
                if(rightVertical) {
                    if(rechargeGaugeFirstFillTop<0) rechargeGaugeFirstFillTop=gauge.fillTop();
                    if(gauge.fillTop()<=rechargeGaugeFirstFillTop-5) rechargeGaugeFillsUp=true;
                }

                var contacts=StormRechargeFx.lastPalmContacts();
                boolean fresh=contacts!=null && contacts.entity()==player.getId()
                        && Math.abs(contacts.gameTick()-mc.level.getGameTime())<=2;
                float partial=fresh?contacts.partialTick():e.renderTickTime;
                Vec3 left=StormRechargePose.palm(player,true,partial);
                Vec3 right=StormRechargePose.palm(player,false,partial);
                double feetY=player.getPosition(partial).y;
                boolean raised=left!=null && right!=null && left.y>feetY+1.85 && right.y>feetY+1.85
                        && left.distanceToSqr(right)>.52;
                rechargeBothPalmsRaised|=raised;
                boolean hitsBoth=raised && fresh && contacts.left().distanceToSqr(left)<.026
                        && contacts.right().distanceToSqr(right)<.026;
                rechargeBoltsHitBothPalms|=hitsBoth;
                var strike=StormRechargeFx.lastCloudStrike();
                boolean freshStrike=strike!=null && strike.entity()==player.getId()
                        && Math.abs(strike.gameTick()-mc.level.getGameTime())<=2;
                if(freshStrike && hitsBoth && rechargeFirstCloudTick<strike.gameTick())
                    rechargeCloudBeforeLightning=true;
                boolean fromCloud=hitsBoth && freshStrike
                        && strike.origin().distanceToSqr(strike.cloudOrigin())<.015
                        && firstSource.onCloud(strike.origin(),partial)
                        && java.util.Arrays.stream(firstSource.origins(partial)).allMatch(v->firstSource.onCloud(v,partial))
                        && strike.origin().y>Math.max(left.y,right.y)+1.0;
                rechargeLightningFromCloudBase|=fromCloud;
                var density=StormRechargeFx.lastDensity();
                boolean freshDensity=density!=null && density.entity()==player.getId()
                        && density.gameTick()==mc.level.getGameTime();
                if(freshDensity && fromCloud) {
                    int segments=StormInfusionVisuals.lastSegments();
                    // Independent cloud roots take priority over branch count and shared geometry.
                    int score=density.columns()*100_000+density.arcs()*2_000+segments;
                    if(score>rechargeBestMeasuredScore) {
                        rechargeBestMeasuredScore=score;
                        rechargeDensityPeak=density+" segments="+segments;
                    }
                    boolean dense=density.columns()>=RECHARGE_QA_MIN_COLUMNS && density.arcs()>=RECHARGE_QA_MIN_ARCS
                            && segments>=RECHARGE_QA_MIN_SEGMENTS;
                    rechargeDenseLightning|=dense;
                    if(dense && rightVertical && (rechargePeakImage==null || score>rechargePeakScore+20)) {
                        if(rechargePeakImage!=null) rechargePeakImage.close();
                        rechargePeakImage=net.minecraft.client.Screenshot.takeScreenshot(mc.getMainRenderTarget());
                        rechargePeakScore=score;
                        rechargePeakTrace="weight="+weight+" segments="+segments+" density="+density+" feetY="+feetY
                                +" leftPalm="+left+" rightPalm="+right+" boltEnds="+contacts+" gauge="+gauge
                                +" cloud="+cloud+" strike="+strike+" firstCloudTick="+rechargeFirstCloudTick;
                    }
                }
            }
            // Keep the strongest actual frame, not the first branch to appear.
            if(t>=RECHARGE_QA_RELEASE && rechargePeakImage!=null) {
                try(var img=rechargePeakImage) {
                    img.writeToFile(new java.io.File(mc.gameDirectory,"storm-recharge-active.png"));
                } catch(java.io.IOException ex) { throw new IllegalStateException(ex); }
                finally { rechargePeakImage=null; }
                System.out.println("STORM_RECHARGE_QA_FRAME "+rechargePeakTrace);
            }
            if(t>=RECHARGE_QA_RELEASE+2 && !rechargePoseReleased) {
                boolean active=StormControls.recharging(player);
                rechargePoseTail="tick="+t+" weight="+weight+" active="+active+" pos="+player.position();
                if(rechargeFrame && !active && weight<.04f) rechargePoseReleased=true;
            }
        }

        @SubscribeEvent(priority=net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
        public static void rechargeKeyInput(TickEvent.ClientTickEvent e) {
            int t=ticks;
            if(!ON || !THUNDER_ONLY || e.phase!=TickEvent.Phase.END || t<610 || t>=1050) return;
            var mc=Minecraft.getInstance();
            if(mc.player!=null && mc.level!=null && mc.screen==null) {
                // Use the production key's actual START/KEEP/RELEASE packets in this phase.
                net.threetag.palladium.client.PalladiumKeyMappings.ABILITY_KEYS[2].setDown((t>=810 && t<857)
                        || (t>=RECHARGE_QA_CANCEL_PRESS && t<RECHARGE_QA_CANCEL_RELEASE)
                        || (t>=RECHARGE_QA_ASCENT_PRESS && t<RECHARGE_QA_ASCENT_RELEASE));
            }
        }

        @SubscribeEvent
        public static void observeRechargeAscent(TickEvent.RenderTickEvent event) {
            int t=ticks;
            if(!ON || !THUNDER_ONLY || event.phase!=TickEvent.Phase.END
                    || t<RECHARGE_QA_ASCENT_PRESS-7 || t>RECHARGE_QA_ASCENT_RELEASE+6) return;
            var mc=Minecraft.getInstance();
            if(mc.player==null || mc.level==null || mc.screen!=null) return;
            var player=mc.player;
            var strike=StormInfusionFx.lastClientCue(StormInfusionFx.Kind.RECHARGE_HIT);
            if(t<RECHARGE_QA_ASCENT_PRESS) {
                ascentOldCue=strike;
                return;
            }
            var cloud=StormRechargeCloud.find(player);
            if(StormControls.ascending(player) && !Storm.nearRechargeClouds(player)
                    && cloud!=null && cloud.rendered && (cloud.usedOverhead || cloud.approach(event.renderTickTime)>4)) {
                ascentCloudBeforeBand=true;
                if(!rechargeAscentScreenshot && player.getY()>=163 && player.getY()<179 && strike==ascentOldCue) {
                    try(var img=net.minecraft.client.Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
                        img.writeToFile(new java.io.File(mc.gameDirectory,"storm-recharge-ascent.png"));
                    } catch(java.io.IOException ex) { throw new IllegalStateException(ex); }
                    rechargeAscentScreenshot=true;
                    System.out.println("STORM_RECHARGE_QA_ASCENT_FRAME y="+player.getY()
                            +" gathered="+cloud.approach(event.renderTickTime)+" banks="+cloud.banks.size());
                }
            }
            if(StormControls.recharging(player) && Storm.nearRechargeClouds(player)) ascentClientReachedBand=true;
            if(strike!=null && strike!=ascentOldCue) {
                ascentStrikeSeen=true;
                double feetAtStrike=strike.a().y-player.getEyeHeight()+.34;
                ascentEarlyStrike|=feetAtStrike<Storm.RECHARGE_MIN_Y-.05 || feetAtStrike>Storm.RECHARGE_MAX_Y+.05;
            }
        }

        // Pick columns from the actual cloud sheet, with enough margin for vanilla wind
        // during teleport and the 1.5 second warmup; never assume a world X/Z is clear.
        private static Vec3 chooseRechargeCloudSpot(double centerX,double centerZ,boolean occupied,float partial) {
            // This launch uses the stock 256² sheet: sample its cell centers, not
            // an arbitrary lattice that can repeatedly land near narrow cloud edges.
            double wind=StormRechargeCloud.drift(partial),zOffset=.33f*12;
            int tileX=(int)Math.floor((centerX+wind)/12),tileZ=(int)Math.floor((centerZ+zOffset)/12);
            for(int ring=0;ring<=48;ring++) {
                for(int dz=-ring;dz<=ring;dz++) for(int dx=-ring;dx<=ring;dx++) {
                    if(Math.max(Math.abs(dx),Math.abs(dz))!=ring)continue;
                    double x=(tileX+dx+.5)*12-wind,z=(tileZ+dz+.5)*12-zOffset;
                    boolean stable=true;
                    for(int j=-1;j<=1 && stable;j++) for(int i=-1;i<=1;i++) {
                        boolean covered=occupied ? StormRechargeCloud.nativeCloudAbove(x+i*3,z+j*2,partial)
                                : StormRechargeCloud.cloudAbove(x+i*3,z+j*2,partial);
                        if(covered!=occupied) { stable=false;break; }
                    }
                    if(stable)return new Vec3(x,RECHARGE_QA_HEIGHT,z);
                }
            }
            return null;
        }

        @SubscribeEvent
        public static void observeRechargeCloudSelection(TickEvent.RenderTickEvent e) {
            int t=ticks;
            if(!ON || !THUNDER_ONLY || e.phase!=TickEvent.Phase.END || t<1055 || t>=1234)return;
            var mc=Minecraft.getInstance();
            if(mc.player==null || mc.level==null || mc.screen!=null)return;
            var p=mc.player;
            float pt=e.renderTickTime;
            if(t<RECHARGE_QA_REUSE_PLACE && rechargeCloudFixtureResetTick<0) {
                // These are independent fixtures, like opening a fresh client world.
                // Earlier recharge checks can relocate every nearby native island.
                int previouslyShifted=StormRechargeCloud.shiftedCount();
                StormRechargeCloud.logout(null);
                rechargeCloudFixtureResetTick=t;
                System.out.println("STORM_RECHARGE_QA_FRESH_CLOUD_FIELD tick="+t
                        +" priorShifted="+previouslyShifted+" resetShifted="+StormRechargeCloud.shiftedCount());
                return; // native level/mask sampling resumes on a later client tick
            }
            if(t<RECHARGE_QA_REUSE_PLACE && rechargeCloudFixtureResetTick>=0
                    && t>=rechargeCloudFixtureResetTick+3 && rechargeReuseSpot==null) {
                rechargeReuseSpot=chooseRechargeCloudSpot(p.getX()+30,p.getZ(),true,pt);
                if(rechargeReuseSpot!=null)
                    System.out.println("STORM_RECHARGE_QA_FRESH_CLOUD_SPOT tick="+t+" pos="+rechargeReuseSpot
                            +" shifted="+StormRechargeCloud.shiftedCount()+" radiusTiles=48");
            }
            if(t>RECHARGE_QA_REUSE_RELEASE && t<RECHARGE_QA_PULL_PLACE && rechargePullSpot==null)
                rechargePullSpot=chooseRechargeCloudSpot(p.getX()+30,p.getZ(),false,pt);

            if(t>=RECHARGE_QA_REUSE_PLACE+5 && t<RECHARGE_QA_REUSE_PRESS) {
                rechargeReuseInitialCount=StormRechargeCloud.shiftedCount();
                rechargeReuseInitiallyCovered|=StormRechargeCloud.nativeCloudAbove(p.getX(),p.getZ(),pt);
            }
            if(t>=RECHARGE_QA_PULL_PLACE+5 && t<RECHARGE_QA_PULL_PRESS)
                rechargePullInitiallyClear|=!StormRechargeCloud.cloudAbove(p.getX(),p.getZ(),pt);
            boolean reusedPhase=t>=RECHARGE_QA_REUSE_PRESS && t<RECHARGE_QA_REUSE_RELEASE;
            boolean pullPhase=t>=RECHARGE_QA_PULL_PRESS && t<RECHARGE_QA_PULL_RELEASE;
            var source=StormRechargeCloud.find(p);
            if((reusedPhase || pullPhase) && source!=null && source.rendered && StormControls.recharging(p)) {
                boolean reusing=reusedPhase && source.usedOverhead && source.approach(pt)<.03
                        && StormRechargeCloud.nativeCloudAbove(p.getX(),p.getZ(),pt)
                        && rechargeReuseInitialCount>=0 && StormRechargeCloud.shiftedCount()==rechargeReuseInitialCount;
                boolean pulled=pullPhase && !source.usedOverhead && source.approach(pt)>4;
                rechargeReusedNative|=reusing;
                rechargePulledNative|=pulled;
                var strike=StormRechargeFx.lastCloudStrike();
                var palms=StormRechargeFx.lastPalmContacts();
                if(strike!=null && palms!=null && strike.entity()==p.getId() && palms.entity()==p.getId()
                        && Math.abs(strike.gameTick()-mc.level.getGameTime())<=1
                        && Math.abs(palms.gameTick()-strike.gameTick())<=1
                        && source.onCloud(strike.origin(),palms.partialTick())
                        && strike.origin().distanceToSqr(strike.cloudOrigin())<.015) {
                    rechargeReusedStrike|=reusing;
                    if(pulled && StormRechargeCloud.cloudAbove(p.getX(),p.getZ(),pt)
                            && !StormRechargeCloud.nativeCloudAbove(p.getX(),p.getZ(),pt)) {
                        if(!rechargePulledStrike)
                            System.out.println("STORM_RECHARGE_QA_PULLED_STRIKE pos="+p.position()
                                    +" origin="+strike.origin()+" shifted="+StormRechargeCloud.shiftedCount());
                        rechargePulledStrike=true;
                        rechargePullCountAtStrike=StormRechargeCloud.shiftedCount();
                    }
                    if(reusing && !rechargeReuseScreenshot) {
                        saveRechargeCloudFrame(mc,"storm-recharge-existing-cloud.png");
                        rechargeReuseScreenshot=true;
                    }
                }
            }
            if(t>=RECHARGE_QA_PULL_RELEASE+24 && !StormControls.rechargeAction(p) && source==null) {
                int shifted=StormRechargeCloud.shiftedCount();
                boolean covered=StormRechargeCloud.cloudAbove(p.getX(),p.getZ(),pt);
                boolean nativeCovered=StormRechargeCloud.nativeCloudAbove(p.getX(),p.getZ(),pt);
                boolean retained=rechargePulledStrike && rechargePullCountAtStrike>0
                        && shifted==rechargePullCountAtStrike && covered && !nativeCovered;
                if(!retained)return;
                if(!rechargePulledCloudRetained)
                    System.out.println("STORM_RECHARGE_QA_PULLED_RETAINED pos="+p.position()
                            +" shiftedAtStrike="+rechargePullCountAtStrike+" shiftedAfter="+shifted+" native="+nativeCovered);
                rechargePulledCloudRetained=true;
                if(!rechargeRetainedScreenshot) {
                    saveRechargeCloudFrame(mc,"storm-recharge-moved-cloud-retained.png");
                    rechargeRetainedScreenshot=true;
                }
            }
        }

        private static void saveRechargeCloudFrame(Minecraft mc,String name) {
            try(var img=net.minecraft.client.Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
                img.writeToFile(new java.io.File(mc.gameDirectory,name));
            } catch(java.io.IOException ex) { throw new IllegalStateException(ex); }
        }

        private static void takeDashFrame(Minecraft mc,String phase) {
            try(var img=net.minecraft.client.Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
                img.writeToFile(new java.io.File(mc.gameDirectory,"storm-thunder-dash-"+phase+".png"));
            } catch(java.io.IOException ex) { throw new IllegalStateException(ex); }
        }

        @SubscribeEvent(priority=net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
        public static void thunderHoldInput(TickEvent.ClientTickEvent e) {
            int t=ticks;
            if (!ON || !THUNDER_ONLY || e.phase!=TickEvent.Phase.END || t<320 || t>=400) return;
            var mc=Minecraft.getInstance();
            if (mc.player==null || mc.level==null || mc.screen!=null
                    || !(mc.level.getEntity(thunderHoldTargetId) instanceof Husk target)) return;
            // Feed a real held key and vanilla reticle target before StormControls' normal-priority END tick.
            // No synthetic click or direct attack: only the production repeat path can send a hit.
            mc.hitResult=new net.minecraft.world.phys.EntityHitResult(target);
            mc.options.keyAttack.setDown(t<370);
            if (t<370) thunderHoldInputSampled=true;
        }

        @SubscribeEvent(priority=net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
        public static void skyOnlyNoManualInput(net.minecraftforge.client.event.InputEvent.InteractionKeyMappingTriggered e) {
            if (ON && (SKY_ONLY || BLIZZARD_ONLY || THUNDER_ONLY) && (e.isAttack() || e.isUseItem())) e.setCanceled(true);
        }
        @SubscribeEvent
        public static void skyOnlyCamera(net.minecraftforge.client.event.ViewportEvent.ComputeCameraAngles e) {
            if (!ON || !SKY_ONLY || ticks < 1045 || ticks > 1200) return;
            e.setYaw(0f);
            e.setPitch(-28f);
            e.setRoll(0f);
        }
        @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e){
            if(!ON)return;
            // Mouse movement while the QA window opens must not redirect scripted shots.
            if(e.phase==TickEvent.Phase.START) {
                var client=Minecraft.getInstance();
                var local=client.player;
                if(BLIZZARD_ONLY || THUNDER_ONLY) {
                    client.options.keyAttack.setDown(false);
                    client.options.keyUse.setDown(false);
                    net.threetag.palladium.client.PalladiumKeyMappings.ABILITY_KEYS[0].setDown(false);
                    if(local!=null) {
                        local.setYRot(0);
                        local.setXRot(THUNDER_ONLY && CAPTURE_RECHARGE && ticks>=806 && ticks<=879?-72:0);
                    }
                    return;
                }
                if(local!=null && ticks>=170 && ticks<1402) {
                    local.setYRot(0);
                    local.setXRot(ticks>=1045 && ticks<=1200?-16:ticks>=460?0:ticks>=445?35:ticks>=390?-17:0);
                }
                return;
            }
            var m=Minecraft.getInstance();
            if (m.player!=null && ticks>=1412 && ticks<1440)
                auraSeen |= StormPhoton.flying(m.player.getId()) && m.player.getAbilities().flying;
            if (m.player!=null && ticks>=1448 && ticks<1458)
                auraStopped |= !StormPhoton.flying(m.player.getId());
            if (!m.isWindowActive()) m.setWindowActive(true);
            if(!launched&&m.screen instanceof TitleScreen){
                launched=true;
                m.options.pauseOnLostFocus=false;
                if(SKY_ONLY || THUNDER_ONLY) m.options.cloudStatus().set(net.minecraft.client.CloudStatus.FANCY);
                m.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
                String name="StormQA-"+UUID.randomUUID();
                GameRules rules=new GameRules();
                if(THUNDER_ONLY)rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false,null);
                m.createWorldOpenFlows().createFreshLevel(name,
                    new LevelSettings(name,GameType.SURVIVAL,false,Difficulty.NORMAL,true,rules,WorldDataConfiguration.DEFAULT),
                    new WorldOptions(4191L,false,false),
                    r->r.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT).value().createWorldDimensions());
            }

            if(THUNDER_ONLY) {
                if(CAPTURE_RECHARGE && ticks>=806 && ticks<877 && !m.options.getCameraType().isFirstPerson()) m.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
                if(m.player!=null && ticks>80 && ticks<101 && !m.player.getAbilities().flying
                        && StormControls.infused(m.player) && !thunderAuraSeen) {
                    thunderAuraSeen=true;
                    m.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_FRONT);
                }
                if(m.player!=null && ticks>=93 && ticks<101 && thunderAuraSeen && !thunderScreenshot) {
                    thunderScreenshot=true;
                    skyScreenshot(m,"thunder-infusion");
                }
                if(m.player!=null && ticks>101 && ticks<107 && thunderAuraSeen
                        && !StormControls.infused(m.player)) thunderAuraCleared=true;
                if(done)m.stop();
                return;
            }

            if(BLIZZARD_ONLY) {
                if(done)m.stop();
                return;
            }

            if(m.player!=null && Storm.powered(m.player) && !seen) {
                seen=true;
                Storm.send(0);
            }
            if (m.player!=null && ticks>=295 && ticks<320 && !pressed) {
                net.threetag.palladium.client.PalladiumKeyMappings.ABILITY_KEYS[0].setDown(true);
                pressed=true;
            }
            if (m.screen instanceof StormControls.Wheel wheel && ticks>=300 && !selected) {
                opened=true;
                net.threetag.palladium.client.PalladiumKeyMappings.ABILITY_KEYS[0].setDown(false);
                int cx=wheel.width/2,cy=wheel.height/2;
                int count=3;
                boolean ok=wheel.selected(cx,cy)==-1;
                for(int i=0;i<count;i++) {
                    double a=i*Math.PI*2/count;
                    ok &= wheel.selected(cx+80*Math.sin(a),cy-80*Math.cos(a))==i;
                }
                try(var img=net.minecraft.client.Screenshot.takeScreenshot(m.getMainRenderTarget())){
                    img.writeToFile(new java.io.File(m.gameDirectory,"storm-wheel.png"));
                }catch(java.io.IOException ex){throw new IllegalStateException(ex);}
                selected=ok && wheel.commit(wheel.selected(cx-80,cy));
            }
            if(m.player!=null && ticks>=332 && ticks<369) {
                beamSamples++;
                if(!StormPhoton.channeling(m.player.getId())) beamGaps++;
            }
            if(m.player!=null && ticks>=375 && ticks<380) stopped=!StormPhoton.channeling(m.player.getId());
            if(ticks<=373) m.options.keyAttack.setDown(ticks>=325 && ticks<370);
            if((ticks>=191 && ticks<243) || ticks>=390) m.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
            if((ticks>=93 && ticks<=110) || (ticks>=243 && ticks<248)) m.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
            if(ticks>=1410 && ticks<1430) m.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_FRONT);
            if(ticks==89 || ticks==102 || ticks==912 || ticks==1424 || ticks==1436 || ticks==490 || ticks==523 || ticks==578 || ticks==442 || ticks==454 || ticks==204 || ticks==219 || ticks==241 || ticks==245 || ticks==341 || ticks==97 || ticks==151 || ticks==278) {
                try(var img=net.minecraft.client.Screenshot.takeScreenshot(m.getMainRenderTarget())){
                    img.writeToFile(new java.io.File(m.gameDirectory,"weather-"+ticks+".png"));
                }catch(java.io.IOException ex){throw new IllegalStateException(ex);}
            }
            if(m.player!=null && ticks>=461 && ticks<1018) observeCast(m);
            if(m.player!=null && ticks>=73 && ticks<390) observeLeftCast(m);
            if(m.player!=null && ticks>=1045 && ticks<1402) observeOvercast(m);
            if(done)m.stop();
        }
        private static void observeCast(Minecraft m) {
            var player=m.player;
            if(player==null) return;
            var registered=java.util.Arrays.stream(CAST_CLIPS).map(clip ->
                dev.kosmx.playerAnim.minecraftApi.PlayerAnimationRegistry.getAnimation(XGeneration.id(clip))).toList();
            castAssets=registered.stream().noneMatch(java.util.Objects::isNull);
            if(!castAssets) return;
            var a=dev.kosmx.playerAnim.minecraftApi.PlayerAnimationAccess.getPlayerAssociatedData(player)
                    .get(XGeneration.id("storm_cast_anim"));
            int phase=StormCastAnimation.animationPhase(player);
            boolean active=a instanceof dev.kosmx.playerAnim.api.layered.ModifierLayer<?> layer
                    && layer.getAnimation() instanceof dev.kosmx.playerAnim.api.layered.KeyframeAnimationPlayer clip
                    && phase>=0 && phase<registered.size() && clip.getData()==registered.get(phase);
            int t=ticks;
            if(active && phase==0 && t>=465 && t<=475) castObservations|=1;
            if(active && phase==1 && t>=600 && t<=635) {
                castObservations|=2;
                if (a instanceof dev.kosmx.playerAnim.api.layered.ModifierLayer<?> layer && arms(layer,true))
                    bothArmsRightCast=true;
            }
            if(active && phase==2 && t>=650 && t<=660) castObservations|=4;
            if(active && phase==1 && t>=723 && t<=750) castObservations|=8;
            if(active && phase==2 && t>=755 && t<=765) castObservations|=16;
            if(active && phase==1 && t>=925 && t<=955) castObservations|=32;
            if(active && phase==2 && t>=965 && t<=970) castObservations|=64;
            if(phase==-1 && t>=1008 && t<1018) castObservations|=128;
            if((t>=461 && t<=479)||(t>=595 && t<=621)||(t>=647 && t<=666)) {
                m.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_FRONT);
            }
            if(t==471 || t==610 || t==655) {
                String name=t==471?"start":t==610?"hold":"release";
                try(var img=net.minecraft.client.Screenshot.takeScreenshot(m.getMainRenderTarget())) {
                    img.writeToFile(new java.io.File(m.gameDirectory,"storm-cast-"+name+".png"));
                } catch(java.io.IOException ex) { throw new IllegalStateException(ex); }
            }
        }
        private static boolean arms(dev.kosmx.playerAnim.api.layered.ModifierLayer<?> layer,boolean both) {
            var base=new dev.kosmx.playerAnim.core.util.Vec3f(.11f,-.04f,.09f);
            var type=dev.kosmx.playerAnim.api.TransformType.ROTATION;
            var right=layer.get3DTransform("rightArm",type,.5f,base).subtract(base);
            var left=layer.get3DTransform("leftArm",type,.5f,base).subtract(base);
            return right.dotProduct(right)>.09f &&
                    (both ? left.dotProduct(left)>.09f : left.dotProduct(left)<.000001f);
        }
        private static void observeLeftCast(Minecraft m) {
            int t=ticks;
            if((t>=73 && t<=92)||(t>=204 && t<=229)||(t>=329 && t<=359))
                m.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_FRONT);
            var player=m.player;
            int phase=StormCastAnimation.animationPhase(player);
            if (phase==-1 && t>=383 && t<=389) leftCastObservations|=32;
            var a=dev.kosmx.playerAnim.minecraftApi.PlayerAnimationAccess.getPlayerAssociatedData(player)
                    .get(XGeneration.id("storm_cast_anim"));
            if(!(a instanceof dev.kosmx.playerAnim.api.layered.ModifierLayer<?> layer)
                    || !(layer.getAnimation() instanceof dev.kosmx.playerAnim.api.layered.KeyframeAnimationPlayer clip)
                    || phase<4 || phase==7 || phase>8)
                return;
            int index=phase==8?3:phase-4;
            if(clip.getData()!=dev.kosmx.playerAnim.minecraftApi.PlayerAnimationRegistry
                    .getAnimation(XGeneration.id(LEFT_CAST_CLIPS[index])) || !arms(layer,false)) return;
            if(phase==5 && t>=85 && t<=106) leftCastObservations|=1;
            if(phase==5 && t>=208 && t<=231) leftCastObservations|=2;
            if(phase==6 && t>=243 && t<=250) leftCastObservations|=4;
            if(phase==5 && t>=337 && t<=366) leftCastObservations|=8;
            if(phase==6 && t>=370 && t<=382) leftCastObservations|=16;
            if(!leftScreenshot && t>=339 && t<=350 && phase==5) {
                leftScreenshot=true;
                try(var img=net.minecraft.client.Screenshot.takeScreenshot(m.getMainRenderTarget())) {
                    img.writeToFile(new java.io.File(m.gameDirectory,"storm-left-cast-hold.png"));
                } catch(java.io.IOException ex) { throw new IllegalStateException(ex); }
            }
        }
        private static void observeOvercast(Minecraft m) {
            var level=m.level;
            if(level==null || m.player==null) return;
            m.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
            float strength=StormOvercastClient.strength(1);
            int t=ticks;
            var sky=level.getSkyColor(m.player.position(),1);
            var cloud=level.getCloudColor(1);
            double skyLight=.2126*sky.x+.7152*sky.y+.0722*sky.z;
            double cloudLight=.2126*cloud.x+.7152*cloud.y+.0722*cloud.z;
            if(t>=1045 && t<=1050 && strength<.01f) {
                clearSky=skyLight;
                clearCloud=cloudLight;
                if ((overcastScreens&1)==0) {
                    skyScreenshot(m,"clear");
                    overcastScreens|=1;
                }
            }
            if(t>=1070 && t<=1078 && strength>.62f && clearSky>0
                    && skyLight<clearSky-.07 && cloudLight<clearCloud-.06) {
                overcastObserved|=1;
                if ((overcastScreens&2)==0 && strength>=.98f) {
                    skyScreenshot(m,"overcast");
                    overcastScreens|=2;
                }
            }
            if(t>=1106 && t<=1113 && strength>.62f) overcastObserved|=2;
            if(t>=1166 && t<=1171 && strength>.62f) overcastObserved|=4;
            if(t>=1191 && t<=1200 && strength<.01f
                    && Math.abs(skyLight-clearSky)<.035 && Math.abs(cloudLight-clearCloud)<.035) {
                overcastObserved|=8;
                if ((overcastScreens&4)==0) {
                    skyScreenshot(m,"restored");
                    overcastScreens|=4;
                }
            }
            if(t>=1300 && t<=1308 && strength<.01f && level.isRaining()) rainSky=skyLight;
            if(t>=1337 && t<=1348 && strength>.55f && rainSky>0 && level.isRaining()) overcastObserved|=16;
            if(t>=1387 && t<=1400 && strength<.01f && level.isRaining()
                    && Math.abs(skyLight-rainSky)<.035) overcastObserved|=32;
        }
        private static void skyScreenshot(Minecraft m,String phase) {
            try(var img=net.minecraft.client.Screenshot.takeScreenshot(m.getMainRenderTarget())) {
                img.writeToFile(new java.io.File(m.gameDirectory,"storm-sky-"+phase+".png"));
            } catch(java.io.IOException ex) { throw new IllegalStateException(ex); }
        }
    }
    private static Husk mob(ServerPlayer p,double x,double z,float armor){
        return mob(p,x,-60,z,armor);
    }
    private static Husk mob(ServerPlayer p,double x,double y,double z,float armor){
        var l=p.serverLevel();var h=EntityType.HUSK.create(l);
        h.setNoAi(true);h.setSilent(true);h.setPersistenceRequired();h.setNoGravity(true);
        h.getAttribute(Attributes.MAX_HEALTH).setBaseValue(220);
        h.getAttribute(Attributes.ARMOR).setBaseValue(armor);
        h.setHealth(220);h.moveTo(x,y,z,0,0);l.addFreshEntity(h);return h;
    }
    private static void face(ServerPlayer p,float pitch){p.setYRot(0);p.setXRot(pitch);p.setYHeadRot(0);}
    private static void stand(ServerPlayer p,double x,double z,float pitch){p.connection.teleport(x,-60,z,0,pitch);face(p,pitch);}
    /** Isolated staged-blizzard regression, independent of the legacy combat smoke timing. */
    private static void testBlizzard(TickEvent.ServerTickEvent e,ServerPlayer p,int t) {
        if(t==32) {
            p.serverLevel().getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false,e.getServer());
            stand(p,.5,.5,0);
            check("blizzard_power",SuperpowerUtil.addSuperpower(p,Storm.ID) && Storm.powered(p));
            Storm.handle(p,Storm.Weather.FROST.ordinal());
            frostNear=mob(p,.5,9,0);
            // Deliberately outside the former 6-block sphere, but inside the new 9-block sphere.
            frostWide=mob(p,8.25,9,0);
            frostOutside=mob(p,10.25,9,0);
            frostNormalSpeed=frostNear.getAttributeValue(Attributes.MOVEMENT_SPEED);
        }
        if(t<34)return;
        face(p,0);
        if(t==34) {
            check("blizzard_targets_entity",Storm.aim(p)==frostNear);
            Storm.handle(p,Storm.RIGHT_PRESS);
        }
        if(t>34 && t<258 && (t-34)%4==0)Storm.handle(p,Storm.RIGHT_KEEP);
        if(t==41) {
            check("blizzard_shared_effect_no_impact",frostNear.hasEffect(WeatherEffects.CHILL.get())
                    && frostNear.getHealth()==220);
            check("blizzard_expanded_radius",frostWide.hasEffect(WeatherEffects.CHILL.get())
                    && !frostOutside.hasEffect(WeatherEffects.CHILL.get()));
            check("blizzard_shared_move_slow",Math.abs(frostNear.getAttributeValue(Attributes.MOVEMENT_SPEED)
                    -frostNormalSpeed*.70)<.001);
            stand(p,20.5,.5,0);
            frostLeft=mob(p,20.5,9,0);
        }
        if(t>=43 && t<258 && (t-43)%2==0)Storm.handle(p,Storm.FIRE);
        if(t==58)check("blizzard_left_uses_same_effect",frostLeft.hasEffect(WeatherEffects.CHILL.get()));
        if(t==200)frostLate=mob(p,5.5,9,0);
        if(t==208)check("blizzard_holds_past_old_limit",frostLate.hasEffect(WeatherEffects.CHILL.get()));
        if(t<258) {
            frostUsedFreeze|=frostNear.hasEffect(WeatherEffects.ICE.get())
                    || frostWide.hasEffect(WeatherEffects.ICE.get());
            frostUsedVanillaSlowness|=frostNear.hasEffect(net.minecraft.world.effect.MobEffects.MOVEMENT_SLOWDOWN);
            float rightHp=frostNear.getHealth();
            if(rightHp!=frostRightHp)frostRightHits.add(Math.round(frostRightHp-rightHp));
            frostRightHp=rightHp;
            if(frostLeft!=null) {
                float leftHp=frostLeft.getHealth();
                if(leftHp!=frostLeftHp)frostLeftHits.add(Math.round(frostLeftHp-leftHp));
                frostLeftHp=leftHp;
            }
        }
        if(t==258) {
            System.out.println("STORM_BLIZZARD_QA_HITS left="+frostLeftHits+" right="+frostRightHits);
            check("blizzard_left_damage_curve",startsWith(frostLeftHits,List.of(1,1,2,2,3,3,4,4)));
            check("blizzard_slower_damage_curve",startsWith(frostRightHits,List.of(1,1,1,1,2,2,2,2,3,3)));
            check("blizzard_no_hard_freeze",!frostUsedFreeze);
            check("blizzard_no_vanilla_slowness",!frostUsedVanillaSlowness);
            check("blizzard_outside_remains_clear",!frostOutside.hasEffect(WeatherEffects.CHILL.get())
                    && frostOutside.getHealth()==220);
            Storm.handle(p,Storm.RELEASE);
            Storm.handle(p,Storm.RIGHT_RELEASE);
            frostReleased=mob(p,3.5,9,0);
            stand(p,40.5,.5,0);
            frostRecast=mob(p,40.5,9,0);
        }
        if(t==259) {
            // Do not let an async client teleport acknowledgement turn the next cast
            // into an unrelated aim or unloaded-chunk test.
            p.setPos(40.5,-60,.5);
            face(p,0);
            Vec3 aim=StormRight.aim(p);
            p.serverLevel().getChunkAt(BlockPos.containing(aim));
            Storm.handle(p,Storm.RIGHT_PRESS);
            System.out.println("STORM_BLIZZARD_QA_RECAST aim="+aim+" player="+p.position()
                    +" effect="+frostRecast.hasEffect(WeatherEffects.CHILL.get()));
        }
        if(t==263)Storm.handle(p,Storm.RIGHT_KEEP);
        if(t==267) {
            check("blizzard_no_cooldown",frostRecast.hasEffect(WeatherEffects.CHILL.get()));
            check("blizzard_release_stops_new_applications",!frostReleased.hasEffect(WeatherEffects.CHILL.get())
                    && frostReleased.getHealth()==220);
            check("blizzard_release_retains_existing_frostbite",frostNear.hasEffect(WeatherEffects.CHILL.get()));
            Storm.handle(p,Storm.RIGHT_RELEASE);
            var block=Blocks.STONE.defaultBlockState();
            var pos=p.blockPosition().below();
            float speed=p.getDigSpeed(block,pos);
            double attack=p.getAttributeValue(Attributes.ATTACK_SPEED);
            WeatherEffects.chillFromBlizzard(p,p);
            check("blizzard_shared_fatigue_not_vanilla",p.hasEffect(WeatherEffects.CHILL.get())
                    && !p.hasEffect(net.minecraft.world.effect.MobEffects.DIG_SLOWDOWN)
                    && Math.abs(p.getDigSpeed(block,pos)-speed*.30)<.001
                    && Math.abs(p.getAttributeValue(Attributes.ATTACK_SPEED)-attack*.80)<.001);
            p.removeEffect(WeatherEffects.CHILL.get());
            check("blizzard_cleanup_restores_stats",Math.abs(p.getDigSpeed(block,pos)-speed)<.001
                    && Math.abs(p.getAttributeValue(Attributes.ATTACK_SPEED)-attack)<.001);
        }
        if(t==292) {
            check("blizzard_frostbite_near_two_second_tail",frostNear.hasEffect(WeatherEffects.CHILL.get())
                    && frostLeft.hasEffect(WeatherEffects.CHILL.get()));
        }
        if(t==298) {
            check("blizzard_frostbite_expires_after_two_seconds",!frostNear.hasEffect(WeatherEffects.CHILL.get())
                    && !frostLeft.hasEffect(WeatherEffects.CHILL.get()));
        }
        if(t==308) {
            check("blizzard_recast_frostbite_expires",!frostRecast.hasEffect(WeatherEffects.CHILL.get()));
            System.out.println("STORM_QA_DONE failures="+fails);
            done=true;
        }
    }

    /** Run the real server-side commands in a fresh flat singleplayer world. */
    private static void testThunder(TickEvent.ServerTickEvent e,ServerPlayer p,int t) {
        var level=p.serverLevel();
        if(t==32) {
            level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false,e.getServer());
            stand(p,.5,.5,0);
            check("thunder_energy_power",SuperpowerUtil.addSuperpower(p,Storm.ID) && Storm.powered(p)
                    && StormEnergy.percentage(p)==100);
            thunderTargets[0]=mob(p,.5,9,0);
        }
        if(t<32) return;
        face(p,0);
        if(t==36) {
            Storm.handle(p,Storm.Weather.LIGHTNING.ordinal());
            double before=StormEnergy.available(p);
            Storm.handle(p,Storm.FIRE);
            check("thunder_normal_attack_cost",thunderTargets[0].getHealth()<220 && StormEnergy.available(p)<before);
            Storm.handle(p,Storm.RELEASE);
        }
        if(t==38) {
            thunderHp=thunderTargets[0].getHealth();
            boolean spent=StormEnergy.spend(p,StormEnergy.available(p));
            check("thunder_energy_floor",spent && StormEnergy.percentage(p)==0
                    && !StormEnergy.spend(p,1) && StormEnergy.percentage(p)==0);
        }
        if(t==50) {
            Storm.handle(p,Storm.FIRE);
            check("thunder_empty_blocks_attack",thunderTargets[0].getHealth()==thunderHp);
            Storm.handle(p,Storm.INFUSE);
            check("thunder_empty_blocks_infusion",!Storm.infused(p));
        }
        if(t==54) check("thunder_no_passive_recharge_initial",StormEnergy.percentage(p)==0);
        if(t==74) check("thunder_no_passive_recharge_after_delay",StormEnergy.percentage(p)==0);
        if(t==80) {
            StormEnergy.clear(p); // Reset only after testing depletion and disabled passive recovery.
            Storm.handle(p,Storm.Weather.WIND.ordinal());
            Storm.handle(p,Storm.INFUSE);
            check("thunder_infusion_toggle_and_cost",Storm.infused(p) && StormEnergy.percentage(p)<100);
            Storm.handle(p,Storm.Weather.WIND.ordinal());
            check("thunder_infusion_blocks_wind",Storm.mode(p)!=Storm.Weather.WIND);
            Storm.handle(p,Storm.Weather.FROST.ordinal());
            check("thunder_infusion_blocks_frost",Storm.mode(p)!=Storm.Weather.FROST);
            Storm.handle(p,Storm.Weather.LIGHTNING.ordinal());
            check("thunder_infusion_retains_lightning",Storm.mode(p)==Storm.Weather.LIGHTNING);
            Storm.handle(p,Storm.Weather.INFUSED.ordinal());
            check("thunder_infusion_unlocks_enchanted_mode",Storm.mode(p)==Storm.Weather.INFUSED);
            thunderTargets[0].discard();
            for(int n=0;n<thunderTargets.length;n++) thunderTargets[n]=mob(p,.5+n*2,9,0);
        }
        if(t==84) {
            double before=StormEnergy.available(p);
            boolean aimedAtDistantTarget=Storm.aim(p)==thunderTargets[0];
            Storm.handle(p,Storm.FIRE);
            check("thunder_enchanted_does_not_cast_at_range",aimedAtDistantTarget
                    && thunderTargets[0].getHealth()==220 && thunderTargets[1].getHealth()==220
                    && thunderTargets[2].getHealth()==220 && StormEnergy.available(p)==before);
            Storm.handle(p,Storm.RELEASE);

            Husk primary=mob(p,.5,2.5,0), secondary=mob(p,2.5,2.5,0), extra=mob(p,4.5,2.5,0);
            boolean bareHands=p.getMainHandItem().isEmpty();
            p.attack(primary);
            double cost=before-StormEnergy.available(p);
            System.out.println("STORM_THUNDER_QA_PUNCH primary="+primary.getHealth()
                    +" chain="+secondary.getHealth()+" extra="+extra.getHealth()+" cost="+cost);
            check("thunder_enchanted_bare_hands_and_single_chain",bareHands
                    && Math.abs(primary.getHealth()-216)<.01f && Math.abs(secondary.getHealth()-218.5f)<.01f
                    && extra.getHealth()==220 && Math.abs(cost-3)<.001);
            primary.discard();
            secondary.discard();
            extra.discard();
        }
        if(t==86) p.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,new ItemStack(Items.IRON_SWORD));
        if(t==100) {
            Husk primary=mob(p,.5,2.5,0), secondary=mob(p,2.5,2.5,0), extra=mob(p,4.5,2.5,0);
            double before=StormEnergy.available(p);
            double equipmentDamage=p.getAttributeValue(Attributes.ATTACK_DAMAGE);
            p.attack(primary);
            System.out.println("STORM_THUNDER_QA_MELEE base="+equipmentDamage+" primary="+primary.getHealth()
                    +" chain="+secondary.getHealth()+" extra="+extra.getHealth()+" cost="+(before-StormEnergy.available(p)));
            check("thunder_enchanted_held_item_attack",Math.abs(primary.getHealth()-211)<.01f
                    && Math.abs(secondary.getHealth()-218.5f)<.01f && extra.getHealth()==220
                    && Math.abs(before-StormEnergy.available(p)-3)<.001);
            p.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,ItemStack.EMPTY);
            primary.discard();
            secondary.discard();
            extra.discard();
        }
        if(t==101) {
            check("thunder_infusion_sync_on_ground",thunderAuraSeen);
            Storm.handle(p,Storm.INFUSE);
            check("thunder_infusion_restores_prior_weather",!Storm.infused(p) && Storm.mode(p)==Storm.Weather.WIND);
            Storm.handle(p,Storm.Weather.INFUSED.ordinal());
            check("thunder_enchanted_unavailable_outside_infusion",Storm.mode(p)==Storm.Weather.WIND);
            for(Husk target:thunderTargets) target.discard();
        }
        if(t==107) {
            check("thunder_infusion_off_sync",thunderAuraCleared);
            StormEnergy.clear(p);
            Storm.handle(p,Storm.INFUSE);
            Storm.handle(p,Storm.Weather.INFUSED.ordinal());
            stand(p,20.5,.5,0);
            thunderCollision=mob(p,20.5,8.5,0);
            thunderBehind=mob(p,20.5,10.5,0);
        }
        if(t==109 || t==188 || t==222 || t==244) {
            thunderBefore=StormEnergy.available(p);
            Storm.handle(p,Storm.RIGHT_PRESS);
        }
        if(t==113 || t==117 || t==121 || t==125 || t==192 || t==226 || t==248)
            Storm.handle(p,Storm.RIGHT_KEEP);
        if(t==129) {
            check("thunder_dash_charge_does_not_move",!StormThunderDash.active(p)
                    && Math.abs(p.getZ()-.5)<.2 && thunderCollision.getHealth()==220);
            check("thunder_dash_charge_cost",StormEnergy.available(p)<thunderBefore);
            p.setOnGround(true);
            Storm.handle(p,Storm.RIGHT_RELEASE);
            thunderLaunchEnergy=StormEnergy.available(p);
            check("thunder_dash_launch_on_release",StormThunderDash.active(p));
        }
        if(t==133) check("thunder_dash_moves_hovers_and_drains",StormThunderDash.active(p)
                && p.getZ()>2.5 && p.getY()>-59.95 && StormEnergy.available(p)<thunderLaunchEnergy);
        if(t>=130 && t<=177 && StormParalysis.active(thunderCollision)) thunderParalysisTicks++;
        if(t==146) check("thunder_dash_impact_stops_and_hits_only_first",!StormThunderDash.active(p)
                && thunderCollision.getHealth()<220 && thunderBehind.getHealth()==220);
        if(t==177) {
            check("thunder_dash_pose_not_used_during_charge",dashPoseChargeSampled && !dashPoseInCharge);
            check("thunder_dash_pose_renders_forward_lean",dashPoseRendered && dashPoseLean>35f);
            check("thunder_dash_pose_recovers_after_impact",dashPoseRestored);
            System.out.println("STORM_THUNDER_QA_POSE lean="+dashPoseLean
                    +" chargeSampled="+dashPoseChargeSampled+" restored="+dashPoseRestored);
            check("thunder_dash_paralysis_30_ticks",thunderParalysisTicks>=29 && thunderParalysisTicks<=30
                    && !StormParalysis.active(thunderCollision));
            thunderCollision.discard();
            thunderBehind.discard();
        }
        if(t==184) {
            StormEnergy.clear(p);
            stand(p,30.5,.5,0);
            level.setBlockAndUpdate(new BlockPos(30,-60,4),Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(new BlockPos(30,-59,4),Blocks.STONE.defaultBlockState());
            thunderBehind=mob(p,30.5,8.5,0);
        }
        if(t==196) {
            // Keep aim/position exact through this collision fixture. Its pass point
            // is the actual swept impact, not coordinates many network ticks later.
            p.setPos(30.5,-60,.5);
            face(p,0);
            p.setOnGround(true);
            p.setDeltaMovement(Vec3.ZERO);
            Storm.handle(p,Storm.RIGHT_RELEASE);
            boolean launched=StormThunderDash.active(p);
            int steps=0;
            while(StormThunderDash.active(p) && steps++<8) StormThunderDash.tick(p);
            System.out.println("STORM_THUNDER_QA_WALL started="+launched+" steps="+steps+" stop="+p.position()
                    +" active="+StormThunderDash.active(p)+" protectedHp="+thunderBehind.getHealth());
            check("thunder_dash_wall_blocks_contact",launched && !StormThunderDash.active(p)
                    && p.getZ()>3.3 && p.getZ()<4 && thunderBehind.getHealth()==220
                    && !StormParalysis.active(thunderBehind));
        }
        if(t==230 || t==252) Storm.handle(p,Storm.RIGHT_RELEASE);
        if(t==210) {
            thunderBehind.discard();
            level.removeBlock(new BlockPos(30,-60,4),false);
            level.removeBlock(new BlockPos(30,-59,4),false);
        }
        if(t==218) {
            StormEnergy.clear(p);
            stand(p,40.5,.5,0);
        }
        if(t==232) {
            Vec3 before=p.position();
            p.setYRot(-72);
            p.setXRot(-28);
            StormThunderDash.tick(p);
            Vec3 after=p.position();
            check("thunder_dash_tracks_reticle_while_active",StormThunderDash.active(p)
                    && after.x-before.x>.55 && after.y-before.y>.25);
        }
        if(t==234) {
            boolean moving=StormThunderDash.active(p);
            p.setShiftKeyDown(true);
            StormThunderDash.tick(p);
            check("thunder_dash_sneak_cancels",moving && !StormThunderDash.active(p));
            p.setShiftKeyDown(false);
        }
        if(t==240) {
            StormEnergy.clear(p);
            stand(p,45.5,.5,0);
        }
        if(t==253) {
            check("thunder_dash_unobstructed_with_energy",StormThunderDash.active(p));
            StormEnergy.spend(p,StormEnergy.available(p));
        }
        if(t==255) check("thunder_dash_empty_energy_cancels",!StormThunderDash.active(p)
                && StormEnergy.percentage(p)==0);
        if(t==260) {
            StormEnergy.clear(p);
            StormParalysis.apply(p);
            double before=StormEnergy.available(p);
            Storm.handle(p,Storm.INFUSE);
            check("thunder_paralysis_blocks_storm_skill",Storm.infused(p) && StormEnergy.available(p)==before);
            SuperpowerUtil.removeSuperpower(p,Storm.ID);
            double x=p.getX(),z=p.getZ()+2;
            thunderTargets[0]=mob(p,x,z,0);
            thunderTargets[1]=mob(p,x+1.5,z,0);
            p.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,new ItemStack(Items.IRON_SWORD));
            p.attack(thunderTargets[0]);
            check("thunder_paralysis_blocks_weapon_attack",thunderTargets[0].getHealth()==220);
            p.connection.handlePlayerAction(new net.minecraft.network.protocol.game.ServerboundPlayerActionPacket(
                    net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action.DROP_ITEM,
                    BlockPos.ZERO,net.minecraft.core.Direction.DOWN));
            check("thunder_paralysis_blocks_drop",p.getMainHandItem().is(Items.IRON_SWORD));
            p.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,new ItemStack(Items.EGG,2));
            var use=p.gameMode.useItem(p,level,p.getMainHandItem(),net.minecraft.world.InteractionHand.MAIN_HAND);
            check("thunder_paralysis_blocks_item_use",use==net.minecraft.world.InteractionResult.FAIL
                    && p.getMainHandItem().is(Items.EGG) && p.getMainHandItem().getCount()==2);
            p.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,ItemStack.EMPTY);
            p.attack(thunderTargets[1]);
            check("thunder_paralysis_allows_empty_hand_attack",thunderTargets[1].getHealth()<220);
        }
        if(t==300) check("thunder_player_paralysis_expires",!StormParalysis.active(p));
        if(t==310) {
            for(Husk target:thunderTargets) if(target!=null) target.discard();
            stand(p,55.5,.5,0);
            SuperpowerUtil.addSuperpower(p,Storm.ID);
            StormEnergy.clear(p);
            Storm.handle(p,Storm.INFUSE);
            Storm.handle(p,Storm.Weather.INFUSED.ordinal());
            thunderHoldTarget=mob(p,55.5,2.5,0);
            thunderHoldTargetId=thunderHoldTarget.getId();
        }
        if(t==319) thunderHoldStartingEnergy=StormEnergy.available(p);
        if(t==380) {
            thunderHoldReleasedHealth=thunderHoldTarget.getHealth();
            thunderHoldReleasedEnergy=StormEnergy.available(p);
            System.out.println("STORM_THUNDER_QA_HOLD hp="+thunderHoldReleasedHealth
                    +" cost="+(thunderHoldStartingEnergy-thunderHoldReleasedEnergy));
            check("thunder_hold_repeats_real_melee_and_spends_energy",thunderHoldInputSampled
                    && thunderHoldReleasedHealth<=212 && thunderHoldReleasedEnergy<=thunderHoldStartingEnergy-5);
        }
        if(t==400) {
            check("thunder_release_stops_repeated_melee",thunderHoldTarget.getHealth()==thunderHoldReleasedHealth
                    && StormEnergy.available(p)>=thunderHoldReleasedEnergy);
            thunderHoldTarget.discard();
        }
        if(t==405) {
            level.setDayTime(13300);
            StormEnergy.clear(p);
            stand(p,68.5,.5,0);
            infusionMeleePrimary=mob(p,68.5,2.65,0);
        }
        if(t==420) p.attack(infusionMeleePrimary);
        if(t==435) infusionMeleeSecond=mob(p,71.1,3.45,0);
        if(t==442) p.attack(infusionMeleePrimary);
        if(t==452) {
            infusionMeleePrimary.discard();
            infusionMeleeSecond.discard();
            stand(p,84.5,.5,0);
            Storm.handle(p,Storm.Weather.LIGHTNING.ordinal());
            infusionSkyTarget=mob(p,84.5,10,0);
        }
        if(t==462) Storm.handle(p,Storm.RIGHT_PRESS);
        if(t>462 && t<519 && (t-462)%4==0) Storm.handle(p,Storm.RIGHT_KEEP);
        if(t==516) {
            infusionSkyTarget.moveTo(84.5,-60,10,0,0);
            infusionSkyTarget.setDeltaMovement(Vec3.ZERO);
            WeatherEffects.freeze(infusionSkyTarget);
        }
        if(t==519) {
            // Recenter and aim at the actual frozen torso during the release, not at the
            // possibly stale position/view from integrated-client movement packets.
            p.setPos(84.5,-60,.5);
            p.setDeltaMovement(Vec3.ZERO);
            Vec3 to=infusionSkyTarget.getBoundingBox().getCenter().subtract(p.getEyePosition());
            face(p,(float)-Math.toDegrees(Math.atan2(to.y,to.horizontalDistance())));
            Vec3 aim=StormRight.aim(p);
            boolean aimed=infusionSkyTarget.getBoundingBox().inflate(.25).contains(aim);
            boolean frozen=infusionSkyTarget.hasEffect(WeatherEffects.ICE.get());
            infusionSkyPreReleaseHp=infusionSkyTarget.getHealth();
            double before=StormEnergy.available(p);
            Storm.handle(p,Storm.RIGHT_RELEASE);
            double cost=before-StormEnergy.available(p);
            infusionSkyAimedFrozen=aimed && frozen && Math.abs(cost-8)<1e-6;
            System.out.println("STORM_LEGACY_ICE_QA_RELEASE aim="+aim+" player="+p.position()
                    +" target="+infusionSkyTarget.position()+" aimed="+aimed+" frozen="+frozen
                    +" hp="+infusionSkyPreReleaseHp+" cost="+cost);
        }
        if(t==530) {
            // Sample before the first periodic ICE damage (t546). An empty storm can
            // otherwise look like a hit from the target losing three cold ticks by t609.
            infusionSkyEarlyDamage=infusionSkyPreReleaseHp-infusionSkyTarget.getHealth();
            infusionSkyEarlyShattered=!infusionSkyTarget.hasEffect(WeatherEffects.ICE.get());
            System.out.println("STORM_LEGACY_ICE_QA_EARLY damage="+infusionSkyEarlyDamage
                    +" shattered="+infusionSkyEarlyShattered+" target="+infusionSkyTarget.position());
        }
        if(t==569) {
            stand(p,102.5,.5,0);
            infusionLanceTarget=mob(p,102.5,9.0,0);
        }
        if(t>=577 && t<594 && (t-577)%2==0) {
            // Face the test target after teleportation, independent of arriving movement packets.
            p.setPos(102.5,-60,.5);
            p.setDeltaMovement(Vec3.ZERO);
            Vec3 to=infusionLanceTarget.getBoundingBox().getCenter().subtract(p.getEyePosition());
            p.setYRot((float)Math.toDegrees(Math.atan2(-to.x,to.z)));
            p.setXRot((float)-Math.toDegrees(Math.atan2(to.y,to.horizontalDistance())));
            Storm.handle(p,Storm.FIRE);
        }
        if(t==595) Storm.handle(p,Storm.RELEASE);
        if(t==609) {
            int expected=0;
            for (StormInfusionFx.Kind kind:List.of(StormInfusionFx.Kind.AURA_ON,StormInfusionFx.Kind.MELEE,
                    StormInfusionFx.Kind.CHAIN,StormInfusionFx.Kind.DASH_START,StormInfusionFx.Kind.DASH_STEP,
                    StormInfusionFx.Kind.DASH_HIT,StormInfusionFx.Kind.SKY_CHARGE,StormInfusionFx.Kind.SKY_STRIKE,
                    StormInfusionFx.Kind.THUNDER_LANCE))
                expected|=1<<kind.ordinal();
            check("thunder_infusion_fx_receives_distinct_gameplay_cues",(infusionFxSeen&expected)==expected);
            check("thunder_infusion_fx_melee_and_chain_captured",(infusionFxPictures&(PICTURE_MELEE|PICTURE_CHAIN))
                    ==(PICTURE_MELEE|PICTURE_CHAIN));
            check("thunder_infusion_fx_dash_wake_and_impact_captured",(infusionFxPictures&(PICTURE_DASH_WAKE|PICTURE_DASH_IMPACT))
                    ==(PICTURE_DASH_WAKE|PICTURE_DASH_IMPACT));
            check("thunder_infusion_fx_sky_charge_and_strike_capture_rendered",
                    (infusionFxPictures&(PICTURE_SKY_CHARGE|PICTURE_SKY_STRIKE))==(PICTURE_SKY_CHARGE|PICTURE_SKY_STRIKE)
                    && infusionSharedSegments>0);
            check("thunder_infusion_fx_sky_still_hits_existing_zone",infusionSkyAimedFrozen
                    && infusionSkyEarlyDamage>0 && infusionSkyTarget.getHealth()<220);
            System.out.println("STORM_RECHARGE_QA_LEGACY_ICE hp="+infusionSkyTarget.getHealth()
                    +" frozen="+infusionSkyTarget.hasEffect(WeatherEffects.ICE.get()));
            System.out.println("STORM_LEGACY_ICE_QA health="+infusionSkyTarget.getHealth()
                    +" frozen="+infusionSkyTarget.hasEffect(WeatherEffects.ICE.get()));
            check("thunder_infusion_sky_preserves_old_ice_shatter",infusionSkyAimedFrozen && infusionSkyEarlyShattered
                    && infusionSkyEarlyDamage>infusionSkyTarget.getMaxHealth()*.20f
                    && !infusionSkyTarget.hasEffect(WeatherEffects.ICE.get()) && infusionSkyTarget.getHealth()<176);
            check("thunder_infusion_fx_aura_and_lance_captured",(infusionFxPictures&(PICTURE_AURA|PICTURE_LANCE))
                    ==(PICTURE_AURA|PICTURE_LANCE) && infusionLanceTarget.getHealth()<220);
            System.out.println("STORM_INFUSION_FX_SUMMARY cues="+infusionFxSeen+"/"+expected
                    +" pictures="+infusionFxPictures+"/255 maxSharedSegments="+infusionSharedSegments);
            infusionSkyTarget.discard();
            infusionLanceTarget.discard();
        }
        if(t>=610) testRecharge(p,t);
    }

    private static void hoverForRecharge(ServerPlayer p,double y) {
        // Use vanilla flight (also synced to the client) in the real packet and render checks.
        p.getAbilities().mayfly=true;
        p.getAbilities().flying=true;
        p.connection.teleport(118.5,y,.5,0,0);
        face(p,0);
        p.setOnGround(false);
        p.setDeltaMovement(Vec3.ZERO);
        p.fallDistance=0;
        p.onUpdateAbilities();
    }

    private static void checkRechargeTravelStart(ServerPlayer p,String id,double y,boolean flying) {
        // Same-tick fixtures exercise the server gate without racing position packet ACKs.
        p.setPos(118.5,y,.5);
        face(p,0);
        p.getAbilities().flying=flying;
        p.setOnGround(!flying);
        p.setDeltaMovement(Vec3.ZERO);
        double before=StormEnergy.available(p);
        Storm.handle(p,Storm.RECHARGE_PRESS);
        check(id,Storm.rechargeTraveling(p) && StormEnergy.available(p)==before);
        Storm.handle(p,Storm.RECHARGE_RELEASE);
    }

    private static void checkRechargeDenied(ServerPlayer p,String id,double y,boolean flying) {
        // All denial fixtures are evaluated synchronously against the exact server position.
        // Do not send intermediate teleports that can race the integrated client's ACK and move packets.
        p.setPos(118.5,y,.5);
        face(p,0);
        p.getAbilities().flying=flying;
        p.setOnGround(!flying);
        p.setDeltaMovement(Vec3.ZERO);
        double before=StormEnergy.available(p);
        Storm.handle(p,Storm.RECHARGE_PRESS);
        boolean started=Storm.charging(p);
        double after=StormEnergy.available(p);
        boolean samePosition=Math.abs(p.getY()-y)<.001;
        System.out.println("STORM_RECHARGE_QA_DENIAL "+id+" expectedY="+y+" pos="+p.position()
                +" flying="+p.getAbilities().flying+" supported="+p.onGround()+" started="+started
                +" energy="+before+"->"+after);
        check(id,samePosition && !started && after==before && before>0 && before<StormEnergy.MAX);
        if(started) Storm.handle(p,Storm.RECHARGE_RELEASE); // Isolate later assertions if this one failed.
    }

    private static void testRecharge(ServerPlayer p,int t) {
        if(t==610) {
            p.serverLevel().setDayTime(10800);
            StormEnergy.clear(p);
            StormEnergy.spend(p,75);
            Storm.handle(p,Storm.Weather.LIGHTNING.ordinal());
        }
        if(t==616) {
            checkRechargeTravelStart(p,"thunder_recharge_launches_from_surface",-60,false);
            // Standing on a tower inside the band is not a valid stationary recharge.
            BlockPos ledge=new BlockPos(118,(int)RECHARGE_QA_HEIGHT-1,0);
            var level=p.serverLevel();
            var previous=level.getBlockState(ledge);
            level.setBlockAndUpdate(ledge,Blocks.STONE.defaultBlockState());
            checkRechargeDenied(p,"thunder_recharge_denies_platform_at_cloud_height",RECHARGE_QA_HEIGHT,false);
            level.setBlockAndUpdate(ledge,previous);
            checkRechargeTravelStart(p,"thunder_recharge_begins_climb_below_band",179,true);
            checkRechargeTravelStart(p,"thunder_recharge_begins_descent_above_band",185,true);
            checkRechargeTravelStart(p,"thunder_recharge_begins_descent_inside_cloud_deck",192,true);
            BlockPos roof=new BlockPos(118,172,0);
            previous=level.getBlockState(roof);
            level.setBlockAndUpdate(roof,Blocks.STONE.defaultBlockState());
            checkRechargeDenied(p,"thunder_recharge_denies_blocked_vertical_approach",160,true);
            level.setBlockAndUpdate(roof,previous);
            var nether=p.getServer().getLevel(Level.NETHER);
            var probe=nether==null?null:new ServerPlayer(p.getServer(),nether,
                    new com.mojang.authlib.GameProfile(UUID.randomUUID(),"StormQAProbe"));
            check("thunder_recharge_overworld_only",Storm.inRechargeDimension(p)
                    && probe!=null && !Storm.inRechargeDimension(probe));
            hoverForRecharge(p,RECHARGE_QA_HEIGHT);
            rechargeTarget=mob(p,118.5,RECHARGE_QA_HEIGHT,2.5,0);
            // Keep the real server attack target, but don't obscure the posed player in the screenshot.
            rechargeTarget.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                    net.minecraft.world.effect.MobEffects.INVISIBILITY,90,0,false,false,false));
        }
        if(t==620) {
            rechargeAnchor=p.position();
            rechargeBefore=StormEnergy.available(p);
            p.setHealth(p.getMaxHealth()); // Isolate self-damage from regeneration after prior combat.
            rechargeHp=p.getHealth();
            Storm.handle(p,Storm.RECHARGE_PRESS);
            check("thunder_recharge_starts_without_immediate_gain",Storm.charging(p)
                    && p.getAbilities().flying && !p.onGround() && Math.abs(p.getY()-RECHARGE_QA_HEIGHT)<.25
                    && StormEnergy.available(p)==rechargeBefore);
        }
        if(t>620 && t<RECHARGE_QA_RELEASE && (t-620)%4==0) Storm.handle(p,Storm.RECHARGE_KEEP);
        if(t==627) {
            p.move(net.minecraft.world.entity.MoverType.PLAYER,new Vec3(.72,.3,.35));
            p.connection.handleMovePlayer(new net.minecraft.network.protocol.game.ServerboundMovePlayerPacket.Pos(
                    rechargeAnchor.x+.7,rechargeAnchor.y+.3,rechargeAnchor.z+.25,false));
            check("thunder_recharge_blocks_authoritative_movement",p.position().distanceToSqr(rechargeAnchor)<1e-6);
            p.attack(rechargeTarget);
            Storm.handle(p,Storm.FIRE);
            check("thunder_recharge_blocks_melee_and_skill_attack",Storm.charging(p) && rechargeTarget.getHealth()==220);
        }
        if(t==649) {
            check("thunder_recharge_cloud_warmup_has_no_energy_gain",Storm.charging(p)
                    && StormEnergy.available(p)==rechargeBefore);
        }
        if(t==650) check("thunder_recharge_first_gain_at_30_ticks",StormEnergy.available(p)>rechargeBefore);
        if(t==660) {
            check("thunder_recharge_gains_only_while_held",Storm.charging(p) && StormEnergy.available(p)>rechargeBefore+10);
            System.out.println("STORM_RECHARGE_HEALTH start="+rechargeHp+" now="+p.getHealth()+" hurtTime="+p.hurtTime);
            check("thunder_recharge_lightning_does_no_self_damage",p.getHealth()==rechargeHp);
        }
        if(t==RECHARGE_QA_RELEASE) {
            rechargeReleased=StormEnergy.available(p);
            Storm.handle(p,Storm.RECHARGE_RELEASE);
            check("thunder_recharge_stops_on_release",!Storm.charging(p)
                    && StormEnergy.available(p)==rechargeReleased);
        }
        if(t==RECHARGE_QA_RELEASE+1) rechargeIdleStart=StormEnergy.available(p);
        if(t==684) {
            double idleEnd=StormEnergy.available(p);
            System.out.println("STORM_RECHARGE_QA_IDLE release="+rechargeReleased+" idleStart="+rechargeIdleStart
                    +" idleEnd="+idleEnd+" active="+Storm.charging(p)+" pos="+p.position());
            check("thunder_recharge_idle_after_release_stays_flat",!Storm.charging(p)
                    && rechargeIdleStart==rechargeReleased && idleEnd==rechargeIdleStart);
        }
        if(t==686) {
            Vec3 from=p.position();
            p.move(net.minecraft.world.entity.MoverType.PLAYER,new Vec3(.25,.21,0));
            check("thunder_recharge_movement_restored",p.getAbilities().flying && p.getY()>from.y+.15
                    && p.position().distanceToSqr(from)>.03);
        }
        if(t==687) {
            check("thunder_recharge_visual_pose_lightning_frame",rechargeFrame);
            check("thunder_recharge_raises_both_palms_above_shoulders",rechargeBothPalmsRaised);
            check("thunder_recharge_bolt_lands_on_both_rendered_palms",rechargeBoltsHitBothPalms);
            check("thunder_recharge_right_vertical_gauge_fills_up",rechargeGaugeFillsUp);
            check("thunder_recharge_cloud_leaders_before_first_strike",rechargeCloudLit);
            check("thunder_recharge_visual_uses_a_native_cloud_source",rechargeCloudSourced);
            check("thunder_recharge_native_cloud_before_strike",rechargeCloudBeforeLightning);
            check("thunder_recharge_lightning_starts_at_rendered_cloud_bottom",rechargeLightningFromCloudBase);
            System.out.println("STORM_RECHARGE_QA_DENSITY_PEAK "+rechargeDensityPeak);
            check("thunder_recharge_draws_many_independent_cloud_bolts",rechargeDenseLightning);
            rechargeTarget.removeEffect(net.minecraft.world.effect.MobEffects.INVISIBILITY);
            rechargeTarget.setInvisible(false);
            hoverForRecharge(p,RECHARGE_QA_HEIGHT);
        }
        if(t==691) {
            // Recenter both server entities this tick and aim at the target's chest.
            p.setPos(118.5,RECHARGE_QA_HEIGHT,.5);
            p.setDeltaMovement(Vec3.ZERO);
            rechargeTarget.moveTo(118.5,RECHARGE_QA_HEIGHT,2.5,0,0);
            rechargeTarget.setDeltaMovement(Vec3.ZERO);
            Vec3 to=rechargeTarget.getBoundingBox().getCenter().subtract(p.getEyePosition());
            face(p,(float)-Math.toDegrees(Math.atan2(to.y,to.horizontalDistance())));
            boolean aimed=Storm.aim(p)==rechargeTarget;
            double before=StormEnergy.available(p);
            float hp=rechargeTarget.getHealth();
            Storm.handle(p,Storm.FIRE);
            Storm.handle(p,Storm.RELEASE);
            rechargeAfterHit=StormEnergy.available(p);
            System.out.println("STORM_RECHARGE_QA_ATTACK aimed="+aimed+" active="+Storm.charging(p)
                    +" mode="+Storm.mode(p)+" player="+p.position()+" target="+rechargeTarget.position()
                    +" targetHealth="+hp+"->"+rechargeTarget.getHealth()+" energy="+before+"->"+rechargeAfterHit);
            check("thunder_recharge_attack_restored",aimed && rechargeTarget.getHealth()<hp && rechargeAfterHit<before);
        }
        if(t==698) {
            System.out.println("STORM_RECHARGE_QA_POSE_TAIL "+rechargePoseTail);

            check("thunder_recharge_pose_recovers_after_release",rechargePoseReleased);
        }
        if(t==699) {
            hoverForRecharge(p,RECHARGE_QA_HEIGHT);
            Storm.handle(p,Storm.RECHARGE_PRESS);
            check("thunder_recharge_second_press_starts",Storm.charging(p));
        }
        if(t>699 && t<=723 && (t-699)%4==0) Storm.handle(p,Storm.RECHARGE_KEEP); // A heartbeat keeps it alive past cloud warm-up; then let it expire.
        if(t==738) check("thunder_recharge_timeout_stops_missing_heartbeat",!Storm.charging(p)
                && StormEnergy.available(p)>rechargeAfterHit);
        if(t==746) {
            StormEnergy.clear(p);
            StormEnergy.spend(p,8);
            hoverForRecharge(p,RECHARGE_QA_HEIGHT);
            Storm.handle(p,Storm.RECHARGE_PRESS);
        }
        if(t>746 && t<786 && (t-746)%4==0) Storm.handle(p,Storm.RECHARGE_KEEP);
        if(t==789) check("thunder_recharge_stops_at_full",!Storm.charging(p) && StormEnergy.available(p)==100);
        if(t==790) {
            StormEnergy.spend(p,10);
            hoverForRecharge(p,RECHARGE_QA_HEIGHT);
            rechargeKeyBefore=StormEnergy.available(p);
            Storm.handle(p,Storm.RECHARGE_PRESS);
            check("thunder_recharge_cancel_test_started",Storm.charging(p));
        }
        if(t==798) {
            Storm.handle(p,Storm.RECHARGE_RELEASE);
            check("thunder_recharge_cancel_no_gain",!Storm.charging(p) && StormEnergy.available(p)==rechargeKeyBefore);
        }
        if(t==805) {
            StormEnergy.clear(p);
            StormEnergy.spend(p,60);
            rechargeKeyBefore=StormEnergy.available(p);
            hoverForRecharge(p,RECHARGE_QA_HEIGHT);
        }
        if(t==851) {
            rechargeKeyServerBeforeRelease=p.serverLevel().getGameTime();
            check("thunder_recharge_real_key_starts_and_keeps",Storm.charging(p)
                    && StormEnergy.available(p)>rechargeKeyBefore+10);
        }
        if(t==878) {
            long actualRelease=Storm.lastRechargeRelease(p);
            System.out.println("STORM_RECHARGE_QA_KEY rawServerEdge="+actualRelease
                    +" after="+rechargeKeyServerBeforeRelease+" active="+Storm.charging(p)
                    +" energy="+StormEnergy.available(p));
            // A keep timeout alone cannot satisfy this assertion: require a real key-up packet.
            check("thunder_recharge_real_key_stops_on_release",!Storm.charging(p)
                    && p.getAbilities().flying && actualRelease>rechargeKeyServerBeforeRelease
                    && StormEnergy.available(p)>rechargeKeyBefore+10);
        }
        if(t==884) {
            StormEnergy.clear(p);
            StormEnergy.spend(p,75);
            ascentBefore=StormEnergy.available(p);
            hoverForRecharge(p,192);
        }
        if(t==886) Storm.handle(p,Storm.RECHARGE_PRESS);
        if(t>886 && t<906 && (t-886)%4==0) Storm.handle(p,Storm.RECHARGE_KEEP);
        if(t==907) {
            check("thunder_recharge_descends_to_band_without_early_gain",Storm.nearRechargeClouds(p)
                    && !Storm.rechargeTraveling(p) && Storm.charging(p)
                    && StormEnergy.available(p)==ascentBefore);
            Storm.handle(p,Storm.RECHARGE_RELEASE);
        }
        if(t==913) {
            hoverForRecharge(p,RECHARGE_QA_ASCENT_Y);
            // Have Storm's existing flight permission but don't activate flight manually.
            p.getAbilities().flying=false;
            p.onUpdateAbilities();
            ascentCancelEnergy=StormEnergy.available(p);
            ascentCancelPreviousRelease=Storm.lastRechargeRelease(p);
            ascentCancelPeak=p.getY();
        }
        if(t>=RECHARGE_QA_CANCEL_PRESS && t<=938) {
            if(Storm.rechargeTraveling(p)) {
                ascentCancelTravel|=p.getY()>RECHARGE_QA_ASCENT_Y+1;
                ascentCancelPeak=Math.max(ascentCancelPeak,p.getY());
            }
            // Use the real server key-up edge: one final climb step can race the client's key release.
            if(Storm.lastRechargeRelease(p)>ascentCancelPreviousRelease
                    && !Storm.rechargeTraveling(p) && !Storm.charging(p)) {
                if(ascentCancelReleasePos==null) {
                    ascentCancelReleasePos=p.position();
                    ascentCancelSyncTick=p.serverLevel().getGameTime();
                }
                ascentCancelStayedPut&=p.position().distanceToSqr(ascentCancelReleasePos)<.06
                        && p.getDeltaMovement().y<=.02;
            }
        }
        if(t==938) {
            boolean released=Storm.lastRechargeRelease(p)>ascentCancelPreviousRelease
                    && !Storm.rechargeTraveling(p) && !Storm.charging(p);
            System.out.println("STORM_RECHARGE_QA_ASCENT_CANCEL rising="+ascentCancelTravel
                    +" released="+released+" peak="+ascentCancelPeak+" finalY="+p.getY()
                    +" velocity="+p.getDeltaMovement()+" energy="+ascentCancelEnergy+"->"+StormEnergy.available(p));
            check("thunder_recharge_real_key_cancels_mid_ascent",ascentCancelTravel && released
                    && StormEnergy.available(p)==ascentCancelEnergy && p.getY()<180);
            check("thunder_recharge_ascent_cancel_leaves_no_upward_impulse",ascentCancelTravel && released
                    && ascentCancelReleasePos!=null && p.serverLevel().getGameTime()-ascentCancelSyncTick>=5
                    && ascentCancelStayedPut);
        }
        if(t==942) {
            StormEnergy.clear(p);
            StormEnergy.spend(p,75);
            ascentBefore=StormEnergy.available(p);
            var level=p.serverLevel();
            rechargePlatformPrevious=level.getBlockState(RECHARGE_QA_TAKEOFF_BLOCK);
            level.setBlockAndUpdate(RECHARGE_QA_TAKEOFF_BLOCK,Blocks.STONE.defaultBlockState());
            hoverForRecharge(p,RECHARGE_QA_ASCENT_Y);
            p.getAbilities().flying=false;
            p.setOnGround(true);
            p.onUpdateAbilities();
            ascentPreviousRelease=Storm.lastRechargeRelease(p);
        }
        if(t==RECHARGE_QA_ASCENT_PRESS-1) {
            ascentGroundedBeforePress=!p.getAbilities().flying && p.onGround()
                    && Math.abs(p.getY()-RECHARGE_QA_ASCENT_Y)<.05
                    && p.serverLevel().getBlockState(RECHARGE_QA_TAKEOFF_BLOCK).is(Blocks.STONE);
        }
        if(t>=RECHARGE_QA_ASCENT_PRESS && t<RECHARGE_QA_ASCENT_RELEASE) {
            boolean traveling=Storm.rechargeTraveling(p),charging=Storm.charging(p);
            long time=p.serverLevel().getGameTime();
            if(ascentStarted<0 && (traveling || charging)) ascentStarted=time;
            long age=ascentStarted<0?0:time-ascentStarted;
            if(traveling) {
                ascentTravelSeen|=p.getY()>RECHARGE_QA_ASCENT_Y+2;
                if(age>=Storm.RECHARGE_WARMUP && !Storm.nearRechargeClouds(p)
                        && StormEnergy.available(p)==ascentBefore) ascentStillTravelingAfterWarmup=true;
            }
            boolean atBand=Storm.nearRechargeClouds(p);
            if(charging && !traveling && atBand) ascentArrived=true;
            if(StormEnergy.available(p)>ascentBefore) {
                ascentGainOnlyAtBand&=atBand && !traveling && age>=Storm.RECHARGE_WARMUP-1;
            }
        }
        if(t==RECHARGE_QA_ASCENT_RELEASE-4) {
            System.out.println("STORM_RECHARGE_QA_ASCENT travel="+ascentTravelSeen+" arrived="+ascentArrived
                    +" crossedWarmup="+ascentStillTravelingAfterWarmup+" cloudEarly="+ascentCloudBeforeBand
                    +" firstStrike="+ascentStrikeSeen+" earlyStrike="+ascentEarlyStrike+" clientAtBand="+ascentClientReachedBand
                    +" y="+p.getY()+" energy="+ascentBefore+"->"+StormEnergy.available(p));
            check("thunder_recharge_real_key_takes_off_from_solid_platform_then_hovers",ascentGroundedBeforePress
                    && ascentTravelSeen && ascentArrived && Storm.nearRechargeClouds(p)
                    && !Storm.rechargeTraveling(p) && Storm.charging(p));
            check("thunder_recharge_waits_for_cloud_height_even_after_warmup",ascentStillTravelingAfterWarmup
                    && ascentGainOnlyAtBand && StormEnergy.available(p)>ascentBefore+8);
            check("thunder_recharge_real_key_clouds_render_while_still_climbing",ascentCloudBeforeBand
                    && ascentClientReachedBand);
            check("thunder_recharge_no_lightning_until_climb_reaches_cloud_band",ascentStrikeSeen && !ascentEarlyStrike);
            check("thunder_recharge_ascent_preserves_survival_and_existing_flight_permission",
                    p.getAbilities().mayfly && p.getAbilities().flying && !p.isCreative() && !p.isSpectator());
        }
        if(t==1048) {
            check("thunder_recharge_real_key_releases_after_automatic_arrival",ascentArrived && !Storm.charging(p)
                    && !Storm.rechargeTraveling(p) && Storm.lastRechargeRelease(p)>ascentPreviousRelease);
        }
        if(t==1053) {
            rechargeTarget.discard();
            if(rechargePlatformPrevious!=null)
                p.serverLevel().setBlockAndUpdate(RECHARGE_QA_TAKEOFF_BLOCK,rechargePlatformPrevious);
        }
        if(t==RECHARGE_QA_REUSE_PLACE) {
            StormEnergy.clear(p);
            StormEnergy.spend(p,75);
            placeCloudSelectionFixture(p,rechargeReuseSpot);
        }
        if(t==RECHARGE_QA_REUSE_PRESS || t==RECHARGE_QA_PULL_PRESS) Storm.handle(p,Storm.RECHARGE_PRESS);
        if(t>RECHARGE_QA_REUSE_PRESS && t<RECHARGE_QA_REUSE_RELEASE && (t-RECHARGE_QA_REUSE_PRESS)%4==0
                || t>RECHARGE_QA_PULL_PRESS && t<RECHARGE_QA_PULL_RELEASE && (t-RECHARGE_QA_PULL_PRESS)%4==0)
            Storm.handle(p,Storm.RECHARGE_KEEP);
        if(t==RECHARGE_QA_REUSE_RELEASE || t==RECHARGE_QA_PULL_RELEASE) Storm.handle(p,Storm.RECHARGE_RELEASE);
        if(t==RECHARGE_QA_PULL_PLACE) {
            StormEnergy.clear(p);
            StormEnergy.spend(p,75);
            placeCloudSelectionFixture(p,rechargePullSpot);
        }
        if(t==1233) {
            System.out.println("STORM_RECHARGE_QA_CLOUD_SELECTION natural="+rechargeReuseSpot
                    +" initiallyCovered="+rechargeReuseInitiallyCovered+" reusedUnshifted="+rechargeReusedNative
                    +" naturalStrike="+rechargeReusedStrike+" clear="+rechargePullSpot+" initiallyClear="+rechargePullInitiallyClear
                    +" moved="+rechargePulledNative+" movedStrike="+rechargePulledStrike+" retained="+rechargePulledCloudRetained);
            check("thunder_recharge_reuses_existing_overhead_cloud_without_moving_banks",rechargeReuseSpot!=null
                    && rechargeReuseInitiallyCovered && rechargeReusedNative);
            check("thunder_recharge_reused_cloud_has_an_exact_strike_origin",rechargeReusedStrike);
            check("thunder_recharge_clear_sky_pulls_native_cloud_and_strikes_from_it",rechargePullSpot!=null
                    && rechargePullInitiallyClear && rechargePulledNative && rechargePulledStrike);
            check("thunder_recharge_moved_cloud_remains_after_release",rechargePulledCloudRetained);
            p.getAbilities().flying=false;
            p.onUpdateAbilities();
            stand(p,118.5,.5,0);
            System.out.println("STORM_THUNDER_QA_DONE failures="+fails);
            System.out.println("STORM_QA_DONE failures="+fails);
            done=true;
        }
    }

    private static void placeCloudSelectionFixture(ServerPlayer p,Vec3 spot) {
        if(spot==null)spot=new Vec3(118.5,RECHARGE_QA_HEIGHT,.5);
        p.getAbilities().mayfly=true;
        p.getAbilities().flying=true;
        p.connection.teleport(spot.x,spot.y,spot.z,0,0);
        p.setOnGround(false);
        p.setDeltaMovement(Vec3.ZERO);
        p.fallDistance=0;
        p.onUpdateAbilities();
    }

    private static boolean startsWith(List<Integer> actual,List<Integer> prefix) {
        return actual.size()>=prefix.size() && actual.subList(0,prefix.size()).equals(prefix);
    }

    @SubscribeEvent public static void test(TickEvent.ServerTickEvent e){
        if(!ON||done||e.phase!=TickEvent.Phase.END)return;
        var ps=e.getServer().getPlayerList().getPlayers();if(ps.isEmpty())return;
        var p=ps.get(0);var l=p.serverLevel();int t=++ticks;
        if(NATIVE_CLOUD_ONLY) {
            if(t<32)return;
            if(t==32) {
                l.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false,e.getServer());
                l.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false,e.getServer());
                l.setDayTime(10800);
                stand(p,118.5,.5,0);
                check("thunder_recharge_cloud_fixture_storm_power_granted",SuperpowerUtil.addSuperpower(p,Storm.ID)
                        && Storm.powered(p));
                System.out.println("STORM_RECHARGE_QA_MODE native_cloud_only");
                ticks=1054;
                return;
            }
            testRecharge(p,t);
            return;
        }
        if(THUNDER_ONLY) {
            testThunder(e,p,t);
            return;
        }
        // Legacy tests isolate their combat and long-hold assertions from the new energy budget.
        if(Storm.powered(p)) StormEnergy.clear(p);
        if(BLIZZARD_ONLY) {
            testBlizzard(e,p,t);
            return;
        }
        if(SKY_ONLY && t==1) {
            l.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false,e.getServer());
            l.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false,e.getServer());
            l.getGameRules().getRule(GameRules.RULE_WEATHER_CYCLE).set(false,e.getServer());
            l.setDayTime(6000);
            l.setWeatherParameters(6000,0,false,false);
            SuperpowerUtil.addSuperpower(p,Storm.ID);
            stand(p,60.5,.5,0);
            target=mob(p,60.5,9,0);
            side=mob(p,63.5,9,0);
            ticks=1018;
            return;
        }

        if(t==32){
            l.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false,e.getServer());
            stand(p,.5,.5,0);
            check("gene_available",XGene.isXGenePower(Storm.ID)&&List.of(GeneSurvey.Lineage.mutantPool()).contains(GeneSurvey.Lineage.STORM)
                &&SuperpowerUtil.addSuperpower(p,Storm.ID)&&Storm.powered(p));
            target=mob(p,.5,9,0);
            side=mob(p,2.5,9,0);
        }
        if(t==40) {
            p.attack(target);
            check("melee_cancel",target.getHealth()==220);
            p.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,new ItemStack(Items.STICK));
            Storm.handle(p,Storm.FIRE);
            check("empty_only",target.getHealth()==220 && !target.hasEffect(WeatherEffects.CHILL.get()));
            p.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,ItemStack.EMPTY);
            BlockPos wall=new BlockPos(0,-59,4);
            l.setBlockAndUpdate(wall,Blocks.STONE.defaultBlockState());
            Storm.handle(p,Storm.FIRE);
            check("wall",target.getHealth()==220 && !target.hasEffect(WeatherEffects.CHILL.get()));
            l.removeBlock(wall,false);
        }
        if(t==80) {
            stand(p,.5,.5,0);
            Storm.handle(p,Storm.FIRE);
            check("snow_in_flight",!target.hasEffect(WeatherEffects.CHILL.get()));
            chilled=target;
            target=mob(p,-3.5,9,0);
            target.getAttribute(Attributes.ARMOR).setBaseValue(20);
            target.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.DAMAGE_RESISTANCE,140,3));
            WeatherEffects.freeze(target);
            check("freeze",target.hasEffect(WeatherEffects.ICE.get()));
            check("slow",target.getAttributeValue(Attributes.MOVEMENT_SPEED)<.12);
        }
        if(t>80 && t<=110 && t%2==0) Storm.handle(p,Storm.FIRE);
        if(t==112) Storm.handle(p,Storm.RELEASE);
        if(t==98) {
            check("chill_no_impact",chilled.getHealth()==220 && !chilled.hasEffect(WeatherEffects.ICE.get()));
            check("chill_debuffs",chilled.hasEffect(WeatherEffects.CHILL.get())
                    && !chilled.hasEffect(net.minecraft.world.effect.MobEffects.DIG_SLOWDOWN)
                    && chilled.getAttributeValue(Attributes.MOVEMENT_SPEED)<.18);
        }
        // Refresh within the 40-tick tail to verify continuous growth; stop at 280 for expiry.
        if(t>=120 && t<=280 && (t-120)%20==0) WeatherEffects.chill(chilled,p);
        if(t==168) chilled.setPos(-15,-60,9);
        if(t>=116 && t<=316 && (t-116)%20==0) {
            int hits=(t-96)/20;
            int loss=0;
            for(int i=0;i<hits;i++) loss+=Math.min(4,1+i/2);
            if(chilled.getHealth()!=220-loss) System.out.println("Chill health "+chilled.getHealth()+" expected "+(220-loss));
            check("chill_pulse_"+hits,chilled.getHealth()==220-loss);
        }
        if(t==323) {
            var block=Blocks.STONE.defaultBlockState();
            var pos=p.blockPosition().below();
            float speed=p.getDigSpeed(block,pos);
            double attack=p.getAttributeValue(Attributes.ATTACK_SPEED);
            WeatherEffects.chill(p,p);
            check("chill_integrated_fatigue",!p.hasEffect(net.minecraft.world.effect.MobEffects.DIG_SLOWDOWN)
                    && Math.abs(p.getDigSpeed(block,pos)-speed*.30)<.001
                    && Math.abs(p.getAttributeValue(Attributes.ATTACK_SPEED)-attack*.80)<.001);
            p.removeEffect(WeatherEffects.CHILL.get());
            check("chill_cleanse",p.getDigSpeed(block,pos)==speed && p.getAttributeValue(Attributes.ATTACK_SPEED)==attack);
            check("chill_expired",!chilled.hasEffect(WeatherEffects.CHILL.get())
                    && !chilled.hasEffect(net.minecraft.world.effect.MobEffects.DIG_SLOWDOWN));
            chilled.discard();
        }
        if(t==109) check("cold_not_early",target.getHealth()==220);
        if(t==111) {
            check("cold_5_percent",target.getHealth()==209);
            target.setPos(1.2,-60,9);
        }
        if(t==114) {
            target.setDeltaMovement(0,.4,0);
            net.minecraftforge.common.ForgeHooks.onLivingJump(target);
            check("jump_limit",target.getDeltaMovement().y<.15);
            target.setDeltaMovement(Vec3.ZERO);
        }
        if(t==117) {
            check("still_frozen",target.hasEffect(WeatherEffects.ICE.get()));
            side.hurt(target.damageSources().mobAttack(target),1);
        }
        if(t==120) {
            check("shatter_20_percent",!target.hasEffect(WeatherEffects.ICE.get()) && target.getHealth()==165);
            WeatherEffects.freeze(target);
            check("immunity",!target.hasEffect(WeatherEffects.ICE.get()));
        }
        if(t==176) {
            WeatherEffects.freeze(target);
            check("immune_until_60",!target.hasEffect(WeatherEffects.ICE.get()));
        }
        // Recenter on the row of targets before the ray and projectile tests.
        if(t==170) stand(p,.5,.5,0);
        if(t>=170 && t<380) face(p,0);
        if(t==179) {
            WeatherEffects.freeze(target);
            check("immune_ended",target.hasEffect(WeatherEffects.ICE.get()));
            target.discard();
            side.discard();
            for(int n=0;n<chain.length;n++) chain[n]=mob(p,.5+n*4,9,0);
            Storm.handle(p,Storm.Weather.LIGHTNING.ordinal());
            Storm.handle(p,Storm.FIRE);
            for(int n=0;n<chain.length;n++)
                check("chain_"+n,chain[n].getHealth()==220-(n==6?0:6f/(1<<n)));
            for(Husk h:chain) h.discard();
            target=mob(p,.5,9,0);
            side=mob(p,6.5,9,0);
        }
        if(t==192) {
            Storm.handle(p,Storm.Weather.WIND.ordinal());
            Vec3 eye=p.getEyePosition();
            Vec3 front=Storm.windGoal(p,eye,new Vec3(0,0,1));
            check("wind_reticle_entity",Math.abs(front.y-eye.y)<.001 && front.z>8 && front.z<9);
            Vec3 ground=Storm.windGoal(p,eye,new Vec3(0,-1,0));
            check("wind_reticle_floor",Math.abs(ground.y+60)<.001);
            check("wind_reticle_sky",Storm.windGoal(p,eye,new Vec3(0,1,0)).distanceTo(eye)==32);
            check("blade_ramp",Storm.blades(0)==1 && Storm.blades(25)==3 && Storm.blades(49)==4 && Storm.blades(50)==5);
        }
        if(t>=192 && t<242 && (t-192)%4==0) Storm.handle(p,Storm.FIRE);
        if(t==242) {
            check("charge_no_early_hit",target.getHealth()==220);
            Storm.handle(p,Storm.RELEASE);
            check("not_hitscan",target.getHealth()==220);
        }
        if(t==251) {
            System.out.println("Volley health "+target.getHealth());
            check("five_blades",target.getHealth()==205 && target.hasEffect(WeatherEffects.BLEED.get()));
            target.setDeltaMovement(Vec3.ZERO);
        }
        if(t==254) {
            check("idle_no_bleed",target.getHealth()==205);
            target.setPos(1.2,-60,9);
        }
        if(t==257) {
            check("move_bleed",target.getHealth()==203);
            net.minecraftforge.common.ForgeHooks.onLivingJump(target);
        }
        if(t==260) {
            check("jump_bleed",target.getHealth()==201);
            side.hurt(target.damageSources().mobAttack(target),1);
        }
        if(t==263) {
            check("deal_bleed",target.getHealth()==199);
            target.hurt(target.damageSources().generic(),4);
            check("normal_hit_preserved",target.getHealth()==195);
        }
        if(t==267) check("take_bleed",target.getHealth()==193);
        if(t==270) {
            WeatherEffects.freeze(target);
            stand(p,.5,4,6);
        }
        if(t==289){
            check("no_recursion",target.getHealth()==193);
            target.discard();
            target=mob(p,.5,9,0);
            stand(p,.5,.5,0);
            hp=target.getHealth();
        }
        if(t==380) {
            check("wheel_open",opened);
            check("wheel_sectors",selected);
            System.out.println("Storm LMB lightning damage "+(hp-target.getHealth()));
            check("held_lightning",hp-target.getHealth()>=18 && hp-target.getHealth()<=30);
            check("client_power",seen);
            System.out.println("Beam samples "+beamSamples+" gaps "+beamGaps);
            check("continuous_beam",beamSamples>=30 && beamGaps==0);
            check("beam_released",stopped);
        }
        // Hold at full charge for third-person screenshots below and above the blade plane.
        if(t==390) Storm.handle(p,Storm.Weather.WIND.ordinal());
        if(t>=390 && t<460 && (t-390)%4==0) Storm.handle(p,Storm.FIRE);
        // Exercise actual server commands beyond the former hold/cooldown limits.
        if(t==460) {
            Storm.handle(p,Storm.CANCEL);
            target.discard();
            side.discard();
            stand(p,.5,.5,0);
            target=mob(p,.5,9,0);
        }
        if(t>=461 && t<=1402) face(p,t>=1045 && t<=1200?-16:0);
        if(t==465) {
            Storm.handle(p,Storm.Weather.FROST.ordinal());
            Storm.handle(p,Storm.RIGHT_PRESS);
        }
        if(t>465 && t<642 && (t-465)%4==0) Storm.handle(p,Storm.RIGHT_KEEP);
        if(t==490) check("blizzard_shared_frostbite",target.hasEffect(WeatherEffects.CHILL.get())
                && !target.hasEffect(WeatherEffects.ICE.get()));
        if(t==596) side=mob(p,3,9,0); // Allow up to five ticks for the next field sample.
        if(t==642) {
            check("blizzard_holds_past_old_limit",side.hasEffect(WeatherEffects.CHILL.get())
                    && !side.hasEffect(WeatherEffects.ICE.get()));
            Storm.handle(p,Storm.RIGHT_RELEASE);
            side.discard();
            side=mob(p,3,9,0);
        }
        if(t==643) Storm.handle(p,Storm.RIGHT_PRESS);
        if(t==650) {
            check("blizzard_no_cooldown",side.hasEffect(WeatherEffects.CHILL.get()));
            Storm.handle(p,Storm.RIGHT_RELEASE);
            side.discard();
            side=mob(p,3,9,0);
        }
        if(t==668) {
            check("blizzard_release_ends_field",!side.hasEffect(WeatherEffects.ICE.get())
                    && !side.hasEffect(WeatherEffects.CHILL.get()));
            side.discard();
            target.discard();
            target=mob(p,.5,9,0);
            Storm.handle(p,Storm.Weather.LIGHTNING.ordinal());
        }
        if(t==670) Storm.handle(p,Storm.RIGHT_PRESS);
        if(t>670 && t<755 && (t-670)%4==0) Storm.handle(p,Storm.RIGHT_KEEP);
        if(t==755) {
            System.out.println("Storm pre-release health="+target.getHealth()+" source="+target.getLastDamageSource());
            check("thunder_no_auto_fire_at_full",target.getHealth()==220);
            WeatherEffects.freeze(target);
            Storm.handle(p,Storm.RIGHT_RELEASE);
        }
        if(t==792) {
            check("thunder_shatter",target.getHealth()<=176);
            check("terrain_unchanged",l.getBlockState(new BlockPos(0,-61,9)).is(Blocks.GRASS_BLOCK));
            target.discard();
            stand(p,20.5,.5,0);
            target=mob(p,20.5,9,0);
            Storm.handle(p,Storm.RIGHT_PRESS);
        }
        if(t==794) Storm.handle(p,Storm.RIGHT_RELEASE);
        if(t==814) {
            check("thunder_no_cooldown",target.getHealth()<220);
            target.discard();
            stand(p,40.5,.5,0);
            target=mob(p,40.5,9,0);
            Storm.handle(p,Storm.Weather.WIND.ordinal());
        }
        if(t==815) Storm.handle(p,Storm.RIGHT_PRESS);
        if(t>815 && t<965 && (t-815)%4==0) Storm.handle(p,Storm.RIGHT_KEEP);
        if(t==925) side=mob(p,43.5,9,0);
        if(t==965) {
            check("tornado_holds_past_old_limit",side.getY()>-59.8 || side.getDeltaMovement().y>0);
            Storm.handle(p,Storm.RIGHT_RELEASE);
        }
        if(t==970) check("tornado_throw",side.getZ()>9.5 || side.getDeltaMovement().z>.3);
        if(t==971) {
            target.discard();
            side.discard();
            stand(p,60.5,.5,0);
            target=mob(p,60.5,9,0);
            side=mob(p,63.5,9,0);
            Storm.handle(p,Storm.RIGHT_PRESS);
        }
        if(t==975 || t==979) Storm.handle(p,Storm.RIGHT_KEEP);
        if(t==980) {
            check("tornado_no_cooldown",side.getY()>-59.8 || side.getDeltaMovement().y>0);
        }
        if(t==995) {
            side.discard();
            side=mob(p,63.5,9,0);
        }
        if(t==1018) {
            check("missed_heartbeat_ends_tornado",side.getY()<=-59.8 && side.getDeltaMovement().y<=0);
            check("cast_assets_loaded",castAssets);
            check("cast_frost_start_hold_release",(castObservations&7)==7);
            check("cast_lightning_hold_release",(castObservations&24)==24);
            check("cast_wind_hold_release",(castObservations&96)==96);
            check("cast_cancels_on_missing_heartbeat",(castObservations&128)!=0);
            check("cast_rmb_both_arms",bothArmsRightCast);
            check("cast_lmb_frost_right_arm_only",(leftCastObservations&1)!=0);
            check("cast_lmb_wind_right_arm_hold_and_release",(leftCastObservations&6)==6);
            check("cast_lmb_lightning_right_arm_hold_and_release",(leftCastObservations&24)==24);
            check("cast_lmb_returns_to_vanilla",(leftCastObservations&32)!=0);
            System.out.println("STORM_LEFT_CAST_QA_MASK "+leftCastObservations);
            System.out.println("STORM_CAST_QA_MASK "+castObservations);
            l.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false,e.getServer());
            l.getGameRules().getRule(GameRules.RULE_WEATHER_CYCLE).set(false,e.getServer());
            l.setDayTime(6000);
            l.setWeatherParameters(6000,0,false,false);
        }
        if(t==1052 || t==1115) {
            Storm.handle(p,Storm.Weather.FROST.ordinal());
            Storm.handle(p,Storm.RIGHT_PRESS);
        }
        if((t>1052 && t<1080 && (t-1052)%4==0) || (t>1115 && t<1124 && (t-1115)%4==0))
            Storm.handle(p,Storm.RIGHT_KEEP);
        if(t==1080 || t==1124) Storm.handle(p,Storm.RIGHT_RELEASE);
        if(t==1170) check("overcast_does_not_make_rain_or_thunder",!l.isRaining() && !l.isThundering());
        if(t==1203) l.setWeatherParameters(0,6000,true,false);
        if(t==1294) {
            target.discard();
            side.discard();
            stand(p,60.5,.5,0);
            target=mob(p,60.5,9,0);
        }
        if(t==1310) Storm.handle(p,Storm.FIRE);
        if(t==1398) check("overcast_keeps_existing_rain",l.isRaining() && !l.isThundering());
        if(t==1402) {
            check("overcast_sky_and_cloud_darken",(overcastObserved&1)!=0);
            check("overcast_lingers_after_release",(overcastObserved&2)!=0);
            check("overcast_recast_extends_50_ticks",(overcastObserved&4)!=0);
            check("overcast_restores_clear_sky_and_clouds",(overcastObserved&8)!=0);
            check("overcast_left_frost_during_existing_rain",(overcastObserved&16)!=0);
            check("overcast_restores_original_rain_look",(overcastObserved&32)!=0);
            System.out.println("STORM_OVERCAST_QA_MASK "+overcastObserved);
            check("survival_flight_granted",!p.isCreative() && p.getAbilities().mayfly);
            p.getAbilities().flying=true;
            p.onUpdateAbilities();
            p.connection.teleport(60.5,-54,.5,0,0);
        }
        if(t==1440) {
            check("hover_with_lightning",auraSeen && p.getY()>-55);
            p.getAbilities().flying=false;
            p.onUpdateAbilities();
            stand(p,60.5,.5,0);
        }
        if(t==1458) {
            check("landing_stops_lightning",auraStopped);
            SuperpowerUtil.removeSuperpower(p,Storm.ID);
        }
        if(t==1465) {
            check("flight_revoked",!p.getAbilities().mayfly && !p.getAbilities().flying);
            p.getAbilities().mayfly=true;
            p.onUpdateAbilities();
            SuperpowerUtil.addSuperpower(p,Storm.ID);
        }
        if(t==1470) SuperpowerUtil.removeSuperpower(p,Storm.ID);
        if(t==1475) {
            check("preexisting_flight_preserved",p.getAbilities().mayfly);
            System.out.println("STORM_QA_DONE failures="+fails);
            done=true;
        }
    }
}
