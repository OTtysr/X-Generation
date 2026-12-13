package dev.xgeneration.xavier;
import dev.xgeneration.XGeneration;
import dev.xgeneration.genetics.*;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.threetag.palladium.power.*;
import java.util.*;

public final class XavierSmoke {
    static Vec3 origin;
    static UUID first,second,witness,exec,escape;
    static Vec3 secondPos;
    static double prior;
    static long enter;
    static void ok(String s,boolean b){GeneticsClientSmoke.check("Professor X: "+s,b);}
    static void server(Minecraft m,java.util.function.Consumer<ServerPlayer> c){GeneticsClientSmoke.server(m,c);}
    static void move(ServerPlayer p,Vec3 at,float yaw,float pitch){p.connection.teleport(at.x,at.y,at.z,yaw,pitch);}
    static Mob spawn(ServerPlayer p,EntityType<? extends Mob> type,double x,double z,float max){
        var mob=Objects.requireNonNull(type.create(p.serverLevel()));
        mob.getAttribute(Attributes.MAX_HEALTH).setBaseValue(max);mob.setHealth(max);
        mob.moveTo(origin.add(x,0,z));mob.setNoAi(true);mob.setPersistenceRequired();
        mob.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.FIRE_RESISTANCE,3600,0,false,false));
        p.serverLevel().addFreshEntity(mob);return mob;
    }
    static Mob mob(ServerPlayer p,UUID u){return (Mob)p.serverLevel().getEntity(u);}
    static void setup(ServerPlayer p){
        var l=p.serverLevel();l.setDayTime(5700);
        origin=Vec3.atBottomCenterOf(p.blockPosition().above(9));
        var o=BlockPos.containing(origin);
        for(int x=-16;x<=16;x++)for(int z=-16;z<=16;z++)l.setBlockAndUpdate(o.offset(x,-1,z),Blocks.SMOOTH_STONE.defaultBlockState());
        ok("Palladium accepts the Xavier genotype",SuperpowerUtil.addSuperpower(p,XGeneration.id("xavier")));
        var power=PowerManager.getInstance(l).getPower(XGeneration.id("xavier"));
        ok("native power defines all six abilities", power!=null&&power.getAbilities().size()==6);
        ok("Xavier is a fourth eligible X profile with a fossil source",Genetics.PROFILES.contains(XGeneration.id("xavier"))&&GeneSurvey.FOSSIL.isPresent());
        move(p,origin,0,0);
    }
    public static void run(Minecraft mc,int tick){
        switch(tick){
            case 22 -> server(mc,XavierSmoke::setup);
            case 42 -> {
                mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT);mc.options.hideGui=true;mc.options.fov().set(57);
                server(mc,p->p.setItemSlot(EquipmentSlot.CHEST,new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_CHESTPLATE)));
            }
            case 56 -> {
                mc.player.yBodyRot=mc.player.yBodyRotO=-28;
                var powers=PowerManager.getInstance(mc.level).getPower(XGeneration.id("xavier"));
                ok("approved movie portrait is loaded by Palladium and the full skin exists",
                    powers!=null&&powers.getIcon() instanceof net.threetag.palladium.util.icon.TexturedIcon
                    &&mc.getResourceManager().getResource(XGeneration.id("textures/gui/xavier_portrait.png")).isPresent()
                    &&mc.getResourceManager().getResource(XGeneration.id("textures/entity/xavier_film.png")).isPresent());
                ok("active gene keeps the original player renderer and equipped chestplate", XavierAbility.powered(mc.player)
                    &&mc.getEntityRenderDispatcher().getRenderer(mc.player) instanceof net.minecraft.client.renderer.entity.player.PlayerRenderer
                    &&mc.player.getItemBySlot(EquipmentSlot.CHEST).is(net.minecraft.world.item.Items.IRON_CHESTPLATE));
                GeneticsClientSmoke.shot="xavier-gene-normal-player";
            }
            case 64 -> {
                mc.options.setCameraType(CameraType.FIRST_PERSON);mc.options.hideGui=false;mc.options.fov().set(70);
                server(mc,p->p.setItemSlot(EquipmentSlot.CHEST,net.minecraft.world.item.ItemStack.EMPTY));
            }
            case 67 -> server(mc,p->{
                var closer=spawn(p,EntityType.ZOMBIE,0,4,40);first=closer.getUUID();
                var farther=spawn(p,EntityType.ZOMBIE,0,7,40);second=farther.getUUID();secondPos=farther.position();
                for(Mob z:List.of(closer,farther)){z.setNoAi(false);z.goalSelector.removeAllGoals(g->true);z.targetSelector.removeAllGoals(g->true);}
                witness=spawn(p,EntityType.VILLAGER,1,5,20).getUUID();
                p.setYRot(0);p.setXRot(0);
            });
            case 68 -> new net.threetag.palladium.network.AbilityKeyPressedMessage(new net.threetag.palladium.power.ability.AbilityReference(XGeneration.id("xavier"),"wave"),true).send();
            case 73 -> new net.threetag.palladium.network.AbilityKeyPressedMessage(new net.threetag.palladium.power.ability.AbilityReference(XGeneration.id("xavier"),"wave"),false).send();
            case 84 -> server(mc,p->{
                var wave=new net.threetag.palladium.power.ability.AbilityReference(XGeneration.id("xavier"),"wave").getEntry(p);
                System.out.println("[XAVIER-QA] wave stats "+mob(p,first).getHealth()+" "+mob(p,second).getHealth()+" second movement "+mob(p,second).position().subtract(secondPos)+" yaw "+p.getYRot()+" "+p.getXRot());
                ok("normal Palladium input casts and syncs wave cooldown",wave!=null&&wave.cooldown>0);
                ok("one wave hits multiple enemies and launches the rear target",mob(p,first).getHealth()<40&&mob(p,second).getHealth()<40&&mob(p,second).getY()>secondPos.y+.32);
                ok("shockwave leaves the neutral bystander unharmed",mob(p,witness).getHealth()==20);
                Mob z=mob(p,first);z.moveTo(origin.add(0,0,5));z.setDeltaMovement(Vec3.ZERO);
                move(p,origin,0,3);
            });
            case 90 -> server(mc,p->{
                ok("locks the creature under the crosshair",XavierAbility.cast(p,4));
                var wall=BlockPos.containing(origin.add(0,0,2));p.level().setBlockAndUpdate(wall.above(),Blocks.STONE.defaultBlockState());
                prior=mob(p,first).getHealth();
                p.setYRot(180);
                ok("under lock suppression casts even when looking away and with wall in front",XavierAbility.cast(p,1));
            });
            case 119 -> server(mc,p->{
                ok("suppression ticks repeatedly on the original locked target",mob(p,first).getHealth()<=prior-7);
                ok("lock toggles off",XavierAbility.cast(p,4));
            });
            case 126 -> server(mc,p->{
                ok("spirit turns on fast spectator noclip flight and is invulnerable",XavierAbility.cast(p,2)&&p.isSpectator()&&p.getAbilities().flying&&p.getAbilities().getFlyingSpeed()>.15f&&!p.hurt(p.damageSources().magic(),6));
                ok("spirit prevents another X skill",!XavierAbility.cast(p,0));
            });
            case 133 -> server(mc,p->{
                var wall=BlockPos.containing(origin.add(0,0,2));
                for(int x=-2;x<=2;x++)for(int y=0;y<3;y++)p.level().setBlockAndUpdate(wall.offset(x,y,0),Blocks.STONE.defaultBlockState());
                move(p,origin.add(0,0,.55),0,0);
            });
            case 142 -> mc.options.keyUp.setDown(true);
            case 157 -> mc.options.keyUp.setDown(false);
            case 161 -> server(mc,p->{
                ok("actual client controls crossed the solid wall without collision",p.getZ()>origin.z+2.55);
                ok("spirit still active before ten seconds",p.isSpectator());
                move(p,origin.add(1,4,0),0,0);
            });
            case 338 -> server(mc,p->{
                ok("spirit restores survival, vulnerability and normal flight speed",!p.isSpectator()&&!XavierAbility.ghost(p)&&!p.getAbilities().mayfly&&p.getAbilities().getFlyingSpeed()<.1f);
                var wall=BlockPos.containing(origin.add(0,0,2));for(int x=-2;x<=2;x++)for(int y=0;y<3;y++)p.level().removeBlock(wall.offset(x,y,0),false);
                for(UUID id:List.of(first,second,witness)){var old=mob(p,id);if(old!=null)old.discard();}
                var q=spawn(p,EntityType.HUSK,0,5,150);second=q.getUUID();
                q.setHealth(141);move(p,origin,0,2);enter=p.server.overworld().getGameTime();
                ok("arena starts and transfers both participants to isolated dimension",XavierAbility.cast(p,3)&&p.level().dimension().equals(XavierArena.WORLD)&&mob(p,second)!=null);
            });
            case 380 -> server(mc,p->{
                var foe=mob(p,second);float hp=foe.getHealth(),own=p.getHealth();
                p.attack(foe);foe.hurt(p.damageSources().playerAttack(p),8);p.hurt(foe.damageSources().mobAttack(foe),5);
                ok("ordinary attacks from both participants cause no damage",foe.getHealth()==hp&&p.getHealth()==own);
                ok("mobility and lock skills cannot be used in the duel",!XavierAbility.cast(p,2)&&!XavierAbility.cast(p,4));
                ok("arena still permits a real damage spell",XavierAbility.cast(p,1)&&foe.getHealth()<hp);
            });
            case 397 -> {mc.options.hideGui=true;GeneticsClientSmoke.shot="xavier-astral-arena";}
            case 406 -> {
                mc.options.hideGui=false;
                ok("black-and-white post processing runs in the arena",mc.gameRenderer.currentEffect()!=null);
            }
            case 553 -> server(mc,p->{
                ok("duel returns the same UUID and health to the original dimension",p.level().dimension().equals(Level.OVERWORLD)&&mob(p,second)!=null&&mob(p,second).getHealth()<141&&mob(p,second).position().distanceToSqr(origin.add(0,0,5))<1.8);
                ok("return respects the ten-second server timer",p.server.overworld().getGameTime()-enter>=200);
                Mob a=spawn(p,EntityType.HUSK,5,1,100);a.setHealth(23);exec=a.getUUID();
                Mob b=spawn(p,EntityType.HUSK,7,1,300);escape=b.getUUID();
                prior=b.getAttributeValue(Attributes.MOVEMENT_SPEED);
                ok("golden domain casts",XavierAbility.cast(p,5));
            });
            case 577 -> ok("arena post processing is cleared back in the Overworld",mc.gameRenderer.currentEffect()==null);
            case 578 -> server(mc,p->{
                ok("target below threshold survives before 40 ticks of exposure",mob(p,exec)!=null&&mob(p,exec).isAlive());
                ok("domain reduces movement speed to 10% and deals frequent damage",Math.abs(mob(p,escape).getAttributeValue(Attributes.MOVEMENT_SPEED)-prior*.1)<.001&&mob(p,escape).getHealth()<=290);
            });
            case 585 -> {mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);mc.options.hideGui=true;GeneticsClientSmoke.shot="xavier-golden-domain";}
            case 610 -> server(mc,p->ok("domain executes low-health foe after 40 ticks but not high-health foe",(mob(p,exec)==null||!mob(p,exec).isAlive())&&mob(p,escape).isAlive()));
            case 656 -> server(mc,p->ok("four-second domain removes temporary slow without lasting stats",Math.abs(mob(p,escape).getAttributeValue(Attributes.MOVEMENT_SPEED)-prior)<.001));
            case 664 -> {
                System.out.println("[SURVEY-QA] DONE checks="+GeneticsClientSmoke.checks.get()+" failed="+GeneticsClientSmoke.failed.get());mc.stop();
            }
        }
    }
}
