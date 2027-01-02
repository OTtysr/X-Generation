package dev.xgeneration.genetics;

import dev.xgeneration.feral.FeralImplants;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.level.Level;
import org.joml.Vector3f;
import java.util.List;
import java.util.function.Consumer;

public final class BloodSyringe extends Item {
    public static final int DRAW_DURATION = 40;
    private static final DustParticleOptions BLOOD_DROP = new DustParticleOptions(new Vector3f(0.68F, 0.04F, 0.06F), 0.75F);
    private final boolean full;

    BloodSyringe(boolean full){
        super(new Properties().stacksTo(1));
        this.full=full;
    }

    public static boolean isSerum(ItemStack stack){
        return stack!=null&&!stack.isEmpty()&&stack.is(Genetics.SERUM.get());
    }

    public static int[] serumFactors(ItemStack stack){
        int[] out=new int[4];
        if(!isSerum(stack)||!stack.hasTag())return out;
        int[] f=stack.getTag().getIntArray("Factors");
        for(int i=0;i<4&&i<f.length;i++)out[i]=Math.max(0,Math.min(100,f[i]));
        return out;
    }

    /** 一瓶血清对应的实验舱供液量（mB）：保持单瓶液量克制（总因子每 1% = 10 mB，通常约 200~450 mB）。 */
    public static int serumLiquidMb(ItemStack stack){
        int[] f=serumFactors(stack);
        int sum=0;
        for(int v:f)sum+=v;
        return Math.min(4000,sum*10);
    }

    /** 返回指定索引（0~3）基因因子的 24 位 RGB 显示颜色。 */
    public static int factorColor(int index){
        return (index>=0 && index<4 ? GeneAnalysis.BLOOD_FACTOR_BAR[index] : 0xB83849) & 0xFFFFFF;
    }

    /** 按四个因子权重线性混合 24 位 RGB 颜色。 */
    public static int blendFactorColor(int[] f){
        if(f==null||f.length<4)return 0xB83849;
        float r=0f,g=0f,b=0f,total=0f;
        for(int i=0;i<4;i++){
            int w=Math.max(0,f[i]);
            if(w==0)continue;
            int c=GeneAnalysis.BLOOD_FACTOR_BAR[i];
            r+=((c>>16)&255)*w;
            g+=((c>>8)&255)*w;
            b+=(c&255)*w;
            total+=w;
        }
        if(total<=0f)return 0xB4C9D9;
        int ri=Math.min(255,Math.round(r/total));
        int gi=Math.min(255,Math.round(g/total));
        int bi=Math.min(255,Math.round(b/total));
        return (ri<<16)|(gi<<8)|bi;
    }

    static int savedTicks(ItemStack stack){
        return stack!=null&&stack.hasTag()?Math.max(0,Math.min(DRAW_DURATION,stack.getTag().getInt("DrawTicks"))):0;
    }

    static boolean filled(ItemStack stack){
        if(stack==null||stack.isEmpty()||!stack.hasTag())return false;
        boolean isBlood=stack.is(Genetics.BLOOD.get());
        boolean isPartial=stack.is(Genetics.SYRINGE.get())&&savedTicks(stack)>=4;
        return (isBlood||isPartial) && stack.getTag().hasUUID("Donor")
            && stack.getTag().getIntArray("Factors").length==4;
    }

    static boolean analyzed(ItemStack stack){
        return filled(stack)&&stack.getTag().getBoolean("Analyzed");
    }

    /** 血液样本当前（编辑圆球后）是否仍保留至少一项因子。 */
    static boolean hasAnyFactor(ItemStack sample){
        if(!filled(sample))return false;
        int[] f=GeneAnalysis.read(sample).effectiveBloodFactors(sample.getTag().getIntArray("Factors"));
        for(int v:f)if(v>0)return true;
        return false;
    }

    /** 将编辑后的血液因子导出到玻璃瓶（基因因子血清瓶）。 */
    static ItemStack brewSerum(ItemStack sample){
        var serum=new ItemStack(Genetics.SERUM.get());
        if(!filled(sample))return serum;
        var src=sample.getTag();
        var dst=serum.getOrCreateTag();
        dst.putUUID("Donor",src.getUUID("Donor"));
        dst.putString("DonorName",src.getString("DonorName"));
        int[] effective=GeneAnalysis.read(sample).effectiveBloodFactors(src.getIntArray("Factors"));
        dst.putIntArray("Factors",effective);
        return serum;
    }

