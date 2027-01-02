package dev.xgeneration;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.xgeneration.iceman.Iceman;
import dev.xgeneration.magneto.MagnetoProgression;
import dev.xgeneration.nightcrawler.NightcrawlerProgress;
import dev.xgeneration.shadowcat.ShadowcatProgress;
import dev.xgeneration.storm.StormProgression;
import dev.xgeneration.sunspot.SolarFire;
import java.util.Collection;
import java.util.List;
import java.util.function.ToIntFunction;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.power.PowerUtil;

/** OP-only administrative hero XP. Does not touch Minecraft's vanilla experience bar. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,bus=Mod.EventBusSubscriber.Bus.FORGE)
public final class HeroExperience {
    private static final String KEY="xgeneration.hero_xp";
    @FunctionalInterface interface NativeSetter { void write(ServerPlayer player,int cumulativeXp,boolean preserve); }
    record Track(ResourceLocation id,int cap,ToIntFunction<ServerPlayer> measure,NativeSetter write) {}
    private static final List<Track> TRACKS=List.of(
        new Track(heroId("magneto"),200,MagnetoProgression::heroXp,MagnetoProgression::setHeroXp),
        new Track(heroId("storm"),200,StormProgression::heroXp,StormProgression::setHeroXp),
        new Track(heroId("sunspot"),200,SolarFire::heroXp,SolarFire::setHeroXp),
        new Track(heroId("iceman"),200,Iceman::heroXp,Iceman::setHeroXp),
        new Track(heroId("shadowcat"),100,ShadowcatProgress::heroXp,ShadowcatProgress::setHeroXp),
        new Track(heroId("nightcrawler"),200,NightcrawlerProgress::heroXp,NightcrawlerProgress::setHeroXp),
        new Track(heroId("fang"),100,dev.xgeneration.feral.FangProgression::heroXp,dev.xgeneration.feral.FangProgression::setHeroXp));
    private HeroExperience() {}
    private static ResourceLocation heroId(String name){return ResourceLocation.parse(XGeneration.ID+":"+name);}

    @SubscribeEvent public static void register(RegisterCommandsEvent e){register(e.getDispatcher());}
    static void register(CommandDispatcher<CommandSourceStack> dispatcher){
        dispatcher.register(Commands.literal("xhero").requires(s->s.hasPermission(2))
            .then(Commands.literal("xp")
                .then(edit("add",true)).then(edit("set",false))
                .then(Commands.literal("query")
                    .executes(c->query(c.getSource(),c.getSource().getPlayerOrException(),null))
                    .then(Commands.argument("target",EntityArgument.player())
                        .executes(c->query(c.getSource(),EntityArgument.getPlayer(c,"target"),null))
                        .then(Commands.argument("hero",ResourceLocationArgument.id())
                            .suggests((c,b)->SharedSuggestionProvider.suggest(TRACKS.stream().map(t->t.id.getPath()),b))
                            .executes(c->query(c.getSource(),EntityArgument.getPlayer(c,"target"),ResourceLocationArgument.getId(c,"hero"))))))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> edit(String name,boolean additive){
        var amount=Commands.argument("amount",additive?IntegerArgumentType.integer():IntegerArgumentType.integer(0))
            .executes(c->edit(c.getSource(),EntityArgument.getPlayers(c,"targets"),IntegerArgumentType.getInteger(c,"amount"),null,additive))
            .then(Commands.argument("hero",ResourceLocationArgument.id())
                .suggests((c,b)->SharedSuggestionProvider.suggest(TRACKS.stream().map(t->t.id.getPath()),b))
                .executes(c->edit(c.getSource(),EntityArgument.getPlayers(c,"targets"),IntegerArgumentType.getInteger(c,"amount"),ResourceLocationArgument.getId(c,"hero"),additive)));
        return Commands.literal(name).then(Commands.argument("targets",EntityArgument.players()).then(amount));
    }

    private static Track named(ResourceLocation name){
        if(name==null)return null;
        ResourceLocation id=name.getNamespace().equals("minecraft")?heroId(name.getPath()):name;
        for(Track t:TRACKS)if(t.id.equals(id))return t;
        return null;
    }

    private static Track resolve(CommandSourceStack source,ServerPlayer player,ResourceLocation requested){
        if(requested!=null){
            Track t=named(requested);
            if(t==null){source.sendFailure(Component.translatable("commands.xgeneration.hero_xp.unknown",requested.toString()));return null;}
            if(!PowerUtil.hasPower(player,t.id)){source.sendFailure(Component.translatable("commands.xgeneration.hero_xp.not_owned",player.getDisplayName(),t.id.getPath()));return null;}
            return t;
        }
        List<Track> owned=TRACKS.stream().filter(t->PowerUtil.hasPower(player,t.id)).toList();
        if(owned.isEmpty()){source.sendFailure(Component.translatable("commands.xgeneration.hero_xp.none",player.getDisplayName()));return null;}
        if(owned.size()!=1){source.sendFailure(Component.translatable("commands.xgeneration.hero_xp.ambiguous",player.getDisplayName(),String.join(", ",owned.stream().map(t->t.id.getPath()).toList())));return null;}
        return owned.get(0);
    }

    private static int query(CommandSourceStack source,ServerPlayer player,ResourceLocation requested){
        Track t=resolve(source,player,requested);
        if(t==null)return 0;
        int xp=visible(player,t);
        source.sendSuccess(()->description("commands.xgeneration.hero_xp.query",player,t,xp),false);
        return xp;
    }

    private static int edit(CommandSourceStack source,Collection<ServerPlayer> players,int amount,ResourceLocation requested,boolean additive){
        if(requested!=null&&named(requested)==null){
            source.sendFailure(Component.translatable("commands.xgeneration.hero_xp.unknown",requested.toString()));
            return 0;
        }
        int changed=0;
        for(ServerPlayer p:players){
            Track t=resolve(source,p,requested);
            if(t==null)continue;
            int before=visible(p,t);
            int next=additive?HeroXpMath.add(before,amount,t.cap):HeroXpMath.clamp(amount,t.cap);
            // Exact set resets native challenge distribution even if the displayed XP is unchanged.
            // Zero or saturated adds must not erase any organically earned challenge progress.
            if(!additive||next!=before){
                t.write.write(p,next,additive&&amount>0);
                retain(p,t,next);
            }
            int after=visible(p,t);
            source.sendSuccess(()->description("commands.xgeneration.hero_xp.changed",p,t,after),true);
            changed++;
        }
        return changed;
    }

    private static Component description(String key,ServerPlayer p,Track t,int xp){
        return Component.translatable(key,p.getDisplayName(),t.id.getPath(),xp,t.cap,
            HeroXpMath.level(t.measure.applyAsInt(p),t.cap),1+t.cap/100);
    }

    private static int visible(ServerPlayer p,Track t){
        int stored=p.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG).getCompound(KEY).getInt(t.id.toString());
        // Fractional command XP is retained when a native counter advances only every few percent.
        return HeroXpMath.visible(t.measure.applyAsInt(p),stored,t.cap);
    }

    private static void retain(ServerPlayer p,Track t,int amount){
        CompoundTag root=p.getPersistentData(),saved=root.getCompound(Player.PERSISTED_NBT_TAG),credits=saved.getCompound(KEY);
        credits.putInt(t.id.toString(),HeroXpMath.clamp(amount,t.cap));
        saved.put(KEY,credits);root.put(Player.PERSISTED_NBT_TAG,saved);
    }

    @SubscribeEvent public static void clonePlayer(PlayerEvent.Clone e){
        var prior=e.getOriginal().getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
        if(!prior.contains(KEY,Tag.TAG_COMPOUND))return;
        CompoundTag root=e.getEntity().getPersistentData(),saved=root.getCompound(Player.PERSISTED_NBT_TAG);
        saved.put(KEY,prior.getCompound(KEY).copy());root.put(Player.PERSISTED_NBT_TAG,saved);
    }
}