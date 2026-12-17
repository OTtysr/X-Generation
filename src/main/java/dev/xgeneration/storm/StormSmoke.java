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
    private static boolean launched;
    private static volatile boolean done;
    private static volatile int ticks;
    private static volatile boolean pressed, opened, selected;
    private static float hp;
    private static final Husk[] chain=new Husk[7];
    private static Husk target,side;
    private static volatile boolean seen;
    private static int fails;
    private static volatile int beamSamples, beamGaps;
    private static volatile boolean stopped;
    private static void check(String key,boolean ok){
        System.out.println("STORM_QA "+key+"="+(ok?"PASS":"FAIL"));
        if(!ok)fails++;
    }
    @Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
    public static class Client {
        @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e){
            if(!ON)return;
            // Mouse movement while the QA window opens must not redirect scripted shots.
            if(e.phase==TickEvent.Phase.START) {
                var local=Minecraft.getInstance().player;
                if(local!=null && ticks>=170 && ticks<460) {
                    local.setYRot(0);
                    local.setXRot(ticks>=445?35:ticks>=390?-17:0);
                }
                return;
            }
            var m=Minecraft.getInstance();
            if(!launched&&m.screen instanceof TitleScreen){
                launched=true;
                m.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
                String name="StormQA-"+UUID.randomUUID();
                m.createWorldOpenFlows().createFreshLevel(name,
                    new LevelSettings(name,GameType.SURVIVAL,false,Difficulty.NORMAL,true,new GameRules(),WorldDataConfiguration.DEFAULT),
                    new WorldOptions(4191L,false,false),
                    r->r.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT).value().createWorldDimensions());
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
                boolean ok=wheel.selected(cx,cy)==-1;
                for(int i=0;i<4;i++) {
                    double a=i*Math.PI*2/4;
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
            if(ticks>=325 && ticks<=373) m.options.keyAttack.setDown(ticks<370);
            if((ticks>=191 && ticks<243) || ticks>=390) m.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
            if(ticks>=243 && ticks<248) m.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
            if(ticks==442 || ticks==454 || ticks==204 || ticks==219 || ticks==241 || ticks==245 || ticks==341 || ticks==97 || ticks==151 || ticks==278) {
                try(var img=net.minecraft.client.Screenshot.takeScreenshot(m.getMainRenderTarget())){
                    img.writeToFile(new java.io.File(m.gameDirectory,"weather-"+ticks+".png"));
                }catch(java.io.IOException ex){throw new IllegalStateException(ex);}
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
            Storm.handle(p,-1);
            check("empty_only",!target.hasEffect(WeatherEffects.FOG.get()));
            p.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,ItemStack.EMPTY);
            BlockPos wall=new BlockPos(0,-59,4);
            l.setBlockAndUpdate(wall,Blocks.STONE.defaultBlockState());
            Storm.handle(p,-1);
            check("wall",!target.hasEffect(WeatherEffects.FOG.get()));
            l.removeBlock(wall,false);
        }
        if(t==50) {
            Storm.handle(p,0);
            Storm.handle(p,Storm.FIRE);
            check("fog_8",WeatherEffects.radius(target.getEffect(WeatherEffects.FOG.get()),64,0)==8);
            Storm.handle(p,Storm.FIRE);
            check("fog_cooldown",target.getEffect(WeatherEffects.FOG.get()).getAmplifier()==0);
            WeatherEffects.fog(p);
        }
        if(t==62) {
            Storm.handle(p,Storm.FIRE);
            check("fog_7_no_damage",WeatherEffects.radius(target.getEffect(WeatherEffects.FOG.get()),64,0)==7 && target.getHealth()==220);
        }
        if(t==80) {
            target.getAttribute(Attributes.ARMOR).setBaseValue(20);
            target.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.DAMAGE_RESISTANCE,140,3));
            Storm.handle(p,1);
            Storm.handle(p,Storm.FIRE);
            check("freeze",target.hasEffect(WeatherEffects.ICE.get()));
            check("slow",target.getAttributeValue(Attributes.MOVEMENT_SPEED)<.12);
        }
        if(t==109) check("cold_not_early",target.getHealth()==220);
        if(t==111) {
            check("cold_5_percent",target.getHealth()==209);
            check("fog_hold",WeatherEffects.radius(target.getEffect(WeatherEffects.FOG.get()),64,0)==7);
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
            check("fog_recovery",WeatherEffects.radius(target.getEffect(WeatherEffects.FOG.get()),64,0)>7);
        }
        if(t==150) {
            for(int i=0;i<12;i++) WeatherEffects.fog(p);
            check("fog_floor",WeatherEffects.radius(p.getEffect(WeatherEffects.FOG.get()),64,0)==1);
        }
        if(t==176) {
            WeatherEffects.freeze(target);
            check("immune_until_60",!target.hasEffect(WeatherEffects.ICE.get()));
            check("fog_cleared",!target.hasEffect(WeatherEffects.FOG.get()));
        }
        if(t>=170 && t<380) face(p,0);
        if(t==179) {
            WeatherEffects.freeze(target);
            check("immune_ended",target.hasEffect(WeatherEffects.ICE.get()));
            target.discard();
            side.discard();
            for(int n=0;n<chain.length;n++) chain[n]=mob(p,.5+n*4,9,0);
            Storm.handle(p,3);
            Storm.handle(p,Storm.FIRE);
            for(int n=0;n<chain.length;n++)
                check("chain_"+n,chain[n].getHealth()==220-(n==6?0:6f/(1<<n)));
            for(Husk h:chain) h.discard();
            target=mob(p,.5,9,0);
            side=mob(p,6.5,9,0);
        }
        if(t==192) {
            Storm.handle(p,2);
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
            check("held_lightning",hp-target.getHealth()>=18 && hp-target.getHealth()<=30);
            check("client_power",seen);
            System.out.println("Beam samples "+beamSamples+" gaps "+beamGaps);
            check("continuous_beam",beamSamples>=30 && beamGaps==0);
            check("beam_released",stopped);
        }
        // Hold at full charge for third-person screenshots below and above the blade plane.
        if(t==390) Storm.handle(p,2);
        if(t>=390 && t<460 && (t-390)%4==0) Storm.handle(p,Storm.FIRE);
        if(t==460) {
            System.out.println("STORM_QA_DONE failures="+fails);
            done=true;
        }
    }
}