    /** 瓶内液位（0.0~1.0）：随剩余因子总量线性变化。 */
    static float fillLevel(ItemStack stack){
        if(!stack.hasTag())return 0f;
        int[] f=stack.getTag().getIntArray("Factors");
        if(f.length<4)return 0f;
        int sum=0;
        for(int i=0;i<4;i++)sum+=Math.max(0,f[i]);
        return Math.min(1f,sum/100f);
    }

    /** 瓶内液体颜色：按瓶中保留的四种因子占比做 RGB 线性加权混合。 */
    public static int liquidColor(ItemStack stack){
        return blendFactorColor(serumFactors(stack));
    }

    /** 客户端读取当前采血线性进度（0.0~1.0）：已保存抽血量 + 正在长按的实时增量。 */
    static float drawProgress(ItemStack stack, LivingEntity entity){
        int saved = savedTicks(stack);
        int live = 0;
        if(entity!=null && entity.isUsingItem()){
            ItemStack using = entity.getUseItem();
            if(using == stack || (using.is(stack.getItem()) && ItemStack.isSameItemSameTags(using, stack))){
                int useDur = Math.max(1, DRAW_DURATION - saved);
                live = Math.max(0, useDur - entity.getUseItemRemainingTicks());
            }
        }
        return Math.max(0f, Math.min(1f, (saved + live) / (float) DRAW_DURATION));
    }

    private static int[] rollBaseFactors(Player player){
        int[] factors=new int[4];
        var rng=player.getRandom();
        factors[0]=8+rng.nextInt(11); // 自愈因子：8%~18%
        factors[1]=2+rng.nextInt(9);  // 感官因子：2%~10%
        factors[2]=2+rng.nextInt(9);  // 肌肉强化：2%~10%
        factors[3]=1+rng.nextInt(7);  // 神经强化：1%~7%
        if(rng.nextInt(10)==0){
            int pick=rng.nextInt(4);
            factors[pick]+=2+rng.nextInt(4);
        }
        return factors;
    }

    private static void writeBloodData(ItemStack target, Player player, int ticks){
        var tag=target.getOrCreateTag();
        tag.putUUID("Donor",player.getUUID());
        tag.putString("DonorName",player.getGameProfile().getName());
        tag.putInt("DrawTicks",Math.max(0,Math.min(DRAW_DURATION,ticks)));
        int[] base=tag.getIntArray("BaseFactors");
        if(base.length<4){
            base=rollBaseFactors(player);
            tag.putIntArray("BaseFactors",base);
        }
        float ratio=Math.max(0f,Math.min(1f,ticks/(float)DRAW_DURATION));
        int[] scaled=new int[4];
        for(int i=0;i<4;i++){
            // 抽血量不足时按比例折减可检出的基因因子，抽得太少时弱因子可能检出为 0%
            int v=Math.round(base[i]*ratio);
            if(i==0 && ticks>=4 && v<1)v=1;
            scaled[i]=v;
        }
        tag.putIntArray("Factors",scaled);
    }

    @Override public int getUseDuration(ItemStack stack){
        if(full)return 0;
        return Math.max(1, DRAW_DURATION - savedTicks(stack));
    }

    @Override public UseAnim getUseAnimation(ItemStack stack){
        return full ? UseAnim.NONE : UseAnim.CUSTOM;
    }

    @Override public InteractionResultHolder<ItemStack> use(Level level,Player player,InteractionHand hand){
        var stack=player.getItemInHand(hand);
        if(full || analyzed(stack))return InteractionResultHolder.pass(stack);
        if(!FeralImplants.hasPower(player)){
            if(!level.isClientSide){
                player.displayClientMessage(Component.translatable("gui.xgeneration.lab.need_feral"),true);
            }
            return InteractionResultHolder.fail(stack);
        }
        if(stack.hasTag() && stack.getTag().hasUUID("Donor") && !stack.getTag().getUUID("Donor").equals(player.getUUID())){
            return InteractionResultHolder.fail(stack);
        }
        player.startUsingItem(hand);
        return InteractionResultHolder.consume(stack);
    }

