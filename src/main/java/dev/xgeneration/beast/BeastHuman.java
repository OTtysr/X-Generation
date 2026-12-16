package dev.xgeneration.beast;

import dev.xgeneration.XGeneration;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.level.Level;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.entity.living.LivingFallEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.threetag.palladium.power.SuperpowerUtil;

/** The original un-furred X-gene phenotype. The serum unlocks, rather than grants, Beast. */
public final class BeastHuman {
    public static final ResourceLocation ID=XGeneration.id("beast_human");
    private static final String GRAY_UNLOCKED="xgeneration.beast_gray_unlocked";
    private static final String FUR_GROWTH="xgeneration.beast_fur_growth";
    private static final String SAMPLE_QUALITY="BeastClippedFurQuality";
    private static final String DONOR="BeastSampleDonor";
    public static final int FUR_REGROW_TICKS=120*20, ANTIDOTE_SUCCESS=3, OUTFIT_ANTIDOTE_MAX=25;
    private static final String EVOLVED="xgeneration.beast_blue_unlocked";
    private static final DeferredRegister<Item> ITEMS=DeferredRegister.create(Registries.ITEM,XGeneration.ID);
    public static final net.minecraftforge.registries.RegistryObject<Item> CATALYST=ITEMS.register("beast_catalyst",Catalyst::new);
    public static final net.minecraftforge.registries.RegistryObject<Item> FUR_SAMPLE=ITEMS.register("beast_gray_fur_sample",
        FurSample::new);
    public static final net.minecraftforge.registries.RegistryObject<Item> ANTIDOTE=ITEMS.register("beast_stabilizing_antidote",Antidote::new);
    private record Trait(Attribute attribute, AttributeModifier modifier) {}
    private static final Trait[] TRAITS={
        trait(Attributes.MAX_HEALTH,1,4,AttributeModifier.Operation.ADDITION),
        trait(Attributes.ATTACK_DAMAGE,2,1,AttributeModifier.Operation.ADDITION),
        trait(Attributes.MOVEMENT_SPEED,3,.15,AttributeModifier.Operation.MULTIPLY_TOTAL)
    };
    private BeastHuman() {}

