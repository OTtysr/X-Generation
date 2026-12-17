package dev.xgeneration.magik;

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
public final class MagikSmoke {
    private static final boolean ON=Boolean.getBoolean("xgeneration.magikQA");
    private static boolean launched;
    private static volatile boolean done;
    private static volatile int ticks;
    private static Husk target,side,back,grab,waveTarget;
    private static float before, hp;
    private static long formAt;
    private static Double travel;
    private static volatile boolean models;
    private static volatile String shot;
    private static volatile boolean aimed;
    private static int fails;
    private static final class Sweep {
        volatile float low=Float.POSITIVE_INFINITY, high=Float.NEGATIVE_INFINITY;
        void sample(float yaw) { low=Math.min(low,yaw); high=Math.max(high,yaw); }
    }
    private static final Sweep heavy=new Sweep(),light=new Sweep();
    private static void check(String key,boolean ok){
        System.out.println("MAGIK_QA "+key+"="+(ok?"PASS":"FAIL"));
        if(!ok)fails++;
    }
    @Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
    public static class Client {
        @SubscribeEvent public static void pose(net.minecraftforge.client.event.RenderPlayerEvent.Post e) {
            if(!ON || e.getEntity()!=Minecraft.getInstance().player) return;
            var arm=e.getRenderer().getModel().rightArm;
            if(ticks>=611 && ticks<=628) heavy.sample(arm.yRot);
            if(ticks>=571 && ticks<=590) light.sample(arm.yRot);
        }
        @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e){
            if(!ON)return;
            var m=Minecraft.getInstance();
            if(e.phase==TickEvent.Phase.START) {
                if(m.player!=null && ticks>=32) {
                    m.player.setYRot(0);
                    m.player.setXRot(ticks>=75 && ticks<150 ? 21 : 0);
                }
                return;
            }
            m.options.pauseOnLostFocus=false;
            if(!launched&&m.screen instanceof TitleScreen){
                launched=true;
                m.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
                String name="MagikQA-"+UUID.randomUUID();
                m.createWorldOpenFlows().createFreshLevel(name,
                    new LevelSettings(name,GameType.SURVIVAL,false,Difficulty.NORMAL,true,new GameRules(),WorldDataConfiguration.DEFAULT),
                    new WorldOptions(4191L,false,false),
                    r->r.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT).value().createWorldDimensions());
            }
            if(m.player!=null&&m.level!=null&&!models){
                var mm=m.getModelManager();
                models=List.of(Magik.GREAT.get(),Magik.LONG.get()).stream().allMatch(it->
                    m.getItemRenderer().getModel(new ItemStack(it),m.level,m.player,0)!=mm.getMissingModel());
            }
            if(m.player!=null && ticks==634) m.player.yBodyRot=48;
            if(m.player!=null && ticks>=640 && ticks<=647) {
                aimed=Math.abs(net.minecraft.util.Mth.wrapDegrees(m.player.yBodyRot-m.player.getYRot()))<3;
            }
            if(m.player!=null && ticks>=306 && ticks<=327) m.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
            if(m.player!=null && ((ticks>=199 && ticks<220) || ticks>=530 || ticks>=225 && ticks<237)) {
                m.options.hideGui=true;
                m.options.setCameraType((ticks>=634 || ticks<237 || ticks>=530 && ticks<563) ? net.minecraft.client.CameraType.FIRST_PERSON :
                        ticks>=563 ? net.minecraft.client.CameraType.THIRD_PERSON_FRONT :
                                      net.minecraft.client.CameraType.THIRD_PERSON_BACK);
            }
            if(m.player!=null && ((ticks>=570 && ticks<=591) || (ticks>=610 && ticks<=656)
                    || (ticks>=532 && ticks<=550) || (ticks>=291 && ticks<=298) || (ticks>=311 && ticks<=324)
                    || (ticks>=225 && ticks<237) || (ticks>=207 && ticks<=218))) {
                net.minecraft.client.Screenshot.grab(m.gameDirectory,"pose-"+ticks+".png",
                        m.getMainRenderTarget(), ignored->{});
            }
            if(m.player!=null&&shot!=null){
                var view=shot.startsWith("magik-demon")?net.minecraft.client.CameraType.THIRD_PERSON_BACK:net.minecraft.client.CameraType.THIRD_PERSON_FRONT;
                if(m.options.getCameraType()!=view)m.options.setCameraType(view);
                else{
                    String name=shot;shot=null;
                    try(var img=net.minecraft.client.Screenshot.takeScreenshot(m.getMainRenderTarget())){
                        var dest=new java.io.File(m.gameDirectory,"screenshots/"+name+".png");
                        dest.getParentFile().mkdirs();img.writeToFile(dest);
                    }catch(java.io.IOException ex){throw new IllegalStateException(ex);}
                }
            }
            if(done)m.stop();
        }
    }
    private static Husk mob(ServerPlayer p,double x,double z,float armor){
        var l=p.serverLevel();var h=EntityType.HUSK.create(l);
        h.setNoAi(true);h.setSilent(true);h.setPersistenceRequired();h.setNoGravity(true);
        h.getAttribute(Attributes.MAX_HEALTH).setBaseValue(220);
        h.getAttribute(Attributes.ARMOR).setBaseValue(armor);
        h.setHealth(220);h.moveTo(x,-60,z,0,0);l.addFreshEntity(h);return h;
    }
    private static void face(ServerPlayer p,float pitch){p.setYRot(0);p.setXRot(pitch);p.setYHeadRot(0);}
    private static void stand(ServerPlayer p,double x,double z,float pitch){p.connection.teleport(x,-60,z,0,pitch);face(p,pitch);}
    @SubscribeEvent public static void test(TickEvent.ServerTickEvent e){
        if(!ON||done||e.phase!=TickEvent.Phase.END)return;
        var ps=e.getServer().getPlayerList().getPlayers();if(ps.isEmpty())return;
        var p=ps.get(0);var l=p.serverLevel();int t=++ticks;
        // Ignore stray mouse input while this independent scripted world has focus.
        if(t>=32)face(p,t>=75 && t<150 ? 21 : 0);
        if(t==32){
            l.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false,e.getServer());
            stand(p,.5,.5,0);
            check("gene_available",XGene.isXGenePower(Magik.ID)&&List.of(GeneSurvey.Lineage.mutantPool()).contains(GeneSurvey.Lineage.MAGIK)
                &&SuperpowerUtil.addSuperpower(p,Magik.ID)&&Magik.powered(p));
            p.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,new ItemStack(Items.DIAMOND,3));
            check("first_cycle_preserves_original_stack",Magik.cast(p,0)&&Magik.sword(p.getMainHandItem())==1
                &&p.getInventory().countItem(Items.DIAMOND)==3);
            target=mob(p,.5,3.1,0);side=mob(p,2.7,2.6,0);back=mob(p,.5,-2.5,0);
        }
        if(t==42)shot="magik-greatsword";
        if(t>=35&&t<=65&&t%4==0)Magik.input(p,Magik.LEFT);
        if(t==67){
            check("hold_attack_sweeps_and_repeats",target.getHealth()<200&&side.getHealth()<220&&back.getHealth()==220);
            check("bonus_cap",p.getAbsorptionAmount()>10&&p.getAbsorptionAmount()<=20);
            target.discard();side.discard();back.discard();
        }
        if(t==75){stand(p,.5,.5,21);face(p,21);check("portal_within_7",Magik.cast(p,1)&&Magik.state(p).portal!=null);}
        if(t==86){
            var po=Magik.state(p).portal;
            if(po!=null){check("portal_owner_crosses",p.position().distanceTo(po.b().add(po.axis().scale(1.55)))<.2 && Magik.state(p).summonUntil>Magik.now(p));travel=p.getZ();}
            else check("portal_owner_crosses",false);
            Magik.input(p,Magik.LEFT);
        }
        if(t==93){
            var s=Magik.state(p);check("portal_followup_consumed",s.trap!=null&&s.summonUntil==0);
            target=mob(p,p.getX()+1.0,p.getZ()+.2,0);before=target.getHealth();
        }
        if(t==105){check("portal_demon_area_damage",target.getHealth()<before);target.discard();}
        if(t==150){
            stand(p,10.5,.5,0);target=mob(p,10.5,4.5,0);waveTarget=mob(p,10.5,10,0);
            var s=Magik.state(p);s.portalReady=Magik.now(p)+300;
        }
        if(t>=156&&t<=208&&t%4==0)Magik.input(p,Magik.CHARGE);
        if(t==209){Magik.input(p,Magik.RELEASE);check("full_charge_refreshes_portal",Magik.state(p).portalReady==0&&target.getHealth()<200);}
        if(t==219){
            check("piercing_wave_half_direct_damage",Math.abs((220-waveTarget.getHealth())-(220-target.getHealth())*.5)<.2);
            target.discard();waveTarget.discard();
            check("second_cycle_longsword_and_armor",Magik.cast(p,0)&&Magik.sword(p.getMainHandItem())==2&&p.getArmorValue()==2);
            check("charge_scales_to_34",Magik.slashes(0)==9&&Magik.slashes(1)==9&&Magik.slashes(2)==10&&Magik.slashes(50)==34);
            stand(p,20.5,.5,0);target=mob(p,20.5,4.8,24);hp=target.getHealth();
        }
        if(t==222)shot="magik-longsword";
        if(t==223)Magik.input(p,Magik.CHARGE);
        if(t==224)Magik.input(p,Magik.RELEASE);
        if(t==248){
            check("in_range_dash_and_true_damage",p.getZ()>3&&hp-target.getHealth()>=66&&Magik.state(p).dash==null);
            target.discard();stand(p,25.5,.5,0);target=mob(p,25.5,7.5,0);
        }
        if(t==253)Magik.input(p,Magik.CHARGE);
        if(t==254)Magik.input(p,Magik.RELEASE);
        if(t==262){
            check("out_of_range_only_dashes",p.getZ()>4.5&&target.getHealth()==220&&Magik.state(p).dash==null);
            target.discard();
            check("third_cycle_sheathes",Magik.cast(p,0)&&Magik.sword(p.getMainHandItem())==0&&p.getArmorValue()==0);
            stand(p,31.5,.5,0);grab=mob(p,31.5,3.0,0);
            check("demon_cast",Magik.cast(p,2));
        }
        if(t==272)shot="magik-demon-grab";
        if(t==277){
            check("demon_grips_and_ticks",Magik.gripped(grab)&&grab.getHealth()<220);
            check("demon_grab_animation_synced",Magik.state(p).spirit!=null&&Magik.state(p).spirit.body.animationState()==2);
            var tp=new net.minecraftforge.event.entity.EntityTeleportEvent.EnderEntity(grab,31.5,-60,8.5);
            net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(tp);
            grab.teleportTo(31.5,-60,8.5);
            check("teleport_escapes_grip",!Magik.gripped(grab));
        }
        if(t==284){
            grab.discard();var s=Magik.state(p);
            s.portalReady=Magik.now(p)+100;check("darkchylde_start_restores_ordinary_cooldowns",Magik.cast(p,3)&&Magik.darkchylde(p)
                &&s.portalReady==0&&s.demonReady==0&&s.formEnd==Magik.now(p)+240);
            formAt=Magik.now(p);
            stand(p,40.5,.5,0);Magik.cast(p,0);target=mob(p,43.5,6,0);
        }
        if(t==290)shot="magik-darkchylde";
        if(t==290)Magik.input(p,Magik.LEFT);
        if(t==300){check("darkchylde_double_sweep_range",target.getHealth()<220);target.discard();}
        if(t==311)Magik.input(p,Magik.LEFT);
        if(t==415)check("bonus_drains_to_baseline",p.getAbsorptionAmount()<.01);
        if(t==510){
            check("form_still_active_before_twelve_seconds",Magik.darkchylde(p));
            Magik.state(p).portalReady=Magik.now(p)+80;
        }
        if(t==529){
            var s=Magik.state(p);
            check("form_exit_refresh_and_own_cooldown",!Magik.darkchylde(p)&&s.portalReady==0&&s.demonReady==0&&s.formReady>formAt+240);
            check("held_models_baked",models);
            // Also exercise the hold-to-repeat longsword's two alternating cuts outside a combo.
            stand(p,50.5,.5,0);
            check("swap_to_animation_test_longsword",Magik.cast(p,0)&&Magik.sword(p.getMainHandItem())==2);
            target=mob(p,50.5,3.1,0);
        }
        if(t>=532&&t<=552&&t%4==0)Magik.input(p,Magik.LEFT);
        // Clear the foreground before measuring real arm rotation in the front camera.
        if(t==563){target.discard();stand(p,65.5,.5,0);}
        if(t>=570 && t<=584 && t%4==2)Magik.input(p,Magik.LEFT);
        if(t==595)Magik.cast(p,0);
        if(t==598)Magik.cast(p,0);
        if(t==610 || t==636)Magik.input(p,Magik.LEFT);
        if(t==662){
            System.out.println("Arm yaw ranges "+(heavy.high-heavy.low)+" / "+(light.high-light.low));
            check("swing_realigns_after_turn",aimed);
            check("great_sword_model_moves",heavy.high-heavy.low>.5f);
            check("long_sword_model_moves",light.high-light.low>.5f);
            check("animation_curves_loaded",java.util.Arrays.stream(MagikMotion.values())
                .filter(x->x!=MagikMotion.STOP&&x!=MagikMotion.COMBO&&x!=MagikMotion.ARMOR_PULSE)
                .allMatch(MagikAnimation::hasCurves));
            check("client_received_all_motion_paths",java.util.EnumSet.of(MagikMotion.DRAW_GREAT,MagikMotion.DRAW_LONG,
                MagikMotion.SHEATHE,MagikMotion.GREAT_SWEEP,MagikMotion.LONG_CUT_A,MagikMotion.LONG_CUT_B,
                MagikMotion.GREAT_CHARGE,MagikMotion.LONG_CHARGE,MagikMotion.GREAT_RELEASE,MagikMotion.DASH,MagikMotion.COMBO,
                MagikMotion.GATE_OPEN,MagikMotion.GATE_STEP,MagikMotion.GATE_DEMON,MagikMotion.DEMON_CALL,
                MagikMotion.FORM_IN,MagikMotion.FORM_OUT,MagikMotion.ARMOR_PULSE).stream().allMatch(MagikAnimation::observed));
            // Directly verify both models resolve using the final client's render registrations.
            check("demon_renderer_registered", MagikAnimation.rendererSeen());
            check("both_player_camera_pose_paths",MagikAnimation.posedThird()&&MagikAnimation.posedFirst());

            System.out.println("MAGIK_QA_DONE failures="+fails);
            done=true;
        }
    }
}