    @Override public void onUseTick(Level level,LivingEntity entity,ItemStack stack,int remainingUseDuration){
        if(full || level.isClientSide || !(entity instanceof Player player))return;
        int useDur = getUseDuration(stack);
        int delta = Math.max(0, useDur - remainingUseDuration);
        int totalTicks = Math.min(DRAW_DURATION, savedTicks(stack) + delta);
        if(delta == 6){
            // 针头扎入瞬间：轻微刺痛音效与微弱扎针伤害
            level.playSound(null,player.getX(),player.getY(),player.getZ(),
                SoundEvents.BEE_STING,SoundSource.PLAYERS,0.45F,1.55F);
            if(player.getHealth() > 2.0F){
                player.hurt(level.damageSources().generic(), 0.5F);
            }
        }
        if(delta >= 8 && delta % 6 == 0 && level instanceof ServerLevel server){
            float progress = Math.min(1f, totalTicks / (float) DRAW_DURATION);
            var look = player.getLookAngle();
            double px = player.getX() + look.x * 0.35;
            double py = player.getY() + player.getBbHeight() * 0.62;
            double pz = player.getZ() + look.z * 0.35;
            server.sendParticles(BLOOD_DROP, px, py, pz, 2, 0.08, 0.06, 0.08, 0.01);
            level.playSound(null,player.getX(),player.getY(),player.getZ(),
                SoundEvents.BOTTLE_FILL,SoundSource.PLAYERS,0.22F,1.25F + 0.45F * progress);
        }
    }

    @Override public void releaseUsing(ItemStack stack,Level level,LivingEntity entity,int timeLeft){
        if(full || level.isClientSide || !(entity instanceof Player player))return;
        int useDur = getUseDuration(stack);
        int delta = Math.max(0, useDur - timeLeft);
        int totalTicks = Math.min(DRAW_DURATION, savedTicks(stack) + delta);
        if(totalTicks < 4)return;
        writeBloodData(stack, player, totalTicks);
    }

    @Override public ItemStack finishUsingItem(ItemStack stack,Level level,LivingEntity entity){
        if(full || !(entity instanceof Player player))return stack;
        if(level.isClientSide)return stack;
        if(!FeralImplants.hasPower(player)){
            player.displayClientMessage(Component.translatable("gui.xgeneration.lab.need_feral"),true);
            return stack;
        }
        var blood=new ItemStack(Genetics.BLOOD.get());
        if(stack.hasTag() && stack.getTag().getIntArray("BaseFactors").length>=4){
            blood.getOrCreateTag().putIntArray("BaseFactors",stack.getTag().getIntArray("BaseFactors"));
        }
        writeBloodData(blood, player, DRAW_DURATION);
        level.playSound(null,player.getX(),player.getY(),player.getZ(),
            SoundEvents.BOTTLE_FILL,SoundSource.PLAYERS,0.55F,1.05F);
        return blood;
    }

    @Override public void initializeClient(Consumer<net.minecraftforge.client.extensions.common.IClientItemExtensions> consumer){
        if(full)return;
        consumer.accept(ClientAnim.INSTANCE);
    }

    private static final class ClientAnim implements net.minecraftforge.client.extensions.common.IClientItemExtensions {
        static final ClientAnim INSTANCE = new ClientAnim();
        private static final net.minecraft.client.model.HumanoidModel.ArmPose POKE_POSE =
            net.minecraft.client.model.HumanoidModel.ArmPose.create("XGEN_SYRINGE_DRAW", true, (model, entity, arm) -> {
                boolean right = arm == net.minecraft.world.entity.HumanoidArm.RIGHT;
                var main = right ? model.rightArm : model.leftArm;
                var off = right ? model.leftArm : model.rightArm;
                float sign = right ? 1.0F : -1.0F;
                float p = entity.isUsingItem()
                    ? Math.max(0.0F, Math.min(1.0F, (DRAW_DURATION - entity.getUseItemRemainingTicks()) / (float) DRAW_DURATION))
                    : 0.0F;
                float poke = Math.min(1.0F, p / 0.20F);
                // 副手抬至胸前露出前臂；持针手下压并向内倾斜，让针尖稳稳扎在副手前臂中央
                off.xRot = -0.75F - 0.45F * poke;
                off.yRot = sign * (0.25F + 0.42F * poke);
                off.zRot = -sign * 0.10F * poke;
                main.xRot = -1.32F + 0.24F * poke;
                main.yRot = -sign * (0.22F + 0.30F * poke);
                main.zRot = -sign * (0.15F + 0.40F * poke);
            });