    private static Trait trait(Attribute attribute,int slot,double value,AttributeModifier.Operation op){
        return new Trait(attribute,new AttributeModifier(new UUID(0x52ebc365fe7c4887L,0x948bb7aac931fd10L|slot),
            "Latent Beast physiology",value,op));
    }
    public static void init(IEventBus bus){
        ITEMS.register(bus);
        var forge=MinecraftForge.EVENT_BUS;
        forge.addListener(BeastHuman::tick);
        forge.addListener(BeastHuman::jump);
        forge.addListener(BeastHuman::fall);
        forge.addListener(EventPriority.LOWEST,BeastHuman::shear);
    }
    public static boolean active(Player player){
        return !player.isSpectator()&&!Beast.powered(player)&&SuperpowerUtil.getSuperpowerIds(player).contains(ID);
    }
    public static boolean appearance(Player player){
        return active(player)&&!player.isInvisible()&&dev.xgeneration.colossus.Colossus.form(player,1)<=0;
    }
    private static boolean unlocked(Player player){
        return player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG).getBoolean(EVOLVED);
    }
    private static void remember(ServerPlayer player,String key){
        var data=player.getPersistentData();
        var saved=data.getCompound(Player.PERSISTED_NBT_TAG);
        saved.putBoolean(key,true);
        data.put(Player.PERSISTED_NBT_TAG,saved);
    }
    public static ResourceLocation entryStage(ServerPlayer player,ResourceLocation profile){
        if(profile==null||!profile.equals(Beast.ID)&&!profile.equals(Beast.GRAY_ID)&&!profile.equals(ID))return profile;
        if(unlocked(player)||Beast.blue(player))return Beast.ID;
        return Beast.gray(player)||player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG).getBoolean(GRAY_UNLOCKED)
            ?Beast.GRAY_ID:ID;
    }
    private static void tick(TickEvent.PlayerTickEvent e){
        if(e.phase!=TickEvent.Phase.END||!(e.player instanceof ServerPlayer p)||p.tickCount%5!=0)return;
        boolean human=p.isAlive()&&active(p);
        if(Beast.blue(p)&&!unlocked(p))remember(p,EVOLVED);
        else if(Beast.gray(p)&&!p.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG).getBoolean(GRAY_UNLOCKED))
            remember(p,GRAY_UNLOCKED);
        if(p.isAlive()&&!p.isSpectator()&&Beast.gray(p))regrowFur(p);
        for(Trait trait:TRAITS){
            var a=p.getAttribute(trait.attribute);
            if(a==null||a.hasModifier(trait.modifier)==human)continue;
            if(human)a.addTransientModifier(trait.modifier);
            else {
                a.removeModifier(trait.modifier.getId());
                if(trait.attribute==Attributes.MAX_HEALTH&&p.getHealth()>p.getMaxHealth())p.setHealth(p.getMaxHealth());
            }
        }
    }
    private static void jump(LivingEvent.LivingJumpEvent e){
        if(e.getEntity() instanceof Player p&&active(p)&&!p.isInWaterOrBubble()&&!p.isInLava())
            p.setDeltaMovement(p.getDeltaMovement().add(0,.048,0));
    }
    private static void fall(LivingFallEvent e){
        if(e.getEntity() instanceof Player p&&active(p))
            e.setDamageMultiplier(e.getDamageMultiplier()*.75f);
    }
    private static int furGrowth(net.minecraft.nbt.CompoundTag saved){
        return saved.contains(FUR_GROWTH)?net.minecraft.util.Mth.clamp(saved.getInt(FUR_GROWTH),0,FUR_REGROW_TICKS):FUR_REGROW_TICKS;
    }
    private static void regrowFur(ServerPlayer p){
        var saved=p.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
        int growth=furGrowth(saved);
        if(growth<FUR_REGROW_TICKS)saved.putInt(FUR_GROWTH,Math.min(FUR_REGROW_TICKS,growth+5));
    }
    private static void shear(PlayerInteractEvent.RightClickItem e){
        var p=e.getEntity();
        var shears=e.getItemStack();
        if(e.getHand()!=InteractionHand.MAIN_HAND||!shears.is(Items.SHEARS)||!p.isAlive()||p.isSpectator()||!Beast.gray(p))return;
        e.setCancellationResult(InteractionResult.sidedSuccess(e.getLevel().isClientSide));
        e.setCanceled(true);
        if(!(p instanceof ServerPlayer server)||p.getCooldowns().isOnCooldown(Items.SHEARS))return;
        var saved=p.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
        int quality=10+90*furGrowth(saved)/FUR_REGROW_TICKS;
        var sample=new ItemStack(FUR_SAMPLE.get());
        sample.getOrCreateTag().putUUID(DONOR,p.getUUID());
        sample.getOrCreateTag().putInt(SAMPLE_QUALITY,quality);
        saved.putInt(FUR_GROWTH,0);
        p.getPersistentData().put(Player.PERSISTED_NBT_TAG,saved);
        if(!p.getInventory().add(sample)){
            var dropped=p.drop(sample,false);
            if(dropped!=null)dropped.setThrower(p.getUUID());
        }
        if(!p.getAbilities().instabuild)shears.hurtAndBreak(1,server,user->user.broadcastBreakEvent(e.getHand()));
        p.getCooldowns().addCooldown(Items.SHEARS,40);
        server.serverLevel().playSound(null,p,SoundEvents.SHEEP_SHEAR,SoundSource.PLAYERS,.7f,1.1f);
    }
    public static int clippedFurQuality(ItemStack stack,int fallback){
        var tag=stack.getTag();
        return tag!=null&&tag.contains(SAMPLE_QUALITY)?net.minecraft.util.Mth.clamp(tag.getInt(SAMPLE_QUALITY),10,100):fallback;
    }
    private static final class FurSample extends Item {
        FurSample(){super(new Item.Properties().stacksTo(1));}
        @Override public void appendHoverText(ItemStack stack,Level level,java.util.List<Component> lines,TooltipFlag flag){
            int quality=clippedFurQuality(stack,-1);
            if(quality>=0)lines.add(Component.translatable("item.xgeneration.beast_gray_fur_sample.initial_integrity",quality)
                .withStyle(ChatFormatting.GRAY));
        }
    }
    public static boolean sample(ItemStack stack){return stack.is(FUR_SAMPLE.get());}
    public static boolean belongsTo(ItemStack stack,Player p){
        var tag=stack.getTag();
        return tag!=null&&tag.hasUUID(DONOR)&&p.getUUID().equals(tag.getUUID(DONOR));
    }
    /** Clipped fur is pre-bound. Creative/legacy unbound stacks bind at first scan. */
    public static boolean canAnalyseFur(ItemStack stack,Player p){
        return sample(stack)&&(stack.getTag()==null||!stack.getTag().hasUUID(DONOR)||belongsTo(stack,p));
    }
    public static void bindFurOnScan(ItemStack stack,ServerPlayer p){
        if(canAnalyseFur(stack,p)&&!belongsTo(stack,p))stack.getOrCreateTag().putUUID(DONOR,p.getUUID());
    }
    private static final String DOSE_INTEGRITY="BeastFurIntegrity";
    public static int antidoteIntegrity(ItemStack stack){
        var data=stack.getTag();
        return data!=null&&data.contains(DOSE_INTEGRITY)?net.minecraft.util.Mth.clamp(data.getInt(DOSE_INTEGRITY),0,100):100;
    }
    public static boolean wearingLabOutfit(Player p){
        return p!=null&&BeastSuits.is(p.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST),BeastSuits.Style.LAB_COAT)
            &&BeastSuits.is(p.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.HEAD),BeastSuits.Style.LAB_COAT);
    }
    public static int antidoteSuccess(int integrity){return antidoteSuccess(integrity,false);}
    public static int antidoteSuccess(int integrity,boolean labOutfit){
        int usable=net.minecraft.util.Mth.clamp(integrity,0,100);
        return labOutfit?Math.max(1,OUTFIT_ANTIDOTE_MAX-(100-usable+3)/4)
            :Math.max(1,ANTIDOTE_SUCCESS-(119-usable)/20);
    }
    public static int antidoteSuccess(ItemStack stack){
        var data=stack.getTag();
        return antidoteSuccess(antidoteIntegrity(stack),data!=null&&data.getBoolean("BeastLabOutfit"));
    }
    public static ItemStack brewAntidote(ItemStack sample,int integrity){return brewAntidote(sample,integrity,false);}
    public static ItemStack brewAntidote(ItemStack sample,int integrity,boolean labOutfit){
        var tag=sample.getTag();
        if(!sample(sample)||tag==null||!tag.hasUUID(DONOR))return ItemStack.EMPTY;
        var dose=new ItemStack(ANTIDOTE.get());
        dose.getOrCreateTag().putUUID(DONOR,tag.getUUID(DONOR));
        dose.getOrCreateTag().putInt(DOSE_INTEGRITY,net.minecraft.util.Mth.clamp(integrity,0,100));
        if(labOutfit)dose.getOrCreateTag().putBoolean("BeastLabOutfit",true);
        return dose;
    }
    private static boolean stabilize(ServerPlayer p){
        if(!p.isAlive()||p.isSpectator()||!Beast.gray(p)||!exchange(p,Beast.GRAY_ID,Beast.ID))return false;
        remember(p,EVOLVED);
        p.serverLevel().sendParticles(ParticleTypes.END_ROD,p.getX(),p.getY()+1,p.getZ(),24,.25,.58,.25,.03);
        p.serverLevel().playSound(null,p,SoundEvents.BEACON_ACTIVATE,SoundSource.PLAYERS,.60f,1.4f);
        return true;
    }
    private static boolean exchange(ServerPlayer p,ResourceLocation from,ResourceLocation to){
        if(!SuperpowerUtil.addSuperpower(p,to))return false;
        if(SuperpowerUtil.removeSuperpower(p,from))return true;
        SuperpowerUtil.removeSuperpower(p,to);
        return false;
    }
    private static boolean eligible(Player player){return player.isAlive()&&active(player);}
    private static ItemStack drinkBottle(ServerPlayer p,ItemStack stack){
        if(p.getAbilities().instabuild)return stack;
        stack.shrink(1);
        var bottle=new ItemStack(Items.GLASS_BOTTLE);
        if(stack.isEmpty())return bottle;
        if(!p.getInventory().add(bottle))p.drop(bottle,false);
        return stack;
    }
    private static final class Antidote extends Item {
        Antidote(){super(new Item.Properties().stacksTo(1).rarity(Rarity.RARE));}
        @Override public UseAnim getUseAnimation(ItemStack stack){return UseAnim.DRINK;}
        @Override public int getUseDuration(ItemStack stack){return 32;}
        @Override public void appendHoverText(ItemStack stack,Level level,java.util.List<Component> lines,TooltipFlag flag){
            int integrity=antidoteIntegrity(stack),good=antidoteSuccess(stack);
            lines.add(Component.translatable("gui.xgeneration.lab.integrity_short").append(": "+integrity+"%").withStyle(ChatFormatting.GRAY));
            lines.add(Component.translatable("gui.xgeneration.lab.fur_odds",good,100-good).withStyle(ChatFormatting.GRAY));
        }
        private boolean allowed(Player p,ItemStack stack){
            return p.isAlive()&&!p.isSpectator()&&Beast.gray(p)&&belongsTo(stack,p);
        }
        @Override public InteractionResultHolder<ItemStack> use(Level level,Player p,InteractionHand hand){
            var stack=p.getItemInHand(hand);
            if(!allowed(p,stack)){
                if(!level.isClientSide)p.displayClientMessage(Component.translatable("item.xgeneration.beast_stabilizing_antidote.requires"),true);
                return InteractionResultHolder.fail(stack);
            }
            p.startUsingItem(hand);
            return InteractionResultHolder.consume(stack);
        }
        @Override public ItemStack finishUsingItem(ItemStack stack,Level level,LivingEntity entity){
            if(!(entity instanceof ServerPlayer p)||!allowed(p,stack))return stack;
            int roll=level.random.nextInt(100);
            if(roll>=antidoteSuccess(stack)){
                p.displayClientMessage(Component.translatable("item.xgeneration.beast_stabilizing_antidote.failed").withStyle(ChatFormatting.GOLD),true);
                p.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.WEAKNESS,100,0));
                p.getCooldowns().addCooldown(this,100);
            }else{
                if(!stabilize(p))return stack;
                p.displayClientMessage(Component.translatable("item.xgeneration.beast_stabilizing_antidote.awakened").withStyle(ChatFormatting.AQUA),true);
            }
            return drinkBottle(p,stack);
        }
    }
    private static final class Catalyst extends Item {
        Catalyst(){super(new Item.Properties().stacksTo(16).rarity(Rarity.UNCOMMON));}
        @Override public UseAnim getUseAnimation(ItemStack stack){return UseAnim.DRINK;}
        @Override public int getUseDuration(ItemStack stack){return 32;}
        @Override public InteractionResultHolder<ItemStack> use(Level level,Player p,InteractionHand hand){
            var stack=p.getItemInHand(hand);
            if(!eligible(p)){
                if(!level.isClientSide)p.displayClientMessage(Component.translatable(Beast.powered(p)
                    ?"item.xgeneration.beast_catalyst.already":"item.xgeneration.beast_catalyst.requires")
                    .withStyle(ChatFormatting.GRAY),true);
                return InteractionResultHolder.fail(stack);
            }
            p.startUsingItem(hand);
            return InteractionResultHolder.consume(stack);
        }
        @Override public ItemStack finishUsingItem(ItemStack stack,Level level,LivingEntity entity){
            if(!(entity instanceof ServerPlayer p)||!eligible(p))return stack;
            // A failed grant leaves the old form and the item untouched.
            if(!exchange(p,ID,Beast.GRAY_ID))return stack;
            remember(p,GRAY_UNLOCKED);
            p.displayClientMessage(Component.translatable("item.xgeneration.beast_catalyst.evolved")
                .withStyle(ChatFormatting.AQUA),true);
            p.serverLevel().sendParticles(ParticleTypes.ENCHANT,p.getX(),p.getY()+1,p.getZ(),36,.34,.64,.34,.2);
            p.serverLevel().playSound(null,p,SoundEvents.BEACON_ACTIVATE,SoundSource.PLAYERS,.48f,1.32f);
            return drinkBottle(p,stack);
        }
    }
}