        @Override public net.minecraft.client.model.HumanoidModel.ArmPose getArmPose(
                LivingEntity entity, InteractionHand hand, ItemStack stack) {
            if (entity != null && entity.isUsingItem() && entity.getUsedItemHand() == hand) {
                return POKE_POSE;
            }
            return net.minecraft.client.model.HumanoidModel.ArmPose.ITEM;
        }

        @Override public boolean applyForgeHandTransform(
                com.mojang.blaze3d.vertex.PoseStack poseStack,
                net.minecraft.client.player.LocalPlayer player,
                net.minecraft.world.entity.HumanoidArm arm,
                ItemStack itemInHand,
                float partialTick,
                float equipProcess,
                float swingProcess) {
            if (!player.isUsingItem() || player.getUseItem() != itemInHand) return false;
            float sign = arm == net.minecraft.world.entity.HumanoidArm.RIGHT ? 1.0F : -1.0F;
            int useDur = Math.max(1, DRAW_DURATION - savedTicks(itemInHand));
            float elapsed = useDur - (player.getUseItemRemainingTicks() - partialTick + 1.0F);
            float p = Math.max(0.0F, Math.min(1.0F, elapsed / (float) useDur));
            // 0~18%：针头干脆扎向自身前臂/胸侧；18%~100%：稳定抽血并伴随细微负压脉动
            float poke = p < 0.18F ? (p / 0.18F) : 1.0F;
            float ease = poke * poke * (3.0F - 2.0F * poke);
            float jab = (p >= 0.14F && p <= 0.24F) ? (float) Math.sin((p - 0.14F) / 0.10F * Math.PI) * 0.055F : 0.0F;
            float pulse = p > 0.18F ? (float) Math.sin((p - 0.18F) * Math.PI * 10.0F) * 0.008F : 0.0F;

            poseStack.translate(sign * 0.56F, -0.52F + equipProcess * -0.6F, -0.72F);
            poseStack.translate(-sign * (0.28F * ease + jab), -0.10F * ease + pulse, 0.14F * ease + jab * 0.5F);
            poseStack.mulPose(com.mojang.math.Axis.YP.rotationDegrees(sign * 24.0F * ease));
            poseStack.mulPose(com.mojang.math.Axis.ZP.rotationDegrees(sign * 42.0F * ease));
            poseStack.mulPose(com.mojang.math.Axis.XP.rotationDegrees(-26.0F * ease));
            return true;
        }
    }

    @Override public void appendHoverText(ItemStack stack,Level level,List<Component> lines,TooltipFlag flag){
        if(filled(stack)){
            lines.add(Component.translatable("gui.xgeneration.lab.donor",stack.getTag().getString("DonorName")));
            int pct = full ? 100 : Math.round(savedTicks(stack) * 100.0F / DRAW_DURATION);
            lines.add(Component.translatable("gui.xgeneration.lab.blood_volume", pct).withStyle(ChatFormatting.RED));
        }
    }

    /** 导出到玻璃瓶后的基因因子血清：鼠标悬停显示采血对象与瓶内保留的彩色因子清单。 */
    static final class SerumItem extends Item {
        SerumItem(){
            super(new Properties().stacksTo(1));
        }

        @Override public void appendHoverText(ItemStack stack,Level level,List<Component> lines,TooltipFlag flag){
            if(!stack.hasTag())return;
            var tag=stack.getTag();
            String donor=tag.getString("DonorName");
            if(!donor.isEmpty()){
                lines.add(Component.translatable("gui.xgeneration.lab.donor",donor).withStyle(ChatFormatting.GRAY));
            }
            int[] factors=tag.getIntArray("Factors");
            if(factors.length<4)return;
            boolean any=false;
            for(int i=0;i<4;i++){
                if(factors[i]<=0)continue;
                any=true;
                int rgb=GeneAnalysis.BLOOD_FACTOR_BAR[i]&0xFFFFFF;
                lines.add(Component.translatable("gui.xgeneration.lab.serum_entry",
                    Component.translatable("gui.xgeneration.lab.factor_"+i),factors[i])
                    .withStyle(Style.EMPTY.withColor(rgb)));
            }
            if(!any){
                lines.add(Component.translatable("gui.xgeneration.lab.serum_empty").withStyle(ChatFormatting.DARK_GRAY));
            }
        }
    }
}
